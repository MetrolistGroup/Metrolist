@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.metrolist.shared.widget

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import coil3.BitmapImage
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.playback.IosPlaybackController
import com.metrolist.shared.playback.MusicPlayer
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.ThemeMode
import com.metrolist.shared.settings.ThemePaletteStyle
import com.metrolist.shared.ui.components.isAutoPlaylistIcon
import com.metrolist.shared.ui.components.libraryCover
import com.metrolist.shared.ui.settings.iosAppResourceEnvironment
import com.metrolist.shared.ui.theme.ThemeColorExtractor
import com.metrolist.shared.ui.theme.pureBlack
import com.metrolist.shared.ui.theme.resolveThemeSeedColor
import com.metrolist.shared.ui.theme.themeColorScheme
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.artworkColors
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.getDrawableResourceBytes
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.impl.use
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSPropertyListImmutable
import platform.Foundation.NSPropertyListSerialization
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_sync
import kotlin.coroutines.resume
import kotlin.uuid.Uuid

private const val APP_GROUP_INFO_KEY = "MetrolistWidgetAppGroupIdentifier"
private const val IMAGE_DIRECTORY = "Widgets"
private const val LOG_TAG = "IosWidgets"

// Read by WidgetLinks in iosApp/MetrolistWidget/WidgetSupport.swift.
private const val RECOGNIZE_TOKEN_KEY = "MetrolistWidgetRecognizeToken"

interface IosWidgetTimelineReloader {
    fun reloadTimelines()
}

/** App group storage shared with the WidgetKit extension in iosApp/MetrolistWidget. */
object IosWidgets {
    // Publish snapshots and prune their artwork in the same order, off the main queue.
    private val storageQueue = dispatch_queue_create("com.metrolist.widgets.storage", null)
    private var reloader: IosWidgetTimelineReloader? = null

    private val group: String? by lazy(::resolveAppGroup)
    private val defaults: NSUserDefaults? by lazy { group?.let { NSUserDefaults(suiteName = it) } }
    private val imageDirectory: String? by lazy {
        val container =
            group
                ?.let { NSFileManager.defaultManager.containerURLForSecurityApplicationGroupIdentifier(it) }
                ?.path ?: return@lazy null
        "$container/$IMAGE_DIRECTORY".takeIf {
            NSFileManager.defaultManager.createDirectoryAtPath(it, withIntermediateDirectories = true, attributes = null, error = null)
        }
    }

    private var labelsJob: Job? = null
    private var layoutsJob: Job? = null
    private val mutableRevision = MutableStateFlow(0)

    /** Changes whenever the widgets read new data. */
    internal val revision = mutableRevision.asStateFlow()

    /** Set before the app's first screen on iOS versions that support the widgets. */
    var previewProvider: IosWidgetPreviewProvider? = null

    fun register(reloader: IosWidgetTimelineReloader) {
        this.reloader = reloader
        // Only the widget can read this, so other apps and web pages cannot start a recording through a link.
        val defaults = defaults ?: return
        if (defaults.stringForKey(RECOGNIZE_TOKEN_KEY) == null) {
            defaults.setObject(Uuid.random().toString(), forKey = RECOGNIZE_TOKEN_KEY)
            reloader.reloadTimelines()
        }
    }

    /** Whether [url] is the recognizer widget's link, as opposed to a metrolist://recognize link from anywhere else. */
    fun isRecognizeLink(url: String): Boolean {
        val token = defaults?.stringForKey(RECOGNIZE_TOKEN_KEY) ?: return false
        return url == "metrolist://recognize?token=$token"
    }

    internal fun bind(
        controller: IosPlaybackController,
        player: MusicPlayer,
        database: MusicDatabase,
        scope: CoroutineScope,
    ) {
        unbind()
        if (defaults == null) return
        labelsJob = IosWidgetLabels.launch(scope)
        layoutsJob = IosWidgetLayouts.launch(scope)
        IosNowPlayingWidget.bind(controller, player, scope)
        IosPlaylistWidget.bind(controller, database, scope)
        IosRecognitionWidget.bind(scope)
    }

