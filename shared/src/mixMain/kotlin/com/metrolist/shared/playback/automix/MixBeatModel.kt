package com.metrolist.shared.playback.automix

import org.metrolist.beatweave.learned.BeatThisBackend
import org.metrolist.beatweave.learned.BeatThisLogits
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

/** Phones have about 32 KB of fast cache. Sums over tiles of this size stay in it. */
private const val TILE_COLUMNS = 128
private const val TILE_ROWS = 48

/** How many tokens one round of attention handles. */
private const val ROUND = 25

internal typealias Rows = Array<FloatArray>

/** Reuses arrays between layers. New ones for every layer kept the garbage collector busy for a fifth of the analysis. */
private class Arena(
    private val length: Int,
) {
    private val arrays = ArrayList<FloatArray>()
    private var used = 0

    /** Rows with leftover contents, valid until the enclosing [temporary] ends. */
    fun rows(count: Int): Rows =
        Array(count) {
            if (used == arrays.size) arrays += FloatArray(length)
            arrays[used++]
        }

    inline fun temporary(block: () -> Unit) {
        val mark = used
        block()
        used = mark
    }
}

/**
 * Metrolist's beat and downbeat model. `docs/mix-model.md` describes the layers, the training and the file format.
 *
 * A row holds one feature over time, and every layer adds up scaled rows. ART and HotSpot turn those loops into SIMD, but
 * only while all arrays in a loop share one index. The working memory of about 12 MB lives as long as the model, which is
 * why each analysis loads its own.
 */
