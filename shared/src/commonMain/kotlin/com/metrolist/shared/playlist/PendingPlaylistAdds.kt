package com.metrolist.shared.playlist

import com.metrolist.shared.api.PlaylistSongAlreadyPresentException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.YouTubeSessionExpiredException
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlin.time.Duration.Companion.minutes

// Offline, playlist reads come from the local cache and fail with other errors, so the network state counts too.
private fun Throwable.isTransportFailure(): Boolean =
    this is IOException || this is HttpRequestTimeoutException || !PlaybackNetworkStateStore.current.connected

/** Sends YouTube playlist adds stored while offline. Their local rows carry [PlaylistSongMap.pendingAccountKey]. */
object PendingPlaylistAdds {
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun bind(
        database: MusicDatabase,
        scope: CoroutineScope,
    ) {
        scope.launch { PlaybackNetworkStateStore.state.collect { if (it.connected) wake.trySend(Unit) } }
        scope.launch {
            while (true) {
                val _ = runCatching { sync(database, GlobalYouTubeRepository.instance) }
                withTimeoutOrNull(5.minutes) { wake.receive() }
            }
        }
    }

    internal suspend fun sync(
        database: MusicDatabase,
        repository: YouTubeRepository,
    ) {
        if (!repository.canManagePlaylists()) return
        val dao = database.dao()
        val accountKey = repository.playbackReportingAccountKey() ?: return
        val skipped = mutableSetOf<Int>()
        while (repository.playbackReportingAccountKey() == accountKey) {
            // Each send holds the lock removals take, and the row is reread under it, so a removed song is never sent.
            val synced: String? =
                playlistAddMutex.withLock {
                    val row = dao.pendingPlaylistAdds(accountKey).firstOrNull { it.id !in skipped } ?: return
                    val remoteId = remotePlaylistId(dao.findPlaylistEntity(row.playlistId), row.playlistId)
                    // The request runs on this session and stops if the session changes, so the add cannot reach another account.
                    val session = repository.playbackTrackingSession()
                    if (repository.playbackReportingAccountKey(session) != accountKey) return
                    // A non-duplicate add skips songs YouTube already lists, so resending one that did arrive is harmless.
                    val error =
                        remoteId?.let {
                            repository
                                .addToPlaylistLocked(
                                    it,
                                    row.songId,
                                    allowDuplicate = false,
                                    notifyChange = false,
                                    session = session,
                                ).exceptionOrNull()
                        }
                    if (remoteId == null || (error != null && error !is PlaylistSongAlreadyPresentException)) {
                        // shortcut: a resend that times out after YouTube applied it stays pending, so removing it before the next resend
                        // stays local; reconcile membership on removal if that shows up.
                        if (error != null && (error.isTransportFailure() || error is YouTubeSessionExpiredException)) return
                        // shortcut: a rejected add stays pending and local; drop it after N failures if rows pile up.
                        skipped += row.id
                        return@withLock null
                    }
                    dao.clearPendingPlaylistAdd(row.id)
                    remoteId
                }
            // The refresh fetches the item ID a later removal needs.
            if (synced != null) PlaylistChanges.notifyChanged(synced)
        }
    }
}
