@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.navigation

import com.metrolist.shared.ui.glass.glassRim
import kotlin.math.roundToInt
import kotlin.math.abs
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import com.metrolist.shared.ui.glass.glass
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.metrolist.shared.ui.glass.glassLens
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.components.focusOutline

val LocalFloatingNavBar = compositionLocalOf { false }

private val FloatingBarHeight = 64.dp
private val FloatingItemHeight = 48.dp
private val FloatingBarInset = 8.dp

@Composable
internal fun <T> FloatingNavigation(
    items: List<AdaptiveNavigationItem<T>>,
    selectedKey: T?,
    onSelect: (T) -> Unit,
    navigationVisible: Boolean,
    separateKey: T?,
    itemModifier: @Composable (T) -> Modifier,
    onBarHeightChanged: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    AnimatedVisibility(
        visible = navigationVisible,
        modifier = modifier,
        enter =
            expandVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 700f),
                expandFrom = Alignment.Bottom,
            ),
        exit =
            shrinkVertically(
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 700f),
                shrinkTowards = Alignment.Bottom,
            ),
    ) {
        FloatingNavigationBar(
            items = items,
            selectedKey = selectedKey,
            onSelect = onSelect,
            separateKey = separateKey,
            itemModifier = itemModifier,
            modifier =
                Modifier.onSizeChanged { size ->
                    onBarHeightChanged(with(density) { size.height.toDp() })
                },
        )
    }
}

@Composable
private fun <T> FloatingNavigationBar(
    items: List<AdaptiveNavigationItem<T>>,
    selectedKey: T?,
    onSelect: (T) -> Unit,
    separateKey: T?,
    itemModifier: @Composable (T) -> Modifier,
    modifier: Modifier = Modifier,
) {
    val pillItems = items.filter { it.key != separateKey }
    val separateItem = items.firstOrNull { it.key == separateKey }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(ShortNavigationBarDefaults.windowInsets)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Item bounds are measured inside the padded row but the bubble and drag use the bar's own coordinates.
        val insetPx = with(LocalDensity.current) { FloatingBarInset.toPx() }
        val bounds = remember { mutableStateMapOf<Any?, ClosedFloatingPointRange<Float>>() }
        var dragX by remember { mutableStateOf<Float?>(null) }
        val selectedBounds = bounds[selectedKey]
        val target = dragX ?: selectedBounds?.let { (it.start + it.endInclusive) / 2f } ?: 0f
        // A loose spring gives the bubble its jelly-like follow.
        val bubbleX by animateFloatAsState(target, spring(dampingRatio = 0.65f, stiffness = 500f), label = "bubbleX")
        val press by animateFloatAsState(if (dragX != null) 1f else 0f, spring(dampingRatio = 0.45f, stiffness = 400f), label = "bubblePress")

        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .height(FloatingBarHeight)
                    .pointerInput(pillItems, selectedKey) {
                        fun center(key: Any?) = bounds[key]?.let { (it.start + it.endInclusive) / 2f }

                        fun clamp(x: Float): Float {
                            val centers = pillItems.mapNotNull { center(it.key) }
                            return if (centers.isEmpty()) x else x.coerceIn(centers.min(), centers.max())
                        }
                        detectHorizontalDragGestures(
                            onDragStart = { dragX = clamp(it.x) },
                            onDragCancel = { dragX = null },
                            onDragEnd = {
                                val x = dragX
                                if (x != null) {
                                    val hit = pillItems.minByOrNull { abs((center(it.key) ?: 0f) - x) }
                                    if (hit != null && hit.key != selectedKey) onSelect(hit.key)
                                }
                                dragX = null
                            },
                        ) { change, _ ->
                            change.consume()
                            dragX = clamp(change.position.x)
                        }
                    },
        ) {
            Box(Modifier.matchParentSize().glass(CircleShape).glassRim(CircleShape))
            val widthPx = selectedBounds?.let { it.endInclusive - it.start }
            if (widthPx != null) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset { IntOffset((bubbleX - widthPx / 2f).roundToInt(), 0) }
                        .width(with(LocalDensity.current) { widthPx.toDp() })
                        .height(FloatingItemHeight)
                        .graphicsLayer {
                            val stretch = (abs(target - bubbleX) / widthPx).coerceAtMost(0.35f)
                            scaleX = 1f + 0.15f * press + stretch
                            scaleY = 1f + 0.35f * press - stretch * 0.4f
                        }.glassLens(CircleShape),
                )
            }
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = FloatingBarInset),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                pillItems.forEach { item ->
                    val itemWeight by animateFloatAsState(if (item.key == selectedKey) 1.4f else 1f, spring(dampingRatio = 0.9f, stiffness = 700f), label = "itemWeight")
                    FloatingNavigationItem(
                        item = item,
                        selected = item.key == selectedKey,
                        onClick = { onSelect(item.key) },
                        modifier =
                            Modifier.weight(itemWeight).then(itemModifier(item.key)).onGloballyPositioned {
                                val left = it.positionInParent().x + insetPx
                                bounds[item.key] = left..(left + it.size.width)
                            },
                    )
                }
            }
        }

        if (separateItem != null) {
            val selected = separateItem.key == selectedKey
            val content by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                label = "floatingSearchContent",
            )
            Surface(
                onClick = { onSelect(separateItem.key) },
                modifier = Modifier.size(FloatingBarHeight).glass(CircleShape).then(itemModifier(separateItem.key)),
                shape = CircleShape,
                color = Color.Transparent,
                contentColor = content,
                border = BorderStroke(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.06f)))),
                shadowElevation = 0.dp,
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    LensBubble(visible = selected, modifier = Modifier.matchParentSize())
                    Icon(
                        imageVector = if (selected) separateItem.selectedIcon else separateItem.icon,
                        contentDescription = separateItem.label,
                    )
                }
            }
        }
    }
}

/** The selected-item lens: pops in with a small spring and fades out when the item is deselected. */
@Composable
private fun LensBubble(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "floatingLensBubble",
    )
    if (progress > 0.001f) {
        Box(
            modifier =
                modifier
                    .graphicsLayer {
                        alpha = progress.coerceIn(0f, 1f)
                        val bubbleScale = 0.88f + 0.12f * progress
                        scaleX = bubbleScale
                        scaleY = bubbleScale
                    }.glassLens(CircleShape),
        )
    }
}

@Composable
private fun <T> FloatingNavigationItem(
    item: AdaptiveNavigationItem<T>,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        label = "floatingItemContent",
    )
    Box(
        modifier =
            modifier
                .height(FloatingItemHeight)
                .clip(CircleShape)
                .focusOutline(CircleShape)
                .selectable(
                    selected = selected,
                    onClick = onClick,
                    role = Role.Tab,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(),
                ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn() + expandHorizontally(spring(dampingRatio = 0.9f, stiffness = 700f)),
                exit = fadeOut() + shrinkHorizontally(spring(dampingRatio = 0.9f, stiffness = 700f)),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(imageVector = item.selectedIcon, contentDescription = null, tint = contentColor)
                    Spacer(Modifier.width(6.dp))
                }
            }
            Text(
                text = item.label,
                color = contentColor,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
