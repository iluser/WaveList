package com.ilwanlabs.wavelist

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.resolveStreamQuality
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Info equalizer perangkat untuk layar Pengaturan. */
data class EqInfo(
    val bandFreqHz: List<Int>,
    val minLevelMb: Int,
    val maxLevelMb: Int,
    val presets: List<String>,
)

/**
 * Pemilik ExoPlayer + MediaSession. UI hanya bicara lewat MediaController,
 * jadi musik tetap bunyi saat aplikasi di-background / layar mati, dan
 * kontrol notifikasi, lockscreen, headset, Bluetooth bekerja lewat sesi ini.
 *
 * Tahap 5: service ini MediaLibraryService (browse Android Auto:
 * Terakhir diputar / Lagu Disukai / Playlist / Unduhan), memegang
 * equalizer + bass boost pada audio session player, mengeksekusi sleep
 * timer (fade lalu pause), dan memperbarui widget layar utama.
 */
class PlaybackService : MediaLibraryService() {

    private var mediaSession: MediaLibrarySession? = null
    private var player: ExoPlayer? = null

    // Crossfade (0.7.1): player KEDUA yang hanya hidup selama tumpang-
    // tindih antar-lagu. Player utama tetap pemilik MediaSession,
    // notifikasi, widget, Android Auto, dan EQ (audio session-nya tidak
    // pernah berubah) — player kedua tidak punya sesi, tidak mengambil
    // audio focus, dan hanya memutar awal lagu berikutnya sambil volume
    // keduanya diramp equal-power. Di akhir overlap player utama maju
    // ke lagu berikutnya pada posisi yang sama, lalu player kedua mati.
    // Batas jujur: selama detik-detik overlap, lagu yang masuk belum
    // kena EQ/bass boost (audio session berbeda); sesudah handover EQ
    // berlaku penuh lagi. Crossfade 0 (default) = perilaku lama persis:
    // transisi gapless ExoPlayer dari jendela [sebelumnya, kini,
    // berikutnya] yang sudah di-prefetch UI.
    private var mediaSourceFactory: DefaultMediaSourceFactory? = null
    private var crossfadePlayer: ExoPlayer? = null
    private var crossfadeState = CrossfadeState.IDLE
    private var crossfadeFromId: String? = null
    private var crossfadeToId: String? = null
    private var crossfadeStartedElapsedMs = 0L
    private var crossfadeEffectiveMs = 0L
    private var crossfadeSecondaryPlaying = false
    private var crossfadeHandoverDeadlineMs = 0L
    private var crossfadeInternalSeekUntilMs = 0L
    private var crossfadeTickScheduled = false
    private var crossfadeRestoreFromVolume = 1f
    private var crossfadeRestoreStartedMs = 0L
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private val settings by lazy { SettingsStore(this) }
    private val browseExecutor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var sleepTickScheduled = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        syncUiLanguage(this)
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
        val sourceFactory = DefaultMediaSourceFactory(
            // HTTP lewat ChunkedHttpDataSource: googlevideo
            // men-throttle Range terbuka (probe: 35 KB/s) tapi
            // melayani chunk Range 512 KB jauh lebih cepat
            // (1,00 MB/s). File lokal tetap jalur DefaultDataSource.
            DefaultDataSource.Factory(
                this, ChunkedHttpDataSource.Factory(httpFactory)
            )
        )
        mediaSourceFactory = sourceFactory
        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(sourceFactory)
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
        player = exoPlayer
        // Gapless eksplisit: jangan pernah jeda di batas antar-item;
        // lagu berikutnya sudah ada di jendela player (prefetch UI /
        // antrean Android Auto) jadi transisi berurutan tanpa jeda
        // selama buffer-nya siap.
        exoPlayer.setPauseAtEndOfMediaItems(false)
        exoPlayer.addListener(playerListener)
        setupAudioEffects(exoPlayer)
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
        mediaSession = MediaLibrarySession.Builder(this, exoPlayer, libraryCallback)
            .setSessionActivity(sessionActivity)
            .build()
        // Tombol stop di notifikasi media (di samping prev/play/next):
        // menghentikan total, bukan jeda. Perintah kustomnya ditangani
        // onCustomCommand di libraryCallback.
        mediaSession?.setCustomLayout(
            listOf(
                CommandButton.Builder(CommandButton.ICON_STOP)
                    .setDisplayName("Hentikan")
                    .setSessionCommand(
                        SessionCommand(ACTION_STOP, Bundle.EMPTY)
                    )
                    .setSlots(
                        CommandButton.SLOT_FORWARD_SECONDARY,
                        CommandButton.SLOT_OVERFLOW,
                    )
                    .build()
            )
        )
        updateWidget()
        refreshSleepTimer()
        mainHandler.post(snapshotTick)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaSession

