package com.metrolist.shared.cast.sendspin

import kotlin.math.abs

/**
 * Encodes 16-bit samples as FLAC (RFC 9639) with fixed predictors and Rice-coded residuals.
 * A 24-bit stream carries the same samples with 8 wasted bits.
 */
internal class FlacEncoder(
    private val format: SendspinFormat,
    private val blockSize: Int,
) {
    private val wastedBits = format.bitDepth - 16
    private var frameNumber = 0

    /** The stream marker and the STREAMINFO block. */
    val header: ByteArray =
        BitWriter()
            .apply {
                "fLaC".encodeToByteArray().forEach { write(it.toInt() and 0xFF, 8) }
                write(0x80, 8)
                write(34, 24)
                repeat(2) { write(blockSize, 16) }
                repeat(2) { write(0, 24) }
                write(format.sampleRate, 20)
                write(format.channels - 1, 3)
                write(format.bitDepth - 1, 5)
                // Unknown length and MD5.
                write(0, 4)
                repeat(5) { write(0, 32) }
            }.toByteArray()

    fun encode(samples: ShortArray): ByteArray {
        val channels =
            Array(format.channels) { channel -> IntArray(blockSize) { samples[it * format.channels + channel].toInt() } }
        val writer = BitWriter()
        var subframes = channels.map { Subframe(it, 16, wastedBits) }
        var assignment = format.channels - 1
        if (format.channels == 2) {
            val (left, right) = channels
            // Decoders restore the wasted bits before they halve the sum, so at 24 bits the sum keeps its lowest bit.
            val mid =
                if (wastedBits > 0) {
                    Subframe(IntArray(blockSize) { left[it] + right[it] }, 17, wastedBits - 1)
                } else {
                    Subframe(IntArray(blockSize) { (left[it] + right[it]) shr 1 }, 16, 0)
                }
            val side = Subframe(IntArray(blockSize) { left[it] - right[it] }, 17, wastedBits)
            val candidates =
                listOf(
                    1 to subframes,
                    8 to listOf(subframes[0], side),
                    9 to listOf(side, subframes[1]),
                    10 to listOf(mid, side),
                )
            val best = candidates.minBy { (_, pair) -> pair.sumOf { it.bits } }
            assignment = best.first
            subframes = best.second
        }
        writer.write(0xFFF8, 16)
        writer.write(7, 4)
        writer.write(if (format.sampleRate == 44_100) 9 else 10, 4)
        writer.write(assignment, 4)
        writer.write(if (format.bitDepth == 24) 6 else 4, 3)
        writer.write(0, 1)
        writer.writeUtf8(frameNumber)
        writer.write(blockSize - 1, 16)
        writer.write(crc(writer.toByteArray(), 8, crc8), 8)
        subframes.forEach { it.writeTo(writer) }
        writer.align()
        writer.write(crc(writer.toByteArray(), 16, crc16), 16)
        frameNumber = (frameNumber + 1) and 0x7FFFFFFF
        return writer.toByteArray()
    }

    private inner class Subframe(
        private val samples: IntArray,
        private val depth: Int,
        private val wastedBits: Int,
    ) {
        private val isConstant = samples.all { it == samples[0] }
        private val order = if (isConstant) 0 else bestOrder()
        private val residual = predict(order)
        private val parameters: IntArray
        private val isVerbatim: Boolean

        /** The size, at most. */
        val bits: Long

        init {
            var partitionOrder = 0
            while (
                partitionOrder < MAX_PARTITION_ORDER &&
                blockSize % (2 shl partitionOrder) == 0 &&
                blockSize shr (partitionOrder + 1) > order
            ) {
                partitionOrder++
            }
            var sums = LongArray(1 shl partitionOrder)
            val finest = blockSize shr partitionOrder
            for (i in order until blockSize) sums[i / finest] += zigzag(residual[i])
            var chosen = IntArray(0)
            var chosenBits = Long.MAX_VALUE
            while (true) {
                val size = blockSize / sums.size
                var total = 0L
                val rice =
                    IntArray(sums.size) { partition ->
                        val count = if (partition == 0) size - order else size
                        val parameter = bestParameter(sums[partition], count)
                        total += 4 + riceBits(sums[partition], count, parameter)
                        parameter
                    }
                if (total < chosenBits) {
                    chosenBits = total
                    chosen = rice
                }
                if (sums.size == 1) break
                sums = LongArray(sums.size / 2) { sums[2 * it] + sums[2 * it + 1] }
            }
            parameters = chosen
            val verbatimBits = depth.toLong() * blockSize
            val predictedBits = order.toLong() * depth + 6 + chosenBits
            isVerbatim = predictedBits >= verbatimBits
            bits = if (isConstant) depth.toLong() else minOf(verbatimBits, predictedBits)
        }

        /** The fixed predictor with the smallest residual. Each one is the difference of the one before it. */
        private fun bestOrder(): Int {
            val sums = LongArray(5)
            var last0 = samples[3]
            var last1 = samples[3] - samples[2]
            var last2 = last1 - (samples[2] - samples[1])
            var last3 = last2 - (samples[2] - 2 * samples[1] + samples[0])
            for (i in 4 until blockSize) {
                val error0 = samples[i]
                val error1 = error0 - last0
                val error2 = error1 - last1
                val error3 = error2 - last2
                sums[0] += abs(error0)
                sums[1] += abs(error1)
                sums[2] += abs(error2)
                sums[3] += abs(error3)
                sums[4] += abs(error3 - last3)
                last0 = error0
                last1 = error1
                last2 = error2
                last3 = error3
            }
            return sums.indices.minBy { sums[it] }
        }

        private fun predict(order: Int): IntArray {
            if (order == 0) return samples
            val errors = samples.copyOf()
            for (pass in 1..order) for (i in blockSize - 1 downTo pass) errors[i] -= errors[i - 1]
            return errors
        }

        /** The size of [count] values that add up to [sum], at most: coding rounds each value down, and this only their sum. */
        private fun riceBits(
            sum: Long,
            count: Int,
            parameter: Int,
        ): Long = count * (parameter + 1L) + (sum shr parameter)

        private fun bestParameter(
            sum: Long,
            count: Int,
        ): Int {
            var parameter = 0
            while (parameter < MAX_RICE_PARAMETER && riceBits(sum, count, parameter + 1) < riceBits(sum, count, parameter)) parameter++
            return parameter
        }

        fun writeTo(writer: BitWriter) {
            val type =
                when {
                    isConstant -> 0
                    isVerbatim -> 1
                    else -> 8 + order
                }
            writer.write(type, 7)
            writer.write(if (wastedBits > 0) 1 else 0, 1)
            if (wastedBits > 0) writer.write(1, wastedBits)
            if (isConstant) {
                writer.write(samples[0], depth)
                return
            }
            if (isVerbatim) {
                samples.forEach { writer.write(it, depth) }
                return
            }
            for (i in 0 until order) writer.write(samples[i], depth)
            writer.write(0, 2)
            writer.write(parameters.size.countTrailingZeroBits(), 4)
            val size = blockSize / parameters.size
            parameters.forEachIndexed { partition, parameter ->
                writer.write(parameter, 4)
                for (i in maxOf(partition * size, order) until (partition + 1) * size) {
                    val value = zigzag(residual[i])
                    writer.writeUnary((value shr parameter).toInt())
                    writer.write(value.toInt(), parameter)
                }
            }
        }
    }

    companion object {
        /** An upper bound for the bytes a frame adds to its raw samples: headers, checksums and the wider side channel. */
        const val MAX_OVERHEAD = 256
        private const val MAX_PARTITION_ORDER = 4
        private const val MAX_RICE_PARAMETER = 14

        private fun zigzag(value: Int): Long = ((value shl 1) xor (value shr 31)).toLong() and 0xFFFFFFFFL

        private val crc8 = crcTable(8, 0x07)
        private val crc16 = crcTable(16, 0x8005)

        private fun crcTable(
            bits: Int,
            polynomial: Int,
        ) = IntArray(256) { byte ->
            var crc = byte shl (bits - 8)
            repeat(8) { crc = (crc shl 1) xor (if (crc and (1 shl (bits - 1)) != 0) polynomial else 0) }
            crc and ((1 shl bits) - 1)
        }

        private fun crc(
            data: ByteArray,
            bits: Int,
            table: IntArray,
        ): Int {
            var crc = 0
            for (byte in data) crc = ((crc shl 8) xor table[(crc shr (bits - 8)) xor (byte.toInt() and 0xFF)]) and ((1 shl bits) - 1)
            return crc
        }
    }
}

