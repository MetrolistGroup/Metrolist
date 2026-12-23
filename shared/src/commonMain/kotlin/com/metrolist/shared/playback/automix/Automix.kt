package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import kotlinx.coroutines.flow.StateFlow

enum class AutomixComponentsState { NOT_INSTALLED, DOWNLOADING, READY, FAILED }

/** Beat-matched song transitions; the analysis model and inference runtime are downloaded on demand. */
expect object Automix {
    val isSupported: Boolean
    val componentsState: StateFlow<AutomixComponentsState>

    /** Starts the one-time component download when it is not installed yet. */
    fun installComponents()

    /**
     * Blocking: decodes and analyzes the whole song at [path]. Null when the components are not installed or the
     * file cannot be decoded; a result with a null BPM when the song has no usable pulse.
     */
    fun analyzeSong(
        songId: String,
        path: String,
        isCancelled: () -> Boolean,
    ): SongAnalysisEntity?
}
