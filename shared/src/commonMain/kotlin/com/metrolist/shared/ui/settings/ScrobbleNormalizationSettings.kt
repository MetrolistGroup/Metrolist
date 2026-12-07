/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.scrobble.ScrobbleRegexFilters
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.PopupContent
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.ui.utils.desktopArrowScroll
import com.metrolist.shared.ui.utils.segmentedGroupShape
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SettingsPageRegistryBuilder.scrobbleNormalizationGroup(
    idPrefix: String,
    settings: Settings,
    enabled: Boolean,
) {
    val regexFilters = remember(settings.scrobbleRegexFiltersJson) { ScrobbleRegexFilters.load(settings.scrobbleRegexFiltersJson) }
    group(
        id = "${idPrefix}Normalization",
        title = stringResource(Res.string.scrobble_normalization),
        description = stringResource(Res.string.scrobble_normalization_description),
        enabled = enabled,
    ) {
        switch(
            id = "${idPrefix}UnlocalizedMetadata",
            title = stringResource(Res.string.scrobble_unlocalized_metadata),
            description = stringResource(Res.string.scrobble_unlocalized_metadata_description),
            checked = settings.scrobbleFetchUnlocalizedMetadata,
            enabled = enabled,
        ) { settings.scrobbleFetchUnlocalizedMetadata = it }
        switch(
            id = "${idPrefix}RegexFiltersEnabled",
            title = stringResource(Res.string.scrobble_regex_filters_enable),
            description = stringResource(Res.string.scrobble_regex_filters_enable_description),
            checked = settings.scrobbleRegexFiltersEnabled,
            enabled = enabled,
        ) { settings.scrobbleRegexFiltersEnabled = it }
        navigation(
            id = "${idPrefix}RegexFilters",
            title = stringResource(Res.string.scrobble_regex_filters),
            destination = SettingsPageId.SCROBBLE_REGEX_FILTERS,
            description = stringResource(Res.string.scrobble_regex_filters_description),
            valueLabel = pluralStringResource(Res.plurals.scrobble_regex_filter_count, regexFilters.size, regexFilters.size),
            enabled = enabled,
        )
        switch(
            id = "${idPrefix}UseMusicBrainz",
            title = stringResource(Res.string.scrobble_use_musicbrainz),
            description = stringResource(Res.string.scrobble_use_musicbrainz_description),
            checked = settings.scrobbleUseMusicBrainz,
            enabled = enabled,
        ) { settings.scrobbleUseMusicBrainz = it }
    }
}

@Composable
internal fun ScrobbleRegexFiltersPage() {
    val settings = Settings.shared
    val filters = remember(settings.scrobbleRegexFiltersJson) { ScrobbleRegexFilters.load(settings.scrobbleRegexFiltersJson) }
    val isDefault = remember(settings.scrobbleRegexFiltersJson) { ScrobbleRegexFilters.isDefault(settings.scrobbleRegexFiltersJson) }
    val bottomPadding = LocalSettingsPageBottomPadding.current
    val listState = rememberLazyListState()
    var editingIndex by remember { mutableStateOf<Int?>(null) } // -1 means adding a new filter
    var confirmReset by remember { mutableStateOf(false) }

    DragScrollableColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().desktopArrowScroll(listState),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + bottomPadding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "actions") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(onClick = { editingIndex = -1 }, shapes = ButtonDefaults.shapes()) {
                    Icon(MetrolistIcons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.scrobble_regex_add))
                }
                OutlinedButton(onClick = { confirmReset = true }, enabled = !isDefault, shapes = ButtonDefaults.shapes()) {
                    Icon(MetrolistIcons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.scrobble_regex_reset))
                }
            }
        }

        if (filters.isEmpty()) {
            item(key = "empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = segmentedGroupShape(isFirst = true, isLast = true, pressed = false),
                    color = MaterialTheme.colorScheme.settingsRowContainerColor(),
                ) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(Res.string.scrobble_regex_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(filters.size, key = { index -> "$index:${filters[index]}" }) { index ->
                val pattern = filters[index]
                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()
                val shape = segmentedGroupShape(isFirst = index == 0, isLast = index == filters.lastIndex, pressed = pressed)
                Surface(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .focusOutline(shape = shape)
                            .clickable(interactionSource = interactionSource, indication = null) { editingIndex = index },
                    shape = shape,
                    color = MaterialTheme.colorScheme.settingsRowContainerColor(pressed = pressed),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = pattern,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        IconButton(onClick = { editingIndex = index }, shapes = IconButtonDefaults.shapes()) {
                            Icon(MetrolistIcons.Outlined.Edit, contentDescription = stringResource(Res.string.edit))
                        }
                        IconButton(
                            onClick = { ScrobbleRegexFilters.save(filters.toMutableList().apply { removeAt(index) }, settings) },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(MetrolistIcons.Outlined.Delete, contentDescription = stringResource(Res.string.delete))
                        }
                    }
                }
            }
        }
    }

    PopupContent(editingIndex) { index ->
        val isEditing = index >= 0
        val patternState = remember(index) { TextFieldState(filters.getOrNull(index).orEmpty()) }
        val currentText = patternState.text.toString()
        val isInvalid = remember(currentText) { currentText.isNotEmpty() && !ScrobbleRegexFilters.isValidPattern(currentText) }
        AlertDialog(
            onDismissRequest = { editingIndex = null },
            title = { Text(stringResource(if (isEditing) Res.string.scrobble_regex_edit else Res.string.scrobble_regex_add)) },
            text = {
                OutlinedTextField(
                    state = patternState,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    label = { Text(stringResource(Res.string.scrobble_regex_pattern)) },
                    placeholder = { Text(ScrobbleRegexFilters.defaultFilters.first()) },
                    isError = isInvalid,
                    supportingText = if (isInvalid) ({ Text(stringResource(Res.string.scrobble_regex_invalid)) }) else null,
                    lineLimits = TextFieldLineLimits.SingleLine,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = currentText.isNotEmpty() && !isInvalid,
                    onClick = {
                        val updated = filters.toMutableList()
                        if (isEditing && index in updated.indices) updated[index] = currentText else updated.add(currentText)
                        ScrobbleRegexFilters.save(updated, settings)
                        editingIndex = null
                    },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(if (isEditing) Res.string.save else Res.string.add)) }
            },
            dismissButton = {
                TextButton(onClick = { editingIndex = null }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }

    if (confirmReset) {
        SettingsConfirmDialog(
            title = stringResource(Res.string.scrobble_regex_reset),
            message = stringResource(Res.string.scrobble_regex_reset_confirm),
            confirmLabel = stringResource(Res.string.reset),
            onConfirm = { ScrobbleRegexFilters.resetToDefaults(settings) },
            onDismiss = { confirmReset = false },
        )
    }
}
