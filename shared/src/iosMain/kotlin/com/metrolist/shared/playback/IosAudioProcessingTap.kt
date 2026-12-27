package com.metrolist.shared.playback

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.equalizer.AudioSpectrumMeter
import com.metrolist.shared.equalizer.EqualizerProfiles
import com.metrolist.shared.equalizer.MAX_AUDIO_BOOST_DB
import com.metrolist.shared.equalizer.MIN_AUDIO_PREAMP_DB
import com.metrolist.shared.equalizer.ParametricEqualizer
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import platform.AVFoundation.AVAsset
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMutableAudioMix
import platform.AVFoundation.AVMutableAudioMixInputParameters
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.loadTracksWithMediaType
import platform.AVFoundation.setAudioMix
import platform.CoreAudioTypes.AudioBufferList
import platform.CoreAudioTypes.AudioStreamBasicDescription
import platform.CoreAudioTypes.kAudioFormatFlagIsFloat
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMItemCount
import platform.CoreMedia.CMItemCountVar
import platform.MediaToolbox.MTAudioProcessingTapCallbacks
import platform.MediaToolbox.MTAudioProcessingTapCreate
import platform.MediaToolbox.MTAudioProcessingTapFlags
import platform.MediaToolbox.MTAudioProcessingTapFlagsVar
import platform.MediaToolbox.MTAudioProcessingTapGetSourceAudio
import platform.MediaToolbox.MTAudioProcessingTapGetStorage
import platform.MediaToolbox.MTAudioProcessingTapRef
import platform.MediaToolbox.MTAudioProcessingTapRefVar
import platform.MediaToolbox.kMTAudioProcessingTapCallbacksVersion_0
import platform.MediaToolbox.kMTAudioProcessingTapCreationFlag_PreEffects
import platform.MediaToolbox.kMTAudioProcessingTapFlag_StartOfStream
import platform.darwin.OSStatus
import kotlin.concurrent.Volatile

