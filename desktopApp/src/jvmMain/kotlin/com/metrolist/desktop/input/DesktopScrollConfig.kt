@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.metrolist.desktop.input

import androidx.compose.foundation.gestures.LocalScrollConfig
import androidx.compose.foundation.gestures.ScrollConfig
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.remember
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.shared.ui.utils.LocalSmoothWheelStep
import com.metrolist.shared.ui.utils.WheelStep
import com.metrolist.shared.ui.utils.isSmoothWheelClaimed
import com.metrolist.shared.utils.OsUtil
import java.awt.event.MouseWheelEvent
import kotlin.math.abs
import kotlin.math.roundToInt

// Chromium's Windows wheel line (ui/events/blink/web_input_event_builders_win.cc): 100 dp per 3 lines.
private val WINDOWS_WHEEL_LINE_HEIGHT = (100f / 3f).dp

// High-resolution wheels report eighths of a notch. A touchpad reports arbitrary fractions.
private const val WHEEL_NOTCH_PARTS = 8
private const val ROTATION_TOLERANCE = 0.001

// A touchpad gesture reports at frame rate, so a longer gap starts a new gesture.
private const val TOUCHPAD_GAP_MS = 150L

/** Provides the wheel distances and the wheel detection that smoothWheelScroll and Foundation share. */
@Composable
internal fun desktopWheelScrolling(): Array<ProvidedValue<*>> {
    val platformConfig = LocalScrollConfig.current
    val config =
        remember(platformConfig) {
            val waylandSource = if (WaylandScale.isNativeWaylandActive()) GtkScrollSource.install() else null
            DesktopWheelScrollConfig(platformConfig, TouchpadDetector(waylandSource))
        }
    return arrayOf(LocalScrollConfig provides config, LocalSmoothWheelStep provides config)
}

private class DesktopWheelScrollConfig(
    private val platformConfig: ScrollConfig,
    private val touchpad: TouchpadDetector,
) : ScrollConfig by platformConfig,
    WheelStep {
    // Page scrolling and pan gestures keep Foundation's handling.
    private val PointerEvent.lineWheelEvent: MouseWheelEvent?
        get() =
            (awtEventOrNull as? MouseWheelEvent)?.takeIf {
                type != PointerEventType.PanMove && it.scrollType == MouseWheelEvent.WHEEL_UNIT_SCROLL
            }

    override fun Density.wheelPixels(
        event: PointerEvent,
        bounds: IntSize,
    ): Offset? {
        val wheel = event.lineWheelEvent ?: return null
        return if (touchpad.isTouchpad(wheel)) null else -scrollDistance(event, wheel, bounds)
    }

    override fun Density.calculateMouseWheelScroll(
        event: PointerEvent,
        bounds: IntSize,
    ): Offset {
        // A smoothWheelScroll container animates this event itself; Foundation must not scroll as well.
        if (isSmoothWheelClaimed(event, bounds)) return Offset.Zero
        return scrollDistance(event, event.lineWheelEvent, bounds)
    }

    override fun isPreciseWheelScroll(event: PointerEvent): Boolean = event.lineWheelEvent?.let(touchpad::isTouchpad) ?: false

    // Foundation's Windows config scrolls a fraction of the container height per notch, so tall
    // windows jump hundreds of pixels per notch. Use a fixed line height like browsers do instead.
    private fun Density.scrollDistance(
        event: PointerEvent,
        wheel: MouseWheelEvent?,
        bounds: IntSize,
    ): Offset {
        if (wheel == null || !OsUtil.isWindows) return platformConfig.platformWheelScroll(this, event, bounds)
        val delta = event.changes.fold(Offset.Zero) { sum, change -> sum + change.scrollDelta }
        return delta * -(wheel.scrollAmount * WINDOWS_WHEEL_LINE_HEIGHT.toPx())
    }
}

// Keep the wrapper out of scope so Kotlin cannot resolve the call back to its override.
private fun ScrollConfig.platformWheelScroll(
    density: Density,
    event: PointerEvent,
    bounds: IntSize,
): Offset = density.calculateMouseWheelScroll(event, bounds)

/**
 * Tells touchpad scrolling, which already moves in small steps and may carry its own momentum, from a mouse wheel.
 * GTK names the device. AWT does not, so there the reported rotation decides.
 */
internal class TouchpadDetector(
    private val gtkSource: GtkScrollSource?,
    private val isMac: Boolean = OsUtil.isMac,
) {
    private var lastEvent: MouseWheelEvent? = null
    private var lastResult = false
    private var touchpadUntil = Long.MIN_VALUE

    /** Several containers ask about the same event, so the answer is kept until the next one. */
    fun isTouchpad(event: MouseWheelEvent): Boolean {
        if (event !== lastEvent) {
            lastEvent = event
            lastResult = gtkSource?.isTouchpad() ?: isTouchpadRotation(event)
        }
        return lastResult
    }

    private fun isTouchpadRotation(event: MouseWheelEvent): Boolean {
        val rotation = event.preciseWheelRotation
        val touchpadStep =
            if (isMac) {
                // CPlatformResponder rounds each mouse wheel delta on its own and never to zero, but accumulates touchpad deltas.
                // AWT negates the rounded AppKit delta, so ties round the other way here.
                val rounded = -(-rotation).roundToInt()
                if (rounded == 0) rotation != 0.0 && event.wheelRotation == 0 else event.wheelRotation != rounded
            } else {
                val parts = rotation * WHEEL_NOTCH_PARTS
                abs(parts - parts.roundToInt()) > ROTATION_TOLERANCE
            }
        // One step of a gesture can look like a wheel notch by chance.
        if (touchpadStep || event.`when` < touchpadUntil) {
            touchpadUntil = event.`when` + TOUCHPAD_GAP_MS
            return true
        }
        return false
    }
}
