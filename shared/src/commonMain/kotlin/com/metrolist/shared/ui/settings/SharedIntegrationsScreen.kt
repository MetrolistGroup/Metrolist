/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.ScrobbleApiException
import com.metrolist.shared.api.ScrobbleFailureDisposition
import com.metrolist.shared.api.lastfm.LastFM
import com.metrolist.shared.api.lastfm.LastFmLoginFailure
import com.metrolist.shared.api.lastfm.lastFmLoginFailure
import com.metrolist.shared.api.listenbrainz.ListenBrainz
import com.metrolist.shared.api.teal.TealFm
import com.metrolist.shared.discord.DiscordActivity
import com.metrolist.shared.discord.DiscordActivityBuilder
import com.metrolist.shared.discord.DiscordAuthSession
import com.metrolist.shared.discord.DiscordDefaults
import com.metrolist.shared.discord.DiscordErrorInfo
import com.metrolist.shared.discord.DiscordPlaybackUpdate
import com.metrolist.shared.discord.DiscordRpcManager
import com.metrolist.shared.discord.DiscordUser
import com.metrolist.shared.discord.discordPlaybackTimestamps
import com.metrolist.shared.discord.resolveDiscordButtonLabel
import com.metrolist.shared.discord.setDiscordSettingsVisible
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.generated.resources.discord_app_id_missing
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.remoteapi.remoteApiSupported
import com.metrolist.shared.scrobble.ScrobbleProvider
import com.metrolist.shared.scrobble.ScrobbleSessions
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.PopupContent
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.icons.MetrolistIconsBrand
import com.metrolist.shared.ui.mobile.MobileListenTogetherScreen
import com.metrolist.shared.ui.navigation.NavigationBackHandler
import com.metrolist.shared.ui.playback.wholeSecondPosition
import com.metrolist.shared.utils.MetrolistClock
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

data class SharedIntegrationsHost(
    val platform: SettingsPlatform,
    val onClose: () -> Unit,
    val bottomContentPadding: Dp = 0.dp,
    val initialPage: SettingsPageId? = null,
    val discordLoginInProgress: Boolean = false,
    val playback: IntegrationPlaybackState? = null,
    val playbackPosition: StateFlow<Long>? = null,
    val currentPositionMs: () -> Long = { playback?.positionMs ?: 0L },
    val onStartDiscordLogin: (DiscordAuthSession) -> Unit,
    val onDiscordSettingsChanged: () -> Unit = {},
    val deviceConnect: DeviceConnectSettingsHost? = null,
    val listenTogetherManager: ListenTogetherManager? = null,
    val onOpenListenTogether: (() -> Unit)? = null,
    val onOpenUrl: (String) -> Unit = {},
    val onCopyText: (String, String) -> Unit = { _, _ -> },
    /** Copies a secret. Hosts that can mark clipboard content as sensitive do so; others copy it as normal text. */
    val onCopySensitiveText: (String, String) -> Unit = onCopyText,
    /** Asks for the permission other devices need to reach this one, then reports whether it was granted. Null when none is needed. */
    val onRequestLocalNetworkAccess: (((Boolean) -> Unit) -> Unit)? = null,
    val onShareText: ((String) -> Unit)? = null,
    val onMessage: (String) -> Unit = {},
    val carLightsSettings: List<SettingsGroupRegistration>? = null,
)

data class IntegrationPlaybackState(
    val song: SongItem,
    val artworkUrl: String? = null,
    val artistArtworkUrl: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val playbackSpeed: Float = 1f,
    val isLoading: Boolean = false,
)

private var ScrobbleProvider.scrobbleEnabled: Boolean
    get() =
        when (this) {
            ScrobbleProvider.LAST_FM -> Settings.shared.lastFmEnabled
            ScrobbleProvider.LISTEN_BRAINZ -> Settings.shared.listenBrainzEnabled
            ScrobbleProvider.SONOSPHERE -> Settings.shared.sonosphereEnabled
            ScrobbleProvider.TEAL -> Settings.shared.tealEnabled
        }
    set(value) {
        when (this) {
            ScrobbleProvider.LAST_FM -> Settings.shared.lastFmEnabled = value
            ScrobbleProvider.LISTEN_BRAINZ -> Settings.shared.listenBrainzEnabled = value
            ScrobbleProvider.SONOSPHERE -> Settings.shared.sonosphereEnabled = value
            ScrobbleProvider.TEAL -> Settings.shared.tealEnabled = value
        }
    }

private var ScrobbleProvider.scrobbleNowPlaying: Boolean
    get() =
        when (this) {
            ScrobbleProvider.LAST_FM -> Settings.shared.lastFmUseNowPlaying
            ScrobbleProvider.LISTEN_BRAINZ -> Settings.shared.listenBrainzUseNowPlaying
            ScrobbleProvider.SONOSPHERE -> Settings.shared.sonosphereUseNowPlaying
            ScrobbleProvider.TEAL -> Settings.shared.tealUseNowPlaying
        }
    set(value) {
        when (this) {
            ScrobbleProvider.LAST_FM -> Settings.shared.lastFmUseNowPlaying = value
            ScrobbleProvider.LISTEN_BRAINZ -> Settings.shared.listenBrainzUseNowPlaying = value
            ScrobbleProvider.SONOSPHERE -> Settings.shared.sonosphereUseNowPlaying = value
            ScrobbleProvider.TEAL -> Settings.shared.tealUseNowPlaying = value
        }
    }

@Composable
private fun scrobbleProviderName(provider: ScrobbleProvider): String =
    stringResource(
        when (provider) {
            ScrobbleProvider.LAST_FM -> Res.string.brand_lastfm
            ScrobbleProvider.LISTEN_BRAINZ -> Res.string.brand_listenbrainz
            ScrobbleProvider.SONOSPHERE -> Res.string.brand_sonosphere
            ScrobbleProvider.TEAL -> Res.string.brand_teal
        },
    )

