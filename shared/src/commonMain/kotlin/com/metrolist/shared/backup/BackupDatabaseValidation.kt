package com.metrolist.shared.backup

import androidx.sqlite.SQLiteConnection
import com.metrolist.shared.db.HISTORY_EXCLUSION_TRIGGERS
import com.metrolist.shared.db.invalidateSongPlayTimeRepair

internal fun validateBackupDatabase(connection: SQLiteConnection) {
    validateBackupDatabaseIntegrity(connection)
    connection.prepare("PRAGMA foreign_key_check").use {
        check(!it.step()) { "Backup database contains invalid relationships" }
    }
}

internal fun validateBackupDatabaseIntegrity(connection: SQLiteConnection) {
    connection.prepare("PRAGMA integrity_check").use {
        check(it.step() && it.getText(0) == "ok") { "Backup database failed integrity check" }
    }
}

// A restored snapshot must recheck totals even if its source already completed the repair.
// Keep the artist edit repair marker so a snapshot made after a deliberate metadata reset does not revive the override.
// Call only after validating the staged database, since this writes to it.
internal fun invalidateRestoredDataRepairs(connection: SQLiteConnection) {
    validateBackupDatabaseTriggers(connection)
    connection.invalidateSongPlayTimeRepair()
}

// Reject triggers before migrations or restore callbacks can write to the staged database.
// Only the app's own history-stat triggers, with their exact SQL, may remain.
internal fun validateBackupDatabaseTriggers(connection: SQLiteConnection) {
    connection.prepare("SELECT name, sql FROM sqlite_master WHERE type = 'trigger'").use {
        while (it.step()) {
            check(isAppTrigger(it.getText(0), if (it.isNull(1)) null else it.getText(1))) {
                "Backup database contains unexpected triggers"
            }
        }
    }
}

fun isAppTrigger(
    name: String,
    sql: String?,
): Boolean = sql != null && HISTORY_EXCLUSION_TRIGGERS[name] == sql

fun checkpointBackupDatabase(connection: SQLiteConnection) {
    connection.prepare("PRAGMA wal_checkpoint(TRUNCATE)").use {
        check(it.step() && it.getLong(0) == 0L && it.getLong(1) == it.getLong(2)) {
            "Could not checkpoint backup database"
        }
    }
}
