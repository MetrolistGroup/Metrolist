package com.metrolist.shared.utils

internal expect fun decomposeCanonical(text: String): String

internal expect fun composeCanonical(text: String): String

internal class NormalizedSearchText(
    val text: String,
    val sourceStarts: IntArray,
    val sourceEnds: IntArray,
)

fun String.normalizeForSearch(): String {
    if (isEmpty()) return this
    if (all { it.code < 128 }) return lowercase()
    val decomposed = decomposeCanonical(this)
    val stripped =
        buildString(decomposed.length) {
            appendFoldedWithoutMarks(decomposed)
        }
    return composeCanonical(stripped)
}

internal fun String.normalizeForSearchWithSourceRanges(): NormalizedSearchText {
    if (isEmpty()) return NormalizedSearchText(this, IntArray(0), IntArray(0))
    if (all { it.code < 128 }) {
        return NormalizedSearchText(
            text = lowercase(),
            sourceStarts = IntArray(length) { it },
            sourceEnds = IntArray(length) { it + 1 },
        )
    }

    val stripped = StringBuilder(length)
    val strippedStarts = ArrayList<Int>(length)
    val strippedEnds = ArrayList<Int>(length)
    val chunkBuffer = StringBuilder()

    var i = 0
    while (i < length) {
        val chunkStart = i
        i += codePointLengthAt(this, i)
        while (i < length && codePointLengthAt(this, i) == 1 && isCombiningMark(this[i])) {
            i++
        }
        val chunkEnd = i
        chunkBuffer.clear()
        chunkBuffer.appendFoldedWithoutMarks(decomposeCanonical(substring(chunkStart, chunkEnd)))
        for (k in 0 until chunkBuffer.length) {
            stripped.append(chunkBuffer[k])
            strippedStarts.add(chunkStart)
            strippedEnds.add(chunkEnd)
        }
    }

    val strippedText = stripped.toString()
    val composed = composeCanonical(strippedText)
    if (composed == strippedText) {
        return NormalizedSearchText(
            text = composed,
            sourceStarts = strippedStarts.toIntArray(),
            sourceEnds = strippedEnds.toIntArray(),
        )
    }

    val composedStarts = IntArray(composed.length)
    val composedEnds = IntArray(composed.length)
    var fi = 0
    var si = 0
    while (fi < composed.length) {
        val fLen = codePointLengthAt(composed, fi)
        val consumed =
            if (
                si + fLen <= strippedText.length &&
                composed.regionMatches(fi, strippedText, si, fLen)
            ) {
                fLen
            } else {
                val decomposedUnit = decomposeCanonical(composed.substring(fi, fi + fLen))
                if (
                    decomposedUnit.isNotEmpty() &&
                    si + decomposedUnit.length <= strippedText.length &&
                    strippedText.regionMatches(si, decomposedUnit, 0, decomposedUnit.length)
                ) {
                    decomposedUnit.length
                } else {
                    minOf(fLen, strippedText.length - si)
                }
            }
        val safeStartIndex = si.coerceAtMost(strippedStarts.lastIndex)
        val safeEndIndex = (si + consumed - 1).coerceIn(safeStartIndex, strippedEnds.lastIndex)
        val start = strippedStarts[safeStartIndex]
        val end = strippedEnds[safeEndIndex]
        for (offset in 0 until fLen) {
            composedStarts[fi + offset] = start
            composedEnds[fi + offset] = end
        }
        fi += fLen
        si += consumed
    }
    return NormalizedSearchText(composed, composedStarts, composedEnds)
}

fun String.containsNormalized(normalizedQuery: String): Boolean =
    normalizedQuery.isEmpty() || normalizeForSearch().contains(normalizedQuery)

private fun StringBuilder.appendFoldedWithoutMarks(decomposed: String) {
    var i = 0
    while (i < decomposed.length) {
        val len = codePointLengthAt(decomposed, i)
        if (len == 2) {
            append(decomposed.substring(i, i + 2).uppercase().lowercase())
        } else {
            val ch = decomposed[i]
            if (ch.category != CharCategory.NON_SPACING_MARK) {
                append(ch.uppercaseChar().lowercaseChar())
            }
        }
        i += len
    }
}

private fun codePointLengthAt(
    text: String,
    index: Int,
): Int =
    if (
        text[index].isHighSurrogate() &&
        index + 1 < text.length &&
        text[index + 1].isLowSurrogate()
    ) {
        2
    } else {
        1
    }

private fun isCombiningMark(ch: Char): Boolean =
    ch.category == CharCategory.NON_SPACING_MARK ||
        ch.category == CharCategory.COMBINING_SPACING_MARK ||
        ch.category == CharCategory.ENCLOSING_MARK
