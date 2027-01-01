package com.metrolist.shared.playback.automix

import com.metrolist.shared.api.lyrics.romanizer.createGlyphmindDictionaries
import com.metrolist.shared.api.lyrics.romanizer.glyphmindStorageDirectory
import com.metrolist.shared.network.createHttpClient
import com.metrolist.shared.playback.AnalysisDeferredException
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import meow.nyx.glyphmind.DictionaryPack

private val models by lazy { createGlyphmindDictionaries(glyphmindStorageDirectory(), createHttpClient()) }

internal class DownbeatModel(
    val id: String,
    file: String,
    size: Long,
    sha256: String,
    release: String = "v2",
) {
    private val pack = DictionaryPack(id, "https://github.com/MetrolistGroup/Downbeat/releases/download/$release/$file", size, sha256)

    suspend fun optionalBytes(): ByteArray? =
        try {
            bytes()
        } catch (_: AnalysisDeferredException) {
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            Logger.w("Automix", "Model $id unavailable", error)
            null
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun bytes(): ByteArray {
        models.readInstalled(pack)?.let { return it }
        // Cancel an in-flight download if Mix loses permission to use this network.
        return automixDownloadPermission()
            .mapLatest { allowed ->
                if (!allowed) throw AnalysisDeferredException()
                try {
                    models.install(pack)
                } catch (error: CancellationException) {
                    // mapLatest would silently wait for a network change if only the request was cancelled.
                    currentCoroutineContext().ensureActive()
                    throw IllegalStateException("Model download interrupted", error)
                }
            }.first()
    }
}
