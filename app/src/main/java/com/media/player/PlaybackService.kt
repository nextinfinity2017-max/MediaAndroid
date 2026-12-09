package com.media.player

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

object PlaybackEngine {
    @Volatile private var sharedPlayer: ExoPlayer? = null
    fun get(context: Context): ExoPlayer = sharedPlayer ?: synchronized(this) {
        sharedPlayer ?: ExoPlayer.Builder(context.applicationContext).build().also { sharedPlayer = it }
    }
    fun release() {
        synchronized(this) { sharedPlayer?.release(); sharedPlayer = null }
    }
}

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    override fun onCreate() {
        super.onCreate()
        session = MediaSession.Builder(this, PlaybackEngine.get(this)).build()
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session
    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }
    override fun onDestroy() {
        session?.release()
        session = null
        PlaybackEngine.release()
        super.onDestroy()
    }
}