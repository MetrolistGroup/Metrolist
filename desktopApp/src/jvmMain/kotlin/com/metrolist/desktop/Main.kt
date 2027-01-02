/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:Suppress("FunctionName")

@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalComposeUiApi::class,
    ExperimentalFoundationApi::class,
)

package com.metrolist.desktop

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import coil3.compose.setSingletonImageLoaderFactory
import com.materialkolor.ktx.isLight
import com.materialkolor.utils.ColorUtils
import com.metrolist.desktop.backup.DesktopAutomaticBackupScheduler
import com.metrolist.desktop.backup.DesktopBackupRestoreManager
import com.metrolist.desktop.crash.DesktopCrashRecovery
import com.metrolist.desktop.crash.WaylandFailure
import com.metrolist.desktop.deviceconnect.DesktopDeviceConnect
import com.metrolist.desktop.di.composeStateModule
import com.metrolist.desktop.history.HistoryRepository
import com.metrolist.desktop.input.DesktopShortcutLayer
import com.metrolist.desktop.input.initializeLinuxX11Threading
import com.metrolist.desktop.state.DesktopLocaleManager
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.DesktopNavigation
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.auth.AuthState
import com.metrolist.desktop.state.content.HomeState
import com.metrolist.desktop.state.content.LibraryContentState
import com.metrolist.desktop.state.content.LibraryState
import com.metrolist.desktop.state.playback.DesktopPlaybackController
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.storage.DesktopApiDownloads
import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.desktop.storage.DownloadState
import com.metrolist.desktop.storage.SongCacheManager
import com.metrolist.desktop.ui.DesktopDensityProvider
import com.metrolist.desktop.ui.components.DesktopMenuBar
import com.metrolist.desktop.ui.components.DesktopPlayerVisibility
import com.metrolist.desktop.ui.components.DesktopScrollableBox
import com.metrolist.desktop.ui.components.DesktopTitleBarHeight
import com.metrolist.desktop.ui.components.FloatingSearchOverlay
import com.metrolist.desktop.ui.components.FullscreenPlayerView
import com.metrolist.desktop.ui.components.LocalCaptionBarInsets
import com.metrolist.desktop.ui.components.MiniplayerWindow
import com.metrolist.desktop.ui.components.ShortcutsOverlay
import com.metrolist.desktop.ui.components.TokenLoginDialog
import com.metrolist.desktop.ui.components.UpdateArtworkTheme
import com.metrolist.desktop.ui.components.VideoFullscreenOverlay
import com.metrolist.desktop.ui.layouts.ExpressLayout
import com.metrolist.desktop.ui.layouts.FocusedLayout
import com.metrolist.desktop.ui.layouts.LayoutUtils
import com.metrolist.desktop.ui.screens.DesktopOnboarding
import com.metrolist.desktop.ui.screens.LastFmArtistBrowser
import com.metrolist.desktop.ui.screens.LastFmArtistBrowserHost
import com.metrolist.desktop.ui.screens.LoginDialog
import com.metrolist.desktop.ui.screens.settings.ApplicationLogsDialog
import com.metrolist.desktop.ui.screens.settings.IntegrationsOverlay
import com.metrolist.desktop.ui.screens.settings.SettingsOverlay
import com.metrolist.desktop.ui.theme.MetrolistTheme
import com.metrolist.desktop.update.RunningAppImage
import com.metrolist.desktop.utils.AppLogger
import com.metrolist.desktop.utils.ComposeTrayManager
import com.metrolist.desktop.utils.DesktopImageLoader
import com.metrolist.desktop.utils.DesktopNativeCrashRecovery
import com.metrolist.desktop.utils.DesktopSingleInstance
import com.metrolist.desktop.utils.DesktopStartup
import com.metrolist.desktop.utils.DesktopUrlHandler
import com.metrolist.desktop.utils.LinuxPortalStartup
import com.metrolist.desktop.utils.MINIMIZED_ARGUMENT
import com.metrolist.desktop.utils.MacDockIcon
import com.metrolist.desktop.utils.MatugenColors
import com.metrolist.desktop.utils.NativeMemoryTrimmer
import com.metrolist.desktop.utils.STOP_OMARCHY_URL
import com.metrolist.desktop.utils.SentryManager
import com.metrolist.desktop.utils.SkiaCacheCleaner
import com.metrolist.desktop.utils.SystemAccessibilityEffect
import com.metrolist.desktop.utils.SystemMediaManager
import com.metrolist.desktop.utils.TaskbarProgressManager
import com.metrolist.desktop.utils.ThemeUtils
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.desktop.utils.WindowsAppIdentity
import com.metrolist.desktop.utils.allowMainQueueInAwtRunLoop
import com.metrolist.desktop.utils.configureDesktopJvmErrorFile
import com.metrolist.desktop.utils.configureLinuxWebKitRenderer
import com.metrolist.desktop.utils.desktopRenderApiOverride
import com.metrolist.desktop.utils.desktopRestartCommand
import com.metrolist.desktop.utils.isDesktopPlatformSupported
import com.metrolist.desktop.utils.isOmarchy
import com.metrolist.desktop.utils.openStopOmarchy
import com.metrolist.desktop.utils.prepareDesktopRelaunch
import com.metrolist.desktop.utils.reexecLinuxProcess
import com.metrolist.desktop.window.DesktopContentVisibility
import com.metrolist.desktop.window.DesktopWindow
import com.metrolist.desktop.window.DesktopWindowScope
import com.metrolist.desktop.window.DisplayWakeLockEffect
import com.metrolist.desktop.window.IconResources
import com.metrolist.desktop.window.LinuxWindowFrame
import com.metrolist.desktop.window.WindowFrame
import com.metrolist.desktop.window.WindowFrameStyle
import com.metrolist.desktop.window.WindowVisibility
import com.metrolist.desktop.window.asComposeFrameWindowScope
import com.metrolist.desktop.window.desktopApplication
import com.metrolist.desktop.window.findRenderApi
import com.metrolist.desktop.window.findSkiaLayer
import com.metrolist.desktop.window.jna.User32Extend
import com.metrolist.desktop.window.jna.primaryDisplayAdapterName
import com.metrolist.desktop.window.restoreWindowPosition
import com.metrolist.desktop.window.runOnDesktopUiThread
import com.metrolist.desktop.window.setWindowPlacement
import com.metrolist.desktop.youtube.DesktopPageBoundTokenHost
import com.metrolist.desktop.youtube.DesktopPageBoundTokenRuntime
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.api.lastfm.LastFM
import com.metrolist.shared.auth.YouTubeSessionState
import com.metrolist.shared.crash.redactCrashReport
import com.metrolist.shared.db.DatabaseDowngradeException
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.discord.DiscordRpcManager
import com.metrolist.shared.discord.observeDiscordInitialization
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_login
import com.metrolist.shared.generated.resources.action_not_now
import com.metrolist.shared.generated.resources.app_name
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.continue_playback_message
import com.metrolist.shared.generated.resources.continue_playback_title
import com.metrolist.shared.generated.resources.copy
import com.metrolist.shared.generated.resources.desktop_display_unavailable
import com.metrolist.shared.generated.resources.desktop_omarchy_unsupported
import com.metrolist.shared.generated.resources.desktop_platform_unsupported
import com.metrolist.shared.generated.resources.lastfm_session_expired_description
import com.metrolist.shared.generated.resources.lastfm_session_expired_title
import com.metrolist.shared.generated.resources.learn_more
import com.metrolist.shared.generated.resources.logo_foreground
import com.metrolist.shared.generated.resources.ok
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.playback_error
import com.metrolist.shared.generated.resources.technical_information
import com.metrolist.shared.generated.resources.window_title_now_playing
import com.metrolist.shared.generated.resources.youtube_session_expired_message
import com.metrolist.shared.generated.resources.youtube_session_expired_title
import com.metrolist.shared.network.SystemProxySelector
import com.metrolist.shared.network.WindowsTrustStore
import com.metrolist.shared.network.cancelCallsInOfflineMode
import com.metrolist.shared.playlist.PendingPlaylistAdds
import com.metrolist.shared.remoteapi.RemoteApiHost
import com.metrolist.shared.repository.LyricsRepository
import com.metrolist.shared.scrobble.ScrobbleSessions
import com.metrolist.shared.settings.AppLayout
import com.metrolist.shared.settings.LibraryFilterType
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.awaitDesktopCredentialChanges
import com.metrolist.shared.settings.awaitDesktopCredentialRetry
import com.metrolist.shared.settings.defaultOpenTabRoot
import com.metrolist.shared.settings.defaultOpenTabScreen
import com.metrolist.shared.settings.desktopDefaultOpenTab
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.settings.flushDesktopCredentialWarnings
import com.metrolist.shared.settings.flushDesktopSettings
import com.metrolist.shared.settings.recoverDesktopCredentials
import com.metrolist.shared.settings.refreshRecoveredDesktopCredentials
import com.metrolist.shared.state.GlobalInnerTube
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.state.SongUploadQueue
import com.metrolist.shared.state.applyContentRegion
import com.metrolist.shared.state.coreModule
import com.metrolist.shared.storage.DesktopAnimatedArtworkCache
import com.metrolist.shared.ui.YouTubeSyncSnackbar
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.HomeLoadingPlaceholder
import com.metrolist.shared.ui.components.LoadingScreen
import com.metrolist.shared.ui.components.LocalDownloadedSongIds
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.components.PlaylistCollaborationDialogs
import com.metrolist.shared.ui.components.PlaylistSaveFeedback
import com.metrolist.shared.ui.components.PlaylistSnackbarHost
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.navigation.LocalNavigationContainerState
import com.metrolist.shared.ui.navigation.LocalNavigator
import com.metrolist.shared.ui.navigation.NavigationContentProvider
import com.metrolist.shared.ui.navigation.Navigator
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.rememberNavigationState
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.screens.SupportPrompt
import com.metrolist.shared.ui.settings.SettingsPageId
import com.metrolist.shared.ui.theme.AppMotionDurationScale
import com.metrolist.shared.ui.utils.LocalDesktopScrollableBox
import com.metrolist.shared.ui.utils.LocalMouseScrollFactors
import com.metrolist.shared.ui.utils.desktopMouseScrollFactors
import com.metrolist.shared.ui.utils.softwareRendering
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.utils.PortableMode
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.utils.isCrashReportingAvailable
import com.metrolist.shared.youtube.di.sharedModule
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import dev.nucleusframework.core.runtime.NucleusApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skiko.GraphicsApi
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import sun.misc.Signal
import sun.misc.SignalHandler
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.desktop.AppReopenedListener
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.coroutines.resume
import kotlin.system.exitProcess
import java.awt.Color as AwtColor

@Composable
fun DesktopWindowScope.App(
    navigator: Navigator,
    playbackController: DesktopPlaybackController,
    onMaximized: () -> Unit,
    toggleWindowFullscreen: () -> Unit,
    checkDarkMode: (Boolean) -> Unit,
    isLinux: Boolean = false,
) {
    val clipboard = LocalClipboard.current
    DisposableEffect(clipboard) {
        AppState.bindClipboard(clipboard)
        onDispose { AppState.unbindClipboard(clipboard) }
    }
    val downloadStates = LibraryState.downloadStates
    val downloadedSongIds = remember(downloadStates) { downloadStates.filterValues { it == DownloadState.DOWNLOADED }.keys }
    NavigationContentProvider(
        LocalNavigator provides navigator,
        LocalNavigationContainerState provides navigator.state.containers,
        LocalPlaybackController provides playbackController,
        LocalDownloadedSongIds provides downloadedSongIds,
        LocalDesktopScrollableBox provides { state, modifier, scrollbarPadding, content ->
            DesktopScrollableBox(state, modifier, scrollbarPadding, content)
        },
        LocalMouseScrollFactors provides desktopMouseScrollFactors(LocalDensity.current),
    ) {
        AppContent(navigator, onMaximized, toggleWindowFullscreen, checkDarkMode, isLinux)
    }
}

@Composable
private fun DesktopWindowScope.AppContent(
    navigator: Navigator,
    onMaximized: () -> Unit,
    toggleWindowFullscreen: () -> Unit,
    checkDarkMode: (Boolean) -> Unit,
    isLinux: Boolean,
) {
    MetrolistTheme {
        val colorScheme = MaterialTheme.colorScheme
        ThemeWindowBackground(colorScheme.background)
        val isExpandedPlayerVisible = PlayerState.currentTrack != null && PlayerState.isExpanded
        val playerVisibility = remember { MutableTransitionState(isExpandedPlayerVisible) }
        playerVisibility.targetState = isExpandedPlayerVisible
        val playerObscuresContent = isExpandedPlayerVisible && playerVisibility.currentState && playerVisibility.isIdle
        var settingsFullyVisible by remember { mutableStateOf(false) }
        val settingsObscuresContent = UiState.showSettings && settingsFullyVisible
        DisplayWakeLockEffect(contentObscured = { UiState.showSettings && settingsFullyVisible })
        val isDarkCaption =
            if (isExpandedPlayerVisible && !UiState.showSettings && !UiState.isRefreshingApp) {
                Settings.shared.displayedPlayerBackgroundStyle != PlayerBackgroundStyle.SOLID || !colorScheme.surfaceContainer.isLight()
            } else {
                !colorScheme.background.isLight()
            }
        SideEffect { checkDarkMode(isDarkCaption) }
        var onboardingComplete by remember { mutableStateOf(Settings.shared.desktopOnboardingComplete) }
        if (!onboardingComplete) {
            DesktopOnboarding { sendCrashReports, openLogin ->
                if (isCrashReportingAvailable()) {
                    if (Settings.shared.desktopPendingOnboardingSentryConsent.isNotBlank()) {
                        Settings.shared.desktopPendingOnboardingSentryConsent = sendCrashReports.toString()
                    }
                    Settings.shared.sentryEnabled = sendCrashReports
                }
                Settings.shared.desktopOnboardingComplete = true
                applicationScope.launch(Dispatchers.IO) { SentryManager.initialize() }
                if (openLogin) {
                    UiState.showSignIn = true
                    UiState.showSwitchChannel = false
                }
                onboardingComplete = true
            }
            return@MetrolistTheme
        }
        val rootFocusRequester = remember { FocusRequester() }
        val contentFocusRequester = remember { FocusRequester() }
        var isRootFocused by remember { mutableStateOf(false) }
        var isPlayerBackgroundFocused by remember { mutableStateOf(false) }
        val lastFmBrowser = remember { LastFmArtistBrowser().also { LastFM.renderedPageLoader = it::load } }
        setSingletonImageLoaderFactory { context ->
            DesktopImageLoader.create(context)
        }
        UpdateArtworkTheme()
        SupportPrompt()
        val matugenEnabled = Settings.shared.matugenTheme
        LaunchedEffect(matugenEnabled) {
            if (matugenEnabled) MatugenColors.watch()
        }
        LaunchedEffect(colorScheme) {
            try {
                val bg = colorScheme.background.toArgb()
                val fg = colorScheme.onSurface.toArgb()
                val border = colorScheme.outline.toArgb()
                val dark = colorScheme.background.luminance() < 0.5f
                ComposeTrayManager.setThemeColors(bg, fg, border, dark)
                if (!isLinux) {
                    awtWindow?.background = colorScheme.background.toAwtColor()
                }
            } catch (_: Exception) {
            }
        }
        var searchWasOpen by remember { mutableStateOf(false) }
        LaunchedEffect(UiState.showFloatingSearch) {
            if (UiState.showFloatingSearch) {
                searchWasOpen = true
            } else if (searchWasOpen) {
                contentFocusRequester.requestFocus()
                searchWasOpen = false
            }
        }
        LaunchedEffect(isExpandedPlayerVisible) {
            if (!isExpandedPlayerVisible && !UiState.showFloatingSearch) rootFocusRequester.requestFocus()
        }
        // macOS rounds the window frame itself when it draws the title bar, so clipping the content
        // there only exposes the stock light layer in the corner.
        val windowCornerRadius =
            if (OsUtil.isMac && !Settings.shared.enableSystemWindowFrame && !UiState.isMaximized) {
                10.dp
            } else {
                0.dp
            }
        val outlineColor =
            if (!UiState.isMaximized) {
                if (isLinux) {
                    if (UiState.isWindowFocused) {
                        colorScheme.outlineVariant
                    } else {
                        colorScheme.outlineVariant.copy(
                            alpha = 0.5f,
                        )
                    }
                } else {
                    if (UiState.isWindowFocused) colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent
                }
            } else {
                Color.Transparent
            }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .focusRequester(contentFocusRequester)
                    .focusRestorer(rootFocusRequester)
                    .focusGroup()
                    .clip(RoundedCornerShape(windowCornerRadius)),
        ) {
            LastFmArtistBrowserHost(lastFmBrowser)
            if (!OsUtil.isWindows) DesktopPageBoundTokenHost(GlobalContext.get().get<DesktopPageBoundTokenRuntime>())
            if (UiState.showIntegrationsSettings) {
                IntegrationsOverlay(colorScheme)
            }
            PopupVisibility(visible = UiState.showLogViewer) {
                ApplicationLogsDialog(onDismiss = { UiState.showLogViewer = false })
            }
            PopupVisibility(visible = UiState.showTokenLogin) {
                TokenLoginDialog(
                    onDismiss = { UiState.showTokenLogin = false },
                    onSaved = {
                        UiState.showTokenLogin = false
                        UiState.appRefreshKey++
                    },
                )
            }
            if (UiState.showSignIn || UiState.showSwitchChannel) {
                val isSwitchingChannel = UiState.showSwitchChannel
                LoginDialog(
                    onDismissRequest = {
                        UiState.showSignIn = false
                        UiState.showSwitchChannel = false
                    },
                    onCredentialsSaved = {
                        AuthState.onCredentialsSaved()
                        UiState.appRefreshKey++
                    },
                    onUseTokenLogin = {
                        UiState.showSignIn = false
                        UiState.showSwitchChannel = false
                        UiState.showTokenLogin = true
                    },
                    isSwitchingChannel = isSwitchingChannel,
                )
            }
            PopupVisibility(visible = YouTubeSessionState.showExpiredSessionNotice.collectAsState().value) {
                AlertDialog(
                    onDismissRequest = YouTubeSessionState::dismissExpiredSessionNotice,
                    title = { Text(stringResource(Res.string.youtube_session_expired_title)) },
                    text = {
                        Text(
                            stringResource(Res.string.youtube_session_expired_message),
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                YouTubeSessionState.dismissExpiredSessionNotice()
                                UiState.showSignIn = true
                                UiState.showSwitchChannel = false
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(stringResource(Res.string.action_login))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = YouTubeSessionState::dismissExpiredSessionNotice, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(Res.string.action_not_now))
                        }
                    },
                )
            }
            PopupVisibility(
                visible =
                    ScrobbleSessions.showLastFmExpiredNotice.collectAsState().value &&
                        !YouTubeSessionState.showExpiredSessionNotice.collectAsState().value,
            ) {
                AlertDialog(
                    onDismissRequest = ScrobbleSessions::dismissLastFmExpiredNotice,
                    title = { Text(stringResource(Res.string.lastfm_session_expired_title)) },
                    text = { Text(stringResource(Res.string.lastfm_session_expired_description)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                ScrobbleSessions.dismissLastFmExpiredNotice()
                                UiState.integrationsInitialPage = SettingsPageId.SCROBBLING
                                UiState.showIntegrationsSettings = true
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(stringResource(Res.string.action_login))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = ScrobbleSessions::dismissLastFmExpiredNotice, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(Res.string.action_not_now))
                        }
                    },
                )
            }
            PopupVisibility(visible = PlayerState.showPlayerError) {
                AlertDialog(
                    onDismissRequest = { PlayerState.showPlayerError = false },
                    title = { Text(stringResource(Res.string.playback_error)) },
                    text = {
                        val details = PlayerState.playerErrorDetails
                        Column(Modifier.heightIn(max = 360.dp).verticalScrollWithDrag(rememberScrollState())) {
                            Text(PlayerState.playerErrorMessage)
                            if (details.isNotBlank()) {
                                Text(
                                    stringResource(Res.string.technical_information),
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                                )
                                SelectionContainer {
                                    Text(details, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { PlayerState.showPlayerError = false }, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(Res.string.ok))
                        }
                    },
                    dismissButton =
                        PlayerState.playerErrorDetails.takeIf { it.isNotBlank() }?.let { details ->
                            {
                                TextButton(
                                    onClick = { AppState.copyToClipboard("${PlayerState.playerErrorMessage}\n\n$details") },
                                    shapes = ButtonDefaults.shapes(),
                                ) {
                                    Text(stringResource(Res.string.copy))
                                }
                            }
                        },
                )
            }
            PopupVisibility(visible = PlayerState.showContinuePlaybackPrompt) {
                AlertDialog(
                    onDismissRequest = { PlayerState.dismissContinuePlaybackPrompt() },
                    title = { Text(stringResource(Res.string.continue_playback_title)) },
                    text = {
                        Text(stringResource(Res.string.continue_playback_message, PlayerState.currentTrack?.title.orEmpty()))
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                PlayerState.showContinuePlaybackPrompt = false
                                PlayerState.play()
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(stringResource(Res.string.play))
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { PlayerState.dismissContinuePlaybackPrompt() },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(stringResource(Res.string.action_not_now))
                        }
                    },
                )
            }
            DesktopShortcutLayer(
                clearPointerFocus = { rootFocusRequester.requestFocus() },
                onForward = { navigator.goForward() },
                modifier = Modifier.fillMaxSize(),
                isPlaybackBackgroundFocused = {
                    isRootFocused || (isExpandedPlayerVisible && isPlayerBackgroundFocused)
                },
                // Reloading a page closes the expanded player, which covers that page.
                onRefresh = { if (!isExpandedPlayerVisible) LayoutUtils.refreshAction(navigator.state.currentRoute)?.invoke() },
                toggleWindowFullscreen = toggleWindowFullscreen,
            ) {
                // Inside the layer so Compose shortcuts on native Wayland reach it while it holds focus.
                Box(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(LocalCaptionBarInsets.current.only(WindowInsetsSides.Top))
                        .focusRequester(rootFocusRequester)
                        .onFocusChanged { isRootFocused = it.isFocused }
                        .focusable()
                        .pointerInput(rootFocusRequester) {
                            detectTapGestures { rootFocusRequester.requestFocus() }
                        },
                )
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(windowCornerRadius))
                            .background(colorScheme.background),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .border(
                                        if (UiState.isMaximized || Settings.shared.enableSystemWindowFrame) 0.dp else 1.dp,
                                        outlineColor,
                                        RoundedCornerShape(windowCornerRadius),
                                    ),
                        ) {
                            DesktopContentVisibility(obscured = playerObscuresContent || settingsObscuresContent) {
                                key(UiState.appRefreshKey) {
                                    when (Settings.shared.appLayout) {
                                        AppLayout.COMFORTABLE,
                                        AppLayout.EXPRESS,
                                        -> ExpressLayout(onMaximized, toggleWindowFullscreen) { rootFocusRequester.requestFocus() }

                                        AppLayout.DYNAMIC,
                                        AppLayout.FOCUSED,
                                        -> FocusedLayout(onMaximized, toggleWindowFullscreen) { rootFocusRequester.requestFocus() }
                                    }
                                }
                            }
                        }
                    }
                }
                DesktopContentVisibility(obscured = settingsObscuresContent) {
                    DesktopPlayerVisibility(visible = isExpandedPlayerVisible, visibleState = playerVisibility) {
                        FullscreenPlayerView(
                            seedColor = UiState.seedColor,
                            toggleFullscreen = { toggleWindowFullscreen() },
                            onBackgroundFocusChanged = { isPlayerBackgroundFocused = it },
                        )
                    }
                }
                // Inside the shortcut layer so focused overlay controls receive shortcuts on native Wayland.
                VideoFullscreenOverlay(colorScheme, toggleWindowFullscreen)
            }
            if (UiState.isRefreshingApp) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = colorScheme.surface.copy(alpha = 0.94f),
                ) {
                    LoadingScreen()
                }
            }
            PopupVisibility(visible = UiState.showSettings, onFullyVisible = { settingsFullyVisible = it }) {
                SettingsOverlay(colorScheme)
            }
            YouTubeSyncSnackbar(AppState.snackbarHostState)
            PlaylistCollaborationDialogs(remember { GlobalContext.get().get() })
            val snackbarScheme = rememberUpdatedState(colorScheme)
            PlaylistSaveFeedback(AppState.snackbarHostState)
            PlaylistSnackbarHost(AppState.snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter)) { data ->
                val scheme = snackbarScheme.value
                Snackbar(
                    snackbarData = data,
                    containerColor = scheme.inverseSurface,
                    contentColor = scheme.inverseOnSurface,
                    actionColor = scheme.inversePrimary,
                    actionContentColor = scheme.inversePrimary,
                    dismissActionContentColor = scheme.inverseOnSurface,
                )
            }
        }

        if (UiState.showFloatingSearch) {
            FloatingSearchOverlay(
                colorScheme = colorScheme,
                onDismiss = { UiState.showFloatingSearch = false },
            )
        }

        PopupVisibility(visible = UiState.showShortcutsDialog) {
            ShortcutsOverlay(
                colorScheme = colorScheme,
                onDismiss = { UiState.showShortcutsDialog = false },
            )
        }
    }
}

private fun Color.toAwtColor(): AwtColor = AwtColor(red, green, blue, alpha)

@Composable
private fun DesktopWindowScope.ThemeWindowBackground(color: Color) {
    // macOS needs the same layer background so a clipped corner never reveals the stock light layer.
    if (!OsUtil.isWindows && !OsUtil.isMac) return
    val window = awtWindow as? ComposeWindow ?: return
    LaunchedEffect(window, color) {
        val background = color.toAwtColor()
        window.background = background
        window.contentPane.background = background
        window.findSkiaLayer()?.let { layer ->
            layer.background = background
            layer.canvas.background = background
        }
    }
}

private val isShuttingDown = AtomicBoolean(false)
private val shutdownRecoveryLock = Any()

// Swing's main dispatcher initializes AWT, so create it only after display scale setup.
private val applicationScope by lazy { CoroutineScope(Dispatchers.Main + SupervisorJob()) }
private val shutdownScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
private var uiVisible by mutableStateOf(true)
private val uiDisposed = CompletableDeferred<Unit>()
private val startup = DesktopStartup()
private var startupJob: Job? = null
private const val UI_DISPOSE_TIMEOUT_MS = 500L
private const val BACKGROUND_STOP_TIMEOUT_MS = 5_000L

private fun showStartupErrorDialog(
    message: String,
    title: String,
) {
    if (GraphicsEnvironment.isHeadless()) return
    val show = {
        runCatching {
            JOptionPane.showMessageDialog(null, message, title, JOptionPane.ERROR_MESSAGE)
        }
    }
    if (SwingUtilities.isEventDispatchThread()) {
        val _ = show()
    } else {
        val _ = runCatching { SwingUtilities.invokeAndWait { val _ = show() } }
    }
}

private suspend fun startupRuntimeAvailable(): Boolean {
    var probe: Path? = null
    return try {
        probe = Files.createTempFile("metrolist-startup-", ".tmp")
        Files.write(probe, ByteArray(4096))
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { }
        true
    } catch (error: Throwable) {
        if (error !is Exception && error !is LinkageError) throw error
        val location = System.getProperty("java.io.tmpdir")
        val message =
            "Metrolist cannot initialize its native runtime or temporary storage.\n\n" +
                "Location: $location\n" +
                "Error: ${error.message ?: error::class.simpleName}\n\n" +
                "Free disk space or adjust the temporary directory, then restart Metrolist."
        System.err.println(message)
        error.printStackTrace(System.err)
        withTimeoutOrNull(3_000L) { startup.windowShown.await() }
        showStartupErrorDialog(message, "Metrolist startup error")
        false
    } finally {
        probe?.let { val _ = runCatching { Files.deleteIfExists(it) } }
    }
}

