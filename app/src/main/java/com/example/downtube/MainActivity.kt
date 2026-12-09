package com.example.downtube

import android.annotation.SuppressLint
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import coil.compose.AsyncImage
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withContext
import coil.compose.AsyncImage
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File
import java.io.FileOutputStream
import android.content.ContentValues
import android.provider.MediaStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.content.ContextCompat
import android.content.ComponentName
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

// Modelo de datos simplificado
data class VideoItem(
    val title: String,
    val uploader: String,
    val url: String,
    val thumbnailUrl: String
)

data class StreamOption(
    val url: String,
    val label: String,
    val isVideo: Boolean
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current

            // 1. Lógica para solicitar permisos en Android 13+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                    onResult = { isGranted ->
                        if (!isGranted) {
                            Toast.makeText(context, "Las notificaciones son necesarias para ver las descargas", Toast.LENGTH_SHORT).show()
                        }
                    }
                )

                LaunchedEffect(Unit) {
                    val isGranted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED

                    if (!isGranted) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            var searchQuery by remember { mutableStateOf("") }
            var isSearching by remember { mutableStateOf(false) }
            var videoList by remember { mutableStateOf<List<VideoItem>>(emptyList()) }

            // Nuestro enrutador si es nulo, mostramos búsqueda. Si tiene una URL, mostramos detalles.
            var selectedVideoUrl by remember { mutableStateOf<String?>(null) }

            fun performSearch(query: String) {
                if (query.isBlank()) return
                isSearching = true
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val extractor = ServiceList.YouTube.getSearchExtractor(query)
                        extractor.fetchPage()

                        val results = extractor.initialPage.items
                            .filterIsInstance<StreamInfoItem>()
                            .map { item ->
                                VideoItem(
                                    title = item.name,
                                    uploader = item.uploaderName,
                                    url = item.url,
                                    thumbnailUrl = item.thumbnails.firstOrNull()?.url ?: ""
                                )
                            }

                        withContext(Dispatchers.Main) {
                            videoList = results
                            isSearching = false
                        }
                    } catch (e: Exception) {
                        Log.e("DownTube", "Error en búsqueda: ${e.message}")
                        withContext(Dispatchers.Main) { isSearching = false }
                    }
                }
            }

            // Lógica de navegación
            if (selectedVideoUrl == null) {
                SearchScreen(
                    searchQuery = searchQuery,
                    isSearching = isSearching,
                    videoList = videoList,
                    onQueryChange = { searchQuery = it },
                    onSearch = { performSearch(searchQuery) },
                    onVideoClick = { url -> selectedVideoUrl = url } // Navegamos al detalle
                )
            } else {
                DetailScreen(
                    videoUrl = selectedVideoUrl!!,
                    onBack = { selectedVideoUrl = null },
                    onRelatedVideoClick = { nuevaUrl ->
                        selectedVideoUrl = nuevaUrl
                    }
                )
            }
        }
    }
}

@Composable
fun SearchScreen(
    searchQuery: String,
    isSearching: Boolean,
    videoList: List<VideoItem>,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onVideoClick: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121212))
            .systemBarsPadding()
            .padding(16.dp)
    ) {
        // Barra de búsqueda
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Buscar...", color = Color.Gray) },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = Color.DarkGray,
                unfocusedBorderColor = Color.DarkGray,
                cursorColor = Color.White
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() })
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Indicador de carga o Lista de resultados
        if (isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(videoList) { video ->
                    VideoCard(video = video, onClick = { onVideoClick(video.url) })
                }
            }
        }
    }
}

