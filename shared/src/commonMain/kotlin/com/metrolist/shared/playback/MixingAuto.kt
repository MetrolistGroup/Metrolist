package com.metrolist.shared.playback

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.ui.components.camelotKey
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Levels below this share of the song's loudest moment count as silence. */
private const val SILENCE_LEVEL = 0.05f

/** A bar at this share of the song's typical loudness plays at full energy. */
private const val FULL_ENERGY_SHARE = 0.75f

/** Auto's entry skips bars under this share of the song's typical loudness. */
private const val QUIET_SHARE = 0.3f

/** The most an Auto blend may cut from the outgoing song's end, and skip of the incoming song's start. */
private const val MAX_CUT_SECONDS = 45.0
private const val MAX_SKIP_SECONDS = 30.0

/** The length of the crossfade between songs that can't be beat-matched. */
private const val TIMED_CROSSFADE_SECONDS = 5.0

/** How far a timed crossfade moves to start on a downbeat. */
private const val TIMED_SNAP_SECONDS = 2.0

/** How far a bar's tempo can be from its song's before Auto avoids it. */
private const val STEADY_TEMPO_SHARE = 0.04

/** What Auto knows about one side of a pair. */
class MixSong(
    val durationSeconds: Double,
    /** A [loudnessEnvelope] starting at [envelopeStartSeconds]; null when unknown. */
    val envelope: ByteArray? = null,
    val envelopeStartSeconds: Double = 0.0,
    val tempo: MixTempo? = null,
    val keyName: String? = null,
) {
    val bpm get() = tempo?.bpm
    val beats = tempo?.beats ?: doubleArrayOf()
    val downbeats = tempo?.downbeats ?: doubleArrayOf()

    fun edge(outgoing: Boolean): MixSong {
        val local = tempo?.edge(outgoing)
        return if (local === tempo) this else MixSong(durationSeconds, envelope, envelopeStartSeconds, local, keyName)
    }
}

/** The stored analysis as Auto sees it; [fallbackDurationSeconds] when it has no waveform to measure. */
fun SongAnalysisEntity?.toMixSong(fallbackDurationSeconds: Double): MixSong {
    val waveform = this?.waveform?.takeIf { it.isNotEmpty() }
    return MixSong(
        durationSeconds = waveform?.let { it.size / MIXING_WAVEFORM_PER_SECOND.toDouble() } ?: fallbackDurationSeconds,
        envelope = waveform,
        tempo = this?.tempo,
        keyName = this?.keyName,
    )
}

/**
 * The Auto blend of a pair, on the whole songs' clocks: a short one that ends about where the outgoing song stops playing
 * at full energy, with the incoming song entering on its first downbeat that isn't very quiet. Without usable beats and loudness for both songs, or tempos that can be
 * matched, it is a short timed crossfade that still skips silence. Playback and the editor both use it.
 */
