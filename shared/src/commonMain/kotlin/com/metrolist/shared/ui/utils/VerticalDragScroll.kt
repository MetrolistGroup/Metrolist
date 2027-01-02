package com.metrolist.shared.ui.utils

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListDefaults
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.tv.tvFocusRestorer
import com.metrolist.shared.utils.isDesktop

@Composable
private fun Modifier.verticalMouseDragScroll(
    state: ScrollableState,
    enabled: Boolean,
    flingBehavior: FlingBehavior,
    reverseDirection: Boolean = false,
): Modifier =
    if (isDesktop && enabled) {
        (if (reverseDirection) this else smoothWheelScroll(state, Orientation.Vertical))
            .mouseDragScroll(state, horizontal = false, flingBehavior = flingBehavior, reverseDirection = reverseDirection)
    } else {
        this
    }

fun Modifier.verticalScrollWithDrag(
    state: ScrollState,
    enabled: Boolean = true,
    flingBehavior: FlingBehavior? = null,
    reverseScrolling: Boolean = false,
): Modifier =
    composed {
        val resolvedFlingBehavior = flingBehavior ?: rememberReleaseTimedFlingBehavior()
        verticalMouseDragScroll(state, enabled, resolvedFlingBehavior, reverseScrolling)
            .verticalScroll(state, enabled, resolvedFlingBehavior, reverseScrolling)
    }

typealias DesktopScrollableContainer = @Composable (ScrollableState, Modifier, PaddingValues, @Composable () -> Unit) -> Unit

val LocalDesktopScrollableBox = staticCompositionLocalOf<DesktopScrollableContainer?> { null }

@Composable
private fun WithDesktopScrollbar(
    enabled: Boolean,
    state: ScrollableState,
    modifier: Modifier,
    contentPadding: PaddingValues,
    content: @Composable (Modifier) -> Unit,
) {
    val container = if (enabled) LocalDesktopScrollableBox.current else null
    if (container == null) {
        content(modifier)
    } else {
        // Lists draw behind the top bar. Bottom padding can be extra space after the last item.
        val scrollbarPadding = PaddingValues(top = contentPadding.calculateTopPadding())
        container(state, modifier, scrollbarPadding) { content(Modifier.fillMaxSize()) }
    }
}

@Composable
fun DragScrollableColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    userScrollEnabled: Boolean = true,
    cacheWindow: LazyLayoutCacheWindow = LazyListDefaults.cacheWindow(state),
    desktopScrollbar: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val smoother = rememberDragReleaseSmoother()
    val flingBehavior = rememberReleaseTimedFlingBehavior(smoother)
    WithDesktopScrollbar(desktopScrollbar && userScrollEnabled, state, modifier, contentPadding) { listModifier ->
        LazyColumn(
            modifier =
                listModifier
                    .tvFocusRestorer()
                    .trackDragPointers(smoother)
                    .nestedScroll(smoother)
                    .verticalMouseDragScroll(state, userScrollEnabled, flingBehavior),
            state = state,
            flingBehavior = flingBehavior,
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            userScrollEnabled = userScrollEnabled,
            cacheWindow = cacheWindow,
            content = content,
        )
    }
}

@Composable
fun DragScrollableGrid(
    columns: GridCells,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    userScrollEnabled: Boolean = true,
    desktopScrollbar: Boolean = false,
    content: LazyGridScope.() -> Unit,
) {
    val smoother = rememberDragReleaseSmoother()
    val flingBehavior = rememberReleaseTimedFlingBehavior(smoother)
    WithDesktopScrollbar(desktopScrollbar && userScrollEnabled, state, modifier, contentPadding) { listModifier ->
        LazyVerticalGrid(
            columns = columns,
            modifier =
                listModifier
                    .tvFocusRestorer()
                    .trackDragPointers(smoother)
                    .nestedScroll(smoother)
                    .verticalMouseDragScroll(state, userScrollEnabled, flingBehavior),
            state = state,
            flingBehavior = flingBehavior,
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
            horizontalArrangement = horizontalArrangement,
            userScrollEnabled = userScrollEnabled,
            content = content,
        )
    }
}
