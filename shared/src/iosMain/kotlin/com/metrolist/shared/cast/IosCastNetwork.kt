@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.metrolist.shared.cast

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create

interface IosCastConnection {
    fun peerCertificate(): NSData?

    fun setDeadline(timeoutMs: Int)

    fun read(count: Int): NSData?

    fun write(data: NSData): Boolean

    fun close()
}

interface IosCastHandle {
    fun close()
}

interface IosCastNetworkProvider {
    fun open(
        host: String,
        port: Int,
        tls: Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): IosCastConnection?

    fun localAddress(host: String): String?

    fun listen(
        port: Int,
        onClient: (IosCastConnection, String) -> Unit,
        onReady: (Int) -> Unit,
        onError: () -> Unit,
    ): IosCastHandle?

    fun discover(
        onFound: (String, String, String, Int, String) -> Unit,
        onLost: (String) -> Unit,
        onError: () -> Unit,
    ): IosCastHandle
}

object IosCastNetwork {
    val ssdpRequests: List<String> get() = ssdpSearchRequests

    internal var provider: IosCastNetworkProvider? = null
        private set

    fun register(provider: IosCastNetworkProvider) {
        this.provider = provider
    }
}

internal fun ByteArray.castData(): NSData = if (isEmpty()) NSData() else usePinned { NSData.create(it.addressOf(0), size.toULong()) }

internal fun NSData.castBytes(): ByteArray = bytes?.readBytes(length.toInt()) ?: ByteArray(0)

internal class IosCastSocket(
    internal val connection: IosCastConnection,
) : CastSocket {
    override fun read(count: Int): ByteArray = checkNotNull(connection.read(count)) { "Cast socket read failed" }.castBytes()

    override fun write(bytes: ByteArray) {
        check(connection.write(bytes.castData())) { "Cast socket write failed" }
    }

    override fun close() = connection.close()
}

internal actual fun openCastSocket(
    host: String,
    port: Int,
    tls: Boolean,
    connectTimeoutMs: Int,
    readTimeoutMs: Int,
): CastSocket {
    require(isIosCastAddress(host) && port in 1..65535)
    return IosCastSocket(
        checkNotNull(IosCastNetwork.provider?.open(host, port, tls, connectTimeoutMs, readTimeoutMs)) {
            "Cast connection failed"
        },
    )
}

internal fun isIosCastAddress(host: String): Boolean {
    val parts = host.split('.')
    val bytes = parts.map { it.toIntOrNull() ?: return false }
    if (parts.zip(bytes).any { (text, number) -> text != number.toString() }) return false
    if (bytes.size != 4 || bytes.any { it !in 0..255 }) return false
    return bytes[0] == 10 || (bytes[0] == 172 && bytes[1] in 16..31) || (bytes[0] == 192 && bytes[1] == 168) ||
        (bytes[0] == 169 && bytes[1] == 254)
}
