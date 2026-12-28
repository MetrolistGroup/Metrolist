package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.deviceconnect.DeviceCrypto
import kotlin.io.encoding.Base64

internal const val SENDSPIN_KEY_SIZE = 32

private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

internal fun ByteArray.base64Url(): String = base64Url.encode(this)

/** Null unless [this] is the canonical encoding of exactly [size] bytes. */
internal fun String.decodeBase64Url(size: Int): ByteArray? =
    runCatching { base64Url.decode(this) }.getOrNull()?.takeIf { it.size == size && it.base64Url() == this }

internal class SendspinProtocolException(
    message: String,
) : IllegalStateException(message)

/** What a pre-shared key proves. The code is part of the wire format. */
internal enum class SendspinPskCategory(
    val code: String,
) {
    LONG_TERM("lt"),
    PAIRING("pr"),
    SENTINEL("sn"),
}

internal class SendspinPsk(
    val key: ByteArray,
    val category: SendspinPskCategory,
) {
    val id: String = DeviceCrypto.sha256("sendspin-psk-id-v1".encodeToByteArray() + key).base64Url()

    companion object {
        /** A published constant. It encrypts the session without authenticating either side. */
        val sentinel =
            SendspinPsk(DeviceCrypto.sha256("sendspin-sentinel-psk-v1".encodeToByteArray()), SendspinPskCategory.SENTINEL)
    }
}

internal class SendspinKeyPair(
    val privateKey: ByteArray,
) {
    val publicKey = Curve25519.publicKey(privateKey)

    companion object {
        fun generate() = SendspinKeyPair(DeviceCrypto.secureRandomBytes(SENDSPIN_KEY_SIZE))
    }
}

internal enum class SendspinSuite(
    val wireName: String,
) {
    CHACHA_POLY("25519_ChaChaPoly_SHA256"),
    AES_GCM("25519_AESGCM_SHA256"),
    ;

    fun encrypt(
        key: ByteArray,
        nonce: Long,
        associatedData: ByteArray,
        plaintext: ByteArray,
    ): ByteArray =
        when (this) {
            CHACHA_POLY -> ChaChaPoly.encrypt(key, nonceBytes(nonce), associatedData, plaintext)
            AES_GCM -> DeviceCrypto.aesGcmEncrypt(key, plaintext, associatedData, nonceBytes(nonce))
        }

    fun decrypt(
        key: ByteArray,
        nonce: Long,
        associatedData: ByteArray,
        message: ByteArray,
    ): ByteArray =
        when (this) {
            CHACHA_POLY -> ChaChaPoly.decrypt(key, nonceBytes(nonce), associatedData, message)
            AES_GCM -> runCatching { DeviceCrypto.aesGcmDecrypt(key, nonceBytes(nonce) + message, associatedData) }.getOrNull()
        } ?: throw SendspinProtocolException("Message failed authentication")

    private fun nonceBytes(nonce: Long) =
        ByteArray(12).also { bytes ->
            for (i in 0 until 8) bytes[4 + i] = (nonce ushr if (this == AES_GCM) 56 - 8 * i else 8 * i).toByte()
        }
}

/** One direction of an established session. */
internal class SendspinCipher(
    private val suite: SendspinSuite,
    private val key: ByteArray,
) {
    private var nonce = 0L

    fun encrypt(plaintext: ByteArray): ByteArray = suite.encrypt(key, nonce, NO_DATA, plaintext).also { nonce++ }

    fun decrypt(message: ByteArray): ByteArray = suite.decrypt(key, nonce, NO_DATA, message).also { nonce++ }
}

internal class SendspinTransportKeys(
    val fromServer: SendspinCipher,
    val fromClient: SendspinCipher,
    val handshakeHash: ByteArray,
)

private val NO_DATA = ByteArray(0)

private class SymmetricState(
    private val suite: SendspinSuite,
    private var chainingKey: ByteArray,
    var hash: ByteArray,
    private var key: ByteArray? = null,
    private var nonce: Long = 0,
) {
    constructor(suite: SendspinSuite, name: ByteArray) : this(suite, name, name)

    fun copy() = SymmetricState(suite, chainingKey, hash, key, nonce)

    fun mixHash(data: ByteArray) {
        hash = DeviceCrypto.sha256(hash + data)
    }

    fun mixKey(input: ByteArray) {
        val (next, derived) = expand(input, 2)
        chainingKey = next
        key = derived
        nonce = 0
    }

    fun mixKeyAndHash(input: ByteArray) {
        val (next, toHash, derived) = expand(input, 3)
        chainingKey = next
        mixHash(toHash)
        key = derived
        nonce = 0
    }

    fun encryptAndHash(plaintext: ByteArray): ByteArray = suite.encrypt(checkNotNull(key), nonce++, hash, plaintext).also(::mixHash)

    fun decryptAndHash(message: ByteArray): ByteArray = suite.decrypt(checkNotNull(key), nonce++, hash, message).also { mixHash(message) }

    fun split(): SendspinTransportKeys {
        val (fromServer, fromClient) = expand(NO_DATA, 2)
        return SendspinTransportKeys(SendspinCipher(suite, fromServer), SendspinCipher(suite, fromClient), hash)
    }

    private fun expand(
        input: ByteArray,
        count: Int,
    ): List<ByteArray> {
        val secret = DeviceCrypto.hmacSha256(chainingKey, input)
        val outputs = mutableListOf<ByteArray>()
        repeat(count) { outputs += DeviceCrypto.hmacSha256(secret, (outputs.lastOrNull() ?: NO_DATA) + (it + 1).toByte()) }
        return outputs
    }
}

