package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Playlist lokal ala Spotify. [liked] = playlist khusus t("Lagu Disukai"). */
data class Playlist(
    val id: String,
    val name: String,
    val songs: List<Song> = emptyList(),
    val liked: Boolean = false,
)

const val LIKED_PLAYLIST_ID = "liked"
const val LIKED_PLAYLIST_NAME = "Lagu Disukai"

/**
 * Nama playlist untuk ditampilkan: playlist Disukai diterjemahkan
 * sesuai bahasa UI; nama playlist buatan pengguna tidak diterjemahkan.
 * Nama tersimpan tetap [LIKED_PLAYLIST_NAME] (data, bukan teks UI).
 */
fun Playlist.displayName(): String =
    if (liked) t("Lagu Disukai") else name

fun defaultPlaylists(): List<Playlist> =
    listOf(Playlist(LIKED_PLAYLIST_ID, LIKED_PLAYLIST_NAME, liked = true))

/**
 * Penyimpanan playlist persisten di filesDir (JSON, tanpa akun/server).
 * Tulis atomik lewat file sementara + rename, simpan salinan .bak dari
 * versi sebelumnya. Baca: file utama -> .bak -> daftar bawaan, jadi file
 * rusak tidak pernah membuat aplikasi crash atau kehilangan segalanya.
 */
class PlaylistStore(context: Context) {
    private val dir: File = context.filesDir
    private val file = File(dir, "playlists.json")
    private val bak = File(dir, "playlists.json.bak")
    private val tmp = File(dir, "playlists.json.tmp")

    fun load(): List<Playlist> {
        for (candidate in listOf(file, bak)) {
            try {
                if (candidate.exists()) {
                    val parsed = parse(candidate.readText())
                    if (parsed.isNotEmpty()) return ensureLiked(parsed)
                }
            } catch (_: Exception) {
                // File rusak: coba cadangan berikutnya, jangan crash.
            }
        }
        return defaultPlaylists()
    }

    @Synchronized
    fun save(playlists: List<Playlist>) {
        try {
            tmp.writeText(serialize(playlists))
            if (file.exists()) {
                file.copyTo(bak, overwrite = true)
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan tidak boleh menjatuhkan pemutaran; data di
            // memori tetap dipakai sesi ini dan dicoba lagi mutasi berikut.
        }
    }

    private fun ensureLiked(list: List<Playlist>): List<Playlist> {
        val liked = list.firstOrNull { it.liked || it.id == LIKED_PLAYLIST_ID }
        val rest = list.filter { it !== liked }
        val head = (liked ?: Playlist(LIKED_PLAYLIST_ID, LIKED_PLAYLIST_NAME, liked = true))
            .copy(id = LIKED_PLAYLIST_ID, name = LIKED_PLAYLIST_NAME, liked = true)
        return listOf(head) + rest
    }

    private fun serialize(playlists: List<Playlist>): String {
        val root = JSONObject()
        root.put("version", 1)
        val arr = JSONArray()
        for (pl in playlists) {
            val obj = JSONObject()
            obj.put("id", pl.id)
            obj.put("name", pl.name)
            obj.put("liked", pl.liked)
            val songs = JSONArray()
            for (s in pl.songs) {
                songs.put(
                    JSONObject()
                        .put("videoId", s.videoId)
                        .put("title", s.title)
                        .put("artist", s.artist)
                        .put("album", s.album ?: JSONObject.NULL)
                        .put("durationSeconds", s.durationSeconds)
                        .put("thumbnailUrl", s.thumbnailUrl ?: JSONObject.NULL)
                )
            }
            obj.put("songs", songs)
            arr.put(obj)
        }
        root.put("playlists", arr)
        return root.toString()
    }

    private fun parse(text: String): List<Playlist> {
        val root = JSONObject(text)
        val arr = root.getJSONArray("playlists")
        val out = mutableListOf<Playlist>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val songsArr = obj.optJSONArray("songs") ?: JSONArray()
            val songs = mutableListOf<Song>()
            for (j in 0 until songsArr.length()) {
                val s = songsArr.getJSONObject(j)
                val videoId = s.optString("videoId")
                if (videoId.isBlank()) continue
                if (songs.any { it.videoId == videoId }) continue
                songs += Song(
                    videoId = videoId,
                    title = s.optString("title"),
                    artist = s.optString("artist"),
                    album = if (s.isNull("album")) null else s.optString("album").ifBlank { null },
                    durationSeconds = s.optInt("durationSeconds", 0).toUInt(),
                    thumbnailUrl = if (s.isNull("thumbnailUrl")) null
                        else s.optString("thumbnailUrl").ifBlank { null },
                )
            }
            out += Playlist(
                id = obj.optString("id").ifBlank { "pl-$i" },
                name = obj.optString("name").ifBlank { "Playlist" },
                songs = songs,
                liked = obj.optBoolean("liked", false),
            )
        }
        return out
    }
}
