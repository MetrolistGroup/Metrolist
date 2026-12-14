@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.player

import android.graphics.Outline
import android.view.LayoutInflater
import android.view.View
import android.view.ViewOutlineProvider
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.metrolist.android.R
import com.metrolist.android.extensions.findActivity
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.enter_fullscreen
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.player.LocalPlayerPositionActive
import org.jetbrains.compose.resources.stringResource
import timber.log.Timber

private const val MUSIC_VIDEO_TAG = "MusicVideo"

@Composable
fun MusicVideoSurface(
    player: Player?,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    fillContainer: Boolean = false,
    cropVideoToFill: Boolean = fillContainer,
    showControls: Boolean = true,
    showPlaceholder: Boolean = true,
    onFullscreenClick: (() -> Unit)? = null,
    onPlayerError: ((PlaybackException) -> Unit)? = null,
) {
    var hasFrame by remember(player) {
        mutableStateOf(false)
    }
    var videoAspectRatio by remember(player) { mutableStateOf(player?.videoSize?.aspectRatioOrNull()) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    val currentOnPlayerError by rememberUpdatedState(onPlayerError)
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val outlineProvider =
        remember(cornerRadius, density) {
            RoundedCornerOutlineProvider(with(density) { cornerRadius.toPx() })
        }
    val targetResizeMode =
        if (cropVideoToFill) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    val isVideoReady = hasFrame
    val videoAlpha by animateFloatAsState(
        targetValue = if (isVideoReady) 1f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "musicVideoFade",
    )

    DisposableEffect(player, lifecycleOwner) {
        Timber.tag(MUSIC_VIDEO_TAG).d(
            "surface effect start player=%s mediaId=%s lifecycle=%s",
            player.logId(),
            player?.currentMediaItem?.mediaId,
            lifecycleOwner.lifecycle.currentState,
        )
        val listener =
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    Timber.tag(MUSIC_VIDEO_TAG).d(
                        "surface first frame player=%s mediaId=%s positionMs=%d view=%s",
                        player.logId(),
                        player?.currentMediaItem?.mediaId,
                        player?.currentPosition ?: 0L,
                        playerView.logId(),
                    )
                    hasFrame = true
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    Timber.tag(MUSIC_VIDEO_TAG).d(
                        "surface video size player=%s mediaId=%s width=%d height=%d pixelRatio=%s",
                        player.logId(),
                        player?.currentMediaItem?.mediaId,
                        videoSize.width,
                        videoSize.height,
                        videoSize.pixelWidthHeightRatio,
                    )
                    videoAspectRatio = videoSize.aspectRatioOrNull()
                }

                override fun onMediaItemTransition(
                    mediaItem: MediaItem?,
                    reason: Int,
                ) {
                    Timber.tag(MUSIC_VIDEO_TAG).d(
                        "surface media transition player=%s mediaId=%s reason=%d",
                        player.logId(),
                        mediaItem?.mediaId,
                        reason,
                    )
                    // Replacing the current queue entry with its music-video counterpart updates the session mediaId
                    // after the first video frame has already rendered on this surface; keep the frame visible.
                    if (
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                        hasFrame &&
                        player?.playbackState == Player.STATE_READY
                    ) {
                        return
                    }
                    hasFrame = false
                    videoAspectRatio = null
                }

                override fun onPlayerError(error: PlaybackException) {
                    Timber.tag(MUSIC_VIDEO_TAG).e(
                        error,
                        "surface player error player=%s mediaId=%s code=%d positionMs=%d",
                        player.logId(),
                        player?.currentMediaItem?.mediaId,
                        error.errorCode,
                        player?.currentPosition ?: 0L,
                    )
                    hasFrame = false
                    currentOnPlayerError?.invoke(error)
                }
            }
        val lifecycleObserver =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        Timber.tag(MUSIC_VIDEO_TAG).d(
                            "surface lifecycle attach player=%s view=%s event=%s",
                            player.logId(),
                            playerView.logId(),
                            event,
                        )
                        playerView?.player = player
                    }

                    Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                        Timber.tag(MUSIC_VIDEO_TAG).d(
                            "surface lifecycle detach player=%s view=%s event=%s",
                            player.logId(),
                            playerView.logId(),
                            event,
                        )
                        hasFrame = false
                        playerView?.player = null
                    }

                    else -> {}
                }
            }
        player?.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "surface effect dispose player=%s mediaId=%s view=%s",
                player.logId(),
                player?.currentMediaItem?.mediaId,
                playerView.logId(),
            )
            player?.removeListener(listener)
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            playerView?.player = null
        }
    }

    if (player == null) return

    val connection = checkNotNull(LocalPlayerConnection.current)
    val wantsPlayback by connection.wantsPlaybackState.collectAsState()
    val playbackState by connection.playbackState.collectAsState()
    val castState by connection.castState.collectAsState()
    val keepScreenOn =
        wantsPlayback && playbackState != PlayerConnection.PlaybackState.IDLE &&
            playbackState != PlayerConnection.PlaybackState.ENDED && !castState.isConnected && LocalPlayerPositionActive.current

    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier =
            modifier
                .then(
                    if (!cropVideoToFill) {
                        Modifier.wrapContentSize().aspectRatio(musicVideoContainerAspectRatio(videoAspectRatio))
                    } else {
                        Modifier
                    },
                ).clip(shape)
                .then(if (showPlaceholder) Modifier.background(Color.Black) else Modifier),
    ) {
        if (showPlaceholder && videoAlpha < 1f) {
            AsyncImage(
                url = artworkUrl,
                contentDescription = null,
                contentScale = if (fillContainer) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        AndroidView(
            factory = { context ->
                LayoutInflater
                    .from(context)
                    .inflate(R.layout.music_video_player_view, null, false)
                    .let { it as PlayerView }
                    .also {
                        playerView = it
                        Timber.tag(MUSIC_VIDEO_TAG).d(
                            "PlayerView created view=%s player=%s layout=embedded surfaceType=texture fill=%s",
                            it.logId(),
                            player.logId(),
                            fillContainer,
                        )
                    }
            },
            update = { view ->
                view.keepScreenOn = keepScreenOn
                if (view.resizeMode != targetResizeMode) {
                    view.resizeMode = targetResizeMode
                }
                if (view.outlineProvider !== outlineProvider) {
                    view.outlineProvider = outlineProvider
                    view.clipToOutline = true
                    view.invalidateOutline()
                }
                val visiblePlayer = player.takeIf { lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
                if (view.player !== visiblePlayer) {
                    Timber.tag(MUSIC_VIDEO_TAG).d(
                        "PlayerView player changed view=%s oldPlayer=%s newPlayer=%s lifecycle=%s",
                        view.logId(),
                        view.player.logId(),
                        visiblePlayer.logId(),
                        lifecycleOwner.lifecycle.currentState,
                    )
                    view.player = visiblePlayer
                }
            },
            onRelease = { view ->
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "PlayerView released view=%s player=%s mediaId=%s",
                    view.logId(),
                    player.logId(),
                    player.currentMediaItem?.mediaId,
                )
                view.player = null
                if (playerView === view) playerView = null
            },
            modifier =
                Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .alpha(if (showPlaceholder) videoAlpha else 0f),
        )

        if (showControls && isVideoReady) {
            Row(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onFullscreenClick != null) {
                    FilledTonalIconButton(
                        onClick = onFullscreenClick,
                        colors =
                            IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = Color.White.copy(alpha = 0.15f),
                                contentColor = Color.White,
                            ),
                        modifier = Modifier.size(40.dp, 32.dp),
                        shapes = IconButtonDefaults.shapes(shape = RoundedCornerShape(16.dp)),
                    ) {
                        Icon(
                            imageVector = MetrolistIcons.Default.Fullscreen,
                            contentDescription = stringResource(Res.string.enter_fullscreen),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

internal fun musicVideoContainerAspectRatio(videoAspectRatio: Float?): Float =
    videoAspectRatio?.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_VIDEO_ASPECT_RATIO

private const val DEFAULT_VIDEO_ASPECT_RATIO = 16f / 9f

private class RoundedCornerOutlineProvider(
    private val radiusPx: Float,
) : ViewOutlineProvider() {
    override fun getOutline(
        view: View,
        outline: Outline,
    ) {
        outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
    }
}

private fun VideoSize.aspectRatioOrNull(): Float? {
    if (width <= 0 || height <= 0) return null
    return ((width * pixelWidthHeightRatio) / height).takeIf { it.isFinite() && it > 0f }
}

private fun Any?.logId(): String =
    this?.let { "${it::class.java.simpleName}@${Integer.toHexString(System.identityHashCode(it))}" } ?: "none"
