package com.media.player

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.widget.Toast
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * Best-effort media downloader for openly accessible media URLs.
 * HLS VOD playlists are resolved and concatenated as .ts. DRM/encrypted streams
 * and browser blob: URLs are intentionally not bypassed.
 */
object MediaDownloadEngine {
    private val pool = Executors.newFixedThreadPool(4)

    fun download(context: Context, mediaUrl: String) {
        pool.execute {
            try {
                if (mediaUrl.substringBefore('?').endsWith(".m3u8", true)) {
                    downloadHls(context.applicationContext, mediaUrl)
                } else {
                    // Android DownloadManager is more reliable for authenticated direct files,
                    // cookies and long-running downloads; it also supports OS-managed retries.
                    enqueueDirect(context.applicationContext, mediaUrl)
                }
            } catch (e: Exception) {
                android.os.Handler(context.mainLooper).post {
                    Toast.makeText(context, "Could not download: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun enqueueDirect(context: Context, mediaUrl: String) {
        val request = android.app.DownloadManager.Request(Uri.parse(mediaUrl))
            .setTitle(URL(mediaUrl).path.substringAfterLast('/').ifBlank { "media-download" })
            .setDescription("Media download")
            .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true).setAllowedOverRoaming(true)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, URL(mediaUrl).path.substringAfterLast('/').ifBlank { "media-download" })
        CookieManager.getInstance().getCookie(mediaUrl)?.let { request.addRequestHeader("Cookie", it) }
        request.addRequestHeader("User-Agent", System.getProperty("http.agent") ?: "Android")
        (context.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager).enqueue(request)
    }

    private fun downloadHls(context: Context, playlistUrl: String) {
        var base = playlistUrl
        var body = fetchText(base, playlistUrl)
        // Master playlist: select the highest-bandwidth variant.
        if (body.contains("#EXT-X-STREAM-INF")) {
            val lines = body.lines()
            var bestBandwidth = -1L
            var best: String? = null
            for (i in lines.indices) {
                if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val candidate = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                    if (candidate != null && bw > bestBandwidth) { bestBandwidth = bw; best = candidate }
                }
            }
            if (best != null) {
                base = URL(URL(base), best).toString()
                body = fetchText(base, playlistUrl)
            }
        }
        require(body.contains("#EXTM3U")) { "Invalid HLS playlist" }
        require(!body.contains("#EXT-X-KEY") && !body.contains("#EXT-X-SESSION-KEY")) { "Encrypted/DRM HLS is not supported" }
        require(body.contains("#EXT-X-ENDLIST")) { "Live HLS playlists cannot be finalized as a single file" }
        val segments = body.lines().filter { it.isNotBlank() && !it.startsWith("#") }
            .map { URL(URL(base), it).toString() }
        require(segments.isNotEmpty()) { "No media segments found" }
        val name = "MediaStream_${System.currentTimeMillis()}.ts"
        val temp = File(context.cacheDir, name)
        temp.outputStream().buffered().use { out ->
            segments.forEachIndexed { index, segment ->
                val conn = openConnection(segment, playlistUrl)
                try {
                    conn.inputStream.use { input -> input.copyTo(out) }
                } finally { conn.disconnect() }
                android.os.Handler(context.mainLooper).post {
                    Toast.makeText(context, "Stream segments: ${index + 1}/${segments.size}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        saveToDownloads(context, temp, name)
        temp.delete()
        android.os.Handler(context.mainLooper).post {
            Toast.makeText(context, "HLS stream saved to Downloads", Toast.LENGTH_LONG).show()
        }
    }

    private fun fetchText(url: String, referer: String): String {
        val c = openConnection(url, referer)
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    private fun openConnection(url: String, referer: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", System.getProperty("http.agent") ?: "Android")
        c.setRequestProperty("Referer", referer)
        CookieManager.getInstance().getCookie(referer)?.let { c.setRequestProperty("Cookie", it) }
        c.connect()
        if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
        return c
    }

    private fun saveToDownloads(context: Context, source: File, name: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp2t")
            if (Build.VERSION.SDK_INT >=  Q) put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Cannot create Downloads file")
        try {
            resolver.openOutputStream(uri)?.use { output -> source.inputStream().use { it.copyTo(output) } }
                ?: error("Cannot open Downloads output")
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
    private const val Q = 29
}
