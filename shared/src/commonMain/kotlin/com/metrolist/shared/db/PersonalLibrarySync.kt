package com.metrolist.shared.db

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.uuid.Uuid

@Entity(tableName = "personal_sync_identity", indices = [Index(value = ["syncId"], unique = true)])
data class PersonalSyncIdentity(
    @PrimaryKey val localId: Long,
    val syncId: String,
)

@Serializable
@Entity(tableName = "personal_sync_record", primaryKeys = ["kind", "collectionId", "mediaType", "mediaId"])
data class PersonalLibrarySyncRecord(
    val kind: String,
    val collectionId: String = "",
    val mediaType: String = "",
    val mediaId: String = "",
    val updatedAt: Long = 0,
    val changeId: String = "",
    val deleted: Boolean = false,
    val payloadJson: String = "",
)

@Serializable
data class PersonalLibrarySyncSnapshot(
    val records: List<PersonalLibrarySyncRecord>,
    val version: Int = 1,
)

@Serializable
private data class SyncMediaKey(
    val type: String,
    val id: String,
)

@Serializable
private data class SyncRating(
    val halfStars: Int,
    val itemJson: String,
)

private val syncJson = Json { ignoreUnknownKeys = true }
private val PersonalLibrarySyncRecord.key get() = listOf(kind, collectionId, mediaType, mediaId)
private val versionComparator = compareBy<PersonalLibrarySyncRecord> { it.updatedAt }.thenBy { it.changeId }

/** Mutations and their durable deletion markers commit together. */
internal suspend fun <T> MusicDatabase.withPersonalLibraryMutation(block: suspend () -> T): T =
    withDatabaseTransaction {
        reconcilePersonalRecords(initializing = true)
        val result = block()
        reconcilePersonalRecords(initializing = false)
        result
    }

suspend fun MusicDatabase.exportPersonalLibrarySync(): PersonalLibrarySyncSnapshot =
    withDatabaseTransaction {
        reconcilePersonalRecords(initializing = true)
        PersonalLibrarySyncSnapshot(personalLibraryDao().syncRecords())
    }

suspend fun MusicDatabase.mergePersonalLibrarySync(snapshot: PersonalLibrarySyncSnapshot): PersonalLibrarySyncSnapshot {
    validateSnapshot(snapshot)
    return withDatabaseTransaction {
        reconcilePersonalRecords(initializing = true)
        val dao = personalLibraryDao()
        val localRecords = dao.syncRecords()
        val existing = localRecords.associateBy { it.key }.toMutableMap()
        for (incoming in snapshot.records) {
            val local = existing[incoming.key]
            // A deleted collection identity can never be restored by a delayed rename or child edit.
            val winner =
                when {
                    local == null -> incoming
                    incoming.kind == "collection" && local.deleted -> local
                    incoming.kind == "collection" && incoming.deleted -> incoming
                    versionComparator.compare(incoming, local) > 0 -> incoming
                    else -> local
                }
            if (winner != local) {
                dao.upsertSyncRecord(winner)
                existing[winner.key] = winner
            }
        }
        val orderHints = mutableMapOf<String, MutableList<List<SyncMediaKey>>>()

        fun rememberOrders(records: List<PersonalLibrarySyncRecord>) {
            for (record in records) {
                if (record.kind == "order" && !record.deleted) {
                    orderHints.getOrPut(record.collectionId) { mutableListOf() } +=
                        syncJson.decodeFromString<List<SyncMediaKey>>(record.payloadJson)
                }
            }
        }
        rememberOrders(localRecords)
        rememberOrders(snapshot.records)
        materializePersonalRecords(existing.values.toList(), orderHints)
        PersonalLibrarySyncSnapshot(dao.syncRecords())
    }
}

