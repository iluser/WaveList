package com.ilwanlabs.wavelist

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.lyrics as fetchLyrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Mesin unduhan WaveList. Dulu unduhan jalan di coroutine UI: mati saat
 * aplikasi di-background/dibunuh MIUI, dan kegagalannya hilang senyap
 * (status gagal tidak pernah ditampilkan, antrean tidak persisten).
 * Sekarang:
 * - Antrean + status gagal persisten (DownloadQueueStore), dipulihkan
 *   saat aplikasi dibuka dan dilanjutkan otomatis.
 * - Worker jalan di foreground service dengan notifikasi progres
 *   (persen + kecepatan + sisa waktu + tombol batal), jadi tetap jalan
 *   walau UI ditutup dan tidak dibunuh Doze/MIUI.
 * - Lirik tiap lagu yang diunduh diambil paralel dan disimpan permanen
 *   (DownloadLyricsStore); gagal lirik tidak menggagalkan audio dan
 *   dilengkapi otomatis saat online (backfill unduhan lama juga).
 * UI dan service satu proses: keadaan dibaca langsung dari objek ini.
 */
object DownloadEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var appContext: Context? = null
    private var store: DownloadStore? = null
    private var queueStore: DownloadQueueStore? = null
    private var lyricsStore: DownloadLyricsStore? = null
    private var lyricsCache: LyricsCache? = null
    private var initialized = false
    private var workerJob: Job? = null
    private var backfillJob: Job? = null

    /** Lagu terunduh utuh, kunci videoId. */
    var records by mutableStateOf<Map<String, DownloadRecord>>(emptyMap())
        private set

    /** Antrean persisten: antre + sedang + gagal (gagal tetap tampil). */
    val items = mutableStateListOf<PendingDownload>()

    /** Keadaan per lagu untuk UI (antre/sedang+gagal). */
    val states = mutableStateMapOf<String, DownloadState>()

    /** videoId yang liriknya sudah tersimpan permanen. */
    var lyricsSavedIds by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Pesan sekali tampil untuk toast UI (id, pesan). */
    var event by mutableStateOf<Pair<Long, String>?>(null)
        private set

    @Volatile
    private var cancelCurrentId: String? = null

    /**
     * Sedang hapus-semua-data: persist/emit/lirik latar ditahan
     * supaya data lama tidak ditulis lagi sesudah file dihapus.
     * Dilepas finishWipe() sesudah penghapusan file selesai.
     */
    @Volatile
    private var wiping = false

    @Volatile
    var currentSong: Song? = null
        private set

    @Volatile
    var currentProgress: DownloadProgress? = null
        private set

    val isWorking: Boolean get() = workerJob?.isActive == true

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val ctx = context.applicationContext
        appContext = ctx
        store = DownloadStore(ctx)
        queueStore = DownloadQueueStore(ctx)
        lyricsStore = DownloadLyricsStore(ctx)
        lyricsCache = LyricsCache(ctx)
        records = store!!.load()
        lyricsSavedIds = lyricsStore!!.ids()
        val restored = queueStore!!.load()
            .filter { it.song.videoId !in records }
        items.clear()
        items.addAll(restored)
        for (item in restored) {
            states[item.song.videoId] = if (item.failedMessage != null) {
                DownloadState.Failed(
                    item.failedMessage,
                    store!!.partialPercent(item.song),
                )
            } else {
                DownloadState.Queued
            }
        }
        // Antrean yang tertinggal (proses mati/background) dilanjutkan
        // otomatis begitu aplikasi dibuka lagi.
        if (restored.any { it.failedMessage == null }) {
            startService(ctx)
        }
        backfillLyrics()
    }

    private fun emit(message: String) {
        if (wiping) return
        event = System.currentTimeMillis() to message
    }

    private fun persistQueue() {
        if (wiping) return
        val snapshot = items.toList()
        scope.launch(Dispatchers.IO) { if (!wiping) queueStore?.save(snapshot) }
    }

    private fun persistRecords() {
        if (wiping) return
        val snapshot = records
        scope.launch(Dispatchers.IO) { if (!wiping) store?.save(snapshot) }
    }

    fun localFileFor(song: Song): java.io.File? =
        records[song.videoId]?.let { store?.fileFor(it) }
            ?.takeIf { it.exists() && it.length() > 0 }

    /** Lirik permanen lagu terunduh (offline), bila ada. */
    suspend fun savedLyrics(videoId: String) =
        withContext(Dispatchers.IO) { lyricsStore?.get(videoId) }

    fun hasSavedLyrics(videoId: String): Boolean = videoId in lyricsSavedIds

    /** Simpan lirik permanen untuk lagu terunduh (dipakai juga jalur UI). */
    fun saveLyricsForDownload(videoId: String, lyrics: com.ilwanlabs.wavelist.core.Lyrics) {
        if (lyrics.lines.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            lyricsStore?.save(videoId, lyrics)
            withContext(Dispatchers.Main) {
                lyricsSavedIds = lyricsSavedIds + videoId
            }
        }
    }

    fun enqueue(context: Context, songs: List<Song>, quality: StreamQuality): Int {
        init(context)
        var added = 0
        // Lagu lokal (local:<id>) sudah ada di HP, tidak pernah diunduh.
        for (song in songs.filter { !it.isLocal }.distinctBy { it.videoId }) {
            if (records.containsKey(song.videoId)) continue
            val existing = items.firstOrNull { it.song.videoId == song.videoId }
            if (existing != null) {
                if (existing.failedMessage != null) {
                    // Ketuk unduh pada lagu gagal = coba lagi (resume).
                    retry(song)
                    added++
                }
                continue
            }
            items.add(PendingDownload(song, quality))
            states[song.videoId] = DownloadState.Queued
            added++
        }
        if (added > 0) {
            persistQueue()
            emit(
                if (added == 1) t("Mengunduh 1 lagu…")
                else tf("Mengunduh %d lagu (antre satu per satu)…", added)
            )
            startService(context)
        } else if (songs.any { !it.isLocal }) {
            emit(t("Semua lagu ini sudah terunduh"))
        }
        return added
    }

    /** Coba lagi lagu gagal: lanjut resume dari .part yang tersisa. */
    fun retry(song: Song) {
        val idx = items.indexOfFirst { it.song.videoId == song.videoId }
        if (idx < 0) return
        items[idx] = items[idx].copy(failedMessage = null)
        states[song.videoId] = DownloadState.Queued
        persistQueue()
        appContext?.let { startService(it) }
    }

    /** Batalkan satu unduhan (antre atau sedang). .part dipertahankan. */
    fun cancel(song: Song) {
        if (currentSong?.videoId == song.videoId) {
            cancelCurrentId = song.videoId
            return // worker yang membersihkan sesudah berhenti
        }
        items.removeAll { it.song.videoId == song.videoId }
        states.remove(song.videoId)
        persistQueue()
        emit(tf("Unduhan %s dibatalkan", song.title))
    }

    fun cancelAll() {
        currentSong?.let { cancelCurrentId = it.videoId }
        val currentId = currentSong?.videoId
        items.removeAll { it.song.videoId != currentId }
        val keep = states[currentId]
        states.clear()
        if (currentId != null && keep != null) states[currentId] = keep
        persistQueue()
    }

    fun deleteDownload(song: Song) {
        val record = records[song.videoId] ?: return
        scope.launch(Dispatchers.IO) {
            store?.fileFor(record)?.delete()
            lyricsStore?.delete(song.videoId)
        }
        records = records - song.videoId
        lyricsSavedIds = lyricsSavedIds - song.videoId
        states.remove(song.videoId)
        persistRecords()
        emit(tf("Unduhan %s dihapus", song.title))
    }

    fun deleteAllDownloads(keepVideoId: String?) {
        val toDelete = records.values.filter { it.song.videoId != keepVideoId }
        scope.launch(Dispatchers.IO) {
            toDelete.forEach {
                store?.fileFor(it)?.delete()
                lyricsStore?.delete(it.song.videoId)
            }
        }
        records = records.filterKeys { it == keepVideoId }
        lyricsSavedIds = lyricsSavedIds.filter { it == keepVideoId }.toSet()
        persistRecords()
        emit(
            if (keepVideoId != null && toDelete.isNotEmpty())
                t("Unduhan dihapus (lagu yang sedang diputar dipertahankan)")
            else t("Semua unduhan dihapus")
        )
    }

    /**
     * Hapus semua data (Pengaturan): batalkan unduhan berjalan lewat
     * mekanisme cancel yang sama dengan tombol batal (worker
     * memeriksa isCancelled per potongan), kosongkan antrean +
     * catatan di memori, dan tahan semua penulisan sampai
     * finishWipe(). File-nya sendiri dihapus pemanggil
     * (wipeAppDataFiles) sesudah fungsi ini kembali.
     *
     * Worker TIDAK di-cancel coroutine-nya: catch Exception di
     * runWorker akan menelan CancellationException dan menandai
     * lagu gagal. Menunggu worker selesai dibatasi waktu supaya
     * jaringan macet tidak menggantung penghapusan; .part yang
     * masih terbuka sesudah file dihapus tidak berbahaya (handle
     * ke file ter-unlink) dan persist ditahan selama wiping.
     */
    suspend fun wipeAll() {
        wiping = true
        currentSong?.let { cancelCurrentId = it.videoId }
        items.clear()
        states.clear()
        records = emptyMap()
        lyricsSavedIds = emptySet()
        event = null
        backfillJob?.cancel()
        withTimeoutOrNull(15_000) { workerJob?.join() }
        withTimeoutOrNull(5_000) { backfillJob?.join() }
        currentSong = null
        currentProgress = null
        cancelCurrentId = null
        DownloadService.instance?.stopIfIdle()
    }

    /** Penghapusan file selesai: mesin boleh menulis lagi. */
    fun finishWipe() {
        wiping = false
    }

    private fun startService(context: Context) {
        val intent = Intent(context, DownloadService::class.java)
            .setAction(DownloadService.ACTION_START)
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure {
                // Foreground service ditolak sistem (mis. dari background):
                // worker tetap jalan di proses ini, tidak hilang senyap.
                ensureWorker()
            }
    }

    /** Dipanggil DownloadService; aman dipanggil berkali-kali. */
    fun ensureWorker() {
        if (workerJob?.isActive == true) return
        workerJob = scope.launch { runWorker() }
    }

    private suspend fun runWorker() {
        try {
            while (true) {
                val item = items.firstOrNull { it.failedMessage == null } ?: break
                val song = item.song
                if (records.containsKey(song.videoId)) {
                    items.remove(item)
                    states.remove(song.videoId)
                    persistQueue()
                    continue
                }
                currentSong = song
                currentProgress = null
                states[song.videoId] = DownloadState.Downloading(null)
                DownloadService.instance?.refreshNotification()
                // Lirik diambil paralel, disimpan permanen; gagalnya
                // tidak menggagalkan unduhan audio.
                val lyricsJob = scope.launch(Dispatchers.IO) { fetchAndSaveLyrics(song) }
                try {
                    val record = downloadSong(
                        song = song,
                        downloadsDir = store!!.downloadsDir,
                        quality = item.quality,
                        isCancelled = { cancelCurrentId == song.videoId },
                        // Lagu yang sedang streaming selalu prioritas:
                        // buffer tipis -> unduhan turun ke 1 koneksi.
                        maxParallel = {
                            val pb = PlaybackService.instance
                            when {
                                pb == null || !pb.streamingOnline -> 4
                                pb.bufferedAheadSeconds < 15 -> 1
                                pb.bufferedAheadSeconds < 40 -> 2
                                else -> 3
                            }
                        },
                    ) { progress ->
                        scope.launch {
                            if (states[song.videoId] is DownloadState.Downloading) {
                                val merged = if (progress.percent == null &&
                                    progress.note != null
                                ) {
                                    // Catatan retry: pertahankan persen terakhir.
                                    val prev = (states[song.videoId] as? DownloadState.Downloading)
                                        ?.progress
                                    progress.copy(
                                        percent = prev?.percent,
                                        downloadedBytes = prev?.downloadedBytes ?: 0,
                                        totalBytes = prev?.totalBytes,
                                    )
                                } else progress
                                states[song.videoId] = DownloadState.Downloading(merged)
                                currentProgress = merged
                                DownloadService.instance?.refreshNotification()
                            }
                        }
                    }
                    records = records + (song.videoId to record)
                    persistRecords()
                    items.removeAll { it.song.videoId == song.videoId }
                    states.remove(song.videoId)
                    persistQueue()
                    emit(tf("%s terunduh (%s)", song.title, fmtBytes(record.sizeBytes)))
                } catch (e: DownloadCancelledException) {
                    items.removeAll { it.song.videoId == song.videoId }
                    states.remove(song.videoId)
                    persistQueue()
                    emit(tf("Unduhan %s dibatalkan — bagian yang sudah terunduh disimpan, ketuk unduh untuk melanjutkan", song.title))
                } catch (e: Exception) {
                    // Gagal WAJIB tetap tampil + alasan + bisa coba lagi.
                    val reason = friendlyDownloadError(e)
                    val idx = items.indexOfFirst { it.song.videoId == song.videoId }
                    if (idx >= 0) items[idx] = items[idx].copy(failedMessage = reason)
                    states[song.videoId] = DownloadState.Failed(
                        reason,
                        store?.partialPercent(song),
                    )
                    persistQueue()
                    emit(tf("Unduhan %s gagal: %s", song.title, reason))
                } finally {
                    if (cancelCurrentId == song.videoId) cancelCurrentId = null
                    currentSong = null
                    currentProgress = null
                    lyricsJob.join()
                }
            }
        } finally {
            workerJob = null
            DownloadService.instance?.stopIfIdle()
        }
    }

    /** Ambil lirik (cache -> jaringan) dan simpan permanen untuk unduhan. */
    private suspend fun fetchAndSaveLyrics(song: Song) {
        if (wiping) return
        if (lyricsStore?.has(song.videoId) == true) return
        try {
            val lyrics = lyricsCache?.get(song.videoId) ?: fetchLyrics(
                song.videoId, song.title, song.artist, song.durationSeconds,
            ).also { lyricsCache?.put(song.videoId, it) }
            if (lyrics.lines.isNotEmpty() && !wiping) {
                lyricsStore?.save(song.videoId, lyrics)
                withContext(Dispatchers.Main) {
                    lyricsSavedIds = lyricsSavedIds + song.videoId
                }
            }
        } catch (_: Exception) {
            // Lirik belum dapat (offline/tidak ada): dilengkapi backfill
            // saat aplikasi dibuka lagi dalam keadaan online.
        }
    }

    /** Lengkapi lirik unduhan lama yang belum punya simpanan permanen. */
    fun backfillLyrics() {
        if (backfillJob?.isActive == true) return
        backfillJob = scope.launch(Dispatchers.IO) {
            val missing = records.values
                .map { it.song }
                .filter { lyricsStore?.has(it.videoId) != true }
            for (song in missing) {
                fetchAndSaveLyrics(song)
            }
        }
    }
}

