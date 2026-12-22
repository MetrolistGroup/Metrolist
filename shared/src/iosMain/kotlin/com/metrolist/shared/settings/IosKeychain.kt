package com.metrolist.shared.settings

import com.russhwolf.settings.ExperimentalSettingsApi
import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreFoundation.CFTypeRef
import platform.Foundation.CFBridgingRetain
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
import platform.Security.kSecAttrService

/** Secure storage that throws [IllegalStateException] when it rejects an operation. */
internal interface SecretStore {
    fun read(key: String): String?

    fun write(
        key: String,
        value: String,
    )

    fun remove(key: String)
}

/** Stores secrets that stay readable while the device is locked, once it was unlocked after a restart. */
@OptIn(ExperimentalForeignApi::class, ExperimentalSettingsApi::class, ExperimentalSettingsImplementation::class)
internal class IosKeychain(
    service: String,
) : SecretStore {
    // Retained for the process lifetime because KeychainSettings keeps the raw pointer.
    private val serviceRef: CFTypeRef? = CFBridgingRetain(service)

    // Finds items of any accessibility, so an item that is still locked fails instead of looking absent.
    private val anyAccessibility = KeychainSettings(kSecAttrService to serviceRef)
    private val afterFirstUnlock =
        KeychainSettings(
            kSecAttrService to serviceRef,
            kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlock,
        )

    override fun read(key: String): String? = anyAccessibility.getStringOrNull(key)

    override fun write(
        key: String,
        value: String,
    ) = afterFirstUnlock.putString(key, value)

    override fun remove(key: String) = anyAccessibility.remove(key)
}
