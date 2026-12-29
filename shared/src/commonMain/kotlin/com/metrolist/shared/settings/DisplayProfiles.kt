/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.uuid.Uuid

@Serializable
data class DisplayProfileSnapshot(
    val themeMode: String? = null,
    val autoPureBlack: Boolean? = null,
    val materialYouEnabled: Boolean? = null,
    val dynamicTheme: Boolean? = null,
    val selectedThemeColor: Long? = null,
    val themePaletteStyle: String? = null,
    val appFont: String? = null,
    val multilineSongTitles: Boolean? = null,
    val densityScaleFactor: Float? = null,
    val enableLandscapeScaling: Boolean? = null,
    val androidRefreshRateMode: String? = null,
    val libraryGridColumns: Int? = null,
    val appLayout: String? = null,
    val slimNavBar: Boolean? = null,
    val floatingNavBar: Boolean? = null,
    val floatingTopBar: Boolean? = null,
    val forceBottomNavBar: Boolean? = null,
    val floatingSearch: Boolean? = null,
    val playerType: String? = null,
    val playerThumbnailStyle: String? = null,
    val playerBackgroundStyle: String? = null,
    val sliderStyle: String? = null,
    val sliderTrackThicknessDp: Float? = null,
    val useRoundedRectPlayButton: Boolean? = null,
    val playerActionsAtBottom: Boolean? = null,
    val monochromePlayerControls: Boolean? = null,
    val immersivePlayer: Boolean? = null,
    val showPlayerCollapseButton: Boolean? = null,
    val showPlayerCastButton: Boolean? = null,
    val showPlayerVideoButton: Boolean? = null,
    val cropAlbumArt: Boolean? = null,
    val swapPlayerControls: Boolean? = null,
    val miniPlayerType: String? = null,
    val miniPlayerBackgroundStyle: String? = null,
    val expressiveMiniPlayerArtworkPlayback: Boolean? = null,
    val expressiveMiniPlayerCookieArtwork: Boolean? = null,
    val expressiveMiniPlayerShapeMotion: Boolean? = null,
    val showExpressiveMiniPlayerPreviousButton: Boolean? = null,
    val showExpressiveMiniPlayerPlayPauseButton: Boolean? = null,
    val showExpressiveMiniPlayerNextButton: Boolean? = null,
    val showExpressiveMiniPlayerPlaylistButton: Boolean? = null,
    val showExpressiveMiniPlayerSubscribeButton: Boolean? = null,
    val showExpressiveMiniPlayerLikeButton: Boolean? = null,
    val showExpressiveMiniPlayerProgress: Boolean? = null,
    val showMiniPlayerPlaylistButton: Boolean? = null,
    val showMiniPlayerLikeButton: Boolean? = null,
    val showMiniPlayerSubscribeButton: Boolean? = null,
)

@Serializable
data class DisplayProfile(
    val id: String,
    val name: String,
    val snapshot: DisplayProfileSnapshot,
    val updatedAtEpochMs: Long = 0L,
)

object DisplayProfiles {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    @Volatile private var cache: Pair<String, List<DisplayProfile>> = "" to emptyList()

    val profiles: List<DisplayProfile>
        get() = decode(Settings.shared.displayProfilesJson)

    fun profiles(settings: Settings): List<DisplayProfile> = decode(settings.displayProfilesJson)

    fun activeProfile(settings: Settings = Settings.shared): DisplayProfile? {
        val activeId = settings.activeDisplayProfileId
        if (activeId.isBlank()) return null
        return profiles(settings).firstOrNull { it.id == activeId }
    }

