package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_language_hinglish
import com.metrolist.shared.generated.resources.app_language_lolcat
import com.metrolist.shared.generated.resources.app_language_system
import com.metrolist.shared.state.GlobalYouTube
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

@Composable
fun rememberAppLanguageChoices(): List<SettingsChoice> {
    val system = stringResource(Res.string.app_language_system)
    val lolcat = stringResource(Res.string.app_language_lolcat)
    val hinglish = stringResource(Res.string.app_language_hinglish)
    return remember(system, lolcat, hinglish) {
        listOf(SettingsChoice(GlobalYouTube.SYSTEM, system)) +
            bundledLanguageChoices(lolcat, hinglish) { tag ->
                val locale = Locale.forLanguageTag(tag)
                locale.getDisplayName(locale)
            }
    }
}
