package com.metrolist.shared.model

import com.metrolist.shared.api.lyrics.LyricsTranslationFailure

data class LyricsTranslationProgress(
    val lines: Set<Int> = emptySet(),
    val backgroundLines: Set<Int> = emptySet(),
    /** The user asked for a translation and the request has not picked its lines yet. */
    val isStarting: Boolean = false,
    val outcome: LyricsTranslationOutcome? = null,
) {
    val isTranslating: Boolean get() = isStarting || lines.isNotEmpty() || backgroundLines.isNotEmpty()

    fun finished(outcome: LyricsTranslationOutcome? = this.outcome) = LyricsTranslationProgress(outcome = outcome)
}

/** Why the last translation request left the lyrics untranslated. */
sealed interface LyricsTranslationOutcome {
    data class Failed(
        val failure: LyricsTranslationFailure,
    ) : LyricsTranslationOutcome

    data object NothingToTranslate : LyricsTranslationOutcome
}
