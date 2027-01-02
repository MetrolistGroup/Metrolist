package com.metrolist.shared.ui.settings

import com.metrolist.shared.BuildConfig
import com.metrolist.shared.settings.HINGLISH_LANGUAGE_TAG

internal fun bundledLanguageChoices(
    lolcat: String,
    hinglish: String,
    displayName: (String) -> String?,
): List<SettingsChoice> =
    BuildConfig.BUNDLED_LANGUAGE_TAGS
        .split(',')
        .map { tag ->
            // Platform locale data calls Crowdin's LOLCAT "Mongo" and Hinglish "Hindi (Latin)".
            val label =
                when (tag) {
                    "lol" -> lolcat
                    HINGLISH_LANGUAGE_TAG -> hinglish
                    else -> displayName(tag).orEmpty().ifBlank { tag }
                }
            SettingsChoice(tag, label)
        }.sortedBy(SettingsChoice::label)
