package com.metrolist.shared.viewmodels

import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.model.LyricsProvider
import com.metrolist.shared.model.LyricsWithProvider
import com.metrolist.shared.model.MlxDocument
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.model.lyricsProviderLabel
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.playback.automix.AutomixInteraction
import com.metrolist.shared.playback.automix.automixCanDownload
import com.metrolist.shared.playback.automix.automixDownloadPermission
import com.metrolist.shared.repository.LyricsRepository
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/** One prepared document per armed pair. The current song's loader adopts the same entries at handoff. */
class AutomixLyricsPreloader(
    private val repository: () -> LyricsRepository,
) {
    class Prepared internal constructor(
        val source: LyricsWithProvider,
        val document: MlxDocument,
        val state: LyricsUiState,
        val cacheOnly: Boolean,
        internal val providers: List<LyricsProvider>,
        internal val preferWords: Boolean,
    )

    private var prepared: Prepared? = null
    private val revision = MutableStateFlow(0L)
    private var transition: AutomixInteraction? = null
    private var artwork: StateFlow<AutomixArtworkState?>? = null
    private val incoming = MutableStateFlow<LyricsUiState?>(null)
    val incomingLyrics = incoming.asStateFlow()

    fun invalidate(songId: String) {
        if (artwork?.value?.incomingSong?.id != songId) return
        prepared = null
        incoming.value = null
        revision.value++
    }

    fun ready(songId: String?): Prepared? =
        prepared?.takeIf {
            it.state.songId == songId && artwork?.value?.interaction === transition &&
                it.providers == Settings.shared.lyricsFetchProviders && it.preferWords == Settings.shared.preferWordSyncedLyrics
        }

    suspend fun follow(artwork: StateFlow<AutomixArtworkState?>) {
        this.artwork = artwork
        var finished = false
        var followed = revision.value
        artwork
            .distinctUntilChanged { a, b -> a?.interaction === b?.interaction && a?.beforeBlend == b?.beforeBlend }
            .combine(revision) { mix, request -> mix to request }
            .collectLatest { (mix, request) ->
                // Edited lyrics need another preparation for the same blend.
                if (request != followed) {
                    followed = request
                    finished = false
                }
                if (mix?.interaction !== transition) {
                    transition = mix?.interaction
                    prepared = null
                    incoming.value = null
                    finished = false
                }
                if (mix == null || mix.isComplete || finished) return@collectLatest
                // Cancel provider searches at blend start or on loss of download permission.
                val permission = if (mix.beforeBlend) automixDownloadPermission() else flowOf(false)
                permission.collectLatest preload@{ allowed ->
                    if (finished || (!allowed && prepared != null)) return@preload
                    try {
                        val result = withContext(Dispatchers.Default) { repository().prepare(mix, allowed) }
                        if (revision.value != request) return@preload
                        prepared = result
                        incoming.value = prepared?.state
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // A missed preload leaves the regular song change and its normal retry path intact.
                    }
                    finished = allowed && prepared?.cacheOnly != true
                }
            }
    }

    private val AutomixArtworkState.beforeBlend: Boolean get() = !isComplete && positionMs < startMs

    private suspend fun LyricsRepository.prepare(
        mix: AutomixArtworkState,
        allowed: Boolean,
    ): Prepared? {
        val song = mix.incomingSong
        val artist = song.artists.joinToString { it.name }
        val providers = Settings.shared.lyricsFetchProviders
        val preferWords = Settings.shared.preferWordSyncedLyrics
        val current = artwork?.value?.takeIf { it.interaction === mix.interaction && !it.isComplete } ?: return null
        val cacheOnly = !allowed || !current.beforeBlend || !automixCanDownload()
        val source =
            if (!cacheOnly) {
                getLyrics(
                    videoId = song.id,
                    title = song.title,
                    artist = artist,
                    duration = song.duration?.takeIf { it > 0 }?.times(1000L) ?: mix.incomingDurationMs.takeIf { it > 0 },
                    album = song.album?.name,
                    preferredProviders = providers,
                    isVideoContext = song.isVideoSong,
                )
            } else {
                getCachedLyrics(song.id, providers, isVideoContext = song.isVideoSong)
            } ?: return null
        val document = LyricsUtils.parseMlxDocument(source.lyrics) ?: return null
        if (!LyricsUtils.hasPlaybackTiming(document.lines)) return null
        val entries =
            enrichLyricsEntries(
                song.id,
                document.lines,
                allowRemoteTranslation = false,
                allowDictionaryDownload = !cacheOnly && artwork?.value?.beforeBlend == true && automixCanDownload(),
            )
        return Prepared(
            source,
            document,
            LyricsUiState(
                songId = song.id,
                lyrics = entries,
                rawLyrics = source.lyrics,
                agents = document.agents,
                songwriters = document.song.songwriters,
                provider = lyricsProviderLabel(source.provider, document),
                queryTitle = song.title,
                queryArtist = artist,
                timingOffsetMs = getLyricsOffset(song.id),
            ),
            cacheOnly,
            providers,
            preferWords,
        )
    }
}
