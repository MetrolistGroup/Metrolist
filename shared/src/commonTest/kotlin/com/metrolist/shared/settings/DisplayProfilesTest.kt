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
                matugenTheme = false
                selectedThemeColor = 0xFF336699L
                themePaletteStyle = ThemePaletteStyle.VIBRANT
                androidActiveFontId = "lato"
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

        val saved = assertNotNull(DisplayProfiles.saveCurrent("Night", settings))
        assertEquals(saved.id, settings.activeDisplayProfileId)
        assertFalse(DisplayProfiles.isModified(saved, settings))

        settings.apply {
            themeMode = ThemeMode.LIGHT
            autoPureBlack = false
            materialYouEnabled = true
            dynamicTheme = true
            matugenTheme = true
            selectedThemeColor = 0xFF112233L
            themePaletteStyle = ThemePaletteStyle.NEUTRAL
            androidActiveFontId = "roboto"
            multilineSongTitles = false
            densityScaleFactor = 1.0f
            libraryGridColumns = 2
            slimNavBar = false
            floatingNavBar = false
            playerType = PlayerType.DEFAULT
            playerThumbnailStyle = PlayerThumbnailStyle.DEFAULT
            playerBackgroundStyle = PlayerBackgroundStyle.DEFAULT
            sliderStyle = SliderStyle.DEFAULT
            sliderTrackThicknessDp = 3f
            monochromePlayerControls = false
            immersivePlayer = false
            miniPlayerType = MiniPlayerType.EXPRESSIVE
            miniPlayerBackgroundStyle = "DEFAULT"
            showMiniPlayerLikeButton = true
        }
        assertTrue(DisplayProfiles.isModified(saved, settings))

        DisplayProfiles.apply(saved, settings)
        assertEquals(ThemeMode.DARK, settings.themeMode)
        assertEquals(true, settings.autoPureBlack)
        assertEquals(false, settings.materialYouEnabled)
        assertEquals(false, settings.matugenTheme)
        assertEquals(0xFF336699L, settings.selectedThemeColor)
        assertEquals(ThemePaletteStyle.VIBRANT, settings.themePaletteStyle)
        assertEquals("lato", settings.androidActiveFontId)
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
    fun malformedCatalogIsNotOverwrittenOnWrite() {
        val malformed = """[{"id":"broken","name":"Missing snapshot"}]"""
        val settings = Settings(MapSettings()).apply { displayProfilesJson = malformed }

        assertTrue(DisplayProfiles.profiles(settings).isEmpty())
        assertNull(DisplayProfiles.saveCurrent("Replacement", settings))
        assertEquals(malformed, settings.displayProfilesJson)
        assertEquals("", settings.activeDisplayProfileId)

        DisplayProfiles.delete("broken", settings)
        assertEquals(malformed, settings.displayProfilesJson)
    }

    @Test
    fun rewritePreservesUnknownFieldsOnEntriesAndSnapshots() {
        val raw =
            """
            [
              {
                "id": "display_future",
                "name": "Future",
                "updatedAtEpochMs": 1234,
                "futureTopLevelField": true,
                "snapshot": {
                  "themeMode": "DARK",
                  "futureSnapshotField": "keep-me"
                }
              }
            ]
            """.trimIndent()
        val settings = Settings(MapSettings()).apply { displayProfilesJson = raw }

        assertNotNull(DisplayProfiles.rename("display_future", "Future Renamed", settings))
        assertTrue(settings.displayProfilesJson.contains("futureTopLevelField"))
        assertTrue(settings.displayProfilesJson.contains("keep-me"))

        settings.themeMode = ThemeMode.LIGHT
        assertNotNull(DisplayProfiles.overwrite("display_future", settings))
        assertTrue(settings.displayProfilesJson.contains("futureTopLevelField"))
        assertTrue(settings.displayProfilesJson.contains("keep-me"))
    }
}
