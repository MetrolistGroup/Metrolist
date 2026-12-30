package com.metrolist.shared.settings

import com.metrolist.shared.constants.AutoDownloadPlaylistAdditionsKey
import com.metrolist.shared.constants.AutoInstallUpdatesKey
import com.metrolist.shared.constants.DownloadedCollectionSortDirectionKey
import com.metrolist.shared.constants.DownloadedCollectionSortKey
import com.metrolist.shared.constants.KeepDownloadedPlaylistsJsonKey
import com.metrolist.shared.constants.UpdateInstallMethodKey
import com.metrolist.shared.model.CollectionSort
import com.metrolist.shared.model.LyricsProvider
import com.metrolist.shared.model.SortDirection
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.russhwolf.settings.Settings as MultiplatformSettings

class LegacySettingsMigrationTest {
    @Test
    fun legacyLocaleSentinelsAreRepairedEvenAfterEarlierMigrations() {
        for (version in listOf(0, 2, 11, 14)) {
            for (sentinel in listOf("SYSTEM_DEFAULT", "system", "SYSTEM")) {
                val backing =
                    MapSettings(
                        "settingsMigrationVersion" to version,
                        "appLanguage" to sentinel,
                        "contentLanguage" to sentinel,
                        "contentCountry" to sentinel,
                    )
                repeat(2) {
                    val settings = Settings(StrictTypedSettings(backing))
                    assertEquals("SYSTEM", settings.appLanguage)
                    assertEquals("SYSTEM", settings.contentLanguage)
                    assertEquals("SYSTEM", settings.contentCountry)
                }
            }
        }
    }

    @Test
    fun legacyAndPortableBackupsNormalizeLocaleAndSessionValues() {
        for (sentinel in listOf("SYSTEM_DEFAULT", "system")) {
            val values =
                mapOf(
                    "appLanguage" to sentinel,
                    "contentLanguage" to sentinel,
                    "contentCountry" to sentinel,
                    "visitorData" to "null",
                )
            val settings =
                Settings(MapSettings()).apply {
                    innerTubeCookie = "SAPISID=previous-account"
                    dataSyncId = "previous-channel"
                }
            val legacy = settings.portableSettingsFromLegacy(values)
            assertEquals("SYSTEM", legacy.entries.single { it.key == "contentLanguage" }.value)
            assertEquals("", legacy.entries.single { it.key == "visitorData" }.value)
            val portable = PortableSettings(entries = values.map { (key, value) -> PortableSetting(key, SettingType.STRING, value) })
            for (backup in listOf(legacy, portable)) {
                settings.importBackupSettings(backup)
                assertEquals("SYSTEM", settings.appLanguage)
                assertEquals("SYSTEM", settings.contentLanguage)
                assertEquals("SYSTEM", settings.contentCountry)
                assertEquals("", settings.visitorData)
                assertEquals("", settings.dataSyncId)
                assertEquals("", settings.innerTubeCookie)
            }
        }
    }

    @Test
    fun sessionMigrationClearsNullVisitorDataWithoutDroppingValidCredentials() {
        for (version in listOf(0, 2, 11, 14)) {
            val settings =
                Settings(
                    MapSettings(
                        "settingsMigrationVersion" to version,
                        "visitorData" to "null",
                    ),
                )
            assertEquals("", settings.visitorData)
        }
        val values =
            mapOf(
                "appLanguage" to "fr-CA",
                "contentLanguage" to "es-419",
                "contentCountry" to "PL",
                "visitorData" to "valid-visitor",
                "dataSyncId" to "valid-channel",
                "innerTubeCookie" to "SAPISID=valid-cookie",
            )
        val backing = MapSettings(*values.toList().toTypedArray())
        val settings = Settings(StrictTypedSettings(backing))
        assertTrue(values.all { (key, value) -> backing.getString(key, "") == value })
        settings.importBackupSettings(settings.portableSettingsFromLegacy(values))
        assertTrue(values.all { (key, value) -> backing.getString(key, "") == value })
    }

    @Test
    fun restoringOlderBackupsLeavesPlaylistDownloadsOnTheirOriginalDevice() {
        val settings = Settings(MapSettings())
        val source = """["PLsource"]"""
        val destination = """["PLlocal"]"""
        val original = settings.exportBackupSettings()
        settings.keepDownloadedPlaylistsJson = source
        settings.autoDownloadPlaylistAdditions = true
        assertEquals(original, settings.exportBackupSettings())
        settings.autoDownloadPlaylistAdditions = false
        assertEquals(original, settings.exportBackupSettings())

        val portable =
            PortableSettings(
                entries =
                    listOf(
                        PortableSetting(KeepDownloadedPlaylistsJsonKey, SettingType.STRING, source),
                        PortableSetting(AutoDownloadPlaylistAdditionsKey, SettingType.BOOLEAN, "true"),
                    ),
            )
        val legacy =
            settings.portableSettingsFromLegacy(mapOf(KeepDownloadedPlaylistsJsonKey to source, AutoDownloadPlaylistAdditionsKey to true))
        for (backup in listOf(portable, legacy)) {
            val restored = Settings(MapSettings())
            restored.importBackupSettings(backup)
            assertEquals("", restored.keepDownloadedPlaylistsJson)
            restored.keepDownloadedPlaylistsJson = destination
            restored.importBackupSettings(backup)
            assertEquals(destination, restored.keepDownloadedPlaylistsJson)
            assertFalse(restored.autoDownloadPlaylistAdditions)
        }
    }

