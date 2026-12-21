package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.StreamInfo
import com.ilwanlabs.wavelist.core.invalidateStream
import com.ilwanlabs.wavelist.core.refreshSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** Satu lagu yang sudah terunduh utuh untuk diputar offline. */
data class DownloadRecord(
    val song: Song,
    val fileName: String,
    val sizeBytes: Long,
    val downloadedAt: Long,
    val mimeType: String,
)

/**
 * Progres unduhan yang jujur: persen dari byte/Content-Length, kecepatan
 * rata-rata bergerak, dan perkiraan sisa waktu. [note] terisi saat
 * koneksi putus dan unduhan sedang mencoba menyambung lagi (resume).
 */
data class DownloadProgress(
    val percent: Int?,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val speedBps: Long,
    val etaSeconds: Long?,
    val note: String? = null,
)

/** Keadaan unduhan per lagu untuk UI. Terunduh = ada di DownloadStore. */
sealed interface DownloadState {
    data object Queued : DownloadState
    data class Downloading(val progress: DownloadProgress?) : DownloadState
    data class Failed(val message: String, val percent: Int? = null) : DownloadState
}

/** Satu item antrean unduhan persisten (antre/sedang/gagal). */
data class PendingDownload(
    val song: Song,
    val quality: StreamQuality,
    val failedMessage: String? = null,
)

/**
 * Metadata unduhan persisten (JSON di filesDir, tulis atomik + .bak,
 * pola sama dengan PlaylistStore). File audio di filesDir/downloads.
 */
class DownloadStore(context: Context) {
    val downloadsDir: File = File(context.filesDir, "downloads").apply { mkdirs() }
    private val file = File(context.filesDir, "downloads.json")
    private val bak = File(context.filesDir, "downloads.json.bak")
    private val tmp = File(context.filesDir, "downloads.json.tmp")

    fun load(): Map<String, DownloadRecord> {
        for (candidate in listOf(file, bak)) {
            try {
                if (candidate.exists()) {
                    val parsed = parse(candidate.readText())
                    // Hanya catat yang filenya benar-benar ada dan tidak kosong.
                    return parsed.filterValues { rec ->
                        val f = File(downloadsDir, rec.fileName)
                        f.exists() && f.length() > 0
                    }
                }
            } catch (_: Exception) {
                // Metadata rusak: coba cadangan, jangan crash.
            }
        }
        return emptyMap()
    }

    @Synchronized
    fun save(records: Map<String, DownloadRecord>) {
        try {
            tmp.writeText(serialize(records.values.sortedByDescending { it.downloadedAt }))
            if (file.exists()) file.copyTo(bak, overwrite = true)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan metadata tidak boleh menjatuhkan aplikasi.
        }
    }

    fun fileFor(record: DownloadRecord): File = File(downloadsDir, record.fileName)

    /** Persen file .part yang sudah ada (untuk label gagal/resume), bila diketahui. */
    fun partialPercent(song: Song): Int? {
        val part = downloadsDir.listFiles()?.firstOrNull {
            it.name.startsWith("${safeBase(song.videoId)}.") && it.name.endsWith(".part")
        } ?: return null
        val meta = File(downloadsDir, "${safeBase(song.videoId)}.part.json")
        val json = runCatching { JSONObject(meta.readText()) }.getOrNull()
        val total = json?.optLong("totalBytes", 0) ?: 0
        if (total <= 0) return null
        // Sidecar v2: .part dialokasikan sebesar total sejak awal,
        // jadi persen dari jumlah byte segmen yang benar-benar ada,
        // bukan dari panjang file.
        val segs = json?.optJSONArray("segments")
        val have = if (segs != null) {
            var sum = 0L
            for (i in 0 until segs.length()) sum += segs.optLong(i, 0)
            sum
        } else part.length()
        return (have * 100 / total).toInt().coerceIn(0, 100)
    }

    private fun serialize(records: List<DownloadRecord>): String {
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject()
                    .put("song", songToJson(r.song))
                    .put("fileName", r.fileName)
                    .put("sizeBytes", r.sizeBytes)
                    .put("downloadedAt", r.downloadedAt)
                    .put("mimeType", r.mimeType)
            )
        }
        return JSONObject().put("version", 1).put("downloads", arr).toString()
    }

    private fun parse(text: String): Map<String, DownloadRecord> {
        val arr = JSONObject(text).optJSONArray("downloads") ?: JSONArray()
        val out = linkedMapOf<String, DownloadRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val song = songFromJson(obj.optJSONObject("song")) ?: continue
            val fileName = obj.optString("fileName")
            if (fileName.isBlank() || fileName.contains('/')) continue
            out[song.videoId] = DownloadRecord(
                song = song,
                fileName = fileName,
                sizeBytes = obj.optLong("sizeBytes", 0),
                downloadedAt = obj.optLong("downloadedAt", 0),
                mimeType = obj.optString("mimeType"),
            )
        }
        return out
    }
}

