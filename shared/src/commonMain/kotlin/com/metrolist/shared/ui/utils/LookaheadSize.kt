package com.metrolist.shared.ui.utils

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.approachLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrain

/**
 * Measures the content at its lookahead size in the approach pass.
 *
 * Material 3 `ButtonGroup` measures its overflow indicator and trailing items only when the
 * available width calls for them. If the approach constraints differ from the lookahead ones, it
 * places children that were never measured in lookahead, which crashes inside a `LookaheadScope`.
 */
fun Modifier.measureAtLookaheadSize(): Modifier =
    approachLayout(isMeasurementApproachInProgress = { false }) { measurable, constraints ->
        val placeable = measurable.measure(Constraints.fixed(lookaheadSize.width, lookaheadSize.height))
        val size = constraints.constrain(lookaheadSize)
        layout(size.width, size.height) { placeable.place(0, 0) }
    }
