/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@file:Suppress("FunctionName", "ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.settings.KeepScreenOnMode
import com.metrolist.shared.settings.LoudnessLevel
import com.metrolist.shared.settings.ResumeOnOpenMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.ExpressiveSwitch
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.utils.formatPlaybackPitch
import com.metrolist.shared.utils.formatPlaybackSpeed
import com.metrolist.shared.utils.playbackPitchToSemitones
import com.metrolist.shared.utils.semitonesToPlaybackPitch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun SettingsUiRegistryBuilder.registerPlaybackSettings(host: SharedSettingsHost) {
    val settings = Settings.shared
    val audioQualityChoices =
        listOf(
            SettingsChoice("LOW", stringResource(Res.string.audio_quality_low)),
            SettingsChoice("AUTO", stringResource(Res.string.audio_quality_auto)),
            SettingsChoice("HIGH", stringResource(Res.string.audio_quality_high)),
        )
    val loudnessLevelChoices =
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
    page(
        id = SettingsPageId.PLAYER,
        title = stringResource(Res.string.player_settings_title),
        subtitle = stringResource(Res.string.settings_player_audio_description),
        icon = MetrolistIcons.Outlined.PlayArrow,
        tone = SettingsTone.ROSE,
    ) {
        if (host.platform != SettingsPlatform.IOS) {
            group("cast", stringResource(Res.string.settings_cast_title)) {
                switch(
                    id = "castEnabled",
                    title = stringResource(Res.string.settings_cast_title),
                    description = stringResource(Res.string.cast_description),
                    checked = settings.castEnabled,
                ) {
                    settings.castEnabled = it
                }
                if (host.platform == SettingsPlatform.ANDROID) {
                    inlineSlider(
                        id = "castVolumeStep",
                        title = stringResource(Res.string.cast_volume_step),
                        description = stringResource(Res.string.cast_volume_step_description),
                        valueLabel = "${settings.castVolumeStep}${stringResource(Res.string.percent_symbol)}",
                        value = settings.castVolumeStep.toFloat(),
                        defaultValue = settings.defaultValue(settings::castVolumeStep).toFloat(),
                        range = 1f..10f,
                        steps = 8,
                        enabled = settings.castEnabled,
                    ) { settings.castVolumeStep = it.roundToInt() }
                }
            }
        }
        group("audio", stringResource(Res.string.general)) {
            if (host.platform == SettingsPlatform.ANDROID) {
                val manualQualityChoices =
                    listOf(
                        SettingsChoice("LOW", stringResource(Res.string.audio_quality_low)),
                        SettingsChoice("HIGH", stringResource(Res.string.audio_quality_high)),
                    )
                val isAutoAudio = settings.audioQuality == "AUTO"
                custom(
                    id = "autoAudioQuality",
                    title = stringResource(Res.string.audio_quality_auto_toggle),
                    description = stringResource(Res.string.audio_quality_auto_desc),
                ) { onSettingValueChanged ->
                    AutoQualityToggleRow(
                        title = stringResource(Res.string.audio_quality_auto_toggle),
                        description = stringResource(Res.string.audio_quality_auto_desc),
                        settingsTitle = stringResource(Res.string.audio_quality_auto_settings),
                        checked = isAutoAudio,
                        wifiQuality = settings.audioQualityWifi,
                        mobileQuality = settings.audioQualityMobile,
                        choices = audioQualityChoices,
                        onCheckedChange = { enabled ->
                            settings.audioQuality =
                                if (enabled) {
                                    "AUTO"
                                } else {
                                    settings.audioQualityWifi.takeIf { it == "LOW" || it == "HIGH" } ?: "HIGH"
                                }
                            host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                            onSettingValueChanged()
                        },
                        onWifiQualitySelected = {
                            settings.audioQualityWifi = it
                            host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                            onSettingValueChanged()
                        },
                        onMobileQualitySelected = {
                            settings.audioQualityMobile = it
                            host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                            onSettingValueChanged()
                        },
                    )
                }
                choice(
                    id = "audioQuality",
                    title = stringResource(Res.string.audio_quality),
                    valueLabel =
                        if (isAutoAudio) {
                            stringResource(Res.string.audio_quality_auto)
                        } else {
                            manualQualityChoices.firstOrNull { it.id == settings.audioQuality }?.label
                        },
                    choices = manualQualityChoices,
                    selectedChoiceId = settings.audioQuality,
                    description = stringResource(Res.string.settings_audio_quality_summary),
                    enabled = !isAutoAudio,
                ) {
                    settings.audioQuality = it
                    host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                }

                val isAutoDownload = settings.downloadQuality == "AUTO"
                custom(
                    id = "autoDownloadQuality",
                    title = stringResource(Res.string.download_quality_auto_toggle),
                    description = stringResource(Res.string.download_quality_auto_desc),
                ) { onSettingValueChanged ->
                    AutoQualityToggleRow(
                        title = stringResource(Res.string.download_quality_auto_toggle),
                        description = stringResource(Res.string.download_quality_auto_desc),
                        settingsTitle = stringResource(Res.string.download_quality_auto_settings),
                        checked = isAutoDownload,
                        wifiQuality = settings.downloadQualityWifi,
                        mobileQuality = settings.downloadQualityMobile,
                        choices = audioQualityChoices,
                        onCheckedChange = { enabled ->
                            settings.downloadQuality =
                                if (enabled) {
                                    "AUTO"
                                } else {
                                    settings.downloadQualityWifi.takeIf { it == "LOW" || it == "HIGH" } ?: "HIGH"
                                }
                            onSettingValueChanged()
                        },
                        onWifiQualitySelected = {
                            settings.downloadQualityWifi = it
                            onSettingValueChanged()
                        },
                        onMobileQualitySelected = {
                            settings.downloadQualityMobile = it
                            onSettingValueChanged()
                        },
                    )
                }
                choice(
                    id = "downloadQuality",
                    title = stringResource(Res.string.download_quality),
                    valueLabel =
                        if (isAutoDownload) {
                            stringResource(Res.string.audio_quality_auto)
                        } else {
                            manualQualityChoices.firstOrNull { it.id == settings.downloadQuality }?.label
                        },
                    choices = manualQualityChoices,
                    selectedChoiceId = settings.downloadQuality,
                    description = stringResource(Res.string.settings_audio_quality_summary),
                    enabled = !isAutoDownload,
                ) {
                    settings.downloadQuality = it
                }
            } else {
                choice(
                    id = "audioQuality",
                    title = stringResource(Res.string.audio_quality),
                    valueLabel = audioQualityChoices.firstOrNull { it.id == settings.audioQuality }?.label,
                    choices = audioQualityChoices,
                    selectedChoiceId = settings.audioQuality,
                    description = stringResource(Res.string.settings_audio_quality_summary),
                ) {
                    settings.audioQuality = it
                    host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                }
            }
            if (host.platform != SettingsPlatform.IOS) {
                switch(
                    id = "sponsorBlockEnabled",
                    title = stringResource(Res.string.sponsorblock_podcasts),
                    description = stringResource(Res.string.sponsorblock_podcasts_description),
                    checked = settings.sponsorBlockEnabled,
                ) { settings.sponsorBlockEnabled = it }
            }
            switch(
                id = "skipSilence",
                title = stringResource(Res.string.skip_silence),
                description = stringResource(Res.string.skip_silence_desc),
                checked = settings.skipSilence,
            ) {
                settings.skipSilence = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            if (host.platform != SettingsPlatform.IOS) {
                switch(
                    id = "skipSilenceInstant",
                    title = stringResource(Res.string.skip_silence_instant),
                    description =
                        if (settings.skipSilence) {
                            stringResource(Res.string.skip_silence_instant_desc)
                        } else {
                            stringResource(Res.string.settings_requires_enabled, stringResource(Res.string.skip_silence))
                        },
                    checked = settings.skipSilenceInstant,
                    enabled = settings.skipSilence,
                ) {
                    settings.skipSilenceInstant = it
                    host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                }
            }
            switch(
                id = "keepPausedOnSongChange",
                title = stringResource(Res.string.keep_paused_on_song_change),
                description = stringResource(Res.string.keep_paused_on_song_change_description),
                checked = settings.keepPausedOnSongChange,
            ) { settings.keepPausedOnSongChange = it }
            switch(
                id = "autoSkipOnError",
                title = stringResource(Res.string.auto_skip_next_on_error),
                description = stringResource(Res.string.auto_skip_next_on_error_desc),
                checked = settings.autoSkipNextOnError,
            ) { settings.autoSkipNextOnError = it }
            inlineSlider(
                id = "seekDuration",
                title = stringResource(Res.string.seek_duration),
                description =
                    stringResource(
                        when (host.platform) {
                            SettingsPlatform.DESKTOP -> Res.string.seek_duration_description
                            SettingsPlatform.ANDROID -> Res.string.seek_duration_description_android
                            SettingsPlatform.IOS -> Res.string.seek_duration_description_skip_controls
                        },
                    ),
                valueLabel = stringResource(Res.string.settings_seconds_value, settings.seekDurationSeconds),
                value = settings.seekDurationSeconds.toFloat(),
                defaultValue = settings.defaultValue(settings::seekDurationSeconds).toFloat(),
                range = 5f..30f,
                steps = 4,
            ) { settings.seekDurationSeconds = it.roundToInt() }
            if (host.platform != SettingsPlatform.DESKTOP) {
                switch(
                    id = "seekExtraSeconds",
                    title = stringResource(Res.string.seek_seconds_addup),
                    description = stringResource(Res.string.seek_seconds_addup_desc),
                    checked = settings.seekExtraSeconds,
                ) { settings.seekExtraSeconds = it }
            }
            switch(
                id = "varispeed",
                title = stringResource(Res.string.varispeed),
                description = stringResource(Res.string.varispeed_description),
                checked = settings.varispeed,
            ) { enabled ->
                settings.varispeed = enabled
                if (enabled) {
                    settings.playbackPitch = settings.playbackSpeed
                    host.onFloatSettingChanged(SettingsChangeEffect.PLAYBACK_PITCH, settings.playbackPitch)
                }
            }
            if (host.platform == SettingsPlatform.ANDROID) {
                switch(
                    id = "audioTrackPlaybackParams",
                    title = stringResource(Res.string.audio_track_playback_params),
                    description = stringResource(Res.string.audio_track_playback_params_description),
                    checked = settings.audioTrackPlaybackParams,
                ) { settings.audioTrackPlaybackParams = it }
            }
            if (host.platform == SettingsPlatform.DESKTOP) {
                val playbackSpeed = host.playbackSpeedOverride ?: settings.playbackSpeed
                inlineSlider(
                    id = "playbackSpeed",
                    title = stringResource(Res.string.playback_speed),
                    description = host.playbackSpeedDescription,
                    valueLabel = stringResource(Res.string.playback_speed_value, formatPlaybackSpeed(playbackSpeed)),
                    value = playbackSpeed.coerceIn(0.5f, 2f),
                    defaultValue = settings.defaultValue(settings::playbackSpeed),
                    range = 0.5f..2f,
                    steps = 29,
                    enabled = host.playbackSpeedEnabled,
                ) { value ->
                    val rounded = (value * 20).roundToInt() / 20f
                    settings.playbackSpeed = rounded
                    host.onFloatSettingChanged(SettingsChangeEffect.PLAYBACK_SPEED, rounded)
                    if (settings.varispeed) {
                        settings.playbackPitch = rounded
                        host.onFloatSettingChanged(SettingsChangeEffect.PLAYBACK_PITCH, rounded)
                    }
                }
                if (!settings.varispeed) {
                    val playbackPitchSemitones = playbackPitchToSemitones(settings.playbackPitch)
                    inlineSlider(
                        id = "playbackPitch",
                        title = stringResource(Res.string.playback_pitch),
                        valueLabel = formatPlaybackPitch(playbackPitchSemitones),
                        value = playbackPitchSemitones,
                        defaultValue = playbackPitchToSemitones(settings.defaultValue(settings::playbackPitch)),
                        range = -12f..12f,
                        steps = 479,
                    ) { value ->
                        val semitones = (value * 20).roundToInt() / 20f
                        settings.playbackPitch = semitonesToPlaybackPitch(semitones)
                        host.onFloatSettingChanged(SettingsChangeEffect.PLAYBACK_PITCH, settings.playbackPitch)
                    }
                }
            }
        }
        group("sound", stringResource(Res.string.settings_sound)) {
            switch(
                "audioNormalization",
                stringResource(Res.string.audio_normalization),
                checked = settings.audioNormalization,
                description = stringResource(Res.string.settings_normalization_summary),
            ) {
                settings.audioNormalization = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            choice(
                id = "loudnessLevel",
                title = stringResource(Res.string.loudness_level),
                valueLabel = loudnessLevelChoices.first { it.id == settings.loudnessLevel.name }.label,
                choices = loudnessLevelChoices,
                selectedChoiceId = settings.loudnessLevel.name,
                enabled = settings.audioNormalization,
                description = stringResource(Res.string.settings_loudness_target_summary),
            ) {
                settings.loudnessLevel = LoudnessLevel.valueOf(it)
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            if (SettingsPageId.EQUALIZER in host.availablePages) {
                navigation(
                    "equalizer",
                    stringResource(Res.string.metroeq),
                    SettingsPageId.EQUALIZER,
                    description = stringResource(Res.string.settings_equalizer_overview),
                )
            }
            switch(
                id = "crossfadeEnabled",
                title = stringResource(Res.string.crossfade),
                description = stringResource(Res.string.track_transition_fade_desc),
                checked = settings.crossfadeEnabled,
            ) {
                settings.crossfadeEnabled = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            inlineSlider(
                id = "crossfadeDuration",
                title = stringResource(Res.string.crossfade_duration),
                valueLabel =
                    pluralStringResource(
                        Res.plurals.seconds,
                        settings.crossfadeDuration.roundToInt(),
                        settings.crossfadeDuration.roundToInt(),
                    ),
                value = settings.crossfadeDuration,
                defaultValue = settings.defaultValue(settings::crossfadeDuration),
                range = 1f..15f,
                steps = 13,
                enabled = settings.crossfadeEnabled,
            ) {
                settings.crossfadeDuration = it.roundToInt().toFloat()
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
            switch(
                id = "crossfadeGapless",
                title = stringResource(Res.string.crossfade_gapless),
                description = stringResource(Res.string.crossfade_gapless_desc),
                checked = settings.crossfadeGapless,
                enabled = settings.crossfadeEnabled,
            ) {
                settings.crossfadeGapless = it
                host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
            }
        }
        group("queue", stringResource(Res.string.queue)) {
            switch(
                id = "legacyShuffle",
                title = stringResource(Res.string.legacy_shuffle),
                description = stringResource(Res.string.legacy_shuffle_desc),
                checked = settings.useLegacyShuffle,
            ) { settings.useLegacyShuffle = it }
            switch(
                id = "persistentQueue",
                title = stringResource(Res.string.persistent_queue),
                description = stringResource(Res.string.persistent_queue_desc),
                checked = settings.persistentQueue,
            ) { settings.persistentQueue = it }
            if (settings.persistentQueue) {
                val resumeChoices =
                    listOf(
                        SettingsChoice(ResumeOnOpenMode.NOTHING.name, stringResource(Res.string.resume_on_open_nothing)),
                        SettingsChoice(ResumeOnOpenMode.CONTINUE.name, stringResource(Res.string.resume_on_open_continue)),
                        SettingsChoice(ResumeOnOpenMode.ASK.name, stringResource(Res.string.prompt_continue_playback)),
                    )
                choice(
                    id = "resumeOnOpenMode",
                    title = stringResource(Res.string.resume_on_open_title),
                    valueLabel = resumeChoices.first { it.id == settings.resumeOnOpenMode.name }.label,
                    choices = resumeChoices,
                    selectedChoiceId = settings.resumeOnOpenMode.name,
                    description = stringResource(Res.string.settings_resume_prompt_summary),
                ) { settings.resumeOnOpenMode = ResumeOnOpenMode.valueOf(it) }
            }
            switch(
                id = "persistentShuffle",
                title = stringResource(Res.string.persistent_shuffle_title),
                description = stringResource(Res.string.persistent_shuffle_desc),
                checked = settings.persistentShuffleAcrossQueues,
            ) { settings.persistentShuffleAcrossQueues = it }
            switch(
                id = "preventDuplicates",
                title = stringResource(Res.string.prevent_duplicate_tracks_in_queue),
                description = stringResource(Res.string.prevent_duplicate_tracks_in_queue_desc),
                checked = settings.preventDuplicateTracksInQueue,
            ) { settings.preventDuplicateTracksInQueue = it }
            switch(
                id = "autoLoadMore",
                title = stringResource(Res.string.auto_load_more),
                description = stringResource(Res.string.auto_load_more_desc),
                checked = settings.autoLoadMore,
            ) { settings.autoLoadMore = it }
            switch(
                id = "classicRecommendations",
                title = stringResource(Res.string.classic_recommendations),
                description =
                    stringResource(
                        if (host.platform == SettingsPlatform.DESKTOP) {
                            Res.string.classic_recommendations_desc_desktop
                        } else {
                            Res.string.classic_recommendations_desc
                        },
                    ),
                checked = settings.classicRecommendations,
            ) { settings.classicRecommendations = it }
            switch(
                id = "rememberShuffleRepeat",
                title = stringResource(Res.string.remember_shuffle_and_repeat),
                description = stringResource(Res.string.remember_shuffle_and_repeat_desc),
                checked = settings.rememberShuffleAndRepeat,
            ) { settings.rememberShuffleAndRepeat = it }
            switch(
                id = "autoDownloadOnLike",
                title = stringResource(Res.string.auto_download_on_like),
                checked = settings.autoDownloadOnLike,
            ) { enabled ->
                if (host.platform == SettingsPlatform.ANDROID) {
                    host.onSettingChanged(SettingsChangeEffect.AUTO_DOWNLOAD_ON_LIKE, enabled)
                } else {
                    settings.autoDownloadOnLike = enabled
                }
            }
            if (host.platform != SettingsPlatform.IOS) {
                switch(
                    id = "autoDownloadSavedCollections",
                    title = stringResource(Res.string.auto_download_saved_collections),
                    checked = settings.autoDownloadSavedCollections,
                ) { enabled ->
                    if (host.platform == SettingsPlatform.ANDROID) {
                        host.onSettingChanged(SettingsChangeEffect.AUTO_DOWNLOAD_SAVED_COLLECTIONS, enabled)
                    } else {
                        settings.autoDownloadSavedCollections = enabled
                    }
                }
            }
        }
        if (host.platform != SettingsPlatform.DESKTOP) {
            group("device", stringResource(Res.string.appearance_misc)) {
                if (host.platform == SettingsPlatform.ANDROID) {
                    switch(
                        "stopOnTaskClear",
                        stringResource(Res.string.stop_music_on_task_clear),
                        checked = settings.stopMusicOnTaskClear,
                        description = stringResource(Res.string.settings_stop_on_close_summary),
                    ) {
                        settings.stopMusicOnTaskClear = it
                    }
                    switch(
                        id = "resumeOnBluetoothConnect",
                        title = stringResource(Res.string.resume_on_bluetooth_connect),
                        description = stringResource(Res.string.resume_on_bluetooth_connect_desc),
                        checked = settings.resumeOnBluetoothConnect,
                    ) { settings.resumeOnBluetoothConnect = it }
                }
                switch(
                    id = "pauseOnMute",
                    title = stringResource(Res.string.pause_music_when_media_is_muted),
                    description = stringResource(Res.string.pause_music_when_media_is_muted_desc),
                    checked = settings.pauseOnMute,
                ) { settings.pauseOnMute = it }
                val choices =
                    listOf(
                        SettingsChoice(KeepScreenOnMode.NEVER.name, stringResource(Res.string.none)),
                        SettingsChoice(KeepScreenOnMode.PLAYER.name, stringResource(Res.string.appearance_player)),
                        SettingsChoice(KeepScreenOnMode.LYRICS.name, stringResource(Res.string.lyrics)),
                        SettingsChoice(
                            KeepScreenOnMode.PLAYER_AND_LYRICS.name,
                            stringResource(
                                Res.string.keep_screen_on_both,
                                stringResource(Res.string.lyrics),
                                stringResource(Res.string.appearance_player),
                            ),
                        ),
                    )
                choice(
                    id = "keepScreenOnMode",
                    title = stringResource(Res.string.keep_screen_on),
                    valueLabel = choices.first { it.id == settings.keepScreenOnMode.name }.label,
                    choices = choices,
                    selectedChoiceId = settings.keepScreenOnMode.name,
                    description = stringResource(Res.string.settings_screen_awake_summary),
                ) { settings.keepScreenOnMode = KeepScreenOnMode.valueOf(it) }
            }
        }
    }
}

@Composable
private fun AutoQualityToggleRow(
    title: String,
    description: String,
    settingsTitle: String,
    checked: Boolean,
    wifiQuality: String,
    mobileQuality: String,
    choices: List<SettingsChoice>,
    onCheckedChange: (Boolean) -> Unit,
    onWifiQualitySelected: (String) -> Unit,
    onMobileQualitySelected: (String) -> Unit,
) {
    var showConfigDialog by remember { mutableStateOf(false) }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .toggleable(
                    value = checked,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        IconButton(
            onClick = { showConfigDialog = true },
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(
                imageVector = MetrolistIcons.Outlined.Settings,
                contentDescription = settingsTitle,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        ExpressiveSwitch(checked = checked, onCheckedChange = null)
    }

    if (showConfigDialog) {
        AutoQualityConfigDialog(
            title = settingsTitle,
            wifiQuality = wifiQuality,
            mobileQuality = mobileQuality,
            choices = choices,
            onWifiQualitySelected = onWifiQualitySelected,
            onMobileQualitySelected = onMobileQualitySelected,
            onDismiss = { showConfigDialog = false },
        )
    }
}

@Composable
private fun AutoQualityConfigDialog(
    title: String,
    wifiQuality: String,
    mobileQuality: String,
    choices: List<SettingsChoice>,
    onWifiQualitySelected: (String) -> Unit,
    onMobileQualitySelected: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                QualityOptionChips(
                    label = stringResource(Res.string.quality_on_wifi),
                    selectedId = wifiQuality,
                    choices = choices,
                    onSelected = onWifiQualitySelected,
                )
                QualityOptionChips(
                    label = stringResource(Res.string.quality_on_mobile_data),
                    selectedId = mobileQuality,
                    choices = choices,
                    onSelected = onMobileQualitySelected,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.done))
            }
        },
    )
}

@Composable
private fun QualityOptionChips(
    label: String,
    selectedId: String,
    choices: List<SettingsChoice>,
    onSelected: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { choice ->
                FilterChip(
                    selected = choice.id == selectedId,
                    onClick = { onSelected(choice.id) },
                    label = { Text(choice.label) },
                )
            }
        }
    }
}
