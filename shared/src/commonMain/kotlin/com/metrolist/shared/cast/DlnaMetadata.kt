package com.metrolist.shared.cast

internal fun dlnaMetadataCandidates(
    mediaUrl: String,
    media: CastMedia,
): List<String> =
    buildList {
        add(dlnaTrackMetadata(mediaUrl, media))
        if (media.durationMs > 0L) add(dlnaTrackMetadata(mediaUrl, media, minimal = true))
        // Some renderers only accept a bare resource or no metadata at all.
        add(dlnaTrackMetadata(mediaUrl, media.copy(durationMs = 0L), minimal = true))
        add("")
    }

internal fun dlnaTrackMetadata(
    mediaUrl: String,
    media: CastMedia,
    minimal: Boolean = false,
): String {
    val mimeType = requireNotNull(media.resource.mimeType).substringBefore(';').trim()
    // Sonos never ends a track with an explicit zero duration, so omit unknown durations.
    val durationAttribute = if (media.durationMs > 0L) " duration=\"${formatDlnaTime(media.durationMs)}\"" else ""
    val sizeAttribute =
        media.resource.contentLengthBytes
            ?.takeIf { it > 0L && !minimal }
            ?.let { " size=\"$it\"" }
            .orEmpty()
    val features = if (minimal) "*" else DLNA_CONTENT_FEATURES
    return buildString {
        append("""<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" """)
        append("""xmlns:dc="http://purl.org/dc/elements/1.1/" """)
        append("""xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="0" restricted="1">""")
        append("<dc:title>${xmlEscape(media.title)}</dc:title>")
        append("<upnp:class>object.item.audioItem.musicTrack</upnp:class>")
        if (!minimal) appendOptionalTrackMetadata(media)
        append("""<res protocolInfo="http-get:*:${xmlEscape(mimeType)}:$features"$sizeAttribute$durationAttribute>""")
        append("${xmlEscape(mediaUrl)}</res></item></DIDL-Lite>")
    }
}

private fun StringBuilder.appendOptionalTrackMetadata(media: CastMedia) {
    media.artist?.takeIf(String::isNotBlank)?.let {
        append("<upnp:artist>${xmlEscape(it)}</upnp:artist>")
    }
    media.album?.takeIf(String::isNotBlank)?.let {
        append("<upnp:album>${xmlEscape(it)}</upnp:album>")
    }
    media.artworkUrl?.takeIf(String::isNotBlank)?.let {
        append("<upnp:albumArtURI>${xmlEscape(it)}</upnp:albumArtURI>")
    }
}

// A cancelled handoff can resume observation after SetAVTransportURI but before Play or Seek finishes.
internal fun CastSessionState.withAcceptedDlnaTrack(
    durationMs: Long,
    mediaGeneration: Long,
): CastSessionState =
    if (connected) {
        CastSessionState(
            connected = true,
            durationMs = durationMs,
            volume = volume,
            mediaGeneration = mediaGeneration,
            movedTo = movedTo,
        )
    } else {
        this
    }

internal fun dlnaTrackDurationMs(
    mediaDurationMs: Long,
    currentMs: Long,
    trackDuration: String?,
    isSamsung: Boolean,
): Long {
    // Samsung TVs can report 0:10 throughout a longer song, even after RelTime passes it.
    if (isSamsung && mediaDurationMs > 0L) return mediaDurationMs
    return trackDuration?.let(::parseDlnaTime)?.takeIf { it > 0L } ?: currentMs
}

internal fun StringBuilder.appendDlnaHeaders(
    durationMs: Long,
    mediaInfoRequested: Boolean,
) {
    append("transferMode.dlna.org: Streaming\r\n")
    append("contentFeatures.dlna.org: $DLNA_CONTENT_FEATURES\r\n")
    if (mediaInfoRequested && durationMs > 0L) append("MediaInfo.sec: SEC_Duration=$durationMs;\r\n")
}

internal fun formatDlnaTime(positionMs: Long): String {
    val totalSeconds = positionMs.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = totalSeconds % 3600L / 60L
    val seconds = totalSeconds % 60L
    return listOf(hours, minutes, seconds).joinToString(":") { it.toString().padStart(2, '0') }
}

internal fun parseDlnaTime(value: String): Long? {
    val parts = value.trim().split(':')
    if (parts.size != 3) return null
    val hours = parts[0].toLongOrNull() ?: return null
    val minutes = parts[1].toLongOrNull()?.takeIf { it in 0..59 } ?: return null
    val seconds = parts[2].substringBefore('.').toLongOrNull()?.takeIf { it in 0..59 } ?: return null
    return (hours * 3600L + minutes * 60L + seconds) * 1000L
}

internal fun xmlEscape(value: String): String =
    buildString(value.length) {
        var index = 0
        while (index < value.length) {
            val char = value[index++]
            when (char) {
                '&' -> {
                    append("&amp;")
                }

                '<' -> {
                    append("&lt;")
                }

                '>' -> {
                    append("&gt;")
                }

                '"' -> {
                    append("&quot;")
                }

                '\'' -> {
                    append("&apos;")
                }

                in '\uD800'..'\uDBFF' -> {
                    if (index < value.length && value[index] in '\uDC00'..'\uDFFF') {
                        append(char).append(value[index++])
                    }
                }

                '\t', '\n', '\r', in '\u0020'..'\uD7FF', in '\uE000'..'\uFFFD' -> {
                    append(char)
                }
            }
        }
    }

private const val DLNA_CONTENT_FEATURES = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