    @Test
    fun restoreSkipsSettingsThisVersionNoLongerReads() {
        val backup =
            PortableSettings(
                entries =
                    listOf(
                        PortableSetting("uiEnhancements", SettingType.BOOLEAN, "true"),
                        PortableSetting("dynamicTheme", SettingType.STRING, "retyped"),
                        PortableSetting("keepScreenOn", SettingType.BOOLEAN, "true"),
                        PortableSetting("hideExplicit", SettingType.BOOLEAN, "true"),
                    ),
            )
        val backing = MapSettings()
        val settings = Settings(backing)
        settings.importBackupSettings(backup)
        assertTrue(settings.hideExplicit)
        assertEquals(KeepScreenOnMode.PLAYER_AND_LYRICS, settings.keepScreenOnMode)
        assertFalse(backing.hasKey("uiEnhancements"))
        assertFalse(backing.hasKey("dynamicTheme"))
        assertFailsWith<IllegalArgumentException> {
            settings
                .importBackupSettings(PortableSettings(entries = listOf(PortableSetting("hideExplicit", SettingType.BOOLEAN, "damaged"))))
        }
        assertTrue(settings.hideExplicit)
    }

    @Test
    fun changingAudioFocusLeavesPortableBackupsCompatibleWithOlderReaders() {
        val settings = Settings(MapSettings())
        val original = settings.exportBackupSettings()
        settings.playAlongsideOtherApps = true
        assertEquals(original, settings.exportBackupSettings())
        settings.playAlongsideOtherApps = false
        assertEquals(original, settings.exportBackupSettings())
    }

    @Test
    fun restoredEndpointReachesOnlyProvidersWithAnEditableOne() {
        val settings = Settings(MapSettings())
        val endpoint = "http://192.168.1.10:11434/v1/chat/completions"
        settings.importBackupSettings(
            PortableSettings(entries = listOf(PortableSetting("lyricsAiBaseUrl", SettingType.STRING, endpoint))),
        )
        for (provider in listOf("OpenAI", "Anthropic", "OpenAI-compatible")) settings.setLyricsAiApiKey(provider, "key")

        assertEquals("key" to "https://api.openai.com/v1/chat/completions", settings.lyricsAiCredentials("OpenAI"))
        assertEquals("key" to "https://api.anthropic.com/v1/messages", settings.lyricsAiCredentials("Anthropic"))
        assertEquals("key" to endpoint, settings.lyricsAiCredentials("OpenAI-compatible"))
    }

    @Test
    fun rollbackKeepsTheExactLocaleAndSessionSnapshot() {
        val backing = MapSettings()
        val settings = Settings(backing)
        settings.contentLanguage = "SYSTEM_DEFAULT"
        settings.visitorData = "null"
        val snapshot = settings.exportBackupSettings()
        settings.importBackupSettings(snapshot)
        settings.restoreBackupSettingsSnapshot(snapshot)
        assertEquals("SYSTEM_DEFAULT", settings.contentLanguage)
        assertEquals("null", settings.visitorData)
    }

    @Test
    fun miniPlayerButtonsKeepOlderSwitchesAndSurviveBackups() {
        val settings =
            Settings(MapSettings("showExpressiveMiniPlayerPreviousButton" to false, "showExpressiveMiniPlayerLikeButton" to true))
        val olderBackup = settings.exportBackupSettings()
        val olderButtons = listOf(MiniPlayerButton.PLAY_PAUSE, MiniPlayerButton.NEXT, MiniPlayerButton.LIKE)
        assertEquals(olderButtons, settings.miniPlayerButtons(MiniPlayerLayout.EXPRESSIVE))

        val reordered = listOf(MiniPlayerButton.LIKE, MiniPlayerButton.PREVIOUS)
        settings.setMiniPlayerButtons(MiniPlayerLayout.EXPRESSIVE, reordered)
        settings.setMiniPlayerButtons(MiniPlayerLayout.VINTAGE, emptyList())
        val backup = settings.exportBackupSettings()

        val retyped = PortableSetting("showExpressiveMiniPlayerLikeButton", SettingType.STRING, "true")
        settings.importBackupSettings(PortableSettings(entries = listOf(retyped)))
        assertEquals(reordered, settings.miniPlayerButtons(MiniPlayerLayout.EXPRESSIVE))

        settings.importBackupSettings(olderBackup)
        assertEquals(olderButtons, settings.miniPlayerButtons(MiniPlayerLayout.EXPRESSIVE))

        val restored = Settings(MapSettings())
        restored.importBackupSettings(backup)
        assertEquals(reordered, restored.miniPlayerButtons(MiniPlayerLayout.EXPRESSIVE))
        assertEquals(emptyList(), restored.miniPlayerButtons(MiniPlayerLayout.VINTAGE))
    }

