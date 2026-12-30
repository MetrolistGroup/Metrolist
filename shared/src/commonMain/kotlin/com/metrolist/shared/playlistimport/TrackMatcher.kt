package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.musicvideo.MusicVideoMatcher
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.artworkExplicitness
import com.metrolist.shared.model.isLiveType
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.utils.composeCanonical
import com.metrolist.shared.utils.normalizeForSearch
import kotlin.math.abs

internal const val MAX_SUGGESTIONS = 5
private const val DURATION_TOLERANCE_SECONDS = 5
private const val DUPLICATE_DURATION_SPREAD_SECONDS = 2L
private val punctuation = Regex("""[^\p{L}\p{M}\p{N}]+""")
private val apostrophe = Regex("""([\p{L}\p{M}\p{N}])['’‘ʼ](?=[\p{L}\p{N}])""")
private val featuredRole = Regex("""(?i)\s+(?:feat\.?|ft\.?|featuring|with)\s+""")
private val remasterYear = Regex("""\bin (\d{4})\b""")
private val remasterModifier = Regex("""\b(?:digitally|digital|edition)\b""")
private val spaces = Regex("""\s+""")
private val decoration = Regex("""(?i)[(\[]\s*official\s+(?:audio|lyric video|music video|video)\s*[)\]]""")
private val credit =
    Regex(
        """(?i)[(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^\])]+)[)\]]|""" +
            """\s+(?:feat\.?|ft\.?|featuring)\s+([^\])]+?)(?=$|[)\]]|\s+(?:[(\[]|[-–—]\s))""",
    )
private val separator = Regex("""(?i)\s*[,;·/+&]\s*|\s+(?:and|feat\.?|ft\.?|featuring|with|x|vs\.?)\s+""")
private const val NAMED_VERSION = """(?:radio|single|extended|club|mono|stereo|album|original) (?:edit|version|mix)"""
private val versionMarker =
    Regex(
        """\b(?:$NAMED_VERSION|live|unplugged|acoustic|cover|remix(?:es)?|mix|karaoke|instrumental|remaster(?:ed)?|demo|slowed|sped up|""" +
            """edit|version|reverb|re recorded|extended|clean|explicit)\b""",
    )
private val annotation = Regex("""[(\[][^()\[\]]+[)\]]|(?:\s+-|[:–—])\s*[^()\[\]]+""")
private val versionSeparator = Regex("""[,;]|\s+[-–—/]\s+""")
private val releaseSuffix = Regex(""" (?:super deluxe|deluxe|expanded|special|anniversary)(?: edition)?$""")
private val versionSuffix =
    Regex(
        """\b(?:$NAMED_VERSION|(?:live|unplugged) (?:at|from|in|on) .+|mtv unplugged|""" +
            """(?:acoustic|live|unplugged) sessions?(?: vol(?:ume)? \d+)?|""" +
            """(?:\d{4} )?(?:digital(?:ly)? )?remaster(?:ed)?(?: (?:in )?\d{4})?(?: edition)?|remixes)$""",
    )

// Keep diacritics and combining marks, including vowels.
private fun key(text: String): String = composeCanonical(text.lowercase()).replace(apostrophe, "$1").replace(punctuation, " ").trim()

// One service lists "The Goo Goo Dolls", the other "Goo Goo Dolls".
private fun artistKey(name: String): String = key(name).let { it.removePrefix("the ").ifEmpty { it } }

private data class Version(
    val kind: String,
    val detail: String,
)

private fun version(label: String): Version? {
    val marker = versionMarker.find(label) ?: return null
    val kind =
        when (marker.value) {
            "remastered" -> "remaster"
            "remixes" -> "remix"
            else -> marker.value
        }
    val detail = label.removeRange(marker.range).trim().replace(spaces, " ")
    if (kind != "remaster") return Version(kind, detail)
    val normalized =
        detail
            .replace(remasterModifier, "")
            .trim()
            .replace(spaces, " ")
            .replace(remasterYear, "$1")
    return Version(kind, normalized)
}

private fun annotationVersions(text: String): List<Version> {
    if (!versionSeparator.containsMatchIn(text)) return listOfNotNull(version(key(text)))
    // A comma can separate labels or be part of a venue, as in "Live in Austin, TX, 2011 Remaster".
    val parts = text.split(versionSeparator).map(::key)
    val markers = parts.indices.filter { versionMarker.containsMatchIn(parts[it]) }
    return markers.mapIndexedNotNull { index, marker ->
        val start = if (index == 0) 0 else marker
        val end = markers.getOrElse(index + 1) { parts.size }
        version(parts.subList(start, end).joinToString(" "))
    }
}

