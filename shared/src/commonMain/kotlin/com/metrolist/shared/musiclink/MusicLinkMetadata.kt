package com.metrolist.shared.musiclink

import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.bestTrackMatch
import com.metrolist.shared.playlistimport.importJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs

/** What the source service says about a linked song, album or artist. An artist's name is its [title]. */
internal data class MusicLinkMetadata(
    val type: MusicLinkType,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationSeconds: Long? = null,
    val isExplicit: Boolean? = null,
) {
    /** Leaves out the credits and edition that YouTube Music often lists differently. */
    val searchQuery: String get() = "${title.withoutCredits()} $artist".trim()

    /** The exact title comes first. A long list of artists can hide the song, so the last query names only the first one. */
    val searchQueries: List<String>
        get() = listOf("$title $artist".trim(), searchQuery, "${title.withoutCredits()} ${artist.substringBefore(", ")}".trim()).distinct()
}

internal fun spotifyLinkMetadata(
    type: MusicLinkType,
    entity: JsonObject,
): MusicLinkMetadata? {
    val title = entity.text("name") ?: entity.text("title") ?: return null
    return when (type) {
        MusicLinkType.SONG -> {
            MusicLinkMetadata(
                type = type,
                title = title,
                artist = (entity["artists"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("name") }.joinToString(", "),
                durationSeconds = entity.number("duration")?.div(MILLIS_PER_SECOND),
                isExplicit = (entity["isExplicit"] as? JsonPrimitive)?.booleanOrNull,
            )
        }

        MusicLinkType.ALBUM -> {
            MusicLinkMetadata(type, title, entity.text("subtitle").orEmpty())
        }

        MusicLinkType.ARTIST, MusicLinkType.PLAYLIST -> {
            MusicLinkMetadata(type, title)
        }
    }
}

/** Reads an iTunes Lookup response. An unknown ID or a wrong storefront returns no results. */
internal fun appleLinkMetadata(
    type: MusicLinkType,
    response: String,
): MusicLinkMetadata? {
    val result =
        (importJson.parseToJsonElement(response).jsonObject["results"] as? JsonArray)
            ?.firstOrNull() as? JsonObject ?: return null
    val artist = result.text("artistName").orEmpty()
    return when (type) {
        MusicLinkType.SONG -> {
            MusicLinkMetadata(
                type = type,
                title = result.text("trackName") ?: return null,
                artist = artist,
                album = result.text("collectionName").orEmpty(),
                durationSeconds = result.number("trackTimeMillis")?.div(MILLIS_PER_SECOND),
                isExplicit = result.text("trackExplicitness")?.let { it == "explicit" },
            )
        }

        MusicLinkType.ALBUM -> {
            MusicLinkMetadata(
                type = type,
                title = result.text("collectionName") ?: return null,
                artist = artist,
                isExplicit = result.text("collectionExplicitness")?.let { it == "explicit" },
            )
        }

        MusicLinkType.ARTIST, MusicLinkType.PLAYLIST -> {
            artist.takeIf(String::isNotEmpty)?.let { MusicLinkMetadata(type, it) }
        }
    }
}

/** Returns the same recording, or null when none of the [candidates] is certain enough to play unasked. */
internal fun MusicLinkMetadata.matchSong(candidates: List<SongItem>): SongItem? {
    if (durationSeconds == null || durationSeconds <= 0) return null
    val track = PlaylistImportManager.CsvTrack(title, artist, null, album = album, durationSeconds = durationSeconds)
    val plainTrack = track.copy(title = title.withoutCredits())
    val songs =
        candidates.filter { (it.duration ?: 0) > 0 }.map { it.copy(title = it.title.withoutTranslation(plainTrack.title)) }
    val sameRating = songs.filter { isExplicit == null || it.isExplicit == isExplicit }
    val match =
        listOf(sameRating, songs).firstNotNullOfOrNull { pool ->
            bestTrackMatch(track, pool)
                ?: bestTrackMatch(
                    track.copy(title = title.withoutCredits(keepPerformers = true)),
                    pool.map { it.copy(title = it.title.withoutCredits(keepPerformers = true)) },
                    allowMissingRemaster = true,
                )
        }
            // Different scripts can hide the artist match. Check the entire pool before accepting a recording.
            ?: if (artist.isBlank()) {
                null
            } else {
                bestTrackMatch(
                    track.copy(artist = ""),
                    songs.filter { song ->
                        song.title.comparable() == title.comparable() && song.duration != null &&
                            song.artists.any { it.name.isNotBlank() } &&
                            artist.hasOtherScript() != song.artists.any { it.name.hasOtherScript() } &&
                            abs(durationSeconds - song.duration) <= LOCALIZED_ARTIST_TOLERANCE_SECONDS
                    },
                    localizedArtist = true,
                )
            }
    return match?.let { song -> candidates.first { it.id == song.id } }
}

internal fun MusicLinkMetadata.matchAlbum(candidates: List<AlbumItem>): AlbumItem? {
    val byArtist =
        candidates
            .filter { artistMatches(it.artists) }
            .sortedByDescending { isExplicit != null && it.isExplicit == isExplicit }
    return byArtist.firstOrNull { it.title.comparable() == title.comparable() }
        ?: byArtist.firstOrNull { it.title.withoutCredits().comparable() == title.withoutCredits().comparable() }
}

internal fun MusicLinkMetadata.matchArtist(candidates: List<ArtistItem>): ArtistItem? =
    candidates.firstOrNull { it.title.comparable() == title.comparable() }

private fun MusicLinkMetadata.artistMatches(artists: List<ArtistTiny>): Boolean {
    val names = artists.map { it.name.comparable() }
    return artist.isEmpty() || artists.joinToString { it.name }.comparable() == artist.comparable() ||
        artist.split(',', '&').any { it.comparable() in names }
}

private fun String.hasOtherScript(): Boolean = any { it.isLetter() && it > LAST_LATIN_LETTER }

private fun String.comparable(): String = lowercase().filter(Char::isLetterOrDigit).ifEmpty { trim().lowercase() }

/** Removes guest credits, soundtrack names and editions, but keeps anything that names another recording. */
private fun String.withoutCredits(keepPerformers: Boolean = false): String {
    var title = trim()
    val retained = mutableListOf<String>()
    while (true) {
        val suffix = trailingQualifier.find(title) ?: break
        if (!creditQualifier.containsMatchIn(suffix.value) || otherRecordingQualifier.containsMatchIn(suffix.value)) break
        val base = title.removeRange(suffix.range).trimEnd()
        if (base.isEmpty()) break
        // Spotify also writes "Iron Man - 2012 - Remaster".
        if (keepPerformers && (guestQualifier.containsMatchIn(suffix.value) || remasterQualifier.containsMatchIn(suffix.value))) {
            retained.add(suffix.value)
            title = base
        } else {
            val stripped = base.replace(trailingYear, "").trimEnd()
            if (stripped.isEmpty()) break
            title = stripped
        }
    }
    return title + retained.asReversed().joinToString("")
}

/** YouTube Music adds a translation to titles in other scripts, as in "告白 - Kokuhaku". */
private fun String.withoutTranslation(original: String): String {
    if (!original.hasOtherScript()) return this
    return titleSeparator
        .findAll(this)
        .firstOrNull { separator ->
            substring(0, separator.range.first).comparable() == original.comparable() &&
                !otherRecordingQualifier.containsMatchIn(substring(separator.range.last))
        }?.let { substring(0, it.range.first) } ?: this
}

private fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)
        ?.contentOrNull
        ?.replace('\u00A0', ' ')
        ?.trim()
        ?.takeIf(String::isNotEmpty)

private fun JsonObject.number(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull

private const val MILLIS_PER_SECOND = 1000L
private const val LOCALIZED_ARTIST_TOLERANCE_SECONDS = 2L
private val trailingQualifier = Regex("""\s+-\s+[^-()\[\]]+$|\s*[(\[][^()\[\]]+[)\]]$""")
private val trailingYear = Regex("""\s+-\s+\d{4}$""")
private val titleSeparator = Regex("""\s+-\s+""")
private const val LAST_LATIN_LETTER = '\u024F'
private val remasterQualifier = Regex("""\bremaster(?:ed)?\b""", RegexOption.IGNORE_CASE)
private val guestQualifier = Regex("""^\W*(?:feat|ft|featuring)\b""", RegexOption.IGNORE_CASE)
private val creditQualifier =
    Regex(
        """^\W*(?:from|feat|ft|featuring)\b|\b(?:remaster(?:ed)?|deluxe|expanded|anniversary|edition|bonus|album version|single|ep)\b""",
        RegexOption.IGNORE_CASE,
    )
private val otherRecordingQualifier =
    Regex("""\b(?:live|acoustic|demo|remix|mix|edit|instrumental|karaoke)\b""", RegexOption.IGNORE_CASE)
