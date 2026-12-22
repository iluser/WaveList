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

// ---------------------------------------------------------------------------
// Ambang riwayat + sinyal skip (0.9.0)
// ---------------------------------------------------------------------------

/** Putaran tercatat riwayat hanya sesudah didengar sungguhan. */
const val HISTORY_MIN_LISTEN_MS = 30_000L

/** Skip secepat ini = sinyal negatif, bukan putaran. */
const val QUICK_SKIP_MAX_LISTEN_MS = 10_000L

/**
 * True bila lagu layak tercatat riwayat: didengar >= 30 detik ATAU
 * >= 50% durasi (lagu pendek tidak harus menunggu 30 detik).
 * [listenedMs] = waktu bunyi nyata terakumulasi (bukan posisi seek).
 */
fun shouldCountPlay(listenedMs: Long, durationMs: Long): Boolean =
    listenedMs >= HISTORY_MIN_LISTEN_MS ||
        (durationMs > 0 && listenedMs * 2 >= durationMs)

/** True bila pengguna melewati lagu sebelum 10 detik didengar. */
fun isQuickSkip(listenedMs: Long): Boolean =
    listenedMs in 1 until QUICK_SKIP_MAX_LISTEN_MS

/**
 * Sinyal skip persisten per lagu: berapa kali diskip cepat + terakhir
 * kapan. Dipakai Mix/radio: bobot seed turun, dan lagu yang sering
 * diskip dikecualikan sementara dari rekomendasi.
 */
data class SkipSignal(
    val videoId: String,
    val count: Int,
    val lastSkipAt: Long,
)

const val SKIP_EXCLUDE_MIN_COUNT = 3
const val SKIP_EXCLUDE_WINDOW_MS = 14L * 24 * 60 * 60 * 1000
const val MAX_SKIP_SIGNALS = 300

fun recordSkipSignal(
    signals: List<SkipSignal>,
    videoId: String,
    now: Long = System.currentTimeMillis(),
): List<SkipSignal> {
    if (videoId.isBlank()) return signals
    val existing = signals.firstOrNull { it.videoId == videoId }
    val updated = SkipSignal(videoId, (existing?.count ?: 0) + 1, now)
    return (listOf(updated) + signals.filter { it.videoId != videoId })
        .take(MAX_SKIP_SIGNALS)
}

/** Lagu sering diskip baru-baru ini: kecualikan sementara dari Mix/radio. */
fun skipExcludedIds(
    signals: List<SkipSignal>,
    now: Long = System.currentTimeMillis(),
): Set<String> = signals
    .filter {
        it.count >= SKIP_EXCLUDE_MIN_COUNT &&
            now - it.lastSkipAt in 0..SKIP_EXCLUDE_WINDOW_MS
    }
    .map { it.videoId }
    .toSet()

/**
 * Penalti bobot seed dari sinyal skip: tiap skip cepat membagi bobot,
 * skip lama pengaruhnya memudar (setengah sesudah jendela eksklusi).
 * Null = seed dikecualikan sementara (sering diskip baru-baru ini).
 */
fun applySkipPenalty(
    weight: Double,
    signal: SkipSignal?,
    now: Long = System.currentTimeMillis(),
): Double? {
    if (signal == null || signal.count <= 0) return weight
    val ageMs = (now - signal.lastSkipAt).coerceAtLeast(0)
    if (signal.count >= SKIP_EXCLUDE_MIN_COUNT && ageMs <= SKIP_EXCLUDE_WINDOW_MS) {
        return null
    }
    val freshness = if (ageMs <= SKIP_EXCLUDE_WINDOW_MS) 1.0 else 0.5
    return weight / (1.0 + 0.6 * signal.count * freshness)
}

class SkipStore(context: Context) {
    private val dir: File = context.filesDir
    private val file = File(dir, "skip-signals.json")
    private val bak = File(dir, "skip-signals.json.bak")
    private val tmp = File(dir, "skip-signals.json.tmp")

    fun load(): List<SkipSignal> {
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
    fun save(signals: List<SkipSignal>) {
        try {
            val arr = JSONArray()
            for (s in signals.take(MAX_SKIP_SIGNALS)) {
                arr.put(
                    JSONObject()
                        .put("videoId", s.videoId)
                        .put("count", s.count)
                        .put("lastSkipAt", s.lastSkipAt)
                )
            }
            tmp.writeText(JSONObject().put("version", 1).put("signals", arr).toString())
            if (file.exists()) file.copyTo(bak, overwrite = true)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan sinyal skip tidak boleh menjatuhkan pemutaran.
        }
    }

    private fun parse(text: String): List<SkipSignal> {
        val arr = JSONObject(text).optJSONArray("signals") ?: JSONArray()
        val out = mutableListOf<SkipSignal>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("videoId")
            if (id.isBlank() || out.any { it.videoId == id }) continue
            out += SkipSignal(
                videoId = id,
                count = obj.optInt("count", 0).coerceAtLeast(0),
                lastSkipAt = obj.optLong("lastSkipAt", 0),
            )
            if (out.size >= MAX_SKIP_SIGNALS) break
        }
        return out
    }
}
