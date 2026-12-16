@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.ux_audio
import com.metrolist.shared.generated.resources.video
import com.metrolist.shared.ui.glass.playerTopGlass
import com.metrolist.shared.ui.glass.playerTopLens
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

private val SwitcherHeight = 44.dp
private val SwitcherItemWidth = 100.dp
private val SwitcherInset = 4.dp

/**
 * Audio / Video pill. Tap a side or drag the glass bubble across, the same way the bottom navigation
 * (Home, Library, Profile) works.
 */
@Composable
internal fun PlayerModeSwitcher(
    videoSelected: Boolean,
    resolving: Boolean,
    videoEnabled: Boolean,
    onSelectAudio: () -> Unit,
    onSelectVideo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val itemWidthPx = with(density) { SwitcherItemWidth.toPx() }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val target = dragFraction ?: if (videoSelected) 1f else 0f
    val fraction by animateFloatAsState(target, spring(dampingRatio = 0.65f, stiffness = 500f), label = "modeBubble")
    val press by animateFloatAsState(if (dragFraction != null) 1f else 0f, spring(dampingRatio = 0.45f, stiffness = 400f), label = "modePress")
    val resolvingToVideo = resolving && !videoSelected
    val resolvingToAudio = resolving && videoSelected

    Box(
        modifier =
            modifier
                .height(SwitcherHeight)
                .width(SwitcherItemWidth * 2 + SwitcherInset * 2)
                .playerTopGlass(CircleShape)
                .pointerInput(videoEnabled, resolving) {
                    if (resolving) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { dragFraction = if (videoSelected) 1f else 0f },
                        onDragCancel = { dragFraction = null },
                        onDragEnd = {
                            val f = dragFraction
                            dragFraction = null
                            if (f != null) {
                                if (f >= 0.5f && !videoSelected && videoEnabled) onSelectVideo()
                                if (f < 0.5f && videoSelected) onSelectAudio()
                            }
                        },
                    ) { change, delta ->
                        change.consume()
                        val max = if (videoEnabled) 1f else 0f
                        dragFraction = ((dragFraction ?: 0f) + delta / itemWidthPx).coerceIn(0f, max)
                    }
                },
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(horizontal = SwitcherInset)
                .offset { IntOffset((fraction * itemWidthPx).roundToInt(), 0) }
                .width(SwitcherItemWidth)
                .height(SwitcherHeight - SwitcherInset * 2)
                .graphicsLayer {
                    scaleX = 1f + 0.12f * press
                    scaleY = 1f + 0.25f * press
                }.playerTopLens(CircleShape),
        )
        Row(
            Modifier.fillMaxSize().padding(horizontal = SwitcherInset),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SwitcherItem(
                label = stringResource(Res.string.ux_audio),
                selected = !videoSelected,
                loading = resolvingToAudio,
                enabled = !resolving,
                onClick = onSelectAudio,
                icon = if (!videoSelected) MetrolistIcons.Filled.Headphones else MetrolistIcons.Outlined.Headphones,
            )
            SwitcherItem(
                label = stringResource(Res.string.video),
                selected = videoSelected,
                loading = resolvingToVideo,
                enabled = !resolving && videoEnabled,
                onClick = onSelectVideo,
                icon = if (videoSelected) MetrolistIcons.Filled.SmartDisplay else MetrolistIcons.Outlined.SmartDisplay,
            )
        }
    }
}

@Composable
private fun SwitcherItem(
    label: String,
    selected: Boolean,
    loading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    val color = if (selected) Color.White else Color.White.copy(alpha = 0.72f)
    Row(
        Modifier
            .width(SwitcherItemWidth)
            .height(SwitcherHeight - SwitcherInset * 2)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            LoadingIndicator(modifier = Modifier.size(18.dp), color = color)
        } else {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        }
        Text(
            label,
            color = color,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}
