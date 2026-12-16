package cc.tomko.outify.offline

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** How downloads are stored. */
enum class DownloadQuality(
    /** Soloist's `audio.play_bitrate_enumeration` while recording. */
    val soloistLevel: Int,
    val extension: String,
) {
    /** AAC 160 kbps from Spotify's 160 kbps stream. */
    NORMAL(3, "m4a"),

    /** AAC 256 kbps from Spotify's 320 kbps stream. */
    HIGH(4, "m4a"),

    /** FLAC, bit for bit what Spotify's lossless stream decodes to (16 or 24 bit). */
    LOSSLESS(6, "flac");

    companion object {
        fun fromName(name: String?): DownloadQuality = entries.firstOrNull { it.name == name } ?: HIGH
    }
}

/** Where the recorded PCM goes. Fed from one thread. */
interface PcmSink : AutoCloseable {
    /** Audio taken so far, in milliseconds. */
    val durationMs: Long
    val sampleRate: Int
    val channels: Int

    /** Interleaved 32-bit float, little-endian. */
    fun writeFloat(data: ByteArray, length: Int)

    /** Interleaved 16-bit, little-endian. */
    fun write16(data: ByteArray, length: Int)

    /** Completes the file; throws when it would not be a valid one. */
    fun finish()

    companion object {
        fun create(quality: DownloadQuality, output: File, sampleRate: Int, channels: Int): PcmSink =
            when (quality) {
                DownloadQuality.NORMAL -> AacFileEncoder(output, sampleRate, channels, 160_000)
                DownloadQuality.HIGH -> AacFileEncoder(output, sampleRate, channels, 256_000)
                DownloadQuality.LOSSLESS -> LosslessSink(output, sampleRate, channels)
            }
    }
}

/**
 * Lossless recording: Soloist decodes Spotify's FLAC to float without changing
 * the samples (normalization is off for these downloads), so they convert back
 * to the exact integers. The bit depth is found from the music itself: while
 * every sample is a whole 16-bit value it is 16 bit, the first one that is not
 * makes it 24. Up to [DECIDE_MS] of music is held back until that is clear.
 */
class LosslessSink(
    private val output: File,
    override val sampleRate: Int,
    override val channels: Int,
) : PcmSink {
    private var encoder: FlacFileEncoder? = null
    private var held = IntArray(0)
    private var heldCount = 0
    private var heldFrames = 0L
    private var audibleSamples = 0L
    private var needs24 = false
    private var floats = FloatArray(0)
    private var ints = IntArray(0)

    override val durationMs: Long
        get() = encoder?.durationMs ?: (heldFrames * 1000L / sampleRate)

    override fun writeFloat(data: ByteArray, length: Int) {
        val samples = length / 4
        if (floats.size < samples) floats = FloatArray(samples)
        if (ints.size < samples) ints = IntArray(samples)
        ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats, 0, samples)
        val enc = encoder
        if (enc != null) {
            convert(samples, enc.bitsPerSample)
            enc.write(ints, samples)
            return
        }
        // Undecided: keep 24-bit values, note whether they would fit 16 bit.
        for (i in 0 until samples) {
            val f = floats[i]
            val v24 = toInt(f, 24)
            if (v24 != 0) audibleSamples++
            if (!needs24 && (v24 and 0xff) != 0) needs24 = true
            ints[i] = v24
        }
        hold(samples)
        if (needs24 || audibleSamples >= DECIDE_MS * sampleRate / 1000L * channels) open()
    }

    override fun write16(data: ByteArray, length: Int) {
        val samples = length / 2
        if (ints.size < samples) ints = IntArray(samples)
        val src = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until samples) ints[i] = src.get(i).toInt()
        val enc = encoder ?: FlacFileEncoder(output, sampleRate, channels, 16).also { encoder = it }
        enc.write(ints, samples)
    }

    private fun hold(samples: Int) {
        if (held.size < heldCount + samples) held = held.copyOf(maxOf(held.size * 2, heldCount + samples))
        System.arraycopy(ints, 0, held, heldCount, samples)
        heldCount += samples
        heldFrames = (heldCount / channels).toLong()
    }

    /** Bit depth decided: the held music goes out first. */
    private fun open() {
        val bits = if (needs24) 24 else 16
        val enc = FlacFileEncoder(output, sampleRate, channels, bits)
        if (bits == 16) for (i in 0 until heldCount) held[i] = held[i] shr 8
        enc.write(held, heldCount)
        held = IntArray(0)
        heldCount = 0
        encoder = enc
    }

    private fun convert(samples: Int, bits: Int) {
        for (i in 0 until samples) ints[i] = toInt(floats[i], bits)
    }

    private fun toInt(f: Float, bits: Int): Int {
        val scale = if (bits == 16) 32768.0 else 8388608.0
        val max = if (bits == 16) 32767 else 8388607
        val v = Math.round(f * scale).toInt()
        return if (v > max) max else if (v < -max - 1) -max - 1 else v
    }

    override fun finish() {
        if (encoder == null) {
            if (heldCount == 0) error("no audio")
            open()
        }
        encoder!!.finish()
    }

    override fun close() {
        encoder?.close() ?: output.delete()
    }

    companion object {
        /** Music after which an all-16-bit track is taken as 16 bit. */
        const val DECIDE_MS = 20_000L
    }
}
