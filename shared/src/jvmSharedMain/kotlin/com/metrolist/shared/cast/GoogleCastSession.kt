package com.metrolist.shared.cast

import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal data class CastWireMessage(
    val sourceId: String,
    val destinationId: String,
    val namespace: String,
    val payload: String,
)

internal fun encodeCastWireMessage(message: CastWireMessage): ByteArray {
    val output = ByteArrayOutputStream()
    writeVarintField(output, 1, 0)
    writeStringField(output, 2, message.sourceId)
    writeStringField(output, 3, message.destinationId)
    writeStringField(output, 4, message.namespace)
    writeVarintField(output, 5, 0)
    writeStringField(output, 6, message.payload)
    return output.toByteArray()
}

internal fun decodeCastWireMessage(bytes: ByteArray): CastWireMessage {
    val input = ByteArrayInputStream(bytes)
    var sourceId = ""
    var destinationId = ""
    var namespace = ""
    var payload = ""
    while (input.available() > 0) {
        val tag = readVarint(input).toInt()
        val field = tag ushr 3
        val wireType = tag and 7
        when {
            wireType == 0 -> {
                readVarint(input)
            }

            wireType == 2 -> {
                val length = readVarint(input).toInt()
                require(length in 0..MAX_CAST_MESSAGE_SIZE && length <= input.available())
                val value = input.readUpTo(length).toString(Charsets.UTF_8)
                when (field) {
                    2 -> sourceId = value
                    3 -> destinationId = value
                    4 -> namespace = value
                    6 -> payload = value
                }
            }

            else -> {
                error("Unsupported Cast wire type")
            }
        }
    }
    return CastWireMessage(sourceId, destinationId, namespace, payload)
}

internal fun readGoogleCastFrameSize(input: InputStream): Int? {
    val sizeBytes = input.readUpTo(Int.SIZE_BYTES)
    if (sizeBytes.isEmpty()) return null
    if (sizeBytes.size != Int.SIZE_BYTES) throw EOFException("Receiver closed during message header")
    return ByteBuffer.wrap(sizeBytes).int
}

private fun writeVarintField(
    output: ByteArrayOutputStream,
    field: Int,
    value: Long,
) {
    writeVarint(output, (field shl 3).toLong())
    writeVarint(output, value)
}

private fun writeStringField(
    output: ByteArrayOutputStream,
    field: Int,
    value: String,
) {
    val bytes = value.toByteArray(Charsets.UTF_8)
    writeVarint(output, ((field shl 3) or 2).toLong())
    writeVarint(output, bytes.size.toLong())
    output.write(bytes)
}

private fun writeVarint(
    output: ByteArrayOutputStream,
    value: Long,
) {
    var remaining = value
    while (true) {
        if (remaining and -128L == 0L) {
            output.write(remaining.toInt())
            return
        }
        output.write((remaining.toInt() and 0x7f) or 0x80)
        remaining = remaining ushr 7
    }
}

private fun readVarint(input: InputStream): Long {
    var result = 0L
    var shift = 0
    while (shift < 64) {
        val value = input.read()
        require(value >= 0)
        result = result or ((value and 0x7f).toLong() shl shift)
        if (value and 0x80 == 0) return result
        shift += 7
    }
    error("Invalid varint")
}

internal fun CastSessionState.withGoogleCastMedia(
    durationMs: Long,
    positionMs: Long,
    autoplay: Boolean,
): CastSessionState =
    copy(
        connected = true,
        isPlaying = autoplay,
        isBuffering = autoplay,
        positionMs = positionMs,
        durationMs = durationMs,
        hasEnded = false,
    )

internal fun googleCastMediaInformation(
    mediaUrl: String,
    media: CastMedia,
): JsonObject =
    buildJsonObject {
        put("contentId", mediaUrl)
        put("streamType", "BUFFERED")
        put("contentType", requireNotNull(media.resource.mimeType).substringBefore(';').trim())
        put("duration", media.durationMs / 1000.0)
        put(
            "metadata",
            buildJsonObject {
                put("metadataType", 3)
                put("title", media.title)
                media.artist?.takeIf(String::isNotBlank)?.let { put("artist", it) }
                media.album?.takeIf(String::isNotBlank)?.let { put("albumName", it) }
                media.artworkUrl?.let { artwork ->
                    put("images", buildJsonArray { add(buildJsonObject { put("url", artwork) }) })
                }
            },
        )
    }

