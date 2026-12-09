package com.media.player

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Composable
fun BrowserScreen(onOpenDownloads: () -> Unit) {
    val context = LocalContext.current
    var address by remember { mutableStateOf("https://www.google.com") }
    var currentUrl by remember { mutableStateOf(address) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf(context.getSharedPreferences("browser",0).getStringSet("bookmarks", emptySet())?.toList() ?: emptyList()) }
    val mediaLinks = remember { mutableStateListOf<String>() }
    var tabs by remember { mutableStateOf(listOf("https://www.google.com")) }
    var activeTab by remember { mutableIntStateOf(0) }

    fun addMedia(raw: String) {
        if (raw.isBlank() || raw.startsWith("blob:") || raw.startsWith("data:")) return
        val normalized = raw.substringBefore("#")
        if (!normalized.startsWith("http")) return
        Handler(Looper.getMainLooper()).post {
            if (mediaLinks.none { it == normalized }) {
                mediaLinks.add(0, normalized)
                if (mediaLinks.size > 40) mediaLinks.removeAt(mediaLinks.lastIndex)
            }
        }
    }
    LaunchedEffect(web) {
        while (web != null) {
            web?.evaluateJavascript("(function(){var a=[];document.querySelectorAll('video,audio,source').forEach(function(e){if(e.currentSrc)a.push(e.currentSrc);if(e.src)a.push(e.src)});return JSON.stringify(Array.from(new Set(a)))})()") { value ->
                runCatching {
                    val json = org.json.JSONTokener(value ?: "\\\"[]\\\"").nextValue() as? String ?: "[]"
                    val array = org.json.JSONArray(json)
                    for (i in 0 until array.length()) addMedia(array.optString(i))
                }
            }
            kotlinx.coroutines.delay(2000)
        }
    }
    fun navigate(raw: String) {
        val value = raw.trim()
        if (value.isBlank()) return
        val target = when {
            value.startsWith("http://") || value.startsWith("https://") -> value
            value.contains(".") && !value.contains(" ") -> "https://$value"
            else -> "https://www.google.com/search?q=" + Uri.encode(value)
        }
        address = target
        currentUrl = target
        web?.loadUrl(target)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp, vertical=4.dp), verticalAlignment=Alignment.CenterVertically) {
            OutlinedTextField(address, { address=it }, Modifier.weight(1f), singleLine=true, placeholder={Text("Search or enter address")}, leadingIcon={Icon(Icons.Default.Search,null)})
            IconButton(onClick={ { navigate(address) } }) { Icon(Icons.Default.ArrowForward,"Go") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick={ if(canBack) web?.goBack() }, enabled=canBack) { Icon(Icons.Default.ArrowBack,null) }
            TextButton(onClick={ if(canForward) web?.goForward() }, enabled=canForward) { Icon(Icons.Default.ArrowForward,null) }
            TextButton(onClick={ web?.reload() }) { Icon(Icons.Default.Refresh,null) }
            TextButton(onClick={ showBookmarks=true }) { Icon(Icons.Default.Bookmarks,null) }
            TextButton(onClick={
                val set=(bookmarks + currentUrl).distinct()
                bookmarks=set
                context.getSharedPreferences("browser",0).edit().putStringSet("bookmarks",set.toSet()).apply()
            }) { Icon(Icons.Default.BookmarkAdd,null) }
            TextButton(onClick=onOpenDownloads) { Icon(Icons.Default.Download,null) }
            TextButton(onClick={
                tabs=tabs + "https://www.google.com"; activeTab=tabs.lastIndex
                navigate(tabs.last())
            }) { Icon(Icons.Default.Add,null) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            tabs.forEachIndexed { index, url ->
                FilterChip(selected=index==activeTab, onClick={
                    activeTab=index; address=url; currentUrl=url; web?.loadUrl(url)
                }, label={Text("Tab ${index+1}")})
            }
        }
        if (mediaLinks.isNotEmpty()) {
            Surface(color=MaterialTheme.colorScheme.secondaryContainer, modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal=8.dp, vertical=4.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("Media found on this page (${mediaLinks.size})", Modifier.weight(1f), style=MaterialTheme.typography.titleSmall)
                        TextButton(onClick={mediaLinks.clear()}) { Text("Clear") }
                    }
                    mediaLinks.take(5).forEach { link ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(link.substringAfterLast('/').take(30).ifBlank { link.take(30) }, Modifier.weight(1f), maxLines=1, style=MaterialTheme.typography.bodySmall)
                            TextButton(onClick={
                                MediaDownloadEngine.download(context, link)
                                Toast.makeText(context, "Download queued", Toast.LENGTH_SHORT).show()
                            }) { Text("Download") }
                        }
                    }
                    if(mediaLinks.size>5) Text("And ${mediaLinks.size-5} more…", style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        AndroidView(
            modifier=Modifier.fillMaxSize(),
            factory={ ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled=true
                    settings.domStorageEnabled=true
                    settings.loadsImagesAutomatically=true
                    settings.mediaPlaybackRequiresUserGesture=false
                    settings.javaScriptCanOpenWindowsAutomatically=true
                    settings.setSupportMultipleWindows(true)
                    CookieManager.getInstance().setAcceptCookie(true)
                    webChromeClient=object: WebChromeClient() {}
                    webViewClient=object: WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            url?.let { currentUrl=it; address=it; tabs=tabs.toMutableList().also { a -> if(activeTab<a.size) a[activeTab]=it } }
                            canBack=canGoBack(); canForward=canGoForward()
                            // Inspect HTML media elements and network resources. This finds many players
                            // whose media URL is not exposed as a normal download link.
                            view?.evaluateJavascript("""
                                (function(){
                                  const out=[];
                                  document.querySelectorAll('video,audio,source').forEach(e=>{
                                    if(e.currentSrc) out.push(e.currentSrc);
                                    if(e.src) out.push(e.src);
                                  });
                                  try { performance.getEntriesByType('resource').forEach(e=>{
                                    if(/\\.(m3u8|mp4|m4v|webm|mp3|m4a|aac|ogg|opus|ts)(?:$|[?#])/i.test(e.name)) out.push(e.name);
                                  }); } catch(e){}
                                  return JSON.stringify([...new Set(out)]);
                                })();
                            """.trimIndent()) { value ->
                                runCatching {
                                    val decodedString = org.json.JSONTokener(value ?: "\"[]\"").nextValue() as? String ?: "[]"
                                    val decoded=org.json.JSONArray(decodedString)
                                    for (i in 0 until decoded.length()) addMedia(decoded.optString(i))
                                }
                            }
                        }
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                            request?.url?.toString()?.let { candidate ->
                                if (candidate.matches(Regex("(?i).*\\.(m3u8|mp4|m4v|webm|mp3|m4a|aac|ogg|opus|ts)(?:[?#].*)?$"))) addMedia(candidate)
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                    }
                    web=this
                    loadUrl(currentUrl)
                }
            },
            update={ if(it.url != currentUrl && currentUrl.isNotBlank()) it.loadUrl(currentUrl); web=it }
        )
    }
    if(showBookmarks) AlertDialog(
        onDismissRequest={showBookmarks=false},
        title={Text("Bookmarks")},
        text={
            if(bookmarks.isEmpty()) Text("No bookmarks yet")
            else LazyColumn { items(bookmarks) { link -> TextButton(onClick={showBookmarks=false; navigate(link)}) { Text(link, maxLines=1) } } }
        },
        confirmButton={TextButton(onClick={showBookmarks=false}) { Text("Close") }}
    )
}

