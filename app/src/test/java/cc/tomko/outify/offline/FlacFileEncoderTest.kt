package cc.tomko.outify.offline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Encodes known PCM and decodes it again with ffmpeg (skipped where ffmpeg is
 * missing): the samples must come back bit for bit, and ffmpeg's FLAC decoder
 * checks frame CRCs and the STREAMINFO MD5.
 */
class FlacFileEncoderTest {
    private fun ffmpegAvailable() =
        runCatching { ProcessBuilder("ffmpeg", "-version").start().waitFor() == 0 }.getOrDefault(false)

    private fun signal(frames: Int, channels: Int, bits: Int, seed: Int): IntArray {
        val random = Random(seed)
        val max = (1 shl (bits - 1)) - 1
        return IntArray(frames * channels) { i ->
            val f = i / channels
            val c = i % channels
            val tone = sin(2 * PI * (220.0 + 110 * c) * f / 44_100) * 0.5 +
                sin(2 * PI * 3_000.0 * f / 44_100) * 0.1
            val noise = random.nextDouble(-0.02, 0.02)
            // A silent stretch (constant subframes) and a full-scale one (verbatim).
            when {
                f in 10_000 until 15_000 -> 0
                f in 20_000 until 21_000 -> if (random.nextBoolean()) max else -max - 1
                else -> ((tone + noise) * max).toInt().coerceIn(-max - 1, max)
            }
        }
    }

    private fun roundTrip(channels: Int, bits: Int, frames: Int) {
        assumeTrue("ffmpeg not installed", ffmpegAvailable())
        val pcm = signal(frames, channels, bits, seed = bits * 10 + channels)
        val flac = File.createTempFile("enc", ".flac")
        val raw = File.createTempFile("dec", ".raw")
        try {
            FlacFileEncoder(flac, 44_100, channels, bits).apply {
                // Odd chunk sizes: blocks span several writes.
                var offset = 0
                while (offset < pcm.size) {
                    val n = minOf(channels * 3_001, pcm.size - offset)
                    write(pcm.copyOfRange(offset, offset + n), n)
                    offset += n
                }
                finish()
            }
            val format = if (bits == 16) "s16le" else "s32le"
            val process = ProcessBuilder(
                "ffmpeg", "-v", "error", "-xerror", "-i", flac.path, "-f", format, "-y", raw.path
            ).redirectErrorStream(true).start()
            val log = process.inputStream.bufferedReader().readText()
            assertEquals("ffmpeg: $log", 0, process.waitFor())

            val bytes = ByteBuffer.wrap(raw.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            val decoded = if (bits == 16) IntArray(bytes.remaining() / 2) { bytes.short.toInt() }
            else IntArray(bytes.remaining() / 4) { bytes.int shr 8 } // 24-bit in the top of s32
            assertArrayEquals(pcm, decoded)
            assert(flac.length() < pcm.size * (bits / 8)) { "no compression" }
        } finally {
            flac.delete()
            raw.delete()
        }
    }

    @Test
    fun stereo24() = roundTrip(channels = 2, bits = 24, frames = 44_100 * 2 + 123)

    @Test
    fun stereo16() = roundTrip(channels = 2, bits = 16, frames = 44_100 + 7)

    @Test
    fun mono16() = roundTrip(channels = 1, bits = 16, frames = 30_000)

    /** Float PCM as Soloist sends it: the sink finds the bit depth and keeps every sample. */
    private fun losslessSink(bits: Int) {
        assumeTrue("ffmpeg not installed", ffmpegAvailable())
        val pcm = signal(44_100 * 3, 2, bits, seed = 7 + bits)
        val scale = if (bits == 16) 32768f else 8388608f
        val bytes = ByteBuffer.allocate(pcm.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { bytes.putFloat(it / scale) }
        val flac = File.createTempFile("sink", ".flac")
        val raw = File.createTempFile("sink", ".raw")
        try {
            LosslessSink(flac, 44_100, 2).apply {
                val all = bytes.array()
                var offset = 0
                while (offset < all.size) {
                    val n = minOf(8_192, all.size - offset)
                    writeFloat(all.copyOfRange(offset, offset + n), n)
                    offset += n
                }
                finish()
            }
            val probe = ProcessBuilder("ffprobe", "-v", "error", "-show_entries", "stream=bits_per_raw_sample",
                "-of", "csv=p=0", flac.path).start()
            assertEquals(bits.toString(), probe.inputStream.bufferedReader().readText().trim())
            val format = if (bits == 16) "s16le" else "s32le"
            assertEquals(0, ProcessBuilder("ffmpeg", "-v", "error", "-i", flac.path, "-f", format, "-y", raw.path)
                .start().waitFor())
            val out = ByteBuffer.wrap(raw.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            val decoded = if (bits == 16) IntArray(out.remaining() / 2) { out.short.toInt() }
            else IntArray(out.remaining() / 4) { out.int shr 8 }
            assertArrayEquals(pcm, decoded)
        } finally {
            flac.delete()
            raw.delete()
        }
    }

    @Test
    fun losslessSink16() = losslessSink(16)

    @Test
    fun losslessSink24() = losslessSink(24)
}
