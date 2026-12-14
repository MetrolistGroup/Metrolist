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
import com.metrolist.shared.utils.OsUtil
import java.awt.event.MouseWheelEvent

// Distance of one wheel "line"; Windows sends scrollAmount lines per notch (3 by default).
private val WheelLineHeight = 36.dp

@Composable
internal fun desktopScrollConfig(): ProvidedValue<*> {
    val platformConfig = LocalScrollConfig.current
    val config = remember(platformConfig) { if (OsUtil.isWindows) FixedStepWheelScrollConfig(platformConfig) else platformConfig }
    return LocalScrollConfig provides config
}

// Foundation's Windows config scrolls a fraction of the container height per notch, so tall
// windows jump hundreds of pixels per notch. Use a fixed line height like browsers do instead.
internal class FixedStepWheelScrollConfig(
    private val platformConfig: ScrollConfig,
) : ScrollConfig by platformConfig {
    override fun Density.calculateMouseWheelScroll(
        event: PointerEvent,
        bounds: IntSize,
    ): Offset {
        val wheel = event.awtEventOrNull as? MouseWheelEvent
        if (event.type == PointerEventType.PanMove || wheel == null || wheel.scrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
            return with(platformConfig) { calculateMouseWheelScroll(event, bounds) }
        }
        val delta = event.changes.fold(Offset.Zero) { sum, change -> sum + change.scrollDelta }
        return delta * -(wheel.scrollAmount * WheelLineHeight.toPx())
    }
}
