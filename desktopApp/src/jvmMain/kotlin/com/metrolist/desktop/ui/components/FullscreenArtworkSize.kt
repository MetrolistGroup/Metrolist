package com.metrolist.desktop.ui.components

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.times
import kotlin.math.roundToInt

internal fun fullscreenPlayerScale(
    availableWidth: Dp,
    availableHeight: Dp,
): Float = minOf((availableWidth - 48.dp) / 650.dp, availableHeight / 1030.dp).coerceAtLeast(0f)

internal fun fullscreenArtworkSize(
    availableWidth: Int,
    availableHeight: Int,
    controlsHeight: Int,
    aspectRatio: Float,
    preferredHeight: Int,
): IntSize {
    val height = minOf(preferredHeight, (availableHeight - controlsHeight).coerceAtLeast(0))
    val width = minOf(availableWidth, (height * aspectRatio).roundToInt())
    return IntSize(width, (width / aspectRatio).roundToInt().coerceAtMost(height))
}

/** Places the cover and the controls next to each other. All values are in pixels. */
internal class SideBySidePlayerBounds(
    val artwork: IntSize,
    val artworkX: Int,
    val controlsWidth: Int,
    val controlsX: Int,
)

/** Scale of the side-by-side layout, which is 1 at a 1600 x 900 dp player. */
internal fun sideBySidePlayerScale(
    availableWidth: Dp,
    availableHeight: Dp,
): Float = minOf(availableWidth / 1600.dp, availableHeight / 900.dp).coerceAtLeast(0f)

/** Width of a full-height cover that fades into the background beside the controls. */
internal fun bleedingArtworkWidth(
    availableWidth: Dp,
    availableHeight: Dp,
): Dp = availableHeight.coerceIn(availableWidth * 0.45f, availableWidth * 0.55f)

/** Size of the full-height cover while lyrics are open, relative to its size beside the controls. */
internal const val LYRICS_ARTWORK_SCALE = 0.86f

/** Where the controls sit on the faded end of the full-height cover while lyrics are open. */
internal class ArtworkOverlayBounds(
    val margin: Dp,
    val controlsWidth: Dp,
)

/** [scale] is the [sideBySidePlayerScale] of the same player. */
internal fun artworkOverlayBounds(
    bleedingWidth: Dp,
    scale: Float,
): ArtworkOverlayBounds {
    val margin = (64.dp * scale).coerceAtLeast(24.dp)
    // Below 320 dp the secondary row no longer fits its buttons.
    return ArtworkOverlayBounds(margin, (bleedingWidth * LYRICS_ARTWORK_SCALE - margin * 2).coerceAtLeast(320.dp))
}

internal fun Density.sideBySidePlayerBounds(
    availableWidth: Dp,
    availableHeight: Dp,
    aspectRatio: Float,
    scale: Float,
    bleedingWidth: Dp?,
): SideBySidePlayerBounds {
    // Leaves room for the back button, which sits in the top corner beside the cover.
    val startMargin = 88.dp
    val endMargin = 64.dp * scale
    val gap = 72.dp * scale
    val maxControlsWidth = 640.dp * scale
    // The narrowest pane that still fits every button of the secondary row or its overflow menu.
    val minControlsWidth = 320.dp
    val maxArtworkWidth = minOf(availableWidth * 0.47f, availableWidth - startMargin - gap - minControlsWidth - endMargin)
    val artworkHeight = minOf(availableHeight - 96.dp * scale, maxArtworkWidth / aspectRatio).coerceAtLeast(0.dp)
    val artworkWidth = artworkHeight * aspectRatio
    val controlsWidth: Dp
    val artworkX: Dp
    val controlsX: Dp
    if (bleedingWidth != null) {
        val paneStart = bleedingWidth + gap / 2
        val paneWidth = (availableWidth - paneStart - endMargin).coerceAtLeast(0.dp)
        controlsWidth = minOf(maxControlsWidth, paneWidth)
        controlsX = paneStart + (paneWidth - controlsWidth) / 2
        artworkX = ((bleedingWidth - artworkWidth) / 2).coerceAtLeast(0.dp)
    } else {
        controlsWidth = minOf(maxControlsWidth, availableWidth - startMargin - artworkWidth - gap - endMargin).coerceAtLeast(0.dp)
        artworkX = ((availableWidth - artworkWidth - gap - controlsWidth) / 2).coerceAtLeast(startMargin)
        controlsX = artworkX + artworkWidth + gap
    }
    return SideBySidePlayerBounds(
        artwork = IntSize(artworkWidth.roundToPx(), artworkHeight.roundToPx()),
        artworkX = artworkX.roundToPx(),
        controlsWidth = controlsWidth.roundToPx(),
        controlsX = controlsX.roundToPx(),
    )
}
