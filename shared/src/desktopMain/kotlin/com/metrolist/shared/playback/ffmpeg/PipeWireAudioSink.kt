package com.metrolist.shared.playback.ffmpeg

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.LineUnavailableException

@Suppress("FunctionName")
internal interface PipeWireLibrary : Library {
    fun pw_check_library_version(
        major: Int,
        minor: Int,
        micro: Int,
    ): Byte

    fun pw_init(
        argc: Pointer?,
        argv: Pointer?,
    )

    fun pw_thread_loop_new(
        name: String,
        props: Pointer?,
    ): Pointer?

    fun pw_thread_loop_get_loop(loop: Pointer): Pointer

    fun pw_thread_loop_start(loop: Pointer): Int

    fun pw_thread_loop_stop(loop: Pointer)

    fun pw_thread_loop_destroy(loop: Pointer)

    fun pw_thread_loop_lock(loop: Pointer)

    fun pw_thread_loop_unlock(loop: Pointer)

    fun pw_thread_loop_timed_wait(
        loop: Pointer,
        seconds: Int,
    ): Int

    fun pw_thread_loop_signal(
        loop: Pointer,
        wait: Int,
    )

    fun pw_context_new(
        loop: Pointer,
        props: Pointer?,
        userDataSize: NativeLong,
    ): Pointer?

    fun pw_context_connect(
        context: Pointer,
        props: Pointer?,
        userDataSize: NativeLong,
    ): Pointer?

    fun pw_context_destroy(context: Pointer)

    fun pw_core_disconnect(core: Pointer): Int

    fun pw_properties_new_string(properties: String): Pointer?

    fun pw_properties_set(
        properties: Pointer,
        key: String,
        value: String,
    ): Int

    fun pw_properties_free(properties: Pointer)

    fun pw_stream_new_simple(
        loop: Pointer,
        name: String,
        props: Pointer,
        events: Pointer,
        data: Pointer?,
    ): Pointer?

    fun pw_stream_connect(
        stream: Pointer,
        direction: Int,
        target: Int,
        flags: Int,
        params: Array<Pointer>,
        count: Int,
    ): Int

    fun pw_stream_set_active(
        stream: Pointer,
        active: Int,
    ): Int

    fun pw_stream_flush(
        stream: Pointer,
        drain: Int,
    ): Int

    fun pw_stream_dequeue_buffer(stream: Pointer): Pointer?

    fun pw_stream_queue_buffer(
        stream: Pointer,
        buffer: Pointer,
    ): Int

    fun pw_stream_get_time_n(
        stream: Pointer,
        time: Pointer,
        size: NativeLong,
    ): Int

    fun pw_stream_destroy(stream: Pointer)
}

internal object PipeWireRuntime {
    val library: PipeWireLibrary by lazy {
        Native.load("libpipewire-0.3.so.0", PipeWireLibrary::class.java).also { it.pw_init(null, null) }
    }

    val playbackLibrary: PipeWireLibrary by lazy {
        library.also {
            // Older versions do not refresh EARLY_PROCESS requests when RT_PROCESS buffers are recycled.
            if (it.pw_check_library_version(1, 2, 7) == 0.toByte()) {
                throw LineUnavailableException("PipeWire 1.2.7 or newer is required")
            }
        }
    }
}

internal class PipeWireStateCallback(
    private val sink: PipeWireAudioSink,
) : Callback {
    fun invoke(
        data: Pointer?,
        old: Int,
        state: Int,
        error: Pointer?,
    ) = sink.stateChanged(state, error)
}

internal class PipeWireDrainedCallback(
    private val sink: PipeWireAudioSink,
) : Callback {
    fun invoke(data: Pointer?) = sink.drained()
}

