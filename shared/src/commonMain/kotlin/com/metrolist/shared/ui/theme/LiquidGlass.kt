/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.utils.liquidGlassOpticalEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI

/**
 * Optical glass surface variants modeled on Apple's Liquid Glass material guidelines.
 *
 * - [REGULAR]: Adaptive frosted material for floating navigation, mini-player, menus, and toolbars.
 * - [CLEAR]: Ultra-translucent lens strictly for bold controls over photos, album artwork, or video.
 */
enum class LiquidGlassVariant {
    REGULAR,
    CLEAR,
}

/** Shared spring and fade specs calibrated for fluid, gel-like Liquid Glass interaction. */
object LiquidGlassMotion {
    val PressScaleSpec: FiniteAnimationSpec<Float> =
        spring(dampingRatio = 0.56f, stiffness = 460f)

    val LensMorphSpec: FiniteAnimationSpec<Float> =
        spring(dampingRatio = 0.72f, stiffness = 500f)

    val MaterializeScaleSpec: FiniteAnimationSpec<Float> =
        spring(dampingRatio = 0.76f, stiffness = 420f)

    val MaterializeFadeSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = 190)

    val GlowInSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = 90)

    val GlowOutSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = 260)

    val RippleSpec: FiniteAnimationSpec<Float> =
        tween(durationMillis = 1_150, easing = LinearEasing)
}

/** Tracks an active water-drop refraction wave triggered by tapping or pressing a glass surface. */
@Stable
class LiquidGlassRippleState {
    var touchPosition by mutableStateOf(Offset.Zero)
        internal set
    val progress = Animatable(0f)
    private var job: Job? = null

    fun trigger(
        position: Offset,
        scope: CoroutineScope,
    ) {
        touchPosition = position
        job?.cancel()
        job =
            scope.launch {
                progress.snapTo(0.02f)
                progress.animateTo(1.35f, LiquidGlassMotion.RippleSpec)
                progress.snapTo(0f)
            }
    }
}

@Composable
fun rememberLiquidGlassRippleState(): LiquidGlassRippleState = remember { LiquidGlassRippleState() }

/** Observes down touches without consuming them and launches a water-drop refraction wave in [state]. */
fun Modifier.liquidGlassRippleTrigger(
    state: LiquidGlassRippleState,
    enabled: Boolean = true,
): Modifier =
    composed {
        if (!enabled) return@composed this
        val scope = rememberCoroutineScope()
        val motionEnabled = !rememberReducedMotion()
        if (!motionEnabled) return@composed this
        pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                state.trigger(down.position, scope)
            }
        }
    }

/**
 * Renders live blurred + AGSL-refracted backdrop content clipped cleanly to [shape], meant to sit
 * behind crisp foreground typography and icons inside a floating Liquid Glass surface.
 */
