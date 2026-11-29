package com.metrolist.shared.api.lyrics

import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.getSystemLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meow.nyx.glyphmind.LanguageDetector

internal fun lyricsTranslationTargetLanguage(configuredLanguage: String = Settings.shared.lyricsAiTargetLanguage): String =
    if (configuredLanguage == "device" || configuredLanguage.isBlank()) {
        runCatching { getSystemLanguage() }.getOrNull().orEmpty()
    } else {
        configuredLanguage
    }

internal fun lyricsTranslationLanguageMatches(
    language: String,
    target: String,
): Boolean =
    language.isNotBlank() && target.isNotBlank() &&
        language.replace('_', '-').substringBefore('-').equals(target.replace('_', '-').substringBefore('-'), ignoreCase = true)

internal suspend fun lyricsLanguageIsExcluded(
    lines: List<String>,
    excludedLanguages: Set<String>,
): Boolean {
    if (excludedLanguages.isEmpty()) return false
    return withContext(Dispatchers.Default) {
        val language = LanguageDetector.detect(lines.joinToString("\n")).language
        excludedLanguages.any { lyricsTranslationLanguageMatches(language, it) }
    }
}