    @Test
    fun restoringBackupsKeepsTheUpdateInstallerOfThisDevice() {
        val settings = Settings(MapSettings())
        val original = settings.exportBackupSettings()
        settings.updateInstallMethod = "SHIZUKU"
        assertEquals(original, settings.exportBackupSettings())

        settings.importBackupSettings(
            PortableSettings(
                entries =
                    listOf(
                        PortableSetting(UpdateInstallMethodKey, SettingType.STRING, "ROOT"),
                        PortableSetting(AutoInstallUpdatesKey, SettingType.BOOLEAN, "true"),
                    ),
            ),
        )
        assertEquals("SHIZUKU", settings.updateInstallMethod)
        assertFalse(settings.autoInstallUpdates)
    }

    @Test
    fun storedLyricsProvidersDropRetiredSourcesAndKeepTheRemainingOrder() {
        val backing =
            MapSettings(
                "lyricsProviderOrder" to "KUGOU,LyricsPlus,LRCLIB,BETTERLYRICS,LYPRIO,UNISON,PAXSENIX,LRCRED",
                "lyricsEnabledProviders" to "LyricsPlus,LRCLIB,KUGOU",
                "enableLyricsPlus" to true,
            )
        val settings = Settings(backing)
        val expected =
            listOf(
                LyricsProvider.KUGOU,
                LyricsProvider.LRCLIB,
                LyricsProvider.BETTERLYRICS,
                LyricsProvider.LYPRIO,
                LyricsProvider.UNISON,
                LyricsProvider.PAXSENIX,
                LyricsProvider.LRCRED,
                LyricsProvider.LIMUSIC,
                LyricsProvider.YOUTUBESUBTITLE,
                LyricsProvider.YOUTUBE,
                LyricsProvider.SIMPMUSIC,
            )
        val order = LyricsProvider.parseUserOrderFromStoredCsv(settings.lyricsProviderOrder)
        assertEquals(expected, order)
        assertEquals(
            setOf(LyricsProvider.LRCLIB, LyricsProvider.KUGOU),
            LyricsProvider.parseEnabledFromStoredCsv(settings.lyricsEnabledProviders),
        )
        // Stored lists predate the YouTube and SimpMusic switches and must not turn those sources off.
        assertEquals(
            listOf(
                LyricsProvider.KUGOU,
                LyricsProvider.LRCLIB,
                LyricsProvider.YOUTUBESUBTITLE,
                LyricsProvider.YOUTUBE,
                LyricsProvider.SIMPMUSIC,
            ),
            settings.lyricsFetchProviders,
        )
        assertFalse(backing.hasKey("enableLyricsPlus"))
        settings.lyricsProviderOrder = order.joinToString(",") { it.name }
        assertEquals(expected, LyricsProvider.parseUserOrderFromStoredCsv(Settings(backing).lyricsProviderOrder))
        assertEquals(emptySet(), LyricsProvider.parseEnabledFromStoredCsv("LYRICSPLUS"))
        for (csv in listOf(
            "BETTERLYRICS,LRCLIB,KUGOU",
            "BETTERLYRICS,UNISON,LRCLIB,KUGOU,PAXSENIX",
            "LYPRIO,BETTERLYRICS,UNISON,LRCLIB,KUGOU,PAXSENIX",
        )) {
            val remaining = csv.split(",").map { LyricsProvider.valueOf(it) }
            assertEquals(remaining.toSet(), LyricsProvider.parseEnabledFromStoredCsv(csv))
            assertEquals(remaining, LyricsProvider.parseUserOrderFromStoredCsv(csv).take(remaining.size))
        }
        assertEquals(
            setOf(LyricsProvider.BETTERLYRICS, LyricsProvider.UNISON, LyricsProvider.LRCLIB, LyricsProvider.KUGOU, LyricsProvider.PAXSENIX),
            LyricsProvider.parseEnabledFromStoredCsv("BETTERLYRICS,UNISON,LRCLIB,KUGOU,PAXSENIX,LYRICSPLUS"),
        )
        assertEquals(LyricsProvider.userConfigurable, LyricsProvider.parseUserOrderFromStoredCsv("LyricsPlus"))
    }

    @Test
    fun legacyLibraryFilterNamesKeepTheirStoredIds() {
        val filters = LibraryFilterType.entries.associateBy { it.name } + ("OWNED" to LibraryFilterType.PLAYLISTS)
        for ((name, expected) in filters) {
            val backing = MapSettings("libraryFilter" to name)
            val settings = Settings(StrictTypedSettings(backing))
            assertEquals(expected, settings.libraryFilter)
            assertEquals(expected.storedValue, backing.getInt("libraryFilter", -1))
            for (legacy in listOf(name, expected.storedValue)) {
                settings.libraryFilter = LibraryFilterType.TRACKS
                settings.importBackupSettings(settings.portableSettingsFromLegacy(mapOf("libraryFilter" to legacy)))
                assertEquals(expected, settings.libraryFilter)
            }
        }
        val settings = Settings(MapSettings())
        settings.importBackupSettings(settings.portableSettingsFromLegacy(mapOf("libraryFilter" to 4)))
        assertEquals(LibraryFilterType.PLAYLISTS, settings.libraryFilter)
    }

    @Test
    fun downloadedCollectionSortPreferencesPersist() {
        val backing = MapSettings()
        val settings = Settings(backing)

        settings.downloadedCollectionSort = CollectionSort.ARTIST
        settings.downloadedCollectionSortDirection = SortDirection.ASCENDING

        val restored = Settings(backing)
        assertEquals(CollectionSort.ARTIST, restored.downloadedCollectionSort)
        assertEquals(SortDirection.ASCENDING, restored.downloadedCollectionSortDirection)
        assertEquals(CollectionSort.ARTIST.ordinal, backing.getInt(DownloadedCollectionSortKey, -1))
        assertEquals(SortDirection.ASCENDING.ordinal, backing.getInt(DownloadedCollectionSortDirectionKey, -1))
    }

