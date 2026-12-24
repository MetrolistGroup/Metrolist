package com.metrolist.shared.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.ArcMode
import androidx.compose.animation.core.PathEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Scale
import com.metrolist.shared.playback.automix.AUTOMIX_ARTWORK_PREPARE_DURATION_MS
import com.metrolist.shared.playback.automix.AUTOMIX_ARTWORK_SETTLE_DURATION_MS
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

private const val PREPARE_MS = AUTOMIX_ARTWORK_PREPARE_DURATION_MS
private const val MOVE_MS = 1_000
private const val SETTLE_MS = AUTOMIX_ARTWORK_SETTLE_DURATION_MS
private const val UNMORPH_MS = SETTLE_MS - MOVE_MS
private const val DEGREES_PER_SECOND = 30f
private const val DECK_SIZE = .54f

private val ArtworkEmphasizedEasing =
    PathEasing(
        Path().apply {
            moveTo(0f, 0f)
            cubicTo(.05f, 0f, .133333f, .06f, .166666f, .4f)
            cubicTo(.208333f, .82f, .25f, 1f, 1f, 1f)
        },
    )

private enum class ArtworkStage {
    OUTGOING,
    MIXING,
    INCOMING,
}

private data class ArtworkMotion(
    val positionMs: Float,
    val rotation: Float = 0f,
    val settleMs: Float = 0f,
    val finishRotation: Float = 0f,
    val reducedMotion: Boolean = false,
) {
    val settled: Boolean get() = settleMs >= SETTLE_MS
}

