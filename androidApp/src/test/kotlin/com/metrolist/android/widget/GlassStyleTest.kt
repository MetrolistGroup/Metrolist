package com.metrolist.android.widget

import android.content.Context
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GlassStyleTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun accentAndSeeThrough() {
        assertEquals(Color.MAGENTA, GlassStyle(accent = GlassAccent.AUTO).accentColor(Color.MAGENTA))
        assertEquals(GlassAccent.MINT.color, GlassStyle(accent = GlassAccent.MINT).accentColor(Color.MAGENTA))
        assertTrue(GlassStyle(background = GlassBackground.FROSTED).seeThrough)
        assertFalse(GlassStyle(background = GlassBackground.DARK).seeThrough)
    }

    @Test
    fun saveLoadRemoveAndInvalidEnum() {
        val style = GlassStyle(background = GlassBackground.FROSTED, font = GlassFont.MONO, accent = GlassAccent.VIOLET, blur = 80)
        GlassPrefs.save(context, 42, style)
        assertEquals(style, GlassPrefs.load(context, 42))
        GlassPrefs.remove(context, 42)
        assertEquals(GlassStyle(), GlassPrefs.load(context, 42))
        context.getSharedPreferences("glass_widgets", Context.MODE_PRIVATE)
            .edit().putString("99.background", "OLD").putString("99.font", "OLD").commit()
        assertEquals(GlassBackground.CLEAR, GlassPrefs.load(context, 99).background)
        assertEquals(GlassFont.CLEAN, GlassPrefs.load(context, 99).font)
    }
}
