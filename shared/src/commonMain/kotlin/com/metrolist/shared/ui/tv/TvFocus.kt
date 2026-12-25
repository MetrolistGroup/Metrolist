package com.metrolist.shared.ui.tv

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.carousel.CarouselItemDrawInfo
import androidx.compose.material3.carousel.CarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.theme.contrastRatio
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Marks the focused control for keyboards and remotes.
 *
 * On TV, Material controls and clickables already draw a focus ring through their indication, so only focus targets
 * without one, or whose ring needs another shape, set [outlined].
 */
@Composable
fun Modifier.tvFocusHighlight(
    shape: Shape = RoundedCornerShape(12.dp),
    scale: Float = 1f,
    bringIntoView: Boolean = true,
    borderWidth: Dp = 3.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    outlined: Boolean = false,
): Modifier {
    if (!LocalIsTv.current) return focusOutline(shape, color, borderWidth)

    var isFocused by remember { mutableStateOf(false) }
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()

    return this
        .then(if (bringIntoView) Modifier.bringIntoViewRequester(bringIntoViewRequester) else Modifier)
        .onFocusChanged { state ->
            isFocused = state.isFocused
            if (state.isFocused && bringIntoView) {
                scope.launch { bringIntoViewRequester.bringIntoView() }
            }
        }.zIndex(if (isFocused) 1f else 0f)
        .scale(if (isFocused) scale else 1f)
        .then(if (outlined) Modifier.focusOutline(shape, color, borderWidth).clip(shape) else Modifier)
}

/** Scrolls a carousel item that takes focus while masked at the edge, so it and its focus ring show in full. */
@Composable
fun Modifier.tvCarouselItem(
    state: CarouselState,
    index: Int,
    info: CarouselItemDrawInfo,
): Modifier {
    if (!LocalIsTv.current) return this
    val scope = rememberCoroutineScope()
    return onFocusChanged {
        if (it.hasFocus && info.size < info.maxSize - 1f) scope.launch { state.animateScrollToItem(index) }
    }
}

/** Scrolls all of a header into view when a button inside it takes focus, so its artwork and title show with the button. */
@Composable
fun Modifier.tvRevealWhole(): Modifier = if (LocalIsTv.current) this then RevealWholeElement else this

private data object RevealWholeElement : ModifierNodeElement<RevealWholeNode>() {
    override fun create() = RevealWholeNode()

    override fun update(node: RevealWholeNode) = Unit
}

private class RevealWholeNode :
    Modifier.Node(),
    BringIntoViewModifierNode {
    override suspend fun bringIntoView(
        childCoordinates: LayoutCoordinates,
        boundsProvider: () -> Rect?,
    ) = bringIntoView()
}

/** Requests focus once the target is composed and laid out, giving up after a second. */
suspend fun FocusRequester.requestFocusWhenReady(): Boolean = retryFocus { requestFocus() }

/** Returns focus to the child remembered by [FocusRequester.saveFocusedChild] once it is composed again. */
suspend fun FocusRequester.restoreFocusWhenReady(): Boolean = retryFocus { restoreFocusedChild() }

private suspend fun retryFocus(focus: () -> Boolean): Boolean =
    withTimeoutOrNull(1.seconds) {
        do {
            withFrameNanos { }
        } while (!runCatching(focus).getOrDefault(false))
        true
    } ?: false

@Composable
fun RequestTvFocus(
    focusRequester: FocusRequester,
    enabled: Boolean = true,
) {
    val isTv = LocalIsTv.current
    var focusRequested by remember(isTv, focusRequester) { mutableStateOf(false) }
    LaunchedEffect(isTv, enabled, focusRequester) {
        if (isTv && enabled && !focusRequested) {
            withFrameNanos { }
            focusRequested = runCatching { focusRequester.requestFocus() }.getOrDefault(false)
        }
    }
}

/** Keeps a card's caption clear of the focus ring, which is drawn inside the card's edges. */
@Composable
fun Modifier.tvCaptionInset(): Modifier = if (LocalIsTv.current) padding(horizontal = 8.dp) else this

/** Lets a scroll container hand focus back to the item that last had it, so Back returns to the opened item. */
@Composable
fun Modifier.tvFocusRestorer(): Modifier = if (LocalIsTv.current) focusRestorer() else this