private fun enqueueSystemDownload(context: Context, url: String, disposition: String? = null) {
    runCatching {
        val guessed = disposition?.substringAfter("filename=", "")?.trim('"',';')?.takeIf { it.isNotBlank() }
            ?: Uri.parse(url).lastPathSegment?.takeIf { it.isNotBlank() } ?: "download"
        val request=DownloadManager.Request(Uri.parse(url))
            .setTitle(URLDecoder.decode(guessed, "UTF-8"))
            .setDescription("Downloading with Media")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true).setAllowedOverRoaming(true)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, guessed)
        CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie",it) }
        request.addRequestHeader("User-Agent", System.getProperty("http.agent") ?: "Android")
        (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
    }.onFailure { Toast.makeText(context, "Download failed: ${it.message}", Toast.LENGTH_LONG).show() }
}

@Composable
fun DownloadsScreen() {
    val context= LocalContext.current
    var rows by remember { mutableStateOf(emptyList<DownloadRow>()) }
    fun refresh() {
        val manager=context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val list= mutableListOf<DownloadRow>()
        manager.query(DownloadManager.Query()).use { cursor ->
            val id=cursor.getColumnIndex(DownloadManager.COLUMN_ID)
            val title=cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
            val status=cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val total=cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val sofar=cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            while(cursor.moveToNext()) {
                val state=when(cursor.getInt(status)) {
                    DownloadManager.STATUS_SUCCESSFUL -> "Completed"
                    DownloadManager.STATUS_FAILED -> "Failed"
                    DownloadManager.STATUS_RUNNING -> "Downloading"
                    DownloadManager.STATUS_PAUSED -> "Paused"
                    DownloadManager.STATUS_PENDING -> "Queued"
                    else -> "Unknown"
                }
                list.add(DownloadRow(cursor.getLong(id),cursor.getString(title) ?: "Download",state,cursor.getLong(sofar),cursor.getLong(total),null))
            }
        }
        runCatching {
            context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { cursor ->
                val mediaId = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val mediaName = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val idValue = cursor.getLong(mediaId)
                    val name = cursor.getString(mediaName) ?: "Downloaded media"
                    if (list.none { it.title == name }) {
                        val uri = android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, idValue)
                        list.add(DownloadRow(-idValue, name, "Completed", 1L, 1L, uri))
                    }
                }
            }
        }
        rows=list
    }
    LaunchedEffect(Unit) { refresh() }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
            Text("Downloads", style=MaterialTheme.typography.titleLarge, modifier=Modifier.weight(1f))
            IconButton(onClick={refresh()}) { Icon(Icons.Default.Refresh,"Refresh") }
        }
        if(rows.isEmpty()) Text("No downloads yet", Modifier.align(Alignment.CenterHorizontally).padding(24.dp))
        LazyColumn {
            items(rows, key={it.id}) { row ->
                ListItem(
                    headlineContent={Text(row.title,maxLines=1)},
                    supportingContent={Text("${row.state} • ${if(row.total>0) "%.1f".format(Locale.US,row.done*100.0/row.total)+"%" else "Size unknown"}")},
                    leadingContent={Icon(Icons.Default.Download,null)},
                    trailingContent={
                        Row {
                            if(row.state=="Failed" || row.state=="Completed") IconButton(onClick={
                                if (row.uri != null) context.contentResolver.delete(row.uri, null, null) else (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(row.id); refresh()
                            }) { Icon(Icons.Default.Delete,"Remove") }
                            IconButton(onClick={refresh()}) { Icon(Icons.Default.Refresh,"Refresh") }
                        }
                    }
                )
                if(row.total>0 && row.state=="Downloading") LinearProgressIndicator(progress={row.done.toFloat()/row.total.toFloat()}, modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp))
                HorizontalDivider()
            }
        }
        Text("Direct downloads use Android's download service. HLS streams are saved as transport-stream files when the playlist and segments are accessible and not DRM-protected.", style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
private data class DownloadRow(val id:Long,val title:String,val state:String,val done:Long,val total:Long,val uri:Uri?)
