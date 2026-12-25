package com.metrolist.android.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import java.io.File
import kotlin.math.max

/** How the glass is made. CLEAR and TINT are really see-through, so the wallpaper always lines up. */
internal enum class GlassBackground(
    val label: String,
) {
    CLEAR("Clear glass"),
    TINT("Tinted glass"),
    DARK("Dark glass"),
    FROSTED("Frosted"),
}

internal enum class GlassTone(
    val label: String,
) {
    LIGHT("Light text"),
    DARK("Dark text"),
}

internal enum class GlassFont(
    val label: String,
) {
    CLEAN("Clean"),
    SOFT("Soft"),
    SERIF("Serif"),
    CONDENSED("Condensed"),
    MONO("Mono"),
    ;

    fun typeface(weight: GlassWeight): Typeface =
        when (this) {
            CLEAN ->
                when (weight) {
                    GlassWeight.REGULAR -> Typeface.create("sans-serif", Typeface.NORMAL)
                    GlassWeight.MEDIUM -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    GlassWeight.BOLD -> Typeface.create("sans-serif", Typeface.BOLD)
                }

            SOFT ->
                when (weight) {
                    GlassWeight.REGULAR -> Typeface.create("sans-serif-light", Typeface.NORMAL)
                    GlassWeight.MEDIUM -> Typeface.create("sans-serif", Typeface.NORMAL)
                    GlassWeight.BOLD -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
                }

            SERIF ->
                when (weight) {
                    GlassWeight.BOLD -> Typeface.create("serif", Typeface.BOLD)
                    else -> Typeface.create("serif", Typeface.NORMAL)
                }

            CONDENSED ->
                when (weight) {
                    GlassWeight.BOLD -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
                    else -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                }

            MONO ->
                when (weight) {
                    GlassWeight.BOLD -> Typeface.create("monospace", Typeface.BOLD)
                    else -> Typeface.create("monospace", Typeface.NORMAL)
                }
        }
}

internal enum class GlassAccent(
    val color: Int?,
) {
    AUTO(null),
    SKY(0xFF8AB4FF.toInt()),
    ROSE(0xFFFF8FB8.toInt()),
    MINT(0xFF7FE3C4.toInt()),
    VIOLET(0xFFC5A3FF.toInt()),
    AMBER(0xFFFFC56B.toInt()),
    CORAL(0xFFFF8A6B.toInt()),
}

internal data class GlassStyle(
    val background: GlassBackground = GlassBackground.CLEAR,
    val tone: GlassTone = GlassTone.LIGHT,
    val font: GlassFont = GlassFont.CLEAN,
    val accent: GlassAccent = GlassAccent.AUTO,
    val corner: Int = 28,
    /** 0..100: how much the glass fills or tints. */
    val strength: Int = 40,
    /** 0..100: makes the glass background more see-through without fading the text and controls. */
    val transparency: Int = 0,
    /** 0..100: blur of the Frosted wallpaper. */
    val blur: Int = 60,
    /** 0..100: where the widget sits on the screen, used to cut the right piece of the wallpaper. */
    val posX: Int = 50,
    val posY: Int = 40,
) {
    val light: Boolean get() = tone == GlassTone.LIGHT
    val primary: Int get() = if (light) Color.WHITE else Color.argb(242, 14, 14, 18)
    val secondary: Int get() = if (light) Color.argb(188, 255, 255, 255) else Color.argb(184, 14, 14, 18)
    val tertiary: Int get() = if (light) Color.argb(128, 255, 255, 255) else Color.argb(132, 14, 14, 18)
    val hairline: Int get() = if (light) Color.argb(48, 255, 255, 255) else Color.argb(46, 14, 14, 18)
    val seeThrough: Boolean get() = background != GlassBackground.DARK

    fun accentColor(fallback: Int): Int = accent.color ?: fallback
}

private inline fun <reified E : Enum<E>> enumOr(
    name: String?,
    fallback: E,
): E = enumValues<E>().firstOrNull { it.name == name } ?: fallback

/** Settings of every glass widget, kept per widget id, plus the wallpaper used by the Frosted style. */
internal object GlassPrefs {
    private const val FILE = "glass_widgets"
    private const val WALLPAPER_MAX_SIDE = 2400

    @Volatile
    private var cachedWallpaper: Bitmap? = null

    @Volatile
    private var cachedStamp = 0L

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(
        context: Context,
        id: Int,
    ): GlassStyle {
        val p = prefs(context)
        val d = GlassStyle()
        return GlassStyle(
            background = enumOr(p.getString("$id.background", null), d.background),
            tone = enumOr(p.getString("$id.tone", null), d.tone),
            font = enumOr(p.getString("$id.font", null), d.font),
            accent = enumOr(p.getString("$id.accent", null), d.accent),
            corner = p.getInt("$id.corner", d.corner),
            strength = p.getInt("$id.strength", d.strength),
            transparency = p.getInt("$id.transparency", d.transparency),
            blur = p.getInt("$id.blur", d.blur),
            posX = p.getInt("$id.posX", d.posX),
            posY = p.getInt("$id.posY", d.posY),
        )
    }

    fun save(
        context: Context,
        id: Int,
        style: GlassStyle,
    ) {
        prefs(context)
            .edit()
            .putString("$id.background", style.background.name)
            .putString("$id.tone", style.tone.name)
            .putString("$id.font", style.font.name)
            .putString("$id.accent", style.accent.name)
            .putInt("$id.corner", style.corner)
            .putInt("$id.strength", style.strength)
            .putInt("$id.transparency", style.transparency)
            .putInt("$id.blur", style.blur)
            .putInt("$id.posX", style.posX)
            .putInt("$id.posY", style.posY)
            .apply()
    }

    fun remove(
        context: Context,
        id: Int,
    ) {
        val p = prefs(context)
        val editor = p.edit()
        p.all.keys.filter { it.startsWith("$id.") }.forEach { editor.remove(it) }
        editor.apply()
    }

    private fun wallpaperFile(context: Context) = File(context.applicationContext.filesDir, "glass_wallpaper.jpg")

    fun hasWallpaper(context: Context): Boolean = wallpaperFile(context).exists()

    fun wallpaper(context: Context): Bitmap? {
        val file = wallpaperFile(context)
        if (!file.exists()) return null
        val stamp = file.lastModified()
        val cached = cachedWallpaper
        if (cached != null && stamp == cachedStamp && !cached.isRecycled) return cached
        val decoded =
            try {
                BitmapFactory.decodeFile(file.path)
            } catch (error: Exception) {
                null
            }
        cachedWallpaper = decoded
        cachedStamp = stamp
        return decoded
    }

    /** Copies the picked picture into the app so the Frosted style can use it. */
    fun importWallpaper(
        context: Context,
        uri: Uri,
    ): Boolean =
        try {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > WALLPAPER_MAX_SIDE) sample *= 2
            val bitmap =
                resolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            if (bitmap == null) {
                false
            } else {
                wallpaperFile(context).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                cachedWallpaper = null
                true
            }
        } catch (error: Exception) {
            false
        }
}
