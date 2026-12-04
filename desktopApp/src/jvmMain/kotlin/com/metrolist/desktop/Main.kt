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
import androidx.compose.material3.SnackbarHost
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import coil3.compose.setSingletonImageLoaderFactory
import com.materialkolor.ktx.isLight
import com.materialkolor.utils.ColorUtils
import com.metrolist.desktop.backup.DesktopAutomaticBackupScheduler
import com.metrolist.desktop.backup.DesktopBackupRestoreManager
import com.metrolist.desktop.crash.DesktopCrashRecovery
import com.metrolist.desktop.deviceconnect.DesktopDeviceConnect
import com.metrolist.desktop.di.composeStateModule
import com.metrolist.desktop.history.HistoryRepository
import com.metrolist.desktop.input.DesktopShortcutLayer
import com.metrolist.desktop.input.desktopScrollConfig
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
import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.desktop.storage.DownloadState
import com.metrolist.desktop.storage.SongCacheManager
import com.metrolist.desktop.ui.DesktopDensityProvider
import com.metrolist.desktop.ui.components.DesktopMenuBar
import com.metrolist.desktop.ui.components.DesktopPlayerVisibility
import com.metrolist.desktop.ui.components.FloatingSearchOverlay
import com.metrolist.desktop.ui.components.FullscreenPlayerView
import com.metrolist.desktop.ui.components.LocalCaptionBarInsets
import com.metrolist.desktop.ui.components.Miniplayer
import com.metrolist.desktop.ui.components.ShortcutsOverlay
import com.metrolist.desktop.ui.components.TokenLoginDialog
import com.metrolist.desktop.ui.components.UpdateArtworkTheme
import com.metrolist.desktop.ui.components.VideoFullscreenOverlay
import com.metrolist.desktop.ui.layouts.DesktopPlaybackHosts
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
import com.metrolist.desktop.utils.AppLogger
import com.metrolist.desktop.utils.ComposeTrayManager
import com.metrolist.desktop.utils.DesktopImageLoader
import com.metrolist.desktop.utils.DesktopNativeCrashRecovery
import com.metrolist.desktop.utils.DesktopSingleInstance
import com.metrolist.desktop.utils.DesktopStartup
import com.metrolist.desktop.utils.DesktopUrlHandler
import com.metrolist.desktop.utils.MatugenColors
import com.metrolist.desktop.utils.NativeMemoryTrimmer
import com.metrolist.desktop.utils.STOP_OMARCHY_URL
import com.metrolist.desktop.utils.SentryManager
import com.metrolist.desktop.utils.SkiaCacheCleaner
import com.metrolist.desktop.utils.SystemMediaManager
import com.metrolist.desktop.utils.TaskbarProgressManager
import com.metrolist.desktop.utils.ThemeUtils
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.desktop.utils.WindowsAppIdentity
import com.metrolist.desktop.utils.allowMainQueueInAwtRunLoop
import com.metrolist.desktop.utils.configureDesktopJvmErrorFile
import com.metrolist.desktop.utils.configureLinuxWebKitRenderer
import com.metrolist.desktop.utils.desktopRenderApiOverride
import com.metrolist.desktop.utils.isDesktopPlatformSupported
import com.metrolist.desktop.utils.isOmarchy
import com.metrolist.desktop.utils.openStopOmarchy
import com.metrolist.desktop.window.DesktopContentVisibility
import com.metrolist.desktop.window.DesktopWindow
import com.metrolist.desktop.window.DesktopWindowScope
import com.metrolist.desktop.window.IconResources
import com.metrolist.desktop.window.LinuxWindowFrame
import com.metrolist.desktop.window.MiniplayerWindowState
import com.metrolist.desktop.window.WindowFrame
import com.metrolist.desktop.window.WindowVisibility
import com.metrolist.desktop.window.asComposeFrameWindowScope
import com.metrolist.desktop.window.desktopApplication
import com.metrolist.desktop.window.findRenderApi
import com.metrolist.desktop.window.findSkiaLayer
import com.metrolist.desktop.window.restoreWindowPosition
import com.metrolist.desktop.window.runOnDesktopUiThread
import com.metrolist.desktop.window.setWindowPlacement
import com.metrolist.desktop.youtube.DesktopPageBoundTokenHost
import com.metrolist.desktop.youtube.DesktopPageBoundTokenRuntime
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.api.lastfm.LastFM
import com.metrolist.shared.auth.YouTubeSessionState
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
import com.metrolist.shared.generated.resources.ok
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.playback_error
import com.metrolist.shared.generated.resources.technical_information
import com.metrolist.shared.generated.resources.window_title_now_playing
import com.metrolist.shared.generated.resources.youtube_session_expired_message
import com.metrolist.shared.generated.resources.youtube_session_expired_title
import com.metrolist.shared.playlist.PendingPlaylistAdds
import com.metrolist.shared.scrobble.ScrobbleSessions
import com.metrolist.shared.settings.AppLayout
import com.metrolist.shared.settings.LibraryFilterType
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.awaitDesktopCredentialChanges
import com.metrolist.shared.settings.defaultOpenTabRoot
import com.metrolist.shared.settings.defaultOpenTabScreen
import com.metrolist.shared.settings.desktopDefaultOpenTab
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.settings.flushDesktopCredentialWarnings
import com.metrolist.shared.settings.flushDesktopSettings
import com.metrolist.shared.settings.recoverDesktopCredentials
import com.metrolist.shared.settings.refreshRecoveredDesktopCredentials
import com.metrolist.shared.state.GlobalInnerTube
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.state.applyContentRegion
import com.metrolist.shared.state.coreModule
import com.metrolist.shared.ui.YouTubeSyncSnackbar
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.Dialog
import com.metrolist.shared.ui.components.HomeLoadingPlaceholder
import com.metrolist.shared.ui.components.LoadingScreen
import com.metrolist.shared.ui.components.LocalDownloadedSongIds
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.crash.CrashLogsScreen
import com.metrolist.shared.ui.navigation.LocalNavigationContainerState
import com.metrolist.shared.ui.navigation.LocalNavigator
import com.metrolist.shared.ui.navigation.NavigationContentProvider
import com.metrolist.shared.ui.navigation.Navigator
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.rememberNavigationState
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.screens.SupportPrompt
import com.metrolist.shared.ui.settings.SettingsPageId
import com.metrolist.shared.ui.utils.LocalMouseScrollFactors
import com.metrolist.shared.ui.utils.desktopMouseScrollFactors
import com.metrolist.shared.ui.utils.softwareRendering
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.utils.PortableMode
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.utils.isCrashReportingAvailable
import com.metrolist.shared.youtube.di.sharedModule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skiko.GraphicsApi
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import sun.misc.Signal
import sun.misc.SignalHandler
import java.awt.Desktop
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Taskbar
import java.awt.Toolkit
import java.awt.desktop.AppReopenedListener
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import java.awt.Color as AwtColor

