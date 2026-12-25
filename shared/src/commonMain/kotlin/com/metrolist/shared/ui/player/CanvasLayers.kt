package com.metrolist.shared.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import com.metrolist.shared.api.artwork.CanvasContentSource
import com.metrolist.shared.api.artwork.animatedArtworkSource
import com.metrolist.shared.api.artwork.animatedCoverCacheQuality
import com.metrolist.shared.api.artwork.selectAnimatedCoverUrl
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.viewmodels.PlayerViewModel.MusicVideoCanvas
import com.metrolist.shared.viewmodels.PlayerViewModel.SongUiModel
import kotlinx.coroutines.delay

internal const val CANVAS_CROSSFADE_DURATION_MS = 300

internal data class CanvasLayer(
    val songId: String,
    val url: String,
    val cacheKey: String?,
    val video: MusicVideoCanvas?,
    val source: CanvasContentSource,
    val tall: Boolean = false,
) {
    val key get() = (if (source == CanvasContentSource.APPLE_MUSIC) source.name else songId) to url
}

internal class CanvasLayers {
    // Two songs on the same album can have the same URL. Retire only the old renderer's frame.
    private val frames = mutableStateMapOf<Any, Pair<String, String>>()

    fun isReady(layer: CanvasLayer?): Boolean = layer != null && (layer.songId to layer.url) in frames.values

    var failed by mutableStateOf(emptySet<Pair<String, String>>())
    private var active by mutableStateOf<CanvasLayer?>(null)
    private var outgoing by mutableStateOf<CanvasLayer?>(null)

    val isVisible: Boolean
        get() = isReady(active) || isReady(outgoing)

    fun hasPresented(layer: CanvasLayer?): Boolean = layer != null && layer.key !in failed && (isReady(layer) || active?.key == layer.key)

    fun shouldRender(
        current: CanvasLayer?,
        contentState: PlayerContentState,
    ): Boolean = contentState.isSettled || (contentState.isVisible && hasPresented(current))

    fun updateCurrent(current: CanvasLayer?) {
        if (active?.key != current?.key) {
            if (current == null || isReady(current)) {
                outgoing = active?.takeIf { isReady(it) }
                active = current
            } else if (active?.key?.first != current.key.first) {
                active = null
            }
        } else if (active?.songId != current?.songId && isReady(current)) {
            // The next song on the same album keeps the renderer, and its frame now belongs to that song.
            active = current
        }
    }

    @Composable
    fun select(
        song: SongUiModel?,
        platform: PlayerPlatform,
        preferTall: Boolean,
        previous: SongUiModel? = null,
    ): CanvasLayer? {
        song ?: return null
        return remember(
            song,
            previous,
            platform,
            failed,
            Settings.shared.isCanvasEnabled,
            Settings.shared.enableAnimatedCovers,
            Settings.shared.canvasContentOrder,
            Settings.shared.canvasEnabledSources,
            Settings.shared.musicVideoPlaybackEnabled,
            Settings.shared.animatedCoverResolution,
            preferTall,
        ) { selectLayer(song, platform, preferTall, previous) }
    }

