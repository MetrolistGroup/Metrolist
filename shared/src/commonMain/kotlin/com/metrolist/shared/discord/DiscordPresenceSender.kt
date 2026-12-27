package com.metrolist.shared.discord

import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val PRESENCE_SEND_INTERVAL_MS = 5_000L

internal enum class DiscordPresenceKind { BROWSING, LOADING, PLAYING, PAUSED, CLEAR }

internal class DiscordPresenceSender(
    scope: CoroutineScope,
    private val send: suspend (String, ActivityPayload?) -> Boolean,
    private val nowMs: () -> Long = monotonicClock(),
) {
    private class Request(
        val frame: String,
        val source: ActivityPayload?,
        val kind: DiscordPresenceKind,
        val onSuccess: () -> Unit,
        val onFailure: () -> Unit,
        val expiresAt: TimeMark?,
    )

    private data class State(
        val ready: Boolean = false,
        val request: Request? = null,
        val connectionGeneration: Long = 0,
    )

    private val state = MutableStateFlow(State())
    private val worker =
        scope.launch {
            var nextSendAt = 0L
            while (isActive) {
                state.first { it.ready && it.request != null }
                delay((nextSendAt - nowMs()).coerceAtLeast(0L))
                val attempt = state.value
                val request = attempt.request
                if (!attempt.ready || request == null) continue
                // Finish paused sends before the final rate-limit interval reserved for clearing.
                val sendDeadline = request.expiresAt?.minus(PRESENCE_SEND_INTERVAL_MS.milliseconds)
                if (sendDeadline?.hasPassedNow() == true) {
                    if (state.compareAndSet(attempt, attempt.copy(request = null))) {
                        PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord paused presence missed its send window.")
                    }
                    continue
                }
                // A send already running when playback pauses must also leave time to clear.
                val sendTimeout = sendDeadline?.let { -it.elapsedNow() } ?: PRESENCE_SEND_INTERVAL_MS.milliseconds
                val sent = withTimeoutOrNull(sendTimeout) { send(request.frame, request.source) }
                // Leave margin under Discord's five presence updates per twenty seconds, including retries.
                nextSendAt = nowMs() + PRESENCE_SEND_INTERVAL_MS
                if (sent == true) {
                    PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord presence submitted to WebSocket (${request.kind}).")
                    if (state.compareAndSet(attempt, attempt.copy(request = null))) request.onSuccess()
                } else {
                    val reason = if (sent == null) "timed out" else "failed"
                    PlaybackEventLog.warn(PlaybackEventKind.SYNC, "Discord presence send $reason (${request.kind}).")
                    if (state.value == attempt) request.onFailure()
                }
            }
        }

    fun submit(
        frame: String,
        source: ActivityPayload?,
        kind: DiscordPresenceKind,
        onSuccess: () -> Unit,
        onFailure: () -> Unit,
        expiresAt: TimeMark? = null,
    ) {
        PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord presence queued ($kind).")
        state.update { it.copy(request = Request(frame, source, kind, onSuccess, onFailure, expiresAt)) }
    }

    fun setReady(ready: Boolean) {
        state.update { it.copy(ready = ready, connectionGeneration = it.connectionGeneration + 1) }
    }

    fun reset() {
        state.update { State(connectionGeneration = it.connectionGeneration + 1) }
    }

    fun stop() {
        reset()
        worker.cancel()
    }
}

private fun monotonicClock(): () -> Long {
    val start = TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
}
