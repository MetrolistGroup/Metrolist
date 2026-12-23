package com.metrolist.shared.discord

import com.metrolist.shared.deviceconnect.DeviceCrypto
import com.metrolist.shared.discord.DiscordDefaults.DISCORD_APP_ID
import com.metrolist.shared.discord.DiscordDefaults.DISCORD_OAUTH_AUTHORIZE
import com.metrolist.shared.discord.DiscordDefaults.DISCORD_OAUTH_TOKEN
import com.metrolist.shared.discord.DiscordDefaults.DISCORD_REDIRECT_URI
import com.metrolist.shared.discord.DiscordDefaults.DISCORD_SCOPES
import com.metrolist.shared.utils.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.io.encoding.Base64
import kotlin.math.ceil

@Serializable
data class DiscordAuthResult(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSec: Long,
    val scope: String,
)

data class PkcePair(
    val verifier: String,
    val challenge: String,
)

@Serializable
data class DiscordAuthSession(
    val authorizeUrl: String,
    val redirectUri: String,
    val pkceVerifier: String,
    val state: String,
)

sealed class DiscordAuthException(
    message: String,
    val retryable: Boolean = false,
    val retryAfterMs: Long = 0L,
) : Exception(message) {
    class NetworkFailure(
        status: Int? = null,
        retryAfterMs: Long = 0L,
    ) : DiscordAuthException(
            if (status == null) "Token exchange failed" else "Token exchange failed: HTTP $status",
            retryable = status == null || status == 408 || status == 429 || status >= 500,
            retryAfterMs = retryAfterMs,
        )

    class InvalidResponse(
        retryable: Boolean = true,
    ) : DiscordAuthException("Invalid OAuth token response", retryable)

    class InvalidGrant(
        message: String = "Invalid or expired grant",
    ) : DiscordAuthException(message)

    class StateMismatch : DiscordAuthException("OAuth state mismatch")
}

class DiscordAuth(
    private val httpClient: HttpClient,
) {
    private val redirectUri: String = DISCORD_REDIRECT_URI

    fun createSession(): DiscordAuthSession {
        val pkce = generatePkcePair()
        val state = generateState()

        val authorizeUrl =
            URLBuilder(DISCORD_OAUTH_AUTHORIZE)
                .apply {
                    parameters.append("client_id", DISCORD_APP_ID)
                    parameters.append("response_type", "code")
                    parameters.append("redirect_uri", redirectUri)
                    parameters.append("scope", DISCORD_SCOPES)
                    parameters.append("state", state)
                    parameters.append("code_challenge_method", "S256")
                    parameters.append("code_challenge", pkce.challenge)
                }.buildString()

        Logger.i(TAG, "createSession: url length=${authorizeUrl.length}, redirectUri=$redirectUri")

        return DiscordAuthSession(
            authorizeUrl = authorizeUrl,
            redirectUri = redirectUri,
            pkceVerifier = pkce.verifier,
            state = state,
        )
    }

    suspend fun exchangeCode(
        code: String,
        verifier: String,
        state: String,
        expectedState: String,
    ): DiscordAuthResult {
        if (state.isBlank() || state != expectedState) {
            Logger.w(TAG, "exchangeCode: state mismatch")
            throw DiscordAuthException.StateMismatch()
        }

        return performTokenExchange(
            grantType = "authorization_code",
            extraParams =
                mapOf(
                    "code" to code,
                    "redirect_uri" to redirectUri,
                    "code_verifier" to verifier,
                ),
        )
    }

    suspend fun refresh(refreshToken: String): DiscordAuthResult =
        performTokenExchange(
            grantType = "refresh_token",
            extraParams = mapOf("refresh_token" to refreshToken),
        )

    private suspend fun performTokenExchange(
        grantType: String,
        extraParams: Map<String, String>,
    ): DiscordAuthResult {
        try {
            val response: HttpResponse =
                httpClient.submitForm(
                    url = DISCORD_OAUTH_TOKEN,
                    formParameters =
                        parameters {
                            append("client_id", DISCORD_APP_ID)
                            append("grant_type", grantType)
                            extraParams.forEach { (name, value) -> append(name, value) }
                        },
                ) {
                    expectSuccess = false
                    header("User-Agent", DiscordDefaults.userAgent)
                }

            val body = response.bodyAsText()
            if (response.status.value in 200..299) {
                return parseDiscordTokenResponse(body, extraParams["refresh_token"])
            }

            if (response.status == HttpStatusCode.TooManyRequests) {
                throw DiscordAuthException.NetworkFailure(response.status.value, discordRetryAfterMs(response.headers["Retry-After"], body))
            }

            val errorCode =
                runCatching {
                    Json
                        .parseToJsonElement(body)
                        .jsonObject["error"]
                        ?.jsonPrimitive
                        ?.content
                }.getOrNull()
            if (response.status == HttpStatusCode.BadRequest && errorCode == "invalid_grant") {
                Logger.w(TAG, "token exchange: invalid_grant on $grantType")
                throw DiscordAuthException.InvalidGrant()
            }
            throw DiscordAuthException.NetworkFailure(response.status.value)
        } catch (e: DiscordAuthException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // HTTP and JSON exceptions can include the token response in their messages.
            throw DiscordAuthException.NetworkFailure()
        }
    }

    companion object {
        private const val TAG = "DiscordSvc"

        fun generatePkcePair(): PkcePair {
            val bytes = DeviceCrypto.secureRandomBytes(64)
            val verifier = base64UrlEncode(bytes)
            val challenge = base64UrlEncode(DeviceCrypto.sha256(verifier.encodeToByteArray()))
            return PkcePair(verifier, challenge)
        }

        fun generateState(): String = base64UrlEncode(DeviceCrypto.secureRandomBytes(16))

        private fun base64UrlEncode(data: ByteArray): String = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(data)
    }
}

internal fun parseDiscordTokenResponse(
    body: String,
    previousRefreshToken: String? = null,
): DiscordAuthResult {
    val json =
        runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw DiscordAuthException.InvalidResponse()

    fun field(key: String) = (json[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun token(value: String?) =
        value?.takeIf { it.isNotEmpty() && it.all { c -> c in '!'..'~' } }
            ?: throw DiscordAuthException.InvalidResponse()

    val scope = if ("scope" in json) field("scope") else DISCORD_SCOPES
    if (!field("token_type").equals("Bearer", ignoreCase = true) || scope == null) {
        throw DiscordAuthException.InvalidResponse()
    }
    if (!scope.split(' ').containsAll(DISCORD_SCOPES.split(' '))) {
        throw DiscordAuthException.InvalidResponse(retryable = false)
    }
    val expiresIn =
        (json["expires_in"] as? JsonPrimitive)?.longOrNull?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
            ?: throw DiscordAuthException.InvalidResponse()
    return DiscordAuthResult(
        accessToken = token(field("access_token")),
        refreshToken = token(if ("refresh_token" in json) field("refresh_token") else previousRefreshToken),
        expiresInSec = expiresIn,
        scope = scope,
    )
}

internal fun discordRetryAfterMs(
    header: String?,
    body: String,
): Long {
    fun seconds(value: Double?) = value?.takeIf { it.isFinite() && it > 0 }
    val delaySeconds =
        seconds(header?.toDoubleOrNull())
            ?: seconds(
                runCatching {
                    Json
                        .parseToJsonElement(body)
                        .jsonObject["retry_after"]
                        ?.jsonPrimitive
                        ?.doubleOrNull
                }.getOrNull(),
            )
            ?: return 60_000L
    return ceil(delaySeconds * 1_000).toLong().coerceAtMost(Long.MAX_VALUE / 2)
}
