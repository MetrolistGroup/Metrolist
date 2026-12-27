@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.add_to_playlist
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.link_copied_to_clipboard
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.podcast_skip_next_episode
import com.metrolist.shared.generated.resources.podcast_skip_previous_episode
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.share
import com.metrolist.shared.playback.LocalPlayerSession
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.PlayerType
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

/** Draw-phase alpha for player controls, avoiding an ancestor offscreen layer that breaks [BlendMode.Screen]. */
val LocalPlayerControlAlpha = staticCompositionLocalOf<(() -> Float)?> { null }

@Composable
fun Modifier.playerControlAlpha(): Modifier {
    val alphaProvider = LocalPlayerControlAlpha.current ?: return this
    return graphicsLayer { alpha = alphaProvider() }
}

@Composable
fun Modifier.playerControlBlend(): Modifier {
    val playerBackground = Settings.shared.playerBackgroundStyle
    val darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val blendMode = LocalPlayerControlBlendMode.current
    val alphaProvider = LocalPlayerControlAlpha.current
    return graphicsLayer {
        if (alphaProvider != null) alpha = alphaProvider()
        val effectiveBlendMode =
            blendMode ?: if (playerBackground != PlayerBackgroundStyle.SOLID && darkTheme) BlendMode.Screen else BlendMode.SrcOver
        this.blendMode = effectiveBlendMode
        compositingStrategy =
            if (effectiveBlendMode != BlendMode.SrcOver) CompositingStrategy.Offscreen else CompositingStrategy.Auto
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
    onLongSkipPrevious: (() -> Unit)? = null,
    onLongSkipNext: (() -> Unit)? = null,
    iconSize: Dp = if (buttonHeight < 52.dp) 20.dp else 24.dp,
    labelStyle: TextStyle = if (buttonHeight < 52.dp) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleLarge,
) {
    val haptics = rememberMetrolistHaptics()
    val prevInteractionSource = remember { MutableInteractionSource() }
    val nextInteractionSource = remember { MutableInteractionSource() }
    val playPauseInteractionSource = remember { MutableInteractionSource() }

    val isPrevPressed by prevInteractionSource.collectIsPressedAsState()
    val isNextPressed by nextInteractionSource.collectIsPressedAsState()
    val isPlayPausePressed by playPauseInteractionSource.collectIsPressedAsState()

    val compactFactor = if (buttonHeight < 48.dp) 0.55f else 1f
    val restingPlayWeight = 1.9f * compactFactor
    val restingSideWeight = 0.6f
    // Read only during layout and drawing so the press animation does not recompose the buttons every frame.
    val playPauseWeight =
        animateFloatAsState(
            targetValue =
                when {
                    isPlayPausePressed -> 2.2f * compactFactor
                    isPrevPressed || isNextPressed -> 1.3f * compactFactor
                    else -> restingPlayWeight
                },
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
                    restingSideWeight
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
                    restingSideWeight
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
                    useRoundedRect && Settings.shared.playerType == PlayerType.MODERN -> 16.dp
                    isCompact -> if (isPlaying) 14.dp else 28.dp
                    else -> if (isPlaying) 20.dp else 48.dp
                },
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "playPauseCorner",
        )
    val playShape = remember(playCorner) { AnimatedCornerShape(playCorner) }
    val loadingText = stringResource(Res.string.loading)

    val gap = if (isCompact) 6.dp else 8.dp
    val buttons: @Composable (Int) -> Unit =
        { restingPlayWidth ->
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
                        .playerControlBlend()
                        .episodeLongPress(onSkipPrevious != null, forward = false, action = onLongSkipPrevious),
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
                        .playerControlAlpha()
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
                            Modifier.size(if (isCompact) iconSize else iconSize + 4.dp).semantics {
                                contentDescription = loadingText
                            },
                        color = LocalContentColor.current,
                    )
                } else if (showLabels) {
                    PlayPauseLabel(
                        isPlaying = isPlaying,
                        playText = playText,
                        pauseText = pauseText,
                        isCompact = isCompact,
                        iconSize = iconSize,
                        labelStyle = labelStyle,
                        restingWidth = restingPlayWidth,
                    )
                } else {
                    Icon(
                        if (isPlaying) MetrolistIcons.Rounded.Pause else MetrolistIcons.Rounded.PlayArrow,
                        if (isPlaying) pauseText else playText,
                        modifier =
                            Modifier
                                .padding(horizontal = if (isCompact) 0.dp else 8.dp)
                                .size(if (isCompact) 20.dp else IconButtonDefaults.largeIconSize),
                    )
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
                        .playerControlBlend()
                        .episodeLongPress(onSkipNext != null, forward = true, action = onLongSkipNext),
            ) {
                Icon(MetrolistIcons.Rounded.SkipNext, nextText, modifier = Modifier.size(iconSize))
            }
        }

    BoxWithConstraints(modifier.wrapContentWidth(Alignment.CenterHorizontally)) {
        val density = LocalDensity.current
        val gapPx = with(density) { gap.roundToPx() }
        val restingPlayWidth =
            if (constraints.hasBoundedWidth) {
                val available = (constraints.maxWidth - gapPx * 2).coerceAtLeast(0)
                val side = (available * restingSideWeight / (restingPlayWeight + 2 * restingSideWeight)).roundToInt()
                available - 2 * side
            } else {
                with(density) { minPlayWidth.roundToPx() }
            }
        Layout(content = { buttons(restingPlayWidth) }) { measurables, bounds ->
            val backWeight = backButtonWeight.value
            val playWeight = playPauseWeight.value
            val nextWeight = nextButtonWeight.value
            val total = backWeight + playWeight + nextWeight
            val spacing = minOf(gapPx, bounds.maxWidth / 2)
            val space =
                if (bounds.hasBoundedWidth) {
                    bounds.maxWidth - 2 * spacing
                } else {
                    (minPlayWidth.toPx() * total / playWeight).roundToInt()
                }
            val back = (space * backWeight / total).roundToInt()
            val next = (space * nextWeight / total).roundToInt()
            // The play button takes the rounding remainder so the row never exceeds its width.
            val widths = intArrayOf(back, space - back - next, next)
            val placeables =
                measurables.mapIndexed { index, measurable ->
                    measurable.measure(Constraints(minWidth = widths[index], maxWidth = widths[index], maxHeight = bounds.maxHeight))
                }
            val height = placeables.maxOf { it.height }
            layout(space + spacing * 2, height) {
                var x = 0
                placeables.forEach {
                    // Transport buttons keep their left-to-right order in RTL languages.
                    it.place(x, (height - it.height) / 2)
                    x += it.width + spacing
                }
            }
        }
    }
}

