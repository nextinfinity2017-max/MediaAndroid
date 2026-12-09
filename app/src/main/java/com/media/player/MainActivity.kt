package com.media.player

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.util.Size
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Section { PHOTOS, VIDEOS, MUSIC, BROWSER, DOWNLOADS }
private data class Entry(val uri: Uri, val title: String, val folder: String, val date: Long, val artist: String = "")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MediaHome() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MediaHome() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var section by remember { mutableStateOf(Section.PHOTOS) }
    var photos by remember { mutableStateOf(emptyList<Entry>()) }
    var videos by remember { mutableStateOf(emptyList<Entry>()) }
    var music by remember { mutableStateOf(emptyList<Entry>()) }
    var search by remember { mutableStateOf("") }
    var foldersMode by remember { mutableStateOf(false) }
    var groupPhotosByDate by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf<String?>(null) }
    var newestFirst by remember { mutableStateOf(true) }
    var dark by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Entry?>(null) }

    fun scan() {
        loading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                Triple(
                    scanStore(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false),
                    scanStore(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, false),
                    scanStore(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true)
                )
            }
            photos = result.first
            videos = result.second
            music = result.third
            loading = false
        }
    }

    val requestedPermissions = if (Build.VERSION.SDK_INT >= 33) arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_AUDIO
    ) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { scan() }
    LaunchedEffect(Unit) {
        if (requestedPermissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) scan()
        else permissionRequest.launch(requestedPermissions)
    }

    val source = when (section) {
        Section.PHOTOS -> photos
        Section.VIDEOS -> videos
        Section.MUSIC -> music
        else -> emptyList()
    }
    val visible = source.filter {
        (folder == null || it.folder == folder) &&
            (it.title.contains(search, true) || it.folder.contains(search, true) || it.artist.contains(search, true))
    }.let { if (newestFirst) it.sortedByDescending(Entry::date) else it.sortedBy(Entry::date) }

    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Media", fontWeight = FontWeight.Bold) },
                    actions = {
                        IconButton(onClick = { dark = !dark }) { Icon(if (dark) Icons.Default.LightMode else Icons.Default.DarkMode, "Theme") }
                        IconButton(onClick = { scan() }) { Icon(Icons.Default.Refresh, "Refresh") }
                    }
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(section == Section.PHOTOS, { section = Section.PHOTOS; folder = null }, icon = { Icon(Icons.Default.PhotoLibrary, null) }, label = { Text("Photos") })
                    NavigationBarItem(section == Section.VIDEOS, { section = Section.VIDEOS; folder = null }, icon = { Icon(Icons.Default.VideoLibrary, null) }, label = { Text("Videos") })
                    NavigationBarItem(section == Section.MUSIC, { section = Section.MUSIC; folder = null }, icon = { Icon(Icons.Default.MusicNote, null) }, label = { Text("Music") })
                    NavigationBarItem(section == Section.BROWSER, { section = Section.BROWSER; folder = null }, icon = { Icon(Icons.Default.Language, null) }, label = { Text("Browser") })
                    NavigationBarItem(section == Section.DOWNLOADS, { section = Section.DOWNLOADS; folder = null }, icon = { Icon(Icons.Default.Download, null) }, label = { Text("Downloads") })
                }
            }
        ) { inset ->
            Column(Modifier.fillMaxSize().padding(inset).padding(horizontal = 12.dp)) {
                if (section == Section.BROWSER) { BrowserScreen(onOpenDownloads = { section = Section.DOWNLOADS }) }
                else if (section == Section.DOWNLOADS) { DownloadsScreen() }
                else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = search, onValueChange = { search = it },
                        modifier = Modifier.weight(1f), singleLine = true,
                        placeholder = { Text("Search") },
                        leadingIcon = { Icon(Icons.Default.Search, null) }
                    )
                    IconButton(onClick = { newestFirst = !newestFirst }) { Icon(Icons.Default.Sort, "Sort by date") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = !foldersMode, onClick = { foldersMode = false; folder = null }, label = { Text("All") })
                    FilterChip(selected = foldersMode, onClick = { foldersMode = true; folder = null }, label = { Text("Folders") })
                    if (folder != null) TextButton(onClick = { folder = null }) { Text("All folders") }
                    if (section == Section.PHOTOS) FilterChip(selected = groupPhotosByDate, onClick = { groupPhotosByDate = !groupPhotosByDate; foldersMode = false; folder = null }, label = { Text("By date") })
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (foldersMode && folder == null) {
                    val grouped = source.groupBy { it.folder }.toSortedMap()
                    if (grouped.isEmpty()) EmptyMessage("No folders or media found")
                    else LazyVerticalGrid(
                        columns = GridCells.Adaptive(145.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        items(grouped.keys.toList()) { name ->
                            ElevatedCard(Modifier.fillMaxWidth().clickable { folder = name }) {
                                Column(Modifier.padding(14.dp)) {
                                    Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                    Text("${grouped[name]?.size ?: 0} items", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                } else if (section == Section.PHOTOS && groupPhotosByDate) {
                    val groupedByMonth = visible.groupBy { SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date(it.date * 1000)) }
                    if (groupedByMonth.isEmpty()) EmptyMessage("No photos found")
                    else LazyColumn {
                        groupedByMonth.forEach { (month, entries) ->
                            item(key = "header_" + month) {
                                Text(month, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp))
                            }
                            items(entries, key = { it.uri.toString() }) { photo ->
                                ListItem(
                                    headlineContent = { Text(photo.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = { Text(SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(photo.date * 1000))) },
                                    leadingContent = { MediaThumbnail(photo, false, Modifier.size(64.dp).clip(RoundedCornerShape(8.dp))) },
                                    modifier = Modifier.clickable { selected = photo }
                                )
                            }
                        }
                    }
                } else if (section == Section.MUSIC) {
                    if (visible.isEmpty()) EmptyMessage("No music found")
                    else LazyColumn {
                        items(visible, key = { it.uri.toString() }) { item ->
                            ListItem(
                                headlineContent = { Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(item.artist.ifBlank { item.folder }) },
                                leadingContent = { Icon(Icons.Default.Album, null) },
                                trailingContent = { IconButton(onClick = { selected = item }) { Icon(Icons.Default.PlayArrow, "Play") } },
                                modifier = Modifier.clickable { selected = item }
                            )
                            HorizontalDivider()
                        }
                    }
                } else if (visible.isEmpty()) EmptyMessage("No media found. Check media permissions.")
                else LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    items(visible, key = { it.uri.toString() }) { item ->
                        Column(Modifier.clickable { selected = item }) {
                            MediaThumbnail(
                                item = item,
                                isVideo = section == Section.VIDEOS,
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp))
                            )
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            Text(SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(item.date * 1000)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                }
            }
        }
        selected?.let { item ->
            when (section) {
                Section.PHOTOS -> PhotoViewer(item, visible, onClose = { selected = null }, onChoose = { selected = it })
                Section.VIDEOS -> VideoViewer(item, onClose = { selected = null })
                Section.MUSIC -> AudioViewer(item, visible, onClose = { selected = null })
                else -> Unit
            }
        }
    }
}

private fun scanStore(context: android.content.Context, collection: Uri, audio: Boolean): List<Entry> {
    val projection = mutableListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.RELATIVE_PATH)
    if (audio) projection.add(MediaStore.Audio.Media.ARTIST)
    val entries = mutableListOf<Entry>()
    context.contentResolver.query(collection, projection.toTypedArray(), null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { cursor ->
        val id = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val name = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val date = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
        val path = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
        val artist = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
        while (cursor.moveToNext()) {
            val uri = ContentUris.withAppendedId(collection, cursor.getLong(id))
            val relative = if (path >= 0) cursor.getString(path).orEmpty().trimEnd('/') else ""
            val dir = relative.substringAfterLast('/').ifBlank { "Internal storage" }
            entries.add(Entry(uri, cursor.getString(name).orEmpty(), dir, cursor.getLong(date), if (artist >= 0) cursor.getString(artist).orEmpty() else ""))
        }
    }
    return entries
}


@Composable
private fun MediaThumbnail(item: Entry, isVideo: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, item.uri, isVideo) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(item.uri, Size(512, 512), null)
                } else {
                    val id = item.uri.lastPathSegment?.toLongOrNull() ?: return@runCatching null
                    if (isVideo) {
                        @Suppress("DEPRECATION")
                        MediaStore.Video.Thumbnails.getThumbnail(context.contentResolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                    } else {
                        @Suppress("DEPRECATION")
                        MediaStore.Images.Thumbnails.getThumbnail(context.contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
                    }
                }
            }.getOrNull()
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(bitmap!!.asImageBitmap(), contentDescription = item.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(
                imageVector = if (isVideo) Icons.Default.PlayCircle else Icons.Default.Image,
                contentDescription = item.title,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(42.dp)
            )
        }
        if (isVideo) {
            Icon(Icons.Default.PlayCircleFilled, contentDescription = "Video", tint = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
        }
    }
}

@Composable
private fun EmptyMessage(message: String) {
    Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun PhotoViewer(item: Entry, items: List<Entry>, onClose: () -> Unit, onChoose: (Entry) -> Unit) {
    var scale by remember(item.uri) { mutableFloatStateOf(1f) }
    var offsetX by remember(item.uri) { mutableFloatStateOf(0f) }
    var offsetY by remember(item.uri) { mutableFloatStateOf(0f) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offsetX += pan.x
        offsetY += pan.y
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().padding(0.dp).clip(RoundedCornerShape(0.dp))) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color.Black)) {
                AsyncImage(
                    model = item.uri,
                    contentDescription = item.title,
                    modifier = Modifier.fillMaxSize()
                        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offsetX; translationY = offsetY }
                        .transformable(transform),
                    contentScale = ContentScale.Fit
                )
                IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(top = 28.dp, end = 12.dp)) {
                    Icon(Icons.Default.Close, "Close", tint = Color.White)
                }
                val index = items.indexOfFirst { it.uri == item.uri }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding().padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(item.title, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1)
                    TextButton(onClick = { if (index > 0) onChoose(items[index - 1]) }) { Text("‹", color = Color.White) }
                    TextButton(onClick = { if (index < items.lastIndex) onChoose(items[index + 1]) }) { Text("›", color = Color.White) }
                }
            }
        }
    }
}
@Composable
private fun VideoViewer(item: Entry, onClose: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("video_positions", 0) }
    val player = remember(item.uri) {
        androidx.media3.exoplayer.ExoPlayer.Builder(context).build().apply {
            setMediaItem(androidx.media3.common.MediaItem.fromUri(item.uri))
            prepare()
            val saved = prefs.getLong(item.uri.toString(), 0L)
            if (saved > 0L) seekTo(saved)
            playWhenReady = true
        }
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    androidx.media3.ui.PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                        controllerAutoShow = true
                        resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) {
                TextButton(onClick = { player.seekTo(0L) }) { Text("Restart", color = Color.White) }
                IconButton(onClick = {
                    prefs.edit().putLong(item.uri.toString(), player.currentPosition).apply()
                    onClose()
                }) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
            }
        }
    }
    DisposableEffect(player) {
        onDispose {
            prefs.edit().putLong(item.uri.toString(), player.currentPosition).apply()
            player.release()
        }
    }
}
@Composable
private fun AudioViewer(item: Entry, playlist: List<Entry>, onClose: () -> Unit) {
    val context = LocalContext.current
    val player = remember { PlaybackEngine.get(context) }
    LaunchedEffect(item.uri, playlist) {
        androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))
        val mediaItems = playlist.map { track ->
            androidx.media3.common.MediaItem.Builder()
                .setUri(track.uri)
                .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist).build())
                .build()
        }
        player.setMediaItems(mediaItems)
        player.seekTo(playlist.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0), 0L)
        player.prepare()
        player.playWhenReady = true
    }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var currentIndex by remember { mutableIntStateOf(playlist.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(androidx.media3.common.Player.REPEAT_MODE_OFF) }
    var lyrics by remember { mutableStateOf<String?>(null) }
    var lyricLoading by remember { mutableStateOf(true) }
    var showQueue by remember { mutableStateOf(false) }
    val current = playlist.getOrNull(currentIndex) ?: item
    val cover by produceState<Bitmap?>(initialValue = null, current.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, current.uri)
                    retriever.embeddedPicture?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
                } finally { retriever.release() }
            }.getOrNull()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.takeIf { it > 0L } ?: 0L
            currentIndex = player.currentMediaItemIndex.coerceIn(0, (playlist.size - 1).coerceAtLeast(0))
            kotlinx.coroutines.delay(500)
        }
    }
    LaunchedEffect(current.title, current.artist) {
        lyricLoading = true
        lyrics = withContext(Dispatchers.IO) {
            runCatching {
                val query = "https://lrclib.net/api/get?track_name=" +
                    java.net.URLEncoder.encode(current.title.substringBeforeLast('.', current.title), "UTF-8") +
                    "&artist_name=" + java.net.URLEncoder.encode(current.artist, "UTF-8")
                val connection = java.net.URL(query).openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 7000
                connection.readTimeout = 7000
                try {
                    val json = org.json.JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    json.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                        ?: json.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
                } finally { connection.disconnect() }
            }.getOrNull()
        }
        lyricLoading = false
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Now Playing", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showQueue = !showQueue }) { Icon(Icons.Default.QueueMusic, "Playlist") }
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
                }
                if (showQueue) {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(playlist) { track ->
                            ListItem(
                                headlineContent = { Text(track.title, maxLines = 1) },
                                supportingContent = { Text(track.artist.ifBlank { track.folder }) },
                                leadingContent = { Icon(Icons.Default.MusicNote, null) },
                                modifier = Modifier.clickable {
                                    player.seekTo(playlist.indexOf(track), 0L)
                                    player.play()
                                    showQueue = false
                                }
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(12.dp))
                    if (cover != null) {
                        Image(cover!!.asImageBitmap(), current.title, Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp)), contentScale = ContentScale.Fit)
                    } else {
                        Surface(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Album, null, modifier = Modifier.size(130.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(current.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, maxLines = 2)
                    Text(current.artist.ifBlank { current.folder }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    if (lyrics != null) {
                        Surface(Modifier.fillMaxWidth().heightIn(max = 100.dp), color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                            Box(Modifier.padding(10.dp), contentAlignment = Alignment.Center) {
                                Text(lyrics!!.lines().firstOrNull { line ->
                                    val match = Regex("^\\[(\\d{2}):(\\d{2})(?:\\.(\\d{2,3}))?]").find(line)
                                    match?.let {
                                        val t = (it.groupValues[1].toLong()*60 + it.groupValues[2].toLong())*1000 +
                                            it.groupValues[3].padEnd(3, '0').take(3).toLongOrNull().orZero()
                                        t >= position - 1500 && t <= position + 1500
                                    } ?: false
                                }?.substringAfter("]")?.takeIf { it.isNotBlank() } ?: lyrics!!.lines().firstOrNull { it.isNotBlank() } ?: "Lyrics", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else {
                        Text(if (lyricLoading) "Loading lyrics…" else "Lyrics not found", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Slider(
                        value = if (duration > 0L) position.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                        onValueChange = { position = it.toLong() },
                        onValueChangeFinished = { player.seekTo(position) },
                        valueRange = 0f..(duration.coerceAtLeast(1L).toFloat())
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatPlayerTime(position), style = MaterialTheme.typography.labelSmall)
                        Text(formatPlayerTime(duration), style = MaterialTheme.typography.labelSmall)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                        IconButton(onClick = { shuffle = !shuffle; player.shuffleModeEnabled = shuffle }) {
                            Icon(Icons.Default.Shuffle, "Shuffle", tint = if (shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { player.seekToPreviousMediaItem() }) { Icon(Icons.Default.SkipPrevious, "Previous", modifier = Modifier.size(38.dp)) }
                        FilledIconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }, modifier = Modifier.size(64.dp)) {
                            Icon(if (player.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", modifier = Modifier.size(38.dp))
                        }
                        IconButton(onClick = { player.seekToNextMediaItem() }) { Icon(Icons.Default.SkipNext, "Next", modifier = Modifier.size(38.dp)) }
                        IconButton(onClick = {
                            repeatMode = when (repeatMode) {
                                androidx.media3.common.Player.REPEAT_MODE_OFF -> androidx.media3.common.Player.REPEAT_MODE_ALL
                                androidx.media3.common.Player.REPEAT_MODE_ALL -> androidx.media3.common.Player.REPEAT_MODE_ONE
                                else -> androidx.media3.common.Player.REPEAT_MODE_OFF
                            }
                            player.repeatMode = repeatMode
                        }) {
                            Icon(Icons.Default.Repeat, "Repeat", tint = if (repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    // Playback is owned by PlaybackService; dismissing this screen leaves audio running.
}

private fun formatPlayerTime(milliseconds: Long): String {
    val total = (milliseconds / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(total / 60L, total % 60L)
}
private fun Long?.orZero(): Long = this ?: 0L
