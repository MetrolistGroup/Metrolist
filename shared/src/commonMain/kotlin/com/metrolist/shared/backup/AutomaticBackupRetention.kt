package com.metrolist.shared.backup

const val MAX_RETAINED_AUTOMATIC_BACKUPS = 10

private const val AUTOMATIC_BACKUP_PREFIX = "metrolist-backup"
private val sequencedArchiveName = Regex("""metrolist-backup-[0-9]{8}-[0-9]{6}-([1-9][0-9]*)[.]zip""")

private fun archiveSequence(name: String): Long? =
    sequencedArchiveName
        .matchEntire(name)
        ?.groupValues
        ?.get(1)
        ?.toLongOrNull()

fun nextAutomaticBackupFilename(existingNames: Iterable<String>): String {
    // The final filename records the sequence at publication, even if the process stops before cleanup.
    val lastSequence = existingNames.mapNotNull(::archiveSequence).maxOrNull() ?: 0L
    check(lastSequence < Long.MAX_VALUE) { "Automatic backup sequence exhausted" }
    return "${defaultBackupFilename(AUTOMATIC_BACKUP_PREFIX)}-${lastSequence + 1}.zip"
}

fun <T> expiredAutomaticBackups(
    newestFirst: List<T>,
    filename: (T) -> String,
): List<T> {
    if (newestFirst.size <= MAX_RETAINED_AUTOMATIC_BACKUPS) return emptyList()
    val protected =
        newestFirst
            .mapNotNull { archive ->
                archiveSequence(filename(archive))?.let { sequence -> archive to sequence }
            }.maxByOrNull { it.second } ?: return newestFirst.drop(MAX_RETAINED_AUTOMATIC_BACKUPS)
    return newestFirst.filterNot { it == protected.first }.drop(MAX_RETAINED_AUTOMATIC_BACKUPS - 1)
}
