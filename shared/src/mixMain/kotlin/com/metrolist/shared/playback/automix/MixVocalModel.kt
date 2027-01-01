package com.metrolist.shared.playback.automix

import org.metrolist.beatweave.learned.BeatThisFrontend.Companion.BINS
import kotlin.math.exp

private const val WIDTH = 64
internal const val VOCAL_POOL = 5
private const val STEPS = CHUNK / VOCAL_POOL

/** The two spectrogram convolutions and the temporal network in the Downbeat vocals.mbm file. */
internal class MixVocalModel(
    file: ByteArray,
) {
    private val reader = ModelReader(file)

    init {
        require(reader.getInt() == 0x3156564d && reader.getInt() == WIDTH && reader.getInt() == 8)
    }

    private inner class Layer(
        rows: Int,
        columns: Int,
    ) {
        private val scales = FloatArray(rows) { reader.getFloat() }
        private val bias = FloatArray(rows) { reader.getFloat() }
        private val weights = Array(rows) { row -> FloatArray(columns) { reader.get() * scales[row] } }

        fun apply(
            input: Rows,
            output: Rows,
            residual: Rows? = null,
        ) {
            for (row in output.indices) {
                val dest = output[row]
                if (residual == null) {
                    dest.fill(bias[row])
                } else {
                    val source = residual[row]
                    for (i in dest.indices) dest[i] = source[i] + bias[row]
                }
            }
            output.addProduct(weights, input)
        }
    }

    private val first = Layer(12, 3 * 7)
    private val second = Layer(24, 12 * 3 * 5)
    private val projection = Layer(WIDTH, 24 * 14)
    private val blocks = Array(8) { Layer(WIDTH, WIDTH * 3) }
    private val head = Layer(1, WIDTH)

    init {
        require(!reader.hasRemaining())
    }

    /** Gather the adjacent frames and bands for one frequency position. Padding is silence. */
    private fun gather(
        input: Rows,
        bands: Int,
        kernel: Int,
        band: Int,
        patch: Rows,
    ) {
        for (i in patch.indices) {
            val frequency = 3 * band - 1 + i % kernel
            if (frequency !in 0 until bands) {
                patch[i].fill(0f)
            } else {
                val channel = i / (3 * kernel)
                input[channel * bands + frequency].shift(i / kernel % 3 - 1, patch[i])
            }
        }
    }

    fun infer(
        mel: FloatArray,
        checkCancelled: () -> Unit,
    ): FloatArray {
        require(mel.size <= CHUNK * BINS && mel.size % BINS == 0)
        val input = Array(BINS) { FloatArray(CHUNK) }
        for (frame in 0 until mel.size / BINS) {
            for (band in 0 until BINS) input[band][frame] = mel[frame * BINS + band]
        }
        val patch = Array(3 * 7) { FloatArray(CHUNK) }
        val features = Array(12) { FloatArray(CHUNK) }
        val pooled = Array(12 * 42) { FloatArray(STEPS) }
        for (band in 0 until 42) {
            if (band % 8 == 0) checkCancelled()
            gather(input, BINS, 7, band, patch)
            first.apply(patch, features)
            for (channel in features.indices) {
                val values = features[channel]
                val output = pooled[channel * 42 + band]
                for (i in output.indices) {
                    var peak = 0f
                    for (k in 0 until VOCAL_POOL) peak = maxOf(peak, values[i * VOCAL_POOL + k])
                    output[i] = peak
                }
            }
        }
        val context = Array(12 * 3 * 5) { FloatArray(STEPS) }
        val bands = Array(24 * 14) { FloatArray(STEPS) }
        for (band in 0 until 14) {
            gather(pooled, 42, 5, band, context)
            second.apply(context, Array(24) { bands[it * 14 + band] })
        }
        bands.rectify()
        var hidden = Array(WIDTH) { FloatArray(STEPS) }
        var next = Array(WIDTH) { FloatArray(STEPS) }
        projection.apply(bands, hidden)
        hidden.rectify()
        val nearby = Array(WIDTH * 3) { FloatArray(STEPS) }
        for ((index, block) in blocks.withIndex()) {
            checkCancelled()
            val dilation = 1 shl (index % 4)
            for (channel in hidden.indices) {
                for (tap in 0..2) hidden[channel].shift((tap - 1) * dilation, nearby[channel * 3 + tap])
            }
            block.apply(nearby, next, hidden)
            next.rectify()
            val previous = hidden
            hidden = next
            next = previous
        }
        val result = FloatArray(STEPS)
        head.apply(hidden, arrayOf(result))
        for (i in result.indices) result[i] = 1f / (1f + exp(-result[i]))
        return result
    }
}
