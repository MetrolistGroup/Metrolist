package com.metrolist.shared.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.metrolist.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import com.metrolist.shared.equalizer.EqualizerProfiles
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One "bentuk suara": playback speed and pitch, a three-knob tone curve (bass, vokal, jernih),
 * a volume offset and the optional hardware-style effects (penguat bass, keliling, gema).
 */
@Serializable
data class SoundShape(
    val name: String,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val bass: Float = 0f,
    val mid: Float = 0f,
    val treble: Float = 0f,
    val boost: Float = 0f,
    val bassBoost: Int = 0,
    val surround: Int = 0,
    val reverb: Int = 0,
)

object SoundShapes {
    private val json = Json { ignoreUnknownKeys = true }

    val original = SoundShape("Asli")

    val builtIn: List<SoundShape> =
        listOf(
            SoundShape("Bass tebal", bass = 7f, mid = -1f, boost = -3f, bassBoost = 600),
            SoundShape("Jernih", bass = -1f, mid = 1f, treble = 4f, boost = -1f),
            SoundShape("Lirih", bass = -2f, mid = 4f, treble = 1f),
            SoundShape("Konser", bass = 3f, treble = 3f, boost = -2f, surround = 700, reverb = 2),
            SoundShape("Keliling", treble = 1f, surround = 1000),
            SoundShape("Lo-fi", pitch = 0.97f, bass = 2f, mid = 1f, treble = -8f),
            SoundShape("Pelan + gema", speed = 0.85f, pitch = 0.92f, bass = 2f, reverb = 3),
            SoundShape("Cepat", speed = 1.25f),
            SoundShape("Melesat", speed = 1.25f, pitch = 1.2f),
            SoundShape("Akustik", bass = 1f, mid = 2f, treble = 2f),
            SoundShape("Vokal bersih", bass = -4f, mid = 5f, treble = 2f),
            SoundShape("Pop", bass = 3f, mid = 1f, treble = 3f),
            SoundShape("Rock", bass = 4f, mid = -2f, treble = 4f, boost = -2f),
            SoundShape("EDM", bass = 6f, mid = -1f, treble = 4f, boost = -3f, bassBoost = 500),
            SoundShape("Hip-hop", bass = 6f, mid = 1f, treble = 1f, boost = -3f, bassBoost = 700),
            SoundShape("Malam", bass = -3f, mid = 1f, treble = -2f, boost = -2f),
            SoundShape("Studio", mid = 1f, treble = 1.5f, surround = 300),
            SoundShape("Ruang gema", reverb = 1),
        )

    private val labels: Map<String, StringResource> =
        mapOf(
            "Bass tebal" to Res.string.ss_n_bass_heavy,
            "Jernih" to Res.string.ss_n_clear,
            "Lirih" to Res.string.ss_n_soft,
            "Konser" to Res.string.ss_n_concert,
            "Keliling" to Res.string.ss_n_surround,
            "Lo-fi" to Res.string.ss_n_lofi,
            "Pelan + gema" to Res.string.ss_n_slow_reverb,
            "Cepat" to Res.string.ss_n_fast,
            "Melesat" to Res.string.ss_n_rocket,
            "Akustik" to Res.string.ss_n_acoustic,
            "Vokal bersih" to Res.string.ss_n_clean_vocal,
            "Pop" to Res.string.ss_n_pop,
            "Rock" to Res.string.ss_n_rock,
            "EDM" to Res.string.ss_n_edm,
            "Hip-hop" to Res.string.ss_n_hiphop,
            "Malam" to Res.string.ss_n_night,
            "Studio" to Res.string.ss_n_studio,
            "Ruang gema" to Res.string.ss_n_echo_room,
            "Asli" to Res.string.ss_original,
            "Kustom" to Res.string.ss_custom,
        )

    /** Built-in shapes keep their stored name as an id; only the label follows the app language. */
    @Composable
    fun label(name: String): String = labels[name]?.let { stringResource(it) } ?: name

    const val CUSTOM_NAME = "Kustom"

    val reverbLabels: List<StringResource> =
        listOf(Res.string.ss_reverb_off, Res.string.ss_reverb_room, Res.string.ss_reverb_hall, Res.string.ss_reverb_concert)

    fun current(): SoundShape {
        val s = Settings.shared
        return SoundShape(
            name = s.soundShapeName,
            speed = s.playbackSpeed,
            pitch = s.playbackPitch,
            bass = s.soundBass,
            mid = s.soundMid,
            treble = s.soundTreble,
            boost = s.audioBoostDb,
            bassBoost = s.soundBassBoost,
            surround = s.soundSurround,
            reverb = s.soundReverb,
        )
    }

