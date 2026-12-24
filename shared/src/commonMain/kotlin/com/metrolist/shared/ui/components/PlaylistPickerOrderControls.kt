@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.library_sort_updated
import com.metrolist.shared.generated.resources.manual
import com.metrolist.shared.generated.resources.playlist_picker_library_order
import com.metrolist.shared.generated.resources.songs
import com.metrolist.shared.generated.resources.sort_by_create_date
import com.metrolist.shared.generated.resources.sort_by_name
import com.metrolist.shared.generated.resources.sort_options
import com.metrolist.shared.model.PlaylistPickerSort
import com.metrolist.shared.settings.Settings
import org.jetbrains.compose.resources.stringResource

@Composable
fun PlaylistPickerOrderControls(modifier: Modifier = Modifier) {
    val sort = Settings.shared.playlistPickerSort
    val labels =
        mapOf(
            PlaylistPickerSort.LIBRARY to stringResource(Res.string.playlist_picker_library_order),
            PlaylistPickerSort.MANUAL to stringResource(Res.string.manual),
            PlaylistPickerSort.NAME to stringResource(Res.string.sort_by_name),
            PlaylistPickerSort.CREATE_DATE to stringResource(Res.string.sort_by_create_date),
            PlaylistPickerSort.LAST_UPDATED to stringResource(Res.string.library_sort_updated),
            PlaylistPickerSort.SONG_COUNT to stringResource(Res.string.songs),
        )
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = SplitButtonDefaults.MediumContainerHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SortSplitButton(
            options = labels.keys.toList(),
            selectedOption = sort,
            optionLabel = { labels.getValue(it) },
            onOptionSelected = { Settings.shared.playlistPickerSort = it },
            direction = Settings.shared.playlistPickerSortDirection,
            onDirectionChange = { Settings.shared.playlistPickerSortDirection = it },
            directionEnabled = sort != PlaylistPickerSort.LIBRARY && sort != PlaylistPickerSort.MANUAL,
            menuDescription = stringResource(Res.string.sort_options),
            takesFocus = true,
        )
    }
}
