package com.metrolist.shared.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.hct.Hct
import com.metrolist.shared.settings.Settings
import kotlin.math.max
import kotlin.math.min

// Allow rounding and contrast-level variation around WCAG text and control thresholds.
private const val MIN_TEXT_CONTRAST = 4.0
private const val MIN_CONTROL_CONTRAST = 2.5

fun ColorScheme.isLegible(isDark: Boolean): Boolean {
    val roles =
        listOf(
            primary,
            onPrimary,
            primaryContainer,
            onPrimaryContainer,
            secondaryContainer,
            onSecondaryContainer,
            background,
            onBackground,
            surface,
            onSurface,
            onSurfaceVariant,
            surfaceContainerHighest,
        )
    if (roles.any { !it.isOpaqueAndFinite() }) return false
    return (surface.luminance() < onSurface.luminance()) == isDark &&
        contrastRatio(onSurface, surface) >= MIN_TEXT_CONTRAST &&
        contrastRatio(onBackground, background) >= MIN_TEXT_CONTRAST &&
        contrastRatio(onSurface, surfaceContainerHighest) >= MIN_TEXT_CONTRAST &&
        contrastRatio(onPrimary, primary) >= MIN_TEXT_CONTRAST &&
        contrastRatio(onPrimaryContainer, primaryContainer) >= MIN_TEXT_CONTRAST &&
        contrastRatio(onSecondaryContainer, secondaryContainer) >= MIN_TEXT_CONTRAST &&
        contrastRatio(onSurfaceVariant, surface) >= MIN_CONTROL_CONTRAST &&
        contrastRatio(primary, surface) >= MIN_CONTROL_CONTRAST
}

inline fun ColorScheme.orIfIllegible(
    isDark: Boolean,
    fallback: () -> ColorScheme,
): ColorScheme = if (isLegible(isDark)) this else fallback()

internal fun contrastRatio(
    first: Color,
    second: Color,
): Double {
    val a = first.luminance().toDouble()
    val b = second.luminance().toDouble()
    return (max(a, b) + 0.05) / (min(a, b) + 0.05)
}

internal fun Color.isOpaqueAndFinite(): Boolean = alpha >= 1f && red.isFinite() && green.isFinite() && blue.isFinite()

/** This color at [alpha] for secondary text, or at full strength in high contrast. */
fun Color.dimmed(alpha: Float): Color = if (Settings.shared.usesHighContrast) this else copy(alpha = alpha)

private const val RAISED_CONTRAST = 0.5
private const val DARK_CONTAINER_TONE = 25.0
private const val LIGHT_CONTAINER_TONE = 90.0

/**
 * Material turns containers light in a dark theme, and dark in a light one, as contrast rises. Many rows and chips draw
 * surface text on a container, so keep containers close to the surface, where that text and their own both stay above 7:1.
 */
fun ColorScheme.withReadableContainers(
    isDark: Boolean,
    contrastLevel: Double,
): ColorScheme {
    if (contrastLevel < RAISED_CONTRAST) return this

    fun container(color: Color): Color {
        val hct = Hct.fromInt(color.toArgb())
        return Color(Hct.from(hct.hue, hct.chroma, if (isDark) DARK_CONTAINER_TONE else LIGHT_CONTAINER_TONE).toInt())
    }
    return copy(
        primaryContainer = container(primaryContainer),
        onPrimaryContainer = onSurface,
        secondaryContainer = container(secondaryContainer),
        onSecondaryContainer = onSurface,
        tertiaryContainer = container(tertiaryContainer),
        onTertiaryContainer = onSurface,
        errorContainer = container(errorContainer),
        onErrorContainer = onSurface,
    )
}
