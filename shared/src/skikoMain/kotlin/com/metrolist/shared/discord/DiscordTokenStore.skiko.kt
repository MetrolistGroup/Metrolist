package com.metrolist.shared.discord

import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.MetrolistClock

actual object DiscordTokenStore {
    private const val TAG = "DiscordSvc"

    private val s: Settings get() = Settings.shared

    actual fun storeFull(
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long,
    ) {
        s.storeDiscordTokens(accessToken, refreshToken)
        val expiresAt = (MetrolistClock.nowMs() / 1000L) + expiresInSec
        s.discordExpiresAt = expiresAt
        Logger.d(TAG, "tokenStore: stored")
    }

    actual fun retrieve(): String? = s.discordAccessToken.takeIf { it.isNotEmpty() }

    actual fun getRefreshToken(): String? = s.discordRefreshToken.takeIf { it.isNotEmpty() }

    actual fun getExpiresAt(): Long = s.discordExpiresAt

    actual fun clear() {
        s.storeDiscordTokens("", "")
        s.discordExpiresAt = 0L
        s.discordDeviceVendorId = ""
        s.discordClientUuid = ""
        Logger.d(TAG, "tokenStore: cleared")
    }
}

internal fun Settings.storeDiscordTokens(
    accessToken: String,
    refreshToken: String,
) {
    applyStringBatch(
        mapOf(
            Settings::discordAccessToken.name to accessToken,
            Settings::discordRefreshToken.name to refreshToken,
        ),
    )
}
