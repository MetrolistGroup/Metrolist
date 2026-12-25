@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.sort_options
import com.metrolist.shared.generated.resources.top_period_all_time
import com.metrolist.shared.generated.resources.top_period_past_24_hours
import com.metrolist.shared.generated.resources.top_period_past_month
import com.metrolist.shared.generated.resources.top_period_past_week
import com.metrolist.shared.generated.resources.top_period_past_year
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.TopPlaylistPeriod
import org.jetbrains.compose.resources.stringResource

data class TopPlaylistOrderControlsText(
    val periodLabels: Map<TopPlaylistPeriod, String>,
    val sortOptions: String,
)

@Composable
fun topPlaylistOrderControlsText() =
    TopPlaylistOrderControlsText(
        periodLabels =
            mapOf(
                TopPlaylistPeriod.ALL_TIME to stringResource(Res.string.top_period_all_time),
                TopPlaylistPeriod.PAST_24_HOURS to stringResource(Res.string.top_period_past_24_hours),
                TopPlaylistPeriod.PAST_WEEK to stringResource(Res.string.top_period_past_week),
                TopPlaylistPeriod.PAST_MONTH to stringResource(Res.string.top_period_past_month),
                TopPlaylistPeriod.PAST_YEAR to stringResource(Res.string.top_period_past_year),
            ),
        sortOptions = stringResource(Res.string.sort_options),
    )

@Composable
fun TopPlaylistOrderControls(
    text: TopPlaylistOrderControlsText,
    period: TopPlaylistPeriod,
    sortDirection: SortDirection,
    onPeriodChange: (TopPlaylistPeriod) -> Unit,
    onSortDirectionChange: (SortDirection) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = SplitButtonDefaults.MediumContainerHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SortSplitButton(
            options = text.periodLabels.keys.toList(),
            selectedOption = period,
            optionLabel = { text.periodLabels.getValue(it) },
            onOptionSelected = onPeriodChange,
            direction = sortDirection,
            onDirectionChange = onSortDirectionChange,
            menuDescription = text.sortOptions,
            takesFocus = true,
        )
    }
}
