package com.example.downtube

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private val Bg = Color(0xFF121212)
private val CardBg = Color(0xFF1E1E1E)

@UnstableApi
class MainActivity : ComponentActivity() {
    private val vm: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (!granted) Toast.makeText(context, "Las notificaciones son necesarias para ver las descargas", Toast.LENGTH_SHORT).show()
                }
                LaunchedEffect(Unit) {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                    if (!granted) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            var searchQuery by rememberSaveable { mutableStateOf("") }
            var isSearching by remember { mutableStateOf(false) }
            var videoList by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
            var showDetail by rememberSaveable { mutableStateOf(false) }
            var hasSearched by rememberSaveable { mutableStateOf(false) }
            val searchHistory = remember { SearchHistory(context) }
            var history by remember { mutableStateOf(searchHistory.load()) }
            var homeFeed by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
            var homeLoading by remember { mutableStateOf(true) }

            LaunchedEffect(Unit) {
                homeFeed = withContext(Dispatchers.IO) { runCatching { loadHomeFeed(history) }.getOrDefault(emptyList()) }
                homeLoading = false
            }

            fun performSearch(query: String) {
                if (query.isBlank()) return
                history = searchHistory.add(query)
                hasSearched = true
                isSearching = true
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val extractor = ServiceList.YouTube.getSearchExtractor(query)
                        extractor.fetchPage()
                        val results = extractor.initialPage.items
                            .filterIsInstance<StreamInfoItem>()
                            .map { it.toVideoItem() }
                        withContext(Dispatchers.Main) { videoList = results; isSearching = false }
                    } catch (e: Exception) {
                        Log.e("DownTube", "Error en búsqueda: ${e.message}")
                        withContext(Dispatchers.Main) { isSearching = false }
                    }
                }
            }

            BackHandler(enabled = vm.isFullscreen || showDetail) {
                if (vm.isFullscreen) vm.isFullscreen = false else showDetail = false
            }
            LaunchedEffect(vm.isFullscreen) { applyFullscreen(vm.isFullscreen) }

            Box(Modifier.fillMaxSize().background(Bg)) {
                if (!showDetail) {
                    Column(Modifier.fillMaxSize().systemBarsPadding()) {
                        SearchScreen(
                            modifier = Modifier.weight(1f),
                            searchQuery = searchQuery,
                            isSearching = isSearching,
                            videoList = videoList,
                            showHome = searchQuery.isBlank() || !hasSearched,
                            history = history,
                            homeFeed = homeFeed,
                            homeLoading = homeLoading,
                            onHistoryClick = { searchQuery = it; performSearch(it) },
                            onHistoryRemove = { history = searchHistory.remove(it) },
                            onQueryChange = { searchQuery = it },
                            onSearch = { performSearch(searchQuery) },
                            onVideoClick = { url -> vm.open(url); showDetail = true }
                        )
                        if (vm.details != null) {
                            MiniPlayer(vm, onExpand = { showDetail = true })
                        }
                    }
                } else {
                    DetailScreen(
                        vm = vm,
                        onBack = { showDetail = false },
                        onRelatedClick = { url -> vm.open(url) }
                    )
                }
            }
        }
    }

    private fun applyFullscreen(fullscreen: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

// ---------------------------------------------------------------- Búsqueda

@Composable
fun SearchScreen(
    modifier: Modifier = Modifier,
    searchQuery: String,
    isSearching: Boolean,
    videoList: List<VideoItem>,
    showHome: Boolean,
    history: List<String>,
    homeFeed: List<VideoItem>,
    homeLoading: Boolean,
    onHistoryClick: (String) -> Unit,
    onHistoryRemove: (String) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onVideoClick: (String) -> Unit
) {
    Column(modifier.fillMaxWidth().padding(16.dp)) {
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
        Spacer(Modifier.height(16.dp))
        if (isSearching || (showHome && homeLoading && history.isEmpty())) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        } else if (showHome) {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (history.isNotEmpty()) {
                    item { Text("Búsquedas recientes", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                    items(history, key = { "h_$it" }) { q ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onHistoryClick(q) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.History, null, tint = Color.Gray)
                            Spacer(Modifier.width(12.dp))
                            Text(q, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { onHistoryRemove(q) }) {
                                Icon(Icons.Default.Close, "Quitar", tint = Color.Gray)
                            }
                        }
                    }
                }
                if (homeFeed.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        Text("Recomendados", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    items(homeFeed, key = { "v_${it.url}" }) { video ->
                        VideoCard(video) { onVideoClick(video.url) }
                    }
                } else if (homeLoading) {
                    item { CircularProgressIndicator(color = Color.White) }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(videoList, key = { it.url }) { video ->
                    VideoCard(video) { onVideoClick(video.url) }
                }
            }
        }
    }
}

@Composable
fun VideoCard(video: VideoItem, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = CardBg),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(8.dp)) {
            AsyncImage(
                model = video.thumbnailUrl,
                contentDescription = "Miniatura del video",
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(120.dp).height(90.dp).clip(RoundedCornerShape(8.dp))
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(video.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Text(video.uploader, color = Color.LightGray, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------------------------------------------------------- Mini reproductor

@Composable
fun MiniPlayer(vm: PlayerViewModel, onExpand: () -> Unit) {
    val d = vm.details ?: return
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF2A2A2A))
            .clickable { onExpand() }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = d.thumbnailUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(width = 80.dp, height = 45.dp).clip(RoundedCornerShape(6.dp))
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(d.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(d.uploader, color = Color.LightGray, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { vm.togglePlay() }) {
            Icon(if (vm.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproducir/Pausar", tint = Color.White)
        }
        IconButton(onClick = { vm.close() }) {
            Icon(Icons.Default.Close, "Cerrar", tint = Color.White)
        }
    }
}

// ---------------------------------------------------------------- Detalle + reproductor

@UnstableApi
@Composable
fun DetailScreen(vm: PlayerViewModel, onBack: () -> Unit, onRelatedClick: (String) -> Unit) {
    val context = LocalContext.current
    val d = vm.details
    val fullscreen = vm.isFullscreen
    var showDownloads by remember { mutableStateOf(false) }

    // El reproductor siempre es el mismo elemento de la composición, para no reiniciarse al maximizar.
    Column(
        Modifier.fillMaxSize().let { if (fullscreen) it.background(Color.Black) else it.systemBarsPadding() }
    ) {
        if (d != null && !vm.isLoading) {
            PlayerSurface(
                vm, d,
                if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                onBack = { if (vm.isFullscreen) vm.isFullscreen = false else onBack() }
            )
        } else if (!fullscreen) {
            // Cargando o con error: caja negra con el botón de volver superpuesto
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
                BackButton(onBack, Modifier.align(Alignment.TopStart).padding(8.dp))
                if (vm.isLoading) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                } else {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No se pudo cargar el video", color = Color.White)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { vm.retry() }) { Text("Reintentar") }
                    }
                }
            }
        }

        if (!fullscreen && d != null && !vm.isLoading) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                item {
                    Text(d.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(d.uploader, color = Color.Gray, fontSize = 16.sp)
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = { showDownloads = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = CardBg)
                    ) { Text("Descargar", color = Color.White, fontSize = 16.sp) }
                    Spacer(Modifier.height(32.dp))
                    Text("Sugeridos", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(16.dp))
                }
                items(d.related + vm.moreVideos, key = { it.url }) { video ->
                    VideoCard(video) { onRelatedClick(video.url) }
                    Spacer(Modifier.height(12.dp))
                }
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        when {
                            vm.isLoadingMore -> CircularProgressIndicator(color = Color.White)
                            vm.canLoadMore -> OutlinedButton(
                                onClick = { vm.loadMore() },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                            ) { Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Cargar más videos") }
                            else -> Text("No hay más videos", color = Color.Gray)
                        }
                    }
                }
            }
        }
    }

    if (showDownloads && d != null) {
        DownloadDialog(d, onDismiss = { showDownloads = false }) { option ->
            DownloadService.enqueue(context, d.title, d.thumbnailUrl, option)
            Toast.makeText(context, "Añadido a descargas", Toast.LENGTH_SHORT).show()
            showDownloads = false
        }
    }
}

