package com.metrolist.android.ui.components

import android.graphics.Bitmap

internal class CanvasFrameSampler(
    private val intervalMs: Long = 100L,
    private val maxSide: Int = 48,
    private val maxLetterboxChecks: Int = 4,
    private val maxDarkLetterboxChecks: Int = 8,
    private val revalidateIntervalMs: Long = 2_000L,
) {
    private var lastSampleMs: Long? = null
    private var lastLetterboxCheckMs: Long = 0L
    private var nextUnsettledProbeMs: Long = 0L
    private var letterboxSamplesChecked = 0
    private var consecutiveDarkSamples = 0
    private var resetGeneration = 0

    @Volatile
    private var letterboxSettled = false

    val generation: Int
        get() = resetGeneration

    val isLetterboxSettled: Boolean
        get() = letterboxSettled

    fun reset() {
        resetGeneration++
        lastSampleMs = null
        lastLetterboxCheckMs = 0L
        nextUnsettledProbeMs = 0L
        letterboxSamplesChecked = 0
        consecutiveDarkSamples = 0
        letterboxSettled = false
    }

    fun shouldAnalyzeLetterbox(
        nowMs: Long,
        allowPeriodicRevalidate: Boolean,
    ): Boolean {
        if (!letterboxSettled) return nowMs >= nextUnsettledProbeMs
        return allowPeriodicRevalidate && nowMs - lastLetterboxCheckMs >= revalidateIntervalMs
    }

    fun sampleSize(
        nowMs: Long,
        width: Int,
        height: Int,
    ): Pair<Int, Int>? {
        if (width <= 0 || height <= 0) return null
        if (lastSampleMs?.let { nowMs - it < intervalMs } == true) return null
        lastSampleMs = nowMs
        val longestSide = maxOf(width, height)
        val sampleSide = minOf(maxSide, longestSide).toLong()
        return (sampleSide * width / longestSide).toInt().coerceAtLeast(1) to
            (sampleSide * height / longestSide).toInt().coerceAtLeast(1)
    }

    fun detectLetterboxZoom(
        bitmap: Bitmap,
        nowMs: Long = 0L,
    ): Float {
        val (zoom, isNonBlack) = analyzeLetterbox(bitmap)
        recordLetterboxResult(isNonBlack, nowMs)
        return zoom
    }

    /** Thread-safe pure analysis safe to call from a background PixelCopy handler thread. */
    fun analyzeLetterbox(bitmap: Bitmap): Pair<Float, Boolean> {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h < 6) return 1f to false
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val zoom = detectLetterboxZoom(pixels, w, h)
        return zoom to !isCenterRowBlack(pixels, w, h)
    }

    /** Records a letterbox sample on the main thread so state updates never race with [reset]. */
    fun recordLetterboxResult(
        isNonBlack: Boolean,
        nowMs: Long = 0L,
    ) {
        if (isNonBlack) {
            lastLetterboxCheckMs = nowMs
            nextUnsettledProbeMs = 0L
            consecutiveDarkSamples = 0
            letterboxSamplesChecked++
            if (letterboxSamplesChecked >= maxLetterboxChecks) {
                letterboxSettled = true
            }
        } else if (!letterboxSettled) {
            consecutiveDarkSamples++
            if (consecutiveDarkSamples >= maxDarkLetterboxChecks) {
                lastLetterboxCheckMs = nowMs
                letterboxSettled = true
            } else {
                val backoffShift = (consecutiveDarkSamples - 3).coerceIn(0, 4)
                val backoffMs = (intervalMs shl backoffShift).coerceAtMost(revalidateIntervalMs)
                nextUnsettledProbeMs = nowMs + backoffMs
            }
        } else {
            lastLetterboxCheckMs = nowMs
        }
    }

    private fun isCenterRowBlack(
        pixels: IntArray,
        w: Int,
        h: Int,
    ): Boolean {
        val rowOffset = (h / 2) * w
        val step = maxOf(1, w / 16)
        var sumLum = 0
        var count = 0
        for (x in 0 until w step step) {
            val color = pixels[rowOffset + x]
            val r = (color shr 16) and 0xFF
            val g = (color shr 8) and 0xFF
            val b = color and 0xFF
            sumLum += (r * 77 + g * 150 + b * 29) shr 8
            count++
        }
        return if (count > 0) (sumLum / count) < 24 else true
    }

    internal fun detectLetterboxZoom(
        pixels: IntArray,
        w: Int,
        h: Int,
    ): Float {
        if (w <= 0 || h < 6 || pixels.size < w * h) return 1f

        fun isRowBlack(y: Int): Boolean {
            var sumLum = 0
            val rowOffset = y * w
            val step = maxOf(1, w / 16)
            var count = 0
            for (x in 0 until w step step) {
                val color = pixels[rowOffset + x]
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF
                sumLum += (r * 77 + g * 150 + b * 29) shr 8
                count++
            }
            return if (count > 0) (sumLum / count) < 24 else true
        }

        if (isRowBlack(h / 2)) return 1f

        var top = 0
        while (top < h / 3 && isRowBlack(top)) {
            top++
        }

        var bottom = h - 1
        while (bottom > (h * 2) / 3 && isRowBlack(bottom)) {
            bottom--
        }

        val minBlackRows = maxOf(1, h / 16)
        if (top >= minBlackRows && (h - 1 - bottom) >= minBlackRows) {
            val activeHeight = bottom - top + 1
            if (activeHeight in (h / 2) until h) {
                return (h.toFloat() / activeHeight.toFloat()).coerceIn(1.0f, 1.6f)
            }
        }
        return 1f
    }
}
