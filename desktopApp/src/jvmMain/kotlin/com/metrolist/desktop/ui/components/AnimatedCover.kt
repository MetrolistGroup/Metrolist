package com.metrolist.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import com.metrolist.shared.playback.AnimatedCoverPlayer
import com.metrolist.shared.playback.VideoFrame
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import kotlin.math.roundToInt
import org.jetbrains.skia.Canvas as SkiaCanvas

private const val BLUR_SAMPLE_MAX_SIDE = 64

internal val LocalSharedAnimatedCoverState = compositionLocalOf<AnimatedCoverState?> { null }

@Stable
class AnimatedCoverState internal constructor() {
    internal val player = AnimatedCoverPlayer()
    var frame by mutableStateOf<VideoFrame?>(null, neverEqualPolicy())
        internal set

    // The cover URL that produced [frame]; an old player can still publish frames while a new URL starts.
    @Volatile
    internal var frameUrl: String? = null
    var hasFrame by mutableStateOf(false)
        internal set
    var blurFrame by mutableStateOf<ImageBitmap?>(null)
        internal set
    internal var hasTargetSize by mutableStateOf(false)
    internal var targetViewport by mutableStateOf(IntSize.Zero)
    internal var fillViewport by mutableStateOf(true)
}

@Composable
fun rememberAnimatedCoverState(
    url: String?,
    active: Boolean = true,
    sampleBlur: Boolean = false,
): AnimatedCoverState {
    val state = remember { AnimatedCoverState() }
    val visible = LocalVisualWorkActive.current
    val latestActive by rememberUpdatedState(active)
    val latestSampleBlur by rememberUpdatedState(sampleBlur)

    DisposableEffect(url) {
        onDispose { state.blurFrame = null }
    }

    LaunchedEffect(state.player, url, visible) {
        if (state.frameUrl != url) {
            state.frame = null
            state.hasFrame = false
        }
        if (url == null) {
            state.hasFrame = false
            state.blurFrame = null
            return@LaunchedEffect
        }
        snapshotFlow { state.hasTargetSize }.first { it }
        val sampleQueue = Channel<VideoFrame>(capacity = Channel.CONFLATED)
        coroutineScope {
            val blurSampler =
                launch(Dispatchers.Default) {
                    for (sampledFrame in sampleQueue) {
                        if (!latestSampleBlur) continue
                        val sample = rasterizeFrameForBlur(sampledFrame)
                        if (sample != null) {
                            withContext(Dispatchers.Main) {
                                state.blurFrame = sample
                            }
                        }
                    }
                }
            try {
                state.player.play(
                    url = url,
                    active = combine(snapshotFlow { latestActive }, visible) { playing, shown -> playing && shown },
                ) { nextFrame ->
                    state.frameUrl = url
                    state.frame = nextFrame
                    val hasNext = nextFrame != null
                    if (state.hasFrame != hasNext) state.hasFrame = hasNext
                    if (latestSampleBlur) {
                        if (nextFrame == null) {
                            state.blurFrame = null
                        } else {
                            sampleQueue.trySend(nextFrame)
                        }
                    }
                }
            } finally {
                sampleQueue.close()
                blurSampler.cancel()
            }
        }
    }

    LaunchedEffect(state.player, state.targetViewport, state.fillViewport) {
        val viewport = state.targetViewport
        if (viewport.width > 0 && viewport.height > 0) {
            if (state.hasTargetSize) delay(320)
            state.player.setTargetSize(viewport.width, viewport.height, fillViewport = state.fillViewport)
            state.hasTargetSize = true
        }
    }

    return state
}

@Composable
fun AnimatedCover(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    active: Boolean = true,
    onFrameAvailabilityChanged: (Boolean) -> Unit = {},
    onFrame: ((ImageBitmap?) -> Unit)? = null,
    sharedState: AnimatedCoverState? = LocalSharedAnimatedCoverState.current,
    updateTargetSize: Boolean = true,
) {
    val state = sharedState ?: rememberAnimatedCoverState(url = url, active = active, sampleBlur = onFrame != null)
    val latestOnFrameAvailabilityChanged by rememberUpdatedState(onFrameAvailabilityChanged)
    val latestOnFrame by rememberUpdatedState(onFrame)

    LaunchedEffect(state.hasFrame) {
        latestOnFrameAvailabilityChanged(state.hasFrame)
    }

    if (onFrame != null) {
        LaunchedEffect(state.blurFrame) {
            latestOnFrame?.invoke(state.blurFrame)
        }
        DisposableEffect(Unit) {
            onDispose { latestOnFrame?.invoke(null) }
        }
    }

    // A renderer can become the active one without resizing, so publish its last measured size when it does.
    var measuredViewport by remember { mutableStateOf(IntSize.Zero) }
    val fillViewport = contentScale == ContentScale.Crop
    LaunchedEffect(state, updateTargetSize, measuredViewport, fillViewport) {
        if (updateTargetSize && measuredViewport.width > 0 && measuredViewport.height > 0) {
            state.targetViewport = measuredViewport
            state.fillViewport = fillViewport
        }
    }

    VideoRenderer(
        modifier = modifier.graphicsLayer(),
        contentScale = contentScale,
        frameProvider = { state.frame.takeIf { state.frameUrl == url } },
        onViewportSizeChanged = { width, height -> measuredViewport = IntSize(width, height) },
    )
}

private fun rasterizeFrameForBlur(frame: VideoFrame): ImageBitmap? {
    val maxSide = maxOf(frame.width, frame.height)
    if (maxSide <= 0) return null
    val scale = BLUR_SAMPLE_MAX_SIDE.toFloat() / maxSide
    val sampleWidth = (frame.width * scale).roundToInt().coerceAtLeast(1)
    val sampleHeight = (frame.height * scale).roundToInt().coerceAtLeast(1)
    val bitmap = Bitmap()
    if (!bitmap.allocN32Pixels(sampleWidth, sampleHeight)) {
        bitmap.close()
        return null
    }
    val drawn =
        SkiaCanvas(bitmap).use { skiaCanvas ->
            drawVideoFrame(
                frame = frame,
                canvas = skiaCanvas,
                width = sampleWidth.toFloat(),
                height = sampleHeight.toFloat(),
                contentScale = ContentScale.Fit,
            )
        }
    if (!drawn) {
        bitmap.close()
        return null
    }
    bitmap.setImmutable()
    return bitmap.asComposeImageBitmap()
}
