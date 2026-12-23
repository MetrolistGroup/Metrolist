package com.metrolist.android.widget

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb
import com.metrolist.android.ui.screens.FlameTier
import com.metrolist.android.ui.screens.RankedItem
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.min

/*
 * The seven liquid-glass widget layouts. Each one is a pure drawing function: data in, bitmap out.
 * Text uses the widget's own font and text colour, so every widget reads as one family.
 */

private val HeartRed = 0xFFFF5A7A.toInt()
private val Gold = 0xFFFFD54F.toInt()
private val Silver = 0xFFCFD8DC.toInt()
private val Bronze = 0xFFD9915B.toInt()

internal data class GlassProfileData(
    val name: String,
    val bio: String,
    val mood: String,
    val avatar: Bitmap?,
    val plays: Int,
    val minutes: Long,
    val streak: Int,
    val tier: FlameTier?,
    val nextTier: FlameTier?,
)

internal data class GlassStreakData(
    val current: Int,
    val longest: Int,
    val tier: FlameTier?,
    val nextTier: FlameTier?,
    val playedDays: Set<LocalDate>,
)

internal data class GlassTopData(
    val artist: RankedItem?,
    val artistArt: Bitmap?,
    val songs: List<RankedItem>,
)

private fun formatClock(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(total / 60, total % 60)
}

private fun formatListening(minutes: Long): String = "${minutes / 60}h ${minutes % 60}m"

private fun tierColors(tier: FlameTier?): Pair<Int, Int> {
    val shown = tier ?: FlameTier.CANDLE
    return shown.top.toArgb() to shown.bottom.toArgb()
}

private fun GlassCanvas.hairline(
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = style.hairline
    paint.strokeWidth = 1f
    canvas.drawLine(x1, y1, x2, y2, paint)
}

/** Three glass circles of one material: previous, play or pause (slightly larger), next. */
private fun GlassCanvas.controlRow(
    centerY: Float,
    centers: List<Float>,
    radius: Float,
    controls: WidgetControls,
    ink: Int = style.primary,
    dim: Int = style.tertiary,
) {
    val side = radius * 0.86f
    glassCircle(centers[0], centerY, side)
    icon(GlassIcon.PREVIOUS, centers[0], centerY, side * 0.92f, if (controls.canPrevious) ink else dim)
    glassCircle(centers[2], centerY, side)
    icon(GlassIcon.NEXT, centers[2], centerY, side * 0.92f, if (controls.canNext) ink else dim)
    glassCircle(centers[1], centerY, radius, 36, emphasis = true)
    icon(if (controls.playbackRequested) GlassIcon.PAUSE else GlassIcon.PLAY, centers[1], centerY, radius * 0.95f, ink)
}

/** 4x2 card: artwork, title, artist and a row of controls. */
internal fun drawPlayerScene(
    g: GlassCanvas,
    state: WidgetState,
    controls: WidgetControls,
    art: Bitmap?,
    accent: Int,
) {
    val w = g.width
    val h = g.height
    g.drawGlassBase(art, accent)
    val pad = 14f
    val topHeight = h * 0.6f
    val artSize = (topHeight - pad - 4f).coerceAtLeast(40f)
    val artRect = RectF(pad, pad, pad + artSize, pad + artSize)
    g.roundImage(art, artRect, 16f, accent)

    val tx = artRect.right + 12f
    val reserve = if (state.isLiked) 22f else 0f
    val tw = w - tx - pad - reserve
    g.text(if (state.isPlaying) "Now playing" else "Donnify", tx, pad + 10f, g.ink(GlassInkRole.TERTIARY, 11f, GlassWeight.MEDIUM), tw)
    g.text(state.title, tx, pad + 32f, g.ink(GlassInkRole.PRIMARY, 18f, GlassWeight.BOLD), tw)
    g.text(state.artist, tx, pad + 51f, g.ink(GlassInkRole.SECONDARY, 13f, GlassWeight.MEDIUM), tw)
    if (state.isLiked) g.icon(GlassIcon.HEART, w - pad - 8f, pad + 9f, 15f, HeartRed)

    val rowTop = h * 0.6f
    val centerY = rowTop + (h - rowTop) / 2f
    val radius = min((h - rowTop) / 2f - 4f, 22f).coerceAtLeast(12f)
    g.controlRow(centerY, listOf(w / 6f, w / 2f, w * 5f / 6f), radius, controls)
}

