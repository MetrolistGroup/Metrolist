/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.util.LruCache
import android.view.View
import android.widget.RemoteViews
import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.toBitmap
import com.metrolist.android.App
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.playback.mediaArtworkUri
import com.metrolist.android.ui.theme.extractThemeColor
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.ui.components.libraryCover
import com.metrolist.shared.widget.WidgetQuickPickSource
import com.metrolist.shared.widget.WidgetQuickPickTitles
import com.metrolist.shared.widget.quickPicks
import com.metrolist.shared.widget.widgetQuickPickSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

class PlaylistWidgetManager(
    private val context: Context,
    private val database: MusicDatabase,
    private val applicationScope: CoroutineScope,
    private val imageLoader: ImageLoader,
) {
    @Volatile private var cachedArtworkUri: String? = null

    @Volatile private var cachedAlbumArt: Bitmap? = null

    @Volatile private var cachedCookieAlbumArt: Bitmap? = null

    @Volatile private var cachedCookieSource: Bitmap? = null

    @Volatile private var cachedArtworkSeed: Color? = null
    private val fallbackArtworkCache = LruCache<FallbackArtworkKey, Bitmap>(8)

    @Volatile private var cookieAppIcon: Bitmap? = null

    @Volatile
    private var lastWidgetState =
        WidgetState(
            title = context.getString(R.string.not_playing),
            artist = context.getString(R.string.choose_something_below),
            artworkUri = null,
            isPlaying = false,
            isLiked = false,
            duration = 0,
            currentPosition = 0,
        )

    private var lastControls = WidgetControls()

    private val updateMutex = Mutex()
    private val progressBuckets = mutableMapOf<Int, Long>()

    private var observation: Job? = null
    private val quickPickCapacity = MutableStateFlow(0)

    @Volatile private var quickPickSnapshot: WidgetQuickPickSource? = null

    @Synchronized
    fun updateObservation() {
        if (!(context.applicationContext as App).onboardingManager.isComplete) {
            stopObservation()
            return
        }
        val manager = getAppWidgetManager() ?: return
        val widgetIds = manager.getAppWidgetIds(ComponentName(context, PlaylistWidgetReceiver::class.java))
        quickPickCapacity.value =
            widgetIds.maxOfOrNull { id -> quickPickCapacity(manager.getAppWidgetOptions(id)) } ?: 0
        if (widgetIds.isEmpty()) {
            stopObservation()
        } else if (observation?.isActive != true) {
            observation = observeQuickPickChanges()
        }
    }

    @Synchronized
    fun stopObservation() {
        observation?.cancel()
        observation = null
        quickPickSnapshot = null
    }

    private fun getAppWidgetManager(): AppWidgetManager? {
        val manager = AppWidgetManager.getInstance(context)
        if (manager == null) stopObservation()
        return manager
    }

    suspend fun updateIdleWidgets() {
        updateWidgets(
            title = context.getString(R.string.not_playing),
            artist = context.getString(R.string.choose_something_below),
            artworkUri = null,
            isPlaying = false,
            isLiked = false,
            duration = 0,
            currentPosition = 0,
        )
    }

    internal suspend fun updateWidgets(
        title: String,
        artist: String,
        artworkUri: String?,
        isPlaying: Boolean,
        isLiked: Boolean,
        duration: Long = 0,
        currentPosition: Long = 0,
        controls: WidgetControls = WidgetControls(playbackRequested = isPlaying),
    ) {
        synchronized(this) {
            lastWidgetState = WidgetState(title, artist, artworkUri, isPlaying, isLiked, duration, currentPosition)
            lastControls = controls
        }
        refreshWidgetsFromLastState()
    }

    internal suspend fun updateProgress(
        duration: Long,
        position: Long,
    ) = updateMutex.withLock {
        val manager = getAppWidgetManager() ?: return@withLock
        val ids = manager.getAppWidgetIds(ComponentName(context, PlaylistWidgetReceiver::class.java))
        progressBuckets.keys.retainAll(ids.toSet())
        synchronized(this) {
            lastWidgetState = lastWidgetState.copy(duration = duration, currentPosition = position)
        }
        val bucket = position.coerceAtLeast(0L) / 1000L
        ids.forEach { id ->
            if (progressBuckets[id] == null || progressBuckets[id] == bucket) return@forEach
            val options = manager.getAppWidgetOptions(id)
            if (options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) < PLAYLIST_WIDGET_COMPACT_MAX_WIDTH_DP) return@forEach
            val views =
                RemoteViews(context.packageName, R.layout.widget_playlist).apply {
                    setWidgetProgress(playlistWidgetProgressIds, duration, position)
                }
            manager.partiallyUpdateAppWidget(id, views)
            progressBuckets[id] = bucket
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeQuickPickChanges(): Job =
        database
            .widgetQuickPickSource(quickPickCapacity, ::needsTopWidgetSong)
            .debounce(500L.milliseconds)
            .onEach { snapshot ->
                synchronized(this) { quickPickSnapshot = snapshot }
                refreshWidgetsFromLastState()
            }.launchIn(applicationScope)

    internal suspend fun refreshWidgetsFromLastState() {
        // MusicService can publish before startup has read the onboarding state that updateObservation needs.
        (context.applicationContext as App).startup.await()
        updateMutex.withLock {
            val appWidgetManager = getAppWidgetManager() ?: return@withLock
            val widgetIds = appWidgetManager.getAppWidgetIds(ComponentName(context, PlaylistWidgetReceiver::class.java))
            updateObservation()
            if (widgetIds.isEmpty()) return@withLock
            val (state, controls) = synchronized(this) { lastWidgetState to lastControls }
            val picks = quickPickSnapshot
            val albumArt = getCachedAlbumArt(state.artworkUri)
            val config = WidgetThemeConfig.fromSettings()
            val seed =
                if (config.materialYouEnabled && config.dynamicTheme) {
                    cachedArtworkSeed ?: albumArt?.extractThemeColor()?.also { cachedArtworkSeed = it }
                } else {
                    null
                }
            val schemes = resolveWidgetColorSchemes(context, seed, config)
            val quickPicks = buildQuickPicks()
            widgetIds.forEach { widgetId ->
                val views =
                    createRemoteViews(
                        options = appWidgetManager.getAppWidgetOptions(widgetId),
                        title = state.title,
                        artist = state.artist,
                        albumArt = albumArt,
                        controls = controls,
                        isLiked = state.isLiked,
                        duration = state.duration,
                        currentPosition = state.currentPosition,
                        quickPicks = quickPicks,
                        schemes = schemes,
                    )
                synchronized(this) {
                    if (lastWidgetState === state && quickPickSnapshot === picks) {
                        appWidgetManager.updateAppWidget(widgetId, views)
                        if (state.duration > 0) {
                            progressBuckets[widgetId] = state.currentPosition.coerceAtLeast(0L) / 1000L
                        } else {
                            progressBuckets.remove(widgetId)
                        }
                    }
                }
            }
        }
    }

    private suspend fun createRemoteViews(
        options: Bundle,
        title: String,
        artist: String,
        albumArt: Bitmap?,
        controls: WidgetControls,
        isLiked: Boolean,
        duration: Long,
        currentPosition: Long,
        quickPicks: List<QuickPick>,
        schemes: WidgetColorSchemes,
    ): RemoteViews {
        if (options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) < PLAYLIST_WIDGET_COMPACT_MAX_WIDTH_DP) {
            return createCompactRemoteViews(options, title, artist, albumArt, controls, quickPicks, schemes)
        }

        val views = RemoteViews(context.packageName, R.layout.widget_playlist)
        views.setTextViewText(R.id.widget_playlist_song_title, title)
        views.setTextViewText(R.id.widget_playlist_artist_name, artist)
        views.setImageViewBitmap(R.id.widget_playlist_album_art, albumArt?.let { getCookieAlbumArt(it) } ?: getCookieAppIcon())
        views.setImageViewBitmap(R.id.widget_playlist_play_bg, cookie12MaskBitmap())
        if (isLiked) {
            views.setImageViewBitmap(R.id.widget_playlist_like_bg, cookie9MaskBitmap())
        } else {
            views.setImageViewResource(R.id.widget_playlist_like_bg, R.drawable.widget_circle_bg)
        }
        views.setImageViewResource(
            R.id.widget_playlist_play_pause,
            if (controls.playbackRequested) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
        views.setWidgetTint(context, R.id.widget_playlist_shuffle_bg, schemes) {
            if (controls.isShuffled) it.primary else it.secondaryContainer
        }
        views.setWidgetTint(context, R.id.widget_playlist_shuffle_icon, schemes) {
            if (controls.isShuffled) it.onPrimary else it.onSecondaryContainer
        }
        views.setContentDescription(
            R.id.widget_playlist_shuffle_container,
            context.getString(if (controls.isShuffled) R.string.shuffle_on else R.string.shuffle_off),
        )
        views.setImageViewResource(
            R.id.widget_playlist_like_button,
            if (isLiked) R.drawable.ic_widget_heart_nav else R.drawable.ic_widget_heart_outline_nav,
        )
        if (duration > 0) {
            views.setViewVisibility(R.id.widget_playlist_progress_container, View.VISIBLE)
            views.setWidgetProgress(playlistWidgetProgressIds, duration, currentPosition)
        } else {
            views.setViewVisibility(R.id.widget_playlist_progress_container, View.INVISIBLE)
        }

        views.setWidgetTint(context, R.id.widget_playlist_surface_background, schemes, ::widgetSurfaceRole)
        views.setWidgetTextColor(context, R.id.widget_playlist_song_title, schemes) { it.onSurface }
        views.setWidgetTextColor(context, R.id.widget_playlist_artist_name, schemes) { it.onSurfaceVariant }
        views.setWidgetTint(context, R.id.widget_playlist_prev_bg, schemes) { it.secondaryContainer }
        views.setWidgetTint(context, R.id.widget_playlist_next_bg, schemes) { it.secondaryContainer }
        views.setWidgetTint(context, R.id.widget_playlist_prev_icon, schemes) { it.onSecondaryContainer }
        views.setWidgetTint(context, R.id.widget_playlist_next_icon, schemes) { it.onSecondaryContainer }
        views.setWidgetTint(context, R.id.widget_playlist_play_bg, schemes) { it.primary }
        views.setWidgetTint(context, R.id.widget_playlist_play_pause, schemes) { it.onPrimary }
        views.setWidgetTint(context, R.id.widget_playlist_like_bg, schemes) {
            if (isLiked) it.tertiary else it.tertiaryContainer
        }
        views.setWidgetTint(context, R.id.widget_playlist_like_button, schemes) {
            if (isLiked) it.onTertiary else it.onTertiaryContainer
        }
        views.setWidgetProgressTint(context, playlistWidgetProgressIds, schemes)

        views.setOnClickPendingIntent(android.R.id.background, getOpenAppIntent())
        views.setOnClickPendingIntent(R.id.widget_playlist_album_art, getOpenAppIntent())
        views.setOnClickPendingIntent(R.id.widget_playlist_prev_container, getMusicWidgetIntent(MusicWidgetReceiver.ACTION_PREVIOUS, 501))
        views.setOnClickPendingIntent(
            R.id.widget_playlist_play_pause_container,
            getMusicWidgetIntent(MusicWidgetReceiver.ACTION_PLAY_PAUSE, 502),
        )
        views.setOnClickPendingIntent(R.id.widget_playlist_next_container, getMusicWidgetIntent(MusicWidgetReceiver.ACTION_NEXT, 503))
        views.setOnClickPendingIntent(
            R.id.widget_playlist_shuffle_container,
            getMusicWidgetIntent(MusicWidgetReceiver.ACTION_SHUFFLE, 506),
        )
        views.setOnClickPendingIntent(R.id.widget_playlist_like_container, getMusicWidgetIntent(MusicWidgetReceiver.ACTION_LIKE, 504))
        views.setContentDescription(
            R.id.widget_playlist_play_pause_container,
            context.getString(if (controls.playbackRequested) R.string.pause else R.string.play),
        )
        views.setContentDescription(
            R.id.widget_playlist_like_container,
            context.getString(if (isLiked) R.string.unlike else R.string.action_like),
        )
        views.setBoolean(R.id.widget_playlist_play_pause_container, "setEnabled", controls.canPlayPause)
        views.setBoolean(R.id.widget_playlist_shuffle_container, "setEnabled", controls.canPlayPause)
        views.setInt(R.id.widget_playlist_shuffle_icon, "setImageAlpha", if (controls.canPlayPause) 255 else 97)
        views.setBoolean(R.id.widget_playlist_prev_container, "setEnabled", controls.canPrevious)
        views.setBoolean(R.id.widget_playlist_next_container, "setEnabled", controls.canNext)
        views.setBoolean(R.id.widget_playlist_like_container, "setEnabled", controls.canLike)
        views.setInt(R.id.widget_playlist_play_pause, "setImageAlpha", if (controls.canPlayPause) 255 else 97)
        views.setInt(R.id.widget_playlist_prev_icon, "setImageAlpha", if (controls.canPrevious) 255 else 97)
        views.setInt(R.id.widget_playlist_next_icon, "setImageAlpha", if (controls.canNext) 255 else 97)
        views.setInt(R.id.widget_playlist_like_button, "setImageAlpha", if (controls.canLike) 255 else 97)
        bindQuickPicks(views, options, quickPicks, schemes)
        return views
    }

    private fun quickPickCapacity(options: Bundle): Int =
        playlistWidgetQuickPickCapacity(
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
            appWidgetSizes(options).maxOf { (_, height) -> height },
        )

    // Each launcher size gets as many quick pick rows as its height fits, so tall cells are not left empty.
    private suspend fun createCompactRemoteViews(
        options: Bundle,
        title: String,
        artist: String,
        albumArt: Bitmap?,
        controls: WidgetControls,
        quickPicks: List<QuickPick>,
        schemes: WidgetColorSchemes,
    ): RemoteViews {
        val sizes = appWidgetSizes(options)
        val artwork = albumArt?.let { getCookieAlbumArt(it) } ?: getCookieAppIcon()
        val currentScheme = schemes.current(context)
        // Load each bitmap once: RemoteViews shares identical bitmaps across the size variants.
        val picks =
            quickPicks.take(sizes.maxOf { (_, height) -> playlistWidgetCompactPickRows(height) }).map { item ->
                item to
                    (
                        item.thumbnailUrl
                            ?.let { loadBitmap(it, 180) }
                            ?.let { getRoundedCornerBitmap(it) }
                            ?: getFallbackArtwork(item, currentScheme)
                    )
            }
        val views =
            sizes.map { (_, height) ->
                createCompactRemoteViews(title, artist, artwork, controls, picks.take(playlistWidgetCompactPickRows(height)), schemes)
            }
        return sizedRemoteViews(sizes, views, hasExactAppWidgetSizes(options))
    }

    private fun createCompactRemoteViews(
        title: String,
        artist: String,
        artwork: Bitmap,
        controls: WidgetControls,
        picks: List<Pair<QuickPick, Bitmap>>,
        schemes: WidgetColorSchemes,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_playlist_compact)
        views.setTextViewText(R.id.widget_playlist_compact_song_title, title)
        views.setTextViewText(R.id.widget_playlist_compact_artist_name, artist)
        views.setImageViewBitmap(R.id.widget_playlist_compact_album_art, artwork)
        views.setImageViewBitmap(R.id.widget_playlist_compact_play_bg, cookie12MaskBitmap())
        views.setImageViewResource(
            R.id.widget_playlist_compact_play_pause,
            if (controls.playbackRequested) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )

        views.setWidgetTint(context, R.id.widget_playlist_surface_background, schemes, ::widgetSurfaceRole)
        views.setWidgetTextColor(context, R.id.widget_playlist_compact_song_title, schemes) { it.onSurface }
        views.setWidgetTextColor(context, R.id.widget_playlist_compact_artist_name, schemes) { it.onSurfaceVariant }
        views.setWidgetTint(context, R.id.widget_playlist_compact_play_bg, schemes) { it.primary }
        views.setWidgetTint(context, R.id.widget_playlist_compact_play_pause, schemes) { it.onPrimary }

        views.setOnClickPendingIntent(android.R.id.background, getOpenAppIntent())
        views.setOnClickPendingIntent(R.id.widget_playlist_compact_album_art, getOpenAppIntent())
        views.setOnClickPendingIntent(
            R.id.widget_playlist_compact_play_container,
            getMusicWidgetIntent(MusicWidgetReceiver.ACTION_PLAY_PAUSE, 505),
        )

        views.setContentDescription(
            R.id.widget_playlist_compact_play_container,
            context.getString(if (controls.playbackRequested) R.string.pause else R.string.play),
        )
        views.setBoolean(R.id.widget_playlist_compact_play_container, "setEnabled", controls.canPlayPause)
        views.setInt(R.id.widget_playlist_compact_play_pause, "setImageAlpha", if (controls.canPlayPause) 255 else 97)

        views.removeAllViews(R.id.widget_playlist_compact_quick_picks)
        picks.forEach { (quickPick, pickArtwork) ->
            val row = RemoteViews(context.packageName, R.layout.widget_playlist_compact_pick)
            row.setTextViewText(R.id.widget_playlist_compact_quick_pick_title, quickPick.title)
            row.setWidgetTextColor(context, R.id.widget_playlist_compact_quick_pick_title, schemes) { it.onSurface }
            row.setWidgetTint(context, R.id.widget_playlist_compact_quick_pick_play_bg, schemes) { it.primaryContainer }
            row.setWidgetTint(context, R.id.widget_playlist_compact_quick_pick_play, schemes) { it.onPrimaryContainer }
            row.setImageViewBitmap(R.id.widget_playlist_compact_quick_pick_art, pickArtwork)
            row.setContentDescription(
                R.id.widget_playlist_compact_quick_pick_play_container,
                context.getString(R.string.widget_play_item, quickPick.title),
            )
            row.setOnClickPendingIntent(R.id.widget_playlist_compact_quick_pick, getOpenTargetIntent(quickPick))
            row.setOnClickPendingIntent(R.id.widget_playlist_compact_quick_pick_play_container, getPlayTargetIntent(quickPick))
            views.addView(R.id.widget_playlist_compact_quick_picks, row)
        }
        return views
    }

    private suspend fun bindQuickPicks(
        views: RemoteViews,
        options: Bundle,
        quickPicks: List<QuickPick>,
        schemes: WidgetColorSchemes,
    ) {
        val displayCount =
            playlistWidgetDisplayCount(
                quickPicks.size,
                quickPickCapacity(options),
            )
        val visiblePicks = quickPicks.take(displayCount)
        val visibleSlots = (0 until displayCount).toSet()
        val reservedEmptySlots = reservedEmptySlotsFor(displayCount)

        views.setViewVisibility(R.id.widget_playlist_quick_picks_section, if (displayCount > 0) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_playlist_row_2, if (displayCount > 4) View.VISIBLE else View.GONE)

        cardSlots.forEachIndexed { index, slot ->
            val visibility =
                when {
                    index in visibleSlots -> View.VISIBLE
                    index in reservedEmptySlots -> View.INVISIBLE
                    else -> View.GONE
                }
            views.setViewVisibility(slot.containerId, visibility)
        }

        val currentScheme = schemes.current(context)
        visiblePicks.forEachIndexed { index, item ->
            val slot = cardSlots[index]
            views.setTextViewText(slot.titleId, item.title)
            views.setWidgetTextColor(context, slot.titleId, schemes) { it.onSurface }
            views.setImageViewResource(slot.playIconId, R.drawable.ic_widget_play_low)
            views.setWidgetTint(context, slot.playBgId, schemes) { it.primaryContainer }
            views.setWidgetTint(context, slot.playIconId, schemes) { it.onPrimaryContainer }
            views.setImageViewBitmap(
                slot.artworkId,
                item.thumbnailUrl
                    ?.let { loadBitmap(it, 180) }
                    ?.let { getRoundedCornerBitmap(it) }
                    ?: getFallbackArtwork(item, currentScheme),
            )
            views.setOnClickPendingIntent(slot.containerId, getOpenTargetIntent(item))
            views.setContentDescription(slot.playContainerId, context.getString(R.string.widget_play_item, item.title))
            views.setOnClickPendingIntent(slot.playContainerId, getPlayTargetIntent(item))
        }
    }

    private fun reservedEmptySlotsFor(displayCount: Int): Set<Int> =
        when (displayCount) {
            1 -> setOf(1, 2, 3)
            2 -> setOf(2, 3)
            3 -> setOf(3)
            else -> emptySet()
        }

    private fun buildQuickPicks(snapshot: WidgetQuickPickSource? = quickPickSnapshot): List<QuickPick> {
        val titles =
            WidgetQuickPickTitles(
                liked = context.getString(R.string.liked_songs),
                downloaded = context.getString(R.string.downloaded_songs),
                top = context.getString(R.string.my_top),
            )
        return snapshot?.quickPicks(titles).orEmpty().map {
            val isLiked = it.targetType == PlaylistWidgetReceiver.TARGET_TYPE_LIKED
            QuickPick(
                key = it.key,
                targetType = it.targetType,
                targetId = it.targetId,
                title = it.title,
                thumbnailUrl = it.thumbnailUrl,
                fallbackIconRes = if (isLiked) R.drawable.ic_widget_heart_nav else R.drawable.ic_widget_play,
            )
        }
    }

    private suspend fun getCachedAlbumArt(artworkUri: String?): Bitmap? {
        if (artworkUri == null) {
            cachedArtworkUri = null
            cachedAlbumArt = null
            cachedCookieAlbumArt = null
            cachedCookieSource = null
            cachedArtworkSeed = null
            return null
        }
        if (artworkUri != cachedArtworkUri) {
            val loaded = loadBitmap(artworkUri, 240)
            cachedAlbumArt = loaded
            cachedCookieAlbumArt = null
            cachedCookieSource = null
            cachedArtworkSeed = null
            cachedArtworkUri = artworkUri.takeIf { loaded != null }
        }
        return cachedAlbumArt
    }

    private fun getCookieAlbumArt(albumArt: Bitmap): Bitmap {
        val cached = cachedCookieAlbumArt
        if (cached != null && cachedCookieSource === albumArt) return cached
        return getCookie9Bitmap(albumArt).also {
            cachedCookieSource = albumArt
            cachedCookieAlbumArt = it
        }
    }

    private suspend fun loadBitmap(
        uri: String,
        size: Int,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                val request =
                    ImageRequest
                        .Builder(context)
                        .data(if (libraryCover(uri) != null) mediaArtworkUri(context, uri) else uri)
                        .size(size, size)
                        .allowHardware(false)
                        .crossfade(false)
                        .build()
                imageLoader.execute(request).image?.toBitmap()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    private fun getFallbackArtwork(
        item: QuickPick,
        scheme: ColorScheme,
    ): Bitmap {
        val (containerColor, contentColor) =
            when (item.targetType) {
                PlaylistWidgetReceiver.TARGET_TYPE_LIKED -> scheme.tertiaryContainer.toArgb() to scheme.onTertiaryContainer.toArgb()
                PlaylistWidgetReceiver.TARGET_TYPE_DOWNLOADED -> scheme.secondaryContainer.toArgb() to scheme.onSecondaryContainer.toArgb()
                PlaylistWidgetReceiver.TARGET_TYPE_TOP -> scheme.primaryContainer.toArgb() to scheme.onPrimaryContainer.toArgb()
                else -> scheme.surfaceContainerHighest.toArgb() to scheme.onSurfaceVariant.toArgb()
            }
        val cacheKey = FallbackArtworkKey(item.fallbackIconRes, containerColor, contentColor)
        fallbackArtworkCache[cacheKey]?.let { return it }

        val size = 240
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val background =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = containerColor
            }
        val cornerRadius = artworkCornerRadius(size)
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), cornerRadius, cornerRadius, background)
        AppCompatResources.getDrawable(context, item.fallbackIconRes)?.mutate()?.let { icon ->
            icon.setTint(contentColor)
            val iconSize = 104
            val iconOffset = (size - iconSize) / 2
            icon.setBounds(iconOffset, iconOffset, iconOffset + iconSize, iconOffset + iconSize)
            icon.draw(canvas)
        }
        fallbackArtworkCache.put(cacheKey, bitmap)
        return bitmap
    }

    private fun getCookieAppIcon(): Bitmap {
        cookieAppIcon?.let { return it }
        val drawable = context.packageManager.getApplicationIcon(context.packageName)
        val bitmap = createBitmap(240, 240)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, 240, 240)
        drawable.draw(canvas)
        return getCookie9Bitmap(bitmap).also { cookieAppIcon = it }
    }

    private fun getOpenAppIntent(): PendingIntent = openAppPendingIntent(context, 500)

    private fun getOpenTargetIntent(item: QuickPick): PendingIntent =
        PendingIntent.getActivity(
            context,
            item.key.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_WIDGET_TARGET
                data = item.pendingIntentData()
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_WIDGET_TARGET_TYPE, item.targetType)
                putExtra(MainActivity.EXTRA_WIDGET_TARGET_ID, item.targetId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun getPlayTargetIntent(item: QuickPick): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            item.key.hashCode() xor 0x3522,
            Intent(context, WidgetActionReceiver::class.java).apply {
                action = PlaylistWidgetReceiver.ACTION_PLAY_TARGET
                data = item.pendingIntentData()
                putExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TYPE, item.targetType)
                putExtra(PlaylistWidgetReceiver.EXTRA_TARGET_ID, item.targetId)
                putExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TITLE, item.title)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun QuickPick.pendingIntentData(): Uri =
        Uri
            .Builder()
            .scheme("metrolist-widget")
            .authority("playlist-target")
            .appendPath(targetType)
            .appendPath(targetId)
            .build()

    private fun getMusicWidgetIntent(
        action: String,
        requestCode: Int,
    ): PendingIntent = widgetActionPendingIntent(context, action, requestCode)

    private data class QuickPick(
        val key: String,
        val targetType: String,
        val targetId: String,
        val title: String,
        val thumbnailUrl: String?,
        val fallbackIconRes: Int,
    )

    private data class CardSlot(
        val containerId: Int,
        val artworkId: Int,
        val playContainerId: Int,
        val playBgId: Int,
        val playIconId: Int,
        val titleId: Int,
    )

    private data class FallbackArtworkKey(
        val fallbackIconRes: Int,
        val containerColor: Int,
        val contentColor: Int,
    )

    private val cardSlots =
        listOf(
            CardSlot(
                R.id.widget_playlist_card_1,
                R.id.widget_playlist_card_1_art,
                R.id.widget_playlist_card_1_play_container,
                R.id.widget_playlist_card_1_play_bg,
                R.id.widget_playlist_card_1_play,
                R.id.widget_playlist_card_1_title,
            ),
            CardSlot(
                R.id.widget_playlist_card_2,
                R.id.widget_playlist_card_2_art,
                R.id.widget_playlist_card_2_play_container,
                R.id.widget_playlist_card_2_play_bg,
                R.id.widget_playlist_card_2_play,
                R.id.widget_playlist_card_2_title,
            ),
            CardSlot(
                R.id.widget_playlist_card_3,
                R.id.widget_playlist_card_3_art,
                R.id.widget_playlist_card_3_play_container,
                R.id.widget_playlist_card_3_play_bg,
                R.id.widget_playlist_card_3_play,
                R.id.widget_playlist_card_3_title,
            ),
            CardSlot(
                R.id.widget_playlist_card_4,
                R.id.widget_playlist_card_4_art,
                R.id.widget_playlist_card_4_play_container,
                R.id.widget_playlist_card_4_play_bg,
                R.id.widget_playlist_card_4_play,
                R.id.widget_playlist_card_4_title,
            ),
            CardSlot(
                R.id.widget_playlist_card_5,
                R.id.widget_playlist_card_5_art,
                R.id.widget_playlist_card_5_play_container,
                R.id.widget_playlist_card_5_play_bg,
                R.id.widget_playlist_card_5_play,
                R.id.widget_playlist_card_5_title,
            ),
            CardSlot(
                R.id.widget_playlist_card_6,
                R.id.widget_playlist_card_6_art,
                R.id.widget_playlist_card_6_play_container,
                R.id.widget_playlist_card_6_play_bg,
                R.id.widget_playlist_card_6_play,
                R.id.widget_playlist_card_6_title,
            ),
            CardSlot(
                R.id.widget_playlist_card_7,
                R.id.widget_playlist_card_7_art,
                R.id.widget_playlist_card_7_play_container,
                R.id.widget_playlist_card_7_play_bg,
                R.id.widget_playlist_card_7_play,
                R.id.widget_playlist_card_7_title,
            ),
            CardSlot(
                R.id.widget_playlist_card_8,
                R.id.widget_playlist_card_8_art,
                R.id.widget_playlist_card_8_play_container,
                R.id.widget_playlist_card_8_play_bg,
                R.id.widget_playlist_card_8_play,
                R.id.widget_playlist_card_8_title,
            ),
        )
}
