package com.ilwanlabs.wavelist

import android.app.PendingIntent
import android.content.Intent

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Pemilik ExoPlayer + MediaSession. UI hanya bicara lewat MediaController,
 * jadi musik tetap bunyi saat aplikasi di-background / layar mati, dan
 * kontrol notifikasi, lockscreen, headset, Bluetooth bekerja lewat sesi ini.
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        // Buffer dituning jaringan tidak stabil (tambang/Starlink putus-nyambung):
        // mulai bunyi cepat (1,5 dtk), tapi simpan cadangan besar (maks 60 dtk)
        // supaya jeda jaringan pendek tidak menghentikan lagu.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 20_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000,
            )
            .build()
        // User-Agent diselaraskan dengan klien InnerTube utama inti Rust
        // (VISIONOS, lihat fix1 di README). Eksperimen membuktikan URL tidak
        // terikat UA, tapi menyelaraskan menghilangkan satu variabel.
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(
                "com.google.visionos.youtube/1.02 " +
                    "(Apple Vision Pro; U; CPU visionOS 2_2 like Mac OS X;)"
            )
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    DefaultDataSource.Factory(this, httpFactory)
                )
            )
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        // Session activity eksplisit ke MainActivity sendiri. Tanpa ini,
        // tap player di notification bar / quick settings (terbukti di
        // POCO Bos, MIUI) jatuh membuka YouTube — URI media/artwork memang
        // milik YouTube. DefaultMediaNotification memakai session activity
        // ini sebagai content intent notifikasi.
        val sessionActivity = PendingIntent.getActivity(
            this,
            /* requestCode = */ 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        // Aplikasi di-swipe dari recents: berhenti total, jangan yatim di background.
        mediaSession?.player?.let { player ->
            if (!player.playWhenReady || player.mediaItemCount == 0) {
                stopSelf()
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
