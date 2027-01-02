package com.metrolist.android.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import com.metrolist.shared.playback.CACHED_AUDIO_PROFILE_ID
import com.metrolist.shared.playback.IncompleteCachedAudioException
import com.metrolist.shared.playback.cachedAudioEndedEarly
import com.metrolist.shared.youtube.playback.PlaybackResource
import java.io.EOFException

@OptIn(UnstableApi::class)
internal fun PlaybackResource.audioExtractorsFactory(): ExtractorsFactory =
    if (profileId == CACHED_AUDIO_PROFILE_ID) CachedAudioExtractorsFactory() else DefaultExtractorsFactory()

/**
 * Fails cached files whose samples stop well before the container duration. Media3 otherwise plays silence or skips
 * ahead to the declared end, so playback would never report where the stored audio ran out.
 */
@OptIn(UnstableApi::class)
internal class CachedAudioExtractorsFactory : ExtractorsFactory {
    private val delegate = DefaultExtractorsFactory()

    override fun createExtractors(): Array<Extractor> = delegate.createExtractors().map(::CompleteCachedAudioExtractor).toTypedArray()

    override fun createExtractors(
        uri: Uri,
        responseHeaders: Map<String, List<String>>,
    ): Array<Extractor> = delegate.createExtractors(uri, responseHeaders).map(::CompleteCachedAudioExtractor).toTypedArray()
}

@OptIn(UnstableApi::class)
private class CompleteCachedAudioExtractor(
    private val delegate: Extractor,
) : Extractor {
    private var durationUs = C.TIME_UNSET
    private var lastSampleTimeUs = C.TIME_UNSET

    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun getSniffFailureDetails(): List<SniffFailure> = delegate.sniffFailureDetails

    override fun init(output: ExtractorOutput) = delegate.init(EndTrackingOutput(output))

    override fun read(
        input: ExtractorInput,
        seekPosition: PositionHolder,
    ): Int {
        val result =
            try {
                delegate.read(input, seekPosition)
            } catch (error: EOFException) {
                if (delegate.underlyingImplementation !is MatroskaExtractor) throw error
                throw ParserException.createForMalformedContainer("Unexpected end of saved WebM", error)
            } catch (error: IllegalStateException) {
                // Media3's VarintReader throws before the loader can report a parser error.
                if (delegate.underlyingImplementation !is MatroskaExtractor ||
                    error.message != "No valid varint length mask found"
                ) {
                    throw error
                }
                throw ParserException.createForMalformedContainer(error.message, error)
            }
        if (result == Extractor.RESULT_END_OF_INPUT && durationUs != C.TIME_UNSET && lastSampleTimeUs != C.TIME_UNSET) {
            val endMs = lastSampleTimeUs / 1000L
            val durationMs = durationUs / 1000L
            if (cachedAudioEndedEarly(endMs, durationMs, songDurationMs = null)) {
                throw ParserException.createForMalformedContainer(
                    "Cached audio ends before its duration",
                    IncompleteCachedAudioException(endMs, durationMs),
                )
            }
        }
        return result
    }

    override fun seek(
        position: Long,
        timeUs: Long,
    ) = delegate.seek(position, timeUs)

    override fun release() = delegate.release()

    override fun getUnderlyingImplementation(): Extractor = delegate.underlyingImplementation

    private fun recordDuration(durationUs: Long) {
        if (durationUs != C.TIME_UNSET && durationUs > 0L) this.durationUs = maxOf(this.durationUs, durationUs)
    }

    private inner class EndTrackingOutput(
        private val output: ExtractorOutput,
    ) : ExtractorOutput {
        override fun track(
            id: Int,
            type: Int,
        ): TrackOutput = EndTrackingTrackOutput(output.track(id, type))

        override fun endTracks() = output.endTracks()

        override fun seekMap(seekMap: SeekMap) {
            recordDuration(seekMap.durationUs)
            output.seekMap(seekMap)
        }
    }

    private inner class EndTrackingTrackOutput(
        private val output: TrackOutput,
    ) : TrackOutput {
        override fun durationUs(durationUs: Long) {
            recordDuration(durationUs)
            output.durationUs(durationUs)
        }

        override fun format(format: Format) = output.format(format)

        override fun sampleData(
            input: DataReader,
            length: Int,
            allowEndOfInput: Boolean,
            sampleDataPart: Int,
        ): Int = output.sampleData(input, length, allowEndOfInput, sampleDataPart)

        override fun sampleData(
            data: ParsableByteArray,
            length: Int,
            sampleDataPart: Int,
        ) = output.sampleData(data, length, sampleDataPart)

        override fun sampleMetadata(
            timeUs: Long,
            flags: Int,
            size: Int,
            offset: Int,
            cryptoData: TrackOutput.CryptoData?,
        ) {
            lastSampleTimeUs = if (lastSampleTimeUs == C.TIME_UNSET) timeUs else maxOf(lastSampleTimeUs, timeUs)
            output.sampleMetadata(timeUs, flags, size, offset, cryptoData)
        }
    }
}