    /**
     * Hentikan musik total (bukan jeda): player stop + antrean player
     * dibersihkan, posisi kembali 0, notifikasi hilang, service lepas
     * foreground, widget kembali ke keadaan kosong, sleep timer
     * dibatalkan. Service sendiri TIDAK dimatikan supaya Android Auto
     * browse tetap hidup dan lagu berikutnya bisa langsung diputar;
     * foreground diambil lagi otomatis saat play berikutnya.
     * Unduhan hidup di DownloadService terpisah — tidak disentuh.
     */
    fun stopPlaybackAndForeground() {
        cancelCrossfade(restoreVolume = false)
        SleepTimer.clearFromService()
        mainHandler.removeCallbacks(sleepTick)
        sleepTickScheduled = false
        player?.let { p ->
            p.volume = 1f
            p.stop()
            p.clearMediaItems()
        }
        streamingOnline = false
        bufferedAheadSeconds = Long.MAX_VALUE
        updateWidget()
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Aplikasi di-swipe dari recents: berhenti total, jangan yatim di background.
        mediaSession?.player?.let { p ->
            if (!p.playWhenReady || p.mediaItemCount == 0) {
                stopSelf()
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(sleepTick)
        mainHandler.removeCallbacks(snapshotTick)
        val state = WidgetState.load(this)
        WidgetState.save(this, state.title, state.artist, false, state.artworkUrl)
        WaveListWidgetUpdater.updateAll(this)
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
        mainHandler.removeCallbacks(crossfadeTick)
        crossfadePlayer?.release()
        crossfadePlayer = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        if (instance === this) instance = null
        browseExecutor.shutdown()
        super.onDestroy()
    }

    // --- Widget -------------------------------------------------------------

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = updateWidget()
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Jeda (pengguna/headset/focus) di tengah overlap: player
            // kedua harus ikut berhenti, jangan bunyi sendirian.
            if (!playWhenReady && crossfadeState != CrossfadeState.IDLE) {
                cancelCrossfade(restoreVolume = true)
            }
        }
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            // Seek manual di tengah overlap membatalkan crossfade;
            // seek handover kita sendiri dikecualikan lewat jendela waktu.
            if (reason == Player.DISCONTINUITY_REASON_SEEK &&
                crossfadeState != CrossfadeState.IDLE &&
                SystemClock.elapsedRealtime() > crossfadeInternalSeekUntilMs
            ) {
                cancelCrossfade(restoreVolume = true)
            }
        }
        override fun onPlayerError(error: PlaybackException) {
            // Error lagu yang sedang fade-out: batalkan overlap, jalur
            // fallback klien UI yang menangani lagu utamanya. Saat
            // HANDOVER player kedua justru dipertahankan sampai batas
            // waktu supaya tetap ada suara selama fallback bekerja.
            if (crossfadeState == CrossfadeState.FADING) {
                cancelCrossfade(restoreVolume = true)
            }
        }
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            when (crossfadeState) {
                CrossfadeState.FADING -> {
                    if (item?.mediaId == crossfadeToId &&
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                    ) {
                        // Lagu lama habis alami sesaat sebelum tick
                        // handover: samakan posisi lagu baru dengan
                        // player kedua, jangan ulang dari 0.
                        beginCrossfadeHandover(alreadyAdvanced = true)
                    } else if (item?.mediaId != crossfadeFromId) {
                        // Pengguna skip / stop di tengah overlap.
                        cancelCrossfade(restoreVolume = true)
                    }
                }
                CrossfadeState.HANDOVER -> {
                    if (item != null && item.mediaId != crossfadeToId) {
                        cancelCrossfade(restoreVolume = true)
                    }
                }
                else -> Unit
            }
            updateWidget()
        }
        override fun onMediaMetadataChanged(metadata: MediaMetadata) = updateWidget()
        override fun onPlaybackStateChanged(state: Int) = updateWidget()
    }

    private fun updateWidget() {
        val p = player ?: return
        val item = p.currentMediaItem
        val metadata = item?.mediaMetadata
        WidgetState.save(
            this,
            title = metadata?.title?.toString(),
            artist = metadata?.artist?.toString(),
            isPlaying = p.isPlaying,
            artworkUrl = metadata?.artworkUri?.toString(),
        )
        WaveListWidgetUpdater.updateAll(this)
    }

    // --- Sleep timer --------------------------------------------------------

    /** Dipanggil UI sesudah SleepTimer diubah; service yang mengeksekusi. */
    fun refreshSleepTimer() {
        if (SleepTimer.active && crossfadeState != CrossfadeState.IDLE) {
            cancelCrossfade(restoreVolume = true)
        }
        if (!SleepTimer.active) {
            if (crossfadeState == CrossfadeState.IDLE) player?.volume = 1f
            return
        }
        if (!sleepTickScheduled) {
            sleepTickScheduled = true
            mainHandler.post(sleepTick)
        }
    }

    private val sleepTick = object : Runnable {
        override fun run() {
            sleepTickScheduled = false
            val p = player ?: return
            if (!SleepTimer.active) {
                p.volume = 1f
                return
            }
            val remainingMs = if (SleepTimer.endOfTrack) {
                if (p.duration > 0) (p.duration - p.currentPosition).coerceAtLeast(0)
                else Long.MAX_VALUE
            } else {
                SleepTimer.remainingMs()
            }
            when {
                remainingMs <= 300 -> {
                    // Habis: pause (service tetap hidup, tidak dibunuh kasar),
                    // volume dikembalikan untuk putaran berikutnya.
                    SleepTimer.clearFromService()
                    p.pause()
                    p.volume = 1f
                    updateWidget()
                }
                else -> {
                    // Fade halus di detik-detik terakhir, durasinya
                    // pilihan pengguna di Pengaturan (5/10/20 dtk, default 5).
                    // Berlaku juga mode akhir lagu: fade di ujung lagu.
                    val fadeWindow = settings.sleepFadeSeconds * 1_000L
                    p.volume = if (remainingMs < fadeWindow) {
                        (remainingMs.toFloat() / fadeWindow).coerceIn(0.05f, 1f)
                    } else {
                        1f
                    }
                    sleepTickScheduled = true
                    mainHandler.postDelayed(this, 400)
                }
            }
        }
    }

    // --- Crossfade + gapless (0.7.1) ----------------------------------------
    //
    // Gapless adalah perilaku bawaan transisi playlist ExoPlayer dan
    // sudah ditopang prefetch lagu berikutnya oleh UI; yang ditambah di
    // sini hanya overlap volume opsional. Semua kegagalan crossfade
    // (player kedua error/buffering lama, pengguna skip/jeda/seek,
    // sleep timer, stop) membatalkan overlap dan mengembalikan volume
    // player utama — playback utama tidak pernah bergantung padanya.

    private enum class CrossfadeState { IDLE, FADING, HANDOVER, RESTORING }

    private fun ensureCrossfadeTick() {
        if (!crossfadeTickScheduled) {
            crossfadeTickScheduled = true
            mainHandler.post(crossfadeTick)
        }
    }

    private val crossfadeTick = object : Runnable {
        override fun run() {
            crossfadeTickScheduled = false
            val p = player ?: return
            val seconds = settings.crossfadeSeconds
            when (crossfadeState) {
                CrossfadeState.IDLE -> {
                    if (seconds > 0) maybeStartCrossfade(p, seconds)
                }
                CrossfadeState.FADING -> tickCrossfadeFading(p, seconds)
                CrossfadeState.HANDOVER -> tickCrossfadeHandover(p)
                CrossfadeState.RESTORING -> tickCrossfadeRestoring(p)
            }
            if (seconds > 0 || crossfadeState != CrossfadeState.IDLE) {
                crossfadeTickScheduled = true
                // Saat jeda/tidak bunyi cukup denyut lambat; 200 ms
                // hanya perlu selama lagu berjalan / overlap aktif.
                val delayMs = if (crossfadeState == CrossfadeState.IDLE &&
                    !p.isPlaying
                ) 1_000L else 200L
                mainHandler.postDelayed(this, delayMs)
            }
        }
    }

    private fun maybeStartCrossfade(p: ExoPlayer, seconds: Int) {
        if (!p.isPlaying || !p.playWhenReady) return
        if (p.playbackState != Player.STATE_READY) return
        if (p.repeatMode == Player.REPEAT_MODE_ONE) return
        if (SleepTimer.active) return
        val duration = p.duration
        if (duration <= 0) return
        val nextIndex = p.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) return
        val current = p.currentMediaItem ?: return
        val next = p.getMediaItemAt(nextIndex)
        if (next.mediaId == current.mediaId) return
        val remaining = duration - p.currentPosition
        // Lagu pendek: overlap dibatasi sepertiga durasi supaya awal
        // lagu tidak langsung tertimpa lagu berikutnya.
        val planned = minOf(seconds * 1_000L, duration / 3)
        if (remaining > planned + 400L) return
        val effective = minOf(planned, remaining)
        if (effective < 800L) return

        val secondary = crossfadePlayer ?: buildCrossfadePlayer().also {
            crossfadePlayer = it
        }
        crossfadeFromId = current.mediaId
        crossfadeToId = next.mediaId
        crossfadeEffectiveMs = effective
        crossfadeStartedElapsedMs = SystemClock.elapsedRealtime()
        crossfadeSecondaryPlaying = false
        crossfadeState = CrossfadeState.FADING
        secondary.volume = 0f
        secondary.setMediaItem(next)
        secondary.prepare()
        secondary.play()
    }

    private fun buildCrossfadePlayer(): ExoPlayer {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 30_000, 500, 1_500)
            .build()
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory ?: DefaultMediaSourceFactory(this))
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                // JANGAN ambil audio focus: player utama pemiliknya;
                // merebutnya akan menjeda lagu yang sedang fade-out.
                /* handleAudioFocus = */ false,
            )
            .setHandleAudioBecomingNoisy(false)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().also { secondary ->
                secondary.setPauseAtEndOfMediaItems(false)
                secondary.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        // Lagu masuk gagal di player kedua: batalkan
                        // overlap; transisi gapless biasa tetap terjadi
                        // dan fallback klien UI menangani bila perlu.
                        if (crossfadeState == CrossfadeState.FADING) {
                            cancelCrossfade(restoreVolume = true)
                        }
                    }
                })
            }
    }

    private fun tickCrossfadeFading(p: ExoPlayer, seconds: Int) {
        val secondary = crossfadePlayer
        if (secondary == null || seconds <= 0 || SleepTimer.active) {
            cancelCrossfade(restoreVolume = true)
            return
        }
        if (secondary.isPlaying) crossfadeSecondaryPlaying = true
        val elapsed = SystemClock.elapsedRealtime() - crossfadeStartedElapsedMs
        // Player kedua tidak kunjung bunyi (buffering jaringan): jangan
        // tenggelamkan lagu lama demi lagu masuk yang belum siap.
        if (!crossfadeSecondaryPlaying &&
            elapsed > minOf(2_500L, crossfadeEffectiveMs / 2)
        ) {
            cancelCrossfade(restoreVolume = true)
            return
        }
        val fraction = (elapsed.toFloat() / crossfadeEffectiveMs).coerceIn(0f, 1f)
        val (outVolume, inVolume) = crossfadeVolumes(fraction)
        p.volume = outVolume
        secondary.volume = inVolume
        val remaining = if (p.duration > 0) p.duration - p.currentPosition else Long.MAX_VALUE
        if (fraction >= 1f || remaining <= 250L) {
            beginCrossfadeHandover(alreadyAdvanced = false)
        }
    }

    /**
     * Player utama maju ke lagu berikutnya pada posisi yang sudah
     * dimainkan player kedua; player kedua tetap bunyi sampai player
     * utama terbukti bunyi di posisi yang sama (atau batas waktu),
     * supaya handover tidak menimbulkan jeda/ulang dari awal.
     */
    private fun beginCrossfadeHandover(alreadyAdvanced: Boolean) {
        val p = player ?: return
        val secondary = crossfadePlayer ?: return
        if (!alreadyAdvanced) {
            if (p.nextMediaItemIndex == C.INDEX_UNSET) {
                cancelCrossfade(restoreVolume = true)
                return
            }
            crossfadeInternalSeekUntilMs = SystemClock.elapsedRealtime() + 1_500L
            val targetPosition = secondary.currentPosition.coerceAtLeast(0)
            p.seekToNextMediaItem()
            if (targetPosition > 0) p.seekTo(targetPosition)
            p.play()
        } else {
            crossfadeInternalSeekUntilMs = SystemClock.elapsedRealtime() + 1_500L
            val targetPosition = secondary.currentPosition.coerceAtLeast(0)
            if (targetPosition > 0) p.seekTo(targetPosition)
        }
        p.volume = 0f
        secondary.volume = 1f
        crossfadeHandoverDeadlineMs = SystemClock.elapsedRealtime() + 4_000L
        crossfadeState = CrossfadeState.HANDOVER
    }

    private fun tickCrossfadeHandover(p: ExoPlayer) {
        val secondary = crossfadePlayer
        if (secondary == null) {
            finishCrossfadeHandover(p)
            return
        }
        val mainReady = p.isPlaying &&
            p.currentMediaItem?.mediaId == crossfadeToId &&
            abs(p.currentPosition - secondary.currentPosition) < 1_500L
        if (mainReady ||
            SystemClock.elapsedRealtime() > crossfadeHandoverDeadlineMs
        ) {
            finishCrossfadeHandover(p)
        }
    }

    private fun finishCrossfadeHandover(p: ExoPlayer) {
        crossfadePlayer?.let {
            it.stop()
            it.clearMediaItems()
            it.volume = 0f
        }
        crossfadeState = CrossfadeState.IDLE
        crossfadeFromId = null
        crossfadeToId = null
        if (!SleepTimer.active) p.volume = 1f
    }

    /** Batalkan overlap; volume utama dipulihkan halus (bukan lompat). */
    private fun cancelCrossfade(restoreVolume: Boolean) {
        crossfadePlayer?.let {
            it.stop()
            it.clearMediaItems()
            it.volume = 0f
        }
        crossfadeFromId = null
        crossfadeToId = null
        val p = player
        if (restoreVolume && p != null && !SleepTimer.active && p.volume < 0.99f) {
            crossfadeRestoreFromVolume = p.volume
            crossfadeRestoreStartedMs = SystemClock.elapsedRealtime()
            crossfadeState = CrossfadeState.RESTORING
            ensureCrossfadeTick()
        } else {
            crossfadeState = CrossfadeState.IDLE
            if (p != null && !SleepTimer.active) p.volume = 1f
        }
    }

    private fun tickCrossfadeRestoring(p: ExoPlayer) {
        val elapsed = SystemClock.elapsedRealtime() - crossfadeRestoreStartedMs
        val fraction = (elapsed / 400f).coerceIn(0f, 1f)
        p.volume = crossfadeRestoreFromVolume +
            (1f - crossfadeRestoreFromVolume) * fraction
        if (fraction >= 1f) {
            p.volume = 1f
            crossfadeState = CrossfadeState.IDLE
        }
    }

    // --- Equalizer + bass boost ---------------------------------------------

    private fun setupAudioEffects(exoPlayer: ExoPlayer) {
        val sessionId = exoPlayer.audioSessionId
        if (sessionId == C.AUDIO_SESSION_ID_UNSET) return
        equalizer = runCatching { Equalizer(0, sessionId) }.getOrNull()
        bassBoost = runCatching { BassBoost(0, sessionId) }.getOrNull()
        applyEqSettings(settings.loadEq())
    }

    /**
     * Snapshot putar untuk pembatas unduhan: (sedang streaming online,
     * cadangan buffer detik). ExoPlayer hanya boleh dibaca di thread
     * utama, jadi snapshot diperbarui berkala ke variabel volatile dan
     * dibaca mesin unduhan dari thread mana pun. Lagu yang sedang bunyi
     * selalu prioritas: unduhan mengurangi koneksi paralelnya bila
     * buffer tipis, jangan sampai lagu buffering demi unduhan.
     */
    @Volatile var streamingOnline: Boolean = false
        private set
    @Volatile var bufferedAheadSeconds: Long = Long.MAX_VALUE
        private set

    private val snapshotTick = object : Runnable {
        override fun run() {
            val p = player
            if (p != null) {
                val uri = p.currentMediaItem?.localConfiguration?.uri
                val online = uri != null &&
                    (uri.scheme == "http" || uri.scheme == "https")
                streamingOnline = online && p.playWhenReady &&
                    p.playbackState != Player.STATE_ENDED
                bufferedAheadSeconds = if (online) {
                    ((p.bufferedPosition - p.currentPosition) / 1000)
                        .coerceAtLeast(0)
                } else Long.MAX_VALUE
            }
            if (settings.crossfadeSeconds > 0) ensureCrossfadeTick()
            mainHandler.postDelayed(this, 2_000)
        }
    }

    /** Null bila perangkat tidak menyediakan equalizer. */
    fun eqInfo(): EqInfo? {
        val eq = equalizer ?: return null
        return runCatching {
            val range = eq.bandLevelRange
            EqInfo(
                bandFreqHz = (0 until eq.numberOfBands.toInt()).map { band ->
                    eq.getCenterFreq(band.toShort()) / 1000
                },
                minLevelMb = range[0].toInt(),
                maxLevelMb = range[1].toInt(),
                presets = (0 until eq.numberOfPresets.toInt()).map { preset ->
                    eq.getPresetName(preset.toShort())
                },
            )
        }.getOrNull()
    }

    /** Terapkan + simpan pengaturan EQ (dipanggil layar Pengaturan). */
    fun applyEqSettings(eqSettings: EqSettings) {
        settings.saveEq(eqSettings)
        val eq = equalizer
        if (eq != null) {
            runCatching {
                if (eqSettings.enabled && eqSettings.presetIndex >= 0 &&
                    eqSettings.presetIndex < eq.numberOfPresets
                ) {
                    eq.usePreset(eqSettings.presetIndex.toShort())
                } else if (eqSettings.bandLevelsMb.isNotEmpty()) {
                    val range = eq.bandLevelRange
                    eqSettings.bandLevelsMb.forEachIndexed { band, level ->
                        if (band < eq.numberOfBands) {
                            eq.setBandLevel(
                                band.toShort(),
                                level.coerceIn(range[0].toInt(), range[1].toInt()).toShort(),
                            )
                        }
                    }
                }
                eq.enabled = eqSettings.enabled
            }
        }
        val bass = bassBoost
        if (bass != null) {
            runCatching {
                if (bass.strengthSupported) {
                    bass.setStrength(
                        eqSettings.bassStrength.coerceIn(0, 1000).toShort()
                    )
                }
                bass.enabled = eqSettings.bassEnabled
            }
        }
    }

    // --- Android Auto / browse ----------------------------------------------
    //
    // Pohon browse sederhana dari data lokal yang sama dengan UI:
    // root -> Terakhir diputar / Lagu Disukai / Playlist / Unduhan.
    // Item lagu hanya membawa mediaId=videoId; saat dipilih (onSetMediaItems
    // tanpa URI), service me-resolve stream-nya (atau file unduhan lokal)
    // plus beberapa lagu berikutnya dari daftar yang sama supaya tombol
    // next di mobil bekerja. Item dari UI aplikasi selalu sudah ber-URI
    // dan diteruskan apa adanya — antrean UI tidak diganggu.

    private val libraryCallback = object : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // Izinkan perintah kustom stop untuk semua controller
            // (notifikasi, Android Auto, UI) di samping perintah bawaan.
            val sessionCommands =
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                    .buildUpon()
                    .add(SessionCommand(ACTION_STOP, Bundle.EMPTY))
                    .build()
            return MediaSession.ConnectionResult.accept(
                sessionCommands,
                MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS,
            )
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_STOP) {
                // Sama persis dengan stop dari UI; UI menyelaraskan
                // antreannya lewat transisi item -> null.
                stopPlaybackAndForeground()
                return Futures.immediateFuture(
                    SessionResult(SessionResult.RESULT_SUCCESS)
                )
            }
            return Futures.immediateFuture(
                SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED)
            )
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = if (params?.isRecent == true) {
                browsableItem(ID_RECENT, t("Terakhir diputar"), t("Riwayat putar WaveList"))
            } else {
                browsableItem(ID_ROOT, "WaveList", t("Playlist, unduhan, dan riwayat"))
            }
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children = childrenOf(parentId)
                ?: return Futures.immediateFuture(
                    LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
                )
            val from = (page * pageSize).coerceIn(0, children.size)
            val to = (from + pageSize).coerceIn(from, children.size)
            return Futures.immediateFuture(
                LibraryResult.ofItemList(
                    ImmutableList.copyOf(children.subList(from, to)), params,
                )
            )
        }

        override fun onAddMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            if (mediaItems.all { it.localConfiguration?.uri != null }) {
                return Futures.immediateFuture(mediaItems)
            }
            return asyncResolve { mediaItems.mapNotNull { resolveBrowseItem(it) } }
        }

        override fun onSetMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // Dari UI aplikasi: item sudah ber-URI, teruskan apa adanya.
            if (mediaItems.all { it.localConfiguration?.uri != null }) {
                return Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(
                        mediaItems, startIndex, startPositionMs,
                    )
                )
            }
            return asyncResolve {
                val selected = mediaItems.getOrNull(startIndex) ?: mediaItems.first()
                val siblings = siblingSongs(selected.mediaId)
                val start = siblings.indexOfFirst { it.videoId == selected.mediaId }
                val window = if (start >= 0) {
                    siblings.drop(start).take(AUTO_QUEUE_WINDOW)
                } else {
                    listOfNotNull(findSong(selected.mediaId))
                }
                val resolved = window.mapNotNull { song -> playableItem(song) }
                check(resolved.isNotEmpty()) { t("Lagu tidak bisa diputar") }
                MediaSession.MediaItemsWithStartPosition(resolved, 0, startPositionMs)
            }
        }
    }

    private fun <T> asyncResolve(block: () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        browseExecutor.execute {
            try {
                future.set(block())
            } catch (e: Exception) {
                future.setException(e)
            }
        }
        return future
    }

    private fun browsableItem(id: String, title: String, subtitle: String): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .build()
            )
            .build()

    private fun songItem(song: Song): MediaItem =
        MediaItem.Builder()
            .setMediaId(song.videoId)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(song.thumbnailUrl?.let { Uri.parse(thumbAt(it, 544)) })
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build()
            )
            .build()

    private fun childrenOf(parentId: String): List<MediaItem>? = when {
        parentId == ID_ROOT -> listOf(
            browsableItem(ID_RECENT, t("Terakhir diputar"), t("Riwayat putar")),
            browsableItem(ID_LIKED, t("Lagu Disukai"), t("Lagu yang kamu sukai")),
            browsableItem(ID_PLAYLISTS, t("Playlist"), t("Semua playlist lokal")),
            browsableItem(ID_DOWNLOADS, t("Unduhan"), t("Bisa diputar offline")),
        ) + if (hasLocalAudioPermission(this)) {
            listOf(
                browsableItem(
                    ID_LOCAL, t("Perpustakaan lokal"), t("Lagu dari HP ini"),
                )
            )
        } else {
            emptyList()
        }
        parentId == ID_RECENT ->
            HistoryStore(this).load().take(50).map { songItem(it.song) }
        parentId == ID_LIKED ->
            PlaylistStore(this).load().firstOrNull { it.liked }
                ?.songs?.map { songItem(it) } ?: emptyList()
        parentId == ID_PLAYLISTS ->
            PlaylistStore(this).load().filter { !it.liked }.map { playlist ->
                browsableItem(
                    ID_PLAYLIST_PREFIX + playlist.id,
                    playlist.name,
                    tf("%d lagu", playlist.songs.size),
                )
            }
        parentId.startsWith(ID_PLAYLIST_PREFIX) -> {
            val id = parentId.removePrefix(ID_PLAYLIST_PREFIX)
            PlaylistStore(this).load().firstOrNull { it.id == id }
                ?.songs?.map { songItem(it) } ?: emptyList()
        }
        parentId == ID_DOWNLOADS ->
            DownloadStore(this).load().values
                .sortedByDescending { it.downloadedAt }
                .map { songItem(it.song) }
        parentId == ID_LOCAL ->
            // Tanpa izin daftarnya kosong (node-nya pun tidak ditampilkan).
            queryLocalTracks(this).take(500).map { songItem(it.song) }
        else -> null
    }

    /** Semua daftar lagu lokal, untuk mencari saudara antrean Android Auto. */
    private fun localSongLists(): List<List<Song>> {
        val playlists = PlaylistStore(this).load()
        return listOf(
            HistoryStore(this).load().map { it.song },
            playlists.firstOrNull { it.liked }?.songs ?: emptyList(),
        ) + playlists.filter { !it.liked }.map { it.songs } + listOf(
            DownloadStore(this).load().values
                .sortedByDescending { it.downloadedAt }.map { it.song },
            queryLocalTracks(this).map { it.song },
        )
    }

    private fun siblingSongs(videoId: String): List<Song> =
        localSongLists().firstOrNull { list -> list.any { it.videoId == videoId } }
            ?: emptyList()

    private fun findSong(videoId: String): Song? =
        localSongLists().firstNotNullOfOrNull { list ->
            list.firstOrNull { it.videoId == videoId }
        }

    private fun resolveBrowseItem(item: MediaItem): MediaItem? {
        if (item.localConfiguration?.uri != null) return item
        val song = findSong(item.mediaId) ?: return null
        return playableItem(song)
    }

    /** MediaItem siap putar: file lokal/unduhan bila ada, selain itu stream. */
    private fun playableItem(song: Song): MediaItem? {
        val localUri = song.localContentUri()
        if (localUri != null) {
            // Lagu HP sendiri; tanpa izin audio URI-nya tidak terbaca.
            if (!hasLocalAudioPermission(this)) return null
            return MediaItem.Builder()
                .setMediaId(song.videoId)
                .setUri(localUri)
                .setMediaMetadata(songItem(song).mediaMetadata)
                .build()
        }
        val downloadStore = DownloadStore(this)
        val localFile: File? = downloadStore.load()[song.videoId]
            ?.let { downloadStore.fileFor(it) }
            ?.takeIf { it.exists() && it.length() > 0 }
        val uri = if (localFile != null) {
            Uri.fromFile(localFile)
        } else {
            runCatching {
                Uri.parse(
                    resolveStreamQuality(song.videoId, settings.quality.core).url
                )
            }.getOrNull() ?: return null
        }
        return MediaItem.Builder()
            .setMediaId(song.videoId)
            .setUri(uri)
            .setMediaMetadata(songItem(song).mediaMetadata)
            .build()
    }

    companion object {
        /** Instance hidup untuk UI (EQ, sleep timer); satu proses. */
        @Volatile
        var instance: PlaybackService? = null
            private set

        /** Perintah kustom tombol stop notifikasi/Android Auto. */
        const val ACTION_STOP = "com.ilwanlabs.wavelist.action.STOP"

        private const val ID_ROOT = "root"
        private const val ID_RECENT = "recent"
        private const val ID_LIKED = "liked"
        private const val ID_PLAYLISTS = "playlists"
        private const val ID_PLAYLIST_PREFIX = "playlist:"
        private const val ID_DOWNLOADS = "downloads"
        private const val ID_LOCAL = "local-library"
        /** Lagu terpilih + berikutnya yang di-resolve untuk Android Auto. */
        private const val AUTO_QUEUE_WINDOW = 5
    }
}


/**
 * Ramp volume crossfade equal-power: jumlah daya kedua lagu tetap
 * (cos^2 + sin^2 = 1) sehingga titik tengah tidak terasa tenggelam
 * seperti ramp linear. Mengembalikan (volume lagu lama, lagu masuk).
 */
fun crossfadeVolumes(fraction: Float): Pair<Float, Float> {
    val f = fraction.coerceIn(0f, 1f)
    val angle = f * (PI / 2).toFloat()
    return cos(angle) to sin(angle)
}
