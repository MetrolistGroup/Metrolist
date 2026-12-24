package com.metrolist.shared.ui.utils

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

private const val SIZE = 128
private const val BLUR_RADIUS = 24f

/**
 * Renders the progressive blur shader pairs on a raster surface, over a synthetic checkerboard. The desktop actuals
 * compile them inside runCatching, so without this a Skiko rejection would only disable the blur silently.
 */
class ProgressiveBlurShaderTest {
    @Test
    fun queueShadersRender() {
        val output =
            render(PROGRESSIVE_BLUR_H_SKSL, PROGRESSIVE_BLUR_V_SKSL) {
                uniform("startY", 64f)
                uniform("endY", 96f)
            }

        assertSharp(output, xs = 0 until SIZE, ys = 0 until 64)
        assertBlurred(output, xs = 24 until 104, ys = 96 until 104)
    }

    @Test
    fun horizontalShadersRender() {
        val output =
            render(PROGRESSIVE_BLUR_HORIZONTAL_H_SKSL, PROGRESSIVE_BLUR_HORIZONTAL_V_SKSL) {
                uniform("leftStartX", 0f)
                uniform("leftEndX", 0f)
                uniform("rightStartX", 64f)
                uniform("rightEndX", 96f)
            }

        assertSharp(output, xs = 0 until 64, ys = 0 until SIZE)
        assertBlurred(output, xs = 96 until 104, ys = 24 until 104)
    }

    @Test
    fun verticalShadersRender() {
        val output =
            render(PROGRESSIVE_BLUR_VERTICAL_H_SKSL, PROGRESSIVE_BLUR_VERTICAL_V_SKSL) { verticalEdges() }

        assertSharp(output, xs = 0 until SIZE, ys = 48 until 80)
        assertBlurred(output, xs = 24 until 104, ys = 24 until 32)
        assertBlurred(output, xs = 24 until 104, ys = 96 until 104)
    }

    // Only Android uses the faded variant; Skia compiling it is a proxy for, not a test of, AGSL on a device.
    @Test
    fun fadedVerticalShaderRenders() {
        val output =
            render(
                PROGRESSIVE_BLUR_VERTICAL_H_SKSL,
                PROGRESSIVE_BLUR_VERTICAL_V_FADED_SKSL,
                verticalPassOnly = {
                    uniform("fadeTopPx", 16f)
                    uniform("fadeBottomPx", 16f)
                },
            ) { verticalEdges() }

        assertSharp(output, xs = 0 until SIZE, ys = 48 until 80)
        for (x in 24 until 104) {
            assertTrue("top row is not faded", Color.getA(output.getColor(x, 0)) <= 16)
            assertTrue("bottom row is not faded", Color.getA(output.getColor(x, SIZE - 1)) <= 16)
        }
    }

    private fun RuntimeShaderBuilder.verticalEdges() {
        uniform("topStartY", 32f)
        uniform("topEndY", 48f)
        uniform("bottomStartY", 80f)
        uniform("bottomEndY", 96f)
    }

    private fun render(
        sourceH: String,
        sourceV: String,
        verticalPassOnly: RuntimeShaderBuilder.() -> Unit = {},
        edges: RuntimeShaderBuilder.() -> Unit,
    ): Bitmap {
        fun builder(source: String) =
            RuntimeShaderBuilder(RuntimeEffect.makeForShader(source)).apply {
                uniform("blurRadius", BLUR_RADIUS)
                uniform("crop", 0f, 0f, SIZE.toFloat(), SIZE.toFloat())
                edges()
            }

        val filterH = ImageFilter.makeRuntimeShader(builder(sourceH), arrayOf("content"), arrayOf(null))
        val filterV =
            ImageFilter.makeRuntimeShader(
                builder(sourceV).apply(verticalPassOnly),
                arrayOf("content"),
                arrayOf(filterH),
            )

        val surface = Surface.makeRasterN32Premul(SIZE, SIZE)
        surface.canvas.saveLayer(Rect.makeWH(SIZE.toFloat(), SIZE.toFloat()), Paint().apply { imageFilter = filterV })
        val cell = Paint()
        for (y in 0 until SIZE step 2) {
            for (x in 0 until SIZE step 2) {
                cell.color = checker(x, y)
                surface.canvas.drawRect(Rect.makeXYWH(x.toFloat(), y.toFloat(), 2f, 2f), cell)
            }
        }
        surface.canvas.restore()

        return Bitmap().apply {
            allocN32Pixels(SIZE, SIZE)
            assertTrue(surface.readPixels(this, 0, 0))
        }
    }

    private fun checker(
        x: Int,
        y: Int,
    ): Int = if ((x / 2 + y / 2) % 2 == 0) Color.WHITE else Color.BLACK

    private fun assertSharp(
        output: Bitmap,
        xs: IntRange,
        ys: IntRange,
    ) {
        for (y in ys) {
            for (x in xs) {
                assertEquals("pixel $x,$y changed", checker(x, y), output.getColor(x, y))
            }
        }
    }

    // Neighbouring cells differ by 255 in the source; a working blur flattens them and keeps the content opaque.
    private fun assertBlurred(
        output: Bitmap,
        xs: IntRange,
        ys: IntRange,
    ) {
        var difference = 0L
        var samples = 0
        for (y in ys) {
            for (x in xs) {
                val color = output.getColor(x, y)
                assertEquals("alpha at $x,$y", 255, Color.getA(color))
                difference += abs(Color.getR(color) - Color.getR(output.getColor(x + 2, y)))
                samples++
            }
        }
        val contrast = difference.toDouble() / samples
        println("contrast x=$xs y=$ys: $contrast")
        assertTrue("contrast $contrast in x=$xs y=$ys", contrast < 64.0)
    }
}
