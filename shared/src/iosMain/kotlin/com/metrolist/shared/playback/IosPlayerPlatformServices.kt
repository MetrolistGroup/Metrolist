package com.metrolist.shared.playback

import coil3.BitmapImage
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.MusicVideoQuality
import com.metrolist.shared.settings.targetHeight
import com.metrolist.shared.ui.components.clearLiquidBackgroundArtCache
import com.metrolist.shared.ui.player.clearFullscreenArtworkBleedCache
import com.metrolist.shared.ui.settings.IosNativeFiles
import com.metrolist.shared.ui.theme.ThemeColorExtractor
import com.metrolist.shared.ui.theme.getGradientColors
import com.metrolist.shared.utils.artworkColors
import com.metrolist.shared.viewmodels.PlayerArtworkColors
import com.metrolist.shared.viewmodels.PlayerPlatformServices
import com.metrolist.shared.youtube.extraction.models.toContentHints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSURLCache
import platform.UIKit.UIPasteboard
import platform.UIKit.UIViewController
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

internal object IosMemoryPressure {
    private var playerTrim: (() -> Unit)? = null

    fun registerPlayerTrim(trim: () -> Unit): () -> Unit {
        playerTrim = trim
        return {
            if (playerTrim === trim) playerTrim = null
        }
    }

    @OptIn(NativeRuntimeApi::class)
    fun onMemoryWarning() {
        SingletonImageLoader.get(PlatformContext.INSTANCE).memoryCache?.clear()
        clearFullscreenArtworkBleedCache()
        clearLiquidBackgroundArtCache()
        playerTrim?.invoke()
        NSURLCache.sharedURLCache.removeAllCachedResponses()
        GC.schedule()
    }
}

internal class IosPlayerPlatformServices(
    private val presenter: UIViewController,
) : PlayerPlatformServices {
    private var unregisterMemoryPressure: (() -> Unit)? = null

    override fun onMemoryPressure(trim: () -> Unit) {
        unregisterMemoryPressure?.invoke()
        unregisterMemoryPressure = IosMemoryPressure.registerPlayerTrim(trim)
    }

    fun release() {
        unregisterMemoryPressure?.invoke()
        unregisterMemoryPressure = null
    }

    override suspend fun extractArtworkColors(
        songId: String,
        thumbnailUrl: String,
    ): PlayerArtworkColors? {
        val context = PlatformContext.INSTANCE
        val request =
            ImageRequest
                .Builder(context)
                .artworkColors(thumbnailUrl)
                .build()
        val bitmap = ((SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image as? BitmapImage)?.bitmap ?: return null
        val seed = withContext(Dispatchers.Default) { ThemeColorExtractor().extractSeedColor(bitmap) }
        return PlayerArtworkColors(dominant = seed, gradient = getGradientColors(seed))
    }

    override fun shareText(text: String) {
        IosNativeFiles.shareText(presenter, text)
    }

    override fun copyText(text: String): Boolean {
        UIPasteboard.generalPasteboard.string = text
        return true
    }

    override suspend fun spotifyCanvas(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long?,
        primaryArtist: String?,
        videoId: String?,
    ): String? = null

    override fun musicVideoCanvasHints(
        song: SongItem,
        quality: MusicVideoQuality,
    ): ContentHints = song.toContentHints().let { it.copy(maxVideoHeight = quality.targetHeight ?: it.maxVideoHeight) }
}