/**
 * Antrean unduhan persisten: lagu yang antre/sedang/gagal tetap tercatat
 * melewati tutup-buka aplikasi dan proses mati. Inilah yang dulu hilang:
 * status gagal hanya hidup di memori UI dan tidak pernah ditampilkan.
 */
class DownloadQueueStore(context: Context) {
    private val file = File(context.filesDir, "downloads-queue.json")
    private val tmp = File(context.filesDir, "downloads-queue.json.tmp")

    fun load(): List<PendingDownload> = try {
        if (!file.exists()) emptyList()
        else {
            val arr = JSONObject(file.readText()).optJSONArray("queue") ?: JSONArray()
            val out = mutableListOf<PendingDownload>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val song = songFromJson(obj.optJSONObject("song")) ?: continue
                val quality = runCatching {
                    StreamQuality.valueOf(obj.optString("quality"))
                }.getOrDefault(StreamQuality.HIGH)
                out += PendingDownload(
                    song = song,
                    quality = quality,
                    failedMessage = obj.optString("failedMessage").ifBlank { null },
                )
            }
            out.distinctBy { it.song.videoId }
        }
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    fun save(items: List<PendingDownload>) {
        try {
            val arr = JSONArray()
            for (item in items) {
                arr.put(
                    JSONObject()
                        .put("song", songToJson(item.song))
                        .put("quality", item.quality.name)
                        .put("failedMessage", item.failedMessage ?: JSONObject.NULL)
                )
            }
            tmp.writeText(JSONObject().put("version", 1).put("queue", arr).toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan antrean tidak boleh menjatuhkan aplikasi.
        }
    }
}

fun songToJson(s: Song): JSONObject = JSONObject()
    .put("videoId", s.videoId)
    .put("title", s.title)
    .put("artist", s.artist)
    .put("album", s.album ?: JSONObject.NULL)
    .put("durationSeconds", s.durationSeconds)
    .put("thumbnailUrl", s.thumbnailUrl ?: JSONObject.NULL)

fun songFromJson(obj: JSONObject?): Song? {
    if (obj == null) return null
    val videoId = obj.optString("videoId")
    if (videoId.isBlank()) return null
    return Song(
        videoId = videoId,
        title = obj.optString("title"),
        artist = obj.optString("artist"),
        album = if (obj.isNull("album")) null else obj.optString("album").ifBlank { null },
        durationSeconds = obj.optInt("durationSeconds", 0).toUInt(),
        thumbnailUrl = if (obj.isNull("thumbnailUrl")) null
            else obj.optString("thumbnailUrl").ifBlank { null },
    )
}

fun fmtBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.0f KB".format(bytes / 1e3)
    else -> "$bytes B"
}

/** "37 KB/s" / "1,2 MB/s" untuk label kecepatan unduhan. */
fun fmtSpeed(bps: Long): String = when {
    bps >= 1_000_000 -> "%.1f MB/s".format(bps / 1e6).replace('.', ',')
    bps >= 1_000 -> "%.0f KB/s".format(bps / 1e3)
    else -> "$bps B/s"
}

/** "sisa ±40 dtk" / "sisa ±3 mnt" untuk perkiraan waktu unduhan. */
fun fmtEta(seconds: Long): String = when {
    seconds < 60 -> tf("sisa ±%d dtk", seconds)
    seconds < 3600 -> tf("sisa ±%d mnt", (seconds + 30) / 60)
    else -> tf("sisa ±%d jam %d mnt", seconds / 3600, (seconds % 3600) / 60)
}

private fun extensionFor(mimeType: String): String = when {
    mimeType.contains("webm") -> "webm"
    mimeType.contains("mp4") -> "m4a"
    mimeType.contains("mpeg") -> "mp3"
    mimeType.contains("ogg") -> "ogg"
    else -> "audio"
}

private fun safeBase(videoId: String): String =
    videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")

class DownloadHttpException(val code: Int, message: String) : Exception(message)
class DownloadCancelledException : Exception("download cancelled")

