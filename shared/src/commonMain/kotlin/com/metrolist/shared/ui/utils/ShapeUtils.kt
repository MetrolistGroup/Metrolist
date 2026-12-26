/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.settings.LocalIosSettingsStyle
import com.metrolist.shared.ui.settings.iosGroupShape
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

fun CornerBasedShape.top(): CornerBasedShape = copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))

@Composable
fun segmentedGroupShape(
    isFirst: Boolean,
    isLast: Boolean,
    pressed: Boolean,
    outer: Dp = 20.dp,
    inner: Dp = 5.dp,
): Shape {
    if (LocalIosSettingsStyle.current) return iosGroupShape(isFirst, isLast)
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val top by animateDpAsState(if (isFirst || pressed) outer else inner, spec, label = "segmentTop")
    val bottom by animateDpAsState(if (isLast || pressed) outer else inner, spec, label = "segmentBottom")
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val artistArtworkPolygons =
    listOf(
        MaterialShapes.Sunny,
        MaterialShapes.Cookie4Sided,
        MaterialShapes.Cookie6Sided,
        MaterialShapes.Cookie7Sided,
        MaterialShapes.Cookie9Sided,
        MaterialShapes.Cookie12Sided,
        MaterialShapes.Clover8Leaf,
        MaterialShapes.Puffy,
        MaterialShapes.Bun,
    )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val artistArtworkShapeCache = arrayOfNulls<Shape>(artistArtworkPolygons.size * 8)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun artistArtworkShape(seed: String): Shape {
    if (!Settings.shared.uiEnhancements) return CircleShape
    val hash = seed.hashCode() and Int.MAX_VALUE
    val polygonIndex = hash % artistArtworkPolygons.size
    val rotationStep = (hash / artistArtworkPolygons.size) % 8
    val cacheIndex = polygonIndex * 8 + rotationStep
    return artistArtworkShapeCache[cacheIndex] ?: run {
        val polygon = artistArtworkPolygons[polygonIndex]
        val sourcePath = polygon.toPath(startAngle = rotationStep * 45)
        FittedPolygonShape(Path().apply { addPath(sourcePath) }.settled()).also {
            artistArtworkShapeCache[cacheIndex] = it
        }
    }
}

// Material's toShape() returns one reused Path per shape; Skiko frees it under another layer sharing the shape (#1205).
private val polygonShapeLock = SynchronizedObject()
private val polygonShapeCache = mutableMapOf<Pair<RoundedPolygon, Int>, Shape>()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RoundedPolygon.toPolygonShape(startAngle: Int = 0): Shape {
    val key = this to startAngle
    synchronized(polygonShapeLock) { polygonShapeCache[key] }?.let { return it }
    val sourcePath = toPath(startAngle = startAngle)
    val shape = FittedPolygonShape(Path().apply { addPath(sourcePath) }.settled())
    synchronized(polygonShapeLock) {
        if (polygonShapeCache.size < 64) polygonShapeCache[key] = shape
    }
    return shape
}

// Desktop Skia syncs a mutated path lazily on first read; syncing here keeps two readers from closing its builder twice (#4956).
internal fun Path.settled(): Path = apply { getBounds() }

/** Rotation can expand polygon bounds past 0..1; fit the rotated bounds to avoid covering captions. */
internal class FittedPolygonShape(
    private val sourcePath: Path,
) : Shape {
    private val sourceBounds = sourcePath.getBounds()

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val path = Path().apply { addPath(sourcePath) }
        if (sourceBounds.width > 0f && sourceBounds.height > 0f && size.width > 0f && size.height > 0f) {
            val scale = minOf(size.width / sourceBounds.width, size.height / sourceBounds.height)
            path.translate(-sourceBounds.center)
            path.transform(Matrix().apply { scale(scale, scale) })
            path.translate(Offset(size.width / 2f, size.height / 2f))
        }
        return Outline.Generic(path.settled())
    }
}
