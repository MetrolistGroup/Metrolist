package com.metrolist.shared.widget

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.appearance_mini_player
import com.metrolist.shared.generated.resources.choose_something_below
import com.metrolist.shared.generated.resources.listening
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.not_playing
import com.metrolist.shared.generated.resources.now_playing
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.play_pause
import com.metrolist.shared.generated.resources.playlists
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.recognition_failed
import com.metrolist.shared.generated.resources.repeat_mode_all
import com.metrolist.shared.generated.resources.repeat_mode_off
import com.metrolist.shared.generated.resources.repeat_mode_one
import com.metrolist.shared.generated.resources.tap_to_play
import com.metrolist.shared.generated.resources.turntable_widget_description
import com.metrolist.shared.generated.resources.unlike
import com.metrolist.shared.generated.resources.widget_description
import com.metrolist.shared.generated.resources.widget_expressive_description
import com.metrolist.shared.generated.resources.widget_expressive_player
import com.metrolist.shared.generated.resources.widget_mini_player_description
import com.metrolist.shared.generated.resources.widget_music_player
import com.metrolist.shared.generated.resources.widget_playlists_description
import com.metrolist.shared.generated.resources.widget_recognizer_description
import com.metrolist.shared.generated.resources.widget_recognizer_mic_desc
import com.metrolist.shared.generated.resources.widget_recognizer_name
import com.metrolist.shared.generated.resources.widget_recognizer_no_match
import com.metrolist.shared.generated.resources.widget_recognizer_open_result
import com.metrolist.shared.generated.resources.widget_recognizer_processing
import com.metrolist.shared.generated.resources.widget_recognizer_tap_to_search
import com.metrolist.shared.generated.resources.widget_shuffle_disable
import com.metrolist.shared.generated.resources.widget_shuffle_enable
import com.metrolist.shared.generated.resources.widget_turntable
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.settings.iosAppResourceEnvironment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

private const val LABELS_KEY = "MetrolistWidgetLabels"

// Decoded by WidgetLabels in iosApp/MetrolistWidget/WidgetSupport.swift; the widget has no string catalog.
@Serializable
private data class WidgetLabels(
    val musicPlayer: String,
    val musicPlayerDescription: String,
    val miniPlayer: String,
    val miniPlayerDescription: String,
    val expressivePlayer: String,
    val expressivePlayerDescription: String,
    val turntable: String,
    val turntableDescription: String,
    val playlists: String,
    val playlistsDescription: String,
    val recognizer: String,
    val recognizerDescription: String,
    val nowPlaying: String,
    val notPlaying: String,
    val tapToOpen: String,
    val chooseSomethingBelow: String,
    val play: String,
    val pause: String,
    val playPause: String,
    val next: String,
    val previous: String,
    val like: String,
    val unlike: String,
    val shuffleOn: String,
    val shuffleOff: String,
    val repeatOff: String,
    val repeatOne: String,
    val repeatAll: String,
    val tapToIdentify: String,
    val listening: String,
    val identifying: String,
    val noMatch: String,
    val identifySong: String,
    val openResult: String,
    val recognitionFailed: String,
)

internal object IosWidgetLabels {
    internal fun launch(scope: CoroutineScope): Job =
        scope.launch {
            snapshotFlow { Settings.shared.appLanguage }.distinctUntilChanged().collect {
                IosWidgets.write(LABELS_KEY, Json.encodeToString(labels(iosAppResourceEnvironment())))
            }
        }

    private suspend fun labels(environment: ResourceEnvironment): WidgetLabels {
        suspend fun text(resource: StringResource) = getString(environment, resource)
        return WidgetLabels(
            musicPlayer = text(Res.string.widget_music_player),
            musicPlayerDescription = text(Res.string.widget_description),
            miniPlayer = text(Res.string.appearance_mini_player),
            miniPlayerDescription = text(Res.string.widget_mini_player_description),
            expressivePlayer = text(Res.string.widget_expressive_player),
            expressivePlayerDescription = text(Res.string.widget_expressive_description),
            turntable = text(Res.string.widget_turntable),
            turntableDescription = text(Res.string.turntable_widget_description),
            playlists = text(Res.string.playlists),
            playlistsDescription = text(Res.string.widget_playlists_description),
            recognizer = text(Res.string.widget_recognizer_name),
            recognizerDescription = text(Res.string.widget_recognizer_description),
            nowPlaying = text(Res.string.now_playing),
            notPlaying = text(Res.string.not_playing),
            tapToOpen = text(Res.string.tap_to_play),
            chooseSomethingBelow = text(Res.string.choose_something_below),
            play = text(Res.string.play),
            pause = text(Res.string.pause),
            playPause = text(Res.string.play_pause),
            next = text(Res.string.next),
            previous = text(Res.string.previous),
            like = text(Res.string.action_like),
            unlike = text(Res.string.unlike),
            shuffleOn = text(Res.string.widget_shuffle_enable),
            shuffleOff = text(Res.string.widget_shuffle_disable),
            repeatOff = text(Res.string.repeat_mode_off),
            repeatOne = text(Res.string.repeat_mode_one),
            repeatAll = text(Res.string.repeat_mode_all),
            tapToIdentify = text(Res.string.widget_recognizer_tap_to_search),
            listening = text(Res.string.listening),
            identifying = text(Res.string.widget_recognizer_processing),
            noMatch = text(Res.string.widget_recognizer_no_match),
            identifySong = text(Res.string.widget_recognizer_mic_desc),
            openResult = text(Res.string.widget_recognizer_open_result),
            recognitionFailed = text(Res.string.recognition_failed),
        )
    }
}
