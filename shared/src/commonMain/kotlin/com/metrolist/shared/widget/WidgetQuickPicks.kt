/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.widget

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.WidgetSong
import com.metrolist.shared.db.downloadedCollectionSongs
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.historySong
import com.metrolist.shared.db.recentVisibleHistory
import com.metrolist.shared.db.refreshHistoryPlaylist
import com.metrolist.shared.db.refreshUploadedSongs
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.libraryArtwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

const val WIDGET_QUICK_PICK_LIMIT = 8

object WidgetPlaylistTargetType {
    const val LOCAL = "local"
    const val ONLINE = "online"
    const val LIKED = "liked"
    const val DOWNLOADED = "downloaded"
    const val COLLECTION = "collection"
    const val TOP = "top"
}

data class WidgetPlaylistTarget(
    val key: String,
    val type: String,
    val id: String,
)

fun widgetPlaylistTarget(
    id: String,
    isLocal: Boolean,
): WidgetPlaylistTarget {
    val builtin = BuiltinPlaylist.fromId(id)
    if (builtin != null) {
        val type =
            when (builtin) {
                BuiltinPlaylist.LIKED -> WidgetPlaylistTargetType.LIKED
                BuiltinPlaylist.DOWNLOADED -> WidgetPlaylistTargetType.DOWNLOADED
                BuiltinPlaylist.TOP -> WidgetPlaylistTargetType.TOP
                BuiltinPlaylist.WEEKLY, BuiltinPlaylist.MONTHLY -> WidgetPlaylistTargetType.LOCAL
                else -> WidgetPlaylistTargetType.COLLECTION
            }
        return WidgetPlaylistTarget(builtin.id, type, builtin.id)
    }
    return WidgetPlaylistTarget(
        key = if (isLocal) "local:$id" else "online:$id",
        type = if (isLocal) WidgetPlaylistTargetType.LOCAL else WidgetPlaylistTargetType.ONLINE,
        id = id,
    )
}

fun widgetBuiltinPlaylist(
    type: String?,
    id: String,
): BuiltinPlaylist? =
    when (type) {
        WidgetPlaylistTargetType.LIKED -> BuiltinPlaylist.LIKED
        WidgetPlaylistTargetType.DOWNLOADED -> BuiltinPlaylist.DOWNLOADED
        WidgetPlaylistTargetType.TOP -> BuiltinPlaylist.TOP
        else -> BuiltinPlaylist.fromId(id)
    }

// A Speed Dial pin may use YouTube's VL browse wrapper while a saved playlist uses its unwrapped ID.
fun widgetPlaylistPickKey(
    key: String,
    remoteId: String?,
): String = remoteId?.let { "online:${it.removePrefix("VL")}" } ?: key

/** Songs for a library or built-in target. Online playlists are paged by each platform's player instead. */
suspend fun MusicDatabase.widgetTargetSongs(
    type: String?,
    id: String,
    title: String?,
    cachedSongs: suspend () -> List<SongItem>,
): List<SongItem> {
    val builtin = widgetBuiltinPlaylist(type, id)
    return when {
        builtin != null -> {
            widgetBuiltinSongs(builtin, cachedSongs).fromPlaylist(id = null, title = title)
        }

        type == WidgetPlaylistTargetType.LOCAL -> {
            refreshHistoryPlaylist(id)
            dao()
                .playlistSongs(id)
                .first()
                .map { it.song.toSongItem() }
                .fromPlaylist(id, title)
        }

        else -> {
            emptyList()
        }
    }
}

