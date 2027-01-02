package com.metrolist.shared.backup

import okio.FileSystem
import okio.Path
import kotlin.uuid.Uuid

const val MAX_RETAINED_AUTOMATIC_BACKUPS = 10

class AutomaticBackupRetention(
    private val fileSystem: FileSystem,
    private val record: Path,
) {
    fun prepareBackup(directory: Path): String {
        val state = readRecord()
        val previous = state.names.firstOrNull { fileSystem.metadataOrNull(directory / it)?.isRegularFile == true }
        val filename = "${defaultBackupFilename("metrolist-backup")}-${Uuid.random()}.zip"
        check(!fileSystem.exists(directory / filename)) { "Automatic backup destination already exists" }
        val parent = checkNotNull(record.parent)
        fileSystem.createDirectories(parent)
        val temporary = parent / "${record.name}.tmp"
        // Record the destination before export. It becomes eligible for protection only after the writer publishes the final file.
        fileSystem.write(temporary) {
            writeUtf8(filename)
            writeByte('\n'.code)
            writeUtf8(previous ?: if (state.uncertain) UNKNOWN_PREVIOUS else "")
            writeByte('\n'.code)
        }
        fileSystem.atomicMove(temporary, record)
        return filename
    }

    fun <T> expiredBackups(
        newestFirst: List<T>,
        filename: (T) -> String,
    ): List<T> {
        if (newestFirst.size <= MAX_RETAINED_AUTOMATIC_BACKUPS) return emptyList()
        val state = readRecord()
        val protected = state.names.firstNotNullOfOrNull { name -> newestFirst.firstOrNull { filename(it) == name } }
        if (protected == null) {
            check(!state.uncertain) { "Automatic backup retention requires a completed export" }
            return newestFirst.drop(MAX_RETAINED_AUTOMATIC_BACKUPS)
        }
        return newestFirst.filterNot { it == protected }.drop(MAX_RETAINED_AUTOMATIC_BACKUPS - 1)
    }

    private data class Record(
        val names: List<String> = emptyList(),
        val uncertain: Boolean = false,
    )

    private fun readRecord(): Record {
        if (!fileSystem.exists(record)) return Record()
        return fileSystem.read(record) {
            if (request(512)) return@read Record(uncertain = true)
            val pending = readUtf8Line()
            val previous = readUtf8Line()
            if (!exhausted() || pending == null || !archiveName.matches(pending) || previous == null) {
                return@read Record(uncertain = true)
            }
            when {
                previous == UNKNOWN_PREVIOUS -> Record(listOf(pending), uncertain = true)
                previous.isEmpty() -> Record(listOf(pending))
                archiveName.matches(previous) -> Record(listOf(pending, previous))
                else -> Record(uncertain = true)
            }
        }
    }

    private companion object {
        // If recovery is interrupted, keep all archives until a new one is published.
        const val UNKNOWN_PREVIOUS = "?"
        val archiveName = Regex("""metrolist-backup-[+-]?[0-9]{8,}-[0-9]{6}-[0-9a-f-]{36}[.]zip""")
    }
}
