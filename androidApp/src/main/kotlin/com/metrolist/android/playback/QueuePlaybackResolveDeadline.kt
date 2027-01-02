package com.metrolist.android.playback

import com.metrolist.shared.playback.PlaybackRecoveryBudget
import kotlinx.coroutines.withTimeoutOrNull

// Leave room for one player request at InnerTubeX's default timeout.
private const val PLAYER_REQUEST_TIMEOUT_MS = 8_000L

internal fun PlaybackRecoveryBudget.canRetryQueueResolution(
    nowMs: Long,
    delayMs: Long = 0L,
): Boolean = canStart(nowMs) && deadlineAtMs - nowMs >= delayMs + PLAYER_REQUEST_TIMEOUT_MS

internal suspend fun <T : Any> withQueuePlaybackResolveDeadline(
    deadlineAtMs: Long,
    nowMs: () -> Long,
    block: suspend () -> T,
): T? {
    val remainingMs = deadlineAtMs - nowMs()
    if (remainingMs <= 0L) return null
    return withTimeoutOrNull(remainingMs) { block() }
}
