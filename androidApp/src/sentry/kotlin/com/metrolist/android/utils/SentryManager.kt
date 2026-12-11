/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.utils

import android.app.Application
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.playback.PlaybackClientStats
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.PLAYBACK_CLIENT_STATS_MESSAGE
import com.metrolist.shared.utils.PLAYBACK_FAILURE_LOG_PREFIX
import com.metrolist.shared.utils.isCrashReportingAvailable
import com.metrolist.shared.utils.sanitizeBreadcrumb
import com.metrolist.shared.utils.sanitizeSentryEvent
import com.metrolist.shared.utils.sendPlaybackClientStats
import io.sentry.Sentry
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid

internal fun androidSentryRelease(version: String): String = "com.metrolist.music.kmp@$version"

object SentryManager {
    private lateinit var application: Application

    @Synchronized
    fun initialize(application: Application) {
        this.application = application
        applyEnabled(Settings.shared.sentryEnabled)
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        Settings.shared.sentryEnabled = enabled
        applyEnabled(enabled)
    }

    suspend fun reportPlaybackClientStats() {
        val report = PlaybackClientStats.takeReportOnLaunch() ?: return
        if (Sentry.isEnabled()) sendPlaybackClientStats(report)
    }

    private fun applyEnabled(enabled: Boolean) {
        if (!enabled || !isCrashReportingAvailable()) {
            Sentry.close()
            return
        }
        if (Sentry.isEnabled()) return

        SentryAndroid.init(application) { options ->
            options.dsn = "https://fe4474514a54a507252b26c60e229016@o4511744603193344.ingest.de.sentry.io/4511744608436304"
            options.release = androidSentryRelease(BuildConfig.APP_VERSION)
            BuildConfig.SOURCE_REVISION.takeIf(String::isNotBlank)?.let { options.setTag("source_revision", it) }
            options.sampleRate = 1.0
            options.tracesSampleRate = 0.0
            options.isDebug = false
            options.environment = "production"
            options.isAttachServerName = false
            options.isEnableUncaughtExceptionHandler = true
            options.isEnableAutoSessionTracking = true
            options.isAnrEnabled = true
            options.isAttachAnrThreadDump = false
            options.isTombstoneEnabled = true
            options.isAttachRawTombstone = true
            options.addInAppInclude("com.metrolist")
            options.logs.isEnabled = true
            options.logs.beforeSend =
                SentryOptions.Logs.BeforeSendLogCallback { log ->
                    log.takeIf { it.body == PLAYBACK_CLIENT_STATS_MESSAGE || it.body.startsWith(PLAYBACK_FAILURE_LOG_PREFIX) }
                }
            options.beforeBreadcrumb =
                SentryOptions.BeforeBreadcrumbCallback { breadcrumb, _ ->
                    sanitizeBreadcrumb(breadcrumb)
                }
            options.beforeSend =
                SentryOptions.BeforeSendCallback { event, _ ->
                    event.takeUnless { it.getTag("playback.recovered") == "true" }?.let(::sanitizeSentryEvent)
                }
        }
    }
}
