package com.metrolist.desktop.state.playback

import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.desktop.storage.SongCacheManager
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.AutomixSources
import com.metrolist.shared.playback.automix.MixPreviewSource
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.youtube.extraction.models.toContentHints
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.context.GlobalContext

/** Background BeatWeave analysis (BPM, key, beats) of the songs in mixed playlists. */
object MixingAnalysis {
    private val database by lazy { GlobalContext.get().get<MusicDatabase>() }
    private val queue by lazy {
        Automix.analysisQueue(
            CoroutineScope(SupervisorJob() + Dispatchers.IO),
            database.dao(),
            PlayerState.queue.state,
            SongCacheManager.mixLocalAudio,
        ) { song, urgent ->
            // Only songs about to play or open in the editor are worth a download.
            if (urgent) {
                resourceOf(song)?.let { AutomixSources.file(it) }
            } else {
                localResourceOf(song)?.let { AutomixSources.file(it, AutomixSources.analysisDirectory) }
            }
        }
    }

    suspend fun awaitPair(
        playlistId: String,
        from: SongItem,
        to: SongItem,
    ) = queue.enqueueAndAwait(playlistId, listOf(from, to))

    fun enqueue(
        playlistId: String,
        songs: List<SongItem>,
    ) = queue.enqueue(playlistId, songs)

    fun focus(
        playlistId: String,
        songs: List<SongItem>,
    ) = queue.focus(playlistId, songs)

    fun unfocus(songs: List<SongItem>) = queue.unfocus(songs)

    private suspend fun localResourceOf(song: SongItem) =
        DownloadManager.getLocalPlaybackResource(song.id, song)
            ?: runCatching { SongCacheManager.getCachedPlaybackResource(song.id, song) }.getOrNull()
            ?: SongCacheManager.mixCapture(song.id)

    private suspend fun resourceOf(song: SongItem) =
        localResourceOf(song)
            ?: PlayerState.fetchPlaybackResource(song.id, song.toContentHints().copy(wantVideo = false), song = song)

    /** A complete local copy of [song] with its loudness gain, for the transition editor's live preview. */
    suspend fun previewSource(song: SongItem): MixPreviewSource? {
        val resource = resourceOf(song) ?: return null
        val file = AutomixSources.file(resource) ?: return null
        return MixPreviewSource(file.path, resource.normalizationGain())
    }
}
