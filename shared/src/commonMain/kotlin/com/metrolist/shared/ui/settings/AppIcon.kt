package com.metrolist.shared.ui.settings

import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_icon_amp_aurora_glass
import com.metrolist.shared.generated.resources.app_icon_amp_crystal_light
import com.metrolist.shared.generated.resources.app_icon_amp_minimal_mono
import com.metrolist.shared.generated.resources.app_icon_amp_obsidian_prism
import com.metrolist.shared.generated.resources.app_icon_aurum_dark
import com.metrolist.shared.generated.resources.app_icon_aurum_light
import com.metrolist.shared.generated.resources.app_icon_christmas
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
import com.metrolist.shared.generated.resources.app_icon_palestine_flag
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_classic
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_gray
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_soft
import com.metrolist.shared.generated.resources.app_icon_palestine_plain
import com.metrolist.shared.generated.resources.app_icon_palestine_white
import com.metrolist.shared.generated.resources.app_icon_pink_sass
import com.metrolist.shared.generated.resources.app_icon_plus
import com.metrolist.shared.generated.resources.app_icon_rainbow_aurora
import com.metrolist.shared.generated.resources.app_icon_rainbow_spectrum
import com.metrolist.shared.generated.resources.app_icon_static
import com.metrolist.shared.generated.resources.app_icon_train_black
import com.metrolist.shared.generated.resources.app_icon_train_white
import com.metrolist.shared.generated.resources.app_icon_zenith_dark
import com.metrolist.shared.generated.resources.app_icon_zenith_light
import com.metrolist.shared.settings.defaultAppIconKey
import org.jetbrains.compose.resources.StringResource

/** Launcher icons on Android and iOS. Names are saved as the preference value and match the iOS asset names. */
enum class AppIcon(
    val label: StringResource,
    val isPalestineVariant: Boolean = false,
) {
    AMP_OBSIDIAN_PRISM(Res.string.app_icon_amp_obsidian_prism),
    AMP_CRYSTAL_LIGHT(Res.string.app_icon_amp_crystal_light),
    AMP_AURORA_GLASS(Res.string.app_icon_amp_aurora_glass),
    AMP_MINIMAL_MONO(Res.string.app_icon_amp_minimal_mono),
    ORIGINAL(Res.string.app_icon_original),
    PALESTINE(Res.string.app_icon_palestine),
    PALESTINE_KEFFIYEH_SOFT(Res.string.app_icon_palestine_keffiyeh_soft, isPalestineVariant = true),
    PALESTINE_KEFFIYEH_GRAY(Res.string.app_icon_palestine_keffiyeh_gray, isPalestineVariant = true),
    PALESTINE_KEFFIYEH_CLASSIC(Res.string.app_icon_palestine_keffiyeh_classic, isPalestineVariant = true),
    PALESTINE_PLAIN(Res.string.app_icon_palestine_plain, isPalestineVariant = true),
    PALESTINE_WHITE(Res.string.app_icon_palestine_white, isPalestineVariant = true),
    PALESTINE_FLAG(Res.string.app_icon_palestine_flag, isPalestineVariant = true),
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
    CHRISTMAS(Res.string.app_icon_christmas),
    ;

    companion object {
        /**
         * The alias AndroidManifest.xml ships enabled. IconUtils needs it to tell an alias nobody
         * touched apart from one the user disabled, so keep it in step with the manifest flags.
         */
        val MANIFEST_DEFAULT = AMP_OBSIDIAN_PRISM

        /** The icon Settings and the picker start on. */
        val DEFAULT: AppIcon
            get() = entries.firstOrNull { it.name == defaultAppIconKey() } ?: AMP_OBSIDIAN_PRISM

        fun fromPreference(value: String): AppIcon = entries.firstOrNull { it.name == value } ?: DEFAULT

        fun available(regionRestricted: Boolean): List<AppIcon> =
            if (regionRestricted) entries - setOf(PRIDE_SPECIAL, PRIDE_SPECTRUM) else entries
    }
}
