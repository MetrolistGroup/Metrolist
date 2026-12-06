package com.metrolist.android.car

import android.content.ComponentName
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.media.MediaPlaybackManager
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridSection
import androidx.car.app.model.Header
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.Section
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.core.os.bundleOf
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.coroutineScope
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.SessionToken
import com.metrolist.android.R
import com.metrolist.android.playback.AutomotiveMediaIds
import com.metrolist.android.playback.MediaArtworkProvider
import com.metrolist.android.playback.MusicService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import timber.log.Timber

// Android Auto rejects templates once the screen stack is deeper than five.
private const val MAX_SCREEN_DEPTH = 5
private const val PAGE_SIZE = 100

// Root folders whose contents are shown inline as grids on the car home screen.
private val INLINE_ROOT_FOLDERS = listOf(AutomotiveMediaIds.PINNED_PLAYLISTS, AutomotiveMediaIds.HOME)

internal fun ScreenManager.pushWithinLimit(screen: Screen) {
    if (stackSize >= MAX_SCREEN_DEPTH) pop()
    push(screen)
}

// Browses and plays through MusicService's media library so queues, filters and settings match the media browser.
internal class CarMediaConnection(
    private val carContext: CarContext,
    lifecycle: Lifecycle,
) {
    private val browser =
        MediaBrowser
            .Builder(carContext, SessionToken(carContext, ComponentName(carContext, MusicService::class.java)))
            .buildAsync()
    private val hostPackage = carContext.hostInfo?.packageName

    init {
        // The host loads artwork URIs from MediaArtworkProvider, which only serves connected media clients.
        hostPackage?.let { MediaArtworkProvider.allowedPackages += it }
        lifecycle.coroutineScope.launch {
            MusicService.compatSessionToken.filterNotNull().collect { token ->
                carContext.getCarService(MediaPlaybackManager::class.java).registerMediaPlaybackToken(token)
            }
        }
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    MediaBrowser.releaseFuture(browser)
                    hostPackage?.let { MediaArtworkProvider.allowedPackages -= it }
                }
            },
        )
    }

    suspend fun children(parentId: String): List<MediaItem> {
        val browser = browser.await()
        val params =
            if (parentId == AutomotiveMediaIds.ROOT) {
                // Templates show every root folder, unlike the media browser's four tabs.
                LibraryParams
                    .Builder()
                    .setExtras(bundleOf(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT to Int.MAX_VALUE))
                    .build()
                    .also { browser.getLibraryRoot(it).await() }
            } else {
                null
            }
        val result = browser.getChildren(parentId, 0, PAGE_SIZE, params).await()
        check(result.resultCode == LibraryResult.RESULT_SUCCESS) { "Children of $parentId failed: ${result.resultCode}" }
        // Template rows reject items without a title.
        return result.value.orEmpty().filterNot { it.mediaMetadata.title.isNullOrBlank() }
    }

    suspend fun play(item: MediaItem) {
        val browser = browser.await()
        browser.setMediaItem(item)
        browser.prepare()
        browser.play()
    }
}

