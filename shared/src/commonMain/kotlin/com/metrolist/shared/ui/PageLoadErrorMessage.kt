package com.metrolist.shared.ui

import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error_unknown
import com.metrolist.shared.generated.resources.page_load_failed_with_error
import com.metrolist.shared.generated.resources.youtube_request_failed
import com.metrolist.shared.generated.resources.youtube_request_failed_http
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.io.IOException
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

suspend fun Throwable.localizedPageLoadError(): String =
    getString(
        Res.string.page_load_failed_with_error,
        (this as? InnerTubeHttpException)?.status?.toString() ?: this::class.simpleName ?: getString(Res.string.error_unknown),
    )

internal suspend fun Throwable.localizedYouTubeRequestError(networkError: StringResource): String =
    when (this) {
        is InnerTubeHttpException -> getString(Res.string.youtube_request_failed_http, status.value)
        is IOException, is HttpRequestTimeoutException -> getString(networkError)
        else -> getString(Res.string.youtube_request_failed)
    }
