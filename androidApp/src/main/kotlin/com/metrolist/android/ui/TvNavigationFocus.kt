package com.metrolist.android.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.metrolist.android.LocalPlayerExpandedOrExpanding
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.tv.requestFocusWhenReady
import com.metrolist.shared.ui.tv.restoreFocusWhenReady

internal val LocalTvAppHasFocus = staticCompositionLocalOf<() -> Boolean> { { false } }

/** Counts how often focus restarted from the top of the app because the focused item disappeared. */
internal val LocalTvFocusDrops = staticCompositionLocalOf<() -> Int> { { 0 } }

internal val LocalTvNavigationFocusFallback = staticCompositionLocalOf<() -> Boolean> { { false } }

@Composable
internal fun TvNavigationFocus(
    requestInitialFocus: Boolean,
    hasFocusableContent: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!LocalIsTv.current) {
        content()
        return
    }
    val focusRequester = remember { FocusRequester() }
    var initialFocusRequested by remember { mutableStateOf(false) }
    val appHasFocus = LocalTvAppHasFocus.current()
    val focusDrops = LocalTvFocusDrops.current()
    var handledFocusDrops by remember { mutableIntStateOf(focusDrops) }
    var pageHadFocus by remember { mutableStateOf(false) }
    val fallback = LocalTvNavigationFocusFallback.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val playerExpanded by rememberUpdatedState(LocalPlayerExpandedOrExpanding.current)
    val active = lifecycleState == Lifecycle.State.RESUMED && !playerExpanded
    val focusManager = LocalFocusManager.current
    val savedState = rememberTvPageSavedState()
    var restoreFocus by rememberSaveable { mutableStateOf(false) }
    val currentlyActive by rememberUpdatedState(active)
    LaunchedEffect(Unit) {
        snapshotFlow { currentlyActive }.collect { active ->
            if (!active && !playerExpanded && focusRequester.saveFocusedChild()) {
                restoreFocus = true
                // Nested lists remember their focused item only when focus leaves them, and the page is about to be disposed.
                focusManager.clearFocus()
                savedState.snapshot()
            } else if (active) {
                savedState.discardSnapshot()
            }
        }
    }
    LaunchedEffect(active, requestInitialFocus, appHasFocus, windowFocused, focusDrops) {
        val focusDropped = pageHadFocus && focusDrops != handledFocusDrops
        if (active && windowFocused && (!appHasFocus || focusDropped || restoreFocus || (requestInitialFocus && !initialFocusRequested))) {
            // Back returns to the opened item, which may take a few frames to load again.
            val restored = restoreFocus && focusRequester.restoreFocusWhenReady()
            restoreFocus = false
            val focused = restored || (hasFocusableContent && focusRequester.requestFocusWhenReady())
            initialFocusRequested = true
            handledFocusDrops = focusDrops
            if (!focused) {
                withFrameNanos { }
                val _ = fallback()
            }
        }
    }
    CompositionLocalProvider(LocalSaveableStateRegistry provides savedState) {
        Box(
            Modifier
                .fillMaxSize()
                .onFocusChanged { if (it.hasFocus) pageHadFocus = true }
                .focusRequester(focusRequester)
                .focusRestorer()
                .focusGroup(),
        ) {
            content()
        }
    }
}

/** Keeps the navigation rail out of a focus search while [closed]. */
internal class TvRailFocusGate {
    var closed = false
}

/**
 * Moves Up and Down from the page without the navigation rail, which would otherwise win over the mini player or the top
 * bar when nothing on the page is left in that direction. The rail stays one step sideways from the page's edge.
 */
@Composable
internal fun Modifier.tvSkipRailVertically(gate: TvRailFocusGate): Modifier {
    val focusManager = LocalFocusManager.current
    return onKeyEvent { event ->
        val direction =
            when (event.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> return@onKeyEvent false
            }
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        gate.closed = true
        try {
            focusManager.moveFocus(direction)
        } finally {
            gate.closed = false
        }
        // Handled even without a move, because the default search would then pick the rail.
        true
    }
}

/**
 * Saved state of one page that can be captured before the page is disposed.
 *
 * Focus targets forget their last focused child when they detach, which happens before a disposed page saves its state.
 * Without the early capture, Back could never return to the opened item.
 */
private class TvPageSavedState(
    private val registry: SaveableStateRegistry,
) : SaveableStateRegistry by registry {
    private var snapshot: Map<String, List<Any?>> = emptyMap()

    fun snapshot() {
        // Lazy lists hand out the map they keep writing to while they are disposed.
        snapshot = registry.performSave().mapValues { (_, values) -> values.map(::copyMaps) }
    }

    fun discardSnapshot() {
        snapshot = emptyMap()
    }

    override fun performSave(): Map<String, List<Any?>> = registry.performSave() + snapshot
}

private fun copyMaps(value: Any?): Any? =
    when (value) {
        is Map<*, *> -> value.mapValues { copyMaps(it.value) }
        is List<*> -> value.map(::copyMaps)
        else -> value
    }

@Composable
private fun rememberTvPageSavedState(): TvPageSavedState {
    val parent = LocalSaveableStateRegistry.current
    val savedState =
        remember(parent) {
            @Suppress("UNCHECKED_CAST")
            val restored = parent?.consumeRestored(TV_PAGE_STATE_KEY) as? Map<String, List<Any?>>
            TvPageSavedState(SaveableStateRegistry(restored) { parent?.canBeSaved(it) ?: true })
        }
    DisposableEffect(parent, savedState) {
        val entry = parent?.registerProvider(TV_PAGE_STATE_KEY) { savedState.performSave() }
        onDispose { entry?.unregister() }
    }
    return savedState
}

private const val TV_PAGE_STATE_KEY = "tvPageState"
