package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.LyricLine
import com.ilwanlabs.wavelist.core.Lyrics
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Cache lirik di disk (JSON kecil di filesDir, maks 100 lagu, LRU).
 * Lagu terunduh tetap bisa menampilkan liriknya saat offline.
 * Lirik yang tidak tersedia tidak di-cache (boleh dicoba lagi nanti).
 */
class LyricsCache(context: Context) {
    private val file = File(context.filesDir, "lyrics-cache.json")
    private val entries = LinkedHashMap<String, Lyrics>()
    private var loaded = false

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        try {
            if (!file.exists()) return
            val root = JSONObject(file.readText())
            val obj = root.optJSONObject("lyrics") ?: return
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                parseLyrics(obj.optJSONObject(key))?.let { entries[key] = it }
            }
        } catch (_: Exception) {
            entries.clear()
        }
    }

    @Synchronized
    fun get(videoId: String): Lyrics? {
        ensureLoaded()
        val hit = entries.remove(videoId) ?: return null
        entries[videoId] = hit // sentuh = paling baru dipakai
        return hit
    }

    @Synchronized
    fun put(videoId: String, lyrics: Lyrics) {
        if (lyrics.lines.isEmpty()) return
        ensureLoaded()
        entries.remove(videoId)
        entries[videoId] = lyrics
        while (entries.size > MAX_ENTRIES) {
            entries.remove(entries.keys.first())
        }
        persist()
    }

    /** Kosongkan cache di memori + disk (Pengaturan: hapus cache/data). */
    @Synchronized
    fun clear() {
        entries.clear()
        loaded = true
        runCatching { file.delete() }
        runCatching { File(file.parentFile, "lyrics-cache.json.tmp").delete() }
    }

    private fun persist() {
        try {
            val obj = JSONObject()
            for ((key, lyrics) in entries) {
                obj.put(key, lyricsToJson(lyrics))
            }
            val tmp = File(file.parentFile, "lyrics-cache.json.tmp")
            tmp.writeText(JSONObject().put("version", 1).put("lyrics", obj).toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Cache gagal ditulis bukan masalah: abaikan.
        }
    }

    private fun parseLyrics(obj: JSONObject?): Lyrics? = lyricsFromJson(obj)

    companion object {
        private const val MAX_ENTRIES = 100
    }
}

/** Serialisasi lirik yang dipakai cache LRU dan simpanan permanen unduhan. */
fun lyricsToJson(lyrics: Lyrics): JSONObject {
    val lines = JSONArray()
    for (line in lyrics.lines) {
        lines.put(
            JSONObject()
                .put("startMs", line.startMs)
                .put("text", line.text)
        )
    }
    return JSONObject()
        .put("synced", lyrics.synced)
        .put("source", lyrics.source)
        .put("lines", lines)
}

fun lyricsFromJson(obj: JSONObject?): Lyrics? {
    if (obj == null) return null
    val arr = obj.optJSONArray("lines") ?: return null
    val lines = mutableListOf<LyricLine>()
    for (i in 0 until arr.length()) {
        val line = arr.optJSONObject(i) ?: continue
        val text = line.optString("text")
        if (text.isBlank()) continue
        lines += LyricLine(startMs = line.optLong("startMs", -1), text = text)
    }
    if (lines.isEmpty()) return null
    return Lyrics(
        lines = lines,
        synced = obj.optBoolean("synced", false),
        source = obj.optString("source").ifBlank { "cache" },
    )
}

/**
 * Lirik permanen milik lagu terunduh: satu file JSON per lagu di
 * filesDir/download-lyrics. Beda dengan LyricsCache (LRU 100, bisa
 * terbuang) — simpanan ini hanya hilang bila unduhannya dihapus, jadi
 * lagu terunduh selalu ber-lirik saat diputar offline.
 */
class DownloadLyricsStore(context: Context) {
    private val dir = File(context.filesDir, "download-lyrics").apply { mkdirs() }

    private fun fileFor(videoId: String): File =
        File(dir, videoId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    fun has(videoId: String): Boolean = fileFor(videoId).let { it.exists() && it.length() > 0 }

    fun get(videoId: String): Lyrics? = try {
        val f = fileFor(videoId)
        if (f.exists()) lyricsFromJson(JSONObject(f.readText())) else null
    } catch (_: Exception) {
        null
    }

    @Synchronized
    fun save(videoId: String, lyrics: Lyrics) {
        if (lyrics.lines.isEmpty()) return
        try {
            val target = fileFor(videoId)
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(lyricsToJson(lyrics).toString())
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan lirik tidak menggagalkan unduhan audio;
            // akan dilengkapi otomatis saat online berikutnya.
        }
    }

    fun delete(videoId: String) {
        runCatching { fileFor(videoId).delete() }
    }

    fun ids(): Set<String> =
        dir.listFiles()
            ?.filter { it.name.endsWith(".json") && it.length() > 0 }
            ?.map { it.name.removeSuffix(".json") }
            ?.toSet()
            ?: emptySet()
}