@Composable
fun DesktopWindowScope.App(
    navigator: Navigator,
    onMaximized: () -> Unit,
    toggleWindowFullscreen: () -> Unit,
    checkDarkMode: (Boolean) -> Unit,
    onCloseRequest: () -> Unit,
    isLinux: Boolean = false,
    miniplayer: Boolean = false,
) {
    val clipboard = LocalClipboard.current
    DisposableEffect(clipboard) {
        AppState.bindClipboard(clipboard)
        onDispose { AppState.unbindClipboard(clipboard) }
    }
    val playbackController = remember { DesktopPlaybackController(AppState.scope) }
    val downloadStates = LibraryState.downloadStates
    val downloadedSongIds = remember(downloadStates) { downloadStates.filterValues { it == DownloadState.DOWNLOADED }.keys }
    NavigationContentProvider(
        LocalNavigator provides navigator,
        LocalNavigationContainerState provides navigator.state.containers,
        LocalPlaybackController provides playbackController,
        LocalDownloadedSongIds provides downloadedSongIds,
        LocalMouseScrollFactors provides desktopMouseScrollFactors(LocalDensity.current),
        desktopScrollConfig(),
    ) {
        AppContent(navigator, onMaximized, toggleWindowFullscreen, checkDarkMode, onCloseRequest, isLinux, miniplayer)
    }
}