    private fun selectLayer(
        song: SongUiModel,
        platform: PlayerPlatform,
        preferTall: Boolean,
        previous: SongUiModel?,
    ): CanvasLayer? {
        val owners = setOf(song.id, CanvasContentSource.APPLE_MUSIC.name)
        val allFailedUrls = failed.filter { it.first in owners }.mapTo(mutableSetOf()) { it.second }
        // PlayerViewModel carries a playing album cover over to the next track on that album.
        val album = previous?.takeIf { it.albumId != null && it.albumId == song.albumId }
        val tallUrl = album?.appleMusicTallAnimatedCoverUrl ?: song.appleMusicTallAnimatedCoverUrl
        val appleUrl =
            tallUrl?.takeIf { preferTall && it !in allFailedUrls } ?: album?.appleMusicAnimatedCoverUrl ?: song.appleMusicAnimatedCoverUrl
        val url =
            selectAnimatedCoverUrl(
                canvasUrl = song.spotifyAnimatedCoverUrl,
                musicVideoUrl = song.musicVideoCanvas?.url,
                animatedCoverUrl = appleUrl,
                canvasState = song.canvasState,
                pendingSources = song.pendingCanvasSources,
                canvasEnabled = Settings.shared.isCanvasEnabled,
                animatedCoversEnabled = Settings.shared.enableAnimatedCovers,
                failedUrls = allFailedUrls,
                contentOrder = CanvasContentSource.parseOrder(Settings.shared.canvasContentOrder),
                enabledSources =
                    CanvasContentSource.parseEnabled(Settings.shared.canvasEnabledSources).let {
                        if (Settings.shared.musicVideoPlaybackEnabled) it else it - CanvasContentSource.YOUTUBE_MUSIC_VIDEO
                    },
            ) ?: return null
        val video = song.musicVideoCanvas?.takeIf { it.url == url }
        val cacheKey =
            when (url) {
                video?.url -> {
                    video.cacheKey
                }

                song.spotifyAnimatedCoverUrl -> {
                    platform.canvasCacheKey(song.id, CanvasContentSource.SPOTIFY_CANVAS, "")
                }

                else -> {
                    platform.canvasCacheKey(
                        song.albumId ?: song.id,
                        CanvasContentSource.APPLE_MUSIC,
                        animatedCoverCacheQuality(Settings.shared.animatedCoverResolution, url == tallUrl),
                    )
                }
            }
        val source = animatedArtworkSource(url, song.spotifyAnimatedCoverUrl, song.musicVideoCanvas?.url)
        return CanvasLayer(song.id, url, cacheKey, video, source, tall = url == tallUrl)
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    fun Render(
        current: CanvasLayer?,
        playing: Boolean,
        modifier: Modifier = Modifier,
        onFrame: ((ImageBitmap?) -> Unit)? = null,
        onError: (CanvasLayer) -> Unit = {},
        blending: Boolean = false,
        preview: Boolean = false,
    ) {
        // The backdrop owns both slots during Mix. Never retain a third video from a skip.
        if (!preview) {
            if (blending) {
                outgoing = null
                active = current?.takeIf { isReady(it) }
            } else {
                updateCurrent(current)
            }
        }
        val fading = outgoing.takeUnless { blending }
        val retained = active?.takeUnless { blending || it.key == current?.key || it.key == fading?.key }
        LaunchedEffect(fading?.key) {
            if (fading == null) return@LaunchedEffect
            delay(CANVAS_CROSSFADE_DURATION_MS.toLong())
            outgoing = null
        }
        Box(modifier) {
            listOfNotNull(
                current,
                retained,
                fading,
            ).distinctBy { it.key }.take(2).forEach { layer ->
                key(layer.key) {
                    val renderer = remember { Any() }
                    DisposableEffect(this@CanvasLayers) { onDispose { frames.remove(renderer) } }
                    if (renderer in frames && frames[renderer]?.first != layer.songId) {
                        SideEffect { frames[renderer] = layer.songId to layer.url }
                    }
                    val fade by animateFloatAsState(
                        if (renderer in frames && (layer.key == current?.key || layer.key == retained?.key)) 1f else 0f,
                        if (blending) MaterialTheme.motionScheme.defaultEffectsSpec() else tween(CANVAS_CROSSFADE_DURATION_MS),
                    )
                    AnimatedCoverVideo(
                        url = layer.url,
                        cacheKey = layer.cacheKey,
                        videoBytes = layer.video?.videoBytes,
                        clips = layer.video?.clips.orEmpty(),
                        playbackResource = layer.video?.resource,
                        headers =
                            layer.video
                                ?.resource
                                ?.headers
                                .orEmpty(),
                        playing = playing,
                        onFrame = if (layer.key == current?.key) onFrame else null,
                        onReadyChanged = {
                            if (it) frames[renderer] = layer.songId to layer.url else frames.remove(renderer)
                            if (!it && layer.key == current?.key) onFrame?.invoke(null)
                        },
                        onError = {
                            failed = failed + layer.key
                            if (layer.key == current?.key) onFrame?.invoke(null)
                            onError(layer)
                        },
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = fade },
                    )
                }
            }
        }
    }
}
