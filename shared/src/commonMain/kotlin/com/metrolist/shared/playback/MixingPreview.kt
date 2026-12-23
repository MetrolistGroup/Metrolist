package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** An editor draft played in place of the saved transition for its pair, so a transition can be heard before it is saved. */
object MixingPreview {
    private class Draft(
        val from: String,
        val to: String,
        val spec: MixingTransitionSpec,
    )

    private val draft = MutableStateFlow<Draft?>(null)
    private val playingState = MutableStateFlow(false)
    private val waitingState = MutableStateFlow(false)
    private val playheadState = MutableStateFlow<Double?>(null)
    private val stops = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var job: Job? = null
    private var controls: Controls? = null

    // A run still waiting for its track to load. A stop can't cancel a load the player already started, so a stopped run
    // stays to pause the track once it plays, even after end().
    private var loadingRun: Int? = null

    // Which play() call owns the states, so a replaced run can't reset its successor's.
    private var generation = 0

    /** A preview runs, from Play until it finishes or is stopped. */
    val playing: StateFlow<Boolean> = playingState.asStateFlow()

    /** Playback is held just before the blend because the blend isn't ready yet. */
    val waiting: StateFlow<Boolean> = waitingState.asStateFlow()

    /**
     * Seconds from the blend's start to what plays now: on the outgoing song's clock, then on the incoming song's once it
     * took over. Null when no preview plays.
     */
    val playhead: StateFlow<Double?> = playheadState.asStateFlow()

    /** Each press of Stop, so edits waiting to autoplay can be dropped. */
    val stopped: SharedFlow<Unit> = stops.asSharedFlow()

    /** [pair] with the draft as its transition, when the draft is for this pair. */
    fun apply(
        pair: MixingPair,
        from: String,
        to: String,
    ): MixingPair = draft.value?.takeIf { it.from == from && it.to == to }?.let { pair.copy(spec = it.spec) } ?: pair

    /** What a preview needs from a player. */
    interface Controls {
        /**
         * Changes whenever playback commits a new track, including when a blend hands over to the next song; 0 until the
         * track can be sought.
         */
        val playbackInstanceId: Long
        val isPlaying: Boolean

        /** Where playback is in its queue; the preview's own queue is [from, to]. */
        val queueIndex: Int
        val positionMs: Long
        val durationMs: Long

        /** The next song is loaded and its blend armed. */
        val isTransitionReady: Boolean

        /** Starts [from] then [to] as a queue of their own, in the mixed playlist's order. */
        fun playPair(
            from: SongItem,
            to: SongItem,
        )

        fun seekTo(positionMs: Long)

        fun pause()

        fun play()
    }

    /**
     * Plays [from] then [to] on [scope] with [spec] as their transition, from a few seconds before the blend, and pauses a
     * few seconds after the incoming song took over. Restarts a preview that is already playing.
     */
    fun play(
        scope: CoroutineScope,
        from: SongItem,
        to: SongItem,
        spec: MixingTransitionSpec,
        controls: Controls,
    ) {
        job?.cancel()
        val run = ++generation
        this.controls = controls
        draft.value = Draft(from.id, to.id, spec)
        reset()
        playingState.value = true
        job =
            scope.launch {
                try {
                    run(run, from, to, spec, controls)
                } finally {
                    if (generation == run) reset()
                }
            }
    }

    /** Stops the preview where it is; playing it again starts over. */
    fun stop() {
        if (!playingState.value) return
        stops.tryEmit(Unit)
        if (loadingRun == generation) {
            generation++
            reset()
        } else {
            cancel()
        }
        controls?.pause()
    }

    /** Goes back to the saved transitions; playback carries on. */
    fun end() {
        // A run stopped while loading still has to pause its track.
        if (loadingRun == null || loadingRun == generation) cancel() else generation++
        controls = null
        draft.value = null
    }

    private fun cancel() {
        generation++
        job?.cancel()
        job = null
        loadingRun = null
        reset()
    }

    private fun reset() {
        playingState.value = false
        waitingState.value = false
        playheadState.value = null
    }

    /**
     * Playback starts right away, [LEAD_MS] before the blend, while the player prepares the blend; it only waits, just
     * before the blend, when the blend isn't ready by then. Tracks are told apart by playback instance, since playback may
     * swap a song for its audio counterpart; another track than the pair's ends the preview without touching playback.
     */
    private suspend fun run(
        run: Int,
        from: SongItem,
        to: SongItem,
        spec: MixingTransitionSpec,
        controls: Controls,
    ) {
        val previous = controls.playbackInstanceId
        loadingRun = run
        controls.playPair(from, to)
        val outgoing =
            try {
                withTimeoutOrNull(TIMEOUT_MS) {
                    // A player between tracks reports instance 0. A playing track won't be resumed by its load, so a pause from now
                    // on sticks.
                    while (controls.playbackInstanceId.let { it == previous || it == 0L } || controls.queueIndex != 0 ||
                        controls.durationMs <= 0L || !controls.isPlaying
                    ) {
                        delay(POLL_MS)
                    }
                    controls.playbackInstanceId
                }
            } finally {
                if (loadingRun == run) loadingRun = null
            }
        if (generation != run) {
            // Stopped while loading: the load still started playback.
            controls.pause()
            return
        }
        outgoing ?: return
        controls.seekTo((spec.outgoingStartMs - LEAD_MS).coerceAtLeast(0L))
        var held = false
        var incoming: Long? = null
        var incomingSince = 0L
        var elsewhereMs = 0L
        while (true) {
            val instance = controls.playbackInstanceId
            val position = controls.positionMs
            if (instance == outgoing || instance == incoming) elsewhereMs = 0L
            when {
                instance == outgoing -> {
                    if (!held && !controls.isTransitionReady && position >= spec.outgoingStartMs - HOLD_MS) {
                        held = true
                        awaitTransition(controls, outgoing)
                    }
                    playheadState.value = (position - spec.outgoingStartMs) / 1000.0
                }

                instance == incoming || (incoming == null && instance != 0L && controls.queueIndex == 1) -> {
                    if (incoming == null) {
                        incoming = instance
                        incomingSince = position
                    }
                    playheadState.value = (position - spec.incomingStartMs) / 1000.0
                    if (position - incomingSince >= TAIL_MS) break
                }

                // Something else plays, unless the queue only lags behind a handover.
                else -> {
                    elsewhereMs += POLL_MS
                    if (elsewhereMs >= SETTLE_MS) return
                }
            }
            delay(POLL_MS)
        }
        controls.pause()
    }

    private suspend fun awaitTransition(
        controls: Controls,
        outgoing: Long,
    ) {
        controls.pause()
        waitingState.value = true
        // A blend that can't be prepared in time is skipped; the song just plays on. Something else playing meanwhile is left be.
        withTimeoutOrNull(TIMEOUT_MS) { while (!controls.isTransitionReady && controls.playbackInstanceId == outgoing) delay(POLL_MS) }
        waitingState.value = false
        if (controls.playbackInstanceId == outgoing) controls.play()
    }

    // The blend starts LEAD_MS after playback does; if it isn't ready HOLD_MS before it starts (the player drops a blend armed
    // under a second ahead), playback waits there.
    private const val LEAD_MS = 5_000L
    private const val HOLD_MS = 2_000L
    private const val TAIL_MS = 4_000L
    private const val SETTLE_MS = 1_000L
    private const val TIMEOUT_MS = 180_000L
    private const val POLL_MS = 50L
}
