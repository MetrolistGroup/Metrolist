package com.metrolist.shared.settings

import com.metrolist.shared.constants.IosErasedSecretsKey
import com.metrolist.shared.utils.Logger
import com.russhwolf.settings.Settings
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

private const val TAG = "IosSecureSettings"

private val json = Json { ignoreUnknownKeys = true }

/** The Keychain item that holds every secret. */
internal const val IOS_SECRETS_ITEM = "secrets"

@Serializable
internal data class StoredSecrets(
    val revision: Long = 0,
    val values: Map<String, String> = emptyMap(),
)

/**
 * Serves secrets from memory, because the Keychain rejects every operation while its items are locked.
 * Until the first successful load [secretRecoveryPending] is true and secrets read as absent.
 *
 * All secrets share one Keychain item, so an account switch or a restore is saved completely or not at all.
 */
internal class IosSecureSettings(
    private val delegate: Settings,
    private val keychain: SecretStore = IosKeychain("com.metrolist.MetrolistApp.settings"),
) : Settings by delegate,
    BatchSettings,
    DeferredSecretMigrationSettings,
    DeferredSecretWriteSettings {
    private val lock = SynchronizedObject()
    private val secrets = mutableMapOf<String, String>()

    // What the Keychain holds. Null until it was readable.
    private var stored: StoredSecrets? = null

    // Changes made before the first load. Null marks a removal.
    private val changesBeforeLoad = mutableMapOf<String, String?>()

    // Secrets the user removed that the Keychain still holds.
    private val erasedKeys = mutableSetOf<String>()
    private var oldCopiesRemoved = false

    init {
        recover()
    }

    override val secretRecoveryPending: Boolean
        get() = synchronized(lock) { stored == null }

    override val keys: Set<String>
        get() = delegate.keys + synchronized(lock) { secrets.keys.toSet() }

    override val size: Int
        get() = keys.size

    /** Loads secrets that were locked and saves pending changes. Returns true when this call loaded the secrets. */
    fun recover(): Boolean =
        synchronized(lock) {
            val recovered = stored == null && load()
            save()
            recovered
        }

    override fun checkSecretsSaved() =
        synchronized(lock) {
            save()
            check(stored?.values == secrets) { "The Keychain has not saved every secret" }
        }

    override fun clear() {
        synchronized(lock) {
            delegate.clear()
            change(secureSettingsKeys.associateWith { null })
        }
    }

    override fun remove(key: String) {
        if (key in secureSettingsKeys) synchronized(lock) { change(mapOf(key to null)) }
        delegate.remove(key)
    }

    override fun hasKey(key: String): Boolean =
        if (key in secureSettingsKeys) synchronized(lock) { key in secrets } else delegate.hasKey(key)

    override fun putString(
        key: String,
        value: String,
    ) {
        if (key in secureSettingsKeys) {
            synchronized(lock) { change(mapOf(key to value)) }
        } else {
            delegate.putString(key, value)
        }
    }

    override fun applyBatch(
        entries: List<PortableSetting>,
        removedKeys: Set<String>,
    ) {
        val (secretEntries, ordinary) = entries.partition { it.key in secureSettingsKeys }
        val changes =
            removedKeys.filter { it in secureSettingsKeys }.associateWith { null } + secretEntries.associate { it.key to it.value }
        if (changes.isNotEmpty()) synchronized(lock) { change(changes) }
        // A replaced secret can still have its only saved copy in plaintext.
        delegate.applyBatch(ordinary, removedKeys - secretEntries.mapTo(mutableSetOf()) { it.key })
    }

    override fun getString(
        key: String,
        defaultValue: String,
    ): String = getStringOrNull(key) ?: defaultValue

    override fun getStringOrNull(key: String): String? =
        if (key in secureSettingsKeys) synchronized(lock) { secrets[key] } else delegate.getStringOrNull(key)

    private fun change(changes: Map<String, String?>) {
        changes.forEach { (key, value) -> if (value == null) secrets.remove(key) else secrets[key] = value }
        if (stored == null) changesBeforeLoad += changes
        // Signing out stores blank values.
        erasedKeys += changes.filterValues { it.isNullOrBlank() }.keys
        save()
    }

    private fun load(): Boolean {
        val loaded =
            try {
                keychain.read(IOS_SECRETS_ITEM)?.let(::decode) ?: StoredSecrets(values = readSeparateItems())
            } catch (error: IllegalStateException) {
                Logger.w(TAG, "Could not load secrets", error)
                return false
            }
        val (erasedRevision, previouslyErased) = readErasure()
        // An erasure of an older revision was already saved, and must not remove a secret stored since.
        if (erasedRevision == null || erasedRevision == loaded.revision) erasedKeys += previouslyErased
        val plaintext = buildMap { secureSettingsKeys.forEach { key -> delegate.getStringOrNull(key)?.let { put(key, it) } } }
        secrets.clear()
        secrets += plaintext + loaded.values - erasedKeys
        changesBeforeLoad.forEach { (key, value) -> if (value == null) secrets.remove(key) else secrets[key] = value }
        changesBeforeLoad.clear()
        stored = loaded
        return true
    }

    // A damaged item can never be read again, and must not stop the app from launching.
    private fun decode(value: String): StoredSecrets? =
        try {
            json.decodeFromString<StoredSecrets>(value)
        } catch (_: SerializationException) {
            Logger.e(TAG, "The stored secrets are damaged")
            null
        }

    // Earlier versions stored one item per secret, which is unreadable whenever the device is locked.
    private fun readSeparateItems(): Map<String, String> =
        buildMap { secureSettingsKeys.forEach { key -> keychain.read(key)?.let { put(key, it) } } }

    private fun save() {
        val current = stored
        if (current == null) {
            writeErasure(null)
            return
        }
        val upToDate = secrets == current.values && (current.revision > 0 || secrets.isEmpty())
        if (!upToDate) {
            val next = StoredSecrets(current.revision + 1, secrets.toMap())
            try {
                keychain.write(IOS_SECRETS_ITEM, json.encodeToString(next))
            } catch (error: IllegalStateException) {
                Logger.w(TAG, "Could not save secrets", error)
                // An undone change, such as a failed restore, leaves nothing to erase.
                erasedKeys.removeAll { secrets[it] == current.values[it] }
                writeErasure(current.revision)
                return
            }
            stored = next
        }
        erasedKeys.clear()
        writeErasure(null)
        removeOldCopies()
    }

    private fun removeOldCopies() {
        if (oldCopiesRemoved) return
        try {
            secureSettingsKeys.forEach { key ->
                keychain.remove(key)
                delegate.remove(key)
            }
            oldCopiesRemoved = true
        } catch (error: IllegalStateException) {
            Logger.w(TAG, "Could not remove separately stored secrets", error)
        }
    }

    // Survives a restart, so a sign-out the Keychain rejected cannot restore the old session on the next launch.
    // The revision is blank when the Keychain was not readable yet.
    private fun writeErasure(revision: Long?) {
        if (erasedKeys.isEmpty()) {
            // Before the first load, the erasure of a previous launch still applies.
            if (stored != null) delegate.remove(IosErasedSecretsKey)
            return
        }
        val keys = if (stored == null) erasedKeys + readErasure().second else erasedKeys
        delegate.putString(IosErasedSecretsKey, "${revision ?: ""}:${keys.joinToString(",")}")
    }

    private fun readErasure(): Pair<Long?, Set<String>> {
        val value = delegate.getStringOrNull(IosErasedSecretsKey) ?: return null to emptySet()
        return value.substringBefore(':').toLongOrNull() to value.substringAfter(':').split(',').toSet()
    }
}
