package com.media.player

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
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

@Composable
fun BrowserScreen(onOpenDownloads: () -> Unit) {
    val context = LocalContext.current
    var address by remember { mutableStateOf("https://www.google.com") }
    var currentUrl by remember { mutableStateOf(address) }
    var title by remember { mutableStateOf("Browser") }
    var web by remember { mutableStateOf<WebView?>(null) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf(context.getSharedPreferences("browser",0).getStringSet("bookmarks", emptySet())?.toList() ?: emptyList()) }
    var detected by remember { mutableStateOf<String?>(null) }
    var tabs by remember { mutableStateOf(listOf("https://www.google.com")) }
    var activeTab by remember { mutableIntStateOf(0) }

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
        detected?.let { link ->
            Surface(color=MaterialTheme.colorScheme.secondaryContainer, modifier=Modifier.fillMaxWidth()) {
                Row(Modifier.padding(8.dp), verticalAlignment=Alignment.CenterVertically) {
                    Text("Media link detected", Modifier.weight(1f))
                    TextButton(onClick={ enqueueDownload(context,link,null); detected=null; onOpenDownloads() }) { Text("Download") }
                    IconButton(onClick={detected=null}) { Icon(Icons.Default.Close,null) }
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
                    webChromeClient=object: WebChromeClient() {
                        override fun onReceivedTitle(view: WebView?, t: String?) { title=t ?: "Browser" }
                    }
                    webViewClient=object: WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            url?.let { currentUrl=it; address=it; tabs=tabs.toMutableList().also { a -> if(activeTab<a.size) a[activeTab]=it } }
                            canBack=canGoBack(); canForward=canGoForward()
                        }
                        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = false
                    }
                    setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                        detected=url
                        enqueueDownload(ctx,url,contentDisposition)
                    })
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

private fun enqueueDownload(context: Context, url: String, disposition: String?) {
    runCatching {
        val guessed = disposition?.substringAfter("filename=", "")?.trim('"',';')?.takeIf { it.isNotBlank() }
            ?: Uri.parse(url).lastPathSegment?.takeIf { it.isNotBlank() } ?: "download"
        val request=DownloadManager.Request(Uri.parse(url))
            .setTitle(URLDecoder.decode(guessed, "UTF-8"))
            .setDescription("Downloading with Media")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
            .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, guessed)
        CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie",it) }
        request.addRequestHeader("User-Agent", System.getProperty("http.agent") ?: "Android")
        (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
    }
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
                list.add(DownloadRow(cursor.getLong(id),cursor.getString(title) ?: "Download",state,cursor.getLong(sofar),cursor.getLong(total)))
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
                                (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(row.id); refresh()
                            }) { Icon(Icons.Default.Delete,"Remove") }
                            IconButton(onClick={refresh}) { Icon(Icons.Default.Refresh,"Refresh") }
                        }
                    }
                )
                if(row.total>0 && row.state=="Downloading") LinearProgressIndicator(progress={row.done.toFloat()/row.total.toFloat()}, modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp))
                HorizontalDivider()
            }
        }
        Text("Downloads run in the background. Android's system download service handles retries and network interruptions where supported.", style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
private data class DownloadRow(val id:Long,val title:String,val state:String,val done:Long,val total:Long)