private enum class Picker { QUALITY, AUDIO, SUBTITLES }

@UnstableApi
@Composable
fun PlayerSurface(vm: PlayerViewModel, d: VideoDetails, modifier: Modifier, onBack: () -> Unit) {
    val controller = vm.controller
    var controlsVisible by remember { mutableStateOf(true) }
    var picker by remember { mutableStateOf<Picker?>(null) }

    Box(modifier.background(Color.Black)) {
        if (controller == null) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
        } else {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = controller
                        setFullscreenButtonClickListener { vm.isFullscreen = !vm.isFullscreen }
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                            controlsVisible = v == View.VISIBLE
                        })
                    }
                },
                update = { it.player = controller },
                modifier = Modifier.fillMaxSize()
            )

            if (vm.playbackError) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No se pudo reproducir el video", color = Color.White)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { vm.reload() }) { Text("Recargar") }
                }
            }

            if (controlsVisible) {
                BackButton(onBack, Modifier.align(Alignment.TopStart).padding(8.dp))
                Row(
                    Modifier.align(Alignment.TopEnd).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OverlayChip("↻ Recargar") { vm.reload() }
                    OverlayChip(vm.selectedQuality?.label ?: "Calidad") { picker = Picker.QUALITY }
                    if (d.audioTracks.size > 1) OverlayChip("Audio") { picker = Picker.AUDIO }
                    if (d.subtitles.isNotEmpty()) {
                        OverlayChip(if (vm.selectedSubtitle == null) "Subtítulos" else "CC: ${vm.selectedSubtitle!!.languageTag}") {
                            picker = Picker.SUBTITLES
                        }
                    }
                }
            }
        }
    }

    when (picker) {
        Picker.QUALITY -> {
            val list = d.qualities
            PickerDialog(
                "Calidad", list.map { it.label + if (it.videoOnly) " (HD)" else "" },
                list.indexOfFirst { it.url == vm.selectedQuality?.url },
                onPick = { vm.selectQuality(list[it]); picker = null },
                onDismiss = { picker = null }
            )
        }
        Picker.AUDIO -> PickerDialog(
            "Idioma de audio", d.audioTracks.map { it.label },
            d.audioTracks.indexOfFirst { it.id == vm.selectedAudioId },
            onPick = { vm.selectAudio(d.audioTracks[it].id); picker = null },
            onDismiss = { picker = null }
        )
        Picker.SUBTITLES -> PickerDialog(
            "Subtítulos", listOf("Desactivados") + d.subtitles.map { it.label },
            if (vm.selectedSubtitle == null) 0 else d.subtitles.indexOf(vm.selectedSubtitle) + 1,
            onPick = { vm.selectSubtitle(if (it == 0) null else d.subtitles[it - 1]); picker = null },
            onDismiss = { picker = null }
        )
        null -> {}
    }
}

