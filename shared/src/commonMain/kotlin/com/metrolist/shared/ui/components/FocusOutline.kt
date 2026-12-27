package com.metrolist.shared.ui.components

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.RippleThemeConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.traverseAncestors
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.theme.contrastRatio
import kotlinx.coroutines.launch

private val FocusRingRippleTheme =
    RippleThemeConfiguration(
        RippleThemeConfiguration.Focus.InsetRing(
            outerStrokeInset = 0.dp,
            outerStrokeWidth = 3.dp,
            innerStrokeInset = 3.dp,
            innerStrokeWidth = 2.dp,
        ),
    )

@Composable
fun FocusOutlineProvider(
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    val fallback = LocalIndication.current
    val colors = MaterialTheme.colorScheme
    val inputModeManager = LocalInputModeManager.current
    // Retain focus interactions while artwork theme colors animate.
    val color = rememberUpdatedState(colors.primary)
    val contrastColor = rememberUpdatedState(colors.onPrimary)
    val indication =
        remember(enabled, fallback, inputModeManager) {
            if (enabled) {
                FocusOutlineIndication(color, contrastColor, inputModeManager)
            } else {
                fallback
            }
        }
    // Material controls ignore LocalIndication and only tint when focused, which is hard to see across a room.
    val rippleTheme = LocalRippleThemeConfiguration.current
    val rippleConfiguration = LocalRippleConfiguration.current
    CompositionLocalProvider(
        LocalIndication provides indication,
        LocalRippleThemeConfiguration provides if (enabled) FocusRingRippleTheme else rippleTheme,
        LocalRippleConfiguration provides
            if (enabled) {
                RippleConfiguration(
                    focus =
                        RippleConfiguration.Focus.InsetRing(
                            outerStrokeColor = colors.primary,
                            innerStrokeColor = colors.onPrimary,
                        ),
                )
            } else {
                rippleConfiguration
            },
        content = content,
    )
}

@Composable
fun Modifier.focusOutline(
    shape: Shape = RoundedCornerShape(12.dp),
    color: Color = MaterialTheme.colorScheme.primary,
    borderWidth: Dp = 3.dp,
    focused: Boolean? = null,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val contrastColor =
        when (color) {
            colors.primary -> {
                colors.onPrimary
            }

            colors.onPrimary -> {
                colors.primary
            }

            else -> {
                if (contrastRatio(color, colors.primary) > contrastRatio(color, colors.onPrimary)) {
                    colors.primary
                } else {
                    colors.onPrimary
                }
            }
        }
    val inputModeManager = LocalInputModeManager.current
    return then(FocusOutlineElement(shape, color, contrastColor, borderWidth, focused, inputModeManager))
}

/** Outlines a Material control, except on TV, where its indication already draws a ring. */
@Composable
fun Modifier.materialFocusOutline(shape: Shape): Modifier = if (LocalIsTv.current) this else focusOutline(shape)

private data class FocusOutlineElement(
    val shape: Shape,
    val color: Color,
    val contrastColor: Color,
    val borderWidth: Dp,
    val focused: Boolean?,
    val inputModeManager: InputModeManager,
) : ModifierNodeElement<FocusOutlineNode>() {
    override fun create(): FocusOutlineNode = FocusOutlineNode(shape, color, contrastColor, borderWidth, focused, inputModeManager)

    override fun update(node: FocusOutlineNode) {
        val changed =
            node.shape != shape ||
                node.color != color ||
                node.contrastColor != contrastColor ||
                node.borderWidth != borderWidth ||
                node.focused != focused ||
                node.inputModeManager != inputModeManager
        node.shape = shape
        node.color = color
        node.contrastColor = contrastColor
        node.borderWidth = borderWidth
        node.focused = focused
        node.inputModeManager = inputModeManager
        if (changed) node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "focusOutline"
    }
}

private object FocusOutlineKey

private class FocusOutlineNode(
    var shape: Shape,
    var color: Color,
    var contrastColor: Color,
    var borderWidth: Dp,
    var focused: Boolean?,
    var inputModeManager: InputModeManager,
) : Modifier.Node(),
    FocusEventModifierNode,
    DrawModifierNode,
    TraversableNode {
    override val traverseKey: Any get() = FocusOutlineKey

    private var targetFocused = false

    val isOutlined: Boolean get() = focused ?: targetFocused

    override fun onFocusEvent(focusState: FocusState) {
        val isFocused = focusState.isFocused
        if (targetFocused != isFocused) {
            targetFocused = isFocused
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (isOutlined && inputModeManager.inputMode == InputMode.Keyboard) {
            drawFocusOutline(shape, color, contrastColor, borderWidth)
        }
    }
}

private fun DrawScope.drawFocusOutline(
    shape: Shape,
    color: Color,
    contrastColor: Color,
    borderWidth: Dp = 3.dp,
) {
    // Keep both strokes inside the target so scroll containers cannot clip the ring.
    val width = borderWidth.coerceAtLeast(3.dp).toPx()
    val outerWidth = width + 2.dp.toPx()
    if (size.minDimension <= outerWidth) return
    inset(outerWidth / 2) {
        val outline = shape.createOutline(size, layoutDirection, this)
        drawOutline(outline, contrastColor, style = Stroke(outerWidth))
        drawOutline(outline, color, style = Stroke(width))
    }
}

private data class FocusOutlineIndication(
    val color: State<Color>,
    val contrastColor: State<Color>,
    val inputModeManager: InputModeManager,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        FocusOutlineIndicationNode(interactionSource, color, contrastColor, inputModeManager)
}

private class FocusOutlineIndicationNode(
    private val interactionSource: InteractionSource,
    private val color: State<Color>,
    private val contrastColor: State<Color>,
    private val inputModeManager: InputModeManager,
) : Modifier.Node(),
    DrawModifierNode {
    private val focusInteractions = mutableSetOf<FocusInteraction.Focus>()
    private val pressInteractions = mutableSetOf<PressInteraction.Press>()
    private val shape = RoundedCornerShape(12.dp)

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focusInteractions += interaction
                    is FocusInteraction.Unfocus -> focusInteractions -= interaction.focus
                    is PressInteraction.Press -> pressInteractions += interaction
                    is PressInteraction.Release -> pressInteractions -= interaction.press
                    is PressInteraction.Cancel -> pressInteractions -= interaction.press
                }
                invalidateDraw()
            }
        }
    }

    override fun onDetach() {
        focusInteractions.clear()
        pressInteractions.clear()
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (pressInteractions.isNotEmpty()) {
            drawRoundRect(color.value.copy(alpha = 0.18f), cornerRadius = CornerRadius(12.dp.toPx()))
        }
        if (focusInteractions.isNotEmpty() && inputModeManager.inputMode == InputMode.Keyboard && !hasOwnOutline()) {
            drawFocusOutline(shape, color.value, contrastColor.value)
        }
    }

    /** Whether the focused item already has a [focusOutline] in its own shape, which a second ring would not line up with. */
    private fun hasOwnOutline(): Boolean {
        var found = false
        traverseAncestors(FocusOutlineKey) { node ->
            found = (node as FocusOutlineNode).isOutlined
            !found
        }
        return found
    }
}
