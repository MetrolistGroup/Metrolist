package com.metrolist.shared.settings

import com.metrolist.shared.constants.DiscordPendingAuthSessionKey
import com.metrolist.shared.constants.RemoteApiClientsKey
import com.metrolist.shared.discord.DiscordAuth
import com.metrolist.shared.discord.DiscordAuthException
import com.metrolist.shared.discord.DiscordAuthSession
import com.metrolist.shared.discord.DiscordAuthSessionStore
import com.metrolist.shared.discord.DiscordExternalAssetResolver
import com.metrolist.shared.discord.DiscordGateway
import com.metrolist.shared.discord.parseDiscordTokenResponse
import com.metrolist.shared.discord.storeDiscordTokens
import com.metrolist.shared.remoteapi.ApiClientStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Properties
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiscordPendingAuthSecretRegressionTest {
    @Test
    fun existingDiscordLoginSurvivesRefreshWithoutTokenRotation() =
        runBlocking {
            val root = createTempDirectory("discord-upgrade").toFile()
            try {
                val file = File(root, "secrets.properties")
                file.writeText("discordAccessToken=saved-access\ndiscordRefreshToken=saved-refresh\n")
                val secrets = UnavailableSecretStore(file, RuntimeException("Test store"))
                val backing = DesktopFileSettings(File(root, "settings.properties"), Properties(), secrets)
                val settings = Settings(backing)
                backing.flush()
                assertEquals("saved-access", settings.discordAccessToken)
                var response = """{"access_token":"partial"}"""
                val engine = MockEngine { respond(response) }
                HttpClient(engine).use { client ->
                    val auth = DiscordAuth(client)
                    val invalid = assertFailsWith<DiscordAuthException.InvalidResponse> { auth.refresh(settings.discordRefreshToken) }
                    assertTrue(invalid.retryable)
                    response = """{"access_token":"new-access","expires_in":604800,"token_type":"Bearer"}"""
                    val result = auth.refresh(settings.discordRefreshToken)
                    assertEquals("new-access", result.accessToken)
                    assertEquals("saved-refresh", result.refreshToken)
                    response =
                        """{"access_token":"rotated-access","refresh_token":"rotated-refresh","expires_in":604800,"token_type":"Bearer"}"""
                    val rotated = auth.refresh(result.refreshToken)
                    settings.storeDiscordTokens(rotated.accessToken, rotated.refreshToken)
                    backing.flush()
                    val reopened = UnavailableSecretStore(file, RuntimeException("Test store"))
                    val restored = Settings(DesktopFileSettings(File(root, "settings.properties"), Properties(), reopened))
                    assertEquals("rotated-access", restored.discordAccessToken)
                    assertEquals("rotated-refresh", restored.discordRefreshToken)
                    val publicSettings = File(root, "settings.properties").takeIf(File::exists)?.readText().orEmpty()
                    assertFalse(publicSettings.contains("rotated-"))
                }
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun incompleteTokenResponsesCannotReplaceCredentialsOrExposeTheBody() {
        val response =
            """{"access_token":"access-sentinel","expires_in":604800,"token_type":"Bearer","scope":"openid sdk.social_layer_presence"}"""
        val rotated = response.dropLast(1) + ""","refresh_token":"rotated"}"""
        assertEquals("rotated", parseDiscordTokenResponse(rotated, "refresh-sentinel").refreshToken)

        val invalidResponses =
            listOf(
                response,
                rotated.dropLast(1),
                rotated.replace("access-sentinel", ""),
                rotated.replace("604800", "0"),
                rotated.replace("sdk.social_layer_presence", "identify"),
            )
        for (invalid in invalidResponses) {
            val failure = assertFailsWith<DiscordAuthException.InvalidResponse> { parseDiscordTokenResponse(invalid) }
            assertFalse(failure.stackTraceToString().contains("access-sentinel"))
        }
    }

    @Test
    fun failedRefreshKeepsResponseBodyOutOfDiagnostics() =
        runBlocking {
            val engine = MockEngine { respond("""{"error_description":"refresh-sentinel"}""", HttpStatusCode.BadRequest) }
            HttpClient(engine).use { client ->
                val failure = assertFailsWith<DiscordAuthException.NetworkFailure> { DiscordAuth(client).refresh("refresh-sentinel") }
                assertFalse(failure.stackTraceToString().contains("refresh-sentinel"))
                assertFalse(failure.retryable)
            }
        }

    @Test
    fun rateLimitedRefreshUsesDiscordRetryAfter() =
        runBlocking {
            val engine = MockEngine { respond("""{"retry_after":72.25}""", HttpStatusCode.TooManyRequests) }
            HttpClient(engine).use { client ->
                val failure = assertFailsWith<DiscordAuthException.NetworkFailure> { DiscordAuth(client).refresh("refresh-sentinel") }
                assertTrue(failure.retryable)
                assertEquals(72_250L, failure.retryAfterMs)
            }
        }

    @Test
    fun refreshedCredentialsCanResolvePreviouslyDeniedArtworkButCannotBypassRateLimits() =
        runBlocking {
            val cover = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"
            val other = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
            var nowMs = 0L
            val engine =
                MockEngine { request ->
                    val authorization = request.headers["Authorization"]
                    when {
                        authorization == "Bearer expired" && nowMs == 0L -> respond("{}", HttpStatusCode.Unauthorized)
                        authorization == "Bearer limited" -> respond("""{"retry_after":60}""", HttpStatusCode.TooManyRequests)
                        else -> respond("""[{"external_asset_path":"external/cover"}]""")
                    }
                }
            HttpClient(engine).use { client ->
                val resolver = DiscordExternalAssetResolver { nowMs }

                suspend fun resolve(
                    url: String,
                    credential: String,
                ) = resolver.resolveAll(listOf(url), "123", "Bearer $credential", client)[url]

                assertNull(resolve(cover, "expired"))
                nowMs += 3_600_000L
                assertNull(resolve(cover, "expired"))
                assertEquals("mp:external/cover", resolve(cover, "refreshed"))
                assertNull(resolve(other, "limited"))
                assertNull(resolve("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", "refreshed"))
            }
        }

    @Test
    fun resumeOnlySendsCredentialsToDiscordGateways() {
        val regional = "wss://gateway-us-east1-b.discord.gg"
        val initial = DiscordGateway.discordResumeGatewayUrl(null)
        assertEquals("$regional/?v=10&encoding=json", DiscordGateway.discordResumeGatewayUrl("$regional/?v=9"))
        for (url in listOf("ws://gateway.discord.gg", "$regional.example.org", "$regional@other.example", "$regional:8080")) {
            assertEquals(initial, DiscordGateway.discordResumeGatewayUrl(url))
        }
    }

    @Test
    fun pendingPkceSessionIsStoredOutsidePublicSettings() {
        val root = createTempDirectory("discord-pkce-secret").toFile()
        try {
            val settingsFile = File(root, "settings.properties")
            val secrets = UnavailableSecretStore(File(root, "secrets.properties"), RuntimeException("Test store"))
            val backing = DesktopFileSettings(settingsFile, Properties(), secrets)
            val session =
                DiscordAuthSession(
                    authorizeUrl = "https://discord.com/oauth2/authorize?state=state-sentinel",
                    redirectUri = "metrolist-auth://discord/callback",
                    pkceVerifier = "pkce-verifier-sentinel",
                    state = "state-sentinel",
                )

            DiscordAuthSessionStore(Settings(backing)) { 1_000L }.save(session)
            backing.flush()

            val publicText = settingsFile.takeIf(File::exists)?.readText().orEmpty()
            assertFalse(publicText.contains(DiscordPendingAuthSessionKey), "The pending OAuth session key is public")
            assertFalse(publicText.contains(session.pkceVerifier), "The PKCE verifier is public")
            assertFalse(publicText.contains(session.state), "The OAuth state is public")
            assertNotNull(secrets.get(DiscordPendingAuthSessionKey), "The pending OAuth session was not routed to secure storage")
            assertEquals(session, DiscordAuthSessionStore(Settings(backing)) { 1_001L }.pending())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyPublicPkceSessionMigratesToSecureStorage() {
        val root = createTempDirectory("discord-pkce-migration").toFile()
        try {
            val settingsFile = File(root, "settings.properties")
            val public = Properties().apply { setProperty(DiscordPendingAuthSessionKey, "legacy-pkce-session") }
            settingsFile.outputStream().use { public.store(it, null) }
            val secrets = UnavailableSecretStore(File(root, "secrets.properties"), RuntimeException("Test store"))

            migratePublicSecrets(public, secrets, settingsFile)

            assertFalse(public.containsKey(DiscordPendingAuthSessionKey))
            assertFalse(loadPublicProperties(settingsFile).containsKey(DiscordPendingAuthSessionKey))
            assertEquals("legacy-pkce-session", secrets.get(DiscordPendingAuthSessionKey))
            assertNull(loadPublicProperties(settingsFile).getProperty(DiscordPendingAuthSessionKey))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun remoteApiClientsAreStoredOutsidePublicSettingsAndMigrateFromThem() {
        val root = createTempDirectory("remote-api-secret").toFile()
        try {
            val settingsFile = File(root, "settings.properties")
            val secrets = UnavailableSecretStore(File(root, "secrets.properties"), RuntimeException("Test store"))
            val backing = DesktopFileSettings(settingsFile, Properties(), secrets)
            ApiClientStore(Settings(backing)).add("Script")
            backing.flush()

            assertFalse(
                settingsFile
                    .takeIf(File::exists)
                    ?.readText()
                    .orEmpty()
                    .contains(RemoteApiClientsKey),
            )
            assertNotNull(secrets.get(RemoteApiClientsKey))

            val public = Properties().apply { setProperty(RemoteApiClientsKey, "legacy-clients") }
            settingsFile.outputStream().use { public.store(it, null) }
            migratePublicSecrets(public, secrets, settingsFile)
            assertNull(loadPublicProperties(settingsFile).getProperty(RemoteApiClientsKey))
        } finally {
            root.deleteRecursively()
        }
    }
}
