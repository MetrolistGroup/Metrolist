package com.metrolist.shared.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.glass.iosMaterial
import com.metrolist.shared.ui.playback.LocalPlaybackController
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** The platform player sets [apply] so that new speed and pitch settings take effect. */
object SoundFx {
    var apply: (() -> Unit)? = null
}

private val presets =
    listOf(
        "Asli" to (1f to 1f),
        "Speed up" to (1.25f to 1f),
        "Slowed" to (0.85f to 0.92f),
        "Nightcore" to (1.25f to 1.2f),
        "Pelan" to (0.8f to 1f),
    )

@Composable
internal fun PlayerExtrasRow() {
    var sound by remember { mutableStateOf(false) }
    var ambient by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf<Pair<String, () -> Unit>>(
            "Atur suara" to { sound = true },
            "Mode ambient" to { ambient = true },
        ).forEach { (label, open) ->
            TextButton(
                onClick = open,
                modifier = Modifier.iosMaterial(CircleShape),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            ) { Text(label) }
        }
    }
    if (sound) SoundDialog { sound = false }
    if (ambient) AmbientDialog { ambient = false }
}

@Composable
private fun SoundDialog(onDismiss: () -> Unit) {
    var speed by remember { mutableFloatStateOf(Settings.shared.playbackSpeed) }
    var pitch by remember { mutableFloatStateOf(Settings.shared.playbackPitch) }

    fun commit() {
        Settings.shared.playbackSpeed = speed
        Settings.shared.playbackPitch = pitch
        SoundFx.apply?.invoke()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Selesai") } },
        title = { Text("Atur suara") },
        text = {
            Column {
                presets.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { (name, value) ->
                            FilterChip(
                                selected = speed == value.first && pitch == value.second,
                                onClick = {
                                    speed = value.first
                                    pitch = value.second
                                    commit()
                                },
                                label = { Text(name) },
                            )
                        }
                    }
                }
                Text("Kecepatan ${(speed * 100).toInt()}%")
                Slider(speed, { speed = it }, valueRange = 0.5f..2f, onValueChangeFinished = ::commit)
                Text("Nada ${(pitch * 100).toInt()}%")
                Slider(pitch, { pitch = it }, valueRange = 0.5f..1.5f, onValueChangeFinished = ::commit)
            }
        },
    )
}

@Composable
private fun AmbientDialog(onDismiss: () -> Unit) {
    val playback = LocalPlaybackController.current
    val state by playback.state.collectAsState()
    val song = state.currentSong
    var now by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            val time = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).time
            now = "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"
            delay(1000)
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            // Blurred artwork as the backdrop (blur needs Android 12 or newer).
            AsyncImage(
                model = song?.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(60.dp),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                Text(now, color = Color.White, fontSize = 88.sp, fontWeight = FontWeight.Bold)
                AsyncImage(
                    model = song?.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(280.dp).clip(RoundedCornerShape(28.dp)),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(song?.title.orEmpty(), color = Color.White, fontSize = 22.sp, maxLines = 1)
                    Text(song?.artists?.joinToString { it.name }.orEmpty(), color = Color.White.copy(alpha = 0.7f), maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    listOf<Pair<String, () -> Unit>>(
                        "⏮" to { playback.skipToPrevious() },
                        (if (state.isPlaying) "⏸" else "▶") to { playback.togglePlayPause() },
                        "⏭" to { playback.skipToNext() },
                        "✕" to onDismiss,
                    ).forEach { (icon, action) ->
                        TextButton(onClick = action) { Text(icon, color = Color.White, fontSize = 26.sp) }
                    }
                }
            }
        }
    }
}
