package com.metrolist.shared.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.separatingVerticalHingeBounds
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Widest a pane's content grows before it centers, so lines and grids stay readable on large and extra-large windows. */
val ContentMaxWidth = 1400.dp

object AdaptivePaneDefaults {
    /** The M3 fixed pane width for list and supporting panes. */
    val FixedPaneWidth = 360.dp

    val PaneSpacing = 24.dp

    /** Neither pane may shrink below this to follow a hinge. */
    val MinimumPaneWidth = 280.dp
}

/**
 * Whether a container has room for two co-planar panes. Medium widths qualify only when a compact height leaves no room
 * to stack the panes, as on a phone or folded device in landscape.
 */
fun hasRoomForTwoPanes(
    width: Dp,
    height: Dp,
): Boolean =
    width.widthBreakpoint >= AdaptiveWidthBreakpoint.EXPANDED ||
        (width.widthBreakpoint == AdaptiveWidthBreakpoint.MEDIUM && height.heightBreakpoint == AdaptiveHeightBreakpoint.COMPACT)

/** Tracks where a container sits in the window, so [splitsPanes] can check a separating vertical hinge against it. */
@Stable
class HingeSplitState internal constructor() {
    internal var bounds by mutableStateOf(Rect.Zero)

    val modifier: Modifier = Modifier.onGloballyPositioned { bounds = it.boundsInWindow() }

    /** Whether a separating vertical hinge, as on a half-open book-posture fold, leaves room for a pane on each side. */
    val splitsPanes: Boolean
        @Composable get() = separatingHinge(bounds, AdaptivePaneDefaults.MinimumPaneWidth) != null
}

@Composable
fun rememberHingeSplitState(): HingeSplitState = remember { HingeSplitState() }

@Composable
private fun separatingHinge(
    bounds: Rect,
    minimumPaneWidth: Dp,
): Rect? {
    val minimumPanePx = with(LocalDensity.current) { minimumPaneWidth.toPx() }
    return currentWindowAdaptiveInfoV2().windowPosture.separatingVerticalHingeBounds.firstOrNull { hinge ->
        hinge.top < bounds.bottom && hinge.bottom > bounds.top &&
            hinge.left - bounds.left >= minimumPanePx && bounds.right - hinge.right >= minimumPanePx
    }
}

/**
 * Two co-planar panes. A null [firstPaneWidth] splits the space evenly; otherwise the first pane is fixed and the second
 * flexible. When a separating vertical hinge crosses the row, the panes meet at the hinge so no content sits under the fold.
 */
@Composable
fun AdaptivePanes(
    firstPane: @Composable () -> Unit,
    secondPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    firstPaneWidth: Dp? = AdaptivePaneDefaults.FixedPaneWidth,
    spacing: Dp = AdaptivePaneDefaults.PaneSpacing,
) {
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var bounds by remember { mutableStateOf(Rect.Zero) }
    // Callers check their container with HingeSplitState; padding between it and this row may trim the sides a little.
    val hinge = separatingHinge(bounds, AdaptivePaneDefaults.MinimumPaneWidth / 2)

    Row(modifier.onGloballyPositioned { bounds = it.boundsInWindow() }) {
        val hingeWidth = hinge?.let { with(density) { it.width.toDp() } }
        // A flexible display reports its fold as a zero-width line, so keep the usual spacing centered on it.
        val gap = if (hingeWidth != null) maxOf(hingeWidth, spacing) else spacing
        val leadingPaneWidth =
            if (hinge != null && hingeWidth != null) {
                with(density) { (if (isRtl) bounds.right - hinge.right else hinge.left - bounds.left).toDp() } - (gap - hingeWidth) / 2
            } else {
                firstPaneWidth
            }
        Box(
            if (leadingPaneWidth != null) {
                Modifier.width(leadingPaneWidth).fillMaxHeight()
            } else {
                Modifier.weight(1f).fillMaxHeight()
            },
        ) { firstPane() }
        Spacer(Modifier.width(gap))
        Box(Modifier.weight(1f).fillMaxHeight()) { secondPane() }
    }
}
