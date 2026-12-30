package com.metrolist.shared.settings

import android.content.Context
import com.metrolist.shared.discord.storeDiscordTokens
import com.russhwolf.settings.MapSettings
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AndroidSecureSettingsTest {
    @Before
    fun clearEncryptedPreferences() {
        RuntimeEnvironment
            .getApplication()
            .getSharedPreferences("secure_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun successfulBatchReplacesAndRemovesUnsavedSecrets() {
        val context = RuntimeEnvironment.getApplication()
        val backing = MapSettings()
        val keyAccess = TestKeyAccess(available = false)
        val settings = AndroidSecureSettings(context, backing, keyAccess)
        settings.putString("accountName", "Previous account")
        settings.putString("accountEmail", "previous@example.test")
        settings.putString("visitorData", "unsaved-visitor")
        assertEquals("Previous account", settings.getStringOrNull("accountName"))
        assertEquals("previous@example.test", settings.getStringOrNull("accountEmail"))

        keyAccess.available = true
        settings.applyBatch(
            listOf(PortableSetting("accountName", SettingType.STRING, "Current account")),
            setOf("accountEmail"),
        )

        assertEquals("Current account", settings.getStringOrNull("accountName"))
        assertNull(settings.getStringOrNull("accountEmail"))
        assertFalse(settings.hasKey("accountEmail"))
        assertEquals("unsaved-visitor", settings.getStringOrNull("visitorData"))
        val reopened = AndroidSecureSettings(context, backing, keyAccess)
        assertEquals("Current account", reopened.getStringOrNull("accountName"))
        assertNull(reopened.getStringOrNull("accountEmail"))
    }

    @Test
    fun discordRotationCanRetryAfterKeystoreRecovery() {
        val context = RuntimeEnvironment.getApplication()
        val backing = MapSettings()
        val keys = TestKeyAccess(available = true)

        fun reopen() = Settings(AndroidSecureSettings(context, backing, keys))

        reopen().storeDiscordTokens("old-access", "old-refresh")
        keys.available = false
        val settings = reopen()
        assertFailsWith<IllegalStateException> { settings.storeDiscordTokens("new-access", "new-refresh") }

        keys.available = true
        val previous = reopen()
        assertEquals("old-access", previous.discordAccessToken)
        assertEquals("old-refresh", previous.discordRefreshToken)
        settings.storeDiscordTokens("new-access", "new-refresh")
        val restored = reopen()
        assertEquals("new-access", restored.discordAccessToken)
        assertEquals("new-refresh", restored.discordRefreshToken)
        assertFalse(backing.hasKey("discordAccessToken"))
        assertFalse(backing.hasKey("discordRefreshToken"))
    }

    @Test
    fun plaintextCookieSurvivesFailedMigrationAndEncryptsOnRetry() {
        val context = RuntimeEnvironment.getApplication()
        val cookie = "SAPISID=saved-cookie"
        val backing = MapSettings("innerTubeCookie" to cookie)
        val keyAccess = TestKeyAccess(available = false)
        val unavailable = AndroidSecureSettings(context, backing, keyAccess)
        assertEquals(cookie, unavailable.getStringOrNull("innerTubeCookie"))
        assertEquals(cookie, backing.getStringOrNull("innerTubeCookie"))

        keyAccess.available = true
        val migrated = AndroidSecureSettings(context, backing, keyAccess)
        assertEquals(cookie, migrated.getStringOrNull("innerTubeCookie"))
        assertFalse(backing.hasKey("innerTubeCookie"))
        assertNotEquals(
            cookie,
            context.getSharedPreferences("secure_settings", Context.MODE_PRIVATE).getString("innerTubeCookie", null),
        )
        assertEquals(cookie, AndroidSecureSettings(context, backing, keyAccess).getStringOrNull("innerTubeCookie"))
    }

    private class TestKeyAccess(
        var available: Boolean,
    ) : SecureSettingsKeyAccess {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun loadOrCreate(): SecretKey {
            check(available) { "Keystore temporarily unavailable" }
            return key
        }

        override fun delete() = Unit
    }
}
