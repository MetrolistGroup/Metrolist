package com.metrolist.shared.playback.automix

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.metrolist.beatweave.learned.BeatThisBackend
import org.metrolist.beatweave.learned.BeatThisLogits
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer

private const val MODEL_ID =
    "beat-this-final0-int8/8c328b45f59d8dd3dff219253ff6a8d6482be57d0133a29140e2febbf8eb8331/onnx-" +
        "6ac6b5f0321abfcac4a62d73253d95c883894409c36aef145d5eb7fd31a4bb9f"

/**
 * BeatWeave's OrtBeatThisBackend for the int8 model, which BeatWeave doesn't know by checksum. The
 * installer has already verified [modelFile]. Inference and close are serialized.
 */
internal class OnnxBeatThisBackend(
    modelFile: File,
) : BeatThisBackend,
    Closeable {
    override val modelId = MODEL_ID

    private val environment = OrtEnvironment.getEnvironment().apply { setTelemetry(false) }

    // ORT requires SessionOptions to outlive every session created from them.
    private val sessionOptions = OrtSession.SessionOptions()
    private val session: OrtSession
    private var closed = false

    init {
        try {
            // Background work: more threads, or ones that spin while idle, only heat a phone up.
            sessionOptions.setIntraOpNumThreads(2)
            sessionOptions.addConfigEntry("session.intra_op.allow_spinning", "0")
            sessionOptions.setInterOpNumThreads(1)
            sessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // Dynamic attention buffers otherwise stay in the CPU arena, and cached shape patterns
            // can allocate a second large working set.
            sessionOptions.setCPUArenaAllocator(false)
            sessionOptions.setMemoryPatternOptimization(false)
            session = environment.createSession(modelFile.absolutePath, sessionOptions)
        } catch (failure: Throwable) {
            sessionOptions.close()
            throw failure
        }
        try {
            require(session.inputNames == setOf("spectrogram")) { "Unexpected model input names" }
            require(session.outputNames == setOf("beat_logits", "downbeat_logits")) { "Unexpected model output names" }
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    @Synchronized
    override fun infer(
        logMel: FloatArray,
        frames: Int,
    ): BeatThisLogits {
        check(!closed) { "BeatThisBackend is closed" }
        require(frames in 1..1500 && logMel.size == frames * 128)
        require(logMel.all { it.isFinite() })
        return OnnxTensor
            .createTensor(environment, FloatBuffer.wrap(logMel), longArrayOf(1, frames.toLong(), 128))
            .use { tensor ->
                session.run(mapOf("spectrogram" to tensor)).use { output ->
                    fun read(name: String): FloatArray {
                        val value =
                            output.get(name).orElseThrow { IllegalStateException("Missing model output $name") } as OnnxTensor
                        val buffer = value.floatBuffer
                        require(buffer.remaining() == frames) { "Unexpected model output shape" }
                        return FloatArray(frames).also { buffer.get(it) }
                    }
                    BeatThisLogits(read("beat_logits"), read("downbeat_logits"))
                }
            }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            session.close()
        } finally {
            sessionOptions.close()
        }
        // OrtEnvironment is a JVM-wide singleton owned by ORT. Do not close it here.
    }
}
