/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Blood palette accents inspired by BloodyTube (MIT License):
 * Copyright (c) 2026 Gustavo Quadri, harshabuddala
 * See shared/src/commonMain/composeResources/files/licenses/bloodytube/LICENSE
 */

package com.metrolist.shared.ui.components.blood

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/** Cohesive dark horror crimson palette used by the Blood Horror theme and drip effects. */
object BloodPalette {
    val Background = Color(0xFF090607)
    val Surface = Color(0xFF140B0E)
    val SurfaceRaised = Color(0xFF1D1014)
    val SurfaceHigh = Color(0xFF28161C)
    val SurfaceHighest = Color(0xFF331C23)
    val SurfaceLowest = Color(0xFF060304)
    val Outline = Color(0xFF3D222A)
    val OutlineVariant = Color(0xFF2B181E)

    val Primary = Color(0xFFB50925)
    val Accent = Color(0xFFE01832)
    val Bright = Color(0xFFFF3550)
    val DeepBlood = Color(0xFF650012)
    val DriedHem = Color(0xFF7A0A1C)
    val Dark = Color(0xFF4A0410)
    val Clot = Color(0xFF240308)
    val Thick = Color(0xFFB20A22)
    val Shine = Color(0xFFFFB3BD)

    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB8A7AB)
    val TextTertiary = Color(0xFF8E7B80)
}

/** Builds a dark Material 3 [ColorScheme] tailored for the dark horror crimson aesthetic. */
fun bloodHorrorColorScheme(pureBlack: Boolean = false): ColorScheme {
    val baseBackground = if (pureBlack) Color.Black else BloodPalette.Background
    val baseSurface = if (pureBlack) Color.Black else BloodPalette.Surface
    val lowest = if (pureBlack) Color.Black else BloodPalette.SurfaceLowest
    val low = if (pureBlack) Color(0xFF0A0506) else Color(0xFF11090B)
    val container = if (pureBlack) Color(0xFF0E0608) else BloodPalette.SurfaceRaised
    val high = if (pureBlack) Color(0xFF16090D) else BloodPalette.SurfaceHigh
    val highest = if (pureBlack) Color(0xFF1F0C12) else BloodPalette.SurfaceHighest

    return darkColorScheme(
        primary = BloodPalette.Accent,
        onPrimary = BloodPalette.TextPrimary,
        primaryContainer = BloodPalette.DeepBlood,
        onPrimaryContainer = BloodPalette.TextPrimary,
        inversePrimary = BloodPalette.Bright,
        secondary = BloodPalette.Primary,
        onSecondary = BloodPalette.TextPrimary,
        secondaryContainer = Color(0xFF4B0815),
        onSecondaryContainer = Color(0xFFFFD9DF),
        tertiary = BloodPalette.Bright,
        onTertiary = Color(0xFF2A0007),
        tertiaryContainer = Color(0xFF5A0A18),
        onTertiaryContainer = Color(0xFFFFDADF),
        background = baseBackground,
        onBackground = BloodPalette.TextPrimary,
        surface = baseSurface,
        onSurface = BloodPalette.TextPrimary,
        surfaceVariant = BloodPalette.SurfaceHigh,
        onSurfaceVariant = BloodPalette.TextSecondary,
        surfaceTint = BloodPalette.Primary,
        inverseSurface = BloodPalette.TextPrimary,
        inverseOnSurface = BloodPalette.Background,
        error = Color(0xFFFF5263),
        onError = Color(0xFF2B0007),
        errorContainer = Color(0xFF5E0B1A),
        onErrorContainer = Color(0xFFFFDAD9),
        outline = BloodPalette.Outline,
        outlineVariant = BloodPalette.OutlineVariant,
        scrim = Color.Black,
        surfaceBright = BloodPalette.SurfaceHighest,
        surfaceDim = lowest,
        surfaceContainerLowest = lowest,
        surfaceContainerLow = low,
        surfaceContainer = container,
        surfaceContainerHigh = high,
        surfaceContainerHighest = highest,
    )
}
