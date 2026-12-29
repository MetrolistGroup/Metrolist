/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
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
private const val SAMPLE_DURATION_MS = 222_000L

private val sampleControls =
    WidgetControls(canPrevious = true, canNext = true, canLike = true, canShuffle = true, canRepeat = true)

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
    private var cachedPillArt: Bitmap? = null
    private var cachedWideCardArt: Bitmap? = null
    private var cachedArtworkSeed: Color? = null
    private val cookie12DefaultIcon by lazy { getCookieBitmap(appIconBitmap()) }
    private val cookie9DefaultIcon by lazy { getCookie9Bitmap(appIconBitmap()) }

    private val progressDemand = MutableStateFlow(false)
    internal val hasProgressWidgets = progressDemand.asStateFlow()
    private var publishedPlayback: Pair<String?, Long>? = null
    private val progressBuckets = mutableMapOf<Int, Long>()
    private val musicWidgetViews = mutableMapOf<Int, PlaybackWidgetRemoteViews>()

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

    @Synchronized
    internal fun refreshProgressDemand() {
        val manager = getAppWidgetManager() ?: return
        val music = manager.getAppWidgetIds(ComponentName(context, MusicWidgetReceiver::class.java))
        val playlists = manager.getAppWidgetIds(ComponentName(context, PlaylistWidgetReceiver::class.java))
        val musicProgress =
            music.any { id ->
                appWidgetSizes(manager.getAppWidgetOptions(id)).any { (width, height) -> musicSizePolicy(width, height).rendersProgress }
            }
        val playlistProgress =
            Settings.shared.widgetLayout(WidgetKind.PLAYLISTS).shows(WidgetContent.PROGRESS) &&
                playlists.any { id ->
                    manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) >=
                        PLAYLIST_WIDGET_COMPACT_MAX_WIDTH_DP
                }
        progressDemand.value = musicProgress || playlistProgress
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
        val ids = manager.getAppWidgetIds(ComponentName(context, MusicWidgetReceiver::class.java))
        progressBuckets.keys.retainAll(ids.toSet())
        musicWidgetViews.keys.retainAll(ids.toSet())
        if (lastWidgetState.duration != duration || lastWidgetState.currentPosition != position) {
            lastWidgetState = lastWidgetState.copy(duration = duration, currentPosition = position)
            mutableRevision.value++
        }
        val bucket = position.coerceAtLeast(0L) / 1000L
        ids.forEach { id ->
            val previous = progressBuckets[id] ?: return@forEach
            if (previous == bucket) return@forEach
            val snapshot = musicWidgetViews[id] ?: return@forEach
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
    ) = publishWidgets {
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

    private suspend fun renderPlaybackWidgets() =
        withContext(Dispatchers.IO) {
            val state = lastWidgetState
            val controls = lastControls
            val appWidgetManager = getAppWidgetManager() ?: return@withContext
            val musicWidgetIds = appWidgetManager.getAppWidgetIds(ComponentName(context, MusicWidgetReceiver::class.java))
            val expressiveWidgetIds = appWidgetManager.getAppWidgetIds(ComponentName(context, ExpressiveWidgetReceiver::class.java))
            val turntableWidgetIds = appWidgetManager.getAppWidgetIds(ComponentName(context, TurntableWidgetReceiver::class.java))
            musicWidgetViews.keys.retainAll(musicWidgetIds.toSet())
            if (musicWidgetIds.isNotEmpty() || expressiveWidgetIds.isNotEmpty() || turntableWidgetIds.isNotEmpty()) {
                val albumArt = getCachedAlbumArt(state.artworkUri)
                val schemes = resolveSchemesForArtwork(albumArt)
                progressBuckets.clear()
                musicWidgetIds.forEach { widgetId ->
                    val options = appWidgetManager.getAppWidgetOptions(widgetId)
                    val snapshot = createRemoteViewsForSize(options, state, albumArt, controls, schemes)
                    if (safeUpdateAppWidget(appWidgetManager, widgetId, snapshot.create())) {
                        musicWidgetViews[widgetId] = snapshot
                        if (state.duration > 0 &&
                            appWidgetSizes(options).any { (width, height) ->
                                musicSizePolicy(width, height).rendersProgress
                            }
                        ) {
                            progressBuckets[widgetId] = state.currentPosition.coerceAtLeast(0L) / 1000L
                        }
                    }
                }

                if (expressiveWidgetIds.isNotEmpty()) {
                    val pillArt = getCachedPillArtwork(albumArt)
                    expressiveWidgetIds.forEach { widgetId ->
                        safeUpdateAppWidget(
                            appWidgetManager,
                            widgetId,
                            createExpressiveRemoteViewsForSize(
                                appWidgetManager.getAppWidgetOptions(widgetId),
                                pillArt,
                                controls,
                                schemes,
                            ),
                        )
                    }
                }

                if (turntableWidgetIds.isNotEmpty()) {
                    val cookieArt = getCachedCookie12Art(albumArt)
                    turntableWidgetIds.forEach { widgetId ->
                        safeUpdateAppWidget(
                            appWidgetManager,
                            widgetId,
                            createTurntableRemoteViewsForSize(
                                appWidgetManager.getAppWidgetOptions(widgetId),
                                cookieArt,
                                controls,
                                schemes,
                            ),
                        )
                    }
                }
            }
        }

    internal suspend fun refreshWidgetsTheme() {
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

    suspend fun updateIdleMusicWidgets(appWidgetIds: IntArray) =
        updateMutex.withLock {
            if (appWidgetIds.isEmpty() || MusicService.isRunning) return@withLock
            publishedPlayback = null
            withContext(Dispatchers.IO) {
                updateMusicWidgets(appWidgetIds, idleWidgetState())
            }
        }

    suspend fun updateIdleExpressiveWidgets(appWidgetIds: IntArray) =
        updateMutex.withLock {
            if (appWidgetIds.isEmpty() || MusicService.isRunning) return@withLock
            withContext(Dispatchers.IO) {
                val appWidgetManager = getAppWidgetManager() ?: return@withContext
                val state = idleWidgetState()
                val albumArt = getCachedAlbumArt(state.artworkUri)
                val schemes = resolveSchemesForArtwork(albumArt)
                val pillArt = getCachedPillArtwork(albumArt)
                appWidgetIds.forEach { widgetId ->
                    safeUpdateAppWidget(
                        appWidgetManager,
                        widgetId,
                        createExpressiveRemoteViewsForSize(
                            appWidgetManager.getAppWidgetOptions(widgetId),
                            pillArt,
                            WidgetControls(),
                            schemes,
                        ),
                    )
                }
            }
        }

    private suspend fun updateMusicWidgets(
        appWidgetIds: IntArray,
        state: WidgetState,
    ) {
        val appWidgetManager = getAppWidgetManager() ?: return
        val albumArt = getCachedAlbumArt(state.artworkUri)
        val schemes = resolveSchemesForArtwork(albumArt)
        appWidgetIds.forEach { widgetId ->
            val snapshot =
                createRemoteViewsForSize(appWidgetManager.getAppWidgetOptions(widgetId), state, albumArt, WidgetControls(), schemes)
            if (safeUpdateAppWidget(appWidgetManager, widgetId, snapshot.create())) {
                musicWidgetViews[widgetId] = snapshot
            }
        }
    }

    suspend fun updateIdleTurntableWidgets(appWidgetIds: IntArray) =
        updateMutex.withLock {
            if (appWidgetIds.isEmpty() || MusicService.isRunning) return@withLock
            withContext(Dispatchers.IO) {
                updateTurntableWidgets(appWidgetIds, idleWidgetState())
            }
        }

    private suspend fun updateTurntableWidgets(
        appWidgetIds: IntArray,
        state: WidgetState,
    ) {
        val appWidgetManager = getAppWidgetManager() ?: return
        val albumArt = getCachedAlbumArt(state.artworkUri)
        val schemes = resolveSchemesForArtwork(albumArt)
        val artwork = getCachedCookie12Art(albumArt)
        appWidgetIds.forEach { widgetId ->
            safeUpdateAppWidget(
                appWidgetManager,
                widgetId,
                createTurntableRemoteViewsForSize(
                    appWidgetManager.getAppWidgetOptions(widgetId),
                    artwork,
                    WidgetControls(),
                    schemes,
                ),
            )
        }
    }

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
        val density = context.resources.displayMetrics.density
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
                val verticalDp = ((height - targetPillHeight) / 2f).coerceAtLeast(0f)
                val verticalPx = (verticalDp * density).roundToInt()
                views.setViewPadding(android.R.id.background, 0, verticalPx, 0, verticalPx)
            }

            MusicWidgetLayout.SQUARE -> {
                // Keep 2x2 cards close to expressive squircle proportions on extra-tall 5x5 grids.
                val maxCardHeight = maxOf(width * 1.28f, 196f)
                val verticalDp = ((height - maxCardHeight) / 2f).coerceAtLeast(0f)
                val verticalPx = (verticalDp * density).roundToInt()
                views.setViewPadding(android.R.id.background, 0, verticalPx, 0, verticalPx)
            }

            MusicWidgetLayout.PLAYER -> {
                // Prevent extra-tall 2-row cells from creating empty space above the player content.
                val maxPlayerHeight = maxOf(204f, 110f + 45f * context.resources.configuration.fontScale)
                val verticalDp = ((height - maxPlayerHeight) / 2f).coerceAtLeast(0f)
                val verticalPx = (verticalDp * density).roundToInt()
                views.setViewPadding(android.R.id.background, 0, verticalPx, 0, verticalPx)
            }
        }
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

    private fun createExpressiveRemoteViewsForSize(
        options: Bundle,
        pillArt: Bitmap?,
        controls: WidgetControls,
        schemes: WidgetColorSchemes,
    ): RemoteViews {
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
        }.create()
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
    ): RemoteViews {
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
        }.create()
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
                val schemes = resolveSchemesForArtwork(albumArt)
                when (kind) {
                    WidgetKind.MUSIC -> {
                        createRemoteViewsForSize(options, state, albumArt, controls, schemes).create()
                    }

                    WidgetKind.EXPRESSIVE -> {
                        createExpressiveRemoteViewsForSize(options, getCachedPillArtwork(albumArt), controls, schemes)
                    }

                    else -> {
                        createTurntableRemoteViewsForSize(options, getCachedCookie12Art(albumArt), controls, schemes)
                    }
                }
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
        cachedPillArt = null
        cachedWideCardArt = null
        cachedArtworkSeed = null
        return albumArt
    }

    private fun getCachedCookie12Art(albumArt: Bitmap?): Bitmap? =
        cachedCookie12Art ?: albumArt?.let(::getCookieBitmap)?.also { cachedCookie12Art = it }

    private fun getCachedCookie9Art(albumArt: Bitmap?): Bitmap? =
        cachedCookie9Art ?: albumArt?.let(::getCookie9Bitmap)?.also { cachedCookie9Art = it }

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