@Composable
fun LiquidGlassBackdropLayer(
    shape: Shape,
    cornerRadius: Dp,
    darkBackdrop: Boolean,
    tintColor: Color,
    modifier: Modifier = Modifier,
    backdrop: LiquidGlassBackdropState? = LocalLiquidGlassBackdrop.current,
    config: LiquidGlassConfig = LocalLiquidGlassConfig.current,
    tilt: Offset = LocalLiquidGlassTilt.current,
    rippleState: LiquidGlassRippleState? = null,
    scopeEnabled: Boolean = true,
    opacityOverride: Float? = null,
    blurScale: Float = 1f,
    drawTintWash: Boolean = true,
    enableShimmer: Boolean = false,
    variant: LiquidGlassVariant = LiquidGlassVariant.REGULAR,
) {
    if (!config.enabled || !scopeEnabled) return
    val reducedMotion = rememberReducedMotion()
    val shimmerPhase =
        if (enableShimmer && config.idleShimmerEnabled && config.shimmerIntensity > 0.01f && !reducedMotion) {
            val transition = rememberInfiniteTransition(label = "liquidGlassShimmer")
            val animated by transition.animateFloat(
                initialValue = 0f,
                targetValue = (PI * 2.0).toFloat(),
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 7_200, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                label = "liquidGlassShimmerPhase",
            )
            animated
        } else {
            0f
        }

    val effectiveAlpha =
        (opacityOverride ?: config.opacity).let { base ->
            when {
                variant == LiquidGlassVariant.CLEAR -> (base * 0.45f).coerceIn(0.08f, 0.42f)
                darkBackdrop -> base.coerceIn(0.18f, 0.88f)
                config.lightBacking == LiquidGlassLightBacking.CRYSTAL_AIRY -> (base * 0.72f).coerceIn(0.16f, 0.70f)
                config.lightBacking == LiquidGlassLightBacking.RICH_FROSTED -> (base * 1.15f).coerceIn(0.32f, 0.88f)
                else -> (base * 0.92f).coerceIn(0.22f, 0.82f)
            }
        }

    val washColor =
        if (darkBackdrop) {
            lerp(Color(0xFF141A26), tintColor, config.tintStrength.coerceIn(0f, 0.55f)).copy(alpha = effectiveAlpha)
        } else {
            lerp(Color(0xFFF8FAFE), tintColor, (config.tintStrength * 0.55f).coerceIn(0f, 0.35f)).copy(alpha = effectiveAlpha)
        }

    Box(
        modifier =
            modifier
                .graphicsLayer {
                    this.shape = shape
                    clip = true
                },
    ) {
        if (backdrop != null && backdrop.hasRecordedContent) {
            Spacer(
                modifier =
                    Modifier
                        .matchParentSize()
                        .liquidGlassOpticalEffect(
                            config = config,
                            cornerRadius = cornerRadius,
                            darkBackdrop = darkBackdrop,
                            tintColor = tintColor,
                            tilt = tilt,
                            touchPos = rippleState?.touchPosition ?: Offset.Zero,
                            rippleTime = rippleState?.progress?.value ?: 0f,
                            shimmerPhase = shimmerPhase,
                            blurScale = blurScale,
                            enabled = true,
                        ).drawLiquidGlassBackdrop(backdrop, enabled = true),
            )
        }
        if (drawTintWash) {
            Spacer(
                modifier =
                    Modifier
                        .matchParentSize()
                        .drawWithCache {
                            val sheen =
                                LiquidGlassTokens.innerSheenBrush(
                                    darkBackdrop = darkBackdrop,
                                    variant = variant,
                                    accentTint = tintColor,
                                    intensity = config.specularIntensity.coerceIn(0.15f, 1.25f),
                                    end = Offset(size.width, size.height),
                                )
                            onDrawBehind {
                                drawRect(washColor)
                                drawRect(
                                    brush = sheen,
                                    blendMode = if (darkBackdrop) BlendMode.Plus else BlendMode.SrcOver,
                                )
                            }
                        },
            )
        }
    }
}

/**
 * Color and optical parameters for Liquid Glass surfaces derived from the active [ColorScheme].
 */
object LiquidGlassTokens {
    private val CoolObsidian = Color(0xFF0A0D14)
    private val CrystalWhite = Color(0xFFF6F8FC)
    private val FrostedMist = Color(0xFFEAF0F8)
    private val SilverHighlight = Color(0xFFFFFFFF)

    /** HIG-recommended dark scrim behind [LiquidGlassVariant.CLEAR] controls over bright media. */
    val ClearMediaDimmingColor: Color = Color.Black.copy(alpha = 0.35f)

    fun isDark(colorScheme: ColorScheme): Boolean = colorScheme.surface.luminance() < 0.5f

    /** Translucent glass body color tinted subtly with the active accent chroma. */
    fun containerColor(
        colorScheme: ColorScheme,
        variant: LiquidGlassVariant = LiquidGlassVariant.REGULAR,
        selected: Boolean = false,
        darkBackdrop: Boolean = isDark(colorScheme),
        accentTint: Color = colorScheme.primary,
        opacity: Float? = null,
    ): Color {
        if (selected) {
            return if (darkBackdrop) {
                lerp(SilverHighlight, accentTint, 0.28f).copy(alpha = 0.28f)
            } else {
                lerp(accentTint, SilverHighlight, 0.35f).copy(alpha = 0.22f)
            }
        }
        return when (variant) {
            LiquidGlassVariant.REGULAR -> {
                if (darkBackdrop) {
                    val base = lerp(Color(0xFF1A202C), accentTint, 0.14f)
                    base.copy(alpha = opacity?.coerceIn(0.18f, 0.90f) ?: 0.56f)
                } else {
                    val base = lerp(Color(0xFFF7F9FD), accentTint, 0.08f)
                    base.copy(alpha = opacity?.coerceIn(0.20f, 0.92f) ?: 0.62f)
                }
            }

            LiquidGlassVariant.CLEAR -> {
                if (darkBackdrop) {
                    lerp(SilverHighlight, accentTint, 0.16f).copy(alpha = opacity?.coerceIn(0.08f, 0.50f) ?: 0.18f)
                } else {
                    lerp(Color(0xFF10141C), accentTint, 0.10f).copy(alpha = opacity?.coerceIn(0.06f, 0.40f) ?: 0.12f)
                }
            }
        }
    }

