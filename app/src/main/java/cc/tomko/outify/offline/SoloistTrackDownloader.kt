package cc.tomko.outify.offline

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.Log
import cc.tomko.outify.soloist.SoloistManager
import cc.tomko.outify.soloist.SoloistRuntime
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Records a track through Spotify Soloist, for accounts librespot cannot stream.
 *
 * Each worker slot runs its own Soloist in single-track mode (`-s <uri>`), apart
 * from the one that is this phone's Connect device: its own data dir, holding a
 * copy of the main instance's signed-in session, and its own PCM FIFO
 * (soloist/pulse/src/lib.rs). Soloist plays the track through Spotify's own stack
 * and exits at its end; the PCM is encoded to AAC as it arrives. Nothing is
 * decrypted here: this is the audio Soloist plays, recorded instead of heard.
 *
 * Soloist plays at about the speed of the music, so a track takes roughly its
 * own length; several slots run side by side.
 */
class SoloistTrackDownloader(
    private val context: Context,
    private val slot: Int,
) : TrackDownloader {
    override val source = "soloist"

    @Volatile
    private var process: Process? = null

    @Volatile
    private var cancelled = false

    private val home get() = File(context.filesDir, "soloist-dl/$slot")
    private val data get() = File(home, "data")
    private val fifo get() = File(home, "pcm")

    /** The quality the fresh copy of the main session was set up for (once per run). */
    @Volatile
    private var prepared: DownloadQuality? = null

    override fun cancel() {
        cancelled = true
        process?.destroyForcibly()
    }

    override fun download(
        uri: String,
        durationMs: Long,
        quality: DownloadQuality,
        output: File,
        progress: (Float) -> Unit,
    ): File {
        cancelled = false
        if (!SoloistRuntime.isSupported(context)) throw DownloadException("Soloist is not supported on this device")
        if (!SoloistRuntime.binary(context).exists()) throw DownloadException("Soloist is not installed yet")
        val key = SoloistRuntime.key(context)
        if (key.isEmpty()) throw DownloadException("No Soloist API key")
        if (prepared != quality) {
            prepare(key, quality)
            prepared = quality
        }
        SoloistRuntime.writeResolver(context, home)
        fifo.delete()
        Os.mkfifo(fifo.path, 0x180) // 0600

        val target = File(output.parentFile, output.name + "." + quality.extension)
        val part = File(target.path + ".part")
        part.delete()

        val mainHome = SoloistRuntime.home(context)
        val builder = ProcessBuilder(
            SoloistRuntime.command(context, mainHome) + listOf(
                "-n", DEVICE_NAME,
                "-D", data.path,
                "-C", File(home, "cache").path,
                "-z", "100",
                "-i", "100",
                "-s", uri,
            )
        ).directory(home).redirectErrorStream(true)
        SoloistRuntime.environment(context, mainHome, builder.environment())
        builder.environment()["HOME"] = home.path
        builder.environment()["SQUARE_PCM_FIFO"] = fifo.path
        // No dealer connection, so no Spotify Connect registration: the download is
        // not shown as playback anywhere and never takes the active device (soloist/guard).
        builder.environment()["SQ_BLOCK_HOSTS"] = "dealer"

        val stream = Recording()

        val started = builder.start()
        process = started
        if (cancelled) started.destroyForcibly()

        val log = ArrayDeque<String>()
        val logReader = thread(name = "soloist-dl-$slot-log", isDaemon = true) {
            runCatching {
                started.inputStream.bufferedReader().forEachLine { raw ->
                    val line = raw.replace(colour, "")
                    synchronized(log) {
                        log.addLast(line)
                        if (log.size > 40) log.removeFirst()
                    }
                }
            }
        }
        val reader = thread(name = "soloist-dl-$slot", isDaemon = true) {
            stream.read(fifo, part, quality, durationMs, progress, onError = { started.destroyForcibly() })
        }

        var finished = false
        try {
            val limitMs = (if (durationMs > 0) durationMs * 2 else 20 * 60_000L) + 90_000L
            val exited = started.waitFor(limitMs, TimeUnit.MILLISECONDS)
            if (!exited) started.destroyForcibly()
            val code = runCatching { started.waitFor(5, TimeUnit.SECONDS); started.exitValue() }.getOrNull()
            unblock(reader)
            reader.join(15_000)
            // Still writing (a stuck codec): leave the encoder alone, it is not ours to touch now.
            if (reader.isAlive) throw DownloadException("the recording did not finish")
            logReader.join(2_000)

            if (cancelled) throw DownloadCancelled()
            stream.error?.let { throw DownloadException("audio stream failed: ${it.message}") }
            val enc = stream.encoder ?: throw DownloadException(explain(synchronized(log) { log.toList() }, code, exited))
            if (stream.formatChanged) throw DownloadException("audio format changed during the track")
            val gotMs = enc.durationMs
            // Soloist may play a relinked version of slightly different length.
            if (durationMs > 0 && gotMs < durationMs * 0.9 && gotMs < durationMs - 5_000) {
                // Often Spotify pausing this stream for another one: worth another try later.
                throw DownloadInterrupted(
                    "incomplete (${gotMs / 1000} of ${durationMs / 1000} s)" + if (!exited) ", timed out" else ""
                )
            }
            enc.finish()
            finished = true
        } finally {
            // Also on interruption (service stopped): no process, thread or codec left behind.
            process = null
            started.destroyForcibly()
            unblock(reader)
            runCatching { reader.join(3_000) }
            if (!finished) {
                if (!reader.isAlive) runCatching { stream.encoder?.close() }
                part.delete()
            }
            fifo.delete()
        }
        if (!part.renameTo(target)) throw DownloadException("cannot move the file into place")
        progress(1f)
        return target
    }

    /** Wakes a reader still blocked opening the FIFO (Soloist never opened it). Never blocks. */
    private fun unblock(reader: Thread) {
        if (!reader.isAlive) return
        try {
            val fd = Os.open(fifo.path, OsConstants.O_WRONLY or OsConstants.O_NONBLOCK, 0)
            Os.close(fd)
        } catch (_: Exception) {
            // ENXIO: no reader waiting any more.
        }
    }

    /** The PCM coming over the FIFO, encoded as it arrives. Written by the reader thread. */
    private class Recording {
        @Volatile var encoder: PcmSink? = null
        @Volatile var error: Throwable? = null
        @Volatile var formatChanged = false

        fun read(
            fifo: File,
            part: File,
            quality: DownloadQuality,
            durationMs: Long,
            progress: (Float) -> Unit,
            onError: () -> Unit,
        ) {
            try {
                DataInputStream(BufferedInputStream(FileInputStream(fifo), 1 shl 16)).use { input ->
                    val header = ByteArray(12)
                    var payload = ByteArray(1 shl 16)
                    var float = false
                    while (true) {
                        input.readFully(header)
                        if (header[0] != 'S'.code.toByte() || header[1] != 'Q'.code.toByte() ||
                            header[2] != 'P'.code.toByte() || header[3] != 'C'.code.toByte()
                        ) throw IllegalStateException("bad packet header")
                        val type = header[4].toInt().toChar()
                        val length = ByteBuffer.wrap(header, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
                        if (length < 0 || length > (64 shl 20)) throw IllegalStateException("bad packet length")
                        if (payload.size < length) payload = ByteArray(length)
                        input.readFully(payload, 0, length)
                        when (type) {
                            'H' -> {
                                val b = ByteBuffer.wrap(payload, 0, length).order(ByteOrder.LITTLE_ENDIAN)
                                val rate = b.int
                                val channels = b.int
                                float = b.int == 2
                                val current = encoder
                                if (current == null) {
                                    encoder = PcmSink.create(quality, part, rate, channels)
                                } else if (current.sampleRate != rate || current.channels != channels) {
                                    formatChanged = true
                                }
                            }
                            'A' -> {
                                val enc = encoder ?: continue
                                if (formatChanged) continue
                                if (float) enc.writeFloat(payload, length) else enc.write16(payload, length)
                                if (durationMs > 0) progress((enc.durationMs.toFloat() / durationMs).coerceIn(0f, 1f))
                            }
                            else -> Unit
                        }
                    }
                }
            } catch (_: EOFException) {
            } catch (t: Throwable) {
                error = t
                // Nothing reads the music any more: no point letting Soloist play on.
                onError()
            }
        }
    }

    private fun explain(lines: List<String>, code: Int?, exited: Boolean): String {
        val text = lines.joinToString("\n")
        return when {
            "requires stored credentials" in text -> "Soloist is not signed in (pick it once in the Spotify app)"
            "API key" in text && ("cannot read" in text || "invalid" in text.lowercase()) -> "Soloist rejected the API key"
            "expired" in text.lowercase() && code == 2 -> "the Soloist build expired"
            !exited -> "Soloist did not start playing"
            else -> lines.lastOrNull { " E [" in it || "rror" in it }?.substringAfter("] ")?.trim()
                ?: "Soloist exited (${code ?: "?"}) without audio"
        }
    }

    /**
     * Copies the signed-in session of the main Soloist into this slot and stores
     * the API key for this data dir (Soloist binds the stored key to it).
     */
    private fun prepare(key: String, quality: DownloadQuality) {
        val main = File(SoloistRuntime.home(context), "data")
        if (!File(main, ".device_id").exists()) throw DownloadException("Soloist has not been set up yet")
        home.mkdirs()
        data.deleteRecursively()
        main.copyRecursively(data, overwrite = true) { file, error ->
            Log.w(TAG, "copy skipped $file: $error")
            OnErrorAction.SKIP
        }
        listOf(".lock", "soloist.pid", "ws.addr", "ws.port").forEach { File(data, it).delete() }
        File(data, "crashpad").deleteRecursively()
        File(data, "cache/Storage").deleteRecursively()
        File(home, "cache").deleteRecursively()
        File(home, "cache").mkdirs()
        setQuality(quality)

        val builder = ProcessBuilder(
            SoloistRuntime.command(context, SoloistRuntime.home(context)) +
                listOf("setup-api-key", "--data-dir", data.path)
        ).directory(home).redirectErrorStream(true)
        SoloistRuntime.environment(context, SoloistRuntime.home(context), builder.environment())
        builder.environment()["HOME"] = home.path
        val setup = builder.start()
        setup.outputStream.use { it.write((key + "\n").toByteArray()) }
        val out = setup.inputStream.bufferedReader().readText()
        if (!setup.waitFor(20, TimeUnit.SECONDS) || setup.exitValue() != 0) {
            setup.destroyForcibly()
            throw DownloadException("Soloist did not accept the API key: " + out.lines().lastOrNull { it.isNotBlank() }.orEmpty())
        }
    }

    /**
     * Streaming quality of the recording Soloist (Spotify's levels: 3 high, 4 very
     * high, 6 lossless up to 24 bit). Lossless turns volume normalization off, so
     * the samples stay exactly as Spotify's FLAC decodes.
     */
    private fun setQuality(quality: DownloadQuality) {
        File(data, "settings/Users").listFiles()?.forEach { user ->
            val prefs = File(user, "prefs")
            val keep = if (prefs.exists()) prefs.readLines().filterNot {
                it.startsWith("audio.play_bitrate_enumeration=") ||
                    it.startsWith("audio.play_bitrate_non_metered_enumeration=") ||
                    it.startsWith("audio.normalize_v2=")
            } else emptyList()
            val lines = keep + "audio.play_bitrate_enumeration=${quality.soloistLevel}" +
                "audio.play_bitrate_non_metered_enumeration=${quality.soloistLevel}" +
                listOfNotNull(if (quality == DownloadQuality.LOSSLESS) "audio.normalize_v2=false" else null)
            prefs.writeText(lines.joinToString("\n") + "\n")
        }
    }

    /** Next run takes a fresh copy of the session. */
    fun reset() {
        prepared = null
    }

    companion object {
        private const val TAG = "SoloistDownload"

        /**
         * The name the recording Soloists run under. They keep the main instance's
         * device ID (Spotify binds the stored session to it) and are never seen on
         * Spotify Connect: SQ_BLOCK_HOSTS keeps them off the dealer.
         */
        const val DEVICE_NAME = "Outify download"
        private val colour = Regex("\u001B\\[[0-9;]*m")

        /** Soloist is usable for downloads (installed, key set, signed in once). */
        fun available(context: Context): Boolean =
            SoloistManager.isEnabled() && SoloistRuntime.binary(context).exists() &&
                SoloistRuntime.key(context).isNotEmpty() &&
                File(SoloistRuntime.home(context), "data/.device_id").exists()

        /** Kills recording Soloists left over from a crashed run. */
        fun killStrays() {
            val marker = "/soloist-dl/"
            File("/proc").listFiles { f -> f.name.all(Char::isDigit) }.orEmpty().forEach { dir ->
                val pid = dir.name.toIntOrNull() ?: return@forEach
                if (pid == android.os.Process.myPid()) return@forEach
                val cmdline = runCatching { File(dir, "cmdline").readBytes() }.getOrNull() ?: return@forEach
                if (String(cmdline).split('\u0000').any { marker in it }) {
                    android.os.Process.sendSignal(pid, android.os.Process.SIGNAL_KILL)
                }
            }
        }
    }
}
