package com.metrolist.shared.state

import com.metrolist.shared.api.UploadFailure
import com.metrolist.shared.api.UploadSongResult
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.synchronizeUploadedSongs
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.logging.YtLogger
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatform

/** A picked file. The queue reads its details off the main thread when its turn comes. */
class SongUploadFile(
    val name: () -> String,
    val length: () -> Long,
    val open: () -> ByteReadChannel,
)

/** Uploads picked files one at a time. It lives outside the screens, so leaving the page does not stop an upload. */
object SongUploadQueue {
    data class State(
        val total: Int = 0,
        val finished: Int = 0,
        val currentName: String? = null,
    ) {
        val isUploading: Boolean get() = finished < total
    }

    private const val TAG = "SongUploadQueue"

    // Everything that changes the state runs on the main thread.
    private val uploads = SupervisorJob()
    private val scope = CoroutineScope(uploads + Dispatchers.Main)
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private var syncJob: Job? = null
    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    /** Picking again while uploading adds to the queue. The next upload starts when [onResult] returns. */
    fun enqueue(
        files: List<SongUploadFile>,
        onResult: suspend (name: String, result: UploadSongResult) -> Unit,
    ) {
        if (files.isEmpty()) return
        val account = UploadAccount.current()
        _state.update { if (it.isUploading) it.copy(total = it.total + files.size) else State(total = files.size) }
        scope.launch {
            mutex.withLock {
                files.forEach { file ->
                    var name = ""
                    val result =
                        try {
                            name = withContext(Dispatchers.Default) { file.name() }
                            _state.update { it.copy(currentName = name) }
                            withContext(Dispatchers.Default) { upload(file, name, account) }
                        } catch (e: CancellationException) {
                            // A session change can cancel one request while the queue itself is still active.
                            currentCoroutineContext().ensureActive()
                            UploadSongResult(false, UploadFailure.UNKNOWN)
                        } catch (e: Exception) {
                            YtLogger.e(TAG, "Could not read a file to upload", e)
                            UploadSongResult(false, UploadFailure.UNKNOWN)
                        }
                    if (result.success) syncProcessedUploads(account)
                    onResult(name, result)
                    _state.update { it.copy(finished = it.finished + 1) }
                }
            }
        }
    }

    fun cancel() {
        uploads.cancelChildren()
        _state.value = State()
    }

    private suspend fun upload(
        file: SongUploadFile,
        name: String,
        account: UploadAccount,
    ): UploadSongResult {
        // A document provider can take a while to answer, so the account check comes last.
        val length = file.length()
        if (!account.isCurrent()) return UploadSongResult(false, UploadFailure.UNKNOWN)
        return GlobalYouTubeRepository.instance.uploadSong(name, length, file.open)
    }

    // Each check reads the whole upload list, so one job after the latest upload covers the earlier ones.
    private fun syncProcessedUploads(account: UploadAccount) {
        syncJob?.cancel()
        syncJob =
            syncScope.launch {
                val database = KoinPlatform.getKoin().get<MusicDatabase>()
                val knownIds =
                    database
                        .dao()
                        .uploadedSongsByNameAsc()
                        .first()
                        .mapTo(mutableSetOf()) { it.id }
                GlobalYouTubeRepository.instance.awaitProcessedUpload(knownIds) { processed ->
                    if (account.isCurrent()) launch { database.synchronizeUploadedSongs(processed) }
                }
            }
    }

    /** The account that was signed in when the files were picked. */
    private class UploadAccount(
        val dataSyncId: String,
        val email: String,
        val cookie: String,
        val authUser: String,
    ) {
        // The app can fill in a missing data sync ID or email later without an account change.
        fun isCurrent(): Boolean {
            val current = current()
            return authUser == current.authUser &&
                when {
                    dataSyncId.isNotBlank() -> dataSyncId == current.dataSyncId
                    email.isNotBlank() -> email == current.email
                    else -> cookie == current.cookie
                }
        }

        companion object {
            fun current() =
                UploadAccount(
                    dataSyncId = Settings.shared.dataSyncId,
                    email = Settings.shared.accountEmail,
                    cookie = Settings.shared.innerTubeCookie,
                    authUser = Settings.shared.innerTubeAuthUser,
                )
        }
    }
}
