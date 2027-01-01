package com.metrolist.shared.playback

import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.entities.MixingTransitionEntity
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.db.entities.TRANSITION_ANALYSIS_SUFFIX
import com.metrolist.shared.playback.mix.AUTO_EQ
import com.metrolist.shared.playback.mix.AUTO_VOLUME
import com.metrolist.shared.playback.mix.CustomCurves
import com.metrolist.shared.playback.mix.EQUAL_POWER_VOLUME
import com.metrolist.shared.playback.mix.MixAutomation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onSubscription
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * A Custom transition between two consecutive songs of a mixed playlist: the blend starts at [outgoingStartMs] on the
 * outgoing song's clock, the incoming song enters at [incomingStartMs] on its own clock, and the blend lasts [bars] bars.
 * "Auto" transitions have no spec. The style fields replace the preset's own volume, EQ, filter or effect.
 */
@Serializable
data class MixingTransitionSpec(
    val outgoingStartMs: Long,
    val incomingStartMs: Long,
    val bars: Int,
    val presetId: String = MixingPresets.DEFAULT.id,
    /** Warp the incoming song onto the outgoing song's beats; off (or not beat-matchable) plays a timed crossfade. */
    val beatMatch: Boolean = true,
    val volumeStyle: Int? = null,
    val eqStyle: Int? = null,
    val filterStyle: Int? = null,
    val fxStyle: Int? = null,
    /** Ingredients drawn by hand, which replace their styles. */
    val customCurves: CustomCurves? = null,
    /** An Auto crossfade's own length, instead of [bars]; never stored. */
    val timedSeconds: Double? = null,
) {
    fun blendSeconds(outgoingBpm: Double?): Double = timedSeconds ?: crossfadeSeconds(bars, outgoingBpm)

    val preset: MixingPreset get() = MixingPresets.byId(presetId)

    fun automation(): MixAutomation {
        // Auto's timed crossfade has no beat to swap the basses on: a plain equal-power fade.
        val timedAuto = timedSeconds != null && preset == MixingPresets.DEFAULT
        return MixAutomation.of(
            bars,
            volumeStyle ?: if (timedAuto) EQUAL_POWER_VOLUME else preset.volume,
            eqStyle ?: if (timedAuto) 0 else preset.eq,
            filterStyle ?: preset.filter,
            fxStyle ?: preset.fx,
            customCurves,
        )
    }
}

fun MixingTransitionEntity.toSpec() =
    MixingTransitionSpec(
        outgoingStartMs,
        incomingStartMs,
        bars,
        presetId,
        beatMatch,
        volumeStyle,
        eqStyle,
        filterStyle,
        fxStyle,
        decodeCustomCurves(customCurves),
    )

/** [MixingTransitionEntity.customCurves] as stored; null for none. */
fun encodeCustomCurves(curves: CustomCurves?): String? = curves?.takeUnless { it.isEmpty }?.let { Json.encodeToString(it) }

// An unreadable row plays its styles instead of failing the transition.
private fun decodeCustomCurves(json: String?): CustomCurves? =
    json?.let { runCatching { Json.decodeFromString<CustomCurves>(it) }.getOrNull() }

/**
 * A mixed pair as playback sees it: the saved Custom transition (null for Auto) and the stored analyses of both songs,
 * whose tempos and beats the blend is built from without analyzing the audio again.
 */
data class MixingPair(
    val spec: MixingTransitionSpec?,
    val outgoing: SongAnalysisEntity?,
    val incoming: SongAnalysisEntity?,
)

suspend fun DatabaseDao.mixingPair(
    playlistId: String,
    fromSongId: String,
    toSongId: String,
) = MixingPair(
    mixingTransition(mixingPlaylistKey(playlistId), fromSongId, toSongId)?.toSpec(),
    songAnalysis(fromSongId),
    songAnalysis(toSongId),
)

suspend fun DatabaseDao.mixingPair(
    scope: MixingScope,
    fromSongId: String,
    toSongId: String,
): MixingPair =
    when (scope) {
        is MixingScope.Playlist -> mixingPair(scope.id, fromSongId, toSongId)
        is MixingScope.Global -> MixingPair(null, songAnalysis(fromSongId), songAnalysis(toSongId))
    }

/** A queue observes just its current pair, including edits and better beats while the plain preload stands by. */
object MixingTransitionChanges {
    private data class Change(
        val playlist: String,
        val from: String,
        val to: String,
    )

    private val changes = MutableSharedFlow<Change>(extraBufferCapacity = 1)
    private val analyzed = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The whole song's beats replaced the quick ones an edited pair may have been prepared from, so it is due for another render. */
    fun notifyAnalyzed(songId: String) {
        analyzed.tryEmit(songId)
    }

