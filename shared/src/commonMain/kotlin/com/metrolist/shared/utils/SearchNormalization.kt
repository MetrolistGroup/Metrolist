package com.metrolist.shared.utils

internal expect fun decomposeCanonical(text: String): String

fun String.normalizeForSearch(): String {
    if (isEmpty()) return this
    if (all { it.code < 128 }) return lowercase()
    return buildString(length) {
        for (ch in decomposeCanonical(this@normalizeForSearch.lowercase())) {
            if (ch.category != CharCategory.NON_SPACING_MARK) {
                append(if (ch == '\u03C2') '\u03C3' else ch)
            }
        }
    }
}

fun String.containsNormalized(normalizedQuery: String): Boolean =
    normalizedQuery.isEmpty() || normalizeForSearch().contains(normalizedQuery)