private class RecordingName(
    text: String,
    album: Boolean = false,
) {
    val versions = mutableSetOf<Version>()
    val name: String

    init {
        // Identify annotations before normalizing punctuation. "Long Live" and "Acoustic Soul"
        // are ordinary names, while "(Live!)" and a standalone "Live!" album are labels.
        val base =
            text.replace(spaces, " ").replace(annotation) { match ->
                val labels = annotationVersions(match.value)
                if (labels.isEmpty()) return@replace match.value
                versions.addAll(labels)
                " "
            }
        val normalized = key(base)
        val versionText = if (album) normalized.replace(releaseSuffix, "") else normalized
        val suffix =
            if (album && (versionMarker.matches(versionText) || versionText.endsWith(" remix"))) {
                versionText
            } else {
                versionSuffix.find(versionText)?.value?.takeIf { album || it != normalized }
            }
        val label = suffix?.let(::version)
        if (label != null) versions.add(label)
        name =
            when {
                suffix == null || label == null || versionText != normalized -> normalized.ifEmpty { key(text) }
                suffix == normalized -> (label.kind + " " + label.detail).trimEnd()
                else -> normalized.removeSuffix(suffix).trimEnd()
            }
    }
}

private fun String.uncreditedTitle(featured: MutableSet<String>? = null): String =
    replace(spaces, " ").replace(decoration, " ").replace(credit) { match ->
        val bracketed = match.groupValues[1].isNotEmpty()
        val names = match.groupValues[1].ifEmpty { match.groupValues[2] }
        // A guest list can precede another label inside the same annotation.
        val separators = versionSeparator.findAll(names)
        val boundary =
            separators.firstOrNull { delimiter ->
                val start = delimiter.range.last + 1
                val end = versionSeparator.find(names, start)?.range?.first ?: names.length
                val label = key(names.substring(start, end))
                versionMarker.matches(label) || versionSuffix.matches(label)
            }
        if (featured != null) {
            names
                .substring(0, boundary?.range?.first ?: names.length)
                .split(separator)
                .map(::artistKey)
                .filterTo(featured, String::isNotBlank)
        }
        val remaining = boundary?.let { names.substring(it.range.last + 1) }.orEmpty()
        if (bracketed && remaining.isNotEmpty()) " ($remaining) " else " $remaining "
    }

private class Recording(
    title: String,
    artists: List<String>,
    album: String,
    val duration: Long?,
    private val isExplicit: Boolean? = null,
) {
    fun matchesRating(song: SongItem): Boolean = isExplicit == null || song.isExplicit == isExplicit

    private val featured = mutableSetOf<String>()
    private val uncredited = title.uncreditedTitle(featured)
    val cleanTitle = uncredited.replace(punctuation, " ").trim()
    val titleName = RecordingName(uncredited)
    val name = titleName.name
    private val normalizedArtists = artists.map { it.replace(spaces, " ") }
    private val credits = normalizedArtists.flatMap { it.split(separator) }.filter(String::isNotBlank)
    val primary = credits.firstOrNull().orEmpty()
    val artist = artistKey(primary)
    private val splitNames = credits.map(::artistKey).toSet()
    private val performers = splitNames + featured
    val guests = performers - artist
    private val rolesKnown = featured.isNotEmpty() || normalizedArtists.any(featuredRole::containsMatchIn)

    fun matchesPerformers(other: Recording): Boolean {
        // An artist list without explicit guest roles need not be ordered the same on both services.
        // A title can specify a guest even when the source has no lead artist column.
        if (artist.isEmpty()) return guests.isEmpty() || guests == other.guests
        if (performers != other.performers) return false
        return !rolesKnown || artist == other.artist
    }

    // Preserve whole structured names for ties, even when the input also permits "Mira&Rio" as a duet.
    val creditedNames = artists.map(::artistKey).toSet() + (featured - splitNames)
    private val release = RecordingName(album, album = true)
    val albumName = release.name
    private val labels = titleName.versions + release.versions

    // A generic album label (e.g. "Remixes") adds no information to an already named remix.
    val versions =
        labels.filterNotTo(mutableSetOf()) { label ->
            label.detail.isEmpty() && labels.any { it.kind == label.kind && it.detail.isNotEmpty() }
        }
    val live = versions.any { it.kind == "live" }
    val isRemaster = versions.any { it.kind == "remaster" }

    // Only interpret a bare final word as a label when the other title marks it explicitly.
    private fun hasBareLabelOf(other: Recording): Boolean =
        other.titleName.versions.any { label ->
            label.detail.isEmpty() && name == other.name + " " + label.kind && versions + label == other.versions
        }

    fun matchingVersions(
        other: Recording,
        allowMissingRemaster: Boolean,
    ): Set<Version>? =
        when {
            // A standalone link may omit a remaster on one service. Never erase two competing editions.
            allowMissingRemaster && name == other.name &&
                versions.any { it.kind == "remaster" } != other.versions.any { it.kind == "remaster" } &&
                versions.filterNot { it.kind == "remaster" }.toSet() == other.versions.filterNot { it.kind == "remaster" }.toSet() -> {
                versions + other.versions
            }

            name == other.name -> {
                versions.takeIf { it == other.versions }
            }

            hasBareLabelOf(other) -> {
                other.versions
            }

            other.hasBareLabelOf(this) -> {
                versions
            }

            else -> {
                null
            }
        }
}

