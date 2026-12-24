package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.defaultAppIconKey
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
    private var failedSeasonalTarget: AppIcon? = null

    fun sync(allowSeasonalChange: Boolean) {
        val application = UIApplication.sharedApplication
        if (!application.supportsAlternateIcons) return
        val actualName = application.alternateIconName
        if (actualName == null) {
            // iOS can report no alternate icon while one is showing, so null does not replace the saved selection.
            if (allowSeasonalChange && !Settings.shared.hasExplicitAppIcon && isSeasonalIconDefault()) {
                applySeasonal(AppIcon.CHRISTMAS)
            }
            return
        }
        val actualIcon = AppIcon.entries.firstOrNull { it.assetName == actualName } ?: return
        // Leave an automatically applied Christmas icon out of Settings so it retires once the window ends.
        if (actualIcon == AppIcon.CHRISTMAS && !Settings.shared.hasExplicitAppIcon) {
            if (allowSeasonalChange && !isSeasonalIconDefault()) {
                applySeasonal(AppIcon.ORIGINAL)
            }
            return
        }
        Settings.shared.appIcon = actualIcon.name
    }

    private fun applySeasonal(icon: AppIcon) {
        if (changing || failedSeasonalTarget == icon) return
        changing = true
        UIApplication.sharedApplication.setAlternateIconName(icon.assetName) { error ->
            // UIKit may invoke completion away from the main thread.
            NSOperationQueue.mainQueue.addOperationWithBlock {
                changing = false
                if (error == null) {
                    failedSeasonalTarget = null
                } else {
                    failedSeasonalTarget = icon
                    sync(allowSeasonalChange = false)
                }
            }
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
                    failedSeasonalTarget = null
                    Settings.shared.appIcon = icon.name
                } else {
                    sync(allowSeasonalChange = false)
                    onError()
                }
            }
        }
    }
}

@Composable
internal fun IosAppIconSyncEffect() {
    DisposableEffect(Unit) {
        IosAppIconSelection.sync(allowSeasonalChange = true)
        val observer =
            NSNotificationCenter.defaultCenter.addObserverForName(
                UIApplicationDidBecomeActiveNotification,
                null,
                NSOperationQueue.mainQueue,
            ) { IosAppIconSelection.sync(allowSeasonalChange = true) }
        onDispose { NSNotificationCenter.defaultCenter.removeObserver(observer) }
    }
}

@Composable
actual fun rememberIosAppIconActions(onError: () -> Unit): IosAppIconActions {
    val latestError = rememberUpdatedState(onError)
    val supported = remember { UIApplication.sharedApplication.supportsAlternateIcons }
    LaunchedEffect(Unit) {
        IosAppIconSelection.sync(allowSeasonalChange = false)
    }
    val available =
        if (supported) AppIcon.available(regionRestricted = isArabRegion(systemCountryCode())) else emptyList()
    val choices = available.map { SettingsChoice(it.name, stringResource(it.label)) }
    val savedIcon = Settings.shared.appIcon
    val selectedName = if (Settings.shared.hasExplicitAppIcon) savedIcon else defaultAppIconKey()
    val selectedIconLabel =
        AppIcon.entries
            .firstOrNull { it.name == selectedName }
            ?.takeIf { !supported || it in available }
            ?.let { stringResource(it.label) }
    return IosAppIconActions(choices, selectedIconLabel) { IosAppIconSelection.select(it) { latestError.value() } }
}
