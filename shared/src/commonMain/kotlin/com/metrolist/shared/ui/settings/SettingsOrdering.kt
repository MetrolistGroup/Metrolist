package com.metrolist.shared.ui.settings

private val miscGroupIds = setOf("misc", "device")

private fun indexMap(vararg ids: String): Map<String, Int> =
    buildMap(ids.size) {
        ids.forEachIndexed { index, id -> put(id, index) }
    }

private val groupOrderByPage: Map<SettingsPageId, Map<String, Int>> =
    mapOf(
        SettingsPageId.APPEARANCE to
            indexMap(
                "theme",
                "playerAppearance",
                "tabs",
                "desktopLayouts",
                "gestures",
                "displayDensity",
            ),
        SettingsPageId.PLAYER to indexMap("audio", "sound", "video", "cast", "queue", "device"),
        SettingsPageId.LYRICS to indexMap("behavior", "lyricsAdvanced", "display", "accessibility", "alignment"),
        SettingsPageId.CONTENT to
            indexMap(
                "youtubeAccount",
                "localization",
                "network",
                "filtering",
                "homeSections",
                "autoPlaylists",
                "artistSources",
            ),
        SettingsPageId.PRIVACY to indexMap("history", "blocklists", "diagnostics"),
        SettingsPageId.PLAYER_STYLE to indexMap("layout", "background", "progress"),
        SettingsPageId.PLAYER_ARTWORK to indexMap("animatedCovers", "sources", "youtubeCanvas", "artistArtwork"),
    )

private val itemOrderByPageAndGroup: Map<Pair<SettingsPageId, String>, Map<String, Int>> =
    mapOf(
        (SettingsPageId.APPEARANCE to "theme") to
            indexMap(
                "themeMode",
                "matugen",
                "materialYou",
                "themeColor",
                "dynamicTheme",
                "paletteStyle",
                "fonts",
                "appIcon",
            ),
        (SettingsPageId.APPEARANCE to "tabs") to
            indexMap(
                "defaultOpenTab",
                "showHomeTab",
                "showSearchTab",
                "showLibraryTab",
                "slimNavigation",
                "forceBottomNavBar",
                "editSidebar",
                "voiceSearch",
            ),
        (SettingsPageId.PLAYER to "audio") to
            indexMap(
                "audioQuality",
                "musicVideoQuality",
                "audioOutputDevice",
                "seekDuration",
                "seekExtraSeconds",
                "playbackSpeed",
                "sponsorBlockEnabled",
                "skipSilence",
                "skipSilenceInstant",
                "autoSkipOnError",
                "keepPausedOnSongChange",
                "playAlongsideOtherApps",
                "playbackPitch",
                "varispeed",
                "audioTrackPlaybackParams",
            ),
        (SettingsPageId.PLAYER to "queue") to
            indexMap(
                "autoLoadMore",
                "classicRecommendations",
                "autoDownloadOnLike",
                "autoDownloadSavedCollections",
                "autoDownloadPlaylistAdditions",
                "persistentQueue",
                "resumeOnOpenMode",
                "rememberShuffleRepeat",
                "persistentShuffle",
                "legacyShuffle",
                "addToQueueBeforeUpcoming",
                "preventDuplicates",
            ),
        (SettingsPageId.CONTENT to "localization") to indexMap("appLanguage", "contentLanguage", "contentCountry"),
        (SettingsPageId.CONTENT to "filtering") to
            indexMap(
                "hideExplicit",
                "hideVideoSongs",
                "hideNonMusicalVideos",
                "hidePodcasts",
                "hidePlaylistRecommendations",
                "hideHomeGenreChips",
                "blockAiArtists",
                "skipSoundProofArtists",
                "hideShortSongs",
                "minimumDuration",
                "explicitOnly",
            ),
        (SettingsPageId.LYRICS to "behavior") to
            indexMap("showLyricsOnPlayer", "activeLyricsAboveArtwork", "lyricsAutoScroll", "lyricsClickToSeek", "hideStatusBar"),
        (SettingsPageId.LYRICS to "display") to
            indexMap(
                "lyricsTextSize",
                "lyricsColor",
                "lyricsAnimation",
                "lyricsAlwaysShowBackgroundLines",
                "lyricsLineSpacing",
                "subtitleTextSize",
            ),
        (SettingsPageId.LYRICS to "accessibility") to
            indexMap("lyricsActiveByRealTiming", "lyricsProgressiveBlur", "lyricsPlusLighter"),
        (SettingsPageId.PRIVACY to "history") to
            indexMap(
                "pauseListenHistory",
                "pauseSearchHistory",
                "hideRecentSearches",
                "clearSearchHistory",
                "blockScreenshots",
                "historyPlaylists",
                "historyDuration",
                "queueOfflineHistory",
            ),
        (SettingsPageId.FONTS to "fonts") to indexMap("importFont", "resetFont"),
        (SettingsPageId.PLAYER_STYLE to "layout") to
            indexMap(
                "playerType",
                "playerActionsAtBottom",
                "playerThumbnailStyle",
                "roundedPlayButton",
                "monochromePlayerControls",
                "immersivePlayer",
                "showPlayerCastButton",
                "showPlayerCollapseButton",
                "musicVideoPlaybackEnabled",
                "showPlayerVideoButton",
            ),
        (SettingsPageId.LYRICS_AI_TRANSLATION to "runtime") to
            indexMap(
                "translationEnabled",
                "targetLanguage",
                "activationMode",
                "translationMode",
            ),
    )

internal fun List<SettingsGroupRegistration>.prioritized(page: SettingsPageId): List<SettingsGroupRegistration> {
    val groupOrder = groupOrderByPage[page]
    return sortedWith(
        compareBy(
            { it.id in miscGroupIds },
            { groupOrder?.get(it.id) ?: Int.MAX_VALUE },
        ),
    ).map { group ->
        val itemOrder = itemOrderByPageAndGroup[page to group.id]
        if (itemOrder == null) {
            group
        } else {
            group.copy(items = group.items.sortedBy { itemOrder[it.id] ?: Int.MAX_VALUE })
        }
    }
}
