package com.metrolist.shared.db.entities

import androidx.room3.Entity
import androidx.room3.Ignore
import androidx.room3.PrimaryKey
import com.metrolist.shared.playback.MIXING_WAVEFORM_PER_SECOND
import com.metrolist.shared.playback.toTempo

/** What a playlist row shows of a [SongAnalysisEntity]. */
data class SongTempo(
    val songId: String,
    val bpm: Double?,
    val keyName: String?,
)

/** Ends the [SongAnalysisEntity.detectorId] of current analyses. Rows without it have a wrong key and are redone. */
const val SONG_ANALYSIS_KEY_SUFFIX = "+key2"

const val TRANSITION_ANALYSIS_SUFFIX = "+edges$SONG_ANALYSIS_KEY_SUFFIX"

val SongAnalysisEntity.isPartial get() = detectorId.endsWith(TRANSITION_ANALYSIS_SUFFIX)

// The ByteArray compares by identity in equals(); nothing compares analyses.

/** BeatWeave's analysis of a song, for Mixing. A null [bpm] means the song was analyzed but has no usable pulse. */
@Suppress("ArrayInDataClass")
@Entity(tableName = "song_analysis")
data class SongAnalysisEntity(
    @PrimaryKey val songId: String,
    val bpm: Double?,
    val tempoConfidence: Double,
    /** "A minor", "C# major"; null when no key was found. */
    val keyName: String?,
    val keyConfidence: Double,
    /** JSON arrays of seconds on the song's own clock. */
    val beatsJson: String,
    val downbeatsJson: String,
    val detectorId: String,
    val analyzedAt: Long,
    /** Loudness envelope for the transition editor: [MIXING_WAVEFORM_PER_SECOND] values per second, 0–255. */
    val waveform: ByteArray? = null,
    /** Vocal activity at the waveform rate. Zero marks a window the fast pass did not analyze. */
    val vocals: ByteArray? = null,
) {
    @delegate:Ignore
    val tempo by lazy { toTempo() }
}
