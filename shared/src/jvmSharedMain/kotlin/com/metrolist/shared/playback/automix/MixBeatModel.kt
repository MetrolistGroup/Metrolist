package com.metrolist.shared.playback.automix

import org.metrolist.beatweave.learned.BeatThisBackend
import org.metrolist.beatweave.learned.BeatThisLogits
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One block of 20 ms frames. Training used blocks of this length, with silence after the end of a song. */
private const val FRAMES = 1500
private const val BINS = 128

/** Attention sees four frames as one token, so its cost falls sixteenfold. */
private const val STEP = 4
private const val TOKENS = FRAMES / STEP
private const val MAGIC = 0x4d424d31

private typealias Rows = Array<FloatArray>

/**
 * Metrolist's beat and downbeat model. `docs/mix-model.md` describes the layers, the training and the file format.
 *
 * A row holds one feature over time, and every layer adds up scaled rows. ART and HotSpot turn those loops into SIMD, but
 * only while all arrays in a loop share one index. Calls must not overlap.
 */
internal class MixBeatModel(
    file: ByteArray,
    override val modelId: String,
) : BeatThisBackend {
    private val data = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).also { require(it.getInt() == MAGIC) { "Unknown model" } }
    private val channels = IntArray(3) { data.getInt() }
    private val features = data.getInt()
    private val width = data.getInt()
    private val heads = data.getInt()
    private val hidden = data.getInt()
    private val headWidth = width / heads

    private val blocks: List<Block>
    private val inputScale = floats(BINS)
    private val inputShift = floats(BINS)
    private val stem = Matrix(channels[0], 9)
    private val bands1 = Matrix(channels[0], 9)
    private val mix1 = Matrix(channels[1], channels[0])
    private val bands2 = Matrix(channels[1], 9)
    private val mix2 = Matrix(channels[2], channels[1])
    private val frame = Matrix(features, channels[2] * BINS / 8)
    private val down = Matrix(width, features * STEP)

    init {
        blocks = List(data.getInt()) { Block() }
    }

    private val upGain = floats(width)
    private val up = Matrix(features * STEP, width)
    private val smooth = Matrix(features, 7)
    private val combine = Matrix(features, features)
    private val output = Matrix(2, features)

    private val cosines = rotation(::cos)
    private val sines = rotation(::sin)

    init {
        require(!data.hasRemaining()) { "Unexpected model size" }
    }

    private fun floats(count: Int) = FloatArray(count) { data.getFloat() }

    /** Int8 weights with one scale per row, then the biases. */
    private inner class Matrix(
        rows: Int,
        columns: Int,
        biased: Boolean = true,
    ) {
        val weights: Rows
        val bias: FloatArray

        init {
            val scale = floats(rows)
            weights = Array(rows) { row -> FloatArray(columns) { data.get() * scale[row] } }
            bias = if (biased) floats(rows) else FloatArray(rows)
        }

        fun row(
            index: Int,
            input: Rows,
        ) = FloatArray(input[0].size).also {
            if (bias[index] != 0f) it.fill(bias[index])
            it.addScaled(input, weights[index])
        }

        fun apply(input: Rows): Rows = Array(weights.size) { row(it, input) }
    }

    private inner class Block {
        val attentionGain = floats(width)
        val feedGain = floats(width)
        val query = Matrix(width, width, biased = false)
        val key = Matrix(width, width, biased = false)
        val value = Matrix(width, width, biased = false)
        val merge = Matrix(width, width, biased = false)
        val expand = Matrix(hidden, width)
        val contract = Matrix(width, hidden)

        fun apply(tokens: Rows) {
            val attended = attend(normalized(tokens, attentionGain))
            for (row in tokens.indices) tokens[row].addScaled(attended, merge.weights[row])
            val fed = expand.apply(normalized(tokens, feedGain)).rectify()
            for (row in tokens.indices) {
                tokens[row].addAll(contract.bias[row])
                tokens[row].addScaled(fed, contract.weights[row])
            }
        }

        private fun attend(input: Rows): Rows {
            val queries = query.apply(input).also(::rotate)
            val keys = key.apply(input).also(::rotate)
            val values = value.apply(input)
            val result = Array(width) { FloatArray(TOKENS) }
            val scale = 1 / sqrt(headWidth.toFloat())
            val scores = FloatArray(TOKENS)
            val weights = FloatArray(headWidth)
            val mixed = FloatArray(headWidth)
            for (head in 0 until heads) {
                val first = head * headWidth
                val headKeys = keys.copyOfRange(first, first + headWidth)
                val headValues = Array(TOKENS) { token -> FloatArray(headWidth) { values[first + it][token] } }
                for (token in 0 until TOKENS) {
                    for (i in 0 until headWidth) weights[i] = queries[first + i][token] * scale
                    scores.fill(0f)
                    scores.addScaled(headKeys, weights)
                    softmax(scores)
                    mixed.fill(0f)
                    mixed.addScaled(headValues, scores)
                    for (i in 0 until headWidth) result[first + i][token] = mixed[i]
                }
            }
            return result
        }
    }

    private fun rotation(wave: (Double) -> Double): Rows {
        val half = headWidth / 2
        return Array(half) { i ->
            val rate = 100.0.pow(-i.toDouble() / half)
            FloatArray(TOKENS) { wave(it * rate).toFloat() }
        }
    }

    /** Rotary positions: each head turns its first and second half against each other. */
    private fun rotate(rows: Rows) {
        val half = headWidth / 2
        for (row in rows.indices) {
            if (row % headWidth >= half) continue
            val a = rows[row]
            val b = rows[row + half]
            val cosine = cosines[row % headWidth]
            val sine = sines[row % headWidth]
            for (i in 0 until TOKENS) {
                val x = a[i]
                val y = b[i]
                a[i] = x * cosine[i] - y * sine[i]
                b[i] = x * sine[i] + y * cosine[i]
            }
        }
    }

    @Synchronized
    override fun infer(
        logMel: FloatArray,
        frames: Int,
    ): BeatThisLogits {
        require(frames in 1..FRAMES && logMel.size == frames * BINS)
        val spectrum =
            Array(BINS) { bin ->
                FloatArray(FRAMES) { (if (it < frames) logMel[it * BINS + bin] else 0f) * inputScale[bin] + inputShift[bin] }
            }
        // Each of these layers halves the number of bands.
        val edges = Array(channels[0]) { halveBands(spectrum, stem, it) }
        val low = mixChannels(Array(channels[0]) { halveBands(edges[it], bands1, it) }, mix1)
        val high = mixChannels(Array(channels[1]) { halveBands(low[it], bands2, it) }, mix2)
        val local = frame.apply(high.flatten().toTypedArray()).rectify()

        val tokens = down.apply(Array(features * STEP) { row -> FloatArray(TOKENS) { local[row % features][it * STEP + row / features] } })
        blocks.forEach { it.apply(tokens) }
        val context = up.apply(normalized(tokens, upGain))
        for (row in context.indices) {
            val target = local[row % features]
            for (i in 0 until TOKENS) target[i * STEP + row / features] += context[row][i]
        }

        val smoothed =
            Array(features) { row ->
                FloatArray(FRAMES).also {
                    it.fill(smooth.bias[row])
                    it.addScaled(Array(7) { shift -> local[row].shifted(shift - 3) }, smooth.weights[row])
                }
            }.rectify()
        for (row in 0 until features) {
            local[row].addAll(combine.bias[row])
            local[row].addScaled(smoothed, combine.weights[row])
        }
        val (beats, downbeats) = output.apply(local.rectify())
        // Every downbeat is also a beat.
        for (i in 0 until FRAMES) beats[i] += downbeats[i]
        return BeatThisLogits(beats.copyOf(frames), downbeats.copyOf(frames))
    }

    /** A 3x3 convolution over time and every second band, with a rectifier. */
    private fun halveBands(
        input: Rows,
        kernel: Matrix,
        channel: Int,
    ): Rows {
        val silence = FloatArray(FRAMES)
        val shifted = Array(3) { shift -> Array(input.size) { if (shift == 1) input[it] else input[it].shifted(shift - 1) } }
        return Array(input.size / 2) { band ->
            FloatArray(FRAMES).also {
                it.fill(kernel.bias[channel])
                it.addScaled(Array(9) { i -> shifted[i / 3].getOrElse(2 * band + i % 3 - 1) { silence } }, kernel.weights[channel])
            }
        }.rectify()
    }

    private fun mixChannels(
        input: Array<Rows>,
        matrix: Matrix,
    ): Array<Rows> {
        val bands = Array(input[0].size) { band -> Array(input.size) { input[it][band] } }
        return Array(matrix.weights.size) { row -> Array(bands.size) { matrix.row(row, bands[it]) }.rectify() }
    }
}

