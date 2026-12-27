package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastError
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Ends a session. [error] is null when the user ended it, so there is nothing to report. */
internal class SendspinException(
    val error: CastError?,
    message: String,
) : IllegalStateException(message)

/** Like withTimeout, whose exception would look like the cancellation of the caller. */
internal suspend fun <T : Any> sendspinTimeout(
    timeout: Duration,
    block: suspend () -> T,
): T = withTimeoutOrNull(timeout) { block() } ?: throw SendspinException(CastError.CONNECTION_FAILED, "Sendspin peer did not answer")

internal class SendspinMessage(
    val type: String,
    val payload: JsonObject,
    val receivedAt: Long,
)

internal fun JsonObject.string(key: String): String =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw SendspinProtocolException("Missing string $key")

internal fun JsonObject.long(key: String): Long {
    val value = (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content
    return value?.toLongOrNull()
        ?: value?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.toLong()
        ?: throw SendspinProtocolException("Missing integer $key")
}

internal fun JsonObject.int(key: String): Int =
    long(key).also { if (it !in Int.MIN_VALUE..Int.MAX_VALUE) throw SendspinProtocolException("Out of range $key") }.toInt()

internal fun JsonObject.boolean(key: String): Boolean =
    (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: throw SendspinProtocolException("Missing boolean $key")

internal fun JsonObject.objectOrNull(key: String): JsonObject? =
    get(key)?.let { it as? JsonObject ?: throw SendspinProtocolException("$key is not an object") }

internal fun JsonObject.strings(key: String): List<String> =
    (get(key) as? JsonArray)?.map {
        (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: throw SendspinProtocolException("$key has a non-string")
    } ?: throw SendspinProtocolException("Missing list $key")

internal fun JsonObject.bytes(
    key: String,
    size: Int = SENDSPIN_KEY_SIZE,
): ByteArray = string(key).decodeBase64Url(size) ?: throw SendspinProtocolException("Malformed $key")

/** Cuts [this] to [maxBytes] of UTF-8 without splitting a character. */
internal fun String.truncateUtf8(maxBytes: Int): String {
    // Every character takes at least one byte.
    var length = minOf(length, maxBytes)
    while (substring(0, length).encodeToByteArray().size > maxBytes) length--
    if (length in 1..<this.length && this[length - 1].isHighSurrogate()) length--
    return substring(0, length)
}

private fun encodeMessage(
    type: String,
    payload: JsonObject,
): ByteArray =
    buildJsonObject {
        put("type", type)
        put("payload", payload)
    }.toString().encodeToByteArray()

private fun parseObject(bytes: ByteArray): JsonObject =
    runCatching { Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as JsonObject }.getOrNull()
        ?: throw SendspinProtocolException("Malformed JSON")

private fun parseMessage(
    bytes: ByteArray,
    receivedAt: Long,
): SendspinMessage {
    val message = parseObject(bytes)
    val payload = message.objectOrNull("payload") ?: throw SendspinProtocolException("Message without payload")
    return SendspinMessage(message.string("type"), payload, receivedAt)
}

private suspend fun WebSocketSession.receiveClearText(): ByteArray =
    sendspinTimeout(HANDSHAKE_TIMEOUT) {
        val frame = incoming.receive() as? Frame.Text ?: throw SendspinProtocolException("Expected a cleartext message")
        frame.data.also { if (it.size > MAX_HANDSHAKE_BYTES) throw SendspinProtocolException("Oversized handshake message") }
    }

private suspend fun WebSocketSession.sendClearText(message: ByteArray) = send(Frame.Text(true, message))

private fun handshakePayload(message: ByteArray): JsonObject = buildJsonObject { put("data", message.base64Url()) }

private fun decodeHandshake(payload: JsonObject): ByteArray {
    val data = payload.string("data")
    // Noise messages have no fixed size, so take the size from the text and still require the canonical encoding.
    return data.decodeBase64Url(data.length * 3 / 4) ?: throw SendspinProtocolException("Malformed handshake data")
}

private fun pskPayload(psk: SendspinPsk): ByteArray =
    buildJsonObject {
        put("psk_id", psk.id)
        put("psk_category", psk.category.code)
    }.toString().encodeToByteArray()

/**
 * One encrypted Sendspin connection after its handshake. Exactly one coroutine calls [receive]. Any may send.
 * A rekey holds [sendLock] until both sides use the new keys, so nothing is sent in between.
 */
internal class SendspinChannel private constructor(
    private val socket: WebSocketSession,
    private val suite: SendspinSuite,
    private val identity: SendspinKeyPair,
    val peerKey: ByteArray,
    private val isServer: Boolean,
    keys: SendspinTransportKeys,
    /** The key that authenticated the current session. */
    psk: SendspinPsk,
    private val selectPsk: ((id: String, category: String) -> SendspinPsk?)? = null,
) {
    private class Rekey(
        val handshake: SendspinServerHandshake,
        val psk: SendspinPsk,
        val keys: CompletableDeferred<SendspinTransportKeys> = CompletableDeferred(),
    )

    private val sendLock = Mutex()
    private var sendCipher = if (isServer) keys.fromServer else keys.fromClient
    private var receiveCipher = if (isServer) keys.fromClient else keys.fromServer

    @Volatile
    private var pendingRekey: Rekey? = null
    private var awaitsActivation = false
    private var fragments: MutableList<ByteArray>? = null
    private var fragmentBytes = 0

    var handshakeHash = keys.handshakeHash
        private set
    var psk = psk
        private set

    val peerId: String = peerKey.base64Url()

    fun seal(
        key: ByteArray,
        message: ByteArray,
    ): ByteArray = suite.encrypt(key, 0, ByteArray(0), message)

    fun open(
        key: ByteArray,
        message: ByteArray,
    ): ByteArray = suite.decrypt(key, 0, ByteArray(0), message)

    suspend fun send(
        type: String,
        payload: JsonObject = JsonObject(emptyMap()),
    ) = send(type) { payload }

    /** [payload] receives the transmit time, taken after the message has waited for its turn. */
    suspend fun send(
        type: String,
        payload: (now: Long) -> JsonObject,
    ) = sendLock.withLock { transmit(byteArrayOf(0) + encodeMessage(type, payload(sendspinNowUs()))) }

    suspend fun sendBinary(message: (now: Long) -> ByteArray) = sendLock.withLock { transmit(message(sendspinNowUs())) }

    /**
     * Every message counts for the cipher, so one whose send is cancelled, as a seek does while audio goes out,
     * must still go out before the next one. Guarded by [sendLock].
     */
    private var unsent: Frame? = null

    private suspend fun transmit(plaintext: ByteArray) {
        require(plaintext.size <= MAX_PLAINTEXT) { "Sendspin message too large" }
        flushUnsent()
        unsent = Frame.Binary(true, sendCipher.encrypt(plaintext))
        flushUnsent()
    }

    private suspend fun flushUnsent() {
        socket.send(unsent ?: return)
        unsent = null
    }

    /** Server only. Switches the session to [psk] and sends [activation] first under the new keys. */
    suspend fun rekey(
        psk: SendspinPsk,
        activation: JsonObject,
    ) = sendLock.withLock {
        val rekey = Rekey(SendspinServerHandshake(suite, handshakeHash, identity, peerKey), psk)
        val message = rekey.handshake.writeMessage1(pskPayload(psk))
        pendingRekey = rekey
        transmit(byteArrayOf(0) + encodeMessage(HANDSHAKE, handshakePayload(message)))
        val keys = sendspinTimeout(HANDSHAKE_TIMEOUT) { rekey.keys.await() }
        sendCipher = keys.fromServer
        handshakeHash = keys.handshakeHash
        this.psk = psk
        transmit(byteArrayOf(0) + encodeMessage("server/activate", activation))
    }

    /** The next JSON message, or null when the peer closed the connection. */
    suspend fun receive(): SendspinMessage? {
        while (true) {
            val frame = sendspinTimeout(LIVENESS_TIMEOUT) { socket.incoming.receiveCatching() }.getOrNull() ?: return null
            val receivedAt = sendspinNowUs()
            if (frame !is Frame.Binary) throw SendspinProtocolException("Cleartext after the handshake")
            val body = reassemble(receiveCipher.decrypt(frame.data)) ?: continue
            if (body.isEmpty()) throw SendspinProtocolException("Empty message")
            if (body[0] != 0.toByte()) continue
            val message = parseMessage(body.copyOfRange(1, body.size), receivedAt)
            if (message.type == HANDSHAKE) {
                if (isServer) finishRekey(message) else answerRekey(message)
                continue
            }
            // Pairing messages sent before the peer saw the new handshake belong to the session it replaces.
            if (pendingRekey != null && ("/pair-" in message.type || message.type == "pair/abort")) continue
            if (awaitsActivation) {
                // A handler that answers would wait for the lock that only the activation releases.
                if (message.type != "server/activate") throw SendspinProtocolException("Expected an activation")
                awaitsActivation = false
                sendLock.unlock(this)
            }
            return message
        }
    }

    private fun finishRekey(message: SendspinMessage) {
        val rekey = pendingRekey ?: throw SendspinProtocolException("Unexpected handshake")
        val keys = rekey.handshake.readMessage2(decodeHandshake(message.payload), rekey.psk)
        pendingRekey = null
        receiveCipher = keys.fromClient
        val _ = rekey.keys.complete(keys)
    }

    private suspend fun answerRekey(message: SendspinMessage) {
        if (awaitsActivation) throw SendspinProtocolException("Unexpected handshake")
        val handshake = SendspinClientHandshake(suite, handshakeHash, identity, peerKey)
        val offer = parseObject(handshake.readMessage1(decodeHandshake(message.payload)))
        val next =
            selectPsk?.invoke(offer.string("psk_id"), offer.string("psk_category")) ?: throw SendspinProtocolException("Unknown key")
        val (reply, keys) = handshake.writeMessage2("{}".encodeToByteArray(), next)
        sendLock.lock(this)
        transmit(byteArrayOf(0) + encodeMessage(HANDSHAKE, handshakePayload(reply)))
        sendCipher = keys.fromClient
        receiveCipher = keys.fromServer
        handshakeHash = keys.handshakeHash
        psk = next
        awaitsActivation = true
    }

    private fun reassemble(plaintext: ByteArray): ByteArray? {
        val open = fragments
        if (plaintext.isEmpty() || plaintext[0] != FRAGMENT) {
            if (open != null) throw SendspinProtocolException("Interleaved fragment")
            return plaintext
        }
        val flags = plaintext.getOrNull(1)?.toInt() ?: throw SendspinProtocolException("Short fragment")
        val isFirst = flags and 2 != 0
        if (flags and 3.inv() != 0 || isFirst != (open == null)) throw SendspinProtocolException("Malformed fragment")
        if (isFirst && (plaintext.size < 3 || plaintext[2] == FRAGMENT)) throw SendspinProtocolException("Malformed fragment")
        val parts = open ?: mutableListOf<ByteArray>().also { fragments = it }
        // The original type stays in front of the first fragment's data.
        parts += plaintext.copyOfRange(2, plaintext.size)
        fragmentBytes += plaintext.size
        if (fragmentBytes > MAX_MESSAGE_BYTES) throw SendspinProtocolException("Oversized message")
        if (flags and 1 == 0) return null
        fragments = null
        fragmentBytes = 0
        val whole = ByteArray(parts.sumOf { it.size })
        var offset = 0
        for (part in parts) {
            part.copyInto(whole, offset)
            offset += part.size
        }
        return whole
    }

    companion object {
        private const val HANDSHAKE = "noise/handshake"
        private const val FRAGMENT: Byte = 1
        private const val MAX_PLAINTEXT = 65_519
        private const val MAX_MESSAGE_BYTES = 1 shl 20

        /** Clients poll the clock at least every 10 seconds, so a longer silence means that the peer is gone. */
        private val LIVENESS_TIMEOUT = 30.seconds

        /** Runs the server's side of the handshake. [record] returns the long-term key stored for a client. */
        suspend fun accept(
            socket: WebSocketSession,
            identity: SendspinKeyPair,
            record: (clientId: String) -> SendspinPsk?,
        ): SendspinChannel {
            val init = socket.receiveClearText()

            suspend fun reject(reason: String): Nothing {
                socket.sendClearText(encodeMessage("server/error", buildJsonObject { put("reason", reason) }))
                throw SendspinProtocolException("Rejected client/init: $reason")
            }
            val payload =
                runCatching { parseMessage(init, 0) }.getOrNull()?.takeIf { it.type == "client/init" }?.payload ?: reject("malformed")
            val version = runCatching { payload.long("version") }.getOrNull() ?: reject("malformed")
            if (version != PROTOCOL_VERSION) reject("unsupported_version")
            val suiteName = runCatching { payload.string("suite") }.getOrNull() ?: reject("malformed")
            val suite = SendspinSuite.entries.find { it.wireName == suiteName } ?: reject("unsupported_suite")
            val clientKey = runCatching { payload.bytes("client_id") }.getOrNull() ?: reject("malformed")
            val reply =
                encodeMessage(
                    "server/init",
                    buildJsonObject {
                        put("server_id", identity.publicKey.base64Url())
                        put("version", PROTOCOL_VERSION)
                    },
                )
            val psk = record(clientKey.base64Url()) ?: SendspinPsk.sentinel
            val handshake = SendspinServerHandshake(suite, init + reply, identity, clientKey)
            val first = handshake.writeMessage1(pskPayload(psk))
            socket.sendClearText(reply)
            socket.sendClearText(encodeMessage(HANDSHAKE, handshakePayload(first)))
            val answer = parseMessage(socket.receiveClearText(), 0)
            if (answer.type != HANDSHAKE) throw SendspinProtocolException("Expected a handshake")
            val second = decodeHandshake(answer.payload)
            var matched = psk
            val keys =
                try {
                    handshake.readMessage2(second, psk)
                } catch (error: SendspinProtocolException) {
                    // A client that lost our pairing record answers with the sentinel key instead.
                    if (psk === SendspinPsk.sentinel) throw error
                    matched = SendspinPsk.sentinel
                    handshake.readMessage2(second, matched)
                }
            return SendspinChannel(socket, suite, identity, clientKey, isServer = true, keys, matched)
        }

        /** Runs the client's side of the handshake. [selectPsk] returns the key this device holds for a server's offer. */
        suspend fun connect(
            socket: WebSocketSession,
            identity: SendspinKeyPair,
            selectPsk: (serverId: String, id: String, category: String) -> SendspinPsk?,
        ): SendspinChannel {
            val suite = SendspinSuite.CHACHA_POLY
            val init =
                encodeMessage(
                    "client/init",
                    buildJsonObject {
                        put("client_id", identity.publicKey.base64Url())
                        put("version", PROTOCOL_VERSION)
                        put("suite", suite.wireName)
                    },
                )
            socket.sendClearText(init)
            val reply = socket.receiveClearText()
            val payload = parseMessage(reply, 0).also { if (it.type != "server/init") throw SendspinProtocolException("Refused") }.payload
            if (payload.long("version") != PROTOCOL_VERSION) throw SendspinProtocolException("Unsupported version")
            val serverKey = payload.bytes("server_id")
            val serverId = serverKey.base64Url()
            val handshake = SendspinClientHandshake(suite, init + reply, identity, serverKey)
            val first = parseMessage(socket.receiveClearText(), 0)
            if (first.type != HANDSHAKE) throw SendspinProtocolException("Expected a handshake")
            val offer = parseObject(handshake.readMessage1(decodeHandshake(first.payload)))
            val psk = selectPsk(serverId, offer.string("psk_id"), offer.string("psk_category")) ?: SendspinPsk.sentinel
            val (second, keys) = handshake.writeMessage2("{}".encodeToByteArray(), psk)
            socket.sendClearText(encodeMessage(HANDSHAKE, handshakePayload(second)))
            return SendspinChannel(socket, suite, identity, serverKey, isServer = false, keys, psk) { id, category ->
                selectPsk(serverId, id, category)
            }
        }
    }
}

private const val PROTOCOL_VERSION = 1L
private const val MAX_HANDSHAKE_BYTES = 16_384
private val HANDSHAKE_TIMEOUT = 30.seconds
