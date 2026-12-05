package com.metrolist.drivebroker

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.http.formUrlEncode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.IOException
import java.net.URI
import java.security.GeneralSecurityException

@Serializable
data class GoogleTokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("id_token") val idToken: String? = null,
    @SerialName("scope") val scope: String? = null,
    @SerialName("error") val error: String? = null,
)

sealed interface GoogleAccessTokenResult {
    data class Success(
        val accessToken: String,
        val expiresIn: Long,
    ) : GoogleAccessTokenResult

    data object ReauthorizationRequired : GoogleAccessTokenResult

    data object Unavailable : GoogleAccessTokenResult
}

sealed interface GoogleExchangeResult {
    data class Success(
        val account: DriveAccount,
    ) : GoogleExchangeResult

    data object Rejected : GoogleExchangeResult

    data object Unavailable : GoogleExchangeResult
}

sealed interface GoogleIdentityVerification {
    data class Verified(
        val subject: String,
        val email: String?,
    ) : GoogleIdentityVerification

    data object Rejected : GoogleIdentityVerification

    data object Unavailable : GoogleIdentityVerification
}

fun interface GoogleIdentityVerifier {
    suspend fun verify(
        idToken: String,
        expectedAudience: String,
    ): GoogleIdentityVerification
}

class GoogleRevocationAmbiguousException(
    message: String = "Google revocation outcome is unknown",
    cause: Throwable? = null,
) : Exception(message, cause)

