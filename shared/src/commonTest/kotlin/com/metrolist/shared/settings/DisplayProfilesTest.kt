/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.settings

import com.russhwolf.settings.MapSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
            playerType = PlayerType.MODERN
            playerThumbnailStyle = PlayerThumbnailStyle.COMPACT
            playerBackgroundStyle = PlayerBackgroundStyle.SOLID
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
    fun malformedEntryIsPreservedWithoutBlockingValidProfiles() {
        val raw =
            """
            [
              {
                "id": "display_valid",
                "name": "Valid",
                "updatedAtEpochMs": 1000,
                "snapshot": { "themeMode": "DARK" }
              },
              {
                "id": "broken",
                "name": "Missing snapshot"
              }
            ]
            """.trimIndent()
        val settings = Settings(MapSettings()).apply { displayProfilesJson = raw }

        assertFalse(DisplayProfiles.isCatalogUnreadable(settings))
        assertEquals(listOf("display_valid"), DisplayProfiles.profiles(settings).map { it.id })
        assertNotNull(DisplayProfiles.rename("display_valid", "Valid Renamed", settings))
        val added = assertNotNull(DisplayProfiles.saveCurrent("Added", settings))
        DisplayProfiles.delete("display_valid", settings)

        val entries = Json.parseToJsonElement(settings.displayProfilesJson).jsonArray
        assertTrue(entries.any { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull == added.id })
        assertTrue(entries.any { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull == "broken" })
        assertFalse(entries.any { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull == "display_valid" })
    }

    @Test
    fun corruptCatalogIsNotOverwrittenOnWrite() {
        val corrupt = "{not-valid-json"
        val settings = Settings(MapSettings()).apply { displayProfilesJson = corrupt }

        assertTrue(DisplayProfiles.isCatalogUnreadable(settings))
        assertTrue(DisplayProfiles.profiles(settings).isEmpty())
        assertNull(DisplayProfiles.saveCurrent("Replacement", settings))
        assertEquals(corrupt, settings.displayProfilesJson)
        assertEquals("", settings.activeDisplayProfileId)

        DisplayProfiles.delete("broken", settings)
        assertEquals(corrupt, settings.displayProfilesJson)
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
        val afterRename = Json.parseToJsonElement(settings.displayProfilesJson).jsonArray.single().jsonObject
        assertEquals(true, (afterRename["futureTopLevelField"] as? JsonPrimitive)?.booleanOrNull)
        assertEquals(
            "keep-me",
            (afterRename["snapshot"]?.jsonObject?.get("futureSnapshotField") as? JsonPrimitive)?.contentOrNull,
        )

        settings.themeMode = ThemeMode.LIGHT
        assertNotNull(DisplayProfiles.overwrite("display_future", settings))
        val afterOverwrite = Json.parseToJsonElement(settings.displayProfilesJson).jsonArray.single().jsonObject
        assertEquals(true, (afterOverwrite["futureTopLevelField"] as? JsonPrimitive)?.booleanOrNull)
        assertEquals(
            "keep-me",
            (afterOverwrite["snapshot"]?.jsonObject?.get("futureSnapshotField") as? JsonPrimitive)?.contentOrNull,
        )
    }

    @Test
    fun unavailableAppFontFallbackIsNotModifiedAndPreservedOnUpdate() {
        val previousCheck = DisplayProfiles.appFontAvailabilityCheck
        try {
            val settings =
                Settings(MapSettings()).apply {
                    themeMode = ThemeMode.DARK
                    appFont = FontOption.MAPLE_MONO
                }
            val saved = assertNotNull(DisplayProfiles.saveCurrent("Mono", settings))

            settings.appFont = FontOption.SYSTEM
            DisplayProfiles.appFontAvailabilityCheck = { option -> option == FontOption.INTER }

            val result = DisplayProfiles.apply(saved, settings)
            assertEquals(FontOption.MAPLE_MONO.name, result.unavailableAndroidFontId)
            assertEquals(FontOption.SYSTEM, settings.appFont)
            assertEquals(saved.id, settings.activeDisplayProfileId)
            assertFalse(DisplayProfiles.isModified(saved, settings))

            settings.themeMode = ThemeMode.LIGHT
            assertTrue(DisplayProfiles.isModified(saved, settings))

            val updatedOther = assertNotNull(DisplayProfiles.overwrite(saved.id, settings))
            assertEquals(ThemeMode.LIGHT.name, updatedOther.snapshot.themeMode)
            assertEquals(FontOption.MAPLE_MONO.name, updatedOther.snapshot.appFont)
            assertFalse(DisplayProfiles.isModified(updatedOther, settings))

            settings.appFont = FontOption.INTER
            assertTrue(DisplayProfiles.isModified(updatedOther, settings))

            val updatedFont = assertNotNull(DisplayProfiles.overwrite(saved.id, settings))
            assertEquals(FontOption.INTER.name, updatedFont.snapshot.appFont)
            assertFalse(DisplayProfiles.isModified(updatedFont, settings))
        } finally {
            DisplayProfiles.appFontAvailabilityCheck = previousCheck
        }
    }

    @Test
    fun unavailableAppFontWithEmptyAndroidFontIdRetainsAndroidFont() {
        val previousCheck = DisplayProfiles.appFontAvailabilityCheck
        try {
            val settings =
                Settings(MapSettings()).apply {
                    themeMode = ThemeMode.DARK
                    appFont = FontOption.MAPLE_MONO
                    androidActiveFontId = ""
                }
            val saved = assertNotNull(DisplayProfiles.saveCurrent("Desktop Mono", settings))

            settings.appFont = FontOption.SYSTEM
            settings.androidActiveFontId = "lato"
            DisplayProfiles.appFontAvailabilityCheck = { option -> option == FontOption.INTER }

            val result = DisplayProfiles.apply(saved, settings)
            assertEquals(FontOption.MAPLE_MONO.name, result.unavailableAndroidFontId)
            assertEquals(FontOption.SYSTEM, settings.appFont)
            assertEquals("lato", settings.androidActiveFontId)
            assertFalse(DisplayProfiles.isModified(saved, settings))

            settings.themeMode = ThemeMode.LIGHT
            assertTrue(DisplayProfiles.isModified(saved, settings))

            val updated = assertNotNull(DisplayProfiles.overwrite(saved.id, settings))
            assertEquals(ThemeMode.LIGHT.name, updated.snapshot.themeMode)
            assertEquals(FontOption.MAPLE_MONO.name, updated.snapshot.appFont)
            assertEquals("", updated.snapshot.androidActiveFontId)
            assertFalse(DisplayProfiles.isModified(updated, settings))
        } finally {
            DisplayProfiles.appFontAvailabilityCheck = previousCheck
        }
    }

    @Test
    fun rejectedQuickFontIdIsRetainedAndPreservedOnUpdate() {
        val previousHandler = DisplayProfiles.androidFontRestoreHandler
        try {
            val settings =
                Settings(MapSettings()).apply {
                    themeMode = ThemeMode.DARK
                    appFont = FontOption.GOOGLE_SANS
                    androidActiveFontId = "missing_font"
                }
            val saved = assertNotNull(DisplayProfiles.saveCurrent("Missing Font", settings))

            settings.appFont = FontOption.SYSTEM
            settings.androidActiveFontId = "roboto"
            DisplayProfiles.androidFontRestoreHandler = { _, _ -> false }

            val result = DisplayProfiles.apply(saved, settings)
            assertEquals("missing_font", result.unavailableAndroidFontId)
            assertEquals(FontOption.SYSTEM, settings.appFont)
            assertEquals("roboto", settings.androidActiveFontId)
            assertFalse(DisplayProfiles.isModified(saved, settings))

            settings.themeMode = ThemeMode.LIGHT
            assertTrue(DisplayProfiles.isModified(saved, settings))

            val updated = assertNotNull(DisplayProfiles.overwrite(saved.id, settings))
            assertEquals(ThemeMode.LIGHT.name, updated.snapshot.themeMode)
            assertEquals(FontOption.GOOGLE_SANS.name, updated.snapshot.appFont)
            assertEquals("missing_font", updated.snapshot.androidActiveFontId)
            assertFalse(DisplayProfiles.isModified(updated, settings))

            settings.androidActiveFontId = "lato"
            assertTrue(DisplayProfiles.isModified(updated, settings))

            val updatedFont = assertNotNull(DisplayProfiles.overwrite(saved.id, settings))
            assertEquals("lato", updatedFont.snapshot.androidActiveFontId)
            assertFalse(DisplayProfiles.isModified(updatedFont, settings))
        } finally {
            DisplayProfiles.androidFontRestoreHandler = previousHandler
        }
    }

    @Test
    fun desktopRetainsCurrentFontWhenApplyingAndroidQuickFont() {
        val previousCheck = DisplayProfiles.appFontAvailabilityCheck
        val previousHandler = DisplayProfiles.androidFontRestoreHandler
        try {
            val settings =
                Settings(MapSettings()).apply {
                    themeMode = ThemeMode.DARK
                    appFont = FontOption.SYSTEM
                    androidActiveFontId = "lato"
                }
            val saved = assertNotNull(DisplayProfiles.saveCurrent("Android Lato", settings))

            settings.appFont = FontOption.INTER
            settings.androidActiveFontId = ""
            DisplayProfiles.appFontAvailabilityCheck = { true }
            DisplayProfiles.androidFontRestoreHandler = null

            val result = DisplayProfiles.apply(saved, settings)
            assertEquals("lato", result.unavailableAndroidFontId)
            assertEquals(FontOption.INTER, settings.appFont)
            assertEquals("", settings.androidActiveFontId)
            assertFalse(DisplayProfiles.isModified(saved, settings))

            settings.themeMode = ThemeMode.LIGHT
            assertTrue(DisplayProfiles.isModified(saved, settings))

            val updated = assertNotNull(DisplayProfiles.overwrite(saved.id, settings))
            assertEquals(FontOption.SYSTEM.name, updated.snapshot.appFont)
            assertEquals("lato", updated.snapshot.androidActiveFontId)
            assertFalse(DisplayProfiles.isModified(updated, settings))
        } finally {
            DisplayProfiles.appFontAvailabilityCheck = previousCheck
            DisplayProfiles.androidFontRestoreHandler = previousHandler
        }
    }

    @Test
    fun emptyAndroidFontIdNormalizesToSystemAndOverridesCustomFont() {
        val previousHandler = DisplayProfiles.androidFontRestoreHandler
        try {
            val settings =
                Settings(MapSettings()).apply {
                    appFont = FontOption.SYSTEM
                    androidActiveFontId = ""
                    androidCustomFontFile = ""
                }
            val saved = assertNotNull(DisplayProfiles.saveCurrent("Default System", settings))
            assertEquals("SYSTEM", saved.snapshot.androidActiveFontId)

            settings.androidCustomFontFile = "custom_font.ttf"
            settings.androidActiveFontId = "CUSTOM"
            assertTrue(DisplayProfiles.isModified(saved, settings))

            DisplayProfiles.androidFontRestoreHandler = { fontId, targetSettings ->
                targetSettings.androidActiveFontId = fontId
                true
            }
            DisplayProfiles.apply(saved, settings)
            assertEquals("SYSTEM", settings.androidActiveFontId)
            assertFalse(DisplayProfiles.isModified(saved, settings))
        } finally {
            DisplayProfiles.androidFontRestoreHandler = previousHandler
        }
    }

    @Test
    fun customAppFontSelectionCapturesRestoresAndHandlesUnavailableFallback() {
        val previousCheck = DisplayProfiles.appFontAvailabilityCheck
        try {
            val settings =
                Settings(MapSettings()).apply {
                    appFont = FontOption.SYSTEM
                }
            val systemProfile = assertNotNull(DisplayProfiles.saveCurrent("System", settings))

            settings.appFont = FontOption.CUSTOM
            assertTrue(DisplayProfiles.isModified(systemProfile, settings))
            val customProfile = assertNotNull(DisplayProfiles.saveCurrent("Custom", settings))
            assertEquals(FontOption.CUSTOM.name, customProfile.snapshot.appFont)

            DisplayProfiles.appFontAvailabilityCheck = { option -> option == FontOption.SYSTEM }
            DisplayProfiles.apply(systemProfile, settings)
            assertEquals(FontOption.SYSTEM, settings.appFont)
            assertFalse(DisplayProfiles.isModified(systemProfile, settings))

            val unavailableResult = DisplayProfiles.apply(customProfile, settings)
            assertEquals(FontOption.CUSTOM.name, unavailableResult.unavailableAndroidFontId)
            assertEquals(FontOption.SYSTEM, settings.appFont)
            assertFalse(DisplayProfiles.isModified(customProfile, settings))

            DisplayProfiles.appFontAvailabilityCheck = { option ->
                option == FontOption.SYSTEM || option == FontOption.CUSTOM
            }
            val restoredResult = DisplayProfiles.apply(customProfile, settings)
            assertNull(restoredResult.unavailableAndroidFontId)
            assertEquals(FontOption.CUSTOM, settings.appFont)
            assertFalse(DisplayProfiles.isModified(customProfile, settings))
        } finally {
            DisplayProfiles.appFontAvailabilityCheck = previousCheck
        }
    }
}
