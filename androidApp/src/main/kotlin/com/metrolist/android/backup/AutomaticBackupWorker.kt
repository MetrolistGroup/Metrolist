package com.metrolist.android.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.metrolist.android.App
import com.metrolist.android.playback.AudioCacheManager
import com.metrolist.shared.backup.AutoBackupFrequency
import com.metrolist.shared.backup.defaultBackupFilename
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.context.GlobalContext
import timber.log.Timber
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class AutomaticBackupEntry(
    val name: String,
    val lastModified: Long?,
    val file: File? = null,
    val uri: Uri? = null,
)

class AutomaticBackupWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!inputData.getBoolean(PRUNE_ONLY_KEY, false) && !awaitStartup()) return Result.retry()
        return backupMutex.withLock { doWorkLocked() }
    }

    // A scheduled run can start the process; settings and Koin are prepared off the main thread. Crash recovery skips
    // startup, so it never completes, and a failed startup cancels it. Both retry later without holding the mutex.
    private suspend fun awaitStartup(): Boolean {
        val app = applicationContext as App
        if (app.recovery.isRecovering) return false
        return try {
            app.startup.await()
            true
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            false
        }
    }

    private suspend fun doWorkLocked(): Result {
        if (inputData.getBoolean(PRUNE_ONLY_KEY, false)) {
            val targetDirectory = inputData.getString(PRUNE_DIRECTORY_KEY) ?: Settings.shared.autoBackupDirectory
            val devicePrefix = deviceBackupPrefix(Settings.shared)
            activeBackupDirectory = targetDirectory
            var pruneSucceeded = false
            return try {
                val result =
                    runCatching {
                        if (targetDirectory.startsWith("content://")) {
                            pruneSafBackups(applicationContext, targetDirectory.toUri(), devicePrefix)
                        } else {
                            pruneBackups(
                                directory = defaultOrCustomFileDirectory(applicationContext, targetDirectory),
                                devicePrefix = devicePrefix,
                                includeLegacy = targetDirectory.isBlank(),
                            )
                        }
                    }
                pruneSucceeded = result.isSuccess
                result.fold({ Result.success() }, { Result.retry() })
            } finally {
                activeBackupDirectory = null
                if (pruneSucceeded) {
                    drainDeferredGrantReleases(applicationContext, id)
                }
            }
        }
        val settings = Settings.shared
        if (!settings.autoBackupEnabled) return Result.success()

        val customDirectory = settings.autoBackupDirectory
        val devicePrefix = deviceBackupPrefix(settings)
        activeBackupDirectory = customDirectory
        try {
            val filename = "${defaultBackupFilename(devicePrefix)}.zip"
            val manager = BackupRestoreManager(applicationContext, GlobalContext.get().get<MusicDatabase>())

            if (customDirectory.startsWith("content://")) {
                val treeUri = customDirectory.toUri()
                val writeResult = runCatching { writeSafBackup(applicationContext, treeUri, filename, manager) }
                if (writeResult.isFailure) {
                    val error = writeResult.exceptionOrNull()
                    Timber.w(error, "Automatic backup to custom folder failed")
                    return if (error is SecurityException) Result.failure() else Result.retry()
                }
                val pruneResult = runCatching { pruneSafBackups(applicationContext, treeUri, devicePrefix) }
                if (pruneResult.isFailure) {
                    enqueuePruneWork(customDirectory)
                }
            } else {
                val directory = defaultOrCustomFileDirectory(applicationContext, customDirectory)
                val destination = File(directory, filename)
                val backupResult =
                    runCatching {
                        check(directory.isDirectory || directory.mkdirs()) { "Could not create automatic backup directory" }
                        manager.backup(destination).getOrThrow()
                    }
                if (backupResult.isFailure) return Result.retry()
                val pruneResult =
                    runCatching {
                        pruneBackups(
                            directory = directory,
                            devicePrefix = devicePrefix,
                            includeLegacy = customDirectory.isBlank(),
                        )
                    }
                if (pruneResult.isFailure) {
                    enqueuePruneWork(customDirectory)
                }
            }

            settings.autoBackupLastSuccessEpochMillis = System.currentTimeMillis()
            val _ = runCatching { settings.flush() }
            return Result.success()
        } finally {
            activeBackupDirectory = null
            drainDeferredGrantReleases(applicationContext, id)
        }
    }

    private fun enqueuePruneWork(targetDirectory: String) {
        WorkManager
            .getInstance(applicationContext)
            .enqueueUniqueWork(
                pruneWorkName(targetDirectory),
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<AutomaticBackupWorker>()
                    .setInputData(
                        workDataOf(
                            PRUNE_ONLY_KEY to true,
                            PRUNE_DIRECTORY_KEY to targetDirectory,
                        ),
                    ).build(),
            )
    }

    private fun pruneBackups(
        directory: File,
        devicePrefix: String,
        includeLegacy: Boolean,
    ) {
        val staleBeforeMillis = System.currentTimeMillis() - STALE_TEMP_AGE_MILLIS
        directory
            .listFiles { file ->
                isOwnedTempFile(file, devicePrefix, includeLegacy) && file.lastModified() in 1L..staleBeforeMillis
            }?.forEach { it.delete() }
        directory
            .listFiles { file -> isOwnedBackupZip(file, devicePrefix, includeLegacy) }
            .orEmpty()
            .sortedByDescending(File::lastModified)
            .drop(MAX_RETAINED_BACKUPS)
            .forEach { check(it.delete()) { "Could not remove expired automatic backup" } }
    }

    companion object {
        private val backupMutex = Mutex()
        private val deferredGrantReleases = ConcurrentHashMap.newKeySet<String>()

        @Volatile
        private var activeBackupDirectory: String? = null
        private const val BACKUP_DIRECTORY = "automatic-backups"
        private const val BACKUP_FILENAME_PREFIX = "metrolist-backup"
        private const val MAX_RETAINED_BACKUPS = 10
        private const val STALE_TEMP_AGE_MILLIS = 60 * 60 * 1_000L
        private const val WORK_NAME = "automatic-backup"
        private const val PRUNE_WORK_NAME = "automatic-backup-prune"
        private const val PRUNE_ONLY_KEY = "pruneOnly"
        private const val PRUNE_DIRECTORY_KEY = "pruneDirectory"
        private val BACKUP_TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

        fun pruneWorkName(targetDirectory: String): String =
            "$PRUNE_WORK_NAME-${targetDirectory.ifBlank { "default" }.hashCode().toUInt().toString(16)}"

        fun isDirectoryInUse(
            context: Context,
            targetDirectory: String,
            drainingWorkId: UUID? = null,
        ): Boolean {
            if (activeBackupDirectory == targetDirectory) return true
            val workManager = WorkManager.getInstance(context)
            val hasPendingPrune =
                runCatching {
                    workManager
                        .getWorkInfosForUniqueWork(pruneWorkName(targetDirectory))
                        .get()
                        .any { !it.state.isFinished && it.id != drainingWorkId }
                }.getOrDefault(true)
            if (hasPendingPrune) return true
            return runCatching {
                workManager
                    .getWorkInfosForUniqueWork(WORK_NAME)
                    .get()
                    .any { it.state == WorkInfo.State.RUNNING && it.id != drainingWorkId }
            }.getOrDefault(true)
        }

        suspend fun releaseUnusedSafGrant(
            context: Context,
            directory: String,
            database: MusicDatabase,
            drainingWorkId: UUID? = null,
        ) {
            if (!directory.startsWith("content://")) return
            val settings = Settings.shared
            if (settings.autoBackupDirectory == directory || settings.customDownloadPath == directory) {
                deferredGrantReleases.remove(directory)
                return
            }
            if (isDirectoryInUse(context, directory, drainingWorkId) || AudioCacheManager.isCustomTreeInUse(directory)) {
                deferredGrantReleases.add(directory)
                return
            }
            deferredGrantReleases.remove(directory)
            val treeUri = directory.toUri()
            val targetTreeId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            val hasCachedAudioInTree =
                runCatching {
                    database.dao().cachedAudio().first().any { entry ->
                        if (!entry.filePath.startsWith("content://")) return@any false
                        if (entry.filePath == directory || entry.filePath.startsWith("$directory/")) {
                            return@any true
                        }
                        val entryUri = entry.filePath.toUri()
                        entryUri.authority == treeUri.authority &&
                            targetTreeId != null &&
                            runCatching { DocumentsContract.getTreeDocumentId(entryUri) == targetTreeId }.getOrDefault(false)
                    }
                }.getOrDefault(true)
            if (
                !hasCachedAudioInTree &&
                settings.autoBackupDirectory != directory &&
                settings.customDownloadPath != directory &&
                !isDirectoryInUse(context, directory, drainingWorkId) &&
                !AudioCacheManager.isCustomTreeInUse(directory)
            ) {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                val _ = runCatching { context.contentResolver.releasePersistableUriPermission(treeUri, flags) }
            }
        }

        private suspend fun drainDeferredGrantReleases(
            context: Context,
            drainingWorkId: UUID,
        ) {
            if (deferredGrantReleases.isEmpty()) return
            val database = runCatching { GlobalContext.get().get<MusicDatabase>() }.getOrNull() ?: return
            deferredGrantReleases.toList().forEach { dir ->
                releaseUnusedSafGrant(context, dir, database, drainingWorkId)
            }
        }

        fun listBackups(context: Context): List<AutomaticBackupEntry> {
            val customDirectory = Settings.shared.autoBackupDirectory
            if (customDirectory.startsWith("content://")) {
                return listSafBackups(context, customDirectory.toUri())
            }
            return defaultOrCustomFileDirectory(context, customDirectory)
                .listFiles { file -> isOwnedBackupZip(file) }
                .orEmpty()
                .sortedByDescending(File::lastModified)
                .map { file -> AutomaticBackupEntry(name = file.name, lastModified = file.lastModified(), file = file) }
        }

        private fun deviceBackupPrefix(settings: Settings): String = "$BACKUP_FILENAME_PREFIX-${settings.getOrCreateAutoBackupDeviceId()}"

        private fun isOwnedBackupZip(
            file: File,
            prefix: String = BACKUP_FILENAME_PREFIX,
            includeLegacy: Boolean = false,
        ): Boolean =
            file.isFile &&
                file.extension == "zip" &&
                (file.name.startsWith("$prefix-") || (includeLegacy && isLegacyBackupStem(file.name.removeSuffix(".zip"))))

        private fun isOwnedTempFile(
            file: File,
            prefix: String = BACKUP_FILENAME_PREFIX,
            includeLegacy: Boolean = false,
        ): Boolean =
            file.isFile &&
                file.name.endsWith(".tmp") &&
                (
                    file.name.startsWith(".$prefix-") ||
                        (includeLegacy && isLegacyBackupStem(file.name.removePrefix(".").removeSuffix(".zip.tmp")))
                )

        private fun isLegacyBackupStem(stem: String): Boolean {
            if (!stem.startsWith("$BACKUP_FILENAME_PREFIX-")) return false
            val suffix = stem.removePrefix("$BACKUP_FILENAME_PREFIX-")
            return suffix.length == BACKUP_TIMESTAMP_LENGTH &&
                runCatching { LocalDateTime.parse(suffix, BACKUP_TIMESTAMP_FORMATTER) }.isSuccess
        }

        private fun defaultOrCustomFileDirectory(
            context: Context,
            customDirectory: String,
        ): File =
            if (customDirectory.isNotBlank() && !customDirectory.startsWith("content://")) {
                File(customDirectory)
            } else {
                File(context.filesDir, BACKUP_DIRECTORY)
            }

        private suspend fun writeSafBackup(
            context: Context,
            treeUri: Uri,
            filename: String,
            manager: BackupRestoreManager,
        ) {
            val stagingName = ".$filename.tmp"
            val stagingUri = createSafDocument(context, treeUri, "application/octet-stream", stagingName)
            val backupResult = manager.backup(stagingUri)
            if (backupResult.isFailure) {
                val _ = runCatching { DocumentsContract.deleteDocument(context.contentResolver, stagingUri) }
                backupResult.getOrThrow()
            }
            val publishedUri =
                try {
                    DocumentsContract.renameDocument(context.contentResolver, stagingUri, filename)
                } catch (_: UnsupportedOperationException) {
                    null
                }
            if (publishedUri == null) {
                val _ = runCatching { DocumentsContract.deleteDocument(context.contentResolver, stagingUri) }
                val targetUri = createSafDocument(context, treeUri, "application/zip", filename)
                val directResult = manager.backup(targetUri)
                if (directResult.isFailure) {
                    val _ = runCatching { DocumentsContract.deleteDocument(context.contentResolver, targetUri) }
                    directResult.getOrThrow()
                }
            }
        }

        private fun createSafDocument(
            context: Context,
            treeUri: Uri,
            mimeType: String,
            filename: String,
        ): Uri {
            val parentDocUri =
                DocumentsContract.buildDocumentUriUsingTree(
                    treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri),
                )
            return DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                mimeType,
                filename,
            ) ?: error("Could not create automatic backup in selected folder")
        }

        private fun listSafBackups(
            context: Context,
            treeUri: Uri,
            staleTempPrefix: String? = null,
        ): List<AutomaticBackupEntry> {
            val childrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(
                    treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri),
                )
            val projection =
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                )
            val entries = mutableListOf<AutomaticBackupEntry>()
            val cursor =
                checkNotNull(context.contentResolver.query(childrenUri, projection, null, null, null)) {
                    "Could not query automatic backup directory"
                }
            val staleBeforeMillis = System.currentTimeMillis() - STALE_TEMP_AGE_MILLIS
            cursor.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val modifiedIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (idIdx < 0 || nameIdx < 0) return emptyList()
                while (c.moveToNext()) {
                    val docId = c.getString(idIdx) ?: continue
                    val name = c.getString(nameIdx) ?: continue
                    val mimeType = if (mimeIdx >= 0) c.getString(mimeIdx) else null
                    if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val lastModified =
                        if (modifiedIdx >= 0 && !c.isNull(modifiedIdx)) {
                            c.getLong(modifiedIdx).takeIf { it > 0L }
                        } else {
                            null
                        }
                    if (staleTempPrefix != null && name.startsWith(".$staleTempPrefix-") && name.endsWith(".tmp")) {
                        val effectiveTime =
                            lastModified
                                ?: parseBackupTimestampMillis(name.removePrefix(".").removeSuffix(".tmp"))
                        if (effectiveTime != null && effectiveTime <= staleBeforeMillis) {
                            val _ = runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }
                        }
                        continue
                    }
                    if (!name.startsWith("$BACKUP_FILENAME_PREFIX-") || !name.endsWith(".zip", ignoreCase = true)) continue
                    entries += AutomaticBackupEntry(name = name, lastModified = lastModified, uri = docUri)
                }
            }
            return entries.sortedWith(
                compareByDescending<AutomaticBackupEntry> { entry ->
                    entry.lastModified ?: parseBackupTimestampMillis(entry.name) ?: Long.MAX_VALUE
                }.thenByDescending(AutomaticBackupEntry::name),
            )
        }

        private fun parseBackupTimestampMillis(name: String): Long? =
            runCatching {
                val stem = name.removePrefix("$BACKUP_FILENAME_PREFIX-").removeSuffix(".zip")
                val timestampToken = stem.takeLast(BACKUP_TIMESTAMP_LENGTH)
                LocalDateTime
                    .parse(timestampToken, BACKUP_TIMESTAMP_FORMATTER)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()

        private fun pruneSafBackups(
            context: Context,
            treeUri: Uri,
            devicePrefix: String,
        ) {
            listSafBackups(context, treeUri, staleTempPrefix = devicePrefix)
                .filter { it.name.startsWith("$devicePrefix-") }
                .filter { it.lastModified != null || parseBackupTimestampMillis(it.name) != null }
                .drop(MAX_RETAINED_BACKUPS)
                .forEach { entry ->
                    val docUri = entry.uri ?: return@forEach
                    check(DocumentsContract.deleteDocument(context.contentResolver, docUri)) {
                        "Could not remove expired automatic backup"
                    }
                }
        }

        private const val BACKUP_TIMESTAMP_LENGTH = 15

        fun schedule(
            context: Context,
            enabled: Boolean,
            frequency: AutoBackupFrequency,
        ) {
            val workManager = WorkManager.getInstance(context)
            if (!enabled) {
                workManager.cancelUniqueWork(WORK_NAME)
                return
            }
            val request =
                PeriodicWorkRequestBuilder<AutomaticBackupWorker>(frequency.intervalMillis, TimeUnit.MILLISECONDS)
                    .build()
            workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
