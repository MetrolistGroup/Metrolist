package com.metrolist.shared.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.SongTempo
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.mixing_analyzing
import com.metrolist.shared.generated.resources.mixing_bpm
import com.metrolist.shared.generated.resources.mixing_wait_cool
import com.metrolist.shared.generated.resources.mixing_wait_wifi
import com.metrolist.shared.generated.resources.queued
import com.metrolist.shared.generated.resources.unavailable
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.automix.AnalysisStatus
import com.metrolist.shared.playback.automix.AnalysisWait
import com.metrolist.shared.playback.canAnalyzeMix
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.flow.combine
import org.jetbrains.compose.resources.StringResource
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

/** The tempo and key of each analyzed song in [songIds], keyed by song id. */
@Composable
fun rememberSongTempos(songIds: List<String>): Map<String, SongTempo> {
    // Kept across list changes so labels don't blank while the new query loads.
    var tempos by remember { mutableStateOf(emptyMap<String, SongTempo>()) }
    LaunchedEffect(songIds) {
        val dao = KoinPlatform.getKoin().get<MusicDatabase>().dao()
        combine(songIds.distinct().chunked(QUERY_CHUNK).map(dao::songTempos)) { chunks ->
            chunks.flatMap { it }.associateBy(SongTempo::songId)
        }.collect { tempos = it }
    }
    return tempos
}

@Composable
internal fun analysisMessage(song: SongItem): String = stringResource(analysisLabel(song))

internal fun analysisFailed(song: SongItem): Boolean = AnalysisStatus.waiting[song.id] == AnalysisWait.FAILED

private fun analysisLabel(song: SongItem): StringResource {
    val reason = AnalysisStatus.waiting[song.id] ?: AnalysisStatus.paused
    return when {
        !song.canAnalyzeMix || reason == AnalysisWait.FAILED -> Res.string.unavailable
        reason == AnalysisWait.WIFI -> Res.string.mixing_wait_wifi
        reason == AnalysisWait.HEAT -> Res.string.mixing_wait_cool
        AnalysisStatus.active == song.id -> Res.string.mixing_analyzing
        else -> Res.string.queued
    }
}

/** "128 [8A]" for a mixed playlist row, blank until its song is analyzed. */
@Composable
fun MixingAnalysisLabel(
    song: SongItem,
    tempo: SongTempo?,
    modifier: Modifier = Modifier,
) {
    val bpm = tempo?.bpm?.roundToInt()
    val key = remember(tempo?.keyName) { camelotKey(tempo?.keyName) }
    // Most songs wait until they are about to play, so a screen reader would say "queued" on every row.
    val status = remember(song, tempo) { derivedStateOf { analysisLabel(song).takeIf { it != Res.string.queued } } }.value
    val analyzing = status == Res.string.mixing_analyzing && (bpm == null || key == null)
    if (tempo == null && status == null) return
    // Three digits and the widest Camelot codes line up between rows, including at larger font scales.
    val (tempoWidth, keyWidth) = with(LocalDensity.current) { 26.sp.toDp() to 24.sp.toDp() + 16.dp }
    Row(
        modifier = modifier.padding(start = 8.dp).widthIn(min = tempoWidth + 8.dp + keyWidth),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bpm != null) {
            val description = stringResource(Res.string.mixing_bpm, bpm)
            Text(
                text = bpm.toString(),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.semantics { contentDescription = description },
            )
        }
        when {
            key != null -> {
                Surface(
                    modifier = Modifier.widthIn(min = keyWidth),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = CircleShape,
                ) {
                    Text(
                        text = key,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }

            analyzing -> {
                val description = stringResource(Res.string.mixing_analyzing)
                Spacer(
                    Modifier
                        .semantics { contentDescription = description }
                        .loadingShimmer()
                        .background(LocalContentColor.current.copy(alpha = 0.32f), CircleShape)
                        .size(keyWidth, 20.dp),
                )
            }

            tempo == null -> {
                Icon(
                    MetrolistIcons.Outlined.Info,
                    contentDescription = status?.let { stringResource(it) },
                    tint = LocalContentColor.current.copy(alpha = 0.5f),
                    modifier = Modifier.size(18.dp),
                )
            }

            else -> {
                Spacer(Modifier.width(keyWidth))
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
            AnalysisStatus.active != null -> Res.string.mixing_analyzing
            reason == AnalysisWait.WIFI -> Res.string.mixing_wait_wifi
            else -> return null
        }
    return stringResource(label)
}