@Composable
fun SharedIntegrationsScreen(
    host: SharedIntegrationsHost,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(host.platform, Settings.shared.enableDiscordIntegration) {
        setDiscordSettingsVisible(Settings.shared.enableDiscordIntegration)
        onDispose { setDiscordSettingsVisible(false) }
    }
    val scope = rememberCoroutineScope()
    val accessToken by DiscordRpcManager.accessTokenFlow.collectAsState()
    val connectionStatus by DiscordRpcManager.connectionStatus.collectAsState()
    val currentUser by DiscordRpcManager.currentUser.collectAsState()
    val discordError by DiscordRpcManager.lastError.collectAsState()
    var accountRevision by remember { mutableIntStateOf(0) }
    var loginProvider by remember { mutableStateOf<ScrobbleProvider?>(null) }

    LaunchedEffect(currentUser, accessToken) {
        if (accessToken.isNullOrBlank()) return@LaunchedEffect
        currentUser?.let { user ->
            Settings.shared.discordUsername = user.username
            Settings.shared.discordName = user.name
            Settings.shared.discordAvatar = user.avatar.orEmpty()
        }
    }

    var showListenTogether by remember { mutableStateOf(host.initialPage == SettingsPageId.LISTEN_TOGETHER) }
    if (showListenTogether && host.listenTogetherManager != null) {
        NavigationBackHandler(onBack = { showListenTogether = false })
        MobileListenTogetherScreen(
            manager = host.listenTogetherManager,
            onBack = { showListenTogether = false },
            onCopyText = host.onCopyText,
            onShareText = host.onShareText,
            onMessage = host.onMessage,
            bottomInset = host.bottomContentPadding,
            initialSettings = true,
        )
        return
    }

    val discordPresenceStrings = rememberDiscordPresenceStrings()
    val settingsHost =
        SharedSettingsHost(
            platform = host.platform,
            onClose = host.onClose,
            title = stringResource(Res.string.integrations),
            bottomContentPadding = host.bottomContentPadding,
            initialPage = host.initialPage?.takeUnless { it == SettingsPageId.LISTEN_TOGETHER },
            singlePane = true,
            externalPages = setOf(SettingsPageId.LISTEN_TOGETHER),
            onOpenPage = { page ->
                when (page) {
                    SettingsPageId.LISTEN_TOGETHER -> host.onOpenListenTogether?.invoke() ?: run { showListenTogether = true }
                    else -> Unit
                }
            },
            refreshablePages = setOf(SettingsPageId.DISCORD),
            onPageRefresh = { pageId ->
                if (pageId == SettingsPageId.DISCORD) {
                    scope.launch { refreshDiscordPresence(host, discordPresenceStrings) }
                }
            },
        )

    SharedSettingsRegistryScreen(
        host = settingsHost,
        modifier = modifier,
    ) { settingsRevision ->
        buildIntegrationsRegistry(
            host = host,
            revision = settingsRevision + accountRevision,
            accessToken = accessToken,
            connectionStatus = connectionStatus,
            currentUser = currentUser,
            discordError = discordError,
            onOpenLogin = { loginProvider = it },
            onAccountsChanged = { accountRevision++ },
            onDisconnectScrobble = { provider ->
                scope.launch {
                    ScrobbleSessions.disconnect(provider)
                    accountRevision++
                }
            },
        )
    }

    PopupContent(loginProvider) { provider ->
        ScrobbleLoginDialog(
            provider = provider,
            onOpenUrl = host.onOpenUrl,
            onDismiss = { loginProvider = null },
            onConnected = {
                loginProvider = null
                accountRevision++
            },
        )
    }
}

