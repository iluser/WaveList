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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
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
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private val settings by lazy { SettingsStore(this) }
    private val browseExecutor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var sleepTickScheduled = false

    override fun onCreate() {
        super.onCreate()
        instance = this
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
        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    // HTTP lewat ChunkedHttpDataSource: googlevideo
                    // men-throttle Range terbuka (probe: 35 KB/s) tapi
                    // melayani chunk Range 512 KB jauh lebih cepat
                    // (1,00 MB/s). File lokal tetap jalur DefaultDataSource.
                    DefaultDataSource.Factory(
                        this, ChunkedHttpDataSource.Factory(httpFactory)
                    )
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
        player = exoPlayer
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
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) = updateWidget()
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
        if (!SleepTimer.active) {
            player?.volume = 1f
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
                    // Fade halus di detik-detik terakhir.
                    val fadeWindow = if (SleepTimer.endOfTrack) 4_000L else 5_000L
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
                browsableItem(ID_RECENT, "Terakhir diputar", "Riwayat putar WaveList")
            } else {
                browsableItem(ID_ROOT, "WaveList", "Playlist, unduhan, dan riwayat")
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
                check(resolved.isNotEmpty()) { "Lagu tidak bisa diputar" }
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
            browsableItem(ID_RECENT, "Terakhir diputar", "Riwayat putar"),
            browsableItem(ID_LIKED, LIKED_PLAYLIST_NAME, "Lagu favorit Bos"),
            browsableItem(ID_PLAYLISTS, "Playlist", "Semua playlist lokal"),
            browsableItem(ID_DOWNLOADS, "Unduhan", "Bisa diputar offline"),
        )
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
                    "${playlist.songs.size} lagu",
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
                .sortedByDescending { it.downloadedAt }.map { it.song }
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

    /** MediaItem siap putar: file unduhan lokal bila ada, selain itu stream. */
    private fun playableItem(song: Song): MediaItem? {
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
        /** Lagu terpilih + berikutnya yang di-resolve untuk Android Auto. */
        private const val AUTO_QUEUE_WINDOW = 5
    }
}