    @Test
    fun migrationsPreserveSavedTranslationAndDetectorModels() {
        for (version in listOf(0, 11, 12, 14)) {
            val backing = MapSettings()
            backing.putString("lyricsAiProvider", "OpenRouter")
            backing.putString("lyricsAiModel", "~google/gemini-flash-latest")
            backing.putString("lyricsAiDetectorModel", "google/gemini-flash-latest")
            backing.putInt("settingsMigrationVersion", version)
            migrateLegacySettings(backing)
            assertEquals("OpenRouter", backing.getString("lyricsAiProvider", ""))
            assertEquals("~google/gemini-flash-latest", backing.getString("lyricsAiModel", ""))
            assertEquals("google/gemini-flash-latest", backing.getString("lyricsAiDetectorModel", ""))
            assertEquals(14, backing.getInt("settingsMigrationVersion", 0))
        }
    }

    @Test
    fun migratesAppearanceKnobsFromLegacyAndPreviouslyMigratedStores() {
        for (version in listOf(0, 8, 9)) {
            val backing =
                MapSettings(
                    "settingsMigrationVersion" to version,
                    "density_scale_factor" to 0.85f,
                    "enableLandscapeScaling" to true,
                    "forceBottomNavBar" to true,
                )
            val settings = Settings(StrictTypedSettings(backing))
            assertEquals(0.85f, settings.densityScaleFactor)
            assertTrue(settings.enableLandscapeScaling)
            assertTrue(settings.forceBottomNavBar)
            migrateLegacySettings(backing)
            assertEquals(0.85f, backing.getFloat("density_scale_factor", 1f))
            assertEquals(14, backing.getInt("settingsMigrationVersion", 0))
        }
    }

    @Test
    fun importsAppearanceKnobsFromLegacyBackup() {
        val settings = Settings(MapSettings())
        settings.importBackupSettings(
            settings.portableSettingsFromLegacy(
                mapOf(
                    "density_scale_factor" to 1.25f,
                    "enableLandscapeScaling" to true,
                    "forceBottomNavBar" to true,
                ),
            ),
        )
        assertEquals(1.25f, settings.densityScaleFactor)
        assertTrue(settings.enableLandscapeScaling)
        assertTrue(settings.forceBottomNavBar)
    }

    @Test
    fun invalidLegacyDensityDoesNotReachTheLayout() {
        for (value in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val settings = Settings(MapSettings("density_scale_factor" to value))
            assertEquals(1f, settings.densityScaleFactor)
            assertTrue(settings.portableSettingsFromLegacy(mapOf("density_scale_factor" to value)).entries.isEmpty())
        }
    }

    @Test
    fun migratesLoudnessLevelNamesFromLegacyAndPreviouslyMigratedSettings() {
        for (version in listOf(0, 8, 9)) {
            for (level in LoudnessLevel.entries) {
                val backing = MapSettings("loudnessLevel" to level.name, "settingsMigrationVersion" to version)
                val settings = Settings(StrictTypedSettings(backing))
                assertEquals(level, settings.loudnessLevel)
                assertEquals(level.ordinal, backing.getInt("loudnessLevel", -1))
                assertEquals(level, Settings(StrictTypedSettings(backing)).loudnessLevel)
            }
        }
        assertEquals(LoudnessLevel.BALANCED, Settings(MapSettings()).loudnessLevel)
        assertEquals(LoudnessLevel.BALANCED, Settings(MapSettings("loudnessLevel" to "invalid")).loudnessLevel)
        assertEquals(LoudnessLevel.QUIET, Settings(MapSettings("loudnessLevel" to LoudnessLevel.QUIET.ordinal)).loudnessLevel)
    }

    @Test
    fun repairsPlayerBackgroundNamesEvenAfterMigrationWasMarkedComplete() {
        val backgrounds =
            PlayerBackgroundStyle.entries.associateBy { it.name } +
                mapOf("DEFAULT" to PlayerBackgroundStyle.SOLID, "BLUR" to PlayerBackgroundStyle.BLURRED_ARTWORK)
        for (version in listOf(0, 2, 11, 14)) {
            for ((name, expected) in backgrounds) {
                val backing = MapSettings("settingsMigrationVersion" to version, "playerBackgroundStyle" to name)
                repeat(2) {
                    val settings = Settings(StrictTypedSettings(backing))
                    assertEquals(expected, settings.playerBackgroundStyle)
                    assertEquals(expected.ordinal, backing.getInt("playerBackgroundStyle", -1))
                    val exported = settings.exportBackupSettings().entries.single { it.key == "playerBackgroundStyle" }
                    assertEquals(expected.ordinal.toString(), exported.value)
                }
            }
        }
    }

