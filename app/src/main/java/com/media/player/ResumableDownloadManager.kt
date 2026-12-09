package com.media.player

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class ManagedDownload(val id:String,val name:String,val url:String,val state:String,val downloaded:Long,val total:Long,val error:String="")

object ResumableDownloadManager {
    private class Task(val id:String,val url:String,val name:String,val file:File) {
        @Volatile var state="Queued"
        @Volatile var downloaded=file.length()
        @Volatile var total=-1L
        @Volatile var pauseRequested=false
        @Volatile var connection:HttpURLConnection?=null
        @Volatile var error=""
    }
    private val tasks=ConcurrentHashMap<String,Task>()
    private val executor=Executors.newFixedThreadPool(3)

    fun enqueue(context:Context,url:String):String {
        val id=UUID.randomUUID().toString()
        val path=URL(url).path.substringAfterLast('/').ifBlank { "media_$id" }
        val safeName=path.replace(Regex("[^A-Za-z0-9._-]"),"_").ifBlank { "media_$id" }
        val folder=context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        val task=Task(id,url,safeName,File(folder,"$id.part"))
        tasks[id]=task
        executor.execute { runTask(context.applicationContext,task) }
        return id
    }

    fun snapshot():List<ManagedDownload> = tasks.values.map {
        ManagedDownload(it.id,it.name,it.url,it.state,it.downloaded,it.total,it.error)
    }.sortedByDescending { it.id }

    fun pause(id:String) {
        tasks[id]?.let { it.pauseRequested=true; it.connection?.disconnect() }
    }

    fun resume(context:Context,id:String) {
        tasks[id]?.let {
            if(it.state=="Paused" || it.state=="Failed") {
                it.pauseRequested=false; it.error=""
                executor.execute { runTask(context.applicationContext,it) }
            }
        }
    }

    fun remove(id:String) {
        tasks.remove(id)?.let { it.pauseRequested=true; it.connection?.disconnect(); it.file.delete() }
    }

    private fun runTask(context:Context,task:Task) {
        task.state="Downloading"
        var connection:HttpURLConnection?=null
        try {
            var offset=task.file.length()
            connection=URL(task.url).openConnection() as HttpURLConnection
            task.connection=connection
            connection.connectTimeout=20000; connection.readTimeout=30000
            connection.setRequestProperty("User-Agent",System.getProperty("http.agent") ?: "Android")
            CookieManager.getInstance().getCookie(task.url)?.let { connection.setRequestProperty("Cookie",it) }
            if(offset>0L) connection.setRequestProperty("Range","bytes=$offset-")
            connection.connect()
            if(offset>0L && connection.responseCode!=HttpURLConnection.HTTP_PARTIAL) {
                connection.disconnect(); task.file.delete(); offset=0L
                connection=URL(task.url).openConnection() as HttpURLConnection
                task.connection=connection
                connection.connectTimeout=20000; connection.readTimeout=30000
                connection.setRequestProperty("User-Agent",System.getProperty("http.agent") ?: "Android")
                CookieManager.getInstance().getCookie(task.url)?.let { connection.setRequestProperty("Cookie",it) }
                connection.connect()
            }
            if(connection.responseCode !in 200..299) error("HTTP status " + connection.responseCode)
            task.total=connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                ?: connection.contentLengthLong.takeIf { it>0L }?.let { it+offset } ?: -1L
            task.downloaded=offset
            connection.inputStream.use { input ->
                FileOutputStream(task.file,offset>0L).buffered().use { out ->
                    val buffer=ByteArray(64*1024)
                    while(true) {
                        if(task.pauseRequested) { task.state="Paused"; return }
                        val count=input.read(buffer)
                        if(count<0) break
                        out.write(buffer,0,count)
                        task.downloaded+=count
                    }
                    out.flush()
                }
            }
            if(!task.pauseRequested) {
                // Do not publish a truncated file as completed when the server supplied a total length.
                if(task.total>0L && task.downloaded!=task.total) {
                    error("Incomplete download: ${task.downloaded} of ${task.total} bytes received. Resume to continue.")
                }
                saveToDownloads(context,task.file,task.name,connection.contentType ?: mimeType(task.name))
                task.file.delete()
                task.state="Completed"
            }
        } catch(e:Exception) {
            if(task.pauseRequested) task.state="Paused"
            else { task.state="Failed"; task.error=e.message ?: "Download failed" }
        } finally {
            connection?.disconnect()
            task.connection=null
        }
    }

    private fun saveToDownloads(context:Context,file:File,name:String,mime:String) {
        val values=ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,name)
            put(MediaStore.MediaColumns.MIME_TYPE,mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS)
        }
        val uri=context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values) ?: error("Cannot create output file")
        try {
            context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("Cannot write output file")
        } catch(e:Exception) {
            context.contentResolver.delete(uri,null,null)
            throw e
        }
    }

    private fun mimeType(name:String):String=when(name.substringAfterLast('.',"").lowercase()) {
        "mp4","m4v"->"video/mp4"; "webm"->"video/webm"; "mp3"->"audio/mpeg"
        "m4a"->"audio/mp4"; "aac"->"audio/aac"; "ogg","opus"->"audio/ogg"; "ts"->"video/mp2t"
        else->"application/octet-stream"
    }
}
