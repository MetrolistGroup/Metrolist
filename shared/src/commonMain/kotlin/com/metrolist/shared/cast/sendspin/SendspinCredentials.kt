package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.deviceconnect.DeviceCrypto
import com.metrolist.shared.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** This device's Sendspin keys and pairings. Everything here is secret. */
@Serializable
internal data class SendspinCredentials(
    val serverKey: String = newKey(),
    val clientKey: String = newKey(),
    val pairingPsk: String = newKey(),
    /** Speakers this device plays to, newest first. */
    val speakers: List<SendspinPairingRecord> = emptyList(),
    /** Servers this device streams to, newest first. */
    val servers: List<SendspinPairingRecord> = emptyList(),
)

@Serializable
internal data class SendspinPairingRecord(
    val id: String,
    val psk: String,
)

private const val MAX_RECORDS = 32

private fun newKey() = DeviceCrypto.secureRandomBytes(SENDSPIN_KEY_SIZE).base64Url()

private fun keyOf(value: String): ByteArray = checkNotNull(value.decodeBase64Url(SENDSPIN_KEY_SIZE)) { "Corrupt Sendspin credentials" }

internal class SendspinCredentialStore(
    private val settings: Settings,
) {
    // While the keyring is locked the stored keys look absent. Saving new ones would replace them after the unlock.
    private val canSave = !settings.credentialsPending

    private var credentials: SendspinCredentials =
        settings.sendspinCredentials.takeIf(String::isNotBlank)?.let {
            runCatching { json.decodeFromString<SendspinCredentials>(it) }.getOrNull()
        } ?: SendspinCredentials().also(::save)

    val serverIdentity: SendspinKeyPair
        get() = SendspinKeyPair(keyOf(credentials.serverKey))
    val clientIdentity: SendspinKeyPair
        get() = SendspinKeyPair(keyOf(credentials.clientKey))
    val pairingPsk: SendspinPsk
        get() = SendspinPsk(keyOf(credentials.pairingPsk), SendspinPskCategory.PAIRING)

    fun speakerPsk(id: String): SendspinPsk? = credentials.speakers.find(id)

    fun serverPsk(id: String): SendspinPsk? = credentials.servers.find(id)

    fun pairSpeaker(
        id: String,
        psk: SendspinPsk,
    ) = save(credentials.copy(speakers = credentials.speakers.with(id, psk)))

    fun pairServer(
        id: String,
        psk: SendspinPsk,
    ) = save(credentials.copy(servers = credentials.servers.with(id, psk)))

    fun forgetServer(id: String) = save(credentials.copy(servers = credentials.servers.filter { it.id != id }))

    private fun save(next: SendspinCredentials) {
        credentials = next
        if (canSave) settings.sendspinCredentials = json.encodeToString(next)
    }

    private fun List<SendspinPairingRecord>.find(id: String) =
        find { it.id == id }?.let { SendspinPsk(keyOf(it.psk), SendspinPskCategory.LONG_TERM) }

    private fun List<SendspinPairingRecord>.with(
        id: String,
        psk: SendspinPsk,
    ) = (listOf(SendspinPairingRecord(id, psk.key.base64Url())) + filter { it.id != id }).take(MAX_RECORDS)

    private companion object {
        val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }
    }
}
