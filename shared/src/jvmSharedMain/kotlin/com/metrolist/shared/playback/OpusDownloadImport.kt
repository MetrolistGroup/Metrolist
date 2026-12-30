package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.opus.readOpusDownload
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.io.InputStream

suspend fun importOpusDownload(
    input: InputStream,
    directory: File,
    publish: suspend (SongItem, File) -> Boolean,
): Boolean =
    input.use {
        val temp = File.createTempFile(".metrolist-import-", ".tmp", directory)
        try {
            val song = temp.sink().buffer().use { output -> readOpusDownload(input.source().buffer(), output) }
            currentCoroutineContext().ensureActive()
            publish(song, temp)
        } finally {
            temp.delete()
        }
    }
