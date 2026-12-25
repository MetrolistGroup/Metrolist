package com.metrolist.android.recognition

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.recognition_failed
import com.metrolist.shared.generated.resources.recognition_microphone_permission_not_granted
import com.metrolist.shared.generated.resources.recognition_network_error
import com.metrolist.shared.generated.resources.recognition_no_match_try_clearer_section
import com.metrolist.shared.recognition.NoRecognitionMatchException
import com.metrolist.shared.recognition.RecognitionAudio
import com.metrolist.shared.recognition.RecognitionStatus
import com.metrolist.shared.recognition.RecognitionUserException
import com.metrolist.shared.recognition.ShazamRecognitionClient
import com.metrolist.shared.recognition.ShazamSignatureGenerator
import com.metrolist.shared.recognition.historyTrackId
import com.metrolist.shared.recognition.resolveYoutubeVideoId
import com.metrolist.shared.recognition.toRecognitionHistory
import com.metrolist.shared.state.SongLikeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

object MusicRecognitionService : KoinComponent {
    private const val LOG_TAG = "MusicRecognition"
    private const val INPUT_SAMPLE_RATE = 44_100
    private const val FINGERPRINT_SAMPLE_RATE = RecognitionAudio.FINGERPRINT_SAMPLE_RATE
    private const val RECORDING_DURATION_MS = RecognitionAudio.RECORDING_DURATION_MS
    private val _status = MutableStateFlow<RecognitionStatus>(RecognitionStatus.Ready)
    val status: StateFlow<RecognitionStatus> = _status.asStateFlow()
    private val _audioLevel = MutableStateFlow(0f)

    /** Microphone or internal audio level normalized to 0..1. */
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()
    private val _isInternalAudio = MutableStateFlow(false)
    val isInternalAudio: StateFlow<Boolean> = _isInternalAudio.asStateFlow()
    private val _pendingLaunchStart = MutableStateFlow(false)
    val pendingLaunchStart: StateFlow<Boolean> = _pendingLaunchStart.asStateFlow()

    // Kept in memory only, so a screen restored after process death or from the back stack does not start listening.
    private val _pendingScreenStart = MutableStateFlow(false)
    val pendingScreenStart: StateFlow<Boolean> = _pendingScreenStart.asStateFlow()
    private val database: MusicDatabase by inject()
    private val mutex = Mutex()
    private val applicationScope: CoroutineScope by inject()

    @Volatile
    private var activeSession = Any()

    @Volatile
    private var cancelRequested = false

    fun hasRecordPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun shouldUseInternalAudio(context: Context): Boolean = InternalAudioCapture.shouldUseInternalAudio(context)

    fun observeInternalAudioEligibility(context: Context): Flow<Boolean> = InternalAudioCapture.observeInternalAudioEligibility(context)

    fun requestLaunchStart() {
        _pendingLaunchStart.value = true
    }

    fun consumeLaunchStart() {
        _pendingLaunchStart.value = false
    }

    fun requestScreenStart() {
        _pendingScreenStart.value = true
    }

    fun consumeScreenStart() {
        _pendingScreenStart.value = false
    }

    fun reset() {
        cancelRequested = true
        activeSession = Any()
        _pendingLaunchStart.value = false
        _pendingScreenStart.value = false
        _isInternalAudio.value = false
        _status.value = RecognitionStatus.Ready
    }