@Composable
private fun buildIntegrationsRegistry(
    host: SharedIntegrationsHost,
    @Suppress("UNUSED_PARAMETER") revision: Int,
    accessToken: String?,
    connectionStatus: DiscordRpcManager.Status,
    currentUser: DiscordUser?,
    discordError: DiscordErrorInfo?,
    onOpenLogin: (ScrobbleProvider) -> Unit,
    onAccountsChanged: () -> Unit,
    onDisconnectScrobble: (ScrobbleProvider) -> Unit,
): SettingsUiRegistry {
    val settings = Settings.shared
    val builder = SettingsUiRegistryBuilder()
    val discordUsername = currentUser?.username?.ifBlank { null } ?: settings.discordUsername
    val discordLoggedIn = !accessToken.isNullOrBlank()
    val discordSettingsEnabled = settings.enableDiscordIntegration && discordLoggedIn
    val showAllDiscordSettings = settings.enableDiscordIntegration && !discordLoggedIn
    val discordStatus =
        when {
            host.discordLoginInProgress || connectionStatus == DiscordRpcManager.Status.Authorizing -> {
                stringResource(Res.string.discord_status_authorizing)
            }

            connectionStatus == DiscordRpcManager.Status.Connected -> {
                stringResource(Res.string.discord_status_authorized)
            }

            discordLoggedIn -> {
                stringResource(Res.string.discord_disconnected)
            }

            else -> {
                stringResource(Res.string.discord_status_not_initialized)
            }
        }
    val activityTypes =
        listOf(
            SettingsChoice("0", stringResource(Res.string.discord_activity_playing)),
            SettingsChoice("2", stringResource(Res.string.discord_activity_listening)),
            SettingsChoice("3", stringResource(Res.string.discord_activity_watching)),
            SettingsChoice("5", stringResource(Res.string.discord_activity_competing)),
        )
    val presenceStrings = rememberDiscordPresenceStrings()
    val scope = rememberCoroutineScope()
    var discordEditMode by remember { mutableStateOf(false) }
    var discordEditTarget by remember { mutableStateOf<DiscordEditTarget?>(null) }
    var confirmDiscordLogout by remember { mutableStateOf(false) }
    val discordPreviewPlayback = host.playback?.takeIf { it.isPlaying } ?: discordExamplePlayback()
    val discordTemplateContext =
        DiscordTemplateContext(discordPreviewPlayback, presenceStrings.unknownArtist, presenceStrings.unknownAlbum)

    fun notifyDiscordChanged() {
        DiscordRpcManager.notifySettingsChanged()
        host.onDiscordSettingsChanged()
    }

    builder.page(
        id = SettingsPageId.DISCORD,
        title = stringResource(Res.string.brand_discord),
        subtitle =
            settingsPageSubtitle(
                stringResource(Res.string.settings_discord_overview),
                integrationStatus(
                    settings.enableDiscordIntegration,
                    account =
                        discordUsername.takeIf {
                            discordLoggedIn
                        },
                    requiresAccount = true,
                ),
            ),
        icon = MetrolistIconsBrand.Discord,
        tone = SettingsTone.ORANGE,
    ) {
        group("discordMaster", "") {
            mainSwitch(
                id = "discordEnabled",
                title = stringResource(Res.string.discord_enable_rich_presence),
                checked = settings.enableDiscordIntegration,
                description = stringResource(Res.string.discord_integration_description),
            ) {
                settings.enableDiscordIntegration = it
                notifyDiscordChanged()
            }
        }
        group(
            "discordAccount",
            stringResource(Res.string.account),
            enabled = settings.enableDiscordIntegration,
            footer = if (discordSettingsEnabled) stringResource(Res.string.discord_activity_sharing_hint) else null,
        ) {
            if (discordError != null) {
                custom("discordError", stringResource(Res.string.error_title)) {
                    DiscordErrorPanel(discordError, host, enabled = settings.enableDiscordIntegration)
                }
            }
            if (discordLoggedIn) {
                custom("discordAccountRow", discordUsername.ifBlank { stringResource(Res.string.discord_logged_in) }) {
                    DiscordAccountRow(
                        username = discordUsername.ifBlank { stringResource(Res.string.discord_logged_in) },
                        status = discordStatus,
                        avatarUrl = currentUser?.avatar ?: settings.discordAvatar.takeIf { it.isNotBlank() },
                        enabled = settings.enableDiscordIntegration,
                        onLogout = { confirmDiscordLogout = true },
                    )
                }
            } else {
                action(
                    id = "discordLogin",
                    title = stringResource(Res.string.action_login),
                    description =
                        stringResource(
                            if (DiscordDefaults.isConfigured) Res.string.discord_login_description else Res.string.discord_app_id_missing,
                        ),
                    valueLabel = discordStatus,
                    enabled = DiscordDefaults.isConfigured && !host.discordLoginInProgress,
                ) {
                    runCatching { DiscordRpcManager.auth.createSession() }
                        .onSuccess(host.onStartDiscordLogin)
                        .onFailure { DiscordRpcManager.setError("discord_error_no_browser") }
                }
            }
        }
        group(
            "discordPresence",
            stringResource(Res.string.settings),
            description = stringResource(Res.string.discord_presence_status_warning),
            enabled = discordSettingsEnabled,
        ) {
            if (settings.enableDiscordIntegration) {
                custom("discordPreview", stringResource(Res.string.discord_rich_presence)) {
                    val position =
                        host.playbackPosition?.takeIf { host.playback?.isPlaying == true }?.let { source ->
                            remember(source) { source.wholeSecondPosition() }.collectAsState(source.value).value
                        } ?: discordPreviewPlayback.positionMs
                    val previewPlayback = discordPreviewPlayback.copy(positionMs = position)
                    DiscordPresenceCard(
                        activity =
                            buildDiscordActivity(
                                previewPlayback,
                                settings,
                                unknownArtist = presenceStrings.unknownArtist,
                                unknownAlbum = presenceStrings.unknownAlbum,
                                button1Default = presenceStrings.button1Default,
                                button2Default = presenceStrings.button2Default,
                            ),
                        playback = previewPlayback,
                        enabled = discordSettingsEnabled,
                        editMode = discordEditMode,
                        onToggleEditMode = { discordEditMode = it },
                        onOpenUrl = host.onOpenUrl,
                        onEditField = { target -> discordEditTarget = target },
                    )
                }
            }
            action(
                id = "refreshPresence",
                title = stringResource(Res.string.discord_refresh_rpc),
                description = stringResource(Res.string.discord_refresh_rpc_description),
                enabled = discordLoggedIn && settings.enableDiscordIntegration && host.playback != null,
            ) {
                scope.launch { refreshDiscordPresence(host, presenceStrings) }
            }
        }
        group("discordAdvanced", stringResource(Res.string.advanced), enabled = discordSettingsEnabled) {
            switch(
                id = "discordAdvancedMode",
                title = stringResource(Res.string.discord_advanced_mode),
                checked = settings.discordAdvancedMode,
                description = stringResource(Res.string.settings_discord_advanced_summary),
            ) {
                settings.discordAdvancedMode = it
                // Edit mode edits templates, which only apply while advanced mode is on.
                if (!it) discordEditMode = false
                notifyDiscordChanged()
            }
            if (settings.discordAdvancedMode || showAllDiscordSettings) {
                choice(
                    id = "discordActivityType",
                    title = stringResource(Res.string.discord_activity_type),
                    valueLabel = activityTypes.firstOrNull { it.id == settings.discordActivityType }?.label,
                    choices = activityTypes,
                    selectedChoiceId = settings.discordActivityType,
                    description = stringResource(Res.string.settings_discord_activity_type_summary),
                ) {
                    settings.discordActivityType = it
                    notifyDiscordChanged()
                }
                custom("discordActivityNameEditor", stringResource(Res.string.discord_activity_name)) {
                    DiscordTemplateEditorRow(
                        title = stringResource(Res.string.discord_activity_name),
                        rendered =
                            discordTemplateContext.renderDiscordTemplate(
                                DiscordEditTarget.ACTIVITY_NAME,
                                settings.discordActivityName,
                                presenceStrings.button1Default,
                                presenceStrings.button2Default,
                            ),
                        enabled = discordSettingsEnabled,
                    ) { discordEditTarget = DiscordEditTarget.ACTIVITY_NAME }
                }
                custom("discordStateEditor", stringResource(Res.string.discord_state)) {
                    DiscordTemplateEditorRow(
                        title = stringResource(Res.string.discord_state),
                        rendered =
                            discordTemplateContext.renderDiscordTemplate(
                                DiscordEditTarget.STATE,
                                settings.discordStateTemplate,
                                presenceStrings.button1Default,
                                presenceStrings.button2Default,
                            ),
                        enabled = discordSettingsEnabled,
                    ) { discordEditTarget = DiscordEditTarget.STATE }
                }
                custom("discordDetailsEditor", stringResource(Res.string.details)) {
                    DiscordTemplateEditorRow(
                        title = stringResource(Res.string.details),
                        rendered =
                            discordTemplateContext.renderDiscordTemplate(
                                DiscordEditTarget.DETAILS,
                                settings.discordDetailsTemplate,
                                presenceStrings.button1Default,
                                presenceStrings.button2Default,
                            ),
                        enabled = discordSettingsEnabled,
                    ) { discordEditTarget = DiscordEditTarget.DETAILS }
                }
                custom("discordAlbumEditor", stringResource(Res.string.album)) {
                    DiscordTemplateEditorRow(
                        title = stringResource(Res.string.album),
                        rendered =
                            discordTemplateContext.renderDiscordTemplate(
                                DiscordEditTarget.ALBUM,
                                settings.discordAlbumTemplate,
                                presenceStrings.button1Default,
                                presenceStrings.button2Default,
                            ),
                        enabled = discordSettingsEnabled,
                    ) { discordEditTarget = DiscordEditTarget.ALBUM }
                }
                switch(
                    id = "discordButton1Enabled",
                    title = stringResource(Res.string.discord_button_1),
                    checked = settings.discordButton1Enabled,
                    description = stringResource(Res.string.settings_discord_link_button_summary),
                ) {
                    settings.discordButton1Enabled = it
                    notifyDiscordChanged()
                }
                if (settings.discordButton1Enabled || showAllDiscordSettings) {
                    custom("discordButton1Editor", stringResource(Res.string.discord_button_1)) {
                        DiscordTemplateEditorRow(
                            title = stringResource(Res.string.discord_button_1),
                            // The helper resolves a cleared custom label to the localized default.
                            rendered =
                                discordTemplateContext.renderDiscordTemplate(
                                    DiscordEditTarget.BUTTON1,
                                    settings.discordButton1Text,
                                    presenceStrings.button1Default,
                                    presenceStrings.button2Default,
                                ),
                            enabled = discordSettingsEnabled,
                        ) { discordEditTarget = DiscordEditTarget.BUTTON1 }
                    }
                }

                switch(
                    id = "discordButton2Enabled",
                    title = stringResource(Res.string.discord_button_2),
                    checked = settings.discordButton2Enabled,
                    description = stringResource(Res.string.settings_discord_link_button_summary),
                ) {
                    settings.discordButton2Enabled = it
                    notifyDiscordChanged()
                }
                if (settings.discordButton2Enabled || showAllDiscordSettings) {
                    custom("discordButton2Editor", stringResource(Res.string.discord_button_2)) {
                        DiscordTemplateEditorRow(
                            title = stringResource(Res.string.discord_button_2),
                            // The helper resolves a cleared custom label to the localized default.
                            rendered =
                                discordTemplateContext.renderDiscordTemplate(
                                    DiscordEditTarget.BUTTON2,
                                    settings.discordButton2Text,
                                    presenceStrings.button1Default,
                                    presenceStrings.button2Default,
                                ),
                            enabled = discordSettingsEnabled,
                        ) { discordEditTarget = DiscordEditTarget.BUTTON2 }
                    }
                }
            }
        }
        discordEditTarget?.let { target ->
            DiscordTemplateEditorDialog(
                target = target,
                settings = settings,
                context = discordTemplateContext,
                button1Default = presenceStrings.button1Default,
                button2Default = presenceStrings.button2Default,
                onDismiss = { discordEditTarget = null },
                onSaved = {
                    settings.discordAdvancedMode = true
                    notifyDiscordChanged()
                },
            )
        }
        if (confirmDiscordLogout && discordLoggedIn) {
            AlertDialog(
                onDismissRequest = { confirmDiscordLogout = false },
                title = { Text(stringResource(Res.string.account_logout_confirm)) },
                text = { Text(stringResource(Res.string.discord_logout_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmDiscordLogout = false
                            discordEditMode = false
                            DiscordRpcManager.logout()
                            settings.discordUsername = ""
                            settings.discordName = ""
                            settings.discordAvatar = ""
                            onAccountsChanged()
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(stringResource(Res.string.discord_logout)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDiscordLogout = false }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(Res.string.cancel))
                    }
                },
            )
        }
    }

    val scrobbleAccounts =
        mapOf(
            ScrobbleProvider.LAST_FM to ScrobbleSessions.lastFmAccount.collectAsState().value,
            ScrobbleProvider.LISTEN_BRAINZ to ScrobbleSessions.listenBrainzAccount.collectAsState().value,
            ScrobbleProvider.SONOSPHERE to ScrobbleSessions.sonosphereAccount.collectAsState().value,
            ScrobbleProvider.TEAL to ScrobbleSessions.tealAccount.collectAsState().value,
        )
    val scrobbleProviderNames = ScrobbleProvider.entries.associateWith { scrobbleProviderName(it) }
    var scrobbleProvider by remember {
        mutableStateOf(
            if (settings.lastFmSessionExpired) {
                ScrobbleProvider.LAST_FM
            } else {
                ScrobbleProvider.entries.firstOrNull { it.scrobbleEnabled && scrobbleAccounts[it] != null } ?: ScrobbleProvider.LAST_FM
            },
        )
    }
    val selectedScrobbleAccount = scrobbleAccounts[scrobbleProvider]
    val selectedScrobbleReady = scrobbleProvider.scrobbleEnabled && selectedScrobbleAccount != null
    val activeScrobblers = ScrobbleProvider.entries.filter { it.scrobbleEnabled && scrobbleAccounts[it] != null }
    val scrobbleTimingEnabled = activeScrobblers.isNotEmpty()

    builder.page(
        id = SettingsPageId.SCROBBLING,
        title = stringResource(Res.string.scrobbling),
        subtitle =
            settingsPageSubtitle(
                stringResource(Res.string.settings_lastfm_overview),
                integrationStatus(
                    ScrobbleProvider.entries.any { it.scrobbleEnabled },
                    activeScrobblers.joinToString { scrobbleProviderNames.getValue(it) },
                    requiresAccount = true,
                ),
            ),
        icon = MetrolistIcons.Outlined.MusicHistory,
        tone = SettingsTone.ROSE,
        searchTerms = scrobbleProviderNames.values.toList(),
    ) {
        group("scrobbleService", "") {
            choice(
                id = "scrobbleService",
                title = stringResource(Res.string.scrobble_service),
                valueLabel = scrobbleProviderNames.getValue(scrobbleProvider),
                choices = ScrobbleProvider.entries.map { SettingsChoice(it.name, scrobbleProviderNames.getValue(it)) },
                selectedChoiceId = scrobbleProvider.name,
            ) { id -> ScrobbleProvider.entries.firstOrNull { it.name == id }?.let { scrobbleProvider = it } }
        }
        group("scrobbleProvider", scrobbleProviderNames.getValue(scrobbleProvider)) {
            switch(
                id = "scrobbleProviderEnabled",
                title = stringResource(Res.string.scrobble_enable),
                description =
                    stringResource(
                        when (scrobbleProvider) {
                            ScrobbleProvider.LAST_FM -> Res.string.lastfm_enable_description
                            ScrobbleProvider.LISTEN_BRAINZ -> Res.string.listenbrainz_enable_description
                            ScrobbleProvider.SONOSPHERE -> Res.string.sonosphere_enable_description
                            ScrobbleProvider.TEAL -> Res.string.teal_enable_description
                        },
                    ),
                checked = scrobbleProvider.scrobbleEnabled,
            ) { scrobbleProvider.scrobbleEnabled = it }
        }
        group("scrobbleAccount", stringResource(Res.string.account), enabled = scrobbleProvider.scrobbleEnabled) {
            if (selectedScrobbleAccount == null) {
                action(
                    id = "scrobbleLogin",
                    title =
                        stringResource(
                            when (scrobbleProvider) {
                                ScrobbleProvider.LAST_FM -> Res.string.lastfm_connect_account
                                ScrobbleProvider.LISTEN_BRAINZ -> Res.string.listenbrainz_connect_token
                                ScrobbleProvider.SONOSPHERE -> Res.string.sonosphere_connect_token
                                ScrobbleProvider.TEAL -> Res.string.teal_connect_account
                            },
                        ),
                    description =
                        stringResource(
                            when (scrobbleProvider) {
                                ScrobbleProvider.LAST_FM -> Res.string.lastfm_connect_description
                                ScrobbleProvider.LISTEN_BRAINZ -> Res.string.listenbrainz_description
                                ScrobbleProvider.SONOSPHERE -> Res.string.sonosphere_connect_description
                                ScrobbleProvider.TEAL -> Res.string.teal_connect_description
                            },
                        ),
                ) { onOpenLogin(scrobbleProvider) }
            } else {
                if (scrobbleProvider == ScrobbleProvider.LAST_FM && settings.lastFmSessionExpired) {
                    action(
                        id = "lastFmReauth",
                        title = stringResource(Res.string.lastfm_session_expired),
                        description = stringResource(Res.string.lastfm_session_expired_description),
                    ) { onOpenLogin(ScrobbleProvider.LAST_FM) }
                }
                val provider = scrobbleProvider
                action(
                    id = "scrobbleLogout",
                    title =
                        stringResource(
                            when (provider) {
                                ScrobbleProvider.LAST_FM -> Res.string.lastfm_logged_in_as
                                ScrobbleProvider.LISTEN_BRAINZ -> Res.string.listenbrainz_connected_as
                                ScrobbleProvider.SONOSPHERE, ScrobbleProvider.TEAL -> Res.string.scrobble_connected_as
                            },
                            selectedScrobbleAccount.account,
                        ),
                    description = stringResource(Res.string.scrobble_tap_to_disconnect),
                    valueLabel = stringResource(Res.string.logout),
                    confirmationMessage = stringResource(Res.string.account_logout_confirm),
                ) { onDisconnectScrobble(provider) }
            }
        }
        group("scrobbleSettings", stringResource(Res.string.settings), enabled = selectedScrobbleReady) {
            switch(
                id = "scrobbleNowPlaying",
                title = stringResource(Res.string.scrobble_now_playing),
                description =
                    stringResource(
                        when (scrobbleProvider) {
                            ScrobbleProvider.LAST_FM -> Res.string.lastfm_now_playing_description
                            ScrobbleProvider.LISTEN_BRAINZ -> Res.string.listenbrainz_now_playing_description
                            ScrobbleProvider.SONOSPHERE -> Res.string.sonosphere_now_playing_description
                            ScrobbleProvider.TEAL -> Res.string.teal_now_playing_description
                        },
                    ),
                checked = scrobbleProvider.scrobbleNowPlaying,
                enabled = selectedScrobbleReady,
            ) { scrobbleProvider.scrobbleNowPlaying = it }
        }
        group("scrobbleTiming", stringResource(Res.string.advanced), enabled = scrobbleTimingEnabled) {
            slider(
                id = "lastFmDelay",
                title = stringResource(Res.string.scrobble_delay),
                description = stringResource(Res.string.scrobble_delay_description),
                valueLabel =
                    stringResource(
                        Res.string.lastfm_scrobble_percentage,
                        (settings.lastFmDelayPercent * 100).roundToInt(),
                        stringResource(Res.string.percent_symbol),
                    ),
                value = settings.lastFmDelayPercent,
                range = 0.1f..1f,
                steps = 89,
                enabled = scrobbleTimingEnabled,
                valueFormatter = {
                    stringResource(
                        Res.string.lastfm_scrobble_percentage,
                        (it * 100).roundToInt(),
                        stringResource(Res.string.percent_symbol),
                    )
                },
            ) { settings.lastFmDelayPercent = it }
            slider(
                id = "lastFmMinDuration",
                title = stringResource(Res.string.minimum_song_duration),
                description = stringResource(Res.string.scrobble_min_duration_description),
                valueLabel = pluralStringResource(Res.plurals.seconds, settings.lastFmMinDuration, settings.lastFmMinDuration),
                value = settings.lastFmMinDuration.toFloat(),
                range = 10f..600f,
                steps = 589,
                enabled = scrobbleTimingEnabled,
                valueFormatter = { pluralStringResource(Res.plurals.seconds, it.toInt(), it.toInt()) },
            ) { settings.lastFmMinDuration = it.toInt() }
            slider(
                id = "lastFmMaxDelay",
                title = stringResource(Res.string.scrobble_max_delay),
                description = stringResource(Res.string.scrobble_max_delay_description),
                valueLabel = pluralStringResource(Res.plurals.seconds, settings.lastFmMaxDelay, settings.lastFmMaxDelay),
                value = settings.lastFmMaxDelay.toFloat(),
                range = 30f..600f,
                steps = 569,
                enabled = scrobbleTimingEnabled,
                valueFormatter = { pluralStringResource(Res.plurals.seconds, it.toInt(), it.toInt()) },
            ) { settings.lastFmMaxDelay = it.toInt() }
        }
    }

    host.deviceConnect?.let { builder.deviceConnectPage(it) }
    if (remoteApiSupported) {
        builder.remoteApiPage(host.onCopyText, host.onCopySensitiveText, host.onRequestLocalNetworkAccess, host.onMessage)
    }
    if (host.listenTogetherManager != null || host.onOpenListenTogether != null) {
        builder.customPage(
            SettingsPageId.LISTEN_TOGETHER,
            stringResource(Res.string.listen_together),
            settingsPageSubtitle(
                stringResource(Res.string.settings_listen_together_overview),
                integrationStatus(settings.listenTogetherEnabled, settings.listenTogetherUsername, requiresAccount = true),
            ),
            MetrolistIcons.Outlined.Headphones,
            SettingsTone.BLUE,
            searchTerms =
                listOf(
                    stringResource(Res.string.listen_together_description),
                    stringResource(Res.string.username),
                    stringResource(Res.string.listen_together_server),
                    stringResource(Res.string.listen_together_blocked_users),
                    stringResource(Res.string.listen_together_auto_approval_joins),
                    stringResource(Res.string.listen_together_auto_approval_suggestions),
                    stringResource(Res.string.listen_together_sync_volume),
                    stringResource(Res.string.server_logs),
                ),
        )
    }
    host.carLightsSettings?.let { carLightsGroups ->
        builder.page(
            SettingsPageId.CAR_LIGHTS,
            stringResource(Res.string.car_lights_title),
            stringResource(Res.string.settings_car_lights_overview),
            MetrolistIcons.Outlined.DirectionsCar,
            SettingsTone.ORANGE,
            searchTerms =
                listOf(
                    stringResource(Res.string.car_lights_enable),
                    stringResource(Res.string.car_lights_auto_connect),
                    stringResource(Res.string.car_lights_search),
                    stringResource(Res.string.car_lights_zone_central),
                    stringResource(Res.string.car_lights_zone_doors),
                    stringResource(Res.string.car_lights_zone_rear),
                    stringResource(Res.string.car_lights_vivid),
                ),
        ) {
            groups(carLightsGroups)
        }
    }
    builder.rootGroup(
        stringResource(Res.string.integrations),
        *listOfNotNull(
            SettingsPageId.DISCORD,
            SettingsPageId.SCROBBLING,
            SettingsPageId.DEVICE_CONNECT.takeIf { host.deviceConnect != null },
            SettingsPageId.REMOTE_API.takeIf { remoteApiSupported },
            SettingsPageId.LISTEN_TOGETHER.takeIf { host.listenTogetherManager != null || host.onOpenListenTogether != null },
            SettingsPageId.CAR_LIGHTS.takeIf { host.carLightsSettings != null },
        ).toTypedArray(),
    )
    return builder.build()
}

