package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.StreamInfo
import com.ilwanlabs.wavelist.core.invalidateStream
import com.ilwanlabs.wavelist.core.resolveStreamExcludingQuality
import com.ilwanlabs.wavelist.core.resolveStreamQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Satu lagu yang sudah terunduh utuh untuk diputar offline. */
data class DownloadRecord(
    val song: Song,
    val fileName: String,
    val sizeBytes: Long,
    val downloadedAt: Long,
    val mimeType: String,
)

/** Keadaan unduhan per lagu untuk UI. Terunduh = ada di DownloadStore. */
sealed interface DownloadState {
    data object Queued : DownloadState
    data class Downloading(val percent: Int?) : DownloadState
    data class Failed(val message: String) : DownloadState
}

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

private fun extensionFor(mimeType: String): String = when {
    mimeType.contains("webm") -> "webm"
    mimeType.contains("mp4") -> "m4a"
    mimeType.contains("mpeg") -> "mp3"
    mimeType.contains("ogg") -> "ogg"
    else -> "audio"
}

private fun safeBase(videoId: String): String =
    videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")

/**
 * Unduh satu lagu sampai utuh. Jalur resolve sama dengan player
 * (VISIONOS utama); kena HTTP 403 -> buang cache URL, retry sekali
 * dengan klien cadangan. Tulis ke .part, verifikasi ukuran terhadap
 * Content-Length bila server memberikannya, baru rename jadi file final
 * — file setengah tidak pernah dianggap selesai.
 */
suspend fun downloadSong(
    song: Song,
    downloadsDir: File,
    quality: StreamQuality = StreamQuality.HIGH,
    onProgress: (Int?) -> Unit,
): DownloadRecord = withContext(Dispatchers.IO) {
    var lastError: Exception? = null
    var excludeClient: String? = null
    repeat(2) { attempt ->
        // Unduhan baru mengikuti mode kualitas (hemat kuota); file lama
        // yang sudah terunduh tidak pernah diubah.
        val info: StreamInfo = if (excludeClient == null) {
            resolveStreamQuality(song.videoId, quality.core)
        } else {
            resolveStreamExcludingQuality(song.videoId, excludeClient!!, quality.core)
        }
        try {
            return@withContext downloadFrom(song, info, downloadsDir, onProgress)
        } catch (e: DownloadHttpException) {
            lastError = e
            if (e.code == 403 && attempt == 0) {
                invalidateStream(song.videoId)
                excludeClient = info.clientName
            } else {
                throw e
            }
        }
    }
    throw lastError ?: IllegalStateException("Unduhan gagal")
}

class DownloadHttpException(val code: Int, message: String) : Exception(message)

private fun downloadFrom(
    song: Song,
    info: StreamInfo,
    downloadsDir: File,
    onProgress: (Int?) -> Unit,
): DownloadRecord {
    downloadsDir.mkdirs()
    val ext = extensionFor(info.mimeType)
    val finalFile = File(downloadsDir, "${safeBase(song.videoId)}.$ext")
    val partFile = File(downloadsDir, "${safeBase(song.videoId)}.$ext.part")
    val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", info.userAgent)
    }
    try {
        val code = conn.responseCode
        if (code !in 200..299) {
            throw DownloadHttpException(code, "HTTP $code dari server stream (klien ${info.clientName})")
        }
        val total = conn.contentLengthLong.takeIf { it > 0 }
        var written = 0L
        var lastPercent = -1
        conn.inputStream.use { input ->
            partFile.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    written += n
                    val percent = total?.let { (written * 100 / it).toInt().coerceIn(0, 100) }
                    if (percent != lastPercent) {
                        lastPercent = percent ?: -1
                        onProgress(percent)
                    }
                }
            }
        }
        if (written <= 0) throw IllegalStateException("Unduhan kosong")
        if (total != null && written != total) {
            throw IllegalStateException(
                "Unduhan tidak utuh: $written dari $total byte"
            )
        }
        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
        return DownloadRecord(
            song = song,
            fileName = finalFile.name,
            sizeBytes = finalFile.length(),
            downloadedAt = System.currentTimeMillis(),
            mimeType = info.mimeType,
        )
    } catch (e: Exception) {
        partFile.delete()
        throw e
    } finally {
        conn.disconnect()
    }
}
