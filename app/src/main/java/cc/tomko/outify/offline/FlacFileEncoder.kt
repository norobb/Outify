package cc.tomko.outify.offline

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * A small lossless FLAC encoder for the lossless download mode: 16 or 24 bit,
 * one or two channels, fixed block size. Per block it picks the cheapest of
 * left/right, left/side, side/right and mid/side, and per channel a constant,
 * fixed-predictor (order 0-4, partitioned Rice coding) or verbatim subframe.
 * Compresses within a few percent of `flac -5` on music, and decodes with
 * every FLAC decoder (STREAMINFO with total samples and MD5 is written at the end).
 *
 * Android has no FLAC encoder that keeps 24 bits on every version, hence this one.
 * Not thread-safe.
 */
class FlacFileEncoder(
    private val output: File,
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
) : AutoCloseable {
    init {
        require(channels in 1..2) { "1 or 2 channels" }
        require(bitsPerSample == 16 || bitsPerSample == 24) { "16 or 24 bit" }
        require(sampleRate in 1..655_350)
    }

    private val out = BufferedOutputStream(FileOutputStream(output), 1 shl 16)
    private val md5 = MessageDigest.getInstance("MD5")
    private val block = Array(channels) { IntArray(BLOCK) }
    private var filled = 0
    private var frameNumber = 0L
    private var totalSamples = 0L
    private var minFrame = Int.MAX_VALUE
    private var maxFrame = 0
    private var finished = false
    private val writer = BitWriter()
    private val md5Bytes = ByteArray(BLOCK * 2 * 3)

    /** Audio fed so far, in milliseconds. */
    val durationMs: Long get() = (totalSamples + filled) * 1000L / sampleRate

    init {
        out.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        out.write(streamInfo())
    }

    /** Interleaved samples, already at [bitsPerSample] (signed, in range). */
    fun write(samples: IntArray, count: Int) {
        var i = 0
        val frames = count / channels
        for (f in 0 until frames) {
            for (c in 0 until channels) block[c][filled] = samples[i++]
            if (++filled == BLOCK) flushBlock()
        }
    }

    fun finish() {
        if (finished) return
        if (filled > 0) flushBlock()
        finished = true
        out.close()
        // Now that they are known: frame sizes, total samples, MD5.
        RandomAccessFile(output, "rw").use { file ->
            file.seek(4)
            file.write(streamInfo(md5.digest()))
        }
    }

    override fun close() {
        if (finished) return
        finished = true
        runCatching { out.close() }
        output.delete()
    }

    private fun streamInfo(digest: ByteArray = ByteArray(16)): ByteArray {
        val w = BitWriter()
        // Metadata block header: last block, type 0 (STREAMINFO), length 34.
        w.put(1, 1); w.put(0, 7); w.put(34, 24)
        w.put(BLOCK, 16); w.put(BLOCK, 16)
        w.put(if (minFrame == Int.MAX_VALUE) 0 else minFrame, 24)
        w.put(maxFrame, 24)
        w.put(sampleRate, 20)
        w.put(channels - 1, 3)
        w.put(bitsPerSample - 1, 5)
        w.putLong(totalSamples, 36)
        val head = w.toByteArray()
        return head + digest
    }

    private fun flushBlock() {
        val n = filled
        updateMd5(n)
        val w = writer
        w.reset()
        val frameStart = w.size()

        // Channel assignment and the channels to code.
        var assignment = channels - 1
        var coded: Array<IntArray> = block
        var extraBits = IntArray(channels)
        if (channels == 2) {
            val l = block[0]; val r = block[1]
            val side = IntArray(n) { l[it] - r[it] }
            val mid = IntArray(n) { (l[it] + r[it]) shr 1 }
            val cl = estimate(l, n); val cr = estimate(r, n)
            val cs = estimate(side, n); val cm = estimate(mid, n)
            val options = longArrayOf(cl + cr, cl + cs, cs + cr, cm + cs)
            when (options.indices.minBy { options[it] }) {
                0 -> { assignment = 1; coded = arrayOf(l, r); extraBits = intArrayOf(0, 0) }
                1 -> { assignment = 8; coded = arrayOf(l, side); extraBits = intArrayOf(0, 1) }
                2 -> { assignment = 9; coded = arrayOf(side, r); extraBits = intArrayOf(1, 0) }
                else -> { assignment = 10; coded = arrayOf(mid, side); extraBits = intArrayOf(0, 1) }
            }
        }

        // Frame header.
        w.put(0b11111111111110, 14); w.put(0, 1); w.put(0, 1) // sync, reserved, fixed block size
        val blockCode = if (n == BLOCK) 0b1100 else 0b0111 // 4096, or 16-bit "n-1" at the end
        w.put(blockCode, 4)
        w.put(0, 4) // sample rate from STREAMINFO
        w.put(assignment, 4)
        w.put(if (bitsPerSample == 16) 0b100 else 0b110, 3)
        w.put(0, 1)
        w.putUtf8(frameNumber)
        if (blockCode == 0b0111) w.put(n - 1, 16)
        w.alignAndCrc8()

        for (c in 0 until channels) subframe(w, coded[c], n, bitsPerSample + extraBits[c])
        w.align()
        w.putCrc16()

        val bytes = w.size() - frameStart
        minFrame = minOf(minFrame, bytes)
        maxFrame = maxOf(maxFrame, bytes)
        out.write(w.buffer(), frameStart, bytes)
        frameNumber++
        totalSamples += n
        filled = 0
    }

    private fun updateMd5(n: Int) {
        val bytesPer = bitsPerSample / 8
        var p = 0
        for (i in 0 until n) for (c in 0 until channels) {
            val s = block[c][i]
            md5Bytes[p++] = s.toByte()
            md5Bytes[p++] = (s shr 8).toByte()
            if (bytesPer == 3) md5Bytes[p++] = (s shr 16).toByte()
        }
        md5.update(md5Bytes, 0, p)
    }

    /** Rough cost of a channel: sum of |residual| for the best fixed order. */
    private fun estimate(x: IntArray, n: Int): Long {
        var best = Long.MAX_VALUE
        for (order in 0..4) best = minOf(best, residualSum(x, n, order))
        return best
    }

    private fun residualSum(x: IntArray, n: Int, order: Int): Long {
        var sum = 0L
        for (i in order until n) sum += kotlin.math.abs(residual(x, i, order).toLong())
        return sum
    }

    private fun residual(x: IntArray, i: Int, order: Int): Int = when (order) {
        0 -> x[i]
        1 -> x[i] - x[i - 1]
        2 -> x[i] - 2 * x[i - 1] + x[i - 2]
        3 -> x[i] - 3 * x[i - 1] + 3 * x[i - 2] - x[i - 3]
        else -> x[i] - 4 * x[i - 1] + 6 * x[i - 2] - 4 * x[i - 3] + x[i - 4]
    }

    private val residuals = IntArray(BLOCK)

    private fun subframe(w: BitWriter, x: IntArray, n: Int, bps: Int) {
        if ((1 until n).all { x[it] == x[0] }) {
            w.put(0, 1); w.put(0, 6); w.put(0, 1) // CONSTANT
            w.putSigned(x[0], bps)
            return
        }
        var bestOrder = 0
        var bestSum = Long.MAX_VALUE
        for (order in 0..minOf(4, n - 1)) {
            val s = residualSum(x, n, order)
            if (s < bestSum) { bestSum = s; bestOrder = order }
        }
        for (i in bestOrder until n) residuals[i - bestOrder] = residual(x, i, bestOrder)
        val count = n - bestOrder
        val (partitionOrder, params, bits) = rice(count, bestOrder, n)
        val fixedBits = 8L + bestOrder * bps + 6 + 4 + bits // header + warm-up + coding header
        val verbatimBits = 8L + n.toLong() * bps
        if (fixedBits >= verbatimBits) {
            w.put(0, 1); w.put(1, 6); w.put(0, 1) // VERBATIM
            for (i in 0 until n) w.putSigned(x[i], bps)
            return
        }
        w.put(0, 1); w.put(0b001000 or bestOrder, 6); w.put(0, 1) // FIXED
        for (i in 0 until bestOrder) w.putSigned(x[i], bps)
        w.put(1, 2) // RICE2: 5-bit parameters
        w.put(partitionOrder, 4)
        val partitions = 1 shl partitionOrder
        var r = 0
        for (p in 0 until partitions) {
            val size = (n shr partitionOrder) - if (p == 0) bestOrder else 0
            val k = params[p]
            w.put(k, 5)
            for (j in 0 until size) w.putRice(residuals[r++], k)
        }
    }

    /** Best partition order (0-8) and Rice parameters; returns total residual bits too. */
    private fun rice(count: Int, order: Int, n: Int): Triple<Int, IntArray, Long> {
        var best: Triple<Int, IntArray, Long>? = null
        var po = 0
        while (po <= 8 && (n shr po) > order && n % (1 shl po) == 0) {
            val partitions = 1 shl po
            val params = IntArray(partitions)
            var total = 0L
            var r = 0
            for (p in 0 until partitions) {
                val size = (n shr po) - if (p == 0) order else 0
                var sum = 0L
                for (j in 0 until size) {
                    val v = residuals[r + j]
                    sum += (v.toLong() shl 1) xor (v.toLong() shr 63) // zigzag
                }
                val (k, cost) = bestParam(sum, size)
                params[p] = k
                total += 5 + cost
                r += size
            }
            if (best == null || total < best.third) best = Triple(po, params, total)
            po++
        }
        return best ?: Triple(0, intArrayOf(0), Long.MAX_VALUE / 4)
    }

    /** Rice parameter for a partition from the sum of its zigzagged values, with its estimated size. */
    private fun bestParam(sum: Long, size: Int): Pair<Int, Long> {
        if (size == 0) return 0 to 0L
        var bestK = 0
        var bestCost = Long.MAX_VALUE
        for (k in 0..30) {
            // Each value costs k + 1 bits plus its high part in unary.
            val cost = size.toLong() * (k + 1) + (sum shr k)
            if (cost < bestCost) { bestCost = cost; bestK = k }
            if ((sum shr k) == 0L) break
        }
        return bestK to bestCost
    }

    /** MSB-first bit writer over a growing byte array, with the CRCs FLAC frames need. */
    private class BitWriter {
        private var buf = ByteArray(1 shl 16)
        private var len = 0
        private var acc = 0L
        private var bits = 0
        private var frameStart = 0

        fun reset() { len = 0; acc = 0; bits = 0; frameStart = 0 }
        fun size() = len
        fun buffer() = buf
        fun toByteArray(): ByteArray { align(); return buf.copyOf(len) }

        fun put(value: Int, n: Int) = putLong(value.toLong() and ((1L shl n) - 1), n)

        fun putLong(value: Long, n: Int) {
            if (n == 0) return
            if (n > 32) { putLong(value ushr 32, n - 32); putLong(value and 0xffffffffL, 32); return }
            acc = (acc shl n) or (value and ((1L shl n) - 1))
            bits += n
            while (bits >= 8) {
                bits -= 8
                byte(((acc ushr bits) and 0xff).toInt())
            }
        }

        fun putSigned(value: Int, n: Int) = putLong(value.toLong() and ((1L shl n) - 1), n)

        fun putRice(value: Int, k: Int) {
            val u = (value.toLong() shl 1) xor (value.toLong() shr 63)
            var q = u ushr k
            while (q >= 32) { putLong(0, 32); q -= 32 }
            putLong(1, q.toInt() + 1) // q zeros, then a one
            if (k > 0) putLong(u and ((1L shl k) - 1), k)
        }

        fun putUtf8(v: Long) {
            when {
                v < 0x80 -> put(v.toInt(), 8)
                v < 0x800 -> { put(0xC0 or (v shr 6).toInt(), 8); cont(v, 0) }
                v < 0x10000 -> { put(0xE0 or (v shr 12).toInt(), 8); cont(v, 6); cont(v, 0) }
                v < 0x200000 -> { put(0xF0 or (v shr 18).toInt(), 8); cont(v, 12); cont(v, 6); cont(v, 0) }
                v < 0x4000000 -> { put(0xF8 or (v shr 24).toInt(), 8); cont(v, 18); cont(v, 12); cont(v, 6); cont(v, 0) }
                else -> { put(0xFC or (v shr 30).toInt(), 8); cont(v, 24); cont(v, 18); cont(v, 12); cont(v, 6); cont(v, 0) }
            }
        }

        private fun cont(v: Long, shift: Int) = put(0x80 or ((v shr shift) and 0x3f).toInt(), 8)

        fun align() { if (bits > 0) putLong(0, 8 - bits) }

        fun alignAndCrc8() {
            align()
            var crc = 0
            for (i in frameStart until len) {
                crc = crc xor (buf[i].toInt() and 0xff)
                repeat(8) { crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x07) and 0xff else (crc shl 1) and 0xff }
            }
            put(crc, 8)
        }

        fun putCrc16() {
            var crc = 0
            for (i in frameStart until len) {
                crc = crc xor ((buf[i].toInt() and 0xff) shl 8)
                repeat(8) { crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x8005) and 0xffff else (crc shl 1) and 0xffff }
            }
            put(crc, 16)
        }

        private fun byte(b: Int) {
            if (len == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[len++] = b.toByte()
        }
    }

    companion object {
        const val BLOCK = 4096
    }
}