    fun apply(shape: SoundShape) {
        val s = Settings.shared
        s.soundShapeName = shape.name
        s.playbackSpeed = shape.speed
        s.playbackPitch = shape.pitch
        s.soundBass = shape.bass
        s.soundMid = shape.mid
        s.soundTreble = shape.treble
        s.soundBassBoost = shape.bassBoost
        s.soundSurround = shape.surround
        s.soundReverb = shape.reverb
        applyCurve(shape)
        SoundFx.apply?.invoke()
    }

    /** Spreads the three tone knobs over ten equalizer bands. */
    private fun gainsFor(shape: SoundShape): List<Double> {
        val bassWeights = doubleArrayOf(1.0, 1.0, 0.85, 0.45, 0.1, 0.0, 0.0, 0.0, 0.0, 0.0)
        val midWeights = doubleArrayOf(0.0, 0.0, 0.0, 0.2, 0.7, 1.0, 1.0, 0.5, 0.0, 0.0)
        val trebleWeights = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.2, 0.65, 1.0, 1.0)
        return List(10) { i ->
            bassWeights[i] * shape.bass + midWeights[i] * shape.mid + trebleWeights[i] * shape.treble
        }
    }

    private fun applyCurve(shape: SoundShape) {
        val gains = gainsFor(shape)
        val flat = gains.all { it == 0.0 } && shape.boost == 0f
        if (flat) {
            EqualizerProfiles.releaseShape()
        } else {
            EqualizerProfiles.applyShape(gains, shape.boost.toDouble())
        }
    }

    fun customs(): List<SoundShape> = runCatching { json.decodeFromString<List<SoundShape>>(Settings.shared.soundCustomShapesJson) }.getOrDefault(emptyList())

    fun saveCustom(shape: SoundShape) {
        val updated = customs().filterNot { it.name == shape.name } + shape
        Settings.shared.soundCustomShapesJson = json.encodeToString(updated)
    }

    fun deleteCustom(name: String) {
        Settings.shared.soundCustomShapesJson = json.encodeToString(customs().filterNot { it.name == name })
    }
}

