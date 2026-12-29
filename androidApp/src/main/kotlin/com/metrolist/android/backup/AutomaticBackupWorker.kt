package com.metrolist.android.backup

import android.content.Context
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
import com.metrolist.shared.backup.AutoBackupFrequency
import com.metrolist.shared.backup.defaultBackupFilename
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.context.GlobalContext
import timber.log.Timber
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
            activeBackupDirectory = targetDirectory
            return try {
                runCatching {
                    if (targetDirectory.startsWith("content://")) {
                        pruneSafBackups(applicationContext, targetDirectory.toUri())
                    } else {
                        pruneBackups(defaultOrCustomFileDirectory(applicationContext, targetDirectory))
                    }
                }.fold({ Result.success() }, { Result.retry() })
            } finally {
                activeBackupDirectory = null
            }
        }
        val settings = Settings.shared
        if (!settings.autoBackupEnabled) return Result.success()

        val customDirectory = settings.autoBackupDirectory
        activeBackupDirectory = customDirectory
        try {
            val filename = "${defaultBackupFilename(BACKUP_FILENAME_PREFIX)}.zip"
            val manager = BackupRestoreManager(applicationContext, GlobalContext.get().get<MusicDatabase>())

            if (customDirectory.startsWith("content://")) {
                val treeUri = customDirectory.toUri()
                val writeResult = runCatching { writeSafBackup(applicationContext, treeUri, filename, manager) }
                if (writeResult.isFailure) {
                    val error = writeResult.exceptionOrNull()
                    Timber.w(error, "Automatic backup to custom folder failed")
                    return if (error is SecurityException) Result.failure() else Result.retry()
                }
                val pruneResult = runCatching { pruneSafBackups(applicationContext, treeUri) }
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
                val pruneResult = runCatching { pruneBackups(directory) }
                if (pruneResult.isFailure) {
                    enqueuePruneWork(customDirectory)
                }
            }

            settings.autoBackupLastSuccessEpochMillis = System.currentTimeMillis()
            val _ = runCatching { settings.flush() }
            return Result.success()
        } finally {
            activeBackupDirectory = null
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

    private fun pruneBackups(directory: File) {
        directory
            .listFiles { file -> isOwnedTempFile(file) }
            ?.forEach { it.delete() }
        directory
            .listFiles { file -> isOwnedBackupZip(file) }
            .orEmpty()
            .sortedByDescending(File::lastModified)
            .drop(MAX_RETAINED_BACKUPS)
            .forEach { check(it.delete()) { "Could not remove expired automatic backup" } }
    }

    companion object {
        private val backupMutex = Mutex()

        @Volatile
        private var activeBackupDirectory: String? = null
        private const val BACKUP_DIRECTORY = "automatic-backups"
        private const val BACKUP_FILENAME_PREFIX = "metrolist-backup"
        private const val MAX_RETAINED_BACKUPS = 10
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
        ): Boolean {
            if (activeBackupDirectory == targetDirectory) return true
            val workManager = WorkManager.getInstance(context)
            val hasPendingPrune =
                runCatching {
                    workManager
                        .getWorkInfosForUniqueWork(pruneWorkName(targetDirectory))
                        .get()
                        .any { !it.state.isFinished }
                }.getOrDefault(true)
            if (hasPendingPrune) return true
            return runCatching {
                workManager
                    .getWorkInfosForUniqueWork(WORK_NAME)
                    .get()
                    .any { it.state == WorkInfo.State.RUNNING }
            }.getOrDefault(true)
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

        private fun isOwnedBackupZip(file: File): Boolean =
            file.isFile && file.name.startsWith("$BACKUP_FILENAME_PREFIX-") && file.extension == "zip"

        private fun isOwnedTempFile(file: File): Boolean =
            file.isFile && file.name.startsWith(".$BACKUP_FILENAME_PREFIX-") && file.name.endsWith(".tmp")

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
            deleteStaleTempFiles: Boolean = false,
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
                    if (deleteStaleTempFiles && name.startsWith(".$BACKUP_FILENAME_PREFIX-") && name.endsWith(".tmp")) {
                        val _ = runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }
                        continue
                    }
                    if (!name.startsWith("$BACKUP_FILENAME_PREFIX-") || !name.endsWith(".zip", ignoreCase = true)) continue
                    val lastModified =
                        if (modifiedIdx >= 0 && !c.isNull(modifiedIdx)) {
                            c.getLong(modifiedIdx).takeIf { it > 0L }
                        } else {
                            null
                        }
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
                LocalDateTime
                    .parse(stem, BACKUP_TIMESTAMP_FORMATTER)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()

        private fun pruneSafBackups(
            context: Context,
            treeUri: Uri,
        ) {
            listSafBackups(context, treeUri, deleteStaleTempFiles = true)
                .filter { it.lastModified != null || parseBackupTimestampMillis(it.name) != null }
                .drop(MAX_RETAINED_BACKUPS)
                .forEach { entry ->
                    val docUri = entry.uri ?: return@forEach
                    check(DocumentsContract.deleteDocument(context.contentResolver, docUri)) {
                        "Could not remove expired automatic backup"
                    }
                }
        }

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
