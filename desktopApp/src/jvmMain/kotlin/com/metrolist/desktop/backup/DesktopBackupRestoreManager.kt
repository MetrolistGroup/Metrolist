package com.metrolist.desktop.backup

import androidx.room3.Room
import com.metrolist.desktop.history.HistoryRepository
import com.metrolist.desktop.utils.AppLogger
import com.metrolist.desktop.utils.desktopRestartCommand
import com.metrolist.desktop.utils.prepareDesktopRelaunch
import com.metrolist.desktop.utils.windowsDelayedRestartCommand
import com.metrolist.shared.backup.BACKUP_DATABASE_ENTRY
import com.metrolist.shared.backup.BACKUP_MANIFEST_ENTRY
import com.metrolist.shared.backup.BACKUP_SETTINGS_ENTRY
import com.metrolist.shared.backup.BackupArchiveLimits
import com.metrolist.shared.backup.BackupManifest
import com.metrolist.shared.backup.BackupPlatform
import com.metrolist.shared.backup.LEGACY_SETTINGS_ENTRY
import com.metrolist.shared.backup.checkpointBackupDatabase
import com.metrolist.shared.backup.copyLegacyBackupTables
import com.metrolist.shared.backup.copyLimited
import com.metrolist.shared.backup.discard
import com.metrolist.shared.backup.prepareRestoredDatabase
import com.metrolist.shared.backup.readBackupDatabaseInfo
import com.metrolist.shared.backup.readLegacySettings
import com.metrolist.shared.backup.readLimited
import com.metrolist.shared.backup.requireBackupSize
import com.metrolist.shared.backup.requireSupportedBackupDatabaseVersion
import com.metrolist.shared.backup.requireSupportedFormat
import com.metrolist.shared.backup.verifyRestoredDatabaseOpens
import com.metrolist.shared.backup.withLegacyArtistNameAliases
import com.metrolist.shared.db.DATABASE_VERSION
import com.metrolist.shared.db.JdbcSQLiteDriver
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.backup_create_failed
import com.metrolist.shared.generated.resources.restore_credentials_recovering
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.ArtistNameAliases
import com.metrolist.shared.settings.PortableSettings
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.recoverDesktopCredentials
import com.metrolist.shared.settings.refreshRecoveredDesktopCredentials
import com.metrolist.shared.settings.restoreDesktopCredentials
import com.metrolist.shared.settings.withoutDesktopSecrets
import com.metrolist.shared.state.restoreDatabaseLikes
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.utils.PortableMode
import com.metrolist.shared.utils.XdgUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.getString
import org.sqlite.SQLiteConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.concurrent.withLock
import kotlin.system.exitProcess

object DesktopBackupRestoreManager {
    private val json = Json { ignoreUnknownKeys = true }
    internal var databaseFileOverride: File? = null
    internal var restoreDirOverride: File? = null
    internal val backupLock = ReentrantLock()
    private val databaseFile get() = databaseFileOverride ?: File(XdgUtils.getXdgDataHome(), "metrolist/metrolist.db")

    // Both imported settings and the rollback snapshot can contain credentials.
    private val restoreDir get() = restoreDirOverride ?: restoreDirectory(XdgUtils.getSystemXdgStateHome(), PortableMode.id)

    internal fun restoreDirectory(
        systemStateHome: File,
        portableId: String?,
    ): File {
        val state = File(systemStateHome, "metrolist")
        val profile = if (portableId == null) state else File(state, "portable-$portableId")
        return File(profile, "pending-restore")
    }

    private val credentialRollback get() = File(restoreDir, "credential-rollback.json")

