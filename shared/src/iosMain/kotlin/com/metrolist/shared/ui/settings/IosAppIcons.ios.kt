package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.metrolist.shared.settings.Settings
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

    /** The latest change requested while another one was running. */
    private var pending: (() -> Unit)? = null

    fun sync() {
        if (changing) return
        // iOS can report no alternate icon while one is showing, so null does not replace the saved selection.
        val actualName = UIApplication.sharedApplication.alternateIconName ?: return
        val actualIcon = AppIcon.entries.firstOrNull { it.assetName == actualName } ?: return
        if (actualIcon == AppIcon.CHRISTMAS && !Settings.shared.hasSavedAppIcon) {
            // The 2026-12-25 nightly applied Christmas by itself, without saving it as a choice.
            apply(AppIcon.ORIGINAL) {}
        } else {
            Settings.shared.appIcon = actualIcon.name
        }
    }

    fun select(
        name: String,
        onError: () -> Unit,
    ) {
        val icon = AppIcon.entries.firstOrNull { it.name == name } ?: return
        apply(icon) { succeeded ->
            if (succeeded) {
                Settings.shared.appIcon = icon.name
            } else {
                sync()
                onError()
            }
        }
    }

    private fun apply(
        icon: AppIcon,
        onComplete: (succeeded: Boolean) -> Unit,
    ) {
        val application = UIApplication.sharedApplication
        if (!application.supportsAlternateIcons) return
        if (changing) {
            pending = { apply(icon, onComplete) }
            return
        }
        changing = true
        application.setAlternateIconName(icon.assetName) { error ->
            // UIKit may invoke completion away from the main thread.
            NSOperationQueue.mainQueue.addOperationWithBlock {
                changing = false
                onComplete(error == null)
                val next = pending
                pending = null
                next?.invoke()
            }
        }
    }
}

/** Follows the icon iOS reports for as long as the app is open, whichever screen is showing. */
@Composable
internal fun IosAppIconSyncEffect() {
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
}

@Composable
actual fun rememberIosAppIconActions(onError: () -> Unit): IosAppIconActions {
    val latestError = rememberUpdatedState(onError)
    val supported = remember { UIApplication.sharedApplication.supportsAlternateIcons }
    val selected = AppIcon.fromPreference(Settings.shared.appIcon)
    val available =
        if (supported) AppIcon.available(isArabRegion(systemCountryCode()), selected) else emptyList()
    val choices = available.map { SettingsChoice(it.name, stringResource(it.label)) }
    val selectedIconLabel = selected.takeIf { !supported || it in available }?.let { stringResource(it.label) }
    return IosAppIconActions(choices, selectedIconLabel) { IosAppIconSelection.select(it) { latestError.value() } }
}