private class BitWriter {
    private var bytes = ByteArray(1_024)
    private var size = 0
    private var buffer = 0L
    private var pending = 0

    fun write(
        value: Int,
        count: Int,
    ) {
        if (count == 0) return
        buffer = (buffer shl count) or (value.toLong() and ((1L shl count) - 1))
        pending += count
        while (pending >= 8) {
            pending -= 8
            if (size == bytes.size) bytes = bytes.copyOf(size * 2)
            bytes[size++] = (buffer shr pending).toByte()
        }
        buffer = buffer and ((1L shl pending) - 1)
    }

    fun writeUnary(zeros: Int) {
        var left = zeros
        while (left >= 24) {
            write(0, 24)
            left -= 24
        }
        write(1, left + 1)
    }

    /** UTF-8 extended to 31 bits, as FLAC codes its frame numbers. */
    fun writeUtf8(value: Int) {
        if (value < 0x80) {
            write(value, 8)
            return
        }
        var continuations = 1
        while (continuations < 5 && value ushr (6 * continuations + 6 - continuations) != 0) continuations++
        write((0xFF shl (7 - continuations)) and 0xFF or (value ushr (6 * continuations)), 8)
        for (i in continuations - 1 downTo 0) write(0x80 or ((value ushr (6 * i)) and 0x3F), 8)
    }

    fun align() {
        if (pending > 0) write(0, 8 - pending)
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)
}