@Composable
internal fun integrationStatus(
    enabled: Boolean,
    account: String? = null,
    requiresAccount: Boolean = false,
): String =
    when {
        !enabled -> stringResource(Res.string.integration_off)
        !account.isNullOrBlank() -> stringResource(Res.string.integration_on_account, account)
        requiresAccount -> stringResource(Res.string.integration_on_signed_out)
        else -> stringResource(Res.string.integration_on)
    }

internal fun buildMobileDiscordPlaybackUpdate(
    playback: IntegrationPlaybackState?,
    settings: Settings,
    unknownArtist: String,
    unknownAlbum: String,
    button1Default: String,
    button2Default: String,
    now: Long = MetrolistClock.nowMs(),
): DiscordPlaybackUpdate =
    DiscordPlaybackUpdate(
        keepConnected = settings.enableDiscordIntegration,
        songId = playback?.song?.id,
        activity =
            if (settings.enableDiscordIntegration && playback != null) {
                buildDiscordActivity(playback, settings, unknownArtist, unknownAlbum, button1Default, button2Default, now)
            } else {
                null
            },
        isPlaying = playback?.isPlaying == true,
        isLoading = playback?.isLoading == true,
    )

internal fun buildDiscordActivity(
    playback: IntegrationPlaybackState,
    settings: Settings,
    unknownArtist: String = "",
    unknownAlbum: String = "",
    button1Default: String,
    button2Default: String,
    now: Long = MetrolistClock.nowMs(),
): DiscordActivity {
    val song = playback.song
    val artist = song.artists.joinToString { it.name }.ifBlank { unknownArtist }
    val duration = playback.durationMs.takeIf { it > 0 } ?: song.duration?.times(1000L).orEmptyDuration()
    val timestamps =
        discordPlaybackTimestamps(
            now,
            playback.positionMs,
            duration,
            playback.playbackSpeed,
            playback.isPlaying && !playback.isLoading,
        )
    return DiscordActivityBuilder.build(
        song = song,
        artistName = artist,
        albumName = song.album?.name,
        artistThumbnail =
            if (settings.discordRpcShowArtistIcon) {
                playback.artistArtworkUrl ?: song.artists.firstOrNull()?.thumbnail
            } else {
                null
            },
        songTitle = song.title,
        startTimestamp = timestamps.start,
        endTimestamp = timestamps.end,
        advancedMode = settings.discordAdvancedMode,
        activityType = settings.discordActivityType.toIntOrNull() ?: 2,
        activityName = settings.discordActivityName,
        stateTemplate = settings.discordStateTemplate,
        detailsTemplate = settings.discordDetailsTemplate,
        albumTemplate = settings.discordAlbumTemplate,
        btn1Enabled = settings.discordButton1Enabled,
        btn1Label = resolveDiscordButtonLabel(settings.discordButton1Text, DiscordDefaults.BUTTON1_LABEL, button1Default),
        btn1Url = settings.discordButton1Url,
        btn2Enabled = settings.discordButton2Enabled,
        btn2Label = resolveDiscordButtonLabel(settings.discordButton2Text, DiscordDefaults.BUTTON2_LABEL, button2Default),
        btn2Url = settings.discordButton2Url,
        basicBtn1Label = button1Default,
        basicBtn2Label = button2Default,
        unknownAlbum = unknownAlbum,
    )
}

