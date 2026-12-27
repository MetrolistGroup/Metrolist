package com.metrolist.shared.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

object PlaybackNetworkRecovery {
    private val HANDOFF = 20.seconds

    // How long an interrupted song waits for a usable connection, and how long a song that has not started does.
    const val INTERRUPTED_STALL_LIMIT_MS = 600_000L
    const val START_STALL_LIMIT_MS = 120_000L
    private const val POSITION_JITTER_MS = 1_000L

    // A gap this much longer than the check interval means the system suspended the app and no attempt could run.
    private const val MAX_CHECK_GAP_MS = 2_000L
    private const val CHECK_INTERVAL_MS = 250L

    // A stream that plays this long without a stall no longer needs a replacement.
    private const val RESUMED_MS = 10_000L
    private const val RESUME_STALL_MS = 1_000L

    // The reported position of a stalled song can creep by a few milliseconds, which is not playback.
    private const val MIN_ADVANCE_MS = 25L

    fun handles(category: PlaybackFailureCategory): Boolean =
        category == PlaybackFailureCategory.NETWORK || category == PlaybackFailureCategory.TIMEOUT

    fun handles(
        failure: PlaybackFailure,
        preparationCategory: PlaybackFailureCategory,
    ): Boolean = handles(preparationCategory) || (failure.isMediaSourceFailure && handles(failure.category))

    /**
     * Runs [recover] until it ends or the interrupted stream has resumed by itself. A replacement would then only take
     * bandwidth from the stream that plays. [keepStream] tells whether the stream can carry on, and gets it ready to
     * report its next failure.
     */
    suspend fun untilResumed(
        positionMs: () -> Long,
        keepStream: () -> Boolean,
        recover: suspend () -> Unit,
    ) = coroutineScope {
        val recovery = launch { recover() }
        val observer =
            launch {
                var previousMs = positionMs()
                var playedMs = 0L
                var stalledMs = 0L
                while (true) {
                    delay(CHECK_INTERVAL_MS)
                    val position = positionMs()
                    if (position - previousMs >= MIN_ADVANCE_MS) {
                        playedMs += CHECK_INTERVAL_MS
                        stalledMs = 0L
                    } else {
                        stalledMs += CHECK_INTERVAL_MS
                        if (stalledMs >= RESUME_STALL_MS) playedMs = 0L
                    }
                    previousMs = position
                    if (stalledMs == 0L && playedMs >= RESUMED_MS && keepStream()) {
                        recovery.cancel()
                        break
                    }
                }
            }
        recovery.join()
        observer.cancel()
    }

    suspend fun recover(
        isCurrent: () -> Boolean,
        connected: () -> Boolean,
        wantsPlayback: () -> Boolean,
        positionMs: () -> Long,
        onReconnecting: (Boolean) -> Unit,
        stateChanges: Flow<Unit>,
        timeSource: TimeSource = TimeSource.Monotonic,
        stallLimitMs: Long = INTERRUPTED_STALL_LIMIT_MS,
        connectedStallLimitMs: () -> Long = { stallLimitMs },
        attemptTimeoutMs: Long = 30_000L,
        finishAfterDeadline: () -> Boolean = { false },
        retry: suspend () -> Boolean,
    ): Boolean =
        coroutineScope {
            val clock = timeSource.markNow()
            var previousTime = 0L
            var furthestPosition = positionMs()
            var stalledMs = 0L
            var connectedStalledMs = 0L
            var nextAttemptMs = 0L
            var backoffMs = 1_000L
            var attempt: Deferred<Boolean>? = null
            var recovered = false
            val revision = MutableStateFlow(0L)
            val observer = launch(start = CoroutineStart.UNDISPATCHED) { stateChanges.collect { revision.value++ } }
            var pausedAttemptRevision = -1L
            try {
                while (true) {
                    val now = clock.elapsedNow().inWholeMilliseconds
                    if (attempt?.isCompleted == true) {
                        if (attempt.await()) {
                            recovered = true
                            break
                        }
                        attempt = null
                        nextAttemptMs = now + backoffMs
                        backoffMs = (backoffMs * 2).coerceAtMost(10_000L)
                    }
                    if (!isCurrent()) break
                    if (!wantsPlayback()) {
                        stalledMs = 0L
                        connectedStalledMs = 0L
                        onReconnecting(false)
                        if (attempt != null) {
                            if (attempt.await()) {
                                recovered = true
                                break
                            }
                            attempt = null
                            pausedAttemptRevision = revision.value
                        }
                        val pausedRevision = revision.value
                        if (!connected() || pausedAttemptRevision == pausedRevision) {
                            revision.first { it != pausedRevision }
                            previousTime = clock.elapsedNow().inWholeMilliseconds
                            furthestPosition = positionMs()
                            nextAttemptMs = 0L
                            continue
                        }
                        pausedAttemptRevision = pausedRevision
                    }
                    val position = positionMs()
                    val sinceLastCheckMs = (now - previousTime).coerceAtMost(MAX_CHECK_GAP_MS)
                    // A stalling desktop clock steps back from its estimated to its measured position, so only a position past the
                    // furthest one is progress. A larger step back is a seek.
                    val moved = position > furthestPosition || position < furthestPosition - POSITION_JITTER_MS
                    stalledMs = if (!wantsPlayback() || moved) 0L else stalledMs + sinceLastCheckMs
                    connectedStalledMs = if (stalledMs == 0L || !connected()) 0L else connectedStalledMs + sinceLastCheckMs
                    previousTime = now
                    if (moved) furthestPosition = position
                    onReconnecting(stalledMs >= 1_000L)
                    if (stalledMs >= stallLimitMs || connectedStalledMs >= connectedStallLimitMs()) break
                    if (attempt == null && connected() && now >= nextAttemptMs) {
                        attempt =
                            async {
                                try {
                                    coroutineScope {
                                        val work = async { retry() }
                                        if (withTimeoutOrNull(attemptTimeoutMs) { work.join() } == null) {
                                            // Past the deadline, admitted work may finish and hand off its result in a bounded window.
                                            var handoff: TimeMark? = null
                                            while (work.isActive) {
                                                if (finishAfterDeadline()) {
                                                    handoff = timeSource.markNow()
                                                } else if (handoff == null || handoff.elapsedNow() >= HANDOFF || !isCurrent()) {
                                                    break
                                                }
                                                delay(CHECK_INTERVAL_MS)
                                            }
                                            work.cancel()
                                        }
                                        work.await()
                                    }
                                } catch (cancelled: CancellationException) {
                                    currentCoroutineContext().ensureActive()
                                    false
                                }
                            }
                    }
                    delay(CHECK_INTERVAL_MS)
                }
                recovered
            } finally {
                attempt?.cancel()
                observer.cancel()
                onReconnecting(false)
            }
        }
}
