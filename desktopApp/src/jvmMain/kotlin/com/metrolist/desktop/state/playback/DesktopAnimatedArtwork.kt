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
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DesktopAnimatedArtwork(
    private val scope: CoroutineScope,
) {
    private val directCanvasProvider get() = AppState.directCanvasProvider
    private var currentTrack: SongItem? = null
    private var _animatedCoverUrl: String? by mutableStateOf(null)
    var animatedCoverSongId: String? by mutableStateOf(null)
        private set
    val animatedCoverUrl: String?
        get() = resolvedAnimatedCoverUrl(currentTrack, _animatedCoverUrl, animatedCoverSongId)
    private var animatedCoverFetchJob: Job? = null

    init {
        scope.launch {
            snapshotFlow {
                Triple(
                    Settings.shared.enableAnimatedCovers,
                    Settings.shared.animatedCoverResolution,
                    Settings.shared.canvasContentOrder,
                ) to Settings.shared.canvasEnabledSources
            }.distinctUntilChanged().collectLatest { (options, _) ->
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

    fun updateTrack(
        effectiveTrack: SongItem?,
        startArtworkFetch: Boolean = true,
    ) {
        val previousTrack = currentTrack
        val retainedCoverUrl =
            retainedAnimatedCoverUrl(
                previousSongId = previousTrack?.id,
                nextSongId = effectiveTrack?.id,
                previousAlbumId = previousTrack?.album?.id,
                nextAlbumId = effectiveTrack?.album?.id,
                animatedCoverUrl = _animatedCoverUrl,
                animatedCoversEnabled = Settings.shared.enableAnimatedCovers,
            )

        if (retainedCoverUrl == null) animatedCoverFetchJob?.cancel()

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
        val orderedSources = CanvasContentSource.parseOrder(Settings.shared.canvasContentOrder).filter { it in enabledSources }

        animatedCoverFetchJob?.cancel()
        animatedCoverFetchJob =
            scope.launch {
                val result =
                    withContext(Dispatchers.IO) {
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
                                            videoId = song.id.takeUnless { song.isLocal || song.isUploaded },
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
                if (Settings.shared.enableAnimatedCovers && currentTrack?.id == songId) {
                    _animatedCoverUrl = result
                    animatedCoverSongId = songId
                }
            }
    }
}
