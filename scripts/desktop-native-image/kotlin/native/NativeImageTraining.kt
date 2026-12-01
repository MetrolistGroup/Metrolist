package com.metrolist.desktop.nativeimage

import com.metrolist.desktop.state.app.DesktopNavigation
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.window.runOnDesktopUiThread
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.navigation.Screen
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// The URL handler accepts online media only. CI needs a local file through the normal FFmpeg player.
internal fun startNativeImageTraining() {
    val media = System.getProperty("metrolist.native.training.media") ?: return
    val trigger = File(requireNotNull(System.getProperty("metrolist.native.training.trigger")))
    val navigate = System.getProperty("metrolist.native.training.navigation").toBoolean()
    val file = File(media).canonicalFile
    require(file.isFile)
    thread(name = "native-image-training", isDaemon = true) {
        try {
            while (!trigger.isFile) Thread.sleep(50)
            trainingStep("playback") {
                PlayerState.playTrack(
                    SongItem(
                        id = file.toURI().toString(),
                        title = file.name,
                        thumbnail = null,
                        artists = emptyList(),
                        album = null,
                        isLocal = true,
                    ),
                    startPlayingOverride = true,
                )
            }
            if (navigate) {
                for ((name, screen) in listOf("home" to Screen.Home, "library" to Screen.Library, "search" to Screen.Search)) {
                    trainingStep(name) { DesktopNavigation.navigate(screen) }
                    Thread.sleep(3_000)
                }
                trainingStep("expanded-player") { PlayerState.enterExpanded() }
                Thread.sleep(3_000)
                trainingStep("lyrics") { LyricsState.toggleLyricsDrawer() }
            }
            while (true) {
                val player = PlayerState.player
                println(
                    "[NativeImagePlayback] positionMs=${player.currentPlaybackPositionMs()} " +
                        "durationMs=${player.duration.value} playing=${player.isPlaying.value} " +
                        "ready=${player.playbackReady} error=${player.loadError.value}",
                )
                Thread.sleep(1_000)
            }
        } catch (error: Throwable) {
            System.err.println("[NativeImageTraining] failed=${error.javaClass.name}")
            error.printStackTrace()
        }
    }
}

private fun trainingStep(
    name: String,
    action: () -> Unit,
) {
    val complete = CompletableFuture<Unit>()
    runOnDesktopUiThread {
        try {
            action()
            println("[NativeImageTraining] $name")
            complete.complete(Unit)
        } catch (error: Throwable) {
            complete.completeExceptionally(error)
        }
    }
    complete.get(15, TimeUnit.SECONDS)
}
