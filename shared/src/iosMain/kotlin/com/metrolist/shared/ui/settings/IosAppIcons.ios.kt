package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The original icon is the primary asset, which UIKit selects with a null name. */
private val AppIcon.assetName: String? get() = name.takeUnless { this == AppIcon.ORIGINAL }

private object IosAppIconSelection {
    private val seasonalRetryCooldown = 60.seconds
    private const val MAX_SEASONAL_RETRIES = 3

    private var changing = false
    private var seasonalChanging = false
    private var pendingSelection: Pair<String, () -> Unit>? = null
    private var failedSeasonalTarget: AppIcon? = null
    private var failedSeasonalAttempts = 0
    private var failedSeasonalAt: TimeMark? = null

    var reportedIconName by mutableStateOf<String?>(null)
        private set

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
        reportedIconName = actualIcon.name
        // Leave an automatically applied Christmas icon out of Settings so it retires once the window ends.
        if (actualIcon == AppIcon.CHRISTMAS && !Settings.shared.hasExplicitAppIcon) {
            if (allowSeasonalChange && !isSeasonalIconDefault()) {
                applySeasonal(AppIcon.ORIGINAL)
            }
            return
        }
        Settings.shared.appIcon = actualIcon.name
    }

    private fun canAttemptSeasonal(icon: AppIcon): Boolean {
        if (failedSeasonalTarget != icon) return true
        if (failedSeasonalAttempts >= MAX_SEASONAL_RETRIES) return false
        val failedAt = failedSeasonalAt ?: return true
        return failedAt.elapsedNow() >= seasonalRetryCooldown
    }

    private fun recordSeasonalFailure(icon: AppIcon) {
        failedSeasonalAttempts = if (failedSeasonalTarget == icon) failedSeasonalAttempts + 1 else 1
        failedSeasonalTarget = icon
        failedSeasonalAt = TimeSource.Monotonic.markNow()
    }

    private fun clearSeasonalFailure() {
        failedSeasonalTarget = null
        failedSeasonalAttempts = 0
        failedSeasonalAt = null
    }

    private fun applySeasonal(icon: AppIcon) {
        if (changing || !canAttemptSeasonal(icon)) return
        changing = true
        seasonalChanging = true
        UIApplication.sharedApplication.setAlternateIconName(icon.assetName) { error ->
            // UIKit may invoke completion away from the main thread.
            NSOperationQueue.mainQueue.addOperationWithBlock {
                changing = false
                seasonalChanging = false
                if (error == null) {
                    clearSeasonalFailure()
                    reportedIconName = icon.name
                } else {
                    recordSeasonalFailure(icon)
                    if (icon == AppIcon.CHRISTMAS && UIApplication.sharedApplication.alternateIconName == null) {
                        reportedIconName = AppIcon.ORIGINAL.name
                    }
                    sync(allowSeasonalChange = false)
                }
                val pending = pendingSelection
                pendingSelection = null
                if (pending != null) {
                    select(pending.first, pending.second)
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
        if (!application.supportsAlternateIcons) return
        if (changing) {
            if (seasonalChanging) pendingSelection = name to onError
            return
        }
        changing = true
        application.setAlternateIconName(icon.assetName) { error ->
            // UIKit may invoke completion away from the main thread.
            NSOperationQueue.mainQueue.addOperationWithBlock {
                changing = false
                if (error == null) {
                    clearSeasonalFailure()
                    reportedIconName = icon.name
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
    val selectedName =
        if (Settings.shared.hasExplicitAppIcon) {
            savedIcon
        } else {
            IosAppIconSelection.reportedIconName ?: defaultAppIconKey()
        }
    val selectedIconLabel =
        AppIcon.entries
            .firstOrNull { it.name == selectedName }
            ?.takeIf { !supported || it in available }
            ?.let { stringResource(it.label) }
    return IosAppIconActions(choices, selectedIconLabel) { IosAppIconSelection.select(it) { latestError.value() } }
}
