/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.teal

import com.metrolist.shared.BuildConfig
import com.metrolist.shared.api.ScrobbleApiException
import com.metrolist.shared.api.ScrobbleFailureDisposition
import com.metrolist.shared.api.parseRetryAfter
import com.metrolist.shared.api.scrobbleStatusDisposition
import com.metrolist.shared.network.readTextLimited
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpStatement
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

data class TealSession(
    val did: String,
    val handle: String,
    val pdsUrl: String,
)

/** Writes teal.fm plays and now-playing status to the user's ATProto repository with an app password. */
object TealFm {
    private const val PLAY_COLLECTION = "fm.teal.feed.play"
    private const val STATUS_COLLECTION = "fm.teal.actor.status"
    private const val MUSIC_SERVICE_URI = "https://music.youtube.com"
    private const val HANDLE_RESOLVER = "https://public.api.bsky.app/xrpc/com.atproto.identity.resolveHandle"
    private const val PLC_DIRECTORY = "https://plc.directory"
    private const val MAX_STRING_BYTES = 256
    private const val MAX_RESPONSE_BYTES = 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }
    private val tokenMutex = Mutex()
    private var cachedToken: Pair<String, String>? = null
    private val statusMutex = Mutex()
    private var statusGeneration = 0L

    /** Resolves [identifier] (a handle or DID) to its PDS and checks the app password there. */
    suspend fun login(
        httpClient: HttpClient,
        identifier: String,
        appPassword: String,
    ): Result<TealSession> =
        catchingApi {
            val input = identifier.trim().removePrefix("@")
            check(input.isNotBlank() && appPassword.isNotBlank()) { "teal.fm credentials are empty" }
            val did = if (input.startsWith("did:")) input else resolveHandle(httpClient, input)
            val pdsUrl = resolvePds(httpClient, did)
            val session = createSession(httpClient, pdsUrl, did, appPassword)
            val sessionDid = session.string("did") ?: did
            check(sessionDid == did) { "teal.fm session belongs to another account" }
            tokenMutex.withLock { cachedToken = sessionKey(did, appPassword) to session.accessJwt() }
            TealSession(did, session.string("handle") ?: input, pdsUrl)
        }

    suspend fun scrobble(
        httpClient: HttpClient,
        session: TealSession,
        appPassword: String,
        artist: String,
        track: String,
        timestamp: Long,
        album: String?,
        duration: Long?,
    ): Result<Unit> =
        catchingApi {
            val playedAt = Instant.fromEpochSeconds(timestamp)
            writeRecord(
                httpClient,
                session,
                appPassword,
                "com.atproto.repo.putRecord",
                buildJsonObject {
                    put("repo", session.did)
                    put("collection", PLAY_COLLECTION)
                    // A key derived from the start time makes a retried submission rewrite the same play instead of adding another.
                    put("rkey", tid(playedAt))
                    put("record", playRecord(PLAY_COLLECTION, artist, track, playedAt, album, duration))
                },
            )
        }

    suspend fun updateNowPlaying(
        httpClient: HttpClient,
        session: TealSession,
        appPassword: String,
        artist: String,
        track: String,
        album: String?,
        duration: Long?,
        remainingSeconds: Long?,
        isCurrent: () -> Boolean,
    ): Result<Unit> =
        catchingApi {
            // Status writes replace one record, so run them in call order and drop any a newer call or song change superseded.
            // Fix the deadline before waiting so time spent queued counts against it.
            val expiry = Clock.System.now() + (remainingSeconds?.takeIf { it > 0L }?.seconds ?: 10.minutes)
            val generation = statusMutex.withLock { ++statusGeneration }
            statusMutex.withLock {
                if (generation != statusGeneration || !isCurrent()) return@withLock
                writeStatus(httpClient, session, appPassword, artist, track, album, duration, expiry)
            }
        }

    private suspend fun writeStatus(
        httpClient: HttpClient,
        session: TealSession,
        appPassword: String,
        artist: String,
        track: String,
        album: String?,
        duration: Long?,
        expiry: Instant,
    ) {
        val now = Clock.System.now()
        writeRecord(
            httpClient,
            session,
            appPassword,
            "com.atproto.repo.putRecord",
            buildJsonObject {
                put("repo", session.did)
                put("collection", STATUS_COLLECTION)
                put("rkey", "self")
                put(
                    "record",
                    buildJsonObject {
                        put("\$type", STATUS_COLLECTION)
                        put("time", now.toString())
                        put("expiry", expiry.toString())
                        put("item", playRecord(null, artist, track, now, album, duration))
                    },
                )
            },
        )
    }

    private fun playRecord(
        type: String?,
        artist: String,
        track: String,
        playedAt: Instant,
        album: String?,
        duration: Long?,
    ): JsonObject {
        val trackName = track.limitUtf8()
        if (trackName.isBlank()) throw ScrobbleApiException("teal.fm requires a track name", ScrobbleFailureDisposition.PERMANENT)
        return buildJsonObject {
            type?.let { put("\$type", it) }
            put("trackName", trackName)
            put(
                "artists",
                buildJsonArray {
                    artist.limitUtf8().takeIf { it.isNotBlank() }?.let { add(buildJsonObject { put("artistName", it) }) }
                },
            )
            duration?.takeIf { it > 0L }?.let { put("duration", it) }
            album?.limitUtf8()?.takeIf { it.isNotBlank() }?.let { put("releaseName", it) }
            put("playedTime", playedAt.toString())
            put("submissionClientAgent", "com.metrolist.music/${BuildConfig.APP_VERSION}")
            put("musicServiceUri", MUSIC_SERVICE_URI)
        }
    }

    private suspend fun writeRecord(
        httpClient: HttpClient,
        session: TealSession,
        appPassword: String,
        method: String,
        body: JsonObject,
    ) {
        val key = sessionKey(session.did, appPassword)
        val cached = tokenMutex.withLock { cachedToken?.takeIf { it.first == key }?.second }
        if (cached != null) {
            val response = postRecord(httpClient, "${session.pdsUrl}/xrpc/$method", body, cached)
            if (!response.isExpiredToken()) {
                response.requireSuccess()
                return
            }
        }
        // Send the password only to the PDS the DID names now; if the account moved, the saved endpoint is stale.
        if (resolvePds(httpClient, session.did) != session.pdsUrl) {
            throw ScrobbleApiException("teal.fm account moved to another server", ScrobbleFailureDisposition.AUTHENTICATION)
        }
        val token = createSession(httpClient, session.pdsUrl, session.did, appPassword).accessJwt()
        tokenMutex.withLock { cachedToken = key to token }
        postRecord(httpClient, "${session.pdsUrl}/xrpc/$method", body, token).requireSuccess()
    }

    private suspend fun resolveHandle(
        httpClient: HttpClient,
        handle: String,
    ): String {
        val body = httpClient.prepareGet(HANDLE_RESOLVER) { parameter("handle", handle) }.readXrpc().requireSuccess()
        return body.string("did")?.takeIf { it.startsWith("did:") }
            ?: throw ScrobbleApiException("teal.fm handle did not resolve", ScrobbleFailureDisposition.PERMANENT)
    }

    private suspend fun resolvePds(
        httpClient: HttpClient,
        did: String,
    ): String {
        val documentUrl =
            when {
                did.startsWith("did:plc:") -> "$PLC_DIRECTORY/$did"
                did.startsWith("did:web:") -> "https://${did.removePrefix("did:web:")}/.well-known/did.json"
                else -> throw ScrobbleApiException("Unsupported DID method", ScrobbleFailureDisposition.PERMANENT)
            }
        val document = httpClient.prepareGet(documentUrl).readXrpc().requireSuccess()
        val endpoint =
            document["service"]
                ?.jsonArray
                ?.map { it.jsonObject }
                ?.firstOrNull { it.string("id")?.endsWith("#atproto_pds") == true }
                ?.string("serviceEndpoint")
                ?.trimEnd('/')
        val url = endpoint?.let { runCatching { Url(it) }.getOrNull() }
        if (endpoint == null || url == null || url.protocol != URLProtocol.HTTPS || url.host.isBlank()) {
            throw ScrobbleApiException("Account has no personal data server", ScrobbleFailureDisposition.PERMANENT)
        }
        return endpoint
    }

    private suspend fun createSession(
        httpClient: HttpClient,
        pdsUrl: String,
        did: String,
        appPassword: String,
    ): JsonObject =
        httpClient
            .preparePost("$pdsUrl/xrpc/com.atproto.server.createSession") {
                header(HttpHeaders.ContentType, ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("identifier", did)
                        put("password", appPassword)
                    }.toString(),
                )
            }.readXrpc()
            .requireSuccess()

    private suspend fun postRecord(
        httpClient: HttpClient,
        url: String,
        body: JsonObject,
        token: String,
    ): XrpcResponse =
        httpClient
            .preparePost(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                header(HttpHeaders.ContentType, ContentType.Application.Json)
                setBody(body.toString())
            }.readXrpc()

    // The resolver and PDS are chosen by the account, so cap what they can make the app buffer.
    private suspend fun HttpStatement.readXrpc(): XrpcResponse =
        readTextLimited(MAX_RESPONSE_BYTES).let { XrpcResponse(it.status.value, it.body, it.headers) }

    private class XrpcResponse(
        val status: Int,
        text: String?,
        val headers: Headers,
    ) {
        val body: JsonObject? = text?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }

        fun isExpiredToken(): Boolean = status == 401 || (status == 400 && body?.string("error") == "ExpiredToken")

        fun requireSuccess(): JsonObject {
            if (status in 200..299 && body != null) return body
            val retryAfter =
                parseRetryAfter(headers[HttpHeaders.RetryAfter])
                    ?: headers["ratelimit-reset"]?.toLongOrNull()?.let {
                        (it * 1000L - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(0L)
                    }
            throw ScrobbleApiException(
                body?.string("message") ?: body?.string("error") ?: "teal.fm request failed (HTTP $status)",
                disposition = scrobbleStatusDisposition(status),
                statusCode = status,
                retryAfterMs = retryAfter,
            )
        }
    }

    private fun JsonObject.accessJwt(): String =
        string("accessJwt") ?: throw ScrobbleApiException("teal.fm session is missing a token", ScrobbleFailureDisposition.RETRY)

    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun sessionKey(
        did: String,
        appPassword: String,
    ) = "$did\n$appPassword"

    private fun String.limitUtf8(): String {
        val text = trim()
        if (text.encodeToByteArray().size <= MAX_STRING_BYTES) return text
        var end = text.length
        while (end > 0 && text.substring(0, end).encodeToByteArray().size > MAX_STRING_BYTES) end--
        if (end > 0 && text[end - 1].isHighSurrogate()) end--
        return text.substring(0, end)
    }

    /** ATProto timestamp identifier: microseconds since the epoch and a zero clock id, base32-sortable. */
    internal fun tid(instant: Instant): String {
        val micros = instant.epochSeconds * 1_000_000L + instant.nanosecondsOfSecond / 1_000
        val value = micros shl 10
        return CharArray(13) { index -> TID_ALPHABET[((value ushr (5 * (12 - index))) and 31L).toInt()] }.concatToString()
    }

    private const val TID_ALPHABET = "234567abcdefghijklmnopqrstuvwxyz"

    private suspend inline fun <T> catchingApi(crossinline block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(error)
        }
}
