/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:Suppress("FunctionName", "ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isLive
import com.metrolist.shared.settings.MiniPlayerBackground
import com.metrolist.shared.settings.MiniPlayerButton
import com.metrolist.shared.settings.MiniPlayerLayout
import com.metrolist.shared.settings.MiniPlayerType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.layout
import com.metrolist.shared.settings.miniPlayerBackground
import com.metrolist.shared.settings.miniPlayerButtons
import com.metrolist.shared.settings.setMiniPlayerBackground
import com.metrolist.shared.settings.setMiniPlayerButtons
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.ExpressiveSwitch
import com.metrolist.shared.ui.components.MiniPlayer
import com.metrolist.shared.ui.components.MiniPlayerControls
import com.metrolist.shared.ui.components.ReorderMenu
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.utils.ContentBlurAvailability
import com.metrolist.shared.ui.utils.LocalContentBackdrop
import com.metrolist.shared.ui.utils.contentBackdropSource
import com.metrolist.shared.ui.utils.rememberContentBackdrop
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableColumn
import kotlin.math.roundToInt

private val MiniPlayerPreviewMaxHeight = 200.dp
private val PreviewCoverSize = 72.dp
private val PreviewCoverSpacing = 12.dp

/** Space the settings page leaves on each side of the preview. */
private val PreviewPageMargin = 16.dp
private const val SAMPLE_PROGRESS = 0.4f

private val previewCovers =
    listOf(
        Res.drawable.library_cover_liked,
        Res.drawable.library_cover_top100,
        Res.drawable.library_cover_downloaded,
        Res.drawable.library_cover_podcasts,
        Res.drawable.library_cover_uploaded,
        Res.drawable.library_cover_cached,
        Res.drawable.library_cover_episodes_for_later,
    )

private val MiniPlayerButton.title: StringResource
    get() =
        when (this) {
            MiniPlayerButton.PREVIOUS -> Res.string.previous
            MiniPlayerButton.PLAY_PAUSE -> Res.string.play_pause
            MiniPlayerButton.NEXT -> Res.string.next
            MiniPlayerButton.PLAYLIST -> Res.string.add_to_playlist
            MiniPlayerButton.SUBSCRIBE -> Res.string.mini_player_subscribe_artist
            MiniPlayerButton.LIKE -> Res.string.action_like
        }

private val MiniPlayerButton.icon: ImageVector
    get() =
        when (this) {
            MiniPlayerButton.PREVIOUS -> MetrolistIcons.Rounded.SkipPrevious
            MiniPlayerButton.PLAY_PAUSE -> MetrolistIcons.Rounded.PlayArrow
            MiniPlayerButton.NEXT -> MetrolistIcons.Rounded.SkipNext
            MiniPlayerButton.PLAYLIST -> MetrolistIcons.AutoMirrored.Outlined.PlaylistAdd
            MiniPlayerButton.SUBSCRIBE -> MetrolistIcons.Filled.PersonAdd
            MiniPlayerButton.LIKE -> MetrolistIcons.Outlined.FavoriteBorder
        }

private val MiniPlayerLayout.buttonsDescription: StringResource
    get() =
        when (this) {
            MiniPlayerLayout.MODERN -> Res.string.mini_player_buttons_modern_description
            MiniPlayerLayout.WIDE -> Res.string.mini_player_buttons_wide_description
            else -> Res.string.mini_player_buttons_description
        }

@Composable
internal fun SettingsUiRegistryBuilder.registerMiniPlayerSettings(
    host: SharedSettingsHost,
    blurAvailability: ContentBlurAvailability,
) {
    if (SettingsPageId.MINI_PLAYER_STYLE !in host.availablePages) return
    val settings = Settings.shared
    val type = settings.miniPlayerType
    val layout = if (host.usesWideMiniPlayer && type == MiniPlayerType.VINTAGE) MiniPlayerLayout.WIDE else type.layout
    val typeChoices =
        listOf(
            SettingsChoice(MiniPlayerType.EXPRESSIVE.name, stringResource(Res.string.player_type_expressive)),
            SettingsChoice(MiniPlayerType.MODERN.name, stringResource(Res.string.player_type_modern)),
            SettingsChoice(MiniPlayerType.VINTAGE.name, stringResource(Res.string.player_type_vintage)),
        )
    val backgroundChoices =
        listOf(
            SettingsChoice(MiniPlayerBackground.DEFAULT.name, stringResource(Res.string.themed)),
            SettingsChoice(MiniPlayerBackground.BLURRED_ARTWORK.name, stringResource(Res.string.blurred_artwork)),
            SettingsChoice(MiniPlayerBackground.GRADIENT.name, stringResource(Res.string.gradient)),
            SettingsChoice(MiniPlayerBackground.SOLID_BLACK.name, stringResource(Res.string.solid_black)),
        )
    val background = settings.miniPlayerBackground(type)
    page(
        id = SettingsPageId.MINI_PLAYER_STYLE,
        title = stringResource(Res.string.appearance_mini_player),
        subtitle = stringResource(Res.string.settings_mini_player_overview),
        icon = MetrolistIcons.Outlined.PlayArrow,
        tone = SettingsTone.ROSE,
        // The buttons share one custom row, so search needs their names.
        searchTerms = layout.choices.map { stringResource(it.title) },
        preview = { modifier -> MiniPlayerPreviewPane(host.miniPlayerPreview, modifier) },
        previewMaxHeight = MiniPlayerPreviewMaxHeight,
    ) {
        group("style", stringResource(Res.string.appearance_style)) {
            choice(
                id = "miniPlayerType",
                title = stringResource(Res.string.appearance_mini_player_type),
                description = stringResource(Res.string.settings_player_layout_summary),
                valueLabel = typeChoices.first { it.id == type.name }.label,
                choices = typeChoices,
                selectedChoiceId = type.name,
            ) { settings.miniPlayerType = MiniPlayerType.valueOf(it) }
            choice(
                id = "miniPlayerBackground",
                title = stringResource(Res.string.player_background_style),
                valueLabel = backgroundChoices.first { it.id == background.name }.label,
                choices = backgroundChoices,
                selectedChoiceId = background.name,
            ) { settings.setMiniPlayerBackground(type, MiniPlayerBackground.valueOf(it)) }
            switch(
                id = "miniPlayerContentBlur",
                title = stringResource(Res.string.mini_player_content_blur),
                description =
                    stringResource(
                        when {
                            blurAvailability == ContentBlurAvailability.UNSUPPORTED -> {
                                Res.string.mini_player_content_blur_unsupported
                            }

                            blurAvailability == ContentBlurAvailability.AVAILABLE -> {
                                if (settings.allowsContentBlur) {
                                    Res.string.mini_player_content_blur_description
                                } else {
                                    Res.string.mini_player_content_blur_accessibility
                                }
                            }

                            host.platform == SettingsPlatform.IOS -> {
                                Res.string.mini_player_content_blur_reduce_transparency
                            }

                            else -> {
                                Res.string.mini_player_content_blur_battery_saver
                            }
                        },
                    ),
                checked = settings.miniPlayerContentBlur && blurAvailability != ContentBlurAvailability.UNSUPPORTED,
                enabled = blurAvailability != ContentBlurAvailability.UNSUPPORTED,
            ) { settings.miniPlayerContentBlur = it }
        }
        val resetTitle = stringResource(Res.string.mini_player_buttons_reset)
        group("buttons", stringResource(Res.string.mini_player_buttons)) {
            custom(
                id = "buttons",
                title = stringResource(Res.string.mini_player_buttons),
                description = stringResource(layout.buttonsDescription, layout.maxButtons),
            ) { onChanged ->
                val buttons = settings.miniPlayerButtons(layout)
                // A drag belongs to the order it started with, even if a second pointer edits the list.
                key(layout, buttons) { MiniPlayerButtonsSetting(layout, buttons, onChanged) }
            }
            action(
                id = "resetButtons",
                title = resetTitle,
                enabled = settings.miniPlayerButtons(layout) != layout.defaultButtons,
            ) { settings.setMiniPlayerButtons(layout, layout.defaultButtons) }
        }
        if (type == MiniPlayerType.EXPRESSIVE) {
            group("expressiveArtwork", stringResource(Res.string.artwork)) {
                switch(
                    id = "expressiveMiniPlayerCookieArtwork",
                    title = stringResource(Res.string.mini_player_cookie_artwork),
                    checked = settings.expressiveMiniPlayerCookieArtwork,
                ) { settings.expressiveMiniPlayerCookieArtwork = it }
                if (settings.expressiveMiniPlayerCookieArtwork) {
                    switch(
                        id = "expressiveMiniPlayerShapeMotion",
                        title = stringResource(Res.string.mini_player_shape_motion),
                        checked = settings.expressiveMiniPlayerShapeMotion,
                    ) { settings.expressiveMiniPlayerShapeMotion = it }
                }
                switch(
                    id = "showExpressiveMiniPlayerProgress",
                    title = stringResource(Res.string.mini_player_progress_overlay),
                    checked = settings.showExpressiveMiniPlayerProgress,
                    description = stringResource(Res.string.settings_mini_player_progress_summary),
                ) { settings.showExpressiveMiniPlayerProgress = it }
                switch(
                    id = "expressiveMiniPlayerArtworkPlayback",
                    title = stringResource(Res.string.mini_player_artwork_playback),
                    checked = settings.expressiveMiniPlayerArtworkPlayback,
                ) { settings.expressiveMiniPlayerArtworkPlayback = it }
            }
        }
    }
}

@Composable
private fun MiniPlayerPreviewPane(
    player: @Composable () -> Unit,
    modifier: Modifier,
) {
    val description = stringResource(Res.string.mini_player_preview)
    val backdrop = rememberContentBackdrop(Settings.shared.miniPlayerContentBlur)
    Surface(
        modifier.clearAndSetSemantics { contentDescription = description }.inert(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val screenWidth = maxWidth + PreviewPageMargin * 2
            PreviewPage(Modifier.fillMaxSize().contentBackdropSource(backdrop).background(MaterialTheme.colorScheme.surface))
            CompositionLocalProvider(LocalContentBackdrop provides backdrop) {
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)) {
                    // At the width it has outside the preview, the player fits the same buttons and title.
                    ShrinkToFitWidth(minWidth = screenWidth, content = player)
                }
            }
        }
    }
}

