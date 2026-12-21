package com.metrolist.android.playback

import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

private const val MAX_CACHED_BITMAPS = 4

/**
 * Keeps recent artwork loads by URI. Media3 publishes the legacy session metadata immediately and only adds
 * the bitmap later when the load is still running, which Wear OS never picks up. A finished load lets the
 * first publish already carry the bitmap, so the next queue item is loaded ahead of its transition.
 */
@UnstableApi
internal class PrefetchingBitmapLoader(
    private val delegate: BitmapLoader,
) : BitmapLoader {
    private val loads =
        object : LinkedHashMap<Uri, ListenableFuture<Bitmap>>(MAX_CACHED_BITMAPS + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Uri, ListenableFuture<Bitmap>>?): Boolean =
                size > MAX_CACHED_BITMAPS
        }

    override fun supportsMimeType(mimeType: String): Boolean = delegate.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = delegate.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        synchronized(loads) {
            loads[uri] ?: delegate.loadBitmap(uri).also { future ->
                loads[uri] = future
                // A failed load must be retried, not served again.
                future.addListener(
                    {
                        if (runCatching { future.get() }.isFailure) {
                            synchronized(loads) { if (loads[uri] === future) loads.remove(uri) }
                        }
                    },
                    MoreExecutors.directExecutor(),
                )
            }
        }

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? =
        metadata.artworkUri?.takeIf { metadata.artworkData == null }?.let(::loadBitmap) ?: delegate.loadBitmapFromMetadata(metadata)

    fun prefetch(uri: Uri) {
        loadBitmap(uri)
    }
}
