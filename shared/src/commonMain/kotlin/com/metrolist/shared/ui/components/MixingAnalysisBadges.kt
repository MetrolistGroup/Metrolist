package com.metrolist.shared.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
internal fun analysisMessage(song: SongItem): String = stringResource(analysisLabel(song))

private fun analysisLabel(song: SongItem): StringResource {
    val reason = AnalysisStatus.waiting[song.id] ?: AnalysisStatus.paused
    return when {
        !song.canAnalyzeMix || reason == AnalysisWait.FAILED -> Res.string.unavailable
        reason == AnalysisWait.WIFI -> Res.string.mixing_wait_wifi
        reason == AnalysisWait.HEAT -> Res.string.mixing_wait_cool
        reason == AnalysisWait.BATTERY -> Res.string.mixing_wait_battery
        AnalysisStatus.active == song.id -> Res.string.mixing_analyzing
        else -> Res.string.queued
    }
}

/** "128 [8A]" for a mixed playlist row. [warn] marks a BPM that can't be beat-matched. */
@Composable
fun MixingAnalysisLabel(
    song: SongItem,
    analysis: SongAnalysisEntity?,
    modifier: Modifier = Modifier,
    warn: Boolean = false,
) {
    if (analysis == null && !song.canAnalyzeMix) return
    val bpm =
        if (analysis?.bpm != null) {
            produceState<Int?>(null, analysis) {
                value = withContext(Dispatchers.Default) { analysis.tempo.bpm?.roundToInt() }
            }.value
        } else {
            null
        }
    val key = remember(analysis?.keyName) { camelotKey(analysis?.keyName) }
    val missingTempo = analysis?.bpm == null
    val label =
        if (missingTempo || key == null) {
            remember(song) { derivedStateOf { analysisLabel(song) } }.value
        } else {
            null
        }
    val processing = label == Res.string.mixing_analyzing
    val status = if (label != null && (processing || analysis == null)) stringResource(label) else null

    // Leave room for a three-digit tempo and the widest Camelot codes, including at larger font scales.
    val density = LocalDensity.current
    val tempoWidth = with(density) { 26.sp.toDp() }
    val keyWidth = with(density) { 24.sp.toDp() } + 16.dp
    val height = with(density) { maxOf(20.sp.toDp(), 16.sp.toDp() + 4.dp) }
    val gap = 8.dp

    // A prefetched row must not animate. Keep the visible slots through the gap between the
    // worker clearing its active id and Room publishing the result.
    var revealTempo by remember(song.id) { mutableStateOf(false) }
    var revealKey by remember(song.id) { mutableStateOf(false) }
    val hasVisibleSlot = revealTempo || revealKey
    val visibility =
        if (processing || hasVisibleSlot) {
            Modifier.onVisibilityChanged(minFractionVisible = 0f) { visible ->
                revealTempo = visible && missingTempo
                revealKey = visible && key == null
            }
        } else {
            Modifier
        }
    val fadingTempo = revealTempo && bpm != null
    val fadingKey = revealKey && key != null
    val animate = hasVisibleSlot && (processing || fadingTempo || fadingKey) && analysisMotionEnabled()
    val shimmer = if (processing) Modifier.loadingShimmer(animate) else Modifier
    val bothMissing = missingTempo && key == null
    val placeholder =
        if (processing) {
            (if (bothMissing) Modifier else shimmer).background(LocalContentColor.current.copy(alpha = 0.32f), CircleShape)
        } else {
            Modifier
        }
    Row(
        modifier =
            modifier
                // Font metrics can round a line up a pixel. Keep both labels centered on the same row.
                .sizeIn(minWidth = tempoWidth + gap + keyWidth, minHeight = height + 2.dp)
                .then(visibility)
                .then(if (status != null) Modifier.semantics { contentDescription = status } else Modifier)
                .then(if (bothMissing) shimmer else Modifier),
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (analysis == null && !processing) {
            val color = LocalContentColor.current
            if (label == Res.string.unavailable) {
                Icon(
                    MetrolistIcons.Outlined.Info,
                    contentDescription = null,
                    tint = color.copy(alpha = 0.5f),
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Spacer(Modifier.size(44.dp, 20.dp).background(color.copy(alpha = 0.08f), CircleShape))
            }
            return@Row
        }
        if (warn && bpm != null) {
            Icon(MetrolistIcons.Outlined.Info, contentDescription = null, tint = NotBeatMatchableColor, modifier = Modifier.size(14.dp))
        }
        if (bpm != null) {
            val bpmDescription = stringResource(Res.string.mixing_bpm, bpm)
            Text(
                text = bpm.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = if (warn) NotBeatMatchableColor else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = resultFade(fadingTempo, animate) { revealTempo = false }.semantics { contentDescription = bpmDescription },
            )
        } else if (processing && missingTempo) {
            Spacer(placeholder.size(tempoWidth, with(density) { 12.sp.toDp() }))
        }
        if (key != null) {
            Surface(
                modifier = resultFade(fadingKey, animate) { revealKey = false }.widthIn(min = keyWidth),
                color = camelotColor(key),
                contentColor = Color(0xFF121212),
                shape = CircleShape,
            ) {
                Text(
                    text = key,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        } else if (processing) {
            Spacer(placeholder.size(keyWidth, height))
        } else {
            Spacer(Modifier.width(keyWidth))
        }
    }
}

@Composable
private fun analysisMotionEnabled(): Boolean {
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    return scale > 0f && loadingMotionEnabled() && LocalVisualWorkActive.current.collectAsState().value
}

@Composable
private fun resultFade(
    reveal: Boolean,
    animate: Boolean,
    onFinished: () -> Unit,
): Modifier {
    if (!reveal) return Modifier
    if (!animate) {
        SideEffect(onFinished)
        return Modifier
    }
    val opacity = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(Unit) {
        opacity.animateTo(1f, spec)
        onFinished()
    }
    return Modifier.graphicsLayer { alpha = opacity.value }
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
