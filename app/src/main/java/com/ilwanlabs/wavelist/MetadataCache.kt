package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Cache pintar ringan: metadata hasil search + lagu terkait di disk
 * (JSON kecil di cacheDir), supaya buka ulang / cari ulang terasa instan
 * dan hemat kuota. Bukan cache audio — audio offline hanya lewat
 * unduhan eksplisit. Batas jumlah entri + kedaluwarsa per jenis.
 */
class MetadataCache(context: Context) {
    private val file = File(context.cacheDir, "metadata-cache.json")

    private data class Entry(val at: Long, val songs: List<Song>)

    private var searchEntries: LinkedHashMap<String, Entry> = linkedMapOf()
    private var relatedEntries: LinkedHashMap<String, Entry> = linkedMapOf()
    private var loaded = false

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        try {
            if (!file.exists()) return
            val root = JSONObject(file.readText())
            searchEntries = parseSection(root.optJSONObject("search"))
            relatedEntries = parseSection(root.optJSONObject("related"))
        } catch (_: Exception) {
            searchEntries = linkedMapOf()
            relatedEntries = linkedMapOf()
        }
    }

    private fun parseSection(obj: JSONObject?): LinkedHashMap<String, Entry> {
        val out = linkedMapOf<String, Entry>()
        if (obj == null) return out
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val e = obj.optJSONObject(key) ?: continue
            val arr = e.optJSONArray("songs") ?: JSONArray()
            val songs = mutableListOf<Song>()
            for (i in 0 until arr.length()) {
                songFromJson(arr.optJSONObject(i))?.let { songs += it }
            }
            if (songs.isNotEmpty()) out[key] = Entry(e.optLong("at", 0), songs)
        }
        return out
    }

    @Synchronized
    private fun persist() {
        try {
            val root = JSONObject()
            root.put("search", sectionToJson(searchEntries))
            root.put("related", sectionToJson(relatedEntries))
            val tmp = File(file.parentFile, "metadata-cache.json.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Cache gagal ditulis bukan masalah: abaikan.
        }
    }

    private fun sectionToJson(map: Map<String, Entry>): JSONObject {
        val obj = JSONObject()
        for ((key, entry) in map) {
            val arr = JSONArray()
            entry.songs.forEach { arr.put(songToJson(it)) }
            obj.put(key, JSONObject().put("at", entry.at).put("songs", arr))
        }
        return obj
    }

    private fun get(
        map: LinkedHashMap<String, Entry>,
        key: String,
        ttlMs: Long,
    ): List<Song>? {
        ensureLoaded()
        val entry = map[key] ?: return null
        if (System.currentTimeMillis() - entry.at > ttlMs) {
            map.remove(key)
            return null
        }
        // LRU sederhana: sentuh = pindah ke urutan terakhir.
        map.remove(key)
        map[key] = entry
        return entry.songs
    }

    private fun put(
        map: LinkedHashMap<String, Entry>,
        key: String,
        songs: List<Song>,
        maxEntries: Int,
    ) {
        if (songs.isEmpty()) return
        ensureLoaded()
        map.remove(key)
        map[key] = Entry(System.currentTimeMillis(), songs)
        while (map.size > maxEntries) {
            map.remove(map.keys.first())
        }
        persist()
    }

    /** Kosongkan cache di memori + disk (Pengaturan: hapus cache/data). */
    @Synchronized
    fun clear() {
        searchEntries = linkedMapOf()
        relatedEntries = linkedMapOf()
        loaded = true
        runCatching { file.delete() }
        runCatching { File(file.parentFile, "metadata-cache.json.tmp").delete() }
    }

    fun search(query: String): List<Song>? =
        get(searchEntries, query.trim().lowercase(), SEARCH_TTL_MS)

    fun putSearch(query: String, songs: List<Song>) =
        put(searchEntries, query.trim().lowercase(), songs, MAX_SEARCH_ENTRIES)

    fun related(videoId: String): List<Song>? =
        get(relatedEntries, videoId, RELATED_TTL_MS)

    fun putRelated(videoId: String, songs: List<Song>) =
        put(relatedEntries, videoId, songs, MAX_RELATED_ENTRIES)

    companion object {
        private const val SEARCH_TTL_MS = 24L * 60 * 60 * 1000 // 1 hari
        private const val RELATED_TTL_MS = 7L * 24 * 60 * 60 * 1000 // 7 hari
        private const val MAX_SEARCH_ENTRIES = 30
        private const val MAX_RELATED_ENTRIES = 50
    }
}
