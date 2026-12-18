package com.metrolist.android.recognition

import com.metrolist.shared.recognition.RecognitionResult
import com.metrolist.shared.recognition.RecognitionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

internal suspend fun completeRecognition(
    result: RecognitionResult,
    save: suspend () -> Unit,
    resolve: suspend () -> String?,
    updateVideoId: suspend (String) -> Unit,
    publish: (RecognitionStatus.Success) -> Unit,
    enrichmentScope: CoroutineScope,
): RecognitionStatus.Success {
    var success =
        RecognitionStatus.Success(
            result = result,
            isResolvingYoutubeMatch = result.youtubeVideoId == null,
        )
    try {
        save()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Timber.e(error, "Failed to save recognized song")
        success = success.copy(historySaved = false)
    }
    publish(success)
    if (result.youtubeVideoId == null) {
        enrichmentScope.launch {
            val videoId =
                try {
                    resolve()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Timber.w(error, "Failed to resolve recognized song playback")
                    null
                }
            if (videoId != null) {
                val enriched =
                    success.copy(
                        result = result.copy(youtubeVideoId = videoId),
                        isResolvingYoutubeMatch = false,
                    )
                publish(enriched)
                if (success.historySaved) {
                    try {
                        updateVideoId(videoId)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Timber.w(error, "Failed to update recognized song video ID in history")
                    }
                }
            } else {
                publish(success.copy(isResolvingYoutubeMatch = false))
            }
        }
    }
    return success
}
