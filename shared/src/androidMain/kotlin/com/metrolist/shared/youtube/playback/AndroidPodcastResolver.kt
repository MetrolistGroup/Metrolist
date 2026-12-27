package com.metrolist.shared.youtube.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.YtConfigParser
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.PlayerResponse
import com.metrolist.shared.api.PLAYER_NEXT_RESPONSE_LIMIT
import com.metrolist.shared.api.YouTubePodcastEpisodeParser
import com.metrolist.shared.api.bodyLimited
import com.metrolist.shared.api.toPlaybackTrackingData
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.network.OfflineModeCallTracker
import com.metrolist.shared.network.isPublicAddress
import com.metrolist.shared.network.refuseInOfflineMode
import com.metrolist.shared.playback.ffmpeg.MediaRedirectInterceptor
import com.metrolist.shared.youtube.logging.YtLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import kotlin.time.Duration.Companion.seconds

// A publisher 403 should skip this profile without refreshing YouTube tokens or scheduling tokenless YouTube renewal.
private const val PUBLISHER_PROFILE = "PODCAST_RSS_nopo"

/** Only the Android player has a transport for publisher audio. Cast and downloads use the regular resolver. */
class AndroidPodcastResolver(
    private val delegate: StreamResolver,
    private val innerTube: InnerTube,
    private val configParser: YtConfigParser,
) : StreamResolver by delegate {
    override suspend fun resolve(
        videoId: String,
        hints: ContentHints,
        audioQuality: AudioQuality,
        sourceSong: SongItem?,
    ): PlaybackResource =
        resolveEpisode(videoId, hints, sourceSong, emptySet()) {
            delegate.resolve(videoId, hints, audioQuality, sourceSong)
        }

    override suspend fun resolveRemote(
        videoId: String,
        hints: ContentHints,
        audioQuality: AudioQuality,
        sourceSong: SongItem?,
        refresh: Boolean,
        excludedProfiles: Set<String>,
    ): PlaybackResource =
        resolveEpisode(videoId, hints, sourceSong, excludedProfiles) {
            delegate.resolveRemote(videoId, hints, audioQuality, sourceSong, refresh, excludedProfiles)
        }

    private suspend fun resolveEpisode(
        videoId: String,
        hints: ContentHints,
        song: SongItem?,
        excludedProfiles: Set<String>,
        regular: suspend () -> PlaybackResource,
    ): PlaybackResource {
        if (song == null || !song.isPodcast || song.id != videoId || song.isLocal || hints.isLive == true ||
            hints.isUploaded == true || hints.playbackClientOverrideId != null ||
            PUBLISHER_PROFILE in excludedProfiles || YouTubeClient.WEB_REMIX.clientName in excludedProfiles
        ) {
            return regular()
        }
        val session = innerTube.sessionSnapshot()
        if (!innerTube.hasSapCookieAuth(session)) return regular()

        // Ordinary episodes should not wait for a watch page, and RSS episodes should not wait for token retries.
        return supervisorScope {
            val normal = async { regular() }
            val publisher = async { publisherEpisode(song, session) }
            try {
                select {
                    normal.onJoin {
                        if (normal.isCancelled) publisher.await() ?: normal.await() else normal.await()
                    }
                    publisher.onAwait { it ?: normal.await() }
                }
            } finally {
                normal.cancel()
                publisher.cancel()
            }
        }
    }

    private suspend fun publisherEpisode(
        song: SongItem,
        session: InnerTube.SessionSnapshot,
    ): PlaybackResource? {
        val videoId = song.id
        val response =
            try {
                withTimeoutOrNull(5.seconds) {
                    val timestamp =
                        configParser.fetchConfig(videoId, useLoginCookies = true).signatureTimestamp ?: return@withTimeoutOrNull null
                    innerTube
                        .playerWithSessionBound(
                            client = YouTubeClient.WEB_REMIX,
                            videoId = videoId,
                            playlistId = null,
                            signatureTimestamp = timestamp,
                            poToken = null,
                            requestVisitorData = null,
                            requestSession = session,
                        ).bodyLimited<PlayerResponse>(PLAYER_NEXT_RESPONSE_LIMIT)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                YtLogger.w("Podcast", "Publisher lookup failed type=${failure::class.simpleName}")
                null
            } ?: return null

        val format = YouTubePodcastEpisodeParser.publisherAudio(response, videoId) ?: return null
        val url = format.url?.toHttpUrlOrNull()?.takeIf(::isPublisherUrl) ?: return null
        val identity = session.playbackSessionIdentityFingerprint()
        if (identity != innerTube.sessionSnapshot().playbackSessionIdentityFingerprint()) return null
        return PlaybackResource(
            videoId = videoId,
            url = url.toString(),
            headers = emptyMap(),
            loudnessDb = response.playerConfig?.audioConfig?.loudnessDb ?: format.loudnessDb,
            expiresAt = null,
            contentLengthBytes = format.contentLength?.takeIf { it > 0 },
            itag = format.itag.takeIf { it > 0 },
            mimeType = format.mimeType.substringBefore(';').trim(),
            bitrate = format.bitrate.takeIf { it > 0 },
            sampleRate = format.audioSampleRate,
            durationSeconds =
                response.videoDetails
                    ?.lengthSeconds
                    ?.toLongOrNull()
                    ?.takeIf { it > 0 } ?: song.duration,
            clientName = YouTubeClient.WEB_REMIX.clientName,
            profileId = PUBLISHER_PROFILE,
            requireBoundedRange = false,
            playbackTracking = response.toPlaybackTrackingData(generateClientPlaybackNonce()),
            playbackTrackingSessionFingerprint = identity,
        )
    }
}

private fun isPublisherUrl(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        '.' in url.host && ':' !in url.host && url.host.substringAfterLast('.').any { it.isLetter() }

// Resolve each redirect through the same public DNS filter, without YouTube cookies or request headers.
private val publisherClient by lazy {
    OkHttpClient
        .Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(hostname).also { addresses ->
                        if (addresses.any { !it.isPublicAddress() }) throw UnknownHostException("Non-public podcast host")
                    }
            },
        ).followRedirects(false)
        .refuseInOfflineMode()
        .eventListener(OfflineModeCallTracker())
        .addInterceptor(MediaRedirectInterceptor(::isPublisherUrl))
        .build()
}

val PlaybackResource.isPublisherPodcast: Boolean
    get() = profileId == PUBLISHER_PROFILE

@UnstableApi
fun PlaybackResource.publisherPodcastDataSource(): HttpDataSource.Factory? =
    if (isPublisherPodcast) OkHttpDataSource.Factory(publisherClient) else null
