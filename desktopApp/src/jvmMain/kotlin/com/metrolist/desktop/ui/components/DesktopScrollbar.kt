package com.metrolist.desktop.ui.components

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun DesktopScrollableBox(
    state: ScrollableState,
    modifier: Modifier = Modifier,
    scrollbarPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable () -> Unit,
) {
    val areaInteraction = remember { MutableInteractionSource() }
    Box(modifier.hoverable(areaInteraction)) {
        content()
        DesktopVerticalScrollbar(
            state = state,
            areaInteraction = areaInteraction,
            modifier =
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(scrollbarPadding)
                    .padding(top = 4.dp, bottom = 4.dp, end = 2.dp),
        )
    }
}

@Composable
private fun DesktopVerticalScrollbar(
    state: ScrollableState,
    areaInteraction: MutableInteractionSource,
    modifier: Modifier,
) {
    val hovered by areaInteraction.collectIsHoveredAsState()
    val barInteraction = remember(state) { MutableInteractionSource() }
    val dragging by barInteraction.collectIsDraggedAsState()
    if (!hovered && !dragging) return
    if (!state.canScrollForward && !state.canScrollBackward) return

    val adapter =
        when (state) {
            is LazyListState -> rememberScrollbarAdapter(state)
            is LazyGridState -> rememberScrollbarAdapter(state)
            is ScrollState -> rememberScrollbarAdapter(state)
            else -> return
        }
    val base = MaterialTheme.colorScheme.onSurfaceVariant
    VerticalScrollbar(
        adapter = adapter,
        modifier = modifier,
        interactionSource = barInteraction,
        style =
            LocalScrollbarStyle.current.copy(
                minimalHeight = 28.dp,
                thickness = 6.dp,
                shape = CircleShape,
                hoverDurationMillis = 0,
                unhoverColor = base.copy(alpha = 0.34f),
                hoverColor = base.copy(alpha = 0.70f),
            ),
    )
}
