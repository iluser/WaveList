package com.ilwanlabs.wavelist

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.ilwanlabs.wavelist.core.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cadangan WaveList (0.7.0): satu file JSON berisi playlist (termasuk
 * Lagu Disukai), riwayat putar, dan pengaturan penting. Unduhan TIDAK
 * ikut — file audio besar dan bisa diunduh lagi dari playlist-nya;
 * UI wajib menyebutkannya.
 *
 * Impor menggabung, bukan menimpa: playlist se-nama digabung lagunya
 * tanpa duplikat, riwayat digabung per lagu (hitungan terbesar yang
 * menang, timestamp digabung), pengaturan dari cadangan diterapkan.
 */

const val BACKUP_FORMAT = "wavelist-backup"
const val BACKUP_VERSION = 1

data class BackupData(
    val playlists: List<Playlist>,
    val history: List<HistoryEntry>,
    val quality: StreamQuality?,
    val downloadQuality: StreamQuality?,
    val downloadQualitySet: Boolean,
    val lyricsKeepScreenOn: Boolean?,
    val crossfadeSeconds: Int? = null,
    val themeMode: ThemeMode? = null,
    val eq: EqSettings?,
)

data class BackupMergeResult(
    val playlists: List<Playlist>,
    val history: List<HistoryEntry>,
    val playlistsAdded: Int,
    val songsAdded: Int,
    val historyMerged: Int,
)

fun buildBackupJson(
    playlists: List<Playlist>,
    history: List<HistoryEntry>,
    settings: SettingsStore,
): String {
    val root = JSONObject()
    root.put("format", BACKUP_FORMAT)
    root.put("version", BACKUP_VERSION)
    root.put("exportedAt", System.currentTimeMillis())
    root.put("app", "WaveList")
    val pls = JSONArray()
    for (pl in playlists) {
        val songs = JSONArray()
        for (s in pl.songs) songs.put(songToJson(s))
        pls.put(
            JSONObject()
                .put("id", pl.id)
                .put("name", pl.name)
                .put("liked", pl.liked)
                .put("songs", songs)
        )
    }
    root.put("playlists", pls)
    val hist = JSONArray()
    for (e in history) {
        hist.put(
            JSONObject()
                .put("song", songToJson(e.song))
                .put("lastPlayedAt", e.lastPlayedAt)
                .put("playCount", e.playCount)
                .put("plays", JSONArray(e.playTimestamps))
        )
    }
    root.put("history", hist)
    val eq = settings.loadEq()
    root.put(
        "settings", JSONObject()
            .put("quality", settings.quality.name)
            .put(
                "downloadQuality",
                settings.downloadQuality?.name ?: JSONObject.NULL,
            )
            .put("lyricsKeepScreenOn", settings.lyricsKeepScreenOn)
            .put("crossfadeSeconds", settings.crossfadeSeconds)
            .put("themeMode", settings.themeMode.name)
            .put(
                "eq", JSONObject()
                    .put("enabled", eq.enabled)
                    .put("presetIndex", eq.presetIndex)
                    .put("bandLevelsMb", JSONArray(eq.bandLevelsMb))
                    .put("bassEnabled", eq.bassEnabled)
                    .put("bassStrength", eq.bassStrength)
            )
    )
    return root.toString(2)
}