internal class CarBrowseScreen(
    carContext: CarContext,
    private val media: CarMediaConnection,
    private val parentId: String,
    private val title: CharSequence,
) : Screen(carContext) {
    private var sections: List<Section<*>>? = null

    init {
        lifecycleScope.launch {
            sections =
                try {
                    if (parentId == AutomotiveMediaIds.ROOT) rootSections() else folderSections(media.children(parentId))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Timber.w(error, "Car templates could not load %s", parentId)
                    listOf(
                        RowSection
                            .Builder()
                            .setNoItemsMessage(carContext.getString(R.string.error_unknown))
                            .build(),
                    )
                }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val header =
            Header
                .Builder()
                .setStartHeaderAction(if (parentId == AutomotiveMediaIds.ROOT) Action.APP_ICON else Action.BACK)
                .setTitle(title)
                .build()
        val template =
            SectionedItemTemplate
                .Builder()
                .setHeader(header)
                .addAction(
                    Action
                        .Builder(Action.MEDIA_PLAYBACK)
                        .setOnClickListener { screenManager.pushWithinLimit(CarNowPlayingScreen(carContext)) }
                        .build(),
                )
        val loaded = sections ?: return template.setLoading(true).build()
        return template.setSections(loaded).build()
    }

    private suspend fun rootSections(): List<Section<*>> {
        val folders = media.children(AutomotiveMediaIds.ROOT)
        val inline =
            INLINE_ROOT_FOLDERS.mapNotNull { id ->
                val folder = folders.firstOrNull { it.mediaId == id } ?: return@mapNotNull null
                // An offline Home must not hide the library rows below it.
                val items =
                    try {
                        media.children(id).take(limit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Timber.w(error, "Car templates could not load %s", id)
                        emptyList()
                    }
                if (items.isEmpty()) return@mapNotNull null
                GridSection
                    .Builder()
                    .setTitle(title(folder))
                    .setItems(items.map(::gridItem))
                    .build()
            }
        val library = folders.filterNot { it.mediaId in INLINE_ROOT_FOLDERS }
        return inline +
            RowSection
                .Builder()
                .setTitle(carContext.getString(R.string.library))
                .setItems(library.take(limit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)).map(::row))
                .build()
    }

    private fun folderSections(items: List<MediaItem>): List<Section<*>> {
        val (browsable, playable) = items.partition { it.mediaMetadata.isBrowsable == true }
        return buildList {
            if (browsable.isNotEmpty()) {
                add(
                    GridSection
                        .Builder()
                        .setItems(browsable.take(limit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID)).map(::gridItem))
                        .build(),
                )
            }
            if (playable.isNotEmpty() || browsable.isEmpty()) {
                add(
                    RowSection
                        .Builder()
                        .setItems(playable.take(limit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)).map(::row))
                        .setNoItemsMessage(carContext.getString(R.string.search_no_results))
                        .build(),
                )
            }
        }
    }

    private fun limit(type: Int): Int = carContext.getCarService(ConstraintManager::class.java).getContentLimit(type)

    private fun gridItem(item: MediaItem): GridItem {
        val metadata = item.mediaMetadata
        val builder =
            GridItem
                .Builder()
                .setTitle(title(item))
                .setOnClickListener { open(item) }
        metadata.subtitle?.takeIf { it.isNotBlank() }?.let(builder::setText)
        artwork(item)?.let { builder.setImage(it, GridItem.IMAGE_TYPE_LARGE) }
        return builder.build()
    }

    private fun row(item: MediaItem): Row {
        val metadata = item.mediaMetadata
        val builder =
            Row
                .Builder()
                .setTitle(title(item))
                .setBrowsable(metadata.isBrowsable == true)
                .setOnClickListener { open(item) }
        (metadata.subtitle ?: metadata.artist)?.takeIf { it.isNotBlank() }?.let(builder::addText)
        artwork(item)?.let { builder.setImage(it, Row.IMAGE_TYPE_LARGE) }
        return builder.build()
    }

    private fun title(item: MediaItem): CharSequence = requireNotNull(item.mediaMetadata.title)

    // Car hosts only accept content URIs for remote images.
    private fun artwork(item: MediaItem): CarIcon? =
        item.mediaMetadata.artworkUri
            ?.takeIf { it.scheme == "content" }
            ?.let { CarIcon.Builder(IconCompat.createWithContentUri(it)).build() }

    private fun open(item: MediaItem) {
        if (item.mediaMetadata.isBrowsable == true) {
            screenManager.pushWithinLimit(CarBrowseScreen(carContext, media, item.mediaId, title(item)))
            return
        }
        lifecycleScope.launch {
            try {
                media.play(item)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Car templates could not play %s", item.mediaId)
            }
        }
        screenManager.pushWithinLimit(CarNowPlayingScreen(carContext))
    }
}

internal class CarNowPlayingScreen(
    carContext: CarContext,
) : Screen(carContext) {
    override fun onGetTemplate(): Template =
        MediaPlaybackTemplate
            .Builder()
            .setHeader(
                Header
                    .Builder()
                    .setStartHeaderAction(Action.BACK)
                    .setTitle(carContext.getString(R.string.now_playing))
                    .build(),
            ).build()
}
