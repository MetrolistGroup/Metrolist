package com.metrolist.android.widget

internal fun turntableWidgetPadding(
    width: Int,
    height: Int,
): Pair<Float, Float> {
    val side = minOf(width, height)
    return 4 + (width - side) / 2f to 4 + (height - side) / 2f
}

// The expressive widget's square holds two equal rows: 4dp insets and an 8dp gap leave (side - 16) / 2 per row.
// Icons keep the 160dp preview's proportions, a 34dp play and 28dp skip icon in 72dp rows, at every launcher size.
internal fun expressiveIconPadding(
    width: Int,
    height: Int,
): Pair<Float, Float>? {
    val row = (minOf(width, height) - 16) / 2f
    if (row <= 0f) return null
    return row * (1f - 34f / 72f) / 2f to row * (1f - 28f / 72f) / 2f
}
