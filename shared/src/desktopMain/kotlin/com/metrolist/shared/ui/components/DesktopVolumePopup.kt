@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalSlider
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.volume
import com.metrolist.shared.ui.theme.currentAppLocaleList
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import java.text.NumberFormat
import java.util.Locale

/**
 * Shows a volume slider popup while [anchor] is hovered or opened from the keyboard.
 *
 * [anchor] must apply the modifier it receives. Scrolling over the anchor or the popup changes volume
 * relative to [currentVolume], which callers can read live so fast wheel input accumulates.
 * Arrow keys open the popup; Enter and Space do too unless [activationKeysOpenPopup] is false.
 * Short windows such as the miniplayer can use a horizontal slider or a shorter [sliderLength],
 * because popups are drawn inside the window.
 */
@Composable
fun DesktopVolumePopupAnchor(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    vertical: Boolean = true,
    sliderLength: Dp = 200.dp,
    currentVolume: () -> Float = { volume },
    activationKeysOpenPopup: Boolean = true,
    onPopupVisibleChange: (Boolean) -> Unit = {},
    anchor: @Composable (Modifier) -> Unit,
) {
    val volumeLabel = stringResource(Res.string.volume)
    val volumeLocale = currentAppLocaleList()[0].toLanguageTag()
    val volumeFormat = remember(volumeLocale) { NumberFormat.getPercentInstance(Locale.forLanguageTag(volumeLocale)) }
    val anchorHover = remember { MutableInteractionSource() }
    val popupHover = remember { MutableInteractionSource() }
    val sliderInteraction = remember { MutableInteractionSource() }
    val hovered by anchorHover.collectIsHoveredAsState()
    val popupHovered by popupHover.collectIsHoveredAsState()
    val dragging by sliderInteraction.collectIsDraggedAsState()
    var keyboardVolume by remember { mutableStateOf(false) }
    var showVolume by remember { mutableStateOf(false) }
    LaunchedEffect(hovered, popupHovered, dragging) {
        delay(if (hovered || popupHovered || dragging) 200 else 300)
        showVolume = hovered || popupHovered || dragging
    }
    val popupVisible = showVolume || keyboardVolume
    val currentOnPopupVisibleChange by rememberUpdatedState(onPopupVisibleChange)
    LaunchedEffect(popupVisible) { currentOnPopupVisibleChange(popupVisible) }
    val sliderState = rememberSliderState(value = volume)
    sliderState.value = volume
    val volumeScrollModifier =
        Modifier.onPointerEvent(PointerEventType.Scroll) { event ->
            val delta =
                event.changes
                    .firstOrNull()
                    ?.scrollDelta
                    ?.y ?: 0f
            onVolumeChange((currentVolume() - delta * 0.05f).coerceIn(0f, 1f))
            event.changes.forEach { it.consume() }
        }

    Box(modifier) {
        anchor(
            Modifier
                .onPreviewKeyEvent { event ->
                    val opensPopup =
                        event.key == Key.DirectionUp ||
                            event.key == Key.DirectionDown ||
                            (activationKeysOpenPopup && (event.key == Key.Enter || event.key == Key.Spacebar))
                    if (opensPopup) {
                        if (event.type == KeyEventType.KeyDown) keyboardVolume = true
                        true
                    } else {
                        false
                    }
                }.hoverable(anchorHover)
                .then(volumeScrollModifier),
        )
        // Fade and scale like the app's other popups instead of appearing at once.
        PopupVisibility(visible = popupVisible) {
            Popup(
                popupPositionProvider = remember { VolumePopupPosition },
                onDismissRequest = {
                    showVolume = false
                    keyboardVolume = false
                },
                properties = PopupProperties(focusable = keyboardVolume),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(0.75f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier =
                        Modifier
                            .popupMotion()
                            .hoverable(popupHover)
                            // Keeps hover between the anchor and the popup on whichever side it opens.
                            .padding(vertical = 8.dp)
                            .then(volumeScrollModifier),
                ) {
                    val percentage: @Composable () -> Unit = {
                        Text(
                            text = volumeFormat.format(sliderState.value.toDouble()),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }
                    val sliderModifier = Modifier.semantics { contentDescription = volumeLabel }
                    if (vertical) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            percentage()
                            VerticalSlider(
                                state = sliderState,
                                onValueChange = onVolumeChange,
                                topToBottom = false,
                                interactionSource = sliderInteraction,
                                modifier = sliderModifier.height(sliderLength),
                                track = {
                                    SliderDefaults.Track(
                                        sliderState = it,
                                        trackCornerSize = Dp.Unspecified,
                                        modifier = Modifier.width(32.dp),
                                    )
                                },
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            percentage()
                            Slider(
                                state = sliderState,
                                onValueChange = onVolumeChange,
                                interactionSource = sliderInteraction,
                                modifier = sliderModifier.width(sliderLength).height(32.dp),
                                thumb = {
                                    SliderDefaults.Thumb(
                                        interactionSource = sliderInteraction,
                                        thumbSize = DpSize(4.dp, 32.dp),
                                    )
                                },
                                track = {
                                    SliderDefaults.Track(
                                        sliderState = it,
                                        trackCornerSize = Dp.Unspecified,
                                        modifier = Modifier.height(16.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private object VolumePopupPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val above = anchorBounds.top - popupContentSize.height
        val fitsBelow = anchorBounds.bottom + popupContentSize.height <= windowSize.height
        return IntOffset(
            (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2).coerceIn(
                0,
                (windowSize.width - popupContentSize.width).coerceAtLeast(0),
            ),
            // Open above the anchor unless it sits too close to the top of the window.
            if (above < 0 && fitsBelow) anchorBounds.bottom else above.coerceAtLeast(0),
        )
    }
}
