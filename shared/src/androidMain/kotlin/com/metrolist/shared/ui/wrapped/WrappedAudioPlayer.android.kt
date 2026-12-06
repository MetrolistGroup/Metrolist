package com.metrolist.shared.ui.wrapped

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.metrolist.shared.playback.SeekableMediaSource
import com.metrolist.shared.playback.ffmpeg.HttpRangeInputStream
import com.metrolist.shared.youtube.playback.AndroidContextProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import android.media.AudioAttributes as SystemAudioAttributes

internal actual fun createWrappedAudioLibrary(
    transientFocus: Boolean,
    onInterrupted: () -> Unit,
): WrappedAudioLibrary {
    val context = AndroidContextProvider.applicationContext
    val directory =
        File.createTempFile("wrapped-", "", context.cacheDir).apply {
            delete()
            check(mkdir())
        }
    return try {
        AndroidWrappedAudioLibrary(context, directory, transientFocus, onInterrupted)
    } catch (error: Throwable) {
        directory.deleteRecursively()
        throw error
    }
}

@Suppress("DEPRECATION")
private class AndroidWrappedAudioLibrary(
    private val context: Context,
    directory: File,
    private val transientFocus: Boolean,
    onInterrupted: () -> Unit,
) : JvmWrappedAudioLibrary(directory) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var closed = false
    private var rangeSource: HttpRangeInputStream? = null
    private var focused = false
    private val handler = Handler(Looper.getMainLooper())
    private val listener =
        AudioManager.OnAudioFocusChangeListener { change ->
            if (change != AudioManager.AUDIOFOCUS_GAIN) handler.post { if (!closed) onInterrupted() }
        }
    private val focusGainType =
        if (transientFocus) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN
    private val request =
        if (Build.VERSION.SDK_INT >= 26) {
            AudioFocusRequest
                .Builder(focusGainType)
                .setAudioAttributes(
                    SystemAudioAttributes
                        .Builder()
                        .setUsage(SystemAudioAttributes.USAGE_MEDIA)
                        .setContentType(SystemAudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                ).setOnAudioFocusChangeListener(listener, handler)
                .build()
        } else {
            null
        }
    private val noisy =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                if (!closed && intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) onInterrupted()
            }
        }

    init {
        // Unplugged headphones cancel the session even while the opening song downloads.
        ContextCompat.registerReceiver(
            context,
            noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    // Focus waits until regular playback is saved and paused; taking it earlier would pause that playback unrecorded.
    override fun activate() {
        if (closed || focused) return
        val granted =
            if (Build.VERSION.SDK_INT >= 26) {
                audio.requestAudioFocus(checkNotNull(request))
            } else {
                audio.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, focusGainType)
            }
        check(granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        focused = true
    }

    override fun openLocalAudio(url: String): InputStream {
        val uri = Uri.parse(url)
        return if (uri.scheme == "content") checkNotNull(context.contentResolver.openInputStream(uri)) else super.openLocalAudio(url)
    }

    override fun releaseFocus() {
        if (closed || !focused) return
        focused = false
        if (Build.VERSION.SDK_INT >= 26) {
            audio.abandonAudioFocusRequest(checkNotNull(request))
        } else {
            audio.abandonAudioFocus(listener)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        context.unregisterReceiver(noisy)
        if (focused) {
            focused = false
            if (Build.VERSION.SDK_INT >= 26) audio.abandonAudioFocusRequest(checkNotNull(request)) else audio.abandonAudioFocus(listener)
        }
        super.close()
    }
}

@UnstableApi
internal actual fun createWrappedAudioPlayer(
    onEnded: () -> Unit,
    onFailure: () -> Unit,
    onInterrupted: () -> Unit,
    volume: Float,
): WrappedAudioPlayer = AndroidWrappedAudioPlayer(onEnded, onFailure, volume)

@UnstableApi
private class AndroidWrappedAudioPlayer(
    private val onEnded: () -> Unit,
    private val onFailure: () -> Unit,
    initialVolume: Float,
) : WrappedAudioPlayer {
    // The library owns focus once for both crossfading voices.
    private val player =
        ExoPlayer.Builder(AndroidContextProvider.applicationContext).build().apply {
            setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                false,
            )
            volume = initialVolume
        }
    private var closed = false
    private var rangeSource: HttpRangeInputStream? = null

    override fun setVolume(volume: Float) {
        player.volume = volume
    }

    override suspend fun prepare(path: String) {
        prepareMediaItem(MediaItem.fromUri(File(path).toURI().toString()), emptyMap(), isHttp = false, startPositionMs = 0L)
    }

    override suspend fun prepareStream(
        url: String,
        headers: Map<String, String>,
        startPositionMs: Long,
        contentLengthBytes: Long?,
        requireBoundedRange: Boolean,
        useRangeChunks: Boolean,
        rangeChunkSizeBytes: Long,
    ) {
        require(!url.startsWith("legacy-audio:", ignoreCase = true)) { "Unsupported quiz stream URI" }
        val isHttp = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
        val uriString = if (url.contains("://")) url else File(url).toURI().toString()
        val boundedRangeSource =
            if (isHttp && (requireBoundedRange || useRangeChunks) && contentLengthBytes != null && contentLengthBytes > 0L) {
                val resolvedChunkSize =
                    if (useRangeChunks && rangeChunkSizeBytes > 0L) {
                        rangeChunkSizeBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    } else {
                        512 * 1024
                    }
                HttpRangeInputStream(
                    url = url,
                    requestHeaders = headers,
                    mediaSize = contentLengthBytes,
                    chunkSize = resolvedChunkSize,
                    targetRequestDurationMs = 2_000L,
                ).also { rangeSource = it }
            } else {
                null
            }
        prepareMediaItem(
            mediaItem = MediaItem.fromUri(uriString),
            headers = headers,
            isHttp = isHttp,
            startPositionMs = startPositionMs,
            boundedRangeSource = boundedRangeSource,
        )
    }

    private suspend fun prepareMediaItem(
        mediaItem: MediaItem,
        headers: Map<String, String>,
        isHttp: Boolean,
        startPositionMs: Long,
        boundedRangeSource: HttpRangeInputStream? = null,
    ) {
        check(!closed)
        val ready = CompletableDeferred<Unit>()
        player.addListener(
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (closed) return
                    if (playbackState == Player.STATE_READY) ready.complete(Unit)
                    if (playbackState == Player.STATE_ENDED) onEnded()
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (!closed && !ready.completeExceptionally(error)) onFailure()
                }
            },
        )
        if (boundedRangeSource != null) {
            val dataSourceFactory = DataSource.Factory { QuizSeekableDataSource(boundedRangeSource) }
            val mediaSource =
                DefaultMediaSourceFactory(AndroidContextProvider.applicationContext)
                    .setDataSourceFactory(dataSourceFactory)
                    .createMediaSource(mediaItem)
            player.setMediaSource(mediaSource)
        } else if (isHttp) {
            val dataSourceFactory =
                DefaultHttpDataSource
                    .Factory()
                    .setDefaultRequestProperties(headers)
                    .setConnectTimeoutMs(8_000)
                    .setReadTimeoutMs(15_000)
                    .setAllowCrossProtocolRedirects(true)
            val mediaSource =
                DefaultMediaSourceFactory(AndroidContextProvider.applicationContext)
                    .setDataSourceFactory(dataSourceFactory)
                    .createMediaSource(mediaItem)
            player.setMediaSource(mediaSource)
        } else {
            player.setMediaItem(mediaItem)
        }
        if (startPositionMs > 0L) {
            player.seekTo(startPositionMs)
        }
        player.prepare()
        checkNotNull(withTimeoutOrNull(15_000) { ready.await() })
    }

    override suspend fun playAndAwaitStart() {
        check(!closed)
        if (player.isPlaying) return
        val started = CompletableDeferred<Unit>()
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) started.complete(Unit)
                }

                override fun onPlayerError(error: PlaybackException) {
                    started.completeExceptionally(error)
                }
            }
        player.addListener(listener)
        try {
            player.play()
            if (!player.isPlaying) {
                checkNotNull(withTimeoutOrNull(5_000) { started.await() })
            }
        } finally {
            player.removeListener(listener)
        }
    }

    override fun isCurrentlyPlaying(): Boolean = !closed && player.isPlaying

    override fun currentPositionMs(): Long = if (closed) 0L else player.currentPosition.coerceAtLeast(0L)

    override fun seekTo(positionMs: Long) {
        check(!closed)
        player.seekTo(positionMs)
    }

    override fun play() {
        check(!closed)
        player.play()
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { rangeSource?.close() }
        rangeSource = null
        player.release()
    }
}

@UnstableApi
private class QuizSeekableDataSource(
    private val source: SeekableMediaSource,
) : BaseDataSource(false) {
    private var opened = false
    private var uri = Uri.EMPTY
    private var readPosition = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        source.seekToMediaPosition(dataSpec.position)
        readPosition = dataSpec.position
        val availableBytes = source.mediaSize?.minus(dataSpec.position)?.coerceAtLeast(0L)
        bytesRemaining =
            when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> {
                    availableBytes?.let { minOf(dataSpec.length, it) } ?: dataSpec.length
                }

                availableBytes != null -> {
                    availableBytes
                }

                else -> {
                    C.LENGTH_UNSET.toLong()
                }
            }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val requestedLength =
            if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
                length
            } else {
                minOf(length.toLong(), bytesRemaining).toInt()
            }
        val count = source.readAtMediaPosition(readPosition, buffer, offset, requestedLength)
        if (count <= 0) return C.RESULT_END_OF_INPUT
        readPosition += count
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri = uri

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}
