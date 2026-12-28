package com.metrolist.shared.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

internal const val DATA_REPAIRS_TABLE = "metrolist_data_repairs"

/**
 * Applies [sql] once unless its marker is invalidated, such as after a backup restore.
 * A failed repair leaves the marker unchanged so the next open retries it.
 */
internal fun SQLiteConnection.recoverDataRepair(
    name: String,
    version: Long,
    sql: String,
) {
    execSQL("CREATE TABLE IF NOT EXISTS $DATA_REPAIRS_TABLE (name TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL)")
    val current =
        prepare("SELECT version FROM $DATA_REPAIRS_TABLE WHERE name = ?").use { statement ->
            statement.bindText(1, name)
            if (statement.step()) statement.getLong(0) else 0L
        }
    if (current >= version) return
    execSQL("SAVEPOINT data_repair")
    try {
        execSQL(sql)
        prepare("INSERT OR REPLACE INTO $DATA_REPAIRS_TABLE (name, version) VALUES (?, ?)").use { statement ->
            statement.bindText(1, name)
            statement.bindLong(2, version)
            statement.step()
        }
        execSQL("RELEASE SAVEPOINT data_repair")
    } catch (error: Throwable) {
        runCatching { execSQL("ROLLBACK TO SAVEPOINT data_repair") }.onFailure(error::addSuppressed)
        runCatching { execSQL("RELEASE SAVEPOINT data_repair") }.onFailure(error::addSuppressed)
        throw error
    }
}

internal fun SQLiteConnection.invalidateDataRepair(name: String) {
    val exists =
        prepare("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?").use { statement ->
            statement.bindText(1, DATA_REPAIRS_TABLE)
            statement.step()
        }
    if (!exists) return
    prepare("DELETE FROM $DATA_REPAIRS_TABLE WHERE name = ?").use { statement ->
        statement.bindText(1, name)
        statement.step()
    }
}
