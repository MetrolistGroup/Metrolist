package com.metrolist.shared.settings

import com.russhwolf.settings.ExperimentalSettingsApi
import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.Foundation.CFBridgingRetain
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
import platform.Security.kSecAttrAccessibleWhenUnlocked
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword

/** Stores secrets that stay readable while the device is locked, once it was unlocked after a restart. */
@OptIn(ExperimentalForeignApi::class, ExperimentalSettingsApi::class, ExperimentalSettingsImplementation::class)
internal class IosKeychain(
    service: String,
) {
    // Retained for the process lifetime because KeychainSettings keeps the raw pointer.
    private val serviceRef: CFTypeRef? = CFBridgingRetain(service)

    // Finds items of any accessibility, so an item that is still locked fails instead of looking absent.
    private val anyAccessibility = KeychainSettings(kSecAttrService to serviceRef)
    private val afterFirstUnlock =
        KeychainSettings(
            kSecAttrService to serviceRef,
            kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlock,
        )

    fun read(key: String): String? = anyAccessibility.getStringOrNull(key)

    fun remove(key: String) = anyAccessibility.remove(key)

    fun write(
        key: String,
        value: String,
    ) {
        try {
            afterFirstUnlock.putString(key, value)
        } catch (_: IllegalStateException) {
            // An item that still has the old accessibility blocks the write until it is migrated.
            migrateAccessibility()
            afterFirstUnlock.putString(key, value)
        }
    }

    /** Earlier versions saved items with the default accessibility, which blocks access whenever the device is locked. */
    fun migrateAccessibility() {
        val query =
            dictionaryOf(
                kSecClass to kSecClassGenericPassword,
                kSecAttrService to serviceRef,
                kSecAttrAccessible to kSecAttrAccessibleWhenUnlocked,
            )
        val update = dictionaryOf(kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlock)
        val status =
            try {
                SecItemUpdate(query, update)
            } finally {
                CFRelease(query)
                CFRelease(update)
            }
        check(status == errSecSuccess || status == errSecItemNotFound) { "Keychain accessibility update failed: $status" }
    }

    // Null callbacks are safe because every key and value outlives the dictionary.
    private fun dictionaryOf(vararg entries: Pair<CFStringRef?, CFTypeRef?>): CFDictionaryRef =
        checkNotNull(CFDictionaryCreateMutable(null, entries.size.toLong(), null, null)).also { dictionary ->
            entries.forEach { (key, value) -> CFDictionarySetValue(dictionary, key, value) }
        }
}
