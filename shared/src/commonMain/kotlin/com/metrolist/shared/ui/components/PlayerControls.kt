@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.link_copied_to_clipboard
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.share
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.tv.tvFocusHighlight
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

data class PlayerControlAction(
    val icon: ImageVector,
    val contentDescription: String,
    val onClick: () -> Unit,
    val checked: Boolean? = null,
    val enabled: Boolean = true,
    val text: String? = null,
    val wide: Boolean = false,
    val trailingText: String? = null,
)

@Composable
internal fun playerInactiveControlContainerColor(): Color {
    if (usesAdaptiveMonochromePlayerControls()) return adaptivePlayerControlContainerColor()
    if (usesSolidMonochromePlayerControls()) {
        return if (LocalPlayerDarkBackdrop.current) {
            Color.White.copy(alpha = 0.14f)
        } else {
            Color.Black.copy(alpha = 0.14f)
        }
    }
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (darkTheme) 0.5f else 1f)
}

internal fun usesSolidMonochromePlayerControls(): Boolean =
    Settings.shared.monochromePlayerControls && Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID

internal val LocalPlayerDarkBackdrop = staticCompositionLocalOf { false }

/**
 * True while monochrome controls sit over an artwork or animated backdrop (blur, liquid, gradients, animated cover,
 * canvas). Solid backgrounds keep their own colours.
 */
internal val LocalPlayerAdaptiveBackdrop = staticCompositionLocalOf { false }

@Composable
internal fun usesAdaptiveMonochromePlayerControls(): Boolean =
    Settings.shared.monochromePlayerControls && LocalPlayerAdaptiveBackdrop.current

/**
 * Whether the backdrop behind the controls is dark. The player writes the colour it picked for text over the backdrop
 * (white on dark, black on light, including per-artwork contrast on fullscreen artwork).
 */
internal val LocalPlayerBackdropIsDark = staticCompositionLocalOf<State<Boolean>?> { null }

@Composable
internal fun adaptiveBackdropIsDark(): Boolean = LocalPlayerBackdropIsDark.current?.value ?: LocalPlayerDarkBackdrop.current

/** Container shared by every player button: a light tint on a dark backdrop, the solid-light dark tint on a light one. */
@Composable
internal fun adaptivePlayerControlContainerColor(): Color =
    if (adaptiveBackdropIsDark()) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.14f)

/** Icon colour paired with [adaptivePlayerControlContainerColor]: white on a dark backdrop, black on a light one. */
@Composable
internal fun adaptivePlayerControlContentColor(): Color = if (adaptiveBackdropIsDark()) Color.White else Color.Black

/** Filled accent buttons (play, checked toggles): white on a dark backdrop, black on a light one. */
@Composable
internal fun playerAccentContainerColor(): Color =
    if (usesAdaptiveMonochromePlayerControls()) adaptivePlayerControlContentColor() else MaterialTheme.colorScheme.primary

@Composable
internal fun playerOnAccentContentColor(): Color =
    if (usesAdaptiveMonochromePlayerControls()) {
        if (adaptiveBackdropIsDark()) Color.Black else Color.White
    } else {
        MaterialTheme.colorScheme.onPrimary
    }

/** Icon colour of tonal player buttons. */
@Composable
internal fun playerControlContentColor(): Color =
    if (usesAdaptiveMonochromePlayerControls()) adaptivePlayerControlContentColor() else MaterialTheme.colorScheme.onSecondaryContainer

/** Colour of icons that sit on the backdrop without a container of their own. */
@Composable
internal fun playerAccentContentColor(): Color =
    if (usesAdaptiveMonochromePlayerControls()) adaptivePlayerControlContentColor() else MaterialTheme.colorScheme.primary

/**
 * Container color the classic player shares between its audio/video switcher and the cast, collapse and other
 * top-bar buttons. Light app themes draw a black scrim so the controls read over artwork; dark ones reuse the
 * translucent inactive control container.
 */
