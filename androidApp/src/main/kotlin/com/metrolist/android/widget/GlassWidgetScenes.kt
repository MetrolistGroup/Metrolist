package com.metrolist.android.widget

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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
 * Text is in English like the rest of the app. Everything is drawn in dp on a scaled canvas.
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

private fun GlassCanvas.controlRow(
    centerY: Float,
    centers: List<Float>,
    radius: Float,
    controls: WidgetControls,
) {
    val sideRadius = radius * 0.8f
    glassCircle(centers[0], centerY, sideRadius)
    icon(GlassIcon.PREVIOUS, centers[0], centerY, sideRadius * 0.95f, if (controls.canPrevious) Color.WHITE else GlassDim)
    glassCircle(centers[2], centerY, sideRadius)
    icon(GlassIcon.NEXT, centers[2], centerY, sideRadius * 0.95f, if (controls.canNext) Color.WHITE else GlassDim)
    val playFill = Paint(Paint.ANTI_ALIAS_FLAG)
    playFill.color = Color.argb(238, 255, 255, 255)
    canvas.drawCircle(centers[1], centerY, radius, playFill)
    icon(
        if (controls.playbackRequested) GlassIcon.PAUSE else GlassIcon.PLAY,
        centers[1],
        centerY,
        radius * 0.95f,
        GlassInk,
    )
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
    val label = if (state.isPlaying) "NOW PLAYING" else "DONNIFY"
    g.text(label, tx, pad + 10f, glassPaint(accent, 10f, GlassWeight.BOLD, 0.12f), tw)
    g.text(state.title, tx, pad + 33f, glassPaint(Color.WHITE, 17f, GlassWeight.BOLD), tw)
    g.text(state.artist, tx, pad + 52f, glassPaint(GlassMuted, 13f, GlassWeight.MEDIUM), tw)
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
    g.text(state.title, tx, h / 2f - 2f, glassPaint(Color.WHITE, 14f, GlassWeight.BOLD), tw)
    g.text(state.artist, tx, h / 2f + 14f, glassPaint(GlassMuted, 12f, GlassWeight.MEDIUM), tw)

    val start = w - controlsWidth
    val radius = min(h / 2f - 8f, 20f).coerceAtLeast(10f)
    g.controlRow(h / 2f, listOf(start + 24f, start + 72f, start + 120f), radius, controls)
}

