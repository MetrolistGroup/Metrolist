/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.settings

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.uuid.Uuid

@Serializable
data class DisplayProfileSnapshot(
    val themeMode: String? = null,
    val autoPureBlack: Boolean? = null,
    val materialYouEnabled: Boolean? = null,
    val dynamicTheme: Boolean? = null,
    val matugenTheme: Boolean? = null,
    val selectedThemeColor: Long? = null,
    val themePaletteStyle: String? = null,
    val appFont: String? = null,
    val androidActiveFontId: String? = null,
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
    private const val CUSTOM_ANDROID_FONT_ID = "CUSTOM"
    private const val SYSTEM_ANDROID_FONT_ID = "SYSTEM"
    private const val GOOGLE_SANS_ANDROID_FONT_ID = "google_sans"

    data class ApplyResult(
        val unavailableAndroidFontId: String? = null,
    )

    @Volatile var androidFontRestoreHandler: ((fontId: String, settings: Settings) -> Boolean)? = null

    @Volatile var appFontAvailabilityCheck: ((FontOption) -> Boolean)? = null

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    private sealed interface CatalogEntry {
        data class Valid(
            val profile: DisplayProfile,
            val raw: JsonObject,
        ) : CatalogEntry

        data class Raw(
            val element: JsonElement,
        ) : CatalogEntry
    }

    private sealed interface DecodeResult {
        data class Ok(
            val entries: List<CatalogEntry>,
        ) : DecodeResult

        data object Failed : DecodeResult
    }

    @Serializable
    private data class FallbackValue(
        val profileId: String,
        val saved: String,
        val retained: String,
    )

    @Serializable
    private data class PersistedFontFallbacks(
        val appFont: FallbackValue? = null,
        val androidFont: FallbackValue? = null,
    )

    private val writeLock = SynchronizedObject()

    @Volatile private var cache: Pair<String, DecodeResult> = "" to DecodeResult.Ok(emptyList())

    val profiles: List<DisplayProfile>
        get() = profiles(Settings.shared)

    fun profiles(settings: Settings): List<DisplayProfile> = decode(settings.displayProfilesJson)

    fun isCatalogUnreadable(settings: Settings = Settings.shared): Boolean =
        decodeCatalog(settings.displayProfilesJson) is DecodeResult.Failed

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
            matugenTheme = settings.matugenTheme,
            selectedThemeColor = settings.selectedThemeColor,
            themePaletteStyle = settings.themePaletteStyle.name,
            appFont = settings.appFont.name,
            androidActiveFontId = effectiveAndroidFontId(settings).takeUnless { it == CUSTOM_ANDROID_FONT_ID },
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
    ): ApplyResult {
        val snapshot = profile.snapshot
        var unavailableAndroidFontId: String? = null
        snapshot.themeMode?.let { name ->
            ThemeMode.entries.firstOrNull { it.name == name }?.let { settings.themeMode = it }
        }
        snapshot.autoPureBlack?.let { settings.autoPureBlack = it }
        snapshot.materialYouEnabled?.let { settings.materialYouEnabled = it }
        snapshot.dynamicTheme?.let { settings.dynamicTheme = it }
        snapshot.matugenTheme?.let { settings.matugenTheme = it }
        snapshot.selectedThemeColor?.let { settings.selectedThemeColor = it }
        snapshot.themePaletteStyle?.let { name ->
            ThemePaletteStyle.entries.firstOrNull { it.name == name }?.let { settings.themePaletteStyle = it }
        }
        val previousAppFont = settings.appFont
        val requestedAppFont =
            snapshot.appFont?.let { name -> FontOption.entries.firstOrNull { it.name == name } }
        val availabilityCheck = appFontAvailabilityCheck
        val appFontAvailable =
            requestedAppFont == null ||
                requestedAppFont == FontOption.SYSTEM ||
                availabilityCheck == null ||
                availabilityCheck(requestedAppFont)
        var nextAppFont = if (appFontAvailable) requestedAppFont ?: previousAppFont else previousAppFont
        var skippedAppFontName: String? = null
        var skippedAndroidFontId: String? = null
        if (!appFontAvailable) {
            unavailableAndroidFontId = requestedAppFont.name
            skippedAppFontName = requestedAppFont.name
        }
        snapshot.androidActiveFontId?.takeUnless { it == CUSTOM_ANDROID_FONT_ID }?.let { fontId ->
            val effectiveFontId = normalizedAndroidFontId(fontId, requestedAppFont)
            val handler = androidFontRestoreHandler
            when {
                (effectiveFontId.isEmpty() || effectiveFontId == SYSTEM_ANDROID_FONT_ID) && !appFontAvailable -> {
                    skippedAndroidFontId = fontId
                }
                effectiveFontId.isEmpty() -> {
                    settings.androidActiveFontId = effectiveFontId
                }
                effectiveFontId == SYSTEM_ANDROID_FONT_ID -> {
                    if (handler != null) {
                        handler(SYSTEM_ANDROID_FONT_ID, settings)
                    } else {
                        settings.androidActiveFontId = SYSTEM_ANDROID_FONT_ID
                    }
                }
                handler == null && availabilityCheck != null -> {
                    if (requestedAppFont != null && requestedAppFont != FontOption.SYSTEM && appFontAvailable) {
                        skippedAndroidFontId = fontId
                    } else {
                        unavailableAndroidFontId = effectiveFontId
                        nextAppFont = previousAppFont
                        skippedAppFontName = requestedAppFont?.name
                        skippedAndroidFontId = fontId
                    }
                }
                handler == null -> {
                    settings.androidActiveFontId = effectiveFontId
                }
                !handler(effectiveFontId, settings) -> {
                    unavailableAndroidFontId = effectiveFontId
                    nextAppFont = previousAppFont
                    skippedAppFontName = requestedAppFont?.name
                    skippedAndroidFontId = fontId
                }
            }
        }
        if (nextAppFont != settings.appFont) {
            settings.appFont = nextAppFont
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
        val appFontFallback =
            skippedAppFontName
                ?.takeIf { it != nextAppFont.name }
                ?.let { savedFontName ->
                    FallbackValue(
                        profileId = profile.id,
                        saved = savedFontName,
                        retained = nextAppFont.name,
                    )
                }
        val currentEffectiveAndroidFontId = effectiveAndroidFontId(settings)
        val androidFontFallback =
            skippedAndroidFontId
                ?.takeIf { it != currentEffectiveAndroidFontId }
                ?.let { savedFontId ->
                    FallbackValue(
                        profileId = profile.id,
                        saved = savedFontId,
                        retained = currentEffectiveAndroidFontId,
                    )
                }
        saveFallbacks(settings, PersistedFontFallbacks(appFont = appFontFallback, androidFont = androidFontFallback))
        settings.activeDisplayProfileId = profile.id
        return ApplyResult(unavailableAndroidFontId = unavailableAndroidFontId)
    }

    fun saveCurrent(
        name: String,
        settings: Settings = Settings.shared,
    ): DisplayProfile? {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty())
        val profile =
            DisplayProfile(
                id = "display_${Uuid.random()}",
                name = trimmed,
                snapshot = captureCurrent(settings),
                updatedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
            )
        val saved =
            synchronized(writeLock) {
                val catalog = decodeCatalog(settings.displayProfilesJson) as? DecodeResult.Ok ?: return@synchronized false
                val raw = json.encodeToJsonElement(DisplayProfile.serializer(), profile).jsonObject
                persistEntries(listOf(CatalogEntry.Valid(profile, raw)) + catalog.entries, settings)
                saveFallbacks(settings, PersistedFontFallbacks())
                settings.activeDisplayProfileId = profile.id
                true
            }
        return if (saved) profile else null
    }

    fun overwrite(
        id: String,
        settings: Settings = Settings.shared,
    ): DisplayProfile? =
        synchronized(writeLock) {
            val catalog = decodeCatalog(settings.displayProfilesJson) as? DecodeResult.Ok ?: return@synchronized null
            val existing =
                catalog.entries
                    .filterIsInstance<CatalogEntry.Valid>()
                    .firstOrNull { it.profile.id == id }
                    ?: return@synchronized null
            val appFallback = currentAppFontFallback(existing.profile, settings)
            val androidFallback = currentAndroidFontFallback(existing.profile, settings)
            val captured = captureCurrent(settings)
            val snapshot =
                captured.copy(
                    appFont = appFallback?.saved ?: captured.appFont,
                    androidActiveFontId = androidFallback?.saved ?: captured.androidActiveFontId,
                )
            val now = Clock.System.now().toEpochMilliseconds()
            val updatedProfile = existing.profile.copy(snapshot = snapshot, updatedAtEpochMs = now)
            val newSnapshotObj = json.encodeToJsonElement(DisplayProfileSnapshot.serializer(), snapshot).jsonObject
            val existingSnapshotObj = existing.raw["snapshot"] as? JsonObject
            val mergedSnapshot =
                buildJsonObject {
                    existingSnapshotObj?.forEach { (k, v) -> put(k, v) }
                    newSnapshotObj.forEach { (k, v) -> put(k, v) }
                }
            val updatedRaw =
                buildJsonObject {
                    existing.raw.forEach { (k, v) -> put(k, v) }
                    put("snapshot", mergedSnapshot)
                    put("updatedAtEpochMs", JsonPrimitive(now))
                }
            persistEntries(
                catalog.entries.map {
                    if (it is CatalogEntry.Valid && it.profile.id == id) {
                        CatalogEntry.Valid(updatedProfile, updatedRaw)
                    } else {
                        it
                    }
                },
                settings,
            )
            val currentFallbacks = loadFallbacks(settings)
            saveFallbacks(
                settings,
                PersistedFontFallbacks(
                    appFont = currentFallbacks.appFont?.takeIf { it.profileId == id },
                    androidFont = currentFallbacks.androidFont?.takeIf { it.profileId == id },
                ),
            )
            settings.activeDisplayProfileId = id
            updatedProfile
        }

    fun rename(
        id: String,
        newName: String,
        settings: Settings = Settings.shared,
    ): DisplayProfile? {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return null
        return synchronized(writeLock) {
            val catalog = decodeCatalog(settings.displayProfilesJson) as? DecodeResult.Ok ?: return@synchronized null
            val existing =
                catalog.entries
                    .filterIsInstance<CatalogEntry.Valid>()
                    .firstOrNull { it.profile.id == id }
                    ?: return@synchronized null
            val now = Clock.System.now().toEpochMilliseconds()
            val updatedProfile = existing.profile.copy(name = trimmed, updatedAtEpochMs = now)
            val updatedRaw =
                buildJsonObject {
                    existing.raw.forEach { (k, v) -> put(k, v) }
                    put("name", JsonPrimitive(trimmed))
                    put("updatedAtEpochMs", JsonPrimitive(now))
                }
            persistEntries(
                catalog.entries.map {
                    if (it is CatalogEntry.Valid && it.profile.id == id) {
                        CatalogEntry.Valid(updatedProfile, updatedRaw)
                    } else {
                        it
                    }
                },
                settings,
            )
            updatedProfile
        }
    }

    fun delete(
        id: String,
        settings: Settings = Settings.shared,
    ) {
        synchronized(writeLock) {
            val catalog = decodeCatalog(settings.displayProfilesJson) as? DecodeResult.Ok ?: return@synchronized
            val remaining = catalog.entries.filterNot { it is CatalogEntry.Valid && it.profile.id == id }
            persistEntries(remaining, settings)
            val currentFallbacks = loadFallbacks(settings)
            saveFallbacks(
                settings,
                PersistedFontFallbacks(
                    appFont = currentFallbacks.appFont?.takeUnless { it.profileId == id },
                    androidFont = currentFallbacks.androidFont?.takeUnless { it.profileId == id },
                ),
            )
            if (settings.activeDisplayProfileId == id) {
                settings.activeDisplayProfileId = ""
            }
        }
    }

    fun isModified(
        profile: DisplayProfile,
        settings: Settings = Settings.shared,
    ): Boolean {
        val saved = profile.snapshot
        val current = captureCurrent(settings)
        val savedAppFont = saved.appFont?.let { name -> FontOption.entries.firstOrNull { it.name == name } }
        val savedAndroidFontId =
            saved.androidActiveFontId
                ?.takeUnless { it == CUSTOM_ANDROID_FONT_ID }
                ?.let { normalizedAndroidFontId(it, savedAppFont) }
        val appFontFallbackActive = currentAppFontFallback(profile, settings) != null
        val androidFontFallbackActive = currentAndroidFontFallback(profile, settings) != null
        return enumDiffers(saved.themeMode, current.themeMode, ThemeMode.entries) ||
            (saved.autoPureBlack != null && saved.autoPureBlack != current.autoPureBlack) ||
            (saved.materialYouEnabled != null && saved.materialYouEnabled != current.materialYouEnabled) ||
            (saved.dynamicTheme != null && saved.dynamicTheme != current.dynamicTheme) ||
            (saved.matugenTheme != null && saved.matugenTheme != current.matugenTheme) ||
            (saved.selectedThemeColor != null && saved.selectedThemeColor != current.selectedThemeColor) ||
            enumDiffers(saved.themePaletteStyle, current.themePaletteStyle, ThemePaletteStyle.entries) ||
            (!appFontFallbackActive && enumDiffers(saved.appFont, current.appFont, FontOption.entries)) ||
            (
                !androidFontFallbackActive &&
                    savedAndroidFontId != null &&
                    savedAndroidFontId != current.androidActiveFontId
            ) ||
            (saved.multilineSongTitles != null && saved.multilineSongTitles != current.multilineSongTitles) ||
            (saved.densityScaleFactor != null && saved.densityScaleFactor != current.densityScaleFactor) ||
            (saved.enableLandscapeScaling != null && saved.enableLandscapeScaling != current.enableLandscapeScaling) ||
            enumDiffers(saved.androidRefreshRateMode, current.androidRefreshRateMode, AndroidRefreshRateMode.entries) ||
            (
                saved.libraryGridColumns != null &&
                    saved.libraryGridColumns.coerceIn(LibraryGridColumnsRange) != current.libraryGridColumns
            ) ||
            enumDiffers(saved.appLayout, current.appLayout, AppLayout.entries) ||
            (saved.slimNavBar != null && saved.slimNavBar != current.slimNavBar) ||
            (saved.floatingNavBar != null && saved.floatingNavBar != current.floatingNavBar) ||
            (saved.floatingTopBar != null && saved.floatingTopBar != current.floatingTopBar) ||
            (saved.forceBottomNavBar != null && saved.forceBottomNavBar != current.forceBottomNavBar) ||
            (saved.floatingSearch != null && saved.floatingSearch != current.floatingSearch) ||
            enumDiffers(saved.playerType, current.playerType, PlayerType.entries) ||
            enumDiffers(saved.playerThumbnailStyle, current.playerThumbnailStyle, PlayerThumbnailStyle.entries) ||
            enumDiffers(saved.playerBackgroundStyle, current.playerBackgroundStyle, PlayerBackgroundStyle.entries) ||
            enumDiffers(saved.sliderStyle, current.sliderStyle, SliderStyle.entries) ||
            (
                saved.sliderTrackThicknessDp != null &&
                    saved.sliderTrackThicknessDp.coerceIn(2f, 10f) != current.sliderTrackThicknessDp
            ) ||
            (saved.useRoundedRectPlayButton != null && saved.useRoundedRectPlayButton != current.useRoundedRectPlayButton) ||
            (saved.playerActionsAtBottom != null && saved.playerActionsAtBottom != current.playerActionsAtBottom) ||
            (saved.monochromePlayerControls != null && saved.monochromePlayerControls != current.monochromePlayerControls) ||
            (saved.immersivePlayer != null && saved.immersivePlayer != current.immersivePlayer) ||
            (saved.showPlayerCollapseButton != null && saved.showPlayerCollapseButton != current.showPlayerCollapseButton) ||
            (saved.showPlayerCastButton != null && saved.showPlayerCastButton != current.showPlayerCastButton) ||
            (saved.showPlayerVideoButton != null && saved.showPlayerVideoButton != current.showPlayerVideoButton) ||
            (saved.cropAlbumArt != null && saved.cropAlbumArt != current.cropAlbumArt) ||
            (saved.swapPlayerControls != null && saved.swapPlayerControls != current.swapPlayerControls) ||
            enumDiffers(saved.miniPlayerType, current.miniPlayerType, MiniPlayerType.entries) ||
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

    internal fun decode(raw: String): List<DisplayProfile> =
        (decodeCatalog(raw) as? DecodeResult.Ok)
            ?.entries
            ?.filterIsInstance<CatalogEntry.Valid>()
            ?.map { it.profile }
            .orEmpty()

    private fun decodeCatalog(raw: String): DecodeResult {
        cache.let { (cachedRaw, cachedResult) -> if (cachedRaw == raw) return cachedResult }
        val result =
            if (raw.isBlank()) {
                DecodeResult.Ok(emptyList())
            } else {
                runCatching {
                    val array = json.parseToJsonElement(raw) as? JsonArray ?: return@runCatching DecodeResult.Failed
                    val entries =
                        array.map { element ->
                            val obj = element as? JsonObject ?: return@map CatalogEntry.Raw(element)
                            runCatching {
                                val profile = json.decodeFromJsonElement(DisplayProfile.serializer(), obj)
                                CatalogEntry.Valid(profile, obj)
                            }.getOrElse { CatalogEntry.Raw(element) }
                        }
                    DecodeResult.Ok(entries)
                }.getOrDefault(DecodeResult.Failed)
            }
        cache = raw to result
        return result
    }

    private fun persistEntries(
        entries: List<CatalogEntry>,
        settings: Settings,
    ) {
        val valid = entries.filterIsInstance<CatalogEntry.Valid>().sortedByDescending { it.profile.updatedAtEpochMs }
        val raw = entries.filterIsInstance<CatalogEntry.Raw>()
        settings.displayProfilesJson =
            json.encodeToString(JsonArray.serializer(), JsonArray(valid.map { it.raw } + raw.map { it.element }))
    }

    private fun loadFallbacks(settings: Settings): PersistedFontFallbacks {
        val raw = settings.activeDisplayProfileFontFallbackJson
        if (raw.isBlank()) return PersistedFontFallbacks()
        return runCatching { json.decodeFromString<PersistedFontFallbacks>(raw) }.getOrDefault(PersistedFontFallbacks())
    }

    private fun saveFallbacks(
        settings: Settings,
        fallbacks: PersistedFontFallbacks,
    ) {
        val encoded =
            if (fallbacks.appFont == null && fallbacks.androidFont == null) {
                ""
            } else {
                json.encodeToString(PersistedFontFallbacks.serializer(), fallbacks)
            }
        if (settings.activeDisplayProfileFontFallbackJson != encoded) {
            settings.activeDisplayProfileFontFallbackJson = encoded
        }
    }

    private fun currentAppFontFallback(
        profile: DisplayProfile,
        settings: Settings,
    ): FallbackValue? {
        val fallbacks = loadFallbacks(settings)
        val fallback = fallbacks.appFont ?: return null
        if (settings.activeDisplayProfileId != fallback.profileId || settings.appFont.name != fallback.retained) {
            saveFallbacks(settings, fallbacks.copy(appFont = null))
            return null
        }
        if (fallback.profileId != profile.id || fallback.saved != profile.snapshot.appFont) {
            return null
        }
        return fallback
    }

    private fun currentAndroidFontFallback(
        profile: DisplayProfile,
        settings: Settings,
    ): FallbackValue? {
        val fallbacks = loadFallbacks(settings)
        val fallback = fallbacks.androidFont ?: return null
        if (settings.activeDisplayProfileId != fallback.profileId || effectiveAndroidFontId(settings) != fallback.retained) {
            saveFallbacks(settings, fallbacks.copy(androidFont = null))
            return null
        }
        if (fallback.profileId != profile.id || fallback.saved != profile.snapshot.androidActiveFontId) {
            return null
        }
        return fallback
    }

    private fun effectiveAndroidFontId(settings: Settings): String =
        normalizedAndroidFontId(
            rawFontId = settings.androidActiveFontId,
            appFont = settings.appFont,
            hasCustomAndroidFont = settings.androidCustomFontFile.isNotBlank(),
        )

    private fun normalizedAndroidFontId(
        rawFontId: String,
        appFont: FontOption?,
        hasCustomAndroidFont: Boolean = false,
    ): String =
        rawFontId.ifEmpty {
            when {
                appFont == FontOption.GOOGLE_SANS -> GOOGLE_SANS_ANDROID_FONT_ID
                hasCustomAndroidFont -> CUSTOM_ANDROID_FONT_ID
                appFont == FontOption.SYSTEM || appFont == null -> SYSTEM_ANDROID_FONT_ID
                else -> ""
            }
        }

    private fun <T : Enum<T>> enumDiffers(
        savedName: String?,
        currentName: String?,
        entries: List<T>,
    ): Boolean {
        if (savedName == null) return false
        val saved = entries.firstOrNull { it.name == savedName } ?: return false
        return saved.name != currentName
    }
}
