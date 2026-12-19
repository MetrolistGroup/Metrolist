package com.metrolist.shared.ui.player

import com.metrolist.shared.ui.utils.PowerSaver
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.playback.LocalPlaybackController
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt
import kotlin.time.Clock

/** While the ambient screen is open the host keeps the display awake if the user asked for it. */
object AmbientMode {
    var keepAwake by mutableStateOf(false)

    /** The Android host sets this to make the dialog window edge-to-edge and hide the system bars. */
    var windowEffect: (@Composable () -> Unit)? = null
}

@Composable
internal fun AmbientScreen(onDismiss: () -> Unit) {
    val settings = Settings.shared
    val playback = LocalPlaybackController.current
    val state by playback.state.collectAsState()
    val song = state.currentSong
    var now by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            val time = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).time
            now = "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"
            delay(1000)
        }
    }
    val keepAwake = settings.ambientKeepScreenOn
    DisposableEffect(keepAwake) {
        AmbientMode.keepAwake = keepAwake
        onDispose { AmbientMode.keepAwake = false }
    }

    val motion = settings.perfAmbientMotion && !PowerSaver.reduceEffects
    val transition = rememberInfiniteTransition(label = "ambient")
    val animatedScale by transition.animateFloat(
        initialValue = 1.15f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(tween(22000, easing = LinearEasing), RepeatMode.Reverse),
        label = "scale",
    )
    val animatedDrift by transition.animateFloat(
        initialValue = -40f,
        targetValue = 40f,
        animationSpec = infiniteRepeatable(tween(28000, easing = LinearEasing), RepeatMode.Reverse),
        label = "drift",
    )
    val scale = if (motion) animatedScale else 1.2f
    val drift = if (motion) animatedDrift else 0f

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AmbientMode.windowEffect?.invoke()
            when (settings.ambientBackground) {
                "BLACK" -> Unit

                "GRADIENT" -> {
                    val accent = MaterialTheme.colorScheme.primary
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(accent.copy(alpha = 0.55f), Color.Black, accent.copy(alpha = 0.25f))),
                        ),
                    )
                }

                else -> {
                    // Blurred artwork that slowly drifts; blur needs Android 12 or newer.
                    AsyncImage(
                        model = song?.thumbnail,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = drift
                                }.blur(60.dp),
                    )
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = settings.ambientDim.coerceIn(0f, 0.9f))))

            Column(
                Modifier.fillMaxSize().displayCutoutPadding().systemBarsPadding().padding(horizontal = 28.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (settings.ambientShowClock) {
                    Text(
                        now,
                        color = Color.White,
                        fontSize = settings.ambientClockSize.sp,
                        fontWeight =
                            when (settings.ambientClockStyle) {
                                "THIN" -> FontWeight.ExtraLight
                                "SERIF" -> FontWeight.Medium
                                else -> FontWeight.Bold
                            },
                        fontFamily = if (settings.ambientClockStyle == "SERIF") FontFamily.Serif else FontFamily.Default,
                    )
                }
                AsyncImage(
                    model = song?.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .size(280.dp)
                            .shadow(28.dp, RoundedCornerShape(28.dp), ambientColor = Color.White, spotColor = Color.White)
                            .clip(RoundedCornerShape(28.dp)),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(song?.title.orEmpty(), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Spacer(Modifier.height(4.dp))
                    Text(song?.artists?.joinToString { it.name }.orEmpty(), color = Color.White.copy(alpha = 0.7f), maxLines = 1)
                }
                if (settings.ambientShowProgress) {
                    val duration = state.durationMs.coerceAtLeast(1L).toFloat()
                    val value = dragging ?: state.positionMs.toFloat().coerceIn(0f, duration)
                    Column(Modifier.fillMaxWidth()) {
                        Slider(
                            value = value,
                            onValueChange = { dragging = it },
                            onValueChangeFinished = {
                                dragging?.let { playback.seekTo(it.toLong()) }
                                dragging = null
                            },
                            valueRange = 0f..duration,
                            colors =
                                SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = Color.White,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                                ),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatTime(value.toLong()), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                            Text(formatTime(state.durationMs), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    GlassButton(onClick = { playback.skipToPrevious() }) {
                        Icon(MetrolistIcons.Rounded.SkipPrevious, contentDescription = null, tint = Color.White)
                    }
                    IconButton(
                        onClick = { playback.togglePlayPause() },
                        modifier =
                            Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(MaterialTheme.colorScheme.primary),
                    ) {
                        Icon(
                            if (state.isPlaying) MetrolistIcons.Rounded.Pause else MetrolistIcons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    GlassButton(onClick = { playback.skipToNext() }) {
                        Icon(MetrolistIcons.Rounded.SkipNext, contentDescription = null, tint = Color.White)
                    }
                    GlassButton(onClick = { showSettings = true }) {
                        Icon(MetrolistIcons.Filled.Settings, contentDescription = "Atur ambient", tint = Color.White)
                    }
                    GlassButton(onClick = onDismiss) {
                        Icon(MetrolistIcons.Filled.Close, contentDescription = "Tutup", tint = Color.White)
                    }
                }
            }
        }
    }

    if (showSettings) AmbientSettingsDialog { showSettings = false }
}

@Composable
private fun GlassButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
    ) { content() }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

@Composable
private fun AmbientSettingsDialog(onDismiss: () -> Unit) {
    val settings = Settings.shared
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Selesai") } },
        title = { Text("Atur mode ambient") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SwitchRow("Tampilkan jam", settings.ambientShowClock) { settings.ambientShowClock = it }
                SwitchRow("Tampilkan bilah lagu", settings.ambientShowProgress) { settings.ambientShowProgress = it }
                SwitchRow("Layar tetap menyala", settings.ambientKeepScreenOn) { settings.ambientKeepScreenOn = it }
                SwitchRow("Latar bergerak pelan", settings.perfAmbientMotion) { settings.perfAmbientMotion = it }
                Text("Latar", style = MaterialTheme.typography.labelLarge)
                ChipRow(
                    listOf("BLUR" to "Sampul", "GRADIENT" to "Gradien", "BLACK" to "Hitam"),
                    settings.ambientBackground,
                ) { settings.ambientBackground = it }
                Text("Gaya jam", style = MaterialTheme.typography.labelLarge)
                ChipRow(
                    listOf("BOLD" to "Tebal", "THIN" to "Tipis", "SERIF" to "Serif"),
                    settings.ambientClockStyle,
                ) { settings.ambientClockStyle = it }
                Text("Ukuran jam ${settings.ambientClockSize.roundToInt()}", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = settings.ambientClockSize,
                    onValueChange = { settings.ambientClockSize = it },
                    valueRange = 48f..120f,
                )
                Text("Gelapkan latar ${(settings.ambientDim * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = settings.ambientDim,
                    onValueChange = { settings.ambientDim = it },
                    valueRange = 0f..0.9f,
                )
            }
        },
    )
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChipRow(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (id, label) ->
            FilterChip(selected = selected == id, onClick = { onSelect(id) }, label = { Text(label) })
        }
    }
}