    suspend fun notifyChanged(
        playlistKey: String,
        from: String,
        to: String,
    ) {
        changes.emit(Change(playlistKey, from, to))
    }

    fun forPair(
        playlistId: String,
        from: String,
        to: String,
        includeCurrent: Boolean,
    ): Flow<Unit> {
        val pair = Change(mixingPlaylistKey(playlistId), from, to)
        return merge(
            changes.onSubscription { if (includeCurrent) emit(pair) }.filter { it == pair }.map { },
            analyzed.filter { it == from || it == to }.map { },
        )
    }
}

/** One id per playlist for everything Mixing stores: YouTube's browse ids carry a "VL" prefix its playlist ids don't. */
fun mixingPlaylistKey(playlistId: String): String = playlistId.removePrefix("VL")

/**
 * A named recipe: the native style of each ingredient (volume, EQ, filter, effect; 0 is none) a blend starts from.
 * [NONE] is not a blend at all: the pair changes gaplessly.
 */
data class MixingPreset(
    val id: String,
    val volume: Int,
    val eq: Int,
    val filter: Int,
    val fx: Int,
) {
    val isNone: Boolean get() = id == MixingPresets.NONE.id
}

object MixingPresets {
    val FADE = MixingPreset("fade", volume = 6, eq = 4, filter = 0, fx = 0)
    val RISE = MixingPreset("rise", volume = 7, eq = 10, filter = 13, fx = 0)
    val BLEND = MixingPreset("blend", volume = 7, eq = 1, filter = 0, fx = 0)
    val WAVE = MixingPreset("wave", volume = 7, eq = 4, filter = 11, fx = 0)
    val MELT = MixingPreset("melt", volume = 5, eq = 4, filter = 7, fx = 0)
    val SLAM = MixingPreset("slam", volume = 1, eq = 0, filter = 0, fx = 0)
    val DISSOLVE = MixingPreset("dissolve", volume = 9, eq = 10, filter = 14, fx = 5)
    val SURGE = MixingPreset("surge", volume = 9, eq = 10, filter = 14, fx = 3)
    val AFTERGLOW = MixingPreset("afterglow", volume = 6, eq = 4, filter = 0, fx = 1)
    val NONE = MixingPreset("none", volume = 0, eq = 0, filter = 0, fx = 0)

    /** What an Auto transition plays, and what an edit of one starts from. Not on the shelf: the Auto chip stands for it. */
    val DEFAULT = MixingPreset("short_blend", volume = AUTO_VOLUME, eq = AUTO_EQ, filter = 0, fx = 0)

    val all = listOf(FADE, RISE, BLEND, WAVE, MELT, SLAM, DISSOLVE, SURGE, AFTERGLOW)

    // Rows saved before the recipes were redone.
    private val legacy = mapOf("smooth" to FADE, "long_blend" to BLEND, "quick" to SLAM, "clean_fade" to FADE)

    fun byId(id: String): MixingPreset = (all + NONE + DEFAULT).firstOrNull { it.id == id } ?: legacy[id] ?: FADE
}

/** Blend lengths offered in bars. */
val MIXING_BAR_COUNTS = listOf(2, 4, 8, 16)

/** The longest a blend can run, and the largest share of the shorter song it may take. */
const val MAX_MIX_SECONDS = 35.0
const val MAX_MIX_SHARE = 0.2

/**
 * The bar counts that fit: within [MAX_MIX_SECONDS] and [MAX_MIX_SHARE] of the shorter song at [bpm] (or the 8 s fallback
 * without one). When none does, the smallest count stays so a blend is always possible.
 */
fun availableBars(
    bpm: Double?,
    shorterSongSeconds: Double,
): List<Int> =
    MIXING_BAR_COUNTS
        .filter {
            val seconds = crossfadeSeconds(it, bpm)
            seconds <= MAX_MIX_SECONDS && (shorterSongSeconds <= 0.0 || seconds <= shorterSongSeconds * MAX_MIX_SHARE)
        }.ifEmpty { listOf(MIXING_BAR_COUNTS.first()) }

/** Bars are counted in four outgoing beats, as Spotify's bar chip does. */
const val BEATS_PER_BAR = 4

/** Beyond this tempo change a pair is not beat-matchable (Spotify's amber BPMs, e.g. 136 → 117) and plays a timed crossfade. */
const val MAX_BEATMATCH_STRETCH = 0.08

/**
 * How many outgoing beats pair with how many incoming beats (1:1, or 1:2 / 2:1 when one song is counted at double time),
 * choosing the pairing that needs the least stretch; null without both tempos or when even that exceeds [MAX_BEATMATCH_STRETCH].
 */
