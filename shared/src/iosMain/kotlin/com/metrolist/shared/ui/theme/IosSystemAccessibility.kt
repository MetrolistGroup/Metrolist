@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.metrolist.shared.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.MotionDurationScaleImpl
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.SystemAccessibility
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIAccessibilityDarkerSystemColorsEnabled
import platform.UIKit.UIAccessibilityDarkerSystemColorsStatusDidChangeNotification
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAccessibilityIsReduceTransparencyEnabled
import platform.UIKit.UIAccessibilityReduceMotionStatusDidChangeNotification
import platform.UIKit.UIAccessibilityReduceTransparencyStatusDidChangeNotification

// Dynamic Type already reaches Compose through its density.
private fun readSystemAccessibility() =
    SystemAccessibility(
        contrast = if (UIAccessibilityDarkerSystemColorsEnabled()) 1f else 0f,
        // Compose for iOS turns every animation off for Reduce Motion.
        motionScale = if (UIAccessibilityIsReduceMotionEnabled()) 0f else 1f,
        blurDisabled = UIAccessibilityIsReduceTransparencyEnabled(),
    )

/** Mirrors the iOS accessibility settings into [Settings] and applies the app's animation speed to Compose. */
@Composable
internal fun IosSystemAccessibilityEffect() {
    remember { Settings.shared.systemAccessibility = readSystemAccessibility() }
    DisposableEffect(Unit) {
        val notifications = NSNotificationCenter.defaultCenter
        val observers =
            listOf(
                UIAccessibilityDarkerSystemColorsStatusDidChangeNotification,
                UIAccessibilityReduceMotionStatusDidChangeNotification,
                UIAccessibilityReduceTransparencyStatusDidChangeNotification,
            ).map { name ->
                notifications.addObserverForName(name, null, NSOperationQueue.mainQueue) {
                    Settings.shared.systemAccessibility = readSystemAccessibility()
                }
            }
        onDispose { observers.forEach { notifications.removeObserver(it) } }
    }
    // Compose for iOS creates the window's duration scale itself and has no public way to replace it.
    val composeScale = rememberCoroutineScope().coroutineContext[MotionDurationScale] as? MotionDurationScaleImpl
    val scale = Settings.shared.motionScale
    // Observe Compose's own resets when Reduce Motion changes, even when the app setting stays Off.
    if (composeScale != null && composeScale.scaleFactor != scale) {
        SideEffect { composeScale.scaleFactor = scale }
    }
}
