package com.metrolist.android.widget

import com.metrolist.android.data.ALL_PLAYS
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.RemoteViews
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.metrolist.android.App
import com.metrolist.android.R
import com.metrolist.android.data.PlayHistoryRepository
import com.metrolist.android.ui.screens.FlameTier
import com.metrolist.android.ui.screens.RankedItem
import com.metrolist.android.ui.screens.computeStreaks
import com.metrolist.android.ui.screens.localDate
import com.metrolist.android.ui.screens.parseStreakRecoveries
import com.metrolist.android.ui.screens.rankArtists
import com.metrolist.android.ui.screens.rankSongs
import com.metrolist.android.utils.launchAsync
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.context.GlobalContext
import timber.log.Timber
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/** Every glass widget, with the layout it uses and the size it is drawn at before the launcher tells us. */
internal enum class GlassKind(
    val receiver: Class<*>,
    val layout: Int,
    val defaultWidth: Float,
    val defaultHeight: Float,
    val playback: Boolean,
) {
    PLAYER(GlassPlayerWidgetReceiver::class.java, R.layout.widget_glass_bottom, 300f, 150f, true),
    MINI(GlassMiniWidgetReceiver::class.java, R.layout.widget_glass_pill, 300f, 64f, true),
    ART(GlassArtWidgetReceiver::class.java, R.layout.widget_glass_bottom, 150f, 150f, true),
    INFO(GlassInfoWidgetReceiver::class.java, R.layout.widget_glass_surface, 300f, 150f, true),
    PROFILE(GlassProfileWidgetReceiver::class.java, R.layout.widget_glass_surface, 300f, 150f, false),
    STREAK(GlassStreakWidgetReceiver::class.java, R.layout.widget_glass_surface, 300f, 150f, false),
    TOP(GlassTopWidgetReceiver::class.java, R.layout.widget_glass_surface, 300f, 150f, false),
}

/** Playback widgets are redrawn whenever the player changes; the launcher asks the idle state when nothing plays. */
abstract class GlassPlaybackReceiver :
    AppWidgetProvider(),
    KoinComponent {
    private val widgetManager: MetrolistWidgetManager by inject()

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        requestRefresh(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        requestRefresh(context)
    }

    override fun onDeleted(
        context: Context,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { GlassPrefs.remove(context, it) }
    }

    private fun requestRefresh(context: Context) = refreshPlayerWidgets(context, "glass") { widgetManager.updateIdleGlassWidgets() }
}

/** Profile, streak and top widgets read the listening history instead of the player. */
abstract class GlassDataReceiver : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        requestRefresh(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        requestRefresh(context)
    }

    override fun onDeleted(
        context: Context,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { GlassPrefs.remove(context, it) }
    }

    private fun requestRefresh(context: Context) {
        launchAsync {
            try {
                (context.applicationContext as App).startup.await()
                GlassWidgets.renderData(context)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.e(error, "Failed to refresh glass widgets")
            }
        }
    }
}

class GlassPlayerWidgetReceiver : GlassPlaybackReceiver()

class GlassMiniWidgetReceiver : GlassPlaybackReceiver()

class GlassArtWidgetReceiver : GlassPlaybackReceiver()

class GlassInfoWidgetReceiver : GlassPlaybackReceiver()

class GlassProfileWidgetReceiver : GlassDataReceiver()

class GlassStreakWidgetReceiver : GlassDataReceiver()

class GlassTopWidgetReceiver : GlassDataReceiver()

object GlassWidgets {
    private const val DATA_REFRESH_GAP_MS = 45_000L
    private const val DATA_REFRESH_GAP_SAVER_MS = 300_000L
    private const val AVATAR_MAX_SIDE = 480

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshing = AtomicBoolean(false)

    @Volatile
    private var lastDataRefresh = 0L

    internal fun hasAny(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return GlassKind.entries.any { manager.getAppWidgetIds(ComponentName(context, it.receiver)).isNotEmpty() }
    }

    private fun widgetSize(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        kind: GlassKind,
    ): Pair<Float, Float> {
        val options = manager.getAppWidgetOptions(id)
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val width =
            options
                .getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                .takeIf { it > 0 }
                ?.toFloat() ?: kind.defaultWidth
        val height =
            options
                .getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
                .takeIf { it > 0 }
                ?.toFloat() ?: kind.defaultHeight
        return width.coerceAtLeast(60f) to height.coerceAtLeast(40f)
    }

    private fun push(
        manager: AppWidgetManager,
        id: Int,
        views: RemoteViews,
    ) {
        try {
            manager.updateAppWidget(id, views)
        } catch (error: Exception) {
            Timber.w(error, "Failed to update glass widget %d", id)
        }
    }