private fun configureLinuxWindowIdentity() {
    if (!OsUtil.isLinux) return
    val appId = NucleusApp.linuxDesktopEntryId ?: return
    System.setProperty("awt.app.id", appId)
    if (WaylandScale.isNativeWaylandActive()) return
    val _ =
        runCatching {
            // XToolkit's constructor names the X11 class after the creating thread, so create it here and then rename it.
            val toolkit = Toolkit.getDefaultToolkit()
            if (toolkit.javaClass.name != "sun.awt.X11.XToolkit") return@runCatching
            toolkit.javaClass.getDeclaredField("awtAppClassName").apply {
                isAccessible = true
                set(null, appId)
            }
        }
}

private fun shutdownApp(onComplete: () -> Unit) {
    synchronized(shutdownRecoveryLock) {
        if (!isShuttingDown.compareAndSet(false, true)) return
        WaylandScale.stopLauncherRecovery()
        WaylandFailure.windowSettled()
    }
    shutdownScope.launch {
        try {
            val _ = runCatching { DiscordRpcManager.destroy() }
            // Bounded: after a fatal error the composition may never dispose, and cleanup must still run.
            withTimeoutOrNull(UI_DISPOSE_TIMEOUT_MS) {
                withContext(Dispatchers.Main) {
                    SongUploadQueue.cancel()
                    uiVisible = false
                }
                uiDisposed.await()
            }
            // Bounded: work that never ends would keep this process and its instance lock, and the next launch would only signal it.
            val stopped =
                withTimeoutOrNull(BACKGROUND_STOP_TIMEOUT_MS) {
                    startupJob?.cancelAndJoin()
                    val _ = runCatching { applicationScope.coroutineContext[Job]?.cancelAndJoin() }
                }
            if (stopped == null) AppLogger.warning("Main", "Background work did not stop in time")
            if (startup.initialized) {
                val deviceConnectRelease = launch { val _ = runCatching { DesktopDeviceConnect.manager.release() } }
                val _ = runCatching { PlayerState.release() }
                val _ = runCatching { ComposeTrayManager.cleanup() }
                val _ = runCatching { SongCacheManager.release() }
                val _ = runCatching { DownloadManager.release() }
                val _ = runCatching { SystemMediaManager.shutdown() }
                val _ = runCatching { TaskbarProgressManager.shutdown() }
                val _ = runCatching { AppState.release() }
                val _ = runCatching { PlayerState.player.release() }
                val _ = runCatching { DesktopImageLoader.release() }
                val _ = runCatching { DesktopAnimatedArtworkCache.shutdownIfInitialized() }
                val _ = runCatching { SentryManager.shutdown() }
                deviceConnectRelease.join()
            }
            val _ = runCatching { stopKoin() }
            runCatching { flushDesktopSettings() }.onFailure { it.printStackTrace() }
            DesktopNativeCrashRecovery.cleanExit()
            val _ = runCatching { AppLogger.shutdown() }
        } finally {
            DesktopSingleInstance.release()
            runOnDesktopUiThread(onComplete)
        }
    }
}

internal fun runBoundedShutdown(
    timeoutMillis: Long = 2_000L,
    beginShutdown: ((() -> Unit) -> Unit),
    terminate: () -> Unit,
    forceTerminate: () -> Unit,
) {
    val isTerminating = AtomicBoolean(false)
    val terminateOnce = { if (isTerminating.compareAndSet(false, true)) terminate() }
    Thread({
        val _ = runCatching { Thread.sleep(timeoutMillis) }
        forceTerminate()
    }, "ShutdownWatchdog").apply {
        priority = Thread.MAX_PRIORITY
        start()
    }
    Thread({
        try {
            beginShutdown(terminateOnce)
        } catch (_: Throwable) {
            terminateOnce()
        }
    }, "ShutdownCleanup").apply {
        priority = Thread.MAX_PRIORITY
        start()
    }
}

private fun installGracefulShutdownSignals() {
    Runtime.getRuntime().addShutdownHook(
        Thread({ runBlocking { DiscordRpcManager.destroy() } }, "DiscordPresenceShutdown"),
    )
    val handler =
        SignalHandler { signal ->
            AppLogger.info("Main", "Received ${signal.name} signal, shutting down")
            runBoundedShutdown(
                beginShutdown = ::shutdownApp,
                terminate = { exitProcess(0) },
                forceTerminate = { Runtime.getRuntime().halt(0) },
            )
        }
    val _ = runCatching { Signal.handle(Signal("TERM"), handler) }
    val _ = runCatching { Signal.handle(Signal("INT"), handler) }
}

fun main() {
    main(emptyArray())
}

private val waylandFallbackAttempted = AtomicBoolean(false)

/** Nucleus blocks on its own error dialog before rethrowing, which would hold up the recovery below. */
private fun disableNucleusErrorDialog() {
    if (WaylandScale.isNativeWaylandActive()) System.getProperties().putIfAbsent("nucleus.tao.fatalErrorDialog", "false")
}

/** Restarts on XWayland, or with software rendering when no X11 display exists, or explains the failure. Returns only when none applies. */
private fun recoverFromWaylandFailure(error: Throwable) {
    synchronized(shutdownRecoveryLock) {
        if (isShuttingDown.get() || !WaylandScale.isNativeWaylandActive()) return
        if (!WaylandScale.hasX11Display()) {
            if (WaylandFailure.isOpeningWindow) {
                retryWithSoftwareRendering(error)
                explainWaylandFailure(error)
            } else {
                WaylandFailure.windowSettled()
            }
            return
        }
        if (!waylandFallbackAttempted.compareAndSet(false, true)) return
        System.err.println("[Main] Wayland failed, retrying with XWayland: ${error.javaClass.simpleName}")
        val recordedWaylandAttempt = System.getenv("METROLIST_WAYLAND_ATTEMPT_FILE")?.let { File(it).length() > 0 } == true
        if (WaylandScale.hasLauncherSupervisor() && recordedWaylandAttempt) {
            // Let the launcher keep ownership of the replacement process and terminal signals.
            DesktopCrashRecovery.saveRecoveredFailure(error)
            haltAfterLogging(1)
        }
        val result =
            runCatching {
                val builder = ProcessBuilder(desktopRestartCommand()).prepareDesktopRelaunch(resetWaylandFallback = false)
                builder.environment()["METROLIST_WAYLAND_FALLBACK"] = builder.environment()["METROLIST_USE_WAYLAND"].orEmpty()
                builder.environment()["METROLIST_USE_WAYLAND"] = "0"
                builder.environment()["GDK_BACKEND"] = "x11"
                DesktopSingleInstance.release()
                builder.inheritIO().start()
            }
        if (result.isSuccess) {
            DesktopCrashRecovery.saveRecoveredFailure(error)
            haltAfterLogging(0)
        }
        System.err.println("[Main] XWayland retry failed: ${result.exceptionOrNull()?.javaClass?.simpleName}")
    }
}

/** AppLogger writes stderr in the background, so halting directly would lose the error. */
private fun haltAfterLogging(status: Int) {
    val _ = runCatching { AppLogger.flush() }
    Runtime.getRuntime().halt(status)
}

private fun retryWithSoftwareRendering(error: Throwable) {
    if (WaylandScale.usesSoftwareRendering) return
    System.err.println("[Main] Wayland failed, retrying with software rendering")
    System.err.println(redactCrashReport(error.stackTraceToString()))
    DesktopCrashRecovery.saveRecoveredFailure(error)
    val _ = runCatching { AppLogger.flush() }
    DesktopSingleInstance.release()
    runCatching { reexecLinuxProcess(WaylandScale.SOFTWARE_VARIABLE to "1") }
        .onFailure { System.err.println("[Main] Software rendering retry failed: ${it.javaClass.simpleName}") }
}

private fun explainWaylandFailure(error: Throwable) {
    System.err.println("[Main] Wayland failed and X11 is not available")
    System.err.println(redactCrashReport(error.stackTraceToString()))
    DesktopCrashRecovery.saveRecoveredFailure(error)
    if (!WaylandFailure.hasLauncherHelper) {
        // GTK state in this process may be broken, so the message gets its own process.
        val result =
            runCatching {
                val builder =
                    ProcessBuilder(desktopRestartCommand() + WaylandFailure.ARGUMENT)
                        .prepareDesktopRelaunch(resetWaylandFallback = false)
                builder.environment()["GDK_BACKEND"] = "wayland"
                builder.inheritIO().start()
            }
        result.exceptionOrNull()?.let { System.err.println("[Main] Wayland failure message failed: ${it.javaClass.simpleName}") }
    }
    DesktopSingleInstance.release()
    haltAfterLogging(1)
}

