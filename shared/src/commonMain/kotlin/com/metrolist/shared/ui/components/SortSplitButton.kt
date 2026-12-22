@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.playlist_direction_ascending
import com.metrolist.shared.generated.resources.playlist_direction_descending
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.ExpressiveSelectionMenu
import com.metrolist.shared.ui.menu.trackPressPosition
import com.metrolist.shared.ui.tv.tvFocusHighlight
import org.jetbrains.compose.resources.stringResource

private val LeadingShape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 4.dp, bottomEnd = 4.dp)
private val TrailingShape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 24.dp, bottomEnd = 24.dp)

/** Sort picker: the label opens a menu of [options], the arrow flips [direction]. */
@Composable
internal fun <T> SortSplitButton(
    options: List<T>,
    selectedOption: T?,
    optionLabel: @Composable (T) -> String,
    onOptionSelected: (T) -> Unit,
    direction: SortDirection,
    onDirectionChange: (SortDirection) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    directionEnabled: Boolean = enabled,
    menuDescription: String? = null,
    trailingContainerHeight: Dp = SplitButtonDefaults.MediumContainerHeight,
    takesFocus: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(IntOffset.Zero) }
    val leadingFocusRequester = remember { FocusRequester() }
    val trailingFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val ascending = direction == SortDirection.ASCENDING

    fun takeFocus(requester: FocusRequester) {
        // Touch-mode buttons reject focus; release the search field in that case.
        if (takesFocus && !requester.requestFocus()) focusManager.clearFocus()
    }

    Box(modifier.trackPressPosition { menuOffset = it.round() }) {
        SplitButtonLayout(
            leadingButton = {
                SplitButtonDefaults.TonalLeadingButton(
                    onClick = {
                        takeFocus(leadingFocusRequester)
                        expanded = true
                    },
                    enabled = enabled,
                    modifier =
                        Modifier
                            .focusRequester(leadingFocusRequester)
                            .tvFocusHighlight(LeadingShape)
                            .menuAnchorSemantics(expanded)
                            .then(
                                if (menuDescription != null) {
                                    Modifier.semantics { contentDescription = menuDescription }
                                } else {
                                    Modifier
                                },
                            ),
                ) {
                    Text(
                        text = selectedOption?.let { optionLabel(it) }.orEmpty(),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            trailingButton = {
                SplitButtonDefaults.TrailingButton(
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    elevation = ButtonDefaults.filledTonalButtonElevation(),
                    onClick = {
                        takeFocus(trailingFocusRequester)
                        onDirectionChange(if (ascending) SortDirection.DESCENDING else SortDirection.ASCENDING)
                    },
                    enabled = directionEnabled,
                    modifier =
                        Modifier
                            .focusRequester(trailingFocusRequester)
                            .tvFocusHighlight(TrailingShape)
                            .clip(TrailingShape),
                    shapes = SplitButtonDefaults.trailingButtonShapesFor(trailingContainerHeight),
                ) {
                    val rotation by animateFloatAsState(
                        targetValue = if (ascending) 180f else 0f,
                        label = "Sort direction arrow",
                    )
                    Icon(
                        imageVector = MetrolistIcons.Outlined.KeyboardArrowDown,
                        contentDescription =
                            stringResource(
                                if (ascending) Res.string.playlist_direction_descending else Res.string.playlist_direction_ascending,
                            ),
                        modifier =
                            Modifier
                                .size(SplitButtonDefaults.TrailingIconSize)
                                .graphicsLayer { rotationZ = rotation },
                    )
                }
            },
        )
        ExpressiveSelectionMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            anchorOffset = menuOffset,
            options = options,
            selectedOption = selectedOption,
            optionLabel = optionLabel,
            onOptionSelected = onOptionSelected,
        )
    }
}

@Composable
internal fun ReorderToggleButton(
    reorderMode: Boolean,
    canReorder: Boolean,
    onReorderModeChange: (Boolean) -> Unit,
    reorderLabel: String,
    lockLabel: String,
) {
    val colors = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = { onReorderModeChange(!reorderMode) },
        enabled = reorderMode || canReorder,
        modifier = Modifier.tvFocusHighlight(CircleShape).semantics { selected = reorderMode },
        colors =
            ButtonDefaults.filledTonalButtonColors(
                containerColor = if (reorderMode) colors.secondary else colors.secondaryContainer,
                contentColor = if (reorderMode) colors.onSecondary else colors.onSecondaryContainer,
            ),
        shapes = ButtonDefaults.shapes(),
    ) {
        Text(if (reorderMode) lockLabel else reorderLabel, maxLines = 1, softWrap = false)
    }
}
