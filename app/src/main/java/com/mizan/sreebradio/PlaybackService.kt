package com.mizan.sreebradio

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/** Holds the one Controller (and its one player) across activity recreation,
 *  so background playback and returning to the app keep the same station/UI. */
@UnstableApi
object AppHolder {
    var controller: Controller? = null
}

/**
 * Foreground media service: keeps the radio playing when Haythem presses
 * Home or opens another app. The ExoPlayer itself lives in the shared
 * Controller — this service only owns the MediaSession + notification,
 * so there is never a second player or double audio.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        val c = AppHolder.controller ?: Controller(applicationContext).also {
            AppHolder.controller = it
        }
        // Forwarding player: session next/previous/stop map to queue zap/stop,
        // everything else is the real single ExoPlayer.
        val forwarding = object : ForwardingPlayer(c.player.exo) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_STOP)
                    .build()
            override fun seekToNext() { main.post { c.zap(true) } }
            override fun seekToPrevious() { main.post { c.zap(false) } }
            override fun stop() {
                main.post {
                    c.stopPlayback()
                    stopSelf()
                }
            }
        }
        session = MediaSession.Builder(this, forwarding)
            .setId("sreeb-radio")
            .setCallback(object : MediaSession.Callback {
                // Channel Up/Down in background, if the system delivers them
                // as media buttons: zap the queue like in the app.
                override fun onMediaButtonEvent(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    intent: Intent,
                ): Boolean {
                    val ev = intent.getParcelableExtra<android.view.KeyEvent>(
                        Intent.EXTRA_KEY_EVENT)
                    if (ev != null && ev.action == android.view.KeyEvent.ACTION_DOWN &&
                        ev.repeatCount == 0) {
                        when (ev.keyCode) {
                            android.view.KeyEvent.KEYCODE_CHANNEL_UP -> {
                                main.post { c.zap(true) }; return true
                            }
                            android.view.KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                                main.post { c.zap(false) }; return true
                            }
                        }
                    }
                    return super.onMediaButtonEvent(session, controllerInfo, intent)
                }
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Session only: the player belongs to the shared Controller and
        // must survive the service so reopening the app can resume it.
        session?.release()
        session = null
        super.onDestroy()
    }
}
