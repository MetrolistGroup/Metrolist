/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components.lyrics

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.lyrics_translation_again_description
import com.metrolist.shared.generated.resources.lyrics_translation_ai_available
import com.metrolist.shared.generated.resources.lyrics_translation_ai_running
import com.metrolist.shared.generated.resources.lyrics_translation_ai_set_up
import com.metrolist.shared.generated.resources.lyrics_translation_ai_shown
import com.metrolist.shared.generated.resources.lyrics_translation_hidden
import com.metrolist.shared.generated.resources.lyrics_translation_none
import com.metrolist.shared.generated.resources.lyrics_translation_source_shown
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.LyricsTranslationOutcome
import com.metrolist.shared.model.LyricsTranslationProgress
import com.metrolist.shared.ui.components.LoadingIndicator
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.StringResource

/** The single translation switch of the lyrics menus. It covers translations from the lyrics source and from AI. */
class LyricsTranslationControl(
    lyrics: List<LyricsEntry>,
    progress: LyricsTranslationProgress,
    private val settings: Settings = Settings.shared,
    private val onTranslate: (enabled: Boolean, retranslate: Boolean) -> Unit,
) {
    private val hasTranslation = lyrics.any(LyricsEntry::hasTranslation)
    private val aiReady = settings.lyricsAiTranslationEnabled && settings.hasLyricsAiCredentials
    private val shown = settings.lyricsShowTranslations
    private val failure =
        (progress.outcome as? LyricsTranslationOutcome.Failed)?.failure?.messageResource().takeUnless { progress.isTranslating }

    val isTranslating = progress.isTranslating
    val checked = shown && (hasTranslation || isTranslating)

    /** Nothing can be switched on yet, so the row opens the setup instead. */
    val needsSetup = !aiReady && !hasTranslation && !isTranslating

    // Settings from the old app can still ask AI for romanization, which leaves no translated lines.
    private val hasAiRomanization =
        settings.lyricsAiTranslationMode == "Romanized" && lyrics.any { !it.romanizedText.isNullOrBlank() }
    val offersRetranslation = aiReady && ((shown && hasTranslation) || hasAiRomanization)
    val failed = failure != null && !hasTranslation

    /** A failed second attempt leaves the first translation in place, so its message belongs to the retranslate row. */
    val retranslationFailed = failure != null && hasTranslation
    val retranslationStatus: StringResource =
        failure.takeIf { hasTranslation } ?: Res.string.lyrics_translation_again_description

    val status: StringResource =
        when {
            isTranslating -> Res.string.lyrics_translation_ai_running
            needsSetup -> Res.string.lyrics_translation_ai_set_up
            failure != null && !hasTranslation -> failure
            !hasTranslation && progress.outcome is LyricsTranslationOutcome.NothingToTranslate -> Res.string.lyrics_translation_none
            !hasTranslation -> Res.string.lyrics_translation_ai_available
            !shown -> Res.string.lyrics_translation_hidden
            lyrics.any { it.isAiTranslation } -> Res.string.lyrics_translation_ai_shown
            else -> Res.string.lyrics_translation_source_shown
        }

    fun setChecked(checked: Boolean) {
        settings.lyricsShowTranslations = checked
        when {
            !checked && isTranslating -> onTranslate(false, false)
            checked && !hasTranslation && aiReady -> onTranslate(true, false)
        }
    }

    fun retranslate() = onTranslate(true, true)
}

@Composable
fun LyricsTranslationIcon(
    isTranslating: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
) {
    Crossfade(isTranslating, modifier, label = "lyricsTranslationIcon") { translating ->
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            if (translating) {
                LoadingIndicator(Modifier.size(size))
            } else {
                Icon(MetrolistIcons.Outlined.Translate, contentDescription = null, tint = tint, modifier = Modifier.size(size))
            }
        }
    }
}
