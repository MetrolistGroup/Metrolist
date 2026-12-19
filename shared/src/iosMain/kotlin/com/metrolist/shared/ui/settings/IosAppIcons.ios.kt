package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_icon_aurum_dark
import com.metrolist.shared.generated.resources.app_icon_aurum_light
import com.metrolist.shared.generated.resources.app_icon_deep_teal
import com.metrolist.shared.generated.resources.app_icon_electric_lime
import com.metrolist.shared.generated.resources.app_icon_ember
import com.metrolist.shared.generated.resources.app_icon_gradient_dark
import com.metrolist.shared.generated.resources.app_icon_gradient_light
import com.metrolist.shared.generated.resources.app_icon_grape
import com.metrolist.shared.generated.resources.app_icon_haze_dark
import com.metrolist.shared.generated.resources.app_icon_haze_light
import com.metrolist.shared.generated.resources.app_icon_lavender
import com.metrolist.shared.generated.resources.app_icon_leap_dark
import com.metrolist.shared.generated.resources.app_icon_leap_light
import com.metrolist.shared.generated.resources.app_icon_metromallow
import com.metrolist.shared.generated.resources.app_icon_midnight_blue
import com.metrolist.shared.generated.resources.app_icon_neural_aero
import com.metrolist.shared.generated.resources.app_icon_neural_synth
import com.metrolist.shared.generated.resources.app_icon_original
import com.metrolist.shared.generated.resources.app_icon_palestine
import com.metrolist.shared.generated.resources.app_icon_pink_sass
import com.metrolist.shared.generated.resources.app_icon_plus
import com.metrolist.shared.generated.resources.app_icon_rainbow_aurora
import com.metrolist.shared.generated.resources.app_icon_rainbow_spectrum
import com.metrolist.shared.generated.resources.app_icon_static
import com.metrolist.shared.generated.resources.app_icon_train_black
import com.metrolist.shared.generated.resources.app_icon_train_white
import com.metrolist.shared.generated.resources.app_icon_zenith_dark
import com.metrolist.shared.generated.resources.app_icon_zenith_light
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_soft
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_gray
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_classic
import com.metrolist.shared.generated.resources.app_icon_palestine_plain
import com.metrolist.shared.generated.resources.app_icon_palestine_white
import com.metrolist.shared.generated.resources.app_icon_palestine_flag
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.isArabRegion
import com.metrolist.shared.utils.systemCountryCode
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.alternateIconName
import platform.UIKit.setAlternateIconName
import platform.UIKit.supportsAlternateIcons

private enum class IosAppIcon(
    val label: StringResource,
) {
    ORIGINAL(Res.string.app_icon_original),
    PALESTINE(Res.string.app_icon_palestine),
    PALESTINE_KEFFIYEH_SOFT(Res.string.app_icon_palestine_keffiyeh_soft),
    PALESTINE_KEFFIYEH_GRAY(Res.string.app_icon_palestine_keffiyeh_gray),
    PALESTINE_KEFFIYEH_CLASSIC(Res.string.app_icon_palestine_keffiyeh_classic),
    PALESTINE_PLAIN(Res.string.app_icon_palestine_plain),
    PALESTINE_WHITE(Res.string.app_icon_palestine_white),
    PALESTINE_FLAG(Res.string.app_icon_palestine_flag),
    PLUS(Res.string.app_icon_plus),
    ZENITH_WHITE(Res.string.app_icon_zenith_dark),
    ZENITH_BLACK(Res.string.app_icon_zenith_light),
    PINK_SASS(Res.string.app_icon_pink_sass),
    MIDNIGHT_BLUE(Res.string.app_icon_midnight_blue),
    ELECTRIC_LIME(Res.string.app_icon_electric_lime),
    EMBER(Res.string.app_icon_ember),
    DEEP_TEAL(Res.string.app_icon_deep_teal),
    LAVENDER(Res.string.app_icon_lavender),
    GRAPE(Res.string.app_icon_grape),
    AURUM_DARK(Res.string.app_icon_aurum_dark),
    AURUM_LIGHT(Res.string.app_icon_aurum_light),
    HAZE_DARK(Res.string.app_icon_haze_dark),
    ARCTIC_HAZE(Res.string.app_icon_haze_light),
    LEAP_DARK(Res.string.app_icon_leap_dark),
    LAVENDER_LEAP(Res.string.app_icon_leap_light),
    METROMALLOW(Res.string.app_icon_metromallow),
    NEURAL_AERO(Res.string.app_icon_neural_aero),
    NEURAL_SYNTH(Res.string.app_icon_neural_synth),
    PRIDE_SPECIAL(Res.string.app_icon_rainbow_aurora),
    PRIDE_SPECTRUM(Res.string.app_icon_rainbow_spectrum),
    STATIC(Res.string.app_icon_static),
    GRADIENT(Res.string.app_icon_gradient_dark),
    GRADIENT_LIGHT(Res.string.app_icon_gradient_light),
    TRAIN_BLACK(Res.string.app_icon_train_black),
    TRAIN_WHITE(Res.string.app_icon_train_white),
    ;

    val assetName: String? get() = name.takeUnless { this == ORIGINAL }
}

private val palestineVariants =
    setOf(
        IosAppIcon.PALESTINE_KEFFIYEH_SOFT,
        IosAppIcon.PALESTINE_KEFFIYEH_GRAY,
        IosAppIcon.PALESTINE_KEFFIYEH_CLASSIC,
        IosAppIcon.PALESTINE_PLAIN,
        IosAppIcon.PALESTINE_WHITE,
        IosAppIcon.PALESTINE_FLAG,
    )

private object IosAppIconSelection {
    private var changing = false

    fun sync() {
        val actualName = UIApplication.sharedApplication.alternateIconName
        IosAppIcon.entries.firstOrNull { it.assetName == actualName }?.let {
            Settings.shared.appIcon = it.name
        }
    }

    fun select(
        name: String,
        onError: () -> Unit,
    ) {
        val icon = IosAppIcon.entries.firstOrNull { it.name == name } ?: return
        val application = UIApplication.sharedApplication
        if (changing || !application.supportsAlternateIcons) return
        if (application.alternateIconName == icon.assetName) {
            sync()
            return
        }
        changing = true
        application.setAlternateIconName(icon.assetName) { error ->
            // UIKit may invoke completion away from the main thread.
            NSOperationQueue.mainQueue.addOperationWithBlock {
                changing = false
                sync()
                if (error != null) onError()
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
    val restricted = supported && isArabRegion(systemCountryCode())
    val choices =
        if (supported) {
            // The Palestine styles are revealed once Palestine (or one of its styles) is the selected icon.
            val current = Settings.shared.appIcon
            val showPalestineStyles = current == IosAppIcon.PALESTINE.name || palestineVariants.any { it.name == current }
            val visible =
                IosAppIcon.entries.filterNot {
                    (restricted && (it == IosAppIcon.PRIDE_SPECIAL || it == IosAppIcon.PRIDE_SPECTRUM)) ||
                        (it in palestineVariants && !showPalestineStyles)
                }
            visible.map { SettingsChoice(it.name, stringResource(it.label)) }
        } else {
            emptyList()
        }
    val selectedIconLabel =
        IosAppIcon.entries
            .firstOrNull { it.name == Settings.shared.appIcon }
            ?.takeUnless {
                restricted && (it == IosAppIcon.PRIDE_SPECIAL || it == IosAppIcon.PRIDE_SPECTRUM)
            }?.let { stringResource(it.label) }
    return IosAppIconActions(choices, selectedIconLabel) { IosAppIconSelection.select(it) { latestError.value() } }
}