/** Alasan gagal yang bisa dipahami Bos, bukan stack trace. */
fun friendlyDownloadError(e: Exception): String = when (e) {
    is DownloadCancelledException -> t("Dibatalkan")
    is DownloadHttpException -> when (e.code) {
        403 -> t("Server menolak (HTTP 403) — coba lagi, jalur cadangan akan dipakai")
        404 -> t("Lagu tidak ditemukan di server (HTTP 404)")
        429 -> t("Server membatasi unduhan (HTTP 429) — tunggu sebentar lalu coba lagi")
        else -> tf("Server menjawab HTTP %d — coba lagi", e.code)
    }
    is UnknownHostException -> t("Tidak ada koneksi internet")
    is SocketTimeoutException -> t("Koneksi terlalu lambat/putus di tengah jalan")
    else -> {
        val msg = e.message ?: ""
        when {
            msg.contains("incomplete", ignoreCase = true) ->
                t("Koneksi putus sebelum selesai — coba lagi, lanjut dari bagian yang sudah terunduh")
            msg.contains("Unable to resolve host", ignoreCase = true) ->
                t("Tidak ada koneksi internet")
            // Pesan backend mentah tidak ditampilkan: petakan per bahasa.
            else -> localizedError(e, "Unduhan gagal.")
        }
    }
}

/**
 * Unduh satu lagu sampai utuh, tahan jaringan putus-nyambung:
 * - Tulis ke .part dan TIDAK PERNAH membuangnya saat gagal; percobaan
 *   berikutnya resume dengan Range dari byte terakhir (googlevideo
 *   mendukung Range — dibuktikan probe). Dulu .part dihapus tiap gagal,
 *   jadi putus di 67% berarti ulang dari nol.
 * - Retry otomatis dengan backoff untuk error jaringan/HTTP sementara;
 *   HTTP 403 -> buang cache URL, retry dengan klien cadangan.
 * - Progres di-throttle (maks ~2x/detik) lengkap dengan kecepatan + ETA,
 *   jadi UI tidak recompose tiap chunk dan Bos tahu unduhan jalan.
 * - Sidecar .part.json mencatat itag+total supaya resume tidak
 *   menyambung format/bitrate yang berbeda.
 */
suspend fun downloadSong(
    song: Song,
    downloadsDir: File,
    quality: StreamQuality = StreamQuality.HIGH,
    isCancelled: () -> Boolean = { false },
    maxParallel: () -> Int = { 4 },
    onProgress: (DownloadProgress) -> Unit,
): DownloadRecord = withContext(Dispatchers.IO) {
    // Tangga 403 (19 Des 2026, lagu Bos "Teh Hijau — Tulus" gagal di
    // Android+desktop padahal putar bisa): dulu 403 hanya fallback
    // SEKALI ke klien berikutnya (ANDROID_VR), padahal klien itu
    // terbukti hanya melayani chunk pertama lalu 403 — unduhan buntu
    // dan tidak pernah mencoba lagi. Sekarang berurutan:
    // 1) paralel seperti biasa;
    // 2) 403 -> URL segar klien yang sama, chunk BERURUTAN (persis
    //    jalur playback; paralel bisa jadi pemicu penolakan);
    // 3) 403 lagi -> sesi anonim baru (visitorData segar, URL lama
    //    bisa terikat IP/sesi lama) + klien berikutnya yang file-penuh
    //    (IOS_PRODUCER), berurutan;
    // 4) semua klien habis -> satu putaran terakhir sesi segar dari
    //    klien utama sesudah jeda. Resume .part jalan di semua tahap
    //    (itag sama; beda itag = sidecar menolak menyambung, mulai
    //    bersih untuk format itu — jujur, bukan file rusak).
    var lastError: Exception? = null
    val triedClients = mutableSetOf<String>()
    var lastClient: String? = null
    var sequentialOnly = false
    var finalRound = false
    val backoffsMs = longArrayOf(3_000, 6_000, 12_000, 20_000)
    var attempt = 0
    while (true) {
        if (isCancelled()) throw DownloadCancelledException()
        try {
            // Purpose Download: core hanya memakai klien file-penuh.
            val info: StreamInfo = CoreAlgo.resolveForDownload(
                song.videoId, triedClients.joinToString(","), quality.core,
            )
            lastClient = info.clientName
            val limit: () -> Int = if (sequentialOnly) ({ 1 }) else maxParallel
            return@withContext downloadFrom(
                song, info, downloadsDir, quality, isCancelled, limit, onProgress
            )
        } catch (e: DownloadCancelledException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e
            val http = (e as? DownloadHttpException)?.code
            if (http == 403 || http == 401) {
                runCatching { invalidateStream(song.videoId) }
                if (!sequentialOnly) {
                    sequentialOnly = true
                    onProgress(noteProgress(
                        t("Server menolak jalur paralel — mencoba jalur berurutan…")))
                    continue
                }
                if (lastClient != null) triedClients.add(lastClient!!)
                // Klien file-penuh unduhan hanya dua (VISIONOS +
                // IOS_PRODUCER): sesudah keduanya dicoba, putaran
                // terakhir sesi segar di bawah yang jalan.
                if (triedClients.size < 2) {
                    runCatching { refreshSession() }
                    onProgress(noteProgress(
                        tf("Server menolak (HTTP %d) — sesi baru, klien cadangan…", http)))
                    continue
                }
                if (!finalRound) {
                    finalRound = true
                    triedClients.clear()
                    runCatching { refreshSession() }
                    onProgress(noteProgress(
                        t("Mencoba sekali lagi dengan sesi baru…")))
                    delay(3_000)
                    continue
                }
                throw e
            }
            val retryable = http == null || http == 408 || http == 429 || http >= 500 ||
                e is SocketTimeoutException || e is UnknownHostException
            if (!retryable || attempt >= backoffsMs.size) throw e
            val waitMs = backoffsMs[attempt]
            attempt++
            onProgress(noteProgress(
                tf("Koneksi putus — menyambung lagi (percobaan %d)…", attempt + 1)))
            var waited = 0L
            while (waited < waitMs) {
                if (isCancelled()) throw DownloadCancelledException()
                delay(250)
                waited += 250
            }
        }
    }
    @Suppress("UNREACHABLE_CODE")
    throw lastError ?: IllegalStateException(t("Unduhan gagal"))
}