/** 2x2 album card: the cover fills the card with the controls in a glass strip below. */
internal fun drawArtScene(
    g: GlassCanvas,
    state: WidgetState,
    controls: WidgetControls,
    art: Bitmap?,
    accent: Int,
) {
    val w = g.width
    val h = g.height
    g.drawGlassBase(art, accent, rim = false)
    val rect = RectF(0f, 0f, w, h)
    g.withRoundedClip(rect, GLASS_CORNER) {
        if (art != null) g.roundImage(art, rect, 0f, accent)
        val fade = Paint(Paint.ANTI_ALIAS_FLAG)
        fade.shader =
            android.graphics.LinearGradient(
                0f,
                h * 0.3f,
                0f,
                h,
                Color.TRANSPARENT,
                Color.argb(225, 0, 0, 0),
                android.graphics.Shader.TileMode.CLAMP,
            )
        g.canvas.drawRect(RectF(0f, h * 0.3f, w, h), fade)
    }
    val pad = 14f
    g.text(state.title, pad, h * 0.58f, glassPaint(Color.WHITE, 15f, GlassWeight.BOLD), w - 2 * pad)
    g.text(state.artist, pad, h * 0.58f + 16f, glassPaint(GlassMuted, 12f, GlassWeight.MEDIUM), w - 2 * pad)
    val rowTop = h * 0.6f
    val centerY = rowTop + (h - rowTop) / 2f + 4f
    val radius = min((h - rowTop) / 2f - 6f, 20f).coerceAtLeast(11f)
    g.controlRow(centerY, listOf(w / 6f, w / 2f, w * 5f / 6f), radius, controls)
    g.drawGlassRim()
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
    g.text(if (state.isPlaying) "NOW PLAYING" else "SONG INFO", pad, pad + 10f, glassPaint(accent, 10.5f, GlassWeight.BOLD, 0.14f), tw)
    val used = g.paragraph(state.title, pad, pad + 18f, tw, glassPaint(Color.WHITE, 22f, GlassWeight.BOLD), 2)
    g.text(state.artist, pad, pad + 18f + used + 18f, glassPaint(GlassMuted, 14f, GlassWeight.MEDIUM), tw)

    val chipPaint = glassPaint(Color.WHITE, 11f, GlassWeight.MEDIUM)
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

private fun GlassCanvas.streakChip(
    right: Float,
    centerY: Float,
    current: Int,
    next: FlameTier?,
    tier: FlameTier?,
) {
    val (top, bottom) = tierColors(tier)
    val label = if (next != null) "$current/${next.days}" else current.toString()
    val paint = glassPaint(Color.WHITE, 12f, GlassWeight.BOLD)
    val textWidth = paint.measureText(label)
    val chipWidth = 12f + 14f + 6f + textWidth + 12f
    val chip = RectF(right - chipWidth, centerY - 14f, right, centerY + 14f)
    glassRect(chip, 14f, 36)
    flame(chip.left + 12f + 6f, centerY - 1f, 12f, 16f, top, bottom, if (current > 0) 255 else 110)
    text(label, chip.left + 12f + 14f + 6f, centerY - 2f + 5f, paint, textWidth + 2f)
    if (next != null) {
        val base = tier?.days ?: 0
        val fraction = (current - base).toFloat() / (next.days - base).coerceAtLeast(1)
        progressBar(chip.left + 12f + 14f + 6f, centerY + 8f, textWidth, 2.5f, fraction, top, bottom)
    }
}

/** 4x2 profile: avatar, name, mood bubble, streak chip and the two headline numbers. */
internal fun drawProfileScene(
    g: GlassCanvas,
    data: GlassProfileData,
) {
    val w = g.width
    val h = g.height
    val (top, _) = tierColors(data.tier)
    val accent = if (data.avatar != null) dominantColor(data.avatar) ?: top else top
    g.drawGlassBase(data.avatar, accent)
    val pad = 14f
    val avatar = min(h - 2 * pad, w * 0.34f)
    val letter = data.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "\u266A"
    g.circleImage(data.avatar, pad + avatar / 2f, h / 2f, avatar / 2f, accent, placeholder = letter)

    val x0 = pad + avatar + 14f
    val maxW = w - x0 - pad
    val chipReserve = 78f
    g.text(data.name, x0, pad + 20f, glassPaint(Color.WHITE, 20f, GlassWeight.BOLD), maxW - chipReserve)
    g.streakChip(w - pad, pad + 14f, data.streak, data.nextTier, data.tier)

    if (h >= 120f && data.bio.isNotBlank()) {
        g.text(data.bio, x0, pad + 40f, glassPaint(GlassMuted, 12f, GlassWeight.MEDIUM), maxW)
    }
    if (h >= 140f && data.mood.isNotBlank()) {
        g.pill(data.mood, x0, pad + 62f, glassPaint(Color.WHITE, 12f, GlassWeight.MEDIUM), 40, maxW)
    }

    val boxHeight = 38f
    val boxTop = h - pad - boxHeight
    val boxWidth = (maxW - 8f) / 2f
    val playsBox = RectF(x0, boxTop, x0 + boxWidth, boxTop + boxHeight)
    val timeBox = RectF(x0 + boxWidth + 8f, boxTop, x0 + 2 * boxWidth + 8f, boxTop + boxHeight)
    g.glassRect(playsBox, 14f)
    g.glassRect(timeBox, 14f)
    val value = glassPaint(Color.WHITE, 15f, GlassWeight.BOLD)
    val caption = glassPaint(GlassMuted, 10f, GlassWeight.MEDIUM)
    g.text(data.plays.toString(), playsBox.left + 10f, playsBox.top + 17f, value, boxWidth - 16f)
    g.text("Plays", playsBox.left + 10f, playsBox.top + 31f, caption, boxWidth - 16f)
    g.text(formatListening(data.minutes), timeBox.left + 10f, timeBox.top + 17f, value, boxWidth - 16f)
    g.text("Listening time", timeBox.left + 10f, timeBox.top + 31f, caption, boxWidth - 16f)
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
    val letter = glassPaint(GlassMuted, 10f, GlassWeight.MEDIUM)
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
            ring.color = Color.argb(210, 255, 255, 255)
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
    val number = glassPaint(Color.WHITE, 34f, GlassWeight.BOLD)
    g.text(data.current.toString(), nx, fy + 9f, number, 90f)
    val numberWidth = number.measureText(data.current.toString())
    if (data.nextTier != null) {
        g.text("/${data.nextTier.days}", nx + numberWidth + 3f, fy + 9f, glassPaint(GlassMuted, 16f, GlassWeight.MEDIUM), 60f)
    }
    val caption = if (compact) "day streak \u00B7 best ${data.longest}" else "day streak"
    g.text(caption, nx, fy + 27f, glassPaint(GlassMuted, 12f, GlassWeight.MEDIUM), w - nx - pad)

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
        g.text("Best streak: ${data.longest} days", left, h - pad, glassPaint(GlassMuted, 11f, GlassWeight.MEDIUM), w - left - pad)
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
        g.text("No plays this month yet", w / 2f, h / 2f, glassPaint(GlassMuted, 14f, GlassWeight.MEDIUM), w - 2 * pad, Paint.Align.CENTER)
        return
    }
    val d = (h - 2 * pad - 14f - 34f).coerceIn(44f, 92f)
    val cx = pad + d / 2f
    val cy = pad + 14f + d / 2f
    g.text("\uD83D\uDC51", cx, pad + 12f, glassPaint(Color.WHITE, 16f), 30f, Paint.Align.CENTER)
    g.circleImage(data.artistArt, cx, cy, d / 2f, accent, Gold, 2.5f, artist.title.take(1))
    g.text(artist.title, cx, cy + d / 2f + 16f, glassPaint(Color.WHITE, 12.5f, GlassWeight.BOLD), d + 20f, Paint.Align.CENTER)
    g.text("${artist.plays} plays", cx, cy + d / 2f + 29f, glassPaint(GlassMuted, 10.5f, GlassWeight.MEDIUM), d + 20f, Paint.Align.CENTER)

    val x0 = pad + d + 26f
    val maxW = w - x0 - pad
    g.text("TOP THIS MONTH", x0, pad + 10f, glassPaint(accent, 10.5f, GlassWeight.BOLD, 0.12f), maxW)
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
        g.text((index + 1).toString(), x0 + 9f, my + 4f, glassPaint(GlassInk, 11f, GlassWeight.BOLD), 14f, Paint.Align.CENTER)
        val tx = x0 + 26f
        g.text(song.title, tx, my - 1f, glassPaint(Color.WHITE, 13f, GlassWeight.BOLD), w - tx - pad)
        g.text("${song.subtitle} \u00B7 ${song.plays}", tx, my + 13f, glassPaint(GlassMuted, 10.5f, GlassWeight.MEDIUM), w - tx - pad)
    }
}