class GoogleOAuth(
    private val client: HttpClient,
    private val configuration: BrokerConfiguration,
    private val identityVerifier: GoogleIdentityVerifier = CachedGoogleIdentityVerifier(configuration),
) {
    suspend fun exchange(
        platform: ClientPlatform,
        code: String,
        redirectUri: String?,
        codeVerifier: String?,
    ): GoogleExchangeResult {
        if (code.length !in 1..4096) return GoogleExchangeResult.Rejected
        if (platform == ClientPlatform.DESKTOP &&
            (!isLoopbackRedirect(redirectUri) || !validVerifier(codeVerifier))
        ) {
            return GoogleExchangeResult.Rejected
        }
        val clientId =
            when (platform) {
                ClientPlatform.ANDROID -> configuration.webClientId
                ClientPlatform.DESKTOP -> configuration.desktopClientId
            }
        val response =
            client
                .submitForm(
                    "https://oauth2.googleapis.com/token",
                    Parameters.build {
                        append("code", code)
                        append("client_id", clientId)
                        if (platform == ClientPlatform.ANDROID) append("client_secret", configuration.webClientSecret)
                        append("grant_type", "authorization_code")
                        if (platform == ClientPlatform.ANDROID) {
                            append("redirect_uri", redirectUri.orEmpty())
                        } else if (redirectUri != null) {
                            append("redirect_uri", redirectUri)
                        }
                        if (codeVerifier != null) append("code_verifier", codeVerifier)
                    },
                )
        val tokenResponse =
            try {
                response.body<GoogleTokenResponse>()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return GoogleExchangeResult.Unavailable
            }
        if (!response.status.isSuccess()) {
            return if (response.status == HttpStatusCode.BadRequest && tokenResponse.error == INVALID_GRANT) {
                GoogleExchangeResult.Rejected
            } else {
                GoogleExchangeResult.Unavailable
            }
        }
        if (DRIVE_FILE_SCOPE !in tokenResponse.scope.orEmpty().split(' ')) return GoogleExchangeResult.Rejected
        val refreshToken = tokenResponse.refreshToken ?: return GoogleExchangeResult.Rejected
        val idToken = tokenResponse.idToken ?: return GoogleExchangeResult.Rejected
        val expectedAudience =
            when (platform) {
                ClientPlatform.ANDROID -> configuration.webClientId
                ClientPlatform.DESKTOP -> configuration.desktopClientId
            }
        when (val identity = identityVerifier.verify(idToken, expectedAudience)) {
            is GoogleIdentityVerification.Verified -> {
                return GoogleExchangeResult.Success(DriveAccount(identity.subject, clientId, identity.email, refreshToken))
            }

            GoogleIdentityVerification.Rejected -> {
                return GoogleExchangeResult.Rejected
            }

            GoogleIdentityVerification.Unavailable -> {
                return GoogleExchangeResult.Unavailable
            }
        }
    }

    suspend fun accessToken(account: DriveAccount): GoogleAccessTokenResult {
        val (clientId, clientSecret) =
            when (account.clientId) {
                configuration.desktopClientId -> configuration.desktopClientId to null
                else -> configuration.webClientId to configuration.webClientSecret
            }
        val response =
            client.submitForm(
                "https://oauth2.googleapis.com/token",
                Parameters.build {
                    append("refresh_token", account.refreshToken)
                    append("client_id", clientId)
                    clientSecret?.let { append("client_secret", it) }
                    append("grant_type", "refresh_token")
                },
            )
        val tokenResponse = runCatching { response.body<GoogleTokenResponse>() }.getOrDefault(GoogleTokenResponse())
        if (response.status.isSuccess()) {
            val accessToken = tokenResponse.accessToken ?: return GoogleAccessTokenResult.Unavailable
            val expiresIn = tokenResponse.expiresIn?.takeIf { it > 0 } ?: return GoogleAccessTokenResult.Unavailable
            return GoogleAccessTokenResult.Success(accessToken, expiresIn)
        }
        if (tokenResponse.error == INVALID_GRANT) return GoogleAccessTokenResult.ReauthorizationRequired
        return GoogleAccessTokenResult.Unavailable
    }

    suspend fun revoke(refreshToken: String) {
        val response =
            try {
                client.post("https://oauth2.googleapis.com/revoke") {
                    contentType(ContentType.Application.FormUrlEncoded)
                    setBody(Parameters.build { append("token", refreshToken) }.formUrlEncode())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // The POST may have reached Google before the connection failed. Keep the revocation
                // marker so an older grant cannot be committed while a retry reconciles the outcome.
                throw GoogleRevocationAmbiguousException(cause = error)
            }
        if (response.status.isSuccess()) return
        if (response.status.value in 500..599) {
            // A server error cannot prove Google rejected the revocation; keep the marker for reconciliation.
            throw GoogleRevocationAmbiguousException(message = "Google revocation failed with HTTP ${response.status.value}")
        }
        val error =
            try {
                response.body<GoogleTokenResponse>().error
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        // A retry after a successful remote revocation and a failed local commit must still complete.
        if (response.status == HttpStatusCode.BadRequest &&
            (error == INVALID_GRANT || error == "invalid_token")
        ) {
            return
        }
        error("Google revocation failed with HTTP ${response.status.value}")
    }

    private companion object {
        const val INVALID_GRANT = "invalid_grant"
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    }

    private fun validVerifier(value: String?): Boolean =
        value != null && value.length in 43..128 &&
            value.all {
                it.isLetterOrDigit() || it in "-._~"
            }

    private fun isLoopbackRedirect(value: String?): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme == "http" && uri.host in setOf("127.0.0.1", "[::1]", "::1") &&
            uri.port in 1024..65535 && uri.rawUserInfo == null && uri.rawFragment == null
    }
}

private class CachedGoogleIdentityVerifier(
    configuration: BrokerConfiguration,
) : GoogleIdentityVerifier {
    private val verifier =
        GoogleIdTokenVerifier
            .Builder(NetHttpTransport(), GsonFactory.getDefaultInstance())
            .setAudience(listOf(configuration.webClientId, configuration.desktopClientId))
            .build()

    override suspend fun verify(
        idToken: String,
        expectedAudience: String,
    ): GoogleIdentityVerification {
        val parsedToken =
            try {
                GoogleIdToken.parse(GsonFactory.getDefaultInstance(), idToken)
            } catch (_: IOException) {
                return GoogleIdentityVerification.Rejected
            }
        val isValid =
            try {
                withContext(Dispatchers.IO) { verifier.verify(parsedToken) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                return GoogleIdentityVerification.Unavailable
            } catch (_: GeneralSecurityException) {
                return GoogleIdentityVerification.Rejected
            }
        if (!isValid) return GoogleIdentityVerification.Rejected

        val payload = parsedToken.payload
        val audienceMatches = payload.audienceAsList?.contains(expectedAudience) == true
        if (!audienceMatches ||
            payload.issuer !in setOf("accounts.google.com", "https://accounts.google.com") ||
            payload.expirationTimeSeconds <= System.currentTimeMillis() / 1000 ||
            payload.subject.isNullOrBlank()
        ) {
            return GoogleIdentityVerification.Rejected
        }
        return GoogleIdentityVerification.Verified(payload.subject, payload.email)
    }
}
