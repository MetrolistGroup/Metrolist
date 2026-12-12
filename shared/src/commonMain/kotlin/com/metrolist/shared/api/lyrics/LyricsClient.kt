/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.lyrics

import com.metrolist.shared.model.LyricsProvider
import com.metrolist.shared.model.LyricsTimingKind
import com.metrolist.shared.model.LyricsWithProvider
import com.metrolist.shared.network.QuietHttpFailures
import com.metrolist.shared.repository.prefersLyrics
import com.metrolist.shared.repository.usableProviderLyrics
import com.metrolist.shared.settings.Settings
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

interface LyricsFetcher {
    suspend fun getLyrics(
        title: String,
        artist: String,
        duration: Long?,
        album: String? = null,
        videoId: String? = null,
        provider: LyricsProvider = LyricsProvider.AUTO,
        isVideoContext: Boolean = false,
        singleAttempt: Boolean = false,
    ): LyricsWithProvider?

    suspend fun getLyricsResults(
        title: String,
        artist: String,
        duration: Long?,
        album: String? = null,
        videoId: String? = null,
        provider: LyricsProvider = LyricsProvider.AUTO,
        isVideoContext: Boolean = false,
    ): List<LyricsWithProvider> = listOfNotNull(getLyrics(title, artist, duration, album, videoId, provider, isVideoContext))
}

