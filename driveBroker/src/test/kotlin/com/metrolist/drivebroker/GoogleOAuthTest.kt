package com.metrolist.drivebroker

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GoogleOAuthTest {
    @Test
    fun `exchanges a mobile server authorization code and validates its audience`() =
        runBlocking {
            val configuration = testConfiguration()
            val fixture =
                oauthClient(
                    configuration,
                    """{"access_token":"short-lived","refresh_token":"long-lived","id_token":"identity","scope":"https://www.googleapis.com/auth/drive.file"}""",
                    GoogleIdentityVerification.Verified("google-subject", "user@example.com"),
                ) { request ->
                    if (request.url.encodedPath == "/token") {
                        assertEquals("", (request.body as FormDataContent).formData["redirect_uri"])
                    }
                }

            val account = fixture.googleOAuth.exchange(ClientPlatform.ANDROID, "one-time-code", null, null)

            assertEquals(
                GoogleExchangeResult.Success(DriveAccount("google-subject", "web-client-id", "user@example.com", "long-lived")),
                account,
            )
            fixture.client.close()
        }

    @Test
    fun `rejects an exchange that did not grant Drive file access`() =
        runBlocking {
            val fixture =
                oauthClient(
                    testConfiguration(),
                    """{"refresh_token":"long-lived","id_token":"identity"}""",
                )

            assertEquals(
                GoogleExchangeResult.Rejected,
                fixture.googleOAuth.exchange(ClientPlatform.ANDROID, "one-time-code", null, null),
            )
            fixture.client.close()
        }

    @Test
    fun `rejects an identity token rejected by the verifier`() =
        runBlocking {
            val configuration = testConfiguration()
            val fixture =
                oauthClient(
                    configuration,
                    """{"refresh_token":"long-lived","id_token":"identity","scope":"https://www.googleapis.com/auth/drive.file"}""",
                    GoogleIdentityVerification.Rejected,
                )

            assertEquals(
                GoogleExchangeResult.Rejected,
                fixture.googleOAuth.exchange(ClientPlatform.ANDROID, "one-time-code", null, null),
            )
            fixture.client.close()
        }

    @Test
    fun `treats a throttled identity lookup as unavailable`() =
        runBlocking {
            val fixture =
                oauthClient(
                    testConfiguration(),
                    """{"refresh_token":"long-lived","id_token":"identity","scope":"https://www.googleapis.com/auth/drive.file"}""",
                    GoogleIdentityVerification.Unavailable,
                )

            assertEquals(
                GoogleExchangeResult.Unavailable,
                fixture.googleOAuth.exchange(ClientPlatform.ANDROID, "one-time-code", null, null),
            )
            fixture.client.close()
        }

    @Test
    fun `requires loopback redirect and PKCE verifier for desktop exchange`() =
        runBlocking {
            val configuration = testConfiguration()
            var requests = 0
            val client =
                HttpClient(
                    MockEngine {
                        requests++
                        error("No request expected")
                    },
                )

            assertEquals(
                GoogleExchangeResult.Rejected,
                GoogleOAuth(
                    client,
                    configuration,
                ).exchange(ClientPlatform.DESKTOP, "one-time-code", "https://example.com/callback", "invalid"),
            )
            assertEquals(0, requests)
            client.close()
        }

    @Test
    fun `treats a lost revocation response as ambiguous`() =
        runBlocking {
            val client =
                HttpClient(
                    MockEngine {
                        throw IOException("connection lost")
                    },
                )
            val error =
                runCatching {
                    GoogleOAuth(client, testConfiguration()).revoke("refresh-token")
                }.exceptionOrNull()
            assertTrue(error is GoogleRevocationAmbiguousException)
            assertTrue((error as? GoogleRevocationAmbiguousException)?.cause is IOException)
            client.close()
        }

    @Test
    fun `treats a server error during revocation as ambiguous`() =
        runBlocking {
            val client =
                HttpClient(
                    MockEngine {
                        respond("", HttpStatusCode.InternalServerError)
                    },
                )
            val error =
                runCatching {
                    GoogleOAuth(client, testConfiguration()).revoke("refresh-token")
                }.exceptionOrNull()
            assertTrue(error is GoogleRevocationAmbiguousException)
            client.close()
        }

    private data class OAuthTestClient(
        val client: HttpClient,
        val googleOAuth: GoogleOAuth,
    )

    private fun oauthClient(
        configuration: BrokerConfiguration,
        tokenResponse: String,
        identityVerification: GoogleIdentityVerification = GoogleIdentityVerification.Verified("google-subject", null),
        onTokenRequest: (HttpRequestData) -> Unit = {},
    ): OAuthTestClient {
        val client =
            HttpClient(
                MockEngine { request ->
                    onTokenRequest(request)
                    respond(
                        tokenResponse,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                },
            ) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            }
        val identityVerifier = GoogleIdentityVerifier { _, _ -> identityVerification }
        return OAuthTestClient(client, GoogleOAuth(client, configuration, identityVerifier))
    }

    private fun testConfiguration() =
        BrokerConfiguration(
            port = 8080,
            databaseUrl = "jdbc:postgresql://localhost/metrolist",
            databaseUser = "metrolist",
            databasePassword = "secret",
            encryptionKey = ByteArray(32),
            webClientId = "web-client-id",
            webClientSecret = "web-client-secret",
            androidClientId = "android-client-id",
            desktopClientId = "desktop-client-id",
        )
}
