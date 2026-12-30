package com.metrolist.shared.ui.theme

import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import com.metrolist.shared.settings.DensityScale
import com.metrolist.shared.settings.Settings

@Composable
internal fun IosDensityProvider(content: @Composable () -> Unit) {
    val systemDensity = LocalDensity.current
    val userScale = DensityScale.fromValue(Settings.shared.densityScaleFactor).value
    val density = Density(systemDensity.density * userScale, Settings.shared.textScale(systemDensity.fontScale))
    val windowInfo = LocalWindowInfo.current
    // UIKit's dp window size stays in native points when LocalDensity changes.
    val scaledWindowInfo =
        remember(windowInfo, density) {
            object : WindowInfo by windowInfo {
                override val containerDpSize: DpSize
                    get() = with(density) { DpSize(windowInfo.containerSize.width.toDp(), windowInfo.containerSize.height.toDp()) }
            }
        }
    val systemViewConfiguration = LocalViewConfiguration.current
    val touchTargetScale = (1f / userScale).coerceAtLeast(1f)
    val viewConfiguration =
        remember(systemViewConfiguration, touchTargetScale) {
            object : ViewConfiguration by systemViewConfiguration {
                override val minimumTouchTargetSize = systemViewConfiguration.minimumTouchTargetSize * touchTargetScale
            }
        }
    CompositionLocalProvider(
        LocalPlatformDensity provides systemDensity,
        LocalDensity provides density,
        LocalWindowInfo provides scaledWindowInfo,
        LocalViewConfiguration provides viewConfiguration,
        LocalMinimumInteractiveComponentSize provides LocalMinimumInteractiveComponentSize.current * touchTargetScale,
        content = content,
    )
}
