/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.deviceconnect.DeviceCrypto
import com.metrolist.shared.settings.Settings
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** A named remote client. Only a hash of its token is kept, so the token cannot be read back from the app. */
@Serializable
data class ApiClient(
    val id: String,
    val name: String,
    val tokenHash: String,
    val createdAt: Long,
    val lastUsedAt: Long? = null,
    /** The client behind the public link: it is only accepted as a secret in the tunnel path, never as a header token. */
    val tunnel: Boolean = false,
)

/** A freshly added client with its token, the only time the token is available. */
class NewApiClient(
    val client: ApiClient,
    val token: String,
)

/**
 * The authorised clients of the remote API. Each client has its own token, so one can be revoked without
 * touching the others. The list lives in a secure setting, and every request is checked against its current
 * content, so revoking a client rejects its next request.
 */
class ApiClientStore(
    private val settings: Settings = Settings.shared,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    fun clients(): List<ApiClient> = read(settings.remoteApiClients)

    /** Returns null when the name is blank or the client limit is reached. */
    fun add(name: String): NewApiClient? = create(name, tunnel = false)

    /** Adds the client for the public link, revoking the one a previous link used. */
    fun replaceTunnelClient(name: String): NewApiClient? = create(name, tunnel = true)

    fun revokeTunnelClients() {
        synchronized(lock) {
            val current = read(settings.remoteApiClients)
            if (current.any { it.tunnel }) write(current.filterNot { it.tunnel })
        }
    }

    private fun create(
        name: String,
        tunnel: Boolean,
    ): NewApiClient? {
        val clean = name.trim().take(MAX_NAME_LENGTH)
        if (clean.isEmpty()) return null
        val token = randomHex(TOKEN_BYTES)
        val client = ApiClient(randomHex(ID_BYTES), clean, hash(token), now(), tunnel = tunnel)
        synchronized(lock) {
            val current = read(settings.remoteApiClients).let { list -> if (tunnel) list.filterNot { it.tunnel } else list }
            if (current.size >= MAX_CLIENTS) return null
            write(current + client)
        }
        return NewApiClient(client, token)
    }

    fun revoke(id: String) {
        synchronized(lock) {
            val current = read(settings.remoteApiClients)
            if (current.any { it.id == id }) write(current.filterNot { it.id == id })
        }
    }

    /** Returns the client the `Authorization` header belongs to, or null when it matches none. */
    fun authenticate(authorization: String?): ApiClient? {
        val token = authorization?.takeIf { it.startsWith(BEARER_PREFIX) }?.substring(BEARER_PREFIX.length)?.takeIf(String::isNotEmpty)
        return if (token == null) null else find(token, tunnel = false)
    }

    /** Returns the public-link client the secret from the tunnel path belongs to, or null when it matches none. */
    fun authenticateTunnel(secret: String): ApiClient? = if (secret.isEmpty()) null else find(secret, tunnel = true)

    // Every client is compared, so the time taken does not show which prefix of a token was right.
    private fun find(
        token: String,
        tunnel: Boolean,
    ): ApiClient? {
        val presented = hash(token)
        var match: ApiClient? = null
        clients().forEach { client -> if (constantTimeEquals(client.tokenHash, presented) && client.tunnel == tunnel) match = client }
        return match?.also(::recordUse)
    }

    // Last use is saved at most once a minute per client, and always against the current list so a revoke is never undone.
    private fun recordUse(client: ApiClient) {
        val time = now()
        if (client.lastUsedAt != null && time - client.lastUsedAt < LAST_USED_INTERVAL_MS) return
        synchronized(lock) {
            val current = read(settings.remoteApiClients)
            if (current.none { it.id == client.id }) return
            write(current.map { if (it.id == client.id) it.copy(lastUsedAt = time) else it })
        }
    }

    private fun read(raw: String): List<ApiClient> =
        if (raw.isBlank()) {
            emptyList()
        } else {
            runCatching { Json.decodeFromString<List<ApiClient>>(raw) }.getOrDefault(emptyList())
        }

    private fun write(clients: List<ApiClient>) {
        settings.remoteApiClients = Json.encodeToString(clients)
    }

    private fun hash(token: String): String = DeviceCrypto.sha256(token.encodeToByteArray()).toHex()

    private fun randomHex(bytes: Int): String = DeviceCrypto.secureRandomBytes(bytes).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { it.toUByte().toString(16).padStart(2, '0') }

    private fun constantTimeEquals(
        a: String,
        b: String,
    ): Boolean {
        if (a.length != b.length) return false
        var difference = 0
        for (index in a.indices) difference = difference or (a[index].code xor b[index].code)
        return difference == 0
    }

    companion object {
        private val lock = SynchronizedObject()

        const val BEARER_PREFIX = "Bearer "
        const val MAX_CLIENTS = 20
        const val MAX_NAME_LENGTH = 40
        private const val TOKEN_BYTES = 32
        private const val ID_BYTES = 8
        private const val LAST_USED_INTERVAL_MS = 60_000L
    }
}