private suspend fun MusicDatabase.widgetBuiltinSongs(
    builtin: BuiltinPlaylist,
    cachedSongs: suspend () -> List<SongItem>,
): List<SongItem> {
    val dao = dao()
    return when (builtin) {
        BuiltinPlaylist.LIKED -> {
            SongLikeState.likedSongsFlow.value
        }

        BuiltinPlaylist.DOWNLOADED -> {
            downloadedCollectionSongs()
        }

        BuiltinPlaylist.TOP -> {
            dao.mostPlayedSongs(0L, limit = 100).first().map { it.toSongItem() }
        }

        BuiltinPlaylist.CACHED -> {
            cachedSongs()
        }

        BuiltinPlaylist.UPLOADED -> {
            try {
                refreshUploadedSongs(GlobalYouTubeRepository.instance)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                dao.uploadedSongsByNameAsc().first().map { it.toSongItem() }
            }
        }

        BuiltinPlaylist.NEW_EPISODES, BuiltinPlaylist.SAVED_EPISODES -> {
            val remote =
                try {
                    if (builtin == BuiltinPlaylist.NEW_EPISODES) {
                        GlobalYouTubeRepository.instance.getNewPodcastEpisodes()
                    } else {
                        GlobalYouTubeRepository.instance.getSavedEpisodes(limit = null).map { it.toSongItem() }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            remote.ifEmpty { dao.savedPodcastEpisodesByCreateDateAsc().first().map { it.toSongItem() } }
        }

        BuiltinPlaylist.HISTORY -> {
            recentVisibleHistory(Int.MAX_VALUE).mapNotNull { historySong(it.id) }
        }

        BuiltinPlaylist.WEEKLY, BuiltinPlaylist.MONTHLY -> {
            refreshHistoryPlaylist(builtin.id)
            dao.playlistSongs(builtin.id).first().map { it.song.toSongItem() }
        }
    }
}

data class WidgetSpeedDialEntry(
    val type: String,
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
)

data class WidgetPlaylistEntry(
    val id: String,
    val browseId: String?,
    val name: String,
    val thumbnailUrl: String?,
    val isLocal: Boolean,
)

/** Library state the playlist widgets pick from, in the order [quickPicks] ranks it. */
data class WidgetQuickPickSource(
    val speedDial: List<WidgetSpeedDialEntry>,
    val playlists: List<WidgetPlaylistEntry>,
    val likedSongs: List<WidgetSong>,
    val downloadedSongs: List<WidgetSong>,
    val topSongs: List<WidgetSong>,
)

data class WidgetQuickPickTitles(
    val liked: String,
    val downloaded: String,
    val top: String,
)

data class WidgetQuickPick(
    val key: String,
    val targetType: String,
    val targetId: String,
    val title: String,
    val thumbnailUrl: String?,
)

/**
 * Speed Dial playlists first, then saved local and online playlists, then Liked, Downloaded and My top.
 * [needsTopSong] decides from the picks before it whether My top can still be shown, so its query only runs when it is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun MusicDatabase.widgetQuickPickSource(
    capacity: Flow<Int>,
    needsTopSong: (precedingPicks: Int, capacity: Int) -> Boolean,
): Flow<WidgetQuickPickSource> {
    val dao = dao()
    return combine(
        speedDialDao().getAll().map { items -> items.map { WidgetSpeedDialEntry(it.type, it.id, it.title, it.thumbnailUrl) } },
        dao.widgetPlaylists().map { playlists ->
            playlists.map {
                WidgetPlaylistEntry(
                    it.id,
                    it.browseId,
                    it.name,
                    libraryArtwork(it.id, it.thumbnailUrl, it.customThumbnailUrl),
                    it.isLocal,
                )
            }
        },
        dao.likedWidgetSong(),
        dao.downloadedWidgetSong(),
        capacity,
    ) { speedDial, playlists, likedSongs, downloadedSongs, limit ->
        WidgetQuickPickSource(speedDial, playlists, likedSongs, downloadedSongs, emptyList()) to limit
    }.distinctUntilChanged()
        .flatMapLatest { (source, limit) ->
            if (needsTopSong(source.quickPicks(null).size, limit)) {
                dao.topWidgetSong().map { songs -> source.copy(topSongs = songs) }
            } else {
                flowOf(source)
            }
        }.distinctUntilChanged()
}

/** Ranked picks; built-in titles come from [titles], or are blank when only the count matters. */
fun WidgetQuickPickSource.quickPicks(titles: WidgetQuickPickTitles?): List<WidgetQuickPick> {
    val result = mutableListOf<WidgetQuickPick>()
    val seen = mutableSetOf<String>()

    fun add(item: WidgetQuickPick) {
        val remoteId = item.targetId.takeIf { item.targetType == WidgetPlaylistTargetType.ONLINE }
        if (result.size < WIDGET_QUICK_PICK_LIMIT && seen.add(widgetPlaylistPickKey(item.key, remoteId))) result += item
    }

    fun WidgetPlaylistEntry.toPick(): WidgetQuickPick {
        // Local targets are read from the database by playlist ID, even when the playlist also has a browse ID.
        val onlineId = browseId?.takeUnless { isLocal }
        val target = widgetPlaylistTarget(onlineId ?: id, onlineId == null)
        return WidgetQuickPick(target.key, target.type, target.id, name, thumbnailUrl)
    }

    speedDial
        .asSequence()
        .filter { it.type == "PLAYLIST" || it.type == "LOCAL_PLAYLIST" }
        .takeWhile { result.size < WIDGET_QUICK_PICK_LIMIT }
        .forEach { item ->
            val builtin = BuiltinPlaylist.fromId(item.id)
            if (builtin != null) {
                val target = widgetPlaylistTarget(item.id, item.type == "LOCAL_PLAYLIST")
                add(
                    WidgetQuickPick(
                        target.key,
                        target.type,
                        target.id,
                        item.title,
                        libraryArtwork(builtin.collectionType ?: builtin.id, item.thumbnailUrl),
                    ),
                )
            } else if (item.type == "LOCAL_PLAYLIST") {
                add(
                    playlists.firstOrNull { it.id == item.id }?.toPick() ?: WidgetQuickPick(
                        "local:${item.id}",
                        WidgetPlaylistTargetType.LOCAL,
                        item.id,
                        item.title,
                        libraryArtwork(item.id, item.thumbnailUrl),
                    ),
                )
            } else {
                add(
                    playlists.firstOrNull { it.browseId == item.id || it.id == item.id }?.toPick()
                        ?: WidgetQuickPick(
                            "online:${item.id}",
                            WidgetPlaylistTargetType.ONLINE,
                            item.id,
                            item.title,
                            libraryArtwork(item.id, item.thumbnailUrl),
                        ),
                )
            }
        }

    playlists.asSequence().filter { it.browseId == null || it.isLocal }.takeWhile { result.size < WIDGET_QUICK_PICK_LIMIT }.forEach {
        add(it.toPick())
    }
    playlists.asSequence().filter { it.browseId != null && !it.isLocal }.takeWhile { result.size < WIDGET_QUICK_PICK_LIMIT }.forEach {
        add(it.toPick())
    }

    if (likedSongs.isNotEmpty()) {
        add(
            WidgetQuickPick(
                "auto:liked",
                WidgetPlaylistTargetType.LIKED,
                WidgetPlaylistTargetType.LIKED,
                titles?.liked.orEmpty(),
                libraryArtwork("liked"),
            ),
        )
    }
    if (downloadedSongs.isNotEmpty()) {
        add(
            WidgetQuickPick(
                "auto:downloaded",
                WidgetPlaylistTargetType.DOWNLOADED,
                WidgetPlaylistTargetType.DOWNLOADED,
                titles?.downloaded.orEmpty(),
                libraryArtwork("downloaded"),
            ),
        )
    }
    if (topSongs.isNotEmpty()) {
        add(
            WidgetQuickPick(
                "auto:top100",
                WidgetPlaylistTargetType.TOP,
                "100",
                titles?.top.orEmpty(),
                libraryArtwork("top100"),
            ),
        )
    }
    return result
}
