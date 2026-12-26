package com.metrolist.shared.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** Fills the space behind a swiped row. The color and icon grow stronger once releasing would run the action. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SwipeActionBackground(
    icon: ImageVector,
    contentDescription: String,
    alignment: Alignment,
    isThresholdReached: Boolean,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    val backgroundColor by animateColorAsState(
        targetValue = if (isThresholdReached) containerColor else containerColor.copy(alpha = 0.5f),
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "swipeBackgroundColor",
    )
    val iconColor by animateColorAsState(
        targetValue = if (isThresholdReached) contentColor else contentColor.copy(alpha = 0.7f),
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "swipeIconColor",
    )
    val iconScaleState =
        animateFloatAsState(
            targetValue = if (isThresholdReached) 1.2f else 0.9f,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "swipeIconScale",
        )
    Box(
        modifier = modifier.background(backgroundColor).padding(horizontal = 20.dp),
        contentAlignment = alignment,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconColor,
            modifier =
                Modifier.graphicsLayer {
                    val scale = iconScaleState.value
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}
