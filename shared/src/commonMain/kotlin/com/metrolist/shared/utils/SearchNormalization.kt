package com.metrolist.shared.utils

internal expect fun decomposeCanonical(text: String): String

internal expect fun composeCanonical(text: String): String

fun String.normalizeForSearch(): String {
    if (isEmpty()) return this
    if (all { it.code < 128 }) return lowercase()
    val stripped =
        buildString(length) {
            for (ch in decomposeCanonical(this@normalizeForSearch)) {
                if (ch.category != CharCategory.NON_SPACING_MARK) {
                    append(ch.uppercaseChar().lowercaseChar())
                }
            }
        }
    return composeCanonical(stripped)
}

fun String.containsNormalized(normalizedQuery: String): Boolean =
    normalizedQuery.isEmpty() || normalizeForSearch().contains(normalizedQuery)
