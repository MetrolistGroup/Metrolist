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
    var swipeEdge by remember { mutableIntStateOf(NavigationEvent.EDGE_LEFT) }
    var leaving by remember { mutableStateOf<Any?>(null) }
    val settleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(targetState, previousState, gesture, finishBack, motion.enabled) {
        try {
            when {
                gesture != null && backEnabled && !completing && motion.enabled -> {
                    val event = gesture.latestEvent
                    leaving = targetState
                    if (event.swipeEdge != NavigationEvent.EDGE_NONE) swipeEdge = event.swipeEdge
                    backProgress.snapTo(event.progress)
                    // predictiveBackShape draws the gesture; the seek only composes the previous page behind it.
                    state.seekTo(0f, previousState)
                }

                finishBack != null && finishBack.first == targetState -> {
                    if (motion.enabled) state.animateTo(finishBack.second) else state.snapTo(finishBack.second)
                    backProgress.snapTo(0f)
                    leaving = null
                    onBack()
                }

                motion.enabled -> {
                    // A cancelled gesture keeps the previous page behind until the page is full size again.
                    backProgress.animateTo(0f, settleSpec)
                    leaving = null
                    state.animateTo(targetState)
                }

                else -> {
                    backProgress.snapTo(0f)
                    leaving = null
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
            if (gesture != null) {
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
                    if (destination == leaving) {
                        Modifier.predictiveBackShape(scrim, pageColor, { backProgress.value }, { swipeEdge })
                    } else {
                        Modifier
                    },
                ).blockInput(!settled || gesture != null || completing),
        ) { content(destination) }
    }
}