private fun Long?.orEmptyDuration(): Long = this ?: 0

/** Strings the Discord presence preview, editors and refresh action share. */
private data class DiscordPresenceStrings(
    val unknownArtist: String,
    val unknownAlbum: String,
    val button1Default: String,
    val button2Default: String,
    val refreshQueued: String,
    val refreshRateLimited: String,
    val refreshError: String,
)

@Composable
private fun rememberDiscordPresenceStrings(): DiscordPresenceStrings =
    DiscordPresenceStrings(
        unknownArtist = stringResource(Res.string.unknown_artist),
        unknownAlbum = stringResource(Res.string.discord_unknown_album),
        button1Default = stringResource(Res.string.discord_button1_text_default),
        button2Default = stringResource(Res.string.discord_button2_text_default),
        refreshQueued = stringResource(Res.string.discord_refresh_queued),
        refreshRateLimited = stringResource(Res.string.discord_refresh_rate_limited),
        refreshError = stringResource(Res.string.discord_refresh_error),
    )

private suspend fun refreshDiscordPresence(
    host: SharedIntegrationsHost,
    strings: DiscordPresenceStrings,
): DiscordRpcManager.RefreshResult {
    val playback = host.playback?.copy(positionMs = host.currentPositionMs())
    val result =
        if (playback == null) {
            DiscordRpcManager.refreshPresence()
        } else {
            DiscordRpcManager.refreshPresence(
                buildDiscordActivity(
                    playback,
                    Settings.shared,
                    unknownArtist = strings.unknownArtist,
                    unknownAlbum = strings.unknownAlbum,
                    button1Default = strings.button1Default,
                    button2Default = strings.button2Default,
                ),
                playback.song.id,
                playback.isPlaying && !playback.isLoading,
                isLoading = playback.isLoading,
            )
        }
    host.onMessage(
        when (result) {
            DiscordRpcManager.RefreshResult.Queued -> strings.refreshQueued

            DiscordRpcManager.RefreshResult.RateLimited -> strings.refreshRateLimited

            DiscordRpcManager.RefreshResult.NotReady,
            DiscordRpcManager.RefreshResult.Error,
            -> strings.refreshError
        },
    )
    return result
}

