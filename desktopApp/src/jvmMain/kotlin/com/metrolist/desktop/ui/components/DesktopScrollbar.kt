package com.metrolist.desktop.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun DesktopVerticalScrollbar(
    adapter: ScrollbarAdapter,
    visible: Boolean,
    modifier: Modifier = Modifier,
    reverseLayout: Boolean = false,
) {
    val colorScheme = MaterialTheme.colorScheme
    val barInteraction = remember { MutableInteractionSource() }
    val barHovered by barInteraction.collectIsHoveredAsState()
    val show = visible || barHovered
    val alpha by animateFloatAsState(
        targetValue = if (show) 1f else 0f,
        animationSpec = tween(durationMillis = if (show) 120 else 260),
        label = "desktopScrollbarAlpha",
    )
    val base = colorScheme.onSurfaceVariant
    VerticalScrollbar(
        adapter = adapter,
        reverseLayout = reverseLayout,
        modifier = modifier.hoverable(barInteraction),
        style = LocalScrollbarStyle.current.copy(
            minimalHeight = 28.dp,
            thickness = 6.dp,
            shape = RoundedCornerShape(999.dp),
            hoverDurationMillis = 120,
            unhoverColor = base.copy(alpha = 0.34f * alpha),
            hoverColor = base.copy(alpha = 0.70f * alpha),
        ),
    )
}

@Composable
fun DesktopScrollableBox(
    scrollbarAdapter: ScrollbarAdapter,
    modifier: Modifier = Modifier,
    reverseLayout: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val areaInteraction = remember { MutableInteractionSource() }
    val areaHovered by areaInteraction.collectIsHoveredAsState()
    Box(modifier.hoverable(areaInteraction)) {
        content()
        DesktopVerticalScrollbar(
            adapter = scrollbarAdapter,
            visible = areaHovered,
            reverseLayout = reverseLayout,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = 4.dp, bottom = 4.dp, end = 2.dp),
        )
    }
}
