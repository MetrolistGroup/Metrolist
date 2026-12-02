/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.metrolist.android.utils.AppIcon
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_icon_legacy_tab
import com.metrolist.shared.generated.resources.app_icon_v2_tab
import com.metrolist.shared.generated.resources.appearance_app_icon
import com.metrolist.shared.generated.resources.apply
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.ui.components.Dialog
import org.jetbrains.compose.resources.stringResource

/**
 * Modal dialog for selecting an app icon with a top preview
 * and New / Legacy icon tabs.
 */
@Composable
fun AppIconSelectorDialog(
    currentIcon: AppIcon,
    onDismiss: () -> Unit,
    onApply: (AppIcon) -> Unit,
) {
    var selectedIcon by remember(currentIcon) { mutableStateOf(currentIcon) }
    var selectedTab by remember(currentIcon) { mutableIntStateOf(if (currentIcon.isLegacy) 1 else 0) }

    val newIcons = remember { AppIcon.entries.filter { !it.isLegacy } }
    val legacyIcons = remember { AppIcon.entries.filter { it.isLegacy } }
    val displayedIcons = if (selectedTab == 0) newIcons else legacyIcons

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
            ) {
                Text(
                    text = stringResource(Res.string.appearance_app_icon),
                    style = MaterialTheme.typography.headlineSmall,
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Top Preview Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AppIconPreview(
                            icon = selectedIcon,
                            modifier =
                                Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(20.dp)),
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = stringResource(selectedIcon.labelRes),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // New / Legacy Tabs
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text(stringResource(Res.string.app_icon_v2_tab)) },
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(stringResource(Res.string.app_icon_legacy_tab)) },
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 4-Column Icon Grid
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .weight(1f, fill = false)
                            .selectableGroup(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(displayedIcons, key = { it.name }) { icon ->
                        val isSelected = icon == selectedIcon
                        Column(
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = { selectedIcon = icon },
                                    )
                                    .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(54.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(
                                                    width = 2.5.dp,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    shape = RoundedCornerShape(14.dp),
                                                )
                                            } else {
                                                Modifier
                                            },
                                        ),
                            ) {
                                AppIconPreview(
                                    icon = icon,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(icon.labelRes),
                                style = MaterialTheme.typography.labelSmall,
                                color =
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(Res.string.cancel))
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                    Button(onClick = { onApply(selectedIcon) }) {
                        Text(stringResource(Res.string.apply))
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIconPreview(
    icon: AppIcon,
    modifier: Modifier = Modifier,
) {
    val foregroundScale =
        if (icon == AppIcon.ORIGINAL || icon == AppIcon.GRADIENT) {
            1.35f
        } else {
            1f
        }
    Box(modifier = modifier) {
        icon.previewBackgroundRes?.let { background ->
            Image(
                painter = painterResource(background),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
            )
        }
        Image(
            painter = painterResource(icon.previewRes),
            contentDescription = null,
            modifier = Modifier.matchParentSize().scale(foregroundScale),
        )
    }
}