internal class MixBeatModel(
    file: ByteArray,
    override val modelId: String,
) : BeatThisBackend {
    private val data = ModelReader(file).also { require(it.getInt() == MAGIC) { "Unknown model" } }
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

    private val frameRows = Arena(FRAMES)
    private val tokenRows = Arena(TOKENS)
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

        fun apply(
            input: Rows,
            output: Rows,
        ) {
            for (row in output.indices) output[row].fill(bias[row])
            output.addProduct(weights, input)
        }

        /** One row of the output, for layers whose rows have different inputs. */
        fun applyRow(
            row: Int,
            input: Rows,
            output: FloatArray,
        ) {
            output.fill(bias[row])
            arrayOf(output).addProduct(arrayOf(weights[row]), input)
        }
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
            tokenRows.temporary {
                val attended = tokenRows.rows(width)
                attend(normalized(tokens, attentionGain), attended)
                tokens.addProduct(merge.weights, attended)
            }
            tokenRows.temporary {
                val fed = tokenRows.rows(hidden)
                expand.apply(normalized(tokens, feedGain), fed)
                fed.rectify()
                for (row in tokens.indices) tokens[row].addAll(contract.bias[row])
                tokens.addProduct(contract.weights, fed)
            }
        }

        private fun attend(
            input: Rows,
            result: Rows,
        ) {
            val queries = tokenRows.rows(width)
            val keys = tokenRows.rows(width)
            val values = tokenRows.rows(width)
            query.apply(input, queries)
            key.apply(input, keys)
            value.apply(input, values)
            rotate(queries)
            rotate(keys)
            val scale = 1 / sqrt(headWidth.toFloat())
            val scores = tokenRows.rows(ROUND)
            val weights = Array(ROUND) { FloatArray(headWidth) }
            val mixed = Array(ROUND) { FloatArray(headWidth) }
            val headValues = Array(TOKENS) { FloatArray(headWidth) }
            for (head in 0 until heads) {
                val first = head * headWidth
                val headKeys = keys.copyOfRange(first, first + headWidth)
                for (token in 0 until TOKENS) {
                    for (i in 0 until headWidth) headValues[token][i] = values[first + i][token]
                }
                for (start in 0 until TOKENS step ROUND) {
                    for (token in 0 until ROUND) {
                        for (i in 0 until headWidth) weights[token][i] = queries[first + i][start + token] * scale
                        scores[token].fill(0f)
                        mixed[token].fill(0f)
                    }
                    scores.addProduct(weights, headKeys)
                    scores.forEach(::softmax)
                    mixed.addProduct(scores, headValues)
                    for (token in 0 until ROUND) {
                        for (i in 0 until headWidth) result[first + i][start + token] = mixed[token][i]
                    }
                }
            }
        }

        private fun normalized(
            rows: Rows,
            gains: FloatArray,
        ) = tokenRows.rows(width).also { normalize(rows, gains, it) }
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

    override fun infer(
        logMel: FloatArray,
        frames: Int,
    ): BeatThisLogits {
        require(frames in 1..FRAMES && logMel.size == frames * BINS)
        val beats = FloatArray(FRAMES)
        val downbeats = FloatArray(FRAMES)
        frameRows.temporary {
            val local = frameRows.rows(features)
            frameRows.temporary {
                val high = frameRows.rows(channels[2] * BINS / 8)
                foldBands(logMel, frames, high)
                frame.apply(high, local)
                local.rectify()
            }
            addContext(local)
            frameRows.temporary {
                val smoothed = frameRows.rows(features)
                val nearby = frameRows.rows(7)
                for (row in 0 until features) {
                    for (shift in nearby.indices) local[row].shift(shift - 3, nearby[shift])
                    smooth.applyRow(row, nearby, smoothed[row])
                }
                smoothed.rectify()
                for (row in 0 until features) local[row].addAll(combine.bias[row])
                local.addProduct(combine.weights, smoothed)
            }
            local.rectify()
            output.apply(local, arrayOf(beats, downbeats))
        }
        // Every downbeat is also a beat.
        for (i in 0 until FRAMES) beats[i] += downbeats[i]
        return BeatThisLogits(beats.copyOf(frames), downbeats.copyOf(frames))
    }

    /** Three layers that each halve the number of bands. [output] holds the bands of one channel after another. */
    private fun foldBands(
        logMel: FloatArray,
        frames: Int,
        output: Rows,
    ) {
        val low = frameRows.rows(channels[1] * BINS / 4)
        frameRows.temporary {
            val folded = frameRows.rows(channels[0] * BINS / 4)
            val spectrum = frameRows.rows(BINS)
            for (bin in 0 until BINS) {
                val row = spectrum[bin]
                row.fill(inputShift[bin])
                for (i in 0 until frames) row[i] += logMel[i * BINS + bin] * inputScale[bin]
            }
            val shifted = shifts(spectrum)
            val edges = frameRows.rows(BINS / 2)
            for (channel in 0 until channels[0]) {
                halveBands(shifted, stem, channel, edges)
                frameRows.temporary { halveBands(shifts(edges), bands1, channel, folded.channel(channel, BINS / 4)) }
            }
            mixChannels(folded, mix1, low)
        }
        frameRows.temporary {
            val folded = frameRows.rows(channels[1] * BINS / 8)
            for (channel in 0 until channels[1]) {
                frameRows.temporary {
                    halveBands(shifts(low.channel(channel, BINS / 4)), bands2, channel, folded.channel(channel, BINS / 8))
                }
            }
            mixChannels(folded, mix2, output)
        }
    }

    /** The transformer: what the whole block says about each frame, on top of the frame's surroundings. */
    private fun addContext(local: Rows) =
        tokenRows.temporary {
            val tokens = tokenRows.rows(width)
            val context = tokenRows.rows(features * STEP)
            for (row in context.indices) {
                for (i in 0 until TOKENS) context[row][i] = local[row % features][i * STEP + row / features]
            }
            down.apply(context, tokens)
            blocks.forEach { it.apply(tokens) }
            tokenRows.temporary {
                val normal = tokenRows.rows(width)
                normalize(tokens, upGain, normal)
                up.apply(normal, context)
            }
            for (row in context.indices) {
                val target = local[row % features]
                for (i in 0 until TOKENS) target[i * STEP + row / features] += context[row][i]
            }
        }

    /** [input] one frame earlier, in place and one frame later. */
    private fun shifts(input: Rows): Array<Rows> {
        val before = frameRows.rows(input.size)
        val after = frameRows.rows(input.size)
        for (row in input.indices) {
            input[row].shift(-1, before[row])
            input[row].shift(1, after[row])
        }
        return arrayOf(before, input, after)
    }

    /** A 3x3 convolution over time and every second band, with a rectifier. */
    private fun halveBands(
        shifted: Array<Rows>,
        kernel: Matrix,
        channel: Int,
        output: Rows,
    ) {
        for (band in output.indices) {
            kernel.applyRow(channel, Array(9) { i -> shifted[i / 3].getOrElse(2 * band + i % 3 - 1) { silence } }, output[band])
        }
        output.rectify()
    }

    private fun mixChannels(
        input: Rows,
        matrix: Matrix,
        output: Rows,
    ) {
        val bands = output.size / matrix.weights.size
        for (band in 0 until bands) {
            matrix.apply(
                Array(input.size / bands) { input[it * bands + band] },
                Array(matrix.weights.size) { output[it * bands + band] },
            )
        }
        output.rectify()
    }
}

