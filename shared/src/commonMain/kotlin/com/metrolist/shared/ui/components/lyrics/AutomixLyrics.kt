/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.ui.player.AutomixMotion
import com.metrolist.shared.viewmodels.LyricsUiState
import kotlin.math.roundToInt

internal fun visualLyricsAlignment(
    alignment: TextAlign,
    layoutDirection: LayoutDirection,
    isRtlContent: Boolean,
    incoming: Boolean?,
): TextAlign {
    // Split sides follow the layout. The text itself keeps its own writing direction.
    if (incoming != null) return if (incoming == (layoutDirection == LayoutDirection.Ltr)) TextAlign.Right else TextAlign.Left
    return when (alignment) {
        TextAlign.Right, TextAlign.Left -> alignment
        TextAlign.Center, TextAlign.Justify -> TextAlign.Center
        TextAlign.End -> if (isRtlContent || layoutDirection == LayoutDirection.Rtl) TextAlign.Left else TextAlign.Right
        else -> if (isRtlContent || layoutDirection == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left
    }
}

internal class MixLyricsLayer(
    val motion: AutomixMotion,
    val incoming: Boolean,
    val split: Animatable<Float, AnimationVector1D>?,
    val settling: Boolean,
) {
    val positionMs: Long get() = if (incoming) motion.incomingPositionMs else motion.positionMs
    val volume: Float get() = if (incoming) motion.incomingVolume else motion.outgoingVolume

    fun dismiss() = motion.transition.interaction.dismissLyrics()
}

private fun Modifier.dismissMixOnInput(layer: MixLyricsLayer): Modifier =
    onPreviewKeyEvent {
        layer.dismiss()
        false
    }.pointerInput(layer.motion.transition.interaction) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press || event.type == PointerEventType.Scroll) {
                    layer.dismiss()
                    // An incoming row has no seek target on the playing song.
                    if (layer.incoming) event.changes.forEach { it.consume() }
                }
            }
        }
    }

/** Keep the list's measured viewport and scroll anchor fixed while its visible area changes. */
private fun Modifier.mixViewport(layer: MixLyricsLayer): Modifier {
    val split = layer.split ?: return this
    return graphicsLayer {
        clip = true
        alpha = if (layer.settling) 1f else layer.volume
    }.layout { measurable, constraints ->
        val content = measurable.measure(constraints)
        val half = (content.height * .5f * split.value.coerceIn(0f, 1f)).roundToInt()
        val height = if (layer.incoming && !layer.settling) half else content.height - half
        layout(content.width, height) {
            content.place(0, (height - content.height) / 2)
        }
    }
}

/** Keep the usual composition until a prepared list becomes the playing song. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LyricsLayers(
    modifier: Modifier,
    songId: Any?,
    lyrics: List<LyricsEntry>,
    motion: AutomixMotion?,
    incomingLyrics: LyricsUiState?,
    content: @Composable (Modifier, LyricsUiState?, MixLyricsLayer?) -> Unit,
) {
    val transition = motion?.transition
    val currentSlot = remember { mutableStateOf<Any?>(null) }
    val playingOutgoing = transition != null && songId == transition.outgoingSongId && songId != transition.incomingSongId
    val next =
        if (playingOutgoing && incomingLyrics != null && incomingLyrics.songId == transition?.incomingSongId) {
            remember(incomingLyrics) { incomingLyrics.takeIf { LyricsUtils.hasPlaybackTiming(it.lyrics) } }
        } else {
            null
        }
    val promoted =
        if (transition != null) {
            var previewed by remember(transition.interaction) { mutableStateOf(false) }
            if (next != null) SideEffect { previewed = true }
            songId == transition.incomingSongId && previewed
        } else {
            false
        }
    val paired = next != null && remember(lyrics) { LyricsUtils.hasPlaybackTiming(lyrics) }
    val split =
        if (transition != null) {
            val progress = remember(transition.interaction) { Animatable(0f) }
            val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
            var settling by remember(transition.interaction) { mutableStateOf(false) }
            LaunchedEffect(transition.interaction, paired, promoted) {
                if (paired) {
                    settling = true
                    progress.animateTo(1f, spatial)
                } else {
                    if (promoted && settling) progress.animateTo(0f, spatial)
                    settling = false
                }
            }
            progress.takeIf { paired || (promoted && settling) }
        } else {
            null
        }

    // Keep the incoming list's word animations and scroll state after the transition has gone.
    if (promoted) SideEffect { currentSlot.value = transition?.interaction }
    Box(modifier.fillMaxSize()) {
        repeat(if (paired) 2 else 1) { index ->
            val preview =
                if (promoted && lyrics.isEmpty()) {
                    incomingLyrics?.takeIf { it.songId == songId }
                } else {
                    next?.takeIf { !paired || index == 1 }
                }
            val slot = if (promoted || preview != null) transition?.interaction else currentSlot.value
            key(slot) {
                val layer =
                    if (motion != null && (next != null || split != null)) {
                        remember(motion, preview != null, split, next == null) {
                            MixLyricsLayer(motion, preview != null || next == null, split, settling = next == null)
                        }
                    } else {
                        null
                    }
                var viewport: Modifier = Modifier
                if (layer != null) {
                    viewport = Modifier.align(if (layer.incoming) Alignment.BottomCenter else Alignment.TopCenter)
                    if (!layer.settling) {
                        viewport = viewport.dismissMixOnInput(layer)
                        if (layer.incoming) viewport = viewport.clearAndSetSemantics {}
                    }
                    viewport = viewport.mixViewport(layer)
                }
                content(viewport, preview, layer)
            }
        }
    }
}
