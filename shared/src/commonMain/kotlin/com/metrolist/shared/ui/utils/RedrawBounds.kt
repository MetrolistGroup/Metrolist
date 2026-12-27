package com.metrolist.shared.ui.utils

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Turns this element by [degrees] while repainting only the area it can cover.
 *
 * Compose layers report unbounded damage on Android, so a single turning cover otherwise repaints the whole window on
 * every step. Read the angle inside [degrees], not in composition, so a step changes the layer alone.
 */
fun Modifier.turn(degrees: () -> Float): Modifier = boundLayerRedraws().graphicsLayer { rotationZ = degrees() }

/** Limits the damage of layer changes inside this element to the square its content sweeps when it turns. */
internal expect fun Modifier.boundLayerRedraws(): Modifier
