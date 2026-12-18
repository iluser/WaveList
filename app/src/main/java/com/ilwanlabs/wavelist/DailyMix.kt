package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Mix Harian (0.8.0): rekomendasi Beranda yang STABIL sepanjang hari.
 *
 * Dulu section "Untuk Bos" mengambil lagu terkait dari lagu terakhir
 * diputar, jadi isinya berubah tiap Bos memutar lagu lain. Sekarang mix
 * dibuat sekali per hari dari beberapa seed (Lagu Disukai + sering
 * diputar + riwayat terbaru, artis berbeda-beda), disimpan persisten,
 * dan dipakai apa adanya sampai ganti hari atau Bos menekan refresh.
 *
 * Logika murni (bobot seed, pilih seed, campur round-robin, cek tanggal)
 * ada di fungsi-fungsi di bawah dan dimirror persis oleh
 * scripts/probe-daily-mix.py — ubah konstanta/formula di sini, ubah juga
 * di probe itu.
 */

data class DailyMixEntry(val song: Song, val reason: String)

data class DailyMix(
    /** Tanggal lokal pembuatan, format yyyy-MM-dd. */
    val date: String,
    val entries: List<DailyMixEntry>,
    /** Lagu seed yang dipakai (untuk jejak/debug, bukan ditampilkan). */
    val seeds: List<Song>,
    val generatedAt: Long,
)

/** Kandidat seed hasil gabungan riwayat + Lagu Disukai, sudah berbobot. */
data class MixSeedCandidate(
    val song: Song,
    val weight: Double,
    val liked: Boolean,
    val playCount: Int,
    val lastPlayedAt: Long,
)

const val MIX_SEED_COUNT = 5
const val MIX_MAX_SONGS = 28
const val MIX_POOL_SIZE = 30

// Bobot seed (mirror di probe): dasar + disukai + sering diputar + baru.
const val MIX_WEIGHT_BASE = 1.0
const val MIX_WEIGHT_LIKED = 6.0
const val MIX_WEIGHT_PER_PLAY = 0.8
const val MIX_WEIGHT_PLAY_CAP = 20
const val MIX_WEIGHT_RECENT_MAX = 3.5
const val MIX_WEIGHT_RECENT_STEP = 0.35

/** Kunci tanggal lokal (yyyy-MM-dd) untuk [nowMs] di zona waktu HP. */
fun mixDateKey(nowMs: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))

/** Mix masih segar bila tanggalnya sama dengan hari ini (lokal). */
fun isMixFresh(mixDate: String, todayKey: String): Boolean = mixDate == todayKey

/** Nama artis ternormalisasi untuk aturan "seed dari artis berbeda". */
fun mixArtistKey(artist: String, videoId: String): String =
    artist.substringBefore(",").trim().lowercase(Locale.ROOT)
        .ifBlank { "id:$videoId" }

/**
 * Gabungkan riwayat + Lagu Disukai jadi kandidat seed berbobot.
 * Lagu lokal dilewati (tidak punya lagu terkait online). Urutan hasil:
 * bobot tertinggi dulu, seri dipecah yang terakhir diputar.
 */
fun mixSeedCandidates(
    history: List<HistoryEntry>,
    likedSongs: List<Song>,
): List<MixSeedCandidate> {
    val likedIds = likedSongs.map { it.videoId }.toSet()
    val byId = LinkedHashMap<String, MixSeedCandidate>()
    history.forEachIndexed { rank, entry ->
        val song = entry.song
        if (song.isLocal || song.videoId.isBlank()) return@forEachIndexed
        val recentBonus = maxOf(
            0.0,
            MIX_WEIGHT_RECENT_MAX - rank * MIX_WEIGHT_RECENT_STEP,
        )
        val weight = MIX_WEIGHT_BASE +
            (if (song.videoId in likedIds) MIX_WEIGHT_LIKED else 0.0) +
            minOf(entry.playCount, MIX_WEIGHT_PLAY_CAP) * MIX_WEIGHT_PER_PLAY +
            recentBonus
        byId[song.videoId] = MixSeedCandidate(
            song = song,
            weight = weight,
            liked = song.videoId in likedIds,
            playCount = entry.playCount,
            lastPlayedAt = entry.lastPlayedAt,
        )
    }
    for (song in likedSongs) {
        if (song.isLocal || song.videoId.isBlank()) continue
        if (song.videoId in byId) continue
        byId[song.videoId] = MixSeedCandidate(
            song = song,
            weight = MIX_WEIGHT_BASE + MIX_WEIGHT_LIKED,
            liked = true,
            playCount = 0,
            lastPlayedAt = 0L,
        )
    }
    return byId.values.sortedWith(
        compareByDescending<MixSeedCandidate> { it.weight }
            .thenByDescending { it.lastPlayedAt }
            .thenBy { it.song.videoId }
    )
}

