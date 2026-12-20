/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.utils

import com.metrolist.desktop.crash.DesktopCrashRecovery
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.playback.PlaybackClientStats
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.PLAYBACK_CLIENT_STATS_MESSAGE
import com.metrolist.shared.utils.PLAYBACK_FAILURE_LOG_PREFIX
import com.metrolist.shared.utils.isCrashReportingAvailable
import com.metrolist.shared.utils.sanitizeBreadcrumb
import com.metrolist.shared.utils.sanitizeSentryEvent
import com.metrolist.shared.utils.sendPlaybackClientStats
import io.sentry.Attachment
import io.sentry.Sentry
import io.sentry.SentryLevel
import io.sentry.SentryOptions
import io.sentry.protocol.SentryId

internal fun desktopSentryRelease(version: String): String = "com.metrolist.desktop@$version"

object SentryManager {
    // Even Sentry.isEnabled() loads the SDK; keep opted-out sessions independent of it.
    @Volatile
    var isEnabled: Boolean = false
        private set

    @Synchronized
    fun initialize() {
        applyEnabled(Settings.shared.sentryEnabled)
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        Settings.shared.sentryEnabled = enabled
        if (Settings.shared.desktopPendingOnboardingSentryConsent.isNotBlank()) {
            Settings.shared.desktopPendingOnboardingSentryConsent = enabled.toString()
        }
        applyEnabled(enabled)
    }

    private fun applyEnabled(enabled: Boolean) {
        if (!enabled || !isCrashReportingAvailable() || !isPackagedApplication()) {
            shutdown()
            return
        }
        if (isEnabled) return

        Sentry.init { options ->
            configureDesktopSentry(
                options = options,
                release = desktopSentryRelease(BuildConfig.APP_VERSION),
                environment = System.getenv("SENTRY_ENVIRONMENT") ?: "production",
            )
        }
        isEnabled = Sentry.isEnabled()
        Sentry.startSession()
        DesktopNativeCrashRecovery.reportPending()
    }

    suspend fun reportPlaybackClientStats() {
        val report = PlaybackClientStats.takeReportOnLaunch() ?: return
        if (isEnabled) sendPlaybackClientStats(report)
    }

    internal fun reportPreviousExit(previous: PreviousDesktopExit): Boolean {
        if (!isEnabled) return false
        return capturePreviousDesktopExit(previous)
    }

    @Synchronized
    fun shutdown() {
        if (!isEnabled) return
        isEnabled = false
        Sentry.endSession()
        Sentry.close()
    }

    private fun isPackagedApplication(): Boolean {
        if (System.getenv("SENTRY_ENABLE_DEVELOPMENT").toBoolean()) return true
        // Native images have no JAR code source; only packaged builds are compiled ahead of time.
        if (System.getProperty("org.graalvm.nativeimage.imagecode") == "runtime") return true
        val source =
            SentryManager::class.java.protectionDomain
                ?.codeSource
                ?.location ?: return false
        return source.protocol == "file" && source.path.endsWith(".jar", ignoreCase = true)
    }
}

private class PreviousDesktopTermination : IllegalStateException("Previous desktop process terminated before clean shutdown")

internal fun capturePreviousDesktopExit(previous: PreviousDesktopExit): Boolean =
    Sentry.captureException(PreviousDesktopTermination()) { scope ->
        scope.level = SentryLevel.ERROR
        scope.setTag("error.domain", "desktop_termination")
        scope.setTag("native.hs_err", previous.crashes.isNotEmpty().toString())
        scope.addAttachment(Attachment(previous.summary.encodeToByteArray(), "previous-desktop-exit.txt", "text/plain"))
    } != SentryId.EMPTY_ID

internal fun configureDesktopSentry(
    options: SentryOptions,
    release: String,
    environment: String,
    sourceRevision: String = BuildConfig.SOURCE_REVISION,
) {
    options.dsn = "https://fe4474514a54a507252b26c60e229016@o4511744603193344.ingest.de.sentry.io/4511744608436304"
    options.sampleRate = 1.0
    options.tracesSampleRate = 0.0
    options.isDebug = System.getenv("SENTRY_DEBUG").toBoolean()
    options.release = release
    options.environment = environment
    options.setTag("desktop.os", System.getProperty("os.name"))
    options.setTag("desktop.os_version", System.getProperty("os.version"))
    options.setTag("desktop.arch", System.getProperty("os.arch"))
    sourceRevision.takeIf(String::isNotBlank)?.let { options.setTag("source_revision", it) }
    options.isAttachServerName = false
    options.isEnableUncaughtExceptionHandler = true
    options.isEnableAutoSessionTracking = false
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
            // Failures after a fatal crash come from the broken UI it left behind, not new bugs.
            if (DesktopCrashRecovery.isHandlingCrash) return@BeforeSendCallback null
            event.takeUnless { it.getTag("playback.recovered") == "true" }?.let(::sanitizeSentryEvent)
        }
}
