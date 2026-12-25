@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.model.CollectionSort
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.allowsReordering
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.ui.utils.carouselScroll

internal fun resolveCollectionFilterSort(
    sort: CollectionSort,
    availableSorts: Set<CollectionSort>,
): CollectionSort? =
    when {
        sort in availableSorts -> sort
        CollectionSort.NEWEST in availableSorts -> CollectionSort.NEWEST
        else -> availableSorts.firstOrNull()
    }

data class CollectionFilterBarText(
    val searchLabel: String,
    val sortLabels: Map<CollectionSort, String>,
    val sortOptions: String,
    val clear: String? = null,
    val reorder: String = "",
    val lock: String = reorder,
)

@Composable
fun CollectionFilterBar(
    text: CollectionFilterBarText,
    query: String,
    onQueryChange: (String) -> Unit,
    sort: CollectionSort,
    onSortChange: (CollectionSort) -> Unit,
    sortDirection: SortDirection,
    onSortDirectionChange: (SortDirection) -> Unit,
    onClear: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    showSearch: Boolean = true,
    reorderMode: Boolean = false,
    canReorder: Boolean = false,
    onReorderModeChange: (Boolean) -> Unit = {},
) {
    val filterScrollState = rememberScrollState()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showSearch) {
            InlineSearchField(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = text.searchLabel,
            )
        }
        val effectiveSort = resolveCollectionFilterSort(sort, text.sortLabels.keys)
        val controlsRowModifier =
            if (canReorder) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .carouselScroll(filterScrollState)
                    .horizontalScroll(filterScrollState)
            }
        Row(
            modifier = controlsRowModifier,
            horizontalArrangement = Arrangement.spacedBy(if (canReorder) 12.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SortSplitButton(
                options = text.sortLabels.keys.toList(),
                selectedOption = effectiveSort,
                optionLabel = { text.sortLabels[it].orEmpty() },
                onOptionSelected = onSortChange,
                direction = sortDirection,
                onDirectionChange = onSortDirectionChange,
                modifier = if (canReorder) Modifier.weight(1f) else Modifier,
                enabled = !reorderMode,
                directionEnabled = !reorderMode && effectiveSort?.allowsReordering() != true,
                menuDescription = text.sortOptions,
                trailingContainerHeight = SplitButtonDefaults.SmallContainerHeight,
            )
            if (canReorder) {
                ReorderToggleButton(
                    reorderMode = reorderMode,
                    canReorder = effectiveSort?.allowsReordering() == true,
                    onReorderModeChange = onReorderModeChange,
                    reorderLabel = text.reorder,
                    lockLabel = text.lock,
                )
            }
            if (onClear != null) {
                TextButton(onClick = onClear, modifier = Modifier.tvFocusHighlight(CircleShape), shapes = ButtonDefaults.shapes()) {
                    Text(
                        text = text.clear ?: "",
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
