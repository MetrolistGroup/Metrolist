package com.metrolist.shared.musiclink

import com.metrolist.shared.utils.normalizeMetrolistShareUrl
import io.ktor.http.URLProtocol
import io.ktor.http.Url

enum class MusicLinkType {
    SONG,
    ALBUM,
    ARTIST,
    PLAYLIST,
}

/** A Spotify or Apple Music link that Metrolist can open through YouTube Music. */
sealed interface ExternalMusicLink {
    data class Spotify(
        val type: MusicLinkType,
        val id: String,
    ) : ExternalMusicLink

    /** A share link whose destination is only known after following its redirect. */
    data class SpotifyShort(
        val url: String,
    ) : ExternalMusicLink

    data class AppleMusic(
        val type: MusicLinkType,
        val id: String,
        val storefront: String?,
    ) : ExternalMusicLink
}

private val whitespace = Regex("\\s+")
private val linkMarkers = listOf("spotify", "spoti.fi", "apple.com")
private val spotifyId = Regex("[A-Za-z0-9]{22}")
private val spotifyUri = Regex("spotify:(?:user:[^:]+:)?(track|album|artist|playlist):([A-Za-z0-9]{22})")
private val spotifyShortHosts = setOf("spotify.link", "spotify.app.link", "spoti.fi")
private val appleHosts = setOf("music.apple.com", "geo.music.apple.com", "embed.music.apple.com", "itunes.apple.com")
private val appleStorefront = Regex("[A-Za-z]{2}")
private val appleId = Regex("(?:id)?(\\d+)")

/** Finds the first supported link in [text], which may be a whole share message. */
fun parseExternalMusicLink(text: String): ExternalMusicLink? {
    if (linkMarkers.none { text.contains(it, ignoreCase = true) }) return null
    return text.split(whitespace).firstNotNullOfOrNull { word -> parseLink(cleanLinkWord(word)) }
}

// Sentence punctuation around a link is not part of it, but punctuation inside an explicit
// Markdown or angle-bracket delimiter is, as in <https://spotify.link/AbC123.>.
private fun cleanLinkWord(word: String): String {
    if ("](" in word) {
        val destination = markdownDestination(word.substringAfter("]("))
        // A Markdown destination may itself be angle-delimited, as in [text](<url>).
        return if (destination.length >= 2 && destination.startsWith('<') && destination.endsWith('>')) {
            destination.substring(1, destination.lastIndex)
        } else {
            destination
        }
    }
    if ('<' in word && '>' in word && word.indexOf('<') < word.lastIndexOf('>')) {
        return word.substring(word.indexOf('<') + 1, word.lastIndexOf('>')).trim('<', '>')
    }
    return word.trim('"', '\'', '<', '>', '(', ')', ',', '.', ';', ':', '!', '?', '[', ']', '{', '}', '“', '”', '‘', '’')
}

// The destination ends at the parenthesis that matches the Markdown opening one, so a
// sentence parenthesis after the link stays out and balanced pairs inside the URL stay in.
private fun markdownDestination(target: String): String {
    if (target.startsWith('<')) {
        val end = target.indexOf('>')
        if (end >= 0) return target.substring(0, end + 1)
    }
    var depth = 1
    var index = 0
    while (index < target.length) {
        when (target[index]) {
            '\\' -> index++
            '(' -> depth++
            ')' -> if (--depth == 0) return target.substring(0, index)
        }
        index++
    }
    return if (')' in target) target.substringBeforeLast(')') else target
}

private fun parseLink(word: String): ExternalMusicLink? {
    val link = normalizeMetrolistShareUrl(word)
    spotifyUri.matchEntire(link)?.let { match ->
        val type = spotifyType(match.groupValues[1]) ?: return null
        return ExternalMusicLink.Spotify(type, match.groupValues[2])
    }
    val url = runCatching { Url(if ("://" in link) link else "https://$link") }.getOrNull() ?: return null
    if (url.protocol != URLProtocol.HTTPS && url.protocol != URLProtocol.HTTP) return null
    val host = url.host.lowercase().removePrefix("www.")
    val segments = url.segments.filter(String::isNotEmpty)
    return when (host) {
        "open.spotify.com", "play.spotify.com" -> {
            // The type can follow a locale, "embed" or an owner, as in /intl-de/track/ID and /user/NAME/playlist/ID.
            segments.zipWithNext().firstNotNullOfOrNull { (type, id) ->
                spotifyType(type)?.takeIf { spotifyId.matches(id) }?.let { ExternalMusicLink.Spotify(it, id) }
            }
        }

        in spotifyShortHosts -> {
            if (segments.isEmpty()) null else ExternalMusicLink.SpotifyShort("https://$host${url.encodedPathAndQuery}")
        }

        in appleHosts -> {
            parseAppleLink(segments, songId = url.parameters["i"])
        }

        else -> {
            null
        }
    }
}

private fun spotifyType(value: String): MusicLinkType? =
    when (value) {
        "track" -> MusicLinkType.SONG
        "album" -> MusicLinkType.ALBUM
        "artist" -> MusicLinkType.ARTIST
        "playlist" -> MusicLinkType.PLAYLIST
        else -> null
    }

private fun parseAppleLink(
    segments: List<String>,
    songId: String?,
): ExternalMusicLink? {
    val storefront = segments.firstOrNull()?.takeIf(appleStorefront::matches)?.lowercase()
    val path = if (storefront == null) segments else segments.drop(1)
    val lastSegment = path.drop(1).lastOrNull() ?: return null
    if (path.first() == "playlist") {
        return lastSegment.takeIf { it.startsWith("pl.") }?.let {
            ExternalMusicLink.AppleMusic(MusicLinkType.PLAYLIST, it, storefront)
        }
    }
    // Apple shares a song as its album page plus the song in the "i" parameter.
    val albumSongId = songId?.takeIf { path.first() == "album" && appleId.matches(it) }
    val type =
        when (path.first()) {
            "song", "music-video" -> MusicLinkType.SONG
            "album" -> if (albumSongId == null) MusicLinkType.ALBUM else MusicLinkType.SONG
            "artist" -> MusicLinkType.ARTIST
            else -> return null
        }
    val id = appleId.matchEntire(albumSongId ?: lastSegment)?.groupValues?.get(1) ?: return null
    return ExternalMusicLink.AppleMusic(type, id, storefront)
}
