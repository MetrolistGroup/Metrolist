package com.metrolist.shared.playback

import com.metrolist.innertubex.extraction.StreamDiagnostics
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.utils.PLAYBACK_FAILURE_LOG_PREFIX
import com.metrolist.shared.utils.redactDiagnosticText
import com.metrolist.shared.youtube.playback.PlaybackEvent
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.playbackResolveSummary
import com.metrolist.shared.youtube.playback.shouldReportPlaybackFailure
import io.sentry.Breadcrumb
import io.sentry.Sentry
import io.sentry.SentryAttribute
import io.sentry.SentryAttributes
import io.sentry.SentryLevel
import io.sentry.SentryLogLevel
import io.sentry.logger.SentryLogParameters
import io.sentry.protocol.SentryId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap

object SentryPlaybackErrorReporter {
    private class PendingReport(
        val error: Throwable,
        val context: PlaybackErrorContext,
        val tags: Map<String, String>,
        val extras: Map<String, String>,
        val snapshot: List<Lazy<PlaybackEvent>>,
        val network: String,
    )

    // Bounded so a burst of failures cannot keep old event snapshots alive behind a slow report.
    private val pendingReports = Channel<PendingReport>(PENDING_REPORTS, BufferOverflow.DROP_OLDEST)

    init {
        CoroutineScope(Dispatchers.Default).launch {
            for (report in pendingReports) {
                with(report) { captureFailure(error, context, tags, extras, snapshot.map { it.value }, network) }
            }
        }
    }

    private const val PENDING_REPORTS = 8
    private const val PLAYBACK_LOG_EVENTS = 200
    private const val PLAYBACK_LOG_CHARS = 64 * 1024
    private val resourceExtraKeys =
        listOf(
            "playback.selected_client",
            "playback.selected_profile",
            "playback.selected_user_agent",
            "playback.itag",
            "playback.mime_type",
            "playback.codecs",
            "playback.bitrate",
            "playback.sample_rate",
            "playback.stream_attempts",
            "playback.user_agents_tried",
            "playback.authenticated_watch_page",
        )
    private const val CONNECTED = "connected"
    private val expectedCategories =
        setOf(PlaybackFailureCategory.NETWORK, PlaybackFailureCategory.RATE_LIMIT, PlaybackFailureCategory.CDN_FORBIDDEN).map { it.name }

    // Saved songs play offline too, so these stay errors without a connection.
    private val outputCategories = setOf(PlaybackFailureCategory.DECODER, PlaybackFailureCategory.RENDERER).map { it.name }
    private val songExtraKeys =
        listOf(
            "playback.song_duration_seconds",
            "playback.song_explicit",
            "playback.song_source",
        )

    fun setActivePlayback(
        song: SongItem,
        resource: PlaybackResource?,
        recordBreadcrumb: Boolean = true,
    ) {
        Sentry.setTag("playback.video_id", song.id)
        Sentry.setTag("playback.client", resource?.clientName ?: "local")
        Sentry.setTag("playback.profile", resource?.profileId ?: "device-file")
        setSongExtras(song, Sentry::setExtra)
        if (resource != null) {
            setResourceExtras(resource, Sentry::setExtra)
        } else {
            resourceExtraKeys.forEach(Sentry::removeExtra)
        }

        if (recordBreadcrumb) {
            Sentry.addBreadcrumb(
                Breadcrumb().apply {
                    category = "playback"
                    message = "Playback started"
                    level = SentryLevel.INFO
                    setData("video_id", song.id)
                    setData("client", resource?.clientName ?: "local")
                    setData("profile", resource?.profileId ?: "device-file")
                },
            )
        }
    }

    fun clearActivePlayback() {
        listOf("playback.video_id", "playback.client", "playback.profile").forEach(Sentry::removeTag)
        (songExtraKeys + resourceExtraKeys).forEach(Sentry::removeExtra)
    }

    fun report(
        error: Throwable,
        context: PlaybackErrorContext,
        tags: Map<String, String> = emptyMap(),
        extras: Map<String, String> = emptyMap(),
    ) {
        if (!error.shouldReportPlaybackFailure(context)) return
        pendingReports.trySend(
            PendingReport(
                error,
                context,
                tags,
                extras,
                PlaybackEventLog.events.snapshot(),
                networkAccess(),
            ),
        )
    }

    /** Tells a lost connection apart from the offline mode setting, which also reports the network as disconnected. */
    private fun networkAccess(): String =
        when {
            PlaybackNetworkStateStore.blocked.value -> "blocked_by_offline_mode"
            PlaybackNetworkStateStore.current.connected -> CONNECTED
            else -> "disconnected"
        }

    /** Failures that the connection, YouTube's limits or a partly cached song cause, so the app itself did not fail. */
    private fun isExpectedFailure(
        error: Throwable,
        category: String,
        network: String,
    ): Boolean =
        category in expectedCategories || (network != CONNECTED && category !in outputCategories) ||
            generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.any { it is IncompleteCachedAudioException }

