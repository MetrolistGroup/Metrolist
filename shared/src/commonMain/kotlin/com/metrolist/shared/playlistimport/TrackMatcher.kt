package com.metrolist.shared.playlistimport

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.artworkExplicitness
import com.metrolist.shared.model.isLiveType
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.utils.composeCanonical
import kotlin.math.abs

private const val DURATION_TOLERANCE_SECONDS = 5
private const val DUPLICATE_DURATION_SPREAD_SECONDS = 2L
private val punctuation = Regex("""[^\p{L}\p{M}\p{N}]+""")
private val spaces = Regex("""\s+""")
private val decoration = Regex("""(?i)[(\[]\s*official\s+(?:audio|lyric video|music video|video)\s*[)\]]""")
private val credit =
    Regex("""(?i)[(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^\])]+)[)\]]|\s+(?:feat\.?|ft\.?|featuring)\s+(.+)$""")
private val separator = Regex("""(?i)\s*[,;·/+&]\s*|\s+(?:and|feat\.?|ft\.?|featuring|with|x|vs\.?)\s+""")
private const val NAMED_VERSION = """(?:radio|single|extended|club|mono|stereo|album|original) (?:edit|version|mix)"""
private val edition =
    Regex(
        """\b(?:$NAMED_VERSION|live|unplugged|acoustic|cover|remix|mix|karaoke|instrumental|remaster(?:ed)?|demo|slowed|sped up|""" +
            """edit|version|reverb|re recorded|extended|clean|explicit)\b""",
    )
private val performanceAlbum = Regex("""(?i)\blive\s+(?:at|from|in|on)\b|(?:^|[(\[:–—]|\s-)\s*live\s*(?:[)\]]|$)""")
private val albumEdition = Regex("""\b(?:$NAMED_VERSION|acoustic|unplugged|instrumental|karaoke|remix(?:es)?|remaster(?:ed)?|demo)\b""")

// Keep diacritics and combining marks, including vowels.
private fun key(text: String): String = composeCanonical(text.lowercase()).replace(punctuation, " ").trim()

private class Recording(
    title: String,
    artists: List<String>,
    album: String,
    val duration: Long?,
) {
    val cleanTitle =
        title
            .replace(decoration, " ")
            .replace(credit, " ")
            .replace(punctuation, " ")
            .trim()
    val name = key(cleanTitle)
    private val credits = artists.flatMap { it.split(separator) }.filter(String::isNotBlank)
    val primary = credits.firstOrNull().orEmpty()
    val artist = key(primary)
    private val featured = credit.findAll(title).flatMap { match -> match.groupValues.drop(1).flatMap { it.split(separator) } }
    val guests =
        (credits.drop(1) + featured)
            .map(::key)
            .filter(String::isNotBlank)
            .toSet() - artist
    val albumName = key(album)
    val editions =
        buildSet {
            edition.findAll(name).forEach { add(it.value) }
            // Keep the punctuation that distinguishes "(Live)" from a title like "Long Live".
            if (performanceAlbum.containsMatchIn(album)) add("live")
        }
}

private class Candidate(
    val song: SongItem,
    val sameAlbum: Boolean,
    val albumName: String,
    val durationGap: Long?,
)

private fun Recording.candidate(song: SongItem): Candidate? {
    if (song.isUnavailable || song.id.isBlank() || song.isLocal || song.isPodcast || song.isVideoSong) return null
    val other =
        Recording(
            song.canonicalTitle ?: song.title,
            (song.canonicalArtists ?: song.artists).map { it.name },
            song.album?.name.orEmpty(),
            song.duration,
        )
    if (name != other.name || editions != other.editions) return null
    if (artist.isNotEmpty() && artist != other.artist) return null
    // A missing artist column tells us nothing about other performers on the recording.
    if ((artist.isNotEmpty() || guests.isNotEmpty()) && guests != other.guests) return null
    if (isLiveType(song.musicVideoType) && "live" !in editions) return null
    val gap =
        if (duration != null && duration > 0 && other.duration != null && other.duration > 0) {
            abs(duration - other.duration)
        } else {
            null
        }
    if (gap != null && gap > DURATION_TOLERANCE_SECONDS) return null
    return Candidate(song, albumName.isNotEmpty() && albumName == other.albumName, other.albumName, gap)
}

private val evidence =
    compareByDescending<Candidate> { it.sameAlbum }
        .thenBy { it.durationGap ?: Long.MAX_VALUE }