    @Test
    fun repairsOtherEnumNamesAndDropsUnreadableNamesWithoutChangingCurrentChoices() {
        val backing =
            MapSettings(
                "settingsMigrationVersion" to 14,
                "playerBackgroundStyle" to "unknown-background",
                "themeMode" to "DARK",
                "libraryFilter" to "OWNED",
                "playerThumbnailStyle" to PlayerThumbnailStyle.FULLSCREEN.ordinal,
                "sliderStyle" to SliderStyle.WAVY.ordinal,
                "likedSongsJson" to "[\"saved-song\"]",
            )
        repeat(2) {
            val settings = Settings(StrictTypedSettings(backing))
            assertEquals(PlayerBackgroundStyle.SOLID, settings.playerBackgroundStyle)
            assertFalse(backing.hasKey("playerBackgroundStyle"))
            assertEquals(ThemeMode.DARK, settings.themeMode)
            assertEquals(LibraryFilterType.PLAYLISTS, settings.libraryFilter)
            assertEquals(PlayerThumbnailStyle.FULLSCREEN, settings.playerThumbnailStyle)
            assertEquals(SliderStyle.WAVY, settings.sliderStyle)
            assertEquals("[\"saved-song\"]", settings.likedSongsJson)
        }
    }

    @Test
    fun acceptsCurrentOrdinalEnumsWithoutMigrationMarker() {
        val backing =
            MapSettings(
                "libraryContentSort" to 3,
                "playerThumbnailStyle" to PlayerThumbnailStyle.COMPACT.ordinal,
                "playerBackgroundStyle" to PlayerBackgroundStyle.SOLID.ordinal,
            )

        val settings = Settings(StrictTypedSettings(backing))

        assertEquals(LibraryContentSort.MANUAL, settings.libraryContentSort)
        assertEquals(PlayerThumbnailStyle.COMPACT, settings.playerThumbnailStyle)
        assertEquals(PlayerBackgroundStyle.SOLID, settings.playerBackgroundStyle)
        assertFalse(settings.enableAnimatedCovers)
        assertEquals(14, backing.getInt("settingsMigrationVersion", 0))
    }

    @Test
    fun migratesCanvasThumbnailStyleToToggle() {
        val backing =
            MapSettings(
                "settingsMigrationVersion" to 5,
                "playerThumbnailStyle" to PlayerThumbnailStyle.CANVAS.ordinal,
                "enableAnimatedCovers" to true,
            )
        val settings = Settings(backing)

        assertTrue(settings.enableAnimatedCovers)
        assertTrue(settings.playerCanvasEnabled)
        assertEquals(PlayerThumbnailStyle.COMPACT, settings.playerThumbnailStyle)
        assertEquals(14, backing.getInt("settingsMigrationVersion", 0))
    }

    @Test
    fun canvasAndAnimatedCoversToggleIndependently() {
        val settings = Settings(MapSettings())
        settings.playerCanvasEnabled = true
        assertFalse(settings.enableAnimatedCovers)
        settings.enableAnimatedCovers = true
        settings.playerCanvasEnabled = false
        assertTrue(settings.enableAnimatedCovers)
        assertFalse(settings.playerCanvasEnabled)
    }

    @Test
    fun migrationKeepsBothArtworkTogglesAsStored() {
        for (canvas in listOf(true, false)) {
            for (covers in listOf(true, false)) {
                val backing =
                    MapSettings(
                        "settingsMigrationVersion" to 10,
                        "playerCanvasEnabled" to canvas,
                        "enableAnimatedCovers" to covers,
                    )
                val settings = Settings(backing)
                assertEquals(canvas, settings.playerCanvasEnabled)
                assertEquals(covers, settings.enableAnimatedCovers)
            }
        }
    }

    @Test
    fun mergedToggleTurnsCanvasBackOnOnlyForUsersWhoHadAnimatedCovers() {
        for (version in 11..13) {
            assertTrue(Settings(MapSettings("settingsMigrationVersion" to version, "enableAnimatedCovers" to true)).playerCanvasEnabled)
            assertFalse(Settings(MapSettings("settingsMigrationVersion" to version, "enableAnimatedCovers" to false)).playerCanvasEnabled)
        }
        assertFalse(Settings(MapSettings("settingsMigrationVersion" to 14, "enableAnimatedCovers" to true)).playerCanvasEnabled)
        assertFalse(
            Settings(
                MapSettings("settingsMigrationVersion" to 12, "playerCanvasEnabled" to false, "enableAnimatedCovers" to true),
            ).playerCanvasEnabled,
        )
    }

    @Test
    fun backupsKeepBothArtworkTogglesAsStored() {
        for (canvas in listOf(true, false)) {
            for (covers in listOf(true, false)) {
                val settings = Settings(MapSettings())
                val values = mapOf("playerCanvasEnabled" to canvas, "enableAnimatedCovers" to covers)
                settings.importBackupSettings(settings.portableSettingsFromLegacy(values))
                assertEquals(canvas, settings.playerCanvasEnabled)
                assertEquals(covers, settings.enableAnimatedCovers)
                assertTrue(settings.exportBackupSettings().entries.any { it.key == "playerCanvasEnabled" })
            }
        }
    }

    @Test
    fun convertsEnumsAndLegacyNumericTypesBeforeDelegatesRead() {
        val backing = MapSettings("themeMode" to "DARK", "selectedThemeColor" to 42, "topListLength" to "75")

        val settings = Settings(backing)

        assertEquals(ThemeMode.DARK, settings.themeMode)
        assertEquals(42L, settings.selectedThemeColor)
        assertFalse(backing.hasKey("topListLength"))
    }