    fun captureCurrent(settings: Settings = Settings.shared): DisplayProfileSnapshot =
        DisplayProfileSnapshot(
            themeMode = settings.themeMode.name,
            autoPureBlack = settings.autoPureBlack,
            materialYouEnabled = settings.materialYouEnabled,
            dynamicTheme = settings.dynamicTheme,
            selectedThemeColor = settings.selectedThemeColor,
            themePaletteStyle = settings.themePaletteStyle.name,
            appFont = settings.appFont.name,
            multilineSongTitles = settings.multilineSongTitles,
            densityScaleFactor = settings.densityScaleFactor,
            enableLandscapeScaling = settings.enableLandscapeScaling,
            androidRefreshRateMode = settings.androidRefreshRateMode.name,
            libraryGridColumns = settings.libraryGridColumns,
            appLayout = settings.appLayout.name,
            slimNavBar = settings.slimNavBar,
            floatingNavBar = settings.floatingNavBar,
            floatingTopBar = settings.floatingTopBar,
            forceBottomNavBar = settings.forceBottomNavBar,
            floatingSearch = settings.floatingSearch,
            playerType = settings.playerType.name,
            playerThumbnailStyle = settings.playerThumbnailStyle.name,
            playerBackgroundStyle = settings.playerBackgroundStyle.name,
            sliderStyle = settings.sliderStyle.name,
            sliderTrackThicknessDp = settings.sliderTrackThicknessDp,
            useRoundedRectPlayButton = settings.useRoundedRectPlayButton,
            playerActionsAtBottom = settings.playerActionsAtBottom,
            monochromePlayerControls = settings.monochromePlayerControls,
            immersivePlayer = settings.immersivePlayer,
            showPlayerCollapseButton = settings.showPlayerCollapseButton,
            showPlayerCastButton = settings.showPlayerCastButton,
            showPlayerVideoButton = settings.showPlayerVideoButton,
            cropAlbumArt = settings.cropAlbumArt,
            swapPlayerControls = settings.swapPlayerControls,
            miniPlayerType = settings.miniPlayerType.name,
            miniPlayerBackgroundStyle = settings.miniPlayerBackgroundStyle,
            expressiveMiniPlayerArtworkPlayback = settings.expressiveMiniPlayerArtworkPlayback,
            expressiveMiniPlayerCookieArtwork = settings.expressiveMiniPlayerCookieArtwork,
            expressiveMiniPlayerShapeMotion = settings.expressiveMiniPlayerShapeMotion,
            showExpressiveMiniPlayerPreviousButton = settings.showExpressiveMiniPlayerPreviousButton,
            showExpressiveMiniPlayerPlayPauseButton = settings.showExpressiveMiniPlayerPlayPauseButton,
            showExpressiveMiniPlayerNextButton = settings.showExpressiveMiniPlayerNextButton,
            showExpressiveMiniPlayerPlaylistButton = settings.showExpressiveMiniPlayerPlaylistButton,
            showExpressiveMiniPlayerSubscribeButton = settings.showExpressiveMiniPlayerSubscribeButton,
            showExpressiveMiniPlayerLikeButton = settings.showExpressiveMiniPlayerLikeButton,
            showExpressiveMiniPlayerProgress = settings.showExpressiveMiniPlayerProgress,
            showMiniPlayerPlaylistButton = settings.showMiniPlayerPlaylistButton,
            showMiniPlayerLikeButton = settings.showMiniPlayerLikeButton,
            showMiniPlayerSubscribeButton = settings.showMiniPlayerSubscribeButton,
        )

