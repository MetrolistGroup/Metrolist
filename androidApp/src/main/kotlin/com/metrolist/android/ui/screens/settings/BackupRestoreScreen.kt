@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.metrolist.android.R
import com.metrolist.android.backup.AutomaticBackupEntry
import com.metrolist.android.backup.AutomaticBackupWorker
import com.metrolist.android.backup.BackupRestoreManager
import com.metrolist.android.onboarding.LegacyInstallMigration
import com.metrolist.android.playback.AudioCacheManager
import com.metrolist.android.playlistimport.AmazonMusicLoginScreen
import com.metrolist.android.playlistimport.AndroidPlaylistImportTransfer
import com.metrolist.android.playlistimport.AppleMusicLoginScreen
import com.metrolist.android.playlistimport.DeezerLoginScreen
import com.metrolist.android.playlistimport.PlaylistImportPreparationType
import com.metrolist.android.playlistimport.TidalLoginScreen
import com.metrolist.android.playlistimport.containsAndroidInaccessibleReference
import com.metrolist.android.playlistimport.preparePlaylistBatch
import com.metrolist.android.playlistimport.preparePlaylistPreview
import com.metrolist.android.playlistimport.readPlaylistFile
import com.metrolist.android.spotifyimport.SpotifyLoginScreen
import com.metrolist.android.spotifyimport.SpotifyPlaylistPickerSheet
import com.metrolist.android.spotifyimport.SpotifyPlaylistPreviewSheet
import com.metrolist.android.spotifyimport.androidSpotifyImportManager
import com.metrolist.android.ui.component.TaskBottomSheet
import com.metrolist.android.utils.displayName
import com.metrolist.android.utils.launchSafely
import com.metrolist.android.utils.startActivitySafely
import com.metrolist.shared.amazonmusicimport.AmazonMusicImportManager
import com.metrolist.shared.backup.ArtistRecoveryAccountMismatch
import com.metrolist.shared.backup.AutoBackupFrequency
import com.metrolist.shared.backup.LegacyArtistRecovery
import com.metrolist.shared.backup.defaultBackupFilename
import com.metrolist.shared.backup.foreignImportMessage
import com.metrolist.shared.backup.importForeignBackup
import com.metrolist.shared.backup.previewLegacyArtistEdits
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.deezerimport.DeezerImportManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_backup
import com.metrolist.shared.generated.resources.action_restore
import com.metrolist.shared.generated.resources.automatic_backup
import com.metrolist.shared.generated.resources.automatic_backup_daily
import com.metrolist.shared.generated.resources.automatic_backup_description
import com.metrolist.shared.generated.resources.automatic_backup_directory
import com.metrolist.shared.generated.resources.automatic_backup_directory_choose
import com.metrolist.shared.generated.resources.automatic_backup_directory_default
import com.metrolist.shared.generated.resources.automatic_backup_directory_invalid
import com.metrolist.shared.generated.resources.automatic_backup_directory_permission_lost
import com.metrolist.shared.generated.resources.automatic_backup_frequency
import com.metrolist.shared.generated.resources.automatic_backup_location
import com.metrolist.shared.generated.resources.automatic_backup_monthly
import com.metrolist.shared.generated.resources.automatic_backup_restore
import com.metrolist.shared.generated.resources.automatic_backup_restore_empty
import com.metrolist.shared.generated.resources.automatic_backup_weekly
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.backup_create_failed
import com.metrolist.shared.generated.resources.backup_create_success
import com.metrolist.shared.generated.resources.backup_directory_saved
import com.metrolist.shared.generated.resources.backup_filename_prefix
import com.metrolist.shared.generated.resources.backup_restore_busy
import com.metrolist.shared.generated.resources.backup_restore_export_desc
import com.metrolist.shared.generated.resources.backup_restore_import_desc
import com.metrolist.shared.generated.resources.backup_restore_title
import com.metrolist.shared.generated.resources.backup_sensitive_message
import com.metrolist.shared.generated.resources.backup_sensitive_title
import com.metrolist.shared.generated.resources.backup_share_desc
import com.metrolist.shared.generated.resources.backup_share_title
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.deselect_all
import com.metrolist.shared.generated.resources.foreign_import_desc
import com.metrolist.shared.generated.resources.foreign_import_title
import com.metrolist.shared.generated.resources.import_action_start
import com.metrolist.shared.generated.resources.import_apple_music_account_playlists
import com.metrolist.shared.generated.resources.import_choose_single_playlist
import com.metrolist.shared.generated.resources.import_connect_amazon_music_account
import com.metrolist.shared.generated.resources.import_connect_apple_music_account
import com.metrolist.shared.generated.resources.import_connect_deezer_account
import com.metrolist.shared.generated.resources.import_connect_spotify_account
import com.metrolist.shared.generated.resources.import_connect_tidal_account
import com.metrolist.shared.generated.resources.import_destination_favorites
import com.metrolist.shared.generated.resources.import_duplicate_playlist_message
import com.metrolist.shared.generated.resources.import_duplicate_playlist_skip
import com.metrolist.shared.generated.resources.import_duplicate_playlist_title
import com.metrolist.shared.generated.resources.import_error_details_summary
import com.metrolist.shared.generated.resources.import_error_details_title
import com.metrolist.shared.generated.resources.import_error_empty_playlist
import com.metrolist.shared.generated.resources.import_error_search_limited
import com.metrolist.shared.generated.resources.import_paste_amazon_hint
import com.metrolist.shared.generated.resources.import_paste_amazon_prompt
import com.metrolist.shared.generated.resources.import_paste_apple_music_hint
import com.metrolist.shared.generated.resources.import_paste_apple_music_link
import com.metrolist.shared.generated.resources.import_paste_deezer_hint
import com.metrolist.shared.generated.resources.import_paste_deezer_link
import com.metrolist.shared.generated.resources.import_paste_spotify_hint
import com.metrolist.shared.generated.resources.import_paste_spotify_link
import com.metrolist.shared.generated.resources.import_paste_tidal_hint
import com.metrolist.shared.generated.resources.import_paste_tidal_prompt
import com.metrolist.shared.generated.resources.import_paste_youtube_hint
import com.metrolist.shared.generated.resources.import_paste_youtube_link
import com.metrolist.shared.generated.resources.import_playlists
import com.metrolist.shared.generated.resources.import_playlists_notice
import com.metrolist.shared.generated.resources.import_provider_amazon
import com.metrolist.shared.generated.resources.import_provider_amazon_desc
import com.metrolist.shared.generated.resources.import_provider_apple_music
import com.metrolist.shared.generated.resources.import_provider_apple_music_desc
import com.metrolist.shared.generated.resources.import_provider_deezer
import com.metrolist.shared.generated.resources.import_provider_deezer_desc
import com.metrolist.shared.generated.resources.import_provider_file
import com.metrolist.shared.generated.resources.import_provider_file_desc
import com.metrolist.shared.generated.resources.import_provider_spotify
import com.metrolist.shared.generated.resources.import_provider_spotify_desc
import com.metrolist.shared.generated.resources.import_provider_tidal
import com.metrolist.shared.generated.resources.import_provider_tidal_desc
import com.metrolist.shared.generated.resources.import_provider_youtube
import com.metrolist.shared.generated.resources.import_provider_youtube_desc
import com.metrolist.shared.generated.resources.import_review_playlists
import com.metrolist.shared.generated.resources.import_spotify_account_playlists
import com.metrolist.shared.generated.resources.imported_playlist
import com.metrolist.shared.generated.resources.legacy_recovery_export_desc
import com.metrolist.shared.generated.resources.legacy_recovery_export_failed
import com.metrolist.shared.generated.resources.legacy_recovery_export_success
import com.metrolist.shared.generated.resources.legacy_recovery_export_title
import com.metrolist.shared.generated.resources.liked_songs
import com.metrolist.shared.generated.resources.local_playlist
import com.metrolist.shared.generated.resources.metrolist_merge_desc
import com.metrolist.shared.generated.resources.metrolist_merge_title
import com.metrolist.shared.generated.resources.n_song
import com.metrolist.shared.generated.resources.or_choose_existing_playlist
import com.metrolist.shared.generated.resources.playlist
import com.metrolist.shared.generated.resources.playlist_imports_title
import com.metrolist.shared.generated.resources.playlist_name
import com.metrolist.shared.generated.resources.recover_artists_account
import com.metrolist.shared.generated.resources.recover_artists_apply
import com.metrolist.shared.generated.resources.recover_artists_comparison
import com.metrolist.shared.generated.resources.recover_artists_desc
import com.metrolist.shared.generated.resources.recover_artists_empty
import com.metrolist.shared.generated.resources.recover_artists_failed
import com.metrolist.shared.generated.resources.recover_artists_result
import com.metrolist.shared.generated.resources.recover_artists_review
import com.metrolist.shared.generated.resources.recover_artists_title
import com.metrolist.shared.generated.resources.reset
import com.metrolist.shared.generated.resources.restore_backup
import com.metrolist.shared.generated.resources.restore_confirm_message
import com.metrolist.shared.generated.resources.restore_confirm_title
import com.metrolist.shared.generated.resources.restore_database_incompatible
import com.metrolist.shared.generated.resources.restore_error_unknown
import com.metrolist.shared.generated.resources.restore_failed
import com.metrolist.shared.generated.resources.restore_failed_detail
import com.metrolist.shared.generated.resources.restore_in_progress
import com.metrolist.shared.generated.resources.restore_stage_applying_settings
import com.metrolist.shared.generated.resources.restore_stage_converting_database
import com.metrolist.shared.generated.resources.restore_stage_installing_database
import com.metrolist.shared.generated.resources.restore_stage_reading_backup
import com.metrolist.shared.generated.resources.restore_stage_reading_settings
import com.metrolist.shared.generated.resources.restore_stage_restarting_app
import com.metrolist.shared.generated.resources.restore_stage_stopping_app
import com.metrolist.shared.generated.resources.restore_stage_validating_database
import com.metrolist.shared.generated.resources.restore_stage_verifying_database
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.generated.resources.spotify_import_skipped_playlists
import com.metrolist.shared.generated.resources.unknown
import com.metrolist.shared.generated.resources.unknown_artist
import com.metrolist.shared.generated.resources.youtube_music
import com.metrolist.shared.musiclink.PendingPlaylistImport
import com.metrolist.shared.playlistimport.AppleMusicPlaylistImporter
import com.metrolist.shared.playlistimport.CsvColumnMapping
import com.metrolist.shared.playlistimport.DuplicatePlaylistActions
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportProgressState
import com.metrolist.shared.playlistimport.ImportRunningNotice
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.ImportedPlaylistData
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportStatusManager
import com.metrolist.shared.playlistimport.UnifiedPlaylistImporter
import com.metrolist.shared.playlistimport.importErrorMessage
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.spotifyimport.SpotifyImportManager
import com.metrolist.shared.spotifyimport.toLoadedPlaylist
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.tidalimport.TidalImportManager
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.ExpressiveFilterChip
import com.metrolist.shared.ui.components.PopupContent
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.menu.CsvColumnMappingDialog
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.tv.tvFocusHighlight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import meow.nyx.spotlib.PlaylistMeta
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import timber.log.Timber
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.ui.res.stringResource as androidStringResource
import com.metrolist.android.ui.component.DensityAwareDialog as Dialog

