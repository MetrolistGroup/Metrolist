/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.display

import android.app.Activity
import android.os.Build
import com.metrolist.shared.settings.AndroidRefreshRateMode
import kotlin.math.abs

internal fun Activity.applyRefreshRatePreference(mode: AndroidRefreshRateMode) {
    val display = window.decorView.display ?: return
    val supportedRates = display.supportedModes.map { it.refreshRate }
    val requestedRate =
        when (mode) {
            AndroidRefreshRateMode.SYSTEM -> 0f
            AndroidRefreshRateMode.MAXIMUM -> supportedRates.maxOrNull() ?: 0f
            AndroidRefreshRateMode.HZ_90 -> resolveRate(90f, supportedRates)
            AndroidRefreshRateMode.HZ_120 -> resolveRate(120f, supportedRates)
            AndroidRefreshRateMode.HZ_144 -> resolveRate(144f, supportedRates)
            AndroidRefreshRateMode.HZ_165 -> resolveRate(165f, supportedRates)
            AndroidRefreshRateMode.HZ_185 -> resolveRate(185f, supportedRates)
        }

    val windowAttributes = window.attributes
    windowAttributes.preferredRefreshRate = requestedRate
    window.attributes = windowAttributes
}

private fun resolveRate(
    requestedRate: Float,
    supportedRates: List<Float>,
): Float =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        requestedRate
    } else {
        supportedRates.minByOrNull { abs(it - requestedRate) } ?: 0f
    }