@Composable
private fun DesktopWindowScope.AppContent(
    navigator: Navigator,
    onMaximized: () -> Unit,
    toggleWindowFullscreen: () -> Unit,
    checkDarkMode: (Boolean) -> Unit,
    onCloseRequest: () -> Unit,
    isLinux: Boolean,
    miniplayer: Boolean,
) {
    MetrolistTheme {
        val colorScheme = MaterialTheme.colorScheme
        WindowsWindowBackground(colorScheme.background)
        val isExpandedPlayerVisible = !miniplayer && PlayerState.currentTrack != null && PlayerState.isExpanded
        val playerVisibility = remember { MutableTransitionState(isExpandedPlayerVisible) }
        playerVisibility.targetState = isExpandedPlayerVisible
        val playerObscuresContent = isExpandedPlayerVisible && playerVisibility.currentState && playerVisibility.isIdle
        var settingsFullyVisible by remember { mutableStateOf(false) }
        val settingsObscuresContent = UiState.showSettings && settingsFullyVisible
        checkDarkMode(
            if (isExpandedPlayerVisible && !UiState.showSettings && !UiState.isRefreshingApp) {
                Settings.shared.playerBackgroundStyle != PlayerBackgroundStyle.SOLID || !colorScheme.surfaceContainer.isLight()
            } else {
                !colorScheme.background.isLight()
            },
        )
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
        UpdateArtworkTheme()
        val contentState = rememberSaveableStateHolder()
        val rootFocusRequester = remember { FocusRequester() }
        val contentFocusRequester = remember { FocusRequester() }
        var isRootFocused by remember { mutableStateOf(false) }
        var isPlayerBackgroundFocused by remember { mutableStateOf(false) }
        val lastFmBrowser = remember { LastFmArtistBrowser().also { LastFM.renderedPageLoader = it::load } }
        setSingletonImageLoaderFactory { context ->
            DesktopImageLoader.create(context)
        }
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
        LaunchedEffect(UiState.showFloatingSearch, miniplayer) {
            if (miniplayer) return@LaunchedEffect
            if (UiState.showFloatingSearch) {
                searchWasOpen = true
            } else if (searchWasOpen) {
                contentFocusRequester.requestFocus()
                searchWasOpen = false
            }
        }
        LaunchedEffect(isExpandedPlayerVisible, miniplayer) {
            if (!miniplayer && !isExpandedPlayerVisible && !UiState.showFloatingSearch) rootFocusRequester.requestFocus()
        }
        val windowCornerRadius =
            if (OsUtil.isMac && !UiState.isMaximized) {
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
        DesktopShortcutLayer(
            clearPointerFocus = { if (!miniplayer) rootFocusRequester.requestFocus() },
            onForward = { if (!miniplayer) navigator.goForward() },
            modifier = Modifier.fillMaxSize(),
            isPlaybackBackgroundFocused = {
                miniplayer || isRootFocused || (isExpandedPlayerVisible && isPlayerBackgroundFocused)
            },
            onRefresh = { LayoutUtils.refreshCurrentPage(navigator.state.currentRoute) },
            toggleWindowFullscreen = toggleWindowFullscreen,
        ) {
            Box(Modifier.fillMaxSize()) {
                LastFmArtistBrowserHost(lastFmBrowser)
                DesktopPageBoundTokenHost(GlobalContext.get().get<DesktopPageBoundTokenRuntime>())
                DesktopPlaybackHosts()
                if (miniplayer) {
                    val focusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focusRequester.requestFocus() }
                    Box(Modifier.fillMaxSize().focusRequester(focusRequester).focusable()) {
                        Miniplayer(onCloseRequest)
                    }
                } else {
                    contentState.SaveableStateProvider("main") {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .focusRequester(contentFocusRequester)
                                    .focusRestorer(rootFocusRequester)
                                    .focusGroup()
                                    .clip(RoundedCornerShape(windowCornerRadius)),
                        ) {
                            if (UiState.showIntegrationsSettings) {
                                IntegrationsOverlay(colorScheme)
                            }
                            PopupVisibility(visible = UiState.showLogViewer) {
                                ApplicationLogsDialog(onDismiss = { UiState.showLogViewer = false })
                            }
                            if (UiState.showCrashLogs) {
                                LaunchedEffect(Unit) {
                                    recoveryReportId?.let { id -> runCatching { DesktopCrashRecovery.store.acknowledge(id) } }
                                    recoveryReportId = null
                                }
                                Dialog(
                                    onDismissRequest = { UiState.showCrashLogs = false },
                                    properties = DialogProperties(usePlatformDefaultWidth = false),
                                ) {
                                    Surface(Modifier.fillMaxSize(), color = colorScheme.surface) {
                                        CrashLogsScreen(
                                            DesktopCrashRecovery.store,
                                            onClose = { UiState.showCrashLogs = false },
                                            onShare = DesktopCrashRecovery::share,
                                        )
                                    }
                                }
                            }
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
                                                    -> {
                                                        ExpressLayout(
                                                            onMaximized,
                                                            toggleWindowFullscreen,
                                                        ) { rootFocusRequester.requestFocus() }
                                                    }

                                                    AppLayout.DYNAMIC,
                                                    AppLayout.FOCUSED,
                                                    -> {
                                                        FocusedLayout(
                                                            onMaximized,
                                                            toggleWindowFullscreen,
                                                        ) { rootFocusRequester.requestFocus() }
                                                    }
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
                                        onFocus = {
                                            requestFocus()
                                        },
                                    )
                                }
                            }
                            VideoFullscreenOverlay(colorScheme, toggleWindowFullscreen)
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
                        onAuthDataExtracted = { cookie, visitorData, dataSyncId, authUser ->
                            AuthState.updateAuth(
                                cookie,
                                visitorData,
                                dataSyncId,
                                authUser,
                                accountInfo = GlobalYouTubeRepository.instance.lastAccountInfo,
                            )
                            UiState.showSignIn = false
                            UiState.showSwitchChannel = false
                            UiState.appRefreshKey++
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
                                    PlayerState.showMiniplayer = false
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
                                    PlayerState.showMiniplayer = false
                                    UiState.integrationsInitialPage = SettingsPageId.LAST_FM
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
                YouTubeSyncSnackbar(AppState.snackbarHostState)
                val snackbarScheme = rememberUpdatedState(colorScheme)
                SnackbarHost(AppState.snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter)) { data ->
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
        }
    }
}

private fun Color.toAwtColor(): AwtColor = AwtColor(red, green, blue, alpha)

@Composable
private fun DesktopWindowScope.WindowsWindowBackground(color: Color) {
    if (!OsUtil.isWindows) return
    val window = awtWindow as? ComposeWindow ?: return
    SideEffect {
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

// Swing's main dispatcher initializes AWT, so create it only after display scale setup.
private val applicationScope by lazy { CoroutineScope(Dispatchers.Main + SupervisorJob()) }
private val shutdownScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
private var uiVisible by mutableStateOf(true)
private val uiDisposed = CompletableDeferred<Unit>()
private val startup = DesktopStartup()
private var startupJob: Job? = null
private const val UI_DISPOSE_TIMEOUT_MS = 500L

private fun startupRuntimeAvailable(): Boolean {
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
        if (!GraphicsEnvironment.isHeadless()) {
            runCatching {
                JOptionPane.showMessageDialog(
                    null,
                    message,
                    "Metrolist startup error",
                    JOptionPane.ERROR_MESSAGE,
                )
            }
        }
        false
    } finally {
        probe?.let { runCatching { Files.deleteIfExists(it) } }
    }
}

private fun configureLinuxWindowIdentity() {
    if (!OsUtil.isLinux) return
    System.setProperty("awt.app.id", "Metrolist")
    if (WaylandScale.isNativeWaylandActive()) return
    runCatching {
        // XToolkit's constructor names the X11 class after the creating thread, so create it here and then rename it.
        val toolkit = Toolkit.getDefaultToolkit()
        if (toolkit.javaClass.name != "sun.awt.X11.XToolkit") return@runCatching
        toolkit.javaClass.getDeclaredField("awtAppClassName").apply {
            isAccessible = true
            set(null, "Metrolist")
        }
    }
}

private fun shutdownApp(onComplete: () -> Unit) {
    if (!isShuttingDown.compareAndSet(false, true)) return
    shutdownScope.launch {
        try {
            runCatching { DiscordRpcManager.destroy() }
            // Bounded: after a fatal error the composition may never dispose, and cleanup must still run.
            withTimeoutOrNull(UI_DISPOSE_TIMEOUT_MS) {
                withContext(Dispatchers.Main) { uiVisible = false }
                uiDisposed.await()
            }
            startupJob?.cancelAndJoin()
            runCatching { applicationScope.coroutineContext[Job]?.cancelAndJoin() }
            if (startup.initialized) {
                val deviceConnectRelease = launch { runCatching { DesktopDeviceConnect.manager.release() } }
                runCatching { PlayerState.release() }
                runCatching { ComposeTrayManager.cleanup() }
                runCatching { SongCacheManager.release() }
                runCatching { DownloadManager.release() }
                runCatching { SystemMediaManager.shutdown() }
                runCatching { TaskbarProgressManager.shutdown() }
                runCatching { AppState.release() }
                runCatching { PlayerState.player.release() }
                runCatching { DesktopImageLoader.release() }
                runCatching { SentryManager.shutdown() }
                deviceConnectRelease.join()
            }
            runCatching { stopKoin() }
            runCatching { flushDesktopSettings() }.onFailure { it.printStackTrace() }
            DesktopNativeCrashRecovery.cleanExit()
            runCatching { AppLogger.shutdown() }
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
        runCatching { Thread.sleep(timeoutMillis) }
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
    runCatching { Signal.handle(Signal("TERM"), handler) }
    runCatching { Signal.handle(Signal("INT"), handler) }
}

@Volatile private var recoveryReportId: String? = null

fun main() {
    main(emptyArray())
}

fun main(args: Array<String>) {
    // Xlib must enter thread-safe mode before AWT can initialize it on Linux/X11.
    if (OsUtil.isLinux && !WaylandScale.shouldUseNativeWayland()) initializeLinuxX11Threading()
    // The JDK reads this once when its default proxy selector initializes.
    if (OsUtil.isWindows) System.getProperties().putIfAbsent("java.net.useSystemProxies", "true")
    runCatching { System.getProperty("metrolist.cds.cache")?.let { File(it).mkdirs() } }
    startup.trace("main")
    val recoveryIndex = args.indexOf(DesktopCrashRecovery.ARGUMENT)
    val pendingReport = if (recoveryIndex < 0) runCatching { DesktopCrashRecovery.store.pendingReportId() }.getOrNull() else null
    var installCrashHandler = true
    if (recoveryIndex >= 0 || pendingReport != null) {
        val reportId = pendingReport ?: args.getOrElse(recoveryIndex + 1) { "" }
        if (!OsUtil.isLinux || !WaylandScale.configureNativeWaylandBackend()) {
            DesktopCrashRecovery.show(reportId)
            return
        }
        // Swing cannot open a window under native Wayland, so the app starts with its crash log screen open.
        // Without the crash handler a second crash exits instead of relaunching in a loop. The report stays
        // pending until the screen appears, so a crash during startup shows it again on the next launch.
        recoveryReportId = reportId
        UiState.showCrashLogs = true
        installCrashHandler = false
    }
    if (installCrashHandler) DesktopCrashRecovery.install()
    try {
        configureDesktopJvmErrorFile()
        NativeMemoryTrimmer.limitArenasByReexec()
        runDesktopApp(args)
    } catch (error: Throwable) {
        Thread.getDefaultUncaughtExceptionHandler()?.uncaughtException(Thread.currentThread(), error)
    }
}

private fun exitWithStartupMessage(message: String): Nothing {
    System.err.println(message)
    if (!GraphicsEnvironment.isHeadless()) {
        runCatching {
            JOptionPane.showMessageDialog(null, message, runBlocking { getString(Res.string.app_name) }, JOptionPane.ERROR_MESSAGE)
        }
    }
    DesktopSingleInstance.release()
    exitProcess(1)
}

private fun exitOnOmarchy(): Nothing {
    val message = runBlocking { getString(Res.string.desktop_omarchy_unsupported) }
    System.err.println("$message $STOP_OMARCHY_URL")
    if (!GraphicsEnvironment.isHeadless()) {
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

private fun iconGradient(
    iconColor: Color,
    start: Offset,
    end: Offset,
): Brush =
    Brush.linearGradient(
        colors = listOf(iconColor.copy(alpha = 0.8f), iconColor, iconColor.copy(alpha = 0.6f)),
        start = start,
        end = end,
    )

private fun DrawScope.drawIconForeground(
    logoPainter: Painter,
    iconColor: Color,
    contentTopLeft: Offset,
    contentSize: Size,
) {
    val center = contentTopLeft + Offset(contentSize.width / 2f, contentSize.height / 2f)
    drawCircle(color = iconColor, radius = contentSize.minDimension / 2.5f, center = center)

    with(logoPainter) {
        val logoSize = contentSize * 0.75f
        val offset = contentTopLeft + Offset((contentSize.width - logoSize.width) / 2f, (contentSize.height - logoSize.height) / 2f)
        translate(offset.x, offset.y) {
            draw(
                logoSize,
                colorFilter =
                    ColorFilter.tint(
                        color =
                            if (ColorUtils.calculateLuminance(iconColor.toArgb()) > 0.4) {
                                Color(
                                    red = (iconColor.red / 255) * (32 / 255),
                                    green = (iconColor.green / 255) * (32 / 255),
                                    blue = (iconColor.blue / 255) * (32 / 255),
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
    if (!DesktopSingleInstance.acquire(args)) return
    installGracefulShutdownSignals()
    DesktopBackupRestoreManager
        .applyPendingRestore(Settings.shared)
    val settings = Settings.shared
    desktopRenderApiOverride(
        choice = settings.desktopRenderBackend,
        osName = OsUtil.name,
        osArch = System.getProperty("os.arch"),
        environment = System.getenv("SKIKO_RENDER_API"),
        property = System.getProperty("skiko.renderApi"),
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
                        option.startsWith("-XX:TieredStopAtLevel=") || option.startsWith("-XX:CICompilerCount=") ||
                            option.startsWith("-XX:ReservedCodeCacheSize=") || option.startsWith("-Xshare:") ||
                            option.startsWith("-XX:SharedArchiveFile=") || option == "-XX:+AutoCreateSharedArchive"
                    }
                AppLogger.info("Runtime", "JIT/CDS options: ${diagnosticOptions.joinToString(" ")}")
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
                    exitWithStartupMessage(downgrade.message.orEmpty())
                }
            startup.trace("database")
            runBlocking { SongLikeState.recoverDatabaseLikes(database) }
            DesktopAutomaticBackupScheduler.start(applicationScope)
            SongMetadataState.bind(database, applicationScope)
            PendingPlaylistAdds.bind(database, applicationScope)
            applicationScope.launch(Dispatchers.IO) {
                runCatching { HistoryRepository.clearQueuedScrobbles() }
                    .onFailure { AppLogger.warning("Main", "Failed to clear legacy queued scrobbles", it) }
            }

            LastFM.initialize(
                apiKey = BuildConfig.LASTFM_API_KEY,
                secret = BuildConfig.LASTFM_SECRET,
            )

            LastFM.sessionKey = settings.lastFmSession.ifBlank { null }
            ScrobbleSessions
                .restorePersistedAccounts()

            GlobalYouTube.applyContentRegion(
                contentCountry = settings.contentCountry,
                contentLanguage = settings.contentLanguage,
                systemLocale = systemJvmLocale,
            )

            // Load storage indexes and playback state before the full UI reads their snapshots.
            SongCacheManager.cacheDir
            PlayerState.player
            LibraryState.downloadStates
            // Initialize state before composition; Compose rejects snapshot state created after a composition starts.
            SongLikeState.likedSongIds.value
            LyricsState.currentLyricsEntries
            HomeState.uiState
            ListenTogetherState.initialize()
            if (OsUtil.isWindows) {
                listOf("previous.ico", "play.ico", "pause.ico", "next.ico").forEach { IconResources.toTempFile(it) }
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
        if (!settings.credentialsPending || (!isLinux && !OsUtil.isMac)) {
            PlayerState.onSessionReady()
        }
        if (isLinux || OsUtil.isMac) {
            applicationScope.launch(Dispatchers.IO) {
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
                            applicationScope.launch(Dispatchers.Default) { DesktopDeviceConnect.manager.restoreIfEnabled(Unit) }
                            if (!isLinux) break
                            retryDelayMs = 1_000L
                        }

                        false -> {
                            retryDelayMs = (retryDelayMs * 2).coerceAtMost(30_000L)
                            delay(retryDelayMs)
                        }
                    }
                }
            }
        }
        applicationScope.launch(Dispatchers.Default) {
            if (!settings.credentialsPending) DesktopDeviceConnect.manager.restoreIfEnabled(Unit)
        }

        backendReady = true
        startup.appFrame.await()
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

    desktopApplication {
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

        val miniplayer =
            backendReady && integrationsReady && Settings.shared.desktopOnboardingComplete &&
                !UiState.showCrashLogs && PlayerState.showMiniplayer
        val miniplayerState = remember(windowState) { MiniplayerWindowState() }
        var lastFloatingSize by remember { mutableStateOf(windowState.size) }
        var lastFloatingPosition by remember { mutableStateOf(windowState.position) }
        SideEffect {
            ComposeTrayManager.setMiniplayerActive(miniplayer)
            if (!miniplayer && miniplayerState.previous == null && windowState.placement == WindowPlacement.Floating) {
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
                Settings.shared.desktopWindowPlacement = (miniplayerState.previous?.placement ?: windowState.placement).name
            }
        }

        val lastNormalPlacement =
            remember {
                mutableStateOf(windowPlacement.takeUnless { it == WindowPlacement.Fullscreen } ?: WindowPlacement.Floating)
            }

        LaunchedEffect(windowState.placement) {
            if (!miniplayer && miniplayerState.previous == null && windowState.placement != WindowPlacement.Fullscreen) {
                lastNormalPlacement.value = windowState.placement
            }
            UiState.isMaximized =
                windowState.placement == WindowPlacement.Maximized || windowState.placement == WindowPlacement.Fullscreen
            UiState.isNativeFullscreen = windowState.placement == WindowPlacement.Fullscreen
        }

        @Suppress("DEPRECATION")
        val logoPainter = painterResource("logo.svg")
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
                        drawIconForeground(logoPainter, iconColor, Offset.Zero, size)
                    }
                }
            }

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
                            brush = iconGradient(iconColor, contentTopLeft, contentTopLeft + Offset(contentSize.width, contentSize.height)),
                            topLeft = contentTopLeft,
                            size = contentSize,
                            cornerRadius = CornerRadius(contentSize.minDimension * 0.22f),
                        )
                        drawIconForeground(logoPainter, iconColor, contentTopLeft, contentSize)
                    }
                }
            }

        if (OsUtil.isMac) {
            val density = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            LaunchedEffect(macDockIcon, density, layoutDirection) {
                runCatching {
                    if (Taskbar.isTaskbarSupported()) {
                        val taskbar = Taskbar.getTaskbar()
                        if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                            taskbar.setIconImage(macDockIcon.toAwtImage(density, layoutDirection))
                        }
                    }
                }.onFailure {
                    AppLogger.warning("Main", "Failed to update macOS Dock icon", it)
                }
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
            if (Settings.shared.minimizeToTrayOnClose) {
                ComposeTrayManager.hideWindow()
            } else {
                shutdownApp { exitProcess(0) }
            }
        }

        val appTitle = if (BuildConfig.DEBUG) "Metrolist Debug" else "Metrolist"
        val windowTitle =
            PlayerState.currentTrack?.takeIf { it.title.isNotBlank() }?.let { track ->
                val artists = track.artists.joinToString { it.displayName }
                if (artists.isBlank()) track.title else stringResource(Res.string.window_title_now_playing, track.title, artists)
            } ?: appTitle
        DesktopWindow(
            onCloseRequest = { minimizeToTrayOrClose() },
            title = windowTitle,
            state = windowState,
            undecorated = isLinux && !useSystemWindowFrame,
            transparent = false,
            resizable = !miniplayer || !WaylandScale.isNativeWaylandActive(),
            alwaysOnTop = miniplayer && WaylandScale.isNativeWaylandActive(),
            icon = dynamicIcon,
            minimumSize = if (miniplayer) DpSize.Zero else DpSize(800.dp, 500.dp),
        ) {
            LaunchedEffect(awtFrame, taoWindow) {
                val frame = awtFrame
                if (frame != null) {
                    while (!frame.isShowing) delay(16L)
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
            if (!backendReady) {
                DesktopDensityProvider {
                    MetrolistTheme(seedColor = UiState.seedColor) {
                        WindowsWindowBackground(MaterialTheme.colorScheme.background)
                        val shell: @Composable () -> Unit = {
                            Surface(
                                modifier =
                                    Modifier.fillMaxSize().drawWithContent {
                                        drawContent()
                                        startup.frameDrawn(backendReady = false)
                                    },
                            ) {
                                Column(Modifier.padding(24.dp)) {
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
                            ) { shell() }
                        } else {
                            shell()
                        }
                    }
                }
                return@DesktopWindow
            }
            LaunchedEffect(awtFrame) {
                val frame = awtFrame ?: return@LaunchedEffect
                runCatching {
                    val icon =
                        withContext(Dispatchers.IO) {
                            Thread
                                .currentThread()
                                .contextClassLoader
                                .getResourceAsStream("logo.png")
                                ?.use(ImageIO::read)
                        }
                    if (icon != null) (frame as? Frame)?.iconImage = icon
                }
            }

            if (OsUtil.isMac) {
                asComposeFrameWindowScope()?.apply {
                    DesktopMenuBar(
                        navigator = navigator,
                        windowState = windowState,
                        toggleWindowFullscreen = {
                            if (miniplayer) {
                                PlayerState.showMiniplayer = false
                            } else {
                                val placement =
                                    if (windowState.placement == WindowPlacement.Fullscreen) {
                                        lastNormalPlacement.value
                                    } else {
                                        WindowPlacement.Fullscreen
                                    }
                                setWindowPlacement(windowState, placement) { window.placement = it }
                            }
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

            DisposableEffect(useSystemWindowFrame, awtFrame) {
                val frame = awtFrame
                if (OsUtil.isMac && !useSystemWindowFrame && frame != null) {
                    try {
                        val rootPane = frame.rootPane
                        rootPane.putClientProperty("apple.awt.fullWindowContent", true)
                        rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
                        rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
                        rootPane.putClientProperty("apple.awt.draggableWindowBackground", false)
                    } catch (_: Exception) {
                    }
                }
                onDispose { }
            }

            val placementBeforeMinimize = remember { mutableStateOf<WindowPlacement?>(null) }

            LaunchedEffect(windowState.isMinimized, miniplayer) {
                if (windowState.isMinimized) {
                    placementBeforeMinimize.value = miniplayerState.previous?.placement ?: windowState.placement
                } else {
                    placementBeforeMinimize.value?.let { saved ->
                        if (!miniplayer) windowState.placement = saved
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
                                preMinimizePlacement = miniplayerState.previous?.placement ?: windowState.placement
                                ComposeTrayManager.setWindowVisible(false)
                            }

                            override fun windowDeiconified(e: WindowEvent?) {
                                ComposeTrayManager.setWindowVisible(true)
                                preMinimizePlacement?.let { targetPlacement ->
                                    SwingUtilities.invokeLater {
                                        if (!PlayerState.showMiniplayer) windowState.placement = targetPlacement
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
                startup.appFrame.await()
                windowsIdentity?.join()
                SystemMediaManager.onQuit = {
                    AppLogger.info("Main", "Media controls requested quit, shutting down")
                    shutdownApp { exitProcess(0) }
                }
                SystemMediaManager.initialize()
                SystemMediaManager.onRaise = ComposeTrayManager::showWindow
                TaskbarProgressManager.initialize(awtFrame)
            }

            LaunchedEffect(awtFrame, taoWindow) {
                ComposeTrayManager.initialize(windowState, awtFrame, taoWindow) {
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
                    runCatching {
                        if (Desktop.isDesktopSupported()) {
                            Desktop.getDesktop().addAppEventListener(reopenListener)
                        }
                    }
                    onDispose {
                        runCatching {
                            if (Desktop.isDesktopSupported()) {
                                Desktop.getDesktop().removeAppEventListener(reopenListener)
                            }
                        }
                    }
                }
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

            fun onClose() {
                if (Settings.shared.minimizeToTrayOnClose) {
                    ComposeTrayManager.hideWindow()
                } else {
                    AppLogger.info("Main", "Application shutting down")
                    shutdownApp { exitProcess(0) }
                }
            }

            val areWeInDarkMode = remember { mutableStateOf(false) }

            val windowDensity = LocalDensity.current.density
            DesktopDensityProvider {
                val scale = LocalDensity.current.density / windowDensity
                val compactSize =
                    when {
                        PlayerState.miniplayerFocusMode -> DpSize(300.dp, 300.dp)
                        Settings.shared.showLyricsOnPlayer -> DpSize(420.dp, 240.dp)
                        else -> DpSize(420.dp, 160.dp)
                    }
                Box(
                    Modifier.fillMaxSize().drawWithContent {
                        drawContent()
                        startup.frameDrawn(backendReady = true)
                    },
                ) {
                    WindowVisibility(this@DesktopWindow, windowState, windowShown = ComposeTrayManager.windowVisible) {
                        val mainWindowVisibility = LocalVisualWorkActive.current
                        LaunchedEffect(mainWindowVisibility, miniplayer) {
                            try {
                                mainWindowVisibility.collect { PlayerState.setVideoWindowVisible(it && !miniplayer) }
                            } finally {
                                PlayerState.setVideoWindowVisible(false)
                            }
                        }
                        WindowFrame(
                            onCloseRequest = { onClose() },
                            lastNormalPlacement = lastNormalPlacement.value,
                            darkTheme = areWeInDarkMode.value,
                            state = windowState,
                            miniplayer = miniplayer,
                            miniplayerSize = DpSize(compactSize.width * scale, compactSize.height * scale),
                            miniplayerState = miniplayerState,
                        ) { _, contentInset, onMaximized, toggleFullscreen ->
                            CompositionLocalProvider(LocalCaptionBarInsets provides contentInset) {
                                App(
                                    navigator = navigator,
                                    onMaximized = { onMaximized() },
                                    toggleWindowFullscreen = toggleFullscreen,
                                    checkDarkMode = { areWeInDarkMode.value = it },
                                    onCloseRequest = { onClose() },
                                    isLinux = isLinux,
                                    miniplayer = miniplayer,
                                )
                            }
                        }
                    }
                }
            }
        }

        // System tray icon (stock Compose Tray on macOS, ComposeNativeTray on Linux/Windows)
        if (integrationsReady) {
            with(ComposeTrayManager) {
                TrayIcon()
            }
        }
    }
}