/** Entry point used by the player and by the settings pages. */
@Composable
fun SoundShapeScreen(onDismiss: () -> Unit) {
    var shape by remember { mutableStateOf(SoundShapes.current()) }
    var customs by remember { mutableStateOf(SoundShapes.customs()) }
    var saving by remember { mutableStateOf(false) }

    fun pick(next: SoundShape) {
        shape = next
        SoundShapes.apply(next)
    }

    fun tweak(next: SoundShape) {
        val custom = if (next.name == SoundShapes.original.name || SoundShapes.builtIn.any { it.name == next.name }) next.copy(name = SoundShapes.CUSTOM_NAME) else next
        shape = custom
        SoundShapes.apply(custom)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.ss_back))
                    }
                    Text(
                        stringResource(Res.string.ux_sound_shape),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.size(48.dp))
                }

                SectionLabel(stringResource(Res.string.ss_choose))
                OriginalCard(selected = shape.name == SoundShapes.original.name) { pick(SoundShapes.original) }
                Spacer(Modifier.size(10.dp))

                SoundShapes.builtIn.chunked(3).forEachIndexed { row, items ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items.forEachIndexed { column, item ->
                            ShapeTile(
                                label = item.name,
                                seed = row * 3 + column + 1,
                                selected = shape.name == item.name,
                                modifier = Modifier.weight(1f),
                            ) { pick(item) }
                        }
                        repeat(3 - items.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                if (customs.isNotEmpty()) {
                    SectionLabel(stringResource(Res.string.ss_saved))
                    customs.chunked(3).forEachIndexed { row, items ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items.forEachIndexed { column, item ->
                                ShapeTile(
                                    label = item.name,
                                    seed = 20 + row * 3 + column,
                                    selected = shape.name == item.name,
                                    modifier = Modifier.weight(1f),
                                    onLongClick = {
                                        SoundShapes.deleteCustom(item.name)
                                        customs = SoundShapes.customs()
                                    },
                                ) { pick(item) }
                            }
                            repeat(3 - items.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    Text(
                        stringResource(Res.string.ss_saved_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }

                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionTile("+", stringResource(Res.string.ss_save), Modifier.weight(1f)) { saving = true }
                    ActionTile("–", stringResource(Res.string.ss_all_original), Modifier.weight(1f)) { pick(SoundShapes.original) }
                    Spacer(Modifier.weight(1f))
                }

                SectionLabel(stringResource(Res.string.ss_build_own))
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
                ) {
                    ShapeSlider(stringResource(Res.string.ss_speed), "${(shape.speed * 100).roundToInt()}%", shape.speed, 0.5f..2f) { tweak(shape.copy(speed = it)) }
                    ShapeSlider(stringResource(Res.string.ss_pitch), "${(shape.pitch * 100).roundToInt()}%", shape.pitch, 0.5f..1.5f) { tweak(shape.copy(pitch = it)) }
                    ShapeSlider(stringResource(Res.string.ss_bass), db(shape.bass), shape.bass, -12f..12f) { tweak(shape.copy(bass = it)) }
                    ShapeSlider(stringResource(Res.string.ss_vocal), db(shape.mid), shape.mid, -12f..12f) { tweak(shape.copy(mid = it)) }
                    ShapeSlider(stringResource(Res.string.ss_clear), db(shape.treble), shape.treble, -12f..12f) { tweak(shape.copy(treble = it)) }
                    ShapeSlider(stringResource(Res.string.ss_volume), db(shape.boost), shape.boost, -12f..12f) { tweak(shape.copy(boost = it)) }
                    ShapeSlider(stringResource(Res.string.ss_bass_boost), "${shape.bassBoost / 10}%", shape.bassBoost.toFloat(), 0f..1000f) {
                        tweak(shape.copy(bassBoost = it.roundToInt()))
                    }
                    ShapeSlider(stringResource(Res.string.ss_surround), "${shape.surround / 10}%", shape.surround.toFloat(), 0f..1000f) {
                        tweak(shape.copy(surround = it.roundToInt()))
                    }
                    Text(stringResource(Res.string.ss_reverb), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SoundShapes.reverbLabels.forEachIndexed { index, label ->
                            FilterChip(
                                selected = shape.reverb == index,
                                onClick = { tweak(shape.copy(reverb = index)) },
                                label = { Text(stringResource(label)) },
                            )
                        }
                    }
                    Text(
                        stringResource(Res.string.ss_device_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Spacer(Modifier.size(32.dp))
            }
        }
    }

    if (saving) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { saving = false },
            title = { Text(stringResource(Res.string.ss_save_title)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(Res.string.ss_name)) }) },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        val saved = shape.copy(name = name.trim())
                        SoundShapes.saveCustom(saved)
                        Settings.shared.soundShapeName = saved.name
                        shape = saved
                        customs = SoundShapes.customs()
                        saving = false
                    },
                ) { Text(stringResource(Res.string.ss_save)) }
            },
            dismissButton = { TextButton(onClick = { saving = false }) { Text(stringResource(Res.string.ss_cancel)) } },
        )
    }
}

private fun db(value: Float): String {
    val rounded = (value * 10).roundToInt() / 10f
    return if (rounded > 0f) "+$rounded dB" else "$rounded dB"
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 8.dp),
    )
}

@Composable
private fun OriginalCard(
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center,
        ) { WaveGlyph(0, MaterialTheme.colorScheme.onSurface, Modifier.size(28.dp)) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(stringResource(Res.string.ss_original), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(Res.string.ss_original_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) Icon(MetrolistIcons.Filled.Check, contentDescription = null)
    }
}

@Composable
private fun ShapeTile(
    label: String,
    seed: Int,
    selected: Boolean,
    modifier: Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(container)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(14.dp)
            .heightIn(min = 112.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(content.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) { WaveGlyph(seed, content, Modifier.size(26.dp)) }
        Text(SoundShapes.label(label), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = content, maxLines = 2)
    }
}

@Composable
private fun ActionTile(
    symbol: String,
    label: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(14.dp)
            .heightIn(min = 112.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) { Text(symbol, style = MaterialTheme.typography.titleLarge) }
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ShapeSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onFinished: (Float) -> Unit,
) {
    var local by remember(value) { mutableStateOf(value) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(valueText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Slider(value = local.coerceIn(range), onValueChange = { local = it }, valueRange = range, onValueChangeFinished = { onFinished(local) })
}

/** Small sine glyph; every preset draws a slightly different wave. */
@Composable
private fun WaveGlyph(
    seed: Int,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val steps = 48
        val amplitude = size.height * (0.16f + 0.07f * (seed % 4))
        val cycles = 1.2f + (seed % 5) * 0.6f
        val path = Path()
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val taper = if (seed % 3 == 0) 1f - abs(2f * t - 1f) * 0.5f else 1f
            val x = t * size.width
            val y = size.height / 2f + sin(t * cycles * 2f * PI.toFloat() + seed) * amplitude * taper
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, tint, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
