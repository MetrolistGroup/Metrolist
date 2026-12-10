package com.metrolist.shared.cast

import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.SAXException
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal data class DlnaDescriptor(
    val id: String,
    val name: String,
    val avTransportType: String,
    val avTransportUrl: String,
    val renderingControlType: String?,
    val renderingControlUrl: String?,
    val isSonos: Boolean = false,
)

internal suspend fun fetchDlnaDescriptor(location: String): DlnaDescriptor =
    withContext(Dispatchers.IO) {
        val locationUri = validatedLocalHttpUri(location)
        val response = localHttpRequest(locationUri, "GET")
        check(response.status in 200..299) { "DLNA descriptor fetch failed with HTTP ${response.status}" }
        val document = parseXml(response.body)
        val device = document.elements("device").firstOrNull() ?: error("Missing DLNA device")
        val isSonos = device.text("manufacturer")?.contains("Sonos", ignoreCase = true) == true
        // Sonos friendlyName is "<ip> - <model> - RINCON_…"; roomName is what users recognize.
        val name =
            device.text("roomName")?.trim()?.takeIf { isSonos && it.isNotEmpty() }
                ?: device.text("friendlyName")?.trim()?.takeIf(String::isNotEmpty)
                ?: error("Missing DLNA name")
        val id = device.text("UDN")?.trim()?.takeIf(String::isNotEmpty) ?: locationUri.toString()
        val services = document.elements("service")
        val avTransport =
            services.firstOrNull { it.text("serviceType")?.contains(":AVTransport:") == true }
                ?: error("Missing AVTransport service")
        val renderingControl = services.firstOrNull { it.text("serviceType")?.contains(":RenderingControl:") == true }
        val avTransportType = requireNotNull(avTransport.text("serviceType"))
        val avTransportUrl = resolveLocalControlUrl(locationUri, requireNotNull(avTransport.text("controlURL")))
        val renderingType = renderingControl?.text("serviceType")
        val renderingUrl = renderingControl?.text("controlURL")?.let { resolveLocalControlUrl(locationUri, it) }
        DlnaDescriptor(id, name, avTransportType, avTransportUrl, renderingType, renderingUrl, isSonos)
    }

