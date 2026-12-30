/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.toBitmap
import com.metrolist.android.R
import com.metrolist.android.playback.MusicService
import com.metrolist.android.ui.theme.extractThemeColor
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.widget.WidgetContent
import com.metrolist.shared.widget.WidgetControl
import com.metrolist.shared.widget.WidgetControlGroups
import com.metrolist.shared.widget.WidgetCorner
import com.metrolist.shared.widget.WidgetKind
import com.metrolist.shared.widget.fitting
import com.metrolist.shared.widget.inCorners
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor

private const val COMPACT_PILL_HEIGHT_DP = 68
private const val TURNTABLE_BUTTON_SIZE_DP = 48
private const val PLAY_LABEL_MIN_WIDTH_DP = 96

// 25% of 255, the track opacity of the in-app ring.
private const val RING_TRACK_ALPHA = 64
private const val SAMPLE_DURATION_MS = 222_000L

private val sampleControls =
    WidgetControls(canPrevious = true, canNext = true, canLike = true, canShuffle = true, canRepeat = true)

// PlaylistWidgetManager renders the remaining kind.
private val PLAYER_WIDGETS = WidgetKind.entries - WidgetKind.PLAYLISTS

internal val WidgetKind.receiver: Class<out AppWidgetProvider>
    get() =
        when (this) {
            WidgetKind.MUSIC -> MusicWidgetReceiver::class.java
            WidgetKind.MINI_PLAYER -> MiniPlayerWidgetReceiver::class.java
            WidgetKind.EXPRESSIVE -> ExpressiveWidgetReceiver::class.java
            WidgetKind.TURNTABLE -> TurntableWidgetReceiver::class.java
            WidgetKind.PLAYLISTS -> PlaylistWidgetReceiver::class.java
        }

internal object InstalledWidgetCache {
    private val lock = Any()

    @Volatile var generation: Long = 0L
        private set

    @Volatile var hasPlaybackWidgets: Boolean? = null
        private set

    @Volatile var hasAnyWidgets: Boolean? = null
        private set

    fun invalidate() {
        synchronized(lock) {
            hasPlaybackWidgets = null
            hasAnyWidgets = null
            generation++
        }
    }

    fun storePlaybackWidgets(
        expectedGeneration: Long,
        value: Boolean,
    ) {
        synchronized(lock) {
            if (generation == expectedGeneration) {
                hasPlaybackWidgets = value
            }
        }
    }

    fun storeAnyWidgets(
        expectedGeneration: Long,
        value: Boolean,
    ) {
        synchronized(lock) {
            if (generation == expectedGeneration) {
                hasAnyWidgets = value
            }
        }
    }
}