enum class DestinationType {
    LOCAL,
    FAVORITES,
    SYNCED,
}

private data class AccountPlaylistChoice(
    val id: String,
    val title: String,
    val load: suspend ((Int, Int?) -> Unit) -> ImportedPlaylistData,
)

private data class AccountPlaylistPreparation(
    val source: String,
    val provider: ImportSourceType,
    val playlists: List<AccountPlaylistChoice>,
    val onClose: () -> Unit,
) : AutoCloseable {
    override fun close() = onClose()
}

private data class ApplePlaylistPreparation(
    val token: String,
    val playlists: List<PlaylistMeta>,
)

@Composable
@Suppress("FunctionName")
fun BackupRestoreScreen(onNavigateBack: () -> Unit) {
    val importedPlaylistText = stringResource(Res.string.imported_playlist)
    val playlistText = stringResource(Res.string.playlist)
    val unknownText = stringResource(Res.string.unknown)
    val importProviderSpotifyText = stringResource(Res.string.import_provider_spotify)
    val importProviderAppleMusicText = stringResource(Res.string.import_provider_apple_music)

    val context = LocalContext.current
    val appSettings = Settings.shared
    val database: MusicDatabase = koinInject()
    val applicationScope: CoroutineScope = koinInject()
    val scope = rememberCoroutineScope()

    val manager =
        remember(context, database) {
            BackupRestoreManager(context.applicationContext, database)
        }
    LaunchedEffect(appSettings.autoBackupEnabled, appSettings.autoBackupFrequency) {
        AutomaticBackupWorker.schedule(
            context.applicationContext,
            appSettings.autoBackupEnabled,
            AutoBackupFrequency.fromSetting(appSettings.autoBackupFrequency),
        )
    }
    val playlistImportManager =
        remember(database) {
            PlaylistImportManager(database, GlobalYouTubeRepository.instance)
        }
    val spotifyImportManager = androidSpotifyImportManager
    LaunchedEffect(spotifyImportManager) {
        withContext(Dispatchers.IO) { spotifyImportManager.restorePersistedSession() }
    }

    var isRestoring by remember { mutableStateOf(false) }
    var playlists by remember { mutableStateOf(emptyList<PlaylistEntity>()) }
    var playlistCollectionJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(database, isRestoring) {
        if (!isRestoring) {
            playlistCollectionJob = currentCoroutineContext().job
            database.dao().allPlaylists().collect { playlists = it }
        }
    }
    val editablePlaylists = remember(playlists) { playlists.filter { it.isEditable } }

    var isBusy by remember { mutableStateOf(false) }
    val activeImport by PlaylistImportStatusManager.activeImport.collectAsState()
    val controlsEnabled = !isBusy && activeImport?.isRunning != true

    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var automaticBackups by remember { mutableStateOf(emptyList<AutomaticBackupEntry>()) }
    var isListingAutomaticBackups by remember { mutableStateOf(false) }
    var showAutomaticBackupPicker by remember { mutableStateOf(false) }
    var automaticBackupToRestore by remember { mutableStateOf<AutomaticBackupEntry?>(null) }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var showBackupWarning by remember { mutableStateOf(false) }
    var shareBackupAfterWarning by remember { mutableStateOf(false) }
    var chooseDirectoryAfterWarning by remember { mutableStateOf(false) }
    var warningSeconds by remember { mutableIntStateOf(5) }

    var showInputDialog by remember { mutableStateOf(false) }
    var inputDialogTitle by remember { mutableStateOf<String?>(null) }
    var inputDialogPrompt by remember { mutableStateOf<String?>(null) }
    var inputDialogHint by remember { mutableStateOf<String?>(null) }
    val inputDialogValue = remember { TextFieldState() }
    var inputDialogIsMultiline by remember { mutableStateOf(false) }
    var onInputSubmitted by remember { mutableStateOf<((String) -> Unit)?>(null) }

    var pendingImportData by remember { mutableStateOf<ImportedPlaylistData?>(null) }
    var retainedPreparationRequestId by remember { mutableStateOf<String?>(null) }
    var showDestinationPicker by remember { mutableStateOf(false) }
    var csvMapping by remember { mutableStateOf<CsvColumnMapping?>(null) }
    var returnToImportInput by remember { mutableStateOf<(() -> Unit)?>(null) }
    var destinationType by remember { mutableStateOf(DestinationType.LOCAL) }
    var selectedDestinationPlaylist by remember { mutableStateOf<PlaylistEntity?>(null) }
    val customPlaylistTitle = remember { TextFieldState() }

    var errorDetails by remember { mutableStateOf<Pair<String, List<PlaylistImportManager.CsvTrack>>?>(null) }

    var duplicateWarning by remember { mutableStateOf<ImportProgressState.DuplicateDetected?>(null) }
    var pendingDuplicateDestination by remember { mutableStateOf<PlaylistImportManager.Destination?>(null) }

    var showSpotifyProviderDialog by remember { mutableStateOf(false) }
    val spotifyInputUrl = remember { TextFieldState() }
    var showSpotifyLogin by remember { mutableStateOf(false) }
    var isSpotifyAuthenticating by remember { mutableStateOf(false) }
    var spotifyAuthenticationError by remember { mutableStateOf<String?>(null) }
    var showSpotifyPlaylistPicker by remember { mutableStateOf(false) }
    var spotifyPlaylistMetas by remember { mutableStateOf<List<PlaylistMeta>?>(null) }
    var selectedSpotifyPlaylistUris by remember { mutableStateOf(emptySet<String>()) }
    var showSpotifyPreviewSheet by remember { mutableStateOf(false) }
    var accountPlaylists by remember { mutableStateOf<AccountPlaylistPreparation?>(null) }
    var spotifyLoadWarning by remember { mutableStateOf<String?>(null) }
    var loadedSpotifyPlaylists by remember { mutableStateOf<List<SpotifyImportManager.LoadedPlaylist>?>(null) }
    var previewSelectedUri by remember { mutableStateOf<String?>(null) }

    var showAppleMusicProviderDialog by remember { mutableStateOf(false) }
    val appleMusicInputUrl = remember { TextFieldState() }
    var showAppleMusicLogin by remember { mutableStateOf(false) }
    var isAppleMusicAuthenticating by remember { mutableStateOf(false) }
    var appleMusicAuthenticationError by remember { mutableStateOf<String?>(null) }
    var appleMusicUserToken by remember { mutableStateOf<String?>(null) }
    var showAppleMusicPlaylistPicker by remember { mutableStateOf(false) }
    var appleMusicPlaylistMetas by remember { mutableStateOf<List<PlaylistMeta>?>(null) }
    var selectedAppleMusicPlaylistUris by remember { mutableStateOf(emptySet<String>()) }
    var showAppleMusicPreviewSheet by remember { mutableStateOf(false) }
    var loadedAppleMusicPlaylists by remember { mutableStateOf<List<SpotifyImportManager.LoadedPlaylist>?>(null) }
    var appleMusicPreviewSelectedUri by remember { mutableStateOf<String?>(null) }

    var showDeezerProviderDialog by remember { mutableStateOf(false) }
    val deezerInputUrl = remember { TextFieldState() }
    var showDeezerLogin by remember { mutableStateOf(false) }
    var isDeezerAuthenticating by remember { mutableStateOf(false) }
    var deezerAuthenticationError by remember { mutableStateOf<String?>(null) }
    var showTidalProviderDialog by remember { mutableStateOf(false) }
    val tidalInputUrl = remember { TextFieldState() }
    var showTidalLogin by remember { mutableStateOf(false) }
    var isTidalAuthenticating by remember { mutableStateOf(false) }
    var tidalAuthenticationError by remember { mutableStateOf<String?>(null) }
    var showAmazonProviderDialog by remember { mutableStateOf(false) }
    val amazonInputUrl = remember { TextFieldState() }
    var showAmazonLogin by remember { mutableStateOf(false) }
    var isAmazonAuthenticating by remember { mutableStateOf(false) }
    var amazonAuthenticationError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(showBackupWarning) {
        if (showBackupWarning) {
            warningSeconds = 5
            while (warningSeconds > 0) {
                delay(1_000.milliseconds)
                warningSeconds--
            }
        }
    }

    val backupSuccess = stringResource(Res.string.backup_create_success)
    val backupFailed = stringResource(Res.string.backup_create_failed)
    val backupFilenamePrefix = stringResource(Res.string.backup_filename_prefix)
    val shareBackupTitle = stringResource(Res.string.backup_share_title)
    val fileSource = stringResource(Res.string.import_provider_file)
    val spotifySource = stringResource(Res.string.import_provider_spotify)
    val appleMusicSource = stringResource(Res.string.import_provider_apple_music)
    val youtubeSource = stringResource(Res.string.import_provider_youtube)
    val deezerSource = stringResource(Res.string.import_provider_deezer)
    val tidalSource = stringResource(Res.string.import_provider_tidal)
    val amazonSource = stringResource(Res.string.import_provider_amazon)

    fun clearRetainedPreparationResult() {
        retainedPreparationRequestId?.let(AndroidPlaylistImportTransfer::clearPreparationResult)
        retainedPreparationRequestId = null
        returnToImportInput = null
        csvMapping = null
    }

    fun reportPreparationStartFailure(
        result: Result<String>,
        showError: Boolean = true,
        onFailure: suspend (Throwable) -> Unit = {},
    ) {
        result.exceptionOrNull()?.let { error ->
            scope.launch {
                onFailure(error)
                if (showError) errorDetails = importErrorMessage(error) to emptyList()
            }
        }
    }

    val createBackupLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    isBusy = true
                    val result = manager.backup(uri)
                    isBusy = false
                    Toast.makeText(context, if (result.isSuccess) backupSuccess else backupFailed, Toast.LENGTH_SHORT).show()
                }
            }
        }

    val directoryInvalidMessage = stringResource(Res.string.automatic_backup_directory_invalid)
    val directoryPermissionLostMessage = stringResource(Res.string.automatic_backup_directory_permission_lost)
    val directorySavedMessage = stringResource(Res.string.backup_directory_saved)

    fun releaseUnusedDirectoryGrant(
        previousDirectory: String,
        newDirectory: String,
    ) {
        if (!previousDirectory.startsWith("content://") || previousDirectory == newDirectory) return
        if (appSettings.customDownloadPath == previousDirectory) return
        if (isBusy || isListingAutomaticBackups || showAutomaticBackupPicker || automaticBackupToRestore != null) return
        applicationScope.launch(Dispatchers.IO) {
            val flushResult = runCatching { appSettings.flush() }
            if (flushResult.isFailure) return@launch
            AutomaticBackupWorker.releaseUnusedSafGrant(
                context = context.applicationContext,
                directory = previousDirectory,
                database = database,
            )
        }
    }
    val chooseDirectoryLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    context.contentResolver.takePersistableUriPermission(uri, flags)
                } catch (e: Exception) {
                    Timber.w(e, "Failed to take persistable URI permission for backup directory")
                    Toast.makeText(context, directoryInvalidMessage, Toast.LENGTH_SHORT).show()
                    return@rememberLauncherForActivityResult
                }
                val previousDirectory = appSettings.autoBackupDirectory
                val newDirectory = uri.toString()
                appSettings.autoBackupDirectory = newDirectory
                releaseUnusedDirectoryGrant(previousDirectory, newDirectory)
                Toast.makeText(context, directorySavedMessage, Toast.LENGTH_SHORT).show()
            }
        }

    val recoveryExportSuccess = stringResource(Res.string.legacy_recovery_export_success)
    val recoveryExportFailed = stringResource(Res.string.legacy_recovery_export_failed)
    var legacyRecoveryCopy by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(Unit) {
        legacyRecoveryCopy = withContext(Dispatchers.IO) { LegacyInstallMigration.latestRecoveryCopy(context) }
    }
    val exportRecoveryLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri ->
            val recovery = legacyRecoveryCopy
            if (uri != null && recovery != null) {
                scope.launch {
                    isBusy = true
                    val result = manager.exportRecoveryCopy(recovery, uri)
                    isBusy = false
                    Toast
                        .makeText(
                            context,
                            if (result.isSuccess) recoveryExportSuccess else recoveryExportFailed,
                            Toast.LENGTH_SHORT,
                        ).show()
                }
            }
        }

    suspend fun importPlaylistFile(
        uri: Uri,
        fullFileName: String?,
    ) {
        val baseName =
            fullFileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                ?: importedPlaylistText
        reportPreparationStartFailure(
            AndroidPlaylistImportTransfer.prepareForeground(
                context = context,
                playlistTitle = baseName,
                source = fileSource,
                type = PlaylistImportPreparationType.IMPORT_DATA,
            ) {
                readPlaylistFile(context, uri, fullFileName.orEmpty(), baseName, fileSource).getOrThrow()
            },
        )
    }

    val restoreLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                scope.launch {
                    val fileName = context.displayNameOf(uri)
                    if (fileName.isPlaylistFileName()) {
                        importPlaylistFile(uri, fileName)
                    } else {
                        restoreUri = uri
                    }
                }
            }
        }

    var artistRecovery by remember { mutableStateOf<LegacyArtistRecovery?>(null) }

    fun runArtistRecovery(action: suspend () -> String?) {
        isBusy = true
        scope.launch {
            val message =
                try {
                    action()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: ArtistRecoveryAccountMismatch) {
                    getString(Res.string.recover_artists_account)
                } catch (_: Exception) {
                    getString(Res.string.recover_artists_failed)
                } finally {
                    isBusy = false
                }
            if (message != null) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    val artistRecoveryLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                runArtistRecovery {
                    val preview =
                        withContext(Dispatchers.IO) {
                            requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                                database.previewLegacyArtistEdits(input, File(context.cacheDir, "foreign-import"), AndroidSQLiteDriver())
                            }
                        }
                    if (preview.edits.isEmpty()) {
                        getString(Res.string.recover_artists_empty)
                    } else {
                        artistRecovery = preview
                        null
                    }
                }
            }
        }

    artistRecovery?.let { preview ->
        if (preview.isCurrentAccount()) {
            ArtistRecoverySheet(
                preview = preview,
                onDismiss = { artistRecovery = null },
                onApply = { selected ->
                    artistRecovery = null
                    runArtistRecovery {
                        val count = withContext(Dispatchers.IO) { preview.applySelected(selected) }
                        getString(Res.string.recover_artists_result, count, selected.size)
                    }
                },
            )
        } else {
            LaunchedEffect(preview) { artistRecovery = null }
        }
    }

    val foreignImportLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                isBusy = true
                applicationScope.launch {
                    val result =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                context.contentResolver.openInputStream(uri)?.use { input ->
                                    database.importForeignBackup(input, File(context.cacheDir, "foreign-import"), AndroidSQLiteDriver())
                                } ?: error("Could not open backup")
                            }
                        }
                    val message = result.foreignImportMessage()
                    withContext(Dispatchers.Main) {
                        isBusy = false
                        Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

    fun pickLibraryToMerge() {
        foreignImportLauncher.launchSafely(context, arrayOf("application/zip", "application/octet-stream", "*/*"))
    }

    val playlistFileTypes =
        arrayOf(
            "text/csv",
            "text/comma-separated-values",
            "text/tab-separated-values",
            "text/plain",
            "application/json",
            "audio/x-mpegurl",
            "audio/mpegurl",
            "*/*",
        )

    val filePickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                scope.launch { importPlaylistFile(uri, context.displayNameOf(uri)) }
            }
        }

    fun openPlaylistFile() {
        returnToImportInput = ::openPlaylistFile
        filePickerLauncher.launchSafely(context, playlistFileTypes)
    }

    suspend fun showMissingTracks(completed: ImportProgressState.Completed) {
        if (completed.unresolvedTracks.isEmpty()) return
        val summary = getString(Res.string.import_error_details_summary, completed.unresolvedTracks.size)
        val reason = if (completed.searchLimited) "\n" + getString(Res.string.import_error_search_limited) else ""
        errorDetails = summary + reason to completed.unresolvedTracks
    }

    fun startUnifiedImport(
        data: ImportedPlaylistData,
        destination: PlaylistImportManager.Destination,
        ignoreDuplicate: Boolean = false,
    ) {
        val targetTitle = customPlaylistTitle.text.toString().ifBlank { data.title }
        applicationScope.launch(Dispatchers.Main.immediate) {
            isBusy = true
            try {
                if (!ignoreDuplicate) {
                    val dup = UnifiedPlaylistImporter.checkForDuplicate(database, targetTitle, destination)
                    if (dup != null) {
                        duplicateWarning = dup
                        pendingDuplicateDestination = destination
                        return@launch
                    }
                }
                pendingImportData = null
                PlaylistImportStatusManager.activeImport.value
                    ?.id
                    ?.let(PlaylistImportStatusManager::dismiss)
                clearRetainedPreparationResult()
                AndroidPlaylistImportTransfer
                    .start(context, playlistImportManager, data, targetTitle, destination)
                    .onSuccess { showMissingTracks(it) }
                    .onFailure { error ->
                        val missing = (error as? PlaylistImportManager.IncompleteImportException)?.missingTracks.orEmpty()
                        errorDetails = importErrorMessage(error) to missing
                    }
            } finally {
                isBusy = false
            }
        }
    }

    fun startBatchImport(
        loaded: List<SpotifyImportManager.LoadedPlaylist>,
        source: String,
        provider: ImportSourceType,
    ) {
        val imports = preparePlaylistBatch(loaded, source, provider)
        applicationScope.launch(Dispatchers.Main.immediate) {
            isBusy = true
            try {
                clearRetainedPreparationResult()
                AndroidPlaylistImportTransfer
                    .startBatch(context, playlistImportManager, imports)
                    .onSuccess { showMissingTracks(it) }
                    .onFailure { error -> errorDetails = importErrorMessage(error) to emptyList() }
            } finally {
                isBusy = false
            }
        }
    }

    fun openLinkOrTextInput(
        titleRes: StringResource,
        promptRes: StringResource,
        hintRes: StringResource,
        isMultiline: Boolean = false,
        onSubmit: (String) -> Unit,
    ) {
        scope.launch {
            inputDialogTitle = getString(titleRes)
            inputDialogPrompt = getString(promptRes)
            inputDialogHint = getString(hintRes)
            inputDialogIsMultiline = isMultiline
            inputDialogValue.clearText()
            onInputSubmitted = onSubmit
            showInputDialog = true
        }
    }

    fun loadSpotifyLibrary() {
        reportPreparationStartFailure(
            AndroidPlaylistImportTransfer.prepareForeground(
                context = context,
                playlistTitle = spotifySource,
                source = spotifySource,
                type = PlaylistImportPreparationType.SPOTIFY_PLAYLISTS,
            ) { spotifyImportManager.loadPlaylists() },
        )
    }

    fun loadAppleMusicLibrary(token: String) {
        reportPreparationStartFailure(
            AndroidPlaylistImportTransfer.prepareForeground(
                context = context,
                playlistTitle = appleMusicSource,
                source = appleMusicSource,
                type = PlaylistImportPreparationType.APPLE_PLAYLISTS,
            ) {
                ApplePlaylistPreparation(token, AppleMusicPlaylistImporter.loadUserPlaylists(token).getOrThrow())
            },
        )
    }

    fun handleLinkOrTextSubmitted(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return

        if (trimmed.contains("collection/tracks")) {
            if (spotifyImportManager.isAuthenticated) {
                loadSpotifyLibrary()
            } else {
                showSpotifyLogin = true
            }
            return
        }

        val sourceType = UnifiedPlaylistImporter.detectSource(trimmed)
        val initialSource =
            when (sourceType) {
                ImportSourceType.SPOTIFY -> spotifySource
                ImportSourceType.APPLE_MUSIC -> appleMusicSource
                ImportSourceType.YOUTUBE -> youtubeSource
                ImportSourceType.DEEZER -> deezerSource
                ImportSourceType.TIDAL -> tidalSource
                ImportSourceType.AMAZON -> amazonSource
                else -> fileSource
            }
        val guessedTitle =
            trimmed
                .substringAfterLast('/')
                .substringBefore('?')
                .take(30)
                .ifBlank { playlistText }
        reportPreparationStartFailure(
            AndroidPlaylistImportTransfer.prepareForeground(
                context = context,
                playlistTitle = guessedTitle,
                source = initialSource,
                type = PlaylistImportPreparationType.IMPORT_DATA,
            ) { update ->
                playlistImportManager
                    .prepareFromInput(trimmed) { loaded, total ->
                        update(ImportProgressState.LoadingTracks(initialSource, loaded, total))
                    }.getOrThrow()
            },
        )
    }

    val pendingPlaylistLink by PendingPlaylistImport.url.collectAsState()
    LaunchedEffect(pendingPlaylistLink, controlsEnabled) {
        if (pendingPlaylistLink != null && controlsEnabled) PendingPlaylistImport.take()?.let(::handleLinkOrTextSubmitted)
    }

    LaunchedEffect(Unit) {
        AndroidPlaylistImportTransfer.preparationResult.collect { available ->
            if (available == null) {
                retainedPreparationRequestId = null
                return@collect
            }
            val outcome =
                AndroidPlaylistImportTransfer.currentPreparationResult(available.requestId)
                    ?: return@collect
            retainedPreparationRequestId = outcome.requestId
            isSpotifyAuthenticating = false
            isAppleMusicAuthenticating = false
            isDeezerAuthenticating = false
            isTidalAuthenticating = false
            isAmazonAuthenticating = false
            showSpotifyLogin = false
            showAppleMusicLogin = false
            showDeezerLogin = false
            showTidalLogin = false
            showAmazonLogin = false
            outcome.result.exceptionOrNull()?.let { error ->
                Timber.e(error, "Playlist import preparation failed")
                errorDetails = importErrorMessage(error) to emptyList()
                return@collect
            }
            pendingImportData = null
            showDestinationPicker = false
            csvMapping = outcome.csvMapping
            when (outcome.type) {
                PlaylistImportPreparationType.IMPORT_DATA -> {
                    val data = outcome.result.getOrThrow() as ImportedPlaylistData
                    if (data.tracks.size > PlaylistImportManager.MAX_PLAYLIST_TRACKS) {
                        errorDetails = importErrorMessage(ImportException(ImportErrorKey.TooManyTracks)) to emptyList()
                    } else if (data.csv == null && data.tracks.isEmpty()) {
                        errorDetails = getString(Res.string.import_error_empty_playlist) to emptyList()
                    } else {
                        customPlaylistTitle.setTextAndPlaceCursorAtEnd(data.title)
                        pendingImportData = data
                        showDestinationPicker = true
                    }
                }

                PlaylistImportPreparationType.ACCOUNT_PLAYLISTS -> {
                    accountPlaylists = outcome.result.getOrThrow() as AccountPlaylistPreparation
                }

                PlaylistImportPreparationType.SPOTIFY_PLAYLISTS -> {
                    @Suppress("UNCHECKED_CAST")
                    val playlists = outcome.result.getOrThrow() as List<PlaylistMeta>
                    if (spotifyPlaylistMetas !== playlists) selectedSpotifyPlaylistUris = emptySet()
                    spotifyPlaylistMetas = playlists
                    showSpotifyLogin = false
                    showSpotifyPlaylistPicker = true
                }

                PlaylistImportPreparationType.SPOTIFY_TRACKS -> {
                    val result = outcome.result.getOrThrow() as SpotifyImportManager.LoadedPlaylists
                    val loaded = result.playlists
                    if (loadedSpotifyPlaylists !== loaded) {
                        spotifyLoadWarning =
                            if (result.failedCount > 0) {
                                getPluralString(Res.plurals.spotify_import_skipped_playlists, result.failedCount, result.failedCount) +
                                    "\n\n" + result.failures.joinToString("\n") { it.playlistName }
                            } else {
                                null
                            }
                        previewSelectedUri = loaded.firstOrNull()?.uri
                    }
                    loadedSpotifyPlaylists = loaded
                    showSpotifyPreviewSheet = true
                }

                PlaylistImportPreparationType.APPLE_PLAYLISTS -> {
                    val preparation = outcome.result.getOrThrow() as ApplePlaylistPreparation
                    appleMusicUserToken = preparation.token
                    if (appleMusicPlaylistMetas !== preparation.playlists) selectedAppleMusicPlaylistUris = emptySet()
                    appleMusicPlaylistMetas = preparation.playlists
                    showAppleMusicLogin = false
                    showAppleMusicPlaylistPicker = true
                }

                PlaylistImportPreparationType.APPLE_TRACKS -> {
                    @Suppress("UNCHECKED_CAST")
                    val loaded = outcome.result.getOrThrow() as List<SpotifyImportManager.LoadedPlaylist>
                    if (loaded.sumOf { it.tracks.size } > PlaylistImportManager.MAX_PLAYLIST_TRACKS) {
                        errorDetails = importErrorMessage(ImportException(ImportErrorKey.TooManyTracks)) to emptyList()
                        return@collect
                    }
                    if (loadedAppleMusicPlaylists !== loaded) appleMusicPreviewSelectedUri = loaded.firstOrNull()?.uri
                    loadedAppleMusicPlaylists = loaded
                    showAppleMusicPreviewSheet = true
                }
            }
        }
    }

    PopupVisibility(visible = showBackupWarning) {
        AlertDialog(
            onDismissRequest = { showBackupWarning = false },
            title = { Text(stringResource(Res.string.backup_sensitive_title)) },
            text = {
                Text(
                    stringResource(Res.string.backup_sensitive_message),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = warningSeconds == 0,
                    onClick = {
                        showBackupWarning = false
                        if (chooseDirectoryAfterWarning) {
                            chooseDirectoryAfterWarning = false
                            chooseDirectoryLauncher.launchSafely(context, null)
                        } else {
                            val fileName = "${defaultBackupFilename(backupFilenamePrefix)}.zip"
                            if (shareBackupAfterWarning) {
                                scope.launch {
                                    isBusy = true
                                    val shared = context.shareBackup(manager, fileName, shareBackupTitle)
                                    isBusy = false
                                    if (!shared) Toast.makeText(context, backupFailed, Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                createBackupLauncher.launchSafely(context, fileName)
                            }
                        }
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    val actionLabel =
                        if (chooseDirectoryAfterWarning) {
                            stringResource(Res.string.automatic_backup_directory_choose)
                        } else {
                            stringResource(Res.string.action_backup)
                        }
                    Text(
                        if (warningSeconds == 0) {
                            actionLabel
                        } else {
                            "$actionLabel ($warningSeconds)"
                        },
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showBackupWarning = false
                }, shapes = ButtonDefaults.shapes()) { Text(androidStringResource(android.R.string.cancel)) }
            },
        )
    }

    PopupContent(restoreUri) { uri ->
        AlertDialog(
            onDismissRequest = { restoreUri = null },
            title = { Text(stringResource(Res.string.restore_confirm_title)) },
            text = { Text(stringResource(Res.string.restore_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        restoreUri = null
                        scope.launch {
                            isBusy = true
                            isRestoring = true
                            playlistCollectionJob?.cancelAndJoin()
                            val result = manager.restore(uri)
                            isBusy = false
                            isRestoring = false
                            result.exceptionOrNull()?.let { error ->
                                restoreError = error.restoreMessage()
                            }
                        }
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.action_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { restoreUri = null }, shapes = ButtonDefaults.shapes()) {
                    Text(androidStringResource(android.R.string.cancel))
                }
            },
        )
    }

    PopupVisibility(visible = showAutomaticBackupPicker) {
        AlertDialog(
            onDismissRequest = { showAutomaticBackupPicker = false },
            title = { Text(stringResource(Res.string.automatic_backup_restore)) },
            text = {
                if (automaticBackups.isEmpty()) {
                    Text(stringResource(Res.string.automatic_backup_restore_empty))
                } else {
                    LazyColumn {
                        items(
                            automaticBackups,
                            key = { it.uri?.toString() ?: it.file?.absolutePath ?: it.name },
                        ) { backup ->
                            TextButton(
                                onClick = {
                                    automaticBackupToRestore = backup
                                    showAutomaticBackupPicker = false
                                },
                            ) {
                                Text(backup.name)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAutomaticBackupPicker = false
                        restoreLauncher.launchSafely(context, arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                ) {
                    Text(stringResource(Res.string.restore_backup))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAutomaticBackupPicker = false }) {
                    Text(androidStringResource(android.R.string.cancel))
                }
            },
        )
    }

    PopupContent(automaticBackupToRestore) { backup ->
        AlertDialog(
            onDismissRequest = { automaticBackupToRestore = null },
            title = { Text(stringResource(Res.string.restore_confirm_title)) },
            text = { Text(stringResource(Res.string.restore_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        automaticBackupToRestore = null
                        scope.launch {
                            isBusy = true
                            isRestoring = true
                            playlistCollectionJob?.cancelAndJoin()
                            val result =
                                backup.uri?.let { manager.restore(it) }
                                    ?: manager.restore(requireNotNull(backup.file))
                            isBusy = false
                            isRestoring = false
                            result.exceptionOrNull()?.let { error -> restoreError = error.restoreMessage() }
                        }
                    },
                ) {
                    Text(stringResource(Res.string.action_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { automaticBackupToRestore = null }) {
                    Text(androidStringResource(android.R.string.cancel))
                }
            },
        )
    }

    PopupContent(restoreError) { message ->
        AlertDialog(
            onDismissRequest = { restoreError = null },
            title = { Text(stringResource(Res.string.restore_failed)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { restoreError = null }, shapes = ButtonDefaults.shapes()) {
                    Text(androidStringResource(android.R.string.ok))
                }
            },
        )
    }

    PopupVisibility(visible = isRestoring) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        ) {
            Surface(shape = MaterialTheme.shapes.extraLarge) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        stringResource(Res.string.restore_in_progress),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    if (showInputDialog && inputDialogTitle != null && onInputSubmitted != null) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        AlertDialog(
            onDismissRequest = {
                showInputDialog = false
            },
            title = { Text(inputDialogTitle.orEmpty()) },
            text = {
                Column {
                    inputDialogPrompt?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    OutlinedTextField(
                        state = inputDialogValue,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .then(if (inputDialogIsMultiline) Modifier.heightIn(min = 120.dp, max = 240.dp) else Modifier),
                        placeholder = { Text(inputDialogHint.orEmpty()) },
                        lineLimits =
                            if (inputDialogIsMultiline) {
                                TextFieldLineLimits.MultiLine(maxHeightInLines = 12)
                            } else {
                                TextFieldLineLimits.SingleLine
                            },
                    )
                    if (clipboard?.hasPrimaryClip() == true) {
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(
                            onClick = {
                                val item = clipboard.primaryClip?.getItemAt(0)
                                val text = item?.text?.toString()
                                if (!text.isNullOrBlank()) {
                                    inputDialogValue.setTextAndPlaceCursorAtEnd(text)
                                }
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(androidStringResource(android.R.string.paste))
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    modifier = Modifier.navigationPopupSource(),
                    enabled = inputDialogValue.text.isNotBlank(),
                    onClick = {
                        val callback = onInputSubmitted
                        val value = inputDialogValue.text.toString()
                        showInputDialog = false
                        returnToImportInput = { showInputDialog = true }
                        callback?.invoke(value)
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.import_action_start))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showInputDialog = false
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(androidStringResource(android.R.string.cancel))
                }
            },
        )
    }

    PopupVisibility(visible = showSpotifyProviderDialog) {
        ProviderChoiceDialog(
            titleRes = Res.string.import_provider_spotify,
            accountActionRes =
                if (spotifyImportManager.isAuthenticated) {
                    Res.string.import_spotify_account_playlists
                } else {
                    Res.string.import_connect_spotify_account
                },
            descriptionRes =
                if (spotifyImportManager.isAuthenticated) {
                    Res.string.import_spotify_account_playlists
                } else {
                    Res.string.import_provider_spotify_desc
                },
            linkPromptRes = Res.string.import_paste_spotify_link,
            linkHintRes = Res.string.import_paste_spotify_hint,
            input = spotifyInputUrl,
            onConnect = {
                if (spotifyImportManager.isAuthenticated) loadSpotifyLibrary() else showSpotifyLogin = true
            },
            onImportLink = { input ->
                returnToImportInput = { showSpotifyProviderDialog = true }
                handleLinkOrTextSubmitted(input)
            },
            onDismiss = { showSpotifyProviderDialog = false },
        )
    }

    PopupVisibility(visible = showAppleMusicProviderDialog) {
        ProviderChoiceDialog(
            titleRes = Res.string.import_provider_apple_music,
            accountActionRes =
                if (appleMusicUserToken != null) {
                    Res.string.import_apple_music_account_playlists
                } else {
                    Res.string.import_connect_apple_music_account
                },
            descriptionRes = Res.string.import_provider_apple_music_desc,
            linkPromptRes = Res.string.import_paste_apple_music_link,
            linkHintRes = Res.string.import_paste_apple_music_hint,
            input = appleMusicInputUrl,
            onConnect = {
                val token = appleMusicUserToken
                if (token != null) loadAppleMusicLibrary(token) else showAppleMusicLogin = true
            },
            onImportLink = { input ->
                returnToImportInput = { showAppleMusicProviderDialog = true }
                handleLinkOrTextSubmitted(input)
            },
            onDismiss = { showAppleMusicProviderDialog = false },
        )
    }

    pendingImportData?.let { data ->
        val csv = data.csv
        if (csv != null) {
            CsvColumnMappingDialog(
                csv = csv,
                initialMapping = csvMapping ?: csv.guessMapping(),
                onDismiss = {
                    pendingImportData = null
                    showDestinationPicker = false
                    clearRetainedPreparationResult()
                },
                onConfirm = { mapping ->
                    scope.launch {
                        val result =
                            withContext(Dispatchers.Default) {
                                runCatching {
                                    val tracks = csv.tracks(mapping)
                                    if (containsAndroidInaccessibleReference(tracks)) {
                                        throw ImportException(ImportErrorKey.UnsupportedPlaylistEntries)
                                    }
                                    if (tracks.isEmpty()) throw ImportException(ImportErrorKey.NoTracksRecognized)
                                    data.copy(tracks = tracks, csv = null)
                                }
                            }
                        result
                            .onSuccess { mapped ->
                                pendingImportData = mapped
                                AndroidPlaylistImportTransfer.replacePreparationResult(mapped, mapping)
                            }.onFailure { error ->
                                pendingImportData = null
                                showDestinationPicker = false
                                clearRetainedPreparationResult()
                                errorDetails = importErrorMessage(error) to emptyList()
                            }
                    }
                },
            )
        } else if (showDestinationPicker) {
            val canManagePlaylists = GlobalYouTubeRepository.instance.canManagePlaylists()
            val onBack = {
                showDestinationPicker = false
                if (!AndroidPlaylistImportTransfer.restorePreviousPreparation()) {
                    val returnToInput = returnToImportInput
                    pendingImportData = null
                    PlaylistImportStatusManager.activeImport.value
                        ?.id
                        ?.let(PlaylistImportStatusManager::dismiss)
                    clearRetainedPreparationResult()
                    returnToInput?.invoke()
                }
            }
            TaskBottomSheet(
                title = pluralStringResource(Res.plurals.import_playlists, data.sourcePlaylistCount),
                onDismissRequest = onBack,
                modifier = Modifier.imePadding(),
            ) {
                HorizontalDivider()
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Text(
                            pluralStringResource(
                                Res.plurals.import_playlists_notice,
                                data.sourcePlaylistCount,
                                pluralStringResource(Res.plurals.n_song, data.tracks.size, data.tracks.size),
                                data.sourcePlaylistCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (data.provider == ImportSourceType.SPOTIFY) item { ImportRunningNotice() }
                    item {
                        OutlinedTextField(
                            state =
                                if (destinationType == DestinationType.FAVORITES) {
                                    val title = stringResource(Res.string.import_destination_favorites)
                                    remember(title) { TextFieldState(title) }
                                } else {
                                    customPlaylistTitle
                                },
                            label = { Text(stringResource(Res.string.playlist_name)) },
                            enabled = selectedDestinationPlaylist == null && destinationType != DestinationType.FAVORITES,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ExpressiveFilterChip(
                                selected = selectedDestinationPlaylist == null && destinationType == DestinationType.LOCAL,
                                onClick = {
                                    selectedDestinationPlaylist = null
                                    destinationType = DestinationType.LOCAL
                                },
                                label = { Text(stringResource(Res.string.local_playlist)) },
                            )
                            ExpressiveFilterChip(
                                selected = selectedDestinationPlaylist == null && destinationType == DestinationType.FAVORITES,
                                onClick = {
                                    selectedDestinationPlaylist = null
                                    destinationType = DestinationType.FAVORITES
                                },
                                label = { Text(stringResource(Res.string.import_destination_favorites)) },
                            )
                            if (canManagePlaylists) {
                                ExpressiveFilterChip(
                                    selected = selectedDestinationPlaylist == null && destinationType == DestinationType.SYNCED,
                                    onClick = {
                                        selectedDestinationPlaylist = null
                                        destinationType = DestinationType.SYNCED
                                    },
                                    label = { Text(stringResource(Res.string.youtube_music)) },
                                )
                            }
                        }
                    }
                    if (editablePlaylists.isNotEmpty()) {
                        item {
                            Text(
                                stringResource(Res.string.or_choose_existing_playlist),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(editablePlaylists) { playlist ->
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .selectable(
                                            selected = selectedDestinationPlaylist?.id == playlist.id,
                                            onClick = { selectedDestinationPlaylist = playlist },
                                            role = Role.RadioButton,
                                        ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = selectedDestinationPlaylist?.id == playlist.id,
                                    onClick = null,
                                )
                                Text(playlist.name, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onBack, modifier = Modifier.tvFocusHighlight(CircleShape), shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(Res.string.back))
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        modifier = Modifier.tvFocusHighlight(CircleShape),
                        enabled =

                            selectedDestinationPlaylist != null ||
                                destinationType == DestinationType.FAVORITES ||
                                customPlaylistTitle.text.isNotBlank(),
                        onClick = {
                            val destination =
                                when {
                                    selectedDestinationPlaylist != null -> {
                                        PlaylistImportManager.Destination.EXISTING(selectedDestinationPlaylist!!)
                                    }

                                    destinationType == DestinationType.FAVORITES -> {
                                        PlaylistImportManager.Destination.Favorites
                                    }

                                    destinationType == DestinationType.SYNCED -> {
                                        PlaylistImportManager.Destination.NewSynced
                                    }

                                    else -> {
                                        PlaylistImportManager.Destination.NewLocal
                                    }
                                }
                            showDestinationPicker = false
                            startUnifiedImport(data, destination)
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(Res.string.import_action_start))
                    }
                }
            }
        }
    }

    errorDetails?.let { (message, unimported) ->
        AlertDialog(
            onDismissRequest = {
                errorDetails = null
                clearRetainedPreparationResult()
            },
            title = { Text(stringResource(Res.string.import_error_details_title)) },
            text = {
                Column {
                    Text(message, style = MaterialTheme.typography.bodyMedium)
                    if (unimported.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        LazyColumn(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 260.dp),
                        ) {
                            items(unimported) { track ->
                                Text(
                                    text = "• ${track.artist.ifBlank { unknownText }} -\u00a0${track.title}",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        errorDetails = null
                        clearRetainedPreparationResult()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.close))
                }
            },
        )
    }

    PopupContent(duplicateWarning) { dup ->
        AlertDialog(
            onDismissRequest = {
                duplicateWarning = null
                pendingDuplicateDestination = null
                pendingImportData = null
                clearRetainedPreparationResult()
            },
            title = { Text(stringResource(Res.string.import_duplicate_playlist_title)) },
            text = {
                Text(
                    stringResource(Res.string.import_duplicate_playlist_message, dup.existingPlaylistName, dup.trackCount),
                )
            },
            confirmButton = {
                fun start(
                    destination: PlaylistImportManager.Destination?,
                    ignoreDuplicate: Boolean,
                ) {
                    val data = pendingImportData ?: return
                    if (destination == null) return
                    duplicateWarning = null
                    pendingDuplicateDestination = null
                    startUnifiedImport(data, destination, ignoreDuplicate)
                }
                DuplicatePlaylistActions(
                    duplicate = dup,
                    onAddMissing = { start(it, ignoreDuplicate = false) },
                    onImportAnyway = { start(pendingDuplicateDestination, ignoreDuplicate = true) },
                )
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        duplicateWarning = null
                        pendingDuplicateDestination = null
                        pendingImportData = null
                        clearRetainedPreparationResult()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.import_duplicate_playlist_skip))
                }
            },
        )
    }

    if (showSpotifyLogin) {
        SpotifyLoginScreen(
            isAuthenticating = isSpotifyAuthenticating,
            authenticationError = spotifyAuthenticationError,
            onClearAuthenticationError = { spotifyAuthenticationError = null },
            onSessionCookie = { cookie ->
                if (!isSpotifyAuthenticating) {
                    isSpotifyAuthenticating = true
                    spotifyAuthenticationError = null
                    reportPreparationStartFailure(
                        AndroidPlaylistImportTransfer.prepareForeground(
                            context = context,
                            playlistTitle = spotifySource,
                            source = spotifySource,
                            type = PlaylistImportPreparationType.SPOTIFY_PLAYLISTS,
                        ) {
                            spotifyImportManager.authenticate(cookie)
                            spotifyImportManager.loadPlaylists()
                        },
                        showError = false,
                    ) { error ->
                        isSpotifyAuthenticating = false
                        spotifyAuthenticationError = importErrorMessage(error)
                    }
                }
            },
            onNavigateBack = {
                showSpotifyLogin = false
                isSpotifyAuthenticating = false
                spotifyAuthenticationError = null
            },
        )
    }

    spotifyPlaylistMetas?.let { metas ->
        if (showSpotifyPlaylistPicker) {
            SpotifyPlaylistPickerSheet(
                playlists = metas,
                selectedUris = selectedSpotifyPlaylistUris,
                onSelectionChange = { selectedSpotifyPlaylistUris = it },
                onReview = {
                    showSpotifyPlaylistPicker = false
                    val selectedMetas = metas.filter { it.uri in selectedSpotifyPlaylistUris }
                    reportPreparationStartFailure(
                        AndroidPlaylistImportTransfer.prepareForeground(
                            context = context,
                            playlistTitle = spotifySource,
                            source = spotifySource,
                            type = PlaylistImportPreparationType.SPOTIFY_TRACKS,
                            replaceRetainedResult = true,
                        ) { update ->
                            spotifyImportManager.loadPlaylistsForImport(
                                playlists = selectedMetas,
                                onTrackProgress = { _, _, loaded, total ->
                                    update(ImportProgressState.LoadingTracks(spotifySource, loaded, total))
                                },
                            )
                        },
                    )
                },
                onDismiss = {
                    showSpotifyPlaylistPicker = false
                    clearRetainedPreparationResult()
                },
            )
        }
    }

    PopupContent(spotifyLoadWarning) { warning ->
        AlertDialog(
            onDismissRequest = { spotifyLoadWarning = null },
            title = { Text(stringResource(Res.string.import_error_details_title)) },
            text = { Text(warning) },
            confirmButton = {
                TextButton(
                    onClick = { spotifyLoadWarning = null },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(Res.string.close)) }
            },
        )
    }

    loadedSpotifyPlaylists?.let { loaded ->
        if (showSpotifyPreviewSheet && spotifyLoadWarning == null) {
            SpotifyPlaylistPreviewSheet(
                playlists = loaded,
                selectedPlaylistUri = previewSelectedUri,
                onPlaylistSelected = { previewSelectedUri = it },
                onBack = {
                    showSpotifyPreviewSheet = false
                    AndroidPlaylistImportTransfer.restorePreviousPreparation()
                },
                onContinue = continueImport@{
                    showSpotifyPreviewSheet = false
                    if (loaded.size > 1) {
                        startBatchImport(loaded, spotifySource, ImportSourceType.SPOTIFY)
                        return@continueImport
                    }
                    val data =
                        preparePlaylistPreview(loaded.singleOrNull(), importProviderSpotifyText, spotifySource, ImportSourceType.SPOTIFY)
                    customPlaylistTitle.setTextAndPlaceCursorAtEnd(data.title)
                    pendingImportData = data
                    AndroidPlaylistImportTransfer.replacePreparationResult(data)
                    showDestinationPicker = true
                },
            )
        }
    }

    if (showAppleMusicLogin) {
        AppleMusicLoginScreen(
            isAuthenticating = isAppleMusicAuthenticating,
            authenticationError = appleMusicAuthenticationError,
            onClearAuthenticationError = { appleMusicAuthenticationError = null },
            onSessionToken = { token ->
                showAppleMusicLogin = false
                loadAppleMusicLibrary(token)
            },
            onNavigateBack = {
                showAppleMusicLogin = false
                isAppleMusicAuthenticating = false
                appleMusicAuthenticationError = null
            },
        )
    }

    appleMusicPlaylistMetas?.let { metas ->
        if (showAppleMusicPlaylistPicker) {
            SpotifyPlaylistPickerSheet(
                title = stringResource(Res.string.import_provider_apple_music),
                playlists = metas,
                selectedUris = selectedAppleMusicPlaylistUris,
                onSelectionChange = { selectedAppleMusicPlaylistUris = it },
                onReview = {
                    showAppleMusicPlaylistPicker = false
                    val token = appleMusicUserToken ?: return@SpotifyPlaylistPickerSheet
                    val selectedMetas = metas.filter { it.uri in selectedAppleMusicPlaylistUris }
                    reportPreparationStartFailure(
                        AndroidPlaylistImportTransfer.prepareForeground(
                            context = context,
                            playlistTitle = appleMusicSource,
                            source = appleMusicSource,
                            type = PlaylistImportPreparationType.APPLE_TRACKS,
                            replaceRetainedResult = true,
                        ) { update ->
                            selectedMetas.mapIndexed { index, meta ->
                                update(ImportProgressState.LoadingTracks(appleMusicSource, index + 1, selectedMetas.size))
                                val importedData =
                                    AppleMusicPlaylistImporter
                                        .loadUserPlaylistTracks(
                                            userToken = token,
                                            playlistUriOrId = meta.uri,
                                            playlistName = meta.name,
                                            onProgress = { current, total ->
                                                update(
                                                    ImportProgressState.LoadingTracks(
                                                        appleMusicSource,
                                                        current,
                                                        total,
                                                    ),
                                                )
                                            },
                                        ).getOrThrow()
                                importedData.toLoadedPlaylist(meta.uri, meta.name, meta.image)
                            }
                        },
                    )
                },
                onDismiss = {
                    showAppleMusicPlaylistPicker = false
                    clearRetainedPreparationResult()
                },
            )
        }
    }

    loadedAppleMusicPlaylists?.let { loaded ->
        if (showAppleMusicPreviewSheet) {
            val appleMusicDefaultName = importProviderAppleMusicText
            SpotifyPlaylistPreviewSheet(
                title = pluralStringResource(Res.plurals.import_review_playlists, loaded.size, appleMusicDefaultName),
                playlists = loaded,
                selectedPlaylistUri = appleMusicPreviewSelectedUri,
                onPlaylistSelected = { appleMusicPreviewSelectedUri = it },
                onBack = {
                    showAppleMusicPreviewSheet = false
                    AndroidPlaylistImportTransfer.restorePreviousPreparation()
                },
                onContinue = continueImport@{
                    showAppleMusicPreviewSheet = false
                    if (loaded.size > 1) {
                        startBatchImport(loaded, appleMusicSource, ImportSourceType.APPLE_MUSIC)
                        return@continueImport
                    }
                    val data =
                        preparePlaylistPreview(loaded.singleOrNull(), appleMusicDefaultName, appleMusicSource, ImportSourceType.APPLE_MUSIC)
                    customPlaylistTitle.setTextAndPlaceCursorAtEnd(data.title)
                    pendingImportData = data
                    AndroidPlaylistImportTransfer.replacePreparationResult(data)
                    showDestinationPicker = true
                },
            )
        }
    }

    PopupContent(accountPlaylists) { preparation ->
        AlertDialog(
            onDismissRequest = {
                accountPlaylists = null
                clearRetainedPreparationResult()
            },
            title = { Text(preparation.source) },
            text = {
                LazyColumn {
                    item { Text(stringResource(Res.string.import_choose_single_playlist)) }
                    items(preparation.playlists, key = { it.id }) { playlist ->
                        TextButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                reportPreparationStartFailure(
                                    AndroidPlaylistImportTransfer
                                        .prepareForeground(
                                            context = context,
                                            playlistTitle = playlist.title,
                                            source = preparation.source,
                                            type = PlaylistImportPreparationType.IMPORT_DATA,
                                            replaceRetainedResult = true,
                                        ) { update ->
                                            playlist
                                                .load { loaded, total ->
                                                    update(ImportProgressState.LoadingTracks(preparation.source, loaded, total))
                                                }.copy(provider = preparation.provider)
                                        },
                                )
                                accountPlaylists = null
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(playlist.title) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = {
                    accountPlaylists = null
                    clearRetainedPreparationResult()
                }, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.close)) }
            },
        )
    }

    PopupVisibility(visible = showDeezerProviderDialog) {
        ProviderChoiceDialog(
            titleRes = Res.string.import_provider_deezer,
            accountActionRes = Res.string.import_connect_deezer_account,
            descriptionRes = Res.string.import_provider_deezer_desc,
            linkPromptRes = Res.string.import_paste_deezer_link,
            linkHintRes = Res.string.import_paste_deezer_hint,
            input = deezerInputUrl,
            onConnect = { showDeezerLogin = true },
            onImportLink = { input ->
                returnToImportInput = { showDeezerProviderDialog = true }
                handleLinkOrTextSubmitted(input)
            },
            onDismiss = { showDeezerProviderDialog = false },
        )
    }

    if (showDeezerLogin) {
        DeezerLoginScreen(
            isAuthenticating = isDeezerAuthenticating,
            authenticationError = deezerAuthenticationError,
            onClearAuthenticationError = { deezerAuthenticationError = null },
            onSessionToken = { arl ->
                if (!isDeezerAuthenticating) {
                    isDeezerAuthenticating = true
                    deezerAuthenticationError = null
                    reportPreparationStartFailure(
                        AndroidPlaylistImportTransfer.prepareForeground(
                            context = context,
                            playlistTitle = deezerSource,
                            source = deezerSource,
                            type = PlaylistImportPreparationType.ACCOUNT_PLAYLISTS,
                        ) { _ ->
                            val manager = DeezerImportManager()
                            try {
                                manager.authenticate(arl)
                                val likedSongsName = getString(Res.string.liked_songs)
                                val playlists = manager.loadPlaylists(likedSongsName = likedSongsName)
                                AccountPlaylistPreparation(
                                    source = deezerSource,
                                    provider = ImportSourceType.DEEZER,
                                    playlists =
                                        playlists.map { playlist ->
                                            AccountPlaylistChoice(playlist.id, playlist.name) { progress ->
                                                manager.loadPlaylist(playlist, likedSongsName, progress)
                                            }
                                        },
                                    onClose = manager::close,
                                )
                            } catch (error: Throwable) {
                                manager.close()
                                throw error
                            }
                        },
                        showError = false,
                    ) { error ->
                        isDeezerAuthenticating = false
                        deezerAuthenticationError = importErrorMessage(error)
                    }
                }
            },
            onNavigateBack = {
                showDeezerLogin = false
                isDeezerAuthenticating = false
                deezerAuthenticationError = null
            },
        )
    }

    PopupVisibility(visible = showTidalProviderDialog) {
        ProviderChoiceDialog(
            titleRes = Res.string.import_provider_tidal,
            accountActionRes = Res.string.import_connect_tidal_account,
            descriptionRes = Res.string.import_provider_tidal_desc,
            linkPromptRes = Res.string.import_paste_tidal_prompt,
            linkHintRes = Res.string.import_paste_tidal_hint,
            input = tidalInputUrl,
            onConnect = { showTidalLogin = true },
            onImportLink = { input ->
                returnToImportInput = { showTidalProviderDialog = true }
                handleLinkOrTextSubmitted(input)
            },
            onDismiss = { showTidalProviderDialog = false },
        )
    }

    if (showTidalLogin) {
        TidalLoginScreen(
            isAuthenticating = isTidalAuthenticating,
            authenticationError = tidalAuthenticationError,
            onClearAuthenticationError = { tidalAuthenticationError = null },
            onSessionAuthenticated = { sid, uid ->
                if (!isTidalAuthenticating) {
                    isTidalAuthenticating = true
                    tidalAuthenticationError = null
                    reportPreparationStartFailure(
                        AndroidPlaylistImportTransfer.prepareForeground(
                            context = context,
                            playlistTitle = tidalSource,
                            source = tidalSource,
                            type = PlaylistImportPreparationType.ACCOUNT_PLAYLISTS,
                        ) { _ ->
                            val manager = TidalImportManager()
                            try {
                                manager.authenticate(sid, uid)
                                val likedSongsName = getString(Res.string.liked_songs)
                                val playlists = manager.loadPlaylists(likedSongsName = likedSongsName)
                                AccountPlaylistPreparation(
                                    source = tidalSource,
                                    provider = ImportSourceType.TIDAL,
                                    playlists =
                                        playlists.map { playlist ->
                                            AccountPlaylistChoice(playlist.id, playlist.name) { progress ->
                                                manager.loadPlaylist(playlist, likedSongsName, progress)
                                            }
                                        },
                                    onClose = manager::close,
                                )
                            } catch (error: Throwable) {
                                manager.close()
                                throw error
                            }
                        },
                        showError = false,
                    ) { error ->
                        isTidalAuthenticating = false
                        tidalAuthenticationError = importErrorMessage(error)
                    }
                }
            },
            onNavigateBack = {
                showTidalLogin = false
                isTidalAuthenticating = false
                tidalAuthenticationError = null
            },
        )
    }

    PopupVisibility(visible = showAmazonProviderDialog) {
        ProviderChoiceDialog(
            titleRes = Res.string.import_provider_amazon,
            accountActionRes = Res.string.import_connect_amazon_music_account,
            descriptionRes = Res.string.import_provider_amazon_desc,
            linkPromptRes = Res.string.import_paste_amazon_prompt,
            linkHintRes = Res.string.import_paste_amazon_hint,
            input = amazonInputUrl,
            onConnect = { showAmazonLogin = true },
            onImportLink = { input ->
                returnToImportInput = { showAmazonProviderDialog = true }
                handleLinkOrTextSubmitted(input)
            },
            onDismiss = { showAmazonProviderDialog = false },
        )
    }

    if (showAmazonLogin) {
        AmazonMusicLoginScreen(
            isAuthenticating = isAmazonAuthenticating,
            authenticationError = amazonAuthenticationError,
            onClearAuthenticationError = { amazonAuthenticationError = null },
            onSessionToken = { cookies, host ->
                if (!isAmazonAuthenticating) {
                    isAmazonAuthenticating = true
                    amazonAuthenticationError = null
                    reportPreparationStartFailure(
                        AndroidPlaylistImportTransfer.prepareForeground(
                            context = context,
                            playlistTitle = amazonSource,
                            source = amazonSource,
                            type = PlaylistImportPreparationType.ACCOUNT_PLAYLISTS,
                        ) { _ ->
                            val manager = AmazonMusicImportManager()
                            try {
                                manager.authenticate(cookies, host)
                                val likedSongsName = getString(Res.string.liked_songs)
                                val playlists = manager.loadPlaylists(likedSongsName = likedSongsName)
                                AccountPlaylistPreparation(
                                    source = amazonSource,
                                    provider = ImportSourceType.AMAZON,
                                    playlists =
                                        playlists.map { playlist ->
                                            AccountPlaylistChoice(playlist.id, playlist.name) { progress ->
                                                manager.loadPlaylist(playlist, likedSongsName, progress)
                                            }
                                        },
                                    onClose = manager::close,
                                )
                            } catch (error: Throwable) {
                                manager.close()
                                throw error
                            }
                        },
                        showError = false,
                    ) { error ->
                        isAmazonAuthenticating = false
                        amazonAuthenticationError = importErrorMessage(error)
                    }
                }
            },
            onNavigateBack = {
                showAmazonLogin = false
                isAmazonAuthenticating = false
                amazonAuthenticationError = null
            },
        )
    }

    SettingsSubScreen(
        title = stringResource(Res.string.backup_restore_title),
        onNavigateBack = onNavigateBack,
    ) {
        val frequency = AutoBackupFrequency.fromSetting(appSettings.autoBackupFrequency)
        SettingsSubScreenGroup(
            title = stringResource(Res.string.automatic_backup),
            description = stringResource(Res.string.automatic_backup_location),
            items =
                listOf(
                    switchSettingsItem(
                        title = stringResource(Res.string.automatic_backup),
                        description = stringResource(Res.string.automatic_backup_description),
                        checked = appSettings.autoBackupEnabled,
                        currentChecked = { appSettings.autoBackupEnabled },
                        onCheckedChange = { appSettings.autoBackupEnabled = it },
                    ),
                    listChooserSettingsItem(
                        title = stringResource(Res.string.automatic_backup_frequency),
                        options = AutoBackupFrequency.entries,
                        selectedOption = frequency,
                        optionToString = { selectedFrequency ->
                            stringResource(
                                when (selectedFrequency) {
                                    AutoBackupFrequency.DAILY -> Res.string.automatic_backup_daily
                                    AutoBackupFrequency.WEEKLY -> Res.string.automatic_backup_weekly
                                    AutoBackupFrequency.MONTHLY -> Res.string.automatic_backup_monthly
                                },
                            )
                        },
                        enabled = appSettings.autoBackupEnabled,
                    ) { selectedFrequency -> appSettings.autoBackupFrequency = selectedFrequency.name },
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.automatic_backup_directory),
                        description =
                            if (appSettings.autoBackupDirectory.isBlank()) {
                                stringResource(Res.string.automatic_backup_directory_default)
                            } else if (
                                appSettings.autoBackupDirectory.startsWith("content://") &&
                                context.contentResolver.persistedUriPermissions.none {
                                    it.uri.toString() == appSettings.autoBackupDirectory &&
                                        it.isReadPermission &&
                                        it.isWritePermission
                                }
                            ) {
                                directoryPermissionLostMessage
                            } else {
                                AudioCacheManager.formatDocumentTreeUriLabel(
                                    appSettings.autoBackupDirectory,
                                    stringResource(Res.string.automatic_backup_directory_default),
                                )
                            },
                        trailingContent = {
                            if (appSettings.autoBackupDirectory.isNotBlank()) {
                                TextButton(
                                    onClick = {
                                        val previousDirectory = appSettings.autoBackupDirectory
                                        appSettings.autoBackupDirectory = ""
                                        releaseUnusedDirectoryGrant(previousDirectory, "")
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                ) {
                                    Text(stringResource(Res.string.reset))
                                }
                            } else {
                                TextButton(
                                    onClick = {
                                        chooseDirectoryAfterWarning = true
                                        showBackupWarning = true
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                ) {
                                    Text(stringResource(Res.string.automatic_backup_directory_choose))
                                }
                            }
                        },
                        enabled = appSettings.autoBackupEnabled,
                        onClick = {
                            chooseDirectoryAfterWarning = true
                            showBackupWarning = true
                        },
                    ),
                ),
        )
        if (isBusy) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        SettingsSubScreenGroup(
            title = stringResource(Res.string.backup_restore_title),
            items =
                listOfNotNull(
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.action_backup),
                        description =
                            if (isBusy) {
                                stringResource(
                                    Res.string.backup_restore_busy,
                                )
                            } else {
                                stringResource(Res.string.backup_restore_export_desc)
                            },
                        enabled = controlsEnabled,
                        onClick = {
                            chooseDirectoryAfterWarning = false
                            shareBackupAfterWarning = false
                            showBackupWarning = true
                        },
                    ),
                    SettingsSubScreenItem(
                        title = shareBackupTitle,
                        description =
                            if (isBusy) {
                                stringResource(Res.string.backup_restore_busy)
                            } else {
                                stringResource(Res.string.backup_share_desc)
                            },
                        enabled = controlsEnabled,
                        onClick = {
                            chooseDirectoryAfterWarning = false
                            shareBackupAfterWarning = true
                            showBackupWarning = true
                        },
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.action_restore),
                        description =
                            if (isBusy) {
                                stringResource(
                                    Res.string.backup_restore_busy,
                                )
                            } else {
                                stringResource(Res.string.backup_restore_import_desc)
                            },
                        enabled = controlsEnabled,
                        onClick = {
                            scope.launch {
                                isListingAutomaticBackups = true
                                val listedDirectory = appSettings.autoBackupDirectory
                                val listResult =
                                    try {
                                        withContext(Dispatchers.IO) {
                                            runCatching { AutomaticBackupWorker.listBackups(context) }
                                        }
                                    } finally {
                                        isListingAutomaticBackups = false
                                    }
                                if (appSettings.autoBackupDirectory != listedDirectory) {
                                    releaseUnusedDirectoryGrant(listedDirectory, appSettings.autoBackupDirectory)
                                    restoreLauncher.launchSafely(
                                        context,
                                        arrayOf("application/zip", "application/octet-stream", "*/*"),
                                    )
                                    return@launch
                                }
                                listResult
                                    .onSuccess { backups ->
                                        automaticBackups = backups
                                        if (backups.isNotEmpty()) {
                                            showAutomaticBackupPicker = true
                                        } else {
                                            restoreLauncher.launchSafely(
                                                context,
                                                arrayOf("application/zip", "application/octet-stream", "*/*"),
                                            )
                                        }
                                    }.onFailure { error ->
                                        Timber.w(error, "Failed to list automatic backups")
                                        Toast.makeText(context, directoryPermissionLostMessage, Toast.LENGTH_SHORT).show()
                                        restoreLauncher.launchSafely(
                                            context,
                                            arrayOf("application/zip", "application/octet-stream", "*/*"),
                                        )
                                    }
                            }
                        },
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.recover_artists_title),
                        description = stringResource(Res.string.recover_artists_desc),
                        enabled = controlsEnabled,
                        onClick = {
                            artistRecoveryLauncher.launchSafely(context, arrayOf("application/zip", "application/octet-stream", "*/*"))
                        },
                    ),
                    legacyRecoveryCopy?.let {
                        SettingsSubScreenItem(
                            title = stringResource(Res.string.legacy_recovery_export_title),
                            description = stringResource(Res.string.legacy_recovery_export_desc),
                            enabled = controlsEnabled,
                            onClick = {
                                exportRecoveryLauncher.launchSafely(context, "${defaultBackupFilename(backupFilenamePrefix)}-v13.zip")
                            },
                        )
                    },
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.metrolist_merge_title),
                        description = stringResource(Res.string.metrolist_merge_desc),
                        enabled = controlsEnabled,
                        onClick = ::pickLibraryToMerge,
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.foreign_import_title),
                        description =
                            if (isBusy) {
                                stringResource(Res.string.backup_restore_busy)
                            } else {
                                stringResource(Res.string.foreign_import_desc)
                            },
                        enabled = controlsEnabled,
                        onClick = ::pickLibraryToMerge,
                    ),
                ),
        )

        SettingsSubScreenGroup(
            title = stringResource(Res.string.playlist_imports_title),
            items =
                listOf(
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.import_provider_spotify),
                        description = stringResource(Res.string.import_provider_spotify_desc),
                        enabled = controlsEnabled,
                        onClick = {
                            spotifyInputUrl.clearText()
                            showSpotifyProviderDialog = true
                        },
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.import_provider_apple_music),
                        description = stringResource(Res.string.import_provider_apple_music_desc),
                        enabled = controlsEnabled,
                        onClick = {
                            appleMusicInputUrl.clearText()
                            showAppleMusicProviderDialog = true
                        },
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.import_provider_youtube),
                        description = stringResource(Res.string.import_provider_youtube_desc),
                        enabled = controlsEnabled,
                        onClick = {
                            openLinkOrTextInput(
                                titleRes = Res.string.import_provider_youtube,
                                promptRes = Res.string.import_paste_youtube_link,
                                hintRes = Res.string.import_paste_youtube_hint,
                                isMultiline = false,
                                onSubmit = ::handleLinkOrTextSubmitted,
                            )
                        },
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.import_provider_deezer),
                        description = stringResource(Res.string.import_provider_deezer_desc),
                        enabled = controlsEnabled,
                        onClick = {
                            deezerInputUrl.clearText()
                            showDeezerProviderDialog = true
                        },
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.import_provider_tidal),
                        description = stringResource(Res.string.import_provider_tidal_desc),
                        enabled = controlsEnabled,
                        onClick = {
                            tidalInputUrl.clearText()
                            showTidalProviderDialog = true
                        },
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.import_provider_amazon),
                        description = stringResource(Res.string.import_provider_amazon_desc),
                        enabled = controlsEnabled,
                        onClick = {
                            amazonInputUrl.clearText()
                            showAmazonProviderDialog = true
                        },
                    ),
                    SettingsSubScreenItem(
                        title = stringResource(Res.string.import_provider_file),
                        description = stringResource(Res.string.import_provider_file_desc),
                        enabled = controlsEnabled,
                        onClick = {
                            openPlaylistFile()
                        },
                    ),
                ),
        )
    }
}

