package com.metrolist.shared.ui.mobile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import com.metrolist.shared.api.artwork.YouTubeCanvasClip
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.deviceconnect.DcSyncState
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cast_keep_app_open
import com.metrolist.shared.generated.resources.listen_together
import com.metrolist.shared.generated.resources.playback_pitch
import com.metrolist.shared.generated.resources.playback_speed
import com.metrolist.shared.generated.resources.remove_from_queue
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.tempo_and_pitch
import com.metrolist.shared.generated.resources.unavailable
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.listentogether.ListenTogetherRoomRole
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.LocalPlayerSession
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.CastDeviceDialog
import com.metrolist.shared.ui.components.ModalBottomSheet
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.SleepTimerDialog
import com.metrolist.shared.ui.components.TempoPitchControls
import com.metrolist.shared.ui.components.isDislikedAsState
import com.metrolist.shared.ui.components.rememberModalSheetState
import com.metrolist.shared.ui.equalizer.EqualizerDialog
import com.metrolist.shared.ui.equalizer.MetroEqSheet
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.LyricsMenu
import com.metrolist.shared.ui.menu.MediaDownloadState
import com.metrolist.shared.ui.menu.MediaMenuSheet
import com.metrolist.shared.ui.menu.SongMetadataEditorDialog
import com.metrolist.shared.ui.menu.equalizerMenuAction
import com.metrolist.shared.ui.menu.listenTogetherMenuAction
import com.metrolist.shared.ui.menu.rememberDeleteUploadAction
import com.metrolist.shared.ui.menu.songMediaMenuModel
import com.metrolist.shared.ui.menu.tempoPitchMenuAction
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.player.PlayerArtworkCrossfade
import com.metrolist.shared.ui.player.PlayerPlatform
import com.metrolist.shared.ui.settings.SettingsPageId
import com.metrolist.shared.viewmodels.LyricsUiState
import com.metrolist.shared.viewmodels.PlayerViewModel
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
internal class MobilePlayerPlatform(
    private val database: MusicDatabase,
    private val onDownloadSongs: (List<SongItem>) -> Unit,
    private val onRemoveDownloads: (List<String>) -> Unit,
    private val onAddToPlaylist: (List<SongItem>) -> Unit,
    private val listenTogether: ListenTogetherManager,
    private val touchExplorationEnabled: Boolean,
    private val shareLyrics: @Composable (PlayerViewModel) -> ((String) -> Unit)?,
    private val lyricsFilePicker: @Composable ((ByteArray?) -> Unit) -> () -> Unit,
    private val deviceConnect: DeviceConnectManager? = null,
    supportsCasting: Boolean,
    private val pendingDownloads: StateFlow<Map<String, Int>>,
) : PlayerPlatform {
    @Composable
    override fun lyricsShareAction(viewModel: PlayerViewModel): ((String) -> Unit)? = shareLyrics(viewModel)

    @Composable
    override fun rememberLyricsFilePicker(onPicked: (ByteArray?) -> Unit): () -> Unit = lyricsFilePicker(onPicked)

    override val supportsVideoPlayback = true
    override val supportsCasting = supportsCasting || deviceConnect != null

    @Composable
    override fun isListenTogetherGuest(): Boolean {
        val inRoom by listenTogether.isInRoom.collectAsState()
        val role by listenTogether.role.collectAsState()
        return inRoom && role == ListenTogetherRoomRole.GUEST
    }

    @Composable
    override fun isDeviceConnectActive(): Boolean {
        val manager = deviceConnect ?: return false
        val state by manager.remote.state.collectAsState()
        return state.sessionId != null
    }

    @Composable
    override fun isTouchExplorationEnabled() = touchExplorationEnabled

    @Composable
    override fun artworkCrossfade(currentSongId: String?) = PlayerArtworkCrossfade()

    @Composable
    override fun rememberCastDialogLauncher(onShowCastDialog: () -> Unit): () -> Unit = onShowCastDialog

    @Composable
    override fun PlayerWindowEffects(
        hideSystemBars: Boolean,
        lockLandscape: Boolean,
        lightStatusBars: Boolean?,
    ) = Unit

    @Composable
    override fun MusicVideoSurface(
        modifier: Modifier,
        cornerRadius: Dp,
        fillContainer: Boolean,
        showControls: Boolean,
        onFullscreenClick: (() -> Unit)?,
        showPlaceholder: Boolean,
    ) = MobileMusicVideoSurface(modifier, cornerRadius, fillContainer, showControls, onFullscreenClick)

    @Composable
    override fun AnimatedCoverVideo(
        url: String,
        headers: Map<String, String>,
        playbackResource: PlaybackResource?,
        cacheKey: String?,
        videoBytes: ByteArray?,
        clips: List<YouTubeCanvasClip>,
        cropLetterbox: Boolean,
        playing: Boolean,
        onError: (() -> Unit)?,
        onReadyChanged: ((Boolean) -> Unit)?,
        onFrame: ((ImageBitmap?) -> Unit)?,
        modifier: Modifier,
    ) {
        if (playbackResource != null || videoBytes != null || clips.isNotEmpty()) {
            LaunchedEffect(url) { onError?.invoke() }
            return
        }
        MobileAnimatedCoverVideo(
            url = url,
            headers = headers,
            playing = playing,
            onError = onError,
            onReadyChanged = onReadyChanged,
            modifier = modifier,
        )
    }

    @Composable
    override fun PlayerMenu(
        viewModel: PlayerViewModel,
        hasSleepTimerButton: Boolean,
        onDismiss: () -> Unit,
        onNavigateToAlbum: (String) -> Unit,
        onNavigateToArtist: (String) -> Unit,
        onNavigateToListenTogether: () -> Unit,
        onShowSongDetails: () -> Unit,
        extraActions: List<PlayerMenuAction>,
    ) {
        val uiState by viewModel.uiState.collectAsState()
        val song = uiState.currentSong?.toSongItem() ?: return onDismiss()
        val deleteUploadAction = rememberDeleteUploadAction(song, database, onDismiss)
        val isDownloaded = song.id in downloadedSongIds()
        val pending by pendingDownloads.collectAsState()
        val pendingPercent = pending[song.id]
        val playerSession = LocalPlayerSession.current
        val isGuest = isListenTogetherGuest()
        val controller = LocalPlaybackController.current
        val playbackState by controller.state.collectAsState()
        val inRoom by listenTogether.isInRoom.collectAsState()
        val scope = rememberCoroutineScope()
        val menuSheetState = rememberModalSheetState()
        var showEqualizer by remember { mutableStateOf(false) }
        var showTempoPitch by remember { mutableStateOf(false) }
        var editingSong by remember { mutableStateOf<SongItem?>(null) }
        editingSong?.let { edited ->
            SongMetadataEditorDialog(
                song = edited,
                database = database,
                onSaved = onDismiss,
                onDismiss = { editingSong = null },
            )
            return
        }
        if (showEqualizer) {
            EqualizerDialog(
                onDismiss = onDismiss,
                isAudioProcessingAvailable = playbackState.isAudioProcessingAvailable,
                metroEqContent = { close, searchAutoEq ->
                    MetroEqSheet(
                        onDismiss = close,
                        initialAutoEqSearch = searchAutoEq,
                        varispeed = Settings.shared.varispeed,
                        isAudioProcessingAvailable = playbackState.isAudioProcessingAvailable,
                    ) { onBack ->
                        Column {
                            if (!playbackState.isPitchProcessingAvailable) {
                                Text(stringResource(Res.string.playback_pitch))
                                Text(stringResource(Res.string.unavailable))
                            }
                            TempoPitchControls(
                                speed = playbackState.playbackSpeed,
                                pitch = playbackState.playbackPitch,
                                onSpeedChange = controller::setPlaybackSpeed,
                                onPitchChange = if (playbackState.isPitchProcessingAvailable) controller::setPlaybackPitch else null,
                                speedEnabled = !inRoom,
                                varispeed = Settings.shared.varispeed,
                                onDone = onBack,
                            )
                        }
                    }
                },
            )
            return
        }
        PopupVisibility(visible = showTempoPitch) {
            AlertDialog(
                onDismissRequest = {
                    showTempoPitch = false
                    onDismiss()
                },
                title = { Text(stringResource(if (Settings.shared.varispeed) Res.string.playback_speed else Res.string.tempo_and_pitch)) },
                text = {
                    Column {
                        if (!playbackState.isPitchProcessingAvailable) {
                            Text(stringResource(Res.string.playback_pitch))
                            Text(stringResource(Res.string.unavailable))
                        }
                        TempoPitchControls(
                            speed = playbackState.playbackSpeed,
                            pitch = playbackState.playbackPitch,
                            onSpeedChange = controller::setPlaybackSpeed,
                            onPitchChange = if (playbackState.isPitchProcessingAvailable) controller::setPlaybackPitch else null,
                            speedEnabled = !inRoom,
                            varispeed = Settings.shared.varispeed,
                            onDone = {
                                showTempoPitch = false
                                onDismiss()
                            },
                        )
                    }
                },
                confirmButton = {},
            )
        }
        var showSleepTimer by remember { mutableStateOf(false) }
        val devicePlayback =
            deviceConnect
                ?.remote
                ?.state
                ?.collectAsState()
                ?.value ?: DcSyncState()
        val canUseSleepTimer = !isGuest && !(devicePlayback.sessionId != null && deviceConnect?.remote?.isFollowing == true)
        LaunchedEffect(canUseSleepTimer) {
            if (!canUseSleepTimer) showSleepTimer = false
        }
        if (playerSession != null && canUseSleepTimer) {
            PopupVisibility(visible = showSleepTimer) {
                val timerState by playerSession.sleepTimerState.collectAsState()
                SleepTimerDialog(
                    state = timerState,
                    onDismiss = {
                        showSleepTimer = false
                        onDismiss()
                    },
                    onStart = playerSession::startSleepTimer,
                    onStopAfterCurrentSong = playerSession::stopAfterCurrentSong,
                    onStopAtEndOfPlaylist = playerSession::stopAtEndOfPlaylist,
                    onCancelTimer = playerSession::cancelSleepTimer,
                )
            }
        }
        MediaMenuSheet(
            onDismiss = onDismiss,
            sheetState = menuSheetState,
            model =
                songMediaMenuModel(
                    song = song,
                    deleteUploadAction = deleteUploadAction,
                    isLiked = uiState.isLiked,
                    isDisliked = SongLikeState.isDislikedAsState(song.id),
                    isGuest = isGuest,
                    onSuggestToHost = { listenTogether.suggestTrack(song) },
                    onDismiss = onDismiss,
                    keepOpenAfterToggle = true,
                    onLike = viewModel::toggleLike,
                    onDislike = playerSession?.let { { it.toggleDislike(song) } },
                    onBlockArtist =
                        song.artists.firstOrNull { it.id != null }?.let { artist ->
                            { BlockedContent.blockArtist(artist) }
                        },
                    onStartRadio = { viewModel.startRadio(song) },
                    onAddToPlaylist = { onAddToPlaylist(listOf(song)) },
                    downloadState = downloadState(isDownloaded, pendingPercent),
                    downloadProgress = pendingPercent ?: 0,
                    onDownload = { if (isDownloaded) onRemoveDownloads(listOf(song.id)) else onDownloadSongs(listOf(song)) },
                    onGoToArtist = onNavigateToArtist,
                    onGoToAlbum = song.album?.id?.let { albumId -> { onNavigateToAlbum(albumId) } },
                    onShare = viewModel::shareSong,
                    onAltShare = { viewModel.copySongLink() },
                    isPlayerMenu = true,
                    onShowDetails = onShowSongDetails,
                    // The queue entry keeps library fields that the player's display model drops.
                    onEdit = { editingSong = playbackState.currentSong?.takeIf { it.id == song.id } ?: song },
                    additionalActions =
                        extraActions +
                            listOfNotNull(
                                equalizerMenuAction(
                                    onOpen = {
                                        scope.launch {
                                            if (menuSheetState.hide()) showEqualizer = true
                                        }
                                    },
                                    showDescription = false,
                                ),
                                tempoPitchMenuAction(varispeed = Settings.shared.varispeed) { showTempoPitch = true },
                                playerSession?.takeIf { canUseSleepTimer }?.let {
                                    PlayerMenuAction(
                                        icon = MetrolistIcons.Outlined.Bedtime,
                                        title = stringResource(Res.string.sleep_timer),
                                        onClick = { showSleepTimer = true },
                                    )
                                },
                                PlayerMenuAction(
                                    icon = MetrolistIcons.Outlined.Group,
                                    title = stringResource(Res.string.listen_together),
                                    onClick = {
                                        onDismiss()
                                        onNavigateToListenTogether()
                                    },
                                ).takeIf { Settings.shared.listenTogetherEnabled },
                            ),
                ),
        )
    }

    @Composable
    override fun SongDetailsSheet(
        viewModel: PlayerViewModel,
        onDismiss: () -> Unit,
    ) {
        val controller = LocalPlaybackController.current
        val state by controller.state.collectAsState()
        MobileSongDetailsSheet(state = state, database = database, onDismiss = onDismiss)
    }

    @Composable
    override fun LyricsMenu(
        viewModel: PlayerViewModel,
        onDismiss: () -> Unit,
        onShowLyricsOffset: () -> Unit,
        onOpenLyricsSettings: (SettingsPageId) -> Unit,
    ) {
        val uiState by viewModel.uiState.collectAsState()
        val current = uiState.currentSong ?: return onDismiss()
        val song = current.toSongItem()
        val artist = current.artists.joinToString { it.name }
        LyricsMenu(
            song = song,
            lyricsUiState =
                LyricsUiState(
                    songId = current.id,
                    lyrics = uiState.lyrics,
                    rawLyrics = uiState.rawLyrics,
                    songwriters = uiState.lyricsSongwriters,
                    agents = uiState.lyricsAgents,
                    provider = uiState.lyricsProvider,
                    queryTitle = uiState.lyricsQueryTitle,
                    queryArtist = uiState.lyricsQueryArtist,
                    timingOffsetMs = uiState.lyricsOffsetMs,
                    isLoading = uiState.isLyricsLoading,
                    providerSearch = uiState.lyricsProviderSearch,
                    translationProgress = uiState.lyricsTranslationProgress,
                ),
            onDismiss = onDismiss,
            onOpenLyricsSettings = onOpenLyricsSettings,
            onRefetch = { customTitle, customArtist ->
                val resolvedTitle = customTitle?.takeIf { it.isNotBlank() } ?: current.title
                val resolvedArtist = customArtist?.trim() ?: artist
                val isCustomQuery =
                    (customTitle != null || customArtist != null) &&
                        LyricsUtils.isCustomLyricsQuery(resolvedTitle, resolvedArtist, current.title, artist)
                viewModel.loadLyrics(
                    songId = current.id,
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    duration = current.duration,
                    album = current.album,
                    skipCache = true,
                    forceAiTranslation = uiState.manualAiTranslationEnabled,
                    isCustomQuery = isCustomQuery,
                )
            },
            onLoadProviders = { customTitle, customArtist ->
                val resolvedTitle = customTitle?.takeIf { it.isNotBlank() } ?: current.title
                val resolvedArtist = customArtist?.trim() ?: artist
                val isCustomQuery =
                    (customTitle != null || customArtist != null) &&
                        LyricsUtils.isCustomLyricsQuery(resolvedTitle, resolvedArtist, current.title, artist)
                viewModel.loadLyricsProviderResults(
                    songId = current.id,
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    duration = current.duration,
                    album = current.album,
                    isCustomQuery = isCustomQuery,
                )
            },
            onSelectProvider = { result -> viewModel.selectLyricsProviderResult(current.id, result) },
            onShowLyricsOffset = onShowLyricsOffset,
            onLyricsChanged = { viewModel.refreshEditedLyrics(current.id) },
            onTranslate = viewModel::setManualLyricsTranslation,
        )
    }

    @Composable
    override fun DeviceConnectSheet(
        onDismiss: () -> Unit,
        onNavigateToIntegrations: () -> Unit,
    ) {
        val controller = LocalPlaybackController.current
        val manager = deviceConnect
        val playback by controller.presentationState.collectAsState(controller.state.value)
        val devices = manager?.state?.collectAsState()?.value
        val sync =
            manager
                ?.remote
                ?.state
                ?.collectAsState()
                ?.value ?: DcSyncState()
        val scope = rememberCoroutineScope()
        LaunchedEffect(manager) { manager?.refreshPairingState() }
        CastDeviceDialog(
            devices = playback.castDevices,
            state = playback.castState,
            onDismiss = onDismiss,
            onStartDiscovery = controller::startCastDiscovery,
            onStopDiscovery = controller::stopCastDiscovery,
            onDeviceClick = controller::castTo,
            onDisconnect = controller::disconnectCast,
            onVolumeChange = controller::setPlaybackVolume,
            onAddManualDevice = controller.addManualCastDevice,
            castNotice =
                if (controller.supportsCasting && controller.castingRequiresForeground && Settings.shared.castEnabled) {
                    stringResource(Res.string.cast_keep_app_open)
                } else {
                    null
                },
            deviceState = devices,
            syncState = sync,
            onEnableDeviceConnect = manager?.let { deviceManager -> { scope.launch { deviceManager.enable(Unit) } } },
            onTransferTo = { id -> manager?.remote?.transferTo(id) },
            onOpenIntegrations = {
                onDismiss()
                onNavigateToIntegrations()
            },
        )
    }

    @Composable
    override fun ModalSheet(
        onDismissRequest: () -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) = ModalBottomSheet(onDismissRequest = onDismissRequest, content = content)

    @Composable
    override fun downloadedSongIds(): Set<String> {
        val downloaded by remember(database) { database.dao().cachedAudioByKind(KIND_DOWNLOAD) }.collectAsState(emptyList())
        return remember(downloaded) { downloaded.mapTo(mutableSetOf()) { it.songId } }
    }

    @Composable
    override fun rememberSongDownloader(): (List<SongItem>) -> Unit = onDownloadSongs

    @Composable
    override fun rememberPlaylistAdder(): (List<SongItem>) -> Unit = onAddToPlaylist

    @Composable
    override fun QueueMenu(
        song: SongItem,
        isLiked: Boolean,
        onDismiss: () -> Unit,
        onRemoveFromQueue: (() -> Unit)?,
        onPlayNext: () -> Unit,
        onStartRadio: () -> Unit,
        onAddToQueue: () -> Unit,
        onLike: () -> Unit,
        onGoToAlbum: (() -> Unit)?,
        onGoToArtist: (String) -> Unit,
        onShare: () -> Unit,
        onAltShare: (() -> Unit)?,
        onDownload: () -> Unit,
        onNavigateToListenTogether: () -> Unit,
    ) {
        val isDownloaded = song.id in downloadedSongIds()
        val pending by pendingDownloads.collectAsState()
        val pendingPercent = pending[song.id]
        val playerSession = LocalPlayerSession.current
        val menuSheetState = rememberModalSheetState()
        val scope = rememberCoroutineScope()
        var showDetails by remember(song.id) { mutableStateOf(false) }
        if (showDetails) {
            val playbackState by LocalPlaybackController.current.state.collectAsState()
            MobileSongDetailsSheet(state = playbackState, song = song, database = database, onDismiss = onDismiss)
            return
        }
        MediaMenuSheet(
            onDismiss = onDismiss,
            sheetState = menuSheetState,
            model =
                songMediaMenuModel(
                    song = song,
                    deleteUploadAction = rememberDeleteUploadAction(song, database, onDismiss),
                    onDismiss = onDismiss,
                    keepOpenAfterToggle = true,
                    isLiked = isLiked,
                    isGuest = isListenTogetherGuest(),
                    onSuggestToHost = { listenTogether.suggestTrack(song) },
                    isDisliked = SongLikeState.isDislikedAsState(song.id),
                    onLike = onLike,
                    onDislike = playerSession?.let { { it.toggleDislike(song) } },
                    onStartRadio = onStartRadio,
                    onShare = onShare,
                    onAltShare = onAltShare,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    downloadState = downloadState(isDownloaded, pendingPercent),
                    downloadProgress = pendingPercent ?: 0,
                    onDownload = { if (isDownloaded) onRemoveDownloads(listOf(song.id)) else onDownload() },
                    onShowDetails = {
                        scope.launch { if (menuSheetState.hide()) showDetails = true }
                    },
                    onRemove = onRemoveFromQueue,
                    removeLabel = stringResource(Res.string.remove_from_queue),
                    onGoToArtist = onGoToArtist,
                    onGoToAlbum = onGoToAlbum,
                    onAddToPlaylist = {
                        onDismiss()
                        onAddToPlaylist(listOf(song))
                    },
                    additionalActions = listOfNotNull(listenTogetherMenuAction(onDismiss, onNavigateToListenTogether)),
                ),
        )
    }

    private fun downloadState(
        isDownloaded: Boolean,
        pendingPercent: Int?,
    ) = when {
        isDownloaded -> MediaDownloadState.DOWNLOADED
        pendingPercent != null -> MediaDownloadState.DOWNLOADING
        else -> MediaDownloadState.NOT_DOWNLOADED
    }

    override fun prepareListenTogetherQueueImport(
        title: String,
        songs: List<SongItem>,
    ) = listenTogether.prepareQueueImport(title, songs)
}