    /** Crisp 45-degree directional rim highlight simulating light bending along curved glass edges. */
    fun specularBorderBrush(
        darkBackdrop: Boolean,
        variant: LiquidGlassVariant = LiquidGlassVariant.REGULAR,
        accentTint: Color = SilverHighlight,
        intensity: Float = 1f,
        end: Offset = Offset(256f, 256f),
    ): Brush {
        val clamped = intensity.coerceIn(0f, 1.5f)
        val topAlpha =
            when {
                variant == LiquidGlassVariant.CLEAR && darkBackdrop -> 0.52f
                variant == LiquidGlassVariant.CLEAR -> 0.44f
                darkBackdrop -> 0.38f
                else -> 0.85f
            } * clamped
        val midAlpha = (if (darkBackdrop) 0.06f else 0.16f) * clamped
        val bottomTint = lerp(SilverHighlight, accentTint, 0.45f)
        val bottomAlpha =
            when {
                variant == LiquidGlassVariant.CLEAR && darkBackdrop -> 0.24f
                darkBackdrop -> 0.18f
                else -> 0.48f
            } * clamped
        return Brush.linearGradient(
            colorStops =
                arrayOf(
                    0.0f to SilverHighlight.copy(alpha = topAlpha.coerceIn(0f, 1f)),
                    0.34f to SilverHighlight.copy(alpha = midAlpha.coerceIn(0f, 1f)),
                    0.66f to bottomTint.copy(alpha = (midAlpha * 0.6f).coerceIn(0f, 1f)),
                    1.0f to bottomTint.copy(alpha = bottomAlpha.coerceIn(0f, 1f)),
                ),
            start = Offset.Zero,
            end = Offset(end.x.coerceAtLeast(1f), end.y.coerceAtLeast(1f)),
        )
    }

    /** Soft internal skylight sheen layered inside a glass container. */
    fun innerSheenBrush(
        darkBackdrop: Boolean,
        variant: LiquidGlassVariant = LiquidGlassVariant.REGULAR,
        accentTint: Color = SilverHighlight,
        intensity: Float = 1f,
        end: Offset = Offset(256f, 256f),
    ): Brush {
        val clamped = intensity.coerceIn(0f, 1.5f)
        val topWash =
            when {
                variant == LiquidGlassVariant.CLEAR -> 0.16f
                darkBackdrop -> 0.12f
                else -> 0.38f
            } * clamped
        val bottomGlow = (if (darkBackdrop) 0.07f else 0.10f) * clamped
        return Brush.linearGradient(
            colorStops =
                arrayOf(
                    0.0f to SilverHighlight.copy(alpha = topWash.coerceIn(0f, 1f)),
                    0.42f to Color.Transparent,
                    1.0f to lerp(SilverHighlight, accentTint, 0.55f).copy(alpha = bottomGlow.coerceIn(0f, 1f)),
                ),
            start = Offset.Zero,
            end = Offset(end.x.coerceAtLeast(1f), end.y.coerceAtLeast(1f)),
        )
    }