    private fun captureFailure(
        error: Throwable,
        context: PlaybackErrorContext,
        tags: Map<String, String>,
        extras: Map<String, String>,
        events: List<PlaybackEvent>,
        network: String,
    ) {
        val category = tags["playback.category"] ?: PlaybackFailureClassifier.fromThrowable(error).name
        val expected = isExpectedFailure(error, category, network)
        val eventId =
            Sentry.captureException(error) { scope ->
                scope.level = if (expected) SentryLevel.WARNING else SentryLevel.ERROR
                scope.setTag("error.domain", "playback")
                scope.setTag("playback.stage", context.stage)
                scope.setTag("playback.category", category)
                scope.setTag("playback.network", network)
                tags.forEach(scope::setTag)
                extras.forEach(scope::setExtra)
                context.videoId?.let {
                    scope.setTag("playback.video_id", it)
                    scope.setExtra("playback.video_id", it)
                }
                context.clientName?.let { scope.setTag("playback.client", it) }
                context.profileId?.let { scope.setTag("playback.profile", it) }
                context.code?.let { scope.setTag("playback.error_code", it) }
                context.recovered?.let { scope.setTag("playback.recovered", it.toString()) }
                context.song?.let { song -> setSongExtras(song, scope::setExtra) }
                if (context.song != null && context.resource == null) {
                    resourceExtraKeys.forEach(scope::removeExtra)
                    if (context.clientName == null) scope.removeTag("playback.client")
                    if (context.profileId == null) scope.removeTag("playback.profile")
                }
                context.resource?.let { resource -> setResourceExtras(resource, scope::setExtra) }
                val diagnostics = error.streamDiagnostics() ?: context.resource?.streamDiagnostics
                diagnostics?.let { setDiagnosticsExtras(it, scope::setExtra) }
                playbackResolveSummary(events, context.videoId)?.let { summary ->
                    summary.tags.forEach(scope::setTag)
                    summary.extras.forEach { (key, value) -> scope.setExtra(key, redactDiagnosticText(value)) }
                }
            }
        if (eventId != SentryId.EMPTY_ID) {
            Sentry.logger().log(
                if (expected) SentryLogLevel.WARN else SentryLogLevel.ERROR,
                SentryLogParameters.create(
                    SentryAttributes.of(
                        SentryAttribute.stringAttribute("playback.event_id", eventId.toString()),
                        SentryAttribute.stringAttribute("playback.stage", context.stage),
                    ),
                ),
                "$PLAYBACK_FAILURE_LOG_PREFIX%s",
                redactDiagnosticText(PlaybackEventLog.exportText(events, PLAYBACK_LOG_EVENTS, PLAYBACK_LOG_CHARS)),
            )
        }
    }

    private fun Throwable.streamDiagnostics(): StreamDiagnostics? {
        val pending = ArrayDeque<Throwable>().apply { add(this@streamDiagnostics) }
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (!seen.add(current)) continue
            if (current is StreamResolveException && current.diagnostics != null) return current.diagnostics
            current.cause?.let(pending::addLast)
            current.suppressed.forEach(pending::addLast)
        }
        return null
    }

    private fun setSongExtras(
        song: SongItem,
        setExtra: (String, String) -> Unit,
    ) {
        setExtra("playback.song_duration_seconds", song.duration?.toString() ?: "unknown")
        setExtra("playback.song_explicit", song.isExplicit.toString())
        setExtra(
            "playback.song_source",
            if (song.isLocal) {
                "local"
            } else if (song.isUploaded) {
                "upload"
            } else {
                "youtube"
            },
        )
    }

    private fun setResourceExtras(
        resource: PlaybackResource,
        setExtra: (String, String) -> Unit,
    ) {
        setExtra("playback.selected_client", resource.clientName)
        setExtra("playback.selected_profile", resource.profileId)
        setExtra("playback.selected_user_agent", resource.headers["User-Agent"] ?: "none")
        setExtra("playback.itag", resource.itag?.toString() ?: "unknown")
        setExtra("playback.mime_type", resource.mimeType ?: "unknown")
        setExtra("playback.codecs", resource.codecs ?: "unknown")
        setExtra("playback.bitrate", resource.bitrate?.toString() ?: "unknown")
        setExtra("playback.sample_rate", resource.sampleRate?.toString() ?: "unknown")
        resource.streamDiagnostics?.let { setDiagnosticsExtras(it, setExtra) }
            ?: run {
                setExtra("playback.stream_attempts", "none")
                setExtra("playback.user_agents_tried", "none")
                setExtra("playback.authenticated_watch_page", "false")
            }
    }

    private fun setDiagnosticsExtras(
        diagnostics: StreamDiagnostics,
        setExtra: (String, String) -> Unit,
    ) {
        setExtra(
            "playback.stream_attempts",
            diagnostics.attempts.joinToString(" -> ") { attempt ->
                "${attempt.clientName}[${attempt.profileId ?: "unknown"}]=${attempt.outcome}"
            },
        )
        setExtra(
            "playback.user_agents_tried",
            diagnostics.attempts
                .distinctBy { it.clientName to it.userAgent }
                .joinToString("\n") { "${it.clientName}: ${it.userAgent}" },
        )
        setExtra("playback.authenticated_watch_page", diagnostics.usedAuthenticatedWatchPage.toString())
    }
}