private class Candidate(
    val song: SongItem,
    val recording: Recording,
    val matchingVersions: Set<Version>?,
    val sameAlbum: Boolean,
    val durationGap: Long?,
    val sameRating: Boolean,
) {
    val albumName = recording.albumName
}

private fun SongItem.recording() =
    Recording(
        canonicalTitle ?: title,
        (canonicalArtists ?: artists).map { it.name },
        album?.name.orEmpty(),
        duration,
    )

private fun CsvTrack.recording() = Recording(title, listOf(artist), album, durationSeconds, isExplicit)

private fun Recording.durationGap(other: Recording): Long? =
    if (duration != null && duration > 0 && other.duration != null && other.duration > 0) {
        abs(duration - other.duration)
    } else {
        null
    }

private fun Recording.candidate(
    song: SongItem,
    allowMissingRemaster: Boolean = false,
): Candidate? {
    if (song.isUnavailable || song.id.isBlank() || song.isLocal || song.isPodcast) return null
    val liveVideo = isLiveType(song.musicVideoType)
    if (song.isVideoSong && !liveVideo) return null
    val other = song.recording()
    val matched = matchingVersions(other, allowMissingRemaster)
    if (matched == null) {
        // Only an album-only edit can still be relevant as a competing recording.
        if (name != other.name || versions.isNotEmpty() || other.titleName.versions.isNotEmpty() || other.live) return null
    }
    if (!matchesPerformers(other)) return null
    if (liveVideo && (!live || matched?.any { it.kind == "live" } != true)) return null
    val gap = durationGap(other)
    if (gap != null && gap > DURATION_TOLERANCE_SECONDS) return null
    return Candidate(
        song,
        other,
        matched,
        matched != null && albumName.isNotEmpty() && albumName == other.albumName,
        gap,
        matchesRating(song),
    )
}

private val evidence =
    compareByDescending<Candidate> { it.sameAlbum }
        .thenByDescending { it.sameRating }
        .thenBy { it.durationGap ?: Long.MAX_VALUE }

private class Suggestion(
    val song: SongItem,
    val sameVersion: Boolean,
    val similarity: Double,
    val samePerformers: Boolean,
    val sameAlbum: Boolean,
    val sameRating: Boolean,
    val durationGap: Long?,
)

private fun Recording.suggestion(song: SongItem): Suggestion? {
    if (song.isUnavailable || song.id.isBlank() || song.isLocal || song.isPodcast) return null
    val liveVideo = isLiveType(song.musicVideoType)
    if (song.isVideoSong && !liveVideo) return null
    val other = song.recording()
    val samePerformers = matchesPerformers(other)
    if (!samePerformers && (artist.isBlank() || artist != other.artist)) return null
    val matched = matchingVersions(other, allowMissingRemaster = false)
    // Only relax title spelling for a known artist. A similar length alone often identifies a different song.
    val similarity =
        when {
            name == other.name || matched != null -> 1.0
            artist.isBlank() || name.length !in 5..120 || other.name.length !in 5..120 -> return null
            else -> MusicVideoMatcher.levenshteinSimilarity(name.normalizeForSearch(), other.name.normalizeForSearch())
        }
    if (similarity < 0.8) return null
    return Suggestion(
        song,
        (matched != null || versions == other.versions) && (!liveVideo || live),
        similarity,
        samePerformers,
        albumName.isNotEmpty() && albumName == other.albumName,
        matchesRating(song),
        durationGap(other),
    )
}