@Composable
private fun PlayPauseLabel(
    isPlaying: Boolean,
    playText: String,
    pauseText: String,
    isCompact: Boolean,
    iconSize: Dp,
    labelStyle: TextStyle,
    restingWidth: Int,
) {
    val target = if (isPlaying && playText != pauseText) 1f else 0f
    val position = animateFloatAsState(target, MaterialTheme.motionScheme.fastSpatialSpec(), label = "playPausePosition")
    val fade = animateFloatAsState(target, MaterialTheme.motionScheme.fastEffectsSpec(), label = "playPauseFade")
    val labelAutoSize =
        if (isCompact) {
            null
        } else {
            TextAutoSize.StepBased(
                minFontSize = MaterialTheme.typography.labelSmall.fontSize,
                maxFontSize = labelStyle.fontSize,
            )
        }
    val style =
        labelStyle.copy(
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
            fontWeight = FontWeight.SemiBold,
        )
    // Measure both labels up front. A toggle only moves the icon and fades the two text layers.
    Layout(
        modifier =
            Modifier
                .layout { measurable, bounds ->
                    // Keep text layout independent of the press spring, including its rebound.
                    val child = measurable.measure(Constraints(maxWidth = restingWidth, maxHeight = bounds.maxHeight))
                    val width = minOf(child.width, bounds.maxWidth)
                    layout(width, child.height) {
                        val scale = if (child.width > width) width.toFloat() / child.width else 1f
                        child.placeRelativeWithLayer((width - child.width) / 2, 0) {
                            scaleX = scale
                            scaleY = scale
                            clip = true
                        }
                    }
                }.padding(horizontal = if (isCompact) 0.dp else 8.dp)
                .clearAndSetSemantics {
                    text = AnnotatedString(if (isPlaying) pauseText else playText)
                },
        content = {
            Icon(
                if (isPlaying) MetrolistIcons.Rounded.Pause else MetrolistIcons.Rounded.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(if (isCompact) iconSize else iconSize + 4.dp),
            )
            for (label in listOf(playText, pauseText)) {
                Text(
                    label,
                    style = style,
                    autoSize = labelAutoSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) { measurables, constraints ->
        val icon = measurables[0].measure(constraints)
        val gap = (if (isCompact) 6.dp else 10.dp).roundToPx().coerceAtMost(constraints.maxWidth - icon.width)
        val labelBounds = constraints.copy(maxWidth = constraints.maxWidth - icon.width - gap)
        val play = measurables[1].measure(labelBounds)
        val pause = measurables[2].measure(labelBounds)
        val width = icon.width + gap + maxOf(play.width, pause.width)
        val height = maxOf(icon.height, play.height, pause.height)
        layout(width, height) {
            val labelWidth = lerp(play.width, pause.width, position.value.coerceIn(0f, 1f))
            val start = (width - icon.width - gap - labelWidth) / 2
            icon.placeRelative(start, (height - icon.height) / 2)
            val labelStart = start + icon.width + gap
            play.placeRelativeWithLayer(labelStart, (height - play.height) / 2) { alpha = 1f - fade.value }
            pause.placeRelativeWithLayer(labelStart, (height - pause.height) / 2) { alpha = fade.value }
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

@Composable
internal fun Modifier.episodeLongPress(
    enabled: Boolean,
    forward: Boolean,
    action: (() -> Unit)?,
): Modifier {
    if (!enabled || action == null) return this
    val active = LocalPlayerSession.current?.podcastSeekActive ?: return this
    val seekActive = active.collectAsState()
    val currentAction by rememberUpdatedState(action)
    val label = stringResource(if (forward) Res.string.podcast_skip_next_episode else Res.string.podcast_skip_previous_episode)
    val withSemantics =
        if (seekActive.value) {
            semantics {
                onLongClick(label) {
                    currentAction()
                    true
                }
            }
        } else {
            this
        }
    // Stays attached when the skip lands on music, so the release can't also click the button.
    return withSemantics.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(pass = PointerEventPass.Initial)
            if (!seekActive.value) return@awaitEachGesture
            // Release and cancellation both finish the block. Only a timeout starts an episode skip.
            val finished =
                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    waitForUpOrCancellation(pass = PointerEventPass.Initial)
                    true
                }
            if (finished != null) return@awaitEachGesture
            currentAction()
            waitForUpOrCancellation(pass = PointerEventPass.Initial)?.consume()
        }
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

// Null hides the player's add to playlist button.
val LocalPlayerAddToPlaylist = compositionLocalOf<(() -> Unit)?> { null }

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
    val onAddToPlaylist = LocalPlayerAddToPlaylist.current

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
    val addToPlaylistDesc = stringResource(Res.string.add_to_playlist)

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
            if (onAddToPlaylist != null) {
                customItem(
                    buttonGroupContent = {
                        // An action, not a toggle, so screen readers do not announce a checked state.
                        val addShape = playerGroupButtonShapes(leading = isTv, trailing = false).shape
                        Surface(
                            shape = addShape,
                            color = playerInactiveControlContainerColor(),
                            contentColor = playerControlContentColor(),
                            modifier =
                                Modifier
                                    .size(width = buttonWidth, height = groupHeight)
                                    .clip(addShape)
                                    .clickable(role = Role.Button, onClick = onAddToPlaylist)
                                    .tvFocusHighlight(addShape, scale = 1f)
                                    .semantics { contentDescription = addToPlaylistDesc },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Icon(
                                    MetrolistIcons.AutoMirrored.Outlined.PlaylistAdd,
                                    contentDescription = null,
                                    modifier = Modifier.size(iconSize),
                                )
                            }
                        }
                    },
                    menuContent = { menuState ->
                        DropdownMenuItem(
                            leadingIcon = { Icon(MetrolistIcons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = null) },
                            text = { Text(addToPlaylistDesc) },
                            onClick = {
                                onAddToPlaylist()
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
                        leading = isTv && onAddToPlaylist == null,
                        trailing = true,
                        height = groupHeight,
                        modifier =
                            Modifier
                                .width(buttonWidth)
                                .tvFocusHighlight(
                                    if (isTv && onAddToPlaylist == null) {
                                        RoundedCornerShape(50)
                                    } else {
                                        ButtonGroupDefaults.connectedTrailingButtonShape
                                    },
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
