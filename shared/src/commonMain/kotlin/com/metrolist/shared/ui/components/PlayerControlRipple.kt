/*
 * Copyright 2019 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.metrolist.shared.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// Adapted from Compose Material RippleAnimation, retaining its press timing and radius calculation.
internal data class PlayerControlRipple(
    val color: State<Color>,
    val pressedAlpha: Float,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PlayerControlRippleNode(interactionSource, color, pressedAlpha)
}

private class PlayerControlRippleNode(
    private val interactionSource: InteractionSource,
    private val color: State<Color>,
    private val pressedAlpha: Float,
) : Modifier.Node(),
    DrawModifierNode,
    LayoutAwareModifierNode {
    private val ripples = mutableStateMapOf<PressInteraction.Press, PlayerPressRipple>()
    private var measuredSize = IntSize.Zero

    override fun onRemeasured(size: IntSize) {
        measuredSize = size
    }

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        if (measuredSize.width <= 0 || measuredSize.height <= 0) return@collect
                        ripples.values.forEach { it.release.complete(Unit) }
                        val origin =
                            if (interaction.pressPosition.isSpecified) {
                                Offset(
                                    interaction.pressPosition.x / measuredSize.width,
                                    interaction.pressPosition.y / measuredSize.height,
                                )
                            } else {
                                Offset(0.5f, 0.5f)
                            }
                        val ripple = PlayerPressRipple(origin)
                        ripples[interaction] = ripple
                        launch {
                            try {
                                ripple.animate()
                            } finally {
                                ripples.remove(interaction)
                            }
                        }
                    }

                    is PressInteraction.Release -> {
                        ripples[interaction.press]?.release?.complete(Unit)
                    }

                    is PressInteraction.Cancel -> {
                        ripples[interaction.press]?.release?.complete(Unit)
                    }
                }
            }
        }
    }

    override fun onDetach() {
        ripples.clear()
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        ripples.values.forEach { ripple ->
            // Material's cached geometry cannot follow the button's animated width.
            val origin = Offset(ripple.origin.x * size.width, ripple.origin.y * size.height)
            val progress = ripple.progress.value
            val rippleCenter = Offset(lerp(origin.x, center.x, progress), lerp(origin.y, center.y, progress))
            val endRadius = Offset(size.width, size.height).getDistance() / 2f + 10.dp.toPx()
            drawCircle(
                color = color.value,
                radius = lerp(size.maxDimension * 0.3f, endRadius, progress),
                center = rippleCenter,
                alpha = pressedAlpha * ripple.alpha.value,
            )
        }
    }
}

private class PlayerPressRipple(
    val origin: Offset,
) {
    val alpha = Animatable(0f)
    val progress = Animatable(0f)
    val release = CompletableDeferred<Unit>()

    suspend fun animate() {
        coroutineScope {
            launch { alpha.animateTo(1f, tween(75, easing = LinearEasing)) }
            launch { progress.animateTo(1f, tween(225, easing = FastOutSlowInEasing)) }
        }
        release.await()
        alpha.animateTo(0f, tween(150, easing = LinearEasing))
    }
}
