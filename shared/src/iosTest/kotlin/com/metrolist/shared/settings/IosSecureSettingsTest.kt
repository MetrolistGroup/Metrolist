package com.metrolist.shared.settings

import com.metrolist.shared.constants.IosErasedSecretsKey
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosSecureSettingsTest {
    private class FakeKeychain : SecretStore {
        val items = mutableMapOf<String, String>()
        var locked = false
        var rejectWrites = false

        override fun read(key: String): String? {
            check(!locked)
            return items[key]
        }

        override fun write(
            key: String,
            value: String,
        ) {
            check(!locked && !rejectWrites)
            items[key] = value
        }

        override fun remove(key: String) {
            check(!locked)
            items.remove(key)
        }
    }

    private val defaults = MapSettings()
    private val keychain = FakeKeychain()

    private fun launch() = IosSecureSettings(defaults, keychain)

    @Test
    fun secretsLockedAtLaunchMoveToOneItemAfterUnlock() {
        keychain.items += mapOf(COOKIE to "old", ACCOUNT to "account")
        keychain.locked = true
        val settings = launch()
        assertTrue(settings.secretRecoveryPending)
        assertNull(settings.getStringOrNull(COOKIE))

        keychain.locked = false
        assertTrue(settings.recover())
        assertEquals("old", settings.getStringOrNull(COOKIE))
        assertEquals(setOf(IOS_SECRETS_ITEM), keychain.items.keys)
        assertEquals("account", launch().getStringOrNull(ACCOUNT))
    }

    @Test
    fun separateItemsAndPlaintextSurviveARejectedMigration() {
        keychain.items[COOKIE] = "old"
        defaults.putString(ACCOUNT, "plaintext")
        keychain.rejectWrites = true
        launch()
        assertEquals("old", keychain.items[COOKIE])
        assertEquals("plaintext", defaults.getStringOrNull(ACCOUNT))

        keychain.rejectWrites = false
        launch()
        assertNull(defaults.getStringOrNull(ACCOUNT))
        val settings = launch()
        assertEquals("old", settings.getStringOrNull(COOKIE))
        assertEquals("plaintext", settings.getStringOrNull(ACCOUNT))
    }

    @Test
    fun signOutSurvivesARestartWhenTheKeychainRejectsIt() {
        launch().putString(COOKIE, "old")
        keychain.rejectWrites = true
        launch().putString(COOKIE, "")
        assertNull(launch().getStringOrNull(COOKIE))

        keychain.rejectWrites = false
        launch()
        assertFalse("old" in keychain.items.getValue(IOS_SECRETS_ITEM))
    }

    @Test
    fun signOutWhileLockedSurvivesARestart() {
        launch().putString(COOKIE, "old")
        keychain.locked = true
        launch().putString(COOKIE, "")
        launch()
        keychain.locked = false
        assertNull(launch().getStringOrNull(COOKIE))
    }

    @Test
    fun anOldErasureKeepsASecretStoredSince() {
        launch().putString(COOKIE, "old")
        keychain.rejectWrites = true
        launch().putString(COOKIE, "")
        val erasure = defaults.getString(IosErasedSecretsKey, "")
        keychain.rejectWrites = false
        launch().putString(COOKIE, "new")

        // The process ended after the Keychain accepted the new secret and before the erasure was cleared.
        defaults.putString(IosErasedSecretsKey, erasure)
        assertEquals("new", launch().getStringOrNull(COOKIE))
    }

    @Test
    fun undoingARejectedRestoreKeepsTheOriginalSecrets() {
        val original = listOf(secret(COOKIE, "old"), secret(ACCOUNT, "account"))
        launch().applyBatch(original, emptySet())
        keychain.rejectWrites = true
        val settings = launch()
        settings.applyBatch(listOf(secret(COOKIE, "imported")), setOf(COOKIE, ACCOUNT))
        assertFailsWith<IllegalStateException> { settings.checkSecretsSaved() }
        settings.applyBatch(original, emptySet())
        settings.checkSecretsSaved()

        val restarted = launch()
        assertEquals("old", restarted.getStringOrNull(COOKIE))
        assertEquals("account", restarted.getStringOrNull(ACCOUNT))
    }

    private fun secret(
        key: String,
        value: String,
    ) = PortableSetting(key, SettingType.STRING, value)

    private companion object {
        const val COOKIE = "innerTubeCookie"
        const val ACCOUNT = "dataSyncId"
    }
}