/** 4x1 pill: round artwork, title and artist, three controls on the right. */
internal fun drawMiniScene(
    g: GlassCanvas,
    state: WidgetState,
    controls: WidgetControls,
    art: Bitmap?,
    accent: Int,
) {
    val w = g.width
    val h = g.height
    g.drawGlassBase(art, accent, corner = h / 2f)
    val pad = 8f
    val d = h - 2 * pad
    g.circleImage(art, pad + d / 2f, h / 2f, d / 2f, accent)

    val controlsWidth = 144f
    val tx = pad + d + 12f
    val tw = w - controlsWidth - tx - 4f
    g.text(state.title, tx, h / 2f - 2f, g.ink(GlassInkRole.PRIMARY, 14f, GlassWeight.BOLD), tw)
    g.text(state.artist, tx, h / 2f + 14f, g.ink(GlassInkRole.SECONDARY, 12f, GlassWeight.MEDIUM), tw)

    val start = w - controlsWidth
    val radius = min(h / 2f - 8f, 20f).coerceAtLeast(10f)
    g.controlRow(h / 2f, listOf(start + 24f, start + 72f, start + 120f), radius, controls)
}

/** 2x2 album card: the cover fills the card with the controls on a dark fade below. */
internal fun drawArtScene(
    g: GlassCanvas,
    state: WidgetState,
    controls: WidgetControls,
    art: Bitmap?,
    accent: Int,
) {
    val w = g.width
    val h = g.height
    val corner = g.style.corner.toFloat()
    g.drawGlassBase(art, accent, rim = false)
    val rect = RectF(0f, 0f, w, h)
    g.withRoundedClip(rect, corner) {
        if (art != null) g.roundImage(art, rect, 0f, accent)
        val fade = Paint(Paint.ANTI_ALIAS_FLAG)
        fade.shader = LinearGradient(0f, h * 0.3f, 0f, h, Color.TRANSPARENT, Color.argb(225, 0, 0, 0), Shader.TileMode.CLAMP)
        g.canvas.drawRect(RectF(0f, h * 0.3f, w, h), fade)
    }
    // Text sits on the cover, so it is always light whatever text colour the widget uses elsewhere.
    val titlePaint = glassPaint(Color.WHITE, 15f, GlassWeight.BOLD, 0f, g.style.font)
    val artistPaint = glassPaint(Color.argb(205, 255, 255, 255), 12f, GlassWeight.MEDIUM, 0f, g.style.font)
    val pad = 14f
    g.text(state.title, pad, h * 0.58f, titlePaint, w - 2 * pad)
    g.text(state.artist, pad, h * 0.58f + 16f, artistPaint, w - 2 * pad)
    val rowTop = h * 0.6f
    val centerY = rowTop + (h - rowTop) / 2f + 4f
    val radius = min((h - rowTop) / 2f - 6f, 20f).coerceAtLeast(11f)
    g.controlRow(centerY, listOf(w / 6f, w / 2f, w * 5f / 6f), radius, controls, Color.WHITE, Color.argb(120, 255, 255, 255))
    g.drawGlassRim(corner)
}

/** 4x2 song information card with no controls: big title, artist, status, length. */
internal fun drawInfoScene(
    g: GlassCanvas,
    state: WidgetState,
    art: Bitmap?,
    accent: Int,
) {
    val w = g.width
    val h = g.height
    g.drawGlassBase(art, accent)
    val pad = 16f
    val size = (h - 2 * pad).coerceAtLeast(40f)
    g.roundImage(art, RectF(w - pad - size, pad, w - pad, pad + size), 20f, accent)

    val tw = w - 2 * pad - size - 14f
    g.text(if (state.isPlaying) "Now playing" else "Song info", pad, pad + 10f, g.ink(GlassInkRole.TERTIARY, 11f, GlassWeight.MEDIUM), tw)
    val used = g.paragraph(state.title, pad, pad + 18f, tw, g.ink(GlassInkRole.PRIMARY, 22f, GlassWeight.BOLD), 2)
    g.text(state.artist, pad, pad + 18f + used + 18f, g.ink(GlassInkRole.SECONDARY, 14f, GlassWeight.MEDIUM), tw)

    val chipPaint = g.ink(GlassInkRole.PRIMARY, 11f, GlassWeight.MEDIUM)
    val chipY = h - pad - 10f
    var x = pad
    x = g.pill(if (state.isPlaying) "Playing" else "Paused", x, chipY, chipPaint, maxWidth = tw) + 6f
    if (state.duration > 0L && x < pad + tw - 40f) {
        x = g.pill(formatClock(state.duration), x, chipY, chipPaint, maxWidth = pad + tw - x) + 6f
    }
    if (state.isLiked && x < pad + tw - 30f) {
        g.glassCircle(x + 12f, chipY, 12f)
        g.icon(GlassIcon.HEART, x + 12f, chipY, 12f, HeartRed)
    }
}

