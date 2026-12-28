package com.metrolist.shared.settings

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.AccountInfo
import com.metrolist.innertubex.models.response.AccountsListResponse
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.auth.invalidateYouTubeSession
import com.metrolist.shared.auth.isDelegatedSessionLookupPending
import com.metrolist.shared.auth.isDelegationInstallationOf
import com.metrolist.shared.auth.requestDelegatedSessionResolution
import com.metrolist.shared.auth.resetDelegatedSessionLookup
import com.metrolist.shared.auth.resolveDelegatedSessionSafely
import com.metrolist.shared.auth.selectionDataSyncId
import com.metrolist.shared.constants.DelegatedSessionDataSyncIdKey
import com.metrolist.shared.constants.DelegatedSessionIdKey
import com.metrolist.shared.deviceconnect.AccountIdentity
import com.metrolist.shared.deviceconnect.DevicePairStore
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.state.GlobalInnerTube
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.utils.LogBridge
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.russhwolf.settings.Settings as MultiplatformSettings

class LinuxCredentialRecoveryTest {
    @Test
    fun startupLoadFailuresReachTheLoggerWithoutCredentialOutput() {
        val root = createTempDirectory("metrolist-credential-log").toFile()
        val previousSink = LogBridge.sink
        try {
            LogBridge.sink = null
            LinuxSecretServiceStore(
                File(root, "secrets.properties"),
                secretToolPath = "secret-tool",
                runCommand = { _, _ -> CredentialCommandResult(2, "fake-secret-output", "fake-secret-error") },
            )
            val messages = mutableListOf<String>()
            LogBridge.sink = { level, tag, message, _ -> messages += "$level $tag $message" }
            flushDesktopCredentialWarnings()
            assertTrue(messages.any { it.contains("WARN DesktopCredentials Credential load failed") })
            assertFalse(messages.any { it.contains("fake-secret") })
        } finally {
            LogBridge.sink = previousSink
            root.deleteRecursively()
        }
    }

    private class Service {
        var payload = "innerTubeCookie=SAPISID=stored\nvisitorData=stored-visitor\nlastFmSession=stored-lastfm\n"
        var failure: String? = "locked"
        var failWrites = false
        var storedPayload: (String) -> String = { it }
        var beforeCommand: (String) -> Unit = {}
        val writes = mutableListOf<String>()

        fun command(
            command: List<String>,
            input: String,
        ): CredentialCommandResult {
            beforeCommand(command[1])
            return when {
                command.first() == "dbus-send" -> {
                    CredentialCommandResult(0, "array [ ] array [ object path \"/locked/item\" ]", "")
                }

                command[1] == "lookup" -> {
                    when (failure) {
                        "locked" -> CredentialCommandResult(1, "", "")
                        "timeout" -> throw IllegalStateException("timeout")
                        "absent" -> CredentialCommandResult(1, "", "No service")
                        "invalid" -> CredentialCommandResult(0, "innerTubeCookie=\\uXYZW", "")
                        else -> CredentialCommandResult(0, payload, "")
                    }
                }

                command[1] == "store" -> {
                    if (failWrites) return CredentialCommandResult(1, "", "locked")
                    writes += input
                    payload = storedPayload(input)
                    CredentialCommandResult(0, "", "")
                }

                else -> {
                    error("Unexpected command")
                }
            }
        }

        fun store(file: File) = LinuxSecretServiceStore(file, secretToolPath = "secret-tool", runCommand = ::command)
    }

    @Test
    fun restoredSessionsRemainAvailableWhenKeyringSyncFails() {
        for (lockedAtStartup in listOf(false, true)) {
            for (truncate in listOf(false, true)) {
                val root = createTempDirectory("metrolist-restored-sync-failure").toFile()
                try {
                    val service =
                        Service().apply {
                            failure = if (lockedAtStartup) "locked" else null
                            payload += "discordAccessToken=stored-discord\nspotifySession=stored-spotify\nlyricsDeepLApiKey=stored-deepl\n"
                            failWrites = !truncate
                            if (truncate) storedPayload = { it.lineSequence().first() }
                        }
                    val file = File(root, "secrets.properties").apply { writeText("visitorData=pending-visitor\n") }
                    val store = service.store(file)
                    val backing = DesktopFileSettings(File(root, "settings.properties"), migratedProperties(), store)
                    val settings = Settings(backing)
                    if (lockedAtStartup) {
                        assertTrue(settings.credentialsPending)
                        service.failure = null
                        assertEquals(true, backing.recoverSecrets(settings::finishPendingSecretMigrations))
                        settings.refreshStoredValues()
                    }
                    assertFalse(settings.credentialsPending)
                    assertEquals("SAPISID=stored", settings.innerTubeCookie)
                    assertEquals("stored-lastfm", settings.lastFmSession)
                    assertEquals("stored-discord", settings.discordAccessToken)
                    assertEquals("stored-spotify", settings.spotifySession)
                    assertEquals("stored-deepl", settings.lyricsDeepLApiKey)
                    assertEquals("pending-visitor", settings.visitorData)
                    assertTrue(store.needsSync)
                    assertTrue(file.exists())
                    val restarted = service.store(file)
                    assertFalse(restarted.isPending)
                    assertEquals(store.snapshot(), restarted.snapshot())
                    service.failWrites = false
                    service.storedPayload = { it }
                    assertTrue(restarted.recover())
                    assertFalse(file.exists())
                } finally {
                    root.deleteRecursively()
                }
            }
        }
    }

