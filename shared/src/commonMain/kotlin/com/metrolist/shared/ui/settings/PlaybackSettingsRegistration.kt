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

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.playback.MIXING_BAR_COUNTS
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.settings.KeepScreenOnMode
import com.metrolist.shared.settings.LoudnessLevel
import com.metrolist.shared.settings.MusicVideoQuality
import com.metrolist.shared.settings.ResumeOnOpenMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.mixingTitle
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
    var confirmAutomixMobileData by remember { mutableStateOf(false) }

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
    val outputChoices =
        buildList {
            add(SettingsChoice("", stringResource(Res.string.audio_output_system_default)))
            host.audioOutputDevices.mapTo(this) { SettingsChoice(it.id, it.name) }
            // Playback returns to a disconnected device when it comes back, so keep it as the visible choice.
            if (none { it.id == settings.audioOutputDevice }) {
                val name = settings.audioOutputDeviceName.ifEmpty { settings.audioOutputDevice }
                add(SettingsChoice(settings.audioOutputDevice, stringResource(Res.string.audio_output_disconnected, name)))
            }
        }
    page(
        id = SettingsPageId.PLAYER,
        title = stringResource(Res.string.player_settings_title),
        subtitle = stringResource(Res.string.settings_player_audio_description),
        icon = MetrolistIcons.Outlined.PlayArrow,
        tone = SettingsTone.ROSE,
    ) {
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

        group("audio", stringResource(Res.string.general)) {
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
            if (host.platform != SettingsPlatform.IOS) musicVideoQualitySetting()
            if (host.platform == SettingsPlatform.DESKTOP) {
                choice(
                    id = "audioOutputDevice",
                    title = stringResource(Res.string.audio_output_device),
                    valueLabel = outputChoices.first { it.id == settings.audioOutputDevice }.label,
                    choices = outputChoices,
                    selectedChoiceId = settings.audioOutputDevice,
                ) { id ->
                    // A disconnected device keeps the name it had when it was chosen.
                    host.audioOutputDevices.find { it.id == id }?.let { settings.audioOutputDeviceName = it.name }
                    settings.audioOutputDevice = id
                    host.onSettingChanged(SettingsChangeEffect.AUDIO, null)
                }
            }
            switch(
                id = "sponsorBlockEnabled",
                title = stringResource(Res.string.sponsorblock_podcasts),
                description = stringResource(Res.string.sponsorblock_podcasts_description),
                checked = settings.sponsorBlockEnabled,
            ) { settings.sponsorBlockEnabled = it }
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
            if (host.platform == SettingsPlatform.ANDROID) {
                switch(
                    id = "playAlongsideOtherApps",
                    title = stringResource(Res.string.play_alongside_other_apps),
                    description = stringResource(Res.string.play_alongside_other_apps_description),
                    checked = settings.playAlongsideOtherApps,
                ) { settings.playAlongsideOtherApps = it }
            }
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
            val globalMix = Automix.isSupported && settings.globalMixEnabled
            if (Automix.isSupported) {
                switch(
                    id = "globalMixEnabled",
                    title = stringResource(Res.string.global_mix),
                    description = stringResource(Res.string.global_mix_desc),
                    checked = settings.globalMixEnabled,
                    enabled = settings.crossfadeEnabled,
                ) { settings.globalMixEnabled = it }
                val barChoices =
                    MIXING_BAR_COUNTS.map { bars ->
                        SettingsChoice(bars.toString(), pluralStringResource(Res.plurals.mixing_bars, bars, bars))
                    }
                val selectedBars = barChoices.firstOrNull { it.id == settings.globalMixBars.toString() } ?: barChoices[1]
                choice(
                    id = "globalMixBars",
                    title = stringResource(Res.string.global_mix_length),
                    description = stringResource(Res.string.global_mix_length_desc),
                    valueLabel = selectedBars.label,
                    choices = barChoices,
                    selectedChoiceId = selectedBars.id,
                    enabled = settings.crossfadeEnabled && globalMix,
                ) { settings.globalMixBars = it.toInt() }
            }
            inlineSlider(
                id = "crossfadeDuration",
                title = stringResource(if (globalMix) Res.string.global_mix_fallback_duration else Res.string.crossfade_duration),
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
                enabled = settings.crossfadeEnabled && !globalMix,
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
                id = "addToQueueBeforeUpcoming",
                title = stringResource(Res.string.add_to_queue_before_upcoming),
                description = stringResource(Res.string.add_to_queue_before_upcoming_desc),
                checked = settings.addToQueueBeforeUpcoming,
            ) { settings.addToQueueBeforeUpcoming = it }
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
            switch(
                id = "autoDownloadPlaylistAdditions",
                title = stringResource(Res.string.auto_download_playlist_additions),
                description = stringResource(Res.string.auto_download_playlist_additions_desc),
                checked = settings.autoDownloadPlaylistAdditions,
            ) { enabled ->
                if (host.platform == SettingsPlatform.ANDROID) {
                    host.onSettingChanged(SettingsChangeEffect.AUTO_DOWNLOAD_PLAYLIST_ADDITIONS, enabled)
                } else {
                    settings.autoDownloadPlaylistAdditions = enabled
                }
            }
        }
        if (Automix.isSupported) {
            group("mix", mixingTitle()) {
                info("mixAbout", stringResource(Res.string.settings_mix_about), stringResource(Res.string.settings_mix_about_desc))
                info("mixTurnOn", stringResource(Res.string.settings_mix_turn_on), stringResource(Res.string.settings_mix_turn_on_desc))
                info(
                    "mixEdit",
                    stringResource(Res.string.settings_mix_edit),
                    stringResource(
                        Res.string.settings_mix_edit_desc,
                        stringResource(Res.string.mixing_transition_auto),
                        stringResource(Res.string.mixing_transition_custom),
                    ),
                )
                info("mixSkipped", stringResource(Res.string.settings_mix_skipped), stringResource(Res.string.settings_mix_skipped_desc))
                // Desktop networks are never reported as mobile data.
                if (host.platform != SettingsPlatform.DESKTOP) {
                    switch(
                        id = "automixMobileData",
                        title = stringResource(Res.string.automix_mobile_data),
                        checked = settings.automixMobileData,
                    ) {
                        if (it) confirmAutomixMobileData = true else settings.automixMobileData = false
                    }
                }
            }
        }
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
                    id = "podcastSeekOnSkip",
                    title = stringResource(Res.string.podcast_seek_on_skip),
                    description = stringResource(Res.string.podcast_seek_on_skip_desc),
                    checked = settings.podcastSeekOnSkip,
                ) { settings.podcastSeekOnSkip = it }
                switch(
                    id = "replaceSystemPreviousWithLike",
                    title = stringResource(Res.string.replace_system_previous_with_like),
                    description = stringResource(Res.string.replace_system_previous_with_like_desc),
                    checked = settings.replaceSystemPreviousWithLike,
                ) { settings.replaceSystemPreviousWithLike = it }
            }
            if (host.platform != SettingsPlatform.DESKTOP) {
                switch(
                    id = "resumeOnBluetoothConnect",
                    title = stringResource(Res.string.resume_on_bluetooth_connect),
                    description = stringResource(Res.string.resume_on_bluetooth_connect_desc),
                    checked = settings.resumeOnBluetoothConnect,
                ) { settings.resumeOnBluetoothConnect = it }
                switch(
                    id = "pauseOnMute",
                    title = stringResource(Res.string.pause_music_when_media_is_muted),
                    description = stringResource(Res.string.pause_music_when_media_is_muted_desc),
                    checked = settings.pauseOnMute,
                ) { settings.pauseOnMute = it }
            }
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
    if (confirmAutomixMobileData) {
        SettingsConfirmDialog(
            title = stringResource(Res.string.automix_mobile_data),
            message = stringResource(Res.string.automix_mobile_data_confirm),
            confirmLabel = stringResource(Res.string.continue_action),
            onConfirm = { settings.automixMobileData = true },
            onDismiss = { confirmAutomixMobileData = false },
        )
    }
}

@Composable
private fun SettingsGroupRegistryBuilder.musicVideoQualitySetting() {
    val settings = Settings.shared
    val choices =
        MusicVideoQuality.entries.map { quality ->
            SettingsChoice(
                quality.name,
                if (quality == MusicVideoQuality.AUTO) {
                    stringResource(Res.string.music_video_quality_auto)
                } else {
                    stringResource(Res.string.music_video_quality_resolution, quality.name.drop(1))
                },
            )
        }
    choice(
        id = "musicVideoQuality",
        title = stringResource(Res.string.music_video_quality),
        description = stringResource(Res.string.music_video_quality_desc),
        valueLabel = choices.firstOrNull { it.id == settings.musicVideoQuality.name }?.label,
        choices = choices,
        selectedChoiceId = settings.musicVideoQuality.name,
        enabled = settings.musicVideoPlaybackEnabled,
    ) { choiceId ->
        runCatching { MusicVideoQuality.valueOf(choiceId) }.getOrNull()?.let {
            settings.musicVideoQuality = it
        }
    }
}
