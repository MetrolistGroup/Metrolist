package com.metrolist.shared.youtube.playback

import com.metrolist.shared.network.HttpFailureLog
import com.metrolist.shared.network.OfflineModeGuard
import com.metrolist.shared.network.sharedHttpTransportHandlesFailures
import io.ktor.client.HttpClient

/** Shares the engine of [client] without its cookies, and pauses with the rest of the extraction after a rate limit. */
internal fun pageAttestationHttpClient(client: HttpClient): HttpClient =
    HttpClient(client.engine) {
        install(OfflineModeGuard)
        install(HttpFailureLog) { transportHandledByEngine = sharedHttpTransportHandlesFailures }
        install(ExtractionHttpCooldown)
        expectSuccess = false
        followRedirects = false
    }
