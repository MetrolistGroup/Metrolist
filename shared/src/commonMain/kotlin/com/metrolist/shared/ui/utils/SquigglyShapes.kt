package com.metrolist.shared.ui.utils

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.graphics.shapes.RoundedPolygon
import com.metrolist.shared.settings.Settings

/** Whether the Pixel-style scalloped shapes and waves are on. Upstream code asks here, so the setting has one place to live. */
val squigglyShapesEnabled: Boolean
    get() = Settings.shared.squigglyShapes

/** This shape, or [plain] while squiggly shapes are off. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun RoundedPolygon.orPlain(plain: RoundedPolygon = MaterialShapes.Circle): RoundedPolygon = if (squigglyShapesEnabled) this else plain
