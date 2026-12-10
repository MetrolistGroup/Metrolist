package com.metrolist.shared.cast

internal const val CAST_AUTH_NAMESPACE = "urn:x-cast:com.google.cast.tp.deviceauth"
internal const val MAX_CAST_AUTH_SIZE = 128 * 1024
internal const val MAX_CAST_CERT_SIZE = 16 * 1024
internal const val MAX_CAST_CERT_COUNT = 8

internal enum class CastReceiverPolicy { UNRESTRICTED, AUDIO_ONLY }

internal expect fun authenticateCastReceiver(socket: CastSocket): CastReceiverPolicy

internal data class CastAuthResponse(
    val signature: ByteArray,
    val certificates: List<ByteArray>,
    val nonce: ByteArray,
    val hashAlgorithm: Int,
    val crl: ByteArray?,
)

internal fun castAuthChallenge(nonce: ByteArray): ByteArray {
    require(nonce.size == 16)
    // DeviceAuthMessage.challenge contains PKCS#1 v1.5, the nonce and SHA-256.
    return byteArrayOf(10, 22, 8, 1, 18, 16) + nonce + byteArrayOf(24, 1)
}

internal fun decodeCastAuthPayload(bytes: ByteArray): ByteArray {
    val message = CastAuthProto(bytes)
    require(message.integer(1, ULong.MAX_VALUE) == 0uL && message.integer(5, ULong.MAX_VALUE) == 1uL)
    require(message.bytes(2).contentEquals("receiver-0".encodeToByteArray()))
    require(message.bytes(3).contentEquals("sender-0".encodeToByteArray()))
    require(message.bytes(4).contentEquals(CAST_AUTH_NAMESPACE.encodeToByteArray()))
    require(!message.has(6) && !message.has(8) && !message.has(9))
    return message.bytes(7)
}

internal fun decodeCastAuthResponse(
    bytes: ByteArray,
    expectedNonce: ByteArray,
): CastAuthResponse {
    val auth = CastAuthProto(bytes)
    require(!auth.has(1) && !auth.has(3))
    val response = CastAuthProto(auth.bytes(2))
    require(response.integer(4, 1uL) == 1uL)
    val hashAlgorithm = response.integer(6, 0uL)
    require(hashAlgorithm <= 1uL)
    val certificates = listOf(response.bytes(2)) + response.repeatedBytes(3)
    require(certificates.size in 1..MAX_CAST_CERT_COUNT)
    require(certificates.all { it.size in 1..MAX_CAST_CERT_SIZE })
    val signature = response.bytes(1)
    require(signature.size in 256..1024)
    val nonce = response.bytes(5)
    require(expectedNonce.size == 16 && nonce.contentEquals(expectedNonce))
    return CastAuthResponse(signature, certificates, nonce, hashAlgorithm.toInt(), response.optionalBytes(7))
}

// OpenScreen's Cast and revocation protos use only varints and length-delimited fields.
internal class CastAuthProto(
    bytes: ByteArray,
) {
    private data class Field(
        val number: Int,
        val integer: ULong?,
        val bytes: ByteArray?,
    )

    private val fields = mutableListOf<Field>()

    init {
        require(bytes.size <= MAX_CAST_AUTH_SIZE)
        val input = CastByteReader(bytes)
        while (input.available() > 0) {
            require(fields.size < 4096)
            val tag = input.varint()
            require(tag in 8uL..0xffffffffuL)
            val number = (tag shr 3).toInt()
            when ((tag and 7uL).toInt()) {
                0 -> {
                    fields += Field(number, input.varint(), null)
                }

                2 -> {
                    val length = input.varint()
                    require(length <= input.available().toULong())
                    fields += Field(number, null, input.readUpTo(length.toInt()))
                }

                1 -> {
                    require(input.available() >= 8)
                    input.readUpTo(8)
                    fields += Field(number, null, null)
                }

                5 -> {
                    require(input.available() >= 4)
                    input.readUpTo(4)
                    fields += Field(number, null, null)
                }

                else -> {
                    error("Invalid Cast authentication message")
                }
            }
        }
    }

    fun has(number: Int): Boolean = fields.any { it.number == number }

    fun integer(
        number: Int,
        default: ULong = 0uL,
    ): ULong {
        val matches = fields.filter { it.number == number }
        require(matches.size <= 1)
        return matches.singleOrNull()?.let { requireNotNull(it.integer) } ?: default
    }

    fun bytes(number: Int): ByteArray = requireNotNull(optionalBytes(number))

    fun optionalBytes(number: Int): ByteArray? {
        val matches = fields.filter { it.number == number }
        require(matches.size <= 1)
        return matches.singleOrNull()?.let { requireNotNull(it.bytes) }
    }

    fun repeatedBytes(number: Int): List<ByteArray> = fields.filter { it.number == number }.map { requireNotNull(it.bytes) }

    private fun CastByteReader.varint(): ULong {
        var result = 0uL
        for (index in 0..9) {
            val value = read()
            require(value >= 0 && (index < 9 || value <= 1))
            result = result or ((value and 127).toULong() shl (index * 7))
            if (value and 128 == 0) return result
        }
        error("Invalid Cast authentication varint")
    }
}
