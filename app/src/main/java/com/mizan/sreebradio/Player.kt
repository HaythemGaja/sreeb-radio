package com.mizan.sreebradio

import android.content.Context
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.metadata.icy.IcyInfo
import java.nio.ByteBuffer

enum class PlayState { IDLE, BUFFERING, PLAYING, PAUSED, ERROR, STOPPED_ALL_FAILED }

/**
 * The one and only player. Media3 ExoPlayer: MP3/AAC/HLS/OGG, ICY metadata.
 * A TeeAudioProcessor taps the decoded PCM inside the player for the real
 * soundwave — passthrough, no microphone / RECORD_AUDIO permission involved.
 */
@UnstableApi
class RadioPlayer(
    ctx: Context,
    private val onState: (PlayState, String) -> Unit,
    private val onIcy: (String, String?) -> Unit,
    private val onError: (String) -> Unit,
) {
    /** Latest real audio levels (written on the audio thread, read by UI). */
    @Volatile var levels: AudioLevels = AudioLevels(); private set
    @Volatile private var lastLevelsAt = 0L

    private val teeSink = object : TeeAudioProcessor.AudioBufferSink {
        private var channels = 2
        private var encoding = C.ENCODING_PCM_16BIT
        private val mono = FloatArray(1024)
        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            channels = channelCount; this.encoding = encoding
        }
        override fun handleBuffer(buffer: ByteBuffer) {
            val now = System.currentTimeMillis()
            if (now - lastLevelsAt < 33) return // ~30fps, light on the Onn
            lastLevelsAt = now
            try {
                val n = PcmLevels.decodeMono(buffer, channels, encoding, mono)
                if (n > 0) levels = PcmLevels.compute(mono, n)
            } catch (_: Exception) { /* visualizer must never break playback */ }
        }
    }

    private val player: ExoPlayer = ExoPlayer.Builder(ctx)
        .setRenderersFactory(object : DefaultRenderersFactory(ctx) {
            override fun buildAudioSink(
                context: Context, enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(TeeAudioProcessor(teeSink)))
                .build()
        })
        .setMediaSourceFactory(DefaultMediaSourceFactory(
            DefaultHttpDataSource.Factory()
                .setUserAgent(Net.UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10000).setReadTimeoutMs(15000)))
        .setAudioAttributes(AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .build()

    var station: Station? = null; private set
    /** The single ExoPlayer, shared with the background media session. Never create another. */
    val exo: ExoPlayer get() = player
    val isPlaying: Boolean get() = player.isPlaying
    var muted: Boolean = false; private set

    fun setMuted(m: Boolean) {
        muted = m
        player.volume = if (m) 0f else 1f
        if (m) levels = AudioLevels()
    }

    /** Seek forward past an ad where the stream allows it (seekable HLS). */
    fun seekAhead(seconds: Long): Boolean {
        return try {
            if (!player.isCurrentMediaItemSeekable) return false
            val dur = player.duration
            val target = player.currentPosition + seconds * 1000
            if (dur != C.TIME_UNSET && target >= dur - 1000) return false
            player.seekTo(target)
            true
        } catch (_: Exception) { false }
    }
    val hlsSeekable: Boolean get() =
        station?.let { AdHosts.isHls(it.url) } == true && player.isCurrentMediaItemSeekable

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                Log.i("SreebRadio", "player state=$state playing=${player.isPlaying} station=${station?.name}")
                when (state) {
                    Player.STATE_BUFFERING -> onState(PlayState.BUFFERING, "Buffering…")
                    Player.STATE_READY -> onState(
                        if (player.playWhenReady) PlayState.PLAYING else PlayState.PAUSED,
                        if (player.playWhenReady) "LIVE" else "Paused")
                    Player.STATE_ENDED -> onError("Stream ended")
                    Player.STATE_IDLE -> {}
                }
            }
            override fun onIsPlayingChanged(playing: Boolean) {
                if (playing) onState(PlayState.PLAYING, "LIVE")
                else if (player.playbackState == Player.STATE_READY) onState(PlayState.PAUSED, "Paused")
            }
            override fun onPlayerError(error: PlaybackException) {
                Log.w("SreebRadio", "player error ${error.errorCodeName} ${error.message}")
                onError(error.errorCodeName)
            }
            override fun onMediaMetadataChanged(m: MediaMetadata) {
                val t = listOf(m.title, m.artist).filterNotNull().joinToString(" — ")
                if (t.isNotBlank()) onIcy(t, station?.uuid)
            }
            override fun onMetadata(metadata: androidx.media3.common.Metadata) {
                for (i in 0 until metadata.length()) {
                    val e = metadata.get(i)
                    if (e is IcyInfo) e.title?.takeIf { it.isNotBlank() }?.let { onIcy(it, station?.uuid) }
                }
            }
        })
    }

    fun play(s: Station) {
        station = s
        levels = AudioLevels()
        onState(PlayState.BUFFERING, "Buffering…"); onIcy("", s.uuid)
        player.setMediaItem(MediaItem.Builder().setUri(s.url)
            .setMediaMetadata(MediaMetadata.Builder()
                .setTitle(s.name)
                .setArtist(listOf(s.state, s.country).filter { it.isNotBlank() }
                    .joinToString(", ").ifBlank { "Sreeb Radio" })
                .setArtworkUri(s.favicon.takeIf { it.startsWith("http") }
                    ?.let { android.net.Uri.parse(it) })
                .build())
            .build())
        player.prepare(); player.playWhenReady = true
        Log.i("SreebRadio", "play ${s.name} ${s.url}")
    }
    fun toggle() {
        if (player.playWhenReady && player.playbackState != Player.STATE_IDLE) {
            player.pause(); onState(PlayState.PAUSED, "Paused")
        } else if (station != null) {
            if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) play(station!!)
            else { player.play(); onState(PlayState.PLAYING, "LIVE") }
        }
    }
    fun stop() { player.stop(); station = null; levels = AudioLevels() }
    fun release() { player.release() }
}
