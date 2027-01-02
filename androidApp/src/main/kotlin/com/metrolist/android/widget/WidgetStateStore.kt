/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

private const val ARTWORK_DIR_NAME = "widget_artwork"
private const val ARTWORK_FILE_PREFIX = "artwork_"
private const val ARTWORK_FILE_SUFFIX = ".png"
private const val ARTWORK_TEMP_SUFFIX = ".tmp"
private const val MAX_ARTWORK_DIMENSION_PX = 544

@Serializable
private data class PersistedWidgetState(
    val title: String,
    val artist: String,
    val artworkUri: String? = null,
    val isLiked: Boolean = false,
    val duration: Long = 0L,
    val currentPosition: Long = 0L,
)

internal object WidgetStateStore {
    private val artworkLock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    fun save(state: WidgetState) {
        if (state.title.isBlank()) return
        Settings.shared.androidWidgetLastStateJson =
            json.encodeToString(
                PersistedWidgetState.serializer(),
                PersistedWidgetState(
                    title = state.title,
                    artist = state.artist,
                    artworkUri = state.artworkUri,
                    isLiked = state.isLiked,
                    duration = state.duration.coerceAtLeast(0L),
                    currentPosition = state.currentPosition.coerceAtLeast(0L),
                ),
            )
    }

    suspend fun saveArtwork(
        context: Context,
        artworkUri: String?,
        bitmap: Bitmap?,
        onlyIfCurrent: Boolean = false,
        overwrite: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val artworkDir = File(context.applicationContext.filesDir, ARTWORK_DIR_NAME)
        synchronized(artworkLock) {
            if (artworkUri == null) {
                if (!onlyIfCurrent) {
                    deleteArtworkFiles(artworkDir, keepFileName = null)
                }
                return@synchronized
            }
            if (bitmap == null) return@synchronized
            if (onlyIfCurrent && load()?.artworkUri != artworkUri) return@synchronized
            val targetName = artworkFileName(artworkUri)
            val targetFile = File(artworkDir, targetName)
            if (!overwrite && targetFile.exists()) {
                deleteArtworkFiles(artworkDir, keepFileName = targetName)
                return@synchronized
            }
            if (!artworkDir.exists() && !artworkDir.mkdirs()) {
                Timber.w("Failed to create widget artwork directory")
                return@synchronized
            }

            val tempFile = File(artworkDir, "$targetName$ARTWORK_TEMP_SUFFIX")
            val scaledBitmap = downscaleIfNeeded(bitmap)
            try {
                FileOutputStream(tempFile).use { stream ->
                    if (!scaledBitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        Timber.w("Failed to compress widget artwork to PNG")
                        tempFile.delete()
                        return@synchronized
                    }
                    stream.flush()
                }
                val moved =
                    tempFile.renameTo(targetFile) ||
                        run {
                            targetFile.delete()
                            tempFile.renameTo(targetFile)
                        }
                if (moved) {
                    deleteArtworkFiles(artworkDir, keepFileName = targetName)
                } else {
                    Timber.w("Failed to move widget artwork temp file into place")
                    tempFile.delete()
                }
            } catch (error: Exception) {
                Timber.w(error, "Failed to persist widget artwork")
                tempFile.delete()
            } finally {
                if (scaledBitmap !== bitmap && !scaledBitmap.isRecycled) {
                    scaledBitmap.recycle()
                }
            }
        }
    }

    fun load(): WidgetState? {
        val raw = Settings.shared.androidWidgetLastStateJson
        if (raw.isBlank()) return null
        val persisted =
            try {
                json.decodeFromString(PersistedWidgetState.serializer(), raw)
            } catch (error: Exception) {
                Timber.w(error, "Failed to decode persisted widget state")
                return null
            }
        val title = persisted.title.takeIf { it.isNotBlank() } ?: return null
        return WidgetState(
            title = title,
            artist = persisted.artist,
            artworkUri = persisted.artworkUri,
            isPlaying = false,
            isLiked = persisted.isLiked,
            duration = persisted.duration.coerceAtLeast(0L),
            currentPosition = persisted.currentPosition.coerceAtLeast(0L),
        )
    }

    fun loadArtworkBitmap(
        context: Context,
        artworkUri: String?,
    ): Bitmap? {
        if (artworkUri == null) return null
        val artworkDir = File(context.applicationContext.filesDir, ARTWORK_DIR_NAME)
        val targetName = artworkFileName(artworkUri)
        return synchronized(artworkLock) {
            val file = File(artworkDir, targetName)
            if (!file.exists()) return@synchronized null
            try {
                BitmapFactory.decodeFile(file.absolutePath)
            } catch (error: Exception) {
                Timber.w(error, "Failed to decode persisted widget artwork")
                null
            }
        }
    }

    private fun artworkFileName(artworkUri: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(artworkUri.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString(separator = "") { "%02x".format(it) }
        return "$ARTWORK_FILE_PREFIX$hex$ARTWORK_FILE_SUFFIX"
    }

    private fun deleteArtworkFiles(
        artworkDir: File,
        keepFileName: String?,
    ) {
        artworkDir.listFiles()?.forEach { file ->
            if (file.name != keepFileName) {
                file.delete()
            }
        }
    }

    private fun downscaleIfNeeded(bitmap: Bitmap): Bitmap {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide <= MAX_ARTWORK_DIMENSION_PX || maxSide <= 0) return bitmap
        val scaleFactor = MAX_ARTWORK_DIMENSION_PX.toFloat() / maxSide.toFloat()
        val targetWidth = (bitmap.width * scaleFactor).toInt().coerceAtLeast(1)
        val targetHeight = (bitmap.height * scaleFactor).toInt().coerceAtLeast(1)
        return bitmap.scale(targetWidth, targetHeight)
    }
}
