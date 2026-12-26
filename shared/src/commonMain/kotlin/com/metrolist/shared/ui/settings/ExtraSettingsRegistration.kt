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
            SettingsChoice("AUTO", stringResource(Res.string.ux_auto)),
            SettingsChoice("SAVER", stringResource(Res.string.ux_saver)),
            SettingsChoice("BALANCED", stringResource(Res.string.ux_balanced)),
            SettingsChoice("MAX", stringResource(Res.string.ux_max)),
            SettingsChoice("CUSTOM", stringResource(Res.string.ux_custom)),
        )
    val perfModeDescriptions =
        mapOf(
            "AUTO" to stringResource(Res.string.ux_desc_auto),
            "SAVER" to stringResource(Res.string.ux_desc_saver),
            "BALANCED" to stringResource(Res.string.ux_desc_balanced),
            "MAX" to stringResource(Res.string.ux_desc_max),
            "CUSTOM" to stringResource(Res.string.ux_desc_custom),
        )
    val editable = settings.performanceMode == "CUSTOM"
    page(
        id = SettingsPageId.PERFORMANCE,
        title = stringResource(Res.string.ux_performance),
        subtitle = stringResource(Res.string.ux_performance_sub),
        icon = MetrolistIcons.Filled.Speed,
        tone = SettingsTone.ORANGE,
        searchTerms = listOf("performa", stringResource(Res.string.ux_effects), "hemat", "kaca", "blur", "refresh rate"),
    ) {
        group("perfMode", stringResource(Res.string.ux_mode)) {
            custom(id = "perfHeader", title = stringResource(Res.string.ux_perf_mode)) {
                PerformanceHeader(
                    modeLabel = perfModeChoices.first { it.id == settings.performanceMode }.label,
                    note = perfModeDescriptions.getValue(settings.performanceMode),
                    active = performanceActiveCount(),
                )
            }
            choice(
                id = "performanceMode",
                title = stringResource(Res.string.ux_perf_mode),
                valueLabel = perfModeChoices.first { it.id == settings.performanceMode }.label,
                description = perfModeDescriptions.getValue(settings.performanceMode),
                choices = perfModeChoices,
                selectedChoiceId = settings.performanceMode,
            ) { applyPerformanceMode(it) }
            switch(
                id = "autoSaverOnPowerSave",
                title = stringResource(Res.string.ux_auto_saver_title),
                description = stringResource(Res.string.ux_auto_saver_desc),
                checked = settings.autoSaverOnPowerSave,
            ) { settings.autoSaverOnPowerSave = it }
        }
        group("perfDetail", stringResource(Res.string.ux_details), footer = if (editable) null else stringResource(Res.string.ux_change_via_custom)) {
            switch(
                id = "perfGlassBlur",
                title = stringResource(Res.string.ux_glass_blur),
                description = stringResource(Res.string.ux_glass_blur_desc),
                checked = settings.perfGlassBlur,
                enabled = editable,
            ) { settings.perfGlassBlur = it }
            switch(
                id = "perfGlassLens",
                title = stringResource(Res.string.ux_glass_lens),
                description = stringResource(Res.string.ux_glass_lens_desc),
                checked = settings.perfGlassLens,
                enabled = editable,
            ) { settings.perfGlassLens = it }
            switch(
                id = "perfLyricsBlur",
                title = stringResource(Res.string.ux_lyrics_blur),
                description = stringResource(Res.string.ux_lyrics_blur_desc),
                checked = settings.lyricsProgressiveBlur,
                enabled = editable,
            ) { settings.lyricsProgressiveBlur = it }
            switch(
                id = "perfAnimatedCover",
                title = stringResource(Res.string.ux_animated_cover),
                description = stringResource(Res.string.ux_animated_cover_desc),
                checked = settings.enableAnimatedCovers,
                enabled = editable,
            ) { settings.enableAnimatedCovers = it }
            switch(
                id = "perfAmbientMotion",
                title = stringResource(Res.string.ux_ambient_motion),
                description = stringResource(Res.string.ux_ambient_motion_desc),
                checked = settings.perfAmbientMotion,
                enabled = editable,
            ) { settings.perfAmbientMotion = it }
            if (host.platform == SettingsPlatform.ANDROID) {
                switch(
                    id = "perfHighRefresh",
                    title = stringResource(Res.string.ux_high_refresh),
                    description = stringResource(Res.string.ux_high_refresh_desc),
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
        title = stringResource(Res.string.ux_playback),
        subtitle = stringResource(Res.string.ux_playback_sub),
        icon = MetrolistIcons.Outlined.PlayArrow,
        tone = SettingsTone.ROSE,
        searchTerms = listOf("pemutaran", "kualitas", "crossfade", "ambient", "bentuk suara", "kerasnya lagu", "playback", "quality", "sound shape", "loudness"),
    ) {
        group("playQuality", stringResource(Res.string.ux_quality)) {
            custom(id = "playQualityTiles", title = stringResource(Res.string.ux_quality)) {
                QualityTiles(selected = settings.audioQuality) {
                    settings.audioQuality = it
                    host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                }
            }
        }
        group("playDuring", stringResource(Res.string.ux_while_playing)) {
            switch(
                id = "plusCrossfade",
                title = stringResource(Res.string.ux_between_songs),
                description = stringResource(Res.string.ux_between_songs_desc),
                checked = settings.crossfadeEnabled,
            ) {
                settings.crossfadeEnabled = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            slider(
                id = "plusCrossfadeDuration",
                title = stringResource(Res.string.ux_transition_len),
                valueLabel = stringResource(Res.string.ux_seconds, settings.crossfadeDuration.roundToInt()),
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
                title = stringResource(Res.string.ux_gapless),
                description = stringResource(Res.string.ux_gapless_desc),
                checked = settings.crossfadeGapless,
                enabled = settings.crossfadeEnabled,
            ) {
                settings.crossfadeGapless = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            switch(
                id = "plusPlayAlongside",
                title = stringResource(Res.string.ux_play_alongside),
                description = stringResource(Res.string.ux_play_alongside_desc),
                checked = settings.playAlongsideOtherApps,
            ) {
                settings.playAlongsideOtherApps = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
        }
        group("playOutput", stringResource(Res.string.ux_sound_output)) {
            custom(id = "plusSoundShape", title = stringResource(Res.string.ux_sound_shape)) { SoundShapeEntry() }
            switch(
                id = "plusNormalization",
                title = stringResource(Res.string.ux_loudness),
                description = stringResource(Res.string.ux_loudness_desc),
                checked = settings.audioNormalization,
            ) {
                settings.audioNormalization = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            choice(
                id = "plusLoudnessLevel",
                title = stringResource(Res.string.ux_loudness_target),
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
        group("playStart", stringResource(Res.string.ux_music_start)) {
            choice(
                id = "plusResume",
                title = stringResource(Res.string.ux_on_app_open),
                valueLabel = resumeChoices.first { it.id == settings.resumeOnOpenMode.name }.label,
                choices = resumeChoices,
                selectedChoiceId = settings.resumeOnOpenMode.name,
            ) { settings.resumeOnOpenMode = ResumeOnOpenMode.valueOf(it) }
        }
        group("playAmbient", stringResource(Res.string.ux_ambient_mode)) {
            switch(
                id = "ambientShowClock",
                title = stringResource(Res.string.ux_show_clock),
                checked = settings.ambientShowClock,
            ) { settings.ambientShowClock = it }
            switch(
                id = "ambientShowProgress",
                title = stringResource(Res.string.ux_show_progress),
                checked = settings.ambientShowProgress,
            ) { settings.ambientShowProgress = it }
            switch(
                id = "ambientKeepScreenOn",
                title = stringResource(Res.string.ux_keep_screen_on),
                description = stringResource(Res.string.ux_keep_screen_on_desc),
                checked = settings.ambientKeepScreenOn,
            ) { settings.ambientKeepScreenOn = it }
            val backgrounds = listOf(SettingsChoice("BLUR", stringResource(Res.string.ux_blurred_cover)), SettingsChoice("GRADIENT", stringResource(Res.string.ux_gradient)), SettingsChoice("BLACK", stringResource(Res.string.ux_black)))
            choice(
                id = "ambientBackground",
                title = stringResource(Res.string.ux_background),
                valueLabel = backgrounds.first { it.id == settings.ambientBackground }.label,
                choices = backgrounds,
                selectedChoiceId = settings.ambientBackground,
            ) { settings.ambientBackground = it }
            val clockStyles = listOf(SettingsChoice("BOLD", stringResource(Res.string.ux_bold)), SettingsChoice("THIN", stringResource(Res.string.ux_thin)), SettingsChoice("SERIF", "Serif"))
            choice(
                id = "ambientClockStyle",
                title = stringResource(Res.string.ux_clock_style),
                valueLabel = clockStyles.first { it.id == settings.ambientClockStyle }.label,
                choices = clockStyles,
                selectedChoiceId = settings.ambientClockStyle,
            ) { settings.ambientClockStyle = it }
            slider(
                id = "ambientClockSize",
                title = stringResource(Res.string.ux_clock_size),
                valueLabel = "${settings.ambientClockSize.roundToInt()}",
                value = settings.ambientClockSize,
                range = 48f..120f,
                steps = 0,
            ) { settings.ambientClockSize = it }
            slider(
                id = "ambientDim",
                title = stringResource(Res.string.ux_dim_bg),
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
            SettingsChoice("DARK", stringResource(Res.string.ux_dark)),
            SettingsChoice("OBSIDIAN", "Obsidian"),
            SettingsChoice("LIGHT", stringResource(Res.string.ux_light)),
            SettingsChoice("ACCENT", stringResource(Res.string.ux_theme_color)),
        )
    val widgetButtonStyles =
        listOf(
            SettingsChoice("NONE", stringResource(Res.string.ux_no_bg)),
            SettingsChoice("PLAIN", stringResource(Res.string.ux_all_plain)),
            SettingsChoice("GLASS", stringResource(Res.string.ux_glass_bg)),
            SettingsChoice("COLOR", stringResource(Res.string.ux_colored_bg)),
        )
    val widgetIconColors =
        listOf(
            SettingsChoice("AUTO", stringResource(Res.string.ux_auto)),
            SettingsChoice("WHITE", stringResource(Res.string.ux_white)),
            SettingsChoice("BLACK", stringResource(Res.string.ux_black)),
            SettingsChoice("ALBUM", stringResource(Res.string.ux_album_color)),
        )
    page(
        id = SettingsPageId.GLASS_CUSTOM,
        title = stringResource(Res.string.ux_glass_widgets),
        subtitle = stringResource(Res.string.ux_glass_widgets_sub),
        icon = MetrolistIcons.Outlined.Palette,
        tone = SettingsTone.PURPLE,
        searchTerms = listOf("kaca", "glass", "blur", "widget", "transparan", "transparent"),
    ) {
        val glassNow = Triple(settings.glassBlurRadius, settings.glassTintStrength, settings.glassRimStrength)
        val glassPresets =
            mapOf(
                "soft" to Triple(28f, 0.14f, 1f),
                "clear" to Triple(12f, 0.06f, 1.5f),
                "dense" to Triple(44f, 0.26f, 0.7f),
                "obsidian" to Triple(20f, 0.10f, 1.15f),
            )

        fun activeMark(key: String) = if (glassPresets[key] == glassNow) "✓" else null
        group("glassLook", stringResource(Res.string.ux_glass_look)) {
            switch(
                id = "glassLookEnabled",
                title = "Liquid Glass",
                description = stringResource(Res.string.ux_glass_look_desc),
                checked = settings.liquidGlass,
            ) {
                settings.liquidGlass = it
                settings.floatingNavBar = it
            }
            action(id = "glassPresetSoft", title = stringResource(Res.string.ux_preset_soft), description = stringResource(Res.string.ux_preset_soft_desc), valueLabel = activeMark("soft")) {
                settings.glassBlurRadius = 28f
                settings.glassTintStrength = 0.14f
                settings.glassRimStrength = 1f
            }
            action(id = "glassPresetClear", title = stringResource(Res.string.ux_preset_clear), description = stringResource(Res.string.ux_preset_clear_desc), valueLabel = activeMark("clear")) {
                settings.glassBlurRadius = 12f
                settings.glassTintStrength = 0.06f
                settings.glassRimStrength = 1.5f
            }
            action(id = "glassPresetDense", title = stringResource(Res.string.ux_preset_dense), description = stringResource(Res.string.ux_preset_dense_desc), valueLabel = activeMark("dense")) {
                settings.glassBlurRadius = 44f
                settings.glassTintStrength = 0.26f
                settings.glassRimStrength = 0.7f
            }
            action(
                id = "glassPresetObsidian",
                title = "Obsidian",
                description = stringResource(Res.string.ux_preset_obsidian_desc),
                valueLabel = activeMark("obsidian"),
            ) {
                settings.glassBlurRadius = 20f
                settings.glassTintStrength = 0.10f
                settings.glassRimStrength = 1.15f
            }
            action(
                id = "glassPresetReset",
                title = stringResource(Res.string.ux_preset_reset),
                description = stringResource(Res.string.ux_preset_reset_desc),
            ) {
                settings.glassBlurRadius = 28f
                settings.glassTintStrength = 0.14f
                settings.glassRimStrength = 1f
                settings.liquidGlass = true
                settings.floatingNavBar = true
            }
            action(
                id = "glassPresetSaveMine",
                title = stringResource(Res.string.ux_preset_mine_save),
                description = stringResource(Res.string.ux_preset_mine_save_desc),
            ) {
                settings.glassCustomPreset = "${settings.glassBlurRadius};${settings.glassTintStrength};${settings.glassRimStrength}"
            }
            action(
                id = "glassPresetUseMine",
                title = stringResource(Res.string.ux_preset_mine_use),
                description = stringResource(Res.string.ux_preset_mine_use_desc),
            ) {
                val saved = settings.glassCustomPreset.split(";").mapNotNull { it.toFloatOrNull() }
                if (saved.size == 3) {
                    settings.glassBlurRadius = saved[0].coerceIn(4f, 60f)
                    settings.glassTintStrength = saved[1].coerceIn(0f, 0.4f)
                    settings.glassRimStrength = saved[2].coerceIn(0f, 2f)
                }
            }
            slider(
                id = "glassBlurRadius",
                title = stringResource(Res.string.ux_blur_strength),
                valueLabel = "${settings.glassBlurRadius.roundToInt()}",
                value = settings.glassBlurRadius,
                range = 4f..60f,
                steps = 0,
                enabled = settings.liquidGlass,
            ) { settings.glassBlurRadius = it }
            slider(
                id = "glassTintStrength",
                title = stringResource(Res.string.ux_tint_thickness),
                valueLabel = "${(settings.glassTintStrength * 100).roundToInt()}%",
                value = settings.glassTintStrength,
                range = 0f..0.4f,
                steps = 0,
                enabled = settings.liquidGlass,
            ) { settings.glassTintStrength = it }
            slider(
                id = "glassRimStrength",
                title = stringResource(Res.string.ux_rim_brightness),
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
                title = stringResource(Res.string.ux_player_widget),
                footer = stringResource(Res.string.ux_widget_footer),
            ) {
                switch(
                    id = "cleanPlayer",
                    title = stringResource(Res.string.ux_plain_player),
                    description = stringResource(Res.string.ux_plain_player_desc),
                    checked = settings.cleanPlayer,
                ) { settings.cleanPlayer = it }
                switch(
                    id = "widgetGlass",
                    title = stringResource(Res.string.ux_widget_glass),
                    description = stringResource(Res.string.ux_widget_glass_desc),
                    checked = settings.widgetGlass,
                ) { settings.widgetGlass = it }
                slider(
                    id = "widgetGlassOpacity",
                    title = stringResource(Res.string.ux_widget_opacity),
                    valueLabel = "${(settings.widgetGlassOpacity * 100).roundToInt()}%",
                    value = settings.widgetGlassOpacity,
                    range = 0.1f..0.9f,
                    steps = 0,
                    enabled = settings.widgetGlass,
                ) { settings.widgetGlassOpacity = it }
                choice(
                    id = "widgetGlassTint",
                    title = stringResource(Res.string.ux_glass_color),
                    valueLabel = widgetTints.firstOrNull { it.id == settings.widgetGlassTint }?.label ?: settings.widgetGlassTint,
                    choices = widgetTints,
                    selectedChoiceId = settings.widgetGlassTint,
                    enabled = settings.widgetGlass,
                ) { settings.widgetGlassTint = it }
                choice(
                    id = "widgetButtonStyle",
                    title = stringResource(Res.string.ux_widget_button_style),
                    valueLabel = widgetButtonStyles.first { it.id == settings.widgetButtonStyle }.label,
                    choices = widgetButtonStyles,
                    selectedChoiceId = settings.widgetButtonStyle,
                ) { settings.widgetButtonStyle = it }
                choice(
                    id = "widgetIconColor",
                    title = stringResource(Res.string.ux_widget_icon_color),
                    valueLabel = widgetIconColors.first { it.id == settings.widgetIconColor }.label,
                    choices = widgetIconColors,
                    selectedChoiceId = settings.widgetIconColor,
                ) { settings.widgetIconColor = it }
            }
            group(
                id = "streakReminderGroup",
                title = stringResource(Res.string.streak_reminder_group),
                footer = stringResource(Res.string.streak_reminder_footer),
            ) {
                switch(
                    id = "streakReminderEnabled",
                    title = stringResource(Res.string.streak_reminder_title),
                    description = stringResource(Res.string.streak_reminder_desc),
                    checked = settings.streakReminderEnabled,
                ) { settings.streakReminderEnabled = it }
                val reminderHours = listOf(18, 19, 20, 21, 22).map { SettingsChoice(it.toString(), "$it:00") }
                choice(
                    id = "streakReminderHour",
                    title = stringResource(Res.string.streak_reminder_time),
                    valueLabel = "${settings.streakReminderHour}:00",
                    choices = reminderHours,
                    selectedChoiceId = settings.streakReminderHour.toString(),
                    enabled = settings.streakReminderEnabled,
                ) { settings.streakReminderHour = it.toIntOrNull() ?: 20 }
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
                Text(stringResource(Res.string.ux_perf_mode_caps), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f))
                Text(modeLabel, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = Color.White)
                Text(note, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f))
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$active", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("/$PERF_TOTAL", style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.6f))
                }
                Text(stringResource(Res.string.ux_effects), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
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
            stringResource(Res.string.ux_effects_active, active, PERF_TOTAL),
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
    val options = listOf(Triple("LOW", stringResource(Res.string.ux_saver), 1), Triple("AUTO", stringResource(Res.string.ux_balanced), 2), Triple("HIGH", stringResource(Res.string.ux_high), 3))
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { (id, label, level) ->
            val on = selected == id
            // primaryContainer equals surfaceContainerHighest in the black theme, so the chosen tile used primary instead.
            val content = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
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
                                    if (i < level) content else content.copy(alpha = 0.25f),
                                ),
                        )
                    }
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = content,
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
            Text(stringResource(Res.string.ux_sound_shape), style = MaterialTheme.typography.bodyLarge)
            Text(Settings.shared.soundShapeName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(20.dp))
    }
    if (open) SoundShapeScreen { open = false }
}