fun autoMixSpec(
    from: MixSong,
    to: MixSong,
    globalMix: MixingScope.Global? = null,
): MixingTransitionSpec {
    val fallbackSeconds = globalMix?.fallbackSeconds ?: TIMED_CROSSFADE_SECONDS
    val outgoing = from.edge(outgoing = true)
    val incoming = to.edge(outgoing = false)
    val outgoingBars = outgoing.bars()
    val incomingBars = incoming.bars()
    val pulse = if (outgoingBars != null && incomingBars != null) pulseRatio(outgoing.bpm, incoming.bpm) else null

    fun spec(
        bars: Int,
        matched: Boolean,
    ): MixingTransitionSpec? {
        // A song shorter than the usual crossfade keeps half of itself for after the blend.
        val shorter = min(outgoing.durationSeconds, incoming.durationSeconds)
        val timed = if (shorter > 0) min(fallbackSeconds, shorter / 2) else fallbackSeconds
        val overlap = if (matched) crossfadeSeconds(bars, outgoing.bpm) else timed
        val limits =
            if (matched) {
                transitionStartLimits(outgoing.durationSeconds, incoming.durationSeconds, overlap)
            } else {
                transitionStartLimits(outgoing.durationSeconds, incoming.durationSeconds, overlap, releaseSeconds = 0.0)
            }
        val earliest = max(limits.outgoing.start, outgoing.durationSeconds - MAX_CUT_SECONDS - overlap)
        val latest = min(MAX_SKIP_SECONDS, limits.incoming.endInclusive)
        var starts = earliest..limits.outgoing.endInclusive
        var entries = 0.0..latest
        if (matched && pulse != null) {
            val beats = bars * BEATS_PER_BAR
            starts = outgoing.knownStarts(starts, beats) ?: return null
            entries = incoming.knownStarts(entries, beats * pulse.second / pulse.first) ?: return null
        }
        val outgoingStart = outgoingStartSeconds(outgoing, outgoingBars, overlap, starts, matched)
        val incomingStart = incomingStartSeconds(incoming, incomingBars, entries.endInclusive).coerceIn(entries)
        return MixingTransitionSpec(
            outgoingStartMs = (outgoingStart * 1000).roundToLong(),
            incomingStartMs = (incomingStart * 1000).roundToLong(),
            bars = bars,
            beatMatch = matched,
            timedSeconds = timed.takeUnless { matched },
        )
    }

    if (pulse != null) {
        val wanted = globalMix?.bars ?: if (keysClash(outgoing.keyName, incoming.keyName)) 2 else 4
        val fits = availableBars(outgoing.bpm, min(outgoing.durationSeconds, incoming.durationSeconds))
        for (bars in fits.asReversed()) {
            if (bars <= wanted) spec(bars, matched = true)?.let { return it }
        }
    }
    return checkNotNull(spec(MIXING_BAR_COUNTS.first(), matched = false))
}

/** A short edge can fit fewer bars than the song. Keep the skip and cut limits even after a retry. */
private fun MixSong.knownStarts(
    limits: ClosedFloatingPointRange<Double>,
    count: Int,
): ClosedFloatingPointRange<Double>? {
    if (tempo?.partial != true) return limits
    val last = beats.getOrNull(beats.lastIndex - count) ?: return null
    return (max(limits.start, beats.first())..min(limits.endInclusive, last)).takeUnless { it.isEmpty() }
}

/** Whether two keys are more than a neighbour apart on the Camelot wheel; unknown keys don't clash. */
fun keysClash(
    first: String?,
    second: String?,
): Boolean {
    val a = camelotKey(first) ?: return false
    val b = camelotKey(second) ?: return false
    val steps = (a.dropLast(1).toInt() - b.dropLast(1).toInt()).mod(12)
    return !(steps == 0 || (a.last() == b.last() && (steps == 1 || steps == 11)))
}

private fun outgoingStartSeconds(
    song: MixSong,
    bars: SongBars?,
    overlap: Double,
    limits: ClosedFloatingPointRange<Double>,
    beatMatched: Boolean,
): Double {
    val audibleEnd = song.audibleSeconds().endInclusive
    val blendEnd = min(audibleEnd, bars?.fullEnergyEndSeconds() ?: audibleEnd)
    val target = (blendEnd - overlap).coerceIn(limits)
    if (bars == null) return target
    val starts = song.downbeats.filter { it in limits }
    // Leave before a song slows down at its end, while the beats still carry both songs.
    val steady = if (beatMatched) starts.filter { song.isSteady(it, overlap) } else starts
    return steady
        .ifEmpty { starts }
        .minByOrNull { abs(it - target) }
        ?.takeIf { beatMatched || abs(it - target) <= TIMED_SNAP_SECONDS }
        ?: target
}

/** Whether every bar of a blend from [start] keeps about the song's own tempo. */
private fun MixSong.isSteady(
    start: Double,
    overlap: Double,
): Boolean {
    val bpm = bpm ?: return true
    val first = nearestIndex(beats, start)
    val last = minOf(first + (overlap * bpm / 60).roundToInt(), beats.lastIndex)
    return (first..last - BEATS_PER_BAR step BEATS_PER_BAR).all { beat ->
        abs(60 * BEATS_PER_BAR / (beats[beat + BEATS_PER_BAR] - beats[beat]) / bpm - 1) <= STEADY_TEMPO_SHARE
    }
}