fun main(args: Array<String>) {
    if (OsUtil.isLinux) {
        RunningAppImage.recordLaunch()
        LinuxPortalStartup.useLocalResourceEnvironment()
    }
    if (WaylandFailure.ARGUMENT in args) {
        WaylandFailure.showDialog()
        exitProcess(1)
    }
    try {
        val recoveryIndex = args.indexOf(DesktopCrashRecovery.ARGUMENT)
        val pendingReport = if (recoveryIndex < 0) runCatching { DesktopCrashRecovery.store.pendingReportId() }.getOrNull() else null
        if (recoveryIndex < 0 && pendingReport == null) DesktopCrashRecovery.install(::recoverFromWaylandFailure)
        // Xlib must enter thread-safe mode before AWT can initialize it on Linux/X11.
        if (OsUtil.isLinux && !WaylandScale.configureNativeWaylandBackend()) initializeLinuxX11Threading()
        // The JDK reads this once when its default proxy selector initializes.
        if (OsUtil.isWindows) {
            System.getProperties().putIfAbsent("java.net.useSystemProxies", "true")
            SystemProxySelector.install()
        }
        val _ = runCatching { System.getProperty("metrolist.cds.cache")?.let { File(it).mkdirs() } }
        startup.trace("main")
        if (recoveryIndex >= 0 || pendingReport != null) {
            disableNucleusErrorDialog()
            DesktopCrashRecovery.show(pendingReport ?: args.getOrElse(recoveryIndex + 1) { "" }, ::recoverFromWaylandFailure)
            return
        }
        configureDesktopJvmErrorFile()
        NativeMemoryTrimmer.limitArenasByReexec()
        runDesktopApp(args)
    } catch (error: Throwable) {
        recoverFromWaylandFailure(error)
        val handler = Thread.getDefaultUncaughtExceptionHandler() ?: throw error
        handler.uncaughtException(Thread.currentThread(), error)
    }
}

private fun exitWithStartupMessage(message: String): Nothing {
    System.err.println(message)
    showStartupErrorDialog(message, runBlocking { getString(Res.string.app_name) })
    DesktopSingleInstance.release()
    exitProcess(1)
}

private fun exitOnOmarchy(): Nothing {
    val message = runBlocking { getString(Res.string.desktop_omarchy_unsupported) }
    System.err.println("$message $STOP_OMARCHY_URL")
    if (!GraphicsEnvironment.isHeadless()) {
        val _ =
            runCatching {
                val learnMore = runBlocking { getString(Res.string.learn_more) }
                val choice =
                    JOptionPane.showOptionDialog(
                        null,
                        message,
                        runBlocking { getString(Res.string.app_name) },
                        JOptionPane.DEFAULT_OPTION,
                        JOptionPane.ERROR_MESSAGE,
                        null,
                        arrayOf(learnMore, runBlocking { getString(Res.string.close) }),
                        learnMore,
                    )
                if (choice == 0) openStopOmarchy()
            }
    }
    DesktopSingleInstance.release()
    exitProcess(1)
}

// Taskbars and the Dock show through translucent icon pixels, so the gradient blends toward white and black instead of fading.
private fun iconGradient(
    iconColor: Color,
    start: Offset,
    end: Offset,
): Brush =
    Brush.linearGradient(
        colors = listOf(lerp(iconColor, Color.White, 0.15f), iconColor, lerp(iconColor, Color.Black, 0.25f)),
        start = start,
        end = end,
    )

private fun DrawScope.drawIconLogo(
    logoPainter: Painter,
    iconColor: Color,
    contentTopLeft: Offset,
    contentSize: Size,
) {
    // The logo vector carries its own padding, so drawing it at full size matches the Android launcher glyph.
    with(logoPainter) {
        translate(contentTopLeft.x, contentTopLeft.y) {
            draw(
                contentSize,
                colorFilter =
                    ColorFilter.tint(
                        color =
                            if (ColorUtils.calculateLuminance(iconColor.toArgb()) > 0.4) {
                                Color(
                                    red = iconColor.red * (32f / 255f),
                                    green = iconColor.green * (32f / 255f),
                                    blue = iconColor.blue * (32f / 255f),
                                )
                            } else {
                                Color.White
                            },
                    ),
            )
        }
    }
}