fun pulseRatio(
    outgoingBpm: Double?,
    incomingBpm: Double?,
): Pair<Int, Int>? {
    if (outgoingBpm == null || incomingBpm == null || !(outgoingBpm > 0) || !(incomingBpm > 0)) return null
    if (!outgoingBpm.isFinite() || !incomingBpm.isFinite()) return null
    return listOf(1 to 1, 1 to 2, 2 to 1)
        .map { ratio -> ratio to abs(outgoingBpm * ratio.second / (incomingBpm * ratio.first) - 1.0) }
        .minBy { it.second }
        .takeIf { it.second <= MAX_BEATMATCH_STRETCH }
        ?.first
}

/** The beat to align on near [seconds]: the closest downbeat when one lies within [reachBeats], else the closest beat; -1 without beats. */
fun snapBeat(
    beats: DoubleArray,
    downbeats: DoubleArray,
    seconds: Double,
    reachBeats: Double = BEATS_PER_BAR / 2.0,
): Int {
    val beat = nearestIndex(beats, seconds)
    if (beat < 0) return beat
    val downbeat = nearestIndex(downbeats, seconds).takeIf { it >= 0 } ?: return beat
    val period = if (beats.size > 1) (beats.last() - beats.first()) / (beats.size - 1) else return beat
    if (abs(downbeats[downbeat] - seconds) > period * reachBeats) return beat
    return nearestIndex(beats, downbeats[downbeat])
}

/**
 * The incoming beat to pair with outgoing beat [firstBeat] so the bars line up through the whole blend, whatever its length:
 * warped beat by beat at [pulse] (outgoing to incoming beats), the outgoing song's next downbeat then lands on an incoming
 * downbeat, and every bar after it does too. Of those beats, the one nearest [targetBeat] that is [allowed]; [targetBeat]
 * when either song has no downbeats to align.
 */
fun barAlignedBeat(
    outgoingBeats: DoubleArray,
    outgoingDownbeats: DoubleArray,
    firstBeat: Int,
    incomingBeats: DoubleArray,
    incomingDownbeats: DoubleArray,
    targetBeat: Int,
    pulse: Pair<Int, Int>,
    allowed: (Int) -> Boolean = { true },
): Int {
    val (outgoingPerCycle, incomingPerCycle) = pulse
    // At 2:1 only every other outgoing beat has an incoming beat of its own, so the downbeat must be one of those.
    val downbeat =
        outgoingDownbeats
            .map { nearestIndex(outgoingBeats, it) }
            .firstOrNull { it >= firstBeat && (it - firstBeat) * incomingPerCycle % outgoingPerCycle == 0 }
            ?: return targetBeat
    val offset = (downbeat - firstBeat) * incomingPerCycle / outgoingPerCycle
    return incomingDownbeats
        .map { nearestIndex(incomingBeats, it) - offset }
        .filter { it in incomingBeats.indices && allowed(it) }
        .minByOrNull { abs(it - targetBeat) }
        ?: targetBeat
}

/** Index of the time in [times] (ascending) closest to [seconds]; -1 when empty. */
fun nearestIndex(
    times: DoubleArray,
    seconds: Double,
): Int {
    val index = times.asList().binarySearch(seconds)
    if (index >= 0) return index
    val next = -index - 1
    if (next == times.size) return times.lastIndex
    return if (next == 0 || times[next] - seconds < seconds - times[next - 1]) next else next - 1
}

/** Whether [seconds] lies on this grid. The quick analysis only knows the ends of a song, so its nearest beat can be far away. */
internal fun DoubleArray.coversBeat(seconds: Double): Boolean {
    if (size < 2) return false
    return abs(this[nearestIndex(this, seconds)] - seconds) <= (last() - first()) / lastIndex
}

/** Where the incoming song continues after a timed (not beat-matched) crossfade that aligned [incomingStart] with [outgoingStart]. */
fun crossfadeNextStartSeconds(
    outgoingStart: Double,
    incomingStart: Double,
    handoff: Double,
): Double = incomingStart + (handoff - outgoingStart)

/** A timed crossfade's length: [bars] four-beat bars at [bpm], or [fallbackSeconds] without a usable tempo. */
fun crossfadeSeconds(
    bars: Int,
    bpm: Double?,
    fallbackSeconds: Double = 8.0,
): Double = bpm?.takeIf { it.isFinite() && it > 0 }?.let { bars * 4 * 60.0 / it } ?: fallbackSeconds

/** Values per second in [SongAnalysisEntity.waveform]. */
const val MIXING_WAVEFORM_PER_SECOND = 10

