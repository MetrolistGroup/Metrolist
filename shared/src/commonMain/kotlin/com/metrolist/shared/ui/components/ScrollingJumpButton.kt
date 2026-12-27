@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.jump_to_bottom
import com.metrolist.shared.generated.resources.jump_to_top
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

private val JumpDirectionThreshold = 24.dp

enum class ScrollJumpDirection {
    Top,
    Bottom,
}

data class ScrollingJumpState(
    val direction: ScrollJumpDirection,
    val show: Boolean,
)

private data class JumpScrollPosition(
    val index: Int,
    val offset: Int,
    val firstVisibleItemKey: Any?,
    val atTop: Boolean,
    val atBottom: Boolean,
    val isLongList: Boolean,
)

private class JumpScrollTracker(
    private val threshold: Float,
) {
    private var previous: JumpScrollPosition? = null
    private var travelled = 0f
    private var direction = ScrollJumpDirection.Bottom
    private var scrollingDown = false

    fun update(position: JumpScrollPosition): ScrollingJumpState {
        val before = previous ?: position
        previous = position
        val delta =
            if (position.index == before.index ||
                (position.firstVisibleItemKey != null && position.firstVisibleItemKey == before.firstVisibleItemKey)
            ) {
                (position.offset - before.offset).toFloat()
            } else {
                (position.index - before.index) * threshold
            }
        when {
            position.atTop -> {
                travelled = 0f
                direction = ScrollJumpDirection.Bottom
                scrollingDown = false
            }

            position.atBottom -> {
                travelled = 0f
                direction = ScrollJumpDirection.Top
                scrollingDown = true
            }

            delta != 0f -> {
                if ((delta > 0f) != scrollingDown) travelled = 0f
                scrollingDown = delta > 0f
                travelled += delta
                if (travelled >= threshold) direction = ScrollJumpDirection.Bottom
                if (travelled <= -threshold) direction = ScrollJumpDirection.Top
            }
        }
        return ScrollingJumpState(
            direction = direction,
            show = position.isLongList && (!position.atTop || !position.atBottom),
        )
    }
}

@Composable
fun rememberScrollingJumpState(listState: LazyListState): ScrollingJumpState {
    val threshold = with(LocalDensity.current) { JumpDirectionThreshold.toPx() }
    var state by remember(listState, threshold) {
        mutableStateOf(ScrollingJumpState(ScrollJumpDirection.Bottom, show = false))
    }
    LaunchedEffect(listState, threshold) {
        val tracker = JumpScrollTracker(threshold)
        snapshotFlow {
            val indicator = listState.scrollIndicatorState
            val info = listState.layoutInfo
            val isLongList =
                if (indicator != null && indicator.viewportSize > 0) {
                    indicator.contentSize >= indicator.viewportSize * 2
                } else {
                    info.visibleItemsInfo.isNotEmpty() && info.totalItemsCount >= info.visibleItemsInfo.size * 2
                }
            val firstVisibleIndex = listState.firstVisibleItemIndex
            JumpScrollPosition(
                index = firstVisibleIndex,
                offset = listState.firstVisibleItemScrollOffset,
                firstVisibleItemKey = info.visibleItemsInfo.firstOrNull { it.index == firstVisibleIndex }?.key,
                atTop = !listState.canScrollBackward,
                atBottom = !listState.canScrollForward,
                isLongList = isLongList,
            )
        }.collect { state = tracker.update(it) }
    }
    return state
}

@Composable
fun ScrollingJumpButton(
    state: ScrollingJumpState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val rotation by animateFloatAsState(
        targetValue = if (state.direction == ScrollJumpDirection.Top) 180f else 0f,
        animationSpec = effects,
        label = "Jump button arrow rotation",
    )
    AnimatedVisibility(
        visible = visible && state.show,
        modifier = modifier,
        enter = fadeIn(effects) + scaleIn(effects, initialScale = 0.8f),
        exit = fadeOut(effects) + scaleOut(effects, targetScale = 0.8f),
    ) {
        SmallFloatingActionButton(
            onClick = onClick,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Icon(
                imageVector = MetrolistIcons.Outlined.ArrowDownward,
                contentDescription =
                    stringResource(
                        if (state.direction == ScrollJumpDirection.Top) {
                            Res.string.jump_to_top
                        } else {
                            Res.string.jump_to_bottom
                        },
                    ),
                modifier = Modifier.graphicsLayer { rotationZ = rotation },
            )
        }
    }
}