class LyricsClient(
    httpClient: HttpClient,
    youtubeLyricsApi: YouTubeLyricsApi,
    private val lyprioLyricsProvider: LyprioLyricsProvider?,
) : LyricsFetcher {
    private val betterLyricsProvider = BetterLyricsProvider(httpClient)
    private val unisonLyricsProvider = UnisonProvider(httpClient)
    private val limusicLyricsProvider = LimusicLyricsProvider(httpClient)
    private val lrcLibProvider = LrcLibLyricsProvider(httpClient)
    private val lrcredLyricsProvider = LrcredLyricsProvider(httpClient)
    private val simpMusicProvider = SimpMusicLyricsProvider(httpClient)
    private val kuGouLyricsProvider = KuGouLyricsProvider(httpClient)
    private val paxsenixLyricsProvider = PaxsenixLyricsProvider(httpClient)
    private val youtubeLyricsProvider = YouTubeLyricsProvider(youtubeLyricsApi)
    private val youtubeSubtitleLyricsProvider = YouTubeSubtitleLyricsProvider(youtubeLyricsApi)

    // Lyrics sources fail for many outside reasons; their errors and timeouts are not worth logging.
    override suspend fun getLyrics(
        title: String,
        artist: String,
        duration: Long?,
        album: String?,
        videoId: String?,
        provider: LyricsProvider,
        isVideoContext: Boolean,
        singleAttempt: Boolean,
    ): LyricsWithProvider? =
        withContext(QuietHttpFailures) { fetchLyrics(title, artist, duration, album, videoId, provider, isVideoContext, singleAttempt) }

    private suspend fun fetchLyrics(
        title: String,
        artist: String,
        duration: Long?,
        album: String?,
        videoId: String?,
        provider: LyricsProvider,
        isVideoContext: Boolean,
        singleAttempt: Boolean = false,
    ): LyricsWithProvider? {
        val durationMs = duration ?: 0L
        val durationSec = durationMs / 1000
        return when (provider) {
            LyricsProvider.USER -> {
                null
            }

            LyricsProvider.LYPRIO -> {
                val lyprio = checkNotNull(lyprioLyricsProvider) { "Lyprio is not configured" }
                lyprio.getLyrics(title, artist, duration, album, videoId)
            }

            LyricsProvider.BETTERLYRICS -> {
                result("BetterLyrics") { betterLyricsProvider.getLyrics(title, artist, duration, album) }
            }

            LyricsProvider.LRCRED -> {
                result("lrc.red") { lrcredLyricsProvider.getLyrics(title, artist, duration, album, videoId, singleAttempt = singleAttempt) }
            }

            LyricsProvider.UNISON -> {
                result("Unison") { unisonLyricsProvider.getLyrics(title, artist, duration, album, videoId, isVideoContext) }
            }

            LyricsProvider.LIMUSIC -> {
                result("Limusic") { videoId?.let { limusicLyricsProvider.getLyrics(it, title, artist, isVideoContext) } }
            }

            LyricsProvider.SIMPMUSIC -> {
                result("SimpMusic") { videoId?.let { simpMusicProvider.getLyrics(it, duration) } }
            }

            LyricsProvider.LRCLIB -> {
                result("LrcLib") { lrcLibProvider.getLyrics(title, artist, duration, album, singleAttempt) }
            }

            LyricsProvider.KUGOU -> {
                result("KuGou") { kuGouLyricsProvider.getLyrics(title, artist, durationSec.toInt(), album) }
            }

            LyricsProvider.PAXSENIX -> {
                result("Paxsenix") { paxsenixLyricsProvider.getLyrics(title, artist, duration, album) }
            }

            LyricsProvider.YOUTUBESUBTITLE -> {
                result("YouTube Subtitle") { videoId?.let { youtubeSubtitleLyricsProvider.getLyricsOrNull(it) } }
            }

            LyricsProvider.YOUTUBE -> {
                result("YouTube Music") { videoId?.let { youtubeLyricsProvider.getLyrics(it) } }
            }

            LyricsProvider.AUTO -> {
                var failure: Exception? = null
                var lyrics: LyricsWithProvider? = null
                val providers =
                    LyricsProvider.automaticFetchOrder(
                        LyricsProvider.preferredProvidersForFetch(
                            LyricsProvider.parseUserOrderFromStoredCsv(Settings.shared.lyricsProviderOrder),
                            LyricsProvider.parseEnabledFromStoredCsv(Settings.shared.lyricsEnabledProviders),
                            Settings.shared.lyricsYoutubeCaptionsEnabled,
                        ),
                    )
                val preferWords = Settings.shared.preferWordSyncedLyrics
                val preferredTiming = if (preferWords) LyricsTimingKind.WORD_SYNCED else LyricsTimingKind.LINE_SYNCED
                for (candidate in providers) {
                    try {
                        val result =
                            getLyrics(
                                title,
                                artist,
                                duration,
                                album,
                                videoId,
                                candidate,
                                isVideoContext,
                                singleAttempt = candidate in LyricsProvider.lyprioFallbacks,
                            )
                        if (result != null) {
                            val parsed = LyricsUtils.parseLyrics(result.lyrics)
                            if (usableProviderLyrics(parsed) &&
                                lyrics?.let { !prefersLyrics(result, it, providers, preferWords) } != true
                            ) {
                                lyrics = result
                            }
                        }
                        if (lyrics?.let { lyricsTimingKind(LyricsUtils.parseLyrics(it.lyrics)) >= preferredTiming } == true) break
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        failure = error
                    }
                }

                if (lyrics == null) failure?.let { throw it }
                lyrics
            }
        }
    }

    override suspend fun getLyricsResults(
        title: String,
        artist: String,
        duration: Long?,
        album: String?,
        videoId: String?,
        provider: LyricsProvider,
        isVideoContext: Boolean,
    ): List<LyricsWithProvider> =
        withContext(QuietHttpFailures) {
            if (provider == LyricsProvider.LYPRIO) {
                val lyprio = checkNotNull(lyprioLyricsProvider) { "Lyprio is not configured" }
                lyprio.getLyricsResults(title, artist, duration, album, videoId).map { LyricsWithProvider(it, "Lyprio") }
            } else {
                listOfNotNull(fetchLyrics(title, artist, duration, album, videoId, provider, isVideoContext))
            }
        }

    private suspend fun result(
        provider: String,
        fetch: suspend () -> String?,
    ): LyricsWithProvider? = fetch()?.let { LyricsWithProvider(it, provider) }
}
