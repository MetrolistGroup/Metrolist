package com.metrolist.android.playback

import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

private const val AVC_MAX_VIDEO_HEIGHT = 1080

/** YouTube sends video above 1080p as VP9, and many phones without a 4K screen cannot decode it at that size. */
private val highestDecodableVideoHeight: Int by lazy {
    listOf(2160 to 3840, 1440 to 2560)
        .firstOrNull { (height, width) -> decodesVp9(width, height) }
        ?.first
        ?: AVC_MAX_VIDEO_HEIGHT
}

internal fun decodableVideoHeight(height: Int): Int =
    if (height <= AVC_MAX_VIDEO_HEIGHT) height else height.coerceAtMost(highestDecodableVideoHeight)

@OptIn(UnstableApi::class)
private fun decodesVp9(
    width: Int,
    height: Int,
): Boolean =
    try {
        MediaCodecUtil
            .getDecoderInfos(MimeTypes.VIDEO_VP9, false, false)
            .any { it.isVideoSizeAndRateSupported(width, height, 0.0) }
    } catch (_: MediaCodecUtil.DecoderQueryException) {
        false
    }
