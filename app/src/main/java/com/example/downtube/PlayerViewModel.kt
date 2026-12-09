package com.example.downtube

import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Estado del reproductor a nivel de app: sobrevive a la navegación entre pantallas,
 * y es lo que permite el mini reproductor (la reproducción vive en PlaybackService).
 */
class PlayerViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var controller by mutableStateOf<MediaController?>(null)
        private set
    var details by mutableStateOf<VideoDetails?>(null)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var loadError by mutableStateOf(false)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var isFullscreen by mutableStateOf(false)
    var playbackError by mutableStateOf(false)
        private set

    // "Cargar más videos" bajo el reproductor
    var moreVideos by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var isLoadingMore by mutableStateOf(false)
        private set
    var canLoadMore by mutableStateOf(true)
        private set
    private var moreExtractor: SearchExtractor? = null
    private var morePage: Page? = null
    private var moreStarted = false

    private var watchdog: Job? = null
    private var autoRetried = false
    private var startAt = 0L

    var selectedQuality by mutableStateOf<PlayQuality?>(null)
        private set
    var selectedAudioId by mutableStateOf<String?>(null)
        private set
    var selectedSubtitle by mutableStateOf<SubtitleOption?>(null)
        private set

    private var requestedUrl: String? = null
    private var pendingStart: (() -> Unit)? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) {
                playbackError = false
                watchdog?.cancel()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e("DownTube", "Error de reproducción: ${error.message}")
            // Las URLs de YouTube caducan o fallan: pedimos unas nuevas una vez automáticamente
            if (!autoRetried) reload(auto = true) else playbackError = true
        }
    }

    private val controllerFuture = MediaController.Builder(
        app, SessionToken(app, ComponentName(app, PlaybackService::class.java))
    ).buildAsync().also { future ->
        future.addListener({
            val c = future.get()
            c.addListener(listener)
            isPlaying = c.isPlaying
            controller = c
            pendingStart?.invoke()
            pendingStart = null
        }, ContextCompat.getMainExecutor(app))
    }

    fun open(url: String) {
        if (requestedUrl == url && !loadError) return
        autoRetried = false
        moreVideos = emptyList()
        moreExtractor = null
        morePage = null
        moreStarted = false
        canLoadMore = true
        load(url, 0L)
    }

    /** Vuelve a pedir los enlaces del video actual y retoma donde iba. */
    fun reload(auto: Boolean = false) {
        val url = details?.url ?: requestedUrl ?: return
        if (!auto) autoRetried = false else autoRetried = true
        watchdog?.cancel()
        load(url, controller?.currentPosition ?: 0L)
    }

    private fun load(url: String, resumeAt: Long) {
        requestedUrl = url
        startAt = resumeAt
        isLoading = true
        loadError = false
        playbackError = false
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { extractDetails(url) } }
            if (requestedUrl != url) return@launch
            result.onSuccess { d ->
                if (d.defaultQuality() == null) {
                    Log.e("DownTube", "El video no tiene streams reproducibles: $url")
                    loadError = true
                    isLoading = false
                    return@onSuccess
                }
                details = d
                selectedQuality = d.defaultQuality()
                selectedAudioId = d.defaultAudioId
                selectedSubtitle = null
                if (controller == null) pendingStart = { apply(keepPosition = false) } else apply(false)
            }.onFailure {
                Log.e("DownTube", "Error extrayendo video: ${it.message}")
                loadError = true
            }
            isLoading = false
        }
    }

    fun retry() {
        val url = requestedUrl ?: return
        autoRetried = false
        load(url, 0L)
    }

    fun selectQuality(q: PlayQuality) {
        selectedQuality = q
        apply(keepPosition = true)
    }

    fun selectAudio(id: String) {
        val d = details ?: return
        selectedAudioId = id
        // El audio embebido de las calidades directas no se puede cambiar: pasamos a la versión adaptativa
        val q = selectedQuality
        if (id != d.defaultAudioId && q != null && !q.videoOnly) {
            d.adaptiveFor(q)?.let { selectedQuality = it }
        }
        apply(keepPosition = true)
    }

    fun selectSubtitle(s: SubtitleOption?) {
        selectedSubtitle = s
        apply(keepPosition = true)
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    /** Cierra el mini reproductor y detiene la reproducción. */
    fun close() {
        controller?.run {
            stop()
            clearMediaItems()
        }
        details = null
        requestedUrl = null
        isFullscreen = false
    }

    private fun apply(keepPosition: Boolean) {
        val c = controller ?: return
        val d = details ?: return
        val q = selectedQuality ?: return

        val audioUrl = if (q.videoOnly) {
            d.audioTracks.firstOrNull { it.id == selectedAudioId }?.bestUrl
                ?: d.audioTracks.firstOrNull()?.bestUrl
        } else null

        val extras = Bundle().apply { if (audioUrl != null) putString(EXTRA_AUDIO_URL, audioUrl) }
        val builder = MediaItem.Builder()
            .setUri(q.url)
            .setMediaId(d.url)
            .apply { if (q.url.contains("m3u8")) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8) }
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(d.title)
                    .setArtist(d.uploader)
                    .setArtworkUri(d.thumbnailUrl.takeIf { it.isNotBlank() }?.toUri())
                    .setExtras(extras)
                    .build()
            )
        selectedSubtitle?.let { s ->
            builder.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(s.url.toUri())
                        .setMimeType(s.mimeType)
                        .setLanguage(s.languageTag)
                        .setLabel(s.label)
                        .setSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            )
        }

        if (keepPosition) {
            c.setMediaItem(builder.build(), c.currentPosition)
        } else {
            if (startAt > 0) c.setMediaItem(builder.build(), startAt) else c.setMediaItem(builder.build())
            startAt = 0L
            c.playWhenReady = true
        }
        c.prepare()
        startWatchdog()
    }

    /** Si tras 12 s no arranca (pantalla oscura sin error), recarga una vez; si persiste, avisa. */
    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(12_000)
            val c = controller ?: return@launch
            if (c.playWhenReady && c.playbackState != Player.STATE_READY) {
                if (!autoRetried) reload(auto = true) else playbackError = true
            }
        }
    }

    fun loadMore() {
        val d = details ?: return
        if (isLoadingMore || !canLoadMore) return
        isLoadingMore = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val ex = moreExtractor ?: ServiceList.YouTube.getSearchExtractor(d.title).also {
                        it.fetchPage()
                        moreExtractor = it
                    }
                    val page = if (!moreStarted) {
                        moreStarted = true
                        ex.initialPage
                    } else {
                        ex.getPage(morePage ?: throw IllegalStateException("sin más páginas"))
                    }
                    morePage = page.nextPage
                    page.items.filterIsInstance<StreamInfoItem>().map { it.toVideoItem() }
                }
            }
            result.onSuccess { items ->
                val seen = (d.related + moreVideos).map { it.url }.toSet() + d.url
                moreVideos = moreVideos + items.filter { it.url !in seen }.distinctBy { it.url }
                if (morePage == null) canLoadMore = false
            }.onFailure {
                Log.e("DownTube", "Error cargando más videos: ${it.message}")
                canLoadMore = false
            }
            isLoadingMore = false
        }
    }

    override fun onCleared() {
        controller?.removeListener(listener)
        MediaController.releaseFuture(controllerFuture) // no detiene el servicio
        scope.cancel()
        super.onCleared()
    }
}
