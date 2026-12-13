package com.metrolist.shared.ui.components.images

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Alignment

/**
 * Metrolist Clean: intentionally suppress all remote and cached artwork.
 * Keep the original call signature so every screen can reuse its layout safely.
 */
@Composable
fun AsyncImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    shape: Shape? = null,
    error: Painter? = null,
    previewUrl: String? = null,
    saturation: Float = 1f,
) {
    Box(modifier = if (shape != null) modifier.clip(shape) else modifier)
}
