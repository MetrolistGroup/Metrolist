@file:OptIn(ExperimentalCoilApi::class)

/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.utils

import android.content.Context
import android.net.Uri
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.asImage
import coil3.toBitmap
import com.metrolist.android.cover.CoverPolicy
import com.metrolist.android.cover.CoverRenderer
import coil3.annotation.ExperimentalCoilApi
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.metrolist.android.playback.DownloadedArtwork
import com.metrolist.shared.network.ArtworkResponseSizeLimitInterceptor
import com.metrolist.shared.network.PublicArtworkDns
import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.storage.ResizableImageDiskCache
import com.metrolist.shared.utils.ArtworkSizingInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath
import java.util.concurrent.TimeUnit

fun createAppImageLoader(context: Context): ImageLoader {
    val appContext = context.applicationContext
    val maxImageCacheSize = Settings.shared.maxImageCacheSize
    val memoryCacheRatio = 0.25
    val okHttpClient =
        sharedOkHttpClient
            .newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .dns(PublicArtworkDns)
            .addNetworkInterceptor(ArtworkResponseSizeLimitInterceptor)
            .build()

    lateinit var imageLoader: ImageLoader
    imageLoader =
        ImageLoader
            .Builder(appContext)
            .components {
                add(CoverPrivacyInterceptor(appContext))
                add(DownloadedArtworkFallbackInterceptor(appContext))
                add(ArtworkSizingInterceptor { imageLoader })
                add(
                    OkHttpNetworkFetcherFactory(
                        concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() },
                        callFactory = { okHttpClient },
                    ),
                )
            }.memoryCache {
                MemoryCache
                    .Builder()
                    .maxSizeBytes((Runtime.getRuntime().maxMemory() * memoryCacheRatio).toLong())
                    .build()
            }.diskCache {
                ResizableImageDiskCache(
                    appContext.cacheDir
                        .resolve("coil")
                        .absolutePath
                        .toPath(),
                    maxImageCacheSize * 1024 * 1024L,
                )
            }.diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .build()
    return imageLoader
}

private class DownloadedArtworkFallbackInterceptor(
    context: Context,
) : Interceptor {
    private val artwork = DownloadedArtwork(context)

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String ?: return chain.proceed()
        if (!url.startsWith("https://")) return chain.proceed()

        val result = chain.proceed()
        if (result is SuccessResult) return result
        val file = withContext(Dispatchers.IO) { artwork.file(url).takeIf { it.length() > 0 } } ?: return result
        val fallback =
            chain
                .withRequest(
                    request
                        .newBuilder()
                        .data(file)
                        .memoryCacheKey(null as String?)
                        .diskCacheKey(null)
                        .build(),
                ).proceed()
        return if (fallback is SuccessResult) fallback.copy(request = request) else result
    }
}

/** Outermost interceptor: every web cover that is not on the allowed list is replaced with a blurred tile. */
private class CoverPrivacyInterceptor(
    private val context: Context,
) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val result = chain.proceed()
        if (result !is SuccessResult) return result
        val url =
            when (val data = chain.request.data) {
                is String -> data
                is Uri -> data.toString()
                is CoilUri -> data.toString()
                else -> return result
            }
        if (!CoverPolicy.appliesTo(url)) return result
        CoverPolicy.ensure(context)
        if (CoverPolicy.isAllowed(url)) return result
        val tile =
            withContext(Dispatchers.Default) {
                CoverRenderer.render(url, result.image.toBitmap(), CoverPolicy.label(url))
            }
        return result.copy(image = tile.asImage())
    }
}
