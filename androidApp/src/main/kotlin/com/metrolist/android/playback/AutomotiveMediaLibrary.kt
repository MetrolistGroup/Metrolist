package com.metrolist.android.playback

import android.content.Context
import android.os.Bundle
import android.util.LruCache
import androidx.compose.runtime.snapshotFlow
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import com.metrolist.android.R
import com.metrolist.android.constants.MediaSessionConstants
import com.metrolist.android.locale.AppLocale
import com.metrolist.android.viewmodels.loadOrderedCachedSongs
import com.metrolist.shared.api.PlaylistPage
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.auth.hasSupportedYouTubeAuthCookie
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.matchesNormalizedMetadata
import com.metrolist.shared.db.entities.CachedAudioEntity
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.entities.Playlist
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.refreshHistoryPlaylist
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.MUSIC_VIDEO_TYPE_UNSPECIFIED_VIDEO
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.BrowseItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isNonMusicalVideo
import com.metrolist.shared.model.isVideoType
import com.metrolist.shared.model.matchesSongQuery
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.settings.ArtistNameAliases
import com.metrolist.shared.settings.AutomotiveAutoPlaylist
import com.metrolist.shared.settings.AutomotivePinnedPlaylist
import com.metrolist.shared.settings.AutomotivePinnedPlaylistPlaybackMode
import com.metrolist.shared.settings.AutomotivePlaylistSource
import com.metrolist.shared.settings.AutomotiveSongPlaybackMode
import com.metrolist.shared.settings.AutomotiveVoiceSearchNameConflict
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.SongBlockSnapshot
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.settings.displayTitle
import com.metrolist.shared.settings.getAutomotivePinnedPlaylists
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.components.libraryArtwork
import com.metrolist.shared.utils.normalizeForSearch
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import timber.log.Timber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

internal object AutomotiveMediaIds {
    const val ROOT = "auto:root"
    const val HOME = "auto:home"
    const val COLLECTIONS = "auto:collections"
    const val HISTORY = "auto:history"
    const val LIKED = "auto:liked"
    const val DOWNLOADS = "auto:downloads"
    const val TOP = "auto:top"
    const val CACHED = "auto:cached"
    const val UPLOADED = "auto:uploaded"
    const val SONGS = "auto:songs"
    const val ALBUMS = "auto:albums"
    const val ARTISTS = "auto:artists"
    const val PLAYLISTS = "auto:playlists"
    const val YOUTUBE_PLAYLISTS = "auto:youtube-playlists"
    const val PODCASTS = "auto:podcasts"
    const val PINNED_PLAYLISTS = "auto:pinned-playlists"
    const val EXPLORE = "auto:explore"

    private const val SHUFFLE_SUFFIX = "/__shuffle__"

    fun shuffle(parentId: String): String = parentId + SHUFFLE_SUFFIX

    fun shuffleParent(mediaId: String): String? =
        mediaId.takeIf { it.endsWith(SHUFFLE_SUFFIX) }?.removeSuffix(SHUFFLE_SUFFIX)?.takeIf(::supportsShuffle)

    fun supportsShuffle(parentId: String): Boolean =
        parentId == LIKED || parentId == DOWNLOADS ||
            albumId(parentId) != null || localPlaylistId(parentId) != null || youtubePlaylistId(parentId) != null

    private const val BROWSE_SONG_PREFIX = "auto:browse-song:"
    private const val SONG_PREFIX = "auto:song:"
    private const val ALBUM_PREFIX = "auto:album:"
    private const val ARTIST_PREFIX = "auto:artist:"
    private const val LOCAL_PLAYLIST_PREFIX = "auto:playlist:local:"
    private const val YOUTUBE_PLAYLIST_PREFIX = "auto:playlist:youtube:"
    private const val PINNED_LOCAL_PLAYLIST_PREFIX = "auto:pinned:local:"
    private const val PINNED_YOUTUBE_PLAYLIST_PREFIX = "auto:pinned:youtube:"
    private const val PINNED_AUTO_PLAYLIST_PREFIX = "auto:pinned:auto:"
    private const val QUEUE_SONG_PREFIX = "auto:queue:"
    private const val BROWSE_PAGE_PREFIX = "auto:browse-page:"

    /** A YouTube Music browse page (a genre or mood from Explore), with its optional params. */
    fun browsePage(
        browseId: String,
        params: String?,
    ): String = BROWSE_PAGE_PREFIX + encode(browseId) + ":" + encode(params.orEmpty())

    fun browsePage(mediaId: String): Pair<String, String?>? {
        if (!mediaId.startsWith(BROWSE_PAGE_PREFIX)) return null
        val parts = mediaId.removePrefix(BROWSE_PAGE_PREFIX).split(':')
        if (parts.size != 2) return null
        val id = decode(parts[0])?.takeIf(String::isNotEmpty) ?: return null
        return id to decode(parts[1])?.takeIf(String::isNotEmpty)
    }

    data class QueueSong(
        val entryKey: Long,
        val songId: String,
    )

    fun song(id: String): String = SONG_PREFIX + encode(id)

    fun album(id: String): String = ALBUM_PREFIX + encode(id)

    fun artist(id: String): String = ARTIST_PREFIX + encode(id)

    fun localPlaylist(id: String): String = LOCAL_PLAYLIST_PREFIX + encode(id)

    fun youtubePlaylist(id: String): String = YOUTUBE_PLAYLIST_PREFIX + encode(id)

    fun pinnedLocalPlaylist(id: String): String = PINNED_LOCAL_PLAYLIST_PREFIX + encode(id)

    fun pinnedYoutubePlaylist(id: String): String = PINNED_YOUTUBE_PLAYLIST_PREFIX + encode(id)

    fun pinnedAutoPlaylist(id: String): String = PINNED_AUTO_PLAYLIST_PREFIX + encode(id)

    fun queueSong(
        entryKey: Long,
        songId: String,
    ): String = "$QUEUE_SONG_PREFIX$entryKey:${encode(songId)}"

    data class BrowseSong(
        val parentId: String,
        val index: Int,
        val songId: String,
    )

    fun browseSong(
        parentId: String,
        index: Int,
        songId: String,
    ): String = "$BROWSE_SONG_PREFIX${encode(parentId)}:$index:${encode(songId)}"

    fun browseSong(mediaId: String): BrowseSong? {
        if (!mediaId.startsWith(BROWSE_SONG_PREFIX)) return null
        val parts = mediaId.removePrefix(BROWSE_SONG_PREFIX).split(':')
        if (parts.size != 3) return null
        val parent = decode(parts[0])?.takeIf(String::isNotEmpty) ?: return null
        val index = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val song = decode(parts[2])?.takeIf(String::isNotEmpty) ?: return null
        return BrowseSong(parent, index, song)
    }

    fun songId(mediaId: String): String? = browseSong(mediaId)?.songId ?: decodeAfterPrefix(mediaId, SONG_PREFIX)

    fun albumId(mediaId: String): String? = decodeAfterPrefix(mediaId, ALBUM_PREFIX)

    fun artistId(mediaId: String): String? = decodeAfterPrefix(mediaId, ARTIST_PREFIX)

    fun localPlaylistId(mediaId: String): String? = decodeAfterPrefix(mediaId, LOCAL_PLAYLIST_PREFIX)

    fun youtubePlaylistId(mediaId: String): String? = decodeAfterPrefix(mediaId, YOUTUBE_PLAYLIST_PREFIX)

    fun pinnedLocalPlaylistId(mediaId: String): String? = decodeAfterPrefix(mediaId, PINNED_LOCAL_PLAYLIST_PREFIX)

    fun pinnedYoutubePlaylistId(mediaId: String): String? = decodeAfterPrefix(mediaId, PINNED_YOUTUBE_PLAYLIST_PREFIX)

    fun pinnedAutoPlaylistId(mediaId: String): String? = decodeAfterPrefix(mediaId, PINNED_AUTO_PLAYLIST_PREFIX)

    fun queueSong(mediaId: String): QueueSong? {
        if (!mediaId.startsWith(QUEUE_SONG_PREFIX)) return null
        val parts = mediaId.removePrefix(QUEUE_SONG_PREFIX).split(':', limit = 2)
        val entryKey = parts.getOrNull(0)?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val songId = parts.getOrNull(1)?.let(::decode)?.takeIf(String::isNotEmpty) ?: return null
        return QueueSong(entryKey, songId)
    }

    private fun encode(value: String): String =
        Base64
            .getUrlEncoder()
            .withoutPadding()
            .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decodeAfterPrefix(
        value: String,
        prefix: String,
    ): String? {
        if (!value.startsWith(prefix)) return null
        return decode(value.removePrefix(prefix))
    }

    private fun decode(value: String): String? =
        runCatching { String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8) }.getOrNull()
}

internal fun automotiveStoredPlaylistMediaId(playlist: PlaylistEntity): String =
    playlist.browseId
        ?.takeUnless { playlist.isLocal }
        ?.let(AutomotiveMediaIds::youtubePlaylist)
        ?: AutomotiveMediaIds.localPlaylist(playlist.id)

internal fun automotiveQueueIndex(
    mediaId: String,
    entries: List<MusicQueueEntry>,
): Int? {
    val queued = AutomotiveMediaIds.queueSong(mediaId) ?: return null
    return entries.indexOfFirst { it.key == queued.entryKey && it.song.id == queued.songId }.takeIf { it >= 0 }
}

internal object AutomotivePaging {
    fun <T> page(
        items: List<T>,
        page: Int,
        pageSize: Int,
    ): List<T> {
        if (page < 0 || pageSize <= 0) return emptyList()
        val from = page.toLong() * pageSize.toLong()
        if (from >= items.size || from > Int.MAX_VALUE) return emptyList()
        val start = from.toInt()
        val end = minOf(items.size.toLong(), from + pageSize.toLong()).toInt()
        return items.subList(start, end)
    }
}

internal data class AutomotivePinnedPlaylistQueue(
    val title: String,
    val songs: List<SongItem>,
    val shuffle: Boolean,
    val playlistPage: PlaylistPage? = null,
)

internal data class AutomotiveVoiceQueue(
    val songs: List<SongItem>,
    val playlistPage: PlaylistPage? = null,
)

internal data class AutomotiveSongQueue(
    val songs: List<SongItem>,
    val startIndex: Int,
    val playlistPage: PlaylistPage? = null,
    val shuffle: Boolean = false,
    val songPlaybackMode: AutomotiveSongPlaybackMode? = null,
)

internal suspend fun automotiveLikedSongs(
    liked: List<SongItem>,
    signedOut: Boolean,
    loadLegacy: suspend () -> List<SongItem>,
): List<SongItem> = liked.ifEmpty { if (signedOut) loadLegacy() else emptyList() }

