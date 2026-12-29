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
    val showArtist: Boolean = true,
    val showProgress: Boolean = true,
    val showExtraControls: Boolean = true,
) {
    // Whether this widget actually draws a progress bar, so playback only samples progress when one is shown.
    val rendersProgress: Boolean get() = layout.showsProgress && showProgress
}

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
    // Row text has no font padding: 12dp vertical padding, a 2dp gap and about 1.17x each text size.
    val artistRowHeight =
        when (layout) {
            MusicWidgetLayout.WIDE -> ceil(14 + 34 * scale).toInt()
            else -> ceil(14 + 31 * scale).toInt()
        }
    val isRow = layout == MusicWidgetLayout.COMPACT || layout == MusicWidgetLayout.WIDE
    val showArtist = !isRow || height >= artistRowHeight
    // The compact progress row adds 6dp plus a 4dp margin.
    val showProgress = layout != MusicWidgetLayout.COMPACT || height >= artistRowHeight + 10
    val showExtraControls = layout != MusicWidgetLayout.PLAYER || width >= 300
    return MusicWidgetSizePolicy(layout, width >= artworkWidth, showSkipButtons, showArtist, showProgress, showExtraControls)
}

internal data class WidgetControls(
    val canPlayPause: Boolean = true,
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
    val canLike: Boolean = false,
    val canShuffle: Boolean = false,
    val canRepeat: Boolean = false,
    val isShuffleEnabled: Boolean = false,
    val repeatMode: Int = 0,
    val playbackRequested: Boolean = false,
)
