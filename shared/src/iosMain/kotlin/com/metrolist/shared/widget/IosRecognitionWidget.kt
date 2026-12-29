package com.metrolist.shared.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.listening
import com.metrolist.shared.playback.PlaybackSnackbarEvents
import com.metrolist.shared.recognition.RecognitionResult
import io.ktor.http.encodeURLParameter
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
    val squigglyShapes: Boolean = true,
)

/** Mirrors every recognition, from the widget or Siri, on the recognizer widget like Android does. */
object IosRecognitionWidget {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // Recognition runs off the main thread, so every snapshot write and its session check hold this lock.
    private val lock = SynchronizedObject()
    private var session = 0
    private var themeJob: Job? = null

    // Called by IosRecognitionManager before it starts recording.
    fun listening() {
        synchronized(lock) {
            session++
            val theme = currentWidgetThemeSettings()
            write(
                WidgetRecognitionSnapshot(
                    state = "listening",
                    palette = widgetPalette(theme, null),
                    updatedAtMs = now(),
                    squigglyShapes = theme.squigglyShapes,
                ),
            )
        }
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
                    synchronized(lock) {
                        val stored =
                            IosWidgets.read(RECOGNITION_KEY)?.let {
                                runCatching { json.decodeFromString<WidgetRecognitionSnapshot>(it) }.getOrNull()
                            }
                        write(
                            stored?.copy(
                                palette = widgetPalette(theme, stored.seed?.let { seed -> Color(seed) }),
                                squigglyShapes = theme.squigglyShapes,
                            ) ?: WidgetRecognitionSnapshot(
                                state = "idle",
                                palette = widgetPalette(theme, null),
                                updatedAtMs = now(),
                                squigglyShapes = theme.squigglyShapes,
                            ),
                        )
                    }
                }
            }
    }

    internal fun unbind() {
        themeJob?.cancel()
        themeJob = null
    }

    internal fun match(result: RecognitionResult) {
        val initialTheme = currentWidgetThemeSettings()
        val match =
            WidgetRecognitionSnapshot(
                state = "match",
                title = result.title,
                artist = result.artist,
                openUrl = "metrolist://search?q=${"${result.title} ${result.artist}".encodeURLParameter()}",
                palette = widgetPalette(initialTheme, null),
                updatedAtMs = now(),
                squigglyShapes = initialTheme.squigglyShapes,
            )
        // The result shows at once; its artwork and colors follow when they load.
        val url = result.coverArtHqUrl ?: result.coverArtUrl
        val current =
            synchronized(lock) {
                write(match)
                if (url == null) IosWidgets.pruneImages(ARTWORK_PREFIX, emptySet())
                session
            }
        if (url == null) return
        scope.launch {
            val artwork =
                IosWidgets.storeImage(widgetImageName(ARTWORK_PREFIX, url, ARTWORK_SIZE)) { widgetImageBytes(url, ARTWORK_SIZE) }
            val seed = widgetArtworkSeed(url)
            synchronized(lock) {
                // A recognition started while the artwork loaded owns the widget now.
                if (session == current) {
                    val theme = currentWidgetThemeSettings()
                    write(
                        match.copy(
                            artwork = artwork,
                            palette = widgetPalette(theme, seed),
                            seed = seed?.toArgb(),
                            squigglyShapes = theme.squigglyShapes,
                        ),
                    )
                    IosWidgets.pruneImages(ARTWORK_PREFIX, setOfNotNull(artwork))
                }
            }
        }
    }

    internal fun failure(
        message: String,
        noMatch: Boolean,
    ) {
        synchronized(lock) {
            val theme = currentWidgetThemeSettings()
            write(
                WidgetRecognitionSnapshot(
                    state = if (noMatch) "noMatch" else "error",
                    message = message.takeIf(String::isNotBlank),
                    palette = widgetPalette(theme, null),
                    updatedAtMs = now(),
                    squigglyShapes = theme.squigglyShapes,
                ),
            )
        }
    }

    private fun write(snapshot: WidgetRecognitionSnapshot) {
        IosWidgets.write(RECOGNITION_KEY, json.encodeToString(snapshot))
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()
}