    @Test
    fun migratesPureBlackToggleToThemeMode() {
        val backing =
            MapSettings(
                "settingsMigrationVersion" to 4,
                "themeMode" to ThemeMode.AUTO.ordinal,
                "pureBlack" to true,
            )

        val settings = Settings(backing)

        assertEquals(ThemeMode.PURE_BLACK, settings.themeMode)
        assertFalse(backing.hasKey("pureBlack"))
        assertEquals(14, backing.getInt("settingsMigrationVersion", 0))
    }

    @Test
    fun migratesPureBlackClassicMiniPlayerToSolidBlackBackground() {
        val classic = MapSettings("useNewMiniPlayerDesign" to false, "pureBlackMiniPlayer" to true)
        val modern = MapSettings("useNewMiniPlayerDesign" to true, "pureBlackMiniPlayer" to true)

        assertEquals("SOLID_BLACK", Settings(classic).miniPlayerBackgroundStyle)
        assertEquals("DEFAULT", Settings(modern).miniPlayerBackgroundStyle)
        assertFalse(classic.hasKey("pureBlackMiniPlayer"))
        assertFalse(modern.hasKey("pureBlackMiniPlayer"))

        val portable =
            Settings(MapSettings()).portableSettingsFromLegacy(
                mapOf("useNewMiniPlayerDesign" to false, "pureBlackMiniPlayer" to true),
            )
        assertEquals("SOLID_BLACK", portable.entries.single { it.key == "miniPlayerBackgroundStyle" }.value)
        assertFalse(portable.entries.any { it.key == "pureBlackMiniPlayer" })
    }

    @Test
    fun migratesExactLegacyPreferenceKeyFamilies() {
        val backing =
            MapSettings(
                "darkMode" to "ON",
                "appLanguage" to "SYSTEM_DEFAULT",
                "SwipeToSong" to true,
                "SwipeToRemoveSong" to false,
                "show_liked_playlist" to false,
                "show_downloaded_playlist" to true,
                "show_top_playlist" to false,
                "show_cached_playlist" to true,
                "show_uploaded_playlist" to false,
                "discordRPCEnable" to true,
                "discordButton1Label" to "Open",
                "discordButton2Label" to "Visit",
                "listenTogetherAutoApproval" to true,
                "listenTogetherAutoApproveSuggestions" to false,
                "listenTogetherSyncVolume" to false,
                "lastUpdateCheckTime" to 123L,
                "aiProvider" to "OpenAI",
                "openRouterBaseUrl" to "https://example.test",
                "openRouterModel" to "model-x",
                "translateMode" to "Fluent",
                "translateLanguage" to "fr",
                "deeplFormality" to "more",
                "aiSystemPrompt" to "prompt",
                "lyricsRomanizeList" to "Japanese:true,Russian:false",
                "topSize" to "80",
                "swipeSensitivity" to 0.73f,
                "playerBackgroundStyle" to "DEFAULT",
                "miniPlayerBackgroundStyle" to "PURE_BLACK",
                "squigglySlider" to false,
                "useNewPlayerDesign" to false,
                "useNewMiniPlayerDesign" to true,
                "hideYoutubeShorts" to true,
                "playerVolume" to 0.42f,
                "enableBetterLyrics" to false,
                "enableLrclib" to true,
                "enableKugou" to false,
                "enablePaxsenix" to true,
                "enableLyricsPlus" to false,
            )

        val settings = Settings(backing)

        assertEquals(ThemeMode.DARK, settings.themeMode)
        assertEquals("SYSTEM", settings.appLanguage)
        assertTrue(settings.swipeToSong)
        assertFalse(settings.swipeToRemoveSong)
        assertFalse(settings.showLikedPlaylist)
        assertTrue(settings.showDownloadedPlaylist)
        assertFalse(settings.showTopPlaylist)
        assertTrue(settings.showCachedPlaylist)
        assertFalse(settings.showUploadedPlaylist)
        assertTrue(settings.enableDiscordIntegration)
        assertEquals("Open", settings.discordButton1Text)
        assertEquals("Visit", settings.discordButton2Text)
        assertTrue(settings.listenTogetherAutoApproveJoinRequests)
        assertFalse(settings.listenTogetherAutoApproveSongSuggestions)
        assertFalse(settings.listenTogetherSyncHostVolume)
        assertEquals(123L, settings.lastUpdateCheckTimestamp)
        assertEquals("OpenAI", settings.lyricsAiProvider)
        assertEquals("https://example.test", settings.lyricsAiBaseUrl)
        assertEquals("model-x", settings.lyricsAiModel)
        assertEquals("Fluent", settings.lyricsAiTranslationMode)
        assertEquals("fr", settings.lyricsAiTargetLanguage)
        assertEquals("more", settings.lyricsDeepLFormality)
        assertEquals("prompt", settings.lyricsAiSystemPrompt)
        assertEquals("Japanese:true,Russian:false", settings.lyricsRomanizeLanguages)
        assertFalse(settings.exportBackupSettings().entries.any { it.key == "topListLength" })
        assertEquals(73f, settings.swipeSensitivity)
        assertEquals(PlayerBackgroundStyle.SOLID, settings.playerBackgroundStyle)
        assertEquals("SOLID_BLACK", settings.miniPlayerBackgroundStyle)
        assertEquals(SliderStyle.DEFAULT, settings.sliderStyle)
        assertEquals(PlayerType.VINTAGE, settings.playerType)
        assertEquals(MiniPlayerType.MODERN, settings.miniPlayerType)
        assertTrue(settings.hideShortSongs)
        assertEquals(0.42f, settings.volume)
        assertEquals("LRCLIB,PAXSENIX,UNISON", settings.lyricsEnabledProviders)
    }

