package com.metrolist.shared.widget

import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.listening
import com.metrolist.shared.playback.PlaybackSnackbarEvents
import com.metrolist.shared.recognition.RecognitionResult
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private const val RECOGNITION_KEY = "MetrolistWidgetRecognition"
private const val ARTWORK_PREFIX = "recognized-"
private const val ARTWORK_SIZE = 300

// Decoded by RecognitionSnapshot in iosApp/MetrolistWidget/RecognizerWidget.swift.
@Serializable
private data class WidgetRecognitionSnapshot(
    val state: String,
    val title: String? = null,
    val artist: String? = null,
    val message: String? = null,
    val artwork: String? = null,
    val openUrl: String? = null,
    val palette: WidgetPalette,
    val updatedAtMs: Long,
)

/** Mirrors every recognition, from the widget or Siri, on the recognizer widget like Android does. */
object IosRecognitionWidget {
    // Called by IosRecognitionManager before it starts recording.
    fun listening() {
        write(
            WidgetRecognitionSnapshot(
                state = "listening",
                palette = widgetPalette(currentWidgetThemeSettings(), null),
                updatedAtMs = now(),
            ),
        )
    }

    // In-app feedback for a recognition the widget opened Metrolist for.
    fun showListening() {
        PlaybackSnackbarEvents.emit(Res.string.listening)
    }

    fun showResult(message: String) {
        if (message.isNotBlank()) PlaybackSnackbarEvents.emit(message)
    }

    internal suspend fun match(result: RecognitionResult) {
        val url = result.coverArtHqUrl ?: result.coverArtUrl
        val artwork =
            url?.let {
                IosWidgets.storeImage(widgetImageName(ARTWORK_PREFIX, it, ARTWORK_SIZE)) { widgetImageBytes(it, ARTWORK_SIZE) }
            }
        val seed = url?.let { widgetArtworkSeed(it) }
        write(
            WidgetRecognitionSnapshot(
                state = "match",
                title = result.title,
                artist = result.artist,
                artwork = artwork,
                openUrl = "metrolist://search?q=${"${result.title} ${result.artist}".encodeURLParameter()}",
                palette = widgetPalette(currentWidgetThemeSettings(), seed),
                updatedAtMs = now(),
            ),
        )
        IosWidgets.pruneImages(ARTWORK_PREFIX, setOfNotNull(artwork))
    }

    internal fun failure(
        message: String,
        noMatch: Boolean,
    ) {
        write(
            WidgetRecognitionSnapshot(
                state = if (noMatch) "noMatch" else "error",
                message = message.takeIf(String::isNotBlank),
                palette = widgetPalette(currentWidgetThemeSettings(), null),
                updatedAtMs = now(),
            ),
        )
    }

    private fun write(snapshot: WidgetRecognitionSnapshot) {
        IosWidgets.write(RECOGNITION_KEY, Json.encodeToString(snapshot))
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()
}
