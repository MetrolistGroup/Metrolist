package com.metrolist.shared.viewmodels

import com.metrolist.shared.api.lyrics.DEFAULT_LYRICS_SPEED
import com.metrolist.shared.model.AgentInfo
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.LyricsTranslationProgress
import com.metrolist.shared.repository.LyricsProviderSearch

data class LyricsUiState(
    val songId: String? = null,
    val lyrics: List<LyricsEntry> = emptyList(),
    val rawLyrics: String? = null,
    val songwriters: List<String> = emptyList(),
    val agents: Map<String, AgentInfo> = emptyMap(),
    val provider: String? = null,
    val queryTitle: String? = null,
    val queryArtist: String? = null,
    val timingOffsetMs: Int = 0,
    val lyricsSpeed: Float = DEFAULT_LYRICS_SPEED,
    val isLoading: Boolean = false,
    val providerSearch: LyricsProviderSearch? = null,
    val translationProgress: LyricsTranslationProgress = LyricsTranslationProgress(),
)
