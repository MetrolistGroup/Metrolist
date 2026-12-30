package com.metrolist.shared.state

import androidx.compose.runtime.snapshotFlow
import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.api.UploadFailure
import com.metrolist.shared.api.UploadSongResult
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.auth.isDelegatedSessionLookupPending
import com.metrolist.shared.auth.isDelegationInstallationOf
import com.metrolist.shared.auth.isVisitorPublicationOf
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.synchronizeUploadedSongs
import com.metrolist.shared.settings.Settings
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import okio.Source
import okio.buffer
import okio.use

class SongUpload(
    val name: () -> String,
    val size: () -> Long,
    val open: () -> Source,
    val release: () -> Unit = {},
)

data class UploadProgress(
    val total: Int = 0,
    val completed: Int = 0,
    val failed: Int = 0,
    val percent: Int = 0,
    val error: UploadSongResult? = null,
) {
    val active get() = completed + failed < total
    val progress get() = (completed + failed) * 100 + percent
}

// Picker callbacks, queue ownership and progress are serialized on the main dispatcher.
object SongUploadQueue {
    private val repository get() = GlobalYouTubeRepository.instance
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val transfers = Mutex()
    private var accountWatcher: Job? = null
    private val refresh = MutableStateFlow<Job?>(null)
    private var owner: String? = null
    private val status = MutableStateFlow(UploadProgress())
    val state = status.asStateFlow()
    val active = state.map { it.active }.distinctUntilChanged()
    val backgroundActive = combine(state, refresh) { progress, job -> progress.active || job != null }.distinctUntilChanged()
    val visible = state.map { it.total > 0 }.distinctUntilChanged()

    private fun InnerTube.SessionSnapshot.uploadAccountKey(): String =
        listOf(dataSyncId.orEmpty(), delegatedSessionId.orEmpty(), authUser)
            .joinToString("|") { "${it.length}:$it" }
            .encodeUtf8()
            .sha256()
            .hex()

    private fun currentSession(): InnerTube.SessionSnapshot? {
        val settings = Settings.shared
        val session = repository.sessionSnapshot()
        return session.takeIf {
            !settings.credentialsPending && repository.canManagePlaylists() &&
                !isDelegatedSessionLookupPending() &&
                it.cookie == settings.innerTubeCookie && it.authUser == settings.innerTubeAuthUser &&
                !it.dataSyncId.isNullOrBlank() && it.dataSyncId == settings.dataSyncId &&
                it.delegatedSessionId.orEmpty() == settings.delegatedSessionId
        }
    }

    // Resolve the page before opening a picker. Its result must still belong to that same page.
    suspend fun pickerAccount(): String? {
        val before = repository.sessionSnapshot()
        if (isDelegatedSessionLookupPending()) AuthManager().resolveDelegatedSession()
        val session = currentSession() ?: return null
        if (session != before && !session.isDelegationInstallationOf(before) && !session.isVisitorPublicationOf(before)) return null
        return session.uploadAccountKey()
    }

    fun enqueue(
        account: String,
        database: MusicDatabase,
        files: List<SongUpload>,
    ): Boolean {
        if (files.isEmpty()) return false
        if (currentSession()?.uploadAccountKey() != account) {
            files.forEach { it.release() }
            return false
        }
        if (account != owner) {
            cancel()
            owner = account
            accountWatcher =
                CoroutineScope(Dispatchers.Main.immediate).launch {
                    snapshotFlow { currentSession()?.uploadAccountKey() }.first { it != account }
                    SongUploadQueue.cancel()
                }
        }
        val previous = status.value.takeIf { it.active } ?: UploadProgress()
        status.value = previous.copy(total = previous.total + files.size)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val pending = ArrayDeque(files)
            try {
                transfers.withLock {
                    while (pending.isNotEmpty()) {
                        val result = upload(account, pending.first())
                        pending.removeFirst().release()
                        if (currentSession()?.uploadAccountKey() != account) {
                            cancel()
                            return@withLock
                        }
                        if (result.success) refreshLibrary(database, account)
                        val current = status.value
                        status.value =
                            if (result.success) {
                                current.copy(completed = current.completed + 1, percent = 0)
                            } else {
                                current.copy(failed = current.failed + 1, percent = 0, error = result)
                            }
                    }
                }
            } finally {
                pending.forEach { it.release() }
            }
        }
        return true
    }

    private fun sessionFor(account: String): InnerTube.SessionSnapshot =
        currentSession()?.takeIf { it.uploadAccountKey() == account } ?: throw CancellationException("Upload channel changed")

    private suspend fun upload(
        account: String,
        file: SongUpload,
    ): UploadSongResult =
        try {
            withContext(Dispatchers.IO) {
                val name = file.name()
                val length = file.size()
                val channel = ByteChannel(autoFlush = true)
                var reader: Job? = null

                suspend fun send(session: InnerTube.SessionSnapshot) =
                    repository.uploadSong(name, length, session) {
                        reader = launch { writeFile(file, length, channel) }
                        channel
                    }

                try {
                    val session = sessionFor(account)
                    try {
                        send(session)
                    } catch (e: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        // The locale can change during setup. Never replay a file after its body opened.
                        if (reader != null) throw e
                        val latest = sessionFor(account)
                        if (latest == session) throw e
                        send(latest)
                    }
                } finally {
                    channel.cancel(null)
                    reader?.cancel()
                }
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            UploadSongResult(false, UploadFailure.UNKNOWN)
        }

    private suspend fun writeFile(
        file: SongUpload,
        length: Long,
        channel: ByteChannel,
    ) {
        file.open().buffer().use { source ->
            val bytes = ByteArray(64 * 1024)
            var sent = 0L
            var percent = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = source.read(bytes, 0, bytes.size)
                if (count < 0) break
                sent += count
                check(sent <= length)
                channel.writeFully(bytes, 0, count)
                val next = (100 * sent / length).toInt().coerceAtMost(99)
                if (percent != next) {
                    percent = next
                    withContext(Dispatchers.Main) { status.value = status.value.copy(percent = next) }
                }
            }
            check(sent == length)
        }
        channel.flushAndClose()
    }

    private fun refreshLibrary(
        database: MusicDatabase,
        account: String,
    ) {
        val next =
            scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                try {
                    val known =
                        database
                            .dao()
                            .uploadedSongsByNameAsc()
                            .first()
                            .mapTo(mutableSetOf()) { it.id }
                    val requireAccount: () -> Unit = { sessionFor(account) }
                    repository.awaitProcessedUpload(known, requireAccount) { songs ->
                        database.synchronizeUploadedSongs(songs, requireAccount)
                        songs.mapTo(known) { it.id }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Reopening Uploaded retries the library refresh independently of the completed transfer.
                }
            }
        // Replace the poller before releasing the old one so iOS never sees a gap in background work.
        val previous = refresh.value
        refresh.value = next
        next.invokeOnCompletion { refresh.compareAndSet(next, null) }
        previous?.cancel()
        next.start()
    }

    fun cancel() {
        accountWatcher?.cancel()
        scope.coroutineContext.cancelChildren()
        owner = null
        status.value = UploadProgress()
    }

    fun interrupt() {
        scope.coroutineContext.cancelChildren()
        // A cancelled refresh may still be unwinding when the next batch needs background time.
        refresh.value = null
        val current = status.value
        if (!current.active) return
        status.value =
            current.copy(
                failed = current.total - current.completed,
                percent = 0,
                error = UploadSongResult(false, UploadFailure.UNKNOWN),
            )
    }

    fun dismiss() {
        if (!status.value.active) status.value = UploadProgress()
    }
}