private suspend fun Throwable.restoreMessage(): String =
    when (this) {
        is BackupRestoreManager.IncompatibleBackupException -> {
            getString(
                Res.string.restore_database_incompatible,
                backupVersion,
                currentVersion,
            )
        }

        is BackupRestoreManager.RestoreFailedException -> {
            getString(
                Res.string.restore_failed_detail,
                getString(stage.descriptionResource),
                cause?.message?.takeIf(String::isNotBlank) ?: getString(Res.string.restore_error_unknown),
            )
        }

        else -> {
            getString(
                Res.string.restore_failed_detail,
                getString(Res.string.restore_stage_reading_backup),
                message?.takeIf(String::isNotBlank) ?: getString(Res.string.restore_error_unknown),
            )
        }
    }

private val BackupRestoreManager.RestoreStage.descriptionResource: StringResource
    get() =
        when (this) {
            BackupRestoreManager.RestoreStage.READING_BACKUP -> Res.string.restore_stage_reading_backup
            BackupRestoreManager.RestoreStage.READING_SETTINGS -> Res.string.restore_stage_reading_settings
            BackupRestoreManager.RestoreStage.VALIDATING_DATABASE -> Res.string.restore_stage_validating_database
            BackupRestoreManager.RestoreStage.CONVERTING_DATABASE -> Res.string.restore_stage_converting_database
            BackupRestoreManager.RestoreStage.STOPPING_APP -> Res.string.restore_stage_stopping_app
            BackupRestoreManager.RestoreStage.INSTALLING_DATABASE -> Res.string.restore_stage_installing_database
            BackupRestoreManager.RestoreStage.VERIFYING_DATABASE -> Res.string.restore_stage_verifying_database
            BackupRestoreManager.RestoreStage.APPLYING_SETTINGS -> Res.string.restore_stage_applying_settings
            BackupRestoreManager.RestoreStage.RESTARTING_APP -> Res.string.restore_stage_restarting_app
        }

