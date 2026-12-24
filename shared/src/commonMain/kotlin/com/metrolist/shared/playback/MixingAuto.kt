package com.metrolist.shared.playback

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.ui.components.camelotKey
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Levels below this share of the song's loudest moment count as silence. */
private const val SILENCE_LEVEL = 0.05f

/** A bar at this share of the song's typical loudness plays at full energy. */
private const val FULL_ENERGY_SHARE = 0.75f

/** The most an Auto blend may cut from the outgoing song's end, and skip of the incoming song's start. */
private const val MAX_CUT_SECONDS = 45.0
private const val MAX_SKIP_SECONDS = 30.0

/** The length of the crossfade between songs that can't be beat-matched. */
private const val TIMED_CROSSFADE_SECONDS = 5.0

/** How far a timed crossfade moves to start on a downbeat. */
private const val TIMED_SNAP_SECONDS = 2.0

/** What Auto knows about one side of a pair. */
class MixSong(
    val durationSeconds: Double,
    /** A [loudnessEnvelope] starting at [envelopeStartSeconds]; null when unknown. */
    val envelope: ByteArray? = null,
    val envelopeStartSeconds: Double = 0.0,
    val bpm: Double? = null,
    val beats: DoubleArray = DoubleArray(0),
    val downbeats: DoubleArray = DoubleArray(0),
    val keyName: String? = null,
)

/** The stored analysis as Auto sees it; [fallbackDurationSeconds] when it has no waveform to measure. */
fun SongAnalysisEntity?.toMixSong(fallbackDurationSeconds: Double): MixSong {
    val waveform = this?.waveform?.takeIf { it.isNotEmpty() }
    return MixSong(
        durationSeconds = waveform?.let { it.size / MIXING_WAVEFORM_PER_SECOND.toDouble() } ?: fallbackDurationSeconds,
        envelope = waveform,
        bpm = this?.bpm?.takeIf { it.isFinite() && it > 0.0 },
        beats = this?.beatSeconds() ?: DoubleArray(0),
        downbeats = this?.downbeatSeconds() ?: DoubleArray(0),
        keyName = this?.keyName,
    )
}

/**
 * The Auto blend of a pair, on the whole songs' clocks: it ends about where the outgoing song stops playing at full energy,
 * and finishes as the incoming song reaches its own. Without usable beats and loudness for both songs, or tempos that can be
 * matched, it is a short timed crossfade that still skips silence. Playback and the editor both use it.
 */
fun autoMixSpec(
    outgoing: MixSong,
    incoming: MixSong,
): MixingTransitionSpec {
    val outgoingBars = outgoing.bars()
    val incomingBars = incoming.bars()
    val pulse = if (outgoingBars != null && incomingBars != null) pulseRatio(outgoing.bpm, incoming.bpm) else null
    val bars =
        if (pulse == null) {
            MIXING_BAR_COUNTS.first()
        } else {
            val wanted = if (keysClash(outgoing.keyName, incoming.keyName)) 4 else 8
            val fits = availableBars(outgoing.bpm, min(outgoing.durationSeconds, incoming.durationSeconds))
            fits.lastOrNull { it <= wanted } ?: fits.first()
        }
    val overlap = if (pulse == null) TIMED_CROSSFADE_SECONDS else crossfadeSeconds(bars, outgoing.bpm)
    val limits = transitionStartLimits(outgoing.durationSeconds, incoming.durationSeconds, overlap)
    val outgoingStart = outgoingStartSeconds(outgoing, outgoingBars, overlap, limits.outgoing, pulse != null)
    val incomingBarCount = pulse?.let { (first, second) -> ceil(bars * second / first.toDouble()).roundToInt() }
    val latestIncoming = min(MAX_SKIP_SECONDS, limits.incoming.endInclusive)
    val incomingStart = incomingStartSeconds(incoming, incomingBars, incomingBarCount, overlap, latestIncoming)
    return MixingTransitionSpec(
        outgoingStartMs = (outgoingStart * 1000).roundToLong(),
        incomingStartMs = (incomingStart * 1000).roundToLong(),
        bars = bars,
        beatMatch = pulse != null,
        timedSeconds = TIMED_CROSSFADE_SECONDS.takeIf { pulse == null },
    )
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
    val earliest = max(limits.start, song.durationSeconds - MAX_CUT_SECONDS - overlap).coerceAtMost(limits.endInclusive)
    val range = earliest..limits.endInclusive
    val target = (blendEnd - overlap).coerceIn(range)
    if (bars == null) return target
    return song.downbeats
        .filter { it in range }
        .minByOrNull { abs(it - target) }
        ?.takeIf { beatMatched || abs(it - target) <= TIMED_SNAP_SECONDS }
        ?: target
}

private fun incomingStartSeconds(
    song: MixSong,
    bars: SongBars?,
    /** How many of this song's bars the beat-matched blend covers; null for a timed crossfade. */
    barCount: Int?,
    overlap: Double,
    latest: Double,
): Double {
    val audibleStart = song.audibleSeconds().start
    val earliest = audibleStart.coerceAtMost(latest)
    if (bars == null) return earliest
    val first = bars.starts.indexOfFirst { it >= audibleStart - 0.5 }.takeIf { it >= 0 } ?: return earliest
    val full = bars.firstFullEnergy(first)
    if (barCount == null) return (bars.starts[full] - overlap).coerceIn(earliest, latest)
    val start = bars.starts[(full - barCount).coerceAtLeast(first)]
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
) {
    /** Where the last two full bars in a row end; a lone loud hit in a quiet outro doesn't count. */
    fun fullEnergyEndSeconds(): Double? {
        val last = full.indices.lastOrNull { full[it] && (it == 0 || full[it - 1]) } ?: return null
        return starts.getOrNull(last + 1) ?: (starts[last] + barSeconds)
    }

    /** The first bar from [from] that reaches full energy and keeps it; [from] when none does. */
    fun firstFullEnergy(from: Int): Int = (from until full.size).firstOrNull { full[it] && full.getOrElse(it + 1) { false } } ?: from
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
    while (starts.last() + barSeconds * 1.5 < durationSeconds) starts += starts.last() + barSeconds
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
    return SongBars(starts.toDoubleArray(), barSeconds, BooleanArray(starts.size) { loudness[it] >= typical * FULL_ENERGY_SHARE })
}