    internal fun unbind() {
        labelsJob?.cancel()
        labelsJob = null
        layoutsJob?.cancel()
        layoutsJob = null
        IosNowPlayingWidget.unbind()
        IosPlaylistWidget.unbind()
        IosRecognitionWidget.unbind()
    }

    internal fun write(
        key: String,
        json: String,
    ) {
        dispatch_async(storageQueue) { persist(key, json) }
    }

    internal fun update(
        key: String,
        transform: (String) -> String?,
    ) {
        dispatch_async(storageQueue) {
            defaults?.stringForKey(key)?.let(transform)?.let { persist(key, it) }
        }
    }

    internal fun writeBeforeTermination(
        key: String,
        json: String,
    ) {
        // The app can exit as soon as the termination observer returns.
        dispatch_sync(storageQueue) { persist(key, json) }
    }

    private fun persist(
        key: String,
        json: String,
    ) {
        val defaults = defaults ?: return
        if (defaults.stringForKey(key) == json) return
        defaults.setObject(json, forKey = key)
        mutableRevision.update { it + 1 }
        reloader?.reloadTimelines()
    }

    private suspend fun <T> onStorageQueue(block: () -> T): T =
        suspendCancellableCoroutine { continuation ->
            dispatch_async(storageQueue) {
                if (continuation.isActive) continuation.resume(block())
            }
        }

    /** Check after earlier snapshots have finished pruning their artwork. */
    internal suspend fun storedImage(name: String): String? =
        onStorageQueue {
            val directory = imageDirectory ?: return@onStorageQueue null
            name.takeIf { NSFileManager.defaultManager.fileExistsAtPath("$directory/$it") }
        }

    /** Writes a square JPEG once per [name] and returns the file name the widget reads, or null when it cannot be stored. */
    internal suspend fun storeImage(
        name: String,
        encode: suspend () -> ByteArray?,
    ): String? {
        if (storedImage(name) != null) return name
        val directory = imageDirectory ?: return null
        val path = "$directory/$name"
        val bytes = encode()?.takeIf(ByteArray::isNotEmpty) ?: return null
        val written =
            onStorageQueue {
                bytes.usePinned { NSData.create(it.addressOf(0), bytes.size.toULong()).writeToFile(path, atomically = true) }
            }
        return name.takeIf { written }
    }

    /** Deletes stored images starting with [prefix] that no snapshot references any more. */
    internal fun pruneImages(
        prefix: String,
        keep: Set<String>,
    ) {
        dispatch_async(storageQueue) {
            val directory = imageDirectory ?: return@dispatch_async
            val files = NSFileManager.defaultManager
            files
                .contentsOfDirectoryAtPath(directory, error = null)
                ?.filterIsInstance<String>()
                ?.filter { it.startsWith(prefix) && it !in keep }
                ?.forEach { files.removeItemAtPath("$directory/$it", error = null) }
        }
    }
}

internal fun widgetImageName(
    prefix: String,
    source: String,
    size: Int,
): String = "$prefix${source.hashCode().toUInt().toString(16)}-${source.length}-$size.jpg"