private suspend fun MusicDatabase.currentPersonalRecords(): List<PersonalLibrarySyncRecord> {
    val dao = personalLibraryDao()
    val identities = dao.syncIdentities().associateBy { it.localId }.toMutableMap()
    return buildList {
        for (playlist in dao.playlistsOnce()) {
            val identity =
                identities[playlist.id] ?: PersonalSyncIdentity(playlist.id, Uuid.random().toString()).also {
                    dao.insertSyncIdentity(it)
                    identities[it.localId] = it
                }
            add(PersonalLibrarySyncRecord("collection", identity.syncId, payloadJson = syncJson.encodeToString(playlist.name)))
            val entries = dao.playlistEntries(playlist.id)
            for (entry in entries) {
                add(PersonalLibrarySyncRecord("member", identity.syncId, entry.mediaType, entry.mediaId, payloadJson = entry.itemJson))
            }
            add(
                PersonalLibrarySyncRecord(
                    "order",
                    identity.syncId,
                    payloadJson =
                        syncJson.encodeToString(
                            entries.map {
                                SyncMediaKey(it.mediaType, it.mediaId)
                            },
                        ),
                ),
            )
        }
        for (rating in dao.ratingsOnce()) {
            add(
                PersonalLibrarySyncRecord(
                    "rating",
                    mediaType = rating.mediaType,
                    mediaId = rating.mediaId,
                    updatedAt = rating.updatedAt,
                    payloadJson = syncJson.encodeToString(SyncRating(rating.halfStars, rating.itemJson)),
                ),
            )
        }
    }
}

private suspend fun MusicDatabase.reconcilePersonalRecords(initializing: Boolean) {
    val dao = personalLibraryDao()
    val records = dao.syncRecords().associateBy { it.key }
    val current = currentPersonalRecords().associateBy { it.key }
    val nextTime = maxOf(Clock.System.now().toEpochMilliseconds(), (records.values.maxOfOrNull { it.updatedAt } ?: 0) + 1)
    for ((key, value) in current) {
        val old = records[key]
        if (old == null || (!initializing && (old.deleted || old.payloadJson != value.payloadJson))) {
            dao.upsertSyncRecord(
                value.copy(updatedAt = if (initializing) value.updatedAt else nextTime, changeId = Uuid.random().toString()),
            )
        }
    }
    if (!initializing) {
        for ((key, old) in records) {
            if (!old.deleted && key !in current) {
                dao.upsertSyncRecord(old.copy(deleted = true, payloadJson = "", updatedAt = nextTime, changeId = Uuid.random().toString()))
            }
        }
    }
}

private suspend fun MusicDatabase.materializePersonalRecords(
    records: List<PersonalLibrarySyncRecord>,
    orderHints: Map<String, List<List<SyncMediaKey>>> = emptyMap(),
) {
    val dao = personalLibraryDao()
    val identities = dao.syncIdentities().associateBy { it.syncId }.toMutableMap()
    for (collection in records.filter { it.kind == "collection" }) {
        val identity = identities[collection.collectionId]
        if (collection.deleted) {
            if (identity != null) dao.deletePlaylist(identity.localId)
            continue
        }
        val name = syncJson.decodeFromString<String>(collection.payloadJson)
        val localId =
            identity?.localId ?: dao.insertPlaylist(PersonalAlbumPlaylist(name = name)).also {
                val mapping = PersonalSyncIdentity(it, collection.collectionId)
                dao.insertSyncIdentity(mapping)
                identities[mapping.syncId] = mapping
            }
        dao.renamePlaylist(localId, name)
        val members = records.filter { it.kind == "member" && it.collectionId == collection.collectionId && !it.deleted }
        val membersByKey = members.associateBy { SyncMediaKey(it.mediaType, it.mediaId) }
        val winningOrder =
            records
                .firstOrNull { it.kind == "order" && it.collectionId == collection.collectionId && !it.deleted }
                ?.let { syncJson.decodeFromString<List<SyncMediaKey>>(it.payloadJson) }
                .orEmpty()
        val ordered =
            buildList {
                val seen = mutableSetOf<SyncMediaKey>()

                fun append(keys: List<SyncMediaKey>) {
                    for (key in keys) {
                        if (!seen.add(key)) continue
                        membersByKey[key]?.let { add(it) }
                    }
                }
                append(winningOrder)
                // The losing order still tells us how its own additions were arranged.
                orderHints[collection.collectionId].orEmpty().forEach { append(it) }
                addAll(
                    members
                        .filter { SyncMediaKey(it.mediaType, it.mediaId) !in seen }
                        .sortedWith(versionComparator.thenBy { it.mediaType }.thenBy { it.mediaId }),
                )
            }
        dao.deletePlaylistEntries(localId)
        ordered.forEachIndexed { index, member ->
            dao.insertPlaylistEntry(
                PersonalAlbumPlaylistEntry(localId, member.mediaType, member.mediaId, index.toLong(), member.payloadJson),
            )
        }
    }
    for (record in records.filter { it.kind == "rating" }) {
        if (record.deleted) {
            dao.deleteRating(record.mediaType, record.mediaId)
        } else {
            val rating = syncJson.decodeFromString<SyncRating>(record.payloadJson)
            dao.upsertRating(PersonalMediaRating(record.mediaType, record.mediaId, rating.halfStars, record.updatedAt, rating.itemJson))
        }
    }
}

