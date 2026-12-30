package com.metrolist.shared.settings

import androidx.compose.runtime.Immutable

/** Accessibility choices made in the operating system, as far as the platform lets the app read them. */
@Immutable
data class SystemAccessibility(
    /** 0 is the standard contrast and 1 the highest. */
    val contrast: Float = 0f,
    /** Multiplies animation durations. 0 turns animations off. */
    val motionScale: Float = 1f,
    /** Set by systems that ask for less movement without turning every animation off. */
    val reducedMotion: Boolean = false,
    val blurDisabled: Boolean = false,
    /** Only for systems whose text size does not already reach Compose through its density. */
    val textScale: Float? = null,
)

internal const val FASTER_MOTION_SCALE = 0.5f
