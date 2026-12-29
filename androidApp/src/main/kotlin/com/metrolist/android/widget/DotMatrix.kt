package com.metrolist.android.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.text.Normalizer
import java.util.Locale
import kotlin.math.sqrt

private const val GLYPH_ROWS = 7
private const val GLYPH_COLUMNS = 5
private const val LINE_GAP_ROWS = 3
private const val SPACE_COLUMNS = 3
private const val DOT_FILL = 0.42f

// Each glyph is seven rows of five bits, most significant bit on the left.
private val GLYPHS: Map<Char, IntArray> =
    """
    A 0E 11 11 1F 11 11 11|B 1E 11 11 1E 11 11 1E|C 0E 11 10 10 10 11 0E|D 1E 11 11 11 11 11 1E|E 1F 10 10 1E 10 10 1F
    F 1F 10 10 1E 10 10 10|G 0E 11 10 17 11 11 0F|H 11 11 11 1F 11 11 11|I 0E 04 04 04 04 04 0E|J 07 02 02 02 02 12 0C
    K 11 12 14 18 14 12 11|L 10 10 10 10 10 10 1F|M 11 1B 15 15 11 11 11|N 11 11 19 15 13 11 11|O 0E 11 11 11 11 11 0E
    P 1E 11 11 1E 10 10 10|Q 0E 11 11 11 15 12 0D|R 1E 11 11 1E 14 12 11|S 0F 10 10 0E 01 01 1E|T 1F 04 04 04 04 04 04
    U 11 11 11 11 11 11 0E|V 11 11 11 11 11 0A 04|W 11 11 11 15 15 15 0A|X 11 11 0A 04 0A 11 11|Y 11 11 11 0A 04 04 04
    Z 1F 01 02 04 08 10 1F|0 0E 11 13 15 19 11 0E|1 04 0C 04 04 04 04 0E|2 0E 11 01 02 04 08 1F|3 1F 02 04 02 01 11 0E
    4 02 06 0A 12 1F 02 02|5 1F 10 1E 01 01 11 0E|6 06 08 10 1E 11 11 0E|7 1F 01 02 04 08 08 08|8 0E 11 11 0E 11 11 0E
    9 0E 11 11 0F 01 02 0C|. 00 00 00 00 00 0C 0C|, 00 00 00 00 0C 04 08|! 04 04 04 04 04 00 04|? 0E 11 01 02 04 00 04
    ' 04 04 08 00 00 00 00|" 0A 0A 0A 00 00 00 00|- 00 00 00 0E 00 00 00|( 02 04 08 08 08 04 02|) 08 04 02 02 02 04 08
    [ 0E 08 08 08 08 08 0E|] 0E 02 02 02 02 02 0E|/ 00 01 02 04 08 10 00|: 00 0C 0C 00 0C 0C 00|; 00 0C 0C 00 0C 04 08
    & 0C 12 14 08 15 12 0D|+ 00 04 04 1F 04 04 00|# 0A 0A 1F 0A 1F 0A 0A|* 00 04 15 0E 15 04 00|= 00 00 1F 00 1F 00 00
    % 18 19 02 04 08 13 03|$ 04 0F 14 0E 05 1E 04|_ 00 00 00 00 00 00 1F|~ 00 00 08 15 02 00 00|… 00 00 00 00 00 00 15
    """.trim()
        .split('|', '\n')
        .map { it.trim().split(' ') }
        .associate { parts -> parts.first().single() to IntArray(GLYPH_ROWS) { parts[it + 1].toInt(radix = 16) } }

private val COMBINING_MARKS = Regex("\\p{Mn}+")
private val WHITESPACE = Regex("\\s+")

private fun glyphColumns(char: Char): List<Int> {
    if (char == ' ') return List(SPACE_COLUMNS) { 0 }
    val rows = GLYPHS.getValue(char)
    val columns =
        List(GLYPH_COLUMNS) { column ->
            rows.foldIndexed(0) { row, bits, value -> bits or ((value shr (GLYPH_COLUMNS - 1 - column) and 1) shl row) }
        }
    return columns.dropWhile { it == 0 }.dropLastWhile { it == 0 }
}

private fun lineColumns(text: String): List<Int> = text.flatMap { glyphColumns(it) + 0 }.dropLast(1)

