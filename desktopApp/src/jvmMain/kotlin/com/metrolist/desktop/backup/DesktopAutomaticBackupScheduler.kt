package com.metrolist.desktop.backup

import androidx.compose.runtime.snapshotFlow
import com.metrolist.desktop.utils.AppLogger
import com.metrolist.shared.backup.AutoBackupFrequency
import com.metrolist.shared.backup.defaultBackupFilename
import com.metrolist.shared.backup.isAutoBackupDue
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.XdgUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.withLock

object DesktopAutomaticBackupScheduler {
    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private var pruningPending = false

    fun start(applicationScope: CoroutineScope) {
        pruningPending = true
        scope = applicationScope
        schedule()
    }

    fun schedule() {
        val activeScope = scope ?: return
        val previousJob = job
        previousJob?.cancel()
        val settings = Settings.shared
        if (!settings.autoBackupEnabled) return

        val frequency = AutoBackupFrequency.fromSetting(settings.autoBackupFrequency)
        job =
            activeScope.launch {
                previousJob?.join()
                while (true) {
                    snapshotFlow { settings.credentialsPending }.first { !it }
                    val directory = backupDirectory()
                    val devicePrefix = deviceBackupPrefix(settings)
                    val isDefaultDirectory = settings.autoBackupDirectory.isBlank()
                    if (pruningPending) {
                        val pruneResult =
                            withContext(Dispatchers.IO) {
                                runCatching { pruneBackups(directory, devicePrefix, includeLegacy = isDefaultDirectory) }
                            }
                        pruningPending = pruneResult.isFailure
                        if (pruneResult.isFailure) {
                            AppLogger.warning(
                                "AutomaticBackup",
                                "Could not prune automatic backups: ${pruneResult.exceptionOrNull()?.message ?: "Unknown error"}",
                            )
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (isAutoBackupDue(settings.autoBackupLastSuccessEpochMillis, now, frequency)) {
                        val destination = File(directory, "${defaultBackupFilename(devicePrefix)}.zip")
                        val result =
                            withContext(Dispatchers.IO + NonCancellable) {
                                DesktopBackupRestoreManager.backup(destination).onSuccess {
                                    settings.autoBackupLastSuccessEpochMillis = System.currentTimeMillis()
                                    pruningPending = true
                                    runCatching { settings.flush() }
                                        .onFailure { error ->
                                            AppLogger.warning("AutomaticBackup", "Could not persist automatic backup time", error)
                                        }
                                }
                            }
                        if (result.isSuccess) {
                            val pruneResult =
                                withContext(Dispatchers.IO) {
                                    runCatching { pruneBackups(directory, devicePrefix, includeLegacy = isDefaultDirectory) }
                                }
                            pruningPending = pruneResult.isFailure
                            if (pruningPending) {
                                AppLogger.warning(
                                    "AutomaticBackup",
                                    "Could not prune automatic backups: ${pruneResult.exceptionOrNull()?.message ?: "Unknown error"}",
                                )
                            }
                        } else {
                            AppLogger.warning(
                                "AutomaticBackup",
                                "Automatic backup failed: ${result.exceptionOrNull()?.message ?: "Unknown error"}",
                            )
                        }
                        delay(FAILURE_RETRY_MILLIS)
                    } else {
                        val nextDue = settings.autoBackupLastSuccessEpochMillis + frequency.intervalMillis
                        val untilNextBackup = (nextDue - now).coerceAtLeast(1L)
                        delay(minOf(untilNextBackup, FAILURE_RETRY_MILLIS))
                    }
                }
            }
    }

    fun listBackups(): List<File> {
        val customDirectory = Settings.shared.autoBackupDirectory
        val directory = backupDirectory()
        if (customDirectory.isBlank() && !directory.exists()) return emptyList()
        check(directory.isDirectory) { "Automatic backup directory is unavailable" }
        val files =
            checkNotNull(directory.listFiles { file -> isOwnedBackupZip(file) }) {
                "Could not list automatic backup directory"
            }
        return files.sortedByDescending(File::lastModified)
    }

    private fun backupDirectory(): File {
        val settings = Settings.shared
        return if (settings.autoBackupDirectory.isNotBlank()) {
            File(settings.autoBackupDirectory)
        } else {
            File(XdgUtils.getXdgDataHome(), "metrolist/automatic-backups")
        }
    }

    private fun deviceBackupPrefix(settings: Settings): String = "$BACKUP_FILENAME_PREFIX-${settings.getOrCreateAutoBackupDeviceId()}"

    private fun pruneBackups(
        directory: File,
        devicePrefix: String,
        includeLegacy: Boolean,
    ) = DesktopBackupRestoreManager.backupLock.withLock {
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
    ): Boolean {
        if (!file.isFile || !file.name.endsWith(".tmp")) return false
        if (file.name.startsWith(".$prefix-")) return true
        if (!includeLegacy) return false
        val candidate = file.name.removePrefix(".")
        return candidate.contains(".zip") && isLegacyBackupStem(candidate.substringBefore(".zip"))
    }

    private fun isLegacyBackupStem(stem: String): Boolean {
        if (!stem.startsWith("$BACKUP_FILENAME_PREFIX-")) return false
        val suffix = stem.removePrefix("$BACKUP_FILENAME_PREFIX-")
        return suffix.length == BACKUP_TIMESTAMP_LENGTH &&
            runCatching { LocalDateTime.parse(suffix, BACKUP_TIMESTAMP_FORMATTER) }.isSuccess
    }

    private const val BACKUP_FILENAME_PREFIX = "metrolist-backup"
    private const val BACKUP_TIMESTAMP_LENGTH = 15
    private val BACKUP_TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    private const val FAILURE_RETRY_MILLIS = 5 * 60 * 1_000L
    private const val MAX_RETAINED_BACKUPS = 10
    private const val STALE_TEMP_AGE_MILLIS = 60 * 60 * 1_000L
}
