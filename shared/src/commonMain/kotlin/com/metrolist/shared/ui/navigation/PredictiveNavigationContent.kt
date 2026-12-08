package com.metrolist.shared.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.navigationevent.compose.NavigationBackHandler as EventBackHandler

@Composable
fun <T> PredictiveNavigationContent(
    targetState: T,
    previousState: T,
    backEnabled: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    isPop: Boolean = false,
    pattern: (T, T) -> NavigationPattern = { _, _ -> NavigationPattern.Default },
    origin: (T) -> TransformOrigin = { TransformOrigin.Center },
    pageColor: Color = MaterialTheme.colorScheme.background,
    content: @Composable AnimatedVisibilityScope.(T) -> Unit,
) {
    val motion = rememberNavigationMotion()
    val state = remember { SeekableTransitionState(targetState) }
    val transition = rememberTransition(state, label = "nestedNavigation")
    val back = rememberNavigationEventState(NavigationEventInfo.None)
    var completion by remember { mutableStateOf<Pair<T, T>?>(null) }
    val completing = completion != null
    val gesture = back.transitionState as? NavigationEventTransitionState.InProgress
    EventBackHandler(
        state = back,
        isBackEnabled = backEnabled || completing,
        onBackCompleted = { if (!completing) completion = targetState to previousState },
    )
    val finishBack = completion
    val backProgress = remember { Animatable(0f) }
    val enterProgress = remember { Animatable(0f) }
    var swipeEdge by remember { mutableIntStateOf(NavigationEvent.EDGE_LEFT) }
    var leaving by remember { mutableStateOf<Any?>(null) }
    var entering by remember { mutableStateOf<Any?>(null) }
    val settleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(targetState, previousState, gesture, finishBack, motion.enabled) {
        try {
            when {
                gesture != null && backEnabled && !completing && motion.enabled -> {
                    val event = gesture.latestEvent
                    leaving = targetState
                    entering = previousState
                    if (event.swipeEdge != NavigationEvent.EDGE_NONE) swipeEdge = event.swipeEdge
                    backProgress.snapTo(event.progress)
                    enterProgress.snapTo(event.progress)
                    // predictiveBackShape draws the gesture; the seek only composes the previous page behind it.
                    state.seekTo(0f, previousState)
                }

                finishBack != null && finishBack.first == targetState -> {
                    if (motion.enabled) {
                        coroutineScope {
                            launch { enterProgress.animateTo(0f, settleSpec) }
                            state.animateTo(finishBack.second)
                        }
                    } else {
                        state.snapTo(finishBack.second)
                    }
                    backProgress.snapTo(0f)
                    enterProgress.snapTo(0f)
                    leaving = null
                    entering = null
                    onBack()
                }

                motion.enabled -> {
                    // A cancelled gesture keeps the previous page behind until the page is full size again.
                    coroutineScope {
                        launch { enterProgress.animateTo(0f, settleSpec) }
                        backProgress.animateTo(0f, settleSpec)
                    }
                    leaving = null
                    entering = null
                    state.animateTo(targetState)
                }

                else -> {
                    backProgress.snapTo(0f)
                    enterProgress.snapTo(0f)
                    leaving = null
                    entering = null
                    state.snapTo(targetState)
                }
            }
        } finally {
            if (finishBack != null && completion === finishBack) completion = null
        }
    }
    val scrim = MaterialTheme.colorScheme.scrim
    transition.AnimatedContent(
        modifier = modifier,
        transitionSpec = {
            // After a gesture the previous page is already on screen, so only the leaving page fades.
            if (gesture != null || (finishBack != null && leaving != null)) {
                ContentTransform(EnterTransition.None, fadeOut(motion.effectsSpec), targetContentZIndex = -1f, sizeTransform = null)
            } else {
                val pop = finishBack != null || isPop
                val source = if (pop) targetState else initialState
                val destination = if (pop) initialState else targetState
                motion.transition(pattern(source, destination), pop, origin(destination)) using null
            }
        },
    ) { destination ->
        val settled = this.transition.acceptsInput(EnterExitState.Visible)
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    when (destination) {
                        leaving -> Modifier.predictiveBackShape(scrim, pageColor, { backProgress.value }, { swipeEdge })
                        entering -> Modifier.predictiveBackShape(scrim, pageColor, { enterProgress.value }, { swipeEdge }, { true })
                        else -> Modifier
                    },
                ).blockInput(!settled || gesture != null || completing),
        ) { content(destination) }
    }
}
