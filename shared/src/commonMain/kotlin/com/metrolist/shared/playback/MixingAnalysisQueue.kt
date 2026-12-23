package com.metrolist.shared.playback

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.MixedPlaylists
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

// ponytail: whole-song analysis holds the decoded audio in memory; longer or unknown-length songs (DJ sets, podcasts) are skipped.
private const val MAX_ANALYZED_SECONDS = 10 * 60L

/**
 * Analyzes the songs of mixed playlists one at a time, in request order, and stores each result. [analyze] returns null when
 * a song cannot be analyzed (no audio, metered network, components missing, decode failure); it is not retried until the app restarts.
 * Songs are dropped once their playlist is no longer mixed.
 */
class MixingAnalysisQueue(
    scope: CoroutineScope,
    private val isAnalyzed: suspend (String) -> Boolean,
    private val analyze: suspend (SongItem) -> SongAnalysisEntity?,
    private val store: suspend (SongAnalysisEntity) -> Unit,
    private val isWanted: (playlistId: String) -> Boolean = MixedPlaylists::isMixed,
    private val onError: (SongItem, Throwable) -> Unit = { _, _ -> },
) {
    private class Request(
        val playlistId: String,
        val songs: List<SongItem>,
    )

    private val requests = Channel<Request>(Channel.UNLIMITED)

    init {
        scope.launch {
            val pending = LinkedHashMap<String, Pair<SongItem, String>>()
            // Analyzed or attempted this session, so a re-emitted playlist costs no queries and no downloads.
            val done = mutableSetOf<String>()

            fun take(request: Request) =
                request.songs.filter { it.id !in done && isAnalyzable(it) }.forEach { pending.getOrPut(it.id) { it to request.playlistId } }
            while (true) {
                if (pending.isEmpty()) take(requests.receive())
                while (true) take(requests.tryReceive().getOrNull() ?: break)
                val (song, playlistId) = pending.values.firstOrNull() ?: continue
                pending.remove(song.id)
                if (!isWanted(playlistId)) continue
                done += song.id
                try {
                    if (!isAnalyzed(song.id)) analyze(song)?.let { store(it) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    onError(song, error)
                }
            }
        }
    }

    fun enqueue(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        requests.trySend(Request(playlistId, songs))
    }

    private fun isAnalyzable(song: SongItem): Boolean =
        !song.isLocal && !song.isPodcast && (song.duration ?: Long.MAX_VALUE) <= MAX_ANALYZED_SECONDS
}
