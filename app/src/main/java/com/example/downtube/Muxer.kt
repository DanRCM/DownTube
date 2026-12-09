package com.example.downtube

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/** Une un archivo de video (sin audio) y uno de audio en un solo contenedor, sin recodificar. */
object Muxer {
    fun mux(video: File, audio: File, out: File, webm: Boolean) {
        val muxer = MediaMuxer(
            out.absolutePath,
            if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        )
        val vEx = MediaExtractor()
        val aEx = MediaExtractor()
        try {
            vEx.setDataSource(video.absolutePath)
            aEx.setDataSource(audio.absolutePath)
            val vTrack = findTrack(vEx, "video/")
            val aTrack = findTrack(aEx, "audio/")
            vEx.selectTrack(vTrack)
            aEx.selectTrack(aTrack)
            val vOut = muxer.addTrack(vEx.getTrackFormat(vTrack))
            val aOut = muxer.addTrack(aEx.getTrackFormat(aTrack))
            muxer.start()

            val buffer = ByteBuffer.allocate(8 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            // Intercalamos muestras por tiempo para que el archivo final reproduzca bien
            while (true) {
                val vt = vEx.sampleTime
                val at = aEx.sampleTime
                if (vt < 0 && at < 0) break
                val useVideo = vt >= 0 && (at < 0 || vt <= at)
                val ex = if (useVideo) vEx else aEx
                buffer.clear()
                val size = ex.readSampleData(buffer, 0)
                if (size < 0) {
                    ex.advance()
                    continue
                }
                info.set(
                    0, size, ex.sampleTime,
                    if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                )
                muxer.writeSampleData(if (useVideo) vOut else aOut, buffer, info)
                ex.advance()
            }
            muxer.stop()
        } finally {
            runCatching { vEx.release() }
            runCatching { aEx.release() }
            runCatching { muxer.release() }
        }
    }

    private fun findTrack(ex: MediaExtractor, prefix: String): Int {
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME)?.startsWith(prefix) == true) return i
        }
        throw IllegalStateException("No se encontró pista $prefix")
    }
}