class MetrolistWidgetManager(
    private val context: Context,
    private val playlistWidgetManager: PlaylistWidgetManager,
    private val imageLoader: ImageLoader,
) {
    private val updateMutex = Mutex()
    private var cachedArtworkUri: String? = null
    private var cachedAlbumArt: Bitmap? = null
    private var cachedCookie12Art: Bitmap? = null
    private var cachedCookie9Art: Bitmap? = null
    private var cachedCircleArt: Bitmap? = null
    private var cachedPillArt: Bitmap? = null
    private var cachedWideCardArt: Bitmap? = null
    private var cachedArtworkSeed: Color? = null
    private val cookie12DefaultIcon by lazy { getCookieBitmap(appIconBitmap()) }
    private val cookie9DefaultIcon by lazy { getCookie9Bitmap(appIconBitmap()) }
    private val circleDefaultIcon by lazy { getCircleBitmap(appIconBitmap()) }

    private val progressDemand = MutableStateFlow(false)
    internal val hasProgressWidgets = progressDemand.asStateFlow()
    private var publishedPlayback: Pair<String?, Long>? = null
    private val progressBuckets = mutableMapOf<Int, Long>()
    private val progressWidgetViews = mutableMapOf<Int, PlaybackWidgetRemoteViews>()

    @Volatile
    private var lastControls = WidgetControls()

    @Volatile
    private var lastWidgetState =
        WidgetState(
            title = context.getString(R.string.not_playing),
            artist = context.getString(R.string.tap_to_play),
            artworkUri = null,
            isPlaying = false,
            isLiked = false,
            duration = 0,
            currentPosition = 0,
        )

    private val mutableRevision = MutableStateFlow(0)

    /** Changes whenever the widgets show something new, so previews can follow them. */
    internal val revision = mutableRevision.asStateFlow()
    internal val previewCount = mutableRevision.subscriptionCount

    private suspend fun publishWidgets(block: suspend () -> Unit) = updateMutex.withLock { withContext(Dispatchers.IO) { block() } }

    internal fun hasActivePreviews(): Boolean = previewCount.value > 0

    internal fun hasInstalledPlaybackWidgetsOrNull(): Boolean? = InstalledWidgetCache.hasPlaybackWidgets

    internal fun hasInstalledPlaybackWidgets(): Boolean {
        InstalledWidgetCache.hasPlaybackWidgets?.let { return it }
        val expectedGeneration = InstalledWidgetCache.generation
        val manager = getAppWidgetManager() ?: return false
        val hasPlayback = WidgetKind.entries.any { widgetIds(manager, it).isNotEmpty() }
        InstalledWidgetCache.storePlaybackWidgets(expectedGeneration, hasPlayback)
        return hasPlayback
    }

    internal fun hasInstalledAnyWidgets(): Boolean {
        InstalledWidgetCache.hasAnyWidgets?.let { return it }
        val expectedGeneration = InstalledWidgetCache.generation
        val manager = getAppWidgetManager() ?: return false
        val hasAny =
            hasInstalledPlaybackWidgets() ||
                manager.getAppWidgetIds(ComponentName(context, RecognizerWidgetReceiver::class.java)).isNotEmpty()
        InstalledWidgetCache.storeAnyWidgets(expectedGeneration, hasAny)
        return hasAny
    }

    @Synchronized
    internal fun refreshProgressDemand() {
        if (!hasInstalledPlaybackWidgets()) {
            progressDemand.value = false
            return
        }
        val manager = getAppWidgetManager() ?: return
        progressDemand.value =
            WidgetKind.entries.any { kind ->
                widgetIds(manager, kind).any { id -> rendersProgress(kind, manager.getAppWidgetOptions(id)) }
            }
    }

    private fun widgetIds(
        manager: AppWidgetManager,
        kind: WidgetKind,
    ): IntArray = manager.getAppWidgetIds(ComponentName(context, kind.receiver))

    private fun rendersProgress(
        kind: WidgetKind,
        options: Bundle,
    ): Boolean =
        when (kind) {
            WidgetKind.MUSIC -> {
                appWidgetSizes(options).any { (width, height) -> musicSizePolicy(width, height).rendersProgress }
            }

            WidgetKind.MINI_PLAYER -> {
                appWidgetSizes(options).any { (width, height) -> miniPlayerSizePolicy(width, height).showProgress }
            }

            WidgetKind.PLAYLISTS -> {
                Settings.shared.widgetLayout(kind).shows(WidgetContent.PROGRESS) &&
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) >= PLAYLIST_WIDGET_COMPACT_MAX_WIDTH_DP
            }

            WidgetKind.EXPRESSIVE, WidgetKind.TURNTABLE -> {
                false
            }
        }

    internal suspend fun updateProgress(
        songId: String,
        playbackInstanceId: Long,
        duration: Long,
        position: Long,
    ) = publishWidgets {
        if (publishedPlayback != (songId to playbackInstanceId)) return@publishWidgets
        if (!isWidgetScreenInteractive(context)) return@publishWidgets
        val manager = getAppWidgetManager() ?: return@publishWidgets
        val ids = PLAYER_WIDGETS.flatMapTo(mutableSetOf()) { widgetIds(manager, it).asIterable() }
        progressBuckets.keys.retainAll(ids)
        progressWidgetViews.keys.retainAll(ids)
        if (lastWidgetState.duration != duration || lastWidgetState.currentPosition != position) {
            lastWidgetState = lastWidgetState.copy(duration = duration, currentPosition = position)
            mutableRevision.value++
        }
        val bucket = position.coerceAtLeast(0L) / 1000L
        ids.forEach { id ->
            val previous = progressBuckets[id] ?: return@forEach
            if (previous == bucket) return@forEach
            val snapshot = progressWidgetViews[id] ?: return@forEach
            if (snapshot.sizes != appWidgetSizes(manager.getAppWidgetOptions(id))) return@forEach
            // Android merges only top-level actions, so wrapped layouts need their complete tree.
            if (safeUpdateAppWidget(manager, id, snapshot.create(duration, position))) {
                progressBuckets[id] = bucket
            }
        }
        playlistWidgetManager.updateProgress(duration, position)
        refreshProgressDemand()
    }

    internal suspend fun updateWidgets(
        title: String,
        artist: String,
        artworkUri: String?,
        isPlaying: Boolean,
        isLiked: Boolean,
        duration: Long = 0,
        currentPosition: Long = 0,
        controls: WidgetControls = WidgetControls(),
        songId: String? = null,
        playbackInstanceId: Long = 0,
    ) {
        val hasPlayback =
            InstalledWidgetCache.hasPlaybackWidgets
                ?: withContext(Dispatchers.IO) { hasInstalledPlaybackWidgets() }
        if (!hasPlayback) {
            progressDemand.value = false
            if (hasActivePreviews()) {
                lastWidgetState = WidgetState(title, artist, artworkUri, isPlaying, isLiked, duration, currentPosition)
                lastControls = controls.copy(isLiked = isLiked)
                publishedPlayback = songId to playbackInstanceId
                mutableRevision.value++
            } else {
                publishedPlayback = null
            }
            return
        }
        publishWidgets {
            publishedPlayback = null
            lastWidgetState = WidgetState(title, artist, artworkUri, isPlaying, isLiked, duration, currentPosition)
            lastControls = controls.copy(isLiked = isLiked)
            mutableRevision.value++
            renderPlaybackWidgets()
            try {
                playlistWidgetManager.updateWidgets(title, artist, artworkUri, isPlaying, isLiked, duration, currentPosition, controls)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Failed to update playlist widgets")
            }
            publishedPlayback = songId to playbackInstanceId
            refreshProgressDemand()
        }
    }

    private suspend fun renderPlaybackWidgets() =
        withContext(Dispatchers.IO) {
            val manager = getAppWidgetManager() ?: return@withContext
            val placed = PLAYER_WIDGETS.associateWith { widgetIds(manager, it) }.filterValues { it.isNotEmpty() }
            progressWidgetViews.keys.retainAll(placed.values.flatMapTo(mutableSetOf()) { it.asIterable() })
            if (placed.isEmpty()) return@withContext
            progressBuckets.clear()
            renderWidgets(manager, placed, lastWidgetState, lastControls)
        }

    private suspend fun renderWidgets(
        manager: AppWidgetManager,
        placed: Map<WidgetKind, IntArray>,
        state: WidgetState,
        controls: WidgetControls,
    ) {
        val albumArt = getCachedAlbumArt(state.artworkUri)
        val schemes = resolveSchemesForArtwork(albumArt)
        placed.forEach { (kind, ids) ->
            ids.forEach { id ->
                val options = manager.getAppWidgetOptions(id)
                val snapshot = createSnapshot(kind, options, state, albumArt, controls, schemes)
                if (!safeUpdateAppWidget(manager, id, snapshot.create())) return@forEach
                if (rendersProgress(kind, options)) {
                    progressWidgetViews[id] = snapshot
                    if (state.duration > 0) progressBuckets[id] = state.currentPosition.coerceAtLeast(0L) / 1000L
                } else {
                    progressWidgetViews.remove(id)
                }
            }
        }
    }

    private fun createSnapshot(
        kind: WidgetKind,
        options: Bundle,
        state: WidgetState,
        albumArt: Bitmap?,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ): PlaybackWidgetRemoteViews =
        when (kind) {
            WidgetKind.MUSIC -> {
                createRemoteViewsForSize(options, state, albumArt, controls, schemes)
            }

            WidgetKind.MINI_PLAYER -> {
                createMiniPlayerRemoteViewsForSize(options, state, albumArt, controls, schemes)
            }

            WidgetKind.EXPRESSIVE -> {
                createExpressiveRemoteViewsForSize(options, getCachedPillArtwork(albumArt), controls, schemes)
            }

            WidgetKind.TURNTABLE -> {
                createTurntableRemoteViewsForSize(options, getCachedCookie12Art(albumArt), controls, schemes)
            }

            WidgetKind.PLAYLISTS -> {
                error("PlaylistWidgetManager renders this widget")
            }
        }

    internal suspend fun refreshWidgetsTheme() {
        val hasAny =
            InstalledWidgetCache.hasAnyWidgets
                ?: withContext(Dispatchers.IO) { hasInstalledAnyWidgets() }
        if (!hasAny) return
        publishWidgets {
            if (MusicService.isRunning) {
                renderPlaybackWidgets()
                playlistWidgetManager.refreshWidgetsFromLastState()
            } else {
                lastWidgetState = idleWidgetState()
                lastControls = WidgetControls()
                publishedPlayback = null
                renderPlaybackWidgets()
                playlistWidgetManager.updateIdleWidgets()
            }
            refreshProgressDemand()
        }
        RecognizerWidgets.update(context)
    }

    /** Draws the idle state of [appWidgetIds], or of every placed [kind] widget, while no service publishes playback. */
    internal suspend fun updateIdleWidgets(
        kind: WidgetKind,
        appWidgetIds: IntArray? = null,
    ) = publishWidgets {
        val manager = getAppWidgetManager() ?: return@publishWidgets
        val ids = appWidgetIds ?: widgetIds(manager, kind)
        if (ids.isEmpty() || MusicService.isRunning) return@publishWidgets
        publishedPlayback = null
        renderWidgets(manager, mapOf(kind to ids), idleWidgetState(), WidgetControls())
    }

    internal suspend fun updateIdlePlayerWidgets() = PLAYER_WIDGETS.forEach { updateIdleWidgets(it) }

    private fun getAppWidgetManager(): AppWidgetManager? {
        val manager = AppWidgetManager.getInstance(context)
        if (manager == null) {
            progressDemand.value = false
            playlistWidgetManager.stopObservation()
        }
        return manager
    }

    private fun safeUpdateAppWidget(
        appWidgetManager: AppWidgetManager,
        widgetId: Int,
        views: RemoteViews,
    ): Boolean =
        try {
            appWidgetManager.updateAppWidget(widgetId, views)
            true
        } catch (error: Exception) {
            Timber.w(error, "Failed to update widget %d", widgetId)
            false
        }

    private fun idleWidgetState() =
        WidgetState(
            title = context.getString(R.string.not_playing),
            artist = context.getString(R.string.tap_to_play),
            artworkUri = null,
            isPlaying = false,
            isLiked = false,
            duration = 0,
            currentPosition = 0,
        )

    private fun resolveSchemesForArtwork(albumArt: Bitmap?): WidgetColorSchemes {
        val config = WidgetThemeConfig.fromSettings()
        val seed =
            if (config.materialYouEnabled && config.dynamicTheme) {
                cachedArtworkSeed ?: albumArt?.extractThemeColor()?.also { cachedArtworkSeed = it }
            } else {
                null
            }
        return resolveWidgetColorSchemes(context, seed, config)
    }

    private fun musicSizePolicy(
        width: Int,
        height: Int,
    ): MusicWidgetSizePolicy =
        musicWidgetSizePolicy(
            width,
            height,
            context.resources.configuration.fontScale,
            Settings.shared.widgetLayout(WidgetKind.MUSIC),
        )

    private fun miniPlayerSizePolicy(
        width: Int,
        height: Int,
    ): MiniPlayerWidgetSizePolicy =
        miniPlayerWidgetSizePolicy(
            width,
            height,
            context.resources.configuration.fontScale,
            Settings.shared.widgetLayout(WidgetKind.MINI_PLAYER),
        )

    private fun createRemoteViewsForSize(
        options: Bundle,
        state: WidgetState,
        albumArt: Bitmap?,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ): PlaybackWidgetRemoteViews {
        val groups = Settings.shared.widgetLayout(WidgetKind.MUSIC).groups

        fun create(
            width: Int,
            height: Int,
        ): RemoteViews {
            val policy = musicSizePolicy(width, height)
            val visible = groups.fitting(policy.slots)
            val views =
                when (policy.layout) {
                    MusicWidgetLayout.CONTROLS -> return createTransportControls(width, height, visible, controls, schemes)
                    MusicWidgetLayout.COMPACT -> createCompactRemoteViews(state, albumArt, policy)
                    MusicWidgetLayout.WIDE -> createCompactWideRemoteViews(state, albumArt, policy)
                    MusicWidgetLayout.SQUARE -> createCompactSquareRemoteViews(state, albumArt, policy, schemes)
                    MusicWidgetLayout.PLAYER -> createPlayerRemoteViews(state, albumArt, policy)
                }
            bindMusicButtons(views, policy.layout, width, visible, controls, schemes)
            bindMusicColors(views, policy.layout, schemes)
            views.setOnClickPendingIntent(android.R.id.background, getOpenAppIntent())
            applyResponsiveInsetPadding(views, policy.layout, width, height)
            return views
        }
        return remoteViewsForSizes(options, ::create)
    }

    private fun createTransportControls(
        width: Int,
        height: Int,
        groups: WidgetControlGroups,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ): RemoteViews {
        val column = width in 1 until THREE_CONTROLS_MIN_DP
        val layout = if (column) R.layout.widget_compact_column else R.layout.widget_compact_controls
        val views = RemoteViews(context.packageName, layout)
        if (column) {
            val density = context.resources.displayMetrics.density
            val buttonSize = minOf(width, height.takeIf { it > 0 } ?: width, COMPACT_PILL_HEIGHT_DP)
            val columnHeight = groups.sumOf { it.size } * buttonSize
            val horizontal = ((width - buttonSize) * density / 2).roundToInt()
            val vertical = ((height - columnHeight).coerceAtLeast(0) * density / 2).roundToInt()
            views.setViewPadding(android.R.id.background, horizontal, vertical, horizontal, vertical)
        } else {
            applyResponsiveInsetPadding(views, MusicWidgetLayout.CONTROLS, width, height)
        }
        views.bindWidgetButtons(
            context,
            R.id.widget_controls,
            groups,
            controls,
            schemes,
            if (column) WidgetButtonSize.COLUMN else WidgetButtonSize.TRANSPORT,
            WidgetButtonColors.Plain,
        )
        bindMusicColors(views, MusicWidgetLayout.CONTROLS, schemes)
        views.setOnClickPendingIntent(android.R.id.background, getOpenAppIntent())
        return views
    }

    private fun applyResponsiveInsetPadding(
        views: RemoteViews,
        layout: MusicWidgetLayout,
        width: Int,
        height: Int,
    ) {
        when (layout) {
            MusicWidgetLayout.CONTROLS,
            MusicWidgetLayout.COMPACT,
            MusicWidgetLayout.WIDE,
            -> {
                // Keep 1-row pill widgets a sleek capsule vertically centered inside tall launcher rows.
                val targetPillHeight =
                    maxOf(
                        if (layout == MusicWidgetLayout.WIDE) 74f else COMPACT_PILL_HEIGHT_DP.toFloat(),
                        20f + 34f * context.resources.configuration.fontScale,
                    )
                views.centerVertically(height, targetPillHeight)
            }

            MusicWidgetLayout.SQUARE -> {
                // Keep 2x2 cards close to expressive squircle proportions on extra-tall 5x5 grids.
                val maxCardHeight = maxOf(width * 1.28f, 196f)
                views.centerVertically(height, maxCardHeight)
            }

            MusicWidgetLayout.PLAYER -> {
                // Prevent extra-tall 2-row cells from creating empty space above the player content.
                val maxPlayerHeight = maxOf(204f, 110f + 45f * context.resources.configuration.fontScale)
                views.centerVertically(height, maxPlayerHeight)
            }
        }
    }

    private fun RemoteViews.centerVertically(
        height: Int,
        contentHeight: Float,
    ) {
        val verticalDp = ((height - contentHeight) / 2f).coerceAtLeast(0f)
        val verticalPx = (verticalDp * context.resources.displayMetrics.density).roundToInt()
        setViewPadding(android.R.id.background, 0, verticalPx, 0, verticalPx)
    }

    private fun remoteViewsForSizes(
        options: Bundle,
        create: (Int, Int) -> RemoteViews,
    ): PlaybackWidgetRemoteViews {
        val sizes = appWidgetSizes(options)
        return PlaybackWidgetRemoteViews(
            context,
            sizes,
            sizes.map { (width, height) -> create(width, height) },
            hasExactAppWidgetSizes(options),
        )
    }

    private fun bindMusicButtons(
        views: RemoteViews,
        layout: MusicWidgetLayout,
        width: Int,
        groups: WidgetControlGroups,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ) {
        val (size, colors) =
            when (layout) {
                MusicWidgetLayout.CONTROLS -> WidgetButtonSize.TRANSPORT to WidgetButtonColors.Plain
                MusicWidgetLayout.COMPACT -> WidgetButtonSize.SMALL to WidgetButtonColors.Secondary
                MusicWidgetLayout.WIDE -> WidgetButtonSize.MEDIUM to WidgetButtonColors.Tertiary
                MusicWidgetLayout.SQUARE -> WidgetButtonSize.ROUND to WidgetButtonColors.QuietTertiary
                MusicWidgetLayout.PLAYER -> WidgetButtonSize.FILL to WidgetButtonColors.Tertiary
            }
        val count = groups.sumOf { it.size }
        val space = width - 28
        views.bindWidgetButtons(
            context = context,
            containerId = R.id.widget_controls,
            groups = groups,
            controls = controls,
            schemes = schemes,
            size = size,
            colors = colors,
            widePlay = layout == MusicWidgetLayout.PLAYER && size.fitsWidePlay(count, space),
            showPlayLabel = 2 * space / (count + 1) >= PLAY_LABEL_MIN_WIDTH_DP,
        )
    }

    private fun bindMusicColors(
        views: RemoteViews,
        layout: MusicWidgetLayout,
        schemes: WidgetColorSchemes,
    ) {
        views.setWidgetTint(context, R.id.widget_surface_background, schemes, ::widgetSurfaceRole)
        when (layout) {
            MusicWidgetLayout.CONTROLS -> {
            }

            MusicWidgetLayout.COMPACT, MusicWidgetLayout.WIDE -> {
                views.setWidgetTextColor(context, R.id.widget_wide_song_title, schemes) { it.onSurface }
                views.setWidgetTextColor(context, R.id.widget_wide_artist_name, schemes) { it.onSurfaceVariant }
            }

            MusicWidgetLayout.SQUARE -> {
                views.setWidgetTextColor(context, R.id.widget_square_time, schemes) { it.onSurfaceVariant }
                views.setWidgetTextColor(context, R.id.widget_square_song_title, schemes) { it.onSurface }
                views.setWidgetTextColor(context, R.id.widget_square_artist_name, schemes) { it.onSurfaceVariant }
            }

            MusicWidgetLayout.PLAYER -> {
                views.setWidgetTextColor(context, R.id.widget_song_title, schemes) { it.onSurface }
                views.setWidgetTextColor(context, R.id.widget_artist_name, schemes) { it.onSurfaceVariant }
                views.setWidgetTextColor(context, R.id.widget_time_current, schemes) { it.onSurfaceVariant }
                views.setWidgetTextColor(context, R.id.widget_time_duration, schemes) { it.onSurfaceVariant }
            }
        }
        if (layout.showsProgress) views.setWidgetProgressTint(context, musicWidgetProgressIds, schemes)
    }

    private fun createPlayerRemoteViews(
        state: WidgetState,
        albumArt: Bitmap?,
        policy: MusicWidgetSizePolicy,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_music_player)
        views.setTextViewText(R.id.widget_song_title, state.title)
        views.setTextViewText(R.id.widget_artist_name, state.artist)
        views.setVisible(R.id.widget_artist_name, policy.showArtist)
        views.setVisible(R.id.widget_album_art, policy.showArtwork)
        views.setImageViewBitmap(R.id.widget_album_art, getCachedCookie9Art(albumArt) ?: cookie9DefaultIcon)
        val showProgress = state.duration > 0 && policy.showProgress
        views.setVisible(R.id.widget_progress_container, showProgress)
        if (showProgress) {
            views.setWidgetProgress(musicWidgetProgressIds, state.duration, state.currentPosition)
            views.setVisible(R.id.widget_time_current, policy.showTimes)
            views.setVisible(R.id.widget_time_duration, policy.showTimes)
            views.setTextViewText(R.id.widget_time_current, formatWidgetDuration(context, state.currentPosition))
            views.setTextViewText(R.id.widget_time_duration, formatWidgetDuration(context, state.duration))
        }
        views.setOnClickPendingIntent(R.id.widget_album_art, getOpenAppIntent())
        return views
    }

    private fun createCompactSquareRemoteViews(
        state: WidgetState,
        albumArt: Bitmap?,
        policy: MusicWidgetSizePolicy,
        schemes: WidgetColorSchemes,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_compact_square)
        views.setVisible(R.id.widget_square_album_art, policy.showArtwork)
        views.setImageViewBitmap(
            R.id.widget_square_album_art,
            getCachedWideCardArtwork(albumArt) ?: getWideCardDefaultIcon(schemes),
        )
        views.setTextViewText(R.id.widget_square_song_title, state.title)
        views.setTextViewText(R.id.widget_square_artist_name, state.artist)
        views.setVisible(R.id.widget_square_artist_name, policy.showArtist)
        val showProgress = state.duration > 0 && policy.showProgress
        views.setVisible(R.id.widget_progress_container, showProgress)
        // The artwork or the progress gives way to the title when it is hidden.
        views.setVisible(R.id.widget_square_idle_section, !showProgress || !policy.showArtwork)
        if (showProgress) {
            views.setWidgetProgress(musicWidgetProgressIds, state.duration, state.currentPosition)
            views.setVisible(R.id.widget_square_time, policy.showTimes)
            views.setTextViewText(R.id.widget_square_time, formatWidgetTimePair(context, state.currentPosition, state.duration))
        }
        views.setContentDescription(
            R.id.widget_square_album_art,
            context.getString(R.string.widget_track_description, state.title, state.artist),
        )
        views.setOnClickPendingIntent(R.id.widget_square_album_art, getOpenAppIntent())
        return views
    }

    private fun createCompactRemoteViews(
        state: WidgetState,
        albumArt: Bitmap?,
        policy: MusicWidgetSizePolicy,
    ): RemoteViews {
        val views = createRowRemoteViews(R.layout.widget_compact, state, policy)
        views.setImageViewBitmap(R.id.widget_wide_album_art, getCachedCookie12Art(albumArt) ?: cookie12DefaultIcon)
        val showProgress = state.duration > 0 && policy.showProgress
        views.setVisible(R.id.widget_progress_container, showProgress)
        if (showProgress) views.setWidgetProgress(musicWidgetProgressIds, state.duration, state.currentPosition)
        return views
    }

    private fun createCompactWideRemoteViews(
        state: WidgetState,
        albumArt: Bitmap?,
        policy: MusicWidgetSizePolicy,
    ): RemoteViews {
        val views = createRowRemoteViews(R.layout.widget_compact_wide, state, policy)
        views.setImageViewBitmap(R.id.widget_wide_album_art, getCachedCookie9Art(albumArt) ?: cookie9DefaultIcon)
        return views
    }

    private fun createRowRemoteViews(
        layout: Int,
        state: WidgetState,
        policy: MusicWidgetSizePolicy,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, layout)
        views.setVisible(R.id.widget_wide_artwork, policy.showArtwork)
        views.setTextViewText(R.id.widget_wide_song_title, state.title)
        views.setTextViewText(R.id.widget_wide_artist_name, state.artist)
        views.setVisible(R.id.widget_wide_artist_name, policy.showArtist)
        views.setOnClickPendingIntent(R.id.widget_wide_album_art, getOpenAppIntent())
        return views
    }

    /** A home screen copy of ExpressiveMiniPlayer in shared. */
    private fun createMiniPlayerRemoteViewsForSize(
        options: Bundle,
        state: WidgetState,
        albumArt: Bitmap?,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ): PlaybackWidgetRemoteViews {
        val groups = Settings.shared.widgetLayout(WidgetKind.MINI_PLAYER).groups
        val artwork =
            if (Settings.shared.expressiveMiniPlayerCookieArtwork) {
                getCachedCookie9Art(albumArt) ?: cookie9DefaultIcon
            } else {
                getCachedCircleArt(albumArt) ?: circleDefaultIcon
            }
        val density = context.resources.displayMetrics.density
        return remoteViewsForSizes(options) { width, height ->
            val policy = miniPlayerSizePolicy(width, height)
            RemoteViews(context.packageName, R.layout.widget_mini_player).apply {
                centerVertically(height, policy.pillHeight)
                setWidgetTint(context, R.id.widget_surface_background, schemes) { it.primaryContainer }
                setOnClickPendingIntent(android.R.id.background, getOpenAppIntent())
                if (policy.showsOnlyButtons) setViewPadding(R.id.widget_mini_content, 0, 0, 0, 0)

                setVisible(R.id.widget_mini_artwork, policy.showArtwork)
                if (policy.showArtwork) {
                    val showProgress = policy.showProgress && state.duration > 0
                    // The artwork shrinks to 38dp inside the ring, like in the app.
                    val artworkPadding = ((if (showProgress) 8 else 5) * density).roundToInt()
                    setViewPadding(R.id.widget_mini_album_art, artworkPadding, artworkPadding, artworkPadding, artworkPadding)
                    setImageViewBitmap(R.id.widget_mini_album_art, artwork)
                    setVisible(R.id.widget_mini_ring_track, showProgress)
                    setVisible(R.id.widget_mini_ring_fill, showProgress)
                    if (showProgress) {
                        setWidgetTint(context, R.id.widget_mini_ring_track, schemes) { it.onPrimaryContainer }
                        setInt(R.id.widget_mini_ring_track, "setImageAlpha", RING_TRACK_ALPHA)
                        setWidgetTint(context, R.id.widget_mini_ring_fill, schemes) { it.onPrimaryContainer }
                        setMiniPlayerProgress(state.duration, state.currentPosition)
                    }
                }

                setVisible(R.id.widget_mini_text, policy.showText)
                setTextViewText(R.id.widget_mini_song_title, state.title)
                setTextViewText(R.id.widget_mini_artist_name, state.artist)
                setVisible(R.id.widget_mini_artist_name, policy.showArtist)
                setWidgetTextColor(context, R.id.widget_mini_song_title, schemes) { it.onPrimaryContainer }
                setWidgetTextColor(context, R.id.widget_mini_artist_name, schemes) { it.onPrimaryContainer.copy(alpha = 0.7f) }
                bindWidgetButtons(
                    context,
                    R.id.widget_controls,
                    groups.fitting(policy.slots),
                    controls,
                    schemes,
                    WidgetButtonSize.MINI,
                    WidgetButtonColors.MiniPlayer,
                )
            }
        }
    }

    private fun createExpressiveRemoteViewsForSize(
        options: Bundle,
        pillArt: Bitmap?,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ): PlaybackWidgetRemoteViews {
        val layout = Settings.shared.widgetLayout(WidgetKind.EXPRESSIVE)
        return remoteViewsForSizes(options) { width, height ->
            if (width in 1 until THREE_CONTROLS_MIN_DP || height in 1 until THREE_CONTROLS_MIN_DP) {
                // Without room for the artwork pill, play sits in the middle of the other buttons.
                val middle = (layout.groups.size + 1) / 2
                val groups = layout.groups.take(middle).plusElement(listOf(WidgetControl.PLAY_PAUSE)) + layout.groups.drop(middle)
                val slots =
                    when {
                        width >= THREE_CONTROLS_MIN_DP -> WidgetButtonSize.TRANSPORT.slots(width - 12)
                        height >= THREE_CONTROLS_MIN_DP -> WidgetButtonSize.COLUMN.slots(height - 8)
                        else -> 1
                    }
                return@remoteViewsForSizes createTransportControls(width, height, groups.fitting(slots), controls, schemes)
            }
            val contentSize = squareWidgetContentSize(width, height)
            val groups = layout.groups.fitting(WidgetButtonSize.SCALED.slots(contentSize))
            createExpressiveRemoteViews(pillArt.takeIf { layout.shows(WidgetContent.ARTWORK) }, controls, schemes).apply {
                applySquarePadding(width, height)
                val density = context.resources.displayMetrics.density
                val buttonSize = expressiveButtonSize(contentSize, groups.sumOf { it.size }, groups.size)
                val playPx = (expressivePlayPadding(contentSize) * density).roundToInt()
                setViewPadding(R.id.widget_play_pause, playPx, playPx, playPx, playPx)
                bindWidgetButtons(
                    context = context,
                    containerId = R.id.widget_controls,
                    groups = groups,
                    controls = controls,
                    schemes = schemes,
                    size = WidgetButtonSize.SCALED,
                    colors = WidgetButtonColors.Tertiary,
                    iconPadding = (expressiveButtonPadding(buttonSize) * density).roundToInt(),
                    groupInset = ((expressiveRowHeight(contentSize) - buttonSize) * density / 2).roundToInt(),
                )
            }
        }
    }

    private fun createExpressiveRemoteViews(
        pillArt: Bitmap?,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_expressive)
        val playbackRequested = controls.playbackRequested
        val label = if (playbackRequested) R.string.pause else R.string.play

        views.setImageViewResource(
            R.id.widget_play_pause,
            if (playbackRequested) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
        if (pillArt == null) {
            views.setImageViewBitmap(R.id.widget_expressive_artwork, pillMaskBitmap())
            views.setWidgetTint(context, R.id.widget_expressive_artwork, schemes) { it.primaryContainer }
            views.setWidgetTint(context, R.id.widget_play_pause, schemes) { it.onPrimaryContainer }
        } else {
            views.setImageViewBitmap(R.id.widget_expressive_artwork, pillArt)
            views.setWidgetTint(context, R.id.widget_expressive_artwork, schemes) { Color.Transparent }
            views.setInt(R.id.widget_play_pause, "setColorFilter", AndroidColor.WHITE)
        }
        views.setContentDescription(R.id.widget_play_pause_container, context.getString(label))
        views.setBoolean(R.id.widget_play_pause_container, "setEnabled", controls.canPlayPause)
        views.setInt(R.id.widget_play_pause, "setImageAlpha", if (controls.canPlayPause) 255 else 97)
        views.setOnClickPendingIntent(
            R.id.widget_play_pause_container,
            widgetActionPendingIntent(context, MusicWidgetReceiver.ACTION_PLAY_PAUSE, 20),
        )
        views.setOnClickPendingIntent(android.R.id.background, getOpenAppIntent())
        return views
    }

    private fun createTurntableRemoteViewsForSize(
        options: Bundle,
        cookieAlbumArt: Bitmap?,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ): PlaybackWidgetRemoteViews {
        val artwork = cookieAlbumArt ?: cookie12DefaultIcon
        val groups = Settings.shared.widgetLayout(WidgetKind.TURNTABLE).groups
        return remoteViewsForSizes(options) { width, height ->
            RemoteViews(context.packageName, R.layout.widget_turntable).apply {
                applySquarePadding(width, height)
                setImageViewBitmap(R.id.widget_turntable_album_art, artwork)
                setOnClickPendingIntent(R.id.widget_turntable_album_art, getOpenAppIntent())
                val slots = squareWidgetContentSize(width, height) / TURNTABLE_BUTTON_SIZE_DP
                groups.inCorners(slots).forEach { (corner, buttons) ->
                    val containerId =
                        when (corner) {
                            WidgetCorner.TOP_START -> R.id.widget_corner_top_start
                            WidgetCorner.TOP_END -> R.id.widget_corner_top_end
                            WidgetCorner.BOTTOM_START -> R.id.widget_corner_bottom_start
                            WidgetCorner.BOTTOM_END -> R.id.widget_corner_bottom_end
                        }
                    bindWidgetButtons(
                        context,
                        containerId,
                        listOf(buttons),
                        controls,
                        schemes,
                        WidgetButtonSize.LARGE,
                        WidgetButtonColors.Secondary,
                    )
                }
            }
        }
    }

    private fun RemoteViews.applySquarePadding(
        width: Int,
        height: Int,
    ) {
        val (horizontal, vertical) = turntableWidgetPadding(width, height)
        val density = context.resources.displayMetrics.density
        val horizontalPx = (horizontal * density).roundToInt()
        val verticalPx = (vertical * density).roundToInt()
        setViewPadding(android.R.id.background, horizontalPx, verticalPx, horizontalPx, verticalPx)
    }

    /** Renders [kind] at [width] by [height] dp for the settings preview, with sample details while nothing plays. */
    internal suspend fun createPreview(
        kind: WidgetKind,
        width: Int,
        height: Int,
    ): RemoteViews =
        withContext(Dispatchers.IO) {
            val options = widgetOptions(width, height)
            val (state, controls) =
                updateMutex.withLock {
                    if (MusicService.isRunning &&
                        lastControls.canLike
                    ) {
                        lastWidgetState to lastControls
                    } else {
                        sampleWidgetState() to sampleControls
                    }
                }
            if (kind == WidgetKind.PLAYLISTS) {
                return@withContext playlistWidgetManager.createPreview(options, state, controls)
            }
            updateMutex.withLock {
                val albumArt = getCachedAlbumArt(state.artworkUri)
                createSnapshot(kind, options, state, albumArt, controls, resolveSchemesForArtwork(albumArt)).create()
            }
        }

    private fun sampleWidgetState() =
        WidgetState(
            title = context.getString(R.string.now_playing),
            artist = context.getString(R.string.artist),
            artworkUri = null,
            isPlaying = false,
            isLiked = false,
            duration = SAMPLE_DURATION_MS,
            currentPosition = SAMPLE_DURATION_MS / 3,
        )

    private suspend fun getCachedAlbumArt(artworkUri: String?): Bitmap? {
        if (artworkUri != null && artworkUri == cachedArtworkUri && cachedAlbumArt != null) return cachedAlbumArt
        val albumArt = artworkUri?.let { loadAlbumArt(it, 300) }
        cachedArtworkUri = artworkUri
        cachedAlbumArt = albumArt
        cachedCookie12Art = null
        cachedCookie9Art = null
        cachedCircleArt = null
        cachedPillArt = null
        cachedWideCardArt = null
        cachedArtworkSeed = null
        return albumArt
    }

    private fun getCachedCookie12Art(albumArt: Bitmap?): Bitmap? =
        cachedCookie12Art ?: albumArt?.let(::getCookieBitmap)?.also { cachedCookie12Art = it }

    private fun getCachedCookie9Art(albumArt: Bitmap?): Bitmap? =
        cachedCookie9Art ?: albumArt?.let(::getCookie9Bitmap)?.also { cachedCookie9Art = it }

    private fun getCachedCircleArt(albumArt: Bitmap?): Bitmap? =
        cachedCircleArt ?: albumArt?.let(::getCircleBitmap)?.also { cachedCircleArt = it }

    private fun getCachedPillArtwork(albumArt: Bitmap?): Bitmap? =
        cachedPillArt ?: albumArt?.let { getPillArtworkBitmap(it, addPlayScrim = true) }?.also { cachedPillArt = it }

    private fun getCachedWideCardArtwork(albumArt: Bitmap?): Bitmap? =
        cachedWideCardArt ?: albumArt?.let(::getWideCardArtworkBitmap)?.also { cachedWideCardArt = it }

    private suspend fun loadAlbumArt(
        artworkUri: String,
        size: Int,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val request =
                    ImageRequest
                        .Builder(context)
                        .data(artworkUri)
                        .size(size, size)
                        .allowHardware(false)
                        .crossfade(false)
                        .build()
                imageLoader.execute(request).image?.toBitmap()
            }.getOrNull()
        }

    private fun appIconBitmap(): Bitmap {
        val drawable = context.packageManager.getApplicationIcon(context.packageName)
        val bitmap = createBitmap(240, 240)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, 240, 240)
        drawable.draw(canvas)
        return bitmap
    }

    private fun getWideCardDefaultIcon(schemes: WidgetColorSchemes): Bitmap =
        createThemedPlaceholderBitmap(
            width = 280,
            height = 160,
            cornerRadius = 38f,
            backgroundColor = schemes.current(context).primaryContainer.toArgb(),
            iconColor = schemes.current(context).onPrimaryContainer.toArgb(),
        )

    private fun createThemedPlaceholderBitmap(
        width: Int,
        height: Int,
        cornerRadius: Float,
        backgroundColor: Int,
        iconColor: Int,
    ): Bitmap {
        val output = createBitmap(width, height)
        val canvas = Canvas(output)
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = backgroundColor
            }
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), cornerRadius, cornerRadius, paint)
        AppCompatResources.getDrawable(context, R.drawable.ic_launcher_foreground)?.mutate()?.let { glyph ->
            glyph.setTint(iconColor)
            val iconSize = (minOf(width, height) * 0.9f).roundToInt()
            val left = (width - iconSize) / 2
            val top = (height - iconSize) / 2
            glyph.setBounds(left, top, left + iconSize, top + iconSize)
            glyph.draw(canvas)
        }
        return output
    }

    private fun getOpenAppIntent(): PendingIntent = openAppPendingIntent(context, 0)
}

private fun RemoteViews.setVisible(
    viewId: Int,
    visible: Boolean,
) = setViewVisibility(viewId, if (visible) View.VISIBLE else View.GONE)

private fun widgetOptions(
    width: Int,
    height: Int,
) = Bundle().apply {
    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
}