    /**
     * Transforms a generated Material 3 [ColorScheme] into a luminous Apple Liquid Glass palette
     * while preserving user theme seeds, dynamic wallpaper colors, and all existing shape tokens.
     *
     * Falls back to the original scheme if any contrast check fails.
     */
    fun refineColorScheme(
        source: ColorScheme,
        isDark: Boolean,
        pureBlack: Boolean = false,
    ): ColorScheme {
        val accent = source.primary
        val refined =
            if (isDark) {
                val baseSurface = if (pureBlack) Color.Black else lerp(CoolObsidian, accent, 0.045f)
                val stepLowest = if (pureBlack) Color.Black else lerp(Color(0xFF070A10), accent, 0.035f)
                val stepLow = if (pureBlack) Color(0xFF090C12) else lerp(Color(0xFF10151F), accent, 0.06f)
                val stepMid = if (pureBlack) Color(0xFF11151E) else lerp(Color(0xFF171D29), accent, 0.085f)
                val stepHigh = if (pureBlack) Color(0xFF191F2B) else lerp(Color(0xFF1F2736), accent, 0.105f)
                val stepHighest = if (pureBlack) Color(0xFF222938) else lerp(Color(0xFF283144), accent, 0.125f)
                val crispPrimary = lerp(source.primary, CrystalWhite, 0.18f)
                val crispSecondary = lerp(source.secondary, CrystalWhite, 0.16f)
                val glassPrimaryContainer = lerp(source.primaryContainer, stepHigh, 0.34f)
                val glassSecondaryContainer = lerp(source.secondaryContainer, stepMid, 0.38f)
                val crispOnSurface = lerp(CrystalWhite, accent, 0.04f)
                val crispOnSurfaceVariant = lerp(Color(0xFFBAC4D4), accent, 0.06f)
                val glassOutline = lerp(Color(0xFF6B778D), accent, 0.14f)
                val glassOutlineVariant = lerp(Color(0xFF333D4F), accent, 0.10f)
                source.copy(
                    primary = crispPrimary,
                    onPrimary = Color(0xFF0B1018),
                    primaryContainer = glassPrimaryContainer,
                    onPrimaryContainer = lerp(source.onPrimaryContainer, CrystalWhite, 0.25f),
                    secondary = crispSecondary,
                    onSecondary = Color(0xFF0B1018),
                    secondaryContainer = glassSecondaryContainer,
                    onSecondaryContainer = lerp(source.onSecondaryContainer, CrystalWhite, 0.22f),
                    background = baseSurface,
                    onBackground = crispOnSurface,
                    surface = baseSurface,
                    onSurface = crispOnSurface,
                    surfaceVariant = stepMid,
                    onSurfaceVariant = crispOnSurfaceVariant,
                    surfaceDim = stepLowest,
                    surfaceBright = stepHighest,
                    surfaceContainerLowest = stepLowest,
                    surfaceContainerLow = stepLow,
                    surfaceContainer = stepMid,
                    surfaceContainerHigh = stepHigh,
                    surfaceContainerHighest = stepHighest,
                    outline = glassOutline,
                    outlineVariant = glassOutlineVariant,
                    surfaceTint = crispPrimary,
                    scrim = Color.Black,
                )
            } else {
                val baseSurface = lerp(Color(0xFFF3F6FB), accent, 0.03f)
                val stepLowest = Color.White
                val stepLow = lerp(FrostedMist, Color.White, 0.55f)
                val stepMid = lerp(Color(0xFFE7EDF6), accent, 0.045f)
                val stepHigh = lerp(Color(0xFFDDE5F2), accent, 0.06f)
                val stepHighest = lerp(Color(0xFFD2DCEB), accent, 0.08f)
                val crispInk = Color(0xFF0E1420)
                val softInk = Color(0xFF475468)
                source.copy(
                    background = baseSurface,
                    onBackground = crispInk,
                    surface = baseSurface,
                    onSurface = crispInk,
                    surfaceVariant = stepMid,
                    onSurfaceVariant = softInk,
                    surfaceDim = stepHigh,
                    surfaceBright = stepLowest,
                    surfaceContainerLowest = stepLowest,
                    surfaceContainerLow = stepLow,
                    surfaceContainer = stepMid,
                    surfaceContainerHigh = stepHigh,
                    surfaceContainerHighest = stepHighest,
                    outline = lerp(Color(0xFF7D8B9F), accent, 0.14f),
                    outlineVariant = lerp(Color(0xFFC5D0E0), accent, 0.10f),
                    scrim = Color(0xFF0A0D14),
                )
            }
        // Preserve contrast guarantees for extreme user seeds or high-chroma artwork.
        return if (refined.isLegible(isDark)) refined else source
    }
}

/** Convenience extension to apply the Apple Liquid Glass palette refinement to any [ColorScheme]. */
fun ColorScheme.withLiquidGlassPalette(
    isDark: Boolean,
    pureBlack: Boolean = false,
): ColorScheme = LiquidGlassTokens.refineColorScheme(this, isDark, pureBlack)

/**
 * Adds a 45-degree specular rim highlight and subtle skylight wash inside any existing [Shape]
 * without altering the shape's geometry, layout size, or Material 3 semantics.
 */
