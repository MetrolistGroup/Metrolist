package com.metrolist.shared.discord

import com.metrolist.shared.network.hasHttpTransportFailureInCauseChain
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.MetrolistClock
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.http.Url
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

sealed interface GatewayEvent {
    val generation: Long

    data class Ready(
        override val generation: Long,
    ) : GatewayEvent

    data class Resumed(
        override val generation: Long,
    ) : GatewayEvent

    data class Disconnected(
        override val generation: Long,
        val code: Int,
    ) : GatewayEvent

    class Reconnect(
        override val generation: Long,
        val resume: ReconnectAction.Resume?,
    ) : GatewayEvent

    data class RefreshToken(
        override val generation: Long,
    ) : GatewayEvent

    class Fatal(
        override val generation: Long,
        val code: Int,
        val activity: ActivityPayload?,
        val recovering: Boolean = false,
    ) : GatewayEvent
}

class DiscordGateway(
    private val externalScope: CoroutineScope,
    private val httpClient: HttpClient,
    private val connectionAllowed: () -> Boolean = { true },
    private val rejection: MutableStateFlow<GatewayEvent.Fatal?> = MutableStateFlow(null),
) {
    private val _events =
        MutableSharedFlow<GatewayEvent>(
            replay = 0,
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val events: SharedFlow<GatewayEvent> = _events.asSharedFlow()

    @Volatile private var currentSeq: Int = 0

    @Volatile private var _sessionId: String? = null
    val sessionId: String? get() = _sessionId

    @Volatile private var session: DefaultClientWebSocketSession? = null

    @Volatile private var isOpen: Boolean = false

    @Volatile private var gatewayUrl: String = DEFAULT_GATEWAY_URL

    private val reconnectBackoff = DiscordReconnectBackoff()

    @Volatile private var stableAt: TimeMark? = null

    @Volatile private var heartbeatJob: Job? = null

    @Volatile private var connectionJob: Job? = null

    @Volatile private var lastAckAtMs: Long = 0L

    private val connectionLock = SynchronizedObject()
    private val connectionGeneration = DiscordConnectionGeneration()
    private val sendMutex = Mutex()

    private var submittedActivity: ActivityPayload? = null

    private fun advanceGenerationLocked(): Long {
        submittedActivity = null
        return connectionGeneration.next()
    }

    internal fun isCurrent(generation: Long): Boolean = connectionGeneration.isCurrent(generation)

    internal fun prepareIdentify(): Long {
        close()
        return synchronized(connectionLock) {
            forgetSession()
            connectionGeneration.current()
        }
    }

    internal suspend fun connect(expectedGeneration: Long): Long? {
        val generation =
            synchronized(connectionLock) {
                if (!isCurrent(expectedGeneration) || !connectionAllowed()) return null
                stableAt = null
                heartbeatJob?.cancel()
                heartbeatJob = null
                advanceGenerationLocked()
            }
        val url = gatewayUrl

        val connectedDeferred = CompletableDeferred<Unit>()

        val connectionJob =
            externalScope.launch(start = CoroutineStart.LAZY) {
                try {
                    httpClient.webSocket(url, request = {
                        header("User-Agent", DiscordDefaults.userAgent)
                    }) {
                        val destination = call.request.url
                        check(destination.protocol.name == "wss" && destination.host == Url(url).host && destination.port == 443) {
                            "Unexpected Discord gateway destination"
                        }
                        val accepted =
                            synchronized(connectionLock) {
                                if (!isCurrent(generation) || this@DiscordGateway.connectionJob == null ||
                                    !connectionAllowed()
                                ) {
                                    return@synchronized false
                                }
                                session = this
                                isOpen = true
                                lastAckAtMs = MetrolistClock.nowMs()
                                true
                            }
                        if (!accepted) {
                            connectedDeferred.completeExceptionally(CancellationException("Superseded Discord connection"))
                            close(CloseReason(4000, "superseded"))
                            return@webSocket
                        }
                        val handshakeTimeout =
                            externalScope.launch {
                                delay(HANDSHAKE_TIMEOUT)
                                synchronized(connectionLock) {
                                    if (isCurrent(generation) && isOpen && stableAt == null) {
                                        Logger.w(TAG, "Gateway did not become ready")
                                        restart(generation)
                                    }
                                }
                            }
                        connectedDeferred.complete(Unit)

                        try {
                            for (frame in incoming) {
                                if (!connectionGeneration.isCurrent(generation)) break
                                if (frame is Frame.Text) {
                                    handleFrame(frame.readText(), generation)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            logDiscordFailure("WebSocket incoming loop failed", e)
                            Logger.e(TAG, "WebSocket incoming loop error", e)
                        } finally {
                            handshakeTimeout.cancel()
                            val reason = withTimeoutOrNull(2_000.milliseconds) { closeReason.await() }
                            val code = reason?.code?.toInt() ?: 4000
                            val rejected = if (code == 4002) submittedActivityFor(generation) else null
                            handleClose(code, generation, rejectedActivity = rejected)
                        }
                    }
                } catch (e: CancellationException) {
                    handleClose(4000, generation)
                    throw e
                } catch (e: Throwable) {
                    logDiscordFailure("WebSocket connection failed", e)
                    Logger.e(TAG, "WebSocket connection failed", e)
                    if (!connectedDeferred.isCompleted) {
                        connectedDeferred.completeExceptionally(e)
                    }
                    handleClose(4000, generation)
                }
            }
        connectionJob.invokeOnCompletion { error ->
            if (error != null) connectedDeferred.completeExceptionally(error)
        }
        synchronized(connectionLock) {
            if (isCurrent(generation)) this.connectionJob = connectionJob else connectionJob.cancel()
        }

        connectionJob.start()
        return try {
            val connected = withTimeoutOrNull(HANDSHAKE_TIMEOUT) { connectedDeferred.await() } != null
            if (!connected) {
                logDiscordFailure("WebSocket connection timed out", IllegalStateException("Handshake timed out"))
                restart(generation)
            }
            generation.takeIf { connected && isCurrent(it) }
        } catch (e: CancellationException) {
            connectionJob.cancel()
            throw e
        }
    }

    fun close(
        code: Int = 1000,
        reason: String? = null,
    ) {
        heartbeatJob?.cancel()
        heartbeatJob = null
        val generation = connectionGeneration.current()
        if (code == 1000) synchronized(connectionLock) { advanceGenerationLocked() }
        val activeSession = session
        if (activeSession == null) {
            isOpen = false
            return
        }
        if (code == 1000) {
            session = null
            isOpen = false
        }
        externalScope.launch(start = CoroutineStart.UNDISPATCHED) { closeSession(activeSession, code, reason, generation) }
    }

    internal suspend fun closeAndAwait(
        code: Int = 1000,
        reason: String? = null,
        finalFrameJson: String? = null,
    ) {
        heartbeatJob?.cancel()
        heartbeatJob = null
        val generation = connectionGeneration.current()
        if (code == 1000) synchronized(connectionLock) { advanceGenerationLocked() }
        val activeSession = session
        if (activeSession == null) {
            isOpen = false
            return
        }
        closeSession(activeSession, code, reason, generation, finalFrameJson)
    }

    internal suspend fun suspendConnection(finalFrameJson: String? = null) {
        val generation = connectionGeneration.current()
        synchronized(connectionLock) { advanceGenerationLocked() }
        heartbeatJob?.cancel()
        heartbeatJob = null
        val activeSession = session
        val activeConnection = connectionJob
        connectionJob = null
        try {
            if (activeSession != null) closeSession(activeSession, 1000, null, generation, finalFrameJson)
        } finally {
            activeConnection?.cancel()
            synchronized(connectionLock) {
                if (session === activeSession) {
                    session = null
                    isOpen = false
                }
            }
        }
    }

    private suspend fun closeSession(
        activeSession: DefaultClientWebSocketSession,
        code: Int,
        reason: String?,
        generation: Long,
        finalFrameJson: String? = null,
    ) {
        sendMutex.withLock {
            if (finalFrameJson != null && isOpen) {
                try {
                    activeSession.send(finalFrameJson)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    logDiscordFailure("Failed to send final frame", error)
                    Logger.e(TAG, "Failed to send final frame", error)
                }
            }
            try {
                activeSession.close(CloseReason(code.toShort(), reason ?: ""))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                logDiscordFailure("Failed to close WebSocket", error)
                Logger.e(TAG, "Failed to close WebSocket", error)
                handleClose(code, generation = generation)
            } finally {
                if (code == 1000 && session === activeSession) {
                    session = null
                    isOpen = false
                }
            }
        }
    }

    private fun send(
        frameJson: String,
        generation: Long,
    ) {
        externalScope.launch(start = CoroutineStart.UNDISPATCHED) {
            sendAndAwait(frameJson, generation)
        }
    }

    internal suspend fun sendPresenceAndAwait(
        frameJson: String,
        source: ActivityPayload?,
        expectedGeneration: Long = connectionGeneration.current(),
    ): Boolean =
        sendAndAwait(frameJson, expectedGeneration) { generation ->
            synchronized(connectionLock) {
                if (connectionGeneration.isCurrent(generation)) {
                    submittedActivity = source
                    if (source != null) {
                        val failure = rejection.value
                        if (failure?.recovering == true) rejection.compareAndSet(failure, null)
                    }
                }
            }
        }

    // A close can arrive while send is completing, before the sender runs its success callback.
    private suspend fun submittedActivityFor(generation: Long): ActivityPayload? =
        sendMutex.withLock {
            synchronized(connectionLock) {
                if (connectionGeneration.isCurrent(generation)) submittedActivity else null
            }
        }

    private suspend fun sendAndAwait(
        frameJson: String,
        generation: Long,
        onSent: ((Long) -> Unit)? = null,
    ): Boolean =
        sendMutex.withLock {
            val activeSession = session
            if (!isCurrent(generation) || activeSession == null || !isOpen || !connectionAllowed()) return@withLock false
            try {
                activeSession.send(frameJson)
                onSent?.invoke(generation)
                true
            } catch (cancelled: CancellationException) {
                // A cancelled socket must not cancel the presence sender or the gateway event collector.
                currentCoroutineContext().ensureActive()
                false
            } catch (error: Throwable) {
                logDiscordFailure("Failed to send WebSocket frame", error)
                Logger.e(TAG, "Failed to send frame", error)
                false
            }
        }

    internal fun identify(
        token: String,
        generation: Long,
    ) {
        val d =
            buildJsonObject {
                put("token", token)
                put("intents", 0)
                put(
                    "properties",
                    buildJsonObject {
                        put("os", platformOs)
                        put("browser", "Metrolist")
                        put("device", "Metrolist")
                    },
                )
                put("compress", false)
                put("presence", DiscordPresence.presenceJson(PresenceStatus.Online, activities = emptyList()))
            }
        send(wrapOp(OP_IDENTIFY, d), generation)
    }

    internal fun resume(
        generation: Long,
        resume: ReconnectAction.Resume,
        token: String,
    ) {
        val d =
            buildJsonObject {
                put("token", token)
                put("session_id", resume.sessionId)
                put("seq", resume.seq)
            }
        send(wrapOp(OP_RESUME, d), generation)
    }

    private fun heartbeat(
        seq: Int,
        generation: Long,
    ) {
        val root =
            buildJsonObject {
                put("op", OP_HEARTBEAT)
                if (seq > 0) put("d", seq) else put("d", JsonNull)
            }
        send(root.toString(), generation)
    }

    private fun handleFrame(
        text: String,
        generation: Long,
    ) {
        val json =
            try {
                Json.parseToJsonElement(text).jsonObject
            } catch (e: Throwable) {
                logDiscordFailure("WebSocket frame contained invalid JSON", e)
                Logger.e(TAG, "handleFrame: invalid JSON", e)
                return
            }

        val op = json["op"]?.jsonPrimitive?.int ?: -1
        val d = json["d"]
        val t = json["t"]?.jsonPrimitive?.contentOrNull
        val s = json["s"]?.jsonPrimitive?.intOrNull

        synchronized(connectionLock) {
            if (!isCurrent(generation) || !isOpen) return
            if (s != null && s > 0) currentSeq = s

            when (op) {
                OP_HELLO -> {
                    val interval = ((d as? JsonObject)?.get("heartbeat_interval") as? JsonPrimitive)?.longOrNull ?: DEFAULT_HEARTBEAT_MS
                    Logger.d(TAG, "HELLO received, heartbeatInterval=${interval}ms")
                    startHeartbeat(interval, generation)
                }

                OP_HEARTBEAT_ACK -> {
                    lastAckAtMs = MetrolistClock.nowMs()
                }

                OP_DISPATCH -> {
                    if (t == "READY" || t == "RESUMED") stableAt = TimeSource.Monotonic.markNow() + 2.minutes
                    when (t) {
                        "READY" -> {
                            val data = d as? JsonObject ?: buildJsonObject {}
                            _sessionId = (data["session_id"] as? JsonPrimitive)?.content
                            val resumeUrl = (data["resume_gateway_url"] as? JsonPrimitive)?.contentOrNull
                            gatewayUrl = discordResumeGatewayUrl(resumeUrl)
                            _events.tryEmit(GatewayEvent.Ready(generation))
                        }

                        "RESUMED" -> {
                            _events.tryEmit(GatewayEvent.Resumed(generation))
                        }
                    }
                }

                OP_INVALID_SESSION -> {
                    val resumable = d?.jsonPrimitive?.booleanOrNull ?: false
                    Logger.w(TAG, "INVALID_SESSION resumable=$resumable")
                    if (!resumable) forgetSession()
                    restart(generation, resumable)
                }

                OP_HEARTBEAT -> {
                    heartbeat(currentSeq, generation)
                }

                OP_RECONNECT -> {
                    Logger.w(TAG, "RECONNECT requested")
                    restart(generation)
                }
            }
        }
    }

    // A dead socket may never finish a close handshake. Start recovery independently of its reader.
    private fun restart(
        generation: Long,
        resumable: Boolean = false,
    ) {
        val reader = synchronized(connectionLock) { if (isCurrent(generation)) connectionJob else null }
        handleClose(4000, generation, resumable = resumable)
        reader?.cancel()
    }

    private fun handleClose(
        code: Int,
        generation: Long,
        rejectedActivity: ActivityPayload? = null,
        resumable: Boolean = false,
    ) {
        val fatal = GatewayEvent.Fatal(generation, code, rejectedActivity)
        val action =
            synchronized(connectionLock) {
                if (!connectionGeneration.isCurrent(generation)) return
                if (connectionJob == null) return
                connectionJob = null
                isOpen = false
                heartbeatJob?.cancel()
                heartbeatJob = null
                session = null

                // Discord can reject the first presence after READY. Keep backing off across short sessions.
                if (stableAt?.hasPassedNow() == true) reconnectBackoff.reset()
                // If a resume failed before RESUMED, start a new session on the initial gateway.
                if (stableAt == null && !resumable) forgetSession()
                stableAt = null
                val decision = DiscordReconnectStrategy.decide(code, _sessionId != null, currentSeq, _sessionId)
                if (decision is ReconnectAction.SurfaceFatal || decision is ReconnectAction.ReIdentify) forgetSession()
                if (decision is ReconnectAction.SurfaceFatal) rejection.value = fatal
                decision
            }
        _events.tryEmit(GatewayEvent.Disconnected(generation, code))
        when (action) {
            is ReconnectAction.SurfaceFatal -> {
                _events.tryEmit(fatal)
            }

            is ReconnectAction.RefreshAndReIdentify -> {
                _events.tryEmit(GatewayEvent.RefreshToken(generation))
            }

            is ReconnectAction.Resume, is ReconnectAction.ReIdentify -> {
                val waitMs = reconnectBackoff.nextDelayMs(rateLimited = code == 4008)
                externalScope.launch {
                    delay(waitMs.milliseconds)
                    if (isCurrent(generation)) _events.emit(GatewayEvent.Reconnect(generation, action as? ReconnectAction.Resume))
                }
            }
        }
    }

    private fun startHeartbeat(
        intervalMs: Long,
        generation: Long,
    ) {
        heartbeatJob?.cancel()
        val jittered = (intervalMs * 0.9).toLong()
        lastAckAtMs = MetrolistClock.nowMs()
        heartbeatJob =
            externalScope.launch {
                while (isActive && isOpen) {
                    delay(jittered.milliseconds)
                    if (!isActive || !isOpen || !isCurrent(generation)) break
                    if (MetrolistClock.nowMs() - lastAckAtMs > intervalMs + 15000L) {
                        Logger.w(TAG, "Heartbeat timeout")
                        restart(generation)
                        break
                    }
                    heartbeat(currentSeq, generation)
                }
            }
    }

    private fun wrapOp(
        op: Int,
        d: JsonObject,
    ): String =
        buildJsonObject {
            put("op", op)
            put("d", d)
        }.toString()

    private fun forgetSession() {
        _sessionId = null
        currentSeq = 0
        gatewayUrl = DEFAULT_GATEWAY_URL
    }

    companion object {
        private const val TAG = "DiscordSvc"
        private const val GATEWAY_QUERY = "v=10&encoding=json"
        private const val DEFAULT_GATEWAY_URL = "wss://gateway.discord.gg/?$GATEWAY_QUERY"
        private val HANDSHAKE_TIMEOUT = 15_000.milliseconds
        private const val DEFAULT_HEARTBEAT_MS = 41250L

        private const val OP_DISPATCH = 0
        private const val OP_HEARTBEAT = 1
        private const val OP_IDENTIFY = 2
        private const val OP_RESUME = 6
        private const val OP_RECONNECT = 7
        private const val OP_INVALID_SESSION = 9
        private const val OP_HELLO = 10
        private const val OP_HEARTBEAT_ACK = 11

        // A resume sends the bearer token. Only reuse Discord gateway hosts and rebuild the query locally.
        private val gatewayAddress = Regex("""wss://(gateway(?:-[a-z0-9-]+)?\.discord\.gg)(?::443)?/?(?:\?.*)?""")

        internal fun discordResumeGatewayUrl(resumeUrl: String?): String {
            val host = gatewayAddress.matchEntire(resumeUrl.orEmpty())?.groupValues?.get(1) ?: return DEFAULT_GATEWAY_URL
            return "wss://$host/?$GATEWAY_QUERY"
        }
    }
}

private fun logDiscordFailure(
    message: String,
    error: Throwable,
) {
    if (error.hasHttpTransportFailureInCauseChain()) return
    PlaybackEventLog.error(PlaybackEventKind.SYNC, "DiscordGateway", message, error)
}

internal class DiscordConnectionGeneration {
    private val value = atomic(0L)

    fun next(): Long = value.incrementAndGet()

    fun current(): Long = value.value

    fun isCurrent(generation: Long): Boolean = generation == value.value
}
