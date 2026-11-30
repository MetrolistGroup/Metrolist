/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import kotlin.math.ceil

// A single launcher row is roughly 40-55dp tall once the launcher trims margins.
private const val MIN_COMPACT_ROW_HEIGHT_DP = 40

// Narrower compact rows cannot fit artwork, text and three buttons, so they keep play/pause only.
private const val COMPACT_SKIP_BUTTONS_MIN_WIDTH_DP = 190

internal enum class MusicWidgetLayout(
    val showsProgress: Boolean,
) {
    CONTROLS(showsProgress = false),
    COMPACT(showsProgress = true),
    WIDE(showsProgress = false),
    SQUARE(showsProgress = true),
    PLAYER(showsProgress = true),
}

internal data class MusicWidgetSizePolicy(
    val layout: MusicWidgetLayout,
    val showArtwork: Boolean,
    val showSkipButtons: Boolean = true,
)

internal fun musicWidgetSizePolicy(
    width: Int,
    height: Int,
    fontScale: Float,
): MusicWidgetSizePolicy {
    val scale = fontScale.coerceAtLeast(1f)
    val tallHeight = maxOf(155, ceil(115 + 40 * scale).toInt())
    val playerHeight = maxOf(155, ceil(110 + 45 * scale).toInt())
    val metadataRowHeight = maxOf(MIN_COMPACT_ROW_HEIGHT_DP, ceil(16 + 24 * scale).toInt())
    val narrowCompactMinWidth = ceil(90 + 30 * scale).toInt()
    val isMetadataRow = height in metadataRowHeight until tallHeight
    val layout =
        when {
            isMetadataRow && width in narrowCompactMinWidth until COMPACT_SKIP_BUTTONS_MIN_WIDTH_DP -> MusicWidgetLayout.COMPACT
            width < 154 -> MusicWidgetLayout.CONTROLS
            height >= playerHeight && width >= 250 -> MusicWidgetLayout.PLAYER
            height < tallHeight && (width < COMPACT_SKIP_BUTTONS_MIN_WIDTH_DP || height < metadataRowHeight) -> MusicWidgetLayout.CONTROLS
            height < tallHeight && width < 290 -> MusicWidgetLayout.COMPACT
            height < tallHeight -> MusicWidgetLayout.WIDE
            else -> MusicWidgetLayout.SQUARE
        }
    val showSkipButtons = layout != MusicWidgetLayout.COMPACT || width >= COMPACT_SKIP_BUTTONS_MIN_WIDTH_DP
    val artworkWidth =
        when (layout) {
            MusicWidgetLayout.COMPACT -> (if (showSkipButtons) 250f else 160f) + 22f * (scale - 1f)
            MusicWidgetLayout.WIDE -> 270f + 28f * (scale - 1f)
            MusicWidgetLayout.SQUARE -> 100f
            else -> 0f
        }
    return MusicWidgetSizePolicy(layout, width >= artworkWidth, showSkipButtons)
}

internal data class WidgetControls(
    val canPlayPause: Boolean = true,
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
    val canLike: Boolean = false,
    val playbackRequested: Boolean = false,
)