/** Peak level of each 1/[perSecond] s block of [size] mono samples, scaled so the song's loudest block is 255. */
internal inline fun loudnessEnvelope(
    size: Int,
    sampleRate: Int,
    perSecond: Int = MIXING_WAVEFORM_PER_SECOND,
    sample: (Int) -> Float,
): ByteArray {
    val block = (sampleRate / perSecond).coerceAtLeast(1)
    val peaks = FloatArray((size + block - 1) / block)
    for (i in 0 until size) peaks[i / block] = max(peaks[i / block], abs(sample(i)))
    val loudest = peaks.maxOrNull()?.takeIf { it > 0f } ?: return ByteArray(peaks.size)
    return ByteArray(peaks.size) { ((peaks[it] / loudest) * 255f).roundToInt().toByte() }
}

/** The envelope value at [index], 0–1. */
fun ByteArray.loudnessAt(index: Int): Float = (getOrNull(index)?.toInt()?.and(0xFF) ?: 0) / 255f

// The ordinary edges suffix also covers a verified whole-song grid. Only local grids have holes.
internal const val LOCAL_GRID_SUFFIX = "+local$TRANSITION_ANALYSIS_SUFFIX"
internal const val EDGE_GAP_SECONDS = 2.0

internal fun SongAnalysisEntity.toTempo() =
    MixTempo(
        bpm,
        secondsFromJson(beatsJson),
        secondsFromJson(downbeatsJson),
        songSeconds = (waveform?.size ?: 0) / MIXING_WAVEFORM_PER_SECOND.toDouble(),
        partial = detectorId.endsWith(LOCAL_GRID_SUFFIX),
    )

/** The editor works on the outgoing half of one song and the incoming half of the other. */
internal fun SongAnalysisEntity.forTransitionSide(outgoing: Boolean): SongAnalysisEntity {
    if (!detectorId.endsWith(LOCAL_GRID_SUFFIX)) return this
    val local = tempo.edge(outgoing)
    if (local === tempo) return this
    return copy(bpm = local.bpm, beatsJson = Json.encodeToString(local.beats), downbeatsJson = Json.encodeToString(local.downbeats))
}

private fun secondsFromJson(json: String): DoubleArray =
    runCatching {
        Json.decodeFromString<List<Double>>(json).toDoubleArray()
    }.getOrDefault(DoubleArray(0))

/** Whether the editor can beat-match these songs: both tempos known and close enough to pair. */
fun isBeatMatchable(
    outgoing: SongAnalysisEntity?,
    incoming: SongAnalysisEntity?,
): Boolean {
    val a = outgoing?.tempo?.edge(outgoing = true) ?: return false
    val b = incoming?.tempo?.edge(outgoing = false) ?: return false
    val ratio = pulseRatio(a.bpm, b.bpm) ?: return false
    val beats = MIXING_BAR_COUNTS.first() * BEATS_PER_BAR
    return a.beats.size >= (if (a.partial) beats + 1 else 4) &&
        b.beats.size >= (if (b.partial) beats * ratio.second / ratio.first + 1 else 4)
}

/** Where each song's side of a transition may start, in seconds on its own clock. */
data class TransitionStartLimits(
    val outgoing: ClosedFloatingPointRange<Double>,
    val incoming: ClosedFloatingPointRange<Double>,
)

private const val START_MARGIN_SECONDS = 15.0

/**
 * Spotify's limits (the outgoing song blends out in its second half, the incoming one comes in during its first half),
 * plus room for the tempo release before the outgoing song ends. Short songs collapse a range to its latest start.
 */
fun transitionStartLimits(
    outgoingDurationSeconds: Double,
    incomingDurationSeconds: Double,
    overlapSeconds: Double,
    releaseSeconds: Double = 3.0,
): TransitionStartLimits {
    val outgoingLatest = (outgoingDurationSeconds - overlapSeconds - releaseSeconds).coerceAtLeast(0.0)
    val outgoingEarliest = (outgoingDurationSeconds / 2 + START_MARGIN_SECONDS).coerceAtMost(outgoingLatest)
    val incomingLatest = (incomingDurationSeconds / 2 - START_MARGIN_SECONDS - overlapSeconds).coerceAtLeast(0.0)
    return TransitionStartLimits(outgoingEarliest..outgoingLatest, 0.0..incomingLatest)
}

/** A start the editor can use: on a beat (a nearby downbeat first) when beat-matched and beats are known there, else in 100 ms steps. */
fun snapStartSeconds(
    seconds: Double,
    beats: DoubleArray,
    downbeats: DoubleArray,
    beatMatched: Boolean,
    limits: ClosedFloatingPointRange<Double>,
    reachBeats: Double = BEATS_PER_BAR / 2.0,
): Double {
    val clamped = seconds.coerceIn(limits)
    if (beatMatched && beats.coversBeat(clamped)) {
        val snapped = beats[snapBeat(beats, downbeats, clamped, reachBeats)]
        if (snapped in limits) return snapped
    }
    return ((clamped * 10).roundToLong() / 10.0).coerceIn(limits)
}
