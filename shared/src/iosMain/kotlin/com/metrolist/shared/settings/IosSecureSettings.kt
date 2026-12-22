package com.metrolist.shared.settings

import com.metrolist.shared.constants.IosErasedSecretsKey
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
    BatchSettings,
    DeferredSecretMigrationSettings,
    DeferredSecretWriteSettings {
    private val lock = SynchronizedObject()
    private val secrets = mutableMapOf<String, String>()

    // What the Keychain holds, once loaded.
    private val saved = mutableMapOf<String, String>()

    // Changes the Keychain has not accepted yet. Null marks a removal.
    private val unsaved = linkedMapOf<String, String?>()
    private var loaded = false
    private var accessibilityMigrated = false

    // Survives a restart, so a sign-out the Keychain rejected cannot restore the old session on the next launch.
    private var erasedKeys: Set<String>
        get() =
            delegate
                .getString(IosErasedSecretsKey, "")
                .split(',')
                .filterTo(mutableSetOf()) { it.isNotEmpty() }
        set(value) {
            if (value.isEmpty()) {
                delegate.remove(IosErasedSecretsKey)
            } else {
                delegate.putString(IosErasedSecretsKey, value.joinToString(","))
            }
        }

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
            if (loaded && !accessibilityMigrated) migrateAccessibility()
            save()
            recovered
        }

    override fun checkSecretsSaved() =
        synchronized(lock) {
            save()
            check(unsaved.isEmpty()) { "The Keychain has not saved every secret" }
        }

    override fun clear() {
        synchronized(lock) {
            delegate.clear()
            secrets.clear()
            secureSettingsKeys.forEach { queue(it, null) }
            save()
        }
    }

    override fun remove(key: String) {
        if (key in secureSettingsKeys) {
            synchronized(lock) {
                queue(key, null)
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
            queue(key, value)
            save()
        }
    }

    override fun applyBatch(
        entries: List<PortableSetting>,
        removedKeys: Set<String>,
    ) {
        val (secretEntries, ordinary) = entries.partition { it.key in secureSettingsKeys }
        val replacedKeys = secretEntries.mapTo(mutableSetOf()) { it.key }
        val removed = removedKeys - replacedKeys
        synchronized(lock) {
            // A replaced secret is not erased first, so the Keychain keeps the old value until it accepts the new one.
            removed.forEach { if (it in secureSettingsKeys) queue(it, null) }
            secretEntries.forEach { queue(it.key, it.value) }
            save()
        }
        delegate.applyBatch(ordinary, removed)
    }

    override fun getString(
        key: String,
        defaultValue: String,
    ): String = getStringOrNull(key) ?: defaultValue

    override fun getStringOrNull(key: String): String? =
        if (key in secureSettingsKeys) synchronized(lock) { secrets[key] } else delegate.getStringOrNull(key)

    private fun queue(
        key: String,
        value: String?,
    ) {
        if (value == null) secrets.remove(key) else secrets[key] = value
        // A replaced change moves to the end, so changes reach the Keychain in the order of their last write.
        unsaved.remove(key)
        if (loaded && saved[key] == value) {
            // Undoing a rejected change, such as a failed restore, must not leave the stored value marked as erased.
            if (key in erasedKeys) erasedKeys -= key
            return
        }
        unsaved[key] = value
        // Signing out stores blank values.
        if (value.isNullOrBlank()) erasedKeys += key
    }

    private fun load(): Boolean {
        val stored =
            try {
                buildMap<String, String> { secureSettingsKeys.forEach { key -> keychain.read(key)?.let { put(key, it) } } }
            } catch (error: IllegalStateException) {
                Logger.w(TAG, "Could not load secrets", error)
                return false
            }
        saved.putAll(stored)
        erasedKeys.forEach { key -> if (key !in unsaved) unsaved[key] = null }
        // Changes made while the Keychain was locked are newer than its contents.
        stored.forEach { (key, value) -> if (key !in unsaved) secrets[key] = value }
        loaded = true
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

    private fun migrateAccessibility() {
        try {
            keychain.migrateAccessibility()
            accessibilityMigrated = true
        } catch (error: IllegalStateException) {
            Logger.w(TAG, "Could not migrate secrets", error)
        }
    }

    private fun save() {
        if (!loaded) return
        for ((key, value) in unsaved.toMap()) {
            try {
                if (value == null || key in erasedKeys) {
                    // Retires the erasure before a newer value is stored, so a restart cannot delete that value.
                    keychain.remove(key)
                    saved.remove(key)
                    erasedKeys -= key
                }
                if (value != null) {
                    keychain.write(key, value)
                    saved[key] = value
                }
            } catch (error: IllegalStateException) {
                Logger.w(TAG, "Could not save $key", error)
                // A later change can depend on this one, such as an account id on its brand page.
                return
            }
            unsaved.remove(key)
            // The plaintext copy is the only durable one until the Keychain accepts the value.
            delegate.remove(key)
        }
    }
}
