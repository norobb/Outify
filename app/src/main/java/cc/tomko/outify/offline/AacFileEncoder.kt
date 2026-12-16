package cc.tomko.outify.offline

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Encodes interleaved PCM to AAC-LC in an MP4 (.m4a) file, which every Android
 * player reads. Fed 16-bit or 32-bit float PCM (float is converted, clipped).
 *
 * Not thread-safe: one writer thread per instance.
 */
class AacFileEncoder(
    private val output: File,
    override val sampleRate: Int,
    override val channels: Int,
    bitRate: Int,
) : PcmSink {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private var trackIndex = -1
    private var muxing = false
    private var framesIn = 0L
    private var finished = false
    private val bytesPerFrame = 2 * channels

    /** Audio fed so far, in milliseconds. */
    override val durationMs: Long get() = framesIn * 1000L / sampleRate

    /** Scratch for float to 16-bit conversion. */
    private var pcm16 = ByteArray(0)
    private var floats = FloatArray(0)

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /** 32-bit float little-endian PCM. */
    override fun writeFloat(data: ByteArray, length: Int) {
        val samples = length / 4
        if (pcm16.size < samples * 2) pcm16 = ByteArray(samples * 2)
        if (floats.size < samples) floats = FloatArray(samples)
        // Bulk read, then a tight loop: this runs for every second of every download.
        ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats, 0, samples)
        for (i in 0 until samples) {
            val f = floats[i]
            val s = (if (f > 1f) 1f else if (f < -1f) -1f else f) * 32767f
            val v = s.toInt()
            pcm16[i * 2] = v.toByte()
            pcm16[i * 2 + 1] = (v shr 8).toByte()
        }
        write16(pcm16, samples * 2)
    }

    /** 16-bit signed little-endian PCM. */
    override fun write16(data: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index < 0) {
                drain(false)
                continue
            }
            val buffer = codec.getInputBuffer(index) ?: continue
            buffer.clear()
            // Whole frames only, so the timestamps stay exact.
            val n = minOf(buffer.remaining(), length - offset).let { it - it % bytesPerFrame }
            if (n <= 0) {
                codec.queueInputBuffer(index, 0, 0, presentationUs(), 0)
                continue
            }
            buffer.put(data, offset, n)
            codec.queueInputBuffer(index, 0, n, presentationUs(), 0)
            framesIn += n / bytesPerFrame
            offset += n
            drain(false)
        }
    }

    private fun presentationUs(): Long = framesIn * 1_000_000L / sampleRate

    /** Flushes the encoder and closes the file; throws when the file is not a valid one. */
    override fun finish() {
        if (finished) return
        finished = true
        try {
            finishOrThrow()
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    private fun finishOrThrow() {
        while (true) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                codec.queueInputBuffer(index, 0, 0, presentationUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain(false)
        }
        drain(true)
        check(muxing) { "the encoder produced no audio" }
        muxing = false
        runCatching { codec.stop() }
        runCatching { codec.release() }
        muxer.stop() // throws for a file that would not play
        muxer.release()
    }

    private fun drain(untilEnd: Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!untilEnd) return
                    check(System.nanoTime() < deadline) { "the encoder did not finish" }
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    trackIndex = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxing = true
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buffer != null && info.size > 0 && muxing && !config) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(trackIndex, buffer, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        if (muxing) runCatching { muxer.stop() }
        runCatching { muxer.release() }
    }

    /** Without [finish]: drops the file. */
    override fun close() {
        if (finished) return
        finished = true
        release()
        output.delete()
    }
}
