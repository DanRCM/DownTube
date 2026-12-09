package com.example.downtube

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

data class DownloadRequest(
    val id: Int,
    val title: String,
    val thumbnailUrl: String,
    val option: DownloadOption
)

/**
 * Servicio en primer plano: las descargas siguen aunque cierres la pantalla o la app.
 * Hasta 2 descargas simultáneas; el resto queda en cola. Cada una tiene su notificación con "Cancelar".
 */
class DownloadService : Service() {

    companion object {
        private const val CHANNEL_ID = "downtube_downloads"
        private const val FG_ID = 1
        private const val ACTION_CANCEL = "com.example.downtube.CANCEL_DOWNLOAD"
        private const val EXTRA_ID = "id"

        private val pending = ConcurrentLinkedQueue<DownloadRequest>()
        private val nextId = AtomicInteger(1000)

        fun enqueue(context: Context, title: String, thumbnailUrl: String, option: DownloadOption) {
            pending.add(DownloadRequest(nextId.incrementAndGet(), title, thumbnailUrl, option))
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Int, Job>()
    private val limiter = Semaphore(2)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var nm: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Descargas", NotificationManager.IMPORTANCE_LOW))
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DownTube:download").apply {
            acquire(3 * 60 * 60 * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()

        if (intent?.action == ACTION_CANCEL) {
            jobs[intent.getIntExtra(EXTRA_ID, 0)]?.cancel()
        }
        while (true) {
            val req = pending.poll() ?: break
            val job = scope.launch { process(req) }
            jobs[req.id] = job
            job.invokeOnCompletion {
                main.post {
                    jobs.remove(req.id)
                    finishIfIdle()
                }
            }
        }
        updateSummary()
        finishIfIdle()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    // ---------- Servicio en primer plano ----------

    private fun summaryNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("DownTube")
            .setContentText(if (jobs.isEmpty()) "Preparando..." else "Descargando ${jobs.size} archivo(s)")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun startForegroundCompat() {
        val n = summaryNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(FG_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(FG_ID, n)
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateSummary() = nm.notify(FG_ID, summaryNotification())

    private fun finishIfIdle() {
        if (jobs.isEmpty() && pending.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            updateSummary()
        }
    }

    // ---------- Descarga de un archivo ----------

    private fun cancelIntent(id: Int): PendingIntent = PendingIntent.getService(
        this, id,
        Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** Agrupa el progreso de varias descargas paralelas (video + audio) en un solo porcentaje. */
    private class Progress(parts: Int, val onPercent: (Int) -> Unit) {
        private val done = LongArray(parts)
        private val total = LongArray(parts)
        private var last = 0L

        @Synchronized
        fun update(i: Int, d: Long, t: Long) {
            done[i] = d
            total[i] = t
            val now = System.currentTimeMillis()
            if (now - last < 500) return
            last = now
            val tt = total.sum()
            onPercent(if (total.all { it > 0 }) (done.sum() * 100 / tt).toInt() else -1)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun process(req: DownloadRequest) {
        val opt = req.option
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(req.title)
            .setContentText("En cola...")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Cancelar", cancelIntent(req.id))
        nm.notify(req.id, b.build())

        fun percent(p: Int) {
            b.setProgress(100, p.coerceAtLeast(0), p < 0).setContentText(if (p < 0) "Descargando..." else "Descargando: $p%")
            nm.notify(req.id, b.build())
        }

        val tag = "dl_${req.id}"
        val tempA = File(cacheDir, "$tag.a")   // video o audio principal
        val tempB = File(cacheDir, "$tag.b")   // audio (solo al unir)
        val tempOut = File(cacheDir, "$tag.out")
        val cover = File(cacheDir, "$tag.jpg")
        try {
            limiter.withPermit {
                percent(0)
                var finalFile = tempA

                when (opt.kind) {
                    DownloadOption.Kind.VIDEO -> {
                        FastDownloader.download(opt.url, tempA) { d, t -> pct(d, t, ::percent) }
                    }
                    DownloadOption.Kind.AUDIO -> coroutineScope {
                        val coverJob = if (opt.ext == "m4a" && req.thumbnailUrl.isNotBlank())
                            async { runCatching { fetchSmall(req.thumbnailUrl, cover) }.getOrDefault(false) } else null
                        FastDownloader.download(opt.url, tempA) { d, t -> pct(d, t, ::percent) }
                        if (coverJob?.await() == true) {
                            b.setProgress(0, 0, true).setContentText("Añadiendo carátula...")
                            nm.notify(req.id, b.build())
                            tagAudio(tempA, cover, req.title)
                        }
                    }
                    DownloadOption.Kind.MERGED -> {
                        val progress = Progress(2, ::percent)
                        coroutineScope {
                            launch { FastDownloader.download(opt.url, tempA) { d, t -> progress.update(0, d, t) } }
                            launch { FastDownloader.download(opt.audioUrl!!, tempB) { d, t -> progress.update(1, d, t) } }
                        }
                        b.setProgress(0, 0, true).setContentText("Uniendo audio y video...")
                        nm.notify(req.id, b.build())
                        Muxer.mux(tempA, tempB, tempOut, webm = opt.ext == "webm")
                        finalFile = tempOut
                    }
                }

                b.setProgress(0, 0, true).setContentText("Guardando...")
                nm.notify(req.id, b.build())
                saveToPublicStorage(this@DownloadService, finalFile, cleanName(req.title) + "." + opt.ext, opt)
            }

            b.setContentText("¡Descarga completada!")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .clearActions()
                .setProgress(0, 0, false).setOngoing(false).setAutoCancel(true)
            nm.notify(req.id, b.build())
        } catch (e: CancellationException) {
            nm.cancel(req.id)
            throw e
        } catch (e: Exception) {
            Log.e("DownTube", "Error en descarga: ${e.stackTraceToString()}")
            b.setContentText("Error en la descarga")
                .clearActions()
                .setProgress(0, 0, false).setOngoing(false).setAutoCancel(true)
            nm.notify(req.id, b.build())
        } finally {
            tempA.delete(); tempB.delete(); tempOut.delete(); cover.delete()
        }
    }

    private var lastPct = 0L
    private fun pct(done: Long, total: Long, onPercent: (Int) -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastPct < 500) return
        lastPct = now
        onPercent(if (total > 0) (done * 100 / total).toInt() else -1)
    }

    private fun cleanName(title: String) = title.replace(Regex("[\\\\/:*?\"<>|]"), "_")

    private fun fetchSmall(url: String, dest: File): Boolean {
        val req = Request.Builder().url(url).header("User-Agent", FastDownloader.USER_AGENT).build()
        FastDownloader.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return false
            r.body?.byteStream()?.use { input -> dest.outputStream().use { input.copyTo(it) } }
        }
        return true
    }

    /** Si falla el etiquetado se ignora: el audio se guarda igualmente. */
    private fun tagAudio(audio: File, cover: File, title: String) {
        try {
            val file = AudioFileIO.read(audio)
            val tag = file.tagOrCreateAndSetDefault
            tag.setField(FieldKey.TITLE, title)
            tag.setField(ArtworkFactory.createArtworkFromFile(cover))
            file.commit()
        } catch (e: Exception) {
            Log.e("DownTube", "No se pudo inyectar la carátula (ignorado): ${e.message}")
        }
    }

    private fun saveToPublicStorage(context: Context, src: File, fileName: String, opt: DownloadOption) {
        val isVideo = opt.kind != DownloadOption.Kind.AUDIO
        val baseDir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC
        val mime = when {
            isVideo && opt.ext == "webm" -> "video/webm"
            isVideo -> "video/mp4"
            opt.ext == "webm" -> "audio/webm"
            else -> "audio/mp4"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDir/DownTube")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values) ?: throw IllegalStateException("MediaStore rechazó el archivo")
            resolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out, 64 * 1024) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(baseDir), "DownTube").apply { mkdirs() }
            val target = File(dir, fileName)
            src.copyTo(target, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
        }
    }
}
