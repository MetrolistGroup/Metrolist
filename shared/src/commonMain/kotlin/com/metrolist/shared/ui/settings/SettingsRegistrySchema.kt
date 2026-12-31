/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@file:Suppress("FunctionName", "ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.playback.AudioOutputDevice
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.utils.isCrashReportingAvailable

enum class SettingsPlatform {
    ANDROID,
    DESKTOP,
    IOS,
}

internal val SettingsPreviewMaxHeight = 300.dp

enum class SettingsPageId {
    APPEARANCE,
    APPEARANCE_NAVIGATION,
    ACCESSIBILITY,
    WIDGETS,
    WIDGET_MUSIC,
    WIDGET_MINI_PLAYER,
    WIDGET_EXPRESSIVE,
    WIDGET_TURNTABLE,
    WIDGET_PLAYLISTS,
    PLAYER,
    PLAYER_QUEUE,
    PLAYER_MIX,
    CONTENT,
    CONTENT_HOME,
    LYRICS,
    PRIVACY,
    ANDROID_AUTO,
    CAR_LIGHTS,
    FONTS,
    PLAYER_STYLE,
    PLAYER_ARTWORK,
    MINI_PLAYER_STYLE,
    LYRICS_SOURCES,
    LYRICS_AI_TRANSLATION,
    LYRICS_AI_SETUP,
    LYRICS_ROMANIZATION,
    HIDDEN_HOME_ITEMS,
    HIDDEN_LIBRARY_ITEMS,
    BLOCKED_ARTISTS,
    BLOCKED_SONGS,
    STORAGE,
    BACKUP_RESTORE,
    UPDATES,
    UPDATE_DETAILS,
    ABOUT,
    DEVTOOLS,
    PLAYBACK_BENCHMARK,
    SUPPORTED_LINKS,
    DISCORD,
    SCROBBLING,
    DEVICE_CONNECT,
    REMOTE_API,
    LISTEN_TOGETHER,
    EQUALIZER,
}

enum class SettingsChangeEffect {
    AUDIO,
    CONTENT,
    SENTRY,
    AUTO_DOWNLOAD_ON_LIKE,
    AUTO_DOWNLOAD_SAVED_COLLECTIONS,
    AUTO_DOWNLOAD_PLAYLIST_ADDITIONS,
    RESTART,
    PLAYBACK_SPEED,
    PLAYBACK_PITCH,
    LOGGING,
    VIDEO_PLAYBACK,
}

enum class SettingsHostChoice {
    CONTENT_LANGUAGE,
    CONTENT_COUNTRY,
    APP_LANGUAGE,
    LYRICS_TARGET_LANGUAGE,
    APP_ICON,
    ARTIST_ICON_SOURCE,
    ARTIST_BANNER_SOURCE,
}

data class SettingsHostAction(
    val id: String,
    val title: String,
    val description: String? = null,
    val valueLabel: String? = null,
    val confirmationMessage: String? = null,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

data class SharedSettingsHost(
    val platform: SettingsPlatform,
    val onClose: () -> Unit,
    val onOpenArtist: (String) -> Unit = {},
    val title: String? = null,
    val bottomContentPadding: Dp = 0.dp,
    val storageSummary: String? = null,
    val updateSummary: String? = null,
    val updateAvailable: Boolean = false,
    val availablePages: Set<SettingsPageId> = emptySet(),
    val externalPages: Set<SettingsPageId> = emptySet(),
    val initialPage: SettingsPageId? = null,
    val singlePane: Boolean = false,
    val supportsHyprlandMiniplayerPin: Boolean = false,
    val onPageChanged: (SettingsPageId?) -> Unit = {},
    val onOpenPage: (SettingsPageId) -> Unit = {},
    val onSettingChanged: (SettingsChangeEffect, Boolean?) -> Unit = { _, _ -> },
    val onFloatSettingChanged: (SettingsChangeEffect, Float) -> Unit = { _, _ -> },
    val hostChoices: Map<SettingsHostChoice, List<SettingsChoice>> = emptyMap(),
    val hostChoiceLabels: Map<SettingsHostChoice, String> = emptyMap(),
    val onHostChoiceSelected: (SettingsHostChoice, String) -> Unit = { _, _ -> },
    val onAppIconClick: (() -> Unit)? = null,
    val onEditSidebar: (() -> Unit)? = null,
    val editSidebarEnabled: Boolean = true,
    val onSeedColorSelected: (Long) -> Unit = {},
    val lyricsPreview: @Composable (Modifier) -> Unit = { LyricsSettingsPreview(it) },
    val miniPlayerPreview: @Composable () -> Unit = { SharedMiniPlayerPreview() },
    // Whether the Vintage mini player is the wide bar with its own button row.
    val usesWideMiniPlayer: Boolean = false,
    val widgetPreviews: WidgetPreviews? = null,
    val audioOutputDevices: List<AudioOutputDevice> = emptyList(),
    val playbackSpeedEnabled: Boolean = true,
    val isAudioProcessingAvailable: Boolean = true,
    val playbackSpeedOverride: Float? = null,
    val playbackSpeedDescription: String? = null,
    val homeSections: List<SettingsHomeSection> = emptyList(),
    val onHomeSectionVisibilityChanged: (String, Boolean) -> Unit = { _, _ -> },
    val fontPrimaryActions: List<SettingsHostAction> = emptyList(),
    val fontDownloadActions: List<SettingsHostAction> = emptyList(),
    val privacyDiagnosticActions: List<SettingsHostAction> = emptyList(),
    val crashReportingAvailable: Boolean = isCrashReportingAvailable(),
    val onClearSearchHistory: (() -> Unit)? = null,
    val onSwitchYouTubeChannel: (() -> Unit)? = null,
    val customPageIcons: Map<SettingsPageId, @Composable (Color) -> Unit> = emptyMap(),
    val pageContent: @Composable (SettingsPageId, onBack: () -> Unit, onNavigate: (SettingsPageId) -> Unit) -> Unit = { _, _, _ -> },
    // Pages that support a pull-to-refresh gesture; the callback runs that page's refresh action.
    val refreshablePages: Set<SettingsPageId> = emptySet(),
    val onPageRefresh: (SettingsPageId) -> Unit = {},
    val rememberMetroEqProfilePicker: (@Composable (onPicked: (fileName: String, content: String) -> Unit) -> () -> Unit)? = null,
)

enum class SettingsControl {
    SWITCH,
    MAIN_SWITCH,
    CHOICE,
    SLIDER,
    TEXT,
    NAVIGATION,
    ACTION,
    CUSTOM,
}

data class SettingsChoice(
    val id: String,
    val label: String,
    val preview: (@Composable () -> Unit)? = null,
)

data class SettingsHomeSection(
    val id: String,
    val preferenceKey: String,
    val title: String,
    val description: String,
    val visible: Boolean,
)

data class SettingsItemRegistration(
    val id: String,
    val title: String,
    val description: String? = null,
    val control: SettingsControl,
    val enabled: Boolean = true,
    val checked: Boolean? = null,
    val valueLabel: String? = null,
    val choices: List<SettingsChoice> = emptyList(),
    val selectedChoiceId: String? = null,
    val sliderValue: Float? = null,
    val sliderRange: ClosedFloatingPointRange<Float>? = null,
    val sliderSteps: Int = 0,
    val sliderValueFormatter: (@Composable (Float) -> String)? = null,
    val sliderPreview: (@Composable (Float) -> Unit)? = null,
    val textValue: String? = null,
    val textPlaceholder: String? = null,
    val textError: ((String) -> String?)? = null,
    val secret: Boolean = false,
    val multiline: Boolean = false,
    val confirmationMessage: String? = null,
    val destination: SettingsPageId? = null,
    val onClick: (() -> Unit)? = null,
    val onCheckedChange: ((Boolean) -> Unit)? = null,
    val annotatedDescription: AnnotatedString? = null,
    val onChoiceSelected: ((String) -> Unit)? = null,
    val onSliderChanged: ((Float) -> Unit)? = null,
    val onTextChanged: ((String) -> Unit)? = null,
    val customContent: (@Composable (onSettingValueChanged: () -> Unit) -> Unit)? = null,
)

data class SettingsGroupRegistration(
    val id: String,
    val title: String,
    val description: String? = null,
    val items: List<SettingsItemRegistration>,
    val enabled: Boolean = true,
    val footer: String? = null,
)

data class SettingsPageRegistration(
    val id: SettingsPageId,
    val title: String,
    val subtitle: String? = null,
    val icon: ImageVector,
    val tone: SettingsTone,
    val groups: List<SettingsGroupRegistration>,
    val custom: Boolean = false,
    val searchTerms: List<String> = emptyList(),
    val preview: (@Composable (Modifier) -> Unit)? = null,
    val previewMaxHeight: Dp = SettingsPreviewMaxHeight,
)

data class SettingsRootGroupRegistration(
    val title: String,
    val pages: List<SettingsPageId>,
)

data class SettingsUiRegistry(
    val pages: List<SettingsPageRegistration>,
    val rootGroups: List<SettingsRootGroupRegistration>,
) {
    private val pagesById = pages.associateBy(SettingsPageRegistration::id)

    operator fun get(id: SettingsPageId): SettingsPageRegistration? = pagesById[id]
}

enum class SettingsTone {
    BLUE,
    CYAN,
    GREEN,
    GOLD,
    ORANGE,
    PURPLE,
    ROSE,
    NEUTRAL,
}

@Composable
fun buildSettingsGroups(content: @Composable SettingsPageRegistryBuilder.() -> Unit): List<SettingsGroupRegistration> {
    val builder = SettingsPageRegistryBuilder()
    builder.content()
    return builder.build()
}

class SettingsPageRegistryBuilder internal constructor() {
    private val groups = mutableListOf<SettingsGroupRegistration>()

    @Composable
    fun group(
        id: String,
        title: String,
        description: String? = null,
        enabled: Boolean = true,
        footer: String? = null,
        content: @Composable SettingsGroupRegistryBuilder.() -> Unit,
    ) {
        val builder = SettingsGroupRegistryBuilder(id, title, description, enabled, footer)
        builder.content()
        groups += builder.build()
    }

    fun groups(registrations: List<SettingsGroupRegistration>) {
        groups.addAll(registrations)
    }

    internal fun build(): List<SettingsGroupRegistration> = groups.toList()
}

class SettingsGroupRegistryBuilder internal constructor(
    private val id: String,
    private val title: String,
    private val description: String?,
    private val enabled: Boolean,
    private val footer: String?,
) {
    private val items = mutableListOf<SettingsItemRegistration>()

    fun switch(
        id: String,
        title: String,
        description: String? = null,
        checked: Boolean,
        enabled: Boolean = true,
        annotatedDescription: AnnotatedString? = null,
        onCheckedChange: (Boolean) -> Unit,
    ) {
        items +=
            SettingsItemRegistration(
                id = id,
                title = title,
                description = description,
                control = SettingsControl.SWITCH,
                enabled = enabled,
                checked = checked,
                annotatedDescription = annotatedDescription,
                onCheckedChange = onCheckedChange,
            )
    }

    fun mainSwitch(
        id: String,
        title: String,
        checked: Boolean,
        description: String? = null,
        enabled: Boolean = true,
        onCheckedChange: (Boolean) -> Unit,
    ) {
        items +=
            SettingsItemRegistration(
                id = id,
                title = title,
                description = description,
                control = SettingsControl.MAIN_SWITCH,
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange,
            )
    }

    fun choice(
        id: String,
        title: String,
        description: String? = null,
        valueLabel: String? = null,
        choices: List<SettingsChoice>,
        selectedChoiceId: String,
        enabled: Boolean = true,
        onChoiceSelected: (String) -> Unit,
    ) {
        items +=
            SettingsItemRegistration(
                id = id,
                title = title,
                description = description,
                control = SettingsControl.CHOICE,
                enabled = enabled,
                valueLabel = valueLabel,
                choices = choices,
                selectedChoiceId = selectedChoiceId,
                onChoiceSelected = onChoiceSelected,
            )
    }

    fun slider(
        id: String,
        title: String,
        description: String? = null,
        valueLabel: String? = null,
        value: Float,
        range: ClosedFloatingPointRange<Float>,
        steps: Int,
        enabled: Boolean = true,
        valueFormatter: (@Composable (Float) -> String)? = null,
        preview: (@Composable (Float) -> Unit)? = null,
        onValueChange: (Float) -> Unit,
    ) {
        items +=
            SettingsItemRegistration(
                id = id,
                title = title,
                description = description,
                control = SettingsControl.SLIDER,
                enabled = enabled,
                valueLabel = valueLabel,
                sliderValue = value,
                sliderRange = range,
                sliderSteps = steps,
                sliderValueFormatter = valueFormatter,
                sliderPreview = preview,
                onSliderChanged = onValueChange,
            )
    }

    fun text(
        id: String,
        title: String,
        description: String? = null,
        value: String,
        placeholder: String? = null,
        enabled: Boolean = true,
        secret: Boolean = false,
        multiline: Boolean = false,
        textError: ((String) -> String?)? = null,
        onValueChange: (String) -> Unit,
    ) {
        items +=
            SettingsItemRegistration(
                id = id,
                title = title,
                description = description,
                control = SettingsControl.TEXT,
                enabled = enabled,
                textValue = value,
                textPlaceholder = placeholder,
                textError = textError,
                secret = secret,
                multiline = multiline,
                onTextChanged = onValueChange,
            )
    }

    fun navigation(
        id: String,
        title: String,
        destination: SettingsPageId,
        description: String? = null,
        valueLabel: String? = null,
        enabled: Boolean = true,
    ) {
        items +=
            SettingsItemRegistration(
                id = id,
                title = title,
                description = description,
                control = SettingsControl.NAVIGATION,
                enabled = enabled,
                valueLabel = valueLabel,
                destination = destination,
            )
    }

    fun action(
        id: String,
        title: String,
        description: String? = null,
        valueLabel: String? = null,
        choices: List<SettingsChoice> = emptyList(),
        confirmationMessage: String? = null,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        items +=
            SettingsItemRegistration(
                id = id,
                title = title,
                description = description,
                control = SettingsControl.ACTION,
                enabled = enabled,
                valueLabel = valueLabel,
                choices = choices,
                confirmationMessage = confirmationMessage,
                onClick = onClick,
            )
    }

    /** Text to read, without a control. */
    fun info(
        id: String,
        title: String,
        description: String,
    ) = custom(id, title, description) {
        // A remote scrolls only by moving focus, so on TV the text needs to take it.
        val focus = if (LocalIsTv.current) Modifier.tvFocusHighlight(MaterialTheme.shapes.medium, outlined = true).focusable() else Modifier
        Column(Modifier.fillMaxWidth().then(focus).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    fun custom(
        id: String,
        title: String,
        description: String? = null,
        enabled: Boolean = true,
        content: @Composable (onSettingValueChanged: () -> Unit) -> Unit,
    ) {
        items +=
            SettingsItemRegistration(
                id = id,
                title = title,
                description = description,
                control = SettingsControl.CUSTOM,
                enabled = enabled,
                customContent = content,
            )
    }

    fun items(registrations: List<SettingsItemRegistration>) {
        items.addAll(registrations)
    }

    internal fun build() = SettingsGroupRegistration(id, title, description, items.toList(), enabled, footer)
}

internal class SettingsUiRegistryBuilder {
    private val pages = mutableListOf<SettingsPageRegistration>()
    private val rootGroups = mutableListOf<SettingsRootGroupRegistration>()

    @Composable
    fun page(
        id: SettingsPageId,
        title: String,
        subtitle: String? = null,
        icon: ImageVector,
        tone: SettingsTone,
        searchTerms: List<String> = emptyList(),
        preview: (@Composable (Modifier) -> Unit)? = null,
        previewMaxHeight: Dp = SettingsPreviewMaxHeight,
        content: @Composable SettingsPageRegistryBuilder.() -> Unit,
    ) {
        val builder = SettingsPageRegistryBuilder()
        builder.content()
        val groups = builder.build()
        val orderedGroups = remember(id, groups) { groups.prioritized(id) }
        pages +=
            SettingsPageRegistration(
                id,
                title,
                subtitle,
                icon,
                tone,
                orderedGroups,
                searchTerms = searchTerms,
                preview = preview,
                previewMaxHeight = previewMaxHeight,
            )
    }

    fun customPage(
        id: SettingsPageId,
        title: String,
        subtitle: String? = null,
        icon: ImageVector,
        tone: SettingsTone,
        searchTerms: List<String> = emptyList(),
    ) {
        pages += SettingsPageRegistration(id, title, subtitle, icon, tone, emptyList(), custom = true, searchTerms = searchTerms)
    }

    fun rootGroup(
        title: String,
        vararg pageIds: SettingsPageId,
    ) {
        rootGroups += SettingsRootGroupRegistration(title, pageIds.toList())
    }

    fun build(): SettingsUiRegistry {
        val rootOrderIndex =
            buildMap<SettingsPageId, Int> {
                var idx = 0
                rootGroups.forEach { group ->
                    group.pages.forEach { pageId ->
                        if (pageId !in this) put(pageId, idx++)
                    }
                }
            }
        val orderedPages = pages.sortedBy { rootOrderIndex[it.id] ?: Int.MAX_VALUE }
        return SettingsUiRegistry(orderedPages, rootGroups.toList())
    }
}