/** Keeps touches, clicks and focus away from the real mini player in the preview, so it cannot control playback. */
private fun Modifier.inert(): Modifier =
    focusProperties { onEnter = { cancelFocusChange() } }
        .focusGroup()
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }

/** Stands in for the page behind the player, with colorful covers that show what the blur does. */
@Composable
private fun PreviewPage(modifier: Modifier) {
    BoxWithConstraints(modifier.clipToBounds()) {
        val cell = PreviewCoverSize + PreviewCoverSpacing
        val columns = (maxWidth / cell).toInt() + 1
        val rows = (maxHeight / cell).toInt() + 1
        Column(
            Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).padding(PreviewCoverSpacing),
            verticalArrangement = Arrangement.spacedBy(PreviewCoverSpacing),
        ) {
            repeat(rows) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(PreviewCoverSpacing)) {
                    repeat(columns) { column ->
                        Image(
                            painterResource(previewCovers[(row * 3 + column) % previewCovers.size]),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.requiredSize(PreviewCoverSize).clip(RoundedCornerShape(8.dp)),
                        )
                    }
                }
            }
        }
    }
}

class MiniPlayerPreviewState(
    val song: SongItem,
    val controls: MiniPlayerControls,
    val progress: () -> Float,
)

/** The playing song, or a sample song while nothing plays. Every action is available and does nothing. */
@Composable
fun rememberMiniPlayerPreviewState(
    currentSong: SongItem?,
    isPlaying: Boolean,
    positionMs: () -> Long,
    durationMs: () -> Long,
): MiniPlayerPreviewState {
    val title = stringResource(Res.string.song_title)
    val artist = stringResource(Res.string.artist_name)
    val song =
        remember(currentSong, title, artist) {
            currentSong ?: SongItem(
                id = "",
                title = title,
                thumbnail = Res.getUri("drawable/library_cover_top100.webp"),
                artists = listOf(ArtistTiny(id = null, name = artist)),
                album = null,
            )
        }
    return MiniPlayerPreviewState(
        song = song,
        controls =
            MiniPlayerControls(
                isPlaying = currentSong != null && isPlaying,
                isLiked = SongLikeState.isLikedAsState(song.id),
                onAddToPlaylist = {},
                onSubscribeToggle = {},
                onLike = {},
            ),
        progress = {
            val duration = durationMs()
            when {
                currentSong == null -> SAMPLE_PROGRESS
                duration > 0L -> (positionMs().toFloat() / duration).coerceIn(0f, 1f)
                else -> 0f
            }
        },
    )
}

