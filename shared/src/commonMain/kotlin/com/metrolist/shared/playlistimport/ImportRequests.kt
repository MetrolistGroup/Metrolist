package com.metrolist.shared.playlistimport

import kotlinx.serialization.json.Json

/** Desktop browser identity the import sources expect; mobile agents get app redirects instead of data. */
internal const val IMPORT_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

internal val importJson =
    Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

/** Reads one non-blank cookie out of a `name=value; name=value` header. */
internal fun cookieValue(
    cookieHeader: String?,
    name: String,
): String? =
    cookieHeader
        ?.split(';')
        ?.firstNotNullOfOrNull { cookie ->
            cookie
                .trimStart()
                .takeIf { it.startsWith("$name=") }
                ?.substringAfter('=')
                ?.trim()
                ?.takeIf(String::isNotEmpty)
        }
