package com.metrolist.android.backup

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.metrolist.android.BuildConfig
import com.metrolist.android.R
import com.metrolist.shared.backup.AutoBackupDestination
import com.metrolist.shared.backup.AutoBackupFrequency
import com.metrolist.shared.backup.DriveAccountConnectionState
import com.metrolist.shared.backup.DriveCleanupException
import com.metrolist.shared.backup.DriveReauthorizationRequiredException
import com.metrolist.shared.backup.GoogleDriveBackupClient
import com.metrolist.shared.backup.defaultBackupFilename
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.automatic_backup
import com.metrolist.shared.generated.resources.automatic_backup_notification
import com.metrolist.shared.generated.resources.automatic_backup_notification_channel
import com.metrolist.shared.generated.resources.google_drive_backup_folder
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import org.jetbrains.compose.resources.getString
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.concurrent.TimeUnit

class AutomaticBackupWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = backupMutex.withLock { doWorkLocked() }

    private suspend fun doWorkLocked(): Result {
        if (inputData.getBoolean(PRUNE_ONLY_KEY, false)) {
            return runCatching { pruneBackups(File(applicationContext.filesDir, BACKUP_DIRECTORY)) }
                .fold({ Result.success() }, { Result.retry() })
        }
        if (inputData.getBoolean(CLEANUP_ONLY_KEY, false)) return cleanupDriveOnly()
        val settings = Settings.shared
        if (!settings.autoBackupEnabled) return Result.success()
        val brokerUrl = BuildConfig.DRIVE_BROKER_URL.takeIf(String::isNotBlank)
        DriveAccountConnectionState.normalizeAutoBackupDestination(brokerUrl != null)

        val backupDestination = AutoBackupDestination.fromSetting(settings.autoBackupDestination)
        val localDirectory = File(applicationContext.filesDir, BACKUP_DIRECTORY)
        pruneLocalBackups(localDirectory)
        val session = settings.driveBrokerSession
        val directory =
            when (backupDestination) {
                AutoBackupDestination.LOCAL -> localDirectory
                AutoBackupDestination.GOOGLE_DRIVE -> File(applicationContext.cacheDir, BACKUP_DIRECTORY)
            }
        val destination =
            if (backupDestination == AutoBackupDestination.GOOGLE_DRIVE) {
                directory
                    .listFiles { file -> file.isFile && file.extension == "zip" }
                    .orEmpty()
                    .maxByOrNull(File::lastModified)
                    ?: File(directory, "${defaultBackupFilename(BACKUP_FILENAME_PREFIX)}.zip")
            } else {
                File(directory, "${defaultBackupFilename(BACKUP_FILENAME_PREFIX)}.zip")
            }
        var driveClient: GoogleDriveBackupClient? = null
        return try {
            if (backupDestination == AutoBackupDestination.GOOGLE_DRIVE) {
                check(session.isNotBlank()) { "Google Drive account is not connected" }
                // WorkManager stops ordinary workers after ten minutes, which can strand a large resumable upload.
                // Android 12+ can refuse foreground promotion for a background periodic worker; keep uploading
                // under the normal time limit instead of retrying forever under the same restriction.
                try {
                    setForegroundAsync(createForegroundInfo()).await()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Logger.w("AutomaticBackup", "Could not promote Drive backup to a foreground service", error)
                }
                val client = GoogleDriveBackupClient(checkNotNull(brokerUrl))
                driveClient = client
                try {
                    client.retryPendingCleanup(session)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (reauthorization: DriveReauthorizationRequiredException) {
                    throw reauthorization
                } catch (error: Exception) {
                    scheduleCleanupRetry()
                    Logger.w("AutomaticBackup", "Could not retry Drive cleanup before backup", error)
                }
            }
            check(directory.isDirectory || directory.mkdirs()) { "Could not create automatic backup directory" }
            if (backupDestination == AutoBackupDestination.GOOGLE_DRIVE) clearStagedArchives(directory, destination)
            if (destination.length() == 0L) {
                check(destination.delete() || !destination.exists())
                if (backupDestination == AutoBackupDestination.GOOGLE_DRIVE) clearStagedArchives(directory)
                BackupRestoreManager(applicationContext, GlobalContext.get().get<MusicDatabase>())
                    .backup(destination)
                    .getOrThrow()
            }
            if (AutoBackupDestination.fromSetting(settings.autoBackupDestination) != backupDestination) return Result.retry()
            if (backupDestination == AutoBackupDestination.GOOGLE_DRIVE) {
                try {
                    checkNotNull(driveClient).uploadBackup(
                        session,
                        destination.name,
                        destination.length(),
                        folderName = getString(Res.string.google_drive_backup_folder),
                    ) { SystemFileSystem.source(Path(destination.absolutePath)) }
                } catch (_: DriveCleanupException) {
                    scheduleCleanupRetry()
                }
                destination.delete()
            }
            settings.autoBackupLastSuccessEpochMillis = System.currentTimeMillis()
            runCatching { settings.flush() }
            pruneLocalBackups(localDirectory)
            Result.success()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (reauthorization: DriveReauthorizationRequiredException) {
            DriveAccountConnectionState.requireReauthorization(session)
            Result.retry()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            try {
                driveClient?.close()
            } finally {
                if (backupDestination == AutoBackupDestination.GOOGLE_DRIVE &&
                    AutoBackupDestination.fromSetting(settings.autoBackupDestination) == AutoBackupDestination.LOCAL
                ) {
                    clearStagedArchives(directory)
                }
            }
        }
    }

    private suspend fun cleanupDriveOnly(): Result {
        val settings = Settings.shared
        if (!settings.driveCleanupPending) return Result.success()
        val brokerUrl = BuildConfig.DRIVE_BROKER_URL.takeIf(String::isNotBlank) ?: return Result.success()
        val session = settings.driveBrokerSession.takeIf(String::isNotBlank) ?: return Result.success()
        val driveClient = GoogleDriveBackupClient(brokerUrl)
        return try {
            driveClient.retryPendingCleanup(session)
            Result.success()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (reauthorization: DriveReauthorizationRequiredException) {
            DriveAccountConnectionState.requireReauthorization(session)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            driveClient.close()
        }
    }

    private suspend fun createForegroundInfo(): ForegroundInfo {
        NotificationManagerCompat.from(applicationContext).createNotificationChannel(
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(Res.string.automatic_backup_notification_channel))
                .build(),
        )
        val notification =
            NotificationCompat
                .Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(Res.string.automatic_backup))
                .setContentText(getString(Res.string.automatic_backup_notification))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun pruneLocalBackups(directory: File) {
        runCatching { pruneBackups(directory) }
            .onFailure {
                WorkManager
                    .getInstance(applicationContext)
                    .enqueueUniqueWork(
                        PRUNE_WORK_NAME,
                        ExistingWorkPolicy.KEEP,
                        OneTimeWorkRequestBuilder<AutomaticBackupWorker>()
                            .setInputData(workDataOf(PRUNE_ONLY_KEY to true))
                            .build(),
                    )
            }
    }

    private fun clearStagedArchives(
        directory: File,
        except: File? = null,
    ) {
        directory
            .listFiles { file -> file.isFile }
            .orEmpty()
            .filter { it != except }
            .forEach { file ->
                runCatching { check(file.delete()) { "Could not remove temporary backup archive" } }
                    .onFailure { error -> Logger.w("AutomaticBackup", "Could not remove staged backup archive", error) }
            }
    }

    private fun scheduleCleanupRetry() {
        WorkManager
            .getInstance(applicationContext)
            .enqueueUniqueWork(
                CLEANUP_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<AutomaticBackupWorker>()
                    .setInputData(workDataOf(CLEANUP_ONLY_KEY to true))
                    .build(),
            )
    }

    private fun pruneBackups(directory: File) {
        directory
            .listFiles { file -> file.isFile && (file.extension == "tmp" || file.name.endsWith(".tmp")) }
            ?.forEach { it.delete() }
        directory
            .listFiles { file -> file.isFile && file.extension == "zip" }
            .orEmpty()
            .sortedByDescending(File::lastModified)
            .drop(MAX_RETAINED_BACKUPS)
            .forEach { check(it.delete()) { "Could not remove expired automatic backup" } }
    }

    companion object {
        private val backupMutex = Mutex()
        private const val CHANNEL_ID = "automatic_backup_progress"
        private const val NOTIFICATION_ID = 4201
        private const val BACKUP_DIRECTORY = "automatic-backups"
        private const val BACKUP_FILENAME_PREFIX = "metrolist-backup"
        private const val MAX_RETAINED_BACKUPS = 10
        private const val WORK_NAME = "automatic-backup"
        private const val DESTINATION_CHANGE_WORK_NAME = "automatic-backup-destination-change"
        private const val PRUNE_WORK_NAME = "automatic-backup-prune"
        private const val PRUNE_ONLY_KEY = "pruneOnly"
        private const val CLEANUP_WORK_NAME = "automatic-backup-drive-cleanup"
        private const val CLEANUP_ONLY_KEY = "driveCleanupOnly"

        fun schedule(
            context: Context,
            enabled: Boolean,
            frequency: AutoBackupFrequency,
            destinationChanged: Boolean,
        ) {
            val workManager = WorkManager.getInstance(context)
            if (destinationChanged) {
                // Stop an in-flight Drive upload before applying the new destination.
                workManager.cancelUniqueWork(WORK_NAME)
            }
            if (!enabled) {
                return
            }
            val request =
                PeriodicWorkRequestBuilder<AutomaticBackupWorker>(frequency.intervalMillis, TimeUnit.MILLISECONDS)
                    .build()
            workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
            if (destinationChanged) {
                workManager.enqueueUniqueWork(
                    DESTINATION_CHANGE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<AutomaticBackupWorker>().build(),
                )
            }
        }
    }
}
