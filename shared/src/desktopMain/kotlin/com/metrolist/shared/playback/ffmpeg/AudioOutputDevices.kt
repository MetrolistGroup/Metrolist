package com.metrolist.shared.playback.ffmpeg

import com.metrolist.shared.playback.AudioOutputDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import javax.sound.sampled.LineUnavailableException
import kotlin.time.Duration.Companion.seconds

internal val isLinux = System.getProperty("os.name").equals("Linux", ignoreCase = true)

/** The outputs that can be chosen now, updated while collected. The system default is not part of the list. */
fun audioOutputDevices(): Flow<List<AudioOutputDevice>> =
    if (isLinux) {
        pipeWireOutputDevices()
            .retryWhen { cause, _ ->
                // The daemon can restart. A missing library cannot appear while the app runs.
                val retry = cause is LineUnavailableException
                if (retry) {
                    emit(emptyList())
                    delay(2.seconds)
                }
                retry
            }.catch { emit(emptyList()) }
    } else {
        javaSoundOutputDeviceChanges()
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

/**
 * Emits each time the device [id] disconnects or comes back and its streams have to be opened again. The PipeWire
 * session manager moves native PipeWire streams by itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun audioOutputDeviceReconnects(id: String): Flow<Boolean> {
    val reconnects =
        audioOutputDevices()
            .map { devices -> devices.any { it.id == id } }
            .distinctUntilChanged()
            .drop(1)
    if (!isLinux) return reconnects
    return LinuxAudioOutput.usingLegacyOutput.flatMapLatest { legacy -> if (legacy) reconnects else emptyFlow() }
}

// Java Sound does not report device changes.
private fun javaSoundOutputDeviceChanges(): Flow<List<AudioOutputDevice>> =
    flow {
        while (true) {
            emit(javaSoundOutputs().map { (device, _) -> device })
            delay(2.seconds)
        }
    }

/** Numbers repeated names, so that two devices of the same model can be told apart. */
internal fun <T> List<T>.withUniqueNames(name: (T) -> String): List<Pair<String, T>> {
    val seen = mutableMapOf<String, Int>()
    return map { item ->
        val base = name(item)
        val count = seen.merge(base, 1, Int::plus) ?: 1
        (if (count == 1) base else "$base ($count)") to item
    }
}
