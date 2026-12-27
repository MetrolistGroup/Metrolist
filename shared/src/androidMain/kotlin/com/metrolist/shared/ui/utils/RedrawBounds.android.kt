package com.metrolist.shared.ui.utils

import android.graphics.RenderNode
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import kotlin.math.ceil

/** A square turned by 45 degrees reaches this share of its side past its own bounds. */
private const val TURN_OVERHANG = 0.21f

internal actual fun Modifier.boundLayerRedraws(): Modifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) then(RedrawBoundsElement) else this

@RequiresApi(Build.VERSION_CODES.Q)
private data object RedrawBoundsElement : ModifierNodeElement<RedrawBoundsNode>() {
    override fun create() = RedrawBoundsNode()

    override fun update(node: RedrawBoundsNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "boundLayerRedraws"
    }
}

/**
 * Compose clips its layers through an outline, which HWUI ignores when it accumulates damage. Only a [RenderNode] that
 * clips to its bounds, the platform default, cuts the damage of the layers drawn into it.
 */
@RequiresApi(Build.VERSION_CODES.Q)
private class RedrawBoundsNode :
    Modifier.Node(),
    DrawModifierNode {
    private val renderNode = RenderNode("LayerRedrawBounds")

    override fun ContentDrawScope.draw() {
        val target = drawContext.canvas.nativeCanvas
        // Software canvases, such as screenshots into a bitmap, cannot draw render nodes.
        if (!target.isHardwareAccelerated) {
            drawContent()
            return
        }
        val content = this
        val pad = ceil(size.maxDimension * TURN_OVERHANG).toInt()
        renderNode.setPosition(-pad, -pad, ceil(size.width).toInt() + pad, ceil(size.height).toInt() + pad)
        val recording = renderNode.beginRecording()
        try {
            recording.translate(pad.toFloat(), pad.toFloat())
            draw(this, layoutDirection, Canvas(recording), size, drawContext.graphicsLayer) { content.drawContent() }
        } finally {
            renderNode.endRecording()
        }
        target.drawRenderNode(renderNode)
    }

    override fun onDetach() {
        renderNode.discardDisplayList()
    }
}