private fun incomingStartSeconds(
    song: MixSong,
    bars: SongBars?,
    latest: Double,
): Double {
    val audibleStart = song.audibleSeconds().start
    val earliest = audibleStart.coerceAtMost(latest)
    if (bars == null) return earliest
    val first = bars.starts.indexOfFirst { it >= audibleStart - 0.5 }.takeIf { it >= 0 } ?: return earliest
    val start = bars.starts[bars.firstNotQuiet(first)]
    if (start <= latest) return start
    return bars.starts.lastOrNull { it <= latest } ?: earliest
}

/** From the first to the last moment that isn't silence, or the whole song without an envelope. */
private fun MixSong.audibleSeconds(): ClosedFloatingPointRange<Double> {
    val levels = envelope ?: return 0.0..durationSeconds
    val first = levels.indices.firstOrNull { levels.loudnessAt(it) >= SILENCE_LEVEL } ?: return 0.0..durationSeconds
    val last = levels.indices.last { levels.loudnessAt(it) >= SILENCE_LEVEL }
    val perSecond = MIXING_WAVEFORM_PER_SECOND.toDouble()
    return envelopeStartSeconds + first / perSecond..envelopeStartSeconds + (last + 1) / perSecond
}

/** A song's bars, and which of them play at full energy. */
private class SongBars(
    val starts: DoubleArray,
    private val barSeconds: Double,
    private val full: BooleanArray,
    private val quiet: BooleanArray,
) {
    /** Where the last two full bars in a row end; a lone loud hit in a quiet outro doesn't count. */
    fun fullEnergyEndSeconds(): Double? {
        val last = full.indices.lastOrNull { full[it] && (it == 0 || full[it - 1]) } ?: return null
        return starts.getOrNull(last + 1) ?: (starts[last] + barSeconds)
    }

    /** The first bar from [from] that isn't very quiet; [from] when all are. */
    fun firstNotQuiet(from: Int): Int = (from until quiet.size).firstOrNull { !quiet[it] } ?: from
}

/** Null when the beats, downbeats or envelope are too thin to measure bars with. */
private fun MixSong.bars(): SongBars? {
    val levels = envelope ?: return null
    if (bpm == null || beats.size < 8) return null
    val tracked = downbeats.filter { it in 0.0..<durationSeconds }
    if (tracked.size < 4) return null
    val barSeconds = tracked.zipWithNext { a, b -> b - a }.sorted().let { it[it.size / 2] }
    if (barSeconds <= 0.0) return null
    // Beat trackers lose the pulse in fades and silence; the bars go on to the end so those are measured too.
    val starts = tracked.toMutableList()
    while (tempo?.partial != true && starts.last() + barSeconds * 1.5 < durationSeconds) starts += starts.last() + barSeconds
    val loudness =
        FloatArray(starts.size) { bar ->
            val from = ((starts[bar] - envelopeStartSeconds) * MIXING_WAVEFORM_PER_SECOND).toInt()
            val end = starts.getOrNull(bar + 1) ?: (starts[bar] + barSeconds)
            val to = ((end - envelopeStartSeconds) * MIXING_WAVEFORM_PER_SECOND).toInt().coerceAtLeast(from + 1)
            var sum = 0f
            for (index in from until to) sum += levels.loudnessAt(index)
            sum / (to - from)
        }
    val middle = loudness.filterIndexed { bar, _ -> starts[bar] in durationSeconds * 0.25..durationSeconds * 0.75 }
    val typical = middle.ifEmpty { loudness.toList() }.sorted().let { it[it.size / 2] }
    if (typical < SILENCE_LEVEL) return null
    return SongBars(
        starts.toDoubleArray(),
        barSeconds,
        full = BooleanArray(starts.size) { loudness[it] >= typical * FULL_ENERGY_SHARE },
        quiet = BooleanArray(starts.size) { loudness[it] < typical * QUIET_SHARE },
    )
}
