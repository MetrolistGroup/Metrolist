/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components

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
import androidx.compose.ui.unit.dp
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
    val collapsedHeight =
        maxOf(TopAppBarDefaults.LargeAppBarCollapsedHeight, with(LocalDensity.current) { typography.titleLarge.lineHeight.toDp() } + 16.dp)
    val expandedHeight =
        maxOf(
            TopAppBarDefaults.LargeFlexibleAppBarWithoutSubtitleExpandedHeight,
            collapsedHeight + with(LocalDensity.current) { typography.displaySmall.lineHeight.toDp() } + 16.dp,
        )

    Box(modifier.semantics { isTraversalGroup = true }) {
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
                CompositionLocalProvider(LocalContentColor provides colors.navigationIconContentColor) {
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
            val titleStart = (inset + (maxOf(inset, navigation.width) - inset) * fraction).roundToInt()
            val titleEnd = (inset + (maxOf(inset, actionsPlaceable.width) - inset) * fraction).roundToInt()
            val titlePlaceable =
                measurables[1].measure(
                    constraints.copy(
                        minWidth = 0,
                        minHeight = 0,
                        maxWidth = (constraints.maxWidth - titleStart - titleEnd).coerceAtLeast(0),
                    ),
                )
            val expandedY = (expandedHeight.roundToPx() - titlePlaceable.height - 16.dp.roundToPx()).coerceAtLeast(0)
            val collapsedY = (toolbarHeight - titlePlaceable.height) / 2
            val titleY = (expandedY + (collapsedY - expandedY) * fraction).roundToInt()

            layout(constraints.maxWidth, constraints.maxHeight) {
                navigation.placeRelative(0, (toolbarHeight - navigation.height) / 2)
                titlePlaceable.placeRelative(titleStart, titleY)
                actionsPlaceable.placeRelative(constraints.maxWidth - actionsPlaceable.width, (toolbarHeight - actionsPlaceable.height) / 2)
            }
        }
    }
}
