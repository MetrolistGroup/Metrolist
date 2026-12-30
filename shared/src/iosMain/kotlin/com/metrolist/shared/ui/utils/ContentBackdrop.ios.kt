package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIAccessibilityIsReduceTransparencyEnabled
import platform.UIKit.UIAccessibilityReduceTransparencyStatusDidChangeNotification

@Composable
actual fun rememberContentBlurAvailability(): ContentBlurAvailability {
    var reduced by remember { mutableStateOf(UIAccessibilityIsReduceTransparencyEnabled()) }
    DisposableEffect(Unit) {
        val notifications = NSNotificationCenter.defaultCenter
        val observer =
            notifications.addObserverForName(
                UIAccessibilityReduceTransparencyStatusDidChangeNotification,
                null,
                NSOperationQueue.mainQueue,
            ) { reduced = UIAccessibilityIsReduceTransparencyEnabled() }
        onDispose { notifications.removeObserver(observer) }
    }
    return if (reduced) ContentBlurAvailability.PAUSED else ContentBlurAvailability.AVAILABLE
}