/** 4x2 profile. Header with avatar, name, bio and mood; one hairline; three equal columns of numbers. */
internal fun drawProfileScene(
    g: GlassCanvas,
    data: GlassProfileData,
) {
    val w = g.width
    val h = g.height
    val (top, bottom) = tierColors(data.tier)
    val accent = dominantColor(data.avatar) ?: top
    g.drawGlassBase(data.avatar, accent)
    val pad = 16f
    val compact = h < 125f
    val avatar = if (compact) 34f else 52f
    val ay = pad + avatar / 2f
    val letter = data.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "\u266A"
    g.circleImage(data.avatar, pad + avatar / 2f, ay, avatar / 2f, accent, g.style.secondary, 1.4f, letter)

    val x0 = pad + avatar + 12f
    val moodPaint = g.ink(GlassInkRole.PRIMARY, 11.5f, GlassWeight.MEDIUM)
    val moodWidth = if (data.mood.isNotBlank() && w >= 250f) min(moodPaint.measureText(data.mood) + 18f, w * 0.32f) else 0f
    val nameMax = w - x0 - pad - (if (moodWidth > 0f) moodWidth + 8f else 0f)
    g.text(data.name, x0, if (compact) ay + 6f else ay - 3f, g.ink(GlassInkRole.PRIMARY, if (compact) 17f else 19f, GlassWeight.BOLD), nameMax)
    if (!compact && data.bio.isNotBlank()) {
        g.text(data.bio, x0, ay + 15f, g.ink(GlassInkRole.SECONDARY, 12f, GlassWeight.MEDIUM), w - x0 - pad)
    }
    if (moodWidth > 0f) {
        g.pill(data.mood, w - pad - moodWidth, ay - 10f, moodPaint, 30, moodWidth)
    }

    val statsTop = h - pad - (if (compact) 34f else 38f)
    g.hairline(pad, statsTop - 10f, w - pad, statsTop - 10f)
    val column = (w - 2 * pad) / 3f
    val value = g.ink(GlassInkRole.PRIMARY, if (compact) 16f else 19f, GlassWeight.BOLD)
    val caption = g.ink(GlassInkRole.TERTIARY, 11f, GlassWeight.MEDIUM)
    val labelY = statsTop + (if (compact) 28f else 33f)
    val valueY = statsTop + (if (compact) 14f else 16f)

    g.text(data.plays.toString(), pad, valueY, value, column - 12f)
    g.text("Plays", pad, labelY, caption, column - 12f)

    val x1 = pad + column + 10f
    g.hairline(pad + column, statsTop, pad + column, statsTop + 36f)
    g.text(formatListening(data.minutes), x1, valueY, value, column - 14f)
    g.text("Listening", x1, labelY, caption, column - 14f)

    val x2 = pad + column * 2 + 10f
    g.hairline(pad + column * 2, statsTop, pad + column * 2, statsTop + 36f)
    val streakLabel = if (data.nextTier != null) "${data.streak}/${data.nextTier.days}" else data.streak.toString()
    g.flame(x2 + 6f, valueY - 6f, 12f, 16f, top, bottom, if (data.streak > 0) 255 else 110)
    g.text(streakLabel, x2 + 18f, valueY, value, column - 32f)
    g.text("Day streak", x2, labelY, caption, column - 14f)
}

private fun GlassCanvas.weekStrip(
    left: Float,
    right: Float,
    circleY: Float,
    played: Set<LocalDate>,
    top: Int,
    bottom: Int,
) {
    val today = LocalDate.now()
    val firstDay = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    val start = today.with(TemporalAdjusters.previousOrSame(firstDay))
    val column = (right - left) / 7f
    val r = min(column * 0.4f, 14f)
    val letter = ink(GlassInkRole.TERTIARY, 10f, GlassWeight.MEDIUM)
    for (i in 0..6) {
        val day = start.plusDays(i.toLong())
        val cx = left + column * i + column / 2f
        val did = day in played
        text(day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), cx, circleY - r - 6f, letter, column, Paint.Align.CENTER)
        glassCircle(cx, circleY, r, if (did) 44 else 14)
        if (did) flame(cx, circleY, r * 0.95f, r * 1.25f, top, bottom)
        if (day == today) {
            val ring = Paint(Paint.ANTI_ALIAS_FLAG)
            ring.style = Paint.Style.STROKE
            ring.strokeWidth = 1.5f
            ring.color = style.secondary
            canvas.drawCircle(cx, circleY, r + 2.5f, ring)
        }
    }
}