    @Test
    fun preservesCurrentSensitivityAndDoesNotRetireFailedConversion() {
        val backing = MapSettings("swipeSensitivity" to 73f, "crossfadeDurationFloat" to "not-a-number")
        val settings = Settings(backing)

        assertEquals(73f, settings.swipeSensitivity)
        assertTrue(backing.hasKey("crossfadeDurationFloat"))
    }

    @Test
    fun currentDestinationWinsAndMalformedValuesDoNotAbortMigration() {
        val backing =
            MapSettings(
                "lastfmUsername" to "legacy",
                "lastFmUsername" to "current",
                "themeMode" to "not-an-enum",
                "lyricsAiApiKey" to "secret",
                "crossfadeDurationFloat" to "bad",
            )

        val settings = Settings(backing)

        assertEquals("current", settings.lastFmUsername)
        assertEquals("secret", settings.lyricsAiApiKey)
        assertEquals(ThemeMode.AUTO, settings.themeMode)
        assertEquals(10f, settings.crossfadeDuration)
    }

    @Test
    fun combinesAndRetiresSimilarContentIdempotently() {
        val backing = MapSettings("autoLoadMore" to true, "similarContent" to false)
        val settings = Settings(backing)

        assertFalse(settings.autoLoadMore)
        assertFalse(backing.hasKey("similarContent"))
        assertTrue(backing.hasKey("settingsMigrationVersion"))

        backing.putBoolean("autoLoadMore", true)
        Settings(backing)
        assertTrue(backing.getBoolean("autoLoadMore", false))
    }

    @Test
    fun legacyBluetoothResumeSurvivesMigrationAndBackupWhileRetiredVideoSettingsAreRemoved() {
        val backing =
            MapSettings(
                "enableMusicVideos" to true,
                "autoPlayMusicVideos" to false,
                "resumeOnBluetoothConnect" to true,
            )

        val migrated = Settings(backing)

        assertTrue(migrated.resumeOnBluetoothConnect)
        assertTrue(
            listOf("enableMusicVideos", "autoPlayMusicVideos")
                .none(backing::hasKey),
        )

        val portable =
            Settings(MapSettings()).portableSettingsFromLegacy(
                mapOf(
                    "contentCountry" to "DE",
                    "enableMusicVideos" to true,
                    "autoPlayMusicVideos" to false,
                    "resumeOnBluetoothConnect" to true,
                ),
            )
        assertEquals("DE", portable.entries.single { it.key == "contentCountry" }.value)
        assertEquals("true", portable.entries.single { it.key == "resumeOnBluetoothConnect" }.value)
        assertTrue(
            listOf("enableMusicVideos", "autoPlayMusicVideos")
                .none { key -> portable.entries.any { it.key == key } },
        )
        val restored = Settings(MapSettings())
        restored.importBackupSettings(portable)
        assertTrue(restored.resumeOnBluetoothConnect)
        restored.resumeOnBluetoothConnect = false
        restored.importBackupSettings(migrated.exportBackupSettings())
        assertTrue(restored.resumeOnBluetoothConnect)
    }

    @Test
    fun versionSixMigrationRemovesUnusedSettings() {
        val backing =
            MapSettings(
                "settingsMigrationVersion" to 6,
                "desktopSidebarExpanded" to false,
                "discordRpcAppId" to "123",
                "lastLibraryItemsJson" to "[]",
                "enableDiscordIntegration" to true,
            )

        migrateLegacySettings(backing)

        assertEquals(14, backing.getInt("settingsMigrationVersion", 0))
        assertTrue(listOf("desktopSidebarExpanded", "discordRpcAppId", "lastLibraryItemsJson").none(backing::hasKey))
        assertTrue(backing.getBoolean("enableDiscordIntegration", false))
    }

    @Test
    fun versionTwoMigrationRetiresArtworkSettingsAndPreservesCanvasPreferences() {
        val backing =
            MapSettings(
                "settingsMigrationVersion" to 2,
                "enableMusicVideos" to true,
                "autoPlayMusicVideos" to false,
                "resumeOnBluetoothConnect" to true,
                "enableAppleMusicArtwork" to true,
                "canvasContentOrder" to "APPLE_MUSIC,YOUTUBE_MUSIC_VIDEO",
                "youtubeCanvasMode" to "FULL_VIDEO",
                "youtubeCanvasQuality" to "P720",
                "appleMusicArtistVideoResolution" to "HIGH_1080",
                "appleMusicArtistCacheJson" to "{}",
                "swipeSensitivity" to 0.5f,
                "autoLoadMore" to true,
                "lastFmSession" to "session-key",
                "listenTogetherPairedRoomCode" to "pairing-code",
                "unrelated" to "preserved",
            )

        migrateLegacySettings(backing)

        assertEquals(14, backing.getInt("settingsMigrationVersion", 0))
        assertTrue(
            listOf(
                "enableMusicVideos",
                "autoPlayMusicVideos",
                "enableAppleMusicArtwork",
            ).none(backing::hasKey),
        )
        assertTrue(backing.getBoolean("resumeOnBluetoothConnect", false))
        assertEquals("APPLE_MUSIC,YOUTUBE_MUSIC_VIDEO", backing.getString("canvasContentOrder", ""))
        assertFalse(backing.hasKey("youtubeCanvasMode"))
        assertEquals(MusicVideoQuality.P720.ordinal, backing.getInt("youtubeCanvasQuality", -1))
        assertEquals(AnimatedCoverResolution.HIGH_1080.ordinal, backing.getInt("appleMusicArtistVideoResolution", -1))
        assertEquals("{}", backing.getString("appleMusicArtistCacheJson", ""))
        assertEquals(0.5f, backing.getFloat("swipeSensitivity", 0f))
        assertTrue(backing.getBoolean("autoLoadMore", false))
        assertEquals("session-key", backing.getString("lastFmSession", ""))
        assertEquals("pairing-code", backing.getString("listenTogetherPairedRoomCode", ""))
        assertEquals("preserved", backing.getString("unrelated", ""))
    }