internal data class AutomotiveLikedQueueSource(
    val likes: List<SongItem>,
    val account: String,
    val signedOut: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<AutomotiveLikedQueueSource>.withLegacyLikes(loadLegacy: () -> Flow<List<SongItem>>): Flow<AutomotiveLikedQueueSource> =
    flatMapLatest { source ->
        if (source.likes.isEmpty() && source.signedOut) {
            loadLegacy().map { source.copy(likes = it) }
        } else {
            flowOf(source)
        }
    }

internal fun invalidateLikedQueueContexts(
    queues: MutableMap<String, AutomotiveSongQueue>,
    likedContexts: MutableMap<String, AutomotiveSongQueue>,
    previousSource: AutomotiveLikedQueueSource,
    source: AutomotiveLikedQueueSource,
): Boolean {
    if (previousSource == source) return false
    likedContexts.forEach { (id, queue) -> if (queues[id] === queue) queues.remove(id) }
    likedContexts.clear()
    return true
}

internal class AutomotiveLibraryPager(
    private val load: suspend (limit: Int, offset: Int) -> List<SongItem>,
) {
    private val mutex = Mutex()
    private val songs = mutableListOf<SongItem>()
    private var offset = 0
    private var complete = false
    private var identity: List<String>? = null
    private var blocked: SongBlockSnapshot? = null

    suspend fun page(
        page: Int,
        pageSize: Int,
        identity: List<String>,
        blocked: SongBlockSnapshot,
    ): List<SongItem> =
        mutex.withLock {
            if (page < 0 || pageSize <= 0 || page.toLong() * pageSize > Int.MAX_VALUE) return@withLock emptyList()
            if (page == 0 || this.identity != identity || this.blocked != blocked) {
                songs.clear()
                offset = 0
                complete = false
                this.identity = identity
                this.blocked = blocked
            }
            val required = ((page.toLong() + 1) * pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            while (!complete && songs.size < required) {
                val limit = maxOf(100, required - songs.size)
                val batch = load(limit, offset)
                songs += BlockedContent.filterPlayableSongs(batch, blocked)
                offset += batch.size
                complete = batch.size < limit
            }
            AutomotivePaging.page(songs, page, pageSize).toList()
        }
}

internal class AutomotiveMediaLibrary(
    private val context: Context,
    private val database: MusicDatabase,
    private val cachedSongIds: suspend (Set<String>) -> Set<String>,
    private val repository: YouTubeRepository = GlobalYouTubeRepository.instance,
    private val isNetworkConnected: () -> Boolean = { PlaybackNetworkStateStore.current.connected },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val refreshLikes: suspend () -> Boolean = { SongLikeState.refreshLikesFromRemote(force = false) },
) {
    private data class RemotePlaylistState(
        val identity: List<String>,
        var page: PlaylistPage? = null,
    ) {
        val songs: List<SongItem> get() = page?.songs.orEmpty()
        val complete: Boolean get() = page?.hasMore == false
    }

    private val mediaItems =
        object : LruCache<String, MediaItem>(MAX_QUEUE_CONTEXT_SONGS) {
            override fun entryRemoved(
                evicted: Boolean,
                key: String,
                oldValue: MediaItem,
                newValue: MediaItem?,
            ) {
                if (newValue == null) {
                    songQueuesByMediaId.remove(key)
                    songQueueParents.remove(key)
                    likedQueueContexts.remove(key)
                }
            }
        }

    // Kept apart from mediaItems so a long folder's songs cannot evict the folder's title.
    private val folderTitles = LruCache<String, String>(MAX_FOLDER_TITLES)

    private val songQueuesByMediaId = ConcurrentHashMap<String, AutomotiveSongQueue>()
    private val remoteQueueParents = ConcurrentHashMap<String, AutomotiveSongQueue>()
    private val songQueueParents = ConcurrentHashMap<String, String>()
    private val likedQueueContexts = ConcurrentHashMap<String, AutomotiveSongQueue>()
    private val signedOutLocalLibrary: Boolean
        get() = Settings.shared.dataSyncId.isBlank() && !hasSupportedYouTubeAuthCookie(Settings.shared.innerTubeCookie)
    private var cachedLikeSource = likedQueueSource()
    private var cachedIdentity = currentHomeIdentity()

    private fun likedQueueSource() =
        AutomotiveLikedQueueSource(
            SongLikeState.likedSongsFlow.value,
            Settings.shared.likedSongsOrderAccount,
            signedOutLocalLibrary,
        )

    suspend fun refreshLikedSongs() {
        if (!signedOutLocalLibrary && isNetworkConnected()) {
            val _ = refreshLikes()
        }
    }

    suspend fun observeLikedSongs(onChanged: (Int) -> Unit) {
        combine(
            SongLikeState.likedSongsFlow,
            snapshotFlow { Settings.shared.likedSongsOrderAccount to signedOutLocalLibrary },
        ) { liked, identity -> AutomotiveLikedQueueSource(liked, identity.first, identity.second) }
            .withLegacyLikes {
                database.dao().likedSongsByCreateDateAsc().map { legacy -> legacy.map { it.toSongItem() } }
            }.map { source -> source.copy(likes = filterSongs(source.likes)) }
            .distinctUntilChanged()
            .collect { source ->
                invalidateChangedLikeQueues()
                onChanged(source.likes.size + if (source.likes.isNotEmpty()) 1 else 0)
            }
    }

    private fun invalidateChangedLikeQueues() {
        val identity = currentHomeIdentity()
        if (cachedIdentity != identity) {
            cachedIdentity = identity
            remotePlaylists.clear()
            remoteQueueParents.clear()
            songQueuesByMediaId.clear()
            songQueueParents.clear()
            likedQueueContexts.clear()
            mediaItems.evictAll()
            folderTitles.evictAll()
            invalidateSearchResults()
        }
        val source = likedQueueSource()
        if (invalidateLikedQueueContexts(songQueuesByMediaId, likedQueueContexts, cachedLikeSource, source)) {
            invalidateSearchResults()
            cachedLikeSource = source
        }
    }

    private fun invalidateSearchResults() {
        synchronized(searchCacheLock) {
            searchGeneration += 1
            searchResults.clear()
        }
    }

    private data class CachedSearch(
        val songs: List<SongItem>,
        val cachedAtMs: Long,
        val remoteSucceeded: Boolean,
        val generation: Long,
    )

    private val searchCacheLock = Any()
    private var searchGeneration = 0L
    private val searchResults = ConcurrentHashMap<String, CachedSearch>()
    private val remotePlaylists = ConcurrentHashMap<String, RemotePlaylistState>()
    private val remotePlaylistLocks = ConcurrentHashMap<String, Mutex>()
    private val homeLock = Mutex()
    private var homeIdentity: List<String>? = null
    private var homeItems = emptyList<YTItem>()

    // YouTube section title for each Home item, so Android Auto can group the grid into sections.
    private var homeGroupTitles = emptyMap<String, String>()
    private var homeLoadedAtMs = 0L

    private fun currentHomeIdentity() =
        listOf(Settings.shared.dataSyncId, Settings.shared.innerTubeCookie, Settings.shared.contentLanguage, Settings.shared.contentCountry)

    private suspend fun homeChildren(): List<MediaItem> =
        homeLock.withLock {
            val identity = currentHomeIdentity()
            if (homeIdentity != identity) {
                homeIdentity = identity
                homeItems = emptyList()
                homeLoadedAtMs = 0L
            }
            if (isNetworkConnected() && (homeItems.isEmpty() || nowMs() - homeLoadedAtMs >= HOME_CACHE_TTL_MS)) {
                try {
                    val sections = repository.getHomePageData().sections
                    val items =
                        sections
                            .flatMap { it.items }
                            .distinctBy { it.id }
                    if (identity != currentHomeIdentity()) return@withLock emptyList()
                    if (items.isNotEmpty()) {
                        homeItems = items
                        homeGroupTitles =
                            buildMap {
                                sections.forEach { section ->
                                    section.items.forEach { item -> if (item.id !in this) put(item.id, section.title) }
                                }
                            }
                        homeLoadedAtMs = nowMs()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Pinned playlists are local, so Home still has something to play offline.
                    if (homeItems.isEmpty() && Settings.shared.getAutomotivePinnedPlaylists().isEmpty()) throw error
                }
            }
            if (identity != currentHomeIdentity()) return@withLock emptyList()
            // Pinned driving playlists come first on Home, where the driver lands, like Spotify's shortcuts.
            val drivingTitle = context.getString(R.string.android_auto_driving_playlists)
            Settings.shared.getAutomotivePinnedPlaylists().map { pinnedPlaylist(it).withGroupTitle(drivingTitle) } +
            BlockedContent.filterItems(homeItems).mapNotNull { item ->
                val mediaItem = if (item is SongItem) song(item) else browseItem(item)
                mediaItem?.withGroupTitle(homeGroupTitles[item.id])
            }
        }

    // Albums, artists and playlists open as folders in Android Auto, from Home and from search.
    private fun browseItem(item: YTItem): MediaItem? =
        when (item) {
            is AlbumItem -> {
                folder(
                    AutomotiveMediaIds.album(item.id),
                    item.title,
                    MediaMetadata.MEDIA_TYPE_ALBUM,
                    item.thumbnail,
                    item.artists.joinToString { it.displayName },
                )
            }

            is ArtistItem -> {
                folder(AutomotiveMediaIds.artist(item.id), item.title, MediaMetadata.MEDIA_TYPE_ARTIST, item.thumbnail)
            }

            is PlaylistItem -> {
                folder(
                    AutomotiveMediaIds.youtubePlaylist(item.id),
                    item.title,
                    MediaMetadata.MEDIA_TYPE_PLAYLIST,
                    libraryArtwork(item.id, item.thumbnail, item.customThumbnail),
                    item.author,
                )
            }

            else -> {
                null
            }
        }

    private fun MediaItem.withGroupTitle(title: String?): MediaItem {
        if (title.isNullOrBlank()) return this
        val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply {
            putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, title)
        }
        return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    private var exploreItems = emptyList<MediaItem>()
    private var exploreLoadedAtMs = 0L

    // Explore lists YouTube Music's genres and moods, grouped under their section titles, like Spotify's Browse.
    private suspend fun exploreChildren(): List<MediaItem> {
        if (exploreItems.isNotEmpty() && nowMs() - exploreLoadedAtMs < HOME_CACHE_TTL_MS) return exploreItems
        if (!isNetworkConnected()) return exploreItems
        val items =
            try {
                repository
                    .getBrowsePageData(MOODS_AND_GENRES_BROWSE_ID)
                    .sections
                    .flatMap { section ->
                        section.items.filterIsInstance<BrowseItem>().map { genre ->
                            folder(
                                AutomotiveMediaIds.browsePage(genre.id, genre.params),
                                genre.title,
                                childPlayableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                                childBrowsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                                icon = R.drawable.auto_tab_explore,
                            ).withGroupTitle(section.title)
                        }
                    }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Android Auto could not load Explore")
                emptyList()
            }
        if (items.isNotEmpty()) {
            exploreItems = items
            exploreLoadedAtMs = nowMs()
        }
        return exploreItems
    }

    private suspend fun browsePageChildren(
        browseId: String,
        params: String?,
    ): List<MediaItem> {
        if (!isNetworkConnected()) return emptyList()
        return try {
            repository
                .getBrowsePageData(browseId, params)
                .sections
                .flatMap { section ->
                    BlockedContent.filterItems(section.items).mapNotNull { item ->
                        val mediaItem = if (item is SongItem) song(item) else browseItem(item)
                        mediaItem?.withGroupTitle(section.title)
                    }
                }.distinctBy { it.mediaId }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Timber.w(error, "Android Auto could not load a browse page")
            emptyList()
        }
    }

    val rootItem: MediaItem =
        folder(
            mediaId = AutomotiveMediaIds.ROOT,
            title = context.getString(R.string.app_name),
            childPlayableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            childBrowsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_LIST_ITEM,
        )

    // Android Auto shows the root's children as tabs. Ganda Som keeps them fixed, like Spotify:
    // Home, Library, Liked songs and Downloads; everything else lives inside Library.
    fun rootChildren(
        browsableOnly: Boolean = true,
        childLimit: Int = 4,
    ): List<MediaItem> =
        listOf(
            // Spotify's tabs: Home and Recents as cover grids, Explore by genre and mood, and Library as a short list.
            folder(
                AutomotiveMediaIds.HOME,
                context.getString(R.string.home),
                childPlayableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                childBrowsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                icon = R.drawable.auto_tab_home,
            ),
            folder(
                AutomotiveMediaIds.HISTORY,
                context.getString(R.string.gs_auto_recents),
                childPlayableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                icon = R.drawable.auto_tab_recents,
            ),
            folder(
                AutomotiveMediaIds.EXPLORE,
                context.getString(R.string.gs_auto_explore),
                childBrowsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                icon = R.drawable.auto_tab_explore,
            ),
            folder(
                AutomotiveMediaIds.COLLECTIONS,
                context.getString(R.string.library),
                childBrowsableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                icon = R.drawable.auto_tab_library,
            ),
        ).take(childLimit.coerceAtLeast(1))

    fun libraryChildren(): List<MediaItem> {
        // Spotify's Library: a short list with icons for the user's own music, then the app's other lists.
        val main =
            listOf(
                folder(AutomotiveMediaIds.LIKED, context.getString(R.string.liked_songs), icon = R.drawable.auto_lib_liked),
                folder(
                    AutomotiveMediaIds.PLAYLISTS,
                    context.getString(R.string.playlists),
                    MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                    icon = R.drawable.auto_lib_playlists,
                ),
                folder(
                    AutomotiveMediaIds.ARTISTS,
                    context.getString(R.string.artists),
                    MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS,
                    icon = R.drawable.auto_lib_artists,
                ),
                folder(
                    AutomotiveMediaIds.ALBUMS,
                    context.getString(R.string.albums),
                    MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
                    icon = R.drawable.auto_lib_albums,
                ),
                folder(AutomotiveMediaIds.DOWNLOADS, context.getString(R.string.downloads), icon = R.drawable.auto_lib_downloads),
                folder(AutomotiveMediaIds.SONGS, context.getString(R.string.songs), icon = R.drawable.auto_lib_songs),
            )
        val mainIds = main.mapTo(mutableSetOf()) { it.mediaId }
        return main + libraryOthers().filterNot { it.mediaId in mainIds }
    }

    private fun libraryOthers(): List<MediaItem> =
        allRootChildren(browsableOnly = true)
            .filterNot { item -> item.mediaId in TAB_IDS }
            // The user's own collections first, as in Spotify; app-generated lists after them.
            .sortedBy { item -> LIBRARY_ORDER.indexOf(item.mediaId).takeIf { it >= 0 } ?: LIBRARY_ORDER.size }

    private fun allRootChildren(browsableOnly: Boolean): List<MediaItem> {
        val pins = Settings.shared.getAutomotivePinnedPlaylists()
        val pinnedItems =
            if (pins.isEmpty()) {
                emptyList()
            } else if (browsableOnly) {
                listOf(
                    folder(
                        mediaId = AutomotiveMediaIds.PINNED_PLAYLISTS,
                        title = context.getString(R.string.android_auto_driving_playlists),
                        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                        childPlayableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                    ),
                )
            } else {
                pins.map(::pinnedPlaylist)
            }
        return pinnedItems +
            listOf(
                folder(AutomotiveMediaIds.HOME, context.getString(R.string.home)),
                folder(AutomotiveMediaIds.HISTORY, context.getString(R.string.history)),
                folder(AutomotiveMediaIds.LIKED, context.getString(R.string.liked_songs)),
                folder(AutomotiveMediaIds.DOWNLOADS, context.getString(R.string.downloads)),
                folder(AutomotiveMediaIds.TOP, context.getString(R.string.my_top_100)),
                folder(AutomotiveMediaIds.CACHED, context.getString(R.string.cached_playlist)),
                folder(AutomotiveMediaIds.UPLOADED, context.getString(R.string.uploaded_playlist_name)),
                folder(AutomotiveMediaIds.SONGS, context.getString(R.string.songs)),
                folder(AutomotiveMediaIds.ALBUMS, context.getString(R.string.albums), MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
                folder(AutomotiveMediaIds.ARTISTS, context.getString(R.string.artists), MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS),
                folder(AutomotiveMediaIds.PLAYLISTS, context.getString(R.string.playlists), MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                folder(
                    AutomotiveMediaIds.YOUTUBE_PLAYLISTS,
                    context.getString(R.string.youtube_playlists),
                    MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                ),
                folder(AutomotiveMediaIds.PODCASTS, context.getString(R.string.podcasts)),
            )
    }

    suspend fun children(
        parentId: String,
        page: Int,
        pageSize: Int,
        rootBrowsableOnly: Boolean = true,
        rootChildLimit: Int = 4,
    ): List<MediaItem> {
        invalidateChangedLikeQueues()
        if (page < 0 || pageSize <= 0) return emptyList()
        // A large library can evict a folder before the browser opens it. Recover its title
        // while browsing so playback and Shuffle never need to fetch it.
        val identity = cachedIdentity
        val title = mediaItems[parentId]?.mediaMetadata?.title?.toString() ?: folderTitles[parentId] ?: storedFolderTitle(parentId)
        if (title != null && identity == currentHomeIdentity()) folderTitles.put(parentId, title)
        if (parentId == AutomotiveMediaIds.SONGS) {
            return librarySongChildren(page, pageSize)
        }
        if (parentId == AutomotiveMediaIds.ROOT) {
            return AutomotivePaging.page(rootChildren(rootBrowsableOnly, rootChildLimit), page, pageSize)
        }
        // Pins keep the stored playlist ID. Synced playlists browse through their YouTube folder, as in Library, so queues keep paging.
        AutomotiveMediaIds.localPlaylistId(parentId)?.let { playlistId ->
            val libraryId =
                database
                    .dao()
                    .playlist(playlistId)
                    .first()
                    ?.playlist
                    ?.let(::automotiveStoredPlaylistMediaId)
            if (libraryId != null && libraryId != parentId) return children(libraryId, page, pageSize)
        }

        AutomotiveMediaIds.youtubePlaylistId(parentId)?.let { playlistId ->
            return remotePlaylistChildren(playlistId, page, pageSize).also { items ->
                items.forEach { item ->
                    synchronized(mediaItems) {
                        if (mediaItems[item.mediaId] != null) songQueueParents[item.mediaId] = parentId
                    }
                }
            }
        }

        AutomotiveMediaIds.browsePage(parentId)?.let { (browseId, params) ->
            return AutomotivePaging.page(cacheSongQueue(browsePageChildren(browseId, params), parentId), page, pageSize)
        }

        val items =
            when (parentId) {
                AutomotiveMediaIds.COLLECTIONS -> {
                    libraryChildren()
                }

                AutomotiveMediaIds.EXPLORE -> {
                    exploreChildren()
                }

                AutomotiveMediaIds.HOME -> {
                    homeChildren()
                }

                AutomotiveMediaIds.HISTORY -> {
                    database
                        .dao()
                        .events()
                        .first()
                        .distinctBy { it.song.id }
                        .map { it.song.toSongItem() }
                        .let(::filterSongs)
                        .map(::song)
                }

                AutomotiveMediaIds.LIKED -> {
                    autoPlaylistSongs(AutomotiveAutoPlaylist.LIKED).map(::song)
                }

                AutomotiveMediaIds.DOWNLOADS -> {
                    autoPlaylistSongs(AutomotiveAutoPlaylist.DOWNLOADED).map(::song)
                }

                AutomotiveMediaIds.TOP -> {
                    autoPlaylistSongs(AutomotiveAutoPlaylist.TOP).map(::song)
                }

                AutomotiveMediaIds.CACHED -> {
                    autoPlaylistSongs(AutomotiveAutoPlaylist.CACHED).map(::song)
                }

                AutomotiveMediaIds.UPLOADED -> {
                    autoPlaylistSongs(AutomotiveAutoPlaylist.UPLOADED).map(::song)
                }

                AutomotiveMediaIds.ALBUMS -> {
                    val blockedArtistIds = BlockedContent.artistIds()
                    database
                        .dao()
                        .albumsByNameAsc(includeBookmarked = true)
                        .first()
                        .filterNot { album -> album.artists.any { it.id.isNotBlank() && it.id in blockedArtistIds } }
                        .map { album ->
                            folder(
                                mediaId = AutomotiveMediaIds.album(album.id),
                                title = album.title,
                                mediaType = MediaMetadata.MEDIA_TYPE_ALBUM,
                                artwork = album.thumbnailUrl,
                                subtitle = album.artists.joinToString { it.displayName },
                            )
                        }
                }

                AutomotiveMediaIds.ARTISTS -> {
                    val blockedArtistIds = BlockedContent.artistIds()
                    database
                        .dao()
                        .artistsByNameAsc(includeBookmarked = true)
                        .first()
                        .filterNot { it.id.isNotBlank() && it.id in blockedArtistIds }
                        .map { artist ->
                            folder(
                                mediaId = AutomotiveMediaIds.artist(artist.id),
                                title = ArtistNameAliases.resolve(artist.id, artist.title),
                                mediaType = MediaMetadata.MEDIA_TYPE_ARTIST,
                                artwork = artist.thumbnailUrl,
                            )
                        }
                }

                AutomotiveMediaIds.PLAYLISTS -> {
                    database
                        .dao()
                        .playlistsByNameAsc()
                        .first()
                        .mapNotNull { playlist -> storedPlaylistFolder(playlist) }
                }

                AutomotiveMediaIds.YOUTUBE_PLAYLISTS -> {
                    youtubePlaylistFolders()
                }

                AutomotiveMediaIds.PODCASTS -> {
                    autoPlaylistSongs(AutomotiveAutoPlaylist.PODCASTS).map(::song)
                }

                AutomotiveMediaIds.PINNED_PLAYLISTS -> {
                    Settings.shared.getAutomotivePinnedPlaylists().map(::pinnedPlaylist)
                }

                else -> {
                    collectionChildren(
                        parentId,
                        requiredCount = ((page.toLong() + 1L) * pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        refresh = page == 0,
                    )
                }
            }
        val contextualItems = cacheSongQueue(items, parentId, liked = parentId == AutomotiveMediaIds.LIKED)
        val children =
            if (contextualItems.isNotEmpty() && AutomotiveMediaIds.supportsShuffle(parentId)) {
                listOf(shuffleItem(parentId)) + contextualItems
            } else {
                contextualItems
            }
        return AutomotivePaging.page(children, page, pageSize).also { visible ->
            if (children.size > MAX_QUEUE_CONTEXT_SONGS && visible.size <= MAX_QUEUE_CONTEXT_SONGS && identity == currentHomeIdentity()) {
                visible.forEach { if (it.mediaMetadata.isBrowsable == true) cacheMediaItem(it) }
            }
        }
    }

    private suspend fun storedFolderTitle(parentId: String): String? {
        AutomotiveMediaIds.albumId(parentId)?.let {
            return database
                .dao()
                .album(it)
                .first()
                ?.title
        }
        AutomotiveMediaIds.artistId(parentId)?.let { id ->
            return database.dao().getArtistById(id)?.let { ArtistNameAliases.resolve(id, it.name) }
        }
        val id = AutomotiveMediaIds.localPlaylistId(parentId) ?: AutomotiveMediaIds.youtubePlaylistId(parentId) ?: return null
        val playlist = database.dao().findPlaylistEntity(id) ?: return null
        if (automotiveStoredPlaylistMediaId(playlist) != parentId) return null
        return BuiltinPlaylist.fromId(playlist.browseId ?: playlist.id)?.let { getString(it.title) } ?: playlist.name
    }

    private suspend fun youtubePlaylistFolders(): List<MediaItem> {
        if (isNetworkConnected()) {
            val result = repository.getUserPlaylistsResult()
            if (result.complete || result.items.isNotEmpty()) {
                return result.items.filterIsInstance<PlaylistItem>().map { playlist ->
                    folder(
                        mediaId = AutomotiveMediaIds.youtubePlaylist(playlist.id),
                        title = playlist.title,
                        mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                        artwork = libraryArtwork(playlist.id, playlist.thumbnail, playlist.customThumbnail),
                        subtitle = playlist.author,
                    )
                }
            }
        }
        return database
            .dao()
            .playlistsByNameAsc()
            .first()
            .filter { !it.playlist.isLocal && !it.playlist.browseId.isNullOrBlank() && storedBuiltinPlaylist(it) == null }
            .mapNotNull { playlist -> storedPlaylistFolder(playlist) }
    }

    private fun storedBuiltinPlaylist(playlist: Playlist): BuiltinPlaylist? =
        BuiltinPlaylist.fromId(playlist.playlist.browseId ?: playlist.id)

    // Built-in playlists are stored under the name YouTube or the app gave them when they were saved.
    // Liked and downloaded songs have their own root folders and stay out of the list, as in the app library.
    private suspend fun storedPlaylistFolder(playlist: Playlist): MediaItem? {
        val builtin = storedBuiltinPlaylist(playlist)
        if (builtin == BuiltinPlaylist.LIKED || builtin == BuiltinPlaylist.DOWNLOADED) return null
        return folder(
            mediaId = automotiveStoredPlaylistMediaId(playlist.playlist),
            title = builtin?.let { getString(it.title) } ?: playlist.title,
            mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
            artwork = libraryArtwork(playlist.id, playlist.thumbnailUrl, playlist.playlist.customThumbnailUrl),
        )
    }

    private val libraryPager =
        AutomotiveLibraryPager { limit, offset ->
            database
                .dao()
                .songsByNameAsc(limit = limit, offset = offset)
                .first()
                .map { it.toSongItem() }
        }

    private suspend fun librarySongChildren(
        page: Int,
        pageSize: Int,
    ): List<MediaItem> =
        libraryPager.page(page, pageSize, currentHomeIdentity(), BlockedContent.snapshot()).mapIndexed { index, track ->
            val position = (page.toLong() * pageSize + index).toInt()
            val mediaId = AutomotiveMediaIds.browseSong(AutomotiveMediaIds.SONGS, position, track.id)
            song(track).buildUpon().setMediaId(mediaId).build()
        }

    suspend fun item(mediaId: String): MediaItem? {
        invalidateChangedLikeQueues()
        AutomotiveMediaIds.shuffleParent(mediaId)?.let { return shuffleItem(it) }
        if (mediaId == AutomotiveMediaIds.ROOT) return rootItem
        if (mediaId == AutomotiveMediaIds.COLLECTIONS) return folder(mediaId, context.getString(R.string.library))
        mediaItems[mediaId]?.let { item ->
            val artwork = mediaArtworkUri(context, item.mediaMetadata.artworkUri?.toString())
            return item
                .buildUpon()
                .setMediaMetadata(
                    item.mediaMetadata
                        .buildUpon()
                        .setArtworkUri(artwork)
                        .build(),
                ).build()
        }
        allRootChildren(browsableOnly = false).firstOrNull { it.mediaId == mediaId }?.let { return it }
        allRootChildren(browsableOnly = true).firstOrNull { it.mediaId == mediaId }?.let { return it }
        // Browsers can restore a subscription after the service's item cache has been lost.
        val parents =
            when {
                AutomotiveMediaIds.albumId(mediaId) != null -> {
                    listOf(AutomotiveMediaIds.ALBUMS)
                }

                AutomotiveMediaIds.artistId(mediaId) != null -> {
                    listOf(AutomotiveMediaIds.ARTISTS)
                }

                AutomotiveMediaIds.localPlaylistId(mediaId) != null -> {
                    listOf(AutomotiveMediaIds.PLAYLISTS)
                }

                AutomotiveMediaIds.youtubePlaylistId(mediaId) != null -> {
                    listOf(AutomotiveMediaIds.PLAYLISTS, AutomotiveMediaIds.YOUTUBE_PLAYLISTS)
                }

                else -> {
                    emptyList()
                }
            }
        for (parent in parents) {
            children(parent, 0, Int.MAX_VALUE).firstOrNull { it.mediaId == mediaId }?.let { return it }
        }
        return resolveSong(mediaId)?.let(::song)
    }

    // Names a queue started from a browsed folder after that folder, as the app does for a collection it plays.
    fun queueTitle(mediaItem: MediaItem): String? {
        val parent =
            AutomotiveMediaIds.shuffleParent(mediaItem.mediaId)
                ?: AutomotiveMediaIds
                    .browseSong(mediaItem.mediaId)
                    ?.parentId
                    ?.takeUnless { it.startsWith("auto:search:") }
                ?: return null
        return folderTitles[parent]
    }

    suspend fun search(
        query: String,
        page: Int,
        pageSize: Int,
    ): List<MediaItem> = AutomotivePaging.page(searchResults(query), page, pageSize)

    /**
     * Spotify-style search for the car: matching artists, albums and playlists, each under its YouTube Music
     * section title, followed by the playable songs. Cached briefly because Android Auto asks for the count
     * and then for the pages.
     */
    suspend fun searchResults(query: String): List<MediaItem> {
        val key = query.trim().lowercase()
        synchronized(collectionSearchCache) {
            collectionSearchCache[key]?.takeIf { nowMs() - it.first < SEARCH_CACHE_TTL_MS }?.let { return it.second }
        }
        val collections =
            if (!isNetworkConnected()) {
                emptyList()
            } else {
                try {
                    repository
                        .getSearchSummary(query)
                        .summaries
                        .flatMap { summary -> BlockedContent.filterItems(summary.items).map { it to summary.title } }
                        .mapNotNull { (item, title) -> browseItem(item)?.withGroupTitle(title) }
                        .distinctBy { it.mediaId }
                        .take(MAX_SEARCH_COLLECTIONS)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    emptyList()
                }
            }
        val songsTitle = context.getString(R.string.songs)
        val songs = cacheSongQueue(searchSongs(query).map(::song), "auto:search:$query").map { it.withGroupTitle(songsTitle) }
        val results = collections + songs
        synchronized(collectionSearchCache) {
            if (collectionSearchCache.size >= MAX_CACHED_SEARCHES) collectionSearchCache.clear()
            collectionSearchCache[key] = nowMs() to results
        }
        return results
    }

    private val collectionSearchCache = HashMap<String, Pair<Long, List<MediaItem>>>()

    suspend fun searchSongs(
        query: String,
        album: String = "",
        artist: String = "",
    ): List<SongItem> {
        invalidateChangedLikeQueues()
        val trimmed = query.trim()
        val key = trimmed.lowercase()
        if (key.isBlank()) return emptyList()
        val normalized = trimmed.normalizeForSearch().trim()
        if (normalized.isEmpty()) return emptyList()
        val connected = isNetworkConnected()
        val (generation, cached) =
            synchronized(searchCacheLock) {
                val current = searchGeneration
                current to
                    searchResults[key]?.takeIf {
                        it.generation == current &&
                            nowMs() - it.cachedAtMs < SEARCH_CACHE_TTL_MS &&
                            (!connected || it.remoteSucceeded)
                    }
            }
        cached?.let { return rankExactMatches(trimmed, playableSongs(filterSongs(it.songs)), album, artist) }

        val (songs, cachedCandidates, remoteSucceeded) =
            coroutineScope {
                val local =
                    async(Dispatchers.Default) {
                        val dao = database.dao()
                        val exactTitleIds = ArrayList<String>(SEARCH_LIMIT)
                        val titleIds = ArrayList<String>(SEARCH_LIMIT)
                        val metadataIds = ArrayList<String>(SEARCH_LIMIT)
                        for (row in dao.librarySongSearchRows()) {
                            val normalizedTitle = row.title.normalizeForSearch()
                            val normalizedCustomTitle = row.customTitle?.normalizeForSearch()
                            when {
                                normalizedTitle == normalized || normalizedCustomTitle == normalized -> {
                                    if (exactTitleIds.size < SEARCH_LIMIT) exactTitleIds.add(row.id)
                                }

                                normalizedTitle.contains(normalized) || normalizedCustomTitle?.contains(normalized) == true -> {
                                    if (exactTitleIds.size + titleIds.size < SEARCH_LIMIT) titleIds.add(row.id)
                                }

                                exactTitleIds.size + titleIds.size + metadataIds.size < SEARCH_LIMIT &&
                                    row.matchesNormalizedMetadata(normalized) -> {
                                    metadataIds.add(row.id)
                                }
                            }
                            if (exactTitleIds.size >= SEARCH_LIMIT) break
                        }
                        val matchedIds = (exactTitleIds + titleIds + metadataIds).take(SEARCH_LIMIT)
                        val searchSongs =
                            if (matchedIds.isEmpty()) {
                                emptyList()
                            } else {
                                val byId = dao.getSongsByIds(matchedIds).associateBy { it.id }
                                matchedIds.mapNotNull { byId[it]?.toSongItem() }
                            }
                        val matchingCustom =
                            dao
                                .customMetadataCandidates()
                                .first()
                                .groupBy { it.id }
                                .mapNotNull { (id, rows) ->
                                    val candidate = rows.first()
                                    val item =
                                        SongItem(
                                            id = id,
                                            title = candidate.title,
                                            thumbnail = null,
                                            artists =
                                                rows.mapNotNull { r ->
                                                    r.artistName?.let { ArtistTiny(null, it) }
                                                },
                                            album = candidate.albumName?.let { AlbumTiny(null, it) },
                                            customTitle = candidate.customTitle,
                                            customArtist = candidate.customArtist,
                                        )
                                    val title = item.customTitle?.takeIf(String::isNotBlank) ?: item.title
                                    val artists = item.artists.map { it.name } + listOfNotNull(item.customArtist)
                                    val displayedArtistNames =
                                        item.customArtist?.takeIf(String::isNotBlank)?.let(::listOf)
                                            ?: item.artists.map { it.name }
                                    val exactTitleMatch =
                                        VoiceSearchMatcher.exactNameMatch(title, trimmed) ||
                                            VoiceSearchMatcher.exactNameMatch(item.title, trimmed)
                                    val exactArtistMatch =
                                        artists.any { VoiceSearchMatcher.exactNameMatch(it, trimmed) } ||
                                            item.artists.any {
                                                VoiceSearchMatcher.exactNameMatch(it.displayName, trimmed)
                                            }
                                    val fuzzyArtistMatch =
                                        item.customArtist?.let { VoiceSearchMatcher.artistMatchesQuery(it, trimmed) } == true ||
                                            item.artists.any { VoiceSearchMatcher.artistMatchesQuery(it.name, trimmed) }
                                    val compoundMatch =
                                        listOf(title, item.title).any {
                                            VoiceSearchMatcher.matchesExactTitleAndArtist(trimmed, it, artists)
                                        }
                                    val strongTitleScore =
                                        listOf(title, item.title)
                                            .distinct()
                                            .maxOfOrNull {
                                                VoiceSearchMatcher.score(trimmed, it, displayedArtistNames, stripBrackets = true)
                                            } ?: 0.0
                                    val matched =
                                        compoundMatch ||
                                            item.matchesSongQuery(trimmed) ||
                                            exactTitleMatch ||
                                            exactArtistMatch ||
                                            fuzzyArtistMatch ||
                                            strongTitleMatch(trimmed, title, artists) ||
                                            strongTitleScore >= VoiceSearchMatcher.STRONG_MATCH_THRESHOLD
                                    id
                                        .takeIf { matched }
                                        ?.let {
                                            Triple(
                                                it,
                                                when {
                                                    compoundMatch -> 2
                                                    exactTitleMatch -> 3
                                                    exactArtistMatch -> 1
                                                    else -> 0
                                                },
                                                strongTitleScore,
                                            )
                                        }
                                }
                        val exactTitleCustomIds = matchingCustom.filter { it.second == 3 }.map { it.first }
                        val compoundCustomIds = matchingCustom.filter { it.second == 2 }.map { it.first }
                        val exactArtistCustomIds = matchingCustom.filter { it.second == 1 }.map { it.first }
                        val strongCustomIds =
                            matchingCustom
                                .filter { it.second == 0 && it.third >= VoiceSearchMatcher.STRONG_MATCH_THRESHOLD }
                                .sortedByDescending { it.third }
                                .map { it.first }
                        val strongIdSet = strongCustomIds.toSet()
                        val otherCustomIds =
                            matchingCustom.filter { it.second == 0 && it.first !in strongIdSet }.map { it.first }
                        val rawCustomCandidates = mutableListOf<SongItem>()
                        val rawCustomCandidateIds = hashSetOf<String>()
                        val songsCustomMetadata =
                            buildList {
                                suspend fun resolvePlayable(
                                    ids: List<String>,
                                    limit: Int,
                                ): List<SongItem> {
                                    if (ids.isEmpty()) return emptyList()
                                    val result = mutableListOf<SongItem>()
                                    for (chunk in ids.chunked(SEARCH_LIMIT)) {
                                        val songsById = dao.getSongsByIds(chunk).associateBy { it.id }
                                        val filtered = filterSongs(chunk.mapNotNull { songsById[it]?.toSongItem() })
                                        filtered.forEach { song ->
                                            if (rawCustomCandidateIds.add(song.id)) rawCustomCandidates += song
                                        }
                                        if (result.size < limit && size < SEARCH_LIMIT) {
                                            result +=
                                                playableSongs(filtered)
                                                    .take((limit - result.size).coerceAtMost(SEARCH_LIMIT - size))
                                        }
                                    }
                                    return result
                                }

                                val playableTitles = resolvePlayable(exactTitleCustomIds, SEARCH_LIMIT - size)
                                val playableCompounds = resolvePlayable(compoundCustomIds, SEARCH_LIMIT - size)
                                val playableStrong = resolvePlayable(strongCustomIds, SEARCH_LIMIT - size)
                                val compoundReserve = if (playableCompounds.isEmpty()) 0 else 1
                                val strongReserve = if (playableStrong.isEmpty()) 0 else 1
                                val titleSlots =
                                    if (exactArtistCustomIds.isEmpty()) {
                                        (SEARCH_LIMIT - compoundReserve - strongReserve).coerceAtLeast(1)
                                    } else {
                                        (SEARCH_LIMIT - exactArtistCustomIds.size - compoundReserve - strongReserve).coerceAtLeast(1)
                                    }
                                addAll(playableTitles.take(titleSlots))
                                addAll(playableCompounds.take(compoundReserve))
                                addAll(playableStrong.take(strongReserve))
                                addAll(resolvePlayable(exactArtistCustomIds, SEARCH_LIMIT - size))
                                addAll(playableTitles.drop(titleSlots).take((SEARCH_LIMIT - size).coerceAtLeast(0)))
                                addAll(playableCompounds.drop(compoundReserve).take((SEARCH_LIMIT - size).coerceAtLeast(0)))
                                addAll(playableStrong.drop(strongReserve).take((SEARCH_LIMIT - size).coerceAtLeast(0)))
                                addAll(resolvePlayable(otherCustomIds, SEARCH_LIMIT - size))
                            }
                        val likedSource =
                            automotiveLikedSongs(
                                liked = SongLikeState.likedSongsFlow.value,
                                signedOut = signedOutLocalLibrary,
                            ) {
                                dao.likedSongsByCreateDateAsc().first().map { it.toSongItem() }
                            }
                        val storedLikedById =
                            dao
                                .getSongsByIds(likedSource.map { it.id })
                                .associateBy { it.id }
                        val likedExplicitIds = likedSource.filter { it.isExplicit }.mapTo(hashSetOf()) { it.id }
                        val likedSongs =
                            likedSource
                                .map { song ->
                                    storedLikedById[song.id]
                                        ?.toSongItem()
                                        ?.let { stored ->
                                            val storedDuration = stored.duration?.takeIf { it > 0L }
                                            val likedDuration = song.duration?.takeIf { it > 0L }
                                            SongMetadataState.apply(
                                                stored.copy(
                                                    duration = storedDuration ?: likedDuration,
                                                    isExplicit = stored.isExplicit || song.isExplicit,
                                                    isUnavailable = song.isUnavailable,
                                                    musicVideoType = song.musicVideoType ?: stored.musicVideoType,
                                                ),
                                            )
                                        }
                                        ?: SongMetadataState.apply(song)
                                }.filter { song ->
                                    val exactMatch =
                                        song.matchesSongQuery(trimmed) ||
                                            VoiceSearchMatcher.exactNameMatch(song.title, trimmed) ||
                                            song.customArtist?.let { VoiceSearchMatcher.exactNameMatch(it, trimmed) } == true
                                    val fuzzyAliasMatch =
                                        song.customArtist?.let { VoiceSearchMatcher.artistMatchesQuery(it, trimmed) } == true
                                    val fuzzyArtistMatch =
                                        (song.artists + song.canonicalArtists.orEmpty())
                                            .any { VoiceSearchMatcher.artistMatchesQuery(it.name, trimmed) }
                                    exactMatch ||
                                        fuzzyAliasMatch ||
                                        fuzzyArtistMatch ||
                                        strongTitleMatch(trimmed, song.title, song.artists.map { it.name })
                                }
                        val localSongs =
                            songsCustomMetadata.map { song ->
                                if (song.id in likedExplicitIds && !song.isExplicit) song.copy(isExplicit = true) else song
                            } + likedSongs + searchSongs
                        val localMerged = mergeDuplicateSongMetadata(localSongs)
                        filterSongs(localMerged).distinctBy { it.id } to (rawCustomCandidates to localMerged)
                    }
                val remote =
                    async {
                        if (!connected) return@async null
                        repository.searchFiltered(trimmed, SearchFilter.SONG, applyContentFilters = false)
                    }
                val page = remote.await()
                val (localFiltered, customCacheData) = local.await()
                val (rawCustomCandidates, localMerged) = customCacheData
                val combinedSongs = localFiltered + page?.items.orEmpty().filterIsInstance<SongItem>()
                val combinedCandidates =
                    filterSongs(mergeDuplicateSongMetadata(combinedSongs + localMerged + rawCustomCandidates))
                        .distinctBy { it.id }
                val combined = rankExactMatches(query.trim(), playableSongs(combinedCandidates), album, artist)
                Triple(combined, combinedCandidates, page?.onlineSearchFailed == false)
            }
        songs.forEach { song(it) }
        synchronized(searchCacheLock) {
            if (searchGeneration == generation) {
                if (searchResults.size >= MAX_CACHED_SEARCHES) {
                    searchResults.keys.firstOrNull()?.let(searchResults::remove)
                }
                searchResults[key] = CachedSearch(cachedCandidates, nowMs(), remoteSucceeded, generation)
            }
        }
        return songs
    }

    private fun cachedSearchCandidates(query: String): List<SongItem> {
        val key = query.trim().lowercase()
        if (key.isBlank()) return emptyList()
        return synchronized(searchCacheLock) {
            val current = searchGeneration
            searchResults[key]
                ?.takeIf {
                    it.generation == current && nowMs() - it.cachedAtMs < SEARCH_CACHE_TTL_MS
                }?.songs
                .orEmpty()
        }
    }

    suspend fun resolveSong(mediaItem: MediaItem): SongItem? {
        val query = mediaItem.requestMetadata.searchQuery?.takeIf { it.isNotBlank() }
        if (query != null) {
            val request = voiceSearchRequest(query, mediaItem.requestMetadata.extras)
            val album = request.album.takeIf { request.focus == VoiceSearchFocus.SONG }.orEmpty()
            val artist = request.artist.takeIf { request.focus == VoiceSearchFocus.SONG }.orEmpty()
            return request.bestMatch(searchSongs(query, album, artist))
        }
        return resolveSong(mediaItem.mediaId)
    }

    suspend fun resolveVoiceSearch(request: VoiceSearchRequest): AutomotiveVoiceQueue {
        if (request.matchQuery.isBlank()) {
            return database
                .dao()
                .songsByNameAsc()
                .first()
                .map { it.toSongItem() }
                .let(::filterSongs)
                .shuffled()
                .let(::AutomotiveVoiceQueue)
        }
        if (request.focus == VoiceSearchFocus.ANY || request.focus == VoiceSearchFocus.PLAYLIST) {
            val collections =
                AutomotiveAutoPlaylist.entries.map { type ->
                    val title =
                        context.getString(
                            when (type) {
                                AutomotiveAutoPlaylist.LIKED -> R.string.liked_songs
                                AutomotiveAutoPlaylist.DOWNLOADED -> R.string.downloads
                                AutomotiveAutoPlaylist.TOP -> R.string.my_top_100
                                AutomotiveAutoPlaylist.CACHED -> R.string.cached_playlist
                                AutomotiveAutoPlaylist.UPLOADED -> R.string.uploaded_playlist_name
                                AutomotiveAutoPlaylist.PODCASTS -> R.string.podcasts
                            },
                        )
                    PlaylistItem(type.id, title, null)
                }
            request.bestMatch(collections)?.let { collection ->
                val songs = autoPlaylistSongs(checkNotNull(AutomotiveAutoPlaylist.fromId(collection.id)))
                if (songs.isNotEmpty()) return AutomotiveVoiceQueue(songs)
            }
            val playlists = database.dao().playlistsByNameAsc().first()
            val match =
                request.bestMatch(
                    playlists.flatMap { playlist ->
                        val builtinTitle = storedBuiltinPlaylist(playlist)?.let { getString(it.title) }
                        listOfNotNull(playlist.title, builtinTitle).distinct().map { PlaylistItem(playlist.id, it, playlist.thumbnailUrl) }
                    },
                )
            val local = playlists.firstOrNull { it.id == match?.id }
            if (local != null) {
                if (!local.playlist.isLocal && local.playlist.browseId != null) {
                    val queue = remoteVoicePlaylist(local.playlist.browseId!!)
                    if (queue.songs.isNotEmpty()) return queue
                }
                val songs =
                    if (local.playlist.isLocal || local.playlist.browseId == null) {
                        database.refreshHistoryPlaylist(local.id)
                        database
                            .dao()
                            .playlistSongs(local.id)
                            .first()
                            .map { it.song.toSongItem() }
                    } else {
                        emptyList()
                    }.let(::filterSongs)
                if (songs.isNotEmpty()) return AutomotiveVoiceQueue(songs)
            }
        }
        var voiceSongs: List<SongItem> = emptyList()
        var artistQuery = false
        if (request.focus == VoiceSearchFocus.SONG || request.focus == VoiceSearchFocus.ANY) {
            val localSongs =
                database
                    .dao()
                    .songsByNameAsc()
                    .first()
                    .map { it.toSongItem() }
                    .let(::filterSongs)
            if (request.focus == VoiceSearchFocus.SONG) {
                request
                    .bestMatch(localSongs)
                    ?.takeIf { song ->
                        VoiceSearchMatcher.score(request.matchQuery, song.title, stripBrackets = true) == 1.0 &&
                            (
                                request.artist.isBlank() ||
                                    song.artists.any { VoiceSearchMatcher.exactNameMatch(it.name, request.artist) }
                            )
                    }?.let { return AutomotiveVoiceQueue(listOf(it)) }
            }
            val albumConstraint = request.album.takeIf { request.focus == VoiceSearchFocus.SONG }.orEmpty()
            val artistConstraint = request.artist.takeIf { request.focus == VoiceSearchFocus.SONG }.orEmpty()
            val searchedSongs =
                if (request.matchQuery.isNotBlank() && request.matchQuery != request.searchQuery) {
                    coroutineScope {
                        val byQuery = async { searchSongs(request.searchQuery, albumConstraint, artistConstraint) }
                        val byTitle = async { searchSongs(request.matchQuery, albumConstraint, artistConstraint) }
                        (byQuery.await() + byTitle.await()).distinctBy { it.id }
                    }
                } else {
                    searchSongs(request.searchQuery, albumConstraint, artistConstraint)
                }
            voiceSongs = filterSongs(mergeDuplicateSongMetadata(localSongs + searchedSongs)).distinctBy { it.id }
            val playableVoiceSongs = playableSongs(voiceSongs)
            val hasExactTitle =
                playableVoiceSongs.any {
                    VoiceSearchMatcher.exactNameMatch(it.title, request.searchQuery) ||
                        it.canonicalTitle?.let { canonicalTitle ->
                            VoiceSearchMatcher.exactNameMatch(canonicalTitle, request.searchQuery)
                        } == true
                }
            if (request.focus == VoiceSearchFocus.ANY) {
                val relevant =
                    mergeDuplicateSongMetadata(
                        localSongs.filter {
                            it.matchesSongQuery(request.searchQuery) ||
                                (it.artists + it.canonicalArtists.orEmpty()).any { a ->
                                    matchesArtistName(a.name, a.displayName, request.searchQuery)
                                }
                        } + searchedSongs,
                    ).distinctBy { it.id }
                val exactCustomArtistMatch =
                    relevant.any { song ->
                        song.customArtist?.let {
                            VoiceSearchMatcher.exactNameMatch(it, request.searchQuery)
                        } == true
                    }
                val exactArtistNameOrAliasMatch =
                    relevant.any { song ->
                        (song.artists + song.canonicalArtists.orEmpty()).any { artist ->
                            matchesArtistName(artist.name, artist.displayName, request.searchQuery)
                        }
                    }
                artistQuery =
                    when (Settings.shared.androidAutoVoiceSearchNameConflict) {
                        AutomotiveVoiceSearchNameConflict.PREFER_SONG -> {
                            !hasExactTitle &&
                                (
                                    exactCustomArtistMatch ||
                                        exactArtistNameOrAliasMatch ||
                                        VoiceSearchMatcher.looksLikeArtistQuery(request.searchQuery, relevant)
                                )
                        }

                        AutomotiveVoiceSearchNameConflict.PREFER_ARTIST -> {
                            // if there is in fact a conflict between exact matches
                            if (hasExactTitle) {
                                exactCustomArtistMatch || exactArtistNameOrAliasMatch
                            } else {
                                exactCustomArtistMatch ||
                                    exactArtistNameOrAliasMatch ||
                                    VoiceSearchMatcher.looksLikeArtistQuery(request.searchQuery, relevant)
                            }
                        }
                    }
            }
            if (!artistQuery) {
                if (
                    request.focus == VoiceSearchFocus.ANY &&
                    Settings.shared.androidAutoVoiceSearchNameConflict == AutomotiveVoiceSearchNameConflict.PREFER_ARTIST &&
                    hasExactTitle
                ) {
                    database
                        .dao()
                        .artistsByNameAsc(includeBookmarked = true)
                        .first()
                        .firstOrNull { artist ->
                            artist.id.isNotBlank() &&
                                artist.id !in BlockedContent.artistIds() &&
                                matchesArtistName(
                                    artist.title,
                                    ArtistNameAliases.resolve(artist.id, artist.title),
                                    request.searchQuery,
                                )
                        }?.let { artist ->
                            val songs =
                                collectionChildren(
                                    AutomotiveMediaIds.artist(artist.id),
                                    Int.MAX_VALUE,
                                    false,
                                    storedFallbackOnEmptyRemote = true,
                                ).mapNotNull(::cachedOrTaggedSong)
                            if (hasPlayableSongs(songs)) return AutomotiveVoiceQueue(songs)
                        }
                    if (isNetworkConnected()) {
                        repository
                            .searchFiltered(request.searchQuery, SearchFilter.ARTIST)
                            .items
                            .filterIsInstance<ArtistItem>()
                            .filter { matchesArtistName(it.title, it.displayTitle, request.searchQuery) }
                            .forEach {
                                val songs = filterSongs(repository.getArtistSongs(it.id))
                                if (songs.isNotEmpty()) return AutomotiveVoiceQueue(songs)
                            }
                    }
                }
                request.bestMatch(playableSongs(voiceSongs))?.let { return AutomotiveVoiceQueue(listOf(it)) }
            }
            if (request.focus == VoiceSearchFocus.SONG) return AutomotiveVoiceQueue(emptyList())
        }
        var exactArtist: ArtistItem? = null
        var exactLibraryArtist: ArtistItem? = null
        if (request.focus == VoiceSearchFocus.ARTIST || request.focus == VoiceSearchFocus.ANY) {
            val blockedArtistIds = BlockedContent.artistIds()
            val artists =
                database
                    .dao()
                    .artistsByNameAsc(includeBookmarked = true)
                    .first()
                    .filterNot { it.id.isNotBlank() && it.id in blockedArtistIds }
                    .map { ArtistItem(it.id, it.title, it.thumbnailUrl) }
            exactLibraryArtist =
                artists.firstOrNull { matchesArtistName(it.title, it.displayTitle, request.searchQuery) }
            if (request.focus == VoiceSearchFocus.ARTIST) {
                exactLibraryArtist
                    ?.let { collectionChildren(AutomotiveMediaIds.artist(it.id), Int.MAX_VALUE, false) }
                    ?.mapNotNull(::cachedOrTaggedSong)
                    ?.takeIf { hasPlayableSongs(it) }
                    ?.let { return AutomotiveVoiceQueue(it) }
                voiceSongs = searchSongs(request.searchQuery)
            }
            val exactArtistSongs =
                (voiceSongs + cachedSearchCandidates(request.searchQuery))
                    .distinctBy { it.id }
            exactArtist = exactVoiceArtist(exactArtistSongs, request.searchQuery)
            val playableExactArtist = exactVoiceArtist(playableSongs(voiceSongs), request.searchQuery)
            val localArtist =
                exactArtist
                    ?: exactLibraryArtist
                    ?: request.bestMatch(artists)
            if (artistQuery || request.focus == VoiceSearchFocus.ARTIST) {
                val exactCustomArtistSongs =
                    voiceSongs.filter { song ->
                        song.customArtist?.let {
                            VoiceSearchMatcher.exactNameMatch(it, request.searchQuery)
                        } == true
                    }
                if (hasPlayableSongs(exactCustomArtistSongs)) return AutomotiveVoiceQueue(exactCustomArtistSongs)
            }
            if (request.focus != VoiceSearchFocus.ARTIST && exactArtist == null && exactLibraryArtist == null) {
                val exactNameSongs = artistSongsFromVoiceResults(voiceSongs, request.searchQuery)
                if (hasPlayableSongs(exactNameSongs)) return AutomotiveVoiceQueue(exactNameSongs)
            }
            val artistCandidates = listOfNotNull(localArtist, exactArtist, exactLibraryArtist).distinctBy { it.id }
            artistCandidates.forEach { artist ->
                val songs =
                    collectionChildren(AutomotiveMediaIds.artist(artist.id), Int.MAX_VALUE, false)
                        .mapNotNull(::cachedOrTaggedSong)
                if (hasPlayableSongs(songs)) return AutomotiveVoiceQueue(songs)
            }
            if ((artistQuery || request.focus == VoiceSearchFocus.ARTIST) && !isNetworkConnected()) {
                val fallbackArtist = playableExactArtist ?: exactArtist ?: exactLibraryArtist
                val songs = artistSongsFromVoiceResults(voiceSongs, request.searchQuery, fallbackArtist)
                if (hasPlayableSongs(songs)) return AutomotiveVoiceQueue(songs)
                val fuzzySongs = fuzzyArtistSongs(voiceSongs, request.searchQuery) { listOfNotNull(it.customArtist) }
                if (fuzzySongs.isNotEmpty()) return AutomotiveVoiceQueue(fuzzySongs)
                if (exactArtist == null && exactLibraryArtist == null) {
                    val canonicalArtistSongs = fuzzyCanonicalArtistSongs(voiceSongs, request.searchQuery)
                    if (canonicalArtistSongs.isNotEmpty()) return AutomotiveVoiceQueue(canonicalArtistSongs)
                }
            }
        }
        val online = isNetworkConnected()
        val fuzzyArtistOnly = artistQuery && exactArtist == null && exactLibraryArtist == null
        var remoteArtistCandidates: List<ArtistItem>? = null
        if (fuzzyArtistOnly && online) {
            remoteArtistCandidates =
                repository
                    .searchFiltered(request.searchQuery, SearchFilter.ARTIST)
                    .items
                    .filterIsInstance<ArtistItem>()
        }
        val shouldTryLocalAlbum =
            request.focus == VoiceSearchFocus.ALBUM ||
                (request.focus == VoiceSearchFocus.ANY && (!artistQuery || !online))
        if (shouldTryLocalAlbum) {
            localAlbumSongs(request)
                .takeIf { hasPlayableSongs(it) }
                ?.let { return AutomotiveVoiceQueue(it) }
        }
        if (!online) {
            if (artistQuery) {
                request.bestMatch(playableSongs(voiceSongs))?.let { return AutomotiveVoiceQueue(listOf(it)) }
            }
            return AutomotiveVoiceQueue(emptyList())
        }
        val filters =
            if (artistQuery) {
                listOf(SearchFilter.ARTIST)
            } else {
                when (request.focus) {
                    VoiceSearchFocus.ARTIST -> listOf(SearchFilter.ARTIST)
                    VoiceSearchFocus.ALBUM -> listOf(SearchFilter.ALBUM)
                    VoiceSearchFocus.PLAYLIST -> listOf(SearchFilter.FEATURED_PLAYLIST, SearchFilter.COMMUNITY_PLAYLIST)
                    else -> listOf(SearchFilter.ARTIST, SearchFilter.ALBUM, SearchFilter.FEATURED_PLAYLIST, SearchFilter.COMMUNITY_PLAYLIST)
                }
            }
        val candidates =
            remoteArtistCandidates ?: filters.flatMap { repository.searchFiltered(request.searchQuery, it).items }
        if (artistQuery || request.focus == VoiceSearchFocus.ARTIST) {
            val remoteArtists = candidates.filterIsInstance<ArtistItem>()
            val exactRemoteArtists =
                remoteArtists.filter { matchesArtistName(it.title, it.displayTitle, request.searchQuery) }
            val exactArtists =
                (listOfNotNull(exactArtist, exactLibraryArtist) + exactRemoteArtists).distinctBy { it.id }
            exactArtists.forEach { artist ->
                val songs = filterSongs(repository.getArtistSongs(artist.id))
                if (songs.isNotEmpty()) return AutomotiveVoiceQueue(songs)
            }
            val songs =
                if (exactArtists.isEmpty()) {
                    artistSongsFromVoiceResults(voiceSongs, request.searchQuery)
                } else {
                    exactArtists
                        .asSequence()
                        .map { artist -> artistSongsFromVoiceResults(voiceSongs, request.searchQuery, artist) }
                        .firstOrNull { it.isNotEmpty() }
                        .orEmpty()
                }
            if (songs.isNotEmpty()) return AutomotiveVoiceQueue(songs)
            val fuzzySongs = fuzzyArtistSongs(voiceSongs, request.searchQuery) { listOfNotNull(it.customArtist) }
            if (fuzzySongs.isNotEmpty()) return AutomotiveVoiceQueue(fuzzySongs)
            val fallbackRemoteArtist =
                if (exactArtists.isEmpty()) {
                    request.bestMatch(remoteArtists)
                } else {
                    null
                }
            fallbackRemoteArtist?.let { artist ->
                val fallbackSongs =
                    filterSongs(repository.getArtistSongs(artist.id))
                        .ifEmpty { artistSongsFromVoiceResults(voiceSongs, request.searchQuery, artist) }
                if (fallbackSongs.isNotEmpty()) return AutomotiveVoiceQueue(fallbackSongs)
            }
            if (exactArtists.isEmpty()) {
                val canonicalArtistSongs = fuzzyCanonicalArtistSongs(voiceSongs, request.searchQuery)
                if (canonicalArtistSongs.isNotEmpty()) return AutomotiveVoiceQueue(canonicalArtistSongs)
            }
            if (request.focus == VoiceSearchFocus.ANY) {
                localAlbumSongs(request).takeIf { hasPlayableSongs(it) }?.let { return AutomotiveVoiceQueue(it) }
            }
            if (artistQuery) {
                request.bestMatch(playableSongs(voiceSongs))?.let { return AutomotiveVoiceQueue(listOf(it)) }
            }
            return AutomotiveVoiceQueue(emptyList())
        }
        return when (val match = request.bestMatch(candidates)) {
            is ArtistItem -> {
                filterSongs(repository.getArtistSongs(match.id))
                    .ifEmpty { filterSongs(repository.startArtistRadio(match.id)) }
            }

            is AlbumItem -> {
                repository.getAlbum(match.id)?.songs.orEmpty()
            }

            is PlaylistItem -> {
                return remoteVoicePlaylist(match.id)
            }

            else -> {
                emptyList()
            }
        }.let(::filterSongs).let(::AutomotiveVoiceQueue)
    }

    private suspend fun localAlbumSongs(request: VoiceSearchRequest): List<SongItem> {
        val albums =
            database
                .dao()
                .albumsByNameAsc(includeBookmarked = true)
                .first()
                .map { AlbumItem(it.id, it.title, it.thumbnailUrl, it.artists.map { artist -> ArtistTiny(artist.id, artist.name) }) }
        val album = request.bestMatch(albums) ?: return emptyList()
        return collectionChildren(AutomotiveMediaIds.album(album.id), Int.MAX_VALUE, false)
            .mapNotNull(::cachedOrTaggedSong)
    }

    private fun matchesArtistName(
        name: String,
        alias: String,
        query: String,
    ): Boolean =
        VoiceSearchMatcher.exactNameMatch(name, query) ||
            VoiceSearchMatcher.exactNameMatch(alias, query)

    private fun canonicalCredits(song: SongItem): List<ArtistTiny> = song.canonicalArtists?.takeIf { it.isNotEmpty() } ?: song.artists

    private fun exactVoiceArtist(
        songs: List<SongItem>,
        query: String,
    ): ArtistItem? =
        songs
            .asSequence()
            .flatMap { canonicalCredits(it).asSequence() }
            .firstNotNullOfOrNull { artist ->
                artist.id
                    ?.takeIf { matchesArtistName(artist.name, artist.displayName, query) }
                    ?.let { ArtistItem(it, artist.name, null) }
            }

    private fun artistSongsFromVoiceResults(
        songs: List<SongItem>,
        query: String,
        matchedArtist: ArtistItem? = null,
    ): List<SongItem> =
        songs.filter { song ->
            val artists =
                if (matchedArtist == null) {
                    song.artists + song.canonicalArtists.orEmpty()
                } else {
                    canonicalCredits(song)
                }
            artists.any { artist ->
                when {
                    matchedArtist == null -> {
                        matchesArtistName(artist.name, artist.displayName, query)
                    }

                    artist.id != null -> {
                        artist.id == matchedArtist.id
                    }

                    else -> {
                        matchesArtistName(artist.name, artist.displayName, matchedArtist.title) ||
                            matchesArtistName(artist.name, artist.displayName, matchedArtist.displayTitle)
                    }
                }
            }
        }

    private suspend fun remoteVoicePlaylist(id: String): AutomotiveVoiceQueue {
        if (!isNetworkConnected()) return AutomotiveVoiceQueue(playlistSongs(id, null).let(::filterSongs))
        val page = repository.getPlaylistPages(id, applyContentFilters = false).first { filterSongs(it.songs).isNotEmpty() || !it.hasMore }
        return AutomotiveVoiceQueue(filterSongs(page.songs), page)
    }

    suspend fun resolvePinnedPlaylist(mediaItem: MediaItem): AutomotivePinnedPlaylistQueue? {
        invalidateChangedLikeQueues()
        val sourceAndId =
            AutomotiveMediaIds.pinnedLocalPlaylistId(mediaItem.mediaId)?.let { AutomotivePlaylistSource.LOCAL to it }
                ?: AutomotiveMediaIds.pinnedYoutubePlaylistId(mediaItem.mediaId)?.let { AutomotivePlaylistSource.YOUTUBE to it }
                ?: AutomotiveMediaIds.pinnedAutoPlaylistId(mediaItem.mediaId)?.let { AutomotivePlaylistSource.AUTO to it }
                ?: return null
        val pinned =
            Settings.shared
                .getAutomotivePinnedPlaylists()
                .firstOrNull { it.source == sourceAndId.first && it.id == sourceAndId.second }
                ?: return null
        val shuffle = Settings.shared.androidAutoPinnedPlaylistPlaybackMode == AutomotivePinnedPlaylistPlaybackMode.SHUFFLE
        val songs =
            when (pinned.source) {
                AutomotivePlaylistSource.LOCAL -> {
                    storedPlaylistSongs(pinned.id, PINNED_PLAYLIST_INITIAL_SONGS, refresh = true)
                }

                AutomotivePlaylistSource.YOUTUBE -> {
                    playlistSongs(pinned.id, PINNED_PLAYLIST_INITIAL_SONGS, refresh = true)
                }

                AutomotivePlaylistSource.AUTO -> {
                    AutomotiveAutoPlaylist.fromId(pinned.id)?.let { autoPlaylistSongs(it) }.orEmpty()
                }
            }.let(::filterSongs)
        val remoteId =
            when (pinned.source) {
                AutomotivePlaylistSource.YOUTUBE -> {
                    pinned.id
                }

                AutomotivePlaylistSource.LOCAL -> {
                    database
                        .dao()
                        .playlist(pinned.id)
                        .first()
                        ?.playlist
                        ?.let(::automotiveStoredPlaylistMediaId)
                        ?.let(AutomotiveMediaIds::youtubePlaylistId)
                }

                AutomotivePlaylistSource.AUTO -> {
                    null
                }
            }
        return AutomotivePinnedPlaylistQueue(
            title = pinnedPlaylistTitle(pinned),
            songs = songs,
            shuffle = shuffle,
            playlistPage =
                remoteId
                    ?.let { remotePlaylists[it.removePrefix("VL")] }
                    ?.takeIf { it.identity == currentHomeIdentity() }
                    ?.page
                    ?.takeIf { isNetworkConnected() && it.hasMore },
        )
    }

    suspend fun resolveAddition(mediaItem: MediaItem): List<SongItem> =
        resolvePinnedPlaylist(mediaItem)?.let { pinned ->
            var page = pinned.playlistPage
            while (page?.hasMore == true) page = repository.continuePlaylistPage(page, applyContentFilters = false)
            page?.songs?.let(::filterSongs) ?: pinned.songs
        } ?: listOfNotNull(resolveSong(mediaItem))

    fun playableItem(song: SongItem): MediaItem = song(song)

    suspend fun resolveSongQueue(
        mediaItem: MediaItem,
        random: Random = Random.Default,
    ): AutomotiveSongQueue? {
        invalidateChangedLikeQueues()
        AutomotiveMediaIds.shuffleParent(mediaItem.mediaId)?.let { parent ->
            val firstSong =
                children(parent, 0, PINNED_PLAYLIST_INITIAL_SONGS)
                    .firstOrNull { AutomotiveMediaIds.songId(it.mediaId) != null } ?: return null
            val queue = resolveSongQueue(firstSong, random) ?: return null
            return queue.copy(startIndex = random.nextInt(queue.songs.size), shuffle = true)
        }
        val selection = AutomotiveMediaIds.browseSong(mediaItem.mediaId)
        if (selection?.parentId == AutomotiveMediaIds.SONGS) {
            val songs =
                database
                    .dao()
                    .songsByNameAsc()
                    .first()
                    .map { it.toSongItem() }
                    .let(::filterSongs)
            val index = songs.indexOfFirst { it.id == selection.songId }.takeIf { it >= 0 } ?: return null
            return AutomotiveSongQueue(songs, index)
        }
        if (selection?.parentId?.startsWith("auto:search:") == true && songQueuesByMediaId[mediaItem.mediaId] == null) {
            val songs = searchSongs(selection.parentId.removePrefix("auto:search:"))
            val index =
                selection.index.takeIf { songs.getOrNull(it)?.id == selection.songId }
                    ?: songs.indexOfFirst { it.id == selection.songId }.takeIf { it >= 0 }
                    ?: return null
            return AutomotiveSongQueue(songs, index)
        }
        val parent = songQueueParents[mediaItem.mediaId] ?: selection?.parentId?.takeUnless { it.startsWith("auto:search:") }
        if (!isNetworkConnected() ||
            (songQueuesByMediaId[mediaItem.mediaId] == null && parent?.let(remoteQueueParents::get) == null)
        ) {
            parent?.let { parent ->
                val remotePlaylist = isNetworkConnected() && AutomotiveMediaIds.youtubePlaylistId(parent) != null
                val pageSize =
                    if (remotePlaylist) {
                        ((selection?.index ?: 0).toLong() + 2)
                            .coerceAtMost(
                                Int.MAX_VALUE.toLong(),
                            ).toInt()
                    } else {
                        Int.MAX_VALUE
                    }
                val selectedId = AutomotiveMediaIds.songId(mediaItem.mediaId)

                suspend fun load(limit: Int): Pair<AutomotiveSongQueue?, List<SongItem>> {
                    val items = children(parent, 0, limit)
                    val remoteQueue = remoteQueueParents[parent].takeIf { remotePlaylist }
                    return remoteQueue to (remoteQueue?.songs ?: items.mapNotNull(::cachedOrTaggedSong))
                }
                var (remoteQueue, songs) = load(pageSize)
                // A changed playlist may move the selected song beyond the original page.
                if (remotePlaylist && songs.none { it.id == selectedId }) {
                    load(Int.MAX_VALUE).let { (queue, loaded) ->
                        remoteQueue = queue
                        songs = loaded
                    }
                }
                if (songs.isEmpty()) return null
                val selectedIndex =
                    AutomotiveMediaIds
                        .browseSong(mediaItem.mediaId)
                        ?.index
                        ?.takeIf { songs.getOrNull(it)?.id == selectedId }
                        ?: songs.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } ?: return null
                return AutomotiveSongQueue(songs, selectedIndex, remoteQueue?.playlistPage)
            }
        }
        parent?.let { parent ->
            remoteQueueParents[parent]?.let { queue ->
                val selection = AutomotiveMediaIds.browseSong(mediaItem.mediaId) ?: return null
                return queue
                    .takeIf { it.songs.getOrNull(selection.index)?.id == AutomotiveMediaIds.songId(mediaItem.mediaId) }
                    ?.copy(startIndex = selection.index)
            }
        }
        return songQueuesByMediaId[mediaItem.mediaId]
    }

    private fun cachedSong(mediaId: String): SongItem? = mediaItems[mediaId]?.localConfiguration?.tag as? SongItem

    fun resolveCachedSong(mediaItem: MediaItem): SongItem? {
        if (AutomotiveMediaIds.queueSong(mediaItem.mediaId) != null) return null
        val videoId = AutomotiveMediaIds.songId(mediaItem.mediaId) ?: mediaItem.mediaId
        // Resolved requests must survive eviction while another browse or search fills the cache.
        (mediaItem.localConfiguration?.tag as? SongItem)?.takeIf { it.id == videoId }?.let { return it }
        cachedSong(mediaItem.mediaId)?.let { return it }
        return cachedSong(AutomotiveMediaIds.song(videoId))
    }

    // Items built in this call retain their songs even when a large page exceeds the session cache.
    private fun cachedOrTaggedSong(item: MediaItem): SongItem? = item.localConfiguration?.tag as? SongItem ?: resolveCachedSong(item)

    private suspend fun resolveSong(mediaId: String): SongItem? {
        cachedSong(mediaId)?.let { return it }
        if (AutomotiveMediaIds.queueSong(mediaId) != null) return null
        val selection = AutomotiveMediaIds.browseSong(mediaId)
        val videoId =
            AutomotiveMediaIds.songId(mediaId)
                ?: mediaId.takeIf { !it.startsWith("auto:") }
                ?: return null
        cachedSong(AutomotiveMediaIds.song(videoId))?.let { return it }
        val local =
            database.dao().getSongById(videoId)?.toSongItem()
                ?: selection
                    ?.parentId
                    ?.takeIf { it.startsWith("auto:search:") }
                    ?.removePrefix("auto:search:")
                    ?.let { query -> searchSongs(query).firstOrNull { it.id == videoId } }
                ?: return null
        return local.takeUnless { it.isUnavailable || BlockedContent.isBlocked(it) }?.also { song(it) }
    }

    private suspend fun collectionChildren(
        parentId: String,
        requiredCount: Int,
        refresh: Boolean,
        storedFallbackOnEmptyRemote: Boolean = false,
    ): List<MediaItem> {
        AutomotiveMediaIds.albumId(parentId)?.let { albumId ->
            val stored =
                database
                    .dao()
                    .storedAlbumSongs(albumId)
                    .first()
                    .map { it.toSongItem() }
            val remote =
                homeItems.any { it is AlbumItem && it.id == albumId } ||
                    database
                        .dao()
                        .album(albumId)
                        .first()
                        ?.album
                        ?.bookmarkedAt != null
            return collectionSongs(stored, remote) { repository.getAlbum(albumId)?.songs.orEmpty() }.map(::song)
        }
        AutomotiveMediaIds.artistId(parentId)?.let { artistId ->
            val bookmarked = database.dao().getArtistById(artistId)?.bookmarkedAt != null
            val stored =
                (if (bookmarked) database.dao().storedArtistSongs(artistId) else database.dao().artistSongsByNameAsc(artistId))
                    .first()
                    .map { it.toSongItem() }
            val remote = bookmarked || homeItems.any { it is ArtistItem && it.id == artistId }
            val remoteSongs = collectionSongs(stored, remote) { repository.getArtistSongs(artistId) }
            return (if (storedFallbackOnEmptyRemote && remoteSongs.isEmpty()) filterSongs(stored) else remoteSongs)
                .map(::song)
        }
        AutomotiveMediaIds.localPlaylistId(parentId)?.let { playlistId ->
            return storedPlaylistSongs(playlistId, requiredCount, refresh)
                .let(::filterSongs)
                .map(::song)
        }
        return emptyList()
    }

    private suspend fun collectionSongs(
        stored: List<SongItem>,
        remote: Boolean,
        load: suspend () -> List<SongItem>,
    ): List<SongItem> {
        if (!remote || !isNetworkConnected()) return filterSongs(stored)
        return try {
            filterSongs(load())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (stored.isEmpty()) throw error
            filterSongs(stored)
        }
    }

    private suspend fun storedPlaylistSongs(
        playlistId: String,
        requiredCount: Int?,
        refresh: Boolean = false,
    ): List<SongItem> {
        database.refreshHistoryPlaylist(playlistId)
        val playlist =
            database
                .dao()
                .playlist(playlistId)
                .first()
                ?.playlist
        val remoteId = playlist?.let(::automotiveStoredPlaylistMediaId)?.let(AutomotiveMediaIds::youtubePlaylistId)
        val stored =
            database
                .dao()
                .playlistSongs(playlistId)
                .first()
                .map { it.song.toSongItem() }
        if (remoteId == null || !isNetworkConnected()) return stored
        return try {
            loadRemotePlaylistSongs(remoteId, requiredCount, refresh)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            remotePlaylists[remoteId.removePrefix("VL")]
                ?.takeIf { it.identity == currentHomeIdentity() }
                ?.songs
                ?.toList()
                .orEmpty()
                .ifEmpty { stored }
        }
    }

    private suspend fun autoPlaylistSongs(type: AutomotiveAutoPlaylist): List<SongItem> =
        when (type) {
            AutomotiveAutoPlaylist.LIKED -> {
                automotiveLikedSongs(
                    liked = SongLikeState.likedSongsFlow.first(),
                    signedOut = signedOutLocalLibrary,
                ) {
                    database
                        .dao()
                        .likedSongsByCreateDateAsc()
                        .first()
                        .map { it.toSongItem() }
                }
            }

            AutomotiveAutoPlaylist.DOWNLOADED -> {
                cachedSongs(KIND_DOWNLOAD)
            }

            AutomotiveAutoPlaylist.TOP -> {
                database
                    .dao()
                    .mostPlayedSongs(0L, limit = 100)
                    .first()
                    .map { it.toSongItem() }
            }

            AutomotiveAutoPlaylist.CACHED -> {
                loadOrderedCachedSongs(database) { entries ->
                    withContext(Dispatchers.IO) {
                        entries.filter(::isCachedAudioAvailable)
                    }
                }
            }

            AutomotiveAutoPlaylist.UPLOADED -> {
                val remote =
                    runCatching { repository.getLibraryUploadSongs(limit = 500) }
                        .getOrDefault(emptyList())
                remote.ifEmpty {
                    database
                        .dao()
                        .uploadedSongsByNameAsc()
                        .first()
                        .map { it.toSongItem() }
                }
            }

            AutomotiveAutoPlaylist.PODCASTS -> {
                database
                    .dao()
                    .savedPodcastEpisodesByCreateDateAsc()
                    .first()
                    .map { it.toSongItem() }
            }
        }.let(::filterSongs)

    private fun isCachedAudioAvailable(entry: CachedAudioEntity): Boolean {
        val legacy = LegacyAudioFile.fromPath(context, entry.filePath)
        return if (legacy != null) {
            runCatching { LegacyAudioFile.read(legacy).verify() }.isSuccess
        } else {
            File(entry.filePath).let { it.exists() && it.length() > 0L }
        }
    }

    private suspend fun cachedSongs(kind: String): List<SongItem> {
        val cached =
            database
                .dao()
                .cachedAudioByKind(kind)
                .first()
                .filter(::isCachedAudioAvailable)
        if (cached.isEmpty()) return emptyList()
        val localSongs = database.dao().getSongsByIds(cached.map { it.songId }).associateBy { it.id }
        return cached.map { entry ->
            localSongs[entry.songId]?.toSongItem()
                ?: SongItem(
                    id = entry.songId,
                    title = entry.title,
                    thumbnail = entry.thumbnailUrl,
                    artists =
                        entry.artist
                            .takeIf { it.isNotBlank() }
                            ?.let { listOf(ArtistTiny(null, it)) }
                            .orEmpty(),
                    album = entry.album?.let { AlbumTiny(null, it) },
                )
        }
    }

    private suspend fun remotePlaylistChildren(
        playlistId: String,
        page: Int,
        pageSize: Int,
    ): List<MediaItem> {
        if (page < 0 || pageSize <= 0) return emptyList()
        val requiredCount = ((page.toLong() + 1L) * pageSize - 1).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        val songs = filterSongs(playlistSongs(playlistId, requiredCount, refresh = page == 0))
        val parent = AutomotiveMediaIds.youtubePlaylist(playlistId)
        val cursor = remotePlaylists[playlistId.removePrefix("VL")]?.page
        remoteQueueParents[parent] = AutomotiveSongQueue(songs, 0, cursor)
        if (songs.isEmpty()) return emptyList()
        val offset = (page.toLong() * pageSize - 1).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val shuffle = if (page == 0) listOf(shuffleItem(parent)) else emptyList()
        return shuffle +
            songs.drop(offset).take(pageSize - shuffle.size).mapIndexed { index, track ->
                val mediaId = AutomotiveMediaIds.browseSong(parent, offset + index, track.id)
                song(track)
                    .buildUpon()
                    .setMediaId(mediaId)
                    .build()
                    .also { cacheMediaItem(it) }
            }
    }

    private suspend fun playlistSongs(
        playlistId: String,
        requiredCount: Int?,
        refresh: Boolean = false,
    ): List<SongItem> {
        val stored = database.dao().findPlaylistEntity(playlistId)
        return if (stored !=
            null
        ) {
            storedPlaylistSongs(stored.id, requiredCount, refresh)
        } else {
            loadRemotePlaylistSongs(playlistId, requiredCount, refresh)
        }
    }

    private suspend fun loadRemotePlaylistSongs(
        playlistId: String,
        requiredCount: Int?,
        refresh: Boolean = false,
    ): List<SongItem> {
        val key = playlistId.removePrefix("VL")
        val lock = remotePlaylistLocks.getOrPut(key) { Mutex() }
        return lock.withLock {
            val identity = currentHomeIdentity()
            val previous = remotePlaylists[key]?.takeIf { it.identity == identity }
            if (!isNetworkConnected()) return@withLock previous?.songs.orEmpty()
            val state = if (refresh || previous == null) RemotePlaylistState(identity) else previous
            remotePlaylists[key] = state
            var requests = 0
            while ((requiredCount == null || filterSongs(state.songs).size < requiredCount) && !state.complete &&
                requests < MAX_REMOTE_PLAYLIST_PAGES
            ) {
                val next =
                    state.page?.let { repository.continuePlaylistPage(it, applyContentFilters = false) }
                        ?: repository.getPlaylistPageData(playlistId, applyContentFilters = false)
                if (identity != currentHomeIdentity()) return@withLock emptyList()
                state.page = next
                requests += 1
            }
            state.songs.toList()
        }
    }

    private fun filterSongs(songs: List<SongItem>): List<SongItem> = BlockedContent.filterPlayableSongs(songs)

    private fun mergeDuplicateSongMetadata(songs: List<SongItem>): List<SongItem> {
        val explicitSongIds = songs.filter { it.isExplicit }.mapTo(hashSetOf()) { it.id }
        val videoTypes = mutableMapOf<String, String>()
        val videoRanks = mutableMapOf<String, Int>()
        val durations = mutableMapOf<String, Long>()
        val albums = mutableMapOf<String, AlbumTiny>()
        val artistCredits = mutableMapOf<String, List<ArtistTiny>>()
        songs.forEach { song ->
            val credits =
                song.canonicalArtists?.takeIf { it.isNotEmpty() }
                    ?: song.artists.takeIf { it.isNotEmpty() && song.customArtist.isNullOrBlank() }
            if (credits != null && (artistCredits[song.id]?.size ?: 0) < credits.size) {
                artistCredits[song.id] = credits
            }
            song.album?.let { album ->
                if (albums[song.id]?.name.isNullOrBlank()) albums[song.id] = album
            }
            song.duration?.takeIf { it > 0L }?.let { durations.putIfAbsent(song.id, it) }
            val musicVideoType = song.musicVideoType ?: return@forEach
            val rank =
                when {
                    song.isNonMusicalVideo -> 3
                    isVideoType(musicVideoType) -> 2
                    musicVideoType == MUSIC_VIDEO_TYPE_UNSPECIFIED_VIDEO -> 1
                    else -> 0
                }
            if (rank > (videoRanks[song.id] ?: -1)) {
                videoTypes[song.id] = musicVideoType
                videoRanks[song.id] = rank
            }
        }
        return songs.map { song ->
            val isExplicit = song.isExplicit || song.id in explicitSongIds
            val musicVideoType = videoTypes[song.id] ?: song.musicVideoType
            val duration = song.duration?.takeIf { it > 0L } ?: durations[song.id] ?: song.duration
            val album = if (song.album?.name.isNullOrBlank()) albums[song.id] ?: song.album else song.album
            val canonicalArtists =
                listOfNotNull(song.canonicalArtists?.takeIf { it.isNotEmpty() }, artistCredits[song.id])
                    .maxByOrNull { it.size }
            val artists = song.artists.takeIf { it.isNotEmpty() } ?: canonicalArtists ?: song.artists
            if (isExplicit == song.isExplicit && musicVideoType == song.musicVideoType && duration == song.duration &&
                album == song.album && artists == song.artists && canonicalArtists == song.canonicalArtists
            ) {
                song
            } else {
                song.copy(
                    isExplicit = isExplicit,
                    musicVideoType = musicVideoType,
                    duration = duration,
                    album = album,
                    artists = artists,
                    canonicalArtists = canonicalArtists,
                )
            }
        }
    }

    private suspend fun hasPlayableSongs(songs: List<SongItem>): Boolean {
        if (songs.isEmpty()) return false
        if (isNetworkConnected()) return true
        if (songs.any { it.isLocal || it.id.startsWith("local_") }) return true
        val ids = songs.mapTo(hashSetOf()) { it.id }
        return cachedSongIds(ids).isNotEmpty()
    }

    private suspend fun playableSongs(songs: List<SongItem>): List<SongItem> {
        if (songs.isEmpty() || isNetworkConnected()) return songs
        val cached = cachedSongIds(songs.mapTo(hashSetOf()) { it.id })
        return songs.filter { it.isLocal || it.id.startsWith("local_") || it.id in cached }
    }

    private suspend fun fuzzyArtistSongs(
        songs: List<SongItem>,
        query: String,
        names: (SongItem) -> List<String>,
    ): List<SongItem> =
        VoiceSearchMatcher
            .matchingArtistAliases(songs.flatMap { song -> names(song) }, query)
            .firstNotNullOfOrNull { alias ->
                val key = VoiceSearchMatcher.artistAliasKey(alias)
                songs
                    .filter { song -> names(song).any { VoiceSearchMatcher.artistAliasKey(it) == key } }
                    .takeIf { hasPlayableSongs(it) }
            }.orEmpty()

    private suspend fun fuzzyCanonicalArtistSongs(
        songs: List<SongItem>,
        query: String,
    ): List<SongItem> {
        val candidates = songs.filter { canonicalCredits(it).isNotEmpty() }
        return VoiceSearchMatcher
            .matchingArtistAliases(candidates.flatMap { song -> canonicalCredits(song).map { it.name } }, query)
            .firstNotNullOfOrNull { alias ->
                val key = VoiceSearchMatcher.artistAliasKey(alias)
                val matchingSongs =
                    candidates.filter { song ->
                        canonicalCredits(song).any { VoiceSearchMatcher.artistAliasKey(it.name) == key }
                    }
                val artistIds =
                    matchingSongs
                        .flatMap { canonicalCredits(it) }
                        .filter { VoiceSearchMatcher.artistAliasKey(it.name) == key }
                        .mapNotNull { it.id }
                        .distinct()
                artistIds
                    .firstNotNullOfOrNull { artistId ->
                        matchingSongs
                            .filter { song -> canonicalCredits(song).any { it.id == artistId } }
                            .takeIf { hasPlayableSongs(it) }
                    }
                    ?: matchingSongs.takeIf { hasPlayableSongs(it) }
            }.orEmpty()
    }

    private fun strongTitleMatch(
        query: String,
        title: String,
        artists: List<String>,
    ): Boolean = VoiceSearchMatcher.score(query, title, artists, stripBrackets = true) >= VoiceSearchMatcher.STRONG_MATCH_THRESHOLD

    private fun rankExactMatches(
        query: String,
        candidates: List<SongItem>,
        album: String = "",
        artist: String = "",
    ): List<SongItem> {
        val eligibleCandidates =
            if (album.isBlank() && artist.isBlank()) {
                candidates
            } else {
                candidates.filter { candidate ->
                    (
                        album.isBlank() ||
                            VoiceSearchMatcher.score(album, candidate.album?.name.orEmpty()) >= VoiceSearchMatcher.STRONG_MATCH_THRESHOLD
                    ) &&
                        (
                            artist.isBlank() ||
                                (candidate.artists + candidate.canonicalArtists.orEmpty()).any {
                                    VoiceSearchMatcher.score(artist, it.name) >= VoiceSearchMatcher.STRONG_MATCH_THRESHOLD
                                }
                        )
                }
            }
        val (artistTitleMatches, rest) =
            eligibleCandidates.partition { candidate ->
                val artistNames = candidate.artists.map { it.name } + candidate.canonicalArtists.orEmpty().map { it.name }
                listOfNotNull(candidate.title, candidate.canonicalTitle)
                    .filter(String::isNotBlank)
                    .distinct()
                    .any { VoiceSearchMatcher.matchesExactTitleAndArtist(query, it, artistNames) }
            }
        val (exactTitles, otherTitles) =
            rest.partition { candidate ->
                VoiceSearchMatcher.exactNameMatch(candidate.title, query) ||
                    candidate.canonicalTitle?.let { VoiceSearchMatcher.exactNameMatch(it, query) } == true
            }
        val (exactArtistMatches, otherMatches) =
            otherTitles.partition { candidate ->
                candidate.customArtist?.let {
                    VoiceSearchMatcher.exactNameMatch(it, query)
                } == true ||
                    (candidate.artists + candidate.canonicalArtists.orEmpty()).any { artist ->
                        VoiceSearchMatcher.exactNameMatch(artist.name, query) ||
                            VoiceSearchMatcher.exactNameMatch(artist.displayName, query)
                    }
            }
        val strongestTitleMatch =
            otherMatches
                .map { candidate ->
                    val artistNames = candidate.artists.map { it.name }
                    val score =
                        listOfNotNull(candidate.title, candidate.canonicalTitle)
                            .filter(String::isNotBlank)
                            .distinct()
                            .maxOfOrNull { VoiceSearchMatcher.score(query, it, artistNames, stripBrackets = true) }
                            ?: 0.0
                    candidate to score
                }.filter { (_, score) -> score >= VoiceSearchMatcher.STRONG_MATCH_THRESHOLD }
                .maxByOrNull { (_, score) -> score }
                ?.first
        // Reserve one slot per non-empty title category so exact artist matches
        // cannot starve compound, full-title, or strong title matches.
        val compoundReserve = if (artistTitleMatches.isEmpty()) 0 else 1
        val fullTitleReserve = if (exactTitles.isEmpty()) 0 else 1
        val strongTitleReserve = if (strongestTitleMatch == null) 0 else 1
        val aliasSlots =
            exactArtistMatches.size.coerceAtMost(SEARCH_LIMIT - (compoundReserve + fullTitleReserve + strongTitleReserve))
        val titleSlots = SEARCH_LIMIT - aliasSlots - strongTitleReserve
        val titles = artistTitleMatches.take(titleSlots - fullTitleReserve)
        val fullTitles = exactTitles.take(titleSlots - titles.size)
        val aliases = exactArtistMatches.take(aliasSlots)
        val remainingOther =
            if (strongestTitleMatch != null) {
                otherMatches.filterNot { it.id == strongestTitleMatch.id }
            } else {
                otherMatches
            }
        return (titles + fullTitles + listOfNotNull(strongestTitleMatch) + aliases + remainingOther).take(SEARCH_LIMIT)
    }

    private fun cacheMediaItem(item: MediaItem) =
        synchronized(mediaItems) {
            mediaItems.put(item.mediaId, item)
        }

    private fun cacheSongQueue(
        items: List<MediaItem>,
        parentId: String,
        liked: Boolean = false,
    ): List<MediaItem> {
        val songs = items.mapNotNull(::cachedOrTaggedSong)
        if (songs.isEmpty()) return items
        var index = 0
        return items.map { item ->
            val song = cachedOrTaggedSong(item) ?: return@map item
            val mediaId = AutomotiveMediaIds.browseSong(parentId, index, song.id)
            val context = AutomotiveSongQueue(songs, index++)
            item
                .buildUpon()
                .setMediaId(mediaId)
                .build()
                .also { cached ->
                    synchronized(mediaItems) {
                        cacheMediaItem(cached)
                        songQueuesByMediaId[mediaId] = context
                        if (!parentId.startsWith("auto:search:")) songQueueParents[mediaId] = parentId
                        if (liked) likedQueueContexts[mediaId] = context else likedQueueContexts.remove(mediaId)
                    }
                }
        }
    }

    private fun shuffleItem(parentId: String): MediaItem =
        MediaItem
            .Builder()
            .setMediaId(AutomotiveMediaIds.shuffle(parentId))
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(context.getString(R.string.shuffle))
                    .setArtworkUri("android.resource://${context.packageName}/${R.drawable.shuffle}".toUri())
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build(),
            ).build()

    private fun song(song: SongItem): MediaItem {
        val mediaId = AutomotiveMediaIds.song(song.id)
        return MediaItem
            .Builder()
            .setMediaId(mediaId)
            .setUri("metrolist://${song.id}")
            .setTag(song)
            .setCustomCacheKey(song.id)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(song.title)
                    .setDisplayTitle(song.title.cleanForCar())
                    .setSubtitle(song.artists.joinToString { it.displayName })
                    .setArtist(song.artists.joinToString { it.displayName })
                    .setAlbumTitle(song.album?.name)
                    .setArtworkUri(mediaArtworkUri(context, song.thumbnail))
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setSupportedCommands(listOf(MediaSessionConstants.ACTION_ADD_TO_QUEUE))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build(),
            ).build()
            .also { cacheMediaItem(it) }
    }

    private fun pinnedPlaylistTitle(playlist: AutomotivePinnedPlaylist): String {
        if (playlist.source != AutomotivePlaylistSource.AUTO) return playlist.title
        val autoPlaylist = AutomotiveAutoPlaylist.fromId(playlist.id) ?: return playlist.title
        // Before Android 13 the service context does not carry the app language.
        return AppLocale.wrap(context).getString(
            when (autoPlaylist) {
                AutomotiveAutoPlaylist.LIKED -> R.string.liked_songs
                AutomotiveAutoPlaylist.DOWNLOADED -> R.string.downloaded_songs
                AutomotiveAutoPlaylist.TOP -> R.string.my_top_100
                AutomotiveAutoPlaylist.CACHED -> R.string.cached_playlist
                AutomotiveAutoPlaylist.UPLOADED -> R.string.uploaded_playlist_name
                AutomotiveAutoPlaylist.PODCASTS -> R.string.podcasts
            },
        )
    }

    private fun pinnedPlaylist(playlist: AutomotivePinnedPlaylist): MediaItem {
        val mode = Settings.shared.androidAutoPinnedPlaylistPlaybackMode
        // Showing tracks reuses the Library folder, so paging, shuffle and back navigation match Library.
        val folderId = pinnedPlaylistFolderId(playlist).takeIf { mode == AutomotivePinnedPlaylistPlaybackMode.SHOW_TRACKS }
        val mediaId =
            folderId
                ?: when (playlist.source) {
                    AutomotivePlaylistSource.LOCAL -> AutomotiveMediaIds.pinnedLocalPlaylist(playlist.id)
                    AutomotivePlaylistSource.YOUTUBE -> AutomotiveMediaIds.pinnedYoutubePlaylist(playlist.id)
                    AutomotivePlaylistSource.AUTO -> AutomotiveMediaIds.pinnedAutoPlaylist(playlist.id)
                }
        val subtitle =
            when (mode) {
                AutomotivePinnedPlaylistPlaybackMode.IN_ORDER -> context.getString(R.string.android_auto_play_in_order)
                AutomotivePinnedPlaylistPlaybackMode.SHUFFLE -> context.getString(R.string.shuffle)
                AutomotivePinnedPlaylistPlaybackMode.SHOW_TRACKS -> null
            }
        val title = pinnedPlaylistTitle(playlist)
        return MediaItem
            .Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(title)
                    .setDisplayTitle(title)
                    .setSubtitle(subtitle)
                    .setArtworkUri(
                        mediaArtworkUri(
                            context,
                            libraryArtwork(
                                playlist.id,
                                playlist.thumbnail,
                                playlist.thumbnail.takeIf {
                                    playlist.source ==
                                        AutomotivePlaylistSource.LOCAL
                                },
                            ),
                        ),
                    ).setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                    .setIsBrowsable(folderId != null)
                    .setIsPlayable(folderId == null)
                    .setExtras(
                        Bundle().apply {
                            putInt(
                                MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM,
                                MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                            )
                            putString(
                                MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE,
                                context.getString(R.string.android_auto_driving_playlists),
                            )
                        },
                    ).build(),
            ).build()
            .also { if (folderId != null) cacheMediaItem(it) }
    }

    private fun pinnedPlaylistFolderId(playlist: AutomotivePinnedPlaylist): String? =
        when (playlist.source) {
            AutomotivePlaylistSource.LOCAL -> {
                AutomotiveMediaIds.localPlaylist(playlist.id)
            }

            AutomotivePlaylistSource.YOUTUBE -> {
                AutomotiveMediaIds.youtubePlaylist(playlist.id)
            }

            AutomotivePlaylistSource.AUTO -> {
                when (AutomotiveAutoPlaylist.fromId(playlist.id)) {
                    AutomotiveAutoPlaylist.LIKED -> AutomotiveMediaIds.LIKED
                    AutomotiveAutoPlaylist.DOWNLOADED -> AutomotiveMediaIds.DOWNLOADS
                    AutomotiveAutoPlaylist.TOP -> AutomotiveMediaIds.TOP
                    AutomotiveAutoPlaylist.CACHED -> AutomotiveMediaIds.CACHED
                    AutomotiveAutoPlaylist.UPLOADED -> AutomotiveMediaIds.UPLOADED
                    AutomotiveAutoPlaylist.PODCASTS -> AutomotiveMediaIds.PODCASTS
                    null -> null
                }
            }
        }

    private fun folder(
        mediaId: String,
        title: String,
        mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
        artwork: String? = null,
        subtitle: String? = null,
        childPlayableStyle: Int? = null,
        childBrowsableStyle: Int? = null,
        icon: Int? = null,
    ): MediaItem =
        MediaItem
            .Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(
                MediaMetadata
                    .Builder()
                    .setTitle(title)
                    .setDisplayTitle(title.cleanForCar())
                    .setSubtitle(subtitle)
                    .setArtworkUri(
                        mediaArtworkUri(
                            context,
                            icon?.let { "android.resource://${context.packageName}/$it" } ?: artwork ?: libraryArtwork(
                                when (mediaId) {
                                    AutomotiveMediaIds.DOWNLOADS -> AutomotiveAutoPlaylist.DOWNLOADED.id
                                    AutomotiveMediaIds.TOP -> AutomotiveAutoPlaylist.TOP.id
                                    else -> mediaId
                                },
                            ).takeUnless { mediaId == AutomotiveMediaIds.HISTORY },
                        ),
                    ).setMediaType(mediaType)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setExtras(
                        Bundle().apply {
                            childPlayableStyle?.let {
                                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, it)
                            }
                            childBrowsableStyle?.let {
                                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, it)
                            }
                        },
                    ).build(),
            ).build()
            .also {
                cacheMediaItem(it)
                // Keeps a remembered title current when the folder is renamed.
                if (folderTitles[mediaId] != null) folderTitles.put(mediaId, title)
            }

    private companion object {
        const val SEARCH_LIMIT = 100
        const val MAX_SEARCH_COLLECTIONS = 12
        const val MOODS_AND_GENRES_BROWSE_ID = "FEmusic_moods_and_genres"
        const val MAX_CACHED_SEARCHES = 32
        const val SEARCH_CACHE_TTL_MS = 2 * 60 * 1000L

        // Home only changes a few times a day; refetching it every two minutes made the car wait on weak mobile data.
        const val HOME_CACHE_TTL_MS = 30 * 60 * 1000L
        const val MAX_REMOTE_PLAYLIST_PAGES = 100
        const val MAX_QUEUE_CONTEXT_SONGS = 2_000
        const val MAX_FOLDER_TITLES = 500
        const val PINNED_PLAYLIST_INITIAL_SONGS = 50
        val LIBRARY_ORDER =
            listOf(
                AutomotiveMediaIds.PINNED_PLAYLISTS,
                AutomotiveMediaIds.PLAYLISTS,
                AutomotiveMediaIds.YOUTUBE_PLAYLISTS,
                AutomotiveMediaIds.ALBUMS,
                AutomotiveMediaIds.ARTISTS,
                AutomotiveMediaIds.SONGS,
                AutomotiveMediaIds.HISTORY,
                AutomotiveMediaIds.TOP,
                AutomotiveMediaIds.PODCASTS,
                AutomotiveMediaIds.CACHED,
                AutomotiveMediaIds.UPLOADED,
            )
        val TAB_IDS =
            setOf(
                AutomotiveMediaIds.HOME,
                AutomotiveMediaIds.HISTORY,
                AutomotiveMediaIds.EXPLORE,
                AutomotiveMediaIds.COLLECTIONS,
            )
    }
}
