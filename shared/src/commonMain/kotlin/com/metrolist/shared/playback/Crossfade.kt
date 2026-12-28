package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.LoudnessLevel
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.nextDown
import kotlin.math.pow
import kotlin.math.sin

data class PlaybackCrossfadeState<T>(
    val nextSong: T,
    val progress: Float,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val outgoingSong: T? = null,
    /** A Mix blend rather than an ordinary crossfade. */
    val isMix: Boolean = false,
)

class PlaybackCrossfadeController<T> {
    private val mutableState = MutableStateFlow<PlaybackCrossfadeState<T>?>(null)
    val state = mutableState.asStateFlow()

    fun start(
        nextSong: T,
        outgoingSong: T? = null,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        isMix: Boolean = false,
    ) {
        mutableState.value =
            PlaybackCrossfadeState(
                nextSong = nextSong,
                progress = 0f,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                outgoingSong = outgoingSong,
                isMix = isMix,
            )
    }

    fun update(
        progress: Float,
        positionMs: Long? = null,
        durationMs: Long? = null,
    ) {
        val current = mutableState.value ?: return
        if (!progress.isFinite()) return
        mutableState.value =
            current.copy(
                progress = maxOf(current.progress, progress.coerceIn(0f, 1f)),
                positionMs = positionMs?.coerceAtLeast(current.positionMs) ?: current.positionMs,
                durationMs = durationMs?.takeIf { it > 0L } ?: current.durationMs,
            )
    }

    fun complete() {
        update(1f)
    }

    fun cancel() {
        mutableState.value = null
    }
}

const val PLAYBACK_CROSSFADE_SKIP_MS = 300L

/** Finishes an audible fade over [PLAYBACK_CROSSFADE_SKIP_MS] of playing time after the user skips to the incoming track; only time ticked while [progress] reports playing counts. */
class PlaybackCrossfadeSkip(
    private val fromProgress: Float,
    private var lastTickMs: Long,
) {
    private var playingMs = 0L

    fun progress(
        nowMs: Long,
        playing: Boolean,
        clockSpeed: Float = 1f,
    ): Float {
        // A media-time clock runs at the playback speed, so each step is converted back to playing time.
        if (playing) playingMs += ((nowMs - lastTickMs).coerceAtLeast(0L) / clockSpeed).toLong()
        lastTickMs = nowMs
        return fromProgress + (1f - fromProgress) * (playingMs.toFloat() / PLAYBACK_CROSSFADE_SKIP_MS).coerceIn(0f, 1f)
    }
}

internal fun playbackInstanceIdForCurrentPlayer(
    playbackInstanceId: Long,
    crossfadeOutgoingInstanceId: Long?,
): Long = crossfadeOutgoingInstanceId ?: playbackInstanceId

fun playbackCrossfadeProgress(
    startPositionMs: Long,
    endPositionMs: Long,
    currentPositionMs: Long,
    outgoingHasEnded: Boolean = false,
): Float {
    if (outgoingHasEnded || endPositionMs <= startPositionMs) return 1f
    return ((currentPositionMs - startPositionMs).toFloat() / (endPositionMs - startPositionMs)).coerceIn(0f, 1f)
}

fun shouldStartPlaybackCrossfade(
    currentPositionMs: Long,
    durationMs: Long,
    fadeDurationMs: Long,
    incomingIsRendering: Boolean,
): Boolean = incomingIsRendering && currentPositionMs > 0L && durationMs - currentPositionMs in 1L..fadeDurationMs

fun songsShareAlbum(
    first: SongItem?,
    second: SongItem?,
): Boolean {
    val firstAlbum = first?.album ?: return false
    val secondAlbum = second?.album ?: return false
    if (!firstAlbum.id.isNullOrBlank() || !secondAlbum.id.isNullOrBlank()) {
        return !firstAlbum.id.isNullOrBlank() && firstAlbum.id == secondAlbum.id
    }
    return firstAlbum.name.isNotBlank() && firstAlbum.name == secondAlbum.name &&
        first.artists.isNotEmpty() &&
        first.artists.map { it.id?.takeIf(String::isNotBlank) ?: it.name }.toSet() ==
        second.artists.map { it.id?.takeIf(String::isNotBlank) ?: it.name }.toSet()
}

fun playbackCrossfadeDurationMs(
    enabled: Boolean,
    preserveSameAlbumGapless: Boolean,
    sameAlbum: Boolean,
    configuredDurationMs: Long,
    outgoingDurationMs: Long,
    incomingDurationMs: Long,
): Long {
    if (!enabled || (preserveSameAlbumGapless && sameAlbum)) return 0L
    return minOf(configuredDurationMs.coerceIn(0L, 15_000L), outgoingDurationMs.coerceAtLeast(0L), incomingDurationMs.coerceAtLeast(0L))
}

fun playbackCrossfadeGains(progress: Float): Pair<Float, Float> {
    if (!progress.isFinite() || progress <= 0f) return 1f to 0f
    if (progress >= 1f) return 0f to 1f
    // Equal-power gains keep the summed loudness of two unrelated songs constant; amplitude-linear gains dip 3 dB mid-fade.
    val angle = progress * (PI.toFloat() / 2f)
    return cos(angle).coerceIn(0f, 1f) to sin(angle).coerceIn(0f, 1f.nextDown())
}

fun playbackNormalizationGain(
    loudnessDb: Double?,
    enabled: Boolean,
    level: LoudnessLevel = LoudnessLevel.BALANCED,
    perceptualLoudnessDb: Double? = null,
): Float {
    if (!enabled) return 1f
    val measuredLufs =
        perceptualLoudnessDb?.takeIf { it.isFinite() }
            ?: loudnessDb?.takeIf { it.isFinite() }?.let { it + LoudnessLevel.AGGRESSIVE.targetLufs }
            ?: return 1f
    val gainMb = ((level.targetLufs - measuredLufs) * 100.0).toInt().coerceIn(-1500, 300)
    return 10.0.pow(gainMb / 2000.0).toFloat()
}

fun playbackOutputGain(
    requestedVolume: Float,
    sleepTimerGain: Float,
    transitionGain: Float,
    normalizationGain: Float = 1f,
): Float =
    (requestedVolume.coerceIn(0f, 1f) * normalizationGain.coerceAtLeast(0f)).coerceAtMost(1f) *
        sleepTimerGain.coerceIn(0f, 1f) *
        transitionGain.coerceIn(0f, 1f)

/** The resource's loudness gain under the current normalization settings. */
fun PlaybackResource?.normalizationGain(): Float =
    playbackNormalizationGain(
        loudnessDb = this?.loudnessDb,
        enabled = Settings.shared.audioNormalization,
        level = Settings.shared.loudnessLevel,
        perceptualLoudnessDb = this?.perceptualLoudnessDb,
    )
