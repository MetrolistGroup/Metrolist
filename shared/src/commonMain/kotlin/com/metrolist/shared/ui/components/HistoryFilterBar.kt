@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.model.HistorySortMode
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.ui.theme.MdSpacing

data class HistoryFilterBarText(
    val searchLabel: String,
    val sortLabels: Map<HistorySortMode, String>,
    val sortOptions: String,
)

@Composable
fun HistoryFilterBar(
    text: HistoryFilterBarText,
    query: String,
    onQueryChange: (String) -> Unit,
    sort: HistorySortMode,
    onSortChange: (HistorySortMode) -> Unit,
    sortDirection: SortDirection,
    onSortDirectionChange: (SortDirection) -> Unit,
    selectionActions: (@Composable () -> Unit)? = null,
    showSearch: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MdSpacing.xs),
    ) {
        if (showSearch) {
            InlineSearchField(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = text.searchLabel,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SortSplitButton(
                    options = HistorySortMode.entries,
                    selectedOption = sort,
                    optionLabel = { text.sortLabels.getValue(it) },
                    onOptionSelected = onSortChange,
                    direction = sortDirection,
                    onDirectionChange = onSortDirectionChange,
                    trailingContainerHeight = SplitButtonDefaults.SmallContainerHeight,
                )
                selectionActions?.invoke()
            }
        }
    }
}
