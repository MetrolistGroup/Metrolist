package com.metrolist.shared.ui.player

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import com.metrolist.shared.utils.formatDuration

/** The underlying Text keeps real playback semantics. Only its painted digits travel. */
@Composable
fun AutomixTime(
    text: String,
    motion: AutomixMotion?,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    duration: Boolean = false,
    combined: Boolean = false,
) {
    val display =
        if (motion == null || motion.isComplete) {
            modifier
        } else {
            val measurer = rememberTextMeasurer()
            val elapsedSecond by remember(motion) {
                derivedStateOf(structuralEqualityPolicy()) {
                    val pressed = motion.pressedFraction ?: motion.dragFraction
                    if (pressed != null) {
                        (pressed.toDouble() * motion.transition.outgoingDurationMs).toLong() / 1000
                    } else {
                        motion.progress?.positionMs?.div(1000)
                    }
                }
            }
            val totalSecond by remember(motion) { derivedStateOf(structuralEqualityPolicy()) { motion.progress?.durationMs?.div(1000) } }
            modifier.drawWithCache {
                val label =
                    when {
                        combined -> {
                            elapsedSecond?.let {
                                val total = totalSecond ?: motion.transition.outgoingDurationMs / 1000
                                "${formatDuration(it * 1000)} /\u00a0${formatDuration(total * 1000)}"
                            }
                        }

                        duration -> {
                            totalSecond?.let { formatDuration(it * 1000) }
                        }

                        else -> {
                            elapsedSecond?.let { formatDuration(it * 1000) }
                        }
                    }
                val layout = label?.let { measurer.measure(it, style = style, maxLines = 1, softWrap = false) }
                onDrawWithContent {
                    if (layout == null) {
                        drawContent()
                    } else {
                        val remaining = size.width - layout.size.width
                        val x =
                            when {
                                textAlign == TextAlign.Center -> remaining / 2f
                                duration != (layoutDirection == LayoutDirection.Rtl) -> remaining
                                else -> 0f
                            }
                        drawText(layout, color, Offset(x, (size.height - layout.size.height) / 2f))
                    }
                }
            }
        }
    Text(text = text, style = style, color = color, modifier = display, textAlign = textAlign)
}
