package com.metrolist.shared.playback

/**
 * Every failure is eligible, because players report one only after their own recovery gave up. A song that times out while
 * the device is online is broken for the listener too; without a connection the next song could not play either.
 */
fun shouldSkipAfterPlaybackFailure(
    autoSkipNextOnError: Boolean,
    wantsPlayback: Boolean,
    networkConnected: Boolean,
    repeatOne: Boolean,
    stopsAfterCurrentSong: Boolean,
): Boolean = autoSkipNextOnError && wantsPlayback && networkConnected && !repeatOne && !stopsAfterCurrentSong

/** Stops after three failed songs in a row, until one plays for 30 seconds or the user makes another selection. */
class PlaybackFailureSkipBudget {
    private var consecutiveSkips = 0
    private var lastFailureId: Long? = null
    private var lastSelectionId: Long? = null
    private var healthyRequestId: Long? = null
    private var progressRequestId: Long? = null
    private var progressStartMs = 0L

    fun canAdvance(
        failureId: Long,
        selectionId: Long,
    ): Boolean = lastFailureId != failureId && (lastSelectionId != selectionId || consecutiveSkips < 3)

    fun tryAdvance(
        failureId: Long,
        selectionId: Long,
    ): Boolean {
        if (!canAdvance(failureId, selectionId)) return false
        if (lastSelectionId != selectionId) consecutiveSkips = 0
        lastFailureId = failureId
        lastSelectionId = selectionId
        consecutiveSkips++
        return true
    }

    fun observeProgress(
        requestId: Long,
        positionMs: Long,
    ) {
        if (progressRequestId != requestId || positionMs < progressStartMs) {
            progressRequestId = requestId
            progressStartMs = positionMs
        }
        if (positionMs - progressStartMs >= 30_000L && healthyRequestId != requestId) {
            healthyRequestId = requestId
            consecutiveSkips = 0
        }
    }
}