@Composable
private fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(40.dp).background(Color.Black.copy(alpha = 0.5f), CircleShape)
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver", tint = Color.White)
    }
}

@Composable
private fun OverlayChip(text: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = Color.Black.copy(alpha = 0.6f),
        shape = RoundedCornerShape(16.dp)
    ) {
        Text(text, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
    }
}

@Composable
private fun PickerDialog(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                items(items.size) { i ->
                    TextButton(onClick = { onPick(i) }, modifier = Modifier.fillMaxWidth()) {
                        Text(items[i], color = Color.White, modifier = Modifier.weight(1f))
                        if (i == selectedIndex) Icon(Icons.Default.Check, null, tint = Color.White)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar", color = Color.Gray) } }
    )
}

@Composable
private fun DownloadDialog(d: VideoDetails, onDismiss: () -> Unit, onPick: (DownloadOption) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        title = { Text("Descargar contenido", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 450.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (d.videoDownloads.isNotEmpty()) {
                    item { Text("VIDEO", color = Color.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    items(d.videoDownloads) { o ->
                        OutlinedButton(onClick = { onPick(o) }, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) { Text(o.label) }
                    }
                }
                if (d.audioDownloads.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        Text("AUDIO", color = Color.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    items(d.audioDownloads) { o ->
                        OutlinedButton(onClick = { onPick(o) }, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) { Text(o.label) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancelar", color = Color.Gray) } }
    )
}