/** Writes a backup into the FileProvider cache directory and opens the share sheet. Returns false when the backup fails. */
private suspend fun Context.shareBackup(
    manager: BackupRestoreManager,
    fileName: String,
    chooserTitle: String,
): Boolean {
    val directory = File(cacheDir, "shared_backups")
    // Earlier shares may still be read by the receiving app, so they are removed only when a new share starts.
    withContext(Dispatchers.IO) { directory.listFiles()?.forEach(File::delete) }
    val file = File(directory, fileName)
    if (manager.backup(file).isFailure) return false
    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    startActivitySafely(Intent.createChooser(intent, chooserTitle))
    return true
}

private suspend fun Context.displayNameOf(uri: Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching { displayName(uri) }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

private val PLAYLIST_FILE_EXTENSIONS = setOf("csv", "tsv", "m3u", "m3u8", "json", "txt")

private fun String?.isPlaylistFileName(): Boolean = this?.substringAfterLast('.', "")?.lowercase() in PLAYLIST_FILE_EXTENSIONS

@Composable
private fun ArtistRecoverySheet(
    preview: LegacyArtistRecovery,
    onDismiss: () -> Unit,
    onApply: (Set<String>) -> Unit,
) {
    val selected = remember(preview) { mutableStateSetOf<String>() }
    TaskBottomSheet(
        title = stringResource(Res.string.recover_artists_title),
        supportingText = stringResource(Res.string.recover_artists_review),
        onDismissRequest = onDismiss,
    ) {
        val allSelected = selected.size == preview.edits.size
        TextButton(
            onClick = {
                if (allSelected) selected.clear() else preview.edits.mapTo(selected) { it.songId }
            },
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            Text(stringResource(if (allSelected) Res.string.deselect_all else Res.string.select_all))
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(preview.edits, key = { it.songId }) { edit ->
                val checked = edit.songId in selected
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .toggleable(checked, role = Role.Checkbox) {
                                if (it) selected.add(edit.songId) else selected.remove(edit.songId)
                            }.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(checked, onCheckedChange = null)
                    Column(Modifier.weight(1f)) {
                        Text(edit.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(
                                Res.string.recover_artists_comparison,
                                edit.currentArtists.ifBlank { stringResource(Res.string.unknown_artist) },
                                edit.savedArtists,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
            Button(onClick = { onApply(selected.toSet()) }, enabled = selected.isNotEmpty()) {
                Text(stringResource(Res.string.recover_artists_apply, selected.size))
            }
        }
    }
}