/** [text] in the capitals the dot font has, or null when it holds characters the font cannot draw. */
internal fun dotMatrixText(text: String): String? =
    Normalizer
        .normalize(text, Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .replace('’', '\'')
        .replace('‘', '\'')
        .replace('“', '"')
        .replace('”', '"')
        .replace('–', '-')
        .replace('—', '-')
        .replace(WHITESPACE, " ")
        .trim()
        .uppercase(Locale.ROOT)
        .takeIf { value -> value.isNotEmpty() && value.all { it == ' ' || it in GLYPHS } }

/** Breaks [text] at spaces into at most [maxLines] lines of [maxColumns] dots, ending in an ellipsis when it does not fit. */
private fun wrap(
    text: String,
    maxColumns: Int,
    maxLines: Int,
): List<String> {
    fun fits(value: String) = lineColumns(value).size <= maxColumns

    fun shorten(value: String): String {
        var end = value.length
        while (end > 0 && !fits(value.take(end).trimEnd() + '…')) end--
        return value.take(end).trimEnd() + '…'
    }
    val lines = mutableListOf<String>()
    var rest = text
    while (rest.isNotEmpty() && lines.size < maxLines) {
        if (fits(rest)) {
            lines += rest
            return lines
        }
        val breakAt = rest.indices.lastOrNull { rest[it] == ' ' && fits(rest.take(it)) }
        if (lines.size == maxLines - 1 || breakAt == null) {
            lines += shorten(rest)
            return lines
        }
        lines += rest.take(breakAt)
        rest = rest.drop(breakAt + 1)
    }
    return lines
}

/** Draws [text], already converted by [dotMatrixText], as dots spaced [pitch] pixels apart. */
internal fun dotMatrixBitmap(
    text: String,
    widthPx: Int,
    pitch: Float,
    maxLines: Int,
    color: Int,
): Bitmap {
    val lines = wrap(text, (widthPx / pitch).toInt().coerceAtLeast(GLYPH_COLUMNS), maxLines).map(::lineColumns)
    val rows = lines.size * GLYPH_ROWS + (lines.size - 1) * LINE_GAP_ROWS
    val output = createBitmap((lines.maxOf { it.size } * pitch).toInt().coerceAtLeast(1), (rows * pitch).toInt().coerceAtLeast(1))
    val canvas = Canvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    lines.forEachIndexed { line, columns ->
        columns.forEachIndexed { x, bits ->
            for (row in 0 until GLYPH_ROWS) {
                if (bits shr row and 1 == 0) continue
                val y = line * (GLYPH_ROWS + LINE_GAP_ROWS) + row
                canvas.drawCircle((x + 0.5f) * pitch, (y + 0.5f) * pitch, pitch * DOT_FILL, paint)
            }
        }
    }
    return output
}

/** Redraws [source] as a [dots] by [dots] grid of white dots that grow with brightness. */
internal fun halftoneArtwork(
    source: Bitmap,
    sizePx: Int,
    dots: Int,
): Bitmap {
    val side = minOf(source.width, source.height)
    val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
    // Halving twice first averages the pixels, which a single step down to the grid would skip.
    val small = square.scale(dots * 4, dots * 4).scale(dots * 2, dots * 2).scale(dots, dots)
    val pixels = IntArray(dots * dots).also { small.getPixels(it, 0, dots, 0, 0, dots, dots) }
    val brightness = pixels.map { (0.299f * Color.red(it) + 0.587f * Color.green(it) + 0.114f * Color.blue(it)) / 255f }
    val sorted = brightness.sorted()
    val dark = sorted[sorted.size / 20]
    val range = (sorted[sorted.size - 1 - sorted.size / 20] - dark).coerceAtLeast(0.15f)
    val output = createBitmap(sizePx, sizePx)
    val canvas = Canvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    val pitch = sizePx.toFloat() / dots
    brightness.forEachIndexed { index, value ->
        val level = ((value - dark) / range).coerceIn(0f, 1f)
        val radius = pitch * (0.08f + 0.40f * sqrt(level))
        canvas.drawCircle((index % dots + 0.5f) * pitch, (index / dots + 0.5f) * pitch, radius, paint)
    }
    return output
}
