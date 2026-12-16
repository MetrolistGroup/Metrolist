package com.metrolist.shared.ui.settings

private val miscGroupIds = setOf("misc", "device")

internal fun List<SettingsGroupRegistration>.prioritized(page: SettingsPageId): List<SettingsGroupRegistration> {
    val groupOrder =
        when (page) {
            SettingsPageId.APPEARANCE -> {
                listOf(
                    "subpages",
                    "iosGlass",
                    "theme",
                    "themeColors",
                    "themeStyle",
                    "themeReset",
                    "playerAppearance",
                    "tabs",
                    "desktopLayouts",
                    "gestures",
                    "displayDensity",
                )
            }

            SettingsPageId.PLAYER -> {
                listOf("subpages", "audio", "sound", "video", "cast", "queue", "device")
            }

            SettingsPageId.LYRICS -> {
                listOf("behavior", "lyricsAdvanced", "subpages", "display", "accessibility", "alignment")
            }

            SettingsPageId.CONTENT -> {
                listOf("youtubeAccount", "localization", "subpages", "filtering", "homeSections", "autoPlaylists", "artistSources")
            }

            SettingsPageId.PRIVACY -> {
                listOf("history", "blocklists", "diagnostics")
            }

            SettingsPageId.PLAYER_STYLE -> {
                listOf("layout", "background", "progress")
            }

            SettingsPageId.PLAYER_ARTWORK -> {
                listOf("animatedCovers", "sources", "youtubeCanvas", "artistArtwork")
            }

            else -> {
                emptyList()
            }
        }
    return sortedWith(
        compareBy(
            { it.id in miscGroupIds },
            { groupOrder.indexOf(it.id).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE },
        ),
    ).map { group ->
        val itemOrder =
            when (page to group.id) {
                SettingsPageId.APPEARANCE to "theme", SettingsPageId.APPEARANCE_THEME to "theme" -> {
                    listOf(
                        "themePreview",
                        "themeMode",
                        "neutralTheme",
                        "matugen",
                        "materialYou",
                        "themeColor",
                        "dynamicTheme",
                        "paletteStyle",
                        "themeGlow",
                        "fonts",
                        "appIcon",
                        "uiEnhancements",
                        "resetAppearance",
                    )
                }

                SettingsPageId.APPEARANCE to "tabs", SettingsPageId.APPEARANCE_NAVIGATION to "tabs" -> {
                    listOf(
                        "defaultOpenTab",
                        "showHomeTab",
                        "showSearchTab",
                        "showLibraryTab",
                        "slimNavigation",
                        "forceBottomNavBar",
                        "voiceSearch",
                    )
                }

                SettingsPageId.PLAYER to "audio" -> {
                    listOf(
                        "audioQuality",
                        "seekDuration",
                        "playbackSpeed",
                        "sponsorBlockEnabled",
                        "skipSilence",
                        "skipSilenceInstant",
                        "autoSkipOnError",
                        "keepPausedOnSongChange",
                        "playbackPitch",
                        "varispeed",
                        "audioTrackPlaybackParams",
                    )
                }

                SettingsPageId.PLAYER to "queue", SettingsPageId.PLAYER_QUEUE to "queue" -> {
                    listOf(
                        "autoLoadMore",
                        "classicRecommendations",
                        "autoDownloadOnLike",
                        "autoDownloadSavedCollections",
                        "persistentQueue",
                        "resumeOnOpenMode",
                        "rememberShuffleRepeat",
                        "persistentShuffle",
                        "legacyShuffle",
                        "preventDuplicates",
                    )
                }

                SettingsPageId.CONTENT to "localization" -> {
                    listOf("appLanguage", "contentLanguage", "contentCountry")
                }

                SettingsPageId.CONTENT to "filtering", SettingsPageId.CONTENT_FILTERS to "filtering" -> {
                    listOf(
                        "hideExplicit",
                        "hideVideoSongs",
                        "hideNonMusicalVideos",
                        "hidePodcasts",
                        "hidePlaylistRecommendations",
                        "blockAiArtists",
                        "hideShortSongs",
                        "minimumDuration",
                        "explicitOnly",
                    )
                }

                SettingsPageId.LYRICS to "behavior" -> {
                    listOf("showLyricsOnPlayer", "activeLyricsAboveArtwork", "lyricsAutoScroll", "lyricsClickToSeek", "hideStatusBar")
                }

                SettingsPageId.LYRICS to "display", SettingsPageId.LYRICS_DISPLAY to "display" -> {
                    listOf(
                        "lyricsTextSize",
                        "lyricsColor",
                        "lyricsAnimation",
                        "lyricsAlwaysShowBackgroundLines",
                        "lyricsLineSpacing",
                        "subtitleTextSize",
                    )
                }

                SettingsPageId.LYRICS to "accessibility", SettingsPageId.LYRICS_DISPLAY to "accessibility" -> {
                    listOf("lyricsActiveByRealTiming", "lyricsProgressiveBlur", "lyricsPlusLighter")
                }

                SettingsPageId.PRIVACY to "history" -> {
                    listOf(
                        "pauseListenHistory",
                        "pauseSearchHistory",
                        "hideRecentSearches",
                        "clearSearchHistory",
                        "blockScreenshots",
                        "historyPlaylists",
                        "historyDuration",
                        "queueOfflineHistory",
                    )
                }

                SettingsPageId.FONTS to "fonts" -> {
                    listOf("importFont", "resetFont")
                }

                SettingsPageId.PLAYER_STYLE to "layout" -> {
                    listOf(
                        "playerType",
                        "playerActionsAtBottom",
                        "playerThumbnailStyle",
                        "roundedPlayButton",
                        "monochromePlayerControls",
                        "immersivePlayer",
                        "showPlayerCastButton",
                        "musicVideoPlaybackEnabled",
                        "showPlayerVideoButton",
                        "musicVideoQuality",
                    )
                }

                SettingsPageId.LYRICS_AI_TRANSLATION to "runtime" -> {
                    listOf(
                        "translationEnabled",
                        "targetLanguage",
                        "activationMode",
                        "translationMode",
                    )
                }

                else -> {
                    emptyList()
                }
            }
        group.copy(items = group.items.sortedBy { itemOrder.indexOf(it.id).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE })
    }
}
