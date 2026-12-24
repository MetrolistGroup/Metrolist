package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.isSeasonalIconDefault
import com.metrolist.shared.utils.isArabRegion
import com.metrolist.shared.utils.systemCountryCode
import org.jetbrains.compose.resources.stringResource
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.alternateIconName
import platform.UIKit.setAlternateIconName
import platform.UIKit.supportsAlternateIcons

/** The original icon is the primary asset, which UIKit selects with a null name. */
private val AppIcon.assetName: String? get() = name.takeUnless { this == AppIcon.ORIGINAL }

private object IosAppIconSelection {
    private var changing = false

    fun sync() {
        // iOS can report no alternate icon while one is showing, so null does not replace the saved selection.
        val actualName = UIApplication.sharedApplication.alternateIconName
        if (actualName == null) {
            if (isSeasonalIconDefault() && Settings.shared.appIcon == AppIcon.CHRISTMAS.name) {
                select(AppIcon.CHRISTMAS.name) {}
            }
            return
        }
        AppIcon.entries.firstOrNull { it.assetName == actualName }?.let {
            Settings.shared.appIcon = it.name
        }
    }

    fun select(
        name: String,
        onError: () -> Unit,
    ) {
        val icon = AppIcon.entries.firstOrNull { it.name == name } ?: return
        val application = UIApplication.sharedApplication
        if (changing || !application.supportsAlternateIcons) return
        changing = true
        application.setAlternateIconName(icon.assetName) { error ->
            // UIKit may invoke completion away from the main thread.
            NSOperationQueue.mainQueue.addOperationWithBlock {
                changing = false
                if (error == null) {
                    Settings.shared.appIcon = icon.name
                } else {
                    sync()
                    onError()
                }
            }
        }
    }
}

@Composable
actual fun rememberIosAppIconActions(onError: () -> Unit): IosAppIconActions {
    val latestError = rememberUpdatedState(onError)
    val supported = remember { UIApplication.sharedApplication.supportsAlternateIcons }
    DisposableEffect(Unit) {
        IosAppIconSelection.sync()
        val observer =
            NSNotificationCenter.defaultCenter.addObserverForName(
                UIApplicationDidBecomeActiveNotification,
                null,
                NSOperationQueue.mainQueue,
            ) { IosAppIconSelection.sync() }
        onDispose { NSNotificationCenter.defaultCenter.removeObserver(observer) }
    }
    val available =
        if (supported) AppIcon.available(regionRestricted = isArabRegion(systemCountryCode())) else emptyList()
    val choices = available.map { SettingsChoice(it.name, stringResource(it.label)) }
    val selectedIconLabel =
        AppIcon.entries
            .firstOrNull { it.name == Settings.shared.appIcon }
            ?.takeIf { !supported || it in available }
            ?.let { stringResource(it.label) }
    return IosAppIconActions(choices, selectedIconLabel) { IosAppIconSelection.select(it) { latestError.value() } }
}