internal fun receiverApplicationRunning(
    receiverStatus: JsonObject,
    sessionId: String,
): Boolean =
    receiverStatus["applications"]
        ?.jsonArray
        ?.any { it.jsonObject["sessionId"]?.jsonPrimitive?.contentOrNull == sessionId } == true

internal class GoogleCastSession(
    private val scope: CoroutineScope,
    private val address: InetAddress,
    private val port: Int,
) : CastSession {
    private val json = Json { ignoreUnknownKeys = true }
    private val sourceId = "sender-${SecureRandom().nextInt().toUInt()}"
    private val requestIds = AtomicInteger(0)
    private val messageSequences = AtomicLong(0L)
    private val messages = MutableSharedFlow<Pair<Long, CastWireMessage>>(replay = 16, extraBufferCapacity = 32)
    private val _state = MutableStateFlow(CastSessionState())
    override val state: StateFlow<CastSessionState> = _state.asStateFlow()
    private val writeLock = Any()
    private lateinit var socket: SSLSocket
    private lateinit var input: DataInputStream
    private lateinit var output: DataOutputStream
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null
    private var pollingJob: Job? = null
    private var positionUpdatedAt = TimeSource.Monotonic.markNow()
    private var transportId: String? = null
    private var receiverSessionId: String? = null
    private var latestReceiverStatusSeq = 0L
    private var latestDefaultReceiverSessionId: String? = null
    private var mediaSessionId: Int? = null
    private val mediaSessionGenerations = mutableMapOf<Int, Long>()

    @Volatile
    private var pendingMediaGeneration: Long? = null

    @Volatile
    private var mediaGeneration = 0L

    @Volatile
    private var currentLoadRequestId: Int? = null

    @Volatile
    private var closed = false

    @Volatile
    private var loading = false

    override suspend fun load(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        mediaGeneration: Long,
    ) = withContext(Dispatchers.IO) {
        check(!closed)
        this@GoogleCastSession.mediaGeneration = mediaGeneration
        if (!::socket.isInitialized) {
            connectSocket()
            readerJob = scope.launch(Dispatchers.IO) { readLoop() }
            sendConnection(RECEIVER_ID)
            // Background Wi-Fi and NAT paths drop idle TLS connections; the receiver answers each PING with a PONG.
            heartbeatJob =
                scope.launch(Dispatchers.IO) {
                    while (isActive && !closed) {
                        delay(HEARTBEAT_INTERVAL_MS.milliseconds)
                        val _ = runCatching { send(HEARTBEAT_NAMESPACE, RECEIVER_ID, buildJsonObject { put("type", "PING") }.toString()) }
                    }
                }
        }
        synchronized(this@GoogleCastSession) {
            check(!closed)
            loading = true
            _state.value =
                _state.value
                    .copy(mediaGeneration = mediaGeneration)
                    .withGoogleCastMedia(media.durationMs, positionMs, autoplay)
            positionUpdatedAt = TimeSource.Monotonic.markNow()
            mediaSessionId = null
            pendingMediaGeneration = mediaGeneration
        }
        val response =
            try {
                suspend fun sendLoad(): JsonObject {
                    val destination =
                        transportId ?: run {
                            connectApplication(forceLaunch = false)
                            requireNotNull(transportId)
                        }
                    return request(MEDIA_NAMESPACE, destination, "LOAD", LOAD_TIMEOUT_MS) {
                        receiverSessionId?.let { put("sessionId", it) }
                        put(
                            "media",
                            googleCastMediaInformation(mediaUrl, media),
                        )
                        put("autoplay", autoplay)
                        put("currentTime", positionMs / 1000.0)
                    }
                }

                // The receiver stops or stales the Default Media Receiver between tracks or when idle.
                // If LOAD fails or times out on a reused transport, force a fresh LAUNCH and retry once.
                val firstAttempt =
                    try {
                        sendLoad()
                    } catch (error: SocketTimeoutException) {
                        if (closed) throw error
                        null
                    }
                if (firstAttempt != null && firstAttempt.type() == "MEDIA_STATUS") {
                    firstAttempt
                } else {
                    check(!closed) { "Cast session closed during load" }
                    synchronized(this@GoogleCastSession) {
                        transportId = null
                        receiverSessionId = null
                        mediaSessionId = null
                    }
                    connectApplication(forceLaunch = true)
                    sendLoad()
                }
            } finally {
                loading = false
            }
        check(response.type() == "MEDIA_STATUS") { "Cast load rejected: ${response.type()}" }
        updateMediaStatus(response, loadedMediaGeneration = mediaGeneration)
        if (pollingJob == null) {
            pollingJob =
                scope.launch(Dispatchers.IO) {
                    var consecutiveErrors = 0
                    var lastStatusRequest = TimeSource.Monotonic.markNow()
                    _state.map { it.isPlaying && !it.isBuffering }.distinctUntilChanged().collectLatest { advancing ->
                        while (isActive && !closed) {
                            val statusDelayMs =
                                if (loading) {
                                    POSITION_INTERVAL_MS
                                } else {
                                    (STATUS_INTERVAL_MS - lastStatusRequest.elapsedNow().inWholeMilliseconds).coerceAtLeast(1L)
                                }
                            delay(minOf(if (advancing) POSITION_INTERVAL_MS else STATUS_INTERVAL_MS, statusDelayMs).milliseconds)
                            updatePlaybackPosition()
                            if (loading || lastStatusRequest.elapsedNow().inWholeMilliseconds < STATUS_INTERVAL_MS) continue
                            lastStatusRequest = TimeSource.Monotonic.markNow()
                            val ok =
                                runCatching {
                                    sendMediaCommand("GET_STATUS")
                                    send(
                                        RECEIVER_NAMESPACE,
                                        RECEIVER_ID,
                                        buildJsonObject {
                                            put("type", "GET_STATUS")
                                            put("requestId", requestIds.incrementAndGet())
                                        }.toString(),
                                    )
                                }.isSuccess
                            if (ok) {
                                consecutiveErrors = 0
                            } else {
                                consecutiveErrors++
                                if (consecutiveErrors >= MAX_CONSECUTIVE_POLL_ERRORS) {
                                    close()
                                }
                            }
                        }
                    }
                }
        }
    }

    private suspend fun connectApplication(forceLaunch: Boolean = false) {
        val (statusSeq, statusResponse) = requestWithSeq(RECEIVER_NAMESPACE, RECEIVER_ID, "GET_STATUS")
        var matched = if (forceLaunch) null else findDefaultReceiver(statusResponse)?.let { statusSeq to it }
        val freshlyLaunched = matched == null
        if (matched == null) {
            val launchStartSeq = messageSequences.get()
            val (launchSeq, launchResponse) =
                requestWithSeq(RECEIVER_NAMESPACE, RECEIVER_ID, "LAUNCH", LAUNCH_TIMEOUT_MS) {
                    put("appId", DEFAULT_MEDIA_RECEIVER_APP_ID)
                }
            matched = findDefaultReceiver(launchResponse)?.let { launchSeq to it }
            if (matched == null) {
                matched =
                    withTimeoutOrNull(LAUNCH_TIMEOUT_MS.milliseconds) {
                        messages
                            .mapNotNull { (seq, message) ->
                                if (seq <= launchStartSeq) return@mapNotNull null
                                message
                                    .payloadObject()
                                    ?.takeIf { it.type() == "RECEIVER_STATUS" }
                                    ?.let(::findDefaultReceiver)
                                    ?.let { seq to it }
                            }.first()
                    } ?: throw SocketTimeoutException("Cast LAUNCH timed out after ${LAUNCH_TIMEOUT_MS}ms")
            }
        }
        val (matchedSeq, application) = matched
        val nextTransportId = application["transportId"]?.jsonPrimitive?.contentOrNull ?: error("Missing Cast transport")
        val nextSessionId = application["sessionId"]?.jsonPrimitive?.contentOrNull
        synchronized(this) {
            check(!closed)
            check(
                latestReceiverStatusSeq <= matchedSeq ||
                    (nextSessionId != null && latestDefaultReceiverSessionId == nextSessionId),
            ) {
                "Cast application exited before transport connection"
            }
            receiverSessionId = nextSessionId
            transportId = nextTransportId
            mediaSessionId = null
        }
        sendConnection(nextTransportId)
        if (freshlyLaunched) {
            // Give Google Nest Mini / CAF receiver a brief window to finish binding its media message listener.
            delay(POST_LAUNCH_SETTLE_MS.milliseconds)
        }
    }

    override suspend fun play() = withContext(Dispatchers.IO) { sendMediaCommand("PLAY") }

    override suspend fun pause() = withContext(Dispatchers.IO) { sendMediaCommand("PAUSE") }

    override suspend fun seekTo(positionMs: Long) =
        withContext(Dispatchers.IO) {
            sendMediaCommand("SEEK") {
                put("currentTime", positionMs / 1000.0)
                put("resumeState", if (state.value.isPlaying) "PLAYBACK_START" else "PLAYBACK_PAUSE")
            }
        }

    override suspend fun setVolume(volume: Float) =
        withContext(Dispatchers.IO) {
            if (!::output.isInitialized) return@withContext
            send(
                RECEIVER_NAMESPACE,
                RECEIVER_ID,
                buildJsonObject {
                    put("type", "SET_VOLUME")
                    put("requestId", requestIds.incrementAndGet())
                    put("volume", buildJsonObject { put("level", volume.toDouble().coerceIn(0.0, 1.0)) })
                }.toString(),
            )
        }

    override suspend fun stop() = withContext(Dispatchers.IO) { sendMediaCommand("STOP") }

    private fun connectSocket() {
        // Cast receivers use self-signed TLS certificates; the socket is scoped to the LAN address selected through discovery.
        val trustManager =
            object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                ) = Unit

                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                ) = Unit
            }
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(trustManager), SecureRandom())
        socket = context.socketFactory.createSocket() as SSLSocket
        socket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
        socket.soTimeout = READ_TIMEOUT_MS
        socket.startHandshake()
        input = DataInputStream(socket.inputStream)
        output = DataOutputStream(socket.outputStream)
    }

    private suspend fun request(
        namespace: String,
        destinationId: String,
        type: String,
        timeoutMs: Long = COMMAND_TIMEOUT_MS,
        content: JsonObjectBuilder.() -> Unit = {},
    ): JsonObject = requestWithSeq(namespace, destinationId, type, timeoutMs, content).second

    private suspend fun requestWithSeq(
        namespace: String,
        destinationId: String,
        type: String,
        timeoutMs: Long = COMMAND_TIMEOUT_MS,
        content: JsonObjectBuilder.() -> Unit = {},
    ): Pair<Long, JsonObject> {
        val requestId = requestIds.incrementAndGet()
        if (type == "LOAD") currentLoadRequestId = requestId
        return try {
            val payload =
                buildJsonObject {
                    put("type", type)
                    put("requestId", requestId)
                    content()
                }
            send(namespace, destinationId, payload.toString())
            withTimeoutOrNull(timeoutMs.milliseconds) {
                messages
                    .mapNotNull { (seq, message) ->
                        message
                            .payloadObject()
                            ?.takeIf { it["requestId"]?.jsonPrimitive?.intOrNull == requestId }
                            ?.let { seq to it }
                    }.first()
            } ?: throw SocketTimeoutException("Cast $type timed out after ${timeoutMs}ms")
        } finally {
            if (type == "LOAD" && currentLoadRequestId == requestId) currentLoadRequestId = null
        }
    }

    private fun sendMediaCommand(
        type: String,
        content: JsonObjectBuilder.() -> Unit = {},
    ) {
        val destination = transportId ?: return
        send(
            MEDIA_NAMESPACE,
            destination,
            buildJsonObject {
                put("type", type)
                put("requestId", requestIds.incrementAndGet())
                receiverSessionId?.let { put("sessionId", it) }
                mediaSessionId?.let { put("mediaSessionId", it) }
                content()
            }.toString(),
        )
    }

    private fun sendConnection(destinationId: String) {
        send(
            CONNECTION_NAMESPACE,
            destinationId,
            buildJsonObject {
                put("type", "CONNECT")
                put("origin", buildJsonObject {})
                put("userAgent", "Metrolist")
            }.toString(),
        )
    }

    private fun send(
        namespace: String,
        destinationId: String,
        payload: String,
    ) {
        if (closed) return
        val bytes = encodeCastWireMessage(CastWireMessage(sourceId, destinationId, namespace, payload))
        require(bytes.size <= MAX_CAST_MESSAGE_SIZE)
        synchronized(writeLock) {
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
        }
    }

    private fun readLoop() {
        var consecutiveReadTimeouts = 0
        val headerBytes = ByteArray(Int.SIZE_BYTES)
        var headerRead = 0
        try {
            while (!closed) {
                while (headerRead < Int.SIZE_BYTES) {
                    val read =
                        try {
                            input.read(headerBytes, headerRead, Int.SIZE_BYTES - headerRead)
                        } catch (timeout: SocketTimeoutException) {
                            if (closed) return
                            consecutiveReadTimeouts++
                            if (consecutiveReadTimeouts >= MAX_CONSECUTIVE_READ_TIMEOUTS) throw timeout
                            // Actively probe the receiver while preserving any partial frame header bytes already read.
                            send(HEARTBEAT_NAMESPACE, RECEIVER_ID, buildJsonObject { put("type", "PING") }.toString())
                            continue
                        }
                    if (read < 0) {
                        if (headerRead == 0) return
                        throw EOFException("Receiver closed during message header")
                    }
                    headerRead += read
                    consecutiveReadTimeouts = 0
                }
                val size = ByteBuffer.wrap(headerBytes).int
                headerRead = 0
                require(size in 1..MAX_CAST_MESSAGE_SIZE)
                val message = decodeCastWireMessage(input.readUpTo(size).also { require(it.size == size) })
                if (message.namespace == HEARTBEAT_NAMESPACE && message.payloadObject()?.type() == "PING") {
                    send(HEARTBEAT_NAMESPACE, message.sourceId, buildJsonObject { put("type", "PONG") }.toString())
                }
                val payload = message.payloadObject()
                val seq = messageSequences.incrementAndGet()
                when (payload?.type()) {
                    "MEDIA_STATUS" -> {
                        updateMediaStatus(payload)
                    }

                    "RECEIVER_STATUS" -> {
                        updateReceiverStatus(payload, seq)
                    }

                    "CLOSE" -> {
                        if (message.namespace == CONNECTION_NAMESPACE) {
                            var shouldCloseSession = false
                            synchronized(this) {
                                if (message.sourceId == transportId) {
                                    if (!loading && !_state.value.hasEnded) {
                                        // Another sender or the user stopped the receiver app during active playback.
                                        shouldCloseSession = true
                                    } else {
                                        // Between tracks, clear the dead transport so the next LOAD relaunches cleanly.
                                        transportId = null
                                        receiverSessionId = null
                                        mediaSessionId = null
                                    }
                                }
                            }
                            if (shouldCloseSession) {
                                close()
                                break
                            }
                        }
                    }

                    "LOAD_FAILED", "LOAD_CANCELLED" -> {
                        // Deliver to requestWithSeq so load() can force-relaunch the receiver app and retry instead of killing the socket.
                    }
                }
                messages.tryEmit(seq to message)
            }
        } catch (error: Exception) {
            if (!closed) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "GoogleCast", "Receiver connection failed", error)
            }
        } finally {
            if (!closed) close()
        }
    }

    @Synchronized
    private fun updateMediaStatus(
        payload: JsonObject,
        loadedMediaGeneration: Long? = null,
    ) {
        if (closed) return
        val status = payload["status"]?.jsonArray?.firstOrNull()?.jsonObject ?: return
        val statusMediaSessionId = status["mediaSessionId"]?.jsonPrimitive?.intOrNull
        val statusMediaGeneration =
            if (loadedMediaGeneration != null) {
                statusMediaSessionId?.let { mediaSessionGenerations[it] = loadedMediaGeneration }
                if (statusMediaSessionId != null) pendingMediaGeneration = null
                loadedMediaGeneration
            } else {
                val sessionId = statusMediaSessionId ?: return
                mediaSessionGenerations[sessionId]
                    ?: pendingMediaGeneration?.also {
                        mediaSessionGenerations[sessionId] = it
                        pendingMediaGeneration = null
                    } ?: return
            }
        if (pendingMediaGeneration == null) {
            mediaSessionGenerations.entries.removeIf { it.value < statusMediaGeneration - 1L }
        }
        if (statusMediaGeneration != mediaGeneration) return
        mediaSessionId = statusMediaSessionId ?: mediaSessionId
        updatePlaybackPosition()
        val current = _state.value
        val playerState = status["playerState"]?.jsonPrimitive?.contentOrNull
        val idleReason = status["idleReason"]?.jsonPrimitive?.contentOrNull
        if (playerState == "IDLE" && idleReason == "ERROR") {
            close()
            return
        }
        val duration =
            status["media"]
                ?.jsonObject
                ?.get("duration")
                ?.jsonPrimitive
                ?.doubleOrNull
        _state.value =
            current.copy(
                isPlaying = playerState == "PLAYING" || playerState == "BUFFERING",
                isBuffering = playerState == "BUFFERING",
                positionMs =
                    status["currentTime"]
                        ?.jsonPrimitive
                        ?.doubleOrNull
                        ?.times(1000.0)
                        ?.toLong() ?: current.positionMs,
                durationMs = duration?.times(1000.0)?.toLong() ?: current.durationMs,
                hasEnded = playerState == "IDLE" && idleReason == "FINISHED",
                mediaGeneration = statusMediaGeneration,
            )
    }

    @Synchronized
    private fun updatePlaybackPosition() {
        if (closed) return
        val current = _state.value
        if (current.connected && current.isPlaying && !current.isBuffering && !current.hasEnded) {
            val positionMs = current.positionMs + positionUpdatedAt.elapsedNow().inWholeMilliseconds
            _state.value =
                current.copy(positionMs = positionMs.coerceAtMost(current.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE))
        }
        positionUpdatedAt = TimeSource.Monotonic.markNow()
    }

    @Synchronized
    private fun updateReceiverStatus(
        payload: JsonObject,
        seq: Long,
    ) {
        if (closed) return
        if (seq > latestReceiverStatusSeq) {
            latestReceiverStatusSeq = seq
            latestDefaultReceiverSessionId = findDefaultReceiver(payload)?.get("sessionId")?.jsonPrimitive?.contentOrNull
        }
        val level =
            payload["status"]
                ?.jsonObject
                ?.get("volume")
                ?.jsonObject
                ?.get("level")
                ?.jsonPrimitive
                ?.doubleOrNull
        if (level != null) _state.value = _state.value.copy(volume = level.toFloat().coerceIn(0f, 1f))
        val status = payload["status"]?.jsonObject ?: return
        val sessionId = receiverSessionId ?: return
        if (receiverApplicationRunning(status, sessionId)) return
        if (!loading && !_state.value.hasEnded) {
            // Another sender or the user stopped the receiver app during playback.
            close()
            return
        }
        // Between tracks, the next load relaunches the receiver app instead of sending LOAD to a dead transport.
        transportId = null
        receiverSessionId = null
        mediaSessionId = null
    }

    private fun findDefaultReceiver(payload: JsonObject): JsonObject? =
        payload["status"]
            ?.jsonObject
            ?.get("applications")
            ?.jsonArray
            ?.firstOrNull { application ->
                application.jsonObject["appId"]?.jsonPrimitive?.contentOrNull == DEFAULT_MEDIA_RECEIVER_APP_ID
            }?.jsonObject

    private fun CastWireMessage.payloadObject(): JsonObject? = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull()

    private fun JsonObject.type(): String? = this["type"]?.jsonPrimitive?.contentOrNull

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        pollingJob?.cancel()
        heartbeatJob?.cancel()
        readerJob?.cancel()
        val _ = runCatching { socket.close() }
        _state.value = CastSessionState(mediaGeneration = mediaGeneration)
    }

    private companion object {
        const val RECEIVER_ID = "receiver-0"
        const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
        const val CONNECTION_NAMESPACE = "urn:x-cast:com.google.cast.tp.connection"
        const val HEARTBEAT_NAMESPACE = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val RECEIVER_NAMESPACE = "urn:x-cast:com.google.cast.receiver"
        const val MEDIA_NAMESPACE = "urn:x-cast:com.google.cast.media"
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 30_000
        const val COMMAND_TIMEOUT_MS = 8_000L
        const val LAUNCH_TIMEOUT_MS = 15_000L

        // Receivers fetch and buffer the first segment before answering LOAD, which can take long on slow networks.
        const val LOAD_TIMEOUT_MS = 25_000L
        const val POST_LAUNCH_SETTLE_MS = 300L
        const val HEARTBEAT_INTERVAL_MS = 5_000L
        const val POSITION_INTERVAL_MS = 1_000L
        const val STATUS_INTERVAL_MS = 15_000L
        const val MAX_CONSECUTIVE_POLL_ERRORS = 5
        const val MAX_CONSECUTIVE_READ_TIMEOUTS = 2
    }
}

private const val MAX_CAST_MESSAGE_SIZE = 512 * 1024
