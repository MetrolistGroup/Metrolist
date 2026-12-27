package com.metrolist.shared.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.metrolist.shared.viewmodels.PlayerViewModel
import com.metrolist.shared.viewmodels.PlayerViewModel.PlayerUiState
import kotlinx.coroutines.launch

internal val LocalPlayerArtworkPrefetchUrls = compositionLocalOf { emptyList<String>() }

internal fun PlayerUiState.adjacentArtworkUrls(): List<String> = listOfNotNull(nextArtworkUrl(), previousArtworkUrl()).distinct()

internal fun PlayerUiState.nextQueueIndex(): Int? {
    if (currentQueueIndex !in 0 until playbackQueueSize) return null
    // A continuation loads before repeat-all wrapping.
    if (currentQueueIndex == playbackQueueSize - 1 && hasQueueContinuation) return null
    val nextIndex = if (currentQueueIndex == playbackQueueSize - 1 && repeatMode == 2) 0 else currentQueueIndex + 1
    return nextIndex.takeIf { it != currentQueueIndex && it in queueItems.indices }
}

internal fun PlayerUiState.previousQueueIndex(): Int? {
    if (currentQueueIndex !in 0 until playbackQueueSize) return null
    val previousIndex = if (currentQueueIndex == 0 && repeatMode == 2) playbackQueueSize - 1 else currentQueueIndex - 1
    return previousIndex.takeIf { it != currentQueueIndex && it in queueItems.indices }
}

// The first track stays swipeable without repeat because previous() restarts it once playback passes the restart point.
internal fun PlayerUiState.hasPreviousTrack(): Boolean = currentQueueIndex in 0 until playbackQueueSize

/**
 * Swipe-to-previous goes to the queue entry the preview shows, even past the restart point where the previous button
 * restarts the current song. Without a previous entry (first track) it keeps the regular previous behavior.
 */
internal fun PlayerViewModel.previousTrackFromSwipe() {
    val state = uiState.value
    val entryKey = state.previousQueueIndex()?.let { state.queueEntryKeys.getOrNull(it) }
    if (entryKey != null) playQueueEntry(entryKey, backward = true) else previousTrack()
}

// Preview URLs are best-effort; URL deduplication for prefetching lives in artworkPrefetchRequests.
internal fun PlayerUiState.nextArtworkUrl(): String? = nextQueueIndex()?.let { queueItems[it].thumbnail?.takeIf(String::isNotBlank) }

internal fun PlayerUiState.previousArtworkUrl(): String? =
    previousQueueIndex()?.let { queueItems[it].thumbnail?.takeIf(String::isNotBlank) }

internal fun PlayerUiState.nextQueueItem(): PlayerViewModel.QueueItemUiModel? = nextQueueIndex()?.let { queueItems[it] }

internal fun PlayerUiState.previousQueueItem(): PlayerViewModel.QueueItemUiModel? = previousQueueIndex()?.let { queueItems[it] }

internal fun artworkPrefetchRequests(
    request: ImageRequest,
    size: IntSize,
    urls: List<String>,
): List<ImageRequest> {
    if (size.width <= 0 || size.height <= 0) return emptyList()
    return urls.filter { it.isNotBlank() && it != request.data }.distinct().map { url ->
        request
            .newBuilder()
            .data(url)
            .size(size.width, size.height)
            .build()
    }
}

@Composable
internal fun PrefetchPlayerArtwork(
    request: ImageRequest,
    size: IntSize,
    urls: List<String> = LocalPlayerArtworkPrefetchUrls.current,
) {
    if (urls.isEmpty()) return
    val context = LocalPlatformContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(request, size, urls, context, active) {
        if (active) {
            val loader = SingletonImageLoader.get(context)
            artworkPrefetchRequests(request, size, urls).forEach { prefetch ->
                launch { loader.execute(prefetch) }
            }
        }
    }
}