/** Noise hashes a protocol name only when it does not fit in a hash. The AES-GCM name is exactly 32 bytes. */
private fun initialHash(name: ByteArray) = if (name.size <= 32) name.copyOf(32) else DeviceCrypto.sha256(name)

/** Noise KKpsk2. The Sendspin server is always the initiator, whichever side opened the connection. */
private fun startHandshake(
    suite: SendspinSuite,
    prologue: ByteArray,
    serverKey: ByteArray,
    clientKey: ByteArray,
) = SymmetricState(suite, initialHash("Noise_KKpsk2_${suite.wireName}".encodeToByteArray())).apply {
    mixHash(prologue)
    mixHash(serverKey)
    mixHash(clientKey)
}

private fun agree(
    own: SendspinKeyPair,
    peer: ByteArray,
): ByteArray = Curve25519.sharedSecret(own.privateKey, peer) ?: throw SendspinProtocolException("Low-order public key")

internal class SendspinServerHandshake(
    suite: SendspinSuite,
    prologue: ByteArray,
    private val identity: SendspinKeyPair,
    private val clientKey: ByteArray,
    private val ephemeral: SendspinKeyPair = SendspinKeyPair.generate(),
) {
    private val state = startHandshake(suite, prologue, identity.publicKey, clientKey)

    fun writeMessage1(payload: ByteArray): ByteArray {
        state.mixHash(ephemeral.publicKey)
        state.mixKey(ephemeral.publicKey)
        state.mixKey(agree(ephemeral, clientKey))
        state.mixKey(agree(identity, clientKey))
        return ephemeral.publicKey + state.encryptAndHash(payload)
    }

    /** Leaves the handshake untouched, so that a message which fails under one key can be tried with another. */
    fun readMessage2(
        message: ByteArray,
        psk: SendspinPsk,
    ): SendspinTransportKeys {
        if (message.size < SENDSPIN_KEY_SIZE) throw SendspinProtocolException("Short handshake message")
        val next = state.copy()
        val clientEphemeral = message.copyOf(SENDSPIN_KEY_SIZE)
        next.mixHash(clientEphemeral)
        next.mixKey(clientEphemeral)
        next.mixKey(agree(ephemeral, clientEphemeral))
        next.mixKey(agree(identity, clientEphemeral))
        next.mixKeyAndHash(psk.key)
        next.decryptAndHash(message.copyOfRange(SENDSPIN_KEY_SIZE, message.size))
        return next.split()
    }
}

internal class SendspinClientHandshake(
    suite: SendspinSuite,
    prologue: ByteArray,
    private val identity: SendspinKeyPair,
    private val serverKey: ByteArray,
    private val ephemeral: SendspinKeyPair = SendspinKeyPair.generate(),
) {
    private val state = startHandshake(suite, prologue, serverKey, identity.publicKey)
    private lateinit var serverEphemeral: ByteArray

    fun readMessage1(message: ByteArray): ByteArray {
        if (message.size < SENDSPIN_KEY_SIZE) throw SendspinProtocolException("Short handshake message")
        serverEphemeral = message.copyOf(SENDSPIN_KEY_SIZE)
        state.mixHash(serverEphemeral)
        state.mixKey(serverEphemeral)
        state.mixKey(agree(identity, serverEphemeral))
        state.mixKey(agree(identity, serverKey))
        return state.decryptAndHash(message.copyOfRange(SENDSPIN_KEY_SIZE, message.size))
    }

    fun writeMessage2(
        payload: ByteArray,
        psk: SendspinPsk,
    ): Pair<ByteArray, SendspinTransportKeys> {
        state.mixHash(ephemeral.publicKey)
        state.mixKey(ephemeral.publicKey)
        state.mixKey(agree(ephemeral, serverEphemeral))
        state.mixKey(agree(ephemeral, serverKey))
        state.mixKeyAndHash(psk.key)
        val message = ephemeral.publicKey + state.encryptAndHash(payload)
        return message to state.split()
    }
}
