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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.key
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap


private data class BrowserTab(val id:Int, var url:String, var title:String="Tab", var view:WebView?=null)
private data class DetectedMedia(val url:String,val title:String,val kind:String,val durationMs:Long,val sizeBytes:Long,val mime:String,val quality:String="Quality unknown",val queued:Boolean=false)

@Composable
fun BrowserScreen(onOpenDownloads: () -> Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var nextTab by remember { mutableIntStateOf(1) }
    val tabs=remember { mutableStateListOf(BrowserTab(0,"https://www.google.com")) }
    var activeId by remember { mutableIntStateOf(0) }
    val active=tabs.firstOrNull { it.id==activeId } ?: tabs.first()
    var address by remember { mutableStateOf(active.url) }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var showDetected by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf(context.getSharedPreferences("browser",0).getStringSet("bookmarks", emptySet())?.toList() ?: emptyList()) }
    val detected=remember { mutableStateListOf<DetectedMedia>() }

    fun addMedia(raw:String, title:String="", kind:String="Media", duration:Long=0L) {
        if(raw.isBlank() || !raw.startsWith("http") || raw.startsWith("blob:") || raw.startsWith("data:")) return
        val url=raw.substringBefore("#")
        if(detected.any { it.url==url }) return
        val fallback=Uri.parse(url).lastPathSegment?.substringBefore('?')?.ifBlank { "Detected media" } ?: "Detected media"
        detected.add(0,DetectedMedia(url,title.ifBlank { fallback },kind,duration,-1L,"","Checking…"))
        if(detected.size>80) detected.removeAt(detected.lastIndex)
        scope.launch(Dispatchers.IO) {
            val info=runCatching {
                var size=-1L; var mime=""; var duration=duration; var quality="Quality unknown"
                val cookies=CookieManager.getInstance().getCookie(url).orEmpty()
                val headers=hashMapOf("User-Agent" to (System.getProperty("http.agent") ?: "Android"))
                if(cookies.isNotBlank()) headers["Cookie"]=cookies
                runCatching {
                    val retriever=android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(url,headers)
                        if(duration<=0L) duration=retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        val w=retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        val h=retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        if(w>0 && h>0) quality="${w}×${h}"
                    } finally { retriever.release() }
                }
                val head=URL(url).openConnection() as HttpURLConnection
                try {
                    head.requestMethod="HEAD"; head.connectTimeout=6000; head.readTimeout=6000
                    head.setRequestProperty("User-Agent",System.getProperty("http.agent") ?: "Android")
                    CookieManager.getInstance().getCookie(url)?.let { head.setRequestProperty("Cookie",it) }
                    head.connect(); size=head.contentLengthLong; mime=head.contentType ?: ""
                } finally { head.disconnect() }
                if(size<=0L) {
                    val probe=URL(url).openConnection() as HttpURLConnection
                    try {
                        probe.setRequestProperty("Range","bytes=0-0"); probe.connectTimeout=5000; probe.readTimeout=5000
                        CookieManager.getInstance().getCookie(url)?.let { probe.setRequestProperty("Cookie",it) }
                        probe.connect()
                        size=probe.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: probe.contentLengthLong
                        if(mime.isBlank()) mime=probe.contentType ?: ""
                    } finally { probe.disconnect() }
                }
                if(url.substringBefore('?').endsWith(".m3u8",true) && duration<=0L) {
                    val playlist=URL(url).openConnection() as HttpURLConnection
                    try {
                        playlist.connectTimeout=6000; playlist.readTimeout=6000
                        CookieManager.getInstance().getCookie(url)?.let { playlist.setRequestProperty("Cookie",it) }
                        val body=playlist.inputStream.bufferedReader().use { it.readText() }
                        duration=Regex("#EXTINF:([0-9.]+)").findAll(body).sumOf { (it.groupValues[1].toDoubleOrNull() ?: 0.0)*1000.0 }.toLong()
                    } finally { playlist.disconnect() }
                }
                Triple(size,mime,duration to quality)
            }.getOrNull()
            withContext(Dispatchers.Main) {
                val index=detected.indexOfFirst { it.url==url }
                if(index>=0 && info!=null) detected[index]=detected[index].copy(sizeBytes=info.first,mime=info.second,durationMs=info.third.first,quality=info.third.second)
            }
        }
    }
    fun navigate(raw:String) {
        val value=raw.trim()
        if(value.isBlank()) return
        val target=when {
            value.startsWith("http://") || value.startsWith("https://")->value
            value.contains(".") && !value.contains(" ")->"https://$value"
            else->"https://www.google.com/search?q="+Uri.encode(value)
        }
        address=target; active.url=target; active.view?.loadUrl(target)
    }
    fun addTab() {
        val tab=BrowserTab(nextTab++,"https://www.google.com")
        tabs.add(tab); activeId=tab.id; address=tab.url; progress=0
    }
    fun closeTab(tab:BrowserTab) {
        tab.view?.apply { stopLoading(); loadUrl("about:blank"); destroy() }
        tabs.remove(tab)
        if(tabs.isEmpty()) addTab()
        else if(activeId==tab.id) { activeId=tabs.last().id; address=tabs.last().url }
    }

    LaunchedEffect(activeId) {
        address=active.url; progress=0
        while(true) {
            active.view?.evaluateJavascript("""
                (function(){
                  var a=[];
                  document.querySelectorAll('video,audio,source').forEach(function(e){
                    var u=e.currentSrc||e.src;
                    if(u && u.indexOf('http')===0) a.push({url:u,kind:(e.tagName||'').toLowerCase(),duration:isFinite(e.duration)?Math.round(e.duration*1000):0,title:document.title||''});
                  });
                  try { performance.getEntriesByType('resource').forEach(function(e){
                    if(/\.(m3u8|mp4|m4v|webm|mp3|m4a|aac|ogg|opus|ts|mpd)(?:$|[?#])/i.test(e.name))
                      a.push({url:e.name,kind:'stream',duration:0,title:document.title||''});
                  }); } catch(e){}
                  return JSON.stringify(a);
                })();
            """.trimIndent()) { raw ->
                runCatching {
                    val json=org.json.JSONTokener(raw ?: "\"[]\"").nextValue() as? String ?: "[]"
                    val array=org.json.JSONArray(json)
                    for(i in 0 until array.length()) {
                        val item=array.getJSONObject(i)
                        addMedia(item.optString("url"),item.optString("title"),item.optString("kind","Media"),item.optLong("duration",0L))
                    }
                }
            }
            delay(1800)
        }
    }
    DisposableEffect(Unit) { onDispose { tabs.forEach { it.view?.destroy() } } }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal=3.dp, vertical=1.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick={if(canBack) active.view?.goBack()},enabled=canBack,modifier=Modifier.size(36.dp)){Icon(Icons.Default.ArrowBack,"Back")}
                OutlinedTextField(value=address,onValueChange={address=it},modifier=Modifier.weight(1f).height(52.dp),singleLine=true,
                    textStyle=MaterialTheme.typography.bodyMedium,placeholder={Text("Search or address",maxLines=1)},
                    leadingIcon={Icon(Icons.Default.Search,null,modifier=Modifier.size(18.dp))})
                IconButton(onClick={navigate(address)},modifier=Modifier.size(36.dp)){Icon(Icons.Default.ArrowForward,"Go")}
                IconButton(onClick={active.view?.reload()},modifier=Modifier.size(36.dp)){Icon(Icons.Default.Refresh,"Reload")}
                IconButton(onClick={onOpenDownloads},modifier=Modifier.size(36.dp)){Icon(Icons.Default.DownloadDone,"Downloads")}
            }
            if(progress in 1..99) LinearProgressIndicator(progress={progress/100f},modifier=Modifier.fillMaxWidth().height(2.dp))
            else Spacer(Modifier.fillMaxWidth().height(2.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
                tabs.forEach { tab ->
                    AssistChip(onClick={activeId=tab.id;address=tab.url;canBack=tab.view?.canGoBack()==true;canForward=tab.view?.canGoForward()==true},
                        label={Text(tab.title.take(12),maxLines=1)},leadingIcon={if(tab.id==activeId) Icon(Icons.Default.Circle,null,Modifier.size(8.dp))},
                        trailingIcon={IconButton(onClick={closeTab(tab)},modifier=Modifier.size(20.dp)){Icon(Icons.Default.Close,"Close",Modifier.size(14.dp))}})
                    Spacer(Modifier.width(3.dp))
                }
                IconButton(onClick={addTab()},modifier=Modifier.size(34.dp)){Icon(Icons.Default.Add,"New tab")}
                IconButton(onClick={showBookmarks=true},modifier=Modifier.size(34.dp)){Icon(Icons.Default.Bookmarks,"Bookmarks")}
                IconButton(onClick={
                    bookmarks=(bookmarks+active.url).distinct()
                    context.getSharedPreferences("browser",0).edit().putStringSet("bookmarks",bookmarks.toSet()).apply()
                },modifier=Modifier.size(34.dp)){Icon(Icons.Default.BookmarkAdd,"Bookmark")}
            }
            key(active.id) {
                AndroidView(modifier=Modifier.fillMaxSize(),factory={ctx ->
                    active.view ?: WebView(ctx).apply {
                        settings.javaScriptEnabled=true; settings.domStorageEnabled=true; settings.loadsImagesAutomatically=true
                        settings.mediaPlaybackRequiresUserGesture=false
                        CookieManager.getInstance().setAcceptCookie(true)
                        webChromeClient=object:WebChromeClient(){
                            override fun onProgressChanged(view:WebView?,newProgress:Int){progress=newProgress}
                            override fun onReceivedTitle(view:WebView?,title:String?){if(!title.isNullOrBlank()) active.title=title}
                        }
                        webViewClient=object:WebViewClient(){
                            override fun onPageStarted(view:WebView?,url:String?,favicon:android.graphics.Bitmap?){progress=1;canBack=view?.canGoBack()==true;canForward=view?.canGoForward()==true}
                            override fun onPageFinished(view:WebView?,url:String?){
                                url?.let{active.url=it;if(activeId==active.id)address=it}
                                canBack=view?.canGoBack()==true;canForward=view?.canGoForward()==true
                            }
                            override fun shouldInterceptRequest(view:WebView?,request:WebResourceRequest?):android.webkit.WebResourceResponse?{
                                val u=request?.url?.toString()
                                if(u!=null && u.matches(Regex("(?i).*\\.(m3u8|mp4|m4v|webm|mp3|m4a|aac|ogg|opus|ts|mpd)(?:[?#].*)?$"))) Handler(Looper.getMainLooper()).post { addMedia(u,"","stream") }
                                return super.shouldInterceptRequest(view,request)
                            }
                        }
                        setDownloadListener{url,_,_,mime,_ -> addMedia(url,"",mime ?: "Media");showDetected=true}
                        active.view=this; loadUrl(active.url)
                    }
                },update={})
            }
        }
        if(detected.isNotEmpty()) SmallFloatingActionButton(onClick={showDetected=true},modifier=Modifier.align(Alignment.BottomEnd).padding(14.dp)){
            BadgedBox(badge={Badge{Text(detected.size.coerceAtMost(99).toString())}}){Icon(Icons.Default.VideoLibrary,"Detected media")}
        }
    }
    if(showDetected) AlertDialog(onDismissRequest={showDetected=false},title={Text("Detected media (${detected.size})")},text={
        if(detected.isEmpty()) Text("No media detected")
        else LazyColumn(Modifier.heightIn(max=440.dp)){
            items(detected,key={it.url}){media->
                Column(Modifier.fillMaxWidth().padding(vertical=6.dp)){
                    Text(media.title,style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(listOf(media.kind.uppercase(Locale.getDefault()),formatBytes(media.sizeBytes),formatDuration(media.durationMs),media.quality,media.mime).filter{it.isNotBlank()}.joinToString(" • "),style=MaterialTheme.typography.bodySmall)
                    Text(media.url,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                        TextButton(onClick={detected.remove(media)}){Text("Dismiss")}
                        Button(enabled=!media.queued,onClick={
                            val i=detected.indexOfFirst{it.url==media.url}
                            if(i>=0)detected[i]=media.copy(queued=true)
                            MediaDownloadEngine.download(context,media.url)
                            Toast.makeText(context,"Download started",Toast.LENGTH_SHORT).show()
                        }){Text(if(media.queued)"Queued" else "Download")}
                    }
                }
                HorizontalDivider()
            }
        }
    },confirmButton={TextButton(onClick={showDetected=false}){Text("Close")}},dismissButton={TextButton(onClick={detected.clear()}){Text("Clear")}})
    if(showBookmarks) AlertDialog(onDismissRequest={showBookmarks=false},title={Text("Bookmarks")},text={
        if(bookmarks.isEmpty()) Text("No bookmarks")
        else LazyColumn(Modifier.heightIn(max=400.dp)){items(bookmarks){url->TextButton(onClick={showBookmarks=false;navigate(url)}){Text(url,maxLines=1)}}}
    },confirmButton={TextButton(onClick={showBookmarks=false}){Text("Close")}})
}

