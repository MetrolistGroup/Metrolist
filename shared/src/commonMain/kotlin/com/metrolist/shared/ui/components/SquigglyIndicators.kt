package com.metrolist.shared.ui.components

import com.metrolist.shared.ui.utils.squigglyShapesEnabled

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.material3.CircularWavyProgressIndicator as MaterialCircularWavyProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator as MaterialContainedLoadingIndicator
import androidx.compose.material3.LinearWavyProgressIndicator as MaterialLinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator as MaterialLoadingIndicator

// These share their names and parameters with Material's indicators, so an upstream file follows the squiggly shapes
// setting by changing only its import.

private val PlainIndicatorStroke = 3.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoadingIndicator(
    modifier: Modifier = Modifier,
    color: Color = LoadingIndicatorDefaults.indicatorColor,
) {
    if (squigglyShapesEnabled) {
        MaterialLoadingIndicator(modifier, color)
    } else {
        CircularProgressIndicator(modifier, color, strokeWidth = PlainIndicatorStroke)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SquigglyContainedLoadingIndicator(
    modifier: Modifier = Modifier,
    containerColor: Color = LoadingIndicatorDefaults.containedContainerColor,
    indicatorColor: Color = LoadingIndicatorDefaults.containedIndicatorColor,
) {
    if (squigglyShapesEnabled) {
        MaterialContainedLoadingIndicator(modifier, containerColor, indicatorColor)
    } else {
        PlainIndicatorContainer(modifier, containerColor) {
            CircularProgressIndicator(Modifier.size(PlainContainedIndicatorSize), indicatorColor, strokeWidth = PlainIndicatorStroke)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SquigglyContainedLoadingIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    containerColor: Color = LoadingIndicatorDefaults.containedContainerColor,
    indicatorColor: Color = LoadingIndicatorDefaults.containedIndicatorColor,
) {
    if (squigglyShapesEnabled) {
        MaterialContainedLoadingIndicator(progress, modifier, containerColor, indicatorColor)
    } else {
        PlainIndicatorContainer(modifier, containerColor) {
            CircularProgressIndicator(
                progress,
                Modifier.size(PlainContainedIndicatorSize),
                indicatorColor,
                strokeWidth = PlainIndicatorStroke,
                trackColor = Color.Transparent,
            )
        }
    }
}

private val PlainContainedIndicatorSize = 24.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlainIndicatorContainer(
    modifier: Modifier,
    color: Color,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .size(LoadingIndicatorDefaults.ContainerWidth, LoadingIndicatorDefaults.ContainerHeight)
            .background(color, CircleShape),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LinearWavyProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = WavyProgressIndicatorDefaults.indicatorColor,
    trackColor: Color = WavyProgressIndicatorDefaults.trackColor,
    stroke: Stroke = WavyProgressIndicatorDefaults.linearIndicatorStroke,
    trackStroke: Stroke = WavyProgressIndicatorDefaults.linearTrackStroke,
) {
    MaterialLinearWavyProgressIndicator(
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        stroke = stroke,
        trackStroke = trackStroke,
        amplitude = if (squigglyShapesEnabled) 1f else 0f,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LinearWavyProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = WavyProgressIndicatorDefaults.indicatorColor,
    trackColor: Color = WavyProgressIndicatorDefaults.trackColor,
    stroke: Stroke = WavyProgressIndicatorDefaults.linearIndicatorStroke,
    trackStroke: Stroke = WavyProgressIndicatorDefaults.linearTrackStroke,
) {
    MaterialLinearWavyProgressIndicator(
        progress = progress,
        modifier = modifier,
        color = color,
        trackColor = trackColor,
        stroke = stroke,
        trackStroke = trackStroke,
        amplitude = if (squigglyShapesEnabled) WavyProgressIndicatorDefaults.indicatorAmplitude else NoWave,
    )
}

private val NoWave: (Float) -> Float = { 0f }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CircularWavyProgressIndicator(modifier: Modifier = Modifier) {
    MaterialCircularWavyProgressIndicator(modifier = modifier, amplitude = if (squigglyShapesEnabled) 1f else 0f)
}

/** Material's pull-to-refresh indicator: the shape-shifting one, or the plain spinner while squiggly shapes are off. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PullToRefreshIndicator(
    state: PullToRefreshState,
    isRefreshing: Boolean,
    modifier: Modifier = Modifier,
) {
    if (squigglyShapesEnabled) {
        PullToRefreshDefaults.LoadingIndicator(state = state, isRefreshing = isRefreshing, modifier = modifier)
    } else {
        PullToRefreshDefaults.Indicator(state = state, isRefreshing = isRefreshing, modifier = modifier)
    }
}