    @SuppressLint("MissingPermission")
    suspend fun recognize(
        context: Context,
        projectionResultCode: Int? = null,
        projectionData: Intent? = null,
        onProjectionReleased: () -> Unit = {},
    ): RecognitionStatus =
        withContext(Dispatchers.IO) {
            if (!hasRecordPermission(context)) {
                return@withContext RecognitionStatus
                    .Error(getString(Res.string.recognition_microphone_permission_not_granted))
                    .also { _status.value = it }
            }
            if (!mutex.tryLock()) {
                val current = _status.value
                if (current is RecognitionStatus.Listening || current is RecognitionStatus.Processing) {
                    return@withContext current
                }
                mutex.lock()
            }
            val mediaProjection = obtainMediaProjection(context, projectionResultCode, projectionData)
            try {
                cancelRequested = false
                val session = Any()
                activeSession = session
                _isInternalAudio.value = false
                _status.value = RecognitionStatus.Listening
                val audio = recordAudio(context, mediaProjection, onProjectionReleased)
                _isInternalAudio.value = false
                if (cancelRequested) {
                    return@withContext RecognitionStatus.Ready.also { _status.value = it }
                }
                _status.value = RecognitionStatus.Processing
                val resampled = RecognitionAudio.resample16BitMono(audio, INPUT_SAMPLE_RATE, FINGERPRINT_SAMPLE_RATE)
                val signature = ShazamSignatureGenerator.fromI16(resampled)
                val sampleDurationMs = (resampled.size / 2) * 1000L / FINGERPRINT_SAMPLE_RATE
                val result = ShazamRecognitionClient.recognize(signature, sampleDurationMs).getOrThrow()
                if (cancelRequested) {
                    return@withContext RecognitionStatus.Ready.also { _status.value = it }
                }
                currentCoroutineContext().ensureActive()
                completeRecognition(
                    result = result,
                    save = { database.dao().insert(result.toRecognitionHistory()) },
                    resolve = { if (session === activeSession) resolveYoutubeVideoId(result) else null },
                    updateVideoId = { videoId ->
                        val trackId = result.historyTrackId
                        database.dao().updateRecognitionHistoryVideoId(trackId, videoId)
                        database.dao().updateRecognitionHistoryLikedByTrack(trackId, SongLikeState.isLiked(videoId))
                    },
                    publish = { updated ->
                        if (session === activeSession && !cancelRequested) _status.value = updated
                    },
                    enrichmentScope = applicationScope,
                )
            } catch (e: CancellationException) {
                _status.value = RecognitionStatus.Ready
                throw e
            } catch (e: Exception) {
                if (cancelRequested) {
                    RecognitionStatus.Ready
                } else if (e is NoRecognitionMatchException) {
                    RecognitionStatus.NoMatch(getString(Res.string.recognition_no_match_try_clearer_section))
                } else {
                    Timber.tag(LOG_TAG).e(e, "Music recognition failed")
                    RecognitionStatus.Error(userFacingMessage(e))
                }.also { _status.value = it }
            } finally {
                _isInternalAudio.value = false
                val _ = runCatching { mediaProjection?.stop() }
                onProjectionReleased()
                mutex.unlock()
            }
        }

    private suspend fun userFacingMessage(error: Exception): String =
        when (error) {
            is RecognitionUserException -> error.message?.takeIf { it.isNotBlank() } ?: getString(Res.string.recognition_failed)
            is IOException -> getString(Res.string.recognition_network_error)
            else -> getString(Res.string.recognition_failed)
        }