private fun FloatArray.shifted(by: Int): FloatArray {
    val result = FloatArray(size)
    copyInto(result, maxOf(0, -by), maxOf(0, by), size - maxOf(0, -by))
    return result
}

private fun FloatArray.addAll(value: Float) {
    for (i in indices) this[i] += value
}

/** Adds every row of [input] times its weight, four at a time to save loads and stores. */
private fun FloatArray.addScaled(
    input: Rows,
    weights: FloatArray,
) {
    var row = 0
    while (row + 4 <= weights.size) {
        addFour(input[row], input[row + 1], input[row + 2], input[row + 3], weights, row)
        row += 4
    }
    while (row < weights.size) {
        val source = input[row]
        val weight = weights[row]
        for (i in indices) this[i] += source[i] * weight
        row++
    }
}

private fun FloatArray.addFour(
    a: FloatArray,
    b: FloatArray,
    c: FloatArray,
    d: FloatArray,
    weights: FloatArray,
    first: Int,
) {
    val e = weights[first]
    val f = weights[first + 1]
    val g = weights[first + 2]
    val h = weights[first + 3]
    for (i in indices) this[i] = this[i] + a[i] * e + b[i] * f + c[i] * g + d[i] * h
}

private fun Rows.rectify(): Rows {
    for (row in this) {
        for (i in row.indices) row[i] = maxOf(row[i], 0f)
    }
    return this
}

