package com.metrolist.shared.db

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Entity(tableName = "history_sync_record", indices = [Index(value = ["eventId"], unique = true)])
data class HistorySyncIdentity(
    @PrimaryKey val syncId: String,
    val eventId: Long?,
    val origin: String,
    val deleted: Boolean,
)

@Serializable
data class HistorySyncRecord(
    val syncId: String,
    val origin: String,
    val deleted: Boolean,
    val song: SongItem? = null,
    val playedAt: Long? = null,
    val playTimeMs: Long? = null,
)

@Serializable
data class HistorySyncBatch(
    val records: List<HistorySyncRecord>,
    val nextCursor: String?,
)

suspend fun MusicDatabase.exportHistorySyncBatch(
    afterSyncId: String? = null,
    limit: Int = 200,
): HistorySyncBatch {
    require(limit in 1..200)
    return withDatabaseTransaction {
        val identities = dao().historySyncIdentities(afterSyncId, limit + 1)
        val records =
            identities.take(limit).map { identity ->
                if (identity.deleted) {
                    HistorySyncRecord(identity.syncId, identity.origin, true)
                } else {
                    val event = requireNotNull(dao().historySyncEvent(requireNotNull(identity.eventId)))
                    val song = requireNotNull(dao().song(event.songId).first()).toSongItem()
                    HistorySyncRecord(
                        identity.syncId,
                        identity.origin,
                        false,
                        song,
                        event.timestamp.toInstant(TimeZone.UTC).toEpochMilliseconds(),
                        event.playTime.takeIf { event.playTimeKnown },
                    )
                }
            }
        HistorySyncBatch(records, records.lastOrNull()?.syncId.takeIf { identities.size > limit })
    }
}

suspend fun MusicDatabase.mergeHistorySyncBatch(batch: HistorySyncBatch) {
    require(batch.records.size <= 200)
    require(
        batch.records
            .map { it.syncId }
            .distinct()
            .size == batch.records.size,
    )
    batch.records.forEach { record ->
        require(record.syncId.length in 16..128 && record.origin in setOf("ANDROID", "DESKTOP", "UNKNOWN"))
        if (record.deleted) {
            require(record.song == null && record.playedAt == null && record.playTimeMs == null)
        } else {
            require(record.song?.id?.isNotBlank() == true && record.playedAt != null && record.playedAt in 0..253402300799999L)
            require(record.playTimeMs == null || record.playTimeMs in 0..86_400_000L)
        }
    }
    withDatabaseTransaction {
        val dao = dao()
        for (record in batch.records) {
            val existing = dao.historySyncIdentity(record.syncId)
            if (existing?.deleted == true) continue
            if (record.deleted) {
                existing?.eventId?.let { dao.deleteHistoryIds(listOf(it)) }
                dao.upsertHistorySyncIdentity(HistorySyncIdentity(record.syncId, null, existing?.origin ?: record.origin, true))
            } else if (existing == null) {
                val eventId =
                    recordHistoryPlay(
                        requireNotNull(record.song),
                        requireNotNull(record.playedAt),
                        source = "SYNCED",
                        playTimeMs = record.playTimeMs,
                    ) ?: error("Unable to insert synchronized history")
                dao.upsertHistorySyncIdentity(HistorySyncIdentity(record.syncId, eventId, record.origin, false))
            }
        }
    }
}

internal suspend fun MusicDatabase.markHistorySyncEvent(
    eventId: Long,
    origin: String,
) {
    require(origin in setOf("ANDROID", "DESKTOP", "UNKNOWN"))
    dao().upsertHistorySyncIdentity(HistorySyncIdentity(Uuid.random().toString(), eventId, origin, false))
}