private val silence = FloatArray(FRAMES)

private fun Rows.channel(
    index: Int,
    bands: Int,
) = copyOfRange(index * bands, (index + 1) * bands)

internal fun FloatArray.shift(
    by: Int,
    output: FloatArray,
) {
    output.fill(0f)
    copyInto(output, maxOf(0, -by), maxOf(0, by), size - maxOf(0, -by))
}

private fun FloatArray.addAll(value: Float) {
    for (i in indices) this[i] += value
}

/** Adds every row of [input], scaled by [weights], to each row. */
internal fun Rows.addProduct(
    weights: Rows,
    input: Rows,
) {
    val columns = this[0].size
    for (firstRow in input.indices step TILE_ROWS) {
        val rows = minOf(firstRow + TILE_ROWS, input.size)
        for (from in 0 until columns step TILE_COLUMNS) {
            val to = minOf(from + TILE_COLUMNS, columns)
            for (row in indices) this[row].addScaled(input, weights[row], firstRow, rows, from, to)
        }
    }
}

/** Takes four rows at a time to save loads and stores. */
private fun FloatArray.addScaled(
    input: Rows,
    weights: FloatArray,
    firstRow: Int,
    rows: Int,
    from: Int,
    to: Int,
) {
    var row = firstRow
    while (row + 4 <= rows) {
        val a = input[row]
        val b = input[row + 1]
        val c = input[row + 2]
        val d = input[row + 3]
        val e = weights[row]
        val f = weights[row + 1]
        val g = weights[row + 2]
        val h = weights[row + 3]
        for (i in from until to) this[i] = this[i] + a[i] * e + b[i] * f + c[i] * g + d[i] * h
        row += 4
    }
    while (row < rows) {
        val source = input[row]
        val weight = weights[row]
        for (i in from until to) this[i] += source[i] * weight
        row++
    }
}

internal fun Rows.rectify() {
    for (row in this) {
        for (i in row.indices) row[i] = maxOf(row[i], 0f)
    }
}

/** Scales each token to unit mean square, then each feature by its gain. */
private fun normalize(
    rows: Rows,
    gains: FloatArray,
    output: Rows,
) {
    val scale = FloatArray(rows[0].size)
    for (row in rows) {
        for (i in scale.indices) scale[i] += row[i] * row[i]
    }
    for (i in scale.indices) scale[i] = 1 / sqrt(scale[i] / rows.size + 1e-6f)
    for (row in rows.indices) {
        val source = rows[row]
        val target = output[row]
        val gain = gains[row]
        for (i in scale.indices) target[i] = source[i] * scale[i] * gain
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

internal class ModelReader(
    private val bytes: ByteArray,
) {
    private var offset = 0

    fun get() = bytes[offset++]

    fun getInt(): Int =
        (get().toInt() and 255) or ((get().toInt() and 255) shl 8) or
            ((get().toInt() and 255) shl 16) or (get().toInt() shl 24)

    fun getFloat() = Float.fromBits(getInt())

    fun hasRemaining() = offset != bytes.size
}
