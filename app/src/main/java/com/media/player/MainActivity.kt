package com.media.player

import android.Manifest
import android.content.ContentUris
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
import androidx.compose.ui.graphics.Color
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

private enum class Section { PHOTOS, VIDEOS, MUSIC }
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
                }
            }
        ) { inset ->
            Column(Modifier.fillMaxSize().padding(inset).padding(horizontal = 12.dp)) {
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
                            AsyncImage(
                                model = item.uri, contentDescription = item.title,
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            Text(SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(item.date * 1000)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun EmptyMessage(message: String) {
    Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun PhotoViewer(item: Entry, items: List<Entry>, onClose: () -> Unit, onChoose: (Entry) -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.Center) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
            }
            AsyncImage(item.uri, item.title, Modifier.fillMaxWidth().weight(1f), contentScale = ContentScale.Fit)
            val index = items.indexOfFirst { it.uri == item.uri }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1)
                TextButton(onClick = { if (index > 0) onChoose(items[index - 1]) }) { Text("Previous") }
                TextButton(onClick = { if (index < items.lastIndex) onChoose(items[index + 1]) }) { Text("Next") }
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
            seekTo(prefs.getLong(item.uri.toString(), 0L))
            playWhenReady = true
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = {
        prefs.edit().putLong(item.uri.toString(), player.currentPosition).apply()
        player.release()
        onClose()
    }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { androidx.media3.ui.PlayerView(it).apply { this.player = player } },
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            )
            Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { player.seekTo(0) }) { Text("Restart") }
                TextButton(onClick = {
                    prefs.edit().putLong(item.uri.toString(), player.currentPosition).apply()
                    player.release()
                    onClose()
                }) { Text("Close") }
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
    val player = remember(item.uri) {
        androidx.media3.exoplayer.ExoPlayer.Builder(context).build().apply {
            setMediaItems(playlist.map { androidx.media3.common.MediaItem.fromUri(it.uri) })
            seekTo(playlist.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0), 0L)
            prepare()
            playWhenReady = true
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = { player.release(); onClose() }) {
        Card {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Album, null, modifier = Modifier.size(68.dp), tint = MaterialTheme.colorScheme.primary)
                Text(item.title, fontWeight = FontWeight.Bold, maxLines = 2)
                Text(item.artist)
                Row {
                    IconButton(onClick = { player.seekToPreviousMediaItem() }) { Icon(Icons.Default.SkipPrevious, "Previous") }
                    IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }) { Icon(if (player.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause") }
                    IconButton(onClick = { player.seekToNextMediaItem() }) { Icon(Icons.Default.SkipNext, "Next") }
                }
                TextButton(onClick = onClose) { Text("Close") }
            }
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
}