/**
 * Draws [normalArtwork] until a rendered Automix splice is close, then two decks that follow it;
 * their painters survive every layout endpoint.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun AutomixArtwork(
    currentSongId: String?,
    currentUrl: String?,
    transition: AutomixArtworkState?,
    contentDescription: String?,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    normalArtwork: @Composable () -> Unit,
) {
    val active =
        transition?.takeIf {
            it.positionMs >= it.startMs - PREPARE_MS &&
                (currentSongId == it.outgoingSongId || currentSongId == it.incomingSongId)
        }
    val motion = active?.let { key(it.clock) { rememberArtworkMotion(it) } }
    val normalVisible = motion == null || (motion.settled && active.isComplete && currentSongId == active.incomingSongId)
    Box(modifier, contentAlignment = Alignment.Center) {
        // Kept mounted, so returning to the cover does not reload it.
        Box(
            Modifier
                .fillMaxSize()
                .then(if (normalVisible) Modifier else Modifier.clearAndSetSemantics {})
                .graphicsLayer { alpha = if (normalVisible) 1f else 0f },
        ) {
            normalArtwork()
        }
        if (active == null || motion == null || normalVisible) return@Box
        BoxWithConstraints(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
            val artworkWidth = maxWidth
            val artworkHeight = maxHeight
            val side = minOf(maxWidth, maxHeight)
            // Decode once at the largest displayed size, before the incoming deck appears. Matching
            // shared elements draw the same painter.
            val decodeSize = with(LocalDensity.current) { (maxOf(maxWidth, maxHeight).toPx() * 1.14f).roundToInt().coerceAtLeast(1) }
            val outgoingUrl =
                remember(active.transitionId) {
                    if (currentSongId == active.outgoingSongId) currentUrl ?: active.outgoingArtworkUrl else active.outgoingArtworkUrl
                }
            val painters =
                listOf(outgoingUrl, active.incomingArtworkUrl)
                    .distinct()
                    .associateWith { url -> key(url) { rememberArtworkPainter(url, decodeSize) } }
            val finished = active.isComplete || motion.positionMs >= active.endMs
            val separated = motion.positionMs >= active.startMs - MOVE_MS
            val stage =
                when {
                    finished -> ArtworkStage.INCOMING
                    separated -> ArtworkStage.MIXING
                    else -> ArtworkStage.OUTGOING
                }
            val preparation =
                ((motion.positionMs - (active.startMs - PREPARE_MS + 200L)) / (PREPARE_MS - MOVE_MS - 200f))
                    .coerceIn(0f, 1f)
            val morphProgress =
                when {
                    motion.reducedMotion -> if (finished) 0f else 1f
                    finished -> 1f - ArtworkEmphasizedEasing.transform(((motion.settleMs - MOVE_MS) / UNMORPH_MS).coerceIn(0f, 1f))
                    else -> smoothStep(preparation)
                }
            val enlargement =
                if (motion.reducedMotion) {
                    1f
                } else {
                    1f + .14f *
                        ArtworkEmphasizedEasing.transform(
                            ((motion.positionMs - (active.startMs - PREPARE_MS)) / 1_200f).coerceIn(0f, 1f),
                        )
                }
            // Cookie12 has 30-degree symmetry. Coast to the next equivalent orientation, then use
            // zero degrees for the reverse morph; the photograph never changes orientation.
            val rotation =
                when {
                    motion.reducedMotion || !separated -> 0f
                    finished && motion.settleMs >= MOVE_MS -> 0f
                    finished -> coastingRotation(motion.finishRotation, motion.settleMs / MOVE_MS)
                    else -> motion.rotation
                }
            val radius = if (side.value > 0f) (cornerRadius / side).coerceIn(0f, .5f) else 0f
            val outline =
                remember(radius) {
                    ProgressiveCookieOutline(
                        Morph(
                            RoundedPolygon.rectangle(width = 1f, height = 1f, rounding = CornerRounding(radius)).normalized(),
                            MaterialShapes.Cookie12Sided,
                        ),
                    )
                }
            val duration = if (motion.reducedMotion) 0 else MOVE_MS
            val boundsTransform =
                remember(duration) {
                    BoundsTransform { initial, target ->
                        keyframes {
                            durationMillis = duration
                            initial at 0 using ArcMode.ArcBelow using ArtworkEmphasizedEasing
                            target at duration
                        }
                    }
                }
            // Match the staggered reference in physical coordinates, including in RTL layouts.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                SharedTransitionLayout(Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = stage,
                        transitionSpec = {
                            (EnterTransition.None togetherWith ExitTransition.None).using(SizeTransform(clip = false))
                        },
                        modifier = Modifier.fillMaxSize(),
                        label = "automixArtworkPlacement",
                    ) { target ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (target != ArtworkStage.INCOMING) {
                                ArtworkImage(
                                    painter = painters.getValue(outgoingUrl),
                                    contentDescription = contentDescription,
                                    modifier =
                                        Modifier
                                            .align(if (target == ArtworkStage.MIXING) Alignment.BottomStart else Alignment.Center)
                                            .animateEnterExit(
                                                enter = EnterTransition.None,
                                                exit =
                                                    if (target == ArtworkStage.MIXING && stage == ArtworkStage.INCOMING) {
                                                        slideOut(tween(duration, easing = ArtworkEmphasizedEasing)) {
                                                            IntOffset(-it.width * 2, it.height / 2)
                                                        } + fadeOut(tween(duration, easing = ArtworkEmphasizedEasing))
                                                    } else {
                                                        ExitTransition.None
                                                    },
                                            ).wrapContentSize(unbounded = true)
                                            .sharedElement(
                                                rememberSharedContentState("${active.transitionId}:outgoing"),
                                                animatedVisibilityScope = this@AnimatedContent,
                                                boundsTransform = boundsTransform,
                                            ).size(
                                                width = if (target == ArtworkStage.MIXING) side * DECK_SIZE else artworkWidth * enlargement,
                                                height =
                                                    if (target ==
                                                        ArtworkStage.MIXING
                                                    ) {
                                                        side * DECK_SIZE
                                                    } else {
                                                        artworkHeight * enlargement
                                                    },
                                            ).graphicsLayer {
                                                shape = outline.shape(if (finished) 1f else morphProgress, rotation)
                                                clip = true
                                            },
                                )
                            }
                            if (target != ArtworkStage.OUTGOING) {
                                val incomingSharedState = rememberSharedContentState("${active.transitionId}:incoming")
                                ArtworkImage(
                                    painter = painters.getValue(active.incomingArtworkUrl),
                                    contentDescription = if (target == ArtworkStage.INCOMING) contentDescription else null,
                                    modifier =
                                        Modifier
                                            .align(if (target == ArtworkStage.MIXING) Alignment.TopEnd else Alignment.Center)
                                            .animateEnterExit(
                                                enter =
                                                    if (target == ArtworkStage.MIXING && !incomingSharedState.isMatchFound) {
                                                        slideIn(tween(duration, easing = ArtworkEmphasizedEasing)) {
                                                            IntOffset(it.width * 2, -it.height / 2)
                                                        } + fadeIn(tween(duration / 2))
                                                    } else {
                                                        EnterTransition.None
                                                    },
                                                exit = ExitTransition.None,
                                            ).wrapContentSize(unbounded = true)
                                            .sharedElement(
                                                incomingSharedState,
                                                animatedVisibilityScope = this@AnimatedContent,
                                                boundsTransform = boundsTransform,
                                            ).size(
                                                width = if (target == ArtworkStage.MIXING) side * DECK_SIZE else artworkWidth,
                                                height = if (target == ArtworkStage.MIXING) side * DECK_SIZE else artworkHeight,
                                            ).graphicsLayer {
                                                shape = outline.shape(if (finished) morphProgress else 1f, rotation)
                                                clip = true
                                            },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberArtworkPainter(
    url: String?,
    size: Int,
): AsyncImagePainter {
    val context = LocalPlatformContext.current
    val request =
        remember(url, size, context) {
            ImageRequest
                .Builder(context)
                .data(url)
                .size(size, size)
                .scale(Scale.FILL)
                .crossfade(false)
                .build()
        }
    return rememberAsyncImagePainter(model = request, contentScale = ContentScale.Crop)
}

@Composable
private fun ArtworkImage(
    painter: AsyncImagePainter,
    contentDescription: String?,
    modifier: Modifier,
) {
    val state by painter.state.collectAsState()
    Box(modifier, contentAlignment = Alignment.Center) {
        Image(painter, contentDescription, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (state is AsyncImagePainter.State.Error) {
            Icon(
                imageVector = MetrolistIcons.Outlined.MusicNote,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@Composable
private fun rememberArtworkMotion(active: AutomixArtworkState): ArtworkMotion {
    val latest by rememberUpdatedState(active)
    var motion by remember {
        mutableStateOf(
            ArtworkMotion(
                positionMs = active.positionMs.toFloat(),
                settleMs = (active.positionMs - active.endMs).coerceIn(0, SETTLE_MS).toFloat(),
            ),
        )
    }
    LaunchedEffect(active.transitionId) {
        val durationScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        var previousFrame = withFrameNanos { it }
        val clock = active.clock
        clock.positionAt(active.positionMs, active.isPlaying && !active.isComplete, active.playbackSpeed, previousFrame)
        var finished = active.isComplete || active.positionMs >= active.endMs
        while (isActive) {
            val now = withFrameNanos { it }
            val dt = (now - previousFrame) / 1_000_000f
            previousFrame = now
            val current = latest
            val running = current.isPlaying
            val position =
                if (clock.frameDriver.isLocked) {
                    clock.displayedPositionMs
                } else {
                    clock.positionAt(current.positionMs, running && !current.isComplete, current.playbackSpeed, now)
                }
            val wasFinished = finished
            finished = current.isComplete || position >= current.endMs
            val reduced = durationScale == 0f
            val elapsed = if (running && !reduced) dt / durationScale else 0f
            val settling =
                when {
                    !finished -> 0f
                    reduced -> SETTLE_MS.toFloat()
                    else -> (motion.settleMs + elapsed).coerceAtMost(SETTLE_MS.toFloat())
                }
            val travel = ((position - (current.startMs - MOVE_MS)) / MOVE_MS).coerceIn(0f, 1f)
            motion =
                ArtworkMotion(
                    positionMs = position,
                    rotation =
                        when {
                            reduced || position < current.startMs - MOVE_MS -> 0f
                            !finished -> (motion.rotation + elapsed * DEGREES_PER_SECOND / 1_000f * smoothStep(travel)) % 360f
                            else -> motion.rotation
                        },
                    settleMs = settling,
                    finishRotation = if (finished && !wasFinished) motion.rotation else motion.finishRotation,
                    reducedMotion = reduced,
                )
            if (current.isComplete && motion.settled) break
        }
    }
    return motion
}

private fun coastingRotation(
    start: Float,
    progress: Float,
): Float {
    val t = progress.coerceIn(0f, 1f)
    val initialVelocity = DEGREES_PER_SECOND * MOVE_MS / 1_000f
    val remaining = 30f - start % 30f
    // Give the mask enough distance to brake without reversing or jumping in angular speed.
    val distance = if (remaining < initialVelocity / 3f) remaining + 30f else remaining
    return start + initialVelocity * t * (1f - t) * (1f - t) + distance * smoothStep(t)
}

private fun smoothStep(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
