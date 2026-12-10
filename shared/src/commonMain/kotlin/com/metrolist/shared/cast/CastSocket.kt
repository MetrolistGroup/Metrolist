package com.metrolist.shared.cast

internal interface CastSocket {
    fun read(count: Int): ByteArray

    fun write(bytes: ByteArray)

    fun close()
}

internal expect fun openCastSocket(
    host: String,
    port: Int,
    tls: Boolean,
    connectTimeoutMs: Int,
    readTimeoutMs: Int,
): CastSocket

internal fun CastSocket.read(): Int = read(1).firstOrNull()?.toInt()?.and(255) ?: -1

internal fun CastSocket.readUpTo(count: Int): ByteArray {
    require(count >= 0)
    val bytes = ByteArray(count)
    var offset = 0
    while (offset < count) {
        val chunk = read(count - offset)
        if (chunk.isEmpty()) break
        require(chunk.size <= count - offset)
        chunk.copyInto(bytes, offset)
        offset += chunk.size
    }
    return if (offset == count) bytes else bytes.copyOf(offset)
}

internal fun readCastFrameSize(
    socket: CastSocket,
    littleEndian: Boolean,
): Int? {
    val header = socket.readUpTo(4)
    if (header.isEmpty()) return null
    check(header.size == 4) { "Receiver closed during packet header" }
    return castFrameSize(header, littleEndian)
}

internal fun castFrameSize(
    bytes: ByteArray,
    littleEndian: Boolean,
): Int {
    require(bytes.size == 4)
    return (0..3).fold(0) { result, index ->
        result or ((bytes[index].toInt() and 255) shl ((if (littleEndian) index else 3 - index) * 8))
    }
}

internal fun castFrameHeader(
    size: Int,
    littleEndian: Boolean,
): ByteArray = ByteArray(4) { index -> (size ushr ((if (littleEndian) index else 3 - index) * 8)).toByte() }

internal class CastByteWriter {
    private val bytes = mutableListOf<Byte>()

    fun write(value: Int) {
        bytes.add(value.toByte())
    }

    fun write(value: ByteArray) {
        value.forEach(bytes::add)
    }

    fun toByteArray(): ByteArray = bytes.toByteArray()
}

internal class CastByteReader(
    private val bytes: ByteArray,
) {
    private var offset = 0

    fun available(): Int = bytes.size - offset

    fun read(): Int = if (offset < bytes.size) bytes[offset++].toInt() and 255 else -1

    fun readUpTo(count: Int): ByteArray {
        require(count in 0..available())
        return bytes.copyOfRange(offset, offset + count).also { offset += count }
    }
}
