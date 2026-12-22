package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Lagu/artis yang disembunyikan pengguna (0.9.0): umpan balik negatif eksplisit
 * untuk Mix Harian + radio. Persisten (JSON atomik + .bak, pola store
 * lain), dikelola dari menu baris lagu/player dan daftar di Pengaturan.
 * Menyembunyikan tidak menghapus lagu dari playlist/unduhan/riwayat —
 * hanya rekomendasi (Mix + radio related) yang tidak menawarkannya lagi.
 */
data class HiddenSong(val videoId: String, val title: String, val artist: String)

data class HiddenState(
    val songs: List<HiddenSong> = emptyList(),
    /** Nama artis tampilan (artis pertama), urutan terbaru di depan. */
    val artists: List<String> = emptyList(),
) {
    val songIds: Set<String> get() = songs.map { it.videoId }.toSet()
    val artistKeys: Set<String> get() = artists.map { hiddenArtistKey(it) }.toSet()

    fun isHidden(song: Song): Boolean =
        song.videoId in songIds || hiddenArtistKey(song.artist) in artistKeys
}

/** Kunci artis ternormalisasi: artis pertama, huruf kecil, spasi rapi. */
fun hiddenArtistKey(artist: String): String =
    artist.substringBefore(",").trim().lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")

/** Nama artis tampilan untuk disimpan/dikirim ke core sebagai hiddenArtists. */
fun hiddenArtistDisplay(artist: String): String =
    artist.substringBefore(",").trim()

fun HiddenState.hideSong(song: Song): HiddenState =
    if (song.videoId in songIds) this else copy(
        songs = listOf(HiddenSong(song.videoId, song.title, song.artist)) + songs,
    )

fun HiddenState.hideArtist(artist: String): HiddenState {
    val display = hiddenArtistDisplay(artist)
    if (display.isBlank() || hiddenArtistKey(display) in artistKeys) return this
    return copy(artists = listOf(display) + artists)
}

fun HiddenState.unhideSong(videoId: String): HiddenState =
    copy(songs = songs.filter { it.videoId != videoId })

fun HiddenState.unhideArtist(artist: String): HiddenState =
    copy(artists = artists.filter { hiddenArtistKey(it) != hiddenArtistKey(artist) })

class HiddenStore(context: Context) {
    private val dir: File = context.filesDir
    private val file = File(dir, "hidden.json")
    private val bak = File(dir, "hidden.json.bak")
    private val tmp = File(dir, "hidden.json.tmp")

    fun load(): HiddenState {
        for (candidate in listOf(file, bak)) {
            try {
                if (candidate.exists()) return parse(candidate.readText())
            } catch (_: Exception) {
                // File rusak: coba cadangan, jangan crash.
            }
        }
        return HiddenState()
    }

    @Synchronized
    fun save(state: HiddenState) {
        try {
            tmp.writeText(serialize(state))
            if (file.exists()) file.copyTo(bak, overwrite = true)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan: keadaan sesi ini tetap berlaku dari memori.
        }
    }

    private fun serialize(state: HiddenState): String {
        val songs = JSONArray()
        for (s in state.songs) {
            songs.put(
                JSONObject()
                    .put("videoId", s.videoId)
                    .put("title", s.title)
                    .put("artist", s.artist)
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("songs", songs)
            .put("artists", JSONArray(state.artists))
            .toString()
    }

    private fun parse(text: String): HiddenState {
        val root = JSONObject(text)
        val songsArr = root.optJSONArray("songs") ?: JSONArray()
        val songs = mutableListOf<HiddenSong>()
        for (i in 0 until songsArr.length()) {
            val obj = songsArr.optJSONObject(i) ?: continue
            val id = obj.optString("videoId")
            if (id.isBlank() || songs.any { it.videoId == id }) continue
            songs += HiddenSong(id, obj.optString("title"), obj.optString("artist"))
        }
        val artistsArr = root.optJSONArray("artists") ?: JSONArray()
        val artists = mutableListOf<String>()
        for (i in 0 until artistsArr.length()) {
            val name = artistsArr.optString(i).trim()
            if (name.isNotBlank() &&
                artists.none { hiddenArtistKey(it) == hiddenArtistKey(name) }
            ) {
                artists += name
            }
        }
        return HiddenState(songs, artists)
    }
}