/** Streak widget: flame, count, progress to the next level and the seven days of this week. */
internal fun drawStreakScene(
    g: GlassCanvas,
    data: GlassStreakData,
) {
    val w = g.width
    val h = g.height
    val (top, bottom) = tierColors(data.tier)
    g.drawGlassBase(null, top)
    val pad = 16f
    val compact = w < 230f
    val active = data.current > 0
    val flameW = 32f
    val flameH = 44f
    val fy = if (compact) pad + flameH / 2f + 2f else h * 0.40f
    g.flame(pad + flameW / 2f, fy, flameW, flameH, top, bottom, if (active) 255 else 110)

    val nx = pad + flameW + 10f
    val number = g.ink(GlassInkRole.PRIMARY, 34f, GlassWeight.BOLD)
    g.text(data.current.toString(), nx, fy + 9f, number, 90f)
    val numberWidth = number.measureText(data.current.toString())
    if (data.nextTier != null) {
        g.text("/${data.nextTier.days}", nx + numberWidth + 3f, fy + 9f, g.ink(GlassInkRole.SECONDARY, 16f, GlassWeight.MEDIUM), 60f)
    }
    val caption = if (compact) "day streak \u00B7 best ${data.longest}" else "day streak"
    g.text(caption, nx, fy + 27f, g.ink(GlassInkRole.SECONDARY, 12f, GlassWeight.MEDIUM), w - nx - pad)

    val barWidth = if (compact) w - 2 * pad else min(w * 0.36f, 140f)
    val barTop = fy + (if (compact) 42f else 40f)
    if (data.nextTier != null) {
        val base = data.tier?.days ?: 0
        val fraction = (data.current - base).toFloat() / (data.nextTier.days - base).coerceAtLeast(1)
        g.progressBar(pad, barTop, barWidth, 5f, fraction, top, bottom)
    }

    if (compact) {
        g.weekStrip(pad, w - pad, h - pad - 16f, data.playedDays, top, bottom)
    } else {
        val left = pad + barWidth + 18f
        g.weekStrip(left, w - pad, h * 0.55f, data.playedDays, top, bottom)
        g.text("Best streak: ${data.longest} days", left, h - pad, g.ink(GlassInkRole.TERTIARY, 11f, GlassWeight.MEDIUM), w - left - pad)
    }
}

/** Top artist of the month with the three most played songs. */
internal fun drawTopScene(
    g: GlassCanvas,
    data: GlassTopData,
) {
    val w = g.width
    val h = g.height
    val accent = dominantColor(data.artistArt) ?: GlassDefaultAccent
    g.drawGlassBase(data.artistArt, accent)
    val pad = 14f
    val artist = data.artist
    if (artist == null) {
        g.text("No plays this month yet", w / 2f, h / 2f, g.ink(GlassInkRole.SECONDARY, 14f, GlassWeight.MEDIUM), w - 2 * pad, Paint.Align.CENTER)
        return
    }
    val d = (h - 2 * pad - 14f - 34f).coerceIn(44f, 92f)
    val cx = pad + d / 2f
    val cy = pad + 14f + d / 2f
    g.text("\uD83D\uDC51", cx, pad + 12f, glassPaint(Color.WHITE, 16f), 30f, Paint.Align.CENTER)
    g.circleImage(data.artistArt, cx, cy, d / 2f, accent, Gold, 2.5f, artist.title.take(1))
    g.text(artist.title, cx, cy + d / 2f + 16f, g.ink(GlassInkRole.PRIMARY, 12.5f, GlassWeight.BOLD), d + 20f, Paint.Align.CENTER)
    g.text("${artist.plays} plays", cx, cy + d / 2f + 29f, g.ink(GlassInkRole.TERTIARY, 10.5f, GlassWeight.MEDIUM), d + 20f, Paint.Align.CENTER)

    val x0 = pad + d + 26f
    val maxW = w - x0 - pad
    g.text("Top this month", x0, pad + 10f, g.ink(GlassInkRole.TERTIARY, 11f, GlassWeight.MEDIUM), maxW)
    val rows = data.songs.take(3)
    val listTop = pad + 22f
    val rowHeight = ((h - listTop - pad) / 3f).coerceAtLeast(24f)
    val medals = listOf(Gold, Silver, Bronze)
    rows.forEachIndexed { index, song ->
        val y = listTop + rowHeight * index
        val my = y + rowHeight / 2f
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.color = medals[index]
        g.canvas.drawCircle(x0 + 9f, my, 9f, fill)
        g.text((index + 1).toString(), x0 + 9f, my + 4f, glassPaint(GlassInk, 11f, GlassWeight.BOLD, 0f, g.style.font), 14f, Paint.Align.CENTER)
        val tx = x0 + 26f
        g.text(song.title, tx, my - 1f, g.ink(GlassInkRole.PRIMARY, 13f, GlassWeight.BOLD), w - tx - pad)
        g.text("${song.subtitle} \u00B7 ${song.plays}", tx, my + 13f, g.ink(GlassInkRole.SECONDARY, 10.5f, GlassWeight.MEDIUM), w - tx - pad)
    }
}
