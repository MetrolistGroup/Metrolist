@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.player.asStaticShape
import com.metrolist.shared.ui.theme.LiquidGlassVariant
import com.metrolist.shared.ui.theme.liquidGlassPress
import com.metrolist.shared.ui.theme.liquidGlassRim
import com.metrolist.shared.ui.theme.morphSafe

internal fun ToggleButtonShapes.withStaticCorners(): ToggleButtonShapes =
    copy(
        shape = shape.asStaticShape(),
        pressedShape = pressedShape.asStaticShape(),
        checkedShape = checkedShape.asStaticShape(),
    )

/**
 * Connected-group corners that turn fully round when checked; a lone button is always round. The shapes stay
 * corner based so ToggleButton morphs between them.
 */
@Composable
internal fun playerGroupButtonShapes(
    leading: Boolean,
    trailing: Boolean,
): ToggleButtonShapes =
    when {
        leading && trailing -> {
            ButtonGroupDefaults.connectedLeadingButtonShapes(
                shape = CircleShape,
                pressedShape = CircleShape,
                checkedShape = CircleShape,
            )
        }

        leading -> {
            ButtonGroupDefaults.connectedLeadingButtonShapes()
        }

        trailing -> {
            ButtonGroupDefaults.connectedTrailingButtonShapes()
        }

        else -> {
            ButtonGroupDefaults.connectedMiddleButtonShapes()
        }
    }.morphSafe()

/** Width of an icon-only button in a player group of the given height. */
internal fun playerGroupButtonWidth(height: Dp): Dp = height + 8.dp

/**
 * One button of the player's connected button groups (queue, lyrics, like, more and so on). Android and desktop both
 * use it so every group in the player has the same shape and tonal colours.
 */
@Composable
fun PlayerGroupToggleButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    leading: Boolean,
    trailing: Boolean,
    height: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val monochrome = usesAdaptiveMonochromePlayerControls()
    val darkBackdrop = adaptiveBackdropIsDark()
    // ToggleButton morphs its shape but swaps colours instantly, so fade them alongside the morph.
    val colorSpec = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val containerColor by animateColorAsState(
        targetValue =
            when {
                !checked -> playerInactiveControlContainerColor()
                monochrome -> playerAccentContainerColor()
                else -> MaterialTheme.colorScheme.secondary
            },
        animationSpec = colorSpec,
    )
    val contentColor by animateColorAsState(
        targetValue =
            when {
                !checked -> playerControlContentColor()
                monochrome -> playerOnAccentContentColor()
                else -> MaterialTheme.colorScheme.onSecondary
            },
        animationSpec = colorSpec,
    )
    // Material's shape morph extrapolates past its target, so retargeting it mid-flight when the group moves this
    // button to another position can produce negative corners and crash. A new position starts a fresh morph.
    key(leading, trailing) {
        val shapes = playerGroupButtonShapes(leading, trailing)
        val activeShape = if (checked) shapes.checkedShape else shapes.shape
        ToggleButton(
            checked = checked,
            onCheckedChange = onCheckedChange,
            // A fixed height: the button's 40dp minimum would overflow a shorter group and be clipped by the blend layer.
            modifier =
                modifier
                    .height(height)
                    .liquidGlassPress(
                        shape = activeShape,
                        enabled = enabled,
                        darkBackdrop = darkBackdrop,
                        glowColor = if (checked) contentColor else Color.White,
                        pressedScale = 0.93f,
                        glowAlpha = 0.24f,
                    ).liquidGlassRim(
                        shape = activeShape,
                        darkBackdrop = darkBackdrop,
                        variant = LiquidGlassVariant.CLEAR,
                        accentTint = if (checked) containerColor else MaterialTheme.colorScheme.primary,
                        borderWidth = if (checked) 0.9.dp else 0.75.dp,
                        intensity = if (checked) 1.0f else 0.8f,
                        drawInnerSheen = !checked,
                    ),
            enabled = enabled,
            shapes = shapes,
            colors =
                ToggleButtonDefaults.colors(
                    containerColor = containerColor,
                    contentColor = contentColor,
                    checkedContainerColor = containerColor,
                    checkedContentColor = contentColor,
                ),
            contentPadding = contentPadding,
            interactionSource = interactionSource,
            content = content,
        )
    }
}