internal class DlnaSession(
    private val scope: CoroutineScope,
    private val descriptorLocation: String,
) : CastSession {
    private val _state = MutableStateFlow(CastSessionState())
    override val state: StateFlow<CastSessionState> = _state.asStateFlow()
    private lateinit var descriptor: DlnaDescriptor
    private var pollingJob: Job? = null
    private var handoffSeekJob: Job? = null
    private var lastPoll: TimeMark? = null
    private var lastVolumePoll: TimeMark? = null

    @Volatile private var lastPlayingPositionMs: Long? = null

    @Volatile private var lastPlayingTrackUri: String? = null

    private val pollingLock = Any()
    private val seekLock = Any()
    private val seekGeneration = AtomicLong(0L)

    private var restartPending = false

    @Volatile private var pendingStartSeekMs: Long? = null

    @Volatile private var stopRequested = false

    @Volatile
    private var mediaGeneration = 0L

    @Volatile
    private var closed = false

    override suspend fun load(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        mediaGeneration: Long,
    ) = withContext(Dispatchers.IO) {
        check(!closed)
        handoffSeekJob?.cancel()
        handoffSeekJob = null
        synchronized(pollingLock) { pollingJob.also { pollingJob = null } }?.cancelAndJoin()
        try {
            this@DlnaSession.mediaGeneration = mediaGeneration
            seekGeneration.incrementAndGet()
            restartPending = false
            pendingStartSeekMs = null
            if (::descriptor.isInitialized) {
                val _ = runCatching { stop() }
            } else {
                descriptor = fetchDlnaDescriptor(descriptorLocation)
            }
            lastPoll = null
            lastVolumePoll = null
            lastPlayingPositionMs = null
            lastPlayingTrackUri = null
            stopRequested = false
            // Some renderers reject full DIDL-Lite; retry with the fields every renderer accepts, then without metadata.
            val metadataCandidates = listOf(dlnaTrackMetadata(mediaUrl, media), dlnaTrackMetadata(mediaUrl, media, minimal = true), "")
            var setUriFailure: Exception? = null
            for (didl in metadataCandidates) {
                try {
                    soap(
                        descriptor.avTransportUrl,
                        descriptor.avTransportType,
                        "SetAVTransportURI",
                        "<InstanceID>0</InstanceID><CurrentURI>${xmlEscape(
                            mediaUrl,
                        )}</CurrentURI><CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>",
                        logFailure = false,
                    )
                    setUriFailure = null
                    break
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    setUriFailure = error
                    Logger.w("DlnaSession", "SetAVTransportURI rejected: ${error.message}")
                }
            }
            setUriFailure?.let { throw it }
            normalizeSonosPlayMode()
            // Samsung and many other renderers reject Seek while STOPPED (UPnP 701), so retry it once playback starts.
            var startPositionMs = positionMs
            val seekedBeforePlay =
                positionMs <= 0L ||
                    try {
                        seekTo(positionMs)
                        true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Logger.w("DlnaSession", "Seek before Play rejected: ${error.message}")
                        false
                    }
            if (autoplay) {
                val handoffSeekGeneration = seekGeneration.get()
                play()
                if (!seekedBeforePlay && !seekAfterPlaybackStarts(positionMs, mediaGeneration, handoffSeekGeneration)) {
                    startPositionMs = 0L
                }
            } else if (!seekedBeforePlay) {
                pendingStartSeekMs = positionMs
            }
            _state.value =
                CastSessionState(
                    connected = true,
                    isPlaying = autoplay,
                    isBuffering = autoplay,
                    positionMs = startPositionMs,
                    durationMs = media.durationMs,
                    volume = readVolume(logFailure = false) ?: _state.value.volume,
                    mediaGeneration = mediaGeneration,
                )
            lastVolumePoll = TimeSource.Monotonic.markNow()
        } finally {
            // Restart polling if an abandoned replacement left the session connected.
            ensurePolling()
        }
    }

    private fun ensurePolling() {
        synchronized(pollingLock) {
            if (closed || pollingJob?.isActive == true || !::descriptor.isInitialized) return
            pollingJob =
                scope.launch(Dispatchers.IO) {
                    var consecutiveErrors = 0
                    while (isActive && !closed) {
                        delay((if (_state.value.isPlaying) POLL_INTERVAL_MS else IDLE_POLL_INTERVAL_MS).milliseconds)
                        val ok = runCatching { pollState() }.isSuccess
                        if (ok) {
                            consecutiveErrors = 0
                        } else {
                            consecutiveErrors++
                            if (consecutiveErrors >= MAX_CONSECUTIVE_POLL_ERRORS) {
                                close()
                            }
                        }
                    }
                }
        }
    }

    private suspend fun seekAfterPlaybackStarts(
        positionMs: Long,
        expectedMediaGeneration: Long,
        expectedSeekGeneration: Long,
    ): Boolean {
        val startedAt = TimeSource.Monotonic.markNow()
        var polls = 0
        while (
            polls++ < HANDOFF_SEEK_POLLS &&
            startedAt.elapsedNow().inWholeMilliseconds < HANDOFF_SEEK_TIMEOUT_MS &&
            !closed &&
            !stopRequested &&
            mediaGeneration == expectedMediaGeneration &&
            seekGeneration.get() == expectedSeekGeneration
        ) {
            val transportState =
                runCatching {
                    soap(
                        descriptor.avTransportUrl,
                        descriptor.avTransportType,
                        "GetTransportInfo",
                        "<InstanceID>0</InstanceID>",
                        logFailure = false,
                    ).text("CurrentTransportState")
                }.getOrNull()
            if (transportState == "PLAYING" || transportState == "PAUSED_PLAYBACK") break
            delay(HANDOFF_SEEK_POLL_MS.milliseconds)
        }
        return try {
            sendHandoffSeek(positionMs, expectedMediaGeneration, expectedSeekGeneration)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Playing from the start beats tearing down the session the user just started.
            PlaybackEventLog.warn(
                PlaybackEventKind.NETWORK,
                "[DlnaSession] Renderer rejected the handoff seek; playing from the start",
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName)),
            )
            false
        }
    }

    private fun sendHandoffSeek(
        positionMs: Long,
        expectedMediaGeneration: Long,
        expectedSeekGeneration: Long,
    ): Boolean =
        synchronized(seekLock) {
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.get() != expectedSeekGeneration) {
                return false
            }
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "Seek",
                "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
                logFailure = false,
            )
            seekGeneration.incrementAndGet()
            restartPending = false
            pendingStartSeekMs = null
            lastPlayingPositionMs = null
            lastPlayingTrackUri = null
            true
        }

    private fun scheduleDeferredHandoffSeek(
        positionMs: Long,
        expectedMediaGeneration: Long,
        expectedSeekGeneration: Long,
    ) {
        synchronized(seekLock) {
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.get() != expectedSeekGeneration) {
                return
            }
            handoffSeekJob?.cancel()
            handoffSeekJob =
                scope.launch(Dispatchers.IO) {
                    seekAfterPlaybackStarts(positionMs, expectedMediaGeneration, expectedSeekGeneration)
                }
        }
    }

    override suspend fun play() =
        withContext(Dispatchers.IO) {
            stopRequested = false
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "Play",
                "<InstanceID>0</InstanceID><Speed>1</Speed>",
                logFailure = false,
            )
            val deferredSeek =
                synchronized(seekLock) {
                    val target = pendingStartSeekMs
                    pendingStartSeekMs = null
                    target?.takeIf { it > 0L }?.let { Triple(it, mediaGeneration, seekGeneration.get()) }
                }
            if (deferredSeek != null) {
                val (targetMs, generation, expectedSeekGeneration) = deferredSeek
                // Try immediately while Play is warm; if the renderer is still transitioning, finish off the manager lock.
                val applied =
                    try {
                        sendHandoffSeek(targetMs, generation, expectedSeekGeneration)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        false
                    }
                if (!applied) scheduleDeferredHandoffSeek(targetMs, generation, expectedSeekGeneration)
            }
            Unit
        }

    override suspend fun pause() =
        withContext(Dispatchers.IO) {
            soap(descriptor.avTransportUrl, descriptor.avTransportType, "Pause", "<InstanceID>0</InstanceID>", logFailure = false)
            Unit
        }

    override suspend fun seekTo(positionMs: Long) =
        withContext(Dispatchers.IO) {
            synchronized(seekLock) {
                seekGeneration.incrementAndGet()
                restartPending = false
                pendingStartSeekMs = null
                handoffSeekJob?.cancel()
                handoffSeekJob = null
                lastPlayingPositionMs = null
                lastPlayingTrackUri = null
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "Seek",
                    "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
                    logFailure = false,
                )
            }
            Unit
        }

    override suspend fun setVolume(volume: Float) =
        withContext(Dispatchers.IO) {
            val controlUrl = descriptor.renderingControlUrl ?: return@withContext
            val controlType = descriptor.renderingControlType ?: return@withContext
            val requestedVolume = dlnaVolumePercent(volume)
            runCatching {
                soap(
                    controlUrl,
                    controlType,
                    "SetVolume",
                    "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$requestedVolume</DesiredVolume>",
                )
            }.onSuccess {
                synchronized(seekLock) {
                    val actualVolume = readVolume(logFailure = false) ?: requestedVolume / 100f
                    _state.value = _state.value.copy(volume = actualVolume)
                    lastVolumePoll = TimeSource.Monotonic.markNow()
                }
            }.onFailure {
                Logger.w("DlnaSession", "Volume control failed: ${it::class.simpleName}")
            }
            Unit
        }

    override suspend fun stop() =
        withContext(Dispatchers.IO) {
            stopRequested = true
            pendingStartSeekMs = null
            seekGeneration.incrementAndGet()
            handoffSeekJob?.cancel()
            handoffSeekJob = null
            soap(descriptor.avTransportUrl, descriptor.avTransportType, "Stop", "<InstanceID>0</InstanceID>", logFailure = false)
            Unit
        }

    private fun pollState() =
        synchronized(seekLock) {
            val pollIntervalMs = lastPoll?.elapsedNow()?.inWholeMilliseconds?.coerceAtLeast(POLL_INTERVAL_MS) ?: POLL_INTERVAL_MS
            lastPoll = TimeSource.Monotonic.markNow()
            val pollGeneration = mediaGeneration
            val pollSeekGeneration = seekGeneration.get()
            val position =
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "GetPositionInfo",
                    "<InstanceID>0</InstanceID>",
                )
            val transport =
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "GetTransportInfo",
                    "<InstanceID>0</InstanceID>",
                )
            if (pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.get()) return@synchronized
            val current = _state.value
            val transportState = transport.text("CurrentTransportState")
            val transportStatus = transport.text("CurrentTransportStatus")
            val reportedPositionMs = position.text("RelTime")?.let(::parseDlnaTime)
            val externalStartSeekMs =
                if (transportState == "PLAYING" && !stopRequested) {
                    pendingStartSeekMs.also { pendingStartSeekMs = null }
                } else {
                    null
                }
            if (externalStartSeekMs != null && externalStartSeekMs > 0L) {
                scheduleDeferredHandoffSeek(externalStartSeekMs, pollGeneration, pollSeekGeneration)
            }
            // Keep unapplied handoff seek targets out of observed progress so completion checks only see renderer position.
            val observedPositionMs = reportedPositionMs ?: lastPlayingPositionMs ?: 0L
            val positionMs =
                when {
                    externalStartSeekMs != null && externalStartSeekMs > 0L -> externalStartSeekMs
                    transportState == "STOPPED" && !stopRequested && pendingStartSeekMs != null -> pendingStartSeekMs ?: current.positionMs
                    else -> reportedPositionMs ?: current.positionMs
                }
            val durationMs = position.text("TrackDuration")?.let(::parseDlnaTime)?.takeIf { it > 0L } ?: current.durationMs
            val trackUri = position.text("TrackURI")
            val transportOk = transportStatus.equals("OK", ignoreCase = true)
            val volume =
                if (lastVolumePoll?.elapsedNow()?.inWholeMilliseconds?.let { it >= VOLUME_POLL_INTERVAL_MS } != false) {
                    lastVolumePoll = TimeSource.Monotonic.markNow()
                    readVolume(logFailure = false) ?: current.volume
                } else {
                    current.volume
                }
            val isPlaying = transportState == "PLAYING" || transportState == "TRANSITIONING"
            val isBuffering = transportState == "TRANSITIONING"
            normalizeSonosPlayMode()
            if (pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.get()) return@synchronized
            if (!trackUri.isNullOrEmpty() && lastPlayingTrackUri != null && trackUri != lastPlayingTrackUri) {
                restartPending = false
                lastPlayingPositionMs = null
                lastPlayingTrackUri = trackUri
            }
            val wasPlaying = current.isPlaying && lastPlayingPositionMs != null
            val restarted =
                descriptor.isSonos &&
                    (
                        restartPending ||
                            castPlaybackRestartedNearDuration(
                                wasPlaying = wasPlaying,
                                isPlaying = transportState == "PLAYING",
                                sameMedia = trackUri != null && trackUri == lastPlayingTrackUri,
                                positionMs = observedPositionMs,
                                durationMs = durationMs,
                                lastPlayingPositionMs = lastPlayingPositionMs ?: observedPositionMs,
                                pollIntervalMs = pollIntervalMs,
                            )
                    )
            if (restarted) {
                restartPending = true
                val _ =
                    runCatching {
                        soap(
                            descriptor.avTransportUrl,
                            descriptor.avTransportType,
                            "Stop",
                            "<InstanceID>0</InstanceID>",
                            logFailure = false,
                        )
                    }.getOrThrow()
                restartPending = false
                lastPlayingPositionMs = null
                lastPlayingTrackUri = null
            } else if (transportState == "PLAYING" && externalStartSeekMs == null) {
                lastPlayingPositionMs = observedPositionMs
                lastPlayingTrackUri = trackUri
            }
            val endedWithoutDuration =
                durationMs <= 0L && wasPlaying && transportState == "STOPPED" &&
                    (lastPlayingPositionMs ?: 0L) > 0L && transportOk
            _state.value =
                CastSessionState(
                    connected = true,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    volume = volume,
                    hasEnded =
                        !stopRequested && (
                            (current.hasEnded && transportState == "STOPPED") ||
                                castPlaybackEndedNearDuration(
                                    current.isPlaying,
                                    transportState == "STOPPED",
                                    observedPositionMs,
                                    durationMs,
                                    lastPlayingPositionMs = lastPlayingPositionMs ?: observedPositionMs,
                                    pollIntervalMs = pollIntervalMs,
                                ) || endedWithoutDuration || restarted
                        ),
                    mediaGeneration = pollGeneration,
                )
        }

    private fun normalizeSonosPlayMode() {
        if (!descriptor.isSonos) return
        val mode =
            runCatching {
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "GetTransportSettings",
                    "<InstanceID>0</InstanceID>",
                    logFailure = false,
                ).text("PlayMode")
            }.getOrNull() ?: return
        if (mode == "NORMAL") return
        val _ =
            runCatching {
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "SetPlayMode",
                    "<InstanceID>0</InstanceID><NewPlayMode>NORMAL</NewPlayMode>",
                    logFailure = false,
                )
            }
    }

    private fun readVolume(logFailure: Boolean = true): Float? {
        val url = descriptor.renderingControlUrl ?: return null
        val type = descriptor.renderingControlType ?: return null
        return runCatching {
            soap(url, type, "GetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel>", logFailure = logFailure)
                .text("CurrentVolume")
                ?.toFloatOrNull()
                ?.div(100f)
                ?.coerceIn(0f, 1f)
        }.getOrNull()
    }

    private fun soap(
        url: String,
        serviceType: String,
        action: String,
        arguments: String,
        logFailure: Boolean = true,
    ): Document {
        val endpoint = validatedLocalHttpUri(url)
        val envelope =
            """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${xmlEscape(
                serviceType,
            )}">$arguments</u:$action></s:Body></s:Envelope>"""
        val response =
            try {
                localHttpRequest(
                    uri = endpoint,
                    method = "POST",
                    headers =
                        mapOf(
                            "Content-Type" to "text/xml; charset=utf-8",
                            "SOAPACTION" to "\"$serviceType#$action\"",
                        ),
                    body = envelope.toByteArray(Charsets.UTF_8),
                )
            } catch (error: Exception) {
                if (logFailure) {
                    PlaybackEventLog.error(PlaybackEventKind.NETWORK, "DlnaSession", "SOAP $action request failed", error)
                }
                throw error
            }
        if (response.status !in 200..299) {
            val error = IllegalStateException("SOAP $action failed with HTTP ${response.status}${upnpErrorSummary(response.body)}")
            if (logFailure) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "DlnaSession", "SOAP $action request failed", error)
            }
            throw error
        }
        return try {
            parseXml(response.body)
        } catch (error: Exception) {
            if (logFailure) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "DlnaSession", "SOAP $action response could not be parsed", error)
            }
            throw error
        }
    }

    override fun close() {
        val jobToCancel =
            synchronized(pollingLock) {
                if (closed) return
                closed = true
                pollingJob.also { pollingJob = null }
            }
        handoffSeekJob?.cancel()
        jobToCancel?.cancel()
        _state.value = CastSessionState(mediaGeneration = mediaGeneration)
    }
}

