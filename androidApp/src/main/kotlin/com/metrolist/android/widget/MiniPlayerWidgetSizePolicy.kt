/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import com.metrolist.shared.widget.WidgetContent
import com.metrolist.shared.widget.WidgetLayout
import kotlin.math.ceil

// Horizontal space in widget_mini_player.xml, in dp.
private const val EDGES_DP = 17
private const val ARTWORK_DP = 61
private const val BUTTON_DP = 36
private const val MIN_TEXT_DP = 74

internal data class MiniPlayerWidgetSizePolicy(
    val showArtwork: Boolean,
    val showText: Boolean,
    val showArtist: Boolean,
    val showProgress: Boolean,
    val slots: Int,
    val pillHeight: Float,
) {
    val showsOnlyButtons: Boolean get() = !showArtwork && !showText
}

/** Keeps one button at every size, then adds the artwork, the title and more buttons as the widget gets wider. */
internal fun miniPlayerWidgetSizePolicy(
    width: Int,
    height: Int,
    fontScale: Float,
    widgetLayout: WidgetLayout,
): MiniPlayerWidgetSizePolicy {
    val showArtwork = widgetLayout.shows(WidgetContent.ARTWORK) && width >= EDGES_DP + ARTWORK_DP + BUTTON_DP
    val contentWidth = width - EDGES_DP - if (showArtwork) ARTWORK_DP else 0
    val showText = contentWidth >= MIN_TEXT_DP + BUTTON_DP
    // Both lines take about 1.17x their 15sp and 13sp text sizes, plus a 2dp gap.
    val textHeight = 2 + 33 * fontScale
    return MiniPlayerWidgetSizePolicy(
        showArtwork = showArtwork,
        showText = showText,
        showArtist = showText && widgetLayout.shows(WidgetContent.ARTIST) && height >= ceil(8 + textHeight),
        // The ring runs around the artwork.
        showProgress = showArtwork && widgetLayout.shows(WidgetContent.PROGRESS),
        slots = WidgetButtonSize.MINI.slots(contentWidth - if (showText) MIN_TEXT_DP else 0),
        pillHeight = maxOf(64f, 16 + textHeight).coerceAtMost(width.toFloat()),
    )
}
