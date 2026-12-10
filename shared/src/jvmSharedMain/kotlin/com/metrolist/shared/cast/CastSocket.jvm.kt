package com.metrolist.shared.cast

import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

// Keep the existing JVM receiver trust policy; iOS requires DeviceAuth before application messages.
internal actual fun authenticateCastReceiver(socket: CastSocket): CastReceiverPolicy = CastReceiverPolicy.UNRESTRICTED

internal actual fun openCastSocket(
    host: String,
    port: Int,
    tls: Boolean,
    connectTimeoutMs: Int,
    readTimeoutMs: Int,
): CastSocket {
    val socket =
        if (tls) {
            // Cast receivers use self-signed certificates on the LAN address selected through discovery.
            val trust =
                object : X509TrustManager {
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

                    override fun checkClientTrusted(
                        chain: Array<out X509Certificate>?,
                        authType: String?,
                    ) = Unit

                    override fun checkServerTrusted(
                        chain: Array<out X509Certificate>?,
                        authType: String?,
                    ) = Unit
                }
            SSLContext
                .getInstance("TLS")
                .apply { init(null, arrayOf(trust), SecureRandom()) }
                .socketFactory
                .createSocket()
        } else {
            Socket()
        }
    try {
        socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        socket.soTimeout = readTimeoutMs
        if (socket is SSLSocket) socket.startHandshake()
        return object : CastSocket {
            private val input = socket.getInputStream().buffered()
            private val output = socket.getOutputStream().buffered()

            override fun read(count: Int): ByteArray {
                val buffer = ByteArray(minOf(count, 8 * 1024))
                val read = input.read(buffer)
                return if (read < 0) ByteArray(0) else buffer.copyOf(read)
            }

            override fun write(bytes: ByteArray) {
                output.write(bytes)
                output.flush()
            }

            override fun close() = socket.close()
        }
    } catch (error: Throwable) {
        socket.close()
        throw error
    }
}