internal fun dlnaTrackMetadata(
    mediaUrl: String,
    media: CastMedia,
    minimal: Boolean = false,
): String {
    val mimeType = requireNotNull(media.resource.mimeType).substringBefore(';').trim()
    // Sonos never ends a track with an explicit zero duration, so omit unknown durations.
    val durationAttribute = if (media.durationMs > 0L && !minimal) " duration=\"${formatDlnaTime(media.durationMs)}\"" else ""
    val sizeAttribute =
        media.resource.contentLengthBytes
            ?.takeIf { it > 0L && !minimal }
            ?.let { " size=\"$it\"" }
            .orEmpty()
    val features = if (minimal) "*" else DLNA_CONTENT_FEATURES
    return buildString {
        append("""<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" """)
        append("""xmlns:dc="http://purl.org/dc/elements/1.1/" """)
        append("""xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="0" restricted="1">""")
        append("<dc:title>${xmlEscape(media.title)}</dc:title>")
        append("<upnp:class>object.item.audioItem.musicTrack</upnp:class>")
        if (!minimal) appendOptionalTrackMetadata(media)
        append("""<res protocolInfo="http-get:*:${xmlEscape(mimeType)}:$features"$sizeAttribute$durationAttribute>""")
        append("${xmlEscape(mediaUrl)}</res></item></DIDL-Lite>")
    }
}

