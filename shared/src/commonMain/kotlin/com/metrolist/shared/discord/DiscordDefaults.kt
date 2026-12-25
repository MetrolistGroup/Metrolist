package com.metrolist.shared.discord

import com.metrolist.shared.BuildConfig

expect val platformOs: String

fun resolveDiscordButtonLabel(
    configured: String,
    default: String,
    localized: String,
): String = if (configured.isEmpty() || configured == default) localized else configured

object DiscordDefaults {
    const val YOUTUBE_WATCH_URL = "https://music.youtube.com/watch?v="

    const val BUTTON1_LABEL = "Listen on YouTube Music"
    const val BUTTON1_URL_TEMPLATE = "{song.url}"

    const val BUTTON2_LABEL = "Visit Metrolist"
    private const val PROJECT_URL = "https://github.com/MetrolistGroup/Metrolist"
    const val BUTTON2_URL = PROJECT_URL

    const val STATE_TEMPLATE = "{artist.name}"
    const val DETAILS_TEMPLATE = "{song.name}"
    const val ALBUM_TEMPLATE = "{album.name}"

    internal const val DISCORD_APP_ID = BuildConfig.DISCORD_APP_ID

    /** Discord login needs an application ID supplied at build time. */
    val isConfigured: Boolean = DISCORD_APP_ID.isNotEmpty()
    internal const val API = "https://discord.com/api/v10"
    internal val userAgent = "DiscordBot ($PROJECT_URL, ${BuildConfig.APP_VERSION})"

    const val DISCORD_OAUTH_AUTHORIZE = "https://discord.com/oauth2/authorize"
    const val DISCORD_OAUTH_TOKEN = "$API/oauth2/token"
    const val DISCORD_REDIRECT_URI = "metrolist-auth://discord/callback"

    const val DISCORD_SCOPES = "openid sdk.social_layer_presence"
}