// Different releases can carry one recording. Compare the full tie before choosing a copy.
private fun Recording.preferredCopy(
    ranked: List<Candidate>,
    cachedOnly: String?,
): Candidate? {
    val best = ranked.first()

    // Even a unique duration winner can be a different version identified only by its album.
    fun albumOnlyVersions(album: String) = albumEdition.findAll(album).map { it.value }.toSet() - editions
    if (!best.sameAlbum && albumOnlyVersions(albumName) != albumOnlyVersions(best.albumName)) return null
    if (ranked.size == 1 || evidence.compare(best, ranked[1]) != 0) return best
    val tied = ranked.takeWhile { evidence.compare(best, it) == 0 }

    // The search accepts "Mira&Rio" as a duet, but one band credit and two solo credits are distinct.
    fun SongItem.creditNames() = (canonicalArtists ?: artists).map { key(it.name) }.sorted()
    val creditedNames = best.song.creditNames()
    val artistIds = mutableMapOf<String, String>()
    val trackNumbers = mutableMapOf<String, Int>()
    var shortest = Long.MAX_VALUE
    var longest = 0L
    for (candidate in tied) {
        val song = candidate.song
        if (song.isUploaded || candidate.albumName.isBlank()) return null
        if (song.creditNames() != creditedNames) return null
        if ((song.artworkExplicitness == true) != (best.song.artworkExplicitness == true)) return null
        val length = song.duration?.takeIf { it > 0 } ?: return null
        shortest = minOf(shortest, length)
        longest = maxOf(longest, length)
        if (longest - shortest > DUPLICATE_DURATION_SPREAD_SECONDS) return null
        song.trackNumber?.takeIf { it > 0 }?.let {
            val previous = trackNumbers.put(candidate.albumName, it)
            if (previous != null && previous != it) return null
        }
        for (credit in song.canonicalArtists ?: song.artists) {
            val id = credit.id?.takeIf(String::isNotBlank) ?: continue
            val previous = artistIds.put(key(credit.name), id)
            if (previous != null && previous != id) return null
        }
    }
    if (tied.all { it.albumName == best.albumName } && (albumName.isEmpty() || best.sameAlbum)) return best

    fun hasVersionLabel(album: String) = edition.findAll(album).any { it.value != "live" || "live" in editions }
    if (hasVersionLabel(albumName) || tied.any { hasVersionLabel(it.albumName) }) return null

    // With a source duration, the closest copies can agree across releases. Without it, require
    // a majority on one album as well as the tight duration spread. A cache entry gets no vote.
    val fresh = tied.filterNot { it.song.id == cachedOnly }
    val counts = fresh.groupingBy { it.albumName }.eachCount()
    val majority = fresh.firstOrNull { counts.getValue(it.albumName) > fresh.size / 2 }
    if (best.durationGap != null && best.durationGap <= DUPLICATE_DURATION_SPREAD_SECONDS) return majority ?: best
    return majority?.takeIf { albumName.isEmpty() && duration == null && fresh.size >= 3 }
}

private fun Recording.searchQueries(source: CsvTrack): List<String> {
    val titleAndArtist = "${source.title} ${source.artist}"
    return listOf("$titleAndArtist ${source.album}", titleAndArtist, "$cleanTitle $primary")
        .map { it.trim().replace(spaces, " ") }
        .distinctBy { it.lowercase() }
}

internal suspend fun matchPlaylistTrack(
    source: CsvTrack,
    cached: SongItem?,
    lookup: suspend (String) -> SongItem?,
    search: suspend (String) -> List<SongItem>,
): SongItem? {
    // A missing explicit recording must never be replaced by a similarly named song.
    source.videoId?.let { id ->
        if (id.isBlank()) return null
        return lookup(id)?.takeIf { it.id == id && !it.isUnavailable }
    }
    val titleOnly = source.artist.isBlank()
    // A URL or path can supply a file name in place of a real title.
    if (source.directReference != null && (titleOnly || PlaylistImportManager.isLocalReference(source.directReference))) return null
    val recording = Recording(source.title, listOf(source.artist), source.album, source.durationSeconds)
    if (recording.name.isBlank() || (!titleOnly && recording.artist.isBlank())) return null

    // The persistent cache key can omit duration. A cached result may expose ambiguity,
    // but a fresh search must independently return the selected recording.
    val candidates = mutableMapOf<String, Candidate>()
    if (cached != null) recording.candidate(cached)?.let { candidates[cached.id] = it }
    var cachedOnly = cached?.id
    val queries = recording.searchQueries(source)
    for (query in queries) {
        for (song in search(query)) {
            if (song.id == cachedOnly) {
                candidates.remove(song.id)
                cachedOnly = null
            }
            recording.candidate(song)?.let { candidates[song.id] = it }
        }
        if (candidates.isEmpty()) continue
        // Without a source artist, require one distinct recording across all searches.
        if (titleOnly && (query != queries.last() || candidates.size != 1)) continue
        val ranked = candidates.values.sortedWith(evidence.thenBy { it.song.id == cachedOnly }.thenBy { it.song.id })
        val selected = recording.preferredCopy(ranked, cachedOnly)?.song ?: continue
        if (selected.id != cachedOnly) return selected
    }
    return null
}
