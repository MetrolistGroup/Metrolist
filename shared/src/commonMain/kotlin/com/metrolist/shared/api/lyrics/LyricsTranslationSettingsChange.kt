package com.metrolist.shared.api.lyrics

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.LyricsTranslationProgress
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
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

/** Emits when AI translation gets turned on or changes language, never for the settings at start. */
fun lyricsTranslationSettingsChanges(): Flow<LyricsTranslationSettingsChange> =
    snapshotFlow {
        LyricsTranslationSettings(
            active = Settings.shared.lyricsAiTranslationEnabled && Settings.shared.lyricsShowTranslations,
            targetLanguage = lyricsTranslationTargetLanguage(),
        )
    }.distinctUntilChanged()
        .runningFold<_, Pair<LyricsTranslationSettings?, LyricsTranslationSettings?>>(null to null) { (_, previous), current ->
            previous to current
        }.filter { (previous, current) -> previous != null && current?.active == true }
        .map { (previous, current) ->
            LyricsTranslationSettingsChange(languageChanged = previous?.targetLanguage != current?.targetLanguage)
        }