/** Preview for hosts that show the shared mini player. */
@Composable
fun SharedMiniPlayerPreview(
    currentSong: SongItem? = null,
    isPlaying: Boolean = false,
    positionMs: () -> Long = { 0L },
    durationMs: () -> Long = { 0L },
) {
    val state = rememberMiniPlayerPreviewState(currentSong, isPlaying, positionMs, durationMs)
    // The player only takes a position and a duration, so hand it the fraction of a fixed length.
    val scale = 1_000L
    MiniPlayer(
        song = state.song,
        isPlaying = state.controls.isPlaying,
        isLoading = false,
        positionMs = { (state.progress() * scale).toLong() },
        durationMs = if (state.song.isLive) 0L else scale,
        onTogglePlay = {},
        onSkipNext = {},
        onSkipPrevious = {},
        onExpand = {},
        isLiked = state.controls.isLiked,
        onLike = {},
        artistId = "preview",
        onSubscribeToggle = {},
        onAddToPlaylist = {},
    )
}

/** Lays [content] out at least [minWidth] wide and shrinks it to fit, so a wide bar looks the same in a narrow settings pane. */
@Composable
fun ShrinkToFitWidth(
    minWidth: Dp,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier.layout { measurable, constraints ->
            val width = maxOf(constraints.maxWidth, minWidth.roundToPx())
            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            val scale = constraints.maxWidth.toFloat() / width
            layout(constraints.maxWidth, (placeable.height * scale).roundToInt()) {
                placeable.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                }
            }
        },
    ) { content() }
}