@OptIn(ExperimentalForeignApi::class)
internal class IosAudioTapState(
    val scope: CoroutineScope,
    val normalizationGain: StateFlow<Float>,
    val pitch: StateFlow<Float>,
    val pitchAvailable: MutableStateFlow<Boolean>,
) {
    @Volatile private var configuration = EqualizerProfiles.configuration
    private val configurationJob =
        scope.launch {
            snapshotFlow { EqualizerProfiles.configuration }.collect {
                configuration = it
            }
        }
    private val pitchUnitLock = SynchronizedObject()
    private var prepared = false
    private var preparedGeneration = 0L
    private var tapRef: MTAudioProcessingTapRef? = null
    private var pitchInitializing = false
    private var pitchInitJob: Job? = null
    private var formatSampleRate = 0.0
    private var formatChannelsPerFrame = 0u
    private var formatFlags = 0u

    var sampleRate = 0
    var channelCount = 0
    var maxFrames = 0
    var supportsFloat32 = false
    var samples = FloatArray(0)
    var equalizer: ParametricEqualizer? = null

    @Volatile var pitchUnit: IosPitchAudioUnit? = null

    @Volatile var pitchUnitFailed = false

    // The first pitch emission can run before the constructor returns.
    private val pitchJob =
        scope.launch {
            pitch.collect { value ->
                if (value != 1f) ensurePitchUnitAsync()
            }
        }

    fun currentConfiguration() = configuration

    fun preparePitchUnit(
        tap: MTAudioProcessingTapRef?,
        processingFormat: CPointer<AudioStreamBasicDescription>,
        frames: Int,
    ) {
        val format = processingFormat.pointed
        val (gen, createNow) =
            synchronized(pitchUnitLock) {
                val nextGen = ++preparedGeneration
                pitchInitJob?.cancel()
                pitchInitJob = null
                pitchUnit?.close()
                pitchUnit = null
                pitchUnitFailed = false
                prepared = true
                tapRef = tap
                formatSampleRate = format.mSampleRate
                formatChannelsPerFrame = format.mChannelsPerFrame
                formatFlags = format.mFormatFlags
                val shouldCreate = supportsFloat32 && pitch.value != 1f
                pitchInitializing = shouldCreate
                nextGen to shouldCreate
            }
        if (createNow) {
            val created =
                IosPitchAudioUnit.create(processingFormat, frames) { count, buffers, framesOut, flagsOut ->
                    MTAudioProcessingTapGetSourceAudio(tap, count.toLong(), buffers, flagsOut, null, framesOut)
                }
            var published = false
            var updateAvailability = false
            synchronized(pitchUnitLock) {
                if (preparedGeneration == gen) pitchInitializing = false
                if (!prepared || preparedGeneration != gen || pitchUnit != null) {
                    created?.close()
                } else {
                    pitchUnit = created
                    pitchUnitFailed = created == null
                    published = created != null
                    updateAvailability = true
                }
            }
            if (updateAvailability) {
                pitchAvailable.value = published
                if (!published) Logger.e("MusicPlayer", "Unable to initialize iOS pitch audio unit")
            }
        } else {
            pitchAvailable.value = supportsFloat32
        }
    }

    private fun ensurePitchUnitAsync() {
        synchronized(pitchUnitLock) {
            if (!prepared || !supportsFloat32 || pitchUnit != null || pitchUnitFailed ||
                pitchInitializing || pitchInitJob?.isActive == true
            ) {
                return
            }
            val tap = tapRef ?: return
            val gen = preparedGeneration
            val rate = formatSampleRate
            val channels = formatChannelsPerFrame
            val flags = formatFlags
            val frames = maxFrames
            pitchInitializing = true
            pitchInitJob =
                scope.launch(Dispatchers.Default) {
                    var created: IosPitchAudioUnit? = null
                    var failed = false
                    try {
                        created =
                            memScoped {
                                val format = alloc<AudioStreamBasicDescription>()
                                format.mSampleRate = rate
                                format.mChannelsPerFrame = channels
                                format.mFormatFlags = flags
                                IosPitchAudioUnit.create(format.ptr, frames) { count, buffers, framesOut, flagsOut ->
                                    MTAudioProcessingTapGetSourceAudio(tap, count.toLong(), buffers, flagsOut, null, framesOut)
                                }
                            }
                        synchronized(pitchUnitLock) {
                            if (preparedGeneration == gen) pitchInitializing = false
                            if (!prepared || preparedGeneration != gen || pitchUnit != null) {
                                created?.close()
                                created = null
                            } else if (created != null) {
                                pitchUnit = created
                                created = null
                            } else {
                                pitchUnitFailed = true
                                pitchAvailable.value = false
                                failed = true
                            }
                        }
                    } finally {
                        synchronized(pitchUnitLock) {
                            if (preparedGeneration == gen) pitchInitializing = false
                            created?.close()
                        }
                    }
                    if (failed) {
                        Logger.e("MusicPlayer", "Unable to initialize iOS pitch audio unit")
                    }
                }
        }
    }

    fun releasePitchUnit() {
        synchronized(pitchUnitLock) {
            prepared = false
            preparedGeneration++
            pitchInitializing = false
            pitchInitJob?.cancel()
            pitchInitJob = null
            pitchUnit?.close()
            pitchUnit = null
            pitchUnitFailed = false
            tapRef = null
        }
    }

    fun process(
        sampleCount: Int,
        gain: Float,
        gainDb: Double,
    ) {
        val eq = equalizer ?: return
        if (gain != 1f) {
            for (index in 0 until sampleCount) samples[index] *= gain
        }
        eq.processPcmFloat(samples, sampleCount, gainDb)
        AudioSpectrumMeter.accept(samples, sampleCount, channelCount, sampleRate, eq.gainReductionDb.toFloat())
    }

    fun close() {
        configurationJob.cancel()
        pitchJob.cancel()
        releasePitchUnit()
    }
}

