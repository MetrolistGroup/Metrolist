/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)
@file:Suppress("FunctionName", "ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.ExpressiveSwitch
import com.metrolist.shared.ui.components.ReorderMenu
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.morphSafe
import com.metrolist.shared.widget.WidgetContent
import com.metrolist.shared.widget.WidgetControl
import com.metrolist.shared.widget.WidgetCorner
import com.metrolist.shared.widget.WidgetKind
import com.metrolist.shared.widget.WidgetLayout
import com.metrolist.shared.widget.canJoin
import com.metrolist.shared.widget.isJoined
import com.metrolist.shared.widget.moved
import com.metrolist.shared.widget.withControl
import com.metrolist.shared.widget.withJoin
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableColumn

/** A size the platform can place a widget at, in dp or points. */
data class WidgetPreviewSize(
    val id: String,
    val label: StringResource,
    val labelArguments: List<Any> = emptyList(),
    val width: Int,
    val height: Int,
)

/** Draws previews with the platform's own widget renderer, so they match the placed widgets. */
class WidgetPreviews(
    val sizes: (WidgetKind) -> List<WidgetPreviewSize>,
    val content: @Composable (WidgetKind, WidgetPreviewSize, Modifier) -> Unit,
)

private val WidgetKind.page: SettingsPageId
    get() =
        when (this) {
            WidgetKind.MUSIC -> SettingsPageId.WIDGET_MUSIC
            WidgetKind.MINI_PLAYER -> SettingsPageId.WIDGET_MINI_PLAYER
            WidgetKind.EXPRESSIVE -> SettingsPageId.WIDGET_EXPRESSIVE
            WidgetKind.TURNTABLE -> SettingsPageId.WIDGET_TURNTABLE
            WidgetKind.PLAYLISTS -> SettingsPageId.WIDGET_PLAYLISTS
        }

private val WidgetKind.title: StringResource
    get() =
        when (this) {
            WidgetKind.MUSIC -> Res.string.widget_music_player
            WidgetKind.MINI_PLAYER -> Res.string.appearance_mini_player
            WidgetKind.EXPRESSIVE -> Res.string.widget_expressive_player
            WidgetKind.TURNTABLE -> Res.string.widget_turntable
            WidgetKind.PLAYLISTS -> Res.string.playlists
        }

private val WidgetKind.summary: StringResource
    get() =
        when (this) {
            WidgetKind.MUSIC -> Res.string.widget_description
            WidgetKind.MINI_PLAYER -> Res.string.widget_mini_player_description
            WidgetKind.EXPRESSIVE -> Res.string.widget_expressive_description
            WidgetKind.TURNTABLE -> Res.string.turntable_widget_description
            WidgetKind.PLAYLISTS -> Res.string.widget_playlists_description
        }

private val WidgetKind.buttonsDescription: StringResource
    get() =
        when (this) {
            WidgetKind.EXPRESSIVE -> Res.string.widget_settings_expressive_description
            WidgetKind.TURNTABLE -> Res.string.widget_settings_corners_description
            else -> Res.string.widget_settings_buttons_description
        }

private fun WidgetKind.contentTitle(content: WidgetContent): StringResource =
    when (content) {
        WidgetContent.ARTWORK -> {
            Res.string.artwork
        }

        WidgetContent.ARTIST -> {
            Res.string.artist
        }

        WidgetContent.PROGRESS -> {
            if (this == WidgetKind.MINI_PLAYER) Res.string.mini_player_progress_overlay else Res.string.widget_content_progress
        }

        WidgetContent.TIMES -> {
            Res.string.widget_content_times
        }
    }

/** The detail that [content] is drawn on, which has to be visible first. */
private fun WidgetKind.contentParent(content: WidgetContent): WidgetContent? =
    when {
        content == WidgetContent.TIMES -> WidgetContent.PROGRESS
        content == WidgetContent.PROGRESS && this == WidgetKind.MINI_PLAYER -> WidgetContent.ARTWORK
        else -> null
    }

private val WidgetControl.title: StringResource
    get() =
        when (this) {
            WidgetControl.PLAY_PAUSE -> Res.string.play_pause
            WidgetControl.NEXT -> Res.string.next
            WidgetControl.PREVIOUS -> Res.string.previous
            WidgetControl.LIKE -> Res.string.action_like
            WidgetControl.SHUFFLE -> Res.string.shuffle
            WidgetControl.REPEAT -> Res.string.repeat
        }

private val WidgetControl.icon: ImageVector
    get() =
        when (this) {
            WidgetControl.PLAY_PAUSE -> MetrolistIcons.Rounded.PlayArrow
            WidgetControl.NEXT -> MetrolistIcons.Rounded.SkipNext
            WidgetControl.PREVIOUS -> MetrolistIcons.Rounded.SkipPrevious
            WidgetControl.LIKE -> MetrolistIcons.Rounded.FavoriteBorder
            WidgetControl.SHUFFLE -> MetrolistIcons.Rounded.Shuffle
            WidgetControl.REPEAT -> MetrolistIcons.Rounded.Repeat
        }

@Composable
internal fun SettingsUiRegistryBuilder.registerWidgetSettings(host: SharedSettingsHost) {
    val previews = host.widgetPreviews ?: return
    val settings = Settings.shared
    page(
        id = SettingsPageId.WIDGETS,
        title = stringResource(Res.string.settings_widgets),
        subtitle = stringResource(Res.string.settings_widgets_description),
        icon = MetrolistIcons.Outlined.Widgets,
        tone = SettingsTone.PURPLE,
    ) {
        group("widgets", "") {
            WidgetKind.entries.forEach { kind ->
                navigation(
                    id = kind.name,
                    title = stringResource(kind.title),
                    destination = kind.page,
                    description = stringResource(kind.summary),
                )
            }
        }
    }
    WidgetKind.entries.forEach { kind ->
        val layout = settings.widgetLayout(kind)
        page(
            id = kind.page,
            title = stringResource(kind.title),
            subtitle = stringResource(kind.summary),
            icon = MetrolistIcons.Outlined.Widgets,
            tone = SettingsTone.PURPLE,
            // The buttons sit in one custom row, so search needs their names.
            searchTerms = kind.controls.map { stringResource(it.title) },
            preview = { modifier -> WidgetPreviewPane(kind, previews, modifier) },
        ) {
            val resetTitle = stringResource(Res.string.widget_settings_reset)

            fun SettingsGroupRegistryBuilder.reset() =
                action(id = "reset", title = resetTitle, enabled = layout != kind.defaultLayout) {
                    settings.setWidgetLayout(kind, kind.defaultLayout)
                }
            group("buttons", stringResource(Res.string.widget_settings_buttons)) {
                custom(
                    id = "buttons",
                    title = stringResource(Res.string.widget_settings_buttons),
                    description = stringResource(kind.buttonsDescription),
                ) { onChanged -> WidgetButtonsSetting(kind, onChanged) }
                if (kind.contents.isEmpty()) reset()
            }
            if (kind.contents.isNotEmpty()) {
                group("content", stringResource(Res.string.widget_settings_content)) {
                    kind.contents.forEach { content ->
                        switch(
                            id = content.name,
                            title = stringResource(kind.contentTitle(content)),
                            checked = layout.shows(content),
                            enabled = kind.contentParent(content)?.let(layout::shows) != false,
                        ) { shown ->
                            val current = settings.widgetLayout(kind)
                            settings.setWidgetLayout(
                                kind,
                                current.copy(hidden = if (shown) current.hidden - content else current.hidden + content),
                            )
                        }
                    }
                    reset()
                }
            }
        }
    }
}

@Composable
private fun WidgetPreviewPane(
    kind: WidgetKind,
    previews: WidgetPreviews,
    modifier: Modifier,
) {
    val sizes = remember(kind, previews) { previews.sizes(kind) }
    var selectedId by rememberSaveable(kind) { mutableStateOf(sizes.firstOrNull()?.id) }
    val selected = sizes.firstOrNull { it.id == selectedId } ?: sizes.firstOrNull() ?: return
    val description = stringResource(Res.string.widget_preview_description, stringResource(kind.title))
    Surface(modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(Modifier.fillMaxSize().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clearAndSetSemantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                key(selected.id) { previews.content(kind, selected, Modifier.fillMaxSize()) }
            }
            if (sizes.size > 1) {
                Row(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                ) {
                    sizes.forEachIndexed { index, size ->
                        ToggleButton(
                            checked = size.id == selected.id,
                            onCheckedChange = { selectedId = size.id },
                            shapes =
                                when (index) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    sizes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                }.morphSafe(),
                            colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            modifier = Modifier.semantics { role = Role.RadioButton },
                        ) {
                            Text(stringResource(size.label, *size.labelArguments.toTypedArray()), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetButtonsSetting(
    kind: WidgetKind,
    onChanged: () -> Unit,
) {
    val settings = Settings.shared
    val haptics = rememberMetrolistHaptics()
    val layout = settings.widgetLayout(kind)
    val visible = layout.controls
    val hidden = kind.controls.filter { it !in visible }

    fun update(change: WidgetLayout.() -> WidgetLayout) {
        settings.setWidgetLayout(kind, settings.widgetLayout(kind).change())
        onChanged()
    }

    fun move(
        from: Int,
        to: Int,
        feedback: Boolean = true,
    ) {
        if (from == to) return
        if (feedback) haptics.perform(HapticEvent.DRAG_SNAP)
        update { moved(kind, from, to) }
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(kind.buttonsDescription),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        ReorderableColumn(
            list = visible,
            onSettle = { from, to -> move(from, to, feedback = false) },
            onMove = { haptics.perform(HapticEvent.DRAG_SNAP) },
            modifier = Modifier.fillMaxWidth(),
        ) { index, control, _ ->
            key(control) {
                ReorderableItem {
                    Column(Modifier.background(MaterialTheme.colorScheme.settingsRowContainerColor())) {
                        val joined = layout.isJoined(index)
                        if (!joined) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        WidgetControlRow(
                            control = control,
                            detail =
                                when {
                                    kind == WidgetKind.TURNTABLE -> cornerLabel(layout.groups.indexOfFirst { control in it })
                                    joined -> stringResource(Res.string.widget_settings_linked)
                                    else -> null
                                },
                            checked = true,
                            enabled = visible.size > 1,
                            onCheckedChange = { update { withControl(kind, control, false) } },
                            leading = {
                                ReorderMenu(
                                    onMoveUp = if (index > 0) ({ move(index, index - 1) }) else null,
                                    onMoveDown = if (index < visible.lastIndex) ({ move(index, index + 1) }) else null,
                                    onMoveToTop = if (index > 0) ({ move(index, 0) }) else null,
                                    onMoveToBottom = if (index < visible.lastIndex) ({ move(index, visible.lastIndex) }) else null,
                                    dragHandleModifier =
                                        Modifier
                                            .draggableHandle(onDragStarted = { haptics.perform(HapticEvent.DRAG_START) }),
                                )
                            },
                            trailing = {
                                if (index > 0) {
                                    FilledTonalIconToggleButton(
                                        checked = joined,
                                        onCheckedChange = { join -> update { withJoin(kind, index, join) } },
                                        enabled = layout.canJoin(kind, index),
                                        shapes = IconButtonDefaults.toggleableShapes(),
                                    ) {
                                        Icon(
                                            MetrolistIcons.Outlined.Link,
                                            stringResource(Res.string.widget_settings_link, stringResource(control.title)),
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        hidden.forEach { control ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            WidgetControlRow(
                control = control,
                detail = null,
                checked = false,
                enabled = visible.size < kind.maxControls,
                onCheckedChange = { update { withControl(kind, control, true) } },
                // Lines the icon up with the rows that have a drag handle.
                leading = { Box(Modifier.padding(horizontal = 24.dp)) },
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Text(
            stringResource(
                if (kind == WidgetKind.TURNTABLE) Res.string.widget_settings_corners_footer else Res.string.widget_settings_buttons_footer,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun WidgetControlRow(
    control: WidgetControl,
    detail: String?,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val title = stringResource(control.title)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading()
        Icon(control.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing()
        ExpressiveSwitch(
            checked = checked,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun cornerLabel(group: Int): String? {
    val leftToRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    val label =
        when (WidgetCorner.entries.getOrNull(group) ?: return null) {
            WidgetCorner.TOP_START -> if (leftToRight) Res.string.widget_corner_top_left else Res.string.widget_corner_top_right
            WidgetCorner.TOP_END -> if (leftToRight) Res.string.widget_corner_top_right else Res.string.widget_corner_top_left
            WidgetCorner.BOTTOM_START -> if (leftToRight) Res.string.widget_corner_bottom_left else Res.string.widget_corner_bottom_right
            WidgetCorner.BOTTOM_END -> if (leftToRight) Res.string.widget_corner_bottom_right else Res.string.widget_corner_bottom_left
        }
    return stringResource(label)
}