fun Modifier.liquidGlassRim(
    shape: Shape,
    darkBackdrop: Boolean,
    variant: LiquidGlassVariant = LiquidGlassVariant.REGULAR,
    accentTint: Color = Color.White,
    borderWidth: Dp = 0.85.dp,
    intensity: Float = 1f,
    drawInnerSheen: Boolean = true,
    drawOuterContrastHairline: Boolean = false,
    dynamicShape: Boolean = false,
): Modifier =
    drawWithCache {
        val cachedOutline = if (dynamicShape) null else shape.createOutline(size, layoutDirection, this)
        val strokePx = borderWidth.toPx()
        val endOffset = Offset(size.width, size.height)
        val innerBorder =
            LiquidGlassTokens.specularBorderBrush(
                darkBackdrop = darkBackdrop,
                variant = variant,
                accentTint = accentTint,
                intensity = intensity,
                end = endOffset,
            )
        val sheen =
            if (drawInnerSheen) {
                LiquidGlassTokens.innerSheenBrush(
                    darkBackdrop = darkBackdrop,
                    variant = variant,
                    accentTint = accentTint,
                    intensity = intensity,
                    end = endOffset,
                )
            } else {
                null
            }
        val outerHairlineColor =
            if (darkBackdrop) {
                Color.Black.copy(alpha = 0.30f * intensity.coerceIn(0f, 1f))
            } else {
                Color.Black.copy(alpha = 0.12f * intensity.coerceIn(0f, 1f))
            }
        onDrawWithContent {
            val outline = cachedOutline ?: shape.createOutline(size, layoutDirection, this)
            drawContent()
            if (sheen != null) {
                drawOutline(
                    outline = outline,
                    brush = sheen,
                    blendMode = if (darkBackdrop) BlendMode.Plus else BlendMode.SrcOver,
                )
            }
            if (drawOuterContrastHairline) {
                drawOutline(
                    outline = outline,
                    color = outerHairlineColor,
                    style = Stroke(width = strokePx * 1.8f),
                )
            }
            if (strokePx > 0f) {
                drawOutline(
                    outline = outline,
                    brush = innerBorder,
                    style = Stroke(width = strokePx),
                    blendMode = if (darkBackdrop) BlendMode.Plus else BlendMode.SrcOver,
                )
            }
        }
    }

/**
 * Renders a full translucent Liquid Glass body fill + skylight sheen + directional specular rim
 * inside any existing [Shape]. Useful for floating capsules, pills, and lightweight scrolling cards.
 */
fun Modifier.liquidGlassSurface(
    shape: Shape,
    containerColor: Color,
    darkBackdrop: Boolean,
    variant: LiquidGlassVariant = LiquidGlassVariant.REGULAR,
    accentTint: Color = Color.White,
    borderWidth: Dp = 0.85.dp,
    intensity: Float = 1f,
    drawOuterContrastHairline: Boolean = true,
): Modifier =
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val strokePx = borderWidth.toPx()
        val endOffset = Offset(size.width, size.height)
        val sheen =
            LiquidGlassTokens.innerSheenBrush(
                darkBackdrop = darkBackdrop,
                variant = variant,
                accentTint = accentTint,
                intensity = intensity,
                end = endOffset,
            )
        val rim =
            LiquidGlassTokens.specularBorderBrush(
                darkBackdrop = darkBackdrop,
                variant = variant,
                accentTint = accentTint,
                intensity = intensity,
                end = endOffset,
            )
        val outerColor =
            if (darkBackdrop) {
                Color.Black.copy(alpha = 0.34f * intensity.coerceIn(0f, 1f))
            } else {
                Color.Black.copy(alpha = 0.14f * intensity.coerceIn(0f, 1f))
            }
        val compositedFill =
            if (containerColor.alpha < 1f) {
                containerColor
            } else {
                containerColor.copy(alpha = 0.86f)
            }
        onDrawWithContent {
            if (drawOuterContrastHairline) {
                drawOutline(
                    outline = outline,
                    color = outerColor,
                    style = Stroke(width = strokePx * 2f),
                )
            }
            drawOutline(outline = outline, color = compositedFill)
            drawOutline(
                outline = outline,
                brush = sheen,
                blendMode = if (darkBackdrop) BlendMode.Plus else BlendMode.SrcOver,
            )
            drawContent()
            if (strokePx > 0f) {
                drawOutline(
                    outline = outline,
                    brush = rim,
                    style = Stroke(width = strokePx),
                    blendMode = if (darkBackdrop) BlendMode.Plus else BlendMode.SrcOver,
                )
            }
        }
    }