    fun apply(
        profile: DisplayProfile,
        settings: Settings = Settings.shared,
    ) {
        val snapshot = profile.snapshot
        snapshot.themeMode?.let { name ->
            ThemeMode.entries.firstOrNull { it.name == name }?.let { settings.themeMode = it }
        }
        snapshot.autoPureBlack?.let { settings.autoPureBlack = it }
        snapshot.materialYouEnabled?.let { settings.materialYouEnabled = it }
        snapshot.dynamicTheme?.let { settings.dynamicTheme = it }
        snapshot.selectedThemeColor?.let { settings.selectedThemeColor = it }
        snapshot.themePaletteStyle?.let { name ->
            ThemePaletteStyle.entries.firstOrNull { it.name == name }?.let { settings.themePaletteStyle = it }
        }
        snapshot.appFont?.let { name ->
            FontOption.entries.firstOrNull { it.name == name }?.let { settings.appFont = it }
        }
        snapshot.multilineSongTitles?.let { settings.multilineSongTitles = it }
        snapshot.densityScaleFactor?.let { settings.densityScaleFactor = it }
        snapshot.enableLandscapeScaling?.let { settings.enableLandscapeScaling = it }
        snapshot.androidRefreshRateMode?.let { name ->
            AndroidRefreshRateMode.entries.firstOrNull { it.name == name }?.let { settings.androidRefreshRateMode = it }
        }
        snapshot.libraryGridColumns?.let { settings.libraryGridColumns = it }
        snapshot.appLayout?.let { name ->
            AppLayout.entries.firstOrNull { it.name == name }?.let { settings.appLayout = it }
        }
        snapshot.slimNavBar?.let { settings.slimNavBar = it }
        snapshot.floatingNavBar?.let { settings.floatingNavBar = it }
        snapshot.floatingTopBar?.let { settings.floatingTopBar = it }
        snapshot.forceBottomNavBar?.let { settings.forceBottomNavBar = it }
        snapshot.floatingSearch?.let { settings.floatingSearch = it }
        snapshot.playerType?.let { name ->
            PlayerType.entries.firstOrNull { it.name == name }?.let { settings.playerType = it }
        }
        snapshot.playerThumbnailStyle?.let { name ->
            PlayerThumbnailStyle.entries.firstOrNull { it.name == name }?.let { settings.playerThumbnailStyle = it }
        }
        snapshot.playerBackgroundStyle?.let { name ->
            PlayerBackgroundStyle.entries.firstOrNull { it.name == name }?.let { settings.playerBackgroundStyle = it }
        }
        snapshot.sliderStyle?.let { name ->
            SliderStyle.entries.firstOrNull { it.name == name }?.let { settings.sliderStyle = it }
        }
        snapshot.sliderTrackThicknessDp?.let { settings.sliderTrackThicknessDp = it.coerceIn(2f, 10f) }
        snapshot.useRoundedRectPlayButton?.let { settings.useRoundedRectPlayButton = it }
        snapshot.playerActionsAtBottom?.let { settings.playerActionsAtBottom = it }
        snapshot.monochromePlayerControls?.let { settings.monochromePlayerControls = it }
        snapshot.immersivePlayer?.let { settings.immersivePlayer = it }
        snapshot.showPlayerCollapseButton?.let { settings.showPlayerCollapseButton = it }
        snapshot.showPlayerCastButton?.let { settings.showPlayerCastButton = it }
        snapshot.showPlayerVideoButton?.let { settings.showPlayerVideoButton = it }
        snapshot.cropAlbumArt?.let { settings.cropAlbumArt = it }
        snapshot.swapPlayerControls?.let { settings.swapPlayerControls = it }
        snapshot.miniPlayerType?.let { name ->
            MiniPlayerType.entries.firstOrNull { it.name == name }?.let { settings.miniPlayerType = it }
        }
        snapshot.miniPlayerBackgroundStyle?.let { settings.miniPlayerBackgroundStyle = it }
        snapshot.expressiveMiniPlayerArtworkPlayback?.let { settings.expressiveMiniPlayerArtworkPlayback = it }
        snapshot.expressiveMiniPlayerCookieArtwork?.let { settings.expressiveMiniPlayerCookieArtwork = it }
        snapshot.expressiveMiniPlayerShapeMotion?.let { settings.expressiveMiniPlayerShapeMotion = it }
        snapshot.showExpressiveMiniPlayerPreviousButton?.let { settings.showExpressiveMiniPlayerPreviousButton = it }
        snapshot.showExpressiveMiniPlayerPlayPauseButton?.let { settings.showExpressiveMiniPlayerPlayPauseButton = it }
        snapshot.showExpressiveMiniPlayerNextButton?.let { settings.showExpressiveMiniPlayerNextButton = it }
        snapshot.showExpressiveMiniPlayerPlaylistButton?.let { settings.showExpressiveMiniPlayerPlaylistButton = it }
        snapshot.showExpressiveMiniPlayerSubscribeButton?.let { settings.showExpressiveMiniPlayerSubscribeButton = it }
        snapshot.showExpressiveMiniPlayerLikeButton?.let { settings.showExpressiveMiniPlayerLikeButton = it }
        snapshot.showExpressiveMiniPlayerProgress?.let { settings.showExpressiveMiniPlayerProgress = it }
        snapshot.showMiniPlayerPlaylistButton?.let { settings.showMiniPlayerPlaylistButton = it }
        snapshot.showMiniPlayerLikeButton?.let { settings.showMiniPlayerLikeButton = it }
        snapshot.showMiniPlayerSubscribeButton?.let { settings.showMiniPlayerSubscribeButton = it }
        settings.activeDisplayProfileId = profile.id
    }

