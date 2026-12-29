/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.metrolist.android.LocalIsGuestPlaybackLocked
import com.metrolist.shared.ui.components.SwipeGestureHandler as SharedSwipeGestureHandler

/** Shows swipe feedback in the app snackbar, which moves clear of the playback controls, unlike a toast. */
val LocalSwipeFeedback = staticCompositionLocalOf<(String) -> Unit> { error("No swipe feedback provided") }

@Composable
fun SwipeGestureHandler(
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    removeOnSwipeLeft: Boolean = false,
    enableSwipeRight: Boolean = true,
    content: @Composable () -> Unit,
) {
    val isGuest = LocalIsGuestPlaybackLocked.current
    SharedSwipeGestureHandler(
        onSwipeLeft = onSwipeLeft,
        onSwipeRight = onSwipeRight,
        onFeedback = LocalSwipeFeedback.current,
        modifier = modifier,
        enabled = enabled && !isGuest,
        removeOnSwipeLeft = removeOnSwipeLeft,
        enableSwipeRight = enableSwipeRight,
        content = content,
    )
}
