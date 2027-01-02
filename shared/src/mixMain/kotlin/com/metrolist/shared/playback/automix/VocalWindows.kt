package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.AnalysisDeferredException
import com.metrolist.shared.playback.MIXING_WAVEFORM_PER_SECOND
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.metrolist.beatweave.learned.BeatThisBackend
import org.metrolist.beatweave.learned.BeatThisFrontend
import org.metrolist.beatweave.learned.BeatThisLogits
import kotlin.math.roundToInt

private val vocalModel =
    DownbeatModel(
        "metrolist-vocals-1",
        "vocals.mbm",
        129_360,
        "78f21fdbf68fcfd2cb20c4a5b9a9d19b3b222b08d77dedf13b704824bafd6832",
    )

internal suspend fun loadVocalModel(): MixVocalModel? {
    val bytes =
        try {
            vocalModel.bytes()
        } catch (_: AnalysisDeferredException) {
            return null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            Logger.w("Automix", "Vocal model unavailable", error)
            return null
        }
    return MixVocalModel(bytes)
}

/** Keep only the outer spectrograms. */
internal class VocalWindows(
    private val beats: BeatThisBackend,
) : BeatThisBackend by beats {
    private var first: FloatArray? = null
    private var last: FloatArray? = null

    override fun infer(
        logMel: FloatArray,
        frames: Int,
    ): BeatThisLogits {
        if (first == null) {
            first = logMel
        } else {
            last = logMel
        }
        return beats.infer(logMel, frames)
    }

    suspend fun envelope(
        samples: Int,
        checkCancelled: () -> Unit,
    ): ByteArray? {
        val head = first ?: return null
        return loadVocalModel()?.envelope(head, last, samples, checkCancelled)
    }
}

internal fun MixVocalModel.envelope(
    head: FloatArray,
    last: FloatArray?,
    samples: Int,
    checkCancelled: () -> Unit,
): ByteArray {
    val frames = 1 + samples / BeatThisFrontend.HOP
    val block = AUTOMIX_ANALYSIS_SAMPLE_RATE / MIXING_WAVEFORM_PER_SECOND
    val result = ByteArray((samples + block - 1) / block)

    fun record(
        input: FloatArray,
        start: Int,
    ) {
        val scores = infer(input, checkCancelled)
        // Sample at the center of each 100 ms waveform bin. Zero means no model coverage.
        val left = maxOf(0, start / VOCAL_POOL)
        val right = minOf(result.size, left + scores.size + 1)
        for (i in left until right) {
            val frame = i * VOCAL_POOL + VOCAL_POOL / 2 - start
            if (frame !in 0 until input.size / BeatThisFrontend.BINS || result[i] != 0.toByte()) continue
            result[i] = (1 + (scores[frame / VOCAL_POOL] * 254).roundToInt()).toByte()
        }
    }
    // BeatWeave pads six frames before the first block and after the last.
    record(head, -BORDER)
    last?.let { record(it, frames - CHUNK + BORDER) }
    return result
}
