package com.metrolist.shared.settings

import com.metrolist.shared.utils.Logger
import com.russhwolf.settings.Settings
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

private const val TAG = "IosSecureSettings"

/**
 * Serves secrets from memory, because the Keychain rejects every operation while its items are locked.
 * Until the first successful load [secretRecoveryPending] is true and secrets read as absent.
 */
internal class IosSecureSettings(
    private val delegate: Settings,
    private val keychain: IosKeychain = IosKeychain("com.metrolist.MetrolistApp.settings"),
) : Settings by delegate,
    DeferredSecretMigrationSettings {
    private val lock = SynchronizedObject()
    private val secrets = mutableMapOf<String, String>()

    // Changes the Keychain has not accepted yet. Null marks a removal.
    private val unsaved = linkedMapOf<String, String?>()
    private var loaded = false

    init {
        recover()
    }

    override val secretRecoveryPending: Boolean
        get() = synchronized(lock) { !loaded }

    override val keys: Set<String>
        get() = delegate.keys + synchronized(lock) { secrets.keys.toSet() }

    override val size: Int
        get() = keys.size

    /** Loads secrets that were locked and saves pending changes. Returns true when this call loaded the secrets. */
    fun recover(): Boolean =
        synchronized(lock) {
            val recovered = !loaded && load()
            save()
            recovered
        }

    override fun clear() {
        synchronized(lock) {
            secrets.clear()
            secureSettingsKeys.forEach { unsaved[it] = null }
            save()
        }
        delegate.clear()
    }

    override fun remove(key: String) {
        if (key in secureSettingsKeys) {
            synchronized(lock) {
                secrets.remove(key)
                unsaved[key] = null
                save()
            }
        }
        delegate.remove(key)
    }

    override fun hasKey(key: String): Boolean =
        if (key in secureSettingsKeys) synchronized(lock) { key in secrets } else delegate.hasKey(key)

    override fun putString(
        key: String,
        value: String,
    ) {
        if (key !in secureSettingsKeys) {
            delegate.putString(key, value)
            return
        }
        synchronized(lock) {
            if (secrets[key] == value && key !in unsaved) return
            secrets[key] = value
            unsaved[key] = value
            save()
        }
    }

    override fun getString(
        key: String,
        defaultValue: String,
    ): String = getStringOrNull(key) ?: defaultValue

    override fun getStringOrNull(key: String): String? =
        if (key in secureSettingsKeys) synchronized(lock) { secrets[key] } else delegate.getStringOrNull(key)

    private fun load(): Boolean {
        val stored =
            try {
                buildMap<String, String> { secureSettingsKeys.forEach { key -> keychain.read(key)?.let { put(key, it) } } }
            } catch (error: IllegalStateException) {
                Logger.w(TAG, "Could not load secrets", error)
                return false
            }
        // Changes made while the Keychain was locked are newer than its contents.
        stored.forEach { (key, value) -> if (key !in unsaved) secrets[key] = value }
        loaded = true
        try {
            keychain.migrateAccessibility()
        } catch (error: IllegalStateException) {
            Logger.w(TAG, "Could not migrate secrets", error)
        }
        secureSettingsKeys.forEach { key ->
            val plaintext = delegate.getStringOrNull(key) ?: return@forEach
            when (key) {
                in stored -> {
                    delegate.remove(key)
                }

                !in unsaved -> {
                    secrets[key] = plaintext
                    unsaved[key] = plaintext
                }
            }
        }
        return true
    }

    private fun save() {
        if (!loaded) return
        unsaved.toMap().forEach { (key, value) ->
            try {
                if (value == null) keychain.remove(key) else keychain.write(key, value)
            } catch (error: IllegalStateException) {
                Logger.w(TAG, "Could not save $key", error)
                return@forEach
            }
            unsaved.remove(key)
            // The plaintext copy is the only durable one until the Keychain accepts the value.
            delegate.remove(key)
        }
    }
}