    fun backup(destination: File): Result<Unit> =
        backupLock.withLock {
            runCatching {
                val protectedPaths =
                    listOf(
                        databaseFile,
                        File(databaseFile.path + "-wal"),
                        File(databaseFile.path + "-shm"),
                        File(databaseFile.path + "-journal"),
                    ).map { it.canonicalFile }
                check(destination.canonicalFile !in protectedPaths) { runBlocking { getString(Res.string.backup_create_failed) } }
                ensureCurrentDatabaseExists()
                if (databaseFileOverride == null) HistoryRepository.initialize()
                check(
                    destination.absoluteFile.parentFile?.let { it.mkdirs() || it.isDirectory } != false,
                ) { "Could not create backup directory" }
                restoreDir.parentFile.mkdirs()
                val snapshot = File(restoreDir.parentFile, "backup-database.tmp")
                val archive = createPrivateBackupFile(destination.absoluteFile.parentFile.toPath(), ".${destination.name}.").toFile()
                snapshot.delete()
                try {
                    snapshotDatabase(databaseFile, snapshot)
                    ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                        zip.putNextEntry(ZipEntry(BACKUP_MANIFEST_ENTRY))
                        zip.write(
                            json
                                .encodeToString(
                                    BackupManifest.serializer(),
                                    BackupManifest(BackupManifest.CURRENT_FORMAT_VERSION, BackupPlatform.DESKTOP, DATABASE_VERSION),
                                ).toByteArray(),
                        )
                        zip.closeEntry()
                        zip.putNextEntry(ZipEntry(BACKUP_SETTINGS_ENTRY))
                        zip.write(
                            json.encodeToString(PortableSettings.serializer(), Settings.shared.exportBackupSettings()).toByteArray().also {
                                check(
                                    it.size <= BackupArchiveLimits.SETTINGS_BYTES,
                                ) { runBlocking { getString(Res.string.backup_create_failed) } }
                            },
                        )
                        zip.closeEntry()
                        zip.putNextEntry(ZipEntry(BACKUP_DATABASE_ENTRY))
                        snapshot.inputStream().buffered().use { it.copyLimited(zip, BackupArchiveLimits.DATABASE_BYTES) }
                        zip.closeEntry()
                    }
                    atomicMove(archive, destination)
                } finally {
                    snapshot.delete()
                    archive.delete()
                }
            }
        }

    fun stageRestore(source: File): Result<Unit> = stageRestore(source, arm = true)

    private fun stageRestore(
        source: File,
        arm: Boolean,
    ): Result<Unit> =
        runCatching {
            check(Files.notExists(credentialRollback.toPath())) { runBlocking { getString(Res.string.restore_credentials_recovering) } }
            val manifest = preflightManifest(source)
            restoreDir.parentFile?.let { check(it.mkdirs() || it.isDirectory) { "Could not create restore directory" } }
            restoreDir.deleteRecursively()
            check(restoreDir.mkdirs() || restoreDir.isDirectory) { "Could not create restore staging directory" }
            restrictToOwner(restoreDir, directory = true)
            var foundData = false
            var foundLegacySettings = false
            var entryCount = 0
            var extractedBytes = 0L
            ZipInputStream(source.inputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    check(++entryCount <= BackupArchiveLimits.ENTRY_COUNT) { "Backup contains too many entries" }
                    val destination =
                        when (entry.name) {
                            BACKUP_DATABASE_ENTRY, "$BACKUP_DATABASE_ENTRY-wal" -> File(restoreDir, entry.name)
                            BACKUP_SETTINGS_ENTRY -> File(restoreDir, BACKUP_SETTINGS_ENTRY)
                            ArtistNameAliases.BACKUP_FILENAME -> File(restoreDir, ArtistNameAliases.BACKUP_FILENAME)
                            LEGACY_SETTINGS_ENTRY -> File(restoreDir, LEGACY_SETTINGS_ENTRY).also { foundLegacySettings = true }
                            else -> null
                        }
                    if (entry.name == BACKUP_MANIFEST_ENTRY) {
                        extractedBytes += zip.discard(BackupArchiveLimits.MANIFEST_BYTES)
                    } else if (destination != null) {
                        check(!destination.exists()) { "Backup contains duplicate ${entry.name}" }
                        val limit =
                            if (entry.name == BACKUP_DATABASE_ENTRY || entry.name == "$BACKUP_DATABASE_ENTRY-wal") {
                                BackupArchiveLimits.DATABASE_BYTES
                            } else {
                                BackupArchiveLimits.SETTINGS_BYTES
                            }
                        extractedBytes += destination.outputStream().buffered().use { zip.copyLimited(it, limit) }
                        restrictToOwner(destination, directory = false)
                        foundData = true
                    } else if (entry.name == "$BACKUP_DATABASE_ENTRY-shm") {
                        extractedBytes += zip.discard(BackupArchiveLimits.DATABASE_BYTES)
                    } else {
                        extractedBytes += zip.discard(BackupArchiveLimits.UNKNOWN_ENTRY_BYTES)
                    }
                    check(extractedBytes <= BackupArchiveLimits.TOTAL_UNCOMPRESSED_BYTES) { "Backup is too large" }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            check(foundData) { "Backup does not contain Metrolist data" }
            val stagedWal = File(restoreDir, "$BACKUP_DATABASE_ENTRY-wal")
            check(!stagedWal.exists() || File(restoreDir, BACKUP_DATABASE_ENTRY).exists()) { "Backup WAL has no database" }
            val portableSettings = File(restoreDir, BACKUP_SETTINGS_ENTRY).takeIf(File::exists)
            portableSettings?.let {
                json.decodeFromString(PortableSettings.serializer(), it.readText()).also(Settings.shared::validatePortableSettings)
            }
            if (foundLegacySettings && portableSettings == null) {
                val portable = runBlocking { readLegacySettings(File(restoreDir, LEGACY_SETTINGS_ENTRY)) }
                File(restoreDir, BACKUP_SETTINGS_ENTRY).writeText(json.encodeToString(PortableSettings.serializer(), portable))
                restrictToOwner(File(restoreDir, BACKUP_SETTINGS_ENTRY), directory = false)
            }
            File(restoreDir, ArtistNameAliases.BACKUP_FILENAME).takeIf(File::exists)?.let { aliases ->
                val settingsFile = File(restoreDir, BACKUP_SETTINGS_ENTRY)
                val settings =
                    settingsFile.takeIf(File::exists)?.let {
                        json.decodeFromString(PortableSettings.serializer(), it.readText())
                    }
                val portable = settings.withLegacyArtistNameAliases(aliases.readText())
                settingsFile.writeText(json.encodeToString(PortableSettings.serializer(), portable))
                restrictToOwner(settingsFile, directory = false)
                aliases.delete()
            }
            File(restoreDir, LEGACY_SETTINGS_ENTRY).delete()
            File(restoreDir, BACKUP_DATABASE_ENTRY).takeIf(File::exists)?.let { staged ->
                if (stagedWal.exists()) {
                    JdbcSQLiteDriver().open(staged.absolutePath).use(::checkpointBackupDatabase)
                    requireBackupSize(staged.length(), BackupArchiveLimits.DATABASE_BYTES)
                }
                validateDatabase(staged)
                ensureCurrentDatabaseExists()
                prepareStagedDatabase(staged, manifest)
            }
            if (arm) markRestoreReady()
        }.onFailure {
            if (Files.notExists(credentialRollback.toPath())) restoreDir.deleteRecursively()
        }

    fun applyPendingRestore(settings: Settings): Boolean =
        applyPendingRestore(settings, portableRoot = PortableMode.directory) {
            verifyRestoredDatabaseOpens(getDatabaseBuilder(databaseFile))
        }

    private fun legacyPortableRestore(root: File): Path? {
        val legacy = root.toPath().resolve("state/metrolist/pending-restore")
        // Never follow a link or junction from portable media into another directory.
        for (path in listOf(root.toPath(), legacy.parent.parent, legacy.parent, legacy)) {
            if (Files.notExists(path, NOFOLLOW_LINKS)) return null
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            if (!attributes.isDirectory || attributes.isOther) return null
        }
        return legacy
    }

    private fun discardLegacyPortableRestore(
        legacy: Path,
        keepMarkers: Boolean,
    ) {
        val stagedFiles =
            setOf(
                BACKUP_SETTINGS_ENTRY,
                LEGACY_SETTINGS_ENTRY,
                ArtistNameAliases.BACKUP_FILENAME,
                "previous-settings.json",
                "credential-rollback.json",
                MARKER,
                "installation-started",
                "database-preserved",
                BACKUP_DATABASE_ENTRY,
                "$BACKUP_DATABASE_ENTRY-wal",
                "$BACKUP_DATABASE_ENTRY-shm",
                "$BACKUP_DATABASE_ENTRY-journal",
                "converted-$BACKUP_DATABASE_ENTRY",
            )
        // A locked file must not prevent removing the remaining credentials.
        var failed = false
        Files.newDirectoryStream(legacy).use { entries ->
            for (entry in entries) {
                val name = entry.fileName.toString()
                if (keepMarkers && (name == MARKER || name == "database-preserved")) continue
                val temporary = name.startsWith(".previous-settings.") && name.endsWith(".tmp")
                if (name !in stagedFiles && !temporary) continue
                if (!entry.toFile().delete()) failed = true
            }
        }
        check(!failed) { "Could not delete all staged restore files" }
        if (!keepMarkers) legacy.toFile().delete()
    }

    private fun recoverPortableDatabase(
        legacy: Path?,
        portableMarker: File?,
    ) {
        val original = File(databaseFile.path + ".restore-backup")
        val preserved = portableMarker?.takeUnless { Files.notExists(it.toPath(), NOFOLLOW_LINKS) }
        if (preserved == null && Files.notExists(original.toPath(), NOFOLLOW_LINKS)) return
        val legacyPreserved =
            legacy != null &&
                listOf(MARKER, "database-preserved").all { name ->
                    val marker = legacy.resolve(name)
                    !Files.notExists(marker, NOFOLLOW_LINKS) &&
                        Files.readAttributes(marker, BasicFileAttributes::class.java, NOFOLLOW_LINKS).isRegularFile
                }
        val promoted = preserved != null || legacyPreserved
        // Without a preservation marker, only recover a database missing after a drive move.
        if (!promoted && !Files.notExists(databaseFile.toPath())) return
        check(Files.isRegularFile(original.toPath(), NOFOLLOW_LINKS)) { "Missing original database for interrupted restore" }
        for (suffix in listOf("-wal", "-shm")) {
            val current = File(databaseFile.path + suffix)
            val backup = File(original.path + suffix)
            if (Files.notExists(backup.toPath(), NOFOLLOW_LINKS)) {
                if (promoted) Files.deleteIfExists(current.toPath())
            } else {
                check(Files.isRegularFile(backup.toPath(), NOFOLLOW_LINKS)) { "Invalid database sidecar for interrupted restore" }
                Files.copy(backup.toPath(), current.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        if (preserved != null) {
            // A second profile can finish rollback. Keep the original until the shared marker is retired.
            val staged = File(databaseFile.path + ".restore-staged")
            Files.copy(original.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
            atomicMove(staged, databaseFile)
            Files.delete(preserved.toPath())
        } else {
            atomicMove(original, databaseFile)
        }
    }

    private fun credentialsReadyForRestore(settings: Settings): Boolean {
        if (!OsUtil.isWindows || !settings.credentialsPending) return true
        if (recoverDesktopCredentials() == true) refreshRecoveredDesktopCredentials()
        return !settings.credentialsPending
    }

    internal fun applyPendingRestore(
        settings: Settings,
        credentialsReady: (Settings) -> Boolean = ::credentialsReadyForRestore,
        portableRoot: File? = null,
        verifyRestored: () -> List<SongItem>,
    ): Boolean {
        val rollbackPending = !Files.notExists(credentialRollback.toPath())
        val readyMarker = File(restoreDir, MARKER)
        val restorePending = readyMarker.exists()
        val legacy = portableRoot?.let(::legacyPortableRestore)
        // Only the database recovery marker follows a portable drive. Settings stay in the initiating profile.
        val portableMarker = portableRoot?.let { File(databaseFile.path + ".restore-preserved") }
        val preservedMarker = portableMarker ?: File(restoreDir, "database-preserved")
        val installationMarker = File(restoreDir, "installation-started")
        var recoveryPending = !restorePending || (portableMarker != null && (rollbackPending || !installationMarker.exists()))
        try {
            if (recoveryPending) {
                recoverPortableDatabase(legacy, portableMarker)
                if (databaseFile.exists()) cleanupDatabaseRecoveryFiles()
            }
            recoveryPending = false
        } finally {
            // Database recovery needs the markers, never the old profile's credentials.
            if (legacy != null) {
                runCatching { discardLegacyPortableRestore(legacy, keepMarkers = recoveryPending) }
                    .onFailure { AppLogger.warning("Backup", "Could not clear the old portable restore. Will retry at next startup.", it) }
            }
        }
        if (rollbackPending) {
            val snapshot = json.decodeFromString(PortableSettings.serializer(), credentialRollback.readText())
            finishRollback(settings, snapshot)
            return false
        }
        if (!restorePending) return false
        val restoredSettings =
            File(restoreDir, BACKUP_SETTINGS_ENTRY).takeIf(File::exists)?.let {
                json.decodeFromString(PortableSettings.serializer(), it.readText())
            }
        val settingsSnapshot = File(restoreDir, "previous-settings.json")
        val previousDatabase = File(databaseFile.path + ".restore-backup")
        val previousWal = File(databaseFile.path + ".restore-backup-wal")
        val previousShm = File(databaseFile.path + ".restore-backup-shm")
        val installationStarted =
            installationMarker.exists() || preservedMarker.exists() ||
                listOf(previousDatabase, previousWal, previousShm, File(databaseFile.path + ".restore-staged")).any(File::exists)
        val ready = credentialsReady(settings)
        if (!ready && !installationStarted) return false
        val savedSettings =
            try {
                settingsSnapshot.takeIf(File::exists)?.let { json.decodeFromString(PortableSettings.serializer(), it.readText()) }
            } catch (error: SerializationException) {
                if (installationStarted) throw error
                null
            }
        val previousSettings =
            savedSettings ?: run {
                check(!installationStarted) { "Cannot recreate rollback settings after installation began" }
                settings.exportBackupSettings().also { snapshot ->
                    val temporary = createPrivateBackupFile(restoreDir.toPath(), ".previous-settings.").toFile()
                    try {
                        FileOutputStream(temporary).use { output ->
                            output.bufferedWriter().use { writer ->
                                writer.write(json.encodeToString(PortableSettings.serializer(), snapshot))
                                writer.flush()
                                output.fd.sync()
                            }
                        }
                        // Windows atomic moves cannot replace the incomplete pre-install snapshot.
                        Files.deleteIfExists(settingsSnapshot.toPath())
                        Files.move(
                            temporary.toPath(),
                            settingsSnapshot.toPath(),
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    } finally {
                        temporary.delete()
                    }
                }
            }
        val interrupted = previousDatabase.exists()
        val hadDatabase = interrupted || databaseFile.exists()
        val hadWal = previousWal.exists() || (!preservedMarker.exists() && File(databaseFile.path + "-wal").exists())
        val hadShm = previousShm.exists() || (!preservedMarker.exists() && File(databaseFile.path + "-shm").exists())
        // Another profile may already have rolled back and updated the live library.
        val recoveredElsewhere =
            portableMarker != null && installationMarker.exists() && File(restoreDir, BACKUP_DATABASE_ENTRY).exists() &&
                !preservedMarker.exists() && !interrupted && databaseFile.exists()
        if (recoveredElsewhere && ready) {
            settings.restoreBackupSettingsSnapshot(previousSettings)
            Files.deleteIfExists(readyMarker.toPath())
            restoreDir.deleteRecursively()
            return false
        }
        if (!ready) {
            // Never open a promoted database with the original account or leave the app in a startup loop.
            if (preservedMarker.exists()) check(interrupted) { "Missing original database for interrupted restore" }
            if (interrupted || previousWal.exists() || previousShm.exists()) {
                restoreDatabaseFiles(previousDatabase, previousWal, previousShm, hadDatabase, hadWal, hadShm, preservedMarker.exists())
            }
            portableMarker?.let { Files.deleteIfExists(it.toPath()) }
            settings.restoreBackupSettingsSnapshot(previousSettings.withoutDesktopSecrets())
            atomicMove(settingsSnapshot, credentialRollback)
            finishRollback(settings, previousSettings)
            return false
        }
        installationMarker.writeText("1")
        var databasePreserved = interrupted
        var databasePromoted = false
        var databaseLikedSongs = emptyList<SongItem>()
        try {
            File(restoreDir, BACKUP_DATABASE_ENTRY).takeIf(File::exists)?.let { staged ->
                databaseFile.parentFile.mkdirs()
                if (hadDatabase && !databasePreserved) {
                    Files.move(databaseFile.toPath(), previousDatabase.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    databasePreserved = true
                }
                if (!preservedMarker.exists()) {
                    if (!previousWal.exists()) moveIfExists(File(databaseFile.path + "-wal"), previousWal)
                    if (!previousShm.exists()) moveIfExists(File(databaseFile.path + "-shm"), previousShm)
                    Files.createFile(preservedMarker.toPath())
                }
                Files.deleteIfExists(File(databaseFile.path + "-wal").toPath())
                Files.deleteIfExists(File(databaseFile.path + "-shm").toPath())
                val stagedLiveDatabase = File(databaseFile.path + ".restore-staged")
                Files.deleteIfExists(stagedLiveDatabase.toPath())
                Files.copy(staged.toPath(), stagedLiveDatabase.toPath(), StandardCopyOption.REPLACE_EXISTING)
                atomicMove(stagedLiveDatabase, databaseFile)
                databasePromoted = true
                databaseLikedSongs = verifyRestored()
            }
            if (restoredSettings == null) settings.artistNameAliasesJson = "{}"
            restoredSettings?.let(settings::importBackupSettings)
            if (databasePromoted) {
                settings.restoreDatabaseLikes(databaseLikedSongs, restoredSettings?.entries?.mapTo(mutableSetOf()) { it.key })
            }
            portableMarker?.let { Files.deleteIfExists(it.toPath()) }
            Files.deleteIfExists(readyMarker.toPath())
            val _ =
                runCatching {
                    restoreDir.deleteRecursively()
                    cleanupDatabaseRecoveryFiles()
                }
            return true
        } catch (error: Throwable) {
            val rollback =
                runCatching {
                    if (databasePromoted || databasePreserved) {
                        restoreDatabaseFiles(previousDatabase, previousWal, previousShm, hadDatabase, hadWal, hadShm, databasePromoted)
                    }
                    settings.restoreBackupSettingsSnapshot(previousSettings)
                }
            rollback.onFailure(error::addSuppressed)
            if (rollback.isSuccess) {
                portableMarker?.let { Files.deleteIfExists(it.toPath()) }
                Files.deleteIfExists(readyMarker.toPath())
                val _ =
                    runCatching {
                        restoreDir.deleteRecursively()
                        cleanupDatabaseRecoveryFiles()
                    }
            }
            throw error
        }
    }

    private fun finishRollback(
        settings: Settings,
        previousSettings: PortableSettings,
    ) {
        Files.deleteIfExists(File(restoreDir, MARKER).toPath())
        cleanupDatabaseRecoveryFiles()
        restoreDir.listFiles()?.filterNot { it == credentialRollback }?.forEach { it.deleteRecursively() }
        settings.restoreDesktopCredentials(previousSettings, credentialRollback)
    }

    private fun cleanupDatabaseRecoveryFiles() {
        File(databaseFile.path + ".restore-staged").delete()
        for (suffix in listOf("", "-wal", "-shm")) File(databaseFile.path + ".restore-backup" + suffix).delete()
    }

    private fun markRestoreReady() {
        File(restoreDir, MARKER).writeText("1")
        restrictToOwner(File(restoreDir, MARKER), directory = false)
    }

    fun stageRestoreAndRestart(
        source: File,
        beforeRestart: () -> Unit = {},
    ): Result<Unit> = stageRestoreAndRestart(source, beforeRestart, ::restart)

    internal fun stageRestoreAndRestart(
        source: File,
        beforeRestart: () -> Unit,
        restartApp: (() -> Unit) -> Result<Unit>,
    ): Result<Unit> =
        stageRestore(source, arm = false).mapCatching {
            try {
                restartApp {
                    beforeRestart()
                    markRestoreReady()
                }.getOrThrow()
            } catch (error: Exception) {
                try {
                    Files.deleteIfExists(File(restoreDir, MARKER).toPath())
                    restoreDir.deleteRecursively()
                } catch (cleanupError: Exception) {
                    error.addSuppressed(cleanupError)
                }
                throw error
            }
        }

    fun restart(beforeExit: () -> Unit = {}): Result<Unit> =
        runCatching {
            val appCommand = desktopRestartCommand()
            val process =
                if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                    ProcessBuilder(windowsDelayedRestartCommand(appCommand))
                } else {
                    ProcessBuilder(
                        listOf(
                            "sh",
                            "-c",
                            $$"while kill -0 \"$1\" 2>/dev/null; do sleep 0.1; done; shift; exec \"$@\"",
                            "metrolist-restart",
                            ProcessHandle.current().pid().toString(),
                        ) +
                            appCommand,
                    )
                }
            val helper = process.prepareDesktopRelaunch().inheritIO().start()
            try {
                beforeExit()
                exitProcess(0)
            } catch (error: Throwable) {
                helper.destroyForcibly()
                throw error
            }
        }

    private fun preflightManifest(source: File): BackupManifest? =
        ZipFile(source).use { zip ->
            val entries = zip.entries().asSequence().toList()
            check(entries.size <= BackupArchiveLimits.ENTRY_COUNT) { "Backup contains too many entries" }
            val manifests = entries.filter { it.name == BACKUP_MANIFEST_ENTRY }
            check(manifests.size <= 1) { "Backup contains duplicate manifests" }
            manifests.singleOrNull()?.let { entry ->
                json
                    .decodeFromString(
                        BackupManifest.serializer(),
                        zip.getInputStream(entry).readLimited(BackupArchiveLimits.MANIFEST_BYTES).decodeToString(),
                    ).also { manifest ->
                        manifest.requireSupportedFormat()
                        manifest.databaseVersion?.let { version ->
                            requireSupportedBackupDatabaseVersion(version, DATABASE_VERSION)
                        }
                    }
            }
        }

    private fun snapshotDatabase(
        source: File,
        destination: File,
    ) {
        check(source.isFile) { "Database file does not exist" }
        check(destination.parentFile?.let { it.mkdirs() || it.isDirectory } != false) { "Could not create database snapshot directory" }
        Files.deleteIfExists(destination.toPath())
        val sourcePath = source.canonicalFile
        val destinationPath = destination.canonicalFile
        DriverManager.getConnection("jdbc:sqlite:${sourcePath.path}").use { connection ->
            connection.createStatement().use { it.execute("VACUUM main INTO '${destinationPath.path.sqliteLiteral()}'") }
        }
        validateDatabase(destinationPath)
    }

    private fun prepareStagedDatabase(
        file: File,
        manifest: BackupManifest?,
    ) {
        val reference = File.createTempFile("restore-schema-", ".db", restoreDir)
        try {
            runBlocking {
                val driver = JdbcSQLiteDriver()
                prepareRestoredDatabase(
                    path = file.absolutePath,
                    referencePath = reference.absolutePath,
                    driver = driver,
                    backup = driver.open(file.absolutePath).use(::readBackupDatabaseInfo),
                    manifest = manifest,
                    currentIdentityHash = databaseIdentityHash(databaseFile),
                    convertLegacy = { version -> convertLegacyDatabase(file, version) },
                ) { Room.databaseBuilder<MusicDatabase>(name = it) }
            }
        } finally {
            reference.delete()
            File("${reference.path}-wal").delete()
            File("${reference.path}-shm").delete()
        }
    }

    private fun validateDatabase(file: File): Int {
        readOnlyConnection(file).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("PRAGMA integrity_check").use { result ->
                    check(result.next() && result.getString(1) == "ok") { "Backup database failed integrity check" }
                }
                val songColumns =
                    statement.executeQuery("PRAGMA main.table_info('song')").use { result ->
                        buildSet { while (result.next()) add(result.getString("name")) }
                    }
                check(songColumns.containsAll(setOf("id", "title"))) {
                    "Backup database schema is not supported"
                }
                statement.executeQuery("PRAGMA user_version").use { result ->
                    check(result.next()) { "Backup database version is unavailable" }
                    val version = result.getInt(1)
                    requireSupportedBackupDatabaseVersion(version, DATABASE_VERSION)
                    return version
                }
            }
        }
    }

    private fun databaseIdentityHash(file: File): String? =
        readOnlyConnection(file).use { connection ->
            runCatching {
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT identity_hash FROM room_master_table WHERE id = 42").use { result ->
                        if (result.next()) result.getString(1) else null
                    }
                }
            }.getOrNull()
        }

    private fun readOnlyConnection(file: File): Connection {
        check(file.isFile) { "Database file does not exist" }
        val uri = file.canonicalFile.toURI().toASCIIString()
        return SQLiteConfig().apply { setReadOnly(true) }.createConnection("jdbc:sqlite:$uri?mode=ro&immutable=1")
    }

    private fun ensureCurrentDatabaseExists() {
        databaseFile.parentFile?.let { check(it.mkdirs() || it.isDirectory) { "Could not create database directory" } }
        if (!databaseFile.exists()) {
            val database = getDatabaseBuilder(databaseFile).build()
            try {
                runBlocking { database.dao().allSongs().first() }
            } finally {
                database.close()
            }
        }
    }

    private fun convertLegacyDatabase(
        legacy: File,
        legacyVersion: Int,
    ) {
        ensureCurrentDatabaseExists()
        val converted = File(restoreDir, "converted-$BACKUP_DATABASE_ENTRY")
        snapshotDatabase(databaseFile, converted)
        JdbcSQLiteDriver().open(converted.absolutePath).use { copyLegacyBackupTables(it, legacy.absolutePath, legacyVersion) }
        check(validateDatabase(converted) == DATABASE_VERSION) { "Legacy database conversion failed" }
        Files.move(converted.toPath(), legacy.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun restoreDatabaseFiles(
        database: File,
        wal: File,
        shm: File,
        hadDatabase: Boolean,
        hadWal: Boolean,
        hadShm: Boolean,
        promoted: Boolean,
    ) {
        if (promoted || !hadDatabase) Files.deleteIfExists(databaseFile.toPath())
        if (hadDatabase && database.exists()) {
            Files.copy(database.toPath(), databaseFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        restoreSidecar(File(databaseFile.path + "-wal"), wal, hadWal, promoted)
        restoreSidecar(File(databaseFile.path + "-shm"), shm, hadShm, promoted)
    }

    private fun restoreSidecar(
        current: File,
        backup: File,
        existed: Boolean,
        promoted: Boolean,
    ) {
        if (backup.exists()) {
            Files.deleteIfExists(current.toPath())
            Files.copy(backup.toPath(), current.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } else if (!existed || promoted) {
            Files.deleteIfExists(current.toPath())
        }
    }

    private fun moveIfExists(
        source: File,
        destination: File,
    ) {
        if (source.exists()) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun atomicMove(
        source: File,
        destination: File,
    ) {
        try {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: FileAlreadyExistsException) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun restrictToOwner(
        file: File,
        directory: Boolean,
    ) {
        val _ =
            runCatching {
                Files.setPosixFilePermissions(
                    file.toPath(),
                    if (directory) {
                        setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
                    } else {
                        setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
                    },
                )
            }
    }

    private fun String.sqliteLiteral(): String = replace("'", "''")

    private const val MARKER = "ready"
}