private fun runDesktopApp(args: Array<String>) {
    if (OsUtil.isLinux && isOmarchy()) exitOnOmarchy()
    if (!isDesktopPlatformSupported()) {
        exitWithStartupMessage(runBlocking { getString(Res.string.desktop_platform_unsupported) })
    }
    val isLinux = OsUtil.isLinux
    if (OsUtil.isWindows) {
        WindowsAppIdentity.setProcessIdentity()
    }
    if (isLinux) {
        configureLinuxWebKitRenderer()
        if (!WaylandScale.ensureDisplay()) {
            System.err.println(runBlocking { getString(Res.string.desktop_display_unavailable) })
            exitProcess(1)
        }
    }
    System.setProperty("org.bytedeco.javacpp.maxPhysicalBytes", "0")
    System.setProperty("org.bytedeco.javacpp.maxBytes", "0")
    if (PortableMode.directory != null) {
        System.setProperty("org.bytedeco.javacpp.cachedir", File(XdgUtils.getXdgCacheHome(), "javacpp").path)
    }
    // Startup flags must not reach a running instance as its URL payload.
    if (!DesktopSingleInstance.acquire(args.filterNot { it == MINIMIZED_ARGUMENT }.toTypedArray())) return
    installGracefulShutdownSignals()
    DesktopBackupRestoreManager
        .applyPendingRestore(Settings.shared)
    val settings = Settings.shared
    PlaybackNetworkStateStore.setOfflineMode(settings.offlineMode)
    desktopRenderApiOverride(
        choice = settings.desktopRenderBackend,
        osName = OsUtil.name,
        osArch = System.getProperty("os.arch"),
        environment = System.getenv("SKIKO_RENDER_API"),
        property = System.getProperty("skiko.renderApi"),
        primaryAdapterName = { User32Extend.instance?.primaryDisplayAdapterName() },
    )?.let { System.setProperty("skiko.renderApi", it) }
    if (OsUtil.isMac) {
        System.setProperty("apple.awt.enableTemplateImages", "true")
        // Without this AppKit keeps the Aqua (light) title bar even in Dark Mode.
        System.setProperty("apple.awt.application.appearance", "system")
        if (System.getProperty("skiko.renderApi") == null && System.getenv("SKIKO_RENDER_API") == null) {
            System.setProperty("skiko.renderApi", "METAL")
        }
        DesktopUrlHandler.install()
    }
    args.firstOrNull { DesktopUrlHandler.canHandle(it) }?.let { url ->
        DesktopUrlHandler.handleUrl(url)
    }
    if (!settings.desktopOnboardingInitialized) {
        settings.desktopOnboardingComplete = File(XdgUtils.getXdgDataHome(), "metrolist/metrolist.db").isFile
        settings.desktopOnboardingInitialized = true
    }
    // Onboarding needs the window, so a first launch ignores the flag.
    if (MINIMIZED_ARGUMENT in args && settings.desktopOnboardingComplete && ComposeTrayManager.canHideToTray) {
        ComposeTrayManager.startHidden()
        // The hidden window draws no frame, so the stages that wait for one complete here and after the backend starts.
        startup.windowShown.complete(Unit)
        startup.frameDrawn(backendReady = false)
    }
    if (isCrashReportingAvailable()) {
        settings.desktopPendingOnboardingSentryConsent.takeIf(String::isNotBlank)?.let { consent ->
            settings.sentryEnabled = consent.toBooleanStrict()
            settings.desktopPendingOnboardingSentryConsent = ""
        }
    }
    DesktopLocaleManager.apply(settings.appLanguage)

    if (isLinux) {
        println("[Main] Linux detected, applying display scale")
        WaylandScale.detectAndApply()
        configureLinuxWindowIdentity()
    }
    DesktopSingleInstance.startRestoreWatcher()

    // Initialize logging only after settings migration to avoid java.util.prefs/JUL class-init deadlocks.
    AppLogger.initialize(applicationScope)
    AppLogger.setEnabled(settings.enableLogging)
    if (OsUtil.isMac) allowMainQueueInAwtRunLoop()
    flushDesktopCredentialWarnings()
    startup.trace("settings")

    AppLogger.info("Main", "Metrolist starting up")
    AppLogger.info("Main", "OS: ${OsUtil.name}")
    val javaVersion = Runtime.version()
    AppLogger.info(
        "Main",
        "Java Version: feature=${javaVersion.feature()} interim=${javaVersion.interim()} " +
            "update=${javaVersion.update()} patch=${javaVersion.patch()}",
    )
    AppLogger.info("Main", "App Version: ${BuildConfig.APP_VERSION}")
    WindowsTrustStore.installAsDefault()
    if (settings.enableLogging && System.getProperty("skiko.hardwareInfo.enabled") == null) {
        System.setProperty("skiko.hardwareInfo.enabled", "true")
    }

    val windowsIdentity =
        if (OsUtil.isWindows) {
            applicationScope.launch(Dispatchers.IO) {
                startup.firstFrame.await()
                startup.windowShown.await()
                WindowsAppIdentity.register(getString(Res.string.app_name))
            }
        } else {
            null
        }
    val systemJvmLocale = DesktopLocaleManager.systemLocale
    // Create shared snapshot state before backend coroutines or composition first access it.
    val _ = UiState
    var backendReady by mutableStateOf(false)

    suspend fun initializeBackend() {
        startup.initialize {
            if (!startupRuntimeAvailable()) {
                DesktopSingleInstance.release()
                exitProcess(1)
            }
            startup.trace("runtime")
            if (settings.enableLogging) {
                val runtime = ManagementFactory.getRuntimeMXBean()
                AppLogger.info(
                    "Runtime",
                    "vendor=${runtime.vmVendor} version=${runtime.vmVersion} arch=${System.getProperty("os.arch")} " +
                        "mode=${System.getProperty("java.vm.info")}",
                )
                val diagnosticOptions =
                    runtime.inputArguments.filter { option ->
                        (option.startsWith("-XX:+Use") && option.endsWith("GC")) || option.startsWith("-XX:MaxGCPauseMillis=") ||
                            option.startsWith("-XX:TieredStopAtLevel=") || option.startsWith("-XX:CICompilerCount=") ||
                            option.startsWith("-XX:ReservedCodeCacheSize=") || option.startsWith("-Xshare:") ||
                            option.startsWith("-XX:SharedArchiveFile=") || option == "-XX:+AutoCreateSharedArchive"
                    }
                AppLogger.info("Runtime", "GC/JIT/CDS options: ${diagnosticOptions.joinToString(" ")}")
                AppLogger.info(
                    "Runtime",
                    "Skiko request: env=${System.getenv("SKIKO_RENDER_API")} property=${System.getProperty("skiko.renderApi")} " +
                        "angle=${System.getProperty("skiko.rendering.angle.enabled")}",
                )
            }
            DesktopNativeCrashRecovery.start()
            startKoin {
                modules(
                    coreModule,
                    sharedModule,
                    composeStateModule,
                )
            }
            val database =
                try {
                    GlobalContext.get().get<MusicDatabase>()
                } catch (error: Exception) {
                    val downgrade =
                        generateSequence<Throwable>(error) { it.cause }.filterIsInstance<DatabaseDowngradeException>().firstOrNull()
                            ?: throw error
                    withTimeoutOrNull(3_000L) { startup.windowShown.await() }
                    exitWithStartupMessage(downgrade.message.orEmpty())
                }
            startup.trace("database")
            SongLikeState.recoverDatabaseLikes(database)
            SongMetadataState.bind(database, applicationScope)
            PendingPlaylistAdds.bind(database, applicationScope)
            applicationScope.launch(Dispatchers.IO) {
                runCatching { HistoryRepository.clearQueuedScrobbles() }
                    .onFailure { AppLogger.warning("Main", "Failed to clear legacy queued scrobbles", it) }
                // Versions up to 14.x downloaded a 50 MB PO token helper here. Nothing uses it now.
                // Deletes by name, because deleteRecursively() would follow a linked directory.
                val helperDirectory = File(XdgUtils.getXdgCacheHome(), "metrolist/bgutil-pot-provider")
                helperDirectory.listFiles { file -> file.name.startsWith("bgutil-") }?.forEach(File::delete)
                helperDirectory.delete()
            }

            // Load independent HTTP/scrobble, storage index, playback, Home, and session state concurrently on IO.
            // Keep object initializers acyclic: PlayerState reads SongCacheManager/DownloadManager, which must not reach back to PlayerState.
            coroutineScope {
                launch {
                    LastFM.initialize(
                        apiKey = BuildConfig.LASTFM_API_KEY,
                        secret = BuildConfig.LASTFM_SECRET,
                    )
                    LastFM.sessionKey = settings.lastFmSession.ifBlank { null }
                    ScrobbleSessions.restorePersistedAccounts()
                    GlobalYouTube.applyContentRegion(
                        contentCountry = settings.contentCountry,
                        contentLanguage = settings.contentLanguage,
                        systemLocale = systemJvmLocale,
                    )
                }
                launch {
                    SongCacheManager.cacheDir
                    LibraryState.downloadStates
                }
                launch {
                    PlayerState.player
                    SongLikeState.likedSongIds.value
                    LyricsState.currentLyricsEntries
                }
                launch {
                    HomeState.uiState
                }
                launch {
                    DesktopDeviceConnect.manager
                    ListenTogetherState.listenTogetherManager
                }
                if (OsUtil.isWindows) {
                    launch {
                        listOf("previous.ico", "play.ico", "pause.ico", "next.ico").forEach { IconResources.toTempFile(it) }
                    }
                }
            }
        }

        fun fetchAnonymousVisitorData() {
            applicationScope.launchVisitorDataFetch(
                shouldFetch = !settings.credentialsPending && settings.innerTubeCookie.isBlank() && settings.visitorData.isBlank(),
                fetch = {
                    AppLogger.info("Main", "Fetching visitor data for unauthenticated user...")
                    GlobalInnerTube.instance.fetchFreshVisitorData()
                },
                save = saveVisitorData@{
                    if (settings.credentialsPending || settings.innerTubeCookie.isNotBlank() ||
                        settings.visitorData.isNotBlank()
                    ) {
                        return@saveVisitorData
                    }
                    settings.visitorData = it
                    GlobalYouTube.updateSession(
                        cookie = settings.innerTubeCookie,
                        visitorData = it,
                        dataSyncId = settings.dataSyncId,
                        authUser = settings.innerTubeAuthUser,
                        useLoginForBrowse = false,
                    )
                    AppLogger.info("Main", "Visitor data fetched")
                },
                onBlank = { AppLogger.warning("Main", "Visitor data fetch returned null/blank") },
                onFailure = { AppLogger.warning("Main", "Visitor data fetch failed", it) },
            )
        }
        fetchAnonymousVisitorData()

        AuthState.loadSession()
        PlayerState.onDependenciesReady()
        if (!settings.credentialsPending) {
            PlayerState.onSessionReady()
        }
        if (isLinux || settings.credentialsPending) {
            applicationScope.launch(Dispatchers.IO) {
                if (isLinux) startup.windowShown.await()
                var retryDelayMs = 1_000L
                while (true) {
                    when (recoverDesktopCredentials()) {
                        null -> {
                            if (!settings.credentialsPending) {
                                withContext(Dispatchers.Main) { PlayerState.onSessionReady() }
                            }
                            if (!isLinux || !awaitDesktopCredentialChanges()) break
                            retryDelayMs = 1_000L
                        }

                        true -> {
                            withContext(Dispatchers.Main) {
                                refreshRecoveredDesktopCredentials()
                                ScrobbleSessions.restorePersistedAccounts()
                                if (settings.enableDiscordIntegration) {
                                    DiscordRpcManager.init(GlobalYouTube.client)
                                }
                                settings.discordAccessToken.takeIf { it.isNotBlank() }?.let(DiscordRpcManager::reconnectWithToken)
                                GlobalYouTube.applyContentRegion(
                                    contentCountry = settings.contentCountry,
                                    contentLanguage = settings.contentLanguage,
                                    systemLocale = systemJvmLocale,
                                )
                                AuthState.loadSession()
                                fetchAnonymousVisitorData()
                                if (!settings.credentialsPending) {
                                    PlayerState.onSessionReady()
                                }
                            }
                            if (settings.deviceConnectEnabled) {
                                applicationScope.launch(Dispatchers.Default) {
                                    DesktopDeviceConnect.manager.restoreIfEnabled(Unit)
                                    DesktopDeviceConnect.manager.refreshPairingState()
                                }
                            }
                            if (!isLinux) break
                            retryDelayMs = 1_000L
                        }

                        false -> {
                            retryDelayMs = (retryDelayMs * 2).coerceAtMost(30_000L)
                            awaitDesktopCredentialRetry(retryDelayMs)
                        }
                    }
                }
            }
        }
        if (settings.deviceConnectEnabled && (!settings.credentialsPending || isLinux)) {
            applicationScope.launch(Dispatchers.Default) { DesktopDeviceConnect.manager.restoreIfEnabled(Unit) }
        }

        applicationScope.launch(Dispatchers.IO) { cancelCallsInOfflineMode() }
        backendReady = true
        if (ComposeTrayManager.isHiddenAtStart) startup.frameDrawn(backendReady = true)
        startup.appFrame.await()
        DesktopAutomaticBackupScheduler.start(applicationScope)
        applicationScope.launch(Dispatchers.IO) {
            try {
                SongCacheManager.reconcileStorage()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLogger.warning("Main", "Failed to reconcile song cache", error)
            }
        }
        applicationScope.launch(Dispatchers.IO) {
            if (settings.desktopOnboardingComplete) SentryManager.initialize()
            SentryManager.reportPlaybackClientStats()
        }
        applicationScope.launch {
            observeDiscordInitialization { DiscordRpcManager.init(GlobalYouTube.client) }
        }
        SkiaCacheCleaner.initialize()
        NativeMemoryTrimmer.initialize()
    }

    if (WaylandScale.isWayland() && !Settings.shared.waylandDefaultFrameApplied) {
        Settings.shared.enableSystemWindowFrame = true
        Settings.shared.waylandDefaultFrameApplied = true
    }
    if (OsUtil.isMac && !Settings.shared.macDefaultFrameApplied) {
        Settings.shared.enableSystemWindowFrame = true
        Settings.shared.macDefaultFrameApplied = true
    }
    val useSystemWindowFrame = Settings.shared.enableSystemWindowFrame

    applicationScope.launch(Dispatchers.IO) { ThemeUtils.observeSystemTheme() }
    startupJob = applicationScope.launch { initializeBackend() }

    disableNucleusErrorDialog()

    desktopApplication(AppMotionDurationScale) {
        if (!uiVisible) {
            SideEffect { uiDisposed.complete(Unit) }
            LaunchedEffect(Unit) { awaitCancellation() }
            return@desktopApplication
        }
        var integrationsReady by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            startup.appFrame.await()
            integrationsReady = true
        }
        // Integrations live outside the main window so they also run while a --minimized launch keeps it hidden.
        val playbackController = remember(backendReady) { if (backendReady) DesktopPlaybackController(AppState.scope) else null }
        if (playbackController != null) {
            RemoteApiHost(
                remember { GlobalContext.get().get<MusicDatabase>() },
                playbackController,
                DesktopApiDownloads,
                remember { GlobalContext.get().get<LyricsRepository>() },
            )
            // Windows hosts the token WebView in its own native window, so it needs no Compose window.
            if (OsUtil.isWindows) DesktopPageBoundTokenHost(GlobalContext.get().get<DesktopPageBoundTokenRuntime>())
        }
        LaunchedEffect(Unit) {
            startup.appFrame.await()
            windowsIdentity?.join()
            SystemMediaManager.onQuit = {
                AppLogger.info("Main", "Media controls requested quit, shutting down")
                shutdownApp { exitProcess(0) }
            }
            SystemMediaManager.initialize()
            SystemMediaManager.onRaise = ComposeTrayManager::showWindow
        }
        LaunchedEffect(Unit) {
            ComposeTrayManager.initialize {
                shutdownApp { exitProcess(0) }
            }
            DesktopSingleInstance.setRestoreHandler { payload ->
                ComposeTrayManager.showWindow()
                if (DesktopUrlHandler.canHandle(payload)) {
                    DesktopUrlHandler.handleUrl(payload)
                }
            }
            startup.appFrame.await()
            if (!OsUtil.isMac) withContext(Dispatchers.IO) { DesktopUrlHandler.install() }
            DesktopUrlHandler.onUiReady()
        }
        if (OsUtil.isMac) {
            DisposableEffect(Unit) {
                val reopenListener =
                    AppReopenedListener {
                        ComposeTrayManager.showWindow()
                    }
                val _ =
                    runCatching {
                        if (Desktop.isDesktopSupported()) {
                            Desktop.getDesktop().addAppEventListener(reopenListener)
                        }
                    }
                onDispose {
                    val _ =
                        runCatching {
                            if (Desktop.isDesktopSupported()) {
                                Desktop.getDesktop().removeAppEventListener(reopenListener)
                            }
                        }
                }
            }
        }
        val savedWidth = Settings.shared.savedWidth
        val savedHeight = Settings.shared.savedHeight

        val windowPlacement =
            remember {
                WindowPlacement.entries.firstOrNull { it.name == Settings.shared.desktopWindowPlacement } ?: WindowPlacement.Floating
            }
        val savedPosition =
            remember {
                if (WaylandScale.isNativeWaylandActive()) {
                    null
                } else {
                    restoreWindowPosition(
                        Settings.shared.desktopWindowPosition,
                        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds },
                    )
                }
            }

        val windowState =
            rememberWindowState(
                placement = windowPlacement,
                position = savedPosition?.let { WindowPosition(it.x.dp, it.y.dp) } ?: WindowPosition(Alignment.Center),
                size = DpSize(savedWidth.coerceAtLeast(800).dp, savedHeight.coerceAtLeast(500).dp),
            )

        var lastFloatingSize by remember { mutableStateOf(windowState.size) }
        var lastFloatingPosition by remember { mutableStateOf(windowState.position) }
        SideEffect {
            if (windowState.placement == WindowPlacement.Floating) {
                lastFloatingSize = windowState.size
                lastFloatingPosition = windowState.position
            }
        }
        DisposableEffect(windowState) {
            onDispose {
                Settings.shared.savedWidth = lastFloatingSize.width.value.toInt()
                Settings.shared.savedHeight = lastFloatingSize.height.value.toInt()
                (lastFloatingPosition as? WindowPosition.Absolute)?.let {
                    Settings.shared.desktopWindowPosition = "${it.x.value.toInt()},${it.y.value.toInt()}"
                }
                Settings.shared.desktopWindowPlacement = windowState.placement.name
            }
        }

        val lastNormalPlacement =
            remember {
                mutableStateOf(windowPlacement.takeUnless { it == WindowPlacement.Fullscreen } ?: WindowPlacement.Floating)
            }

        LaunchedEffect(windowState.placement) {
            if (windowState.placement != WindowPlacement.Fullscreen) {
                lastNormalPlacement.value = windowState.placement
            }
            UiState.isMaximized =
                windowState.placement == WindowPlacement.Maximized || windowState.placement == WindowPlacement.Fullscreen
            UiState.isNativeFullscreen = windowState.placement == WindowPlacement.Fullscreen
        }

        val logoPainter = painterResource(Res.drawable.logo_foreground)
        val iconColor =
            UiState.seedColor

        val dynamicIcon =
            remember(iconColor) {
                object : Painter() {
                    override val intrinsicSize: Size = Size(256f, 256f)

                    override fun DrawScope.onDraw() {
                        drawCircle(
                            brush = iconGradient(iconColor, Offset.Zero, Offset(size.width, size.height)),
                            radius = size.minDimension / 2,
                            center = center,
                        )
                        drawIconLogo(logoPainter, iconColor, Offset.Zero, size)
                    }
                }
            }

        if (OsUtil.isMac) {
            // macOS icons sit inside a "squircle" (rounded-square) inset from the full canvas,
            // unlike the plain circle used elsewhere. Taskbar.setIconImage() doesn't mask this
            // automatically, so the shape has to be baked in to match other Dock icons.
            val macDockIcon =
                remember(iconColor) {
                    object : Painter() {
                        override val intrinsicSize: Size = Size(256f, 256f)

                        override fun DrawScope.onDraw() {
                            val inset = size.minDimension * 0.1f
                            val contentTopLeft = Offset(inset, inset)
                            val contentSize = Size(size.width - inset * 2, size.height - inset * 2)
                            drawRoundRect(
                                brush =
                                    iconGradient(
                                        iconColor,
                                        contentTopLeft,
                                        contentTopLeft + Offset(contentSize.width, contentSize.height),
                                    ),
                                topLeft = contentTopLeft,
                                size = contentSize,
                                cornerRadius = CornerRadius(contentSize.minDimension * 0.22f),
                            )
                            drawIconLogo(logoPainter, iconColor, contentTopLeft, contentSize)
                        }
                    }
                }
            val density = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            LaunchedEffect(macDockIcon, density, layoutDirection) {
                MacDockIcon.set(macDockIcon, density, layoutDirection)
            }
        }

        val startRoute =
            remember {
                when (defaultOpenTabRoot(Settings.shared.desktopDefaultOpenTab())) {
                    "SEARCH" -> {
                        Screen.Search
                    }

                    "LIBRARY" -> {
                        Settings.shared.libraryFilter = LibraryFilterType.DEFAULT
                        Screen.Library
                    }

                    else -> {
                        Screen.Home
                    }
                }
            }
        val topLevelRoutes =
            remember {
                setOf(
                    Screen.Home,
                    Screen.Search,
                    Screen.Library,
                    Screen.History,
                    Screen.Statistics,
                    Screen.ListenTogether,
                )
            }
        val navigationState =
            rememberNavigationState(
                startRoute,
                topLevelRoutes,
                initialDestination = remember { defaultOpenTabScreen(Settings.shared.desktopDefaultOpenTab()) },
            )
        val navigator = remember(navigationState) { Navigator(navigationState) }
        DisposableEffect(navigator) {
            DesktopNavigation.bind(navigator)
            onDispose { DesktopNavigation.unbind(navigator) }
        }

        fun minimizeToTrayOrClose() {
            if (!Settings.shared.minimizeToTrayOnClose) {
                AppLogger.info("Main", "Application shutting down")
                shutdownApp { exitProcess(0) }
            } else if (ComposeTrayManager.canHideToTray) {
                ComposeTrayManager.hideWindow()
            } else {
                windowState.isMinimized = true
            }
        }

        val appTitle = if (BuildConfig.DEBUG) "Metrolist Debug" else "Metrolist"
        val windowTitle =
            if (backendReady) {
                PlayerState.currentTrack?.takeIf { it.title.isNotBlank() }?.let { track ->
                    val artists = track.artists.displayNames()
                    if (artists.isBlank()) track.title else stringResource(Res.string.window_title_now_playing, track.title, artists)
                } ?: appTitle
            } else {
                appTitle
            }
        DesktopWindow(
            onCloseRequest = { minimizeToTrayOrClose() },
            title = windowTitle,
            state = windowState,
            visible = !ComposeTrayManager.isHiddenAtStart,
            frameStyle = if (!OsUtil.isWindows && !useSystemWindowFrame) WindowFrameStyle.Custom else WindowFrameStyle.System,
            transparent = false,
            icon = dynamicIcon,
            minimumSize = DpSize(800.dp, 500.dp),
        ) {
            SystemAccessibilityEffect()
            LaunchedEffect(awtFrame, taoWindow) {
                val frame = awtFrame
                if (frame != null) {
                    if (!frame.isShowing) {
                        suspendCancellableCoroutine { continuation ->
                            val listener =
                                object : HierarchyListener {
                                    override fun hierarchyChanged(e: HierarchyEvent) {
                                        if ((e.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong()) != 0L && frame.isShowing) {
                                            frame.removeHierarchyListener(this)
                                            if (continuation.isActive) continuation.resume(Unit)
                                        }
                                    }
                                }
                            frame.addHierarchyListener(listener)
                            if (frame.isShowing) {
                                frame.removeHierarchyListener(listener)
                                if (continuation.isActive) continuation.resume(Unit)
                            } else {
                                continuation.invokeOnCancellation { frame.removeHierarchyListener(listener) }
                            }
                        }
                    }
                    startup.windowShown.complete(Unit)
                    startup.firstFrame.await()
                    val renderApi = frame.findRenderApi()
                    softwareRendering = renderApi == GraphicsApi.SOFTWARE_FAST || renderApi == GraphicsApi.SOFTWARE_COMPAT
                    AppLogger.info(
                        "Main",
                        "Skiko render API: requested=${System.getenv(
                            "SKIKO_RENDER_API",
                        ) ?: System.getProperty("skiko.renderApi") ?: "AUTO"} " +
                            "actual=$renderApi",
                    )
                } else {
                    startup.windowShown.complete(Unit)
                    startup.firstFrame.await()
                    softwareRendering = false
                    AppLogger.info("Main", "Native Wayland backend active (Tao EGL)")
                }
            }
            // A hidden window stays on the loading shell; the app composes when the window is first shown.
            if (!backendReady || ComposeTrayManager.isHiddenAtStart) {
                DesktopDensityProvider {
                    MetrolistTheme(seedColor = UiState.seedColor) {
                        ThemeWindowBackground(MaterialTheme.colorScheme.background)
                        val shell: @Composable () -> Unit = {
                            Surface(
                                modifier =
                                    Modifier.fillMaxSize().drawWithContent {
                                        drawContent()
                                        startup.frameDrawn(backendReady = false)
                                    },
                            ) {
                                // The custom macOS frame draws its window buttons over the content.
                                val titleBarInset = if (OsUtil.isMac && !useSystemWindowFrame) DesktopTitleBarHeight else 0.dp
                                Column(Modifier.padding(top = titleBarInset).padding(24.dp)) {
                                    Text(stringResource(Res.string.app_name), style = MaterialTheme.typography.titleLarge)
                                    HomeLoadingPlaceholder(Modifier.fillMaxSize().padding(top = 24.dp))
                                }
                            }
                        }
                        if (isLinux) {
                            LinuxWindowFrame(
                                onCloseRequest = { minimizeToTrayOrClose() },
                                darkTheme = !MaterialTheme.colorScheme.background.isLight(),
                                state = windowState,
                            ) { _, _ -> shell() }
                        } else {
                            shell()
                        }
                    }
                }
                return@DesktopWindow
            }
            val appPlaybackController = playbackController ?: return@DesktopWindow
            if (OsUtil.isMac) {
                asComposeFrameWindowScope()?.apply {
                    DesktopMenuBar(
                        navigator = navigator,
                        windowState = windowState,
                        toggleWindowFullscreen = {
                            val placement =
                                if (windowState.placement == WindowPlacement.Fullscreen) {
                                    lastNormalPlacement.value
                                } else {
                                    WindowPlacement.Fullscreen
                                }
                            setWindowPlacement(windowState, placement) { window.placement = it }
                        },
                        onRefresh = {
                            UiState.isRefreshingApp = true
                            LibraryContentState.fetchLibraryData(force = true)
                            UiState.appRefreshKey++
                            HomeState.fetchHomeData {
                                UiState.isRefreshingApp = false
                            }
                        },
                        onCloseWindow = { minimizeToTrayOrClose() },
                        onQuit = { shutdownApp { exitProcess(0) } },
                    )
                }
            }

            LaunchedEffect(awtFrame) {
                val frame = awtFrame ?: return@LaunchedEffect
                try {
                    frame.minimumSize = java.awt.Dimension(800, 500)
                } catch (_: Exception) {
                }
            }

            val placementBeforeMinimize = remember { mutableStateOf<WindowPlacement?>(null) }

            LaunchedEffect(windowState.isMinimized) {
                if (windowState.isMinimized) {
                    placementBeforeMinimize.value = windowState.placement
                } else {
                    placementBeforeMinimize.value?.let { saved ->
                        windowState.placement = saved
                        placementBeforeMinimize.value = null
                    }
                }
            }

            DisposableEffect(awtFrame, taoWindow) {
                val tao = taoWindow
                if (tao != null) {
                    UiState.isWindowFocused = tao.isFocused
                    tao.onFocusChanged { focused -> UiState.isWindowFocused = focused }
                    tao.onMinimizedChanged { minimized -> ComposeTrayManager.setWindowVisible(!minimized) }
                    onDispose { }
                } else {
                    val window = awtFrame ?: return@DisposableEffect onDispose { }
                    UiState.isWindowFocused = window.isFocused
                    var preMinimizePlacement: WindowPlacement? = null

                    val listener =
                        object : WindowAdapter() {
                            override fun windowActivated(e: WindowEvent?) {
                                UiState.isWindowFocused = true
                            }

                            override fun windowDeactivated(e: WindowEvent?) {
                                UiState.isWindowFocused = false
                            }

                            override fun windowIconified(e: WindowEvent?) {
                                preMinimizePlacement = windowState.placement
                                ComposeTrayManager.setWindowVisible(false)
                            }

                            override fun windowDeiconified(e: WindowEvent?) {
                                ComposeTrayManager.setWindowVisible(true)
                                preMinimizePlacement?.let { targetPlacement ->
                                    SwingUtilities.invokeLater {
                                        windowState.placement = targetPlacement
                                    }
                                }
                            }
                        }
                    window.addWindowListener(listener)

                    // AppKit changes fullscreen outside Compose; defer until windowState.placement catches up.
                    val windowStateListener =
                        java.awt.event.WindowStateListener { _ ->
                            if (OsUtil.isMac) {
                                SwingUtilities.invokeLater {
                                    val isFs = windowState.placement == WindowPlacement.Fullscreen
                                    UiState.isNativeFullscreen = isFs
                                    UiState.isMaximized = windowState.placement == WindowPlacement.Maximized ||
                                        windowState.placement == WindowPlacement.Fullscreen
                                }
                            }
                        }
                    window.addWindowStateListener(windowStateListener)

                    var preFullscreenSize: java.awt.Dimension? = null
                    var preFullscreenLocation: java.awt.Point? = null

                    val componentListener =
                        object : java.awt.event.ComponentAdapter() {
                            override fun componentResized(e: java.awt.event.ComponentEvent?) {
                                if (OsUtil.isMac) {
                                    val isFs = windowState.placement == WindowPlacement.Fullscreen
                                    if (!isFs) {
                                        preFullscreenSize = window.size
                                        preFullscreenLocation = window.location
                                    }
                                    UiState.isNativeFullscreen = isFs
                                }
                            }

                            override fun componentMoved(e: java.awt.event.ComponentEvent?) {
                                if (OsUtil.isMac) {
                                    if (windowState.placement != WindowPlacement.Fullscreen) {
                                        preFullscreenLocation = window.location
                                    }
                                    if (!useSystemWindowFrame && windowState.placement == WindowPlacement.Floating &&
                                        !UiState.isMaximized
                                    ) {
                                        try {
                                            val config = window.graphicsConfiguration ?: return
                                            val insets =
                                                java.awt.Toolkit
                                                    .getDefaultToolkit()
                                                    .getScreenInsets(config)
                                            val minTopY = config.bounds.y + insets.top
                                            if (window.y < minTopY) {
                                                window.setLocation(window.x, minTopY)
                                            }
                                        } catch (_: Exception) {
                                        }
                                    }
                                }
                            }
                        }
                    window.addComponentListener(componentListener)

                    onDispose {
                        window.removeWindowListener(listener)
                        window.removeWindowStateListener(windowStateListener)
                        window.removeComponentListener(componentListener)
                    }
                }
            }

            LaunchedEffect(awtFrame, taoWindow) {
                ComposeTrayManager.attachWindow(windowState, awtFrame, taoWindow)
                startup.appFrame.await()
                TaskbarProgressManager.initialize(awtFrame)
            }

            LaunchedEffect(UiState.restartRequested) {
                if (UiState.restartRequested) {
                    AppLogger.info("Main", "Restarting application for setting change")
                    shutdownApp {
                        DesktopBackupRestoreManager
                            .restart()
                            .getOrElse { exitProcess(1) }
                    }
                }
            }

            LaunchedEffect(UiState.updateManagerStarted) {
                if (UiState.updateManagerStarted) {
                    AppLogger.info("Main", "Update manager started, shutting down")
                    shutdownApp { exitProcess(0) }
                }
            }

            val areWeInDarkMode = remember { mutableStateOf(false) }

            DesktopDensityProvider {
                Box(
                    Modifier.fillMaxSize().drawWithContent {
                        drawContent()
                        startup.frameDrawn(backendReady = true)
                    },
                ) {
                    WindowVisibility(this@DesktopWindow, windowState, windowShown = ComposeTrayManager.windowVisible) {
                        val mainWindowVisibility = LocalVisualWorkActive.current
                        LaunchedEffect(mainWindowVisibility) {
                            try {
                                mainWindowVisibility.collect(PlayerState::setVideoWindowVisible)
                            } finally {
                                PlayerState.setVideoWindowVisible(false)
                            }
                        }
                        WindowFrame(
                            onCloseRequest = { minimizeToTrayOrClose() },
                            lastNormalPlacement = lastNormalPlacement.value,
                            darkTheme = areWeInDarkMode.value,
                            state = windowState,
                        ) { _, contentInset, onMaximized, toggleFullscreen ->
                            CompositionLocalProvider(LocalCaptionBarInsets provides contentInset) {
                                App(
                                    navigator = navigator,
                                    playbackController = appPlaybackController,
                                    onMaximized = { onMaximized() },
                                    toggleWindowFullscreen = toggleFullscreen,
                                    checkDarkMode = { areWeInDarkMode.value = it },
                                    isLinux = isLinux,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (integrationsReady && Settings.shared.desktopOnboardingComplete && ComposeTrayManager.miniplayerVisible) {
            MiniplayerWindow()
        }

        // System tray icon (stock Compose Tray on macOS, ComposeNativeTray on Linux/Windows)
        if (integrationsReady) {
            with(ComposeTrayManager) {
                TrayIcon()
            }
        }
    }
}