    @Test
    fun portableLegacyConversionUsesCanonicalDestinationAndSkipsRemovedSettings() {
        val portable =
            Settings(MapSettings()).portableSettingsFromLegacy(
                mapOf(
                    "contentCountry" to "DE",
                    "lastFmUsername" to "canonical",
                    "lastfmUsername" to "alias",
                    "selectedThemeColor" to 7,
                    "pureBlack" to true,
                    "similarContent" to false,
                    "autoLoadMore" to true,
                    "topListLength" to "80",
                    "enableBetterLyrics" to false,
                    "enableLrclib" to true,
                    "squigglySlider" to true,
                    "useNewPlayerDesign" to false,
                    "useNewMiniPlayerDesign" to false,
                ),
            )

        assertEquals("canonical", portable.entries.single { it.key == "lastFmUsername" }.value)
        assertEquals("7", portable.entries.single { it.key == "selectedThemeColor" }.value)
        assertEquals(ThemeMode.PURE_BLACK.ordinal.toString(), portable.entries.single { it.key == "themeMode" }.value)
        assertFalse(portable.entries.any { it.key == "topListLength" })
        assertEquals("false", portable.entries.single { it.key == "autoLoadMore" }.value)
        assertEquals("LRCLIB,KUGOU,PAXSENIX,UNISON", portable.entries.single { it.key == "lyricsEnabledProviders" }.value)
        assertEquals(SliderStyle.SQUIGGLY.ordinal.toString(), portable.entries.single { it.key == "sliderStyle" }.value)
        assertEquals(PlayerType.VINTAGE.ordinal.toString(), portable.entries.single { it.key == "playerType" }.value)
        assertEquals(MiniPlayerType.VINTAGE.ordinal.toString(), portable.entries.single { it.key == "miniPlayerType" }.value)
        assertFalse(portable.entries.any { it.key == "similarContent" })
    }

    @Test
    fun explicitlyEmptyCurrentProviderListWinsOverLegacyFlags() {
        val backing =
            MapSettings(
                "lyricsEnabledProviders" to "",
                "enableBetterLyrics" to true,
                "enableLrclib" to true,
            )

        val settings = Settings(backing)

        assertEquals("", settings.lyricsEnabledProviders)
        assertFalse(backing.hasKey("enableBetterLyrics"))
        assertFalse(backing.hasKey("enableLrclib"))
    }

    @Test
    fun portableConversionPreservesExplicitlyEmptyProviderList() {
        val portable =
            Settings(MapSettings()).portableSettingsFromLegacy(
                mapOf(
                    "lyricsEnabledProviders" to "",
                    "enableBetterLyrics" to true,
                ),
            )

        assertEquals("", portable.entries.single { it.key == "lyricsEnabledProviders" }.value)
    }

    @Test
    fun retiredProxyValuesAreRemovedInsteadOfMigrated() {
        val backing =
            MapSettings(
                "proxyEnabled" to true,
                "proxyUrl" to "localhost:8080",
                "proxyUsername" to "user",
                "proxyPassword" to "secret",
            )

        Settings(backing)

        assertFalse(backing.hasKey("proxyEnabled"))
        assertFalse(backing.hasKey("proxyUrl"))
        assertFalse(backing.hasKey("proxyUsername"))
        assertFalse(backing.hasKey("proxyPassword"))
    }
}

private class StrictTypedSettings(
    private val delegate: MultiplatformSettings,
) : MultiplatformSettings by delegate {
    override fun getStringOrNull(key: String): String? = requireType(key) { delegate.getStringOrNull(key) }

    override fun getBooleanOrNull(key: String): Boolean? = requireType(key) { delegate.getBooleanOrNull(key) }

    override fun getIntOrNull(key: String): Int? = requireType(key) { delegate.getIntOrNull(key) }

    override fun getLongOrNull(key: String): Long? = requireType(key) { delegate.getLongOrNull(key) }

    override fun getFloatOrNull(key: String): Float? = requireType(key) { delegate.getFloatOrNull(key) }

    private fun <T> requireType(
        key: String,
        read: () -> T?,
    ): T? = read() ?: if (delegate.hasKey(key)) error("Preference $key has a different type") else null
}
