package com.metrolist.shared.ui.navigation

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationEventState

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalNavSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

class NavOverlayCoordinates {
    var coordinates: LayoutCoordinates? = null
    var contentCoordinates: LayoutCoordinates? = null

    val radii = mutableStateMapOf<String, Dp>()
}

val LocalNavOverlayCoordinates = staticCompositionLocalOf<NavOverlayCoordinates?> { null }

val LocalNavVisibilityScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

@Immutable
class NavigationMotion internal constructor(
    private val scheme: MotionScheme,
    val enabled: Boolean = true,
) {
    internal val effectsSpec = scheme.fastEffectsSpec<Float>()
    internal val spatialSpec = scheme.fastSpatialSpec<Float>()

    val popupEnter: EnterTransition
        get() = if (enabled) fadeIn(effectsSpec) + scaleIn(spatialSpec, initialScale = 0.8f) else EnterTransition.None
    val popupExit: ExitTransition
        get() = if (enabled) fadeOut(effectsSpec) else ExitTransition.None

    fun transition(
        pattern: NavigationPattern = NavigationPattern.Default,
        isPop: Boolean = false,
        origin: TransformOrigin = TransformOrigin.Center,
    ): ContentTransform =
        if (enabled) {
            val spatial =
                if (pattern ==
                    NavigationPattern.Expressive
                ) {
                    MotionScheme.expressive().defaultSpatialSpec<Float>()
                } else {
                    spatialSpec
                }
            val enterScale = if (pattern == NavigationPattern.Expressive && !isPop) 0.8f else 0.96f
            val exitScale = if (pattern == NavigationPattern.Expressive && isPop) 0.8f else 0.96f
            val pivot = if (pattern == NavigationPattern.Expressive) origin else TransformOrigin.Center
            (scaleIn(spatial, initialScale = enterScale, transformOrigin = pivot) + fadeIn(effectsSpec))
                .togetherWith(scaleOut(spatial, targetScale = exitScale, transformOrigin = pivot) + fadeOut(effectsSpec))
        } else {
            EnterTransition.None togetherWith ExitTransition.None
        }

    // predictiveBackExit draws the gesture; completion hands off to the regular pop transition.
    fun predictiveBackTransition(): ContentTransform = EnterTransition.None togetherWith ExitTransition.None
}

// Values from AOSP's DefaultCrossActivityBackAnimation, the system Back motion between activities.
private const val PREDICTIVE_BACK_MIN_SCALE = 0.9f
private const val PREDICTIVE_BACK_SCRIM_ALPHA_DARK = 0.8f
private const val PREDICTIVE_BACK_SCRIM_ALPHA_LIGHT = 0.2f
private val PredictiveBackEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)
private val PredictiveBackCornerRadius = 32.dp
private val PredictiveBackEdgeMargin = 8.dp
private val PredictiveBackEnteringOffset = 96.dp

/**
 * Draws a page through a predictive Back gesture like system cross-activity Back: the leaving page shrinks
 * and rounds over a scrim, and the page it returns to shrinks in from the left behind it.
 */
@Composable
fun Modifier.predictiveBackExit(
    visibility: AnimatedVisibilityScope,
    back: NavigationEventState<*>?,
): Modifier {
    val transition = visibility.transition
    val event = (back?.transitionState as? NavigationEventTransitionState.InProgress)?.latestEvent
    val leaving = event != null && transition.currentState == EnterExitState.Visible
    // NavDisplay defers the returning page's target, so it stays PreEnter during the gesture.
    val entering = event != null && !leaving
    val progress = remember { Animatable(0f) }
    var swipeEdge by remember { mutableIntStateOf(NavigationEvent.EDGE_LEFT) }
    var isEntering by remember { mutableStateOf(false) }
    val settleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(leaving, entering, event, transition.targetState) {
        when {
            (leaving || entering) && event != null -> {
                isEntering = entering
                if (event.swipeEdge != NavigationEvent.EDGE_NONE) swipeEdge = event.swipeEdge
                progress.snapTo(event.progress)
            }

            // Committed: keep the shrunken page while the pop transition fades it out.
            transition.targetState == EnterExitState.PostExit -> {
                Unit
            }

            else -> {
                progress.animateTo(0f, settleSpec)
            }
        }
    }
    return predictiveBackShape(
        MaterialTheme.colorScheme.scrim,
        MaterialTheme.colorScheme.background,
        { progress.value },
        { swipeEdge },
        { isEntering },
    )
}

