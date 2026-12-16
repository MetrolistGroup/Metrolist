@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@file:Suppress("FunctionName", "ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.settings.AndroidRefreshRateMode
import com.metrolist.shared.settings.LoudnessLevel
import com.metrolist.shared.settings.ResumeOnOpenMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.player.SoundShapeScreen
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private const val PERF_TOTAL = 6

private fun performanceActiveCount(): Int {
    val s = Settings.shared
    return listOf(
        s.perfGlassBlur,
        s.perfGlassLens,
        s.lyricsProgressiveBlur,
        s.enableAnimatedCovers,
        s.perfAmbientMotion,
        s.androidRefreshRateMode != AndroidRefreshRateMode.SYSTEM,
    ).count { it }
}

/** Presets for the performance mode. AUTO uses the balanced set, since the app cannot rate the phone itself. */
private fun applyPerformanceMode(mode: String) {
    val s = Settings.shared
    s.performanceMode = mode
    if (mode == "CUSTOM") return
    val max = mode == "MAX"
    val balanced = mode == "AUTO" || mode == "BALANCED"
    s.perfGlassBlur = max || balanced
    s.perfGlassLens = max
    s.lyricsProgressiveBlur = max
    s.enableAnimatedCovers = max
    s.perfAmbientMotion = max || balanced
    s.androidRefreshRateMode = if (max) AndroidRefreshRateMode.MAXIMUM else AndroidRefreshRateMode.SYSTEM
}

@Composable
internal fun SettingsUiRegistryBuilder.registerExtraSettings(host: SharedSettingsHost) {
    val settings = Settings.shared

    // ---------------------------------------------------------------- Performa
    val perfModeChoices =
        listOf(
            SettingsChoice("AUTO", "Otomatis"),
            SettingsChoice("SAVER", "Hemat"),
            SettingsChoice("BALANCED", "Seimbang"),
            SettingsChoice("MAX", "Maksimal"),
            SettingsChoice("CUSTOM", "Kustom"),
        )
    val perfModeDescriptions =
        mapOf(
            "AUTO" to "Setelan yang disarankan.",
            "SAVER" to "Paling ringan, untuk ponsel dengan RAM kecil.",
            "BALANCED" to "Efek lengkap dengan batas aman.",
            "MAX" to "Semua efek aktif.",
            "CUSTOM" to "Atur sendiri setiap pilihan.",
        )
    val editable = settings.performanceMode == "CUSTOM"
    page(
        id = SettingsPageId.PERFORMANCE,
        title = "Performa",
        subtitle = "Pilih seberapa banyak efek visual yang dipakai",
        icon = MetrolistIcons.Filled.Speed,
        tone = SettingsTone.ORANGE,
        searchTerms = listOf("performa", "efek", "hemat", "kaca", "blur", "refresh rate"),
    ) {
        group("perfMode", "Mode") {
            custom(id = "perfHeader", title = "Mode performa") {
                PerformanceHeader(
                    modeLabel = perfModeChoices.first { it.id == settings.performanceMode }.label,
                    note = perfModeDescriptions.getValue(settings.performanceMode),
                    active = performanceActiveCount(),
                )
            }
            choice(
                id = "performanceMode",
                title = "Mode performa",
                valueLabel = perfModeChoices.first { it.id == settings.performanceMode }.label,
                description = perfModeDescriptions.getValue(settings.performanceMode),
                choices = perfModeChoices,
                selectedChoiceId = settings.performanceMode,
            ) { applyPerformanceMode(it) }
        }
        group("perfDetail", "Rincian", footer = if (editable) null else "Ubah lewat Kustom.") {
            switch(
                id = "perfGlassBlur",
                title = "Kaca buram",
                description = "Latar buram pada bar dan mini player bergaya kaca",
                checked = settings.perfGlassBlur,
                enabled = editable,
            ) { settings.perfGlassBlur = it }
            switch(
                id = "perfGlassLens",
                title = "Lensa kaca",
                description = "Gelembung kaca pada menu navigasi yang terpilih",
                checked = settings.perfGlassLens,
                enabled = editable,
            ) { settings.perfGlassLens = it }
            switch(
                id = "perfLyricsBlur",
                title = "Blur baris lirik",
                description = "Baris lirik di luar baris aktif dibuat buram",
                checked = settings.lyricsProgressiveBlur,
                enabled = editable,
            ) { settings.lyricsProgressiveBlur = it }
            switch(
                id = "perfAnimatedCover",
                title = "Sampul bergerak",
                description = "Sampul animasi di pemutar bila tersedia",
                checked = settings.enableAnimatedCovers,
                enabled = editable,
            ) { settings.enableAnimatedCovers = it }
            switch(
                id = "perfAmbientMotion",
                title = "Latar ambient bergerak",
                description = "Latar mode ambient bergeser pelan",
                checked = settings.perfAmbientMotion,
                enabled = editable,
            ) { settings.perfAmbientMotion = it }
            if (host.platform == SettingsPlatform.ANDROID) {
                switch(
                    id = "perfHighRefresh",
                    title = "Refresh rate tinggi",
                    description = "Minta layar memakai refresh rate tertinggi",
                    checked = settings.androidRefreshRateMode != AndroidRefreshRateMode.SYSTEM,
                    enabled = editable,
                ) {
                    settings.androidRefreshRateMode = if (it) AndroidRefreshRateMode.MAXIMUM else AndroidRefreshRateMode.SYSTEM
                }
            }
        }
    }

    // ---------------------------------------------------------------- Pemutaran
    val loudnessChoices =
        LoudnessLevel.entries.map { level ->
            SettingsChoice(
                level.name,
                stringResource(
                    when (level) {
                        LoudnessLevel.AGGRESSIVE -> Res.string.loudness_level_aggressive
                        LoudnessLevel.LOUD -> Res.string.loudness_level_loud
                        LoudnessLevel.BALANCED -> Res.string.loudness_level_balanced
                        LoudnessLevel.QUIET -> Res.string.loudness_level_quiet
                    },
                ),
            )
        }
    val resumeChoices =
        listOf(
            SettingsChoice(ResumeOnOpenMode.NOTHING.name, stringResource(Res.string.resume_on_open_nothing)),
            SettingsChoice(ResumeOnOpenMode.CONTINUE.name, stringResource(Res.string.resume_on_open_continue)),
            SettingsChoice(ResumeOnOpenMode.ASK.name, stringResource(Res.string.prompt_continue_playback)),
        )
    page(
        id = SettingsPageId.PLAYBACK_PLUS,
        title = "Pemutaran",
        subtitle = "Kualitas, transisi lagu, suara keluar, dan mode ambient",
        icon = MetrolistIcons.Outlined.PlayArrow,
        tone = SettingsTone.ROSE,
        searchTerms = listOf("pemutaran", "kualitas", "crossfade", "ambient", "bentuk suara", "kerasnya lagu"),
    ) {
        group("playQuality", "Kualitas") {
            custom(id = "playQualityTiles", title = "Kualitas") {
                QualityTiles(selected = settings.audioQuality) {
                    settings.audioQuality = it
                    host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                }
            }
        }
        group("playDuring", "Selama diputar") {
            switch(
                id = "plusCrossfade",
                title = "Di antara lagu",
                description = "Lagu saling memudar saat berganti",
                checked = settings.crossfadeEnabled,
            ) {
                settings.crossfadeEnabled = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            slider(
                id = "plusCrossfadeDuration",
                title = "Lama transisi",
                valueLabel = "${settings.crossfadeDuration.roundToInt()} detik",
                value = settings.crossfadeDuration,
                range = 1f..15f,
                steps = 13,
                enabled = settings.crossfadeEnabled,
            ) {
                settings.crossfadeDuration = it.roundToInt().toFloat()
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            switch(
                id = "plusGapless",
                title = "Tanpa jeda",
                description = "Lanjut tanpa celah bila lagunya menyambung",
                checked = settings.crossfadeGapless,
                enabled = settings.crossfadeEnabled,
            ) {
                settings.crossfadeGapless = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            switch(
                id = "plusSkipSilence",
                title = "Lewati bagian hening",
                checked = settings.skipSilence,
            ) {
                settings.skipSilence = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
        }
        group("playOutput", "Suara keluar") {
            custom(id = "plusSoundShape", title = "Bentuk suara") { SoundShapeEntry() }
            switch(
                id = "plusNormalization",
                title = "Kerasnya lagu",
                description = "Samakan volume antar lagu",
                checked = settings.audioNormalization,
            ) {
                settings.audioNormalization = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            choice(
                id = "plusLoudnessLevel",
                title = "Target kerasnya lagu",
                valueLabel = loudnessChoices.first { it.id == settings.loudnessLevel.name }.label,
                choices = loudnessChoices,
                selectedChoiceId = settings.loudnessLevel.name,
                enabled = settings.audioNormalization,
            ) {
                settings.loudnessLevel = LoudnessLevel.valueOf(it)
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            if (SettingsPageId.EQUALIZER in host.availablePages) {
                navigation(
                    id = "plusEqualizer",
                    title = stringResource(Res.string.metroeq),
                    destination = SettingsPageId.EQUALIZER,
                    description = stringResource(Res.string.settings_equalizer_overview),
                )
            }
        }
        group("playStart", "Musik mulai") {
            choice(
                id = "plusResume",
                title = "Saat aplikasi dibuka",
                valueLabel = resumeChoices.first { it.id == settings.resumeOnOpenMode.name }.label,
                choices = resumeChoices,
                selectedChoiceId = settings.resumeOnOpenMode.name,
            ) { settings.resumeOnOpenMode = ResumeOnOpenMode.valueOf(it) }
        }
        group("playAmbient", "Mode ambient") {
            switch(
                id = "ambientShowClock",
                title = "Tampilkan jam",
                checked = settings.ambientShowClock,
            ) { settings.ambientShowClock = it }
            switch(
                id = "ambientShowProgress",
                title = "Tampilkan bilah lagu",
                checked = settings.ambientShowProgress,
            ) { settings.ambientShowProgress = it }
            switch(
                id = "ambientKeepScreenOn",
                title = "Layar tetap menyala",
                description = "Hanya selama mode ambient terbuka",
                checked = settings.ambientKeepScreenOn,
            ) { settings.ambientKeepScreenOn = it }
            val backgrounds = listOf(SettingsChoice("BLUR", "Sampul buram"), SettingsChoice("GRADIENT", "Gradien"), SettingsChoice("BLACK", "Hitam"))
            choice(
                id = "ambientBackground",
                title = "Latar",
                valueLabel = backgrounds.first { it.id == settings.ambientBackground }.label,
                choices = backgrounds,
                selectedChoiceId = settings.ambientBackground,
            ) { settings.ambientBackground = it }
            val clockStyles = listOf(SettingsChoice("BOLD", "Tebal"), SettingsChoice("THIN", "Tipis"), SettingsChoice("SERIF", "Serif"))
            choice(
                id = "ambientClockStyle",
                title = "Gaya jam",
                valueLabel = clockStyles.first { it.id == settings.ambientClockStyle }.label,
                choices = clockStyles,
                selectedChoiceId = settings.ambientClockStyle,
            ) { settings.ambientClockStyle = it }
            slider(
                id = "ambientClockSize",
                title = "Ukuran jam",
                valueLabel = "${settings.ambientClockSize.roundToInt()}",
                value = settings.ambientClockSize,
                range = 48f..120f,
                steps = 0,
            ) { settings.ambientClockSize = it }
            slider(
                id = "ambientDim",
                title = "Gelapkan latar",
                valueLabel = "${(settings.ambientDim * 100).roundToInt()}%",
                value = settings.ambientDim,
                range = 0f..0.9f,
                steps = 0,
            ) { settings.ambientDim = it }
        }
    }

    // ---------------------------------------------------------------- Kaca & widget
    val widgetTints =
        listOf(
            SettingsChoice("DARK", "Gelap"),
            SettingsChoice("LIGHT", "Terang"),
            SettingsChoice("ACCENT", "Warna tema"),
        )
    val widgetButtonStyles =
        listOf(
            SettingsChoice("NONE", "Tanpa latar"),
            SettingsChoice("PLAIN", "Polos semua (termasuk play)"),
            SettingsChoice("GLASS", "Latar kaca"),
            SettingsChoice("COLOR", "Latar berwarna"),
        )
    val widgetIconColors =
        listOf(
            SettingsChoice("AUTO", "Otomatis"),
            SettingsChoice("WHITE", "Putih"),
            SettingsChoice("BLACK", "Hitam"),
            SettingsChoice("ALBUM", "Warna album"),
        )
    page(
        id = SettingsPageId.GLASS_CUSTOM,
        title = "Kaca & widget",
        subtitle = "Atur tampilan kaca dan widget sesukamu",
        icon = MetrolistIcons.Outlined.Palette,
        tone = SettingsTone.PURPLE,
        searchTerms = listOf("kaca", "glass", "blur", "widget", "transparan"),
    ) {
        group("glassLook", "Tampilan kaca") {
            switch(
                id = "glassLookEnabled",
                title = "Liquid Glass",
                description = "Nyalakan tampilan kaca di bar, mini player, dan kartu",
                checked = settings.liquidGlass,
            ) {
                settings.liquidGlass = it
                settings.floatingNavBar = it
            }
            action(id = "glassPresetSoft", title = "Preset: kaca halus", description = "Blur sedang, rim tipis") {
                settings.glassBlurRadius = 28f
                settings.glassTintStrength = 0.14f
                settings.glassRimStrength = 1f
            }
            action(id = "glassPresetClear", title = "Preset: kaca bening", description = "Blur rendah, rim tegas") {
                settings.glassBlurRadius = 12f
                settings.glassTintStrength = 0.06f
                settings.glassRimStrength = 1.5f
            }
            action(id = "glassPresetDense", title = "Preset: kaca pekat", description = "Blur kuat, tint tebal") {
                settings.glassBlurRadius = 44f
                settings.glassTintStrength = 0.26f
                settings.glassRimStrength = 0.7f
            }
            slider(
                id = "glassBlurRadius",
                title = "Kekuatan blur",
                valueLabel = "${settings.glassBlurRadius.roundToInt()}",
                value = settings.glassBlurRadius,
                range = 4f..60f,
                steps = 0,
                enabled = settings.liquidGlass,
            ) { settings.glassBlurRadius = it }
            slider(
                id = "glassTintStrength",
                title = "Tebal tint",
                valueLabel = "${(settings.glassTintStrength * 100).roundToInt()}%",
                value = settings.glassTintStrength,
                range = 0f..0.4f,
                steps = 0,
                enabled = settings.liquidGlass,
            ) { settings.glassTintStrength = it }
            slider(
                id = "glassRimStrength",
                title = "Terang tepi kaca",
                valueLabel = "${(settings.glassRimStrength * 100).roundToInt()}%",
                value = settings.glassRimStrength,
                range = 0f..2f,
                steps = 0,
                enabled = settings.liquidGlass,
            ) { settings.glassRimStrength = it }
        }
        if (host.platform == SettingsPlatform.ANDROID) {
            group(
                id = "widgetGlassGroup",
                title = "Widget pemutar",
                footer = "Perubahan tampil saat widget diperbarui, misalnya ketika lagu berganti.",
            ) {
                switch(
                    id = "cleanPlayer",
                    title = "Pemutar polos",
                    description = "Tombol tanpa latar dan bar durasi tipis",
                    checked = settings.cleanPlayer,
                ) { settings.cleanPlayer = it }
                switch(
                    id = "widgetGlass",
                    title = "Widget bergaya kaca",
                    description = "Latar widget musik dibuat tembus pandang",
                    checked = settings.widgetGlass,
                ) { settings.widgetGlass = it }
                slider(
                    id = "widgetGlassOpacity",
                    title = "Tebal latar widget",
                    valueLabel = "${(settings.widgetGlassOpacity * 100).roundToInt()}%",
                    value = settings.widgetGlassOpacity,
                    range = 0.1f..0.9f,
                    steps = 0,
                    enabled = settings.widgetGlass,
                ) { settings.widgetGlassOpacity = it }
                choice(
                    id = "widgetGlassTint",
                    title = "Warna kaca",
                    valueLabel = widgetTints.first { it.id == settings.widgetGlassTint }.label,
                    choices = widgetTints,
                    selectedChoiceId = settings.widgetGlassTint,
                    enabled = settings.widgetGlass,
                ) { settings.widgetGlassTint = it }
                choice(
                    id = "widgetButtonStyle",
                    title = "Gaya tombol widget",
                    valueLabel = widgetButtonStyles.first { it.id == settings.widgetButtonStyle }.label,
                    choices = widgetButtonStyles,
                    selectedChoiceId = settings.widgetButtonStyle,
                ) { settings.widgetButtonStyle = it }
                choice(
                    id = "widgetIconColor",
                    title = "Warna ikon widget",
                    valueLabel = widgetIconColors.first { it.id == settings.widgetIconColor }.label,
                    choices = widgetIconColors,
                    selectedChoiceId = settings.widgetIconColor,
                ) { settings.widgetIconColor = it }
            }
        }
    }
}

@Composable
private fun PerformanceHeader(
    modeLabel: String,
    note: String,
    active: Int,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(12.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2A1B22), Color(0xFF4A1F2E))))
            .padding(20.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("MODE PERFORMA", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f))
                Text(modeLabel, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Color.White)
                Text(note, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f))
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$active", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("/$PERF_TOTAL", style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.6f))
                }
                Text("efek", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
            }
        }
        Row(
            Modifier.fillMaxWidth().height(120.dp).padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            repeat(PERF_TOTAL) { index ->
                val on = index < active
                Box(
                    Modifier
                        .weight(1f)
                        .height((44 + index * 14).dp)
                        .clip(CircleShape)
                        .background(
                            if (on) Brush.verticalGradient(listOf(Color(0xFFFF5E8A), Color(0xFFFFB347))) else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.12f))),
                        ),
                )
            }
        }
        Text(
            "$active dari $PERF_TOTAL efek aktif",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun QualityTiles(
    selected: String,
    onSelect: (String) -> Unit,
) {
    val options = listOf(Triple("LOW", "Hemat", 1), Triple("AUTO", "Seimbang", 2), Triple("HIGH", "Tinggi", 3))
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { (id, label, level) ->
            val on = selected == id
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { onSelect(id) }
                    .padding(vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.height(36.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
                    listOf(12, 22, 34).forEachIndexed { i, h ->
                        Box(
                            Modifier
                                .width(8.dp)
                                .height(h.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (i < level) {
                                        if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                                    },
                                ),
                        )
                    }
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun SoundShapeEntry() {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MetrolistIcons.Outlined.Tune, contentDescription = null)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text("Bentuk suara", style = MaterialTheme.typography.bodyLarge)
            Text(Settings.shared.soundShapeName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(20.dp))
    }
    if (open) SoundShapeScreen { open = false }
}
