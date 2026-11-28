package com.metrolist.desktop.utils

import kotlin.test.Test
import kotlin.test.assertEquals

class WaylandScaleTest {
    @Test
    fun `uses integer Xwayland buffer scale on GNOME fractional scaling`() {
        assertEquals(2.0f, WaylandScale.resolveGnomeXwaylandScale(gnomeScale = 1.25f, xftDpiScale = 2.0f))
        assertEquals(2.0f, WaylandScale.resolveGnomeXwaylandScale(gnomeScale = 1.5f, xftDpiScale = 2.0f))
    }

    @Test
    fun `keeps fractional scale when xwayland-native-scaling is active`() {
        assertEquals(1.25f, WaylandScale.resolveGnomeXwaylandScale(gnomeScale = 1.25f, xftDpiScale = 1.25f))
    }

    @Test
    fun `keeps scale unchanged for integer scaling or missing xrdb`() {
        assertEquals(1.0f, WaylandScale.resolveGnomeXwaylandScale(gnomeScale = 1.0f, xftDpiScale = 1.0f))
        assertEquals(2.0f, WaylandScale.resolveGnomeXwaylandScale(gnomeScale = 2.0f, xftDpiScale = 2.0f))
        assertEquals(1.25f, WaylandScale.resolveGnomeXwaylandScale(gnomeScale = 1.25f, xftDpiScale = null))
    }
}
