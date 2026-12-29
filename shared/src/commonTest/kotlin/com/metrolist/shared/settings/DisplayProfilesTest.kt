/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.settings

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DisplayProfilesTest {
    @Test
    fun jsonRoundTripIgnoresUnknownKeys() {
        val raw =
            """
            [
              {
                "id": "display_legacy",
                "name": "Legacy",
                "updatedAtEpochMs": 1234,
                "futureTopLevelField": true,
                "snapshot": {
                  "themeMode": "PURE_BLACK",
                  "materialYouEnabled": false,
                  "selectedThemeColor": 4278190335,
                  "sliderTrackThicknessDp": 6.5,
                  "futureSnapshotField": "ignored"
                }
              }
            ]
            """.trimIndent()

        val decoded = DisplayProfiles.decode(raw)
        assertEquals(1, decoded.size)
        val profile = decoded.single()
        assertEquals("display_legacy", profile.id)
        assertEquals("Legacy", profile.name)
        assertEquals(1234L, profile.updatedAtEpochMs)
        assertEquals("PURE_BLACK", profile.snapshot.themeMode)
        assertEquals(false, profile.snapshot.materialYouEnabled)
        assertEquals(4278190335L, profile.snapshot.selectedThemeColor)
        assertEquals(6.5f, profile.snapshot.sliderTrackThicknessDp)
        assertNull(profile.snapshot.playerType)

        val reencoded = DisplayProfiles.encode(decoded)
        assertEquals(decoded, DisplayProfiles.decode(reencoded))
    }

    @Test
    fun captureApplyAndModifyRoundTrip() {
        val settings =
            Settings(MapSettings()).apply {
                themeMode = ThemeMode.DARK
                autoPureBlack = true
                materialYouEnabled = false
                dynamicTheme = false
                selectedThemeColor = 0xFF336699L
                themePaletteStyle = ThemePaletteStyle.VIBRANT
                multilineSongTitles = true
                densityScaleFactor = 0.9f
                libraryGridColumns = 4
                slimNavBar = true
                floatingNavBar = true
                playerType = PlayerType.VINTAGE
                playerThumbnailStyle = PlayerThumbnailStyle.FULLSCREEN
                playerBackgroundStyle = PlayerBackgroundStyle.BLURRED_ARTWORK
                sliderStyle = SliderStyle.WAVY
                sliderTrackThicknessDp = 7f
                monochromePlayerControls = true
                immersivePlayer = true
                miniPlayerType = MiniPlayerType.MODERN
                miniPlayerBackgroundStyle = "GRADIENT"
                showMiniPlayerLikeButton = false
            }

        val saved = DisplayProfiles.saveCurrent("Night", settings)
        assertEquals(saved.id, settings.activeDisplayProfileId)
        assertFalse(DisplayProfiles.isModified(saved, settings))

        settings.themeMode = ThemeMode.LIGHT
        settings.sliderTrackThicknessDp = 3f
        settings.miniPlayerType = MiniPlayerType.EXPRESSIVE
        assertTrue(DisplayProfiles.isModified(saved, settings))

        DisplayProfiles.apply(saved, settings)
        assertEquals(ThemeMode.DARK, settings.themeMode)
        assertEquals(true, settings.autoPureBlack)
        assertEquals(false, settings.materialYouEnabled)
        assertEquals(0xFF336699L, settings.selectedThemeColor)
        assertEquals(ThemePaletteStyle.VIBRANT, settings.themePaletteStyle)
        assertEquals(true, settings.multilineSongTitles)
        assertEquals(0.9f, settings.densityScaleFactor)
        assertEquals(4, settings.libraryGridColumns)
        assertEquals(true, settings.slimNavBar)
        assertEquals(true, settings.floatingNavBar)
        assertEquals(PlayerType.VINTAGE, settings.playerType)
        assertEquals(PlayerThumbnailStyle.FULLSCREEN, settings.playerThumbnailStyle)
        assertEquals(PlayerBackgroundStyle.BLURRED_ARTWORK, settings.playerBackgroundStyle)
        assertEquals(SliderStyle.WAVY, settings.sliderStyle)
        assertEquals(7f, settings.sliderTrackThicknessDp)
        assertEquals(true, settings.monochromePlayerControls)
        assertEquals(true, settings.immersivePlayer)
        assertEquals(MiniPlayerType.MODERN, settings.miniPlayerType)
        assertEquals("GRADIENT", settings.miniPlayerBackgroundStyle)
        assertEquals(false, settings.showMiniPlayerLikeButton)
        assertFalse(DisplayProfiles.isModified(saved, settings))

        val renamed = DisplayProfiles.rename(saved.id, "Night OLED", settings)
        assertNotNull(renamed)
        assertEquals("Night OLED", DisplayProfiles.profiles(settings).single().name)

        DisplayProfiles.delete(saved.id, settings)
        assertTrue(DisplayProfiles.profiles(settings).isEmpty())
        assertEquals("", settings.activeDisplayProfileId)
    }

    @Test
    fun partialSnapshotDoesNotReportUnsetFieldsAsModified() {
        val settings =
            Settings(MapSettings()).apply {
                themeMode = ThemeMode.DARK
                playerType = PlayerType.VINTAGE
            }
        val partial =
            DisplayProfile(
                id = "display_partial",
                name = "Partial",
                snapshot = DisplayProfileSnapshot(themeMode = ThemeMode.DARK.name),
            )
        assertFalse(DisplayProfiles.isModified(partial, settings))

        settings.themeMode = ThemeMode.LIGHT
        assertTrue(DisplayProfiles.isModified(partial, settings))
    }
}
