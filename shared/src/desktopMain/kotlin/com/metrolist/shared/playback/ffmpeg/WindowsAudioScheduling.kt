package com.metrolist.shared.playback.ffmpeg

import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference

/**
 * Keeps Windows from starving playback while the window is in the background. DirectSound loops its two-second ring, so
 * once the threads that feed and silence it stop running, the last two seconds of the song repeat.
 *
 * Functions are called by name, because Native Image needs metadata for every JNA interface and structure.
 */
object WindowsAudioScheduling {
    private const val PROCESS_POWER_THROTTLING = 4
    private const val PROCESS_POWER_THROTTLING_CURRENT_VERSION = 1
    private const val PROCESS_POWER_THROTTLING_EXECUTION_SPEED = 1
    private const val PROCESS_POWER_THROTTLING_STATE_BYTES = 12L
    private const val THREAD_PRIORITY_ABOVE_NORMAL = 1
    private const val MULTIMEDIA_TASK = "Audio"
    private val currentProcess = Pointer.createConstant(-1L)
    private val currentThread = Pointer.createConstant(-2L)
    private val kernel32 by lazy { NativeLibrary.getInstance("kernel32") }
    private val avrt by lazy { NativeLibrary.getInstance("avrt") }
    private val prepared = ThreadLocal<Boolean>()

    /** Opts the process out of power throttling while [active]; otherwise Windows decides again. */
    fun setPlaybackActive(active: Boolean) {
        if (!OsUtil.isWindows) return
        attempt("process power throttling") {
            // An execution speed bit that is controlled but not set turns throttling off.
            val controlMask = if (active) PROCESS_POWER_THROTTLING_EXECUTION_SPEED else 0
            Memory(PROCESS_POWER_THROTTLING_STATE_BYTES).use { state ->
                state.setInt(0, PROCESS_POWER_THROTTLING_CURRENT_VERSION)
                state.setInt(4, controlMask)
                state.setInt(8, 0)
                val arguments =
                    arrayOf<Any>(currentProcess, PROCESS_POWER_THROTTLING, state, PROCESS_POWER_THROTTLING_STATE_BYTES.toInt())
                kernel32.getFunction("SetProcessInformation").invokeInt(arguments) != 0
            }
        }
    }

    /**
     * Registers the calling thread with the multimedia scheduler, which ranks it above ordinary threads whatever the
     * priority of its process. Windows drops the registration when the thread ends. Thread.setPriority cannot replace
     * this: Native Image ignores it.
     */
    internal fun prioritizeCurrentThread() {
        if (!OsUtil.isWindows || prepared.get() == true) return
        prepared.set(true)
        val registered =
            attempt("multimedia thread") {
                val arguments = arrayOf<Any>(WString(MULTIMEDIA_TASK), IntByReference(0))
                avrt.getFunction("AvSetMmThreadCharacteristicsW").invokePointer(arguments) != null
            }
        if (registered) return
        // The multimedia scheduler is a service that can be disabled.
        attempt("thread priority") {
            kernel32.getFunction("SetThreadPriority").invokeInt(arrayOf<Any>(currentThread, THREAD_PRIORITY_ABOVE_NORMAL)) != 0
        }
    }

    private inline fun attempt(
        operation: String,
        call: () -> Boolean,
    ): Boolean {
        val error =
            try {
                if (call()) return true
                null
            } catch (error: LinkageError) {
                error
            }
        PlaybackEventLog.warn(
            PlaybackEventKind.PLAYER,
            "Windows audio scheduling call failed.",
            details = mapOf("operation" to operation, "error" to Native.getLastError().toString()),
            error = error,
        )
        return false
    }
}