@Composable
private fun DiscordErrorPanel(
    error: DiscordErrorInfo,
    host: SharedIntegrationsHost,
    enabled: Boolean,
) {
    val message = discordErrorMessage(error.type)
    val errorTitle = stringResource(Res.string.error_title)
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(MetrolistIcons.Outlined.Warning, null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(12.dp))
            Text(message, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            IconButton(onClick = DiscordRpcManager::clearLastError, enabled = enabled, shapes = IconButtonDefaults.shapes()) {
                Icon(MetrolistIcons.Default.Close, stringResource(Res.string.dismiss))
            }
        }
        TextButton(onClick = { host.onCopyText(errorTitle, message) }, enabled = enabled, shapes = ButtonDefaults.shapes()) {
            Icon(MetrolistIcons.Outlined.ContentCopy, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.copy))
        }
    }
}

@Composable
private fun discordErrorMessage(type: String): String =
    stringResource(
        when (type) {
            "discord_error_denied" -> Res.string.discord_error_denied
            "discord_error_connection_failed" -> Res.string.discord_error_connection_failed
            "discord_error_activity_rejected" -> Res.string.discord_error_activity_rejected
            "discord_error_gateway_configuration" -> Res.string.discord_error_gateway_configuration
            "discord_error_no_browser" -> Res.string.discord_error_no_browser
            "discord_error_token_exchange_failed" -> Res.string.discord_error_token_exchange_failed
            "discord_error_token_refresh_failed" -> Res.string.discord_error_token_refresh_failed
            "discord_error_invalid_scope" -> Res.string.discord_error_invalid_scope
            "discord_error_timeout" -> Res.string.discord_error_timeout
            "discord_error_missing_code" -> Res.string.discord_error_missing_code
            else -> Res.string.discord_refresh_error
        },
    )

