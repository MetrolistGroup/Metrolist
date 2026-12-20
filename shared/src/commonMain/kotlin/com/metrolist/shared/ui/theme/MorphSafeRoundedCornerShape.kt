/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp

/**
 * Draws exactly like [RoundedCornerShape], but corners interpolated by a shape morph never go below zero.
 *
 * Material's expressive buttons, chips, menus and list items morph between their shapes with an underdamped spring,
 * and the morph extrapolates when the spring overshoots. Next to a corner of about 0 px, such as a 50% corner on a
 * component that is collapsing or not laid out yet, that produces a negative radius and
 * [CornerBasedShape.createOutline] throws. Material asks either end of a morph to interpolate, so one shape of this
 * type in a pair is enough.
 */
class MorphSafeRoundedCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {
    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): CornerBasedShape = MorphSafeRoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)

    // Same outline as RoundedCornerShape.
    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline =
        if (topStart + topEnd + bottomEnd + bottomStart == 0f) {
            Outline.Rectangle(size.toRect())
        } else {
            val ltr = layoutDirection == LayoutDirection.Ltr
            Outline.Rounded(
                RoundRect(
                    rect = size.toRect(),
                    topLeft = CornerRadius(if (ltr) topStart else topEnd),
                    topRight = CornerRadius(if (ltr) topEnd else topStart),
                    bottomRight = CornerRadius(if (ltr) bottomEnd else bottomStart),
                    bottomLeft = CornerRadius(if (ltr) bottomStart else bottomEnd),
                ),
            )
        }

    override fun lerp(
        other: Any?,
        t: Float,
    ): Any? {
        val stop: CornerBasedShape =
            when (other) {
                is MorphSafeRoundedCornerShape -> other

                is RoundedCornerShape -> other

                // RoundedCornerShape treats a rectangle as zero corners too.
                null, RectangleShape -> ZeroCorners

                else -> return null
            }
        return MorphSafeRoundedCornerShape(
            topStart = NonNegativeLerpCornerSize(topStart, stop.topStart, t),
            topEnd = NonNegativeLerpCornerSize(topEnd, stop.topEnd, t),
            bottomEnd = NonNegativeLerpCornerSize(bottomEnd, stop.bottomEnd, t),
            bottomStart = NonNegativeLerpCornerSize(bottomStart, stop.bottomStart, t),
        )
    }

    override fun equals(other: Any?): Boolean =
        this === other ||
            (
                other is MorphSafeRoundedCornerShape &&
                    topStart == other.topStart &&
                    topEnd == other.topEnd &&
                    bottomEnd == other.bottomEnd &&
                    bottomStart == other.bottomStart
            )

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return result
    }

    override fun toString(): String =
        "MorphSafeRoundedCornerShape(topStart = $topStart, topEnd = $topEnd, bottomEnd = $bottomEnd, " +
            "bottomStart = $bottomStart)"
}

private val ZeroCorners = RoundedCornerShape(0f)

private data class NonNegativeLerpCornerSize(
    val start: CornerSize,
    val stop: CornerSize,
    val fraction: Float,
) : CornerSize {
    override fun toPx(
        shapeSize: Size,
        density: Density,
    ): Float = lerp(start.toPx(shapeSize, density), stop.toPx(shapeSize, density), fraction).coerceAtLeast(0f)
}

/** This shape with morph-safe corners when it is a [RoundedCornerShape]; any other shape is returned unchanged. */
fun Shape.morphSafe(): Shape =
    if (this is RoundedCornerShape) MorphSafeRoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart) else this

/** As [morphSafe], keeping the [CornerBasedShape] type that Material's shape sets require. */
fun CornerBasedShape.morphSafe(): CornerBasedShape =
    if (this is RoundedCornerShape) MorphSafeRoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart) else this

/** Toggle button shapes that morph without negative corners, for shape sets Material builds outside the theme. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun ToggleButtonShapes.morphSafe(): ToggleButtonShapes =
    copy(shape = shape.morphSafe(), pressedShape = pressedShape.morphSafe(), checkedShape = checkedShape.morphSafe())