private val suggestionOrder =
    compareByDescending<Suggestion> { it.sameVersion }
        .thenByDescending { it.similarity }
        .thenByDescending { it.samePerformers }
        .thenByDescending { it.durationGap == null || it.durationGap <= DURATION_TOLERANCE_SECONDS }
        .thenByDescending { it.sameAlbum }
        .thenByDescending { it.sameRating }
        .thenBy { it.durationGap ?: Long.MAX_VALUE }

// These alternatives are for manual review only. They never decide the automatic match.
internal fun suggestedRecordings(
    source: CsvTrack,
    songs: List<SongItem>,
): List<SongItem> {
    if (songs.isEmpty() || !source.canSearchByMetadata) return emptyList()
    val recording = source.recording()
    if (recording.name.isBlank() || (source.artist.isNotBlank() && recording.artist.isBlank())) return emptyList()
    return songs
        .mapNotNull { recording.suggestion(it) }
        .sortedWith(suggestionOrder)
        .distinctBy { it.song.id }
        .take(MAX_SUGGESTIONS)
        .map { it.song }
}

// Different releases can carry one recording. Compare the full tie before choosing a copy.
private fun Recording.preferredCopy(
    ranked: List<Candidate>,
    cachedOnly: String?,
    previousId: String? = null,
    checkAll: Boolean = false,
): Candidate? {
    val best = ranked.first()

    // When the source has no version, an equally close album-only edit makes a studio guess unsafe.
    val matched = best.matchingVersions ?: return null
    if (ranked.size == 1 || (!checkAll && evidence.compare(best, ranked[1]) != 0)) return best
    val tied = if (checkAll) ranked else ranked.takeWhile { evidence.compare(best, it) == 0 }

    val creditedNames = best.recording.creditedNames
    val artistIds = mutableMapOf<String, String>()
    val trackNumbers = mutableMapOf<String, Int>()
    var shortest = Long.MAX_VALUE
    var longest = 0L
    for (candidate in tied) {
        val song = candidate.song
        if (song.isUploaded || candidate.albumName.isBlank()) return null
        if (candidate.matchingVersions != matched || candidate.recording.creditedNames != creditedNames) return null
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
            val previous = artistIds.put(artistKey(credit.name), id)
            if (previous != null && previous != id) return null
        }
    }
    if (tied.all { it.albumName == best.albumName } && (albumName.isEmpty() || best.sameAlbum)) return best

    if (matched.isNotEmpty()) return null

    // With a source duration, the closest copies can agree across releases. Without it, require
    // a majority on one album as well as the tight duration spread. A cache entry gets no vote.
    val fresh = tied.filterNot { it.song.id == cachedOnly }
    val counts = fresh.groupingBy { it.albumName }.eachCount()
    val majority = fresh.firstOrNull { counts.getValue(it.albumName) > fresh.size / 2 }
    if (best.durationGap != null &&
        best.durationGap <= DUPLICATE_DURATION_SPREAD_SECONDS
    ) {
        // A supplied album that matches none of the tied releases is evidence against guessing.
        if (albumName.isNotEmpty() && !best.sameAlbum && (majority == null || fresh.size < 3)) return null
        return fresh.firstOrNull { it.song.id == previousId && (albumName.isEmpty() || it.albumName == majority?.albumName) }
            ?: majority ?: best
    }
    return majority?.takeIf { albumName.isEmpty() && duration == null && fresh.size >= 3 }
}

// Look up both spellings accepted by hasBareLabelOf. Only the matcher can decide whether a word like "Live" is a label.
private inline fun forEachTitleKey(
    title: String,
    use: (String) -> Unit,
) {
    val parsed = RecordingName(title.uncreditedTitle())
    use(parsed.name)
    for (label in parsed.versions) {
        if (label.detail.isEmpty()) use(parsed.name + " " + label.kind)
    }
}

