package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import com.metrolist.innertubex.sabr.SabrAudioStream
import com.metrolist.innertubex.sabr.SabrBootstrap
import com.metrolist.innertubex.sabr.SabrChunk
import com.metrolist.innertubex.sabr.SabrFailureKind
import com.metrolist.innertubex.sabr.SabrProtocolException
import com.metrolist.innertubex.sabr.SabrResponseDiagnostics
import com.metrolist.innertubex.sabr.SabrVideoStream
import io.ktor.client.HttpClient
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

@OptIn(ExperimentalSabrApi::class)
fun sabrAudioPlaybackChunks(
    httpClient: HttpClient,
    bootstrap: SabrBootstrap,
    playbackPositionMs: (() -> Long)?,
    initialPlayerTimeMs: Long,
    onResponse: ((SabrResponseDiagnostics) -> Unit)? = null,
    requestRetryDelay: suspend (Long) -> Unit = { delay(it) },
    logger: InnerTubeLogger = InnerTubeLogger.NONE,
    tokenSupplier: (suspend () -> ByteArray?)? = null,
    onAttestationPending: (() -> Unit)? = null,
    partialSegments: Boolean = false,
): Flow<SabrChunk> =
    sabrPlaybackChunks(
        bootstrap = bootstrap,
        tokenSupplier = tokenSupplier,
        onAttestationPending = onAttestationPending,
    ) { trackedSupplier ->
        SabrAudioStream(
            httpClient = httpClient,
            bootstrap = bootstrap,
            maxRequestsWithoutProgress = MAX_NO_PROGRESS_REQUESTS,
            playbackPositionMs = playbackPositionMs,
            onResponse = onResponse,
            requestRetryDelay = requestRetryDelay,
            initialPlayerTimeMs = initialPlayerTimeMs,
            logger = logger,
            tokenSupplier = trackedSupplier,
        ).chunks(partialSegments)
    }

@OptIn(ExperimentalSabrApi::class)
fun sabrVideoPlaybackChunks(
    httpClient: HttpClient,
    bootstrap: SabrBootstrap,
    playbackPositionMs: (() -> Long)?,
    initialPlayerTimeMs: Long,
    onResponse: ((SabrResponseDiagnostics) -> Unit)? = null,
    requestRetryDelay: suspend (Long) -> Unit = { delay(it) },
    logger: InnerTubeLogger = InnerTubeLogger.NONE,
    tokenSupplier: (suspend () -> ByteArray?)? = null,
    onAttestationPending: (() -> Unit)? = null,
    partialSegments: Boolean = false,
): Flow<SabrChunk> =
    sabrPlaybackChunks(
        bootstrap = bootstrap,
        tokenSupplier = tokenSupplier,
        onAttestationPending = onAttestationPending,
    ) { trackedSupplier ->
        SabrVideoStream(
            httpClient = httpClient,
            bootstrap = bootstrap,
            playbackPositionMs = playbackPositionMs,
            onResponse = onResponse,
            requestRetryDelay = requestRetryDelay,
            initialPlayerTimeMs = initialPlayerTimeMs,
            logger = logger,
            tokenSupplier = trackedSupplier,
        ).chunks(partialSegments)
    }

@OptIn(ExperimentalSabrApi::class)
private fun sabrPlaybackChunks(
    bootstrap: SabrBootstrap,
    tokenSupplier: (suspend () -> ByteArray?)?,
    onAttestationPending: (() -> Unit)?,
    openStream: (trackedSupplier: (suspend () -> ByteArray?)?) -> Flow<SabrChunk>,
): Flow<SabrChunk> =
    flow {
        val tokenAvailable = atomic(bootstrap.poToken?.isNotEmpty() == true)
        val trackedSupplier =
            tokenSupplier?.let { supplier ->
                suspend { supplier()?.also { if (it.isNotEmpty() && it.size <= 16 * 1024) tokenAvailable.value = true } }
            }
        emitAll(
            openStream(trackedSupplier)
                .catch { error ->
                    if (tokenAvailable.value && error is SabrProtocolException && error.kind == SabrFailureKind.ATTESTATION_REQUIRED) {
                        onAttestationPending?.invoke()
                    }
                    throw error
                },
        )
    }

// The first response can request a backoff before it supplies audio.
private const val MAX_NO_PROGRESS_REQUESTS = 2
