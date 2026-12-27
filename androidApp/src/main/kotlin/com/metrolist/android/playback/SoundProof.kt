package com.metrolist.android.playback

import android.util.AtomicFile
import androidx.compose.runtime.snapshotFlow
import androidx.core.util.writeBytes
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.network.bodyAsBytesLimited
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import timber.log.Timber
import java.io.File
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.hours

internal object SoundProof {
    private const val SOURCE = "https://raw.githubusercontent.com/NuclearBlox/SoundProof-Dumps/main/data/artists.json"
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }
    private val names = MutableStateFlow(emptySet<String>())
    val artists = names.asStateFlow()

    @Serializable
    private data class Artist(
        val name: String,
        val platform: String,
        val verified: Boolean,
        @SerialName("ai_votes") val aiVotes: Int,
        @SerialName("human_votes") val humanVotes: Int,
    ) {
        fun shouldSkip(): Boolean {
            if (platform != "music" || aiVotes <= humanVotes || humanVotes < 0 || name.isBlank()) return false
            // Match the extension's default minimum and rounded vote margin. Verified results override both.
            val total = aiVotes.toLong() + humanVotes
            return verified || (total >= 3 && (100.0 * (aiVotes - humanVotes) / total).roundToInt() >= 50)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun parse(bytes: ByteArray): Set<String> =
        json
            .decodeToSequence<Artist>(bytes.inputStream(), DecodeSequenceMode.ARRAY_WRAPPED)
            .filter(Artist::shouldSkip)
            .map { it.name.trim().lowercase() }
            .toSet()
            .also { check(it.isNotEmpty()) }

    suspend fun observe(cacheDir: File) {
        val cache = AtomicFile(File(cacheDir, "soundproof-artists.json"))
        snapshotFlow { Settings.shared.skipSoundProofArtists }.collectLatest { enabled ->
            if (!enabled) {
                names.value = emptySet()
                return@collectLatest
            }
            if (cache.baseFile.exists()) {
                try {
                    names.value = Json.decodeFromString<Set<String>>(cache.readFully().decodeToString())
                } catch (e: Exception) {
                    Timber.w(e, "Could not read the SoundProof cache")
                }
            }
            val age = System.currentTimeMillis() - cache.baseFile.lastModified()
            if (names.value.isNotEmpty() && age in 0 until 24.hours.inWholeMilliseconds) {
                delay(24.hours.inWholeMilliseconds - age)
            }
            while (currentCoroutineContext().isActive) {
                PlaybackNetworkStateStore.state.first { it.connected }
                try {
                    val bytes =
                        GlobalYouTube.client.prepareGet(SOURCE).execute { response ->
                            check(response.status == HttpStatusCode.OK)
                            checkNotNull(response.bodyAsBytesLimited(MAX_BYTES))
                        }
                    val updated = parse(bytes)
                    currentCoroutineContext().ensureActive()
                    names.value = updated
                    cache.writeBytes(Json.encodeToString(updated).encodeToByteArray())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Could not refresh SoundProof")
                    delay(1.hours)
                    continue
                }
                delay(24.hours)
            }
        }
    }

    fun matches(
        song: SongItem,
        blocked: Set<String> = names.value,
    ): Boolean {
        if (blocked.isEmpty() || song.isLocal || song.isUploaded || song.isPodcast) return false
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return false
        return song.artists.any { it.name.trim().lowercase() in blocked } ||
            song.canonicalArtists.orEmpty().any { it.name.trim().lowercase() in blocked }
    }
}

internal fun queueBlockFilter(): (SongItem) -> Boolean {
    val blocked = BlockedContent.snapshot()
    val artists = SoundProof.artists.value
    if (artists.isEmpty()) return blocked::isBlocked
    return { song -> blocked.isBlocked(song) || SoundProof.matches(song, artists) }
}

internal fun playableQueueSongs(songs: List<SongItem>): List<SongItem> {
    val blocked = queueBlockFilter()
    return songs.filterNot { it.isUnavailable || blocked(it) }
}
