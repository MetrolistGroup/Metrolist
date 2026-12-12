package com.metrolist.android.playback

import com.metrolist.shared.playback.PlaybackRecoveryBudget
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun <T : Any> withQueuePlaybackResolveDeadline(
    deadlineAtMs: Long,
    nowMs: () -> Long,
    block: suspend () -> T,
): T? {
    val remainingMs = deadlineAtMs - nowMs()
    if (remainingMs <= 0L) return null
    return withTimeoutOrNull(remainingMs) { block() }
}

internal fun queuePlaybackResolveBudget(
    nowMs: Long,
    clientOverrideId: String?,
    isPodcastEpisode: Boolean = false,
): PlaybackRecoveryBudget {
    val budget = PlaybackRecoveryBudget.starting(nowMs)
    // Samsung can spend 30 seconds waiting for pre-roll before preparation starts.
    // Externally hosted podcast episodes first exhaust the normal extraction attempts, then need a
    // second hosted-audio lookup, which does not fit the normal deadline.
    if (clientOverrideId == "TVHTML5_SAMSUNG" || isPodcastEpisode) {
        return budget.copy(deadlineAtMs = nowMs + 55_000L)
    }
    return budget
}
