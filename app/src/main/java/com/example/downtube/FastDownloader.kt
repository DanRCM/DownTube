package com.example.downtube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * Descargador por fragmentos en paralelo.
 *
 * YouTube limita (throttling) la velocidad de una conexión que baja el archivo completo de golpe.
 * La solución es pedir el archivo en trozos de ~8 MB (Range) y bajar varios trozos a la vez,
 * escribiendo cada uno en su posición dentro de un archivo preasignado.
 */
object FastDownloader {
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    private const val CHUNK_SIZE = 8L * 1024 * 1024 // YouTube corta/ralentiza por encima de ~10 MB
    private const val PARALLEL_CHUNKS = 4
    private const val MAX_RETRIES = 3
    private const val BUFFER_SIZE = 64 * 1024

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** Descarga [url] en [dest]. [onProgress] recibe (bytesDescargados, bytesTotales; -1 si se desconoce). */
    suspend fun download(
        url: String,
        dest: File,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        val total = probeLength(url)
        if (total <= 0) {
            singleStream(url, dest, onProgress)
            return@withContext
        }

        RandomAccessFile(dest, "rw").use { it.setLength(total) }

        val nextOffset = AtomicLong(0)
        val downloaded = AtomicLong(0)

        coroutineScope {
            repeat(PARALLEL_CHUNKS) {
                launch {
                    while (true) {
                        val start = nextOffset.getAndAdd(CHUNK_SIZE)
                        if (start >= total) break
                        val end = minOf(start + CHUNK_SIZE, total) - 1
                        fetchChunk(url, dest, start, end) { n ->
                            onProgress(downloaded.addAndGet(n), total)
                        }
                    }
                }
            }
        }
    }

    /** Pide el byte 0 con Range para conocer el tamaño total (Content-Range: bytes 0-0/TOTAL). */
    private fun probeLength(url: String): Long {
        val request = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Range", "bytes=0-0")
            .build()
        return try {
            client.newCall(request).execute().use { r ->
                if (r.code == 206) {
                    r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
                } else -1L
            }
        } catch (e: IOException) {
            -1L
        }
    }

    private suspend fun fetchChunk(
        url: String,
        dest: File,
        start: Long,
        end: Long,
        onBytes: (Long) -> Unit
    ) {
        var offset = start
        var lastError: Exception? = null

        for (attempt in 0 until MAX_RETRIES) {
            try {
                // Intento 0: cabecera Range. Reintentos: parámetro &range= propio de googlevideo.
                val useQueryParam = attempt > 0
                val reqUrl = if (useQueryParam) "$url&range=$offset-$end" else url
                val builder = Request.Builder().url(reqUrl).header("User-Agent", USER_AGENT)
                if (!useQueryParam) builder.header("Range", "bytes=$offset-$end")

                client.newCall(builder.build()).execute().use { r ->
                    val expected = end - offset + 1
                    val ok = r.code == 206 || (useQueryParam && r.code == 200 && r.body?.contentLength() == expected)
                    if (!ok) throw IOException("HTTP ${r.code} en fragmento $offset-$end")

                    val body = r.body ?: throw IOException("Respuesta vacía")
                    RandomAccessFile(dest, "rw").use { file ->
                        file.seek(offset)
                        val buffer = ByteArray(BUFFER_SIZE)
                        body.byteStream().use { input ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                file.write(buffer, 0, read)
                                offset += read
                                onBytes(read.toLong())
                            }
                        }
                    }
                }
                if (offset > end) return
                throw IOException("Fragmento incompleto $offset-$end")
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Fallo desconocido")
    }

    /** Respaldo si el servidor no soporta Range: descarga normal en una sola conexión. */
    private suspend fun singleStream(
        url: String,
        dest: File,
        onProgress: (Long, Long) -> Unit
    ) {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("Respuesta vacía")
            val total = body.contentLength()
            var downloaded = 0L
            dest.outputStream().use { out ->
                val buffer = ByteArray(BUFFER_SIZE)
                body.byteStream().use { input ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
        }
    }
}