private fun noteProgress(note: String) = DownloadProgress(
    percent = null, downloadedBytes = 0, totalBytes = null,
    speedBps = 0, etaSeconds = null, note = note,
)

/**
 * Kecepatan rata-rata jendela 5 detik: label kecepatan/ETA stabil,
 * tidak melompat mengikuti lonjakan sesaat.
 */
private class SpeedTracker {
    private val samples = ArrayDeque<Pair<Long, Long>>() // (ms, totalByte)

    @Synchronized
    fun speedBps(nowMs: Long, totalBytes: Long): Long {
        samples.addLast(nowMs to totalBytes)
        while (samples.size > 2 && nowMs - samples.first().first > 5_000) {
            samples.removeFirst()
        }
        val (t0, b0) = samples.first()
        val dt = nowMs - t0
        if (dt < 1_000) return 0
        return ((totalBytes - b0) * 1000 / dt).coerceAtLeast(0)
    }
}

private const val DOWNLOAD_CHUNK_BYTES = 512L * 1024

/**
 * Unduh dengan segmen paralel + chunk Range terbatas.
 *
 * Kenapa bukan satu GET penuh seperti dulu: googlevideo men-throttle
 * request panjang secara proporsional bitrate. Terbukti probe
 * wkmserver 16 Des 2026 (Beautiful As You itag 251, 3,54 MB):
 * satu koneksi penuh 101,9 dtk (35 KB/s), chunk 512 KB berurutan
 * 3,5 dtk (1,00 MB/s), paralel 4 segmen 0,66 dtk (5,35 MB/s).
 * Jadi "unduhan lambat" Bos sebagian besar throttle server per
 * request, bukan cuma jaringan — dan itu bisa diperbaiki aplikasi.
 *
 * Resume-aman: file .part dialokasikan sebesar total, tiap segmen
 * menulis di offset-nya (FileChannel positional write), keadaan
 * per segmen persisten di sidecar .part.json v2. Putus di tengah =
 * lanjut per segmen dari byte terakhir, bukan dari nol.
 * Adaptif: koneksi paralel dikurangi bila throughput total rendah
 * (jaringan sangat lambat tidak dibebani banyak koneksi) atau bila
 * lagu yang sedang streaming buffer-nya tipis (limit dari pemanggil).
 */
