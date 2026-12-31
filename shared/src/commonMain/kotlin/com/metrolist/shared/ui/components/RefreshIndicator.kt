package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.metrolist.shared.ui.LocalIsTv

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RefreshIndicator(
    state: PullToRefreshState,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    PullToRefreshDefaults.LoadingIndicator(
        state = state,
        isRefreshing = isRefreshing,
        modifier =
            modifier.then(
                if (!isRefreshing && state.distanceFraction == 0f) Modifier.clearAndSetSemantics {} else Modifier,
            ),
    )
}

// A TV remote cannot pull a list down, and focus scrolling at the top of a list would leave the pull half done.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TouchPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullToRefreshState = rememberFlingSafePullToRefreshState(),
    indicator: @Composable BoxScope.() -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    if (LocalIsTv.current) {
        Box(modifier, content = content)
    } else {
        PullToRefreshBox(isRefreshing, onRefresh, modifier, state, indicator = indicator, content = content)
    }
}

/**
 * A [PullToRefreshState] that lets a list fling start in the frame the finger lifts.
 *
 * The pull-to-refresh node calls [PullToRefreshState.animateToHidden] from onPreFling on every
 * fling, even when nothing was pulled. Animating a hidden indicator to hidden still waits for a
 * frame, and the list only starts its fling after onPreFling returns, so every fling under a
 * [PullToRefreshBox] started a frame late and the list stood still at the moment of release.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFlingSafePullToRefreshState(): PullToRefreshState {
    val state = rememberPullToRefreshState()
    return remember(state) { FlingSafePullToRefreshState(state) }
}

@OptIn(ExperimentalMaterial3Api::class)
private class FlingSafePullToRefreshState(
    private val delegate: PullToRefreshState,
) : PullToRefreshState by delegate {
    override suspend fun animateToHidden() {
        if (delegate.isAnimating || delegate.distanceFraction != 0f) delegate.animateToHidden()
    }
}
