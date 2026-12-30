/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import com.metrolist.shared.widget.WidgetContent
import com.metrolist.shared.widget.WidgetLayout
import kotlin.math.ceil

// The same three controls fit across a short row or down a narrow column.
internal const val THREE_CONTROLS_MIN_DP = 110

// A single launcher row is roughly 40-55dp tall once the launcher trims margins.
private const val MIN_COMPACT_ROW_HEIGHT_DP = 40

// Narrower compact rows cannot fit artwork, text and three buttons, so they keep one button.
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
    val slots: Int,
    val showTimes: Boolean = true,
    val showArtist: Boolean = true,
    val showProgress: Boolean = true,
) {
    // Whether this widget actually draws a progress bar, so playback only samples progress when one is shown.
    val rendersProgress: Boolean get() = layout.showsProgress && showProgress
}

internal fun musicWidgetSizePolicy(
    width: Int,
    height: Int,
    fontScale: Float,
    widgetLayout: WidgetLayout,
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
    val hasButtonRow = layout != MusicWidgetLayout.COMPACT || width >= COMPACT_SKIP_BUTTONS_MIN_WIDTH_DP
    val artworkWidth =
        when (layout) {
            MusicWidgetLayout.COMPACT -> (if (hasButtonRow) 250f else 160f) + 22f * (scale - 1f)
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
    val showArtwork = width >= artworkWidth && widgetLayout.shows(WidgetContent.ARTWORK)
    // Rows keep 66 to 72dp for the title after their padding and artwork.
    val slots =
        when (layout) {
            MusicWidgetLayout.CONTROLS -> {
                when {
                    width >= THREE_CONTROLS_MIN_DP -> WidgetButtonSize.TRANSPORT.slots(width - 12)
                    height >= THREE_CONTROLS_MIN_DP -> WidgetButtonSize.COLUMN.slots(height - 8)
                    else -> 1
                }
            }

            MusicWidgetLayout.COMPACT -> {
                if (hasButtonRow) WidgetButtonSize.SMALL.slots(width - 82 - if (showArtwork) 56 else 0) else 1
            }

            MusicWidgetLayout.WIDE -> {
                WidgetButtonSize.MEDIUM.slots(width - 90 - if (showArtwork) 68 else 0)
            }

            MusicWidgetLayout.SQUARE -> {
                WidgetButtonSize.ROUND.slots(width - 24)
            }

            MusicWidgetLayout.PLAYER -> {
                WidgetButtonSize.FILL.slots(width - 28)
            }
        }
    return MusicWidgetSizePolicy(
        layout = layout,
        showArtwork = showArtwork,
        slots = slots,
        showTimes = widgetLayout.shows(WidgetContent.TIMES),
        showArtist = showArtist && widgetLayout.shows(WidgetContent.ARTIST),
        showProgress = showProgress && widgetLayout.shows(WidgetContent.PROGRESS),
    )
}

internal data class WidgetControls(
    val canPlayPause: Boolean = true,
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
    val canLike: Boolean = false,
    val canShuffle: Boolean = false,
    val canRepeat: Boolean = false,
    val playbackRequested: Boolean = false,
    val isLiked: Boolean = false,
    val isShuffled: Boolean = false,
    val repeat: WidgetRepeat = WidgetRepeat.OFF,
)

/** Repeat modes in the order of Media3's `Player.REPEAT_MODE_*` values. */
internal enum class WidgetRepeat {
    OFF,
    ONE,
    ALL,
}
