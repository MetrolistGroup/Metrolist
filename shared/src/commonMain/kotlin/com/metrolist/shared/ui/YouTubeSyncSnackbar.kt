package com.metrolist.shared.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.metrolist.shared.auth.YouTubeSessionState
import com.metrolist.shared.auth.YouTubeSyncState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.try_again
import com.metrolist.shared.generated.resources.youtube_sync_failed
import com.metrolist.shared.youtube.logging.YtLogger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString

@Composable
fun YouTubeSyncSnackbar(snackbarHostState: SnackbarHostState) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(snackbarHostState) {
        YouTubeSyncState.failures
            .combine(PlaybackNetworkStateStore.state) { failures, network ->
                if (network.connected) failures.values.firstOrNull { !it.acknowledged } else null
            }.distinctUntilChangedBy { it?.id }
            .collectLatest { current ->
                val failure = current ?: return@collectLatest
                if (YouTubeSessionState.showExpiredSessionNotice.value) return@collectLatest
                YtLogger.w("YouTubeSync", "Sync failed operation=${failure.operation.substringBefore(':')}")
                val result =
                    snackbarHostState.showSnackbar(
                        message = getString(Res.string.youtube_sync_failed),
                        actionLabel = getString(Res.string.try_again),
                        withDismissAction = true,
                        duration = SnackbarDuration.Long,
                    )
                val pending = YouTubeSyncState.acknowledge(failure) ?: return@collectLatest
                if (result == SnackbarResult.ActionPerformed) {
                    scope.launch { pending.retry() }
                }
            }
    }
}
