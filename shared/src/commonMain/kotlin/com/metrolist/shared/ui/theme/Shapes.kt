/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Morph-safe so the expressive components that morph between theme shapes cannot reach negative corners.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
val MetrolistShapes =
    Shapes(
        extraSmall = RoundedCornerShape(16.dp),
        small = RoundedCornerShape(20.dp),
        medium = RoundedCornerShape(24.dp),
        large = RoundedCornerShape(28.dp),
        extraLarge = RoundedCornerShape(32.dp),
    ).run {
        copy(
            extraSmall = extraSmall.morphSafe(),
            small = small.morphSafe(),
            medium = medium.morphSafe(),
            large = large.morphSafe(),
            extraLarge = extraLarge.morphSafe(),
            largeIncreased = largeIncreased.morphSafe(),
            extraLargeIncreased = extraLargeIncreased.morphSafe(),
            extraExtraLarge = extraExtraLarge.morphSafe(),
        )
    }

private val EnhancedSmallThumbnailShape = RoundedCornerShape(8.dp)
private val EnhancedThumbnailShape = RoundedCornerShape(12.dp)
private val EnhancedAlbumArtShape = RoundedCornerShape(32.dp)

object ComponentShapes {
    val CardShape = RoundedCornerShape(20.dp)
    val BottomSheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val SmallThumbnailShape = EnhancedSmallThumbnailShape
    val ThumbnailShape = EnhancedThumbnailShape
    val AlbumArtShape = EnhancedAlbumArtShape
    val MenuExteriorShape = RoundedCornerShape(28.dp)
    val MenuGroupShape = RoundedCornerShape(20.dp)
    val MenuItemShape = RoundedCornerShape(8.dp)
    val SearchExteriorCornerRadius = 24.dp
    val SearchItemCornerRadius = 6.dp
}

fun gridCellShape(): RoundedCornerShape = EnhancedThumbnailShape

fun gridCellInset(): Dp = 4.dp