/** Scales each token to unit mean square, then each feature by its gain. */
private fun normalized(
    rows: Rows,
    gains: FloatArray,
): Rows {
    val scale = FloatArray(rows[0].size)
    for (row in rows) {
        for (i in scale.indices) scale[i] += row[i] * row[i]
    }
    for (i in scale.indices) scale[i] = 1 / sqrt(scale[i] / rows.size + 1e-6f)
    return Array(rows.size) {
        val row = rows[it]
        val gain = gains[it]
        val result = FloatArray(row.size)
        for (i in result.indices) result[i] = row[i] * scale[i] * gain
        result
    }
}

private fun softmax(values: FloatArray) {
    var highest = Float.NEGATIVE_INFINITY
    for (value in values) if (value > highest) highest = value
    var sum = 0f
    for (i in values.indices) {
        val value = expNegative(values[i] - highest)
        values[i] = value
        sum += value
    }
    val scale = 1 / sum
    for (i in values.indices) values[i] *= scale
}

/** e^[x] for x <= 0, within 0.02%. Attention takes 2.8 million of these per block, too many for the exact function. */
private fun expNegative(x: Float): Float {
    val power = x * 1.442695f
    if (power < -30f) return 0f
    val whole = power.toInt() - 1
    val rest = power - whole
    return Float.fromBits((whole + 127) shl 23) * (0.99992508f + rest * (0.69583354f + rest * (0.22606716f + rest * 0.078024523f)))
}
