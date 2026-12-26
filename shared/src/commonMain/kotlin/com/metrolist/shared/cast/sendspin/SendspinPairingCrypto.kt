package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.deviceconnect.DeviceCrypto

private const val SHA512_BLOCK = 128

private fun hmacSha512(
    key: ByteArray,
    data: ByteArray,
): ByteArray {
    val block = (if (key.size > SHA512_BLOCK) DeviceCrypto.sha512(key) else key).copyOf(SHA512_BLOCK)

    fun pad(value: Int) = ByteArray(SHA512_BLOCK) { (block[it].toInt() xor value).toByte() }
    return DeviceCrypto.sha512(pad(0x5C) + DeviceCrypto.sha512(pad(0x36) + data))
}

private fun prefixed(data: ByteArray): ByteArray {
    val prefix = mutableListOf<Byte>()
    var length = data.size
    do {
        val more = length > 0x7F
        prefix += ((length and 0x7F) or if (more) 0x80 else 0).toByte()
        length = length ushr 7
    } while (more)
    return prefix.toByteArray() + data
}

private fun concatPrefixed(vararg parts: ByteArray): ByteArray = parts.fold(ByteArray(0)) { all, part -> all + prefixed(part) }

/** CPACE-X25519-SHA512 (draft-irtf-cfrg-cpace-21) in initiator-responder mode with mutual confirmation. */
internal class SendspinCPace(
    private val isServer: Boolean,
    private val sid: ByteArray,
    generator: ByteArray,
    private val scalar: ByteArray = DeviceCrypto.secureRandomBytes(SENDSPIN_KEY_SIZE),
    private val serverData: ByteArray = "server".encodeToByteArray(),
    private val clientData: ByteArray = "client".encodeToByteArray(),
) {
    val share = Curve25519.sharedSecret(scalar, generator) ?: throw SendspinProtocolException("Low-order generator")
    lateinit var sessionKey: ByteArray
        private set
    private lateinit var serverShare: ByteArray
    private lateinit var clientShare: ByteArray

    val isDerived: Boolean
        get() = ::sessionKey.isInitialized

    fun derive(peerShare: ByteArray) {
        val secret = Curve25519.sharedSecret(scalar, peerShare) ?: throw SendspinProtocolException("Low-order share")
        serverShare = if (isServer) share else peerShare
        clientShare = if (isServer) peerShare else share
        sessionKey =
            DeviceCrypto.sha512(
                concatPrefixed("CPace255_ISK".encodeToByteArray(), sid, secret) +
                    concatPrefixed(serverShare, serverData) + concatPrefixed(clientShare, clientData),
            )
    }

    fun ownTag(): ByteArray = tag(isServer)

    /** Our own share sent back would make our tag valid as the peer's. */
    fun verifyPeer(peerTag: ByteArray): Boolean = !serverShare.contentEquals(clientShare) && constantTimeEquals(tag(!isServer), peerTag)

    private fun tag(ofServer: Boolean): ByteArray {
        val key = DeviceCrypto.sha512("CPaceMac".encodeToByteArray() + sid + sessionKey)
        return hmacSha512(key, if (ofServer) concatPrefixed(serverShare, serverData) else concatPrefixed(clientShare, clientData))
    }

    companion object {
        fun generator(
            password: ByteArray,
            sid: ByteArray,
            channel: ByteArray = ByteArray(0),
        ): ByteArray {
            val domain = "CPace255".encodeToByteArray()
            val padding = maxOf(0, SHA512_BLOCK - 1 - prefixed(password).size - prefixed(domain).size)
            val hash = DeviceCrypto.sha512(concatPrefixed(domain, password, ByteArray(padding), channel, sid))
            return Curve25519.mapToCurve(hash.copyOf(SENDSPIN_KEY_SIZE))
        }
    }
}

/** The values that bind a pairing code to the Noise handshake it is entered over. */
internal object SendspinPairingCode {
    const val DYNAMIC_DIGITS = 6
    const val STATIC_DIGITS = 8

    fun commitment(clientNonce: ByteArray): ByteArray = DeviceCrypto.sha256("sendspin-pair-commit-v1".encodeToByteArray() + clientNonce)

    fun digits(
        handshakeHash: ByteArray,
        serverNonce: ByteArray,
        clientNonce: ByteArray,
    ): String {
        val label = "sendspin-pairing-code-derive-v1".encodeToByteArray()
        return DeviceCrypto
            .sha256(label + handshakeHash + serverNonce + clientNonce)
            .fold(0L) { value, byte -> (value * 256 + (byte.toLong() and 0xFF)) % 1_000_000 }
            .toString()
            .padStart(DYNAMIC_DIGITS, '0')
    }

    fun sessionId(
        handshakeHash: ByteArray,
        pairingIndex: Int,
        round: Int,
    ): ByteArray {
        fun bigEndian(value: Int) = ByteArray(4) { (value ushr (24 - 8 * it)).toByte() }
        return "sendspin-pair-pake-v1".encodeToByteArray() + handshakeHash + bigEndian(pairingIndex) + bigEndian(round)
    }

    fun wrapKey(
        label: String,
        sid: ByteArray,
        sessionKey: ByteArray,
    ): ByteArray = DeviceCrypto.sha256(label.encodeToByteArray() + sid + sessionKey)

    const val PSK_LABEL = "sendspin-pair-psk-wrap-v1"
    const val NONCE_LABEL = "sendspin-pair-nonce-wrap-v1"
}

/** The text form of a client key and its pairing PSK, which the operator copies from the client to the server. */
internal object SendspinPairingToken {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun encode(
        clientKey: ByteArray,
        pairingPsk: ByteArray,
    ): String {
        val body = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in clientKey + pairingPsk) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                body.append(ALPHABET[(buffer ushr bits) and 31])
            }
            buffer = buffer and ((1 shl bits) - 1)
        }
        if (bits > 0) body.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return "SP:0" + body.toString().replace('2', '9')
    }

    /** The client key and pairing PSK, or null when [text] is not a version 0 token. */
    fun decode(text: String): Pair<ByteArray, ByteArray>? {
        val token = text.trim().uppercase().removePrefix("SP:")
        if (!token.startsWith('0')) return null
        val payload = mutableListOf<Byte>()
        var buffer = 0
        var bits = 0
        for (character in token.drop(1).replace('9', '2')) {
            val value = ALPHABET.indexOf(character)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                bits -= 8
                payload += (buffer ushr bits).toByte()
            }
            buffer = buffer and ((1 shl bits) - 1)
        }
        if (payload.size < 2 * SENDSPIN_KEY_SIZE) return null
        val bytes = payload.toByteArray()
        return bytes.copyOf(SENDSPIN_KEY_SIZE) to bytes.copyOfRange(SENDSPIN_KEY_SIZE, 2 * SENDSPIN_KEY_SIZE)
    }
}
