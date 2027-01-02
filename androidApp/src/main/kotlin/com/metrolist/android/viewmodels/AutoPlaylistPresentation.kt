package com.metrolist.android.viewmodels

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.collectionPlayCounts
import com.metrolist.shared.db.entities.CachedAudioEntity
import com.metrolist.shared.db.entities.KIND_CACHE
import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.CollectionMeta
import com.metrolist.shared.model.CollectionSort
import com.metrolist.shared.model.PlaylistSongSort
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.filterForPlaylistSearch
import com.metrolist.shared.model.isReordering
import com.metrolist.shared.model.presentCollection
import com.metrolist.shared.model.sortedForLikedPlaylist
import com.metrolist.shared.model.sortedForPlaylist
import com.metrolist.shared.model.sortedForTopPlaylist
import com.metrolist.shared.playback.mixingQueueOrigin
import com.metrolist.shared.settings.ArtistNameAliases
import com.metrolist.shared.settings.SavedPlaylistCollectionSorting
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.viewmodels.DownloadPlaylistFilterState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal data class AutoPlaylistPresentationInput(
    val type: String,
    val songs: List<SongItem>,
    val metadataRevision: Long,
    val collectionEntries: List<CachedAudioEntity>,
    val query: String,
    val collectionSort: CollectionSort,
    val collectionDirection: SortDirection,
    val playCounts: Map<String, Int>,
    val playlistSort: PlaylistSongSort,
    val playlistDirection: SortDirection,
    val topDirection: SortDirection,
    val reorder: Boolean = false,
    val likedSongRecency: List<String> = emptyList(),
    val playbackValues: Map<String, Long> = emptyMap(),
    val downloadFilter: DownloadPlaylistFilterState = DownloadPlaylistFilterState(),
    val cachedCustomOrder: List<String> = emptyList(),
    val artistAliases: Map<String, String> =
        if ((type == "cached" || type == "downloaded") && collectionSort == CollectionSort.ARTIST) {
            ArtistNameAliases.aliases
        } else {
            emptyMap()
        },
)

internal fun AutoPlaylistPresentationInput.withSongSorting(
    locked: Boolean,
    playbackValues: Map<String, Long>,
): AutoPlaylistPresentationInput =
    copy(
        reorder =
            when (type) {
                "liked" -> playlistSort.isReordering(locked, true)
                "cached" -> collectionSort.isReordering(locked, true)
                else -> false
            },
        playbackValues = playbackValues,
    )

internal suspend fun prepareAutoPlaylistSongs(
    input: AutoPlaylistPresentationInput,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): List<SongItem> =
    withContext(dispatcher) {
        with(input) {
            when (type) {
                "downloaded", "cached" -> {
                    val entries = collectionEntries.associateBy(CachedAudioEntity::songId)
                    val filtered = if (type == "downloaded") downloadFilter.apply(songs) else songs
                    val effectiveSort =
                        if (type == "cached") {
                            collectionSort
                        } else {
                            collectionSort.takeUnless { it == CollectionSort.MANUAL } ?: CollectionSort.NEWEST
                        }
                    filtered.presentCollection(
                        query,
                        effectiveSort,
                        collectionDirection,
                        customOrder = if (type == "cached") cachedCustomOrder else emptyList(),
                        artistAliases = artistAliases,
                    ) { song ->
                        entries[song.id]?.let { entry ->
                            CollectionMeta(
                                timestamp = entry.cachedAt,
                                fileSize = entry.fileSize,
                                lastAccessed = entry.lastAccessedAt,
                                playCount = playCounts[song.id] ?: 0,
                            )
                        }
                    }
                }

                "top100" -> {
                    songs.sortedForTopPlaylist(topDirection).filterForPlaylistSearch(query)
                }

                "liked" -> {
                    val ordered =
                        if (reorder) {
                            songs
                        } else {
                            songs.sortedForLikedPlaylist(
                                playlistSort,
                                playlistDirection,
                                likedSongRecency,
                                playbackValues,
                            )
                        }
                    ordered.filterForPlaylistSearch(query)
                }

                "uploaded", "podcasts", "SE" -> {
                    songs
                        .sortedForPlaylist(playlistSort, playlistDirection, playbackValues = playbackValues)
                        .filterForPlaylistSearch(query)
                }

                else -> {
                    songs.filterForPlaylistSearch(query)
                }
            }
        }
    }

internal data class AutoPlaylistQueue(
    val songs: List<SongItem>,
    val mixingOrigin: String?,
)

internal suspend fun prepareCachedCollectionSongs(
    entries: List<CachedAudioEntity>,
    storedSongs: Map<String, Song>,
    playCounts: Map<String, Int>,
    sorting: SavedPlaylistCollectionSorting,
    customOrder: List<String>,
    artistAliases: Map<String, String> = if (sorting.sort == CollectionSort.ARTIST) ArtistNameAliases.aliases else emptyMap(),
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): AutoPlaylistQueue {
    if (entries.isEmpty()) return AutoPlaylistQueue(emptyList(), null)
    val rawSongs =
        withContext(dispatcher) {
            entries.map { entry -> entry.toSongItem(storedSongs[entry.songId]) }
        }
    val ordered =
        prepareAutoPlaylistSongs(
            AutoPlaylistPresentationInput(
                type = "cached",
                songs = rawSongs,
                metadataRevision = 0L,
                collectionEntries = entries,
                query = "",
                collectionSort = sorting.sort,
                collectionDirection = sorting.direction,
                playCounts = playCounts,
                playlistSort = PlaylistSongSort.ORIGINAL,
                playlistDirection = SortDirection.ASCENDING,
                topDirection = SortDirection.DESCENDING,
                cachedCustomOrder = customOrder,
                artistAliases = artistAliases,
            ),
            dispatcher = dispatcher,
        )
    return AutoPlaylistQueue(ordered, mixingQueueOrigin(BuiltinPlaylist.CACHED.id, ordered, rawSongs))
}

internal suspend fun loadCachedPlaylist(
    database: MusicDatabase,
    settings: Settings = Settings.shared,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    filterEntries: suspend (List<CachedAudioEntity>) -> List<CachedAudioEntity> = { it },
): AutoPlaylistQueue {
    val sorting =
        settings.playlistCollectionSorting(
            "special:cached",
            settings.cachedCollectionSort,
            settings.cachedCollectionSortDirection,
        )
    val customOrder = if (sorting.sort == CollectionSort.MANUAL) settings.cachedSongsOrder() else emptyList()
    val cachedEntries = filterEntries(database.dao().cachedAudioByKind(KIND_CACHE).first())
    if (cachedEntries.isEmpty()) return AutoPlaylistQueue(emptyList(), null)
    val storedSongs =
        withContext(Dispatchers.IO) {
            database.dao().getSongsByIds(cachedEntries.map { it.songId }).associateBy { it.id }
        }
    val playCounts =
        if (sorting.sort == CollectionSort.MOST_PLAYED) {
            database.collectionPlayCounts(cachedEntries.map { it.songId }).first()
        } else {
            emptyMap()
        }
    return prepareCachedCollectionSongs(
        entries = cachedEntries,
        storedSongs = storedSongs,
        playCounts = playCounts,
        sorting = sorting,
        customOrder = customOrder,
        artistAliases = if (sorting.sort == CollectionSort.ARTIST) settings.artistNameAliases else emptyMap(),
        dispatcher = dispatcher,
    )
}
