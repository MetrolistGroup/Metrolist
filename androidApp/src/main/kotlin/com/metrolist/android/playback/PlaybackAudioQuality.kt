package com.metrolist.android.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.AndroidContextProvider

private fun parseAudioQuality(value: String): AudioQuality =
    try {
        AudioQuality.valueOf(value)
    } catch (_: IllegalArgumentException) {
        AudioQuality.AUTO
    }

private fun isMeteredNetwork(): Boolean =
    runCatching {
        val connectivity =
            AndroidContextProvider.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        capabilities?.let {
            !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
                it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        } ?: connectivity.isActiveNetworkMetered
    }.getOrDefault(false)

private fun resolveAudioQuality(
    setting: String,
    wifiSetting: String,
    mobileSetting: String,
): AudioQuality {
    val baseQuality = parseAudioQuality(setting)
    if (baseQuality != AudioQuality.AUTO) return baseQuality
    val networkSetting = if (isMeteredNetwork()) mobileSetting else wifiSetting
    return parseAudioQuality(networkSetting)
}

internal fun playbackAudioQuality(): AudioQuality =
    resolveAudioQuality(
        setting = Settings.shared.audioQuality,
        wifiSetting = Settings.shared.audioQualityWifi,
        mobileSetting = Settings.shared.audioQualityMobile,
    )

internal fun downloadAudioQuality(): AudioQuality =
    resolveAudioQuality(
        setting = Settings.shared.downloadQuality,
        wifiSetting = Settings.shared.downloadQualityWifi,
        mobileSetting = Settings.shared.downloadQualityMobile,
    )
