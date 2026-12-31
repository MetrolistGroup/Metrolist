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
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.libraryCover
import com.metrolist.shared.widget.WidgetContent
import com.metrolist.shared.widget.WidgetKind
import com.metrolist.shared.widget.WidgetQuickPickSource
import com.metrolist.shared.widget.WidgetQuickPickTitles
import com.metrolist.shared.widget.fitting
import com.metrolist.shared.widget.quickPicks
import com.metrolist.shared.widget.widgetQuickPickSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
    private var preferPersistedArtwork = false
    private var stateGeneration = 0L

    private val updateMutex = Mutex()
    private val progressViews = mutableMapOf<Int, PlaybackWidgetRemoteViews>()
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
        val expectedGeneration = synchronized(this) { stateGeneration }
        val restored = withContext(Dispatchers.IO) { WidgetStateStore.load() }
        if (restored != null) {
            updateWidgets(
                title = restored.title,
                artist = restored.artist,
                artworkUri = restored.artworkUri,
                isPlaying = false,
                isLiked = restored.isLiked,
                duration = restored.duration,
                currentPosition = restored.currentPosition,
                controls = WidgetControls(canPlayPause = true),
                preferPersistedArtwork = true,
                expectedGeneration = expectedGeneration,
            )
        } else {
            updateWidgets(
                title = context.getString(R.string.not_playing),
                artist = context.getString(R.string.choose_something_below),
                artworkUri = null,
                isPlaying = false,
                isLiked = false,
                duration = 0,
                currentPosition = 0,
                expectedGeneration = expectedGeneration,
            )
        }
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
        preferPersistedArtwork: Boolean = false,
        expectedGeneration: Long? = null,
    ) {
        val applied =
            synchronized(this) {
                if (expectedGeneration != null && expectedGeneration != stateGeneration) {
                    false
                } else {
                    lastWidgetState = WidgetState(title, artist, artworkUri, isPlaying, isLiked, duration, currentPosition)
                    lastControls = controls.copy(isLiked = isLiked)
                    this.preferPersistedArtwork = preferPersistedArtwork
                    stateGeneration++
                    true
                }
            }
        if (!applied) return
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
            val snapshot = progressViews[id] ?: return@forEach
            if (snapshot.sizes != appWidgetSizes(manager.getAppWidgetOptions(id))) return@forEach
            manager.updateAppWidget(id, snapshot.create(duration, position))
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
            progressViews.keys.retainAll(widgetIds.toSet())
            progressBuckets.keys.retainAll(widgetIds.toSet())
            if (widgetIds.isEmpty()) return@withLock
            val (state, controls, preferPersisted) = synchronized(this) { Triple(lastWidgetState, lastControls, preferPersistedArtwork) }
            val picks = quickPickSnapshot
            val albumArt = getCachedAlbumArt(state.artworkUri, preferPersisted = preferPersisted)
            val schemes = resolveSchemes(albumArt)
            val quickPicks = buildQuickPicks()
            widgetIds.forEach { widgetId ->
                val views =
                    createRemoteViews(
                        options = appWidgetManager.getAppWidgetOptions(widgetId),
                        title = state.title,
                        artist = state.artist,
                        albumArt = albumArt,
                        controls = controls,
                        duration = state.duration,
                        currentPosition = state.currentPosition,
                        quickPicks = quickPicks,
                        schemes = schemes,
                    )
                synchronized(this) {
                    if (lastWidgetState === state && quickPickSnapshot === picks) {
                        appWidgetManager.updateAppWidget(widgetId, views.create())
                        if (state.duration > 0 && views.sizes.minOf { it.first } >= PLAYLIST_WIDGET_COMPACT_MAX_WIDTH_DP &&
                            Settings.shared.widgetLayout(WidgetKind.PLAYLISTS).shows(WidgetContent.PROGRESS)
                        ) {
                            progressViews[widgetId] = views
                            progressBuckets[widgetId] = state.currentPosition.coerceAtLeast(0L) / 1000L
                        } else {
                            progressViews.remove(widgetId)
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
        duration: Long,
        currentPosition: Long,
        quickPicks: List<QuickPick>,
        schemes: WidgetColorSchemes,
    ): PlaybackWidgetRemoteViews {
        val layout = Settings.shared.widgetLayout(WidgetKind.PLAYLISTS)
        val showArtwork = layout.shows(WidgetContent.ARTWORK)
        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        if (width < PLAYLIST_WIDGET_COMPACT_MAX_WIDTH_DP) {
            return createCompactRemoteViews(options, title, artist, albumArt, controls, quickPicks, schemes)
        }

        val views = RemoteViews(context.packageName, R.layout.widget_playlist)
        views.setTextViewText(R.id.widget_playlist_song_title, title)
        views.setTextViewText(R.id.widget_playlist_artist_name, artist)
        views.setViewVisibility(R.id.widget_playlist_artist_name, if (layout.shows(WidgetContent.ARTIST)) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_playlist_album_art, if (showArtwork) View.VISIBLE else View.GONE)
        views.setImageViewBitmap(R.id.widget_playlist_album_art, albumArt?.let { getCookieAlbumArt(it) } ?: getCookieAppIcon())
        when {
            !layout.shows(WidgetContent.PROGRESS) -> {
                views.setViewVisibility(R.id.widget_playlist_progress_container, View.GONE)
            }

            duration > 0 -> {
                views.setViewVisibility(R.id.widget_playlist_progress_container, View.VISIBLE)
                views.setWidgetProgress(playlistWidgetProgressIds, duration, currentPosition)
            }

            else -> {
                views.setViewVisibility(R.id.widget_playlist_progress_container, View.INVISIBLE)
            }
        }

        views.setWidgetTint(context, R.id.widget_playlist_surface_background, schemes, ::widgetSurfaceRole)
        views.setWidgetTextColor(context, R.id.widget_playlist_song_title, schemes) { it.onSurface }
        views.setWidgetTextColor(context, R.id.widget_playlist_artist_name, schemes) { it.onSurfaceVariant }
        views.setWidgetProgressTint(context, playlistWidgetProgressIds, schemes)

        views.setOnClickPendingIntent(android.R.id.background, getOpenAppIntent())
        views.setOnClickPendingIntent(R.id.widget_playlist_album_art, getOpenAppIntent())
        bindQuickPicks(views, options, quickPicks, schemes)
        val sizes = appWidgetSizes(options)
        val layouts =
            sizes.map { (availableWidth, _) ->
                views.copyRemoteViews().apply {
                    bindWidgetButtons(
                        context,
                        R.id.widget_playlist_controls,
                        layout.groups.fitting(WidgetButtonSize.MEDIUM.slots(availableWidth - if (showArtwork) 104 else 40)),
                        controls,
                        schemes,
                        WidgetButtonSize.MEDIUM,
                        WidgetButtonColors.Secondary,
                    )
                }
            }
        return PlaybackWidgetRemoteViews(context, sizes, layouts, hasExactAppWidgetSizes(options))
    }

    internal suspend fun createPreview(
        options: Bundle,
        state: WidgetState,
        controls: WidgetControls,
    ): RemoteViews {
        val capacity = quickPickCapacity(options)
        val snapshot = quickPickSnapshot
        val source =
            when {
                snapshot == null -> {
                    database.widgetQuickPickSource(flowOf(capacity), ::needsTopWidgetSong).first()
                }

                // A smaller installed widget can skip the My top query.
                snapshot.topSongs.isEmpty() && needsTopWidgetSong(snapshot.quickPicks(null).size, capacity) -> {
                    snapshot.copy(topSongs = database.dao().topWidgetSong().first())
                }

                else -> {
                    snapshot
                }
            }
        // Preview artwork must never hold the installed widgets' lock or mutate their bitmap cache.
        return with(PlaylistWidgetManager(context, database, applicationScope, imageLoader)) {
            val albumArt = getCachedAlbumArt(state.artworkUri)
            createRemoteViews(
                options = options,
                title = state.title,
                artist = state.artist,
                albumArt = albumArt,
                controls = controls,
                duration = state.duration,
                currentPosition = state.currentPosition,
                quickPicks = buildQuickPicks(source),
                schemes = resolveSchemes(albumArt),
            ).create()
        }
    }

    private fun resolveSchemes(albumArt: Bitmap?): WidgetColorSchemes {
        val config = WidgetThemeConfig.fromSettings()
        val seed =
            if (config.materialYouEnabled && config.dynamicTheme) {
                cachedArtworkSeed ?: albumArt?.extractThemeColor()?.also { cachedArtworkSeed = it }
            } else {
                null
            }
        return resolveWidgetColorSchemes(context, seed, config)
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
    ): PlaybackWidgetRemoteViews {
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
            sizes.map { (width, height) ->
                createCompactRemoteViews(
                    width,
                    title,
                    artist,
                    artwork,
                    controls,
                    picks.take(playlistWidgetCompactPickRows(height)),
                    schemes,
                )
            }
        return PlaybackWidgetRemoteViews(context, sizes, views, hasExactAppWidgetSizes(options))
    }

    private fun createCompactRemoteViews(
        width: Int,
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
        val layout = Settings.shared.widgetLayout(WidgetKind.PLAYLISTS)
        val showArtwork = layout.shows(WidgetContent.ARTWORK)
        views.setViewVisibility(R.id.widget_playlist_compact_album_art, if (showArtwork) View.VISIBLE else View.GONE)
        views.setViewVisibility(
            R.id.widget_playlist_compact_artist_name,
            if (layout.shows(WidgetContent.ARTIST)) View.VISIBLE else View.GONE,
        )
        views.bindWidgetButtons(
            context,
            R.id.widget_playlist_controls,
            // 60dp stay free for the title next to the padding, its margins and the artwork.
            layout.groups.fitting(WidgetButtonSize.MEDIUM.slots(width - 82 - if (showArtwork) 48 else 0)),
            controls,
            schemes,
            WidgetButtonSize.MEDIUM,
            WidgetButtonColors.Secondary,
        )

        views.setWidgetTint(context, R.id.widget_playlist_surface_background, schemes, ::widgetSurfaceRole)
        views.setWidgetTextColor(context, R.id.widget_playlist_compact_song_title, schemes) { it.onSurface }
        views.setWidgetTextColor(context, R.id.widget_playlist_compact_artist_name, schemes) { it.onSurfaceVariant }

        views.setOnClickPendingIntent(android.R.id.background, getOpenAppIntent())
        views.setOnClickPendingIntent(R.id.widget_playlist_compact_album_art, getOpenAppIntent())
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

    private suspend fun getCachedAlbumArt(
        artworkUri: String?,
        preferPersisted: Boolean = false,
    ): Bitmap? {
        if (artworkUri == null) {
            cachedArtworkUri = null
            cachedAlbumArt = null
            cachedCookieAlbumArt = null
            cachedCookieSource = null
            cachedArtworkSeed = null
            return null
        }
        if (artworkUri != cachedArtworkUri) {
            val loaded =
                if (preferPersisted) {
                    WidgetStateStore.loadArtworkBitmap(context, artworkUri)
                        ?: loadBitmap(artworkUri, 240)?.also { recovered ->
                            WidgetStateStore.saveArtwork(context, artworkUri, recovered, onlyIfCurrent = true, overwrite = true)
                        }
                } else {
                    loadBitmap(artworkUri, 240) ?: WidgetStateStore.loadArtworkBitmap(context, artworkUri)
                }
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