// Compare the source with the destination once, without searching YouTube for every source row.
internal fun missingImportSongs(
    tracks: List<CsvTrack>,
    songs: List<SongItem>,
): BooleanArray {
    val ids = songs.mapTo(mutableSetOf()) { it.id }

    val byTitle by lazy {
        val index = mutableMapOf<String, MutableList<SongItem>>()
        for (song in songs) {
            forEachTitleKey(song.canonicalTitle ?: song.title) { key -> index.getOrPut(key) { mutableListOf() }.add(song) }
        }
        index
    }
    return BooleanArray(tracks.size) { index ->
        val track = tracks[index]
        when {
            track.isResolvedLocalReference -> {
                track.directReference !in ids
            }

            track.videoId != null -> {
                track.videoId !in ids
            }

            !track.canSearchByMetadata || track.artist.isBlank() -> {
                true
            }

            else -> {
                val candidates =
                    buildList<SongItem> {
                        forEachTitleKey(track.title) { key -> byTitle[key]?.let { addAll(it) } }
                    }
                candidates.isEmpty() || bestTrackMatch(track, candidates) == null
            }
        }
    }
}

/** Standalone music links already have a result list. Apply the same credit, version and tie checks without searching again. */
internal fun bestTrackMatch(
    source: CsvTrack,
    songs: List<SongItem>,
    allowMissingRemaster: Boolean = false,
    localizedArtist: Boolean = false,
): SongItem? {
    val recording = source.recording()
    if (recording.name.isBlank() || (source.artist.isNotBlank() && recording.artist.isBlank())) return null
    val ranked = songs.mapNotNull { recording.candidate(it, allowMissingRemaster) }.distinctBy { it.song.id }.sortedWith(evidence)
    if (ranked.isEmpty()) return null
    if (source.artist.isBlank() && ranked.size != 1) {
        if (!localizedArtist || ranked.any { it.albumName != ranked.first().albumName }) return null
        // A closer duration alone cannot identify a transliterated artist. Validate every copy.
        return recording.preferredCopy(ranked, cachedOnly = null, checkAll = true)?.song
    }
    return recording.preferredCopy(ranked, cachedOnly = null)?.song
}

/**
 * Whether a song that an earlier import saved for [source] is still the same recording. Continuing an import then needs
 * no search for it. Without both lengths a competing version cannot be ruled out, so only a new search can decide.
 */
internal fun isStoredTrackMatch(
    source: CsvTrack,
    stored: SongItem,
): Boolean {
    if (!source.canSearchByMetadata || source.artist.isBlank()) return false
    val recording = source.recording()
    val candidate = recording.candidate(stored, allowMissingRemaster = true) ?: return false
    return candidate.matchingVersions != null && candidate.sameRating && candidate.durationGap != null &&
        candidate.durationGap <= DUPLICATE_DURATION_SPREAD_SECONDS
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
    if (!source.canSearchByMetadata) return null
    val titleOnly = source.artist.isBlank()
    val recording = source.recording()
    if (recording.name.isBlank() || (!titleOnly && recording.artist.isBlank())) return null

    // The persistent cache key can omit duration. A cached result may expose ambiguity,
    // but a fresh search must independently return the selected recording.
    val candidates = mutableMapOf<String, Candidate>()
    val found = mutableListOf<SongItem>()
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
            found += song
        }
        if (candidates.isEmpty()) continue
        // Without a source artist, require one distinct recording across all searches.
        if (titleOnly && (query != queries.last() || candidates.size != 1)) continue
        val ranked =
            candidates.values.sortedWith(
                evidence.thenBy { it.song.id == cachedOnly }.thenByDescending { it.song.id == cached?.id }.thenBy { it.song.id },
            )
        val selected = recording.preferredCopy(ranked, cachedOnly, cached?.id)?.song ?: continue
        if (selected.id != cachedOnly) return selected
    }
    if (candidates.isNotEmpty()) return null
    return recording.matchMissingRemaster(source, found)
}

internal fun cachedTrackMatch(
    source: CsvTrack,
    songs: List<SongItem>,
): SongItem? = bestTrackMatch(source, songs) ?: source.recording().matchMissingRemaster(source, songs)

// YouTube Music often leaves out a remaster label that the source has. The length must then identify the recording.
private fun Recording.matchMissingRemaster(
    source: CsvTrack,
    found: List<SongItem>,
): SongItem? {
    val length = duration?.takeIf { it > 0 } ?: return null
    if (source.artist.isBlank() || !isRemaster) return null
    val sameLength =
        found.filter { song -> song.duration?.let { it > 0 && abs(length - it) <= DUPLICATE_DURATION_SPREAD_SECONDS } == true }
    return bestTrackMatch(source, sameLength, allowMissingRemaster = true)
}