/** Parse file cadangan; null + alasan lewat exception bila bukan cadangan WaveList. */
fun parseBackupJson(text: String): BackupData {
    val root = JSONObject(text)
    require(root.optString("format") == BACKUP_FORMAT) {
        t("File ini bukan cadangan WaveList.")
    }
    val version = root.optInt("version", 0)
    require(version in 1..BACKUP_VERSION) {
        t("Cadangan ini dibuat oleh versi WaveList yang lebih baru. Perbarui WaveList, lalu coba lagi.")
    }
    val playlists = mutableListOf<Playlist>()
    val pls = root.optJSONArray("playlists") ?: JSONArray()
    for (i in 0 until pls.length()) {
        val obj = pls.optJSONObject(i) ?: continue
        val songs = mutableListOf<Song>()
        val arr = obj.optJSONArray("songs") ?: JSONArray()
        for (j in 0 until arr.length()) {
            val song = songFromJson(arr.optJSONObject(j)) ?: continue
            if (songs.none { it.videoId == song.videoId }) songs += song
        }
        playlists += Playlist(
            id = obj.optString("id").ifBlank { "pl-backup-$i" },
            name = obj.optString("name").ifBlank { "Playlist" },
            songs = songs,
            liked = obj.optBoolean("liked", false),
        )
    }
    val history = mutableListOf<HistoryEntry>()
    val hist = root.optJSONArray("history") ?: JSONArray()
    for (i in 0 until hist.length()) {
        val obj = hist.optJSONObject(i) ?: continue
        val song = songFromJson(obj.optJSONObject("song")) ?: continue
        if (history.any { it.song.videoId == song.videoId }) continue
        val playsArr = obj.optJSONArray("plays")
        val plays = mutableListOf<Long>()
        if (playsArr != null) {
            for (j in 0 until playsArr.length()) {
                val ts = playsArr.optLong(j, 0)
                if (ts > 0) plays += ts
            }
        }
        history += HistoryEntry(
            song = song,
            lastPlayedAt = obj.optLong("lastPlayedAt", 0),
            playCount = obj.optInt("playCount", 1).coerceAtLeast(1),
            playTimestamps = plays.sortedDescending().take(MAX_PLAY_TIMESTAMPS),
        )
    }
    val st = root.optJSONObject("settings")
    fun qualityOf(key: String): StreamQuality? =
        st?.optString(key)?.takeIf { it.isNotBlank() }?.let {
            runCatching { StreamQuality.valueOf(it) }.getOrNull()
        }
    val eqObj = st?.optJSONObject("eq")
    val eq = eqObj?.let {
        val bands = mutableListOf<Int>()
        val arr = it.optJSONArray("bandLevelsMb")
        if (arr != null) for (j in 0 until arr.length()) bands += arr.optInt(j, 0)
        EqSettings(
            enabled = it.optBoolean("enabled", false),
            presetIndex = it.optInt("presetIndex", -1),
            bandLevelsMb = bands,
            bassEnabled = it.optBoolean("bassEnabled", false),
            bassStrength = it.optInt("bassStrength", 500),
        )
    }
    return BackupData(
        playlists = playlists,
        history = history,
        quality = qualityOf("quality"),
        downloadQuality = qualityOf("downloadQuality"),
        downloadQualitySet = st?.has("downloadQuality") == true,
        lyricsKeepScreenOn = if (st?.has("lyricsKeepScreenOn") == true) {
            st.optBoolean("lyricsKeepScreenOn", true)
        } else null,
        crossfadeSeconds = if (st?.has("crossfadeSeconds") == true) {
            st.optInt("crossfadeSeconds", 0).coerceIn(0, 12)
        } else null,
        themeMode = st?.optString("themeMode")?.takeIf { it.isNotBlank() }?.let {
            runCatching { ThemeMode.valueOf(it) }.getOrNull()
        },
        eq = eq,
    )
}

/**
 * Gabungkan cadangan ke data sekarang tanpa duplikat.
 * Playlist: Lagu Disukai digabung ke Lagu Disukai; playlist lain
 * dicocokkan nama (tidak peka huruf besar/kecil), yang belum ada
 * dibuat baru. Riwayat: per videoId, playCount terbesar, timestamp
 * digabung unik.
 */
fun mergeBackup(
    currentPlaylists: List<Playlist>,
    currentHistory: List<HistoryEntry>,
    backup: BackupData,
): BackupMergeResult {
    val playlists = currentPlaylists.toMutableList()
    var playlistsAdded = 0
    var songsAdded = 0
    for (incoming in backup.playlists) {
        val idx = if (incoming.liked || incoming.id == LIKED_PLAYLIST_ID) {
            playlists.indexOfFirst { it.liked || it.id == LIKED_PLAYLIST_ID }
        } else {
            playlists.indexOfFirst {
                !it.liked && it.name.equals(incoming.name, ignoreCase = true)
            }
        }
        if (idx >= 0) {
            val existing = playlists[idx]
            val known = existing.songs.map { it.videoId }.toSet()
            val fresh = incoming.songs.filter { it.videoId !in known }
            if (fresh.isNotEmpty()) {
                playlists[idx] = existing.copy(songs = existing.songs + fresh)
                songsAdded += fresh.size
            }
        } else {
            // Id baru supaya tidak tabrakan dengan playlist lokal lain.
            playlists += incoming.copy(
                id = "pl-${System.currentTimeMillis()}-$playlistsAdded",
                liked = false,
            )
            playlistsAdded++
            songsAdded += incoming.songs.size
        }
    }
    val historyById = currentHistory.associateBy { it.song.videoId }.toMutableMap()
    var historyMerged = 0
    for (incoming in backup.history) {
        val existing = historyById[incoming.song.videoId]
        if (existing == null) {
            historyById[incoming.song.videoId] = incoming
            historyMerged++
        } else {
            val plays = (existing.playTimestamps + incoming.playTimestamps)
                .distinct().sortedDescending().take(MAX_PLAY_TIMESTAMPS)
            val merged = existing.copy(
                lastPlayedAt = maxOf(existing.lastPlayedAt, incoming.lastPlayedAt),
                playCount = maxOf(existing.playCount, incoming.playCount),
                playTimestamps = plays,
            )
            if (merged != existing) historyMerged++
            historyById[incoming.song.videoId] = merged
        }
    }
    val history = historyById.values
        .sortedByDescending { it.lastPlayedAt }
        .take(MAX_HISTORY_ENTRIES)
    return BackupMergeResult(playlists, history, playlistsAdded, songsAdded, historyMerged)
}

fun backupFileName(now: Long = System.currentTimeMillis()): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now))
    return "wavelist-cadangan-$stamp.json"
}

/** Tulis cadangan ke cache lalu bagikan lewat share sheet. */
fun shareBackupFile(context: Context, json: String) {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, backupFileName())
    file.writeText(json)
    val uri: Uri = FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, t("Cadangan WaveList"))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, t("Bagikan cadangan WaveList")))
}