/**
 * Lightweight frosted card finish for scrolling lists (settings groups, library cards, chips) so
 * 120 Hz scrolling stays rock-solid without per-card offscreen backdrop capture.
 */
fun Modifier.liquidGlassCard(
    shape: Shape,
    darkBackdrop: Boolean,
    accentTint: Color,
    enabled: Boolean = true,
    borderWidth: Dp = 0.65.dp,
): Modifier =
    composed {
        val config = LocalLiquidGlassConfig.current
        if (!enabled || !config.enabled || !config.scopeCardsSettings) return@composed this
        liquidGlassRim(
            shape = shape,
            darkBackdrop = darkBackdrop,
            variant = LiquidGlassVariant.REGULAR,
            accentTint = accentTint,
            borderWidth = borderWidth,
            intensity = (config.specularIntensity * 0.72f).coerceIn(0.18f, 0.85f),
            drawInnerSheen = true,
            drawOuterContrastHairline = false,
        )
    }

/**
 * Adds Apple Liquid Glass interactive physics to any clickable control without consuming events:
 * - Gel-like elastic spring scale flex on press and release scaled by user's `pressBounce`.
 * - Soft radial internal illumination bloom originating at the touch point.
 *
 * Respects system reduced-motion settings automatically.
 */
fun Modifier.liquidGlassPress(
    shape: Shape,
    enabled: Boolean = true,
    darkBackdrop: Boolean = true,
    glowColor: Color = Color.White,
    pressedScale: Float = 0.962f,
    glowAlpha: Float = 0.24f,
): Modifier =
    composed {
        if (!enabled) return@composed this
        val config = LocalLiquidGlassConfig.current
        val bounceFactor = if (config.enabled) config.pressBounce.coerceIn(0f, 1f) else 0f
        val effectiveScale = 1f - ((1f - pressedScale) * (0.35f + bounceFactor * 0.95f))
        val scope = rememberCoroutineScope()
        val durationScale = scope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        val motionEnabled = durationScale > 0f && !rememberReducedMotion() && bounceFactor > 0.01f
        val scale = remember { Animatable(1f) }
        val illumination = remember { Animatable(0f) }
        var touchOffset by remember { mutableStateOf<Offset?>(null) }

        this
            .pointerInput(enabled, motionEnabled, effectiveScale) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touchOffset = down.position
                    val scaleJob =
                        if (motionEnabled) {
                            scope.launch { scale.animateTo(effectiveScale, LiquidGlassMotion.PressScaleSpec) }
                        } else {
                            null
                        }
                    val glowJob =
                        scope.launch { illumination.animateTo(1f, LiquidGlassMotion.GlowInSpec) }
                    waitForUpOrCancellation(pass = PointerEventPass.Initial)
                    scaleJob?.cancel()
                    glowJob.cancel()
                    if (motionEnabled) {
                        scope.launch { scale.animateTo(1f, LiquidGlassMotion.PressScaleSpec) }
                    }
                    scope.launch { illumination.animateTo(0f, LiquidGlassMotion.GlowOutSpec) }
                }
            }.graphicsLayer {
                if (motionEnabled) {
                    scaleX = scale.value
                    scaleY = scale.value
                }
            }.drawWithCache {
                val clipPath = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
                val baseRadius = maxOf(size.width, size.height) * 0.72f
                onDrawWithContent {
                    drawContent()
                    val alpha = illumination.value * glowAlpha
                    if (alpha > 0.004f) {
                        val center = touchOffset ?: Offset(size.width * 0.5f, size.height * 0.5f)
                        clipPath(clipPath) {
                            drawCircle(
                                brush =
                                    Brush.radialGradient(
                                        colorStops =
                                            arrayOf(
                                                0.0f to glowColor.copy(alpha = alpha),
                                                0.55f to glowColor.copy(alpha = alpha * 0.35f),
                                                1.0f to Color.Transparent,
                                            ),
                                        center = center,
                                        radius = baseRadius.coerceAtLeast(1f),
                                    ),
                                center = center,
                                radius = baseRadius.coerceAtLeast(1f),
                                blendMode = if (darkBackdrop) BlendMode.Plus else BlendMode.SrcOver,
                            )
                        }
                    }
                }
            }
    }

/** Resolves an opaque glass fallback blended cleanly for controls that sit on solid themes. */
fun Color.glassOverlayOn(backdrop: Color): Color = this.compositeOver(backdrop)
