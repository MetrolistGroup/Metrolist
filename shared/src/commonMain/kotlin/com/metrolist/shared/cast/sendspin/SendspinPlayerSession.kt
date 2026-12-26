package com.metrolist.shared.cast.sendspin

import androidx.compose.ui.text.intl.LocaleList
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastError
import com.metrolist.shared.cast.CastMedia
import com.metrolist.shared.cast.castVolumePercent
import com.metrolist.shared.deviceconnect.DeviceCrypto
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val PLAYER_ROLE = "player@v1"
private const val METADATA_ROLE = "metadata@v1"
private const val CONTROLLER_ROLE = "controller@v1"

private class SpeakerHello(
    val formats: List<SendspinFormat>,
    val bufferCapacity: Int,
    val pairMethods: JsonObject,
    val allowsUnpaired: Boolean,
    /** The roles this device activates, all of which the speaker offers. */
    val roles: List<String>,
)

private data class SpeakerState(
    val isAvailable: Boolean,
    val volume: Int?,
    val isMuted: Boolean,
    val outputDelayUs: Long,
    val leadTimeUs: Long,
    val commands: List<String>,
    val preferredFormat: SendspinFormat?,
)

/** The audio already sent, for the limit in section 14.5 of the spec. */
private class SentAudio(
    private val capacity: Int,
) {
    private val chunks = ArrayDeque<Pair<Long, Int>>()

    fun add(
        endsAt: Long,
        size: Int,
    ) = chunks.addLast(endsAt to size)

    fun clear() = chunks.clear()

    /** How long to wait before [size] more bytes fit. */
    fun waitFor(
        size: Int,
        outputDelayUs: Long,
        now: Long,
    ): Long {
        while (chunks.isNotEmpty() && chunks.first().first <= now) chunks.removeFirst()
        var excess = chunks.sumOf { (endsAt, bytes) -> if (endsAt - outputDelayUs > now) bytes else 0 } + size - capacity
        if (excess <= 0) return 0
        for ((endsAt, bytes) in chunks) {
            if (endsAt - outputDelayUs <= now) continue
            excess -= bytes
            if (excess <= 0) return endsAt - outputDelayUs - now
        }
        return 0
    }
}

