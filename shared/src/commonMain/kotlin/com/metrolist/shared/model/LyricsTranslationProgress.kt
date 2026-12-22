package com.metrolist.shared.model

import com.metrolist.shared.api.lyrics.LyricsTranslationFailure

data class LyricsTranslationProgress(
    val lines: Set<Int> = emptySet(),
    val backgroundLines: Set<Int> = emptySet(),
    /** A request is running. It has no [lines] until it picked them, or when each one already shows a translation. */
    val isTranslating: Boolean = false,
    val outcome: LyricsTranslationOutcome? = null,
) {
    fun finished() = LyricsTranslationProgress(outcome = outcome)
}

/** Why the last translation request left the lyrics untranslated. */
sealed interface LyricsTranslationOutcome {
    data class Failed(
        val failure: LyricsTranslationFailure,
    ) : LyricsTranslationOutcome

    data object NothingToTranslate : LyricsTranslationOutcome
}
