package com.metrolist.android.recognition

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

internal object InternalAudioCapture {
    private const val SIGNAL_PEAK_THRESHOLD = 32

    /** Returns true when a wired or Bluetooth headset/earphone output device is connected. */
    fun hasExternalAudioOutput(context: Context): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any(::isHeadsetOrBluetoothOutput)
    }

    /** Returns true when device-internal media playback is currently active. */
    fun isDeviceMediaPlaying(context: Context): Boolean {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return audioManager.isMusicActive
    }

    /** Returns true when internal playback capture is supported and appropriate for the current audio state. */
    fun shouldUseInternalAudio(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            (hasExternalAudioOutput(context) || isDeviceMediaPlaying(context))

    /** Emits updates whenever internal audio capture eligibility changes (device outputs or playback state). */
    fun observeInternalAudioEligibility(context: Context): Flow<Boolean> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return flowOf(false)
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return flowOf(false)
        return callbackFlow {
            fun emitCurrent() {
                trySend(shouldUseInternalAudio(context))
            }
            emitCurrent()
            val deviceCallback =
                object : AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = emitCurrent()

                    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = emitCurrent()
                }
            val playbackCallback =
                object : AudioManager.AudioPlaybackCallback() {
                    override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = emitCurrent()
                }
            audioManager.registerAudioDeviceCallback(deviceCallback, null)
            audioManager.registerAudioPlaybackCallback(playbackCallback, null)
            awaitClose {
                audioManager.unregisterAudioDeviceCallback(deviceCallback)
                audioManager.unregisterAudioPlaybackCallback(playbackCallback)
            }
        }.distinctUntilChanged()
    }

    /** Builds an [AudioRecord] configured to capture device-internal media playback. */
    @SuppressLint("MissingPermission")
    @RequiresApi(Build.VERSION_CODES.Q)
    fun createAudioRecord(
        mediaProjection: MediaProjection,
        sampleRate: Int,
        bufferSize: Int,
    ): AudioRecord? {
        val config =
            AudioPlaybackCaptureConfiguration
                .Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
        val format =
            AudioFormat
                .Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
        val recorder =
            AudioRecord
                .Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setAudioPlaybackCaptureConfig(config)
                .build()
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return null
        }
        return recorder
    }

    /** Returns true when 16-bit PCM audio contains non-silent signal above the digital noise floor. */
    fun hasAudioSignal(pcmBytes: ByteArray): Boolean {
        val sampleCount = pcmBytes.size / 2
        if (sampleCount == 0) return false
        val samples = ByteBuffer.wrap(pcmBytes, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(sampleCount) {
            if (abs(samples.short.toInt()) > SIGNAL_PEAK_THRESHOLD) return true
        }
        return false
    }

    private fun isHeadsetOrBluetoothOutput(device: AudioDeviceInfo): Boolean =
        when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            -> {
                true
            }

            else -> {
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && device.type == AudioDeviceInfo.TYPE_HEARING_AID) ||
                    (
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET || device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
                    ) ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && device.type == AudioDeviceInfo.TYPE_BLE_BROADCAST)
            }
        }
}