@OptIn(ExperimentalForeignApi::class)
internal fun installIosAudioProcessingTap(
    scope: CoroutineScope,
    asset: AVAsset,
    item: AVPlayerItem,
    normalizationGain: StateFlow<Float>,
    pitch: StateFlow<Float>,
    pitchAvailable: MutableStateFlow<Boolean>,
    onReady: (Boolean) -> Unit,
) {
    asset.loadTracksWithMediaType(AVMediaTypeAudio) { tracks, error ->
        val track = tracks?.firstOrNull() as? AVAssetTrack
        if (error != null || track == null) {
            PlaybackEventLog.error(
                kind = PlaybackEventKind.PLAYER,
                message = "AVFoundation could not load an audio track for normalization",
                details =
                    buildMap {
                        error?.let {
                            it.domain?.let { domain -> put("errorDomain", domain) }
                            put("errorCode", it.code.toString())
                        }
                    },
            )
            pitchAvailable.value = false
            onReady(false)
            return@loadTracksWithMediaType
        }
        val tap =
            createIosAudioProcessingTap(scope, normalizationGain, pitch, pitchAvailable) ?: run {
                PlaybackEventLog.error(
                    PlaybackEventKind.PLAYER,
                    "AVFoundation could not create an audio processing tap",
                )
                pitchAvailable.value = false
                onReady(false)
                return@loadTracksWithMediaType
            }
        val parameters = AVMutableAudioMixInputParameters.audioMixInputParametersWithTrack(track)
        parameters.setAudioTapProcessor(tap)
        val mix = AVMutableAudioMix()
        mix.setInputParameters(listOf(parameters))
        item.setAudioMix(mix)
        CFRelease(tap)
        onReady(true)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun createIosAudioProcessingTap(
    scope: CoroutineScope,
    normalizationGain: StateFlow<Float>,
    pitch: StateFlow<Float>,
    pitchAvailable: MutableStateFlow<Boolean>,
): MTAudioProcessingTapRef? {
    val state = IosAudioTapState(scope, normalizationGain, pitch, pitchAvailable)
    val stableState = StableRef.create(state)
    return memScoped {
        val callbacks = alloc<MTAudioProcessingTapCallbacks>()
        callbacks.version = kMTAudioProcessingTapCallbacksVersion_0
        callbacks.clientInfo = stableState.asCPointer()
        callbacks.init = staticCFunction(::initializeIosAudioTap)
        callbacks.finalize = staticCFunction(::finalizeIosAudioTap)
        callbacks.prepare = staticCFunction(::prepareIosAudioTap)
        callbacks.unprepare = staticCFunction(::unprepareIosAudioTap)
        callbacks.process = staticCFunction(::processIosAudioTap)
        val tapOut = alloc<MTAudioProcessingTapRefVar>()
        val status =
            MTAudioProcessingTapCreate(
                allocator = null,
                callbacks = callbacks.ptr,
                flags = kMTAudioProcessingTapCreationFlag_PreEffects,
                tapOut = tapOut.ptr,
            )
        if (status != 0) {
            state.close()
            stableState.dispose()
            null
        } else {
            tapOut.value
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun initializeIosAudioTap(
    tap: MTAudioProcessingTapRef?,
    clientInfo: COpaquePointer?,
    tapStorageOut: CPointer<COpaquePointerVar>?,
) {
    tapStorageOut?.pointed?.value = clientInfo
}

@OptIn(ExperimentalForeignApi::class)
private fun finalizeIosAudioTap(tap: MTAudioProcessingTapRef?) {
    val reference = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosAudioTapState>() ?: return
    reference.get().close()
    reference.dispose()
}

@OptIn(ExperimentalForeignApi::class)
private fun prepareIosAudioTap(
    tap: MTAudioProcessingTapRef?,
    maxFrames: CMItemCount,
    processingFormat: CPointer<AudioStreamBasicDescription>?,
) {
    val state = audioTapState(tap) ?: return
    val format = processingFormat?.pointed ?: return
    val channels = format.mChannelsPerFrame.toInt()
    val frames = maxFrames.toInt()
    if (channels <= 0 || frames <= 0 || format.mSampleRate <= 0.0) return
    state.sampleRate = format.mSampleRate.toInt()
    state.channelCount = channels
    state.maxFrames = frames
    state.supportsFloat32 = format.mBitsPerChannel == 32u && format.mFormatFlags and kAudioFormatFlagIsFloat != 0u
    state.samples = FloatArray(frames * channels)
    state.equalizer = ParametricEqualizer(state.sampleRate, channels, frames)
    val details =
        mapOf(
            "tapSampleRate" to format.mSampleRate.toString(),
            "tapChannels" to channels.toString(),
            "tapMaxFrames" to frames.toString(),
            "tapFormatId" to format.mFormatID.toString(),
            "tapFormatFlags" to format.mFormatFlags.toString(),
            "tapBitsPerChannel" to format.mBitsPerChannel.toString(),
            "tapBytesPerFrame" to format.mBytesPerFrame.toString(),
        )
    state.scope.launch {
        PlaybackEventLog.info(PlaybackEventKind.PLAYER, "iOS audio tap prepared", details = details)
    }
    state.preparePitchUnit(tap, processingFormat, frames)
}

@OptIn(ExperimentalForeignApi::class)
private fun unprepareIosAudioTap(tap: MTAudioProcessingTapRef?) {
    val state = audioTapState(tap) ?: return
    state.releasePitchUnit()
    state.pitchAvailable.value = false
    state.sampleRate = 0
    state.channelCount = 0
    state.maxFrames = 0
    state.samples = FloatArray(0)
    state.equalizer = null
}

@OptIn(ExperimentalForeignApi::class)
private fun processIosAudioTap(
    tap: MTAudioProcessingTapRef?,
    numberFrames: CMItemCount,
    processingFlags: MTAudioProcessingTapFlags,
    bufferListInOut: CPointer<AudioBufferList>?,
    numberFramesOut: CPointer<CMItemCountVar>?,
    flagsOut: CPointer<MTAudioProcessingTapFlagsVar>?,
) {
    val buffers = bufferListInOut ?: return
    val framesOut = numberFramesOut ?: return
    val sourceFlags = flagsOut ?: return
    val state = audioTapState(tap) ?: return
    val pitchUnit = if (state.pitchUnitFailed) null else state.pitchUnit
    val pitch = state.pitch.value
    val status: OSStatus =
        if (pitchUnit != null) {
            val resetStatus = if (pitch != 1f && processingFlags and kMTAudioProcessingTapFlag_StartOfStream != 0u) pitchUnit.reset() else 0
            if (resetStatus !=
                0
            ) {
                resetStatus
            } else {
                pitchUnit.render(numberFrames.toInt(), buffers, pitch, framesOut, sourceFlags)
            }
        } else {
            MTAudioProcessingTapGetSourceAudio(tap, numberFrames, buffers, sourceFlags, null, framesOut)
        }
    if (status != 0) {
        if (pitchUnit != null) {
            state.pitchUnitFailed = true
            state.pitchAvailable.value = false
        }
        framesOut.pointed.value = 0L
        return
    }
    val frames = framesOut.pointed.value.toInt()
    if (!state.supportsFloat32 || frames <= 0 || frames > state.maxFrames) return
    val eq = state.equalizer ?: return
    val current = state.currentConfiguration()
    eq.update(current.profile)
    val gainDb = current.preampDb.coerceIn(MIN_AUDIO_PREAMP_DB, MAX_AUDIO_BOOST_DB)
    val gain = state.normalizationGain.value
    if (gain == 1f && eq.canBypassUnityFloat(gainDb) && iosFloatAudioBuffersInRange(buffers, frames, state.channelCount)) {
        if (AudioSpectrumMeter.hasConsumers.value) {
            copyIosFloatAudioBuffersToScratch(buffers, frames, state.channelCount, state.samples)?.let { sampleCount ->
                AudioSpectrumMeter.accept(state.samples, sampleCount, state.channelCount, state.sampleRate, 0f)
            }
        }
        return
    }
    processIosFloatAudioBuffers(buffers, frames, state.channelCount, state.samples) { _, sampleCount ->
        state.process(sampleCount, gain, gainDb)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun iosFloatAudioBuffersInRange(
    buffers: CPointer<AudioBufferList>,
    frames: Int,
    channels: Int,
): Boolean {
    if (frames <= 0 || channels <= 0) return true
    val sampleCount = frames * channels
    val bufferCount = buffers.pointed.mNumberBuffers.toInt()
    if (bufferCount != 1 && bufferCount != channels) return true
    val audioBuffers = buffers.pointed.mBuffers
    if (bufferCount == 1) {
        val buffer = audioBuffers[0]
        if (buffer.mNumberChannels.toInt() != channels || buffer.mDataByteSize.toLong() < sampleCount.toLong() * Float.SIZE_BYTES) {
            return true
        }
        val samples = buffer.mData?.reinterpret<FloatVar>() ?: return true
        for (index in 0 until sampleCount) {
            if (samples[index] !in -1f..1f) return false
        }
    } else {
        for (channel in 0 until channels) {
            val buffer = audioBuffers[channel]
            if (buffer.mNumberChannels != 1u || buffer.mDataByteSize.toLong() < frames.toLong() * Float.SIZE_BYTES) return true
            val samples = buffer.mData?.reinterpret<FloatVar>() ?: return true
            for (frame in 0 until frames) {
                if (samples[frame] !in -1f..1f) return false
            }
        }
    }
    return true
}

@OptIn(ExperimentalForeignApi::class)
private fun copyIosFloatAudioBuffersToScratch(
    buffers: CPointer<AudioBufferList>,
    frames: Int,
    channels: Int,
    scratch: FloatArray,
): Int? {
    if (frames <= 0 || channels <= 0 || frames > scratch.size / channels) return null
    val sampleCount = frames * channels
    val bufferCount = buffers.pointed.mNumberBuffers.toInt()
    if (bufferCount != 1 && bufferCount != channels) return null
    val audioBuffers = buffers.pointed.mBuffers
    if (bufferCount == 1) {
        val buffer = audioBuffers[0]
        if (buffer.mNumberChannels.toInt() != channels || buffer.mDataByteSize.toLong() < sampleCount.toLong() * Float.SIZE_BYTES) {
            return null
        }
        val samples = buffer.mData?.reinterpret<FloatVar>() ?: return null
        for (index in 0 until sampleCount) scratch[index] = samples[index]
    } else {
        for (channel in 0 until channels) {
            val buffer = audioBuffers[channel]
            if (buffer.mNumberChannels != 1u || buffer.mDataByteSize.toLong() < frames.toLong() * Float.SIZE_BYTES) return null
            val samples = buffer.mData?.reinterpret<FloatVar>() ?: return null
            for (frame in 0 until frames) scratch[frame * channels + channel] = samples[frame]
        }
    }
    return sampleCount
}

@OptIn(ExperimentalForeignApi::class)
internal inline fun processIosFloatAudioBuffers(
    buffers: CPointer<AudioBufferList>,
    frames: Int,
    channels: Int,
    scratch: FloatArray,
    process: (FloatArray, Int) -> Unit,
) {
    if (frames <= 0 || channels <= 0 || frames > scratch.size / channels) return
    val sampleCount = frames * channels
    val bufferCount = buffers.pointed.mNumberBuffers.toInt()
    if (bufferCount != 1 && bufferCount != channels) return
    val audioBuffers = buffers.pointed.mBuffers
    if (bufferCount == 1) {
        val buffer = audioBuffers[0]
        if (buffer.mNumberChannels.toInt() != channels || buffer.mDataByteSize.toLong() < sampleCount.toLong() * Float.SIZE_BYTES) return
        val samples = buffer.mData?.reinterpret<FloatVar>() ?: return
        for (index in 0 until sampleCount) scratch[index] = samples[index]
    } else {
        for (channel in 0 until channels) {
            val buffer = audioBuffers[channel]
            if (buffer.mNumberChannels != 1u || buffer.mDataByteSize.toLong() < frames.toLong() * Float.SIZE_BYTES) return
            val samples = buffer.mData?.reinterpret<FloatVar>() ?: return
            for (frame in 0 until frames) scratch[frame * channels + channel] = samples[frame]
        }
    }
    process(scratch, sampleCount)
    if (bufferCount == 1) {
        val samples = audioBuffers[0].mData?.reinterpret<FloatVar>() ?: return
        for (index in 0 until sampleCount) samples[index] = scratch[index]
    } else {
        for (channel in 0 until channels) {
            val samples = audioBuffers[channel].mData?.reinterpret<FloatVar>() ?: return
            for (frame in 0 until frames) samples[frame] = scratch[frame * channels + channel]
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun audioTapState(tap: MTAudioProcessingTapRef?) = MTAudioProcessingTapGetStorage(tap)?.asStableRef<IosAudioTapState>()?.get()