@Composable
fun VideoCard(video: VideoItem, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
        shape = RoundedCornerShape(12.dp) // Bordes un poco más redondeados
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            // Imagen de miniatura a la izquierda
            AsyncImage(
                model = video.thumbnailUrl,
                contentDescription = "Miniatura del video",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(120.dp)
                    .height(90.dp)
                    .clip(RoundedCornerShape(8.dp))
            )

            Spacer(modifier = Modifier.width(12.dp))

            // Textos a la derecha
            Column(
                modifier = Modifier
                    .weight(1f) // Ocupa el espacio restante
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = video.title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis // Pone "..." si el texto es muy largo
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = video.uploader,
                    color = Color.LightGray,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

fun startDownload(context: Context, url: String, title: String, isVideo: Boolean) {
    try {
        // Limpiamos el título de caracteres inválidos para nombres de archivo
        val cleanTitle = title.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val extension = if (isVideo) "mp4" else "m4a"
        val fileName = "$cleanTitle.$extension"
        val directory = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC

        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            .setDescription("Descargando desde DownTube")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(directory, fileName)
            // Agregamos las cabeceras de NewPipe para que YouTube no rechace la descarga
            .addRequestHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")

        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        downloadManager.enqueue(request)

        Toast.makeText(context, "Descarga iniciada...", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, "Error al iniciar descarga", Toast.LENGTH_SHORT).show()
    }
}

@SuppressLint("MissingPermission")
fun downloadAndTagAudio(context: Context, audioUrl: String, imageUrl: String, title: String) {
    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channelId = "downtube_audio_channel"

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(channelId, "Descargas de Audio", NotificationManager.IMPORTANCE_LOW)
        notificationManager.createNotificationChannel(channel)
    }

    val notificationId = title.hashCode()
    val builder = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setContentText("Conectando con el servidor...")
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setOngoing(true)
        .setOnlyAlertOnce(true)

    notificationManager.notify(notificationId, builder.build())

    CoroutineScope(Dispatchers.IO).launch {
        try {
            val client = OkHttpClient()
            val cleanTitle = title.replace(Regex("[\\\\/:*?\"<>|]"), "_")

            // 1. Archivos temporales para manipularlos con Jaudiotagger
            val tempAudio = File(context.cacheDir, "$cleanTitle.m4a")
            val tempImage = File(context.cacheDir, "cover.jpg")

            // 2. Descarga del Audio al archivo temporal (con progreso)
            val audioReq = Request.Builder()
                .url(audioUrl)
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0")
                .build()

            client.newCall(audioReq).execute().use { response ->
                val body = response.body ?: throw Exception("Respuesta vacía")
                val totalBytes = body.contentLength()
                val input = body.byteStream()

                FileOutputStream(tempAudio).use { output ->
                    val buffer = ByteArray(8 * 1024)
                    var bytesRead: Int
                    var downloadedBytes = 0L
                    var lastUpdateTime = 0L

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        downloadedBytes += bytesRead

                        val now = System.currentTimeMillis()
                        if (now - lastUpdateTime > 500) {
                            val progress = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt() else 0
                            builder.setProgress(100, progress, totalBytes <= 0L)
                                .setContentText("Descargando: $progress%")
                            notificationManager.notify(notificationId, builder.build())
                            lastUpdateTime = now
                        }
                    }
                }
            } // El cierre de 'use' garantiza que el archivo se guardó completamente en disco

            // 3. Descarga de la Imagen
            builder.setProgress(0, 0, true).setContentText("Procesando metadatos...")
            notificationManager.notify(notificationId, builder.build())

            val imageReq = Request.Builder().url(imageUrl).build()
            client.newCall(imageReq).execute().use { response ->
                FileOutputStream(tempImage).use { output ->
                    response.body?.byteStream()?.copyTo(output)
                }
            }

            // 4. Inyección de Metadatos (Bloque defensivo)
            try {
                val audioFile = AudioFileIO.read(tempAudio)
                val tag = audioFile.tagOrCreateAndSetDefault
                tag.setField(FieldKey.TITLE, title)
                val artwork = ArtworkFactory.createArtworkFromFile(tempImage)
                tag.setField(artwork)
                audioFile.commit()
                Log.d("DownTube", "Carátula inyectada exitosamente")
            } catch (e: Exception) {
                // Si esto falla, imprimimos el error pero NO detenemos el guardado
                Log.e("DownTube", "No se pudo inyectar la carátula (ignorado): ${e.message}")
            }

            // 5. Mover el archivo final a MediaStore (Música)
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "$cleanTitle.m4a")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/DownTube")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)

            if (uri != null) {
                resolver.openOutputStream(uri).use { output ->
                    tempAudio.inputStream().use { input -> input.copyTo(output!!) }
                }
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }

            // Limpieza
            tempAudio.delete()
            tempImage.delete()

            // 6. Finalizar Notificación (Solución al "congelamiento")
            builder.setContentText("¡Descarga completada!")
                .setProgress(0, 0, false)
                .setOngoing(false) // Permite deslizarla
                .setAutoCancel(true) // Desaparece si el usuario la toca

            notificationManager.notify(notificationId, builder.build())

            // Opcional: Si prefieres que la notificación desaparezca sola tras 3 segundos:
            // kotlinx.coroutines.delay(3000)
            // notificationManager.cancel(notificationId)

        } catch (e: Exception) {
            Log.e("DownTube", "Error real en descarga: ${e.stackTraceToString()}")
            builder.setContentText("Error en la descarga")
                .setProgress(0, 0, false)
                .setOngoing(false)
                .setAutoCancel(true)
            notificationManager.notify(notificationId, builder.build())
        }
    }
}