private fun StringBuilder.appendOptionalTrackMetadata(media: CastMedia) {
    media.artist?.takeIf(String::isNotBlank)?.let {
        append("<upnp:artist>${xmlEscape(it)}</upnp:artist>")
    }
    media.album?.takeIf(String::isNotBlank)?.let {
        append("<upnp:album>${xmlEscape(it)}</upnp:album>")
    }
    media.artworkUrl?.takeIf(String::isNotBlank)?.let {
        append("<upnp:albumArtURI>${xmlEscape(it)}</upnp:albumArtURI>")
    }
}

/** UPnP faults carry the reason (e.g. 701 "Transition not available") in the SOAP body, not the HTTP status. */
private fun upnpErrorSummary(body: ByteArray): String {
    val document = runCatching { parseXml(body) }.getOrNull() ?: return ""
    val code = document.text("errorCode")?.trim()?.takeIf(String::isNotEmpty) ?: return ""
    val description =
        document
            .text("errorDescription")
            ?.trim()
            ?.take(120)
            ?.takeIf(String::isNotEmpty)
    return " (UPnP $code${description?.let { " $it" }.orEmpty()})"
}

internal fun formatDlnaTime(positionMs: Long): String {
    val totalSeconds = positionMs.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = totalSeconds % 3600L / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
}

