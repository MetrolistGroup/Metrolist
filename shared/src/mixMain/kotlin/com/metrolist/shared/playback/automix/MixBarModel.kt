package com.metrolist.shared.playback.automix

import org.metrolist.beatweave.learned.BeatThisLogits
import kotlin.math.roundToInt

private const val RADIUS = 8
private const val FEATURES = 5
private const val HIDDEN = 32

/** Classifies existing beats in one transition window. See docs/mix-model.md for the training and file format. */
internal class MixBarModel(
    file: ByteArray,
) {
    private val weights: Array<FloatArray>
    private val biases: FloatArray
    private val output: FloatArray
    private val bias: Float

    init {
        val data = ModelReader(file)
        require(data.getInt() == 0x3152424d) { "Unknown bar model" }

        fun row(size: Int) = FloatArray(size) { data.getFloat() }
        weights = Array(HIDDEN) { row((2 * RADIUS + 1) * FEATURES) }
        biases = row(HIDDEN)
        output = row(HIDDEN)
        bias = data.getFloat()
        require(!data.hasRemaining()) { "Unexpected bar model size" }
    }

    fun refine(
        logits: BeatThisLogits,
        beats: List<Double>,
        bars: List<Double>,
    ): List<Double> {
        if (beats.size < RADIUS || bars.isEmpty()) return bars
        val frames = DoubleArray(beats.size) { beats[it] * 50 }
        val gaps = DoubleArray(beats.lastIndex) { frames[it + 1] - frames[it] }
        val sorted = gaps.sortedArray()
        val period = (sorted[sorted.lastIndex / 2] + sorted[sorted.size / 2]) / 2

        fun gap(index: Int) = if (index in gaps.indices) (gaps[index] / period - 1).coerceIn(-1.0, 1.0).toFloat() else 0f

        // Pad the missing neighbors at either end with zeros, as in training.
        val inputs = FloatArray((beats.size + 2 * RADIUS) * FEATURES)
        for (i in beats.indices) {
            val frame = frames[i].roundToInt()
            val nearby = maxOf(0, frame - 3)..minOf(logits.downbeat.lastIndex, frame + 3)
            val offset = (i + RADIUS) * FEATURES
            inputs[offset] = nearby.maxOf { logits.downbeat[it] }.coerceIn(-8f, 8f) / 4
            inputs[offset + 1] = logits.beat[frame].coerceIn(0f, 8f) / 4
            inputs[offset + 2] = if (beats[i] in bars) 1f else 0f
            inputs[offset + 3] = gap(i - 1)
            inputs[offset + 4] = gap(i)
        }
        val proposed = beats.filterIndexed { i, _ -> score(inputs, i * FEATURES) > 0 }
        // Keep ambiguous meters intact. The original and proposed bar sets must agree at F1 >= 0.90.
        val matches = proposed.count { it in bars }
        return if (20 * matches >= 9 * (bars.size + proposed.size)) proposed else bars
    }

    private fun score(
        inputs: FloatArray,
        start: Int,
    ): Float {
        var result = bias
        for (row in weights.indices) {
            val w = weights[row]
            var sum = biases[row]
            for (i in w.indices) sum += inputs[start + i] * w[i]
            result += maxOf(0f, sum) * output[row]
        }
        return result
    }
}