    private fun obtainMediaProjection(
        context: Context,
        resultCode: Int?,
        data: Intent?,
    ): MediaProjection? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        if (resultCode != Activity.RESULT_OK || data == null) return null
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return null
        return runCatching { manager.getMediaProjection(resultCode, data) }
            .onFailure { Timber.tag(LOG_TAG).w(it, "Failed to obtain MediaProjection; falling back to mic") }
            .getOrNull()
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordAudio(
        context: Context,
        mediaProjection: MediaProjection?,
        onProjectionReleased: () -> Unit,
    ): ByteArray =
        withContext(Dispatchers.IO) {
            val minBuffer = AudioRecord.getMinBufferSize(INPUT_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val bufferSize = minBuffer.coerceAtLeast(INPUT_SAMPLE_RATE / 2)
            val levelLock = Any()
            var internalLevel = 0f
            var micLevel = 0f
            val projectionRevoked = AtomicBoolean(false)
            val projectionStoppedByUs = AtomicBoolean(false)
            val internalReleased = AtomicBoolean(false)
            var internalRecorder: AudioRecord? = null
            val projectionCallback =
                if (mediaProjection != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    object : MediaProjection.Callback() {
                        override fun onStop() {
                            if (projectionStoppedByUs.get()) return
                            projectionRevoked.set(true)
                            _isInternalAudio.value = false
                            synchronized(levelLock) {
                                internalLevel = 0f
                                _audioLevel.value = micLevel
                            }
                            onProjectionReleased()
                            val _ = runCatching { internalRecorder?.stop() }
                        }
                    }.also { callback ->
                        mediaProjection.registerCallback(callback, Handler(Looper.getMainLooper()))
                    }
                } else {
                    null
                }
            internalRecorder =
                if (mediaProjection != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !projectionRevoked.get()) {
                    runCatching { InternalAudioCapture.createAudioRecord(mediaProjection, INPUT_SAMPLE_RATE, bufferSize) }
                        .onFailure { Timber.tag(LOG_TAG).w(it, "Failed to initialize internal audio capture") }
                        .getOrNull()
                } else {
                    null
                }
            val hasMic = context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
            val micRecorder =
                if (hasMic) {
                    createMicRecorder(bufferSize)
                } else {
                    null
                }
            if (internalRecorder == null && micRecorder == null) {
                if (projectionCallback != null) {
                    val _ = runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
                }
                error("No audio recorder available")
            }
            try {
                coroutineScope {
                    val internalDeferred =
                        internalRecorder
                            ?.takeUnless { projectionRevoked.get() }
                            ?.let { recorder ->
                                async {
                                    try {
                                        runCatching {
                                            captureStream(
                                                recorder = recorder,
                                                bufferSize = bufferSize,
                                                stopRequested = { projectionRevoked.get() },
                                                onStarted = {
                                                    if (!projectionRevoked.get()) {
                                                        _isInternalAudio.value = true
                                                    }
                                                },
                                            ) { level ->
                                                synchronized(levelLock) {
                                                    internalLevel = if (projectionRevoked.get()) 0f else level
                                                    _audioLevel.value = maxOf(internalLevel, micLevel)
                                                }
                                            }
                                        }.onFailure { error ->
                                            _isInternalAudio.value = false
                                            if (error is CancellationException) throw error
                                            Timber.tag(LOG_TAG).w(error, "Internal audio capture failed")
                                        }.getOrNull()
                                    } finally {
                                        _isInternalAudio.value = false
                                        if (internalReleased.compareAndSet(false, true)) {
                                            val _ = runCatching { recorder.stop() }
                                            recorder.release()
                                        }
                                    }
                                }
                            }
                    val micDeferred =
                        micRecorder?.let { recorder ->
                            async {
                                runCatching {
                                    captureStream(recorder = recorder, bufferSize = bufferSize) { level ->
                                        synchronized(levelLock) {
                                            micLevel = level
                                            _audioLevel.value = maxOf(internalLevel, micLevel)
                                        }
                                    }
                                }.onFailure { error ->
                                    if (error is CancellationException) throw error
                                    Timber.tag(LOG_TAG).w(error, "Microphone capture failed")
                                }.getOrNull()
                            }
                        }
                    val internalBytes = internalDeferred?.await()
                    val micBytes = micDeferred?.await()
                    val usableInternalBytes = internalBytes?.takeUnless { projectionRevoked.get() }
                    when {
                        usableInternalBytes != null && InternalAudioCapture.hasAudioSignal(usableInternalBytes) -> usableInternalBytes
                        micBytes != null && micBytes.isNotEmpty() -> micBytes
                        usableInternalBytes != null -> usableInternalBytes
                        else -> error("Audio capture failed")
                    }
                }
            } finally {
                _isInternalAudio.value = false
                _audioLevel.value = 0f
                if (internalReleased.compareAndSet(false, true)) {
                    internalRecorder?.let {
                        val _ = runCatching { it.stop() }
                        it.release()
                    }
                }
                micRecorder?.let {
                    val _ = runCatching { it.stop() }
                    it.release()
                }
                projectionStoppedByUs.set(true)
                if (projectionCallback != null) {
                    val _ = runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
                }
                val _ = runCatching { mediaProjection?.stop() }
                onProjectionReleased()
            }
        }

    @SuppressLint("MissingPermission")
    private fun createMicRecorder(bufferSize: Int): AudioRecord? {
        val recorder =
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }
        return recorder
    }

    private suspend fun captureStream(
        recorder: AudioRecord,
        bufferSize: Int,
        stopRequested: () -> Boolean = { false },
        onStarted: () -> Unit = {},
        onLevel: (Float) -> Unit,
    ): ByteArray =
        withContext(Dispatchers.IO) {
            val output = ByteArrayOutputStream(INPUT_SAMPLE_RATE * 2 * 12)
            val buffer = ByteArray(bufferSize)
            val started = SystemClock.elapsedRealtime()
            recorder.startRecording()
            onStarted()
            try {
                while (
                    SystemClock.elapsedRealtime() - started < RECORDING_DURATION_MS &&
                    coroutineContext.isActive &&
                    !cancelRequested &&
                    !stopRequested()
                ) {
                    val read = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                    check(read >= 0) { "AudioRecord.read returned $read" }
                    if (read == 0) {
                        delay(15)
                        continue
                    }
                    output.write(buffer, 0, read)
                    onLevel(computeAudioLevel(buffer, read))
                }
            } finally {
                val _ = runCatching { recorder.stop() }
            }
            output.toByteArray()
        }

    private fun computeAudioLevel(
        buffer: ByteArray,
        read: Int,
    ): Float {
        val sampleCount = read / 2
        if (sampleCount == 0) return 0f
        val samples = ByteBuffer.wrap(buffer, 0, read).order(ByteOrder.LITTLE_ENDIAN)
        var sumSquares = 0.0
        repeat(sampleCount) {
            val sample = samples.short.toDouble()
            sumSquares += sample * sample
        }
        val rms = sqrt(sumSquares / sampleCount) / 32768.0
        return (sqrt(rms) * 1.6).coerceIn(0.0, 1.0).toFloat()
    }
}
