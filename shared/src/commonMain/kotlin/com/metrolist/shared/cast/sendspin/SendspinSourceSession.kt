package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastError
import com.metrolist.shared.cast.CastMedia
import com.metrolist.shared.deviceconnect.DeviceCrypto
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.concurrent.Volatile
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val SOURCE_ROLE = "source@v1"

/** The track that feeds the input. [chunks] closes after the last one. */
private class SourceTrack(
    val startMs: Long,
    val input: SendspinHttpInput,
) {
    val chunks = Channel<ShortArray>(BUFFERED_CHUNKS)
    var playedChunks = 0L
    var job: Job? = null

    val positionMs: Long
        get() = startMs + playedChunks * SENDSPIN_CHUNK_MS

    suspend fun stop() {
        // Cancelled first, so the job does not take the aborted read for a playback error.
        job?.cancel()
        input.abort()
        job?.join()
    }

    private companion object {
        const val BUFFERED_CHUNKS = 100
    }
}

/** Streams to a Sendspin server such as Music Assistant, which plays this device as one of its inputs. */
internal class SendspinSourceSession(
    parentScope: CoroutineScope,
    device: CastDevice,
    store: SendspinCredentialStore,
    private val appVersion: String,
    private val decoder: SendspinDecoder = platformSendspinDecoder(),
) : SendspinSession(parentScope, device, store) {
    private val serverName = MutableStateFlow<String?>(null)
    private val isSourceActive = MutableStateFlow(false)
    private val isClockReady = MutableStateFlow(false)
    private val timeFilter = SendspinTimeFilter()
    private var pendingTime: CompletableDeferred<SendspinMessage>? = null
    private var clockJob: Job? = null

    private var activities = emptyList<String>()

    /** Pairing activations since the handshake that [pairingHash] identifies. */
    private var pairingIndex = 0
    private var pairingHash: ByteArray? = null

    /** Code entries over all attempts of this connection, which limits how often a server can guess. */
    private var codeRounds = 0
    private var pairing: ServerPairing? = null

    private var media: CastMedia? = null
    private var mediaUrl = ""

    @Volatile
    private var track: SourceTrack? = null

    @Volatile
    private var gain = 1f
    private var reportedSignal: Boolean? = null
    private var streamJob: Job? = null
    private var hintJob: Job? = null

    /** The pairing attempt that the server started last. */
    private class ServerPairing(
        val isDynamic: Boolean,
        val index: Int,
        val clientNonce: ByteArray = DeviceCrypto.secureRandomBytes(SENDSPIN_KEY_SIZE),
        val key: SendspinPsk = SendspinPsk(DeviceCrypto.secureRandomBytes(SENDSPIN_KEY_SIZE), SendspinPskCategory.LONG_TERM),
    ) {
        var timeout: Job? = null
        var round = 0
        var code: String? = null
        var cpace: SendspinCPace? = null
        var isFinalized = false
    }

    override suspend fun handshake(socket: DefaultClientWebSocketSession): SendspinChannel =
        SendspinChannel.connect(socket, store.clientIdentity) { serverId, id, category ->
            when (category) {
                SendspinPskCategory.LONG_TERM.code -> store.serverPsk(serverId)?.takeIf { it.id == id }
                SendspinPskCategory.PAIRING.code -> store.pairingPsk.takeIf { it.id == id }
                SendspinPskCategory.SENTINEL.code -> SendspinPsk.sentinel.takeIf { it.id == id }
                else -> throw SendspinProtocolException("Unknown key category")
            }
        }

    override suspend fun load(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        mediaGeneration: Long,
    ) = untilEnded {
        if (channel == null) SendspinPairing.orCancelled(cancelCount, ::connect)
        control.withLock {
            // Without a track, the running stream cannot end the new one because the old one is over.
            track?.stop()
            track = null
            this.media = media
            this.mediaUrl = mediaUrl
            mutableState.update {
                it.copy(
                    isPlaying = autoplay,
                    isBuffering = autoplay,
                    positionMs = positionMs,
                    durationMs = media.durationMs,
                    hasEnded = false,
                    mediaGeneration = mediaGeneration,
                )
            }
            startTrack(positionMs)
            sendSignal()
        }
    }

    private suspend fun connect() {
        val channel = open()
        if (channel.psk.category == SendspinPskCategory.LONG_TERM) {
            sendspinTimeout(SETUP_TIMEOUT) { isSourceActive.first { it } }
        } else {
            // Servers take inputs only from paired devices. The server starts the pairing.
            SendspinPairing.run {
                showToken()
                isSourceActive.first { it }
            }
        }
        sendspinTimeout(SETUP_TIMEOUT) { isClockReady.first { it } }
        // Servers start an input when its signal appears, so the first report must not carry it yet.
        sendState(hasSignal = false)
        mutableState.update { it.copy(connected = true) }
        launchStep(::reportPosition)
    }

    private fun showToken(code: String? = null) {
        val token = SendspinPairingToken.encode(store.clientIdentity.publicKey, store.pairingPsk.key)
        SendspinPairing.show(SendspinPrompt.ShowCode(serverName.value ?: device.name, token, code))
    }

    override suspend fun onMessage(message: SendspinMessage) {
        val payload = message.payload
        when (message.type) {
            "server/hello" -> {
                serverName.value = payload.string("name")
                val codecs = payload.objectOrNull("source@v1_support")?.strings("supported_codecs").orEmpty()
                if ("flac" !in codecs) throw SendspinException(CastError.UNSUPPORTED_STREAM, "Server takes no inputs")
                sendHello()
            }

            "server/activate" -> {
                applyActivation(payload)
            }

            "server/time" -> {
                val _ = pendingTime?.complete(message)
            }

            "server/command" -> {
                payload.objectOrNull("source")?.let { source ->
                    val command = source.string("command")
                    val isRejected = "unsupported_format" in source && source.boolean("unsupported_format")
                    if (isRejected) throw SendspinException(CastError.UNSUPPORTED_STREAM, "Server refused the format")
                    launchStep {
                        control.withLock {
                            if (command == "start") {
                                openStream()
                            } else if (command == "stop") {
                                stopStream()
                            }
                        }
                    }
                }
            }

            "server/unpair" -> {
                val channel = channel ?: return
                if (channel.psk.category != SendspinPskCategory.LONG_TERM) return
                store.forgetServer(channel.peerId)
                channel.send("client/goodbye", buildJsonObject { put("reason", "unpaired") })
                throw SendspinException(CastError.CONNECTION_FAILED, "Server removed the pairing")
            }

            else -> {
                if (message.type.startsWith("server/pair-") || message.type == "pair/abort") handlePairing(message)
            }
        }
    }

    private suspend fun sendHello() {
        channel?.send(
            "client/hello",
            buildJsonObject {
                put("name", localName)
                putJsonObject("device_info") {
                    put("product_name", SENDSPIN_APP_NAME)
                    put("software_version", appVersion.truncateUtf8(64))
                }
                put("supported_roles", JsonArray(listOf(JsonPrimitive(SOURCE_ROLE))))
                putJsonObject("supported_pair_methods") {
                    putJsonObject("pairing_psk") { put("locations", JsonArray(listOf(JsonPrimitive("device")))) }
                    putJsonObject("dynamic_pairing_code") {
                        put("out_channels", JsonArray(listOf(JsonPrimitive("display"))))
                        put("formats", JsonArray(listOf(JsonPrimitive("digits"))))
                    }
                }
                putJsonObject("unpaired_access") { put("enabled", false) }
            },
        )
    }

    private suspend fun applyActivation(payload: JsonObject) {
        val channel = channel ?: return
        val next = payload.strings("activities")
        val roles = if ("active_roles" in payload) payload.strings("active_roles") else null
        val isPaired = channel.psk.category == SendspinPskCategory.LONG_TERM
        if (roles.orEmpty().any { it != SOURCE_ROLE } || (isPaired && "pairing" in next)) refuse("unauthorized")
        if (!isPaired && ("playback" in next || !roles.isNullOrEmpty())) refuse("pairing_required")
        activities = next
        endPairing()
        val wasActive = isSourceActive.value
        if (roles != null || !isPaired) isSourceActive.value = isPaired && roles?.contains(SOURCE_ROLE) == true
        if (!wasActive && isSourceActive.value && state.value.connected) {
            launchStep {
                control.withLock {
                    sendState(hasSignal = false)
                    sendSignal()
                }
            }
        }
        if (!isSourceActive.value || "playback" !in next) launchStep { control.withLock { stopStream() } }
        if ("pairing" in next) {
            startPairing(payload.objectOrNull("pairing") ?: throw SendspinProtocolException("Missing pairing method"))
        }
        if (clockJob == null) clockJob = launchStep(::followClock)
    }

    private suspend fun refuse(reason: String): Nothing {
        channel?.send("client/goodbye", buildJsonObject { put("reason", reason) })
        throw SendspinException(CastError.CONNECTION_FAILED, "Refused the server: $reason")
    }

    private suspend fun startPairing(parameters: JsonObject) {
        val channel = channel ?: return
        if (pairingHash !== channel.handshakeHash) {
            pairingHash = channel.handshakeHash
            pairingIndex = 0
        }
        pairingIndex++
        val method = parameters.string("method")
        val isDynamic = method == "dynamic_pairing_code" && parameters.string("format") == "digits"
        val matches = if (method == "pairing_psk") SendspinPskCategory.PAIRING else SendspinPskCategory.SENTINEL
        if ((!isDynamic && method != "pairing_psk") || channel.psk.category != matches) {
            abortPairing("method_not_supported")
            return
        }
        if (isDynamic && codeRounds >= MAX_ROUNDS) {
            channel.send("client/pair-pending", buildJsonObject { put("pairing_index", pairingIndex) })
            return
        }
        val attempt = ServerPairing(isDynamic, pairingIndex)
        pairing = attempt
        channel.send(
            "client/pair-init",
            buildJsonObject {
                put("pairing_index", attempt.index)
                if (isDynamic) put("commit_B", SendspinPairingCode.commitment(attempt.clientNonce).base64Url())
            },
        )
        if (isDynamic) {
            attempt.timeout =
                launchStep {
                    delay(ATTEMPT_TIMEOUT)
                    if (pairing === attempt) {
                        // Ending the attempt cancels this job, which would keep the message from going out.
                        abortPairing("attempt_timeout")
                        if (pairing === attempt) endPairing()
                    }
                }
        } else {
            attempt.isFinalized = true
            channel.send("client/pair-finalize", buildJsonObject { put("long_term_psk", attempt.key.key.base64Url()) })
        }
    }

    private suspend fun abortPairing(reason: String) {
        channel?.send(
            "pair/abort",
            buildJsonObject {
                put("pairing_index", pairingIndex)
                put("reason", reason)
            },
        )
    }

    private fun endPairing() {
        pairing?.timeout?.cancel()
        val hadCode = pairing?.code != null
        pairing = null
        if (hadCode && !isSourceActive.value) showToken()
    }

    private suspend fun handlePairing(message: SendspinMessage) {
        val channel = channel ?: return
        val attempt = pairing ?: return
        val payload = message.payload
        when (message.type) {
            "pair/abort" -> {
                endPairing()
            }

            "server/pair-init" -> {
                if (!attempt.isDynamic || attempt.isFinalized) throw SendspinProtocolException("Unexpected pair-init")
                attempt.round++
                codeRounds++
                attempt.cpace = null
                val code =
                    attempt.code ?: SendspinPairingCode.digits(channel.handshakeHash, payload.bytes("nonce_A"), attempt.clientNonce)
                attempt.code = code
                showToken(code)
            }

            "server/pair-auth" -> {
                val code = attempt.code ?: throw SendspinProtocolException("Unexpected pair-auth")
                if (attempt.cpace != null) throw SendspinProtocolException("Repeated pair-auth")
                val sid = SendspinPairingCode.sessionId(channel.handshakeHash, attempt.index, attempt.round)
                val cpace = SendspinCPace(isServer = false, sid, SendspinCPace.generator(code.encodeToByteArray(), sid))
                cpace.derive(payload.bytes("pake_msg_1"))
                attempt.cpace = cpace
                channel.send("client/pair-auth", buildJsonObject { put("pake_msg_2", cpace.share.base64Url()) })
            }

            "server/pair-confirm" -> {
                val cpace = attempt.cpace?.takeIf { !attempt.isFinalized } ?: throw SendspinProtocolException("Unexpected pair-confirm")
                if (!cpace.verifyPeer(payload.bytes("server_kc", 64))) {
                    if (codeRounds < MAX_ROUNDS) {
                        channel.send("client/pair-retry")
                    } else {
                        endPairing()
                        abortPairing("pairing_code_mismatch")
                    }
                    return
                }
                val sid = SendspinPairingCode.sessionId(channel.handshakeHash, attempt.index, attempt.round)

                fun wrap(
                    label: String,
                    value: ByteArray,
                ) = channel.seal(SendspinPairingCode.wrapKey(label, sid, cpace.sessionKey), value).base64Url()
                attempt.isFinalized = true
                channel.send(
                    "client/pair-confirm",
                    buildJsonObject {
                        put("client_kc", cpace.ownTag().base64Url())
                        put("wrapped_nonce_B", wrap(SendspinPairingCode.NONCE_LABEL, attempt.clientNonce))
                    },
                )
                channel.send(
                    "client/pair-finalize",
                    buildJsonObject { put("wrapped_psk", wrap(SendspinPairingCode.PSK_LABEL, attempt.key.key)) },
                )
            }

            "server/pair-finalize" -> {
                if (!attempt.isFinalized) throw SendspinProtocolException("Unexpected pair-finalize")
                attempt.timeout?.cancel()
                store.pairServer(channel.peerId, attempt.key)
            }
        }
    }

    /** Measures the server's clock in bursts, as section 9 of the spec asks. */
    private suspend fun followClock() {
        var burst = 0
        while (true) {
            var best: Triple<Long, Long, Long>? = null
            var isValid = true
            for (i in 0 until BURST_SIZE) {
                val reply = CompletableDeferred<SendspinMessage>().also { pendingTime = it }
                channel?.send("client/time") { now -> buildJsonObject { put("client_transmitted", now) } }
                val answer = withTimeoutOrNull(TIME_REPLY_TIMEOUT) { reply.await() }
                if (answer == null) {
                    isValid = false
                    break
                }
                val sentAt = answer.payload.long("client_transmitted")
                val serverReceived = answer.payload.long("server_received")
                val serverSent = answer.payload.long("server_transmitted")
                val maxError = ((answer.receivedAt - sentAt) - (serverSent - serverReceived)) / 2
                val offset = ((serverReceived - sentAt) + (serverSent - answer.receivedAt)) / 2
                if (maxError > 0 && (best == null || maxError < best.second)) best = Triple(offset, maxError, answer.receivedAt)
            }
            if (isValid && best != null) {
                timeFilter.update(best.first, best.second, best.third)
                if (timeFilter.isReady) isClockReady.value = true
            }
            delay(if (burst++ < 3) 1.seconds else BURST_INTERVAL)
        }
    }

    private suspend fun sendState(hasSignal: Boolean) {
        reportedSignal = hasSignal
        channel?.send(
            "client/state",
            buildJsonObject {
                put("available", true)
                putJsonObject("source") {
                    put("signal", if (hasSignal) "present" else "absent")
                    put("name", SENDSPIN_APP_NAME)
                }
            },
        )
    }

    private suspend fun sendSignal() {
        val hasSignal = state.value.isPlaying
        if (channel != null && reportedSignal != hasSignal) sendState(hasSignal)
        hintJob?.cancel()
        if (hasSignal && streamJob == null) {
            hintJob =
                launchStep {
                    // A server that starts inputs by itself does so within this time.
                    delay(INPUT_HINT_DELAY)
                    SendspinPairing.show(SendspinPrompt.ChooseInput(serverName.value ?: device.name))
                    // The session may have closed at this moment, after it cleared the hint.
                    if (!scope.isActive) SendspinPairing.clearHint()
                }
        } else {
            SendspinPairing.clearHint()
        }
    }

    private suspend fun startTrack(positionMs: Long) {
        track?.stop()
        val media = media ?: return
        val next = SourceTrack(positionMs, SendspinHttpInput(mediaUrl))
        track = next
        next.job =
            launchStep {
                withContext(Dispatchers.IO) {
                    var source: SendspinPcm? = null
                    try {
                        source = decoder.open(next.input, media, positionMs, FORMAT.sampleRate)
                        while (true) next.chunks.send(source.readChunk(SAMPLES_PER_CHUNK) ?: break)
                        val _ = next.chunks.close()
                    } catch (error: Exception) {
                        // Aborting the decoder makes its read fail, which is not an error of the track.
                        if (isActive) throw SendspinException(CastError.PLAYBACK_FAILED, "Playback failed: ${error::class.simpleName}")
                    } finally {
                        source?.close()
                    }
                }
            }
    }

    private suspend fun openStream() {
        if (streamJob != null || !isSourceActive.value || "playback" !in activities) return
        val channel = channel ?: return
        hintJob?.cancel()
        SendspinPairing.clearHint()
        val encoder = SendspinEncoder(FORMAT)
        channel.send("client-stream/start", buildJsonObject { put("source", FORMAT.toJson(encoder.codecHeader)) })
        streamJob = launchStep { streamAudio(channel, encoder) }
    }

    private suspend fun stopStream() {
        val job = streamJob ?: return
        streamJob = null
        job.cancelAndJoin()
        channel?.send("client-stream/end", buildJsonObject { put("roles", JsonArray(listOf(JsonPrimitive("source")))) })
        // The server ended the playback, which pauses the track here.
        mutableState.update { it.copy(isPlaying = false, isBuffering = false) }
        if (reportedSignal == true) sendState(hasSignal = false)
    }

    /** Sends the track in real time, and silence while it is paused, loading or between tracks. */
    private suspend fun streamAudio(
        channel: SendspinChannel,
        encoder: SendspinEncoder,
    ) {
        val silence = ShortArray(SAMPLES_PER_CHUNK)
        var capturedAt = sendspinNowUs()
        var idleSince: Long? = null
        while (true) {
            val current = track
            val isPlaying = state.value.isPlaying
            var chunk: ShortArray? = null
            if (current != null && isPlaying) {
                val result = current.chunks.tryReceive()
                chunk = result.getOrNull()
                if (chunk != null) current.playedChunks++
                if (result.isClosed) {
                    control.withLock {
                        // A seek or a new track may have replaced this one since the loop read it.
                        if (track === current) {
                            mutableState.update {
                                it.copy(isPlaying = false, isBuffering = false, positionMs = it.durationMs, hasEnded = true)
                            }
                        }
                    }
                } else if (state.value.isBuffering != (chunk == null)) {
                    val isBuffering = chunk == null
                    mutableState.update { if (it.isPlaying) it.copy(isBuffering = isBuffering) else it }
                }
            }
            val now = sendspinNowUs()
            idleSince = if (state.value.isPlaying) null else idleSince ?: now
            if (idleSince != null && now - idleSince > IDLE_SIGNAL_US && reportedSignal == true) {
                control.withLock { if (!state.value.isPlaying) sendState(hasSignal = false) }
            }
            // After a stall, continue from the present instead of sending a burst of stale audio.
            if (now - capturedAt > MAX_LAG_US) capturedAt = now
            val timestamp = timeFilter.serverTime(capturedAt)
            val audio = encoder.encode(chunk?.let(::applyGain) ?: silence)
            channel.sendBinary { audioMessage(timestamp, audio) }
            capturedAt += SENDSPIN_CHUNK_MS * 1_000L
            delay((capturedAt - sendspinNowUs()).coerceAtLeast(0).microseconds)
        }
    }

    private fun applyGain(chunk: ShortArray): ShortArray {
        val factor = gain
        if (factor < 1f) for (i in chunk.indices) chunk[i] = (chunk[i] * factor).roundToInt().toShort()
        return chunk
    }

    private fun audioMessage(
        timestamp: Long,
        audio: ByteArray,
    ): ByteArray {
        val message = ByteArray(9 + audio.size)
        message[0] = SOURCE_CHUNK
        for (i in 0 until 8) message[1 + i] = (timestamp shr (56 - 8 * i)).toByte()
        audio.copyInto(message, 9)
        return message
    }

    override suspend fun play() =
        control.withLock {
            if (media == null) return@withLock
            if (state.value.hasEnded) startTrack(0)
            mutableState.update { it.copy(isPlaying = true, isBuffering = streamJob == null, hasEnded = false) }
            sendSignal()
        }

    override suspend fun pause() =
        control.withLock {
            mutableState.update { it.copy(isPlaying = false, isBuffering = false) }
            sendSignal()
        }

    override suspend fun stopReading() =
        control.withLock {
            track?.stop()
            track = null
            mutableState.update { it.copy(isPlaying = false, isBuffering = false) }
        }

    override suspend fun stop() {
        pause()
        stopReading()
        control.withLock { media = null }
    }

    override suspend fun seekTo(positionMs: Long) =
        control.withLock {
            startTrack(positionMs)
            mutableState.update { it.copy(positionMs = positionMs, hasEnded = false) }
        }

    override suspend fun setVolume(volume: Float) {
        gain = volume.coerceIn(0f, 1f).pow(VOLUME_EXPONENT)
        mutableState.update { it.copy(volume = volume) }
    }

    private suspend fun reportPosition() {
        while (true) {
            delay(POSITION_INTERVAL)
            control.withLock {
                val position = track?.positionMs ?: return@withLock
                mutableState.update { if (it.isPlaying) it.copy(positionMs = position) else it }
            }
        }
    }

    override fun releaseMedia() {
        track?.input?.abort()
        decoder.close()
    }

    override suspend fun sayGoodbye(channel: SendspinChannel) =
        channel.send("client/goodbye", buildJsonObject { put("reason", "user_request") })

    private companion object {
        val FORMAT = SendspinFormat("flac", 48_000, 2, 16)
        val SAMPLES_PER_CHUNK = FORMAT.sampleRate * SENDSPIN_CHUNK_MS / 1_000 * 2
        const val SOURCE_CHUNK: Byte = 12
        const val MAX_ROUNDS = 20
        const val BURST_SIZE = 8
        const val MAX_LAG_US = 200_000L
        const val IDLE_SIGNAL_US = 5_000_000L

        // The spec's curve from perceived loudness to amplitude.
        const val VOLUME_EXPONENT = 1.5f
        val SETUP_TIMEOUT = 15.seconds
        val ATTEMPT_TIMEOUT = 2.minutes
        val TIME_REPLY_TIMEOUT = 2.seconds
        val BURST_INTERVAL = 8.seconds
        val INPUT_HINT_DELAY = 3.seconds
        val POSITION_INTERVAL = 1.seconds
    }
}