@Composable
private fun ScrobbleLoginDialog(
    provider: ScrobbleProvider,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    onConnected: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val username = remember(provider) { TextFieldState() }
    val credentialState = remember(provider) { TextFieldState("") }
    val credential = credentialState.text.toString()
    val serverUrl = remember(provider) { TextFieldState(Settings.shared.listenBrainzApiUrl) }
    var connecting by remember(provider) { mutableStateOf(false) }
    var error by remember(provider) { mutableStateOf<String?>(null) }
    val needsUsername = provider == ScrobbleProvider.LAST_FM || provider == ScrobbleProvider.TEAL
    val invalidLastFm = stringResource(Res.string.lastfm_invalid_credentials)
    val connectionFailed = stringResource(Res.string.scrobble_connection_failed)
    val lastFmServiceError = stringResource(Res.string.lastfm_service_error)
    val invalidLastFmSession = stringResource(Res.string.lastfm_login_session_invalid)
    val listenBrainzFailed = stringResource(Res.string.listenbrainz_connect_failed)
    val invalidServerUrl = stringResource(Res.string.listenbrainz_invalid_server_url)
    val invalidTeal = stringResource(Res.string.teal_invalid_credentials)
    val tokenUrl =
        when (provider) {
            ScrobbleProvider.LAST_FM -> null
            ScrobbleProvider.LISTEN_BRAINZ -> "https://listenbrainz.org/settings/"
            ScrobbleProvider.SONOSPHERE -> "https://sonosphere.fm/settings/applications"
            ScrobbleProvider.TEAL -> "https://bsky.app/settings/app-passwords"
        }

    AlertDialog(
        onDismissRequest = { if (!connecting) onDismiss() },
        title = {
            Text(
                stringResource(
                    when (provider) {
                        ScrobbleProvider.LAST_FM -> Res.string.lastfm_connect_title
                        ScrobbleProvider.LISTEN_BRAINZ -> Res.string.listenbrainz_connect_title
                        ScrobbleProvider.SONOSPHERE -> Res.string.sonosphere_connect_title
                        ScrobbleProvider.TEAL -> Res.string.teal_connect_title
                    },
                ),
            )
        },
        text = {
            Column(modifier = Modifier.width(IntrinsicSize.Min), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (provider == ScrobbleProvider.TEAL) {
                    Text(stringResource(Res.string.teal_public_notice), style = MaterialTheme.typography.bodyMedium)
                }
                if (needsUsername) {
                    OutlinedTextField(
                        state = username,
                        modifier = Modifier.semantics { contentType = ContentType.Username },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        label = {
                            Text(stringResource(if (provider == ScrobbleProvider.TEAL) Res.string.teal_handle else Res.string.username))
                        },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        enabled = !connecting,
                    )
                }
                OutlinedSecureTextField(
                    state = credentialState,
                    modifier = Modifier.semantics { contentType = ContentType.Password },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    label = {
                        Text(
                            stringResource(
                                when (provider) {
                                    ScrobbleProvider.LAST_FM -> Res.string.password
                                    ScrobbleProvider.LISTEN_BRAINZ -> Res.string.listenbrainz_user_token
                                    ScrobbleProvider.SONOSPHERE -> Res.string.sonosphere_token
                                    ScrobbleProvider.TEAL -> Res.string.teal_app_password
                                },
                            ),
                        )
                    },
                    enabled = !connecting,
                    textObfuscationMode = TextObfuscationMode.Hidden,
                )
                if (provider == ScrobbleProvider.LISTEN_BRAINZ) {
                    OutlinedTextField(
                        state = serverUrl,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                        label = { Text(stringResource(Res.string.listenbrainz_server_url)) },
                        placeholder = { Text(ListenBrainz.DEFAULT_API_ROOT) },
                        supportingText = { Text(stringResource(Res.string.listenbrainz_server_url_description)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        enabled = !connecting,
                    )
                }
                tokenUrl?.let { url ->
                    TextButton(onClick = { onOpenUrl(url) }, shapes = ButtonDefaults.shapes()) {
                        Text(
                            stringResource(
                                when (provider) {
                                    ScrobbleProvider.SONOSPHERE -> Res.string.sonosphere_token
                                    ScrobbleProvider.TEAL -> Res.string.teal_app_password
                                    else -> Res.string.listenbrainz_user_token
                                },
                            ),
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(MetrolistIcons.AutoMirrored.Filled.OpenInNew, stringResource(Res.string.open_website))
                    }
                }
                TextButton(
                    onClick = {
                        onOpenUrl(
                            when (provider) {
                                ScrobbleProvider.LAST_FM -> "https://www.last.fm/join"
                                ScrobbleProvider.LISTEN_BRAINZ -> "https://listenbrainz.org/login/musicbrainz/?login_hint=register"
                                ScrobbleProvider.SONOSPHERE -> "https://sonosphere.fm/join"
                                ScrobbleProvider.TEAL -> "https://bsky.app/"
                            },
                        )
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.scrobble_create_account))
                    Spacer(Modifier.width(8.dp))
                    Icon(MetrolistIcons.AutoMirrored.Filled.OpenInNew, stringResource(Res.string.open_website))
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !connecting && credential.isNotBlank() && (!needsUsername || username.text.isNotBlank()),
                onClick = {
                    connecting = true
                    error = null
                    scope.launch {
                        when (provider) {
                            ScrobbleProvider.LAST_FM -> {
                                LastFM
                                    .getMobileSession(GlobalYouTube.client, username.text.toString().trim(), credential)
                                    .onSuccess { response ->
                                        val session = response.session
                                        if (session == null) {
                                            error = invalidLastFmSession
                                        } else {
                                            ScrobbleSessions.connectLastFm(session.name, session.key)
                                            onConnected()
                                        }
                                    }.onFailure {
                                        error =
                                            when (it.lastFmLoginFailure()) {
                                                LastFmLoginFailure.INVALID_CREDENTIALS -> invalidLastFm
                                                LastFmLoginFailure.CONNECTION -> connectionFailed
                                                LastFmLoginFailure.SERVICE -> lastFmServiceError
                                            }
                                    }
                            }

                            ScrobbleProvider.LISTEN_BRAINZ -> {
                                val apiRoot = ListenBrainz.normalizeApiRoot(serverUrl.text.toString())
                                if (apiRoot == null) {
                                    error = invalidServerUrl
                                } else {
                                    ListenBrainz
                                        .validateToken(GlobalYouTube.client, credential.trim(), apiRoot)
                                        .onSuccess { user ->
                                            ScrobbleSessions.connectListenBrainz(user.username, credential.trim(), apiRoot)
                                            onConnected()
                                        }.onFailure {
                                            error = listenBrainzFailed
                                        }
                                }
                            }

                            ScrobbleProvider.SONOSPHERE -> {
                                ListenBrainz
                                    .validateToken(GlobalYouTube.client, credential.trim(), ListenBrainz.SONOSPHERE_API_ROOT)
                                    .onSuccess { user ->
                                        ScrobbleSessions.connectSonosphere(user.username, credential.trim())
                                        onConnected()
                                    }.onFailure {
                                        error = connectionFailed
                                    }
                            }

                            ScrobbleProvider.TEAL -> {
                                TealFm
                                    .login(GlobalYouTube.client, username.text.toString(), credential.trim())
                                    .onSuccess { session ->
                                        ScrobbleSessions.connectTeal(session, credential.trim())
                                        onConnected()
                                    }.onFailure {
                                        error =
                                            if (it is ScrobbleApiException && it.disposition != ScrobbleFailureDisposition.RETRY) {
                                                invalidTeal
                                            } else {
                                                connectionFailed
                                            }
                                    }
                            }
                        }
                        connecting = false
                    }
                },
                shapes = ButtonDefaults.shapes(),
            ) {
                if (connecting) {
                    LoadingIndicator(Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(Res.string.connect))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !connecting,
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(Res.string.cancel)) }
        },
    )
}
