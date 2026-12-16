package com.metrolist.shared.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.listening
import com.metrolist.shared.playback.PlaybackSnackbarEvents
import com.metrolist.shared.recognition.RecognitionResult
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.time.Clock

private const val RECOGNITION_KEY = "MetrolistWidgetRecognition"
private const val ARTWORK_PREFIX = "recognized-"
private const val ARTWORK_SIZE = 300

private val json = Json { ignoreUnknownKeys = true }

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
    // Artwork color the palette was built from, so a theme change can rebuild it. The widget ignores it.
    val seed: Int? = null,
)

/** Mirrors every recognition, from the widget or Siri, on the recognizer widget like Android does. */
object IosRecognitionWidget {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var session = 0
    private var themeJob: Job? = null

    // Called by IosRecognitionManager before it starts recording.
    fun listening() {
        session++
        write(WidgetRecognitionSnapshot(state = "listening", palette = palette(null), updatedAtMs = now()))
    }

    // In-app feedback for a recognition the widget opened Metrolist for.
    fun showListening() {
        PlaybackSnackbarEvents.emit(Res.string.listening)
    }

    fun showResult(message: String) {
        if (message.isNotBlank()) PlaybackSnackbarEvents.emit(message)
    }

    internal fun bind(scope: CoroutineScope) {
        unbind()
        themeJob =
            scope.launch {
                widgetThemeSettings().collect { theme ->
                    val stored =
                        IosWidgets.read(RECOGNITION_KEY)?.let {
                            runCatching { json.decodeFromString<WidgetRecognitionSnapshot>(it) }.getOrNull()
                        }
                    stored?.let { write(it.copy(palette = widgetPalette(theme, it.seed?.let { seed -> Color(seed) }))) }
                }
            }
    }

    internal fun unbind() {
        themeJob?.cancel()
        themeJob = null
    }

    internal fun match(result: RecognitionResult) {
        val current = session
        scope.launch {
            val url = result.coverArtHqUrl ?: result.coverArtUrl
            val artwork =
                url?.let {
                    IosWidgets.storeImage(widgetImageName(ARTWORK_PREFIX, it, ARTWORK_SIZE)) { widgetImageBytes(it, ARTWORK_SIZE) }
                }
            val seed = url?.let { widgetArtworkSeed(it) }
            withContext(Dispatchers.Main) {
                // A recognition started while the artwork loaded owns the widget now.
                if (session != current) return@withContext
                write(
                    WidgetRecognitionSnapshot(
                        state = "match",
                        title = result.title,
                        artist = result.artist,
                        artwork = artwork,
                        openUrl = "metrolist://search?q=${"${result.title} ${result.artist}".encodeURLParameter()}",
                        palette = palette(seed),
                        updatedAtMs = now(),
                        seed = seed?.toArgb(),
                    ),
                )
                IosWidgets.pruneImages(ARTWORK_PREFIX, setOfNotNull(artwork))
            }
        }
    }

    internal fun failure(
        message: String,
        noMatch: Boolean,
    ) {
        write(
            WidgetRecognitionSnapshot(
                state = if (noMatch) "noMatch" else "error",
                message = message.takeIf(String::isNotBlank),
                palette = palette(null),
                updatedAtMs = now(),
            ),
        )
    }

    private fun palette(seed: Color?): WidgetPalette = widgetPalette(currentWidgetThemeSettings(), seed)

    private fun write(snapshot: WidgetRecognitionSnapshot) {
        IosWidgets.write(RECOGNITION_KEY, json.encodeToString(snapshot))
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()
}