/**
 * RNG kecil deterministik (LCG 64-bit) supaya pilihan seed bisa diuji
 * persis di probe Python — kotlin.random tidak bisa dimirror semudah itu.
 */
class MixRng(seed: Long) {
    private var state: Long = if (seed == 0L) 0x2545F4914F6CDD1DL else seed

    fun nextDouble(): Double {
        state = state * 6364136223846793005L + 1442695040888963407L
        return (state ushr 11).toDouble() / 9007199254740992.0 // 2^53
    }
}

/** Seed RNG harian dari kunci tanggal: hari beda, seed beda, tetap stabil. */
fun mixDateSeed(dateKey: String): Long {
    var hash = -3750763034362895579L // FNV-1a 64 offset basis (signed)
    for (ch in dateKey) {
        hash = hash xor ch.code.toLong()
        hash *= 1099511628211L // FNV prime
    }
    return hash
}

/**
 * Pilih sampai [count] seed dari pool teratas berbobot, artis berbeda
 * dulu (pass kedua baru boleh artis sama bila pool sempit).
 * [weightedShuffle] = true: sampling berbobot tanpa pengembalian —
 * seed harian/refresh terasa baru tapi lagu favorit tetap lebih sering
 * terpilih. false: murni urutan bobot tertinggi.
 */
fun pickMixSeeds(
    candidates: List<MixSeedCandidate>,
    count: Int = MIX_SEED_COUNT,
    rngSeed: Long = 0L,
    weightedShuffle: Boolean = true,
): List<MixSeedCandidate> {
    val pool = candidates.take(MIX_POOL_SIZE).toMutableList()
    val rng = MixRng(rngSeed)
    val picked = mutableListOf<MixSeedCandidate>()
    val usedArtists = mutableSetOf<String>()
    while (picked.size < count && pool.isNotEmpty()) {
        val distinct = pool.filter {
            mixArtistKey(it.song.artist, it.song.videoId) !in usedArtists
        }
        val choices = if (distinct.isNotEmpty()) distinct else pool
        val chosen = if (!weightedShuffle || choices.size == 1) {
            choices.first()
        } else {
            val total = choices.sumOf { it.weight }
            var roll = rng.nextDouble() * total
            var found = choices.last()
            for (candidate in choices) {
                roll -= candidate.weight
                if (roll < 0.0) {
                    found = candidate
                    break
                }
            }
            found
        }
        picked += chosen
        usedArtists += mixArtistKey(chosen.song.artist, chosen.song.videoId)
        pool.remove(chosen)
    }
    return picked
}

/** Alasan kecil per lagu, disimpan bersama mix. */
fun mixReason(seed: MixSeedCandidate): String {
    val who = seed.song.artist.substringBefore(",").trim()
        .ifBlank { seed.song.title.trim() }
        .ifBlank { "lagu favorit Bos" }
    return when {
        seed.liked -> "karena Bos suka $who"
        seed.playCount >= 3 -> "karena Bos sering putar $who"
        else -> "karena Bos dengar $who"
    }
}

/**
 * Campur lagu terkait tiap seed secara round-robin (satu dari seed A,
 * satu dari seed B, …) supaya mix tidak didominasi satu artis.
 * Dedup videoId, seed sendiri dibuang, lagu lokal dibuang.
 * Lagu yang sudah dikenal ([knownIds]: riwayat + disukai + playlist)
 * dilewati dulu demi penemuan lagu baru; bila hasil terlalu sedikit
 * (< [MIX_MAX_SONGS] / 2), pass kedua mengizinkan lagu dikenal
 * (tetap bukan seed) supaya mix tidak kurus di perpustakaan kecil.
 */
fun blendDailyMix(
    seeds: List<MixSeedCandidate>,
    relatedBySeed: List<List<Song>>,
    knownIds: Set<String>,
    maxSongs: Int = MIX_MAX_SONGS,
): List<DailyMixEntry> {
    val seedIds = seeds.map { it.song.videoId }.toSet()
    val out = mutableListOf<DailyMixEntry>()
    val seen = mutableSetOf<String>()

    fun pass(allowKnown: Boolean) {
        val maxLen = relatedBySeed.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (s in seeds.indices) {
                if (out.size >= maxSongs) return
                val song = relatedBySeed.getOrNull(s)?.getOrNull(i) ?: continue
                if (song.videoId.isBlank() || song.isLocal) continue
                if (song.videoId in seedIds || song.videoId in seen) continue
                if (!allowKnown && song.videoId in knownIds) continue
                seen += song.videoId
                out += DailyMixEntry(song, mixReason(seeds[s]))
            }
        }
    }

    pass(allowKnown = false)
    if (out.size < maxSongs / 2) pass(allowKnown = true)
    return out
}