@Composable
fun DetailScreen(
    videoUrl: String,
    onBack: () -> Unit,
    onRelatedVideoClick: (String) -> Unit
) {
    val context = LocalContext.current // Necesario para el DownloadManager

    var isLoading by remember { mutableStateOf(true) }
    var title by remember { mutableStateOf("") }
    var uploader by remember { mutableStateOf("") }
    var thumbnailUrl by remember { mutableStateOf("") }
    var showModal by remember { mutableStateOf(false) }

    var mp4Url by remember { mutableStateOf<String?>(null) }
    var relatedVideos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }

    // Listas para las opciones del modal
    var videoOptions by remember { mutableStateOf<List<StreamOption>>(emptyList()) }
    var audioOptions by remember { mutableStateOf<List<StreamOption>>(emptyList()) }

    LaunchedEffect(videoUrl) {
        isLoading = true
        withContext(Dispatchers.IO) {
            try {
                val extractor = ServiceList.YouTube.getStreamExtractor(videoUrl)
                extractor.fetchPage()

                title = extractor.name
                uploader = extractor.uploaderName
                thumbnailUrl = extractor.thumbnails.firstOrNull()?.url ?: ""
                mp4Url = extractor.videoStreams.firstOrNull()?.content

                // Asigna directamente aquí
                videoOptions = extractor.videoStreams
                    .filter { it.format?.suffix?.lowercase() == "mp4" }
                    .map { StreamOption(it.content, "${it.resolution} (MP4)", isVideo = true) }
                    .distinctBy { it.label } // Evita resoluciones duplicadas

                audioOptions = extractor.audioStreams
                    .filter { it.format?.suffix?.lowercase() == "m4a" }
                    .map { StreamOption(it.content, "M4A (${it.averageBitrate} kbps)", isVideo = false) }

                // Items relacionados a la busqueda
                val related = extractor.relatedItems?.items
                    ?.filterIsInstance<StreamInfoItem>()
                    ?.map { item ->
                        VideoItem(
                            title = item.name,
                            uploader = item.uploaderName,
                            url = item.url,
                            thumbnailUrl = item.thumbnails.firstOrNull()?.url ?: ""
                        )
                    } ?: emptyList()

                relatedVideos = related
                isLoading = false
            } catch (e: Exception) {
                // 1. Imprimimos el error real en consola
                Log.e("DownTube", "Error extrayendo opciones: ${e.message}")

                // 2. Detenemos la rueda de carga para no bloquear la interfaz
                isLoading = false

                // 3. (Opcional pero recomendado) Volvemos al hilo principal para mostrar un mensajito
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Error al cargar el video", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121212))
            .systemBarsPadding()
    ) {
        // Barra superior
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Volver", tint = Color.White)
            }
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        } else {
            // Reproductor Anclado en la parte superior
            if (mp4Url != null) {
                VideoPlayer(videoUrl = mp4Url!!)
            } else {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                )
            }

            // Todo el contenido debajo será deslizable
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp)
            ) {
                // El primer elemento es la información del video actual
                item {
                    Text(text = title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = uploader, color = Color.Gray, fontSize = 16.sp)

                    Spacer(modifier = Modifier.height(24.dp))

                    Button(
                        onClick = { showModal = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E1E1E))
                    ) {
                        Text("Descargar", color = Color.White, fontSize = 16.sp)
                    }

                    Spacer(modifier = Modifier.height(32.dp))

                    // Título de la sección de relacionados
                    Text("Sugeridos", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(16.dp))
                }

                // Inyectamos la lista de videos relacionados usando la tarjeta que ya diseñaste
                items(relatedVideos) { video ->
                    VideoCard(video = video, onClick = { onRelatedVideoClick(video.url) })
                    Spacer(modifier = Modifier.height(12.dp)) // Espaciado entre tarjetas
                }
            }
        }
    }

    // Modal de descarga
    if (showModal) {
        AlertDialog(
            onDismissRequest = { showModal = false },
            containerColor = Color(0xFF1E1E1E), // Fondo gris muy oscuro
            title = {
                Text("Descargar Contenido", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // SECCIÓN DE VIDEO
                    if (videoOptions.isNotEmpty()) {
                        item {
                            Text("VIDEO", color = Color.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                        items(videoOptions) { option ->
                            OutlinedButton(
                                onClick = {
                                    startDownload(context, option.url, title, option.isVideo)
                                    showModal = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                            ) {
                                Text(option.label)
                            }
                        }
                    }

                    // SECCIÓN DE AUDIO
                    if (audioOptions.isNotEmpty()) {
                        item {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("AUDIO", color = Color.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                        items(audioOptions) { option ->
                            OutlinedButton(
                                onClick = {
                                    downloadAndTagAudio(context, option.url, thumbnailUrl, title)
                                    showModal = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                            ) {
                                Text(option.label)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModal = false }) {
                    Text("Cancelar", color = Color.DarkGray)
                }
            }
        )
    }
}

@Composable
fun VideoPlayer(videoUrl: String) {
    val context = LocalContext.current

    // Estado para guardar nuestro "Control Remoto"
    var controller by remember { mutableStateOf<MediaController?>(null) }

    // Conectamos la interfaz visual con el servicio en segundo plano
    DisposableEffect(Unit) {
        // Le decimos a dónde debe conectarse (a tu PlaybackService)
        val sessionToken = SessionToken(context, ComponentName(context, PlaybackService::class.java))

        // Iniciamos la conexión asíncrona
        val controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()

        controllerFuture.addListener(
            {
                val mediaController = controllerFuture.get()
                controller = mediaController

                // Una vez conectados, le enviamos el video al servicio
                val mediaItem = MediaItem.fromUri(videoUrl)
                mediaController.setMediaItem(mediaItem)
                mediaController.prepare()
                mediaController.playWhenReady = true // Autoplay
            },
            ContextCompat.getMainExecutor(context)
        )

        onDispose {
            // Cuando sales de la pantalla, desconectamos el control remoto,
            // pero OJO: ¡No detenemos el reproductor del servicio!
            MediaController.releaseFuture(controllerFuture)
            controller?.release()
        }
    }

    // Mientras se conecta, mostramos un pequeño indicador de carga
    if (controller == null) {
        Box(
            modifier = Modifier.fillMaxWidth().height(220.dp),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = Color.White)
        }
    } else {
        // Incrustamos la vista clásica y le pasamos nuestro controlador
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = controller
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
        )
    }
}