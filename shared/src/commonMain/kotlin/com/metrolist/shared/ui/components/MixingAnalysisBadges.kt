package com.metrolist.shared.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.mixing_analyzing
import com.metrolist.shared.generated.resources.mixing_bpm
import com.metrolist.shared.generated.resources.mixing_wait_battery
import com.metrolist.shared.generated.resources.mixing_wait_cool
import com.metrolist.shared.generated.resources.mixing_wait_wifi
import com.metrolist.shared.generated.resources.queued
import com.metrolist.shared.generated.resources.unavailable
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.automix.AnalysisStatus
import com.metrolist.shared.playback.automix.AnalysisWait
import com.metrolist.shared.playback.canAnalyzeMix
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform
import kotlin.math.roundToInt

internal val PITCH_CLASSES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

// SQLite caps bound parameters per query.
private const val QUERY_CHUNK = 900

/** A stored key such as "A minor" / "C# major" as a Camelot code ("8A", "3B"); null for anything else. */
fun camelotKey(keyName: String?): String? {
    val (note, mode) = keyName?.split(' ')?.takeIf { it.size == 2 } ?: return null
    val pitch = PITCH_CLASSES.indexOf(note).takeIf { it >= 0 } ?: return null
    val (majorPitch, letter) =
        when (mode) {
            "major" -> pitch to 'B'
            "minor" -> (pitch + 3) % 12 to 'A'
            else -> return null
        }
    return "${(majorPitch * 7 + 7) % 12 + 1}$letter"
}

/** Pastel per wheel position, as Spotify colors its key pills; the B (major) ring is a little deeper. */
private fun camelotColor(code: String): Color {
    val number = code.dropLast(1).toInt()
    val major = code.last() == 'B'
    return Color.hsl(
        hue = ((172f - (number - 1) * 30f) % 360f + 360f) % 360f,
        saturation = 0.9f,
        lightness = if (major) 0.74f else 0.82f,
    )
}

/** The stored analyses of [songIds], keyed by song id; empty while [enabled] is false. */
@Composable
fun rememberSongAnalyses(
    songIds: List<String>,
    enabled: Boolean,
    withWaveform: Boolean = false,
): Map<String, SongAnalysisEntity> {
    val flow =
        remember(songIds, enabled, withWaveform) {
            if (!enabled || songIds.isEmpty()) {
                flowOf(emptyMap())
            } else {
                val dao = KoinPlatform.getKoin().get<MusicDatabase>().dao()
                val query = if (withWaveform) dao::songAnalysesWithWaveform else dao::songAnalyses
                combine(songIds.distinct().chunked(QUERY_CHUNK).map(query)) { chunks ->
                    chunks.flatMap { it }.associateBy(SongAnalysisEntity::songId)
                }
            }
        }
    // Kept across list changes so labels don't blank while the new query loads.
    var analyses by remember { mutableStateOf(emptyMap<String, SongAnalysisEntity>()) }
    LaunchedEffect(flow) { flow.collect { analyses = it } }
    return analyses
}

/** Spotify's amber for a tempo that can't be beat-matched with its neighbour. */
private val NotBeatMatchableColor = Color(0xFFFFA42B)

@Composable
internal fun analysisMessage(song: SongItem): String {
    val reason = AnalysisStatus.waiting[song.id] ?: AnalysisStatus.paused
    val label =
        when {
            !song.canAnalyzeMix || reason == AnalysisWait.FAILED -> Res.string.unavailable
            reason == AnalysisWait.WIFI -> Res.string.mixing_wait_wifi
            reason == AnalysisWait.HEAT -> Res.string.mixing_wait_cool
            reason == AnalysisWait.BATTERY -> Res.string.mixing_wait_battery
            AnalysisStatus.active == song.id -> Res.string.mixing_analyzing
            else -> Res.string.queued
        }
    return stringResource(label)
}

/** "128 [8A]" for a mixed playlist row. [warn] marks a BPM that can't be beat-matched. */
@Composable
fun MixingAnalysisLabel(
    song: SongItem,
    analysis: SongAnalysisEntity?,
    modifier: Modifier = Modifier,
    warn: Boolean = false,
) {
    if (analysis == null) {
        if (song.canAnalyzeMix) PendingAnalysis(song, modifier)
        return
    }
    val bpm =
        produceState<Int?>(null, analysis) {
            value = withContext(Dispatchers.Default) { analysis.tempo.bpm?.roundToInt() }
        }.value ?: return
    val key = camelotKey(analysis.keyName)
    val bpmDescription = stringResource(Res.string.mixing_bpm, bpm)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (warn) {
            Icon(MetrolistIcons.Outlined.Info, contentDescription = null, tint = NotBeatMatchableColor, modifier = Modifier.size(14.dp))
        }
        Text(
            text = bpm.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = if (warn) NotBeatMatchableColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { contentDescription = bpmDescription },
        )
        if (key != null) {
            Surface(color = camelotColor(key), contentColor = Color(0xFF121212), shape = CircleShape) {
                Text(
                    text = key,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** A song without a result yet: moving while it is analyzed, else the empty place its BPM and key will take. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PendingAnalysis(
    song: SongItem,
    modifier: Modifier = Modifier,
) {
    val message = analysisMessage(song)
    val color = LocalContentColor.current
    Box(modifier.width(56.dp).semantics { contentDescription = message }, contentAlignment = Alignment.CenterEnd) {
        when {
            AnalysisStatus.waiting[song.id] == AnalysisWait.FAILED -> {
                Icon(
                    MetrolistIcons.Outlined.Info,
                    contentDescription = null,
                    tint = color.copy(alpha = 0.5f),
                    modifier = Modifier.size(18.dp),
                )
            }

            AnalysisStatus.active == song.id && AnalysisStatus.paused == null -> {
                LoadingIndicator(Modifier.size(28.dp), color = color)
            }

            else -> {
                Box(Modifier.size(44.dp, 20.dp).background(color.copy(alpha = 0.08f), CircleShape))
            }
        }
    }
}

/** What the analysis as a whole is doing or waiting for, or null when it is idle; the rows only show which song it is at. */
@Composable
internal fun analysisSummary(): String? {
    val reason = AnalysisStatus.paused ?: AnalysisWait.WIFI.takeIf { AnalysisStatus.waiting.containsValue(it) }
    val label =
        when {
            reason == AnalysisWait.HEAT -> Res.string.mixing_wait_cool
            reason == AnalysisWait.BATTERY -> Res.string.mixing_wait_battery
            AnalysisStatus.active != null -> Res.string.mixing_analyzing
            reason == AnalysisWait.WIFI -> Res.string.mixing_wait_wifi
            else -> return null
        }
    return stringResource(label)
}
