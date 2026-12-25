package com.metrolist.shared.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal data class PlayerContentState(
    val isVisible: Boolean,
    val isSettled: Boolean,
    val isActive: Boolean,
    val isPositionActive: Boolean,
)

internal fun resolvePlayerContentState(
    isContentVisible: Boolean,
    isSettledExpanded: Boolean,
    isScreenVisible: Boolean,
): PlayerContentState {
    val settled = isContentVisible && isSettledExpanded
    return PlayerContentState(isContentVisible, settled, settled && isScreenVisible, isContentVisible && isScreenVisible)
}

val LocalPlayerPositionActive = compositionLocalOf { true }
internal val LocalPlayerContentActive = compositionLocalOf { true }
internal val LocalPlayerBackgroundAnimating = compositionLocalOf { true }

@Composable
internal fun <T> StateFlow<T>.collectWhilePlayerActive(active: Boolean = LocalPlayerContentActive.current): State<T> =
    key(this, active) {
        produceState(value) {
            if (active) collect { value = it }
        }
    }

@Composable
internal fun <T, R> StateFlow<T>.collectWhilePlayerActive(
    active: Boolean = LocalPlayerContentActive.current,
    transform: (T) -> R,
): State<R> =
    key(this, active) {
        produceState(transform(value)) {
            if (active) {
                map(transform).distinctUntilChanged().collect { value = it }
            }
        }
    }
