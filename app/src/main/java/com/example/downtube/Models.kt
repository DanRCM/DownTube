package com.example.downtube

import android.os.Build
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfoItem

data class VideoItem(
    val title: String,
    val uploader: String,
    val url: String,
    val thumbnailUrl: String
)

/** Calidad para reproducir. [videoOnly] = hay que combinarla con una pista de audio aparte. */
data class PlayQuality(val label: String, val height: Int, val url: String, val videoOnly: Boolean)

data class AudioTrackOption(val id: String, val label: String, val bestUrl: String, val isDefault: Boolean)

data class SubtitleOption(val label: String, val languageTag: String, val url: String, val mimeType: String)

/**
 * VIDEO  = MP4 con audio incluido (descarga directa, normalmente hasta 720p)
 * MERGED = video sin audio + audio, se unen al terminar (1080p, 1440p, 4K...)
 * AUDIO  = solo audio
 */
data class DownloadOption(
    val label: String,
    val kind: Kind,
    val url: String,
    val audioUrl: String? = null,
    val ext: String
) {
    enum class Kind { VIDEO, MERGED, AUDIO }
}

data class VideoDetails(
    val url: String,
    val title: String,
    val uploader: String,
    val thumbnailUrl: String,
    val muxed: List<PlayQuality>,
    val adaptive: List<PlayQuality>,
    val audioTracks: List<AudioTrackOption>,
    val subtitles: List<SubtitleOption>,
    val related: List<VideoItem>,
    val videoDownloads: List<DownloadOption>,
    val audioDownloads: List<DownloadOption>
) {
    /** Lista para el selector: directas + adaptativas de resoluciones que no existen como directas. */
    val qualities: List<PlayQuality>
        get() = (muxed + adaptive.filter { a -> muxed.none { it.height == a.height } })
            .sortedByDescending { it.height }

    val defaultAudioId: String? get() = (audioTracks.firstOrNull { it.isDefault } ?: audioTracks.firstOrNull())?.id

    fun defaultQuality(): PlayQuality? =
        muxed.maxByOrNull { it.height } ?: adaptive.filter { it.height <= 720 }.maxByOrNull { it.height }
        ?: adaptive.minByOrNull { it.height }

    /** Equivalente adaptativo (sin audio) de una calidad, para poder cambiar de idioma de audio. */
    fun adaptiveFor(q: PlayQuality): PlayQuality? =
        adaptive.firstOrNull { it.height == q.height }
            ?: adaptive.filter { it.height <= q.height }.maxByOrNull { it.height }
            ?: adaptive.minByOrNull { it.height }
}

fun StreamInfoItem.toVideoItem() = VideoItem(
    title = name,
    uploader = uploaderName ?: "",
    url = url,
    thumbnailUrl = thumbnails.firstOrNull()?.url ?: ""
)

private fun heightOf(res: String?): Int =
    Regex("(\\d+)p").find(res ?: "")?.groupValues?.get(1)?.toIntOrNull() ?: 0

private fun AudioStream.isM4a() = format?.suffix?.lowercase() == "m4a"

