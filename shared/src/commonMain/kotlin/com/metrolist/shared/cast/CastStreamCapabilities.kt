package com.metrolist.shared.cast

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.shared.youtube.playback.PlaybackResource

// Formats Samsung, LG and Sonos renderers decode; Opus in WebM is not among them.
private val rendererAudioTypes = setOf("audio/mp4", "audio/x-m4a", "audio/mpeg", "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav")

private val CastProtocol?.needsRendererAudio: Boolean
    get() = this == CastProtocol.DLNA || this == CastProtocol.SONOS

// DLNA TVs and Sonos can't decode WebM/Opus; YouTube's AAC (m4a) rendition of the same track plays natively.
fun castAudioQuality(protocol: CastProtocol?): AudioQuality? = AudioQuality.MP4.takeIf { protocol.needsRendererAudio }

fun PlaybackResource.isPlayableOn(protocol: CastProtocol?): Boolean =
    !protocol.needsRendererAudio || mimeType?.substringBefore(';')?.trim()?.lowercase() in rendererAudioTypes

internal fun ContentHints.forCastStream(protocol: CastProtocol?): ContentHints =
    copy(wantVideo = false, playbackClientOverrideId = null, sabrFirst = false).withStreamCapabilities(
        allowHls = false,
        allowSabr = false,
        allowBoundedRange = true,
        allowProgressive = allowProgressive && !protocol.needsRendererAudio,
    )

internal fun ContentHints.forCastSabr(): ContentHints =
    copy(wantVideo = false, playbackClientOverrideId = null, sabrFirst = true)
        .withStreamCapabilities(allowHls = false, allowSabr = true, allowBoundedRange = true)
