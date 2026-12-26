package com.metrolist.shared.repository

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.OfflineSongAvailability
import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.LyricsProvider
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koin.mp.KoinPlatform

/** Saves lyrics for the songs that play offline. Songs that already have lyrics are skipped. */
object OfflineLyricsDownload {
    sealed interface State {
        data object Idle : State

        data class Running(
            val checked: Int = 0,
            val total: Int? = null,
            val saved: Int = 0,
        ) : State

        data class Finished(
            val saved: Int,
        ) : State

        data object Failed : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    fun start() {
        if (job?.isActive == true) return
        _state.value = State.Running()
        job =
            scope.launch {
                try {
                    downloadMissing()
                    _state.update { State.Finished((it as? State.Running)?.saved ?: 0) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Logger.w("OfflineLyricsDownload", "Could not download lyrics", error)
                    _state.value = State.Failed
                }
            }
    }

    fun cancel() {
        job?.cancel()
        _state.value = State.Idle
    }

    private suspend fun downloadMissing() {
        val koin = KoinPlatform.getKoin()
        val lyrics = koin.get<LyricsRepository>()
        val dao = koin.get<MusicDatabase>().dao()
        val ids = koin.getOrNull<OfflineSongAvailability>()?.songIds() ?: dao.cachedAudioIds().first()
        val providers = Settings.shared.lyricsFetchProviders
        val missing =
            ids
                .chunked(500)
                .flatMap { dao.getSongsByIds(it) }
                .filterNot { it.song.isLocal || it.song.isEpisode }
                .map(Song::toSongItem)
                .filter { lyrics.getCachedLyrics(it.id, providers) == null }
        _state.value = State.Running(total = missing.size)
        val permits = Semaphore(CONCURRENT_SONGS)
        coroutineScope {
            missing.forEach { song ->
                launch {
                    permits.withPermit {
                        // Without a connection a lookup finds nothing, so the song stays available for the next run.
                        if (!PlaybackNetworkStateStore.current.connected) return@withPermit
                        val saved = saveLyrics(lyrics, song, providers)
                        _state.update { state ->
                            (state as? State.Running)?.copy(checked = state.checked + 1, saved = state.saved + if (saved) 1 else 0)
                                ?: state
                        }
                    }
                }
            }
        }
    }

    private suspend fun saveLyrics(
        lyrics: LyricsRepository,
        song: SongItem,
        providers: List<LyricsProvider>,
    ): Boolean =
        try {
            lyrics.prefetchDownloadLyrics(song, providers) != null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w("OfflineLyricsDownload", "Could not download lyrics for ${song.id}", error)
            false
        }

    private const val CONCURRENT_SONGS = 2
}

suspend fun LyricsRepository.prefetchDownloadLyrics(
    song: SongItem,
    preferredProviders: List<LyricsProvider>,
) = getLyrics(
    videoId = song.id,
    title = song.title,
    artist = song.artists.joinToString(", ") { it.name },
    duration = song.duration?.times(1000L),
    album = song.album?.name,
    preferredProviders = preferredProviders,
)