    /** Draws the four playback widgets for the current song. Called by the widget manager. */
    internal fun renderPlayback(
        context: Context,
        state: WidgetState,
        controls: WidgetControls,
        art: Bitmap?,
    ) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val accent = dominantColor(art) ?: GlassDefaultAccent
        GlassKind.entries.filter { it.playback }.forEach { kind ->
            manager.getAppWidgetIds(ComponentName(context, kind.receiver)).forEach { id ->
                try {
                    val (w, h) = widgetSize(context, manager, id, kind)
                    val style = GlassPrefs.load(context, id)
                    val g = GlassCanvas(w, h, glassEnv(context, style), style)
                    when (kind) {
                        GlassKind.PLAYER -> drawPlayerScene(g, state, controls, art, accent)
                        GlassKind.MINI -> drawMiniScene(g, state, controls, art, accent)
                        GlassKind.ART -> drawArtScene(g, state, controls, art, accent)
                        else -> drawInfoScene(g, state, art, accent)
                    }
                    val views = RemoteViews(context.packageName, kind.layout)
                    views.setImageViewBitmap(R.id.widget_glass_image, g.bitmap)
                    views.setContentDescription(R.id.widget_glass_image, "${state.title}, ${state.artist}")
                    views.setOnClickPendingIntent(R.id.widget_glass_root, openAppPendingIntent(context, 0))
                    if (kind == GlassKind.PLAYER || kind == GlassKind.MINI || kind == GlassKind.ART) {
                        bindControls(context, views, controls)
                    }
                    push(manager, id, views)
                } catch (error: Exception) {
                    Timber.w(error, "Failed to draw glass widget %d", id)
                }
            }
        }
    }

    private fun bindControls(
        context: Context,
        views: RemoteViews,
        controls: WidgetControls,
    ) {
        fun bind(
            id: Int,
            label: Int,
            enabled: Boolean,
            action: String,
            requestCode: Int,
        ) {
            views.setContentDescription(id, context.getString(label))
            if (enabled) views.setOnClickPendingIntent(id, widgetActionPendingIntent(context, action, requestCode))
        }
        bind(R.id.widget_glass_prev, R.string.previous, controls.canPrevious, MusicWidgetReceiver.ACTION_PREVIOUS, 21)
        bind(
            R.id.widget_glass_play,
            if (controls.playbackRequested) R.string.pause else R.string.play,
            controls.canPlayPause,
            MusicWidgetReceiver.ACTION_PLAY_PAUSE,
            22,
        )
        bind(R.id.widget_glass_next, R.string.next, controls.canNext, MusicWidgetReceiver.ACTION_NEXT, 23)
    }

    /** Redraws the data widgets, but never more than once every 45 seconds while music is changing. */
    internal fun scheduleDataRefresh(context: Context) {
        val now = System.currentTimeMillis()
        val gap = if (powerSaverActive(context)) DATA_REFRESH_GAP_SAVER_MS else DATA_REFRESH_GAP_MS
        if (now - lastDataRefresh < gap) return
        if (!refreshing.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch {
            try {
                lastDataRefresh = System.currentTimeMillis()
                renderData(appContext)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Failed to refresh glass data widgets")
            } finally {
                refreshing.set(false)
            }
        }
    }

    internal suspend fun renderData(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val idsByKind =
            listOf(GlassKind.PROFILE, GlassKind.STREAK, GlassKind.TOP)
                .associateWith { manager.getAppWidgetIds(ComponentName(context, it.receiver)) }
                .filterValues { it.isNotEmpty() }
        if (idsByKind.isEmpty()) return

        val history = GlobalContext.get().get<PlayHistoryRepository>().getRecentPlays(limit = ALL_PLAYS)
        val restored = parseStreakRecoveries(Settings.shared.streakRecoveries).flatMapTo(mutableSetOf()) { it.restored }
        val streak = computeStreaks(history.map { it.playedAt }, restored)
        val tier = FlameTier.forStreak(streak.current)
        val nextTier = FlameTier.nextAfter(streak.current)

        idsByKind.forEach { (kind, ids) ->
            val content: Any =
                when (kind) {
                    GlassKind.PROFILE -> {
                        val name = Settings.shared.profileName.ifBlank { "Donnify" }
                        GlassProfileData(
                            name = name,
                            bio = Settings.shared.profileBio,
                            mood = Settings.shared.profileMood,
                            avatar = withContext(Dispatchers.IO) { decodeSampled(Settings.shared.profileAvatarPath) },
                            plays = history.size,
                            minutes = history.sumOf { it.playTimeMs ?: 0L } / 60_000L,
                            streak = streak.current,
                            tier = tier,
                            nextTier = nextTier,
                        )
                    }

                    GlassKind.STREAK -> {
                        val days: Set<LocalDate> =
                            history.filter { it.playedAt > 0L }.mapTo(mutableSetOf()) { it.localDate() } + restored
                        GlassStreakData(streak.current, streak.longest, tier, nextTier, days)
                    }

                    else -> {
                        val monthStart =
                            LocalDate
                                .now()
                                .withDayOfMonth(1)
                                .atStartOfDay(ZoneId.systemDefault())
                                .toInstant()
                                .toEpochMilli()
                        val month = history.filter { it.playedAt >= monthStart }
                        val artist = rankArtists(month, 1).firstOrNull()
                        GlassTopData(artist, loadBitmap(context, artist?.thumbnail, 240), rankSongs(month, 3))
                    }
                }
            ids.forEach { id ->
                try {
                    val (w, h) = widgetSize(context, manager, id, kind)
                    val style = GlassPrefs.load(context, id)
                    val g = GlassCanvas(w, h, glassEnv(context, style), style)
                    when (content) {
                        is GlassProfileData -> drawProfileScene(g, content)
                        is GlassStreakData -> drawStreakScene(g, content)
                        is GlassTopData -> drawTopScene(g, content)
                    }
                    val views = RemoteViews(context.packageName, kind.layout)
                    views.setImageViewBitmap(R.id.widget_glass_image, g.bitmap)
                    views.setContentDescription(R.id.widget_glass_image, describe(content))
                    views.setOnClickPendingIntent(R.id.widget_glass_root, openAppPendingIntent(context, 0))
                    push(manager, id, views)
                } catch (error: Exception) {
                    Timber.w(error, "Failed to draw glass widget %d", id)
                }
            }
        }
    }

    /** Redraws every glass widget right now, for example after its settings changed. */
    internal suspend fun refreshAll(context: Context) {
        GlobalContext.get().get<MetrolistWidgetManager>().refreshGlassNow()
        renderData(context)
    }

    internal fun refreshAllAsync(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            try {
                refreshAll(appContext)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Failed to refresh glass widgets")
            }
        }
    }

    /** Draws a sample of [kind] in [style] for the settings screen. */
    internal fun renderPreview(
        context: Context,
        kind: GlassKind,
        style: GlassStyle,
    ): Bitmap {
        val g = GlassCanvas(kind.defaultWidth, kind.defaultHeight, glassEnv(context, style), style)
        val sample = WidgetState("Daylight", "Maroon 5", null, true, true, 225_000L, 0L)
        val controls = WidgetControls(canPrevious = true, canNext = true, canPlayPause = true, playbackRequested = true)
        val accent = 0xFFE0568C.toInt()
        val sampleDays = (0L..3L).map { LocalDate.now().minusDays(it) }.toSet()
        when (kind) {
            GlassKind.PLAYER -> drawPlayerScene(g, sample, controls, null, accent)
            GlassKind.MINI -> drawMiniScene(g, sample, controls, null, accent)
            GlassKind.ART -> drawArtScene(g, sample, controls, null, accent)
            GlassKind.INFO -> drawInfoScene(g, sample, null, accent)
            GlassKind.PROFILE ->
                drawProfileScene(
                    g,
                    GlassProfileData("Donn", "muah", "hamuuttt", null, 749, 1608L, 8, FlameTier.LAMP, FlameTier.TORCH),
                )
            GlassKind.STREAK -> drawStreakScene(g, GlassStreakData(8, 12, FlameTier.LAMP, FlameTier.TORCH, sampleDays))
            GlassKind.TOP ->
                drawTopScene(
                    g,
                    GlassTopData(
                        RankedItem("a", "Hearts2Hearts", "", null, 33),
                        null,
                        listOf(
                            RankedItem("1", "Iconic Heart", "Hearts2Hearts", null, 8),
                            RankedItem("2", "RUDE!", "Hearts2Hearts", null, 5),
                            RankedItem("3", "Next Chapter", "Hearts2Hearts", null, 4),
                        ),
                    ),
                )
        }
        return g.bitmap
    }

    private fun describe(content: Any): String =
        when (content) {
            is GlassProfileData -> "${content.name}, ${content.plays} plays, ${content.streak} day streak"
            is GlassStreakData -> "${content.current} day listening streak, best ${content.longest}"
            is GlassTopData -> content.artist?.let { "Top artist this month: ${it.title}" } ?: "No plays this month yet"
            else -> "Donnify"
        }

    private fun decodeSampled(path: String): Bitmap? {
        if (path.isBlank()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / sample > AVATAR_MAX_SIDE * 2 || bounds.outHeight / sample > AVATAR_MAX_SIDE * 2) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (error: Exception) {
            null
        }
    }

    private suspend fun loadBitmap(
        context: Context,
        url: String?,
        size: Int,
    ): Bitmap? {
        if (url.isNullOrBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val request =
                    ImageRequest
                        .Builder(context)
                        .data(url)
                        .size(size, size)
                        .allowHardware(false)
                        .build()
                GlobalContext
                    .get()
                    .get<ImageLoader>()
                    .execute(request)
                    .image
                    ?.toBitmap()
            }.getOrNull()
        }
    }
}