@Composable
private fun MiniPlayerButtonsSetting(
    layout: MiniPlayerLayout,
    visible: List<MiniPlayerButton>,
    onChanged: () -> Unit,
) {
    val settings = Settings.shared
    val haptics = rememberMetrolistHaptics()
    val hidden = layout.choices.filter { it !in visible }
    val full = visible.size >= layout.maxButtons

    fun update(change: (List<MiniPlayerButton>) -> List<MiniPlayerButton>) {
        if (settings.miniPlayerButtons(layout) != visible) return
        settings.setMiniPlayerButtons(layout, change(visible))
        onChanged()
    }

    fun move(
        from: Int,
        to: Int,
        feedback: Boolean = true,
    ) {
        if (from == to || from !in visible.indices || to !in visible.indices) return
        if (feedback) haptics.perform(HapticEvent.DRAG_SNAP)
        update { buttons -> buttons.toMutableList().apply { add(to, removeAt(from)) } }
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(layout.buttonsDescription, layout.maxButtons),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        ReorderableColumn(
            list = visible,
            onSettle = { from, to -> move(from, to, feedback = false) },
            onMove = { haptics.perform(HapticEvent.DRAG_SNAP) },
            modifier = Modifier.fillMaxWidth(),
        ) { index, button, _ ->
            key(button) {
                ReorderableItem {
                    Column(Modifier.background(MaterialTheme.colorScheme.settingsRowContainerColor())) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        MiniPlayerButtonRow(
                            button = button,
                            checked = true,
                            enabled = true,
                            onCheckedChange = { update { it - button } },
                        ) {
                            ReorderMenu(
                                onMoveUp = if (index > 0) ({ move(index, index - 1) }) else null,
                                onMoveDown = if (index < visible.lastIndex) ({ move(index, index + 1) }) else null,
                                onMoveToTop = if (index > 0) ({ move(index, 0) }) else null,
                                onMoveToBottom = if (index < visible.lastIndex) ({ move(index, visible.lastIndex) }) else null,
                                dragHandleModifier =
                                    Modifier.draggableHandle(onDragStarted = { haptics.perform(HapticEvent.DRAG_START) }),
                            )
                        }
                    }
                }
            }
        }
        hidden.forEach { button ->
            key(button) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                MiniPlayerButtonRow(
                    button = button,
                    checked = false,
                    enabled = !full,
                    onCheckedChange = { update { it + button } },
                ) {
                    // Lines the icon up with the rows that have a drag handle.
                    Box(Modifier.padding(horizontal = 24.dp))
                }
            }
        }
    }
}

@Composable
private fun MiniPlayerButtonRow(
    button: MiniPlayerButton,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    leading: @Composable () -> Unit,
) {
    val title = stringResource(button.title)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading()
        Icon(button.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f).padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
        )
        ExpressiveSwitch(
            checked = checked,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
            onCheckedChange = onCheckedChange,
        )
    }
}
