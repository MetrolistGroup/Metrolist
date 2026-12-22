package com.metrolist.shared.api.lyrics

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.LyricsTranslationProgress
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.runningFold

data class LyricsTranslationSettingsChange(
    val languageChanged: Boolean,
) {
    fun needsTranslation(
        lyrics: List<LyricsEntry>,
        progress: LyricsTranslationProgress,
    ): Boolean = lyrics.isNotEmpty() && (languageChanged || (!progress.isTranslating && lyrics.none(LyricsEntry::hasTranslation)))
}

private data class LyricsTranslationSettings(
    val active: Boolean,
    val targetLanguage: String,
)

/** [appliedLanguage] is the language the open song was last translated to, so a change made while inactive is not lost. */
private data class LyricsTranslationSettingsState(
    val appliedLanguage: String,
    val change: LyricsTranslationSettingsChange? = null,
)

/** Emits when AI translation gets turned on or changes language, never for the settings at start. */
fun lyricsTranslationSettingsChanges(): Flow<LyricsTranslationSettingsChange> =
    snapshotFlow {
        LyricsTranslationSettings(
            active = Settings.shared.lyricsAiTranslationEnabled && Settings.shared.lyricsShowTranslations,
            targetLanguage = lyricsTranslationTargetLanguage(),
        )
    }.distinctUntilChanged()
        .runningFold<_, LyricsTranslationSettingsState?>(null) { state, settings ->
            when {
                state == null -> {
                    LyricsTranslationSettingsState(settings.targetLanguage)
                }

                !settings.active -> {
                    LyricsTranslationSettingsState(state.appliedLanguage)
                }

                else -> {
                    LyricsTranslationSettingsState(
                        appliedLanguage = settings.targetLanguage,
                        change = LyricsTranslationSettingsChange(languageChanged = state.appliedLanguage != settings.targetLanguage),
                    )
                }
            }
        }.mapNotNull { it?.change }
