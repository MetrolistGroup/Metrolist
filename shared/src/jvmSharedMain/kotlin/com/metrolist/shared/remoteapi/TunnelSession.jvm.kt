/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.JSch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.io.encoding.Base64

// localhost.run: `ssh -R 80:localhost:<port> nokey@localhost.run -- --output json` prints one JSON event per line.
private const val PROVIDER_HOST = "localhost.run"
private const val PROVIDER_PORT = 22
private const val PROVIDER_USER = "nokey"
private const val PROVIDER_COMMAND = "--output json"
private const val CONNECT_TIMEOUT_MS = 15_000
private const val KEEP_ALIVE_MS = 30_000
private const val KEEP_ALIVE_MAX_MISSED = 3
private const val ADDRESS_TIMEOUT_MS = 30_000L

// The provider's RSA host key, SHA256:FV8IMJ4IYjYUTnd6on7PqbRjaZf4c1EhhEBgeUdE94I (ssh-keyscan localhost.run).
// It is pinned: any other key ends the connection. rsa-sha2-256 works on Android's JCA, ed25519 does not below API 33.
private const val PROVIDER_RSA_HOST_KEY =
    "AAAAB3NzaC1yc2EAAAADAQABAAABAQC3lJnhW1oCXuAYV9IBdcJA+Vx7AHL5S/ZQvV2fhceOAPgO2kNQZla6xvUwoE4iw8lYu3zoE1KtieCU9yInWOVI6W/w" +
        "FaT/ETH1tn55T2FVsK/zaxPiHZVJGLPPdEEid0vS2p1JDfc9onZ0pNSHLl1QusIOeMUyZ2bUMMLLgw46KOT9S3s/LmxgoJ3PocVUn5rVXz/Dng7Y8jYNe4IF" +
        "rZOAUsi7hNBa+OYja6ceefpDvNDEJ1BdhbYfGolBdNA7f+FNl0kfaWru4Cblr843wBe2ckO/sNqgeAMXO/qH+SSgQxUXF2AgAw+TGp3yCIyYoOPvOgvcPsQz" +
        "iJLmDbUuQpnH"

actual class TunnelSession {
    actual suspend fun run(
        localPort: Int,
        onAddress: (String) -> Unit,
    ) {
        withContext(Dispatchers.IO) {
            val jsch = JSch()
            val pinned = Base64.decode(PROVIDER_RSA_HOST_KEY)
            jsch.hostKeyRepository.add(HostKey(PROVIDER_HOST, pinned), null)
            val session = jsch.getSession(PROVIDER_USER, PROVIDER_HOST, PROVIDER_PORT)
            session.setConfig("StrictHostKeyChecking", "yes")
            session.setConfig("server_host_key", "rsa-sha2-256")
            session.setConfig("PubkeyAcceptedAlgorithms", "rsa-sha2-256")
            session.setConfig("PreferredAuthentications", "none")
            // Key exchange, cipher and MAC use only classic algorithms that Android's JCA provides on every API level.
            session.setConfig("kex", "diffie-hellman-group14-sha256,diffie-hellman-group16-sha512,diffie-hellman-group-exchange-sha256")
            session.setConfig("cipher.s2c", "aes256-ctr,aes128-ctr")
            session.setConfig("cipher.c2s", "aes256-ctr,aes128-ctr")
            session.setConfig("mac.s2c", "hmac-sha2-256-etm@openssh.com,hmac-sha2-256")
            session.setConfig("mac.c2s", "hmac-sha2-256-etm@openssh.com,hmac-sha2-256")
            session.setServerAliveInterval(KEEP_ALIVE_MS)
            session.setServerAliveCountMax(KEEP_ALIVE_MAX_MISSED)
            try {
                session.connect(CONNECT_TIMEOUT_MS)
                // Strict checking already refuses other keys; this keeps the pin explicit.
                if (!pinned.contentEquals(Base64.decode(session.hostKey.key))) {
                    throw IOException("The tunnel provider presented an unexpected host key.")
                }
                session.setPortForwardingR("localhost", 80, "127.0.0.1", localPort)
                val channel = session.openChannel("exec") as ChannelExec
                channel.setCommand(PROVIDER_COMMAND)
                val output = channel.inputStream.bufferedReader()
                // No timeout here: the provider never answers the exec request, and a timeout makes JSch wait for that answer.
                channel.connect()
                coroutineScope {
                    val firstLine = CompletableDeferred<Unit>()
                    val reader =
                        launch(Dispatchers.IO) {
                            try {
                                while (true) {
                                    val line = output.readLine() ?: break
                                    TunnelProviderOutput.parseAddress(line)?.let { address ->
                                        firstLine.complete(Unit)
                                        onAddress(address)
                                    }
                                }
                            } finally {
                                firstLine.complete(Unit)
                            }
                        }
                    try {
                        // The provider can accept the session and never assign an address, for example while it throttles
                        // this network, so give up and let the caller retry instead of showing "Connecting" forever.
                        withTimeoutOrNull(ADDRESS_TIMEOUT_MS) { firstLine.await() }
                            ?: throw IOException("The tunnel provider did not assign an address.")
                        reader.join()
                    } finally {
                        // Closing the session unblocks a read that is waiting for the provider.
                        session.disconnect()
                    }
                }
            } finally {
                session.disconnect()
            }
        }
    }
}
