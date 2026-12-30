package com.metrolist.android.widget

internal fun turntableWidgetPadding(
    width: Int,
    height: Int,
): Pair<Float, Float> {
    val side = minOf(width, height)
    return 4 + (width - side) / 2f to 4 + (height - side) / 2f
}

/** The width and height left inside [turntableWidgetPadding], shared by the turntable and expressive widgets. */
internal fun squareWidgetContentSize(
    width: Int,
    height: Int,
): Int = (minOf(width, height) - 8).coerceAtLeast(0)

// The expressive widget's square holds two equal rows with an 8dp gap.
// Icons keep the 160dp preview's proportions, a 34dp play and 28dp skip icon in 72dp rows, at every launcher size.
internal fun expressiveRowHeight(contentSize: Int): Float = ((contentSize - 8) / 2f).coerceAtLeast(0f)

internal fun expressivePlayPadding(contentSize: Int): Float = expressiveRowHeight(contentSize) * (1f - 34f / 72f) / 2f

/** The side of the square each of the [buttons] in the lower row is drawn in. */
internal fun expressiveButtonSize(
    contentSize: Int,
    buttons: Int,
    groups: Int,
): Float {
    val available = contentSize - BUTTON_GAP_DP * (groups - 1).coerceAtLeast(0)
    return minOf(expressiveRowHeight(contentSize), available.coerceAtLeast(0).toFloat() / buttons.coerceAtLeast(1))
}

internal fun expressiveButtonPadding(buttonSize: Float): Float = buttonSize * (1f - 28f / 72f) / 2f
