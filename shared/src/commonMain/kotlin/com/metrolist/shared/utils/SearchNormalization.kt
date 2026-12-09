package com.metrolist.shared.utils

internal expect fun decomposeCanonical(text: String): String

internal expect fun composeCanonical(text: String): String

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
