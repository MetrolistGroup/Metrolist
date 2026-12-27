package com.metrolist.shared.ui

import androidx.compose.runtime.Composable
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error_unknown
import com.metrolist.shared.generated.resources.page_load_failed_with_error
import com.metrolist.shared.generated.resources.youtube_request_failed
import com.metrolist.shared.generated.resources.youtube_request_failed_http
import com.metrolist.shared.generated.resources.youtube_request_refused_http
import com.metrolist.shared.model.YouTubeRequestError
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.io.IOException
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

suspend fun Throwable.localizedPageLoadError(): String =
    getString(
        Res.string.page_load_failed_with_error,
        (this as? InnerTubeHttpException)?.status?.toString() ?: this::class.simpleName ?: getString(Res.string.error_unknown),
    )

internal fun Throwable.toYouTubeRequestError(): YouTubeRequestError =
    when (this) {
        is InnerTubeHttpException -> YouTubeRequestError.Http(status.value)
        is IOException, is HttpRequestTimeoutException -> YouTubeRequestError.Network
        else -> YouTubeRequestError.Unknown
    }

// Google blocks a network address with 403 or 429, but a 403 can also have other causes, so the message only suggests a block.
private val YouTubeRequestError.Http.messageResource: StringResource
    get() = if (status == 403 || status == 429) Res.string.youtube_request_refused_http else Res.string.youtube_request_failed_http

/** Pass the composition's [environment], because the system one ignores the app language chosen on iOS. */
suspend fun YouTubeRequestError.requestErrorMessage(
    networkError: StringResource,
    environment: ResourceEnvironment,
): String =
    when (this) {
        is YouTubeRequestError.Http -> getString(environment, messageResource, status)
        YouTubeRequestError.Network -> getString(environment, networkError)
        YouTubeRequestError.Unknown -> getString(environment, Res.string.youtube_request_failed)
    }

@Composable
fun YouTubeRequestError.localizedYouTubeRequestError(networkError: StringResource): String =
    when (this) {
        is YouTubeRequestError.Http -> stringResource(messageResource, status)
        YouTubeRequestError.Network -> stringResource(networkError)
        YouTubeRequestError.Unknown -> stringResource(Res.string.youtube_request_failed)
    }