/**
 * Lets the D-pad reach the buttons inside a clickable row. Focus search skips the children of the focused item, so
 * without this the row's own menu button is out of reach. Goes before the row's clickable.
 */
@Composable
fun Modifier.tvRowActions(): Modifier {
    if (!LocalIsTv.current) return this
    val focusManager = LocalFocusManager.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val inwardKey = if (isLtr) Key.DirectionRight else Key.DirectionLeft
    val outwardKey = if (isLtr) Key.DirectionLeft else Key.DirectionRight
    val outward = if (isLtr) FocusDirection.Left else FocusDirection.Right
    var rowFocused by remember { mutableStateOf(false) }
    return onFocusChanged { rowFocused = it.isFocused }
        .onKeyEvent { event ->
            when {
                event.type != KeyEventType.KeyDown -> {
                    false
                }

                // A held OK repeats after the long press. Unhandled, it would move focus into the row's buttons.
                event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                    rowFocused
                }

                event.key == inwardKey -> {
                    rowFocused && focusManager.moveFocus(FocusDirection.Enter)
                }

                event.key == outwardKey -> {
                    !rowFocused && (focusManager.moveFocus(outward) || focusManager.moveFocus(FocusDirection.Exit))
                }

                else -> {
                    false
                }
            }
        }
        // The first button steps back to its row, not to whatever is beside the row.
        .focusProperties { onExit = { if (requestedFocusDirection == outward) cancelFocusChange() } }
}

/**
 * Moves Up from a floating button to the list it floats over. Focus search only considers what is entirely above the
 * button, so it would skip the list for the navigation rail or the top bar.
 */
@Composable
fun Modifier.tvFloatingButton(): Modifier {
    if (!LocalIsTv.current) return this
    val focusManager = LocalFocusManager.current
    return onKeyEvent { event ->
        event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && focusManager.moveFocus(FocusDirection.Previous)
    }
}

/** Fills the background of a focused text link: a line of text has no room for a focus ring. */
fun Modifier.tvLinkHighlight(
    focused: Boolean,
    color: Color,
): Modifier =
    drawBehind {
        if (focused) {
            val outset = 3.dp.toPx()
            drawRoundRect(
                color,
                topLeft = Offset(-outset, 0f),
                size = Size(size.width + outset * 2, size.height),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )
        }
    }

/** A text color that reads on top of [highlight], the fill of [tvLinkHighlight]. */
@Composable
fun tvLinkContentColor(highlight: Color): Color {
    val colors = MaterialTheme.colorScheme
    return if (contrastRatio(highlight, colors.surface) > contrastRatio(highlight, colors.onSurface)) colors.surface else colors.onSurface
}

/** Makes text selectable, except on TV, where selecting needs a pointer and the container is an invisible remote stop. */
@Composable
fun PointerSelectionContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (LocalIsTv.current) Box(modifier) { content() } else SelectionContainer(modifier, content)
}

/** Makes scrollable text one remote stop: the D-pad scrolls it, then moves focus on once it reaches an edge. */
@Composable
fun Modifier.tvScrollFocus(
    vertical: ScrollState,
    horizontal: ScrollState? = null,
    shape: Shape = RoundedCornerShape(12.dp),
    scrollStep: Dp = 180.dp,
): Modifier {
    if (!LocalIsTv.current) return this
    val scope = rememberCoroutineScope()
    var isFocused by remember { mutableStateOf(false) }
    val scrollStepPx = with(LocalDensity.current) { scrollStep.toPx() }
    return tvFocusHighlight(shape = shape, bringIntoView = false, outlined = true)
        .onFocusChanged { isFocused = it.isFocused }
        .onPreviewKeyEvent { event ->
            if (!isFocused || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val (scrollState, delta) =
                when (event.key) {
                    Key.DirectionDown -> vertical to scrollStepPx
                    Key.DirectionUp -> vertical to -scrollStepPx
                    Key.DirectionRight -> horizontal to scrollStepPx
                    Key.DirectionLeft -> horizontal to -scrollStepPx
                    else -> return@onPreviewKeyEvent false
                }
            if (scrollState == null) return@onPreviewKeyEvent false
            val target = (scrollState.value + delta).toInt().coerceIn(0, scrollState.maxValue)
            if (target == scrollState.value) return@onPreviewKeyEvent false
            scope.launch { scrollState.animateScrollTo(target) }
            true
        }.focusable()
}