internal class PipeWireAudioSink(
    private val format: AudioFormat,
    requestedBufferSize: Int,
    target: String?,
) : AudioSink {
    private val api = PipeWireRuntime.playbackLibrary
    private val frameSize = format.frameSize
    override val bufferSize = requestedBufferSize / frameSize * frameSize

    // Native shared-memory buffers survive JVM GC pauses and scheduler stalls; the Java ring does not.
    private val nativeBufferFrames = (bufferSize.toLong() * 2L) / frameSize
    private val ring = ByteArray(bufferSize)

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val queueLock = Object()
    private val lifecycleLock = Any()
    private var readOffset = 0
    private var queuedBytes = 0
    private var waitingForNativeRoom = false
    private var timeBufferFresh = false
    private var activeElapsedNs = 0L
    private var activeSinceNs = 0L
    private var drainStartedAtActiveNs = 0L

    private class TimeSnapshot(
        val nowNs: Long,
        val delay: Long,
        val numerator: Long,
        val denominator: Long,
        val queued: Long,
        val buffered: Long,
        val submitted: Long,
    )

    @Volatile private var submittedFrames = 0L

    @Volatile private var playedFrames = 0L

    @Volatile private var timeSnapshot: TimeSnapshot? = null

    @Volatile private var draining = false

    @Volatile private var drainSent = false

    @Volatile private var drainComplete = false

    @Volatile private var closed = false

    @Volatile private var active = false

    @Volatile private var state = 0

    @Volatile var failure: LineUnavailableException? = null
        private set

    @Volatile private var loop: Pointer? = null
    private var loopStarted = false

    @Volatile private var stream: Pointer? = null
    private val stateCallback = PipeWireStateCallback(this)
    private val drainedCallback = PipeWireDrainedCallback(this)

    // PipeWire's public ABI is shared by Linux x64 and ARM64. Keep callbacks alive until the loop stops.
    private val events =
        Memory(96).apply {
            clear()
            setInt(0, 2)
            setPointer(16, CallbackReference.getFunctionPointer(stateCallback))
            setPointer(72, CallbackReference.getFunctionPointer(drainedCallback))
        }
    private val time = Memory(64)
    private val feeder =
        Thread(::feedAudio, "Metrolist audio feeder").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
        }

    init {
        require(Native.POINTER_SIZE == 8 && bufferSize > 0)
        try {
            val threadLoop = api.pw_thread_loop_new("Metrolist audio", null) ?: unavailable("Cannot create PipeWire loop")
            loop = threadLoop
            val properties = api.pw_properties_new_string("") ?: unavailable("Cannot create PipeWire properties")
            var transferred = false
            try {
                for ((key, value) in listOf(
                    "media.type" to "Audio",
                    "media.category" to "Playback",
                    "media.role" to "Music",
                    "application.name" to "Metrolist",
                    "node.name" to "metrolist-audio",
                )) {
                    checkResult(api.pw_properties_set(properties, key, value))
                }
                (target ?: System.getenv("PIPEWIRE_NODE"))?.takeIf { it.isNotBlank() }?.let {
                    checkResult(api.pw_properties_set(properties, "target.object", it))
                }
                // pw_stream_new_simple takes ownership of properties, including on failure.
                transferred = true
                stream = api.pw_stream_new_simple(api.pw_thread_loop_get_loop(threadLoop), "Metrolist", properties, events, null)
                    ?: unavailable("Cannot create PipeWire stream")
            } finally {
                if (!transferred) api.pw_properties_free(properties)
            }
            pcmFormat().use { pod ->
                pcmBuffers().use { buffers ->
                    // RT_PROCESS + ASYNC consumes native buffers on the data loop without a Java process callback.
                    checkResult(api.pw_stream_connect(stream!!, 1, -1, 1 or 2 or 4 or 16 or 1024 or 2048, arrayOf(pod, buffers), 2))
                }
            }
            checkResult(api.pw_thread_loop_start(threadLoop))
            loopStarted = true
            withLoop {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (state < 2 && failure == null) {
                    if (System.nanoTime() >= deadline) unavailable("PipeWire connection timed out")
                    api.pw_thread_loop_timed_wait(threadLoop, 1)
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                }
                failure?.let { throw it }
            }
            feeder.start()
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    override val isOpen get() = !closed && failure == null
    override val isActive get() = active && isOpen
    override val isRunning get() = isActive

    override fun available(): Int = synchronized(queueLock) { bufferSize - queuedBytes }

    override fun write(
        data: ByteArray,
        offset: Int,
        length: Int,
    ): Int =
        synchronized(queueLock) {
            if (!isOpen) return@synchronized 0
            check(!draining)
            val count = minOf(length, bufferSize - queuedBytes) / frameSize * frameSize
            val writeOffset = (readOffset + queuedBytes) % bufferSize
            val first = minOf(count, bufferSize - writeOffset)
            data.copyInto(ring, writeOffset, offset, offset + first)
            data.copyInto(ring, 0, offset + first, offset + count)
            queuedBytes += count
            if (!waitingForNativeRoom) queueLock.notifyAll()
            count
        }

    fun awaitWritable(shouldContinue: () -> Boolean) {
        synchronized(queueLock) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (isOpen && queuedBytes == bufferSize && shouldContinue()) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) {
                    fail("PipeWire stopped consuming audio")
                    break
                }
                TimeUnit.NANOSECONDS.timedWait(queueLock, remaining)
            }
        }
    }

    override fun start() =
        withLoop {
            if (isOpen) {
                checkResult(api.pw_stream_set_active(stream!!, 1))
                updateActive(true)
                updatePosition()
                if (draining && !drainComplete && !drainSent && synchronized(queueLock) { queuedBytes == 0 }) sendDrain()
            }
            wakeWriter()
        }

    override fun stop() =
        withLoop {
            if (isOpen) {
                updatePosition()
                timeSnapshot = null
                checkResult(api.pw_stream_set_active(stream!!, 0))
                // PipeWire cancels an outstanding drain when a stream becomes inactive.
                drainSent = false
            }
            updateActive(false)
        }

    override fun flush() =
        withLoop {
            if (isOpen) {
                updatePosition()
                timeSnapshot = null
                checkResult(api.pw_stream_set_active(stream!!, 0))
                checkResult(api.pw_stream_flush(stream!!, 0))
                synchronized(queueLock) {
                    queuedBytes = 0
                    readOffset = 0
                    submittedFrames = playedFrames
                    draining = false
                    drainSent = false
                    drainComplete = false
                    queueLock.notifyAll()
                }
                if (active) {
                    checkResult(api.pw_stream_set_active(stream!!, 1))
                    updatePosition()
                }
            }
        }

    fun beginDrain() =
        withLoop {
            if (!isOpen) return@withLoop
            synchronized(queueLock) {
                draining = true
                drainComplete = false
                drainStartedAtActiveNs = activeTimeNs()
                queueLock.notifyAll()
            }
            if (synchronized(queueLock) { queuedBytes == 0 }) sendDrain()
        }

    fun awaitDrain(shouldContinue: () -> Boolean): Boolean {
        synchronized(queueLock) {
            while (isOpen && (!drainComplete || !active) && shouldContinue()) {
                val remaining = TimeUnit.SECONDS.toNanos(5) - (activeTimeNs() - drainStartedAtActiveNs)
                if (!drainComplete && remaining <= 0L) unavailable("PipeWire drain timed out")
                if (active && !drainComplete) {
                    TimeUnit.NANOSECONDS.timedWait(queueLock, remaining)
                } else {
                    queueLock.wait()
                }
            }
            failure?.let { throw it }
            return isOpen && drainComplete && shouldContinue()
        }
    }

    private fun feedAudio() {
        try {
            while (isOpen) {
                var minimumPcmBytes = 0
                val deadline =
                    withLoop {
                        minimumPcmBytes = submitQueuedAudio()
                        refillDeadlineNs(refreshTime = !timeBufferFresh)
                    }
                synchronized(queueLock) {
                    if (!isOpen) return
                    val hasFeedWork = active && queuedBytes > 0 && !drainSent && (draining || queuedBytes >= minimumPcmBytes)
                    val snap = timeSnapshot
                    val nativePending = snap != null && (snap.queued > 0L || snap.buffered > 0L)
                    if (hasFeedWork) {
                        val remaining = deadline - System.nanoTime()
                        if (remaining > 0) {
                            waitingForNativeRoom = true
                            try {
                                TimeUnit.NANOSECONDS.timedWait(queueLock, remaining)
                            } finally {
                                waitingForNativeRoom = false
                            }
                        }
                    } else if (active && nativePending) {
                        // Keep PipeWire timing snapshots fresh while native buffers drain after the Java ring empties.
                        TimeUnit.NANOSECONDS.timedWait(queueLock, TimeUnit.MILLISECONDS.toNanos(20))
                    } else {
                        queueLock.wait()
                    }
                }
            }
        } catch (error: Throwable) {
            if (!closed) fail("PipeWire buffer feeding failed", error)
            if (error is InterruptedException) Thread.currentThread().interrupt()
        }
    }

    private fun refillDeadlineNs(refreshTime: Boolean): Long {
        val sampledAtNs = System.nanoTime()
        val maximum = TimeUnit.MILLISECONDS.toNanos(20)
        val currentStream = stream ?: return sampledAtNs + maximum
        if (!isOpen || !active) return sampledAtNs + maximum
        if (refreshTime) {
            time.clear()
            if (api.pw_stream_get_time_n(currentStream, time, NativeLong(time.size())) < 0) return sampledAtNs + maximum
            recordTimeFromBuffer()
        }
        // A deadline preserves the half-queue scheduling margin if the runtime pauses before waiting.
        val minimum = TimeUnit.MILLISECONDS.toNanos(2)
        val interval = (time.getLong(32).coerceAtLeast(0L) * 1e9 / format.sampleRate / 2).toLong().coerceIn(minimum, maximum)
        return sampledAtNs + interval
    }

    override val longFramePosition: Long
        get() {
            val base = playedFrames
            if (!isOpen || !active) return base
            val snapshot = timeSnapshot ?: return base
            return maxOf(base, computePlayedFrames(snapshot))
        }

    private fun updatePosition() {
        time.clear()
        if (api.pw_stream_get_time_n(stream!!, time, NativeLong(time.size())) < 0) return
        recordTimeFromBuffer()
    }

    private fun recordTimeFromBuffer() {
        val numerator = time.getInt(8).toLong() and 0xffff_ffffL
        val denominator = time.getInt(12).toLong() and 0xffff_ffffL
        if (denominator == 0L) return
        val snapshot =
            TimeSnapshot(
                nowNs = time.getLong(0),
                delay = time.getLong(24),
                numerator = numerator,
                denominator = denominator,
                queued = time.getLong(32).coerceAtLeast(0L),
                buffered = time.getLong(40).coerceAtLeast(0L),
                submitted = submittedFrames,
            )
        playedFrames = maxOf(playedFrames, computePlayedFrames(snapshot))
        timeSnapshot = snapshot
    }

    private fun computePlayedFrames(snapshot: TimeSnapshot): Long {
        val elapsedNs = (System.nanoTime() - snapshot.nowNs).coerceAtLeast(0L)
        val rawDelayFrames = snapshot.delay * snapshot.numerator.toDouble() * format.sampleRate / snapshot.denominator
        val delayFrames = (rawDelayFrames - elapsedNs * format.sampleRate / 1e9).coerceAtLeast(0.0).toLong()
        val pending = snapshot.queued + snapshot.buffered + delayFrames
        return (snapshot.submitted - pending).coerceAtMost(snapshot.submitted)
    }

    // Largest number of frames PipeWire has requested for one buffer: a whole period
    private var periodFrames = 0L

    private fun submitQueuedAudio(): Int {
        timeBufferFresh = false
        try {
            val currentStream = stream ?: return 0
            if (!isOpen || !active || drainSent) return 0
            time.clear()
            if (api.pw_stream_get_time_n(currentStream, time, NativeLong(time.size())) < 0) return 0
            recordTimeFromBuffer()
            timeBufferFresh = true
            var remainingFrames = (nativeBufferFrames - time.getLong(32).coerceAtLeast(0L)).coerceAtLeast(0L)
            var requestedFrames = 0L
            while (remainingFrames > 0L && synchronized(queueLock) { queuedBytes > 0 }) {
                // Without room or audio for a whole period, a dequeued buffer could only go back empty or
                // short: wait for room, or for the writer to queue a period, instead.
                if (periodFrames > 0L && remainingFrames < periodFrames) break
                val periodBytes = (periodFrames * frameSize).toInt()
                if (!draining && synchronized(queueLock) { queuedBytes < periodBytes }) return periodBytes
                val buffer = api.pw_stream_dequeue_buffer(currentStream) ?: break
                val spaBuffer = buffer.getPointer(0) ?: unavailable("PipeWire returned no buffer")
                if (spaBuffer.getInt(4) != 1) unavailable("PipeWire returned an invalid PCM buffer")
                val data = spaBuffer.getPointer(16) ?: unavailable("PipeWire returned no PCM plane")
                val destination = data.getPointer(24) ?: unavailable("PipeWire PCM buffer is not mapped")
                val chunk = data.getPointer(32) ?: unavailable("PipeWire returned no PCM chunk")
                val maxBytes = data.getInt(20).coerceAtLeast(0) / frameSize * frameSize
                // Reuse the first buffer's graph quantum when filling additional available buffers.
                if (requestedFrames == 0L) requestedFrames = buffer.getLong(24)
                val maxFrames = maxBytes / frameSize
                // The largest request is a whole period at the stream's rate. Bound it by what a buffer and
                // the ring can hold, or a larger graph quantum could never find room.
                periodFrames = maxOf(periodFrames, minOf(buffer.getLong(24), maxFrames.toLong(), (bufferSize / frameSize).toLong()))
                val capacity = minOf(requestedFrames.coerceAtLeast(0L), maxFrames.toLong()).toInt() * frameSize
                // Fill the buffer with a whole period, not just the requested frames: a resampled stream
                // requests anything from 0 to a period per buffer, and the limited buffer pool then holds too
                // little audio to ride out scheduling delays. The converter keeps what a cycle doesn't use.
                val period = maxOf(requestedFrames, periodFrames)
                val fill = minOf(maxFrames.toLong(), remainingFrames, period).toInt() * frameSize
                val count =
                    synchronized(queueLock) {
                        // Keep whole periods until EOF so a partial PCM block cannot shrink later requests.
                        val count =
                            if (remainingFrames < capacity / frameSize || (!draining && queuedBytes < fill)) {
                                0
                            } else {
                                minOf(fill, queuedBytes / frameSize * frameSize)
                            }
                        val first = minOf(count, bufferSize - readOffset)
                        if (first > 0) destination.write(0, ring, readOffset, first)
                        if (count > first) destination.write(first.toLong(), ring, 0, count - first)
                        readOffset = (readOffset + count) % bufferSize
                        queuedBytes -= count
                        queueLock.notifyAll()
                        count
                    }
                chunk.setInt(0, 0)
                chunk.setInt(4, count)
                chunk.setInt(8, frameSize)
                chunk.setInt(12, 0)
                buffer.setLong(16, (count / frameSize).toLong())
                checkResult(api.pw_stream_queue_buffer(currentStream, buffer))
                val frames = count / frameSize
                if (frames > 0) {
                    submittedFrames += frames
                    remainingFrames -= frames
                    timeBufferFresh = false
                }
                if (count == 0) {
                    // Sleep until a write or drain can complete this quantum instead of spinning on a partial block.
                    return if (!draining && synchronized(queueLock) { queuedBytes < fill }) fill else 0
                }
            }
            if (draining && synchronized(queueLock) { queuedBytes == 0 }) sendDrain()
        } catch (error: Throwable) {
            fail("PipeWire audio processing failed", error)
        }
        return 0
    }

    private fun sendDrain() {
        if (drainSent) return
        drainSent = true
        val result = api.pw_stream_flush(stream!!, 1)
        if (result < 0) fail("PipeWire drain failed: $result")
    }

    internal fun stateChanged(
        newState: Int,
        error: Pointer?,
    ) {
        state = newState
        if (newState < 0 || (newState == 0 && !closed)) fail("PipeWire stream disconnected")
        loop?.let { api.pw_thread_loop_signal(it, 0) }
        wakeWriter()
    }

    internal fun drained() {
        synchronized(queueLock) {
            if (!draining || !drainSent) return
            playedFrames = submittedFrames
            timeSnapshot = null
            drainComplete = true
            queueLock.notifyAll()
        }
    }

    private fun fail(
        message: String,
        cause: Throwable? = null,
    ) {
        synchronized(queueLock) {
            if (failure == null) failure = LineUnavailableException(message).apply { cause?.let(::initCause) }
            queueLock.notifyAll()
        }
    }

    private fun wakeWriter() = synchronized(queueLock) { queueLock.notifyAll() }

    private fun activeTimeNs(): Long = activeElapsedNs + if (active) System.nanoTime() - activeSinceNs else 0L

    private fun updateActive(active: Boolean) {
        synchronized(queueLock) {
            val now = System.nanoTime()
            if (this.active) activeElapsedNs += now - activeSinceNs
            activeSinceNs = now
            this.active = active
            queueLock.notifyAll()
        }
    }

    override fun close() {
        synchronized(lifecycleLock) {
            if (closed) return@synchronized
            withLoop {
                closed = true
                timeSnapshot = null
                updateActive(false)
                stream?.let { api.pw_stream_destroy(it) }
                stream = null
            }
            loop?.let {
                if (loopStarted) api.pw_thread_loop_stop(it)
                api.pw_thread_loop_destroy(it)
            }
            loop = null
            events.close()
            time.close()
        }
        if (Thread.currentThread() !== feeder) {
            try {
                feeder.join()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private inline fun <T> withLoop(action: () -> T): T =
        synchronized(lifecycleLock) {
            val threadLoop = loop ?: return@synchronized action()
            api.pw_thread_loop_lock(threadLoop)
            try {
                action()
            } finally {
                api.pw_thread_loop_unlock(threadLoop)
            }
        }

    private fun checkResult(result: Int) {
        if (result < 0) {
            fail("PipeWire operation failed: $result")
            throw failure!!
        }
    }

    private fun unavailable(message: String): Nothing = throw LineUnavailableException(message)

    private fun pcmBuffers(): Memory =
        Memory(112).apply {
            // SPA ParamBuffers: count, blocks, capacity and stride; queued PCM is capped at nativeBufferFrames.
            clear()
            setInt(0, 104)
            setInt(4, 15)
            setInt(8, 0x40004)
            setInt(12, 5)
            intArrayOf(32, 1, bufferSize, frameSize).forEachIndexed { index, value ->
                val offset = 16L + index * 24L
                setInt(offset, index + 1)
                setInt(offset + 8, 4)
                setInt(offset + 12, 4)
                setInt(offset + 16, value)
            }
        }

    private fun pcmFormat(): Memory {
        // SPA POD objects/properties are padded to eight bytes; the format is interleaved S16_LE.
        val positions =
            when (format.channels) {
                1 -> intArrayOf(2)
                2 -> intArrayOf(3, 4)
                else -> null
            }
        val buffer = ByteBuffer.allocate(256).order(ByteOrder.nativeOrder())
        buffer
            .putInt(0)
            .putInt(15)
            .putInt(0x40003)
            .putInt(3)

        fun property(
            key: Int,
            type: Int,
            value: Int,
        ) {
            buffer
                .putInt(key)
                .putInt(0)
                .putInt(4)
                .putInt(type)
                .putInt(value)
                .putInt(0)
        }
        property(1, 3, 1)
        property(2, 3, 1)
        property(0x10001, 3, 0x103)
        property(0x10003, 4, format.sampleRate.toInt())
        property(0x10004, 4, format.channels)
        if (positions != null) {
            buffer
                .putInt(0x10005)
                .putInt(0)
                .putInt(8 + positions.size * 4)
                .putInt(13)
            buffer.putInt(4).putInt(3)
            positions.forEach { buffer.putInt(it) }
            while (buffer.position() % 8 != 0) buffer.put(0)
        }
        val size = buffer.position()
        buffer.putInt(0, size - 8)
        return Memory(size.toLong()).apply { write(0, buffer.array(), 0, size) }
    }
}
