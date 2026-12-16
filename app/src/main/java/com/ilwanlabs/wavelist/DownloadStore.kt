package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.StreamInfo
import com.ilwanlabs.wavelist.core.invalidateStream
import com.ilwanlabs.wavelist.core.resolveStreamExcludingQuality
import com.ilwanlabs.wavelist.core.resolveStreamQuality
import kotlinx.coroutines.CancellationException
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
        val total = runCatching {
            JSONObject(meta.readText()).optLong("totalBytes", 0)
        }.getOrDefault(0)
        if (total <= 0) return null
        return (part.length() * 100 / total).toInt().coerceIn(0, 100)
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
    seconds < 60 -> "sisa ±$seconds dtk"
    seconds < 3600 -> "sisa ±${(seconds + 30) / 60} mnt"
    else -> "sisa ±${seconds / 3600} jam ${(seconds % 3600) / 60} mnt"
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
class DownloadCancelledException : Exception("Unduhan dibatalkan")

/** Alasan gagal yang bisa dipahami Bos, bukan stack trace. */
fun friendlyDownloadError(e: Exception): String = when (e) {
    is DownloadCancelledException -> "Dibatalkan"
    is DownloadHttpException -> when (e.code) {
        403 -> "Server menolak (HTTP 403) — coba lagi, jalur cadangan akan dipakai"
        404 -> "Lagu tidak ditemukan di server (HTTP 404)"
        429 -> "Server membatasi unduhan (HTTP 429) — tunggu sebentar lalu coba lagi"
        else -> "Server menjawab HTTP ${e.code} — coba lagi"
    }
    is UnknownHostException -> "Tidak ada koneksi internet"
    is SocketTimeoutException -> "Koneksi terlalu lambat/putus di tengah jalan"
    else -> {
        val msg = e.message ?: e.javaClass.simpleName
        when {
            msg.contains("tidak utuh", ignoreCase = true) ->
                "Koneksi putus sebelum selesai — coba lagi, lanjut dari bagian yang sudah terunduh"
            msg.contains("Unable to resolve host", ignoreCase = true) ->
                "Tidak ada koneksi internet"
            else -> msg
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
    onProgress: (DownloadProgress) -> Unit,
): DownloadRecord = withContext(Dispatchers.IO) {
    var lastError: Exception? = null
    var excludeClient: String? = null
    var lastClient: String? = null
    val backoffsMs = longArrayOf(3_000, 6_000, 12_000, 20_000)
    var attempt = 0
    while (true) {
        if (isCancelled()) throw DownloadCancelledException()
        try {
            val info: StreamInfo = if (excludeClient == null) {
                resolveStreamQuality(song.videoId, quality.core)
            } else {
                resolveStreamExcludingQuality(song.videoId, excludeClient!!, quality.core)
            }
            lastClient = info.clientName
            return@withContext downloadFrom(song, info, downloadsDir, quality, isCancelled, onProgress)
        } catch (e: DownloadCancelledException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e
            val http = (e as? DownloadHttpException)?.code
            if (http == 403 && excludeClient == null) {
                // URL klien ini ditolak: buang cache, coba klien cadangan.
                runCatching { invalidateStream(song.videoId) }
                excludeClient = lastClient
                continue
            }
            val retryable = http == null || http == 408 || http == 429 || http >= 500 ||
                e is SocketTimeoutException || e is UnknownHostException
            if (!retryable || attempt >= backoffsMs.size) throw e
            val waitMs = backoffsMs[attempt]
            attempt++
            // Beri tahu UI: bukan macet, sedang menyambung lagi (resume).
            onProgress(
                DownloadProgress(
                    percent = null, downloadedBytes = 0, totalBytes = null,
                    speedBps = 0, etaSeconds = null,
                    note = "Koneksi putus — menyambung lagi (percobaan ${attempt + 1})…",
                )
            )
            var waited = 0L
            while (waited < waitMs) {
                if (isCancelled()) throw DownloadCancelledException()
                delay(250)
                waited += 250
            }
        }
    }
    @Suppress("UNREACHABLE_CODE")
    throw lastError ?: IllegalStateException("Unduhan gagal")
}

private fun downloadFrom(
    song: Song,
    info: StreamInfo,
    downloadsDir: File,
    quality: StreamQuality,
    isCancelled: () -> Boolean,
    onProgress: (DownloadProgress) -> Unit,
): DownloadRecord {
    downloadsDir.mkdirs()
    val ext = extensionFor(info.mimeType)
    val base = safeBase(song.videoId)
    val finalFile = File(downloadsDir, "$base.$ext")
    val partFile = File(downloadsDir, "$base.$ext.part")
    val metaFile = File(downloadsDir, "$base.part.json")

    // Resume hanya bila .part memang dari format yang sama. Sidecar
    // mencatat itag; .part warisan versi lama (tanpa sidecar) hanya
    // diterima untuk kualitas Tinggi (bawaan saat itu).
    var resumeFrom = 0L
    if (partFile.exists() && partFile.length() > 0) {
        val metaItag = runCatching {
            JSONObject(metaFile.readText()).optInt("itag", -1)
        }.getOrDefault(-1)
        val sameFormat = when {
            metaItag > 0 -> metaItag == info.itag.toInt()
            else -> quality == StreamQuality.HIGH
        }
        if (sameFormat) resumeFrom = partFile.length() else partFile.delete()
    }
    // .part format lain untuk lagu yang sama tidak berguna lagi.
    downloadsDir.listFiles()?.forEach {
        if (it.name.startsWith("$base.") && it.name.endsWith(".part") && it != partFile) {
            it.delete()
        }
    }

    val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        // Jaringan 7 KB/s tetap mengirim byte; timeout ini hanya untuk
        // koneksi yang benar-benar diam membeku.
        readTimeout = 60_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", info.userAgent)
        if (resumeFrom > 0) setRequestProperty("Range", "bytes=$resumeFrom-")
    }
    try {
        val code = conn.responseCode
        if (code == 416 && resumeFrom > 0) {
            // Range di luar file: .part mungkin sudah utuh atau rusak.
            // Buang dan mulai bersih pada percobaan berikutnya.
            partFile.delete(); metaFile.delete()
            throw IllegalStateException("Unduhan tidak utuh: posisi resume ditolak server")
        }
        if (code !in 200..299) {
            throw DownloadHttpException(code, "HTTP $code dari server stream (klien ${info.clientName})")
        }
        val appending = resumeFrom > 0 && code == 206
        if (resumeFrom > 0 && !appending) {
            // Server mengabaikan Range dan mengirim dari awal: mulai ulang
            // file-nya (bukan menyambung dua awal file jadi satu).
            resumeFrom = 0
        }
        val rangeTotal = conn.getHeaderField("Content-Range")
            ?.substringAfter('/', "")?.toLongOrNull()
        val total = rangeTotal
            ?: conn.contentLengthLong.takeIf { it > 0 }?.let { it + resumeFrom }
        if (total != null) {
            runCatching {
                metaFile.writeText(
                    JSONObject()
                        .put("itag", info.itag.toInt())
                        .put("totalBytes", total)
                        .toString()
                )
            }
        }
        var written = resumeFrom
        var lastEmitMs = 0L
        var lastEmitBytes = written
        var speedBps = 0L
        val startedMs = System.currentTimeMillis()
        fun emit(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastEmitMs < 500) return
            val dt = (now - lastEmitMs).coerceAtLeast(1)
            if (lastEmitMs > 0) {
                val instant = (written - lastEmitBytes) * 1000 / dt
                // Rata-rata bergerak: label kecepatan tidak melompat-lompat.
                speedBps = if (speedBps == 0L) instant
                else (speedBps * 2 + instant) / 3
            }
            lastEmitMs = now
            lastEmitBytes = written
            val percent = total?.let { (written * 100 / it).toInt().coerceIn(0, 100) }
            val eta = if (total != null && speedBps > 0 && written < total) {
                (total - written) / speedBps
            } else null
            onProgress(
                DownloadProgress(
                    percent = percent,
                    downloadedBytes = written,
                    totalBytes = total,
                    speedBps = speedBps,
                    etaSeconds = eta,
                    note = if (appending && now - startedMs < 4_000 && resumeFrom > 0) {
                        "Melanjutkan dari ${fmtBytes(resumeFrom)} yang sudah terunduh"
                    } else null,
                )
            )
        }
        emit(force = true)
        conn.inputStream.use { input ->
            BufferedOutputStream(FileOutputStream(partFile, appending), 128 * 1024).use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    if (isCancelled()) throw DownloadCancelledException()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    written += n
                    emit()
                }
                output.flush()
            }
        }
        emit(force = true)
        if (written <= 0) throw IllegalStateException("Unduhan kosong")
        if (total != null && written != total) {
            // .part DIPERTAHANKAN: percobaan berikutnya resume dari sini.
            throw IllegalStateException("Unduhan tidak utuh: $written dari $total byte")
        }
        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
        metaFile.delete()
        return DownloadRecord(
            song = song,
            fileName = finalFile.name,
            sizeBytes = finalFile.length(),
            downloadedAt = System.currentTimeMillis(),
            mimeType = info.mimeType,
        )
    } finally {
        conn.disconnect()
    }
}
