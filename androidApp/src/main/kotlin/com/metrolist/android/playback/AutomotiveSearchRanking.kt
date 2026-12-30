package com.metrolist.android.playback

import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.settings.displayTitle
import com.metrolist.shared.utils.containsNormalized
import com.metrolist.shared.utils.normalizeForSearch

internal enum class AutomotiveSearchGroup { TOP, SONGS, ARTISTS, ALBUMS }

internal data class AutomotiveSearchEntry(
    val item: YTItem,
    val group: AutomotiveSearchGroup,
    /** Position in the ranked song list, which is also the queue started from this entry. */
    val songIndex: Int? = null,
)

internal data class AutomotiveSearchRanking(
    val songs: List<SongItem>,
    val entries: List<AutomotiveSearchEntry>,
)

/**
 * Orders typed search results for browsing. Voice search picks one song to play and keeps its own matching.
 * The `remote` lists are in YouTube's relevance order, which separates an original from covers that share its title.
 */
internal fun rankAutomotiveSearch(
    query: String,
    songs: List<SongItem>,
    remoteSongIds: List<String>,
    albums: List<AlbumItem>,
    remoteAlbumIds: List<String>,
    artists: List<ArtistItem>,
    remoteArtistIds: List<String>,
): AutomotiveSearchRanking {
    val matcher = AutomotiveSearchMatcher(query)
    val remoteSongIdSet = remoteSongIds.toSet()
    val artistQuery =
        VoiceSearchMatcher.looksLikeArtistQuery(query, songs.filter { it.id in remoteSongIdSet }.ifEmpty { songs })
    val songTiers = songs.associate { it.id to matcher.songTier(it, artistQuery) }
    val albumTiers = albums.associate { it.id to matcher.albumTier(it, artistQuery) }
    val artistTiers = artists.associate { it.id to matcher.artistTier(it) }
    val rankedSongs = rankByTier(songs, remoteSongIds) { songTiers.getValue(it) }.take(MAX_SONGS)
    val rankedAlbums = rankByTier(albums, remoteAlbumIds) { albumTiers.getValue(it) }
    val rankedArtists = rankByTier(artists, remoteArtistIds) { artistTiers.getValue(it) }

    val leadArtist = rankedArtists.firstOrNull()?.takeIf { artistTiers.getValue(it.id) <= TIER_TITLE }
    val leadAlbum =
        rankedAlbums.firstOrNull {
            // A song's own single would only repeat the song.
            !it.type.equals("Single", ignoreCase = true) && matcher.isNamedAlbum(it)
        }
    val songEntries = rankedSongs.mapIndexed { index, song -> AutomotiveSearchEntry(song, AutomotiveSearchGroup.TOP, index) }
    val leadSongs = songEntries.take(MAX_LEAD_SONGS)
    val songNamed = rankedSongs.firstOrNull()?.let { songTiers.getValue(it.id) <= TIER_TITLE } == true

    fun lead(item: YTItem?) = listOfNotNull(item?.let { AutomotiveSearchEntry(it, AutomotiveSearchGroup.TOP) })

    val top =
        when {
            artistQuery -> lead(leadArtist) + leadSongs + lead(leadAlbum)
            songNamed -> leadSongs.take(1) + lead(leadAlbum) + lead(leadArtist) + leadSongs.drop(1)
            else -> lead(leadAlbum) + lead(leadArtist) + leadSongs
        }
    val otherAlbums =
        rankedAlbums
            .filter { it.id != leadAlbum?.id }
            .take(MAX_ALBUMS)
            .map { AutomotiveSearchEntry(it, AutomotiveSearchGroup.ALBUMS) }
    val otherArtists =
        rankedArtists
            .filter { it.id != leadArtist?.id }
            .take(MAX_ARTISTS)
            .map { AutomotiveSearchEntry(it, AutomotiveSearchGroup.ARTISTS) }
    val collections = if (artistQuery || leadAlbum != null) otherAlbums + otherArtists else otherArtists + otherAlbums
    val entries =
        if (collections.isEmpty() && leadAlbum == null && leadArtist == null) {
            songEntries.map { it.copy(group = AutomotiveSearchGroup.SONGS) }
        } else {
            top + collections + songEntries.drop(MAX_LEAD_SONGS).map { it.copy(group = AutomotiveSearchGroup.SONGS) }
        }
    return AutomotiveSearchRanking(rankedSongs, entries)
}

// Library items YouTube did not return follow its best match, so a saved cover cannot displace the original.
private fun <T : YTItem> rankByTier(
    items: List<T>,
    remoteIds: List<String>,
    tier: (String) -> Int,
): List<T> {
    val positions = remoteIds.withIndex().associate { (index, id) -> id to index }
    return items
        .groupBy { tier(it.id) }
        .toSortedMap()
        .values
        .flatMap { group ->
            val (remote, local) = group.partition { it.id in positions }
            val ordered = remote.sortedBy { positions.getValue(it.id) }
            ordered.take(1) + local + ordered.drop(1)
        }
}