internal fun parseDlnaTime(value: String): Long? {
    val parts = value.trim().split(':')
    if (parts.size != 3) return null
    val hours = parts[0].toLongOrNull() ?: return null
    val minutes = parts[1].toLongOrNull()?.takeIf { it in 0..59 } ?: return null
    val seconds = parts[2].substringBefore('.').toLongOrNull()?.takeIf { it in 0..59 } ?: return null
    return (hours * 3600L + minutes * 60L + seconds) * 1000L
}

private fun validatedLocalHttpUri(value: String): URI {
    val uri = URI(value)
    require(uri.scheme.equals("http", true))
    require(uri.userInfo == null && uri.host != null)
    require(InetAddress.getAllByName(uri.host).all(::isLocalNetworkAddress))
    return uri
}

private fun resolveLocalControlUrl(
    base: URI,
    controlUrl: String,
): String = validatedLocalHttpUri(base.resolve(controlUrl.trim()).toString()).toString()

internal fun isLocalNetworkAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress) return true
    val bytes = address.address
    return address is Inet6Address && bytes.isNotEmpty() && (bytes[0].toInt() and 0xfe) == 0xfc
}

private data class LocalHttpResponse(
    val status: Int,
    val body: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as LocalHttpResponse

        if (status != other.status) return false
        if (!body.contentEquals(other.body)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = status
        result = 31 * result + body.contentHashCode()
        return result
    }
}