    fun saveCurrent(
        name: String,
        settings: Settings = Settings.shared,
    ): DisplayProfile {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty())
        val profile =
            DisplayProfile(
                id = "display_${Uuid.random()}",
                name = trimmed,
                snapshot = captureCurrent(settings),
                updatedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
            )
        val updated = listOf(profile) + profiles(settings)
        persist(updated, settings)
        settings.activeDisplayProfileId = profile.id
        return profile
    }

    fun overwrite(
        id: String,
        settings: Settings = Settings.shared,
    ): DisplayProfile? {
        val current = profiles(settings)
        val existing = current.firstOrNull { it.id == id } ?: return null
        val updatedProfile =
            existing.copy(
                snapshot = captureCurrent(settings),
                updatedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
            )
        persist(current.map { if (it.id == id) updatedProfile else it }, settings)
        settings.activeDisplayProfileId = id
        return updatedProfile
    }

    fun rename(
        id: String,
        newName: String,
        settings: Settings = Settings.shared,
    ): DisplayProfile? {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return null
        val current = profiles(settings)
        val existing = current.firstOrNull { it.id == id } ?: return null
        val updatedProfile =
            existing.copy(
                name = trimmed,
                updatedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
            )
        persist(current.map { if (it.id == id) updatedProfile else it }, settings)
        return updatedProfile
    }

    fun delete(
        id: String,
        settings: Settings = Settings.shared,
    ) {
        val remaining = profiles(settings).filterNot { it.id == id }
        persist(remaining, settings)
        if (settings.activeDisplayProfileId == id) {
            settings.activeDisplayProfileId = ""
        }
    }

    fun isModified(
        profile: DisplayProfile,
        settings: Settings = Settings.shared,
    ): Boolean {
        val saved = profile.snapshot
        val current = captureCurrent(settings)
        return (saved.themeMode != null && saved.themeMode != current.themeMode) ||
            (saved.autoPureBlack != null && saved.autoPureBlack != current.autoPureBlack) ||
            (saved.materialYouEnabled != null && saved.materialYouEnabled != current.materialYouEnabled) ||
            (saved.dynamicTheme != null && saved.dynamicTheme != current.dynamicTheme) ||
            (saved.selectedThemeColor != null && saved.selectedThemeColor != current.selectedThemeColor) ||
            (saved.themePaletteStyle != null && saved.themePaletteStyle != current.themePaletteStyle) ||
            (saved.appFont != null && saved.appFont != current.appFont) ||
            (saved.multilineSongTitles != null && saved.multilineSongTitles != current.multilineSongTitles) ||
            (saved.densityScaleFactor != null && saved.densityScaleFactor != current.densityScaleFactor) ||
            (saved.enableLandscapeScaling != null && saved.enableLandscapeScaling != current.enableLandscapeScaling) ||
            (saved.androidRefreshRateMode != null && saved.androidRefreshRateMode != current.androidRefreshRateMode) ||
            (saved.libraryGridColumns != null && saved.libraryGridColumns != current.libraryGridColumns) ||
            (saved.appLayout != null && saved.appLayout != current.appLayout) ||
            (saved.slimNavBar != null && saved.slimNavBar != current.slimNavBar) ||
            (saved.floatingNavBar != null && saved.floatingNavBar != current.floatingNavBar) ||
            (saved.floatingTopBar != null && saved.floatingTopBar != current.floatingTopBar) ||
            (saved.forceBottomNavBar != null && saved.forceBottomNavBar != current.forceBottomNavBar) ||
            (saved.floatingSearch != null && saved.floatingSearch != current.floatingSearch) ||
            (saved.playerType != null && saved.playerType != current.playerType) ||
            (saved.playerThumbnailStyle != null && saved.playerThumbnailStyle != current.playerThumbnailStyle) ||
            (saved.playerBackgroundStyle != null && saved.playerBackgroundStyle != current.playerBackgroundStyle) ||
            (saved.sliderStyle != null && saved.sliderStyle != current.sliderStyle) ||
            (saved.sliderTrackThicknessDp != null && saved.sliderTrackThicknessDp != current.sliderTrackThicknessDp) ||
            (saved.useRoundedRectPlayButton != null && saved.useRoundedRectPlayButton != current.useRoundedRectPlayButton) ||
            (saved.playerActionsAtBottom != null && saved.playerActionsAtBottom != current.playerActionsAtBottom) ||
            (saved.monochromePlayerControls != null && saved.monochromePlayerControls != current.monochromePlayerControls) ||
            (saved.immersivePlayer != null && saved.immersivePlayer != current.immersivePlayer) ||
            (saved.showPlayerCollapseButton != null && saved.showPlayerCollapseButton != current.showPlayerCollapseButton) ||
            (saved.showPlayerCastButton != null && saved.showPlayerCastButton != current.showPlayerCastButton) ||
            (saved.showPlayerVideoButton != null && saved.showPlayerVideoButton != current.showPlayerVideoButton) ||
            (saved.cropAlbumArt != null && saved.cropAlbumArt != current.cropAlbumArt) ||
            (saved.swapPlayerControls != null && saved.swapPlayerControls != current.swapPlayerControls) ||
            (saved.miniPlayerType != null && saved.miniPlayerType != current.miniPlayerType) ||
            (saved.miniPlayerBackgroundStyle != null && saved.miniPlayerBackgroundStyle != current.miniPlayerBackgroundStyle) ||
            (
                saved.expressiveMiniPlayerArtworkPlayback != null &&
                    saved.expressiveMiniPlayerArtworkPlayback != current.expressiveMiniPlayerArtworkPlayback
            ) ||
            (
                saved.expressiveMiniPlayerCookieArtwork != null &&
                    saved.expressiveMiniPlayerCookieArtwork != current.expressiveMiniPlayerCookieArtwork
            ) ||
            (
                saved.expressiveMiniPlayerShapeMotion != null &&
                    saved.expressiveMiniPlayerShapeMotion != current.expressiveMiniPlayerShapeMotion
            ) ||
            (
                saved.showExpressiveMiniPlayerPreviousButton != null &&
                    saved.showExpressiveMiniPlayerPreviousButton != current.showExpressiveMiniPlayerPreviousButton
            ) ||
            (
                saved.showExpressiveMiniPlayerPlayPauseButton != null &&
                    saved.showExpressiveMiniPlayerPlayPauseButton != current.showExpressiveMiniPlayerPlayPauseButton
            ) ||
            (
                saved.showExpressiveMiniPlayerNextButton != null &&
                    saved.showExpressiveMiniPlayerNextButton != current.showExpressiveMiniPlayerNextButton
            ) ||
            (
                saved.showExpressiveMiniPlayerPlaylistButton != null &&
                    saved.showExpressiveMiniPlayerPlaylistButton != current.showExpressiveMiniPlayerPlaylistButton
            ) ||
            (
                saved.showExpressiveMiniPlayerSubscribeButton != null &&
                    saved.showExpressiveMiniPlayerSubscribeButton != current.showExpressiveMiniPlayerSubscribeButton
            ) ||
            (
                saved.showExpressiveMiniPlayerLikeButton != null &&
                    saved.showExpressiveMiniPlayerLikeButton != current.showExpressiveMiniPlayerLikeButton
            ) ||
            (
                saved.showExpressiveMiniPlayerProgress != null &&
                    saved.showExpressiveMiniPlayerProgress != current.showExpressiveMiniPlayerProgress
            ) ||
            (saved.showMiniPlayerPlaylistButton != null && saved.showMiniPlayerPlaylistButton != current.showMiniPlayerPlaylistButton) ||
            (saved.showMiniPlayerLikeButton != null && saved.showMiniPlayerLikeButton != current.showMiniPlayerLikeButton) ||
            (saved.showMiniPlayerSubscribeButton != null && saved.showMiniPlayerSubscribeButton != current.showMiniPlayerSubscribeButton)
    }

    internal fun encode(profiles: List<DisplayProfile>): String = json.encodeToString(profiles)

    internal fun decode(raw: String): List<DisplayProfile> {
        cache.let { (cachedRaw, cachedProfiles) -> if (cachedRaw == raw) return cachedProfiles }
        val decoded =
            if (raw.isBlank()) {
                emptyList()
            } else {
                runCatching { json.decodeFromString<List<DisplayProfile>>(raw) }.getOrDefault(emptyList())
            }
        cache = raw to decoded
        return decoded
    }

    private fun persist(
        profiles: List<DisplayProfile>,
        settings: Settings,
    ) {
        settings.displayProfilesJson = encode(profiles.sortedByDescending { it.updatedAtEpochMs })
    }
}