@Composable
internal fun classicPlayerControlContainerColor(): Color =
    when {
        usesAdaptiveMonochromePlayerControls() -> {
            adaptivePlayerControlContainerColor()
        }

        Settings.shared.monochromePlayerControls && Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID -> {
            playerInactiveControlContainerColor()
        }

        Settings.shared.monochromePlayerControls && isLightPlayerAppTheme() -> {
            Color.Black.copy(alpha = 0.5f)
        }

        Settings.shared.monochromePlayerControls && MaterialTheme.colorScheme.surface.luminance() < 0.5f -> {
            playerInactiveControlContainerColor()
        }

        Settings.shared.monochromePlayerControls -> {
            MaterialTheme.colorScheme.onSecondaryContainer
        }

        else -> {
            playerInactiveControlContainerColor()
        }
    }

/** Content color paired with [classicPlayerControlContainerColor]. */
@Composable
internal fun classicPlayerControlContentColor(): Color =
    if (usesAdaptiveMonochromePlayerControls()) {
        adaptivePlayerControlContentColor()
    } else if (Settings.shared.monochromePlayerControls) {
        if (Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID) {
            if (isLightPlayerAppTheme()) Color.Black else Color.White
        } else if (isLightPlayerAppTheme()) {
            Color.White
        } else {
            MaterialTheme.colorScheme.primary
        }
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

/**
 * Replaces the theme accents with white (dark backdrop) or black (light backdrop) when monochrome player controls are on.
 * [darkBackdrop] defaults to the effective color scheme; pass it when the player draws its own backdrop.
 * [values] are provided to [content] so callers that already provide locals avoid another nesting level.
 */
@Composable
fun PlayerControlColors(
    vararg values: ProvidedValue<*>,
    darkBackdrop: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
    colorScheme: ColorScheme? = null,
    content: @Composable () -> Unit,
) {
    val baseColorScheme = colorScheme ?: MaterialTheme.colorScheme
    if (!Settings.shared.monochromePlayerControls && colorScheme == null) {
        return CompositionLocalProvider(*values, content = content)
    }

    val accent = if (darkBackdrop) Color.White else Color.Black
    val onAccent = if (darkBackdrop) Color.Black else Color.White
    // Opaque because callers re-alpha container colors.
    val container = accent.copy(alpha = 0.16f).compositeOver(onAccent)
    MaterialTheme(
        colorScheme =
            if (Settings.shared.monochromePlayerControls) {
                baseColorScheme.copy(
                    primary = accent,
                    onPrimary = onAccent,
                    secondary = accent,
                    onSecondary = onAccent,
                    primaryContainer = container,
                    onPrimaryContainer = accent,
                    secondaryContainer = container,
                    onSecondaryContainer = accent,
                )
            } else {
                baseColorScheme
            },
    ) {
        CompositionLocalProvider(
            LocalPlayerDarkBackdrop provides darkBackdrop,
            *values,
            content = content,
        )
    }
}

val LocalPlayerAppColorScheme = staticCompositionLocalOf<ColorScheme?> { null }

@Composable
internal fun isLightPlayerAppTheme(): Boolean {
    val appColorScheme = LocalPlayerAppColorScheme.current ?: MaterialTheme.colorScheme
    return appColorScheme.surface.luminance() >= 0.5f
}

val LocalPlayerControlBlendMode = compositionLocalOf<BlendMode?> { null }

@Composable
fun Modifier.playerControlBlend(): Modifier {
    val playerBackground = Settings.shared.playerBackgroundStyle
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val blendMode = LocalPlayerControlBlendMode.current
    return graphicsLayer {
        this.blendMode =
            blendMode ?: if (playerBackground != PlayerBackgroundStyle.SOLID && darkTheme) BlendMode.Screen else BlendMode.SrcOver
        compositingStrategy = CompositingStrategy.Offscreen
    }
}

@Composable
fun PlayerPrimaryControls(
    isPlaying: Boolean,
    isLoading: Boolean,
    playText: String,
    pauseText: String,
    onSkipPrevious: (() -> Unit)?,
    onTogglePlay: () -> Unit,
    onSkipNext: (() -> Unit)?,
    modifier: Modifier = Modifier,
    buttonHeight: Dp = 96.dp,
    sideButtonHeight: Dp? = null,
    showLabels: Boolean = true,
    sideButtonContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    sideButtonContentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    centerButtonContainerColor: Color = MaterialTheme.colorScheme.primary,
    centerButtonContentColor: Color = MaterialTheme.colorScheme.onPrimary,
    useRoundedRect: Boolean = false,
    playPauseFocusRequester: FocusRequester? = null,
    previousText: String = stringResource(Res.string.previous),
    nextText: String = stringResource(Res.string.next),
    showLoadingIndicator: Boolean = true,
) {
    val haptics = rememberMetrolistHaptics()
    val prevInteractionSource = remember { MutableInteractionSource() }
    val nextInteractionSource = remember { MutableInteractionSource() }
    val playPauseInteractionSource = remember { MutableInteractionSource() }

    val isPrevPressed by prevInteractionSource.collectIsPressedAsState()
    val isNextPressed by nextInteractionSource.collectIsPressedAsState()
    val isPlayPausePressed by playPauseInteractionSource.collectIsPressedAsState()

    val compactFactor = if (buttonHeight < 48.dp) 0.55f else 1f
    // Read only during layout and drawing so the press animation does not recompose the buttons every frame.
    val playPauseWeight =
        animateFloatAsState(
            targetValue =
                (
                    if (isPlayPausePressed) {
                        2.2f
                    } else if (isPrevPressed || isNextPressed) {
                        1.3f
                    } else {
                        1.9f
                    }
                ) * compactFactor,
            animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
            label = "playPauseWeight",
        )
    val backButtonWeight =
        animateFloatAsState(
            targetValue =
                if (isPrevPressed) {
                    0.9f
                } else if (isPlayPausePressed) {
                    0.4f
                } else if (isNextPressed) {
                    0.5f
                } else {
                    0.6f
                },
            animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
            label = "backButtonWeight",
        )
    val nextButtonWeight =
        animateFloatAsState(
            targetValue =
                if (isNextPressed) {
                    0.9f
                } else if (isPlayPausePressed) {
                    0.4f
                } else if (isPrevPressed) {
                    0.5f
                } else {
                    0.6f
                },
            animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
            label = "nextButtonWeight",
        )

    val effectiveSideButtonHeight = sideButtonHeight ?: buttonHeight
    val isCompact = buttonHeight < 52.dp
    val minPlayWidth =
        if (buttonHeight < 40.dp) {
            44.dp
        } else if (buttonHeight < 48.dp) {
            80.dp
        } else if (isCompact) {
            100.dp
        } else {
            160.dp
        }
    val sideShape = RoundedCornerShape(effectiveSideButtonHeight / 2)
    // ButtonDefaults.shapes snaps instead of morphing when its shape changes, so play/pause animates the corner here.
    val playCorner =
        animateDpAsState(
            targetValue =
                when {
                    isPlayPausePressed -> 8.dp
                    useRoundedRect -> 16.dp
                    isCompact -> if (isPlaying) 14.dp else 28.dp
                    else -> if (isPlaying) 20.dp else 48.dp
                },
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "playPauseCorner",
        )
    val playShape = remember(playCorner) { AnimatedCornerShape(playCorner) }
    val iconSize = if (isCompact) 20.dp else 24.dp
    val labelMinFontSize = MaterialTheme.typography.labelSmall.fontSize
    val labelMaxFontSize = MaterialTheme.typography.titleLarge.fontSize
    val labelAutoSize = remember(labelMinFontSize, labelMaxFontSize) { SingleLineAutoSize(labelMinFontSize, labelMaxFontSize) }
    val loadingText = stringResource(Res.string.loading)

    val gap = if (isCompact) 6.dp else 8.dp
    Layout(
        modifier = modifier.wrapContentWidth(Alignment.CenterHorizontally),
        content = {
            PlayerPrimaryControlButton(
                onClick = { onSkipPrevious?.invoke() },
                enabled = onSkipPrevious != null,
                shapes = ButtonDefaults.shapes(shape = sideShape),
                interactionSource = prevInteractionSource,
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor =
                            if (usesSolidMonochromePlayerControls() ||
                                usesAdaptiveMonochromePlayerControls()
                            ) {
                                sideButtonContainerColor
                            } else {
                                sideButtonContainerColor.copy(alpha = 0.8f)
                            },
                        contentColor = sideButtonContentColor,
                    ),
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                modifier =
                    Modifier
                        .height(effectiveSideButtonHeight)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .tvFocusHighlight(sideShape, scale = 1f)
                        .playerControlBlend(),
            ) {
                Icon(MetrolistIcons.Rounded.SkipPrevious, previousText, modifier = Modifier.size(iconSize))
            }

            PlayerPrimaryControlButton(
                onClick = {
                    haptics.toggle(!isPlaying)
                    onTogglePlay()
                },
                shapes = ButtonShapes(playShape, playShape),
                interactionSource = playPauseInteractionSource,
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor =
                            if (usesAdaptiveMonochromePlayerControls()) {
                                playerAccentContainerColor()
                            } else {
                                centerButtonContainerColor
                            },
                        contentColor =
                            if (usesAdaptiveMonochromePlayerControls()) {
                                playerOnAccentContentColor()
                            } else {
                                centerButtonContentColor
                            },
                    ),
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                modifier =
                    Modifier
                        .height(buttonHeight)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .tvFocusHighlight(playShape, scale = 1f, color = centerButtonContentColor)
                        .then(
                            if (playPauseFocusRequester != null) {
                                Modifier.focusRequester(playPauseFocusRequester)
                            } else {
                                Modifier
                            },
                        ),
            ) {
                if (isLoading && showLoadingIndicator) {
                    LoadingIndicator(
                        modifier =
                            Modifier.size(if (isCompact) 20.dp else 28.dp).semantics {
                                contentDescription = loadingText
                            },
                        color = LocalContentColor.current,
                    )
                } else {
                    Row(
                        modifier = Modifier.padding(horizontal = if (isCompact) 0.dp else 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (isPlaying) MetrolistIcons.Rounded.Pause else MetrolistIcons.Rounded.PlayArrow,
                            if (showLabels) {
                                null
                            } else if (isPlaying) {
                                pauseText
                            } else {
                                playText
                            },
                            modifier =
                                Modifier.size(
                                    if (isCompact) {
                                        20.dp
                                    } else if (showLabels) {
                                        28.dp
                                    } else {
                                        IconButtonDefaults.largeIconSize
                                    },
                                ),
                        )
                        if (showLabels) {
                            val playPauseText = if (isPlaying) pauseText else playText
                            val labelEffectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                            val labelSpatialSpec = MaterialTheme.motionScheme.fastSpatialSpec<IntSize>()
                            Spacer(Modifier.width(if (isCompact) 6.dp else 10.dp))
                            AnimatedContent(
                                targetState = playPauseText,
                                modifier =
                                    Modifier.weight(1f, fill = false).clearAndSetSemantics {
                                        text = AnnotatedString(playPauseText)
                                    },
                                transitionSpec = {
                                    (fadeIn(labelEffectsSpec) togetherWith fadeOut(labelEffectsSpec))
                                        .using(SizeTransform { _, _ -> labelSpatialSpec })
                                },
                                contentAlignment = Alignment.Center,
                                label = "playPauseLabel",
                            ) { labelText ->
                                Text(
                                    labelText,
                                    style =
                                        (if (isCompact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge).copy(
                                            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                                        ),
                                    autoSize = if (isCompact) null else labelAutoSize,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            PlayerPrimaryControlButton(
                onClick = { onSkipNext?.invoke() },
                enabled = onSkipNext != null,
                shapes = ButtonDefaults.shapes(shape = sideShape),
                interactionSource = nextInteractionSource,
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor =
                            if (usesSolidMonochromePlayerControls() ||
                                usesAdaptiveMonochromePlayerControls()
                            ) {
                                sideButtonContainerColor
                            } else {
                                sideButtonContainerColor.copy(alpha = 0.85f)
                            },
                        contentColor = sideButtonContentColor,
                    ),
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                modifier =
                    Modifier
                        .height(effectiveSideButtonHeight)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .tvFocusHighlight(sideShape, scale = 1f)
                        .playerControlBlend(),
            ) {
                Icon(MetrolistIcons.Rounded.SkipNext, nextText, modifier = Modifier.size(iconSize))
            }
        },
    ) { measurables, constraints ->
        val gapPx = if (constraints.hasBoundedWidth) minOf(gap.roundToPx(), constraints.maxWidth / 2) else gap.roundToPx()
        val weights = floatArrayOf(backButtonWeight.value, playPauseWeight.value, nextButtonWeight.value)
        val space =
            if (constraints.hasBoundedWidth) {
                constraints.maxWidth - gapPx * 2
            } else {
                (minPlayWidth.toPx() * weights.sum() / weights[1]).roundToInt()
            }.coerceAtLeast(0)
        val back = (space * weights[0] / weights.sum()).roundToInt()
        val next = (space * weights[2] / weights.sum()).roundToInt()
        // The play button takes the rounding remainder so the row never exceeds its width.
        val widths = listOf(back, space - back - next, next)
        val placeables =
            measurables.mapIndexed { index, measurable ->
                measurable.measure(Constraints(minWidth = widths[index], maxWidth = widths[index], maxHeight = constraints.maxHeight))
            }
        val height = placeables.maxOf { it.height }
        layout(widths.sum() + gapPx * 2, height) {
            var x = 0
            placeables.forEach {
                it.placeRelative(x, (height - it.height) / 2)
                x += it.width + gapPx
            }
        }
    }
}

/** Corner radius read while drawing, so animating it does not recompose the button. */
private class AnimatedCornerShape(
    private val radius: State<Dp>,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = RoundedCornerShape(radius.value).createOutline(size, layoutDirection, density)
}

/**
 * Step-based autosize for a single-line label inside a button whose width animates.
 * TextAutoSize.StepBased lays the text out about seven times on every width change, which stalled
 * every frame of the play/pause press animation. This keeps each label's size while the width
 * stays between the natural width of that size and of the next step.
 */
private class SingleLineAutoSize(
    private val minFontSize: TextUnit,
    private val maxFontSize: TextUnit,
    private val stepSize: TextUnit = 0.25.sp,
) : TextAutoSize {
    private class Fit(
        val fontSize: TextUnit,
        val naturalWidth: Int,
        val fromWidth: Int,
        val untilWidth: Int,
    )

    private val fits = HashMap<AnnotatedString, Fit>()
    private var cachedDensity = 0f
    private var cachedFontScale = 0f

    override fun TextAutoSizeLayoutScope.getFontSize(
        constraints: Constraints,
        text: AnnotatedString,
    ): TextUnit {
        if (density != cachedDensity || fontScale != cachedFontScale) {
            fits.clear()
            cachedDensity = density
            cachedFontScale = fontScale
        }
        val width = constraints.maxWidth
        fits[text]?.let { fit ->
            if (width >= fit.fromWidth && width < fit.untilWidth) {
                // Compose reuses the last performLayout result when its font size matches, so lay out with the real constraints.
                val layout = performLayout(constraints, text, fit.fontSize)
                if (ceil(layout.multiParagraph.intrinsics.maxIntrinsicWidth).toInt() == fit.naturalWidth) return fit.fontSize
                // The font finished loading after this fit was measured.
                fits.clear()
            }
        }

        // Step in sp so every candidate lands on the sp grid under Android's non-linear font scaling.
        val smallest = minFontSize.value
        val step = stepSize.value
        val lastIndex = floor((maxFontSize.value - smallest) / step).toInt().coerceAtLeast(0)
        val unbounded = Constraints(maxHeight = constraints.maxHeight)
        val naturalWidths = HashMap<Int, Int>()

        fun naturalWidth(index: Int) =
            naturalWidths.getOrPut(index) { performLayout(unbounded, text, (smallest + index * step).sp).size.width }

        // Largest step whose single-line width fits; -1 when even the smallest size is ellipsized.
        var low = 0
        var high = lastIndex
        var best = -1
        while (low <= high) {
            val mid = (low + high) / 2
            if (naturalWidth(mid) <= width) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        val index = best.coerceAtLeast(0)
        val fit =
            Fit(
                fontSize = (smallest + index * step).sp,
                naturalWidth = naturalWidth(index),
                fromWidth = if (best < 0) 0 else naturalWidth(best),
                untilWidth = if (best == lastIndex) Int.MAX_VALUE else naturalWidth(best + 1),
            )
        if (fits.size >= 8) fits.clear()
        fits[text] = fit
        performLayout(constraints, text, fit.fontSize)
        return fit.fontSize
    }

    override fun equals(other: Any?): Boolean =
        other is SingleLineAutoSize &&
            other.minFontSize == minFontSize &&
            other.maxFontSize == maxFontSize &&
            other.stepSize == stepSize

    override fun hashCode(): Int {
        var result = minFontSize.hashCode()
        result = 31 * result + maxFontSize.hashCode()
        result = 31 * result + stepSize.hashCode()
        return result
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Suppress("DEPRECATION")
@Composable
private fun PlayerPrimaryControlButton(
    onClick: () -> Unit,
    shapes: ButtonShapes,
    interactionSource: MutableInteractionSource,
    colors: ButtonColors,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val configuration = LocalRippleConfiguration.current
    val rippleAlpha = configuration?.rippleAlpha ?: RippleDefaults.RippleAlpha
    val contentColor = if (enabled) colors.contentColor else colors.disabledContentColor
    val rippleColor = rememberUpdatedState(configuration?.color?.takeOrElse { contentColor } ?: contentColor)
    val indication = remember(rippleAlpha.pressedAlpha) { PlayerControlRipple(rippleColor, rippleAlpha.pressedAlpha) }
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        FilledTonalButton(
            onClick = onClick,
            shapes = shapes,
            interactionSource = interactionSource,
            colors = colors,
            contentPadding = contentPadding,
            modifier = modifier,
            enabled = enabled,
        ) {
            // Keep Material hover and focus feedback inside the animated surface clip.
            CompositionLocalProvider(LocalRippleConfiguration provides configuration) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .indication(interactionSource, ripple(focusRingShape = shapes.shape, enablePressIndication = false))
                            .then(if (configuration != null) Modifier.indication(interactionSource, indication) else Modifier),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    }
}

@Composable
fun PlayerLikeShareButtons(
    isLiked: Boolean,
    onLikeClick: () -> Unit,
    onShareClick: () -> Unit,
    modifier: Modifier = Modifier,
    groupHeight: Dp = 36.dp,
    buttonWidth: Dp = groupHeight,
    iconSize: Dp = 18.dp,
    onMoreClick: (() -> Unit)? = null,
    isMoreActive: Boolean = false,
    onAltShareClick: ((onCopied: () -> Unit) -> Unit)? = null,
) {
    val isTv = LocalIsTv.current

    var isCopied by remember { mutableStateOf(false) }
    var copyAttempt by remember { mutableStateOf(0L) }
    var copyJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val coroutineScope = rememberCoroutineScope()
    var isShiftPressed by remember { mutableStateOf(false) }

    val shareInteractionSource = remember { MutableInteractionSource() }
    val hapticFeedback = rememberMetrolistHaptics()

    val linkCopiedDesc = stringResource(Res.string.link_copied_to_clipboard)
    val shareDesc = stringResource(Res.string.share)
    val likeDesc = stringResource(Res.string.action_like)
    val moreDesc = stringResource(Res.string.more_options)

    val triggerCopied = {
        isCopied = true
        copyJob?.cancel()
        copyJob =
            coroutineScope.launch {
                delay(800.milliseconds)
                isCopied = false
            }
    }

    val handleAltShareClick = {
        hapticFeedback.perform(HapticEvent.LONG_PRESS)
        val attempt = ++copyAttempt
        copyJob?.cancel()
        isCopied = false
        if (onAltShareClick != null) {
            onAltShareClick { if (attempt == copyAttempt) triggerCopied() }
        } else {
            onShareClick()
        }
    }

    val handleShareClick = {
        if (isShiftPressed && onAltShareClick != null) {
            handleAltShareClick()
        } else {
            copyAttempt++
            copyJob?.cancel()
            isCopied = false
            onShareClick()
        }
    }

    Row(
        modifier = modifier.height(groupHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ButtonGroup(
            overflowIndicator = { menuState -> ButtonGroupDefaults.OverflowIndicator(menuState) },
            expandedRatio = 1f,
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .height(groupHeight)
                    .playerControlBlend(),
        ) {
            if (!isTv) {
                customItem(
                    buttonGroupContent = {
                        val shareShape = ButtonGroupDefaults.connectedLeadingButtonShape
                        Surface(
                            shape = shareShape,
                            color = playerInactiveControlContainerColor(),
                            contentColor = playerControlContentColor(),
                            modifier =
                                Modifier
                                    .size(width = buttonWidth, height = groupHeight)
                                    .pointerInput(Unit) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                isShiftPressed = event.keyboardModifiers.isShiftPressed
                                            }
                                        }
                                    }.clip(shareShape)
                                    .combinedClickable(
                                        hapticFeedbackEnabled = false,
                                        interactionSource = shareInteractionSource,
                                        indication = ripple(),
                                        onClick = { handleShareClick() },
                                        onLongClick = onAltShareClick?.let { { handleAltShareClick() } },
                                    ).tvFocusHighlight(shareShape, scale = 1f)
                                    .semantics {
                                        contentDescription = if (isCopied) linkCopiedDesc else shareDesc
                                        role = Role.Button
                                        if (onAltShareClick != null) {
                                            onLongClick {
                                                handleAltShareClick()
                                                true
                                            }
                                        }
                                    },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Icon(
                                    if (isCopied) MetrolistIcons.Default.Check else MetrolistIcons.Outlined.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(iconSize),
                                )
                            }
                        }
                    },
                    menuContent = { menuState ->
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    if (isCopied) MetrolistIcons.Default.Check else MetrolistIcons.Outlined.Share,
                                    contentDescription = null,
                                )
                            },
                            text = { Text(if (isCopied) stringResource(Res.string.copied) else stringResource(Res.string.share)) },
                            onClick = {
                                if (isShiftPressed && onAltShareClick != null) {
                                    handleAltShareClick()
                                } else {
                                    handleShareClick()
                                }
                                menuState.dismiss()
                            },
                        )
                    },
                )
            }
            customItem(
                buttonGroupContent = {
                    PlayerGroupToggleButton(
                        checked = isLiked,
                        onCheckedChange = { onLikeClick() },
                        leading = isTv,
                        trailing = true,
                        height = groupHeight,
                        modifier =
                            Modifier
                                .width(buttonWidth)
                                .tvFocusHighlight(
                                    if (isTv) RoundedCornerShape(50) else ButtonGroupDefaults.connectedTrailingButtonShape,
                                    scale = 1f,
                                    color = if (isLiked) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.primary,
                                ).semantics { contentDescription = likeDesc },
                    ) {
                        Icon(
                            if (isLiked) MetrolistIcons.Default.Favorite else MetrolistIcons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                        )
                    }
                },
                menuContent = { menuState ->
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                if (isLiked) MetrolistIcons.Default.Favorite else MetrolistIcons.Outlined.FavoriteBorder,
                                contentDescription = null,
                            )
                        },
                        text = { Text(stringResource(Res.string.action_like)) },
                        onClick = {
                            onLikeClick()
                            menuState.dismiss()
                        },
                    )
                },
            )
        }

        if (onMoreClick != null) {
            Spacer(Modifier.width(8.dp))
            PlayerGroupToggleButton(
                checked = isMoreActive,
                onCheckedChange = { onMoreClick() },
                leading = true,
                trailing = true,
                height = groupHeight,
                modifier =
                    Modifier
                        .width(buttonWidth)
                        .semantics { contentDescription = moreDesc }
                        .navigationPopupSource(),
            ) {
                Icon(
                    MetrolistIcons.Default.MoreVert,
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}