/**
 * Draws a page at predictive Back [progress]. The leaving page dims the page behind it with a scrim;
 * the [entering] page is the one Back returns to.
 */
internal fun Modifier.predictiveBackShape(
    scrim: Color,
    pageColor: Color,
    progress: () -> Float,
    swipeEdge: () -> Int,
    entering: () -> Boolean = { false },
): Modifier {
    val scrimAlpha = if (pageColor.luminance() < 0.5f) PREDICTIVE_BACK_SCRIM_ALPHA_DARK else PREDICTIVE_BACK_SCRIM_ALPHA_LIGHT
    return drawBehind {
        val p = progress()
        if (p > 0f && !entering()) drawRect(scrim, alpha = scrimAlpha * PredictiveBackEasing.transform(p))
    }.graphicsLayer {
        val raw = progress()
        if (raw <= 0f) return@graphicsLayer
        val p = PredictiveBackEasing.transform(raw)
        scaleX = lerp(1f, PREDICTIVE_BACK_MIN_SCALE, p)
        scaleY = scaleX
        translationX =
            when {
                entering() -> -PredictiveBackEnteringOffset.toPx() * p

                // A right-edge swipe shrinks the page in place; otherwise it also slides toward the right edge.
                swipeEdge() == NavigationEvent.EDGE_RIGHT -> 0f

                else -> (size.width * (1f - PREDICTIVE_BACK_MIN_SCALE) / 2f - PredictiveBackEdgeMargin.toPx()).coerceAtLeast(0f) * p
            }
        // Constant like the system's window corner radius; a full-size page meets the display corners.
        shape = RoundedCornerShape(PredictiveBackCornerRadius)
        clip = true
    }.drawBehind {
        // Pages with transparent scaffolds would otherwise show the page behind through them.
        if (progress() > 0f) drawRect(pageColor)
    }
}

@Composable
fun rememberNavigationMotion(): NavigationMotion {
    val scheme = MaterialTheme.motionScheme
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    return remember(scheme, scale) { NavigationMotion(scheme, scale > 0f) }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun NavSharedTransitionLayout(
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable () -> Unit,
) {
    val parent = LocalNavSharedTransitionScope.current
    val parentOverlay = LocalNavOverlayCoordinates.current
    if (parent != null) {
        Box(modifier.onPlaced { parentOverlay?.contentCoordinates = it }, contentAlignment = contentAlignment) { content() }
        return
    }
    val overlay = remember { NavOverlayCoordinates() }
    SharedTransitionLayout(modifier) {
        CompositionLocalProvider(
            LocalNavSharedTransitionScope provides this,
            LocalNavOverlayCoordinates provides overlay,
        ) {
            Box(
                Modifier.fillMaxSize().resetPopupSource(LocalNavigationContainerState.current).onPlaced { overlay.coordinates = it },
                contentAlignment = contentAlignment,
            ) { content() }
        }
    }
}

@Composable
fun NavigationTransition(
    route: Screen,
    content: @Composable (Screen) -> Unit,
) {
    val savedState = rememberSaveableStateHolder()
    val containers = LocalNavigationContainerState.current
    val navigator = LocalNavigator.current
    NavSharedTransitionLayout {
        PredictiveNavigationContent(
            targetState = route,
            previousState = navigator.previousRoute ?: route,
            backEnabled = navigator.canGoBack,
            onBack = { navigator.goBack() },
            modifier = Modifier.fillMaxSize(),
            isPop = containers?.change?.isPop == true,
            pattern = { source, destination -> containers?.pagePattern(source, destination) ?: navigationPattern(source, destination) },
            origin = { containers?.pageOrigin(it) ?: TransformOrigin.Center },
        ) { destination ->
            NavigationDestination(destination, this) {
                savedState.SaveableStateProvider(destination.toString()) { content(destination) }
            }
        }
    }
}

@Composable
fun NavigationContentProvider(
    vararg values: ProvidedValue<*>,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(*values) { NavSharedTransitionLayout(content = content) }
}
