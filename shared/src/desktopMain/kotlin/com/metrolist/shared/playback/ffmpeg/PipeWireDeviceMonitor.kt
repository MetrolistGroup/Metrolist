package com.metrolist.shared.playback.ffmpeg

import com.metrolist.shared.playback.AudioOutputDevice
import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import javax.sound.sampled.LineUnavailableException

private val OUTPUT_MEDIA_CLASSES = setOf("Audio/Sink", "Audio/Duplex")

/** Lists PipeWire's sinks by node name, which is what `target.object` accepts and which survives a restart. */
internal fun pipeWireOutputDevices(): Flow<List<AudioOutputDevice>> =
    callbackFlow {
        val monitor = PipeWireDeviceMonitor(onDevices = { trySend(it) }, onDisconnected = { close(it) })
        awaitClose { monitor.close() }
    }.conflate()

internal class PipeWireGlobalCallback(
    private val monitor: PipeWireDeviceMonitor,
) : Callback {
    fun invoke(
        data: Pointer?,
        id: Int,
        permissions: Int,
        type: String?,
        version: Int,
        properties: Pointer?,
    ) = monitor.globalAdded(id, type, properties)
}

internal class PipeWireGlobalRemoveCallback(
    private val monitor: PipeWireDeviceMonitor,
) : Callback {
    fun invoke(
        data: Pointer?,
        id: Int,
    ) = monitor.globalRemoved(id)
}

internal class PipeWireDoneCallback(
    private val monitor: PipeWireDeviceMonitor,
) : Callback {
    fun invoke(
        data: Pointer?,
        id: Int,
        sequence: Int,
    ) = monitor.listed()
}

internal class PipeWireErrorCallback(
    private val monitor: PipeWireDeviceMonitor,
) : Callback {
    fun invoke(
        data: Pointer?,
        id: Int,
        sequence: Int,
        result: Int,
        message: String?,
    ) = monitor.failed(id, message)
}

internal class PipeWireDeviceMonitor(
    private val onDevices: (List<AudioOutputDevice>) -> Unit,
    private val onDisconnected: (LineUnavailableException) -> Unit,
) : AutoCloseable {
    private val api = PipeWireRuntime.library
    private val globalCallback = PipeWireGlobalCallback(this)
    private val globalRemoveCallback = PipeWireGlobalRemoveCallback(this)
    private val doneCallback = PipeWireDoneCallback(this)
    private val errorCallback = PipeWireErrorCallback(this)

    // struct pw_core_events and pw_registry_events: a version, then one function pointer for each event.
    private val coreEvents =
        Memory(80).apply {
            clear()
            setPointer(16, CallbackReference.getFunctionPointer(doneCallback))
            setPointer(32, CallbackReference.getFunctionPointer(errorCallback))
        }
    private val registryEvents =
        Memory(24).apply {
            clear()
            setPointer(8, CallbackReference.getFunctionPointer(globalCallback))
            setPointer(16, CallbackReference.getFunctionPointer(globalRemoveCallback))
        }

    // struct spa_hook, which PipeWire links into its listener lists.
    private val coreHook = Memory(48).apply { clear() }
    private val registryHook = Memory(48).apply { clear() }

    private val loop = api.pw_thread_loop_new("Metrolist devices", null) ?: unavailable("Cannot create PipeWire loop")
    private var context: Pointer? = null
    private var core: Pointer? = null

    // Only the loop thread uses these, or a thread that holds the loop lock.
    private val devices = sortedMapOf<Int, AudioOutputDevice>()
    private var isListed = false

    init {
        try {
            val context =
                api.pw_context_new(api.pw_thread_loop_get_loop(loop), null, NativeLong(0)) ?: unavailable("Cannot create PipeWire context")
            this.context = context
            val core = api.pw_context_connect(context, null, NativeLong(0)) ?: unavailable("Cannot connect to PipeWire")
            this.core = core
            callMethod(core, ADD_LISTENER, coreHook, coreEvents, null)
            val registry = Pointer(method(core, GET_REGISTRY).invokeLong(arrayOf<Any>(methodData(core), REGISTRY_VERSION, NativeLong(0))))
            callMethod(registry, ADD_LISTENER, registryHook, registryEvents, null)
            // PipeWire answers after it has announced every existing object.
            callMethod(core, SYNC, 0, 0)
            if (api.pw_thread_loop_start(loop) < 0) unavailable("Cannot start PipeWire loop")
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    internal fun globalAdded(
        id: Int,
        type: String?,
        properties: Pointer?,
    ) {
        if (type != "PipeWire:Interface:Node" || properties == null) return
        val values = readDictionary(properties)
        if (values["media.class"] !in OUTPUT_MEDIA_CLASSES) return
        val name = values["node.name"] ?: return
        val label = sequenceOf(values["node.description"], values["node.nick"]).firstOrNull { !it.isNullOrBlank() } ?: name
        devices[id] = AudioOutputDevice(name, label)
        publish()
    }

    internal fun globalRemoved(id: Int) {
        if (devices.remove(id) != null) publish()
    }

    internal fun listed() {
        isListed = true
        publish()
    }

    internal fun failed(
        id: Int,
        message: String?,
    ) {
        // Errors of other objects do not end the connection.
        if (id == CORE_ID) onDisconnected(LineUnavailableException("PipeWire disconnected: $message"))
    }

    private fun publish() {
        if (!isListed) return
        onDevices(
            devices.values
                .distinctBy { it.id }
                .withUniqueNames { it.name }
                .map { (name, device) -> device.copy(name = name) },
        )
    }

    override fun close() {
        // Stopping joins the loop thread, so no callback runs while the objects below are destroyed.
        api.pw_thread_loop_stop(loop)
        core?.let { api.pw_core_disconnect(it) }
        context?.let { api.pw_context_destroy(it) }
        api.pw_thread_loop_destroy(loop)
        listOf(coreEvents, registryEvents, coreHook, registryHook).forEach { it.close() }
    }

    private fun readDictionary(dictionary: Pointer): Map<String, String> {
        val items = dictionary.getPointer(8) ?: return emptyMap()
        return buildMap {
            for (index in 0 until dictionary.getInt(4)) {
                val key = items.getPointer(index * 16L)?.getString(0, "UTF-8") ?: continue
                put(key, items.getPointer(index * 16L + 8)?.getString(0, "UTF-8") ?: continue)
            }
        }
    }

    // The core and the registry are struct spa_interface: type, version, method table and method data. The library
    // exports no functions for their methods.
    private fun method(
        proxy: Pointer,
        index: Int,
    ): Function = Function.getFunction(proxy.getPointer(16).getPointer(8L + index * 8L))

    private fun methodData(proxy: Pointer): Pointer = proxy.getPointer(24)

    private fun callMethod(
        proxy: Pointer,
        index: Int,
        vararg arguments: Any?,
    ) {
        val result = method(proxy, index).invokeInt(arrayOf<Any?>(methodData(proxy), *arguments))
        if (result < 0) unavailable("PipeWire operation failed: $result")
    }

    private fun unavailable(message: String): Nothing = throw LineUnavailableException(message)

    private companion object {
        const val CORE_ID = 0
        const val REGISTRY_VERSION = 3
        const val ADD_LISTENER = 0
        const val SYNC = 2
        const val GET_REGISTRY = 5
    }
}
