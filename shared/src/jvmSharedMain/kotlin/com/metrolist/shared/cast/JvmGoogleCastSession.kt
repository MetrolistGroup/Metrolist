package com.metrolist.shared.cast

import kotlinx.coroutines.CoroutineScope
import java.io.EOFException
import java.io.InputStream
import java.net.InetAddress
import java.nio.ByteBuffer

internal fun GoogleCastSession(
    scope: CoroutineScope,
    address: InetAddress,
    port: Int,
): GoogleCastSession = GoogleCastSession(scope, address.hostAddress, port)

internal fun readGoogleCastFrameSize(input: InputStream): Int? {
    val sizeBytes = input.readUpTo(Int.SIZE_BYTES)
    if (sizeBytes.isEmpty()) return null
    if (sizeBytes.size != Int.SIZE_BYTES) throw EOFException("Receiver closed during message header")
    return ByteBuffer.wrap(sizeBytes).int
}
