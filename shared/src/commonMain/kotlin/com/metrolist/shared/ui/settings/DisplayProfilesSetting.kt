/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@file:Suppress("FunctionName")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.delete
import com.metrolist.shared.generated.resources.display_profiles_active
import com.metrolist.shared.generated.resources.display_profiles_catalog_unreadable
import com.metrolist.shared.generated.resources.display_profiles_delete_message
import com.metrolist.shared.generated.resources.display_profiles_delete_title
import com.metrolist.shared.generated.resources.display_profiles_description
import com.metrolist.shared.generated.resources.display_profiles_empty
import com.metrolist.shared.generated.resources.display_profiles_font_unavailable
import com.metrolist.shared.generated.resources.display_profiles_modified
import com.metrolist.shared.generated.resources.display_profiles_more_options
import com.metrolist.shared.generated.resources.display_profiles_name_label
import com.metrolist.shared.generated.resources.display_profiles_rename
import com.metrolist.shared.generated.resources.display_profiles_rename_title
import com.metrolist.shared.generated.resources.display_profiles_save_current
import com.metrolist.shared.generated.resources.display_profiles_save_failed
import com.metrolist.shared.generated.resources.display_profiles_save_title
import com.metrolist.shared.generated.resources.display_profiles_update_current
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.settings.DisplayProfile
import com.metrolist.shared.settings.DisplayProfiles
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DisplayProfilesSetting(
    modifier: Modifier = Modifier,
    onApplied: () -> Unit = {},
) {
    val settings = Settings.shared
    val catalogUnreadable = DisplayProfiles.isCatalogUnreadable(settings)
    val profiles = DisplayProfiles.profiles(settings)
    val activeId = settings.activeDisplayProfileId

    var showSaveDialog by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DisplayProfile?>(null) }
    var renameError by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<DisplayProfile?>(null) }
    var unavailableFontId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(Res.string.display_profiles_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        unavailableFontId?.let { fontId ->
            Text(
                text = stringResource(Res.string.display_profiles_font_unavailable, fontId),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (catalogUnreadable) {
            Text(
                text = stringResource(Res.string.display_profiles_catalog_unreadable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (profiles.isEmpty()) {
            Text(
                text = stringResource(Res.string.display_profiles_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                profiles.forEach { profile ->
                    val isActive = profile.id == activeId
                    val isModified = isActive && DisplayProfiles.isModified(profile, settings)
                    DisplayProfileRow(
                        profile = profile,
                        isActive = isActive,
                        isModified = isModified,
                        onApply = {
                            val result = DisplayProfiles.apply(profile, settings)
                            unavailableFontId = result.unavailableAndroidFontId
                            onApplied()
                        },
                        onUpdate = { DisplayProfiles.overwrite(profile.id, settings) },
                        onRename = {
                            renameError = false
                            renameTarget = profile
                        },
                        onDelete = { deleteTarget = profile },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            FilledTonalButton(
                onClick = {
                    saveError = false
                    showSaveDialog = true
                },
                shapes = ButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = MetrolistIcons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Text(stringResource(Res.string.display_profiles_save_current))
            }
        }
    }

    if (showSaveDialog) {
        DisplayProfileNameDialog(
            title = stringResource(Res.string.display_profiles_save_title),
            initialName = "",
            confirmLabel = stringResource(Res.string.save),
            errorMessage = if (saveError) stringResource(Res.string.display_profiles_save_failed) else null,
            onConfirm = { name ->
                if (DisplayProfiles.saveCurrent(name, settings) != null) {
                    saveError = false
                    showSaveDialog = false
                } else {
                    saveError = true
                }
            },
            onDismiss = {
                saveError = false
                showSaveDialog = false
            },
        )
    }

    renameTarget?.let { target ->
        DisplayProfileNameDialog(
            title = stringResource(Res.string.display_profiles_rename_title),
            initialName = target.name,
            confirmLabel = stringResource(Res.string.save),
            errorMessage = if (renameError) stringResource(Res.string.display_profiles_save_failed) else null,
            onConfirm = { newName ->
                if (DisplayProfiles.rename(target.id, newName, settings) != null) {
                    renameError = false
                    renameTarget = null
                } else {
                    renameError = true
                }
            },
            onDismiss = {
                renameError = false
                renameTarget = null
            },
        )
    }

    deleteTarget?.let { target ->
        SettingsConfirmDialog(
            title = stringResource(Res.string.display_profiles_delete_title),
            message = stringResource(Res.string.display_profiles_delete_message, target.name),
            confirmLabel = stringResource(Res.string.delete),
            onConfirm = { DisplayProfiles.delete(target.id, settings) },
            onDismiss = { deleteTarget = null },
        )
    }
}

@Composable
private fun DisplayProfileRow(
    profile: DisplayProfile,
    isActive: Boolean,
    isModified: Boolean,
    onApply: () -> Unit,
    onUpdate: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val containerColor =
        if (isActive) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        }
    val contentColor =
        if (isActive) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onApply)
                    .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isActive) {
                Icon(
                    imageVector = MetrolistIcons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isActive) {
                    Text(
                        text =
                            stringResource(
                                if (isModified) {
                                    Res.string.display_profiles_modified
                                } else {
                                    Res.string.display_profiles_active
                                },
                            ),
                        style = MaterialTheme.typography.labelSmall,
                        color =
                            if (isModified) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = MetrolistIcons.Filled.MoreVert,
                        contentDescription = stringResource(Res.string.display_profiles_more_options),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.display_profiles_update_current)) },
                        leadingIcon = { Icon(MetrolistIcons.Outlined.Refresh, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onUpdate()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.display_profiles_rename)) },
                        leadingIcon = { Icon(MetrolistIcons.Outlined.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.delete)) },
                        leadingIcon = { Icon(MetrolistIcons.Outlined.Delete, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DisplayProfileNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    errorMessage: String? = null,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val textFieldState = remember(initialName) { TextFieldState(initialName) }
    val trimmedName = textFieldState.text.toString().trim()

    SettingsDialogSurface(onDismiss) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmallEmphasized)
            OutlinedTextField(
                state = textFieldState,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(Res.string.display_profiles_name_label)) },
                isError = errorMessage != null,
                supportingText = errorMessage?.let { { Text(it) } },
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.cancel))
                }
                Button(
                    enabled = trimmedName.isNotEmpty(),
                    onClick = { onConfirm(trimmedName) },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(confirmLabel)
                }
            }
        }
    }
}