/** Plays to a Sendspin speaker. This device is the Sendspin server and the speaker is its only player. */
internal class SendspinPlayerSession(
    parentScope: CoroutineScope,
    device: CastDevice,
    store: SendspinCredentialStore,
    private val decoder: SendspinDecoder = platformSendspinDecoder(),
) : SendspinSession(parentScope, device, store) {
    private val hello = CompletableDeferred<SpeakerHello>()
    private val speaker = MutableStateFlow<SpeakerState?>(null)
    private val groupId = DeviceCrypto.secureRandomBytes(SENDSPIN_KEY_SIZE).base64Url()

    private var media: CastMedia? = null
    private var mediaUrl = ""
    private var isStreamOpen = false
    private var declaresPlayback = false
    private var sent = SentAudio(0)
    private var pump: Job? = null
    private var activeFormat: SendspinFormat? = null

    @Volatile
    private var input: SendspinHttpInput? = null

    /** The server time at which [anchorPositionMs] is heard. */
    @Volatile
    private var anchorUs = 0L

    @Volatile
    private var anchorPositionMs = 0L

    override suspend fun handshake(socket: DefaultClientWebSocketSession): SendspinChannel =
        SendspinChannel.accept(socket, store.serverIdentity, store::speakerPsk)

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
            stopPump()
            this.media = media
            this.mediaUrl = mediaUrl
            anchorPositionMs = positionMs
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
            if (autoplay) {
                startStream(positionMs)
            } else {
                closeStream()
                sendMetadata(sendspinNowUs(), positionMs, isPlaying = false)
            }
            sendController()
        }
    }

    private suspend fun connect() {
        val channel = open()
        channel.send(
            "server/hello",
            buildJsonObject {
                put("name", localName)
                // A speaker that reads its pairing code aloud picks the language from these. One read at connect is enough.
                @Suppress("DEPRECATION")
                val languages =
                    LocaleList.current
                        .map { it.toLanguageTag() }
                        .filter { it.length in 1..35 }
                        .take(8)
                if (languages.isNotEmpty()) put("languages", JsonArray(languages.map(::JsonPrimitive)))
            },
        )
        val hello = sendspinTimeout(SETUP_TIMEOUT) { hello.await() }
        if (hello.formats.none { it.fits(hello) }) throw SendspinException(CastError.UNSUPPORTED_STREAM, "No common audio format")
        // A speaker that lost its pairing falls back to the open key. While our record exists it must pair again.
        val isPaired = channel.psk.category == SendspinPskCategory.LONG_TERM
        // Declaring playback right away lets a speaker that another server only keeps connected switch to this one.
        val activation = sendspinActivation(listOf("playback"), hello.roles)
        if (isPaired || (hello.allowsUnpaired && store.speakerPsk(channel.peerId) == null)) {
            channel.send("server/activate", activation)
        } else {
            val psk = SendspinSpeakerPairing(channel, pairingMessages, device.name, hello.pairMethods).pair()
            store.pairSpeaker(channel.peerId, psk)
            channel.rekey(psk, activation)
        }
        declaresPlayback = true
        sendGroup(isPlaying = false)
        sendspinTimeout(SETUP_TIMEOUT) { speaker.filterNotNull().first() }
        // Some speakers call themselves unavailable until their clock follows ours.
        val _ =
            withTimeoutOrNull(AVAILABLE_TIMEOUT) { speaker.first { it?.isAvailable == true } }
                ?: throw SendspinException(CastError.RECEIVER_TAKEN_OVER, "Speaker is in use")
        mutableState.update { it.copy(connected = true) }
        launchStep(::reportPosition)
    }

    private fun SendspinFormat.fits(hello: SpeakerHello) =
        isProducible && SendspinEncoder(this).maxChunkBytes + CHUNK_HEADER_BYTES <= hello.bufferCapacity

    private suspend fun chooseFormat(): SendspinFormat {
        val hello = hello.await()
        val usable = hello.formats.filter { it.fits(hello) }
        return speaker.value?.preferredFormat?.takeIf { it in usable } ?: usable.first()
    }

    override suspend fun onMessage(message: SendspinMessage) {
        val payload = message.payload
        when (message.type) {
            "client/hello" -> {
                val _ = hello.complete(parseHello(payload))
            }

            "client/time" -> {
                val transmitted = payload.long("client_transmitted")
                // A rekey blocks senders until this loop has read the speaker's half of it.
                launchStep {
                    channel?.send("server/time") { now ->
                        buildJsonObject {
                            put("client_transmitted", transmitted)
                            put("server_received", message.receivedAt)
                            put("server_transmitted", now)
                        }
                    }
                }
            }

            "client/state" -> {
                applyState(payload)
            }

            "client/command" -> {
                payload.objectOrNull("controller")?.let { command ->
                    launchStep { if (CONTROLLER_ROLE in hello.await().roles) runCommand(command) }
                }
            }

            "client/goodbye" -> {
                val reason = payload.string("reason")
                val error =
                    if (reason == "another_server" || reason == "concurrent_attempt") {
                        CastError.RECEIVER_TAKEN_OVER
                    } else {
                        CastError.CONNECTION_FAILED
                    }
                fail(SendspinException(error, "Speaker left"))
            }

            else -> {
                if (message.type.startsWith("client/pair-") || message.type == "pair/abort") pairingMessages.send(message)
            }
        }
    }

    private fun parseHello(payload: JsonObject): SpeakerHello {
        val offered = payload.strings("supported_roles")
        val player = payload.objectOrNull("player@v1_support")
        if (PLAYER_ROLE !in offered || player == null) throw SendspinException(CastError.UNSUPPORTED_STREAM, "Not a speaker")
        val formats = player["supported_formats"] as? JsonArray ?: throw SendspinProtocolException("Missing formats")
        return SpeakerHello(
            formats =
                formats.mapNotNull {
                    SendspinFormat.parse(it as? JsonObject ?: throw SendspinProtocolException("Malformed format"))
                },
            bufferCapacity = player.int("buffer_capacity"),
            pairMethods = payload.objectOrNull("supported_pair_methods") ?: throw SendspinProtocolException("Missing pair methods"),
            allowsUnpaired = payload.objectOrNull("unpaired_access")?.boolean("enabled") == true,
            roles = listOf(PLAYER_ROLE, METADATA_ROLE, CONTROLLER_ROLE).filter { it in offered },
        )
    }

    private suspend fun applyState(payload: JsonObject) {
        val isAvailable = payload.boolean("available")
        val player = payload.objectOrNull("player")
        val previous = speaker.value
        val next =
            if (player == null) {
                previous?.copy(isAvailable = isAvailable) ?: return
            } else {
                SpeakerState(
                    isAvailable = isAvailable,
                    volume = if ("volume" in player) player.int("volume").coerceIn(0, 100) else null,
                    isMuted = "muted" in player && player.boolean("muted"),
                    outputDelayUs = player.long("output_delay_ms").coerceIn(0, 5_000) * 1_000,
                    leadTimeUs =
                        maxOf(player.long("required_lead_time_ms"), player.long("min_buffer_ms")).coerceIn(0, MAX_LEAD_MS) * 1_000,
                    commands = player.strings("supported_commands"),
                    preferredFormat = player.objectOrNull("format")?.let(SendspinFormat::parse),
                )
            }
        speaker.value = next
        mutableState.update { it.copy(volume = if (next.isMuted) 0f else (next.volume ?: 100) / 100f) }
        if (state.value.connected && !isAvailable) {
            fail(SendspinException(CastError.RECEIVER_TAKEN_OVER, "Speaker is in use"))
            return
        }
        if (previous == null) {
            launchStep { control.withLock { sendInitialState() } }
        } else if (previous.volume != next.volume || previous.isMuted != next.isMuted || previous.commands != next.commands) {
            launchStep { control.withLock { sendController() } }
        }
        if (previous != null && previous.preferredFormat != next.preferredFormat) {
            launchStep {
                control.withLock {
                    if (isStreamOpen && chooseFormat() != activeFormat) startStream(currentPosition())
                }
            }
        }
    }

    private suspend fun sendInitialState() {
        sendMetadata(sendspinNowUs(), anchorPositionMs, isPlaying = false)
        sendController()
    }

    private suspend fun runCommand(command: JsonObject) {
        when (command.string("command")) {
            "play" -> play()
            "pause", "stop" -> pause()
            "seek" -> command.long("position_ms").takeIf { it in 0..state.value.durationMs }?.let { seekTo(it) }
            "seek_relative" -> seekTo((currentPosition() + command.long("offset_ms")).coerceIn(0, maxOf(0, state.value.durationMs)))
            "volume" -> sendVolume(command.int("volume").coerceIn(0, 100))
            "mute" -> sendMute(command.boolean("mute"))
        }
    }

    override suspend fun play() =
        control.withLock {
            val position = if (state.value.hasEnded) 0L else currentPosition()
            if (media == null || (state.value.isPlaying && isStreamOpen)) return@withLock
            mutableState.update { it.copy(isPlaying = true, isBuffering = true, hasEnded = false) }
            startStream(position)
        }

    override suspend fun pause() = control.withLock { pauseLocked() }

    override suspend fun stop() =
        control.withLock {
            pauseLocked()
            media = null
        }

    private suspend fun pauseLocked() {
        val position = currentPosition()
        stopPump()
        anchorPositionMs = position
        mutableState.update { it.copy(isPlaying = false, isBuffering = false, positionMs = position) }
        closeStream()
        if (channel != null) sendMetadata(sendspinNowUs(), position, isPlaying = false)
    }

    override suspend fun seekTo(positionMs: Long) =
        control.withLock {
            stopPump()
            anchorPositionMs = positionMs
            mutableState.update { it.copy(positionMs = positionMs, hasEnded = false) }
            if (state.value.isPlaying) startStream(positionMs) else sendMetadata(sendspinNowUs(), positionMs, isPlaying = false)
        }

    override suspend fun setVolume(volume: Float) {
        sendVolume(castVolumePercent(volume))
        if (volume > 0 && speaker.value?.isMuted == true) sendMute(false)
    }

    private suspend fun sendVolume(percent: Int) =
        sendPlayerCommand("volume") {
            put("command", "volume")
            put("volume", percent)
        }

    private suspend fun sendMute(isMuted: Boolean) =
        sendPlayerCommand("mute") {
            put("command", "mute")
            put("mute", isMuted)
        }

    private suspend fun sendPlayerCommand(
        name: String,
        command: JsonObjectBuilder.() -> Unit,
    ) {
        if (speaker.value?.commands?.contains(name) == true) {
            channel?.send("server/command", buildJsonObject { putJsonObject("player", command) })
        }
    }

    override suspend fun stopReading() =
        control.withLock {
            stopPump()
            mutableState.update { it.copy(isPlaying = false, isBuffering = false) }
        }

    private suspend fun stopPump() {
        // Cancelled first, so the pump does not take the aborted read for a playback error.
        pump?.cancel()
        input?.abort()
        pump?.join()
        pump = null
    }

    private suspend fun closeStream() {
        val channel = channel ?: return
        if (isStreamOpen) {
            isStreamOpen = false
            channel.send("stream/end", buildJsonObject { put("roles", JsonArray(listOf(JsonPrimitive("player")))) })
            sendGroup(isPlaying = false)
        }
        if (declaresPlayback) {
            declaresPlayback = false
            channel.send("server/activate", sendspinActivation(emptyList()))
        }
    }

    private suspend fun startStream(positionMs: Long) {
        stopPump()
        val channel = checkNotNull(channel)
        val media = media ?: return
        val hello = hello.await()
        val encoder = SendspinEncoder(chooseFormat())
        anchorPositionMs = positionMs
        anchorUs = Long.MAX_VALUE
        if (isStreamOpen) {
            channel.send("stream/clear") { now ->
                buildJsonObject {
                    put("server_transmitted", now)
                    put("roles", JsonArray(listOf(JsonPrimitive("player"))))
                }
            }
        }
        sent = SentAudio(hello.bufferCapacity)
        val next = SendspinHttpInput(mediaUrl).also { input = it }
        pump = launchStep { pumpAudio(channel, media, next, encoder, positionMs) }
    }

    private suspend fun openStream(
        channel: SendspinChannel,
        encoder: SendspinEncoder,
    ) {
        if (isStreamOpen && activeFormat == encoder.format) return
        if (!declaresPlayback) {
            declaresPlayback = true
            channel.send("server/activate", sendspinActivation(listOf("playback")))
        }
        if (!isStreamOpen) sendGroup(isPlaying = true)
        channel.send("stream/start") { now ->
            buildJsonObject {
                put("server_transmitted", now)
                put("player", encoder.format.toJson(encoder.codecHeader))
            }
        }
        isStreamOpen = true
        activeFormat = encoder.format
    }

    private suspend fun pumpAudio(
        channel: SendspinChannel,
        media: CastMedia,
        input: SendspinHttpInput,
        encoder: SendspinEncoder,
        startMs: Long,
    ) = withContext(Dispatchers.IO) {
        val rate = encoder.format.sampleRate
        var source: SendspinPcm? = null
        try {
            source = decoder.open(input, media, startMs, rate)
            val samples = encoder.framesPerChunk * 2
            var frames = 0L
            var baseUs = 0L
            var framesAtBase = 0L
            var next = source.readChunk(samples)
            withContext(NonCancellable) { openStream(channel, encoder) }
            while (next != null) {
                val chunk = encoder.encode(next)
                val size = chunk.size + CHUNK_HEADER_BYTES
                var startsAt = baseUs + (frames - framesAtBase) * 1_000_000 / rate
                while (true) {
                    val now = sendspinNowUs()
                    val wait = maxOf(sent.waitFor(size, outputDelayUs(), now), startsAt - now - MAX_AHEAD_US)
                    if (frames == 0L || wait <= 0) break
                    delay(wait.microseconds.coerceAtLeast(1.milliseconds))
                }
                if (startsAt - outputDelayUs() < sendspinNowUs()) {
                    // The first chunk, or the network fell behind: continue where the track was cut off.
                    startsAt = sendspinNowUs() + (speaker.value?.leadTimeUs ?: 0) + outputDelayUs() + START_MARGIN_US
                    baseUs = startsAt
                    framesAtBase = frames
                    anchorPositionMs = startMs + frames * 1_000 / rate
                    anchorUs = startsAt
                    sendMetadata(startsAt, anchorPositionMs, isPlaying = true)
                }
                sent.add(startsAt + encoder.framesPerChunk * 1_000_000L / rate, size)
                channel.sendBinary { now -> audioMessage(startsAt, now, chunk) }
                frames += encoder.framesPerChunk
                next = source.readChunk(samples)
            }
            val endsAt = baseUs + (frames - framesAtBase) * 1_000_000 / rate
            delay((endsAt - sendspinNowUs()).coerceAtLeast(0).microseconds)
            mutableState.update { it.copy(isPlaying = false, isBuffering = false, positionMs = it.durationMs, hasEnded = true) }
            // The next track normally follows at once and continues this stream.
            delay(IDLE_STREAM_TIMEOUT)
            control.withLock { closeStream() }
        } catch (error: Exception) {
            // Aborting the decoder makes its read fail, which is not an error of the track.
            if (!isActive) return@withContext
            if (error is SendspinException) throw error
            throw SendspinException(CastError.PLAYBACK_FAILED, "Playback failed: ${error::class.simpleName}")
        } finally {
            source?.close()
        }
    }

    private fun audioMessage(
        startsAt: Long,
        now: Long,
        chunk: ByteArray,
    ): ByteArray {
        val message = ByteArray(CHUNK_HEADER_BYTES + chunk.size)
        message[0] = AUDIO_CHUNK
        for (i in 0 until 8) message[1 + i] = (startsAt shr (56 - 8 * i)).toByte()
        val ahead = (startsAt - now).coerceIn(0, 0xFFFFFFFFL)
        for (i in 0 until 4) message[9 + i] = (ahead shr (24 - 8 * i)).toByte()
        chunk.copyInto(message, CHUNK_HEADER_BYTES)
        return message
    }

    private fun outputDelayUs() = speaker.value?.outputDelayUs ?: 0

    private fun currentPosition(): Long {
        val snapshot = state.value
        if (!snapshot.isPlaying) return snapshot.positionMs
        val played = (sendspinNowUs() - anchorUs).takeIf { anchorUs != Long.MAX_VALUE }?.coerceAtLeast(0) ?: 0
        return (anchorPositionMs + played / 1_000).let { if (snapshot.durationMs > 0) it.coerceAtMost(snapshot.durationMs) else it }
    }

    private suspend fun reportPosition() {
        while (true) {
            // Playback is heard only once the speaker's lead time is over.
            delay(if (state.value.isBuffering) BUFFERING_INTERVAL else POSITION_INTERVAL)
            control.withLock {
                if (!state.value.isPlaying) return@withLock
                val position = currentPosition()
                val isBuffering = sendspinNowUs() < anchorUs
                // The track may have ended while the position was read.
                mutableState.update { if (it.isPlaying) it.copy(positionMs = position, isBuffering = isBuffering) else it }
            }
        }
    }

    private suspend fun sendGroup(isPlaying: Boolean) {
        channel?.send(
            "group/update",
            buildJsonObject {
                put("playback_state", if (isPlaying) "playing" else "stopped")
                put("group_id", groupId)
                put("group_name", device.name.truncateUtf8(64))
            },
        )
    }

    /** Describes the track as heard from [atUs] on. A time in the future schedules the update. */
    private suspend fun sendMetadata(
        atUs: Long,
        positionMs: Long,
        isPlaying: Boolean,
    ) {
        if (speaker.value == null || METADATA_ROLE !in hello.await().roles) return
        val metadata =
            buildJsonObject {
                put("timestamp", atUs)
                media?.let { media ->
                    put("title", media.title.truncateUtf8(255))
                    media.artist?.let { put("artist", it.truncateUtf8(255)) }
                    media.album?.let { put("album", it.truncateUtf8(255)) }
                    putJsonObject("progress") {
                        put("track_progress", positionMs)
                        put("track_duration", media.durationMs)
                        put("playback_speed", if (isPlaying) 1_000 else 0)
                    }
                }
            }
        channel?.send("server/state", buildJsonObject { put("metadata", metadata) })
    }

    private suspend fun sendController() {
        val speaker = speaker.value ?: return
        if (CONTROLLER_ROLE !in hello.await().roles) return
        val durationMs = media?.durationMs ?: 0
        val commands =
            listOf("play", "pause", "stop", "seek_relative") + listOf("volume", "mute").filter { it in speaker.commands } +
                if (durationMs > 0) listOf("seek") else emptyList()
        val controller =
            buildJsonObject {
                put("supported_commands", JsonArray(commands.map(::JsonPrimitive)))
                put("volume", if ("volume" in speaker.commands) speaker.volume ?: 100 else 100)
                put("muted", "mute" in speaker.commands && speaker.isMuted)
                put("repeat", "off")
                put("shuffle", false)
                if (durationMs > 0) put("seek_max_ms", durationMs)
            }
        channel?.send("server/state", buildJsonObject { put("controller", controller) })
    }

    override fun releaseMedia() {
        input?.abort()
        decoder.close()
    }

    override suspend fun sayGoodbye(channel: SendspinChannel) {
        if (isStreamOpen) channel.send("stream/end")
    }

    private companion object {
        const val AUDIO_CHUNK: Byte = 4
        const val CHUNK_HEADER_BYTES = 13
        const val MAX_LEAD_MS = 10_000L
        const val MAX_AHEAD_US = 30_000_000L
        const val START_MARGIN_US = 100_000L
        val SETUP_TIMEOUT = 30.seconds
        val AVAILABLE_TIMEOUT = 8.seconds
        val IDLE_STREAM_TIMEOUT = 10.seconds
        val POSITION_INTERVAL = 1.seconds
        val BUFFERING_INTERVAL = 100.milliseconds
    }
}
