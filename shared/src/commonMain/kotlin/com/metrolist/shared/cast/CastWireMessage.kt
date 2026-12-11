package com.metrolist.shared.cast

internal data class CastWireMessage(
    val sourceId: String,
    val destinationId: String,
    val namespace: String,
    val payload: String,
    val binaryPayload: ByteArray? = null,
)

internal fun encodeCastWireMessage(message: CastWireMessage): ByteArray {
    val output = CastByteWriter()
    writeVarintField(output, 1, 0)
    writeStringField(output, 2, message.sourceId)
    writeStringField(output, 3, message.destinationId)
    writeStringField(output, 4, message.namespace)
    require(message.binaryPayload == null || message.payload.isEmpty())
    writeVarintField(output, 5, if (message.binaryPayload == null) 0 else 1)
    if (message.binaryPayload == null) {
        writeStringField(output, 6, message.payload)
    } else {
        writeBytesField(output, 7, message.binaryPayload)
    }
    return output.toByteArray()
}

internal fun decodeCastWireMessage(bytes: ByteArray): CastWireMessage {
    val input = CastByteReader(bytes)
    var sourceId = ""
    var destinationId = ""
    var namespace = ""
    var payloadType: ULong? = null
    var payload: String? = null
    var binaryPayload: ByteArray? = null
    while (input.available() > 0) {
        val encodedTag = readVarint(input)
        require(encodedTag in 8uL..0xffffffffuL)
        val tag = encodedTag.toInt()
        val field = tag ushr 3
        val wireType = tag and 7
        when {
            wireType == 0 -> {
                val value = readVarint(input)
                if (field == 5) payloadType = value
            }

            wireType == 2 -> {
                val length = readVarint(input)
                require(length <= MAX_CAST_MESSAGE_SIZE.toULong() && length <= input.available().toULong())
                val bytes = input.readUpTo(length.toInt())
                val value = if (field == 7) "" else bytes.decodeToString()
                when (field) {
                    2 -> sourceId = value
                    3 -> destinationId = value
                    4 -> namespace = value
                    6 -> payload = value
                    7 -> binaryPayload = bytes
                }
            }

            else -> {
                error("Unsupported Cast wire type")
            }
        }
    }
    require(payload == null || binaryPayload == null)
    when (payloadType) {
        0uL -> require(binaryPayload == null)
        1uL -> require(payload == null)
        else -> require(payload == null && binaryPayload == null)
    }
    return CastWireMessage(sourceId, destinationId, namespace, payload.orEmpty(), binaryPayload)
}

private fun writeVarintField(
    output: CastByteWriter,
    field: Int,
    value: Long,
) {
    writeVarint(output, (field shl 3).toLong())
    writeVarint(output, value)
}

private fun writeStringField(
    output: CastByteWriter,
    field: Int,
    value: String,
) {
    val bytes = value.encodeToByteArray()
    writeBytesField(output, field, bytes)
}

private fun writeBytesField(
    output: CastByteWriter,
    field: Int,
    bytes: ByteArray,
) {
    writeVarint(output, ((field shl 3) or 2).toLong())
    writeVarint(output, bytes.size.toLong())
    output.write(bytes)
}

private fun writeVarint(
    output: CastByteWriter,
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

private fun readVarint(input: CastByteReader): ULong {
    var result = 0uL
    for (index in 0..9) {
        val value = input.read()
        require(value >= 0 && (index < 9 || value <= 1))
        result = result or ((value and 0x7f).toULong() shl (index * 7))
        if (value and 0x80 == 0) return result
    }
    error("Invalid varint")
}

internal const val MAX_CAST_MESSAGE_SIZE = 512 * 1024