/** Loads [source] as a center-cropped square JPEG; built-in playlist icons use their bundled library covers. */
internal suspend fun widgetImageBytes(
    source: String,
    size: Int,
): ByteArray? =
    try {
        if (source.isAutoPlaylistIcon()) {
            val resource = libraryCover(source) ?: return null
            val encoded = getDrawableResourceBytes(iosAppResourceEnvironment(), resource)
            withContext(Dispatchers.Default) { Image.makeFromEncoded(encoded).use { it.squareJpeg(size) } }
        } else {
            loadWidgetBitmap(source, size)?.let { bitmap ->
                withContext(Dispatchers.Default) { Image.makeFromBitmap(bitmap).use { it.squareJpeg(size) } }
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Logger.w(LOG_TAG, "Widget artwork could not be stored", error)
        null
    }

private suspend fun loadWidgetBitmap(
    source: String,
    size: Int,
): Bitmap? {
    val context = PlatformContext.INSTANCE
    val request =
        ImageRequest
            .Builder(context)
            .data(source)
            .size(size, size)
            .precision(Precision.EXACT)
            .build()
    return ((SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image as? BitmapImage)?.bitmap
}

private fun Image.squareJpeg(size: Int): ByteArray? {
    if (width <= 0 || height <= 0) return null
    val side = minOf(width, height).toFloat()
    val source = Rect.makeXYWH((width - side) / 2f, (height - side) / 2f, side, side)
    return Surface.makeRasterN32Premul(size, size).use { surface ->
        surface.canvas.drawImageRect(this, source, Rect.makeWH(size.toFloat(), size.toFloat()), SamplingMode.MITCHELL, null, true)
        surface.makeImageSnapshot().use { snapshot ->
            snapshot.encodeToData(EncodedImageFormat.JPEG, 90)?.use { it.bytes }
        }
    }
}

/** The same seed the app themes itself with when song artwork colors are on. */
internal suspend fun widgetArtworkSeed(url: String): Color? =
    try {
        val context = PlatformContext.INSTANCE
        val request =
            ImageRequest
                .Builder(context)
                .artworkColors(url)
                .build()
        val bitmap = ((SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image as? BitmapImage)?.bitmap
        bitmap?.let { withContext(Dispatchers.Default) { ThemeColorExtractor().extractSeedColor(it) } }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        null
    }

internal data class WidgetThemeSettings(
    val themeMode: ThemeMode,
    val autoPureBlack: Boolean,
    val materialYouEnabled: Boolean,
    val dynamicTheme: Boolean,
    val selectedThemeColor: Long,
    val paletteStyle: ThemePaletteStyle,
    val contrast: Float,
) {
    val usesArtworkColors: Boolean get() = materialYouEnabled && dynamicTheme
}

internal fun currentWidgetThemeSettings(): WidgetThemeSettings {
    val settings = Settings.shared
    return WidgetThemeSettings(
        themeMode = settings.themeMode,
        autoPureBlack = settings.autoPureBlack,
        materialYouEnabled = settings.materialYouEnabled,
        dynamicTheme = settings.dynamicTheme,
        selectedThemeColor = settings.selectedThemeColor,
        paletteStyle = settings.themePaletteStyle,
        contrast = settings.contrastLevel,
    )
}

internal fun widgetThemeSettings(): Flow<WidgetThemeSettings> = snapshotFlow(::currentWidgetThemeSettings).distinctUntilChanged()

// Decoded by WidgetPalette in iosApp/MetrolistWidget/WidgetSupport.swift. Colors are 0xAARRGGBB.
@Serializable
internal data class WidgetColors(
    val primary: Long,
    val onPrimary: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val tertiaryContainer: Long,
    val onTertiaryContainer: Long,
    val surface: Long,
    val surfaceContainerHighest: Long,
    val onSurface: Long,
    val onSurfaceVariant: Long,
    val error: Long? = null,
)

@Serializable
internal data class WidgetPalette(
    val light: WidgetColors,
    val dark: WidgetColors,
)

/** Light and dark palettes matching the app theme; [artworkSeed] applies only when song artwork colors are on. */
internal fun widgetPalette(
    theme: WidgetThemeSettings,
    artworkSeed: Color?,
): WidgetPalette {
    val effectiveArtworkSeed = artworkSeed.takeIf { theme.usesArtworkColors }
    val seed =
        resolveThemeSeedColor(
            materialYouEnabled = theme.materialYouEnabled,
            songArtworkColorsEnabled = theme.dynamicTheme,
            selectedThemeColor = theme.selectedThemeColor,
            artworkSeedColor = effectiveArtworkSeed,
        )

    fun colors(isDark: Boolean): WidgetColors {
        val scheme =
            themeColorScheme(seed, isDark, theme.paletteStyle, theme.contrast.toDouble(), seedFromArtwork = effectiveArtworkSeed != null)
        val pureBlack =
            isDark && (theme.themeMode == ThemeMode.PURE_BLACK || (theme.themeMode == ThemeMode.AUTO && theme.autoPureBlack))
        return (if (pureBlack) scheme.pureBlack() else scheme).toWidgetColors()
    }

    return when (theme.themeMode) {
        ThemeMode.LIGHT -> colors(isDark = false).let { WidgetPalette(it, it) }
        ThemeMode.DARK, ThemeMode.PURE_BLACK -> colors(isDark = true).let { WidgetPalette(it, it) }
        ThemeMode.AUTO -> WidgetPalette(colors(isDark = false), colors(isDark = true))
    }
}

private fun ColorScheme.toWidgetColors(): WidgetColors =
    WidgetColors(
        primary = primary.argb(),
        onPrimary = onPrimary.argb(),
        primaryContainer = primaryContainer.argb(),
        onPrimaryContainer = onPrimaryContainer.argb(),
        secondaryContainer = secondaryContainer.argb(),
        onSecondaryContainer = onSecondaryContainer.argb(),
        tertiaryContainer = tertiaryContainer.argb(),
        onTertiaryContainer = onTertiaryContainer.argb(),
        surface = surfaceContainer.argb(),
        surfaceContainerHighest = surfaceContainerHighest.argb(),
        onSurface = onSurface.argb(),
        onSurfaceVariant = onSurfaceVariant.argb(),
        error = error.argb(),
    )

private fun Color.argb(): Long = toArgb().toLong() and 0xFFFFFFFFL

// SideStore registers the app group under the signing team, as group.com.metrolist.MetrolistApp.TEAMID, and only the
// embedded provisioning profile names it. WidgetStore in iosApp/MetrolistWidget/WidgetSupport.swift resolves it the same way.
private fun resolveAppGroup(): String? {
    val configured =
        (NSBundle.mainBundle.objectForInfoDictionaryKey(APP_GROUP_INFO_KEY) as? String)?.takeIf(String::isNotBlank) ?: return null
    val provisioned = provisionedAppGroups()
    return (provisioned.filter { it.startsWith(configured, ignoreCase = true) } + configured + provisioned)
        .firstOrNull { NSFileManager.defaultManager.containerURLForSecurityApplicationGroupIdentifier(it) != null }
        ?: configured
}

private fun provisionedAppGroups(): List<String> {
    val path = NSBundle.mainBundle.pathForResource("embedded", ofType = "mobileprovision") ?: return emptyList()
    val data = NSData.dataWithContentsOfFile(path) ?: return emptyList()
    val bytes = data.bytes?.readBytes(data.length.toInt()) ?: return emptyList()
    // The profile is a CMS envelope around an XML property list.
    val text = bytes.decodeToString()
    val start = text.indexOf("<?xml").takeIf { it >= 0 } ?: return emptyList()
    val end = text.indexOf("</plist>", start).takeIf { it >= 0 } ?: return emptyList()
    val xml = text.substring(start, end + "</plist>".length).encodeToByteArray()
    val plist = xml.usePinned { NSData.create(it.addressOf(0), xml.size.toULong()) }
    val profile = NSPropertyListSerialization.propertyListWithData(plist, NSPropertyListImmutable, null, null) as? Map<*, *>
    val entitlements = profile?.get("Entitlements") as? Map<*, *>
    return (entitlements?.get("com.apple.security.application-groups") as? List<*>)?.filterIsInstance<String>().orEmpty()
}
