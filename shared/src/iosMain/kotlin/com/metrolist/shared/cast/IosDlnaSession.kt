package com.metrolist.shared.cast

import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal class IosDlnaSession(
    private val scope: CoroutineScope,
    private val descriptorLocation: String,
) : CastSession {
    private val _state = MutableStateFlow(CastSessionState())
    override val state: StateFlow<CastSessionState> = _state.asStateFlow()
    private lateinit var descriptor: IosDlnaDescriptor
    private var pollingJob: Job? = null
    private var handoffSeekJob: Job? = null
    private var lastPoll: TimeMark? = null
    private var lastVolumePoll: TimeMark? = null

    @Volatile private var lastPlayingPositionMs: Long? = null

    @Volatile private var lastPlayingTrackUri: String? = null

    private val pollingLock = SynchronizedObject()
    private val seekLock = SynchronizedObject()
    private val seekGeneration = atomic(0L)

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
            this@IosDlnaSession.mediaGeneration = mediaGeneration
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
                    Logger.w("IosDlnaSession", "SetAVTransportURI rejected: ${error.message}")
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
                        Logger.w("IosDlnaSession", "Seek before Play rejected: ${error.message}")
                        false
                    }
            if (autoplay) {
                val handoffSeekGeneration = seekGeneration.value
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
            seekGeneration.value == expectedSeekGeneration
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
                "[IosDlnaSession] Renderer rejected the handoff seek; playing from the start",
                details = mapOf("error" to (error.message ?: error::class.simpleName)),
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
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.value != expectedSeekGeneration) {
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
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.value != expectedSeekGeneration) {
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
                    target?.takeIf { it > 0L }?.let { Triple(it, mediaGeneration, seekGeneration.value) }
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
                Logger.w("IosDlnaSession", "Volume control failed: ${it::class.simpleName}")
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
            val pollSeekGeneration = seekGeneration.value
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
            if (pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.value) return@synchronized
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
            if (pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.value) return@synchronized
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
    ): IosCastXml {
        val endpoint = validatedIosCastUrl(url)
        val envelope =
            """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${xmlEscape(
                serviceType,
            )}">$arguments</u:$action></s:Body></s:Envelope>"""
        val response =
            try {
                iosCastHttpRequest(
                    url = endpoint.toString(),
                    method = "POST",
                    headers =
                        mapOf(
                            "Content-Type" to "text/xml; charset=utf-8",
                            "SOAPACTION" to "\"$serviceType#$action\"",
                        ),
                    body = envelope.encodeToByteArray(),
                )
            } catch (error: Exception) {
                if (logFailure) {
                    PlaybackEventLog.error(PlaybackEventKind.NETWORK, "IosDlnaSession", "SOAP $action request failed", error)
                }
                throw error
            }
        if (response.status !in 200..299) {
            val error = IllegalStateException("SOAP $action failed with HTTP ${response.status}${iosUpnpErrorSummary(response.body)}")
            if (logFailure) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "IosDlnaSession", "SOAP $action request failed", error)
            }
            throw error
        }
        return try {
            parseIosCastXml(response.body)
        } catch (error: Exception) {
            if (logFailure) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "IosDlnaSession", "SOAP $action response could not be parsed", error)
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

private const val POLL_INTERVAL_MS = 1_000L
private const val IDLE_POLL_INTERVAL_MS = 5_000L
private const val VOLUME_POLL_INTERVAL_MS = 15_000L
private const val MAX_CONSECUTIVE_POLL_ERRORS = 5
private const val HANDOFF_SEEK_POLLS = 20
private const val HANDOFF_SEEK_POLL_MS = 250L
private const val HANDOFF_SEEK_TIMEOUT_MS = 5_000L
