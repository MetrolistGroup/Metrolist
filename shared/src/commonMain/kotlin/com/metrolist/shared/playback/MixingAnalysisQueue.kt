package com.metrolist.shared.playback

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.MixedPlaylists
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

// ponytail: whole-song analysis holds the decoded audio in memory; longer or unknown-length songs (DJ sets, podcasts) are skipped.
private const val MAX_ANALYZED_SECONDS = 10 * 60L

// The playing song and the ones right after it, whose transitions are needed first.
private const val PRIORITY_SONGS = 4

/** A song that can be analyzed later, once what it is waiting for is there. */
class AnalysisDeferredException : Exception()

/**
 * Analyzes the songs of mixed playlists one at a time and stores each result: the first of [upNext] (the queue from the
 * playing song on) go first, the rest in request order. [analyze] returns null when
 * a song cannot be analyzed (no audio, decode failure); it is not retried until the app restarts. It throws
 * [AnalysisDeferredException] when the song only has to wait (metered network, components missing); those songs are tried again
 * when [retry] emits. Songs are dropped once their playlist is no longer mixed.
 */
class MixingAnalysisQueue(
    scope: CoroutineScope,
    private val isAnalyzed: suspend (String) -> Boolean,
    private val analyze: suspend (SongItem) -> SongAnalysisEntity?,
    private val store: suspend (SongAnalysisEntity) -> Unit,
    retry: Flow<*>,
    private val isWanted: (playlistId: String) -> Boolean = MixedPlaylists::isMixed,
    private val onError: (SongItem, Throwable) -> Unit = { _, _ -> },
    private val upNext: () -> List<SongItem> = { emptyList() },
) {
    private class Request(
        val playlistId: String,
        val songs: List<SongItem>,
    )

    private val requests = Channel<Request>(Channel.UNLIMITED)

    // Sent through the same channel, so it is handled after the song that is running now has been deferred.
    private val retryDeferred = Request("", emptyList())

    init {
        scope.launch { retry.collect { requests.send(retryDeferred) } }
        scope.launch {
            val pending = LinkedHashMap<String, Pair<SongItem, String>>()
            // Analyzed or attempted this session, so a re-emitted playlist costs no queries and no downloads.
            val done = mutableSetOf<String>()
            val deferred = LinkedHashMap<String, Pair<SongItem, String>>()

            fun take(request: Request) {
                if (request === retryDeferred) {
                    deferred.forEach { (id, entry) -> pending.getOrPut(id) { entry } }
                    deferred.clear()
                }
                request.songs.filter { it.id !in done && isAnalyzable(it) }.forEach { pending.getOrPut(it.id) { it to request.playlistId } }
            }
            while (true) {
                if (pending.isEmpty()) take(requests.receive())
                while (true) take(requests.tryReceive().getOrNull() ?: break)
                // Read for every song, so a song change moves what comes next to the front.
                val next = upNext().take(PRIORITY_SONGS).firstNotNullOfOrNull { pending[it.id] }
                val (song, playlistId) = next ?: pending.values.firstOrNull() ?: continue
                pending.remove(song.id)
                deferred.remove(song.id)
                if (!isWanted(playlistId)) continue
                done += song.id
                try {
                    if (!isAnalyzed(song.id)) analyze(song)?.let { store(it) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: AnalysisDeferredException) {
                    done -= song.id
                    deferred[song.id] = song to playlistId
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
