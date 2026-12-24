package com.metrolist.shared.playback

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.shared.settings.Settings

/** The quality stored as [setting], or automatic when the stored name is unknown. */
fun audioQualityOf(setting: String): AudioQuality = AudioQuality.entries.firstOrNull { it.name == setting } ?: AudioQuality.AUTO

fun playbackAudioQuality(): AudioQuality = audioQualityOf(Settings.shared.audioQuality)