/** Llamar fuera del hilo principal. */
fun extractDetails(url: String): VideoDetails {
    val ex = ServiceList.YouTube.getStreamExtractor(url)
    ex.fetchPage()

    fun <T : Stream> List<T>.progressive() =
        filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }

    val muxedS = ex.videoStreams.progressive()
    val vOnlyS = ex.videoOnlyStreams.progressive()
    val audioS = ex.audioStreams.progressive()

    // ---- Pistas de audio (idiomas) ----
    val groups = audioS.groupBy { it.audioTrackId ?: "default" }
    val tracks = groups.map { (id, list) ->
        val best = list.filter { it.isM4a() }.maxByOrNull { it.averageBitrate }
            ?: list.maxByOrNull { it.averageBitrate }!!
        val first = list.first()
        val name = first.audioTrackName ?: first.audioLocale?.displayLanguage ?: "Original"
        AudioTrackOption(id, name, best.content, isDefault = first.audioTrackType?.name == "ORIGINAL")
    }
    val defaultId = (tracks.firstOrNull { it.isDefault } ?: tracks.firstOrNull())?.id
    val defGroup = groups[defaultId].orEmpty()
    val bestM4a = defGroup.filter { it.isM4a() }.maxByOrNull { it.averageBitrate }
    val bestWebm = defGroup.filter { !it.isM4a() }.maxByOrNull { it.averageBitrate }

    // ---- Calidades de reproducción ----
    val muxed = muxedS.map { PlayQuality(it.resolution, heightOf(it.resolution), it.content, false) }
        .distinctBy { it.label }
    val adaptive = vOnlyS
        .sortedWith(
            compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> { it.codec?.startsWith("avc") == true }
                .thenByDescending { it.bitrate }
        )
        .map { PlayQuality(it.resolution, heightOf(it.resolution), it.content, true) }
        .distinctBy { it.label }

    // ---- Descargas de video ----
    val videoDownloads = mutableListOf<Pair<Int, DownloadOption>>()
    muxedS.distinctBy { it.resolution to it.format?.suffix }.forEach {
        videoDownloads += heightOf(it.resolution) * 2 + 1 to DownloadOption(
            "${it.resolution} • MP4 (directo)", DownloadOption.Kind.VIDEO, it.content, ext = "mp4"
        )
    }
    vOnlyS.groupBy { it.resolution to it.format?.suffix?.lowercase() }.forEach { (key, list) ->
        val (res, suffix) = key
        val s = list.maxByOrNull { it.bitrate } ?: return@forEach
        val h = heightOf(res) * 2
        if (suffix == "mp4" && s.codec?.startsWith("avc") == true && bestM4a != null) {
            videoDownloads += h to DownloadOption("$res • MP4 (H.264)", DownloadOption.Kind.MERGED, s.content, bestM4a.content, "mp4")
        } else if (suffix == "webm" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bestWebm != null) {
            videoDownloads += h to DownloadOption("$res • WebM (VP9)", DownloadOption.Kind.MERGED, s.content, bestWebm.content, "webm")
        }
    }

    // ---- Descargas de audio ----
    val multi = tracks.size > 1
    val audioDownloads = audioS
        .distinctBy { Triple(it.audioTrackId, it.format?.suffix, it.averageBitrate) }
        .sortedByDescending { it.averageBitrate }
        .map {
            val m4a = it.isM4a()
            val track = if (multi) " • " + (it.audioTrackName ?: it.audioLocale?.displayLanguage ?: "Original") else ""
            DownloadOption(
                "${if (m4a) "M4A (AAC)" else "Opus (WebM)"} • ${it.averageBitrate} kbps$track",
                DownloadOption.Kind.AUDIO, it.content, ext = if (m4a) "m4a" else "webm"
            )
        }

    // ---- Subtítulos ----
    val subtitles = runCatching {
        ex.subtitlesDefault.take(40).map {
            val mime = when (it.format?.suffix?.lowercase()) {
                "srt" -> "application/x-subrip"
                "ttml" -> "application/ttml+xml"
                else -> "text/vtt"
            }
            SubtitleOption(
                it.displayLanguageName + if (it.isAutoGenerated) " (auto)" else "",
                it.languageTag, it.content, mime
            )
        }
    }.getOrDefault(emptyList())

    // Transmisiones en vivo: no hay MP4 directos, solo el manifiesto HLS
    val hls = runCatching { ex.hlsUrl }.getOrNull()?.takeIf { it.isNotBlank() }
    val finalMuxed = if (muxed.isEmpty() && adaptive.isEmpty() && hls != null)
        listOf(PlayQuality("En vivo", 0, hls, false)) else muxed

    val related = ex.relatedItems?.items?.filterIsInstance<StreamInfoItem>()?.map { it.toVideoItem() }
        ?: emptyList()

    return VideoDetails(
        url = url,
        title = ex.name,
        uploader = ex.uploaderName ?: "",
        thumbnailUrl = ex.thumbnails.firstOrNull()?.url ?: "",
        muxed = finalMuxed,
        adaptive = adaptive,
        audioTracks = tracks,
        subtitles = subtitles,
        related = related,
        videoDownloads = videoDownloads.sortedByDescending { it.first }.map { it.second },
        audioDownloads = audioDownloads
    )
}
