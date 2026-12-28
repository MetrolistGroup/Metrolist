package com.metrolist.shared.deviceconnect

import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.MusicQueueSnapshot
import com.metrolist.shared.playback.PlaybackFailureSkipBudget
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

class DeviceConnectRemote(
    parentScope: CoroutineScope,
    private val localDeviceId: () -> String,
    private val send: suspend (String, DcSyncMessage) -> Boolean,
    private val transferTimeoutMs: Long = DEVICE_CONNECT_TRANSFER_TIMEOUT_MS,
    private val monotonicClockMs: () -> Long =
        run {
            val origin = TimeSource.Monotonic.markNow()
            val readClock: () -> Long = { origin.elapsedNow().inWholeMilliseconds + 1L }
            readClock
        },
    private val defaultDeviceId: () -> String? = { null },
    private val useLegacyShuffle: () -> Boolean = { false },
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val events = Channel<suspend () -> Unit>(128)
    private val _state = MutableStateFlow(DcSyncState())
    val state: StateFlow<DcSyncState> = _state.asStateFlow()
    val isActive: Boolean get() = state.value.sessionId != null
    val hasActiveOrPendingSession: Boolean get() = pendingDefaultPlayback != null || isActive

    val willStartRemotePlayback: Boolean get() = isActive || availableDefaultDevice() != null

    private fun availableDefaultDevice(): String? =
        defaultDeviceId()?.takeIf {
            !transferBlocked() && port?.canStartDefaultPlayback == true && it in peers && it != localDeviceId()
        }

    val isFollowing: Boolean get() = isActive && state.value.targetId != localDeviceId()
    val sessionPlaying: Boolean? get() = canonical?.takeIf { it.sessionId == state.value.sessionId }?.playback?.playing
    val queueRevision: Long? get() = canonical?.queueRevision
    val trackRevision: Long? get() = canonical?.trackRevision

    /** Whether this target may still move past another failed song. */
    val canSkipFailedTrack: Boolean
        get() = canonical?.let { failureSkips.canAdvance(it.trackRevision, selectionRevision) } == true

    @Volatile var transferBlocked: () -> Boolean = { false }

    @Volatile private var peers = emptySet<String>()
    private val wireQueueCache = DcWireQueueCache()
    private var lastClockBroadcastMs = 0L
    private val controllers = mutableSetOf<String>()
    private val ignoredIdleStatePeers = mutableSetOf<String>()
    private val completedPullSessions = mutableMapOf<String, String>()

    @Volatile private var port: DeviceConnectPlaybackPort? = null

    @Volatile private var canonical: DcPlaybackSnapshot? = null
    private var controllerAnchorMs = 0L

    @Volatile private var selectionRevision = 0L
    private var selectionSender: String? = null
    private var awaitingTarget: String? = null
    private var awaitingPull = false
    private var pullAfterConfirmation = false
    private var confirmedPullSessionId: String? = null
    private var pendingJob: Job? = null
    private var pendingGeneration = 0L
    private var applyJob: Job? = null
    private var tickJob: Job? = null
    private var extendJob: Job? = null
    private var lastEndedTrack = -1L

    @Volatile private var failureSkips = PlaybackFailureSkipBudget()

    // The failed track that waits for recommendations to follow it.
    private var skippingTrack: Long? = null

    @Volatile private var applyGeneration = 0L

    @Volatile private var advanceGeneration = 0L

    @Volatile private var applying = false

    private class PendingDefaultPlayback {
        var appliedLocally = false
    }

    @Volatile private var pendingDefaultPlayback: PendingDefaultPlayback? = null

    @Volatile private var defaultPlaybackGeneration = 0L

    init {
        scope.launch {
            for (event in events) {
                try {
                    event()
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    if (error !is CancellationException) {
                        PlaybackEventLog.error(
                            PlaybackEventKind.SYNC,
                            "DeviceConnect",
                            "Playback event handling failed",
                            error,
                        )
                    }
                    _state.value = _state.value.copy(error = DcSyncError.UNAVAILABLE)
                }
                if (canonical?.playback?.playing == true) {
                    startTicker()
                } else {
                    tickJob?.cancel()
                    tickJob = null
                }
            }
        }
    }

    private fun enqueue(event: suspend () -> Unit): Boolean =
        events.trySend(event).isSuccess.also { accepted ->
            if (!accepted) _state.value = _state.value.copy(error = DcSyncError.UNAVAILABLE)
        }

    fun reportError(error: DcSyncError) {
        enqueue { _state.value = _state.value.copy(error = error) }
    }

    fun cancelPendingDefaultPlayback() {
        defaultPlaybackGeneration++
        pendingDefaultPlayback = null
    }

    fun attach(playback: DeviceConnectPlaybackPort) {
        enqueue {
            if (port === playback) return@enqueue
            cancelApply()
            port = playback
            playback.setExternalReportingEnabled(enabled = !isFollowing, session = canonical?.playback?.scrobbleSession)
            _state.value = _state.value.copy(playbackAvailable = true)
            canonical?.let { applyCanonical(it) }
        }
    }

    fun detach(playback: DeviceConnectPlaybackPort) {
        if (port !== playback) return
        applyGeneration++
        port = null
        enqueue {
            if (port != null) return@enqueue
            cancelApply()
            _state.value = _state.value.copy(playbackAvailable = false)
        }
    }

    fun intercept(
        command: DcPlaybackCommand,
        expectedQueueRevision: Long? = null,
        expectedSessionId: String? = null,
        expectedQueue: MusicQueueSnapshot? = null,
        requireActiveSession: Boolean = false,
    ): Boolean {
        val pending = pendingDefaultPlayback
        val expectedSession = state.value.sessionId
        if (expectedSessionId != null && expectedSessionId != expectedSession) return true
        if (expectedSession == null && pending == null &&
            (
                requireActiveSession ||
                    command.action !in setOf(DcPlaybackAction.PLAY, DcPlaybackAction.SELECT, DcPlaybackAction.REPLACE_QUEUE) ||
                    availableDefaultDevice() == null ||
                    command.songs.any { !it.isDeviceConnectShareable } ||
                    (
                        command.action != DcPlaybackAction.REPLACE_QUEUE && expectedQueue != null &&
                            !DcLocalPlaybackState(queue = expectedQueue).isShareableDeviceConnectState()
                    )
            )
        ) {
            return false
        }
        val snapshot = canonical
        val revision = expectedQueueRevision ?: snapshot?.queueRevision ?: 0L
        // A seek calculated on the controller belongs to the episode it was displaying.
        val checkedCommand =
            if (command.action == DcPlaybackAction.SEEK && expectedSession != null && expectedQueue != null) {
                if (snapshot == null || snapshot.sessionId != expectedSession) return true
                val current = snapshot.playback.queue
                val index = expectedQueue.currentIndex
                val song = expectedQueue.displayedItems.getOrNull(index) ?: return true
                if (current.currentIndex != index || current.displayedItems.getOrNull(index)?.id != song.id) return true
                command.copy(expectedTrackRevision = command.expectedTrackRevision ?: snapshot.trackRevision)
            } else {
                command
            }
        val defaultPlaybackGeneration = defaultPlaybackGeneration
        val start = if (expectedSession == null && !requireActiveSession) PendingDefaultPlayback() else null
        if (start != null) pendingDefaultPlayback = start
        val accepted =
            enqueue {
                if (defaultPlaybackGeneration != this@DeviceConnectRemote.defaultPlaybackGeneration) return@enqueue
                if (expectedSession != null && expectedSession != state.value.sessionId) return@enqueue
                if (!isActive) {
                    // Follow a successful local fallback without retrying a failed transfer.
                    if (requireActiveSession && pending?.appliedLocally != true) return@enqueue
                    try {
                        startDefaultPlayback(command, expectedQueue, start)
                    } finally {
                        if (start != null && pendingDefaultPlayback === start) pendingDefaultPlayback = null
                    }
                    return@enqueue
                }
                pendingDefaultPlayback = null
                if (command.isQueueIndexed()) {
                    val displayed = (expectedQueue ?: port?.snapshot()?.queue)?.forDeviceConnect()
                    val current = canonical?.playback?.queue
                    if (displayed == null || current == null || !sameDcQueue(displayed, current) ||
                        (command.expectedTrackRevision != null && displayed.currentIndex != current.currentIndex)
                    ) {
                        _state.value = _state.value.copy(error = DcSyncError.STALE_QUEUE)
                        if (isFollowing) state.value.targetId?.let { requestState(it) }
                        return@enqueue
                    }
                }
                val commandRevision = if (expectedSession == null) canonical?.queueRevision ?: 0L else revision
                if (isFollowing) {
                    val target = state.value.targetId ?: return@enqueue
                    sendChecked(
                        target,
                        DcSyncMessage(
                            DcSyncMessageType.COMMAND,
                            sessionId = state.value.sessionId,
                            command = checkedCommand,
                            queueRevision = commandRevision,
                        ),
                    )
                } else {
                    handleCommand(localDeviceId(), checkedCommand, commandRevision)
                }
            }
        if (!accepted && start != null && pendingDefaultPlayback === start) pendingDefaultPlayback = null
        return true
    }

    fun transferTo(deviceId: String) {
        enqueue {
            if (deviceId == localDeviceId()) pullBack() else startTransfer(deviceId)
        }
    }

    /** Pauses the followed device and stops following it. */
    fun stopTarget() {
        enqueue {
            if (!isFollowing) return@enqueue
            val session = state.value.sessionId
            state.value.targetId?.let {
                // RELEASE alone pauses the player, but a track that is still loading for another controller would start again.
                val pause = DcPlaybackCommand(DcPlaybackAction.PAUSE)
                val _ = send(it, DcSyncMessage(DcSyncMessageType.COMMAND, sessionId = session, command = pause))
                val _ = send(it, DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = session, pause = true))
            }
            endSession(pause = true)
        }
    }

    fun discoverPlayback() {
        enqueue {
            if (isFollowing || transferBlocked()) return@enqueue
            // A paused target asks its controllers too. Real followers stay silent, and one that plays by itself answers with STATE.
            val candidates = (if (isActive) controllers else peers) - ignoredIdleStatePeers
            if (candidates.isEmpty() || port?.snapshot()?.playing != false) return@enqueue
            candidates.forEach { val _ = send(it, DcSyncMessage(DcSyncMessageType.ATTACH, auto = true)) }
        }
    }

    fun localStateChanged(trackChanged: Boolean = false) {
        if (applying) return
        val generation = applyGeneration
        enqueue {
            if (generation == applyGeneration && isActive && !isFollowing && !applying) observeLocal(trackChanged)
        }
    }

    // A media-session edit can select a new queue entry without going through handleCommand.
    fun localQueueEdited(
        previousEntries: List<MusicQueueEntry>,
        queue: MusicQueueSnapshot,
        selectionPositionMs: Long?,
    ) {
        val session = state.value.sessionId ?: return
        if (isFollowing) return
        val generation = applyGeneration
        val wasApplying = applying
        enqueue {
            val current = canonical ?: return@enqueue
            if (current.sessionId != session || isFollowing) return@enqueue
            if (!wasApplying && generation == applyGeneration) {
                observeLocal(forceTrackChanged = selectionPositionMs != null, explicitSelection = selectionPositionMs != null)
                return@enqueue
            }

            // An earlier command may have restored its queue. Replay the edit in order, preserving pause.
            val edit =
                if (queue.displayedItems.isEmpty()) {
                    DcPlaybackCommand(DcPlaybackAction.CLEAR)
                } else {
                    val restored = queue.forDeviceConnect()
                    // A pending skip can select a different occurrence before Android applies it.
                    val latest = current.playback.queue
                    val index =
                        if (selectionPositionMs == null && latest.currentIndex >= 0) {
                            if (previousEntries.size != latest.displayedItems.size ||
                                previousEntries.indices.any { previousEntries[it].song.id != latest.displayedItems[it].id }
                            ) {
                                commandError(localDeviceId(), DcSyncError.STALE_QUEUE)
                                applyCanonical(current)
                                return@enqueue
                            }
                            val key = previousEntries[latest.currentIndex].key
                            queue.displayedEntryKeys?.indexOf(key)?.takeIf { it >= 0 } ?: queue.currentIndex
                        } else {
                            queue.currentIndex
                        }
                    DcPlaybackCommand(
                        DcPlaybackAction.RESTORE_QUEUE,
                        queue = restored.copy(currentIndex = index),
                        positionMs = selectionPositionMs ?: 0L,
                        indices = if (selectionPositionMs != null) setOf(queue.currentIndex) else emptySet(),
                    )
                }
            handleCommand(localDeviceId(), edit, current.queueRevision)
        }
    }

    fun playbackEnded() {
        val ended = canonical ?: return
        if (isFollowing || applyJob?.isActive == true) return
        enqueue {
            val current = canonical ?: return@enqueue
            if (current.trackRevision != ended.trackRevision || current.sessionId != ended.sessionId ||
                lastEndedTrack == ended.trackRevision || skippingTrack == ended.trackRevision
            ) {
                return@enqueue
            }
            lastEndedTrack = ended.trackRevision
            if (!isFollowing) advanceNaturally()
        }
    }

    /** Reports that the target gave up on its current track. [skips] tells whether the target's settings allow moving on. */
    fun playbackFailed(skips: suspend () -> Boolean) {
        val failed = canonical ?: return
        if (isFollowing || applyJob?.isActive == true) return
        enqueue {
            val current = canonical ?: return@enqueue
            if (current.trackRevision != failed.trackRevision || current.sessionId != failed.sessionId || isFollowing ||
                current.playback.playbackError != null || skippingTrack == failed.trackRevision
            ) {
                return@enqueue
            }
            leaveFailedTrack(skips())
        }
    }

    fun onPeerConnected(peerId: String) {
        enqueue { peers += peerId }
    }

    fun onPeerDisconnected(
        peerId: String,
        intentional: Boolean,
    ) {
        enqueue {
            peers -= peerId
            if (isFollowing && peerId == state.value.targetId) {
                endSession(pause = true, error = DcSyncError.UNAVAILABLE.takeUnless { intentional })
            } else {
                removeController(peerId)
            }
            // Late messages cannot outlive the connection that carried them.
            ignoredIdleStatePeers -= peerId
            completedPullSessions -= peerId
        }
    }

    suspend fun stopAndAwait(
        pause: Boolean = true,
        clearPeers: Boolean = true,
    ) {
        cancelPendingDefaultPlayback()
        val stopped = CompletableDeferred<Unit>()
        events.send {
            try {
                val shouldPause = pause && isActive
                notifyPeersOfStop()
                endSession(shouldPause)
                if (clearPeers) {
                    peers = emptySet()
                    ignoredIdleStatePeers.clear()
                    completedPullSessions.clear()
                }
            } finally {
                stopped.complete(Unit)
            }
        }
        stopped.await()
    }

    fun close() {
        applyGeneration++
        scope.cancel()
        events.close()
    }

    fun onMessage(
        peerId: String,
        message: DcSyncMessage,
    ) {
        enqueue {
            if (peerId !in peers) return@enqueue
            when (message.type) {
                DcSyncMessageType.ATTACH -> {
                    handleAttach(peerId, message.auto)
                }

                DcSyncMessageType.TRANSFER -> {
                    handleTransfer(peerId, message)
                }

                DcSyncMessageType.PULL -> {
                    handlePull(peerId, message)
                }

                DcSyncMessageType.STATE -> {
                    receiveState(peerId, message)
                }

                DcSyncMessageType.UPDATE -> {
                    receiveUpdate(peerId, message)
                }

                DcSyncMessageType.COMMAND -> {
                    if (!isFollowing && peerId in controllers && message.sessionId == state.value.sessionId) {
                        message.command?.let { handleCommand(peerId, it, message.queueRevision) }
                    }
                }

                DcSyncMessageType.RELEASE -> {
                    handleRelease(peerId, message)
                }

                DcSyncMessageType.ERROR -> {
                    handleError(peerId, message)
                }
            }
        }
    }

    private suspend fun startDefaultPlayback(
        command: DcPlaybackCommand,
        expectedQueue: MusicQueueSnapshot?,
        start: PendingDefaultPlayback?,
    ) {
        val playback = port ?: return fail(DcSyncError.UNAVAILABLE)
        val local = playback.snapshot()
        if (command.isQueueIndexed() && expectedQueue != null && !sameDcQueue(expectedQueue, local.queue)) {
            return fail(DcSyncError.STALE_QUEUE)
        }
        val next = reduceDcPlayback(local, command, useLegacyShuffle())?.playback ?: return fail(DcSyncError.INVALID_MESSAGE)
        if (!validDcPlayback(next)) return fail(DcSyncError.INVALID_MESSAGE)
        val target = if (start != null) availableDefaultDevice() else null
        val snapshot = DcPlaybackSnapshot(newId(), 1L, 1L, 1L, next, monotonicClockMs(), newId())
        if (target != null && next.isShareableDeviceConnectState() &&
            fitsTransport(DcSyncMessageType.TRANSFER, snapshot.copy(playback = next.forWire()))
        ) {
            startTransfer(target, next)
        } else {
            playback.apply(snapshot, next.positionMs) { port === playback && !isActive }
            start?.appliedLocally = port === playback && !isActive
        }
    }

    private suspend fun startTransfer(
        deviceId: String,
        requestedPlayback: DcLocalPlaybackState? = null,
    ) {
        val playback = port ?: return fail(DcSyncError.UNAVAILABLE)
        if (deviceId !in peers) return fail(DcSyncError.UNAVAILABLE)
        if (transferBlocked()) return fail(DcSyncError.NOT_ALLOWED)
        completedPullSessions -= deviceId
        val previousTarget = state.value.targetId?.takeIf { isFollowing && it != deviceId }
        val local = (requestedPlayback ?: playback.snapshot()).forWire()
        val session = newId()
        if (local.queue.displayedItems.isEmpty()) {
            previousTarget?.let {
                val _ =
                    send(
                        it,
                        DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = state.value.sessionId, pause = true),
                    )
            }
            beginControlling(deviceId, session, null)
            if (!send(deviceId, DcSyncMessage(DcSyncMessageType.ATTACH))) abortControlling(DcSyncError.UNAVAILABLE)
            return
        }
        if (!validDcPlayback(local)) return fail(DcSyncError.INVALID_MESSAGE)
        if (!local.isShareableDeviceConnectState()) return fail(DcSyncError.UNSHAREABLE_QUEUE)
        val snapshot =
            DcPlaybackSnapshot(
                sessionId = session,
                revision = 1L,
                queueRevision = 1L,
                trackRevision = 1L,
                playback = local,
                anchorTimeMs = monotonicClockMs(),
                queueStateId = newId(),
            )
        if (!fitsTransport(DcSyncMessageType.TRANSFER, snapshot)) return fail(DcSyncError.TOO_LARGE)
        previousTarget?.let { val _ = send(it, DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = state.value.sessionId, pause = true)) }
        beginControlling(deviceId, session, snapshot)
        if (!send(deviceId, DcSyncMessage(DcSyncMessageType.TRANSFER, sessionId = session, snapshot = snapshot))) {
            abortControlling(DcSyncError.UNAVAILABLE)
        }
    }

    private suspend fun pullBack() {
        if (!isFollowing) return
        val target = state.value.targetId ?: return
        if (transferBlocked()) return fail(DcSyncError.NOT_ALLOWED)
        if (awaitingTarget != null && !awaitingPull) {
            // The target may retain an existing session ID. Wait for its state before requesting the handoff.
            pullAfterConfirmation = true
            return
        }
        if (!send(target, DcSyncMessage(DcSyncMessageType.PULL, sessionId = state.value.sessionId))) {
            fail(DcSyncError.UNAVAILABLE)
            return
        }
        startPendingTimeout(target, pullingBack = true)
    }

    private suspend fun beginControlling(
        deviceId: String,
        sessionId: String,
        snapshot: DcPlaybackSnapshot?,
    ) {
        if (!isFollowing) notifyPeersOfStop()
        ignoredIdleStatePeers -= deviceId
        pullAfterConfirmation = false
        confirmedPullSessionId = null
        cancelApply()
        tickJob?.cancel()
        tickJob = null
        controllers.clear()
        canonical = snapshot
        controllerAnchorMs = monotonicClockMs()
        _state.value =
            DcSyncState(sessionId = sessionId, targetId = deviceId, playbackAvailable = port != null)
        pendingDefaultPlayback = null
        port?.setExternalReportingEnabled(enabled = false, session = null)
        port?.setAudioOutputEnabled(false)
        port?.setControllerPlayback(
            (snapshot?.playback ?: DcLocalPlaybackState()).copy(positionMs = snapshot?.playback?.positionMs ?: 0L),
            provisional = true,
        )
        startPendingTimeout(deviceId)
    }

    private fun startPendingTimeout(
        deviceId: String,
        pullingBack: Boolean = false,
    ) {
        awaitingTarget = deviceId
        awaitingPull = pullingBack
        val generation = ++pendingGeneration
        pendingJob?.cancel()
        pendingJob =
            scope.launch {
                delay(transferTimeoutMs.milliseconds)
                enqueue {
                    if (awaitingTarget == deviceId && pendingGeneration == generation) abortControlling(DcSyncError.UNAVAILABLE)
                }
            }
    }

    private fun clearPending() {
        pendingGeneration++
        awaitingTarget = null
        awaitingPull = false
        pendingJob?.cancel()
        pendingJob = null
    }

    private suspend fun abortControlling(error: DcSyncError? = null) {
        if (awaitingPull && !pullAfterConfirmation) {
            clearPending()
            if (error != null) fail(error)
            return
        }
        if (isFollowing && pullAfterConfirmation && confirmedPullSessionId != null) {
            val current = state.value
            current.targetId?.let { send(it, DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = confirmedPullSessionId, pause = true)) }
        }
        endSession(pause = true, error = error)
    }

    private suspend fun receiveState(
        peerId: String,
        message: DcSyncMessage,
    ) {
        val snapshot = message.snapshot ?: return
        if (snapshot.sessionId.isBlank() || !validDcPlayback(snapshot.playback) || !snapshot.playback.isShareableDeviceConnectState()) {
            sendError(peerId, DcSyncError.INVALID_MESSAGE)
            return
        }
        if (completedPullSessions[peerId] == snapshot.sessionId) return
        if (!isFollowing) {
            // A controller that publishes its own session has stopped following this device.
            val idle = port?.snapshot()?.playing == false
            removeController(peerId)
            if (isActive || peerId in ignoredIdleStatePeers || transferBlocked() || !idle) {
                return declineSession(peerId, snapshot.sessionId)
            }
            beginControlling(peerId, snapshot.sessionId, null)
        }
        if (peerId != state.value.targetId) return declineSession(peerId, snapshot.sessionId)
        if (pullAfterConfirmation && awaitingPull) return
        val current = canonical
        if (current != null && current.sessionId == snapshot.sessionId) {
            if (snapshot.revision < current.revision || (snapshot.revision == current.revision && applyJob?.isActive == true)) return
            if (message.selectionRevision > current.revision && message.selectionRevision <= snapshot.revision) {
                port?.onRemoteSelection()
            }
        }
        clearPending()
        canonical = snapshot
        controllerAnchorMs = monotonicClockMs()
        _state.value =
            _state.value.copy(sessionId = snapshot.sessionId, playbackAvailable = port != null, error = snapshot.playback.playbackError)
        if (pullAfterConfirmation) {
            confirmedPullSessionId = snapshot.sessionId
            if (send(peerId, DcSyncMessage(DcSyncMessageType.PULL, sessionId = snapshot.sessionId))) {
                startPendingTimeout(peerId, pullingBack = true)
            } else {
                abortControlling(DcSyncError.UNAVAILABLE)
            }
            return
        }
        applyCanonical(snapshot)
    }

    /** Without this reply the sender keeps a controller that never follows it, and stops looking for other playback. */
    private suspend fun declineSession(
        peerId: String,
        sessionId: String,
    ) {
        val _ = send(peerId, DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = sessionId))
    }

    private suspend fun removeController(peerId: String) {
        if (!controllers.remove(peerId)) return
        if (controllers.isEmpty()) endSession(pause = false) else publishState()
    }

    private suspend fun receiveUpdate(
        peerId: String,
        message: DcSyncMessage,
    ) {
        if (!isFollowing || peerId != state.value.targetId || message.sessionId != state.value.sessionId) return
        val current =
            canonical ?: run {
                requestState(peerId)
                return
            }
        if (message.revision < current.revision) return
        if (message.queueRevision != current.queueRevision || message.queueStateId.isBlank() ||
            message.queueStateId != current.queueStateId || message.trackRevision < current.trackRevision
        ) {
            requestState(peerId)
            return
        }
        val playback =
            current.playback.copy(
                positionMs = message.positionMs,
                durationMs = message.durationMs,
                playing = message.playing,
                speed = message.speed,
                pitch = message.pitch ?: current.playback.pitch,
                volume = message.volume,
                repeatMode = message.repeatMode,
                ready = message.ready,
                canExtendQueue = message.canExtendQueue,
                playbackError = message.playbackError,
                scrobbleSession = message.scrobbleSession,
                queue = current.playback.queue.copy(currentIndex = message.index),
            )
        if (!validDcPlaybackScalars(playback)) {
            sendError(peerId, DcSyncError.INVALID_MESSAGE)
            return
        }
        val updated = current.copy(revision = message.revision, trackRevision = message.trackRevision, playback = playback)
        if (message.selectionRevision > current.revision && message.selectionRevision <= updated.revision) {
            port?.onRemoteSelection()
        }
        canonical = updated
        controllerAnchorMs = monotonicClockMs()
        updatePlaybackError(current.playback.playbackError, playback.playbackError)
        applyCanonical(updated)
    }

    private suspend fun requestState(peerId: String) = sendChecked(peerId, DcSyncMessage(DcSyncMessageType.ATTACH))

    private suspend fun handleAttach(
        peerId: String,
        auto: Boolean,
    ) {
        if (isFollowing) return if (auto) Unit else sendError(peerId, DcSyncError.NOT_ALLOWED)
        if (transferBlocked()) return if (auto) Unit else sendError(peerId, DcSyncError.NOT_ALLOWED)
        val starting = canonical == null
        if (starting) {
            if (auto && port?.snapshot()?.let { it.playing && it.queue.displayedItems.isNotEmpty() } != true) return
            if (!startTargetSessionFromLocal(peerId)) return
        }
        controllers += peerId
        publishState()
        if (starting) canonical?.let { port?.acknowledge(it) }
        sendSnapshot(peerId)
    }

    private suspend fun startTargetSessionFromLocal(requester: String): Boolean {
        val local = port?.snapshot()?.forWire()
        if (local == null || !validDcPlayback(local)) {
            sendError(requester, DcSyncError.UNAVAILABLE)
            return false
        }
        if (!local.isShareableDeviceConnectState()) {
            sendError(requester, DcSyncError.UNSHAREABLE_QUEUE)
            return false
        }
        val initial =
            DcPlaybackSnapshot(
                sessionId = newId(),
                revision = 1L,
                queueRevision = 1L,
                trackRevision = 1L,
                playback = local,
                anchorTimeMs = monotonicClockMs(),
                queueStateId = newId(),
            )
        if (!fitsTransport(DcSyncMessageType.STATE, initial)) {
            sendError(requester, DcSyncError.TOO_LARGE)
            return false
        }
        selectionRevision = 0L
        selectionSender = null
        canonical = initial
        return true
    }

    private suspend fun handleTransfer(
        peerId: String,
        message: DcSyncMessage,
    ) {
        val snapshot = message.snapshot ?: return
        if (isFollowing && peerId == state.value.targetId) {
            if (message.sessionId != state.value.sessionId || snapshot.sessionId != message.sessionId) return
            receiveTransferBack(snapshot)
            return
        }
        if (transferBlocked()) return sendError(peerId, DcSyncError.NOT_ALLOWED)
        if (snapshot.sessionId.isBlank() || !validDcPlayback(snapshot.playback) || !snapshot.playback.isShareableDeviceConnectState()) {
            return sendError(peerId, DcSyncError.INVALID_MESSAGE)
        }
        if (isFollowing) {
            state.value.targetId?.let {
                val _ =
                    send(
                        it,
                        DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = state.value.sessionId, pause = true),
                    )
            }
            endSession(pause = false)
        }
        val volume = port?.snapshot()?.volume ?: return sendError(peerId, DcSyncError.UNAVAILABLE)
        val previous = canonical
        val adopted =
            snapshot.copy(
                playback = snapshot.playback.copy(volume = volume),
                sessionId = previous?.sessionId ?: snapshot.sessionId,
                revision = (previous?.revision ?: 0L) + 1L,
                queueRevision = (previous?.queueRevision ?: 0L) + 1L,
                trackRevision = (previous?.trackRevision ?: 0L) + 1L,
                anchorTimeMs = monotonicClockMs(),
                queueStateId = newId(),
            )
        if (!fitsTransport(DcSyncMessageType.STATE, adopted)) return sendError(peerId, DcSyncError.TOO_LARGE)
        selectionRevision = adopted.revision
        selectionSender = peerId
        port?.onRemoteSelection()
        canonical = adopted
        controllers += peerId
        publishState()
        if (adopted.playback.explicitRadioQueue && adopted.playback.queue.displayedItems.size == 1) port?.onExplicitRadioRequest()
        applyCanonical(adopted, seek = true)
        broadcastSnapshot()
    }

    private suspend fun receiveTransferBack(snapshot: DcPlaybackSnapshot) {
        if (!validDcPlayback(snapshot.playback) || !snapshot.playback.isShareableDeviceConnectState()) return
        port?.onRemoteSelection()
        if (pullAfterConfirmation) state.value.targetId?.let { completedPullSessions[it] = snapshot.sessionId }
        clearPending()
        cancelApplyAndWait()
        tickJob?.cancel()
        tickJob = null
        val playback = port
        _state.value = DcSyncState(playbackAvailable = playback != null)
        canonical = null
        wireQueueCache.clear()
        pullAfterConfirmation = false
        confirmedPullSessionId = null
        playback?.setControllerPlayback(null)
        playback?.setExternalReportingEnabled(enabled = true, session = snapshot.playback.scrobbleSession)
        playback?.setAudioOutputEnabled(true)
        if (playback != null) {
            if (snapshot.playback.explicitRadioQueue && snapshot.playback.queue.displayedItems.size == 1) playback.onExplicitRadioRequest()
            playback.apply(snapshot, snapshot.playback.positionMs) { port === playback && !isActive }
        }
    }

    private suspend fun handlePull(
        peerId: String,
        message: DcSyncMessage,
    ) {
        if (isFollowing || peerId !in controllers || message.sessionId != state.value.sessionId) return
        val current = canonical ?: return
        val handoff = current.copy(playback = current.playback.copy(positionMs = targetPosition(current)))
        if (!send(peerId, DcSyncMessage(DcSyncMessageType.TRANSFER, sessionId = current.sessionId, snapshot = handoff))) {
            fail(DcSyncError.UNAVAILABLE)
            return
        }
        controllers -= peerId
        controllers.toList().forEach { val _ = send(it, DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = current.sessionId)) }
        endSession(pause = true)
    }

    private suspend fun handleRelease(
        peerId: String,
        message: DcSyncMessage,
    ) {
        if (message.sessionId != state.value.sessionId) return
        if (isFollowing) {
            if (peerId == state.value.targetId) endSession(pause = true)
            return
        }
        if (peerId !in controllers) return
        if (message.pause) port?.setPlaying(false)
        removeController(peerId)
    }

    private suspend fun handleError(
        peerId: String,
        message: DcSyncMessage,
    ) {
        val error = message.error ?: DcSyncError.UNAVAILABLE
        when {
            isFollowing && peerId == state.value.targetId && awaitingTarget == peerId -> abortControlling(error)
            peerId == state.value.targetId || peerId in controllers -> _state.value = _state.value.copy(error = error)
        }
    }

    private suspend fun handleCommand(
        sender: String,
        command: DcPlaybackCommand,
        expectedQueue: Long,
        allowExtend: Boolean = true,
    ) {
        val current = canonical ?: return
        // A queue rebuilt around the current track would drop edits the sender has not seen.
        val replacesAroundTrack =
            command.action == DcPlaybackAction.REPLACE_QUEUE && command.expectedTrackRevision != null
        if (((command.isQueueIndexed() || replacesAroundTrack) && expectedQueue != current.queueRevision) ||
            (command.action == DcPlaybackAction.REPLACE_CURRENT && command.expectedTrackRevision == null) ||
            (command.expectedTrackRevision != null && command.expectedTrackRevision != current.trackRevision)
        ) {
            commandError(sender, DcSyncError.STALE_QUEUE)
            if (sender != localDeviceId()) sendSnapshot(sender)
            return
        }
        val base = current.playback.copy(positionMs = targetPosition(current))
        val change =
            reduceDcPlayback(base, command, useLegacyShuffle()) ?: run {
                commandError(sender, DcSyncError.INVALID_MESSAGE)
                return
            }
        val changedPlayback =
            if (change.trackChanged || command.action == DcPlaybackAction.PLAY) {
                change.playback.copy(playbackError = null)
            } else {
                change.playback
            }
        val playback = if (changedPlayback.queue === current.playback.queue) changedPlayback else wireQueueCache.sanitize(changedPlayback)
        val queueChanged =
            !sameDcQueue(current.playback.queue, playback.queue) ||
                current.playback.explicitRadioQueue != playback.explicitRadioQueue ||
                current.playback.recommendationsLocked != playback.recommendationsLocked
        if (!(if (queueChanged) validDcPlayback(playback) else validDcPlaybackScalars(playback))) {
            commandError(sender, DcSyncError.INVALID_MESSAGE)
            return
        }
        if (queueChanged && !playback.isShareableDeviceConnectState()) {
            commandError(sender, DcSyncError.UNSHAREABLE_QUEUE)
            return
        }
        val updated =
            current.copy(
                revision = current.revision + 1,
                queueRevision = current.queueRevision + if (queueChanged) 1 else 0,
                trackRevision = current.trackRevision + if (change.trackChanged) 1 else 0,
                playback = playback,
                anchorTimeMs = monotonicClockMs(),
                queueStateId = if (queueChanged) newId() else current.queueStateId,
            )
        if (queueChanged && !fitsTransport(DcSyncMessageType.STATE, updated)) {
            commandError(sender, DcSyncError.TOO_LARGE)
            return
        }
        // Automatic advances and extension completions re-enter without a new selection.
        val selection =
            allowExtend && (
                change.trackChanged || command.action == DcPlaybackAction.NEXT ||
                    command.action == DcPlaybackAction.PREVIOUS || command.action == DcPlaybackAction.REPLACE_QUEUE
            )
        if (selection && (sender != localDeviceId() || command.action == DcPlaybackAction.REMOVE)) port?.onRemoteSelection()
        val seek = change.trackChanged || command.action in setOf(DcPlaybackAction.SEEK, DcPlaybackAction.PREVIOUS)
        if (allowExtend && (
                queueChanged || seek ||
                    command.action in
                    setOf(
                        DcPlaybackAction.PLAY,
                        DcPlaybackAction.PAUSE,
                        DcPlaybackAction.NEXT,
                        DcPlaybackAction.REPEAT,
                        DcPlaybackAction.REPLACE_QUEUE,
                    )
            )
        ) {
            cancelExtension()
        }
        if (allowExtend && command.action == DcPlaybackAction.NEXT && extendQueueBeforeNext(sender, command, current)) return
        if (command.action == DcPlaybackAction.VOLUME) {
            val target = port ?: return commandError(sender, DcSyncError.UNAVAILABLE)
            target.setVolume(playback.volume)
        }
        if (command.action == DcPlaybackAction.REPLACE_QUEUE && command.explicitRadioQueue) port?.onExplicitRadioRequest()
        if (selection) {
            selectionRevision = updated.revision
            selectionSender = sender
        }
        canonical = updated
        updatePlaybackError(current.playback.playbackError, playback.playbackError)
        publishState()
        if (command.action != DcPlaybackAction.VOLUME) applyCanonical(updated, seek = seek)
        if (queueChanged) broadcastSnapshot() else broadcastUpdate(seek)
    }

    private suspend fun commandError(
        sender: String,
        error: DcSyncError,
    ) {
        if (sender == localDeviceId()) _state.value = _state.value.copy(error = error) else sendError(sender, error)
    }

    private suspend fun observeLocal(
        forceTrackChanged: Boolean,
        explicitSelection: Boolean = false,
    ) {
        val current = canonical ?: return
        val observed = port?.snapshot()?.let(wireQueueCache::sanitize) ?: return
        val queueChanged = !sameDcQueue(current.playback.queue, observed.queue)
        if (!(if (queueChanged) validDcPlayback(observed) else validDcPlaybackScalars(observed))) return
        val trackChanged =
            forceTrackChanged || current.playback.queue.currentIndex != observed.queue.currentIndex ||
                current.playback.queue.displayedItems
                    .getOrNull(current.playback.queue.currentIndex)
                    ?.id !=
                observed.queue.displayedItems
                    .getOrNull(observed.queue.currentIndex)
                    ?.id
        val local =
            if (!trackChanged && !observed.ready &&
                (current.playback.playbackError != null || skippingTrack == current.trackRevision)
            ) {
                observed.copy(
                    playing = current.playback.playing,
                    positionMs = current.playback.positionMs,
                    speed = current.playback.speed,
                    pitch = current.playback.pitch,
                    playbackError = current.playback.playbackError,
                )
            } else {
                observed
            }
        if ((queueChanged || trackChanged) && !local.isShareableDeviceConnectState()) {
            _state.value = _state.value.copy(error = DcSyncError.UNSHAREABLE_QUEUE)
            applyCanonical(current)
            return
        }
        val playingChanged = applyJob?.isActive != true && local.ready && local.playing != current.playback.playing
        val changed =
            queueChanged || trackChanged || local.repeatMode != current.playback.repeatMode ||
                local.recommendationsLocked != current.playback.recommendationsLocked ||
                local.title != current.playback.title || local.ready != current.playback.ready || local.volume != current.playback.volume ||
                local.pitch != current.playback.pitch || playingChanged ||
                local.canExtendQueue != current.playback.canExtendQueue || local.playbackError != current.playback.playbackError ||
                (local.durationMs > 0L && local.durationMs != current.playback.durationMs)
        if (!changed) {
            canonical =
                current.copy(
                    playback =
                        current.playback.copy(
                            queue = local.queue,
                            scrobbleSession = local.scrobbleSession,
                            durationMs = local.durationMs.takeIf { it > 0 } ?: current.playback.durationMs,
                        ),
                )
            // Follow the audible clock after load or seek completes so controllers do not run ahead.
            val latest = canonical ?: return
            if (applyJob?.isActive != true && local.ready && local.playing && latest.playback.playing &&
                abs(local.positionMs - targetPosition(latest)) > TARGET_REANCHOR_TOLERANCE_MS
            ) {
                canonical =
                    latest.copy(
                        revision = latest.revision + 1,
                        anchorTimeMs = monotonicClockMs(),
                        playback = latest.playback.copy(positionMs = local.positionMs),
                    )
                broadcastUpdate()
            }
            return
        }
        val playback =
            if (trackChanged || local.ready != current.playback.ready || playingChanged ||
                local.playbackError != current.playback.playbackError
            ) {
                local
            } else {
                local.copy(positionMs = targetPosition(current), playing = current.playback.playing, speed = current.playback.speed)
            }
        val updated =
            current.copy(
                playback = playback,
                anchorTimeMs = monotonicClockMs(),
                revision = current.revision + 1,
                queueRevision = current.queueRevision + if (queueChanged) 1 else 0,
                trackRevision = current.trackRevision + if (trackChanged) 1 else 0,
                queueStateId = if (queueChanged) newId() else current.queueStateId,
            )
        if (queueChanged && !fitsTransport(DcSyncMessageType.STATE, updated)) {
            _state.value = _state.value.copy(error = DcSyncError.TOO_LARGE)
            applyCanonical(current)
            return
        }
        if (explicitSelection) {
            selectionRevision = updated.revision
            selectionSender = localDeviceId()
        }
        canonical = updated
        updatePlaybackError(current.playback.playbackError, playback.playbackError)
        publishState()
        port?.acknowledge(updated)
        if (queueChanged || local.title != current.playback.title ||
            local.recommendationsLocked != current.playback.recommendationsLocked
        ) {
            broadcastSnapshot()
        } else {
            broadcastUpdate()
        }
    }

    private suspend fun extendQueueBeforeNext(
        sender: String,
        command: DcPlaybackCommand,
        current: DcPlaybackSnapshot,
        natural: Boolean = false,
        failed: Boolean = false,
    ): Boolean {
        val playback = port ?: return false
        if ((current.playback.finite && !playback.canExtendFiniteQueue) || current.playback.recommendationsLocked ||
            current.playback.repeatMode == DcRepeatMode.ALL || current.playback.queue.currentIndex < 0 ||
            current.playback.queue.currentIndex != current.playback.queue.displayedItems.lastIndex
        ) {
            return false
        }
        if (extendJob?.isActive == true) return true
        // Publish the choice now. Only a successful append can advance the queue revision.
        val pending = if (natural) current else current.copy(revision = current.revision + 1)
        if (!natural) {
            canonical = pending
            selectionRevision = pending.revision
            selectionSender = sender
            broadcastUpdate()
        }
        val selectedIndex = current.playback.queue.currentIndex
        val selectedId =
            current.playback.queue.displayedItems[selectedIndex]
                .id
        val generation = advanceGeneration
        extendJob =
            scope.launch {
                fun shouldCommit(): Boolean {
                    val latest = canonical
                    return generation == advanceGeneration && port === playback && latest != null &&
                        latest.sessionId == current.sessionId &&
                        latest.queueRevision == current.queueRevision && latest.trackRevision == current.trackRevision &&
                        latest.playback.playing == current.playback.playing && latest.playback.repeatMode == current.playback.repeatMode
                }
                var rejection: DcSyncError? = null
                val extended =
                    try {
                        playback
                            .extendQueue(
                                shouldCommit = ::shouldCommit,
                                acceptCandidate = { candidate ->
                                    val staged = candidate.forWire()
                                    val sameSelection =
                                        staged.queue.currentIndex == selectedIndex &&
                                            staged.queue.displayedItems
                                                .getOrNull(selectedIndex)
                                                ?.id == selectedId
                                    rejection =
                                        when {
                                            !validDcPlayback(staged) || !sameSelection -> DcSyncError.INVALID_MESSAGE

                                            !staged.isShareableDeviceConnectState() -> DcSyncError.UNSHAREABLE_QUEUE

                                            !fitsTransport(
                                                DcSyncMessageType.STATE,
                                                pending.copy(
                                                    revision = pending.revision + 1,
                                                    queueRevision = current.queueRevision + 1,
                                                    playback = staged,
                                                    anchorTimeMs = monotonicClockMs(),
                                                    queueStateId = newId(),
                                                ),
                                            ) -> DcSyncError.TOO_LARGE

                                            else -> null
                                        }
                                    rejection == null && shouldCommit()
                                },
                            )?.forWire()
                    } catch (_: Exception) {
                        currentCoroutineContext().ensureActive()
                        rejection = DcSyncError.UNAVAILABLE
                        null
                    }
                enqueue {
                    val latest = canonical ?: return@enqueue
                    if (generation != advanceGeneration || port !== playback ||
                        latest.sessionId != current.sessionId || latest.trackRevision != current.trackRevision ||
                        latest.playback.playing != current.playback.playing || latest.playback.repeatMode != current.playback.repeatMode ||
                        (
                            !sameDcQueue(latest.playback.queue, current.playback.queue) &&
                                (extended == null || !sameDcQueue(latest.playback.queue, extended.queue))
                        ) ||
                        (
                            natural && !failed && (
                                !latest.playback.playing ||
                                    (latest.playback.durationMs > 0 && targetPosition(latest) < latest.playback.durationMs - 750L)
                            )
                        )
                    ) {
                        return@enqueue
                    }
                    rejection?.let {
                        commandError(sender, it)
                        if (failed) stopAtFailedTrack()
                        return@enqueue
                    }
                    if (extended != null && !sameDcQueue(extended.queue, current.playback.queue)) {
                        observeLocal(false)
                        val committed = canonical ?: return@enqueue
                        if (generation != advanceGeneration || port !== playback ||
                            committed.sessionId != current.sessionId || committed.trackRevision != current.trackRevision ||
                            committed.playback.queue.currentIndex != current.playback.queue.currentIndex ||
                            committed.playback.playing != current.playback.playing ||
                            committed.playback.repeatMode != current.playback.repeatMode ||
                            committed.queueRevision <= current.queueRevision ||
                            !sameDcQueue(committed.playback.queue, extended.queue)
                        ) {
                            if (failed && committed.trackRevision == current.trackRevision) stopAtFailedTrack()
                            return@enqueue
                        }
                    }
                    if (failed && canonical?.playback?.hasNextTrack != true) {
                        stopAtFailedTrack()
                        return@enqueue
                    }
                    handleCommand(sender, command, canonical?.queueRevision ?: return@enqueue, allowExtend = false)
                }
            }
        return true
    }

    private suspend fun advanceNaturally() {
        val current = canonical ?: return
        val command =
            if (current.playback.repeatMode == DcRepeatMode.ONE) {
                DcPlaybackCommand(DcPlaybackAction.SELECT, index = current.playback.queue.currentIndex)
            } else {
                DcPlaybackCommand(DcPlaybackAction.NEXT)
            }
        if (command.action == DcPlaybackAction.NEXT && extendQueueBeforeNext(localDeviceId(), command, current, natural = true)) return
        handleCommand(localDeviceId(), command, current.queueRevision, allowExtend = false)
    }

    private suspend fun leaveFailedTrack(skips: Boolean) {
        val current = canonical ?: return
        if (!skips || current.playback.repeatMode == DcRepeatMode.ONE ||
            !failureSkips.tryAdvance(current.trackRevision, selectionRevision)
        ) {
            stopAtFailedTrack()
            return
        }
        cancelExtension()
        val stalled =
            current.copy(
                revision = current.revision + 1,
                anchorTimeMs = monotonicClockMs(),
                playback = current.playback.copy(positionMs = targetPosition(current), playing = true, ready = false),
            )
        canonical = stalled
        val next = DcPlaybackCommand(DcPlaybackAction.NEXT)
        if (stalled.playback.hasNextTrack) {
            handleCommand(localDeviceId(), next, stalled.queueRevision, allowExtend = false)
        } else if (extendQueueBeforeNext(localDeviceId(), next, stalled, natural = true, failed = true)) {
            skippingTrack = stalled.trackRevision
            broadcastUpdate()
        } else {
            stopAtFailedTrack()
        }
    }

    private suspend fun stopAtFailedTrack() {
        val current = canonical ?: return
        skippingTrack = null
        canonical =
            current.copy(
                revision = current.revision + 1,
                anchorTimeMs = monotonicClockMs(),
                playback =
                    current.playback.copy(
                        positionMs = targetPosition(current),
                        playing = false,
                        ready = false,
                        playbackError = DcSyncError.UNAVAILABLE,
                    ),
            )
        _state.value = _state.value.copy(error = DcSyncError.UNAVAILABLE)
        publishState()
        broadcastUpdate()
        port?.setPlaying(false)
    }

    private fun cancelExtension() {
        advanceGeneration++
        extendJob?.cancel()
        extendJob = null
        skippingTrack = null
    }

    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob =
            scope.launch {
                while (true) {
                    delay(1_000L.milliseconds)
                    enqueue {
                        if (!isActive) return@enqueue
                        if (isFollowing) {
                            canonical?.let {
                                port?.setControllerPlayback(
                                    it.playback.copy(positionMs = targetPosition(it)),
                                    provisional = (awaitingTarget != null && !awaitingPull) || pullAfterConfirmation,
                                )
                            }
                            return@enqueue
                        }
                        val previous = canonical
                        if (applyJob?.isActive != true) observeLocal(false)
                        val current = canonical
                        if (current != null && current.playback.playing && current.playback.ready) {
                            failureSkips.observeProgress(current.trackRevision, targetPosition(current))
                        }
                        if (current != null && skippingTrack != current.trackRevision &&
                            current.playback.playing && current.playback.durationMs > 0 &&
                            targetPosition(current) >= current.playback.durationMs &&
                            port?.snapshot()?.ready == false
                        ) {
                            advanceNaturally()
                        }
                        val changed =
                            canonical?.revision != previous?.revision ||
                                canonical?.playback?.durationMs != previous?.playback?.durationMs
                        val correctionDue =
                            canonical?.playback?.playing == true &&
                                monotonicClockMs() - lastClockBroadcastMs >= CLOCK_CORRECTION_INTERVAL_MS
                        if (changed || correctionDue) broadcastUpdate()
                    }
                }
            }
    }

    private fun applyCanonical(
        snapshot: DcPlaybackSnapshot,
        seek: Boolean = false,
    ) {
        val playback = port ?: return
        cancelApply()
        val generation = applyGeneration
        applying = true
        applyJob =
            scope.launch {
                try {
                    playback.setAudioOutputEnabled(!isFollowing)
                    if (isFollowing) {
                        playback.setControllerPlayback(
                            snapshot.playback.copy(positionMs = targetPosition(snapshot)),
                            provisional = (awaitingTarget != null && !awaitingPull) || pullAfterConfirmation,
                        )
                        return@launch
                    }
                    playback.setControllerPlayback(null)
                    val requestedPosition = targetPosition(snapshot)
                    playback.apply(snapshot, requestedPosition) { generation == applyGeneration && port === playback }
                    if (generation != applyGeneration) return@launch
                    if (seek) playback.seekTo(requestedPosition)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (generation != applyGeneration || port !== playback) return@launch
                    val target = state.value.targetId
                    if (isFollowing && target != null) {
                        reportError(DcSyncError.UNAVAILABLE)
                        delay(APPLY_RETRY_DELAY_MS.milliseconds)
                        if (generation == applyGeneration) enqueue { requestState(target) }
                    } else {
                        enqueue {
                            val current = canonical ?: return@enqueue
                            if (generation != applyGeneration || port !== playback || isFollowing ||
                                current.sessionId != snapshot.sessionId || current.trackRevision != snapshot.trackRevision ||
                                current.playback.queue.currentIndex != snapshot.playback.queue.currentIndex
                            ) {
                                return@enqueue
                            }
                            leaveFailedTrack(current.playback.playing && playback.skipsFailedTrack(error))
                        }
                    }
                } finally {
                    if (generation == applyGeneration) {
                        applying = false
                        applyJob = null
                        // Paused sessions have no ticker to publish load completion.
                        if (canonical?.playback?.playing == false) localStateChanged()
                    }
                }
            }
    }

    private fun cancelApply() {
        applyGeneration++
        applying = false
        applyJob?.cancel()
        applyJob = null
    }

    private suspend fun cancelApplyAndWait() {
        val job = applyJob
        cancelApply()
        job?.join()
    }

    private fun targetPosition(snapshot: DcPlaybackSnapshot): Long {
        val playback = snapshot.playback
        val anchor = if (isFollowing) controllerAnchorMs else snapshot.anchorTimeMs
        val elapsed = if (playback.playing && playback.ready) (monotonicClockMs() - anchor).coerceAtLeast(0L) else 0L
        return (playback.positionMs + (elapsed * playback.speed).toLong()).coerceIn(
            0L,
            playback.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE,
        )
    }

    private fun updatePlaybackError(
        previous: DcSyncError?,
        error: DcSyncError?,
    ) {
        if (previous == error || (error == null && _state.value.error != previous)) return
        _state.value = _state.value.copy(error = error)
    }

    private fun publishState() {
        val snapshot = canonical ?: return
        val following = isFollowing
        port?.setExternalReportingEnabled(enabled = !following, session = snapshot.playback.scrobbleSession)
        val previous = _state.value
        _state.value =
            previous.copy(
                sessionId = snapshot.sessionId,
                targetId = if (following) previous.targetId else localDeviceId(),
                controllerIds = if (following) emptySet() else controllers.toSet(),
                playbackAvailable = port != null,
            )
    }

    private fun snapshotMessage(): DcSyncMessage? {
        val current = canonical ?: return null
        return DcSyncMessage(
            type = DcSyncMessageType.STATE,
            sessionId = current.sessionId,
            snapshot =
                current.copy(
                    playback = current.playback.copy(positionMs = targetPosition(current)),
                    anchorTimeMs = monotonicClockMs(),
                ),
            queueStateId = current.queueStateId,
        )
    }

    private suspend fun sendSnapshot(peerId: String) {
        snapshotMessage()?.let { sendChecked(peerId, it) }
    }

    private suspend fun broadcastSnapshot() {
        val message = snapshotMessage() ?: return
        controllers.toList().forEach { if (it in peers) sendChecked(it, message) }
    }

    private suspend fun broadcastUpdate(seek: Boolean = false) {
        val current = canonical ?: return
        val message =
            DcSyncMessage(
                DcSyncMessageType.UPDATE,
                sessionId = current.sessionId,
                revision = current.revision,
                queueRevision = current.queueRevision,
                trackRevision = current.trackRevision,
                index = current.playback.queue.currentIndex,
                positionMs = targetPosition(current),
                durationMs = current.playback.durationMs,
                playing = current.playback.playing,
                speed = current.playback.speed,
                pitch = current.playback.pitch,
                volume = current.playback.volume,
                repeatMode = current.playback.repeatMode,
                seek = seek,
                ready = current.playback.ready,
                canExtendQueue = current.playback.canExtendQueue,
                playbackError = current.playback.playbackError,
                scrobbleSession = current.playback.scrobbleSession,
                queueStateId = current.queueStateId,
            )
        lastClockBroadcastMs = monotonicClockMs()
        controllers.toList().forEach { if (it in peers) sendChecked(it, message) }
    }

    private fun fitsTransport(
        type: DcSyncMessageType,
        snapshot: DcPlaybackSnapshot,
    ): Boolean =
        DcJson
            .encodeToString(
                DcSyncMessage(
                    type,
                    sessionId = snapshot.sessionId,
                    snapshot = snapshot,
                    queueStateId = snapshot.queueStateId,
                    selectionRevision = if (type == DcSyncMessageType.STATE) snapshot.revision else 0L,
                ),
            ).encodeToByteArray()
            .size <= DEVICE_CONNECT_MAX_PLAYBACK_BYTES

    private suspend fun sendChecked(
        peerId: String,
        message: DcSyncMessage,
    ) {
        // Repeat the revision on snapshots and clock updates so a resync cannot lose the selection.
        val outgoing =
            if (selectionRevision != 0L && peerId != selectionSender &&
                (message.type == DcSyncMessageType.STATE || message.type == DcSyncMessageType.UPDATE)
            ) {
                message.copy(selectionRevision = selectionRevision)
            } else {
                message
            }
        if (!send(peerId, outgoing)) _state.value = _state.value.copy(error = DcSyncError.UNAVAILABLE)
    }

    private suspend fun sendError(
        peerId: String,
        error: DcSyncError,
    ) {
        val _ = send(peerId, DcSyncMessage(DcSyncMessageType.ERROR, sessionId = state.value.sessionId, error = error))
    }

    private fun fail(error: DcSyncError) {
        _state.value = _state.value.copy(error = error)
    }

    private suspend fun notifyPeersOfStop() {
        if (isFollowing) {
            state.value.targetId?.let { val _ = send(it, DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = state.value.sessionId)) }
        } else {
            controllers.toList().forEach { val _ = send(it, DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = state.value.sessionId)) }
        }
    }

    private suspend fun endSession(
        pause: Boolean,
        error: DcSyncError? = null,
    ) {
        if (isFollowing && ((awaitingTarget != null && !awaitingPull) || pullAfterConfirmation)) {
            state.value.targetId?.let { ignoredIdleStatePeers += it }
        }
        cancelApplyAndWait()
        clearPending()
        pullAfterConfirmation = false
        confirmedPullSessionId = null
        tickJob?.cancel()
        tickJob = null
        cancelExtension()
        _state.value = DcSyncState(playbackAvailable = port != null, error = error)
        try {
            port?.setControllerPlayback(null)
            if (pause) port?.setPlaying(false)
            port?.setExternalReportingEnabled(enabled = true, session = null)
            port?.setAudioOutputEnabled(true)
        } finally {
            canonical = null
            wireQueueCache.clear()
            controllers.clear()
            lastEndedTrack = -1L
            failureSkips = PlaybackFailureSkipBudget()
        }
    }

    private fun newId(): String = "${monotonicClockMs()}:${Random.nextLong().toString(16)}"
}

private val DcLocalPlaybackState.hasNextTrack: Boolean
    get() =
        queue.currentIndex + 1 in queue.displayedItems.indices ||
            (repeatMode == DcRepeatMode.ALL && queue.displayedItems.isNotEmpty())

private const val DEVICE_CONNECT_TRANSFER_TIMEOUT_MS = 10_000L
private const val CLOCK_CORRECTION_INTERVAL_MS = 10_000L
private const val APPLY_RETRY_DELAY_MS = 3_000L
private const val TARGET_REANCHOR_TOLERANCE_MS = 300L
