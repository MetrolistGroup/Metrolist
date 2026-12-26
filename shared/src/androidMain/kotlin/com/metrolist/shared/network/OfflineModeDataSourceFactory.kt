package com.metrolist.shared.network

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.IOException

/** Refuses internet reads while offline mode blocks them, for Media3 sources outside the guarded OkHttp transport. */
@OptIn(UnstableApi::class)
class OfflineModeDataSourceFactory(
    private val upstream: HttpDataSource.Factory,
) : HttpDataSource.Factory {
    override fun createDataSource(): HttpDataSource {
        val source = upstream.createDataSource()
        return object : HttpDataSource by source {
            private var spec: DataSpec? = null

            override fun open(dataSpec: DataSpec): Long {
                spec = dataSpec
                ensureAllowed(HttpDataSource.HttpDataSourceException.TYPE_OPEN)
                return source.open(dataSpec)
            }

            override fun read(
                buffer: ByteArray,
                offset: Int,
                length: Int,
            ): Int {
                ensureAllowed(HttpDataSource.HttpDataSourceException.TYPE_READ)
                return source.read(buffer, offset, length)
            }

            private fun ensureAllowed(operation: Int) {
                val dataSpec = spec ?: return
                try {
                    ensureAllowedByOfflineMode(dataSpec.uri.host.orEmpty())
                } catch (blocked: IOException) {
                    throw HttpDataSource.HttpDataSourceException(
                        blocked,
                        dataSpec,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        operation,
                    )
                }
            }
        }
    }

    override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): HttpDataSource.Factory =
        apply { upstream.setDefaultRequestProperties(defaultRequestProperties) }
}
