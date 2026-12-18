package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Satu lagu di riwayat: terakhir diputar + berapa kali diputar.
 * [playTimestamps] = waktu tiap putaran (terbaru di depan, maks
 * [MAX_PLAY_TIMESTAMPS]) dicatat sejak 0.7.0 untuk statistik
 * mingguan/bulanan/jam favorit yang jujur; entri lama kosong dan
 * statistik memperlakukannya sebagai perkiraan (lihat StatsScreen).
 */
data class HistoryEntry(
    val song: Song,
    val lastPlayedAt: Long,
    val playCount: Int,
    val playTimestamps: List<Long> = emptyList(),
)

const val MAX_HISTORY_ENTRIES = 200
const val MAX_PLAY_TIMESTAMPS = 60

/**
 * Riwayat putar persisten (JSON atomik + .bak, pola sama dengan
 * PlaylistStore). Urutan: paling baru di depan. Lagu yang diputar lagi
 * naik ke depan dan hitungannya bertambah; putaran berurutan lagu yang
 * sama tidak membuat entri duplikat.
 */
class HistoryStore(context: Context) {
    private val dir: File = context.filesDir
    private val file = File(dir, "history.json")
    private val bak = File(dir, "history.json.bak")
    private val tmp = File(dir, "history.json.tmp")

    fun load(): List<HistoryEntry> {
        for (candidate in listOf(file, bak)) {
            try {
                if (candidate.exists()) return parse(candidate.readText())
            } catch (_: Exception) {
                // File rusak: coba cadangan, jangan crash.
            }
        }
        return emptyList()
    }

    @Synchronized
    fun save(entries: List<HistoryEntry>) {
        try {
            tmp.writeText(serialize(entries.take(MAX_HISTORY_ENTRIES)))
            if (file.exists()) file.copyTo(bak, overwrite = true)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan tidak boleh menjatuhkan pemutaran.
        }
    }

    private fun serialize(entries: List<HistoryEntry>): String {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("song", songToJson(e.song))
                    .put("lastPlayedAt", e.lastPlayedAt)
                    .put("playCount", e.playCount)
                    .put("plays", JSONArray(e.playTimestamps.take(MAX_PLAY_TIMESTAMPS)))
            )
        }
        return JSONObject().put("version", 1).put("entries", arr).toString()
    }

    private fun parse(text: String): List<HistoryEntry> {
        val arr = JSONObject(text).optJSONArray("entries") ?: JSONArray()
        val out = mutableListOf<HistoryEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val song = songFromJson(obj.optJSONObject("song")) ?: continue
            if (out.any { it.song.videoId == song.videoId }) continue
            val playsArr = obj.optJSONArray("plays")
            val plays = mutableListOf<Long>()
            if (playsArr != null) {
                for (j in 0 until minOf(playsArr.length(), MAX_PLAY_TIMESTAMPS)) {
                    val ts = playsArr.optLong(j, 0)
                    if (ts > 0) plays += ts
                }
            }
            out += HistoryEntry(
                song = song,
                lastPlayedAt = obj.optLong("lastPlayedAt", 0),
                playCount = obj.optInt("playCount", 1).coerceAtLeast(1),
                playTimestamps = plays.sortedDescending(),
            )
            if (out.size >= MAX_HISTORY_ENTRIES) break
        }
        return out
    }
}

/** Catat satu putaran nyata: naik ke depan, hitungan +1, maks 200. */
fun recordPlay(
    entries: List<HistoryEntry>,
    song: Song,
    now: Long = System.currentTimeMillis(),
): List<HistoryEntry> {
    val existing = entries.firstOrNull { it.song.videoId == song.videoId }
    val updated = HistoryEntry(
        song = song,
        lastPlayedAt = now,
        playCount = (existing?.playCount ?: 0) + 1,
        playTimestamps = (listOf(now) + (existing?.playTimestamps ?: emptyList()))
            .take(MAX_PLAY_TIMESTAMPS),
    )
    return (listOf(updated) + entries.filter { it.song.videoId != song.videoId })
        .take(MAX_HISTORY_ENTRIES)
}