private class AutomotiveSearchMatcher(
    private val query: String,
) {
    private val normalizedQuery = query.normalizeForSearch().trim()
    private val paddedQuery = query.words()
    private val wantsCover = isCoverText(query)

    fun songTier(
        song: SongItem,
        artistQuery: Boolean,
    ): Int =
        workTier(
            titles = listOfNotNull(song.title, song.canonicalTitle, song.customTitle),
            artists = names(song.artists + song.canonicalArtists.orEmpty()) + listOfNotNull(song.customArtist),
            album = song.album?.name,
            artistQuery = artistQuery,
        )

    fun albumTier(
        album: AlbumItem,
        artistQuery: Boolean,
    ): Int = workTier(listOf(album.title), names(album.artists), album = album.title, artistQuery = artistQuery)

    fun isNamedAlbum(album: AlbumItem): Boolean {
        val artists = names(album.artists)
        return isTitleMatch(titleVariants(listOf(album.title)), artists) &&
            !isUnwantedCover(listOf(album.title), artists, album.title)
    }

    fun artistTier(artist: ArtistItem): Int {
        val names = listOf(artist.title, artist.displayTitle).distinct()
        return when {
            names.any { VoiceSearchMatcher.exactNameMatch(it, query) } -> TIER_TITLE_AND_ARTIST
            names.any { VoiceSearchMatcher.artistMatchesQuery(it, query) } -> TIER_TITLE
            !wantsCover && names.any(::isCoverText) -> TIER_OTHER
            names.any(::queryNames) -> TIER_ARTIST
            names.any { it.containsNormalized(normalizedQuery) } -> TIER_PARTIAL
            else -> TIER_OTHER
        }
    }

    private fun workTier(
        titles: List<String>,
        artists: List<String>,
        album: String?,
        artistQuery: Boolean,
    ): Int {
        val variants = titleVariants(titles)
        val byArtist = artists.any { VoiceSearchMatcher.artistMatchesQuery(it, query) }
        val tier =
            when {
                artistQuery && byArtist -> TIER_TITLE_AND_ARTIST
                isTitleMatch(variants, emptyList()) -> TIER_TITLE
                isTitleMatch(variants, artists) -> TIER_TITLE_AND_ARTIST
                byArtist -> TIER_ARTIST
                isPartialMatch(variants, artists) -> TIER_PARTIAL
                else -> TIER_OTHER
            }
        return when {
            !isUnwantedCover(titles, artists, album) -> tier
            tier < TIER_OTHER -> TIER_COVER
            else -> TIER_OTHER_COVER
        }
    }

    private fun isTitleMatch(
        titles: List<String>,
        artists: List<String>,
    ): Boolean = titles.any { VoiceSearchMatcher.score(query, it, artists, stripBrackets = true) >= FULL_TITLE_SCORE }

    private fun isPartialMatch(
        titles: List<String>,
        artists: List<String>,
    ): Boolean =
        titles.any {
            it.containsNormalized(normalizedQuery) ||
                VoiceSearchMatcher.score(query, it, artists, stripBrackets = true) >= VoiceSearchMatcher.STRONG_MATCH_THRESHOLD
        }

    // Covers by a performer named in the query were asked for.
    private fun isUnwantedCover(
        titles: List<String>,
        artists: List<String>,
        album: String?,
    ): Boolean =
        !wantsCover && artists.none(::queryNames) &&
            (
                titles.any { title -> TITLE_QUALIFIER_REGEX.findAll(title).any { isCoverText(it.value) } } ||
                    artists.any(::isCoverText) ||
                    album?.let(TRIBUTE_ALBUM_REGEX::containsMatchIn) == true
            )

    private fun queryNames(name: String): Boolean = name.words().let { it.isNotBlank() && it in paddedQuery }

    private fun names(artists: List<ArtistTiny>): List<String> = artists.flatMap { listOf(it.name, it.displayName) }.distinct()
}

private fun titleVariants(titles: List<String>): List<String> =
    titles.flatMap { listOf(it, it.replace(VERSION_SUFFIX_REGEX, "")) }.filter(String::isNotBlank).distinct()

private fun isCoverText(text: String): Boolean = COVER_REGEX.containsMatchIn(text)

// Surrounding spaces make substring checks match whole words.
private fun String.words(): String = " " + normalizeForSearch().replace(NON_WORD_REGEX, " ").trim() + " "

private const val FULL_TITLE_SCORE = 0.94
private const val MAX_SONGS = 100
private const val MAX_LEAD_SONGS = 3
private const val MAX_ALBUMS = 10
private const val MAX_ARTISTS = 5

private const val TIER_TITLE_AND_ARTIST = 0
private const val TIER_TITLE = 1
private const val TIER_ARTIST = 2
private const val TIER_PARTIAL = 3
private const val TIER_COVER = 4
private const val TIER_OTHER = 5
private const val TIER_OTHER_COVER = 6

private val NON_WORD_REGEX = Regex("""[^\p{L}\p{N}]+""")

// Only qualifiers count, because words such as "cover" also occur in original titles.
private val TITLE_QUALIFIER_REGEX = Regex("""\([^()]*\)|\[[^\[\]]*]|\s[-–|]\s.*$""")
private val VERSION_SUFFIX_REGEX =
    Regex("""\s+-\s+[^-]*\b(remaster(ed)?|version|edit|mix|mono|stereo|live)\b[^-]*$""", RegexOption.IGNORE_CASE)
private val COVER_REGEX =
    Regex(
        """\b(covers?|covered|karaoke|tribute|in the style of|originally performed by|made famous by)\b""" +
            """|кавер|караоке|カバー|カラオケ|歌ってみた|커버|노래방|翻唱""",
        RegexOption.IGNORE_CASE,
    )
private val TRIBUTE_ALBUM_REGEX = Regex("""\b(karaoke|tribute to)\b""", RegexOption.IGNORE_CASE)
