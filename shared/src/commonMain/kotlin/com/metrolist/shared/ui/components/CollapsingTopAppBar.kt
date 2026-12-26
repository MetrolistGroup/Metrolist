/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.settings.LocalIosSettingsStyle
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CollapsingTopAppBar(
    title: String?,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    scrollBehavior: TopAppBarScrollBehavior?,
) {
    val fraction = scrollBehavior?.state?.collapsedFraction?.coerceIn(0f, 1f) ?: 0f
    val typography = MaterialTheme.typography
    val ios = LocalIosSettingsStyle.current
    val navigationColor = if (ios) MaterialTheme.colorScheme.primary else colors.navigationIconContentColor
    val collapsedHeight =
        maxOf(TopAppBarDefaults.LargeAppBarCollapsedHeight, with(LocalDensity.current) { typography.titleLarge.lineHeight.toDp() } + 16.dp)
    val expandedHeight =
        maxOf(
            TopAppBarDefaults.LargeFlexibleAppBarWithoutSubtitleExpandedHeight,
            collapsedHeight + with(LocalDensity.current) { typography.displaySmall.lineHeight.toDp() } + 16.dp,
        )

    val dragModifier =
        if (scrollBehavior != null && !scrollBehavior.isPinned) {
            Modifier.draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { scrollBehavior.state.heightOffset += it },
                onDragStopped = { velocity ->
                    scrollBehavior.nestedScrollConnection.onPostFling(Velocity.Zero, Velocity(0f, velocity))
                },
            )
        } else {
            Modifier
        }

    Box(modifier.then(dragModifier).semantics { isTraversalGroup = true }) {
        // Keep Material's sizing, drag/fling handling and background, with one title above it.
        LargeFlexibleTopAppBar(
            title = {},
            collapsedHeight = collapsedHeight,
            expandedHeight = expandedHeight,
            colors = colors,
            scrollBehavior = scrollBehavior,
        )
        Layout(
            modifier =
                Modifier
                    .matchParentSize()
                    .windowInsetsPadding(TopAppBarDefaults.windowInsets)
                    .clipToBounds(),
            content = {
                CompositionLocalProvider(LocalContentColor provides navigationColor) {
                    Box(Modifier.padding(start = 4.dp)) { navigationIcon() }
                }
                Box {
                    if (title != null) {
                        Text(
                            text = title,
                            color = colors.titleContentColor,
                            style = lerp(MaterialTheme.typography.displaySmall, MaterialTheme.typography.titleLarge, fraction),
                            fontWeight = MaterialTheme.typography.titleLargeEmphasized.fontWeight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                }
                CompositionLocalProvider(LocalContentColor provides colors.actionIconContentColor) {
                    Row(
                        modifier = Modifier.padding(end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions,
                    )
                }
            },
        ) { measurables, constraints ->
            val toolbarHeight = collapsedHeight.roundToPx().coerceAtMost(constraints.maxHeight)
            val controlsConstraints = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = toolbarHeight)
            val navigation = measurables[0].measure(controlsConstraints)
            val actionsPlaceable = measurables[2].measure(controlsConstraints)
            val inset = 16.dp.roundToPx()
            val titleHeight =
                measurables[1]
                    .minIntrinsicHeight((constraints.maxWidth - 2 * inset).coerceAtLeast(0))
                    .coerceAtMost(constraints.maxHeight)
            val expandedY = (expandedHeight.roundToPx() - titleHeight - 16.dp.roundToPx()).coerceAtLeast(0)
            val collapsedY = (toolbarHeight - titleHeight) / 2
            val titleY =
                (expandedY + (collapsedY - expandedY) * fraction)
                    .roundToInt()
                    .coerceIn(0, (constraints.maxHeight - titleHeight).coerceAtLeast(0))

            fun titleInset(
                controlWidth: Int,
                controlHeight: Int,
            ): Int {
                val controlBottom = (toolbarHeight + controlHeight) / 2
                val distanceToControls = expandedY - controlBottom
                // Finish the horizontal move before the title reaches the controls vertically.
                val progress =
                    if (distanceToControls > 0) {
                        ((expandedY - titleY).toFloat() / distanceToControls).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                return (inset + (maxOf(inset, controlWidth) - inset) * progress).roundToInt()
            }

            val titleStart = titleInset(navigation.width, navigation.height)
            val titleEnd = titleInset(actionsPlaceable.width, actionsPlaceable.height)
            val titlePlaceable =
                measurables[1].measure(
                    constraints.copy(
                        minWidth = 0,
                        minHeight = 0,
                        maxWidth = (constraints.maxWidth - titleStart - titleEnd).coerceAtLeast(0),
                    ),
                )
            layout(constraints.maxWidth, constraints.maxHeight) {
                navigation.placeRelative(0, (toolbarHeight - navigation.height) / 2)
                val titleX =
                    if (ios) {
                        val center = (constraints.maxWidth - titlePlaceable.width) / 2
                        maxOf(titleStart, (inset + (center - inset) * fraction).roundToInt())
                    } else {
                        titleStart
                    }
                titlePlaceable.placeRelative(titleX, titleY)
                actionsPlaceable.placeRelative(constraints.maxWidth - actionsPlaceable.width, (toolbarHeight - actionsPlaceable.height) / 2)
            }
        }
    }
}
