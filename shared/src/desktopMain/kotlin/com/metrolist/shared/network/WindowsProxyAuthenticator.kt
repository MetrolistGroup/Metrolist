package com.metrolist.shared.network

import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.sun.jna.platform.win32.Secur32
import com.sun.jna.platform.win32.Sspi
import com.sun.jna.platform.win32.SspiUtil.ManagedSecBufferDesc
import com.sun.jna.platform.win32.Win32Exception
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinNT.HRESULT
import com.sun.jna.ptr.IntByReference
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Answers Negotiate and NTLM proxy challenges as the logged-on Windows user through SSPI, as browsers do.
 * NTLM needs two 407 rounds on one connection, so an unfinished handshake waits under the header it sent.
 * Plain HTTP requests through the proxy are not answered, since the origin could send that 407.
 * Concurrent connections can send identical first tokens; their waiting handshakes are interchangeable, so they queue.
 */
internal object WindowsProxyAuthenticator : Authenticator {
    private const val PROXY_AUTHORIZATION = "Proxy-Authorization"
    private val schemes = listOf("Negotiate", "NTLM")
    private val handshakeTimeoutNanos = TimeUnit.MINUTES.toNanos(1)
    private val pending = ConcurrentHashMap<String, ConcurrentLinkedQueue<Handshake>>()

    override fun authenticate(
        route: Route?,
        response: Response,
    ): Request? {
        dropStaleHandshakes()
        // Only a CONNECT is answered by the proxy itself; any other 407 may come from the origin and must not get the user's token.
        if (!response.request.method.equals("CONNECT", ignoreCase = true)) return null
        val sent = response.request.header(PROXY_AUTHORIZATION)
        val challenges = response.challenges()
        val handshake =
            sent?.let(::takePending)
                ?: run {
                    // The proxy rejected a finished handshake; starting over would loop until OkHttp's attempt limit.
                    if (sent != null && schemes.any { sent.startsWith("$it ", ignoreCase = true) }) return null
                    val scheme =
                        schemes.firstOrNull { scheme -> challenges.any { it.scheme.equals(scheme, ignoreCase = true) } }
                            ?: return null
                    val proxyHost = (route?.proxy?.address() as? InetSocketAddress)?.hostString
                    startHandshake(scheme, proxyHost) ?: return null
                }
        val challengeToken =
            if (handshake.started) {
                challenges
                    .firstOrNull { it.scheme.equals(handshake.scheme, ignoreCase = true) }
                    ?.authParams
                    ?.get(null)
                    ?: run {
                        handshake.close()
                        return null
                    }
            } else {
                null
            }
        val token =
            try {
                handshake.nextToken(challengeToken?.let(Base64.getDecoder()::decode))
            } catch (error: Win32Exception) {
                logFailure(handshake.scheme, error)
                handshake.close()
                return null
            } catch (error: IllegalArgumentException) {
                logFailure(handshake.scheme, error)
                handshake.close()
                return null
            }
        val header = "${handshake.scheme} ${Base64.getEncoder().encodeToString(token)}"
        if (handshake.complete) handshake.close() else putPending(header, handshake)
        return response.request
            .newBuilder()
            .header(PROXY_AUTHORIZATION, header)
            .build()
    }

    private fun startHandshake(
        scheme: String,
        proxyHost: String?,
    ): Handshake? =
        try {
            Handshake(scheme, proxyHost?.let { "HTTP/$it" })
        } catch (error: Win32Exception) {
            logFailure(scheme, error)
            null
        } catch (error: LinkageError) {
            logFailure(scheme, error)
            null
        }

    private fun takePending(header: String): Handshake? {
        var taken: Handshake? = null
        pending.computeIfPresent(header) { _, queue ->
            taken = queue.poll()
            queue.takeUnless { it.isEmpty() }
        }
        return taken
    }

    private fun putPending(
        header: String,
        handshake: Handshake,
    ) {
        pending.compute(header) { _, queue -> (queue ?: ConcurrentLinkedQueue()).apply { add(handshake) } }
    }

    private fun dropStaleHandshakes() {
        val now = System.nanoTime()
        pending.keys.forEach { header ->
            pending.computeIfPresent(header) { _, queue ->
                queue.removeIf { handshake ->
                    (now - handshake.createdAt > handshakeTimeoutNanos).also { stale -> if (stale) handshake.close() }
                }
                queue.takeUnless { it.isEmpty() }
            }
        }
    }

    private fun logFailure(
        scheme: String,
        error: Throwable,
    ) {
        PlaybackEventLog.warn(
            PlaybackEventKind.NETWORK,
            "Windows proxy authentication failed",
            details = mapOf("scheme" to scheme),
            error = error,
        )
    }

    private class Handshake(
        val scheme: String,
        private val targetName: String?,
    ) {
        val createdAt = System.nanoTime()
        var started = false
            private set
        var complete = false
            private set
        private val credentials = Sspi.CredHandle()
        private val context = Sspi.CtxtHandle()
        private val closed = AtomicBoolean(false)

        init {
            // A null principal and auth data select the current logon session's credentials.
            val status =
                Secur32.INSTANCE.AcquireCredentialsHandle(
                    null,
                    scheme,
                    Sspi.SECPKG_CRED_OUTBOUND,
                    null,
                    null,
                    null,
                    null,
                    credentials,
                    Sspi.TimeStamp(),
                )
            if (status != WinError.SEC_E_OK) throw Win32Exception(HRESULT(status))
        }

        fun nextToken(challenge: ByteArray?): ByteArray {
            val input = challenge?.let { ManagedSecBufferDesc(Sspi.SECBUFFER_TOKEN, it) }
            val output = ManagedSecBufferDesc(Sspi.SECBUFFER_TOKEN, Sspi.MAX_TOKEN_SIZE)
            val status =
                Secur32.INSTANCE.InitializeSecurityContext(
                    credentials,
                    if (started) context else null,
                    targetName,
                    Sspi.ISC_REQ_CONNECTION,
                    0,
                    Sspi.SECURITY_NATIVE_DREP,
                    input,
                    0,
                    context,
                    output,
                    IntByReference(),
                    Sspi.TimeStamp(),
                )
            when (status) {
                WinError.SEC_E_OK -> complete = true
                WinError.SEC_I_CONTINUE_NEEDED -> Unit
                else -> throw Win32Exception(HRESULT(status))
            }
            started = true
            return output.getBuffer(0).bytes
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            if (started) Secur32.INSTANCE.DeleteSecurityContext(context)
            Secur32.INSTANCE.FreeCredentialsHandle(credentials)
        }
    }
}