    @Test
    fun successfulStoreWithTruncatedOrStaleLookupKeepsPendingTranslatorKeysAcrossRestart() {
        for (truncate in listOf(true, false)) {
            val root = createTempDirectory("metrolist-read-back").toFile()
            try {
                val service = Service().apply { failure = null }
                val original = service.payload
                service.storedPayload = { if (truncate) it.lineSequence().first() else original }
                val file = File(root, "secrets.properties")
                val store = service.store(file)
                store.update {
                    put("lyricsDeepLApiKey", "fake-deepl")
                    put("lyricsAiApiKeys", "{\"provider\":\"fake-ai\"}")
                }
                assertFalse(store.recover())
                assertTrue(file.exists())
                val restarted = service.store(file)
                assertEquals("fake-deepl", restarted.get("lyricsDeepLApiKey"))
                assertEquals("{\"provider\":\"fake-ai\"}", restarted.get("lyricsAiApiKeys"))
                assertEquals("stored-lastfm", restarted.get("lastFmSession"))
                assertEquals("SAPISID=stored", restarted.get("innerTubeCookie"))
                assertTrue(file.exists())
                service.storedPayload = { it }
                assertTrue(restarted.recover())
                assertFalse(file.exists())
                assertEquals(restarted.snapshot(), service.store(file).snapshot())
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun failedReadsNeverReplaceUnreadCredentialsAndPartialWritesSurviveRestart() {
        for (failure in listOf("locked", "timeout", "absent", "invalid")) {
            val root = createTempDirectory("metrolist-read-failure").toFile()
            try {
                val service = Service().apply { this.failure = failure }
                val file = File(root, "secrets.properties")
                val store = service.store(file)
                assertTrue(store.isPending)
                store.put("visitorData", "new-visitor")
                assertFalse(store.recover())
                assertTrue(service.writes.isEmpty())
                val restarted = service.store(file)
                assertTrue(restarted.isPending)
                assertEquals("new-visitor", restarted.get("visitorData"))
                service.failure = null
                assertTrue(restarted.recover())
                assertEquals("SAPISID=stored", restarted.get("innerTubeCookie"))
                assertEquals("stored-lastfm", restarted.get("lastFmSession"))
                assertEquals("new-visitor", restarted.get("visitorData"))
                assertFalse(file.exists())
                assertEquals(restarted.snapshot(), service.store(file).snapshot())
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun missingToolIsRetriedAndNewLoginWinsOverStoredAccount() {
        val root = createTempDirectory("metrolist-missing-tool").toFile()
        try {
            val service = Service().apply { failure = null }
            var tool: String? = null
            val file = File(root, "secrets.properties")
            val store = LinuxSecretServiceStore(file, null, service::command, findSecretTool = { tool })
            assertTrue(store.isPending)
            store.update {
                put("innerTubeCookie", "SAPISID=new")
                put("innerTubeAuthUser", "2")
                put("visitorData", "new-visitor")
            }
            assertFalse(store.recover())
            tool = "secret-tool"
            assertTrue(store.recover())
            assertEquals("SAPISID=new", store.get("innerTubeCookie"))
            assertEquals("2", store.get("innerTubeAuthUser"))
            assertEquals("stored-lastfm", store.get("lastFmSession"))
            assertEquals(store.snapshot(), service.store(file).snapshot())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun onlyConfirmedAbsenceAllowsANewEmptyStore() {
        val root = createTempDirectory("metrolist-empty-keyring").toFile()
        try {
            var search = CredentialCommandResult(1, "", "no service")
            val store =
                LinuxSecretServiceStore(
                    File(root, "secrets.properties"),
                    "secret-tool",
                    runCommand = { command, _ ->
                        when {
                            command.last() == "string:Collections" -> CredentialCommandResult(0, "variant array [ ]", "")
                            command.first() == "dbus-send" -> search
                            else -> CredentialCommandResult(1, "", "")
                        }
                    },
                )
            assertTrue(store.isPending)
            search = CredentialCommandResult(0, "array [ ] array [ ]", "")
            assertTrue(store.recover())
            assertFalse(store.isPending)
            assertTrue(store.keys().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun emptySearchCannotHideALockedCollection() {
        val root = createTempDirectory("metrolist-locked-collection").toFile()
        try {
            var locked = true
            val store =
                LinuxSecretServiceStore(
                    File(root, "secrets.properties"),
                    "secret-tool",
                    runCommand = { command, _ ->
                        when {
                            command[1] == "lookup" -> {
                                CredentialCommandResult(1, "", "")
                            }

                            command.last() == "string:Collections" -> {
                                CredentialCommandResult(
                                    0,
                                    "variant array [ object path \"/collection/login\" ]",
                                    "",
                                )
                            }

                            command.last() == "string:Locked" -> {
                                CredentialCommandResult(0, "variant boolean $locked", "")
                            }

                            else -> {
                                CredentialCommandResult(0, "array [ ] array [ ]", "")
                            }
                        }
                    },
                )
            assertTrue(store.isPending)
            assertFalse(store.recover())
            locked = false
            assertTrue(store.recover())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun removalsAndClearWhileLockedDoNotResurrectSecretsAfterRestart() {
        for (clear in listOf(false, true)) {
            val root = createTempDirectory("metrolist-credential-removal").toFile()
            try {
                val service = Service()
                val file = File(root, "secrets.properties")
                val store = service.store(file)
                if (clear) store.clear() else store.remove("innerTubeCookie")
                store.put("visitorData", "after-removal")
                val restarted = service.store(file)
                service.failure = null
                assertTrue(restarted.recover())
                assertNull(restarted.get("innerTubeCookie"))
                assertEquals(if (clear) null else "stored-lastfm", restarted.get("lastFmSession"))
                assertEquals("after-removal", restarted.get("visitorData"))
                assertEquals(restarted.snapshot(), service.store(file).snapshot())
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun writesDuringLookupStoreAndMigrationAreNonblockingDurableAndReplayedInOrder() {
        for (blockedCommand in listOf("lookup", "store", "migration")) {
            val root = createTempDirectory("metrolist-recovery-race").toFile()
            val executor = Executors.newFixedThreadPool(2)
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            try {
                val service = Service()
                val file = File(root, "secrets.properties")
                val store = service.store(file)
                val settings = DesktopFileSettings(File(root, "settings.properties"), migratedProperties(), store)
                settings.putString("visitorData", "before-recovery")
                service.failure = null
                service.beforeCommand = {
                    if (it == blockedCommand) {
                        started.countDown()
                        check(release.await(60, TimeUnit.SECONDS))
                    }
                }
                val recovering =
                    executor.submit<Boolean?> {
                        settings.recoverSecrets {
                            if (blockedCommand == "migration") {
                                started.countDown()
                                check(release.await(60, TimeUnit.SECONDS))
                            }
                        }
                    }
                assertTrue(started.await(5, TimeUnit.SECONDS))
                executor
                    .submit {
                        settings.applyBatch(
                            listOf(
                                PortableSetting("innerTubeCookie", SettingType.STRING, "SAPISID=first-login"),
                                PortableSetting("innerTubeAuthUser", SettingType.STRING, "1"),
                            ),
                            emptySet(),
                        )
                        settings.remove("innerTubeCookie")
                        settings.applyBatch(
                            listOf(
                                PortableSetting("innerTubeCookie", SettingType.STRING, "SAPISID=second-login"),
                                PortableSetting("innerTubeAuthUser", SettingType.STRING, "2"),
                            ),
                            emptySet(),
                        )
                        settings.putString("visitorData", "latest-visitor")
                        assertEquals("SAPISID=second-login", settings.getStringOrNull("innerTubeCookie"))
                        assertTrue(file.readText().contains("SAPISID\\=second-login"))
                    }.get(30, TimeUnit.SECONDS)
                release.countDown()
                assertEquals(true, recovering.get(5, TimeUnit.SECONDS))
                val restarted = service.store(file)
                assertEquals("SAPISID=second-login", restarted.get("innerTubeCookie"))
                assertEquals("2", restarted.get("innerTubeAuthUser"))
                assertEquals("latest-visitor", restarted.get("visitorData"))
                assertEquals("stored-lastfm", restarted.get("lastFmSession"))
                assertEquals(restarted.snapshot(), store.snapshot())
            } finally {
                release.countDown()
                executor.shutdownNow()
                executor.awaitTermination(5, TimeUnit.SECONDS)
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun serviceFailureAfterSuccessfulStartupRetainsWritesAcrossRestart() =
        runBlocking {
            withTimeout(5_000) {
                val root = createTempDirectory("metrolist-write-failure").toFile()
                try {
                    val service = Service().apply { failure = null }
                    val file = File(root, "secrets.properties")
                    val store = service.store(file)
                    service.failWrites = true
                    val syncing =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            store.awaitPendingChanges()
                            store.recover()
                        }
                    store.put("innerTubeCookie", "SAPISID=new")
                    assertFalse(syncing.await())
                    assertEquals("SAPISID=new", store.get("innerTubeCookie"))
                    val restarted = service.store(file)
                    assertFalse(restarted.isPending)
                    service.failWrites = false
                    assertTrue(restarted.recover())
                    assertEquals("SAPISID=new", restarted.get("innerTubeCookie"))
                    assertEquals("stored-lastfm", restarted.get("lastFmSession"))
                    val nextSync =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            restarted.awaitPendingChanges()
                            restarted.recover()
                        }
                    restarted.put("lastFmSession", "updated-lastfm")
                    assertTrue(nextSync.await())
                    assertEquals(restarted.snapshot(), service.store(file).snapshot())
                    assertEquals("updated-lastfm", service.store(file).get("lastFmSession"))
                } finally {
                    root.deleteRecursively()
                }
            }
        }

    @Test
    fun failedLocalCommitKeepsThePersistedAndRuntimeSession() {
        val root = createTempDirectory("metrolist-local-write-failure").toFile()
        val previous = GlobalInnerTube.instance.sessionSnapshot()
        try {
            val service = Service().apply { failure = null }
            val file = File(root, "secrets.properties")
            val store = service.store(file)
            val settings = Settings(DesktopFileSettings(File(root, "settings.properties"), migratedProperties(), store))
            Settings.replaceSharedForTest(settings)
            GlobalInnerTube.instance.replaceSession("SAPISID=stored", "stored-visitor", "sync", "1", true)
            val before = GlobalInnerTube.instance.sessionSnapshot()
            if (file.exists()) assertTrue(file.delete())
            assertTrue(file.mkdir())
            File(file, "cannot-replace-directory").writeText("test")
            assertFailsWith<Exception> { invalidateYouTubeSession(GlobalInnerTube.instance) }
            assertEquals(before, GlobalInnerTube.instance.sessionSnapshot())
            assertEquals("SAPISID=stored", settings.innerTubeCookie)
            assertEquals("SAPISID=stored", store.get("innerTubeCookie"))
        } finally {
            GlobalInnerTube.instance.replaceSession(
                previous.cookie,
                previous.visitorData,
                previous.dataSyncId,
                previous.authUser,
                previous.useLoginForBrowse,
            )
            Settings.replaceSharedForTest(null)
            root.deleteRecursively()
        }
    }

    @Test
    fun pendingStartupDoesNotFetchAnonymousVisitorDataAndExplicitLogoutIsDurable() =
        runBlocking {
            val root = createTempDirectory("metrolist-pending-session").toFile()
            val previous = GlobalInnerTube.instance.sessionSnapshot()
            val previousLocale = GlobalYouTube.innerTube.locale
            val previousRegionOverride = GlobalYouTube.innerTube.regionOverrideActive
            try {
                val service = Service()
                val file = File(root, "secrets.properties")
                val store = service.store(file)
                val settings = Settings(DesktopFileSettings(File(root, "settings.properties"), migratedProperties(), store))
                Settings.replaceSharedForTest(settings)
                AuthManager().restoreSession { error("Pending credentials must not fetch anonymous visitor data") }
                GlobalYouTube.applyContentRegion("SYSTEM", "SYSTEM", "PL", "pl", settings)
                assertFalse(file.exists())
                invalidateYouTubeSession(GlobalInnerTube.instance)
                val restarted = service.store(file)
                service.failure = null
                assertTrue(restarted.recover())
                assertEquals("", restarted.get("innerTubeCookie"))
                assertEquals("", restarted.get("visitorData"))
                assertEquals("stored-lastfm", restarted.get("lastFmSession"))
            } finally {
                GlobalYouTube.innerTube.locale = previousLocale
                GlobalYouTube.innerTube.regionOverrideActive = previousRegionOverride
                GlobalInnerTube.instance.replaceSession(
                    previous.cookie,
                    previous.visitorData,
                    previous.dataSyncId,
                    previous.authUser,
                    previous.useLoginForBrowse,
                )
                Settings.replaceSharedForTest(null)
                root.deleteRecursively()
            }
        }

    @Test
    fun storedBrandSessionLearnsItsPageWithoutSigningInAgain() =
        runBlocking {
            val previous = GlobalInnerTube.instance.sessionSnapshot()
            val personal = AccountsListResponse.Account("Personal", null, null, null, false, null, "", "||personal-user")
            val brand = AccountsListResponse.Account("Brand", null, null, null, true, null, "brand-page", null)
            try {
                Settings.replaceSharedForTest(Settings(MapSettings()))
                Settings.shared.applyStringBatch(
                    mapOf("innerTubeCookie" to "SAPISID=stored", "dataSyncId" to "brand-page", "innerTubeAuthUser" to "1"),
                )
                AuthManager().restorePersistedSession()
                assertNull(GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)

                assertFalse(resolveDelegatedSessionSafely { emptyList() })
                assertNull(GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)
                assertTrue(isDelegatedSessionLookupPending())
                assertFalse(resolveDelegatedSessionSafely { listOf(personal) })
                assertTrue(isDelegatedSessionLookupPending())

                val unresolved = GlobalInnerTube.instance.sessionSnapshot()
                resolveDelegatedSessionSafely {
                    GlobalInnerTube.instance.visitorData = "bootstrapped-visitor"
                    listOf(personal, brand)
                }
                val session = GlobalInnerTube.instance.sessionSnapshot()
                assertEquals("bootstrapped-visitor", session.visitorData)
                assertTrue(session.isDelegationInstallationOf(unresolved))
                assertEquals("brand-page", session.delegatedSessionId)
                assertEquals("SAPISID=stored", session.cookie)
                assertEquals("1", session.authUser)
                assertFalse(isDelegatedSessionLookupPending())

                AuthManager().restorePersistedSession()
                assertEquals("brand-page", GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)

                Settings.shared.dataSyncId = "personal-user"
                AuthManager().restorePersistedSession()
                assertNull(GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)
                resolveDelegatedSessionSafely { listOf(personal, brand) }
                AuthManager().restorePersistedSession()
                assertNull(GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)
                assertFalse(isDelegatedSessionLookupPending())

                // The picker can name a different channel than the session that opened it.
                val manager = AuthManager()
                val accounts = listOf(personal, brand)
                for ((channel, expectedPage) in listOf(brand to "brand-page", personal to null)) {
                    val identity = checkNotNull(channel.selectionDataSyncId(Settings.shared.dataSyncId))
                    assertTrue(
                        manager.validateAndSaveCredentials(
                            cookie = "SAPISID=stored",
                            visitorData = "visitor",
                            dataSyncId = identity,
                            authUser = "1",
                            discoveredAccounts = accounts,
                            fetchAccountInfo = { candidate ->
                                assertEquals(expectedPage, candidate.sessionSnapshot().delegatedSessionId)
                                AccountInfo(channel.name, null, null, null)
                            },
                        ),
                    )
                    assertEquals(expectedPage, GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)
                    assertFalse(isDelegatedSessionLookupPending())
                    manager.restorePersistedSession()
                    assertEquals(expectedPage, GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)
                }

                invalidateYouTubeSession(GlobalInnerTube.instance)
                assertEquals("", Settings.shared.delegatedSessionId)
                assertEquals("", Settings.shared.delegatedSessionDataSyncId)
            } finally {
                GlobalInnerTube.instance.replaceSession(
                    previous.cookie,
                    previous.visitorData,
                    previous.dataSyncId,
                    previous.authUser,
                    previous.useLoginForBrowse,
                    previous.delegatedSessionId,
                )
                Settings.replaceSharedForTest(null)
            }
        }

    @Test
    fun failedBrandAssociationWriteCannotReuseAnotherAccountsPage() =
        runBlocking {
            val previous = GlobalInnerTube.instance.sessionSnapshot()
            val stored = MapSettings()
            val failing =
                object : MultiplatformSettings by stored {
                    override fun putString(
                        key: String,
                        value: String,
                    ) {
                        check(key != DelegatedSessionDataSyncIdKey || value != "brand-page") { "Keychain write failed" }
                        stored.putString(key, value)
                    }
                }
            val brand = AccountsListResponse.Account("Brand", null, null, null, true, null, "brand-page", null)
            try {
                stored.putString("innerTubeCookie", "SAPISID=stored")
                stored.putString("dataSyncId", "brand-page")
                stored.putString(DelegatedSessionIdKey, "previous-page")
                stored.putString(DelegatedSessionDataSyncIdKey, "previous-account")
                Settings.replaceSharedForTest(Settings(failing))
                AuthManager().restorePersistedSession()
                assertFailsWith<IllegalStateException> { AuthManager().resolveDelegatedSession { listOf(brand) } }

                stored.putString("dataSyncId", "previous-account")
                Settings.replaceSharedForTest(Settings(stored))
                AuthManager().restorePersistedSession()
                assertNull(GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)

                Settings.shared.dataSyncId = "brand-page"
                AuthManager().restorePersistedSession()
                assertTrue(AuthManager().resolveDelegatedSession { listOf(brand) })
                assertEquals("brand-page", GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)
            } finally {
                GlobalInnerTube.instance.replaceSession(
                    previous.cookie,
                    previous.visitorData,
                    previous.dataSyncId,
                    previous.authUser,
                    previous.useLoginForBrowse,
                    previous.delegatedSessionId,
                )
                Settings.replaceSharedForTest(null)
            }
        }

    @Test
    fun cookieOnlySessionBackfillsAccountIdentity() =
        runBlocking {
            val previous = GlobalInnerTube.instance.sessionSnapshot()
            val personal = AccountsListResponse.Account("Personal", null, null, null, true, null, "", "||personal-user")
            val brand = AccountsListResponse.Account("Brand", null, null, null, false, null, "brand-page", "brand-page||personal-user")
            val selectedBrand = brand.copy(isSelected = true)
            val unselectedPersonal = personal.copy(isSelected = false)
            val accountInfo = AccountInfo("Personal", "personal@example.com", "@personal", null)
            try {
                Settings.replaceSharedForTest(Settings(MapSettings()))
                val authManager = AuthManager()

                assertTrue(
                    authManager.validateAndSaveCredentials(
                        cookie = "SAPISID=stored",
                        visitorData = "",
                        dataSyncId = "",
                        authUser = "0",
                        fetchAccountInfo = { accountInfo },
                        fetchAccounts = { listOf(personal, brand) },
                    ),
                )
                assertEquals("personal-user", Settings.shared.dataSyncId)
                assertTrue(AccountIdentity.snapshot().resolved)

                assertTrue(
                    authManager.validateAndSaveCredentials(
                        cookie = "SAPISID=stored",
                        visitorData = "",
                        dataSyncId = "explicit-sync",
                        authUser = "0",
                        fetchAccountInfo = { accountInfo },
                        fetchAccounts = { error("Explicit dataSyncId must not query accounts list") },
                    ),
                )
                assertEquals("explicit-sync", Settings.shared.dataSyncId)

                assertTrue(
                    authManager.validateAndSaveCredentials(
                        cookie = "SAPISID=timeout-fallback",
                        visitorData = "",
                        dataSyncId = "",
                        authUser = "0",
                        fetchAccountInfo = { accountInfo },
                        fetchAccounts = {
                            delay(500)
                            listOf(personal)
                        },
                        accountLookupTimeoutMs = 20L,
                    ),
                )
                assertEquals("SAPISID=timeout-fallback", Settings.shared.innerTubeCookie)
                assertEquals("", Settings.shared.dataSyncId)

                Settings.shared.applyStringBatch(
                    mapOf("innerTubeCookie" to "SAPISID=stored", "dataSyncId" to "", "innerTubeAuthUser" to "0"),
                )
                authManager.restorePersistedSession()
                SongLikeState.refreshFromSettings()
                SongLikeState.activateCurrentAccount()
                SongLikeState.refreshFromSettings()
                val cookieAccount = Settings.shared.likedSongsOrderAccount
                val likedSong = SongItem(id = "song-1", title = "Song 1", artists = emptyList(), album = null, thumbnail = "")
                Settings.shared.likedSongsJson = Json.encodeToString(listOf(likedSong))
                Settings.shared.likedSongsOrderCustomized = true
                Settings.shared.likedSongsCustomOrdersJson = Json.encodeToString(mapOf(cookieAccount to listOf("song-1")))
                Settings.shared.pendingSongVotesJson = Json.encodeToString(mapOf("song-1" to "LIKE"))
                SongLikeState.refreshFromSettings()
                assertFalse(AccountIdentity.snapshot().resolved)
                assertTrue(isDelegatedSessionLookupPending())
                assertFalse(resolveDelegatedSessionSafely { emptyList() })
                assertTrue(isDelegatedSessionLookupPending())

                val unresolved = GlobalInnerTube.instance.sessionSnapshot()
                assertTrue(resolveDelegatedSessionSafely { listOf(personal, brand) })
                assertEquals("personal-user", Settings.shared.dataSyncId)
                assertEquals("personal-user|0", Settings.shared.likedSongsOrderAccount)
                SongLikeState.activateCurrentAccount()
                assertEquals(listOf("song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                assertTrue(Settings.shared.pendingSongVotesJson.contains("song-1"))
                assertTrue(Settings.shared.likedSongsCustomOrdersJson.contains("personal-user|0"))
                assertTrue(AccountIdentity.snapshot().resolved)
                assertFalse(isDelegatedSessionLookupPending())
                val resolved = GlobalInnerTube.instance.sessionSnapshot()
                assertEquals("personal-user", resolved.dataSyncId)
                assertNull(resolved.delegatedSessionId)
                assertTrue(resolved.isDelegationInstallationOf(unresolved))

                Settings.shared.applyStringBatch(
                    mapOf(
                        "innerTubeCookie" to "SAPISID=stored",
                        "dataSyncId" to "",
                        DelegatedSessionIdKey to "",
                        DelegatedSessionDataSyncIdKey to "",
                    ),
                )
                authManager.restorePersistedSession()
                assertTrue(resolveDelegatedSessionSafely { listOf(unselectedPersonal, selectedBrand) })
                assertEquals("brand-page", Settings.shared.dataSyncId)
                assertEquals("brand-page", GlobalInnerTube.instance.sessionSnapshot().delegatedSessionId)
                assertTrue(AccountIdentity.snapshot().resolved)

                // Re-saving an existing populated cookie-only personal session preserves likes, pending votes and order.
                Settings.replaceSharedForTest(Settings(MapSettings()))
                Settings.shared.applyStringBatch(
                    mapOf("innerTubeCookie" to "SAPISID=resave", "dataSyncId" to "", "innerTubeAuthUser" to "0"),
                )
                authManager.restorePersistedSession()
                SongLikeState.refreshFromSettings()
                SongLikeState.activateCurrentAccount()
                SongLikeState.refreshFromSettings()
                val resaveCookieAccount = Settings.shared.likedSongsOrderAccount
                Settings.shared.likedSongsJson = Json.encodeToString(listOf(likedSong))
                Settings.shared.likedSongsOrderCustomized = true
                Settings.shared.likedSongsCustomOrdersJson = Json.encodeToString(mapOf(resaveCookieAccount to listOf("song-1")))
                Settings.shared.pendingSongVotesJson = Json.encodeToString(mapOf("song-1" to "LIKE"))
                SongLikeState.refreshFromSettings()
                assertTrue(
                    authManager.validateAndSaveCredentials(
                        cookie = "SAPISID=resave",
                        visitorData = "",
                        dataSyncId = "",
                        authUser = "0",
                        fetchAccountInfo = { accountInfo },
                        fetchAccounts = { listOf(personal, brand) },
                    ),
                )
                assertEquals("personal-user|0", Settings.shared.likedSongsOrderAccount)
                assertEquals(listOf("song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                assertTrue(Settings.shared.pendingSongVotesJson.contains("song-1"))
                assertTrue(Settings.shared.likedSongsCustomOrdersJson.contains("personal-user|0"))

                // Switching to a different account still clears the previous account's likes and pending votes.
                assertTrue(
                    authManager.validateAndSaveCredentials(
                        cookie = "SAPISID=other-account",
                        visitorData = "",
                        dataSyncId = "",
                        authUser = "0",
                        fetchAccountInfo = { accountInfo },
                        fetchAccounts = { listOf(unselectedPersonal, selectedBrand) },
                    ),
                )
                assertEquals("brand-page|0", Settings.shared.likedSongsOrderAccount)
                assertTrue(SongLikeState.likedSongs.value.isEmpty())
                assertEquals("{}", Settings.shared.pendingSongVotesJson)

                // Retaining a destination custom order applies it to live likes before intervening edits and preserves local likes on restart.
                Settings.replaceSharedForTest(Settings(MapSettings()))
                Settings.shared.applyStringBatch(
                    mapOf("innerTubeCookie" to "SAPISID=dest-order", "dataSyncId" to "", "innerTubeAuthUser" to "0"),
                )
                authManager.restorePersistedSession()
                SongLikeState.refreshFromSettings()
                SongLikeState.activateCurrentAccount()
                SongLikeState.refreshFromSettings()
                val remoteSong1 = likedSong
                val remoteSong2 = SongItem(id = "song-2", title = "Song 2", artists = emptyList(), album = null, thumbnail = "")
                val remoteSong3 = SongItem(id = "song-3", title = "Song 3", artists = emptyList(), album = null, thumbnail = "")
                Settings.shared.likedSongsJson = Json.encodeToString(listOf(remoteSong1, remoteSong2))
                Settings.shared.likedSongsOrderCustomized = false
                Settings.shared.likedSongsCustomOrdersJson =
                    Json.encodeToString(mapOf("personal-user|0" to listOf("song-2", "song-1")))
                SongLikeState.refreshFromSettings()
                val localSong =
                    SongItem(id = "local-1", title = "Local 1", artists = emptyList(), album = null, thumbnail = "", isLocal = true)
                assertTrue(SongLikeState.addLike(localSong))
                assertTrue(resolveDelegatedSessionSafely { listOf(personal, brand) })
                assertTrue(Settings.shared.likedSongsOrderCustomized)
                assertEquals(listOf("local-1", "song-2", "song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                SongLikeState.refreshFromSettings()
                assertEquals(listOf("local-1", "song-2", "song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                assertTrue(SongLikeState.addLike(remoteSong3))
                assertEquals(listOf("song-3", "local-1", "song-2", "song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                SongLikeState.replaceLikesFromRemote(listOf(remoteSong1, remoteSong2))
                assertEquals(listOf("song-3", "local-1", "song-2", "song-1"), SongLikeState.likedSongs.value.map(SongItem::id))

                // Pending votes are deferred while blank-ID account discovery is pending and sent once settled.
                Settings.replaceSharedForTest(Settings(MapSettings()))
                resetDelegatedSessionLookup()
                Settings.shared.applyStringBatch(
                    mapOf("innerTubeCookie" to "SAPISID=pending-vote", "dataSyncId" to "", "innerTubeAuthUser" to "0"),
                )
                authManager.restorePersistedSession()
                SongLikeState.refreshFromSettings()
                SongLikeState.activateCurrentAccount()
                Settings.shared.pendingSongVotesJson = Json.encodeToString(mapOf("song-1" to "LIKE"))
                var voteRequests = 0
                val voteClient =
                    HttpClient(
                        MockEngine {
                            voteRequests++
                            respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                        },
                    ) { install(ContentNegotiation) { json() } }
                val voteTube =
                    InnerTube(voteClient, retryDelay = {}).apply {
                        replaceSession("SAPISID=pending-vote", null, "", "0", true)
                    }
                val voteRepo = YouTubeRepository(voteTube)
                try {
                    assertTrue(isDelegatedSessionLookupPending())
                    SongLikeState.syncPendingVotes(voteRepo)
                    assertEquals(0, voteRequests)
                    assertTrue(Settings.shared.pendingSongVotesJson.contains("song-1"))
                    assertTrue(resolveDelegatedSessionSafely { listOf(personal, brand) })
                    assertFalse(isDelegatedSessionLookupPending())
                    SongLikeState.syncPendingVotes(voteRepo)
                    assertEquals(0, voteRequests)
                    voteTube.replaceSession("SAPISID=pending-vote", null, "personal-user", "0", true)
                    SongLikeState.syncPendingVotes(voteRepo)
                    assertEquals(1, voteRequests)

                    val saved = remoteSong1.copy(libraryRemoveToken = "saved")
                    val unchanged = remoteSong2.copy(libraryRemoveToken = "unchanged")
                    SongLikeState.replaceLikesFromRemote(listOf(saved, unchanged, remoteSong3))
                    assertTrue(SongLikeState.addLike(localSong))
                    SongLikeState.replaceLikesLocally(listOf(saved, remoteSong3, unchanged, localSong), orderCustomized = true)
                    authManager.clearAllCredentials {}.getOrThrow()
                    assertEquals(setOf(saved.id, unchanged.id, localSong.id), SongLikeState.likedSongIds.value)
                    SongLikeState.moveLike(unchanged.id, saved.id)
                    authManager.saveCredentials("SAPISID=returning", "", "", accountInfo, "0")
                    assertTrue(resolveDelegatedSessionSafely { listOf(personal, brand) })
                    SongLikeState.replaceLikesFromRemote(listOf(saved, unchanged, remoteSong3))
                    assertEquals(
                        listOf(unchanged.id, remoteSong3.id, saved.id, localSong.id),
                        SongLikeState.likedSongs.value.map(SongItem::id),
                    )

                    authManager.clearAllCredentials {}.getOrThrow()
                    SongLikeState.refreshFromSettings()
                    assertTrue(SongLikeState.removeLike(saved.id))
                    assertTrue(SongLikeState.addLike(remoteSong3))
                    SongLikeState.syncPendingVotes(voteRepo)
                    assertEquals(1, voteRequests)

                    authManager.saveCredentials("SAPISID=returning", "", "", accountInfo, "0")
                    assertTrue(resolveDelegatedSessionSafely { listOf(personal, brand) })
                    voteTube.replaceSession("SAPISID=returning", null, "personal-user", "0", true)
                    SongLikeState.syncPendingVotes(voteRepo)
                    assertEquals(3, voteRequests)
                    assertEquals(
                        mapOf(saved.id to "INDIFFERENT", remoteSong3.id to "LIKE"),
                        Json.decodeFromString<Map<String, String>>(Settings.shared.pendingSongVotesJson),
                    )
                    assertEquals(setOf(unchanged.id, remoteSong3.id, localSong.id), SongLikeState.likedSongIds.value)

                    authManager.clearAllCredentials {}.getOrThrow()
                    val finishImport = SongLikeState.captureLikeImporter()
                    assertTrue(SongLikeState.removeLike(unchanged.id))
                    assertTrue(SongLikeState.addLike(saved))
                    assertTrue(
                        authManager.validateAndSaveCredentials(
                            cookie = "SAPISID=other",
                            visitorData = "",
                            dataSyncId = "",
                            authUser = "0",
                            fetchAccountInfo = { accountInfo },
                            fetchAccounts = { listOf(unselectedPersonal, selectedBrand) },
                        ),
                    )
                    finishImport(listOf(remoteSong3))
                    voteTube.replaceSession("SAPISID=other", null, "brand-page", "0", true, "brand-page")
                    SongLikeState.syncPendingVotes(voteRepo)
                    assertEquals(3, voteRequests)
                    assertEquals(setOf(localSong.id), SongLikeState.likedSongIds.value)
                    assertEquals("{}", Settings.shared.pendingSongVotesJson)

                    // Sign out before discovery, then finish a backup import after the same login is verified.
                    Settings.replaceSharedForTest(Settings(MapSettings()))
                    resetDelegatedSessionLookup()
                    SongLikeState.refreshFromSettings()
                    val finishGuestImport = SongLikeState.captureLikeImporter()
                    authManager.saveCredentials("SAPISID=discovering", "", "", accountInfo, "0")
                    SongLikeState.refreshFromSettings()
                    SongLikeState.activateCurrentAccount()
                    assertTrue(SongLikeState.addLike(saved))
                    assertTrue(SongLikeState.addLike(localSong))
                    val finishDiscoveryImport = SongLikeState.captureLikeImporter()
                    authManager.clearAllCredentials {}.getOrThrow()
                    val offlineAccount = Settings.shared.likedSongsOrderAccount
                    SongLikeState.moveLike(saved.id, localSong.id)
                    authManager.saveCredentials("SAPISID=discovering", "", "", accountInfo, "0")
                    assertTrue(resolveDelegatedSessionSafely { listOf(personal, brand) })
                    val migratedOrders = Json.decodeFromString<Map<String, List<String>>>(Settings.shared.likedSongsCustomOrdersJson)
                    assertEquals(listOf(saved.id, localSong.id), migratedOrders["personal-user|0"])
                    assertFalse(offlineAccount in migratedOrders)
                    finishDiscoveryImport(listOf(remoteSong2))
                    finishGuestImport(listOf(remoteSong3))
                    assertEquals(setOf(saved.id, localSong.id, remoteSong2.id, remoteSong3.id), SongLikeState.likedSongIds.value)
                    assertEquals(
                        mapOf(saved.id to "LIKE", remoteSong2.id to "LIKE", remoteSong3.id to "LIKE"),
                        Json.decodeFromString<Map<String, String>>(Settings.shared.pendingSongVotesJson),
                    )

                    val finishSignedInImport = SongLikeState.captureLikeImporter()
                    authManager.clearAllCredentials {}.getOrThrow()
                    finishSignedInImport(listOf(unchanged))
                    assertTrue(SongLikeState.isLiked(unchanged.id))
                    assertEquals("LIKE", Json.decodeFromString<Map<String, String>>(Settings.shared.pendingSongVotesJson)[unchanged.id])
                } finally {
                    voteClient.close()
                }
            } finally {
                GlobalInnerTube.instance.replaceSession(
                    previous.cookie,
                    previous.visitorData,
                    previous.dataSyncId,
                    previous.authUser,
                    previous.useLoginForBrowse,
                    previous.delegatedSessionId,
                )
                Settings.replaceSharedForTest(null)
            }
        }

    @Test
    fun cookieOrderMigrationRecoversFromPartialAndAsyncPersistenceFailures() =
        runBlocking {
            val previous = GlobalInnerTube.instance.sessionSnapshot()
            val personal = AccountsListResponse.Account("Personal", null, null, null, true, null, "", "||personal-user")
            val likedSong = SongItem(id = "song-1", title = "Song 1", artists = emptyList(), album = null, thumbnail = "")
            val root = createTempDirectory("metrolist-migration-recovery").toFile()
            try {
                // 1. Throwing settings adapter failing after identity commit and between order writes stays retryable.
                for (failStage in listOf("orders-first", "account", "orders-cleanup")) {
                    val stored = MapSettings()
                    var ordersWrites = 0
                    var failEnabled = true
                    val flaky =
                        object : MultiplatformSettings by stored {
                            override fun putString(
                                key: String,
                                value: String,
                            ) {
                                if (failEnabled) {
                                    if (key == "likedSongsCustomOrdersJson") {
                                        ordersWrites++
                                        if ((failStage == "orders-first" && ordersWrites == 1) ||
                                            (failStage == "orders-cleanup" && ordersWrites == 2)
                                        ) {
                                            error("Simulated write failure at $failStage")
                                        }
                                    } else if (failStage == "account" && key == "likedSongsOrderAccount" && value == "personal-user|0") {
                                        error("Simulated write failure at $failStage")
                                    }
                                }
                                stored.putString(key, value)
                            }
                        }
                    stored.putString("innerTubeCookie", "SAPISID=flaky-$failStage")
                    stored.putString("dataSyncId", "")
                    stored.putString("innerTubeAuthUser", "0")
                    Settings.replaceSharedForTest(Settings(stored))
                    val authManager = AuthManager()
                    authManager.restorePersistedSession()
                    SongLikeState.refreshFromSettings()
                    SongLikeState.activateCurrentAccount()
                    SongLikeState.refreshFromSettings()
                    val cookieAccount = Settings.shared.likedSongsOrderAccount
                    stored.putString("likedSongsJson", Json.encodeToString(listOf(likedSong)))
                    stored.putString("likedSongsOrderCustomized", "true")
                    stored.putString("likedSongsCustomOrdersJson", Json.encodeToString(mapOf(cookieAccount to listOf("song-1"))))
                    stored.putString("pendingSongVotesJson", Json.encodeToString(mapOf("song-1" to "LIKE")))
                    Settings.replaceSharedForTest(Settings(flaky))
                    SongLikeState.refreshFromSettings()

                    assertFailsWith<IllegalStateException> { authManager.resolveDelegatedSession { listOf(personal) } }
                    assertEquals("personal-user", stored.getString("dataSyncId", ""))
                    assertEquals("personal-user", stored.getString(DelegatedSessionDataSyncIdKey, ""))
                    assertNull(GlobalInnerTube.instance.sessionSnapshot().dataSyncId)

                    failEnabled = false
                    Settings.replaceSharedForTest(Settings(stored))
                    SongLikeState.refreshFromSettings()
                    assertTrue(authManager.resolveDelegatedSession { error("should not fetch accounts") })
                    assertEquals("personal-user", GlobalInnerTube.instance.sessionSnapshot().dataSyncId)
                    assertFalse(authManager.resolveDelegatedSession { error("should not fetch accounts") })
                    SongLikeState.activateCurrentAccount()
                    assertEquals("personal-user|0", Settings.shared.likedSongsOrderAccount)
                    assertTrue(Settings.shared.likedSongsOrderCustomized)
                    assertEquals(listOf("song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                    assertTrue(Settings.shared.pendingSongVotesJson.contains("song-1"))
                    val recoveredOrders = Json.decodeFromString<Map<String, List<String>>>(Settings.shared.likedSongsCustomOrdersJson)
                    assertEquals(listOf("song-1"), recoveredOrders["personal-user|0"])
                    assertFalse(cookieAccount in recoveredOrders)
                }

                // 1b. Uncustomized cookie-only session failing at likedSongsJson stays retryable via normal recovery entry point.
                run {
                    val stored = MapSettings()
                    var failSongsWrite = true
                    val flaky =
                        object : MultiplatformSettings by stored {
                            override fun putString(
                                key: String,
                                value: String,
                            ) {
                                if (failSongsWrite && key == "likedSongsJson") {
                                    error("Simulated likedSongsJson failure")
                                }
                                stored.putString(key, value)
                            }
                        }
                    stored.putString("innerTubeCookie", "SAPISID=flaky-uncustomized")
                    stored.putString("dataSyncId", "")
                    stored.putString("innerTubeAuthUser", "0")
                    Settings.replaceSharedForTest(Settings(stored))
                    resetDelegatedSessionLookup()
                    val authManager = AuthManager()
                    authManager.restorePersistedSession()
                    SongLikeState.refreshFromSettings()
                    SongLikeState.activateCurrentAccount()
                    SongLikeState.refreshFromSettings()
                    val localSong =
                        SongItem(
                            id = "local-uncustomized",
                            title = "Local",
                            artists = emptyList(),
                            album = null,
                            thumbnail = "",
                            isLocal = true,
                        )
                    Settings.replaceSharedForTest(Settings(flaky))
                    assertTrue(SongLikeState.addLike(localSong))

                    assertFailsWith<IllegalStateException> { authManager.resolveDelegatedSession { listOf(personal) } }
                    assertEquals("personal-user", stored.getString("dataSyncId", ""))
                    assertEquals("personal-user", stored.getString(DelegatedSessionDataSyncIdKey, ""))
                    assertNull(GlobalInnerTube.instance.sessionSnapshot().dataSyncId)

                    failSongsWrite = false
                    requestDelegatedSessionResolution()
                    // A lookup already in flight can hold the resolver for its 2.5 s account timeout before this request reruns.
                    withTimeout(10_000L) {
                        while (GlobalInnerTube.instance.sessionSnapshot().dataSyncId != "personal-user" ||
                            Settings.shared.likedSongsOrderAccount != "personal-user|0"
                        ) {
                            delay(10)
                        }
                    }
                    SongLikeState.refreshFromSettings()
                    assertEquals("personal-user|0", Settings.shared.likedSongsOrderAccount)
                    assertFalse(Settings.shared.likedSongsOrderCustomized)
                    assertEquals(listOf("local-uncustomized"), SongLikeState.likedSongs.value.map(SongItem::id))
                }

                // 1c. Partial secure batch failing at DelegatedSessionDataSyncIdKey after dataSyncId persists keeps
                // cookie-scoped likes, pending votes, and custom order intact across restart and failed discovery.
                run {
                    val stored = MapSettings()
                    var failAssociationWrite = true
                    val flaky =
                        object : MultiplatformSettings by stored {
                            override fun putString(
                                key: String,
                                value: String,
                            ) {
                                if (failAssociationWrite && key == DelegatedSessionDataSyncIdKey && value == "personal-user") {
                                    error("Simulated Keychain failure at DelegatedSessionDataSyncIdKey")
                                }
                                stored.putString(key, value)
                            }
                        }
                    stored.putString("innerTubeCookie", "SAPISID=ios-partial-keychain")
                    stored.putString("dataSyncId", "")
                    stored.putString("innerTubeAuthUser", "0")
                    Settings.replaceSharedForTest(Settings(stored))
                    resetDelegatedSessionLookup()
                    val authManager = AuthManager()
                    authManager.restorePersistedSession()
                    SongLikeState.refreshFromSettings()
                    SongLikeState.activateCurrentAccount()
                    SongLikeState.refreshFromSettings()
                    val cookieAccount = Settings.shared.likedSongsOrderAccount
                    stored.putString("likedSongsJson", Json.encodeToString(listOf(likedSong)))
                    stored.putBoolean("likedSongsOrderCustomized", true)
                    stored.putString("likedSongsCustomOrdersJson", Json.encodeToString(mapOf(cookieAccount to listOf("song-1"))))
                    stored.putString("pendingSongVotesJson", Json.encodeToString(mapOf("song-1" to "LIKE")))
                    Settings.replaceSharedForTest(Settings(flaky))
                    SongLikeState.refreshFromSettings()

                    assertFailsWith<IllegalStateException> { authManager.resolveDelegatedSession { listOf(personal) } }
                    assertEquals("personal-user", stored.getString("dataSyncId", ""))
                    assertEquals("", stored.getString(DelegatedSessionDataSyncIdKey, ""))

                    // Recreate Settings, fail discovery, and activate/refresh while identity decision is still unverified.
                    Settings.replaceSharedForTest(Settings(stored))
                    authManager.restorePersistedSession()
                    SongLikeState.refreshFromSettings()
                    assertFalse(resolveDelegatedSessionSafely { error("offline") })
                    SongLikeState.activateCurrentAccount()
                    assertFalse(SongLikeState.refreshLikesFromRemote(force = true) { error("should not refresh while unverified") })
                    assertEquals(cookieAccount, Settings.shared.likedSongsOrderAccount)
                    assertTrue(Settings.shared.likedSongsOrderCustomized)
                    assertEquals(listOf("song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                    assertTrue(Settings.shared.pendingSongVotesJson.contains("song-1"))
                    val unresolvedOrders = Json.decodeFromString<Map<String, List<String>>>(Settings.shared.likedSongsCustomOrdersJson)
                    assertEquals(listOf("song-1"), unresolvedOrders[cookieAccount])

                    // Successful retry verifies the personal identity and completes cookie-order migration.
                    failAssociationWrite = false
                    assertFalse(resolveDelegatedSessionSafely { listOf(personal) })
                    assertEquals("personal-user", Settings.shared.delegatedSessionDataSyncId)
                    assertEquals("personal-user|0", Settings.shared.likedSongsOrderAccount)
                    assertTrue(Settings.shared.likedSongsOrderCustomized)
                    assertEquals(listOf("song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                    assertTrue(Settings.shared.pendingSongVotesJson.contains("song-1"))
                    val recoveredOrders = Json.decodeFromString<Map<String, List<String>>>(Settings.shared.likedSongsCustomOrdersJson)
                    assertEquals(listOf("song-1"), recoveredOrders["personal-user|0"])
                    assertFalse(cookieAccount in recoveredOrders)
                }

                // 2. Desktop restart where secret identity persisted durably while queued public settings write did not flush.
                val service =
                    Service().apply {
                        failure = null
                        payload = "innerTubeCookie=SAPISID=desktop-async\ninnerTubeAuthUser=0\n"
                    }
                val secretFile = File(root, "secrets.properties")
                val settingsFile = File(root, "settings.properties")
                val firstStore = service.store(secretFile)
                val firstBacking = DesktopFileSettings(settingsFile, migratedProperties(), firstStore)
                Settings.replaceSharedForTest(Settings(firstBacking))
                val authManager = AuthManager()
                authManager.restorePersistedSession()
                SongLikeState.refreshFromSettings()
                SongLikeState.activateCurrentAccount()
                SongLikeState.refreshFromSettings()
                val desktopCookieAccount = Settings.shared.likedSongsOrderAccount
                Settings.shared.likedSongsJson = Json.encodeToString(listOf(likedSong))
                Settings.shared.likedSongsOrderCustomized = true
                Settings.shared.likedSongsCustomOrdersJson = Json.encodeToString(mapOf(desktopCookieAccount to listOf("song-1")))
                Settings.shared.pendingSongVotesJson = Json.encodeToString(mapOf("song-1" to "LIKE"))
                firstBacking.flush()
                val preMigrationPublic =
                    Properties().apply {
                        settingsFile.inputStream().use(::load)
                    }
                SongLikeState.refreshFromSettings()
                assertTrue(resolveDelegatedSessionSafely { listOf(personal) })

                // Simulate async public disk persistence failing by reloading the durable secret store with pre-migration public properties.
                val restartedBacking = DesktopFileSettings(settingsFile, preMigrationPublic, service.store(secretFile))
                Settings.replaceSharedForTest(Settings(restartedBacking))
                assertEquals("personal-user", Settings.shared.dataSyncId)
                assertEquals("personal-user", Settings.shared.delegatedSessionDataSyncId)
                assertEquals(desktopCookieAccount, Settings.shared.likedSongsOrderAccount)

                authManager.restorePersistedSession()
                SongLikeState.refreshFromSettings()
                SongLikeState.activateCurrentAccount()
                assertEquals("personal-user|0", Settings.shared.likedSongsOrderAccount)
                assertTrue(Settings.shared.likedSongsOrderCustomized)
                assertEquals(listOf("song-1"), SongLikeState.likedSongs.value.map(SongItem::id))
                assertTrue(Settings.shared.pendingSongVotesJson.contains("song-1"))
                val restartedOrders = Json.decodeFromString<Map<String, List<String>>>(Settings.shared.likedSongsCustomOrdersJson)
                assertEquals(listOf("song-1"), restartedOrders["personal-user|0"])
                assertFalse(desktopCookieAccount in restartedOrders)
            } finally {
                GlobalInnerTube.instance.replaceSession(
                    previous.cookie,
                    previous.visitorData,
                    previous.dataSyncId,
                    previous.authUser,
                    previous.useLoginForBrowse,
                    previous.delegatedSessionId,
                )
                Settings.replaceSharedForTest(null)
                root.deleteRecursively()
            }
        }

    @Test
    fun accountIdentityRemainsUnresolvedWhileCredentialsArePending() {
        val root = createTempDirectory("metrolist-pending-account-identity").toFile()
        try {
            val service =
                Service().apply {
                    failure = "locked"
                    payload = "innerTubeCookie=SAPISID=stored\ndataSyncId=personal-user\n"
                }
            val store = service.store(File(root, "secrets.properties"))
            val backing = DesktopFileSettings(File(root, "settings.properties"), migratedProperties(), store)
            val settings = Settings(backing)
            Settings.replaceSharedForTest(settings)

            assertTrue(settings.credentialsPending)
            val pendingIdentity = AccountIdentity.snapshot()
            assertFalse(pendingIdentity.resolved)
            assertFalse(pendingIdentity.anonymous)

            val pairStore = DevicePairStore(settings)
            assertFailsWith<IllegalArgumentException> {
                pairStore.save(
                    peerDeviceId = "peer-pending",
                    peerDeviceName = "Phone",
                    peerModel = "Pixel",
                    identity = pendingIdentity,
                    secret = ByteArray(32) { 1 },
                )
            }

            service.failure = null
            assertEquals(true, backing.recoverSecrets(settings::finishPendingSecretMigrations))
            settings.refreshStoredValues()

            assertFalse(settings.credentialsPending)
            val recoveredIdentity = AccountIdentity.snapshot()
            assertTrue(recoveredIdentity.resolved)
            assertFalse(recoveredIdentity.anonymous)
            assertEquals(AccountIdentity.accountFingerprint("personal-user"), recoveredIdentity.fingerprint)
        } finally {
            Settings.replaceSharedForTest(null)
            root.deleteRecursively()
        }
    }

    @Test
    fun fallbackCredentialsDeferPairingAndPreserveKeyringGrantsUntilRecovery() {
        val root = createTempDirectory("metrolist-pending-fallback-grants").toFile()
        try {
            val seedSettings = Settings(MapSettings())
            seedSettings.innerTubeCookie = "SAPISID=stored"
            seedSettings.dataSyncId = "personal-user"
            Settings.replaceSharedForTest(seedSettings)
            val storedIdentity = AccountIdentity.snapshot()
            DevicePairStore(seedSettings).save(
                peerDeviceId = "peer-existing",
                peerDeviceName = "Existing Phone",
                peerModel = "Pixel",
                identity = storedIdentity,
                secret = ByteArray(32) { 7 },
            )
            val storedPairsJson = seedSettings.deviceConnectPairedDevices
            val keyringPayload =
                Properties().apply {
                    setProperty("innerTubeCookie", "SAPISID=stored")
                    setProperty("dataSyncId", "personal-user")
                    setProperty("deviceConnectPairedDevices", storedPairsJson)
                }
            val payloadOut = ByteArrayOutputStream()
            keyringPayload.store(payloadOut, null)

            val secretsFile =
                File(root, "secrets.properties").apply {
                    writeText("innerTubeCookie=SAPISID=stored\ndataSyncId=personal-user\n")
                }
            val service =
                Service().apply {
                    failure = "locked"
                    payload = payloadOut.toString(Charsets.UTF_8)
                }
            val store = service.store(secretsFile)
            val backing = DesktopFileSettings(File(root, "settings.properties"), migratedProperties(), store)
            val settings = Settings(backing)
            Settings.replaceSharedForTest(settings)

            assertTrue(settings.credentialsPending)
            val pendingIdentity = AccountIdentity.snapshot()
            assertFalse(pendingIdentity.resolved)
            assertFalse(pendingIdentity.anonymous)

            val pairStore = DevicePairStore(settings)
            assertFailsWith<IllegalArgumentException> {
                pairStore.save(
                    peerDeviceId = "peer-while-pending",
                    peerDeviceName = "Phone",
                    peerModel = "Pixel",
                    identity = pendingIdentity,
                    secret = ByteArray(32) { 2 },
                )
            }
            assertFailsWith<IllegalStateException> {
                pairStore.save(
                    peerDeviceId = "peer-while-pending",
                    peerDeviceName = "Phone",
                    peerModel = "Pixel",
                    identity = storedIdentity,
                    secret = ByteArray(32) { 2 },
                )
            }

            service.failure = null
            assertEquals(true, backing.recoverSecrets(settings::finishPendingSecretMigrations))
            settings.refreshStoredValues()

            assertFalse(settings.credentialsPending)
            val recoveredIdentity = AccountIdentity.snapshot()
            assertTrue(recoveredIdentity.resolved)
            assertEquals(listOf("peer-existing"), pairStore.pairsFor(recoveredIdentity).map { it.peerDeviceId })

            pairStore.save(
                peerDeviceId = "peer-after-recovery",
                peerDeviceName = "Tablet",
                peerModel = "Pixel Tablet",
                identity = recoveredIdentity,
                secret = ByteArray(32) { 3 },
            )
            assertEquals(
                setOf("peer-existing", "peer-after-recovery"),
                pairStore.pairsFor(recoveredIdentity).map { it.peerDeviceId }.toSet(),
            )
        } finally {
            Settings.replaceSharedForTest(null)
            root.deleteRecursively()
        }
    }

    private fun migratedProperties() =
        Properties().apply {
            setProperty("desktopLegacySecretCleanupV2", "true")
            setProperty("desktopLegacyPreferencesMigrated", "true")
            setProperty("desktopAutoCacheDefaultEnabledV1", "true")
        }
}
