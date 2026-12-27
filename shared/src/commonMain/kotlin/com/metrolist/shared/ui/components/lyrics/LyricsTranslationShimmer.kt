package com.metrolist.shared.ui.components.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.lyrics.words.LyricsAnimationStyle
import com.metrolist.shared.ui.components.lyrics.words.rememberLyricsAnimationVisibility
import com.metrolist.shared.ui.components.sliders.rememberWavePhase
import com.metrolist.shared.ui.theme.rememberReducedMotion

@Composable
internal fun rememberTranslationShimmer(enabled: Boolean): State<Float>? {
    val motionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val reducedMotion = rememberReducedMotion()
    val visible by rememberLyricsAnimationVisibility().collectAsState(false)
    if (!enabled || !visible || !Settings.shared.lyricsAiTranslationEnabled || motionScale <= 0f || reducedMotion ||
        LyricsAnimationStyle.fromString(Settings.shared.lyricsAnimationStyle) == LyricsAnimationStyle.NONE
    ) {
        return null
    }
    return rememberWavePhase(running = true, cycleMillis = 2_400L)
}

internal fun Modifier.lyricsTranslationShimmer(
    phase: State<Float>?,
    color: Color,
): Modifier =
    if (phase == null) {
        this
    } else {
        graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache {
            val radius = (size.width * 0.45f).coerceAtLeast(1f)
            val shimmerBrush =
                Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, color.copy(alpha = 0.18f), Color.Transparent),
                    startX = -radius,
                    endX = radius,
                )
            onDrawWithContent {
                drawContent()
                val progress = -0.5f + phase.value * 2f
                val center = size.width * progress
                translate(left = center) {
                    drawRect(
                        brush = shimmerBrush,
                        topLeft = Offset(-center, 0f),
                        size = size,
                        blendMode = BlendMode.SrcAtop,
                    )
                }
            }
        }
    }
