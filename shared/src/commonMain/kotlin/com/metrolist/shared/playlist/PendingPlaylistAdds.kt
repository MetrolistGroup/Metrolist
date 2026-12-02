package com.metrolist.shared.playlist

import com.metrolist.shared.api.PlaylistSongAlreadyPresentException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.YouTubeSessionExpiredException
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.viewmodels.currentLibraryAccountKey
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlin.time.Duration.Companion.minutes

// Offline, playlist reads come from the local cache and fail with other errors, so the network state counts too.
internal fun Throwable.isPlaylistAddTransportFailure(): Boolean =
    this is IOException || this is HttpRequestTimeoutException || !PlaybackNetworkStateStore.current.connected

/** Resends YouTube playlist adds that failed on the network. Their local rows carry [PlaylistSongMap.pendingAccountKey]. */
object PendingPlaylistAdds {
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun bind(
        database: MusicDatabase,
        scope: CoroutineScope,
    ) {
        scope.launch { PlaybackNetworkStateStore.state.collect { if (it.connected) wake.trySend(Unit) } }
        scope.launch {
            while (true) {
                runCatching { sync(database, GlobalYouTubeRepository.instance) }
                withTimeoutOrNull(5.minutes) { wake.receive() }
            }
        }
    }

    // shortcut: a removal while a resend is in flight can leave the song on YouTube; add a shared lock if users hit it.
    internal suspend fun sync(
        database: MusicDatabase,
        repository: YouTubeRepository,
    ) {
        if (!repository.canManagePlaylists()) return
        val dao = database.dao()
        val accountKey = currentLibraryAccountKey()
        val skipped = mutableSetOf<Int>()
        while (currentLibraryAccountKey() == accountKey) {
            // Reread each time so a song removed during the previous request is not sent.
            val row = dao.pendingPlaylistAdds(accountKey).firstOrNull { it.id !in skipped } ?: return
            val remoteId = remotePlaylistId(dao.findPlaylistEntity(row.playlistId), row.playlistId)
            if (remoteId == null) {
                skipped += row.id
                continue
            }
            // A non-duplicate add skips songs YouTube already lists, so resending one that did arrive is harmless.
            val error = repository.addToPlaylist(remoteId, row.songId, allowDuplicate = false, notifyChange = false).exceptionOrNull()
            if (error != null && error !is PlaylistSongAlreadyPresentException) {
                if (error.isPlaylistAddTransportFailure() || error is YouTubeSessionExpiredException) return
                // shortcut: a rejected add stays pending and local; drop it after N failures if rows pile up.
                skipped += row.id
                continue
            }
            dao.clearPendingPlaylistAdd(row.id)
            // The refresh fetches the item ID a later removal needs.
            PlaylistChanges.notifyChanged(remoteId)
        }
    }
}