/**
 * Buat mix baru (blocking — panggil dari Dispatchers.IO).
 * [fetchRelated] mengambil lagu terkait satu seed (cache + jaringan di
 * pemanggil). Seed yang gagal diambil dilewati; null bila tidak ada
 * seed sama sekali atau semua pengambilan kosong/gagal, supaya
 * pemanggil bisa mempertahankan mix lama.
 */
fun generateDailyMix(
    history: List<HistoryEntry>,
    likedSongs: List<Song>,
    knownIds: Set<String>,
    dateKey: String,
    rngSeed: Long,
    fetchRelated: (Song) -> List<Song>,
): DailyMix? {
    val candidates = mixSeedCandidates(history, likedSongs)
    if (candidates.isEmpty()) return null
    val seeds = pickMixSeeds(candidates, rngSeed = rngSeed)
    if (seeds.isEmpty()) return null
    val relatedBySeed = seeds.map { seed ->
        try {
            fetchRelated(seed.song)
        } catch (_: Exception) {
            emptyList()
        }
    }
    if (relatedBySeed.all { it.isEmpty() }) return null
    val entries = blendDailyMix(seeds, relatedBySeed, knownIds)
    if (entries.isEmpty()) return null
    return DailyMix(
        date = dateKey,
        entries = entries,
        seeds = seeds.map { it.song },
        generatedAt = System.currentTimeMillis(),
    )
}

/**
 * Cache mix persisten di filesDir (JSON atomik tmp+rename+.bak, pola
 * store lain). Satu mix saja yang disimpan: yang terakhir dibuat.
 */
class DailyMixStore(context: Context) {
    private val dir: File = context.filesDir
    private val file = File(dir, "daily-mix.json")
    private val bak = File(dir, "daily-mix.json.bak")
    private val tmp = File(dir, "daily-mix.json.tmp")

    fun load(): DailyMix? {
        for (candidate in listOf(file, bak)) {
            try {
                if (candidate.exists()) {
                    parse(candidate.readText())?.let { return it }
                }
            } catch (_: Exception) {
                // File rusak: coba cadangan, jangan crash.
            }
        }
        return null
    }

    @Synchronized
    fun save(mix: DailyMix) {
        try {
            tmp.writeText(serialize(mix))
            if (file.exists()) file.copyTo(bak, overwrite = true)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan: mix sesi ini tetap tampil dari memori.
        }
    }

    /** Hapus mix tersimpan (mis. Bos menghapus riwayat putar). */
    @Synchronized
    fun clear() {
        try {
            file.delete()
            bak.delete()
            tmp.delete()
        } catch (_: Exception) {
            // Abaikan: mix lama paling lama tampil sampai ganti hari.
        }
    }

    private fun serialize(mix: DailyMix): String {
        val entries = JSONArray()
        for (entry in mix.entries) {
            entries.put(
                JSONObject()
                    .put("song", songToJson(entry.song))
                    .put("reason", entry.reason)
            )
        }
        val seeds = JSONArray()
        for (seed in mix.seeds) seeds.put(songToJson(seed))
        return JSONObject()
            .put("version", 1)
            .put("date", mix.date)
            .put("generatedAt", mix.generatedAt)
            .put("seeds", seeds)
            .put("entries", entries)
            .toString()
    }

    private fun parse(text: String): DailyMix? {
        val root = JSONObject(text)
        val date = root.optString("date")
        if (date.isBlank()) return null
        val entriesArr = root.optJSONArray("entries") ?: JSONArray()
        val entries = mutableListOf<DailyMixEntry>()
        for (i in 0 until entriesArr.length()) {
            val obj = entriesArr.optJSONObject(i) ?: continue
            val song = songFromJson(obj.optJSONObject("song")) ?: continue
            if (entries.any { it.song.videoId == song.videoId }) continue
            entries += DailyMixEntry(song, obj.optString("reason"))
            if (entries.size >= MIX_MAX_SONGS) break
        }
        if (entries.isEmpty()) return null
        val seedsArr = root.optJSONArray("seeds") ?: JSONArray()
        val seeds = mutableListOf<Song>()
        for (i in 0 until seedsArr.length()) {
            songFromJson(seedsArr.optJSONObject(i))?.let { seeds += it }
        }
        return DailyMix(
            date = date,
            entries = entries,
            seeds = seeds,
            generatedAt = root.optLong("generatedAt", 0L),
        )
    }
}