private fun formatBytes(bytes:Long):String=when{
    bytes<0L->"Size unknown"; bytes<1024L->"$bytes B"
    bytes<1024L*1024L->String.format(Locale.US,"%.1f KB",bytes/1024.0)
    bytes<1024L*1024L*1024L->String.format(Locale.US,"%.1f MB",bytes/(1024.0*1024.0))
    else->String.format(Locale.US,"%.2f GB",bytes/(1024.0*1024.0*1024.0))
}
private fun formatDuration(ms:Long):String{
    if(ms<=0L)return "Duration unknown"
    val s=ms/1000L; return "%d:%02d".format(s/60L,s%60L)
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
        ResumableDownloadManager.snapshot().filter { it.state != "Completed" }.forEach { task ->
            list.add(DownloadRow(task.id.hashCode().toLong(), task.name, task.state, task.downloaded, task.total, null, task.id, task.url))
        }
        rows=list
    }
    LaunchedEffect(Unit) { while (true) { refresh(); delay(1000) } }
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
                            if (row.customId != null && row.state == "Downloading") IconButton(onClick={ ResumableDownloadManager.pause(row.customId); refresh() }) { Icon(Icons.Default.Pause, "Pause") }
                            if (row.customId != null && (row.state == "Paused" || row.state == "Failed")) IconButton(onClick={ ResumableDownloadManager.resume(context, row.customId); refresh() }) { Icon(Icons.Default.PlayArrow, "Resume") }
                            if(row.state=="Failed" || row.state=="Completed") IconButton(onClick={
                                if (row.customId != null) ResumableDownloadManager.remove(row.customId)
                                else if (row.uri != null) context.contentResolver.delete(row.uri, null, null)
                                else (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(row.id)
                                refresh()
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
private data class DownloadRow(val id:Long,val title:String,val state:String,val done:Long,val total:Long,val uri:Uri?,val customId:String?=null,val url:String?=null)
