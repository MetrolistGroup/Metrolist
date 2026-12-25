/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.state.playback

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.metrolist.desktop.state.app.AppState
import com.metrolist.shared.api.artwork.CanvasContentSource
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.artworkExplicitness
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.playback.automix.AutomixTimeline
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DesktopAnimatedArtwork(
    private val scope: CoroutineScope,
    private val currentBlend: () -> AutomixArtworkState?,
) {
    private val directCanvasProvider get() = AppState.directCanvasProvider
    private var currentTrack: SongItem? = null
    private var _animatedCoverUrl: String? by mutableStateOf(null)
    var animatedCoverSongId: String? by mutableStateOf(null)
        private set
    val animatedCoverUrl: String?
        get() = resolvedAnimatedCoverUrl(currentTrack, _animatedCoverUrl, animatedCoverSongId)
    private var animatedCoverFetchJob: Job? = null
    private var prepared: Pair<AutomixTimeline, String>? = null
    private val canPreload get() = Settings.shared.enableAnimatedCovers && Settings.shared.isAnimatedArtworkAllowedOnNetwork()

    init {
        scope.launch {
            snapshotFlow {
                Triple(
                    Settings.shared.enableAnimatedCovers,
                    Settings.shared.animatedCoverResolution,
                    Settings.shared.canvasContentOrder,
                ) to Settings.shared.canvasEnabledSources
            }.distinctUntilChanged().collectLatest { (options, _) ->
                prepared = null
                val (enabled, _, _) = options
                if (enabled) {
                    currentTrack?.let(::fetchAnimatedCover)
                } else {
                    animatedCoverFetchJob?.cancel()
                    _animatedCoverUrl = null
                    animatedCoverSongId = null
                }
            }
        }
    }

    suspend fun preloadAnimatedCover(song: SongItem): String? {
        val blend = currentBlend() ?: return null
        if (!canPreload || blend.isComplete || blend.incomingSongId != song.id) return null
        if (song.id == currentTrack?.id) return animatedCoverUrl
        val artist = song.artists.joinToString(", ") { it.name }
        if (artist.isBlank()) return null
        val enabledSources = CanvasContentSource.parseEnabled(Settings.shared.canvasEnabledSources)
        val url = lookupAnimatedCover(song, artist, enabledSources) ?: return null
        if (!canPreload || currentBlend()?.timeline !== blend.timeline || currentTrack?.id != blend.outgoingSongId) return null
        // The visible player owns this result until promotion or cancellation of its effect.
        val result = blend.timeline to url
        prepared = result
        currentCoroutineContext().job.invokeOnCompletion { if (prepared === result) prepared = null }
        return url
    }

    fun updateTrack(
        effectiveTrack: SongItem?,
        startArtworkFetch: Boolean = true,
    ) {
        val previousTrack = currentTrack
        val incomingUrl =
            prepared?.let { (timeline, url) ->
                val blend = currentBlend() ?: return@let null
                url.takeIf { canPreload && blend.timeline === timeline && blend.incomingSongId == effectiveTrack?.id }
            }
        if (previousTrack?.id != effectiveTrack?.id) prepared = null
        val retainedCoverUrl =
            incomingUrl ?: retainedAnimatedCoverUrl(
                previousSongId = previousTrack?.id,
                nextSongId = effectiveTrack?.id,
                previousAlbumId = previousTrack?.album?.id,
                nextAlbumId = effectiveTrack?.album?.id,
                animatedCoverUrl = _animatedCoverUrl,
                animatedCoversEnabled = Settings.shared.enableAnimatedCovers,
            )

        if (retainedCoverUrl == null || incomingUrl != null) animatedCoverFetchJob?.cancel()

        currentTrack = effectiveTrack
        _animatedCoverUrl = retainedCoverUrl
        animatedCoverSongId = if (retainedCoverUrl != null) effectiveTrack?.id else null

        if (effectiveTrack != null && startArtworkFetch && retainedCoverUrl == null) fetchAnimatedCover(effectiveTrack)
    }

    private fun fetchAnimatedCover(song: SongItem) {
        if (!Settings.shared.enableAnimatedCovers) return
        val enabledSources = CanvasContentSource.parseEnabled(Settings.shared.canvasEnabledSources)
        if (CanvasContentSource.SPOTIFY_CANVAS !in enabledSources && CanvasContentSource.APPLE_MUSIC !in enabledSources) {
            animatedCoverFetchJob?.cancel()
            _animatedCoverUrl = null
            animatedCoverSongId = null
            return
        }
        val artist = song.artists.joinToString(", ") { it.name }
        if (artist.isBlank()) return
        val songId = song.id

        animatedCoverFetchJob?.cancel()
        animatedCoverFetchJob =
            scope.launch {
                val result = lookupAnimatedCover(song, artist, enabledSources)
                if (Settings.shared.enableAnimatedCovers && currentTrack?.id == songId) {
                    _animatedCoverUrl = result
                    animatedCoverSongId = songId
                }
            }
    }

    private suspend fun lookupAnimatedCover(
        song: SongItem,
        artist: String,
        enabledSources: Set<CanvasContentSource>,
    ): String? {
        val orderedSources = CanvasContentSource.parseOrder(Settings.shared.canvasContentOrder).filter { it in enabledSources }
        return withContext(Dispatchers.IO) {
            orderedSources.firstNotNullOfOrNull { source ->
                try {
                    when (source) {
                        CanvasContentSource.SPOTIFY_CANVAS -> {
                            directCanvasProvider.getSpotifyCanvas(
                                title = song.title,
                                artist = artist,
                                album = song.album?.name,
                                duration = song.duration?.times(1_000),
                                primaryArtist = song.artists.firstOrNull()?.name,
                            )
                        }

                        CanvasContentSource.APPLE_MUSIC -> {
                            AppState.animatedArtworkService
                                .fetchAnimatedCover(
                                    song.title,
                                    artist,
                                    song.album?.name,
                                    song.artworkExplicitness,
                                    includeTallVariant = false,
                                )?.url
                        }

                        CanvasContentSource.YOUTUBE_MUSIC_VIDEO -> {
                            null
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
}