/**
 * Foreground service unduhan: menjaga proses tetap hidup selama antrean
 * berjalan (anti Doze/MIUI) dengan notifikasi progres yang bisa
 * dibatalkan. Logika antrean ada di DownloadEngine.
 */
class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        syncUiLanguage(this)
        DownloadEngine.init(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_ALL -> {
                DownloadEngine.cancelAll()
                refreshNotification()
                return START_STICKY
            }
            else -> {
                startForegroundCompat(buildNotification())
                DownloadEngine.ensureWorker()
                if (!DownloadEngine.isWorking &&
                    DownloadEngine.items.none { it.failedMessage == null }
                ) {
                    stopIfIdle()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun stopIfIdle() {
        if (DownloadEngine.isWorking) return
        if (DownloadEngine.items.any { it.failedMessage == null }) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private var lastNotifMs = 0L

    fun refreshNotification() {
        val now = System.currentTimeMillis()
        if (now - lastNotifMs < 1_000) return
        lastNotifMs = now
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.notify(NOTIF_ID, buildNotification()) }
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIF_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
            // Tipe FGS ditolak di sebagian perangkat: coba tanpa tipe,
            // worker tetap jalan di proses yang sama.
            runCatching { startForeground(NOTIF_ID, notification) }
        }
    }

    private fun ensureChannel() {
        // NotificationChannel baru ada di API 26; di Android 7 notifikasi
        // cukup dibangun NotificationCompat tanpa channel.
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    t("Unduhan WaveList"),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = t("Progres unduhan lagu offline")
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildNotification(): Notification {
        val song = DownloadEngine.currentSong
        val progress = DownloadEngine.currentProgress
        val queued = DownloadEngine.items.count { it.failedMessage == null }
        syncUiLanguage(this)
        val title = if (song != null) tf("Mengunduh %s", song.title)
            else t("Unduhan WaveList")
        val text = buildString {
            val pct = progress?.percent
            if (pct != null) append("$pct%")
            if (progress != null && progress.speedBps > 0) {
                if (isNotEmpty()) append(" · ")
                append(fmtSpeed(progress.speedBps))
            }
            progress?.etaSeconds?.let {
                if (isNotEmpty()) append(" · ")
                append(fmtEta(it))
            }
            progress?.note?.let {
                if (isNotEmpty()) append(" · ")
                append(it)
            }
            if (queued > 1) {
                if (isNotEmpty()) append(" · ")
                append(tf("%d lagu dalam antrean", queued))
            }
            if (isEmpty()) append(t("Menyiapkan unduhan…"))
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancelIntent = PendingIntent.getService(
            this, 1,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_widget_play)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, t("Batalkan"), cancelIntent)
        val pct = progress?.percent
        if (pct != null) builder.setProgress(100, pct, false)
        else builder.setProgress(0, 0, true)
        return builder.build()
    }

    companion object {
        const val ACTION_START = "com.ilwanlabs.wavelist.DOWNLOAD_START"
        const val ACTION_CANCEL_ALL = "com.ilwanlabs.wavelist.DOWNLOAD_CANCEL_ALL"
        private const val CHANNEL_ID = "wavelist_downloads"
        private const val NOTIF_ID = 4201

        @Volatile
        var instance: DownloadService? = null
    }
}