private suspend fun downloadFrom(
    song: Song,
    info: StreamInfo,
    downloadsDir: File,
    quality: StreamQuality,
    isCancelled: () -> Boolean,
    maxParallel: () -> Int,
    onProgress: (DownloadProgress) -> Unit,
): DownloadRecord {
    downloadsDir.mkdirs()
    val ext = extensionFor(info.mimeType)
    val base = safeBase(song.videoId)
    val finalFile = File(downloadsDir, "$base.$ext")
    val partFile = File(downloadsDir, "$base.$ext.part")
    val metaFile = File(downloadsDir, "$base.part.json")
    // .part format lain untuk lagu yang sama tidak berguna lagi.
    downloadsDir.listFiles()?.forEach {
        if (it.name.startsWith("$base.") && it.name.endsWith(".part") && it != partFile) {
            it.delete()
        }
    }

    // Total + dukungan Range dari request 1 byte.
    val total = probeTotalBytes(info)
        ?: return downloadSingleChunked(
            song, info, downloadsDir, quality, isCancelled, onProgress
        )

    val segCount = when {
        total >= 2_000_000 -> 4
        total >= 512_000 -> 2
        else -> 1
    }
    val segStart = LongArray(segCount) { total * it / segCount }
    val segEnd = LongArray(segCount) {
        if (it + 1 == segCount) total else total * (it + 1) / segCount
    }
    val done = LongArray(segCount)

    // Pulihkan keadaan: sidecar v2 (per segmen), atau .part warisan
    // versi lama yang kontigu dari awal file.
    val meta = runCatching { JSONObject(metaFile.readText()) }.getOrNull()
    val metaItag = meta?.optInt("itag", -1) ?: -1
    val sameFormat = when {
        metaItag > 0 -> metaItag == info.itag.toInt() &&
            meta?.optLong("totalBytes", -1) == total
        else -> quality == StreamQuality.HIGH
    }
    if (partFile.exists() && partFile.length() > 0 && sameFormat) {
        val savedSegs = meta?.optJSONArray("segments")
        if (savedSegs != null && meta.optInt("segmentCount", -1) == segCount) {
            for (i in 0 until segCount) {
                done[i] = savedSegs.optLong(i, 0)
                    .coerceIn(0, segEnd[i] - segStart[i])
            }
        } else {
            // Warisan kontigu: byte [0, len) sudah benar.
            var left = partFile.length().coerceAtMost(total)
            for (i in 0 until segCount) {
                val take = minOf(left, segEnd[i] - segStart[i])
                done[i] = take
                left -= take
                if (left <= 0) break
            }
        }
    } else if (partFile.exists()) {
        partFile.delete()
    }
    val resumedBytes = done.sum()

    val tracker = SpeedTracker()
    val startedMs = System.currentTimeMillis()
    var lastEmitMs = 0L
    var lastPersistMs = 0L
    val stateLock = Any()

    fun persistStateLocked() {
        runCatching {
            val arr = JSONArray()
            for (d in done) arr.put(d)
            val tmp = File(downloadsDir, "$base.part.json.tmp")
            tmp.writeText(
                JSONObject()
                    .put("version", 2)
                    .put("itag", info.itag.toInt())
                    .put("totalBytes", total)
                    .put("segmentCount", segCount)
                    .put("segments", arr)
                    .toString()
            )
            if (!tmp.renameTo(metaFile)) {
                tmp.copyTo(metaFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun emit(force: Boolean = false, note: String? = null) {
        val now = System.currentTimeMillis()
        synchronized(stateLock) {
            if (!force && now - lastEmitMs < 500) return
            lastEmitMs = now
            if (now - lastPersistMs >= 2_000 || force) {
                lastPersistMs = now
                persistStateLocked()
            }
            val written = done.sum()
            val speed = tracker.speedBps(now, written)
            onProgress(
                DownloadProgress(
                    percent = (written * 100 / total).toInt().coerceIn(0, 100),
                    downloadedBytes = written,
                    totalBytes = total,
                    speedBps = speed,
                    etaSeconds = if (speed > 0 && written < total) {
                        (total - written) / speed
                    } else null,
                    note = note ?: if (resumedBytes > 0 &&
                        now - startedMs < 4_000
                    ) {
                        tf("Melanjutkan dari %s yang sudah terunduh", fmtBytes(resumedBytes))
                    } else null,
                )
            )
        }
    }

    /** Batas koneksi aktif saat ini: pemanggil + adaptasi kecepatan. */
    fun currentLimit(): Int {
        var limit = maxParallel().coerceIn(1, segCount)
        val elapsed = System.currentTimeMillis() - startedMs
        if (elapsed > 6_000) {
            val written = synchronized(stateLock) { done.sum() }
            val avg = (written - resumedBytes) * 1000 / elapsed
            // Jaringan sangat lambat: banyak koneksi hanya menambah
            // overhead dan berebut dengan lagu yang sedang bunyi.
            limit = minOf(
                limit, when {
                    avg < 60_000 -> 1
                    avg < 150_000 -> 2
                    else -> segCount
                }
            )
        }
        return limit.coerceAtLeast(1)
    }

    val raf = java.io.RandomAccessFile(partFile, "rw")
    try {
        if (raf.length() != total) raf.setLength(total)
        val channel = raf.channel
        emit(force = true)
        coroutineScope {
            val jobs = (0 until segCount).map { seg ->
                async(Dispatchers.IO) {
                    downloadSegment(
                        info = info,
                        channel = channel,
                        segStart = segStart[seg],
                        segEnd = segEnd[seg],
                        doneRef = { synchronized(stateLock) { done[seg] } },
                        advance = { n ->
                            synchronized(stateLock) { done[seg] += n }
                            emit()
                        },
                        mayRun = {
                            // Peringkat di antara segmen belum selesai:
                            // hanya `limit` terdepan yang boleh jalan.
                            val limit = currentLimit()
                            synchronized(stateLock) {
                                val unfinished = (0 until segCount)
                                    .filter { done[it] < segEnd[it] - segStart[it] }
                                unfinished.indexOf(seg) in 0 until limit
                            }
                        },
                        isCancelled = isCancelled,
                        onNote = { note -> emit(force = true, note = note) },
                    )
                }
            }
            jobs.forEach { it.await() }
        }
        emit(force = true)
        synchronized(stateLock) { persistStateLocked() }
        val written = synchronized(stateLock) { done.sum() }
        if (written != total) {
            throw IllegalStateException(
                "download incomplete: $written of $total bytes"
            )
        }
        // fsync sebelum rename final (di dalam try, channel masih buka).
        runCatching { channel.force(true) }
    } finally {
        runCatching { raf.close() }
    }
    finalizePartFile(partFile, finalFile)
    metaFile.delete()
    return DownloadRecord(
        song = song,
        fileName = finalFile.name,
        sizeBytes = finalFile.length(),
        downloadedAt = System.currentTimeMillis(),
        mimeType = info.mimeType,
    )
}

/** Total byte via Range 0-0; null bila server tidak mendukung Range. */
private fun probeTotalBytes(info: StreamInfo): Long? {
    val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 30_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", info.userAgent)
        // Persis ExoPlayer: tanpa gzip otomatis HttpURLConnection,
        // Range harus byte mentah.
        setRequestProperty("Accept-Encoding", "identity")
        setRequestProperty("Range", "bytes=0-0")
    }
    try {
        val code = conn.responseCode
        if (code == 403) {
            throw DownloadHttpException(
                code, "HTTP $code client=${info.clientName}"
            )
        }
        if (code != 206) return null
        return conn.getHeaderField("Content-Range")
            ?.substringAfter('/', "")?.toLongOrNull()
            ?.takeIf { it > 0 }
    } finally {
        conn.disconnect()
    }
}

/** Satu segmen: chunk Range 512 KB berurutan di dalam rentangnya. */
private suspend fun downloadSegment(
    info: StreamInfo,
    channel: java.nio.channels.FileChannel,
    segStart: Long,
    segEnd: Long,
    doneRef: () -> Long,
    advance: (Long) -> Unit,
    mayRun: () -> Boolean,
    isCancelled: () -> Boolean,
    onNote: (String) -> Unit,
) {
    var failures = 0
    while (true) {
        if (isCancelled()) throw DownloadCancelledException()
        val done = doneRef()
        if (segStart + done >= segEnd) return
        if (!mayRun()) {
            delay(400)
            continue
        }
        val from = segStart + done
        val to = minOf(from + DOWNLOAD_CHUNK_BYTES, segEnd) - 1
        try {
            fetchChunk(info, channel, from, to, isCancelled, advance)
            failures = 0
        } catch (e: DownloadCancelledException) {
            throw e
        } catch (e: DownloadHttpException) {
            if (e.code == 403 || e.code == 404) throw e
            failures++
            if (failures > 5) throw e
            onNote(t("Koneksi putus — menyambung lagi…"))
            delay(minOf(2_000L shl (failures - 1), 15_000L))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            failures++
            if (failures > 5) throw e
            onNote(t("Koneksi putus — menyambung lagi…"))
            delay(minOf(2_000L shl (failures - 1), 15_000L))
        }
    }
}

/** Ambil satu chunk Range dan tulis di offset file yang tepat. */
private fun fetchChunk(
    info: StreamInfo,
    channel: java.nio.channels.FileChannel,
    from: Long,
    to: Long,
    isCancelled: () -> Boolean,
    advance: (Long) -> Unit,
) {
    val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 30_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", info.userAgent)
        // Persis ExoPlayer: tanpa gzip otomatis HttpURLConnection,
        // Range harus byte mentah.
        setRequestProperty("Accept-Encoding", "identity")
        setRequestProperty("Range", "bytes=$from-$to")
    }
    try {
        val code = conn.responseCode
        if (code !in 200..299) {
            throw DownloadHttpException(
                code, "HTTP $code client=${info.clientName}"
            )
        }
        if (code == 200 && from > 0) {
            // Server mengabaikan Range: menulis ini di offset segmen
            // akan merusak file. Gagal jujur, tangga retry klien lain
            // yang melanjutkan (segmen lain yang sudah benar utuh).
            throw IllegalStateException(
                "server ignored Range client=${info.clientName}"
            )
        }
        if (code == 206) {
            // Content-Range harus mulai tepat di byte yang diminta;
            // kalau tidak, byte yang datang bukan untuk offset ini.
            val rangeStart = conn.getHeaderField("Content-Range")
                ?.substringAfter("bytes ", "")?.substringBefore('-')
                ?.toLongOrNull()
            if (rangeStart != null && rangeStart != from) {
                throw IllegalStateException(
                    "Content-Range mismatch: start=$rangeStart " +
                        "wanted=$from client=${info.clientName}"
                )
            }
        }
        var pos = from
        conn.inputStream.use { input ->
            val buffer = ByteArray(128 * 1024)
            while (pos <= to) {
                if (isCancelled()) throw DownloadCancelledException()
                val want = minOf(buffer.size.toLong(), to - pos + 1).toInt()
                val n = input.read(buffer, 0, want)
                if (n < 0) break
                val bb = java.nio.ByteBuffer.wrap(buffer, 0, n)
                var writtenAt = pos
                while (bb.hasRemaining()) {
                    writtenAt += channel.write(bb, writtenAt)
                }
                pos += n
                advance(n.toLong())
            }
        }
        if (pos <= to) {
            throw IllegalStateException(
                "download incomplete: chunk stopped at $pos of ${to + 1}"
            )
        }
    } finally {
        conn.disconnect()
    }
}

/**
 * Byte yang boleh ditulis berikutnya: tidak pernah melewati batas total
 * [totalCap] (contentLength/Content-Range server). Tanpa batas ini,
 * server yang mengabaikan Range menempel file utuh berulang sampai
 * disk penuh (bug jalur cadangan lama).
 */
fun cappedWriteBytes(want: Long, written: Long, totalCap: Long?): Long {
    if (want <= 0) return 0
    if (totalCap == null || totalCap <= 0) return want
    return minOf(want, (totalCap - written).coerceAtLeast(0))
}

/** fsync file sebelum rename final: sidecar tidak mengklaim byte yang
 *  belum ter-flush, file korup tidak diterima utuh sesudah mati daya. */
private fun fsyncFile(file: File) {
    runCatching {
        java.io.RandomAccessFile(file, "rw").use { it.channel.force(true) }
    }
}

private fun finalizePartFile(partFile: File, finalFile: File) {
    fsyncFile(partFile)
    if (finalFile.exists()) finalFile.delete()
    if (!partFile.renameTo(finalFile)) {
        partFile.copyTo(finalFile, overwrite = true)
        fsyncFile(finalFile)
        partFile.delete()
    }
}

/**
 * Cadangan bila server tidak mendukung Range: chunk berurutan
 * menempel di akhir .part (resume kontigu seperti versi lama).
 *
 * Keamanan non-Range (0.9.0): HTTP 200 saat resume (from > 0) berarti
 * server mengabaikan Range dan mengirim file utuh dari awal — respons
 * itu dipakai untuk RESTART file dari 0 dengan benar (truncate dulu),
 * bukan ditempel. Restart hanya sekali per percobaan; 200 kedua saat
 * resume = gagal jujur. Total byte dibatasi contentLength/
 * Content-Range; bacaan per chunk dibatasi rentang yang diminta.
 */
private fun downloadSingleChunked(
    song: Song,
    info: StreamInfo,
    downloadsDir: File,
    quality: StreamQuality,
    isCancelled: () -> Boolean,
    onProgress: (DownloadProgress) -> Unit,
): DownloadRecord {
    val ext = extensionFor(info.mimeType)
    val base = safeBase(song.videoId)
    val finalFile = File(downloadsDir, "$base.$ext")
    val partFile = File(downloadsDir, "$base.$ext.part")
    val metaFile = File(downloadsDir, "$base.part.json")
    var resumeFrom = 0L
    var knownTotal: Long? = null
    if (partFile.exists() && partFile.length() > 0) {
        val meta = runCatching { JSONObject(metaFile.readText()) }.getOrNull()
        val metaItag = meta?.optInt("itag", -1) ?: -1
        val sameFormat = when {
            metaItag > 0 -> metaItag == info.itag.toInt()
            else -> quality == StreamQuality.HIGH
        }
        // Sidecar v2 = file dialokasikan penuh, isinya berlubang:
        // tidak aman ditempel kontigu, mulai bersih.
        val segmented = (meta?.optInt("version", 1) ?: 1) >= 2
        if (sameFormat && !segmented) {
            resumeFrom = partFile.length()
            knownTotal = meta?.optLong("totalBytes", -1)?.takeIf { it > 0 }
            if (knownTotal != null && resumeFrom > knownTotal) {
                // .part lebih panjang dari total resmi: isinya tidak
                // bisa dipercaya (sisa bug tempel lama), mulai bersih.
                partFile.delete()
                resumeFrom = 0
            }
        } else {
            partFile.delete()
        }
    }
    val tracker = SpeedTracker()
    var written = resumeFrom
    var lastEmitMs = 0L
    var restartedFromZero = false
    fun emit(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastEmitMs < 500) return
        lastEmitMs = now
        onProgress(
            DownloadProgress(
                percent = knownTotal?.let {
                    (written * 100 / it).toInt().coerceIn(0, 100)
                },
                downloadedBytes = written,
                totalBytes = knownTotal,
                speedBps = tracker.speedBps(now, written),
                etaSeconds = null,
                note = null,
            )
        )
    }
    // Chunk Range berurutan juga di jalur cadangan (anti-throttle).
    while (true) {
        if (isCancelled()) throw DownloadCancelledException()
        if (knownTotal != null && written >= knownTotal) break
        val from = written
        val to = from + DOWNLOAD_CHUNK_BYTES - 1
        val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", info.userAgent)
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Range", "bytes=$from-$to")
        }
        try {
            val code = conn.responseCode
            if (code == 416 && written > 0) break // sudah di akhir file
            if (code !in 200..299) {
                throw DownloadHttpException(
                    code,
                    "HTTP $code client=${info.clientName}"
                )
            }
            val rangeTotal = conn.getHeaderField("Content-Range")
                ?.substringAfter('/', "")?.toLongOrNull()?.takeIf { it > 0 }
            val contentLength = conn.contentLengthLong.takeIf { it > 0 }
            var fullBody = false
            if (code == 200) {
                // Server mengabaikan Range: ini file utuh dari byte 0.
                fullBody = true
                if (from > 0) {
                    if (restartedFromZero) {
                        throw IllegalStateException(
                            "server ignored Range client=${info.clientName}"
                        )
                    }
                    // Restart segmen/file ini dari 0 dengan benar:
                    // buang isi lama, tulis respons ini dari awal.
                    restartedFromZero = true
                    partFile.delete()
                    written = 0
                }
                if (contentLength != null) knownTotal = contentLength
            } else if (rangeTotal != null) {
                knownTotal = rangeTotal
            }
            if (knownTotal != null) {
                runCatching {
                    metaFile.writeText(
                        JSONObject()
                            .put("itag", info.itag.toInt())
                            .put("totalBytes", knownTotal)
                            .toString()
                    )
                }
            }
            // Batas bacaan respons ini: file utuh = sampai contentLength;
            // chunk Range = rentang yang diminta saja, tidak lebih.
            val responseCap = if (fullBody) knownTotal
                else minOf(to + 1, knownTotal ?: (to + 1))
            var got = 0L
            conn.inputStream.use { input ->
                val fos = FileOutputStream(partFile, written > 0)
                BufferedOutputStream(fos, 128 * 1024).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        if (isCancelled()) throw DownloadCancelledException()
                        val allowance = cappedWriteBytes(
                            buffer.size.toLong(), written, responseCap,
                        )
                        if (allowance <= 0L) break
                        val n = input.read(buffer, 0, allowance.toInt())
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        written += n
                        got += n
                        emit()
                    }
                    output.flush()
                    fos.fd.sync()
                }
            }
            emit(force = true)
            if (fullBody) break // satu respons utuh = selesai/gagal di bawah
            if (got < DOWNLOAD_CHUNK_BYTES) break // chunk pendek = EOF
            if (knownTotal != null && written >= knownTotal) break
        } finally {
            conn.disconnect()
        }
    }
    if (written <= 0) throw IllegalStateException("download empty")
    if (knownTotal != null && written != knownTotal) {
        throw IllegalStateException(
            "download incomplete: $written of $knownTotal bytes"
        )
    }
    finalizePartFile(partFile, finalFile)
    metaFile.delete()
    return DownloadRecord(
        song = song,
        fileName = finalFile.name,
        sizeBytes = finalFile.length(),
        downloadedAt = System.currentTimeMillis(),
        mimeType = info.mimeType,
    )
}