private fun localHttpRequest(
    uri: URI,
    method: String,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray = ByteArray(0),
): LocalHttpResponse {
    val address =
        InetAddress
            .getAllByName(uri.host)
            .sortedBy { if (it is Inet4Address) 0 else 1 }
            .firstOrNull(::isLocalNetworkAddress)
            ?: error("Invalid local address for host=${uri.host}")
    val port = uri.port.takeIf { it >= 0 } ?: 80
    val target =
        buildString {
            append(uri.rawPath?.takeIf(String::isNotEmpty) ?: "/")
            uri.rawQuery?.let { append('?').append(it) }
        }
    // URI.host keeps the brackets around IPv6 literals.
    val bareHost = uri.host.removeSurrounding("[", "]")
    val host = if (bareHost.contains(':')) "[$bareHost]" else bareHost
    return Socket().use { socket ->
        socket.connect(InetSocketAddress(address, port), HTTP_TIMEOUT_MS)
        socket.soTimeout = HTTP_TIMEOUT_MS
        val output = BufferedOutputStream(socket.getOutputStream())
        output.write(
            buildString {
                append("$method $target HTTP/1.1\r\n")
                append(if (port == 80) "Host: $host\r\n" else "Host: $host:$port\r\n")
                append("Connection: close\r\n")
                headers.forEach { (name, value) -> append("$name: $value\r\n") }
                if (body.isNotEmpty()) append("Content-Length: ${body.size}\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII),
        )
        output.write(body)
        output.flush()

        val input = BufferedInputStream(socket.getInputStream())
        var status: Int
        val responseHeaders = linkedMapOf<String, String>()
        var headerBytes = 0
        // Skip interim 1xx responses such as 100 Continue.
        do {
            val statusLine = readHttpLine(input) ?: error("Missing HTTP status")
            status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: error("Invalid HTTP status")
            responseHeaders.clear()
            headerBytes += statusLine.length
            while (true) {
                val line = readHttpLine(input) ?: error("Incomplete HTTP headers")
                headerBytes += line.length
                require(headerBytes <= MAX_HTTP_HEADER_BYTES)
                if (line.isEmpty()) break
                val separator = line.indexOf(':')
                if (separator > 0) responseHeaders[line.substring(0, separator).trim().lowercase()] = line.substring(separator + 1).trim()
            }
        } while (status in 100..199)
        val responseBody =
            if (responseHeaders["transfer-encoding"]?.contains("chunked", true) == true) {
                readChunkedBody(input)
            } else {
                val length = responseHeaders["content-length"]?.toIntOrNull()
                if (length != null) {
                    require(length in 0..MAX_XML_BYTES)
                    input.readUpTo(length).also { require(it.size == length) }
                } else {
                    readUntilEof(input)
                }
            }
        LocalHttpResponse(status, responseBody)
    }
}

private fun readChunkedBody(input: BufferedInputStream): ByteArray {
    val output = ByteArrayOutputStream()
    while (true) {
        val size = readHttpLine(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: error("Invalid chunk")
        if (size == 0) {
            while (true) {
                if (readHttpLine(input).isNullOrEmpty()) break
            }
            return output.toByteArray()
        }
        require(size > 0 && output.size() + size <= MAX_XML_BYTES)
        val chunk = input.readUpTo(size)
        require(chunk.size == size)
        output.write(chunk)
        require(readHttpLine(input)?.isEmpty() == true)
    }
}

private fun readUntilEof(input: BufferedInputStream): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return output.toByteArray()
        require(output.size() + count <= MAX_XML_BYTES)
        output.write(buffer, 0, count)
    }
}

private fun readHttpLine(input: BufferedInputStream): String? {
    val output = ByteArrayOutputStream()
    while (output.size() <= MAX_HTTP_LINE_BYTES) {
        val value = input.read()
        if (value < 0) return null
        if (value == '\n'.code) {
            val bytes = output.toByteArray()
            val length = if (bytes.lastOrNull() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
            return bytes.copyOf(length).toString(Charsets.US_ASCII)
        }
        output.write(value)
    }
    error("HTTP line too long")
}

internal expect fun disallowDlnaDoctype(
    factory: DocumentBuilderFactory,
    bytes: ByteArray,
)

private fun parseXml(bytes: ByteArray): Document {
    require(!bytes.toString(Charsets.UTF_8).contains("<!DOCTYPE", ignoreCase = true))
    val factory = DocumentBuilderFactory.newInstance()
    // XInclude is off by default; Android's factory throws on setXIncludeAware, even when disabling it.
    factory.isNamespaceAware = true
    factory.isExpandEntityReferences = false
    disallowDlnaDoctype(factory, bytes)
    return factory
        .newDocumentBuilder()
        .apply {
            setEntityResolver { _, _ -> throw SAXException("External entities are not allowed") }
        }.parse(ByteArrayInputStream(bytes))
}

private fun Document.elements(localName: String): List<Element> {
    val namespaced = getElementsByTagNameNS("*", localName)
    val nodes = if (namespaced.length > 0) namespaced else getElementsByTagName(localName)
    return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
}

private fun Element.text(localName: String): String? {
    val namespaced = getElementsByTagNameNS("*", localName)
    val nodes = if (namespaced.length > 0) namespaced else getElementsByTagName(localName)
    return nodes.item(0)?.textContent
}

private fun Document.text(localName: String): String? = elements(localName).firstOrNull()?.textContent

private fun xmlEscape(value: String): String =
    buildString(value.length) {
        value.codePoints().forEach {
            when (it) {
                '&'.code -> append("&amp;")
                '<'.code -> append("&lt;")
                '>'.code -> append("&gt;")
                '"'.code -> append("&quot;")
                '\''.code -> append("&apos;")
                0x9, 0xA, 0xD, in 0x20..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF -> appendCodePoint(it)
            }
        }
    }

private const val MAX_XML_BYTES = 1_048_576
private const val MAX_HTTP_HEADER_BYTES = 32_768
private const val MAX_HTTP_LINE_BYTES = 8_192
private const val HTTP_TIMEOUT_MS = 8_000
private const val POLL_INTERVAL_MS = 1_000L
private const val IDLE_POLL_INTERVAL_MS = 5_000L
private const val VOLUME_POLL_INTERVAL_MS = 15_000L
private const val MAX_CONSECUTIVE_POLL_ERRORS = 5
private const val HANDOFF_SEEK_POLLS = 20
private const val HANDOFF_SEEK_POLL_MS = 250L
private const val HANDOFF_SEEK_TIMEOUT_MS = 5_000L

internal data class SonosZone(
    val coordinatorId: String,
    val name: String,
    val location: String,
)

/**
 * Lists each visible Sonos group once, at its coordinator. Every grouped, bonded or satellite speaker answers SSDP,
 * but only the coordinator accepts transport commands; the others fail with UPnP error 800.
 */
internal fun parseSonosZoneGroups(zoneGroupState: String): List<SonosZone> =
    parseXml(zoneGroupState.toByteArray(Charsets.UTF_8)).elements("ZoneGroup").mapNotNull { group ->
        val coordinator = group.getAttribute("Coordinator").takeIf(String::isNotEmpty) ?: return@mapNotNull null
        val members = group.childElements("ZoneGroupMember")
        val leader = members.firstOrNull { it.getAttribute("UUID") == coordinator } ?: return@mapNotNull null
        if (leader.getAttribute("Invisible") == "1") return@mapNotNull null
        val names =
            members
                .filter { it.getAttribute("Invisible") != "1" }
                .map { it.getAttribute("ZoneName").trim() }
                .filter(String::isNotEmpty)
                .distinct()
        SonosZone("uuid:$coordinator", names.joinToString(" + ").ifEmpty { coordinator }, leader.getAttribute("Location"))
    }

/** Replaces discovered Sonos speakers with their group coordinators, or returns null when the topology is unavailable. */
internal suspend fun sonosGroupDevices(speakers: List<CastDevice>): List<CastDevice>? =
    withContext(Dispatchers.IO) {
        speakers.firstNotNullOfOrNull { speaker ->
            runCatching {
                val location = validatedLocalHttpUri(checkNotNull(speaker.endpoint))
                val control = validatedLocalHttpUri(location.resolve(SONOS_TOPOLOGY_CONTROL_PATH).toString())
                val response =
                    localHttpRequest(
                        uri = control,
                        method = "POST",
                        headers =
                            mapOf(
                                "Content-Type" to "text/xml; charset=utf-8",
                                "SOAPACTION" to "\"$SONOS_TOPOLOGY_SERVICE#GetZoneGroupState\"",
                            ),
                        body = SONOS_TOPOLOGY_REQUEST.toByteArray(Charsets.UTF_8),
                    )
                check(response.status in 200..299) { "Sonos topology request failed with HTTP ${response.status}" }
                val state = parseXml(response.body).text("ZoneGroupState") ?: error("Missing ZoneGroupState")
                parseSonosZoneGroups(state).mapNotNull { zone ->
                    runCatching {
                        val uri = validatedLocalHttpUri(zone.location)
                        CastDevice(
                            id = "dlna:${zone.coordinatorId}",
                            name = zone.name,
                            protocol = CastProtocol.SONOS,
                            host = uri.host,
                            port = uri.port.takeIf { it >= 0 } ?: 80,
                            endpoint = zone.location,
                        )
                    }.getOrNull()
                }
            }.getOrNull()
        }
    }

private fun Element.childElements(localName: String): List<Element> {
    val namespaced = getElementsByTagNameNS("*", localName)
    val nodes = if (namespaced.length > 0) namespaced else getElementsByTagName(localName)
    return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
}

private const val SONOS_TOPOLOGY_CONTROL_PATH = "/ZoneGroupTopology/Control"
private const val SONOS_TOPOLOGY_SERVICE = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
private const val SONOS_TOPOLOGY_REQUEST =
    """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
        """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:GetZoneGroupState """ +
        """xmlns:u="$SONOS_TOPOLOGY_SERVICE"></u:GetZoneGroupState></s:Body></s:Envelope>"""
