/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.settings

import com.metrolist.shared.constants.DownloadQueueJsonKey
import com.metrolist.shared.constants.PersistentPlaybackStateKey
import com.russhwolf.settings.Settings as MultiplatformSettings

internal expect fun defaultMultiplatformSettings(): MultiplatformSettings

internal expect fun defaultMinimizeToTrayOnClose(): Boolean

internal expect fun isDesktopMac(): Boolean

/** Preference value of the launcher icon a fresh install shows; the manifest enables that alias. */
internal expect fun defaultAppIconKey(): String

internal val largeSettingKeys =
    setOf(
        "aiSlopBlocklistCache",
        "lastHomePageJson",
        PersistentPlaybackStateKey,
        "persistentPlaybackPosition",
        "playbackClientHealthJson",
        "likedSongsJson",
        DownloadQueueJsonKey,
    )

internal interface FlushableSettings {
    fun flush()
}

internal interface DeferredSecretMigrationSettings {
    val secretRecoveryPending: Boolean
}

/** Settings that accept a secret in memory when secure storage rejects it. */
internal interface DeferredSecretWriteSettings {
    /** Throws while a secret change is not saved, for callers that must not report success before it is durable. */
    fun checkSecretsSaved()
}

internal fun migrateLargeSetting(
    settings: MultiplatformSettings,
    key: String,
    fileExists: Boolean,
    write: (String) -> Unit,
) {
    val legacy = settings.getStringOrNull(key) ?: return
    if (!fileExists) write(legacy)
    settings.remove(key)
}

internal interface BatchSettings {
    fun applyBatch(
        entries: List<PortableSetting>,
        removedKeys: Set<String>,
    )
}

internal fun MultiplatformSettings.applyBatch(
    entries: List<PortableSetting>,
    removedKeys: Set<String>,
) {
    if (this is BatchSettings) {
        applyBatch(entries, removedKeys)
        return
    }
    removedKeys.forEach(::remove)
    entries.forEach { entry ->
        when (entry.type) {
            SettingType.STRING -> putString(entry.key, entry.value)
            SettingType.BOOLEAN -> putBoolean(entry.key, entry.value.toBooleanStrict())
            SettingType.INT -> putInt(entry.key, entry.value.toInt())
            SettingType.LONG -> putLong(entry.key, entry.value.toLong())
            SettingType.FLOAT -> putFloat(entry.key, entry.value.toFloat())
        }
    }
}

internal fun MultiplatformSettings.removeExisting(vararg keys: String) {
    val existing = keys.filterTo(mutableSetOf(), ::hasKey)
    if (existing.isNotEmpty()) applyBatch(emptyList(), existing)
}
