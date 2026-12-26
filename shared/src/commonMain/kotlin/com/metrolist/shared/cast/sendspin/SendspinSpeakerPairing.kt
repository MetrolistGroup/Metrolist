package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastError
import com.metrolist.shared.deviceconnect.DeviceCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.seconds

internal fun sendspinActivation(
    activities: List<String>,
    roles: List<String>? = null,
    pairing: JsonObject? = null,
): JsonObject =
    buildJsonObject {
        put("activities", JsonArray(activities.map(::JsonPrimitive)))
        roles?.let { put("active_roles", JsonArray(it.map(::JsonPrimitive))) }
        pairing?.let { put("pairing", it) }
    }

/** Pairs with a speaker as its server. Section 11 of the Sendspin spec. */
internal class SendspinSpeakerPairing(
    private val channel: SendspinChannel,
    private val messages: Channel<SendspinMessage>,
    private val speakerName: String,
    private val methods: JsonObject,
) {
    private var index = 0

    private class Aborted(
        val reason: String,
    ) : Exception()

    private class CodeRejected : Exception()

    /** Returns the long-term key the speaker issued, which the caller stores and then switches to. */
    suspend fun pair(): SendspinPsk =
        try {
            SendspinPairing.run {
                val dynamic = runCatching { methods.objectOrNull("dynamic_pairing_code") }.getOrNull()
                val offersDigits =
                    dynamic != null && "digits" in dynamic.strings("formats") &&
                        dynamic.strings("out_channels").any { it == "display" || it == "speaker" }
                when {
                    offersDigits -> pairWithCode(isDynamic = true)
                    methods["static_pairing_code"] is JsonObject -> pairWithCode(isDynamic = false)
                    else -> pairWithToken()
                }
            }
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                withTimeoutOrNull(1.seconds) { runCatching { abort("user_cancelled") } }
            }
            throw error
        }

    private suspend fun abort(reason: String) = channel.send("pair/abort", buildJsonObject { put("reason", reason) })

    private suspend fun pairWithCode(isDynamic: Boolean): SendspinPsk {
        var wasRejected = false
        while (true) {
            try {
                return attemptCode(isDynamic, wasRejected)
            } catch (_: CodeRejected) {
                wasRejected = true
            } catch (aborted: Aborted) {
                // The speaker limits how long an attempt may take. Everything else means that it refuses.
                if (aborted.reason != "attempt_timeout" && aborted.reason != "pairing_code_mismatch") {
                    throw SendspinException(CastError.CONNECTION_FAILED, "Speaker aborted pairing")
                }
                wasRejected = aborted.reason == "pairing_code_mismatch"
            }
        }
    }

    private suspend fun attemptCode(
        isDynamic: Boolean,
        wasRejected: Boolean,
    ): SendspinPsk {
        var rejected = wasRejected
        val method =
            buildJsonObject {
                put("method", if (isDynamic) "dynamic_pairing_code" else "static_pairing_code")
                if (isDynamic) put("format", "digits")
            }
        SendspinPairing.show(SendspinPrompt.WaitForSpeaker(speakerName))
        index++
        channel.send("server/activate", sendspinActivation(listOf("pairing"), emptyList(), method))
        val commitment = awaitStart().payload.let { if (isDynamic) it.bytes("commit_B") else null }
        val nonce = DeviceCrypto.secureRandomBytes(SENDSPIN_KEY_SIZE)
        var round = 1
        while (true) {
            if (isDynamic) {
                channel.send("server/pair-init", buildJsonObject { if (round == 1) put("nonce_A", nonce.base64Url()) })
            }
            val digits = if (isDynamic) SendspinPairingCode.DYNAMIC_DIGITS else SendspinPairingCode.STATIC_DIGITS
            val code = SendspinPairing.ask(SendspinPrompt.EnterCode(speakerName, digits, isPrinted = !isDynamic, rejected))
            val sid = SendspinPairingCode.sessionId(channel.handshakeHash, index, round)
            val cpace = SendspinCPace(isServer = true, sid, SendspinCPace.generator(code.encodeToByteArray(), sid))
            channel.send("server/pair-auth", buildJsonObject { put("pake_msg_1", cpace.share.base64Url()) })
            cpace.derive(expect("client/pair-auth").payload.bytes("pake_msg_2"))
            channel.send("server/pair-confirm", buildJsonObject { put("server_kc", cpace.ownTag().base64Url()) })
            val answer = next()
            if (isDynamic && answer.type == "client/pair-retry") {
                if (round == MAX_ROUNDS) {
                    abort("pairing_code_mismatch")
                    throw CodeRejected()
                }
                round++
                rejected = true
                continue
            }
            if (answer.type != "client/pair-confirm") throw SendspinProtocolException("Unexpected ${answer.type}")
            if (!cpace.verifyPeer(answer.payload.bytes("client_kc", 64))) {
                abort("pairing_code_mismatch")
                throw CodeRejected()
            }

            fun unwrap(
                label: String,
                sealed: ByteArray,
            ) = channel.open(SendspinPairingCode.wrapKey(label, sid, cpace.sessionKey), sealed)
            if (commitment != null) {
                val clientNonce = unwrap(SendspinPairingCode.NONCE_LABEL, answer.payload.bytes("wrapped_nonce_B", WRAPPED_KEY_SIZE))
                if (!constantTimeEquals(SendspinPairingCode.commitment(clientNonce), commitment) ||
                    SendspinPairingCode.digits(channel.handshakeHash, nonce, clientNonce) != code
                ) {
                    throw SendspinProtocolException("Pairing code is not bound to this connection")
                }
            }
            val sealedKey = expect("client/pair-finalize").payload.bytes("wrapped_psk", WRAPPED_KEY_SIZE)
            return finish(unwrap(SendspinPairingCode.PSK_LABEL, sealedKey))
        }
    }

    private suspend fun pairWithToken(): SendspinPsk {
        // The speaker drops a connection that stays without an activation, or that rekeys before the first one.
        channel.send("server/activate", sendspinActivation(emptyList(), emptyList()))
        var rejected = false
        while (true) {
            val token = SendspinPairingToken.decode(SendspinPairing.ask(SendspinPrompt.EnterToken(speakerName, rejected)))
            if (token == null || !token.first.contentEquals(channel.peerKey)) {
                rejected = true
                continue
            }
            val method = buildJsonObject { put("method", "pairing_psk") }
            // The activation is the first one after a handshake, so its index is 1 again.
            index = 1
            channel.rekey(
                SendspinPsk(token.second, SendspinPskCategory.PAIRING),
                sendspinActivation(listOf("pairing"), emptyList(), method),
            )
            try {
                awaitStart()
                return finish(expect("client/pair-finalize").payload.bytes("long_term_psk"))
            } catch (aborted: Aborted) {
                throw SendspinException(CastError.CONNECTION_FAILED, "Speaker aborted pairing: ${aborted.reason}")
            }
        }
    }

    private suspend fun finish(key: ByteArray): SendspinPsk {
        if (key.contentEquals(SendspinPsk.sentinel.key) || key.contentEquals(channel.psk.key)) {
            throw SendspinProtocolException("Speaker issued a known key")
        }
        channel.send("server/pair-finalize")
        return SendspinPsk(key, SendspinPskCategory.LONG_TERM)
    }

    /** Waits for client/pair-init, which the speaker holds back until somebody confirms the pairing on it. */
    private suspend fun awaitStart(): SendspinMessage {
        while (true) {
            val message = next()
            when (message.type) {
                "client/pair-init" -> return message

                "client/pair-pending" -> SendspinPairing.show(SendspinPrompt.WaitForSpeaker(speakerName, message.pendingText()))

                // The previous attempt may still have messages on the way.
                else -> continue
            }
        }
    }

    private fun SendspinMessage.pendingText(): String? = (payload["message"] as? JsonPrimitive)?.content?.truncateUtf8(200)

    private suspend fun expect(type: String): SendspinMessage =
        sendspinTimeout(ANSWER_TIMEOUT) { next() }.also {
            if (it.type != type) throw SendspinProtocolException("Unexpected ${it.type}")
        }

    private suspend fun next(): SendspinMessage {
        while (true) {
            val message = messages.receive()
            if ("pairing_index" in message.payload) {
                val received = message.payload.int("pairing_index")
                if (received > index) throw SendspinProtocolException("Unknown pairing attempt")
                if (received < index) continue
            }
            if (message.type == "pair/abort") throw Aborted(message.payload.string("reason"))
            return message
        }
    }

    private companion object {
        const val MAX_ROUNDS = 20
        const val WRAPPED_KEY_SIZE = 48
        val ANSWER_TIMEOUT = 30.seconds
    }
}
