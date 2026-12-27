package com.metrolist.shared.discord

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