private fun validateSnapshot(snapshot: PersonalLibrarySyncSnapshot) {
    require(snapshot.version == 1 && snapshot.records.size <= 50_000)
    require(
        snapshot.records
            .map { it.key }
            .toSet()
            .size == snapshot.records.size,
    )
    val collectionIds =
        snapshot.records
            .filter { it.kind == "collection" }
            .map { it.collectionId }
            .toSet()
    for (record in snapshot.records) {
        require(record.updatedAt in 0..253402300799999L && record.changeId.length in 1..128)
        require(record.collectionId.length <= 128 && record.mediaId.length <= 512 && record.payloadJson.length <= 1_048_576)
        require(record.kind in setOf("collection", "member", "order", "rating"))
        if (record.kind == "rating") {
            require(record.collectionId.isEmpty())
        } else {
            require(record.collectionId.isNotBlank() && record.collectionId in collectionIds)
        }
        if (record.kind in setOf("collection", "order")) {
            require(record.mediaType.isEmpty() && record.mediaId.isEmpty())
        } else {
            require(record.mediaId.isNotBlank())
        }
        if (record.kind == "member") require(record.mediaType in setOf("album", "playlist"))
        if (record.kind == "rating") require(record.mediaType in setOf("album", "song", "playlist"))
        if (record.deleted) {
            require(record.payloadJson.isEmpty())
            continue
        }
        when (record.kind) {
            "collection" -> {
                require(syncJson.decodeFromString<String>(record.payloadJson).let { it.isNotBlank() && it.length <= 4096 })
            }

            "order" -> {
                val order = syncJson.decodeFromString<List<SyncMediaKey>>(record.payloadJson)
                require(order.size <= 50_000 && order.distinct().size == order.size)
                require(order.all { it.type in setOf("album", "playlist") && it.id.isNotBlank() && it.id.length <= 512 })
            }

            "member" -> {
                validateMedia(record.mediaType, record.mediaId, record.payloadJson)
            }

            "rating" -> {
                val rating = syncJson.decodeFromString<SyncRating>(record.payloadJson)
                require(rating.halfStars in personalRatingSteps)
                validateMedia(record.mediaType, record.mediaId, rating.itemJson)
            }
        }
    }
}

private fun validateMedia(
    type: String,
    id: String,
    payload: String,
) {
    when (type) {
        "album" -> {
            require(syncJson.decodeFromString<AlbumItem>(payload).id == id)
        }

        "song" -> {
            require(syncJson.decodeFromString<SongItem>(payload).id == id)
        }

        "playlist" -> {
            val item = syncJson.decodeFromString<PlaylistItem>(payload)
            require(item.id.removePrefix("VL") == id && !item.isLocal && !id.startsWith("auto:") && BuiltinPlaylist.fromId(id) == null)
        }

        else -> {
            error("Unsupported synchronized media")
        }
    }
}
