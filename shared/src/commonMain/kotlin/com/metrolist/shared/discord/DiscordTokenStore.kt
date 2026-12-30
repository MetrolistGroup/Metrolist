package com.metrolist.shared.discord

import com.metrolist.shared.settings.Settings

expect object DiscordTokenStore {
    fun storeFull(
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long,
    )

    fun retrieve(): String?

    fun getRefreshToken(): String?

    fun getExpiresAt(): Long

    fun clear()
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
