package com.ilwanlabs.wavelist

import android.content.Context
import com.ilwanlabs.wavelist.core.MixGroup
import com.ilwanlabs.wavelist.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Mix Harian (0.8.0, dirombak 0.9.0): rekomendasi Beranda yang STABIL
 * sepanjang hari, dibuat sekali per hari dari seed Lagu Disukai + sering
 * diputar + riwayat terbaru (artis berbeda-beda).
 *
 * Algoritma murni TIDAK lagi di Kotlin (dulu terduplikasi Kotlin +
 * TypeScript + probe Python): bobot seed dengan decay waktu dari
 * [CoreAlgo.seedWeight], pencampuran grup related dari
 * [CoreAlgo.blendMix] (batas artis, dedup judul, pengecualian impression
 * kemarin + tersembunyi di core). Kotlin memegang: pilih seed berbobot,
 * fetch related PARALEL, cache persisten, impression kemarin, cold
 * start, dan label alasan.
 *
 * Alasan disimpan terstruktur (reasonKey + reasonArtist dari core),
 * BUKAN teks jadi: label diregenerasi sesuai bahasa UI aktif lewat
 * [mixReasonLabel], jadi ganti bahasa tidak menampilkan bahasa lama.
 */

data class DailyMixEntry(
    val song: Song,
    /** Kunci alasan dari core: liked|frequent|listened|popular_id|for_you. */
    val reasonKey: String,
    /** Artis seed penyebab alasan (nama lagu/artis tidak diterjemahkan). */
    val reasonArtist: String,
)

/** Label alasan Mix dalam bahasa UI aktif, dari reason_key tersimpan. */
fun mixReasonLabel(entry: DailyMixEntry): String {
    val who = entry.reasonArtist.trim()
    return when (entry.reasonKey) {
        "liked" -> if (who.isBlank()) t("karena kamu suka lagu ini")
            else tf("karena kamu suka %s", who)
        "frequent" -> if (who.isBlank()) t("karena kamu sering memutar lagu ini")
            else tf("karena kamu sering memutar %s", who)
        "listened" -> if (who.isBlank()) t("karena kamu mendengar lagu ini")
            else tf("karena kamu dengar %s", who)
        // Kunci lama "popular_id" dari cache Mix sebelum cold-start
        // per bahasa; labelnya kini generik mengikuti bahasa UI.
        "popular_id", "popular" -> t(
            "lagu populer — sukai lagu yang kamu suka agar Mix makin personal untukmu"
        )
        else -> t("dipilih untukmu")
    }
}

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

/** Kunci tanggal lokal (yyyy-MM-dd) untuk [nowMs] di zona waktu HP. */
fun mixDateKey(nowMs: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))

/** Kunci tanggal kemarin dari kunci hari ini (yyyy-MM-dd). */
fun mixYesterdayKey(todayKey: String): String = try {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val cal = Calendar.getInstance()
    cal.time = fmt.parse(todayKey) ?: Date()
    cal.add(Calendar.DAY_OF_YEAR, -1)
    fmt.format(cal.time)
} catch (_: Exception) {
    ""
}

/** Mix masih segar bila tanggalnya sama dengan hari ini (lokal). */
fun isMixFresh(mixDate: String, todayKey: String): Boolean = mixDate == todayKey

/** Umur hari (pecahan) sejak [lastPlayedAt]; 0 bila baru/tidak diketahui. */
fun mixAgeDays(lastPlayedAt: Long, nowMs: Long): Double =
    if (lastPlayedAt <= 0L) 0.0
    else ((nowMs - lastPlayedAt).coerceAtLeast(0L) / 86_400_000.0)
        .coerceAtMost(365.0)

/**
 * Gabungkan riwayat + Lagu Disukai jadi kandidat seed. Bobot dari core
 * ([CoreAlgo.seedWeight]: decay half-life dari umur terakhir diputar),
 * lalu penalti skip cepat; seed yang sering diskip baru-baru ini dan
 * lagu/artis tersembunyi dikeluarkan. Lagu lokal dilewati (tidak punya
 * lagu terkait online). Urutan: bobot tertinggi dulu.
 */
fun mixSeedCandidates(
    history: List<HistoryEntry>,
    likedSongs: List<Song>,
    hidden: HiddenState = HiddenState(),
    skipSignals: List<SkipSignal> = emptyList(),
    nowMs: Long = System.currentTimeMillis(),
): List<MixSeedCandidate> {
    val likedIds = likedSongs.map { it.videoId }.toSet()
    val skipById = skipSignals.associateBy { it.videoId }
    val byId = LinkedHashMap<String, MixSeedCandidate>()

    fun add(song: Song, liked: Boolean, playCount: Int, lastPlayedAt: Long) {
        if (song.isLocal || song.videoId.isBlank() || hidden.isHidden(song)) return
        val base = CoreAlgo.seedWeight(
            liked = liked,
            playCount = playCount,
            ageDays = mixAgeDays(lastPlayedAt, nowMs),
        )
        val weight = applySkipPenalty(base, skipById[song.videoId], nowMs)
            ?: return // sering diskip baru-baru ini: jangan jadi seed
        if (weight <= 0.0) return
        byId[song.videoId] = MixSeedCandidate(song, weight, liked, playCount, lastPlayedAt)
    }

    for (entry in history) {
        add(
            entry.song,
            liked = entry.song.videoId in likedIds,
            playCount = entry.playCount,
            lastPlayedAt = entry.lastPlayedAt,
        )
    }
    for (song in likedSongs) {
        if (song.videoId in byId) continue
        // Disukai tapi belum pernah tercatat diputar: umur 0 (minat segar),
        // bukan decay penuh — lagu yang baru disukai harus terasa.
        add(song, liked = true, playCount = 0, lastPlayedAt = 0L)
    }
    return byId.values.sortedWith(
        compareByDescending<MixSeedCandidate> { it.weight }
            .thenByDescending { it.lastPlayedAt }
            .thenBy { it.song.videoId }
    )
}

/**
 * RNG kecil deterministik (LCG 64-bit) supaya pilihan seed stabil per
 * tanggal dan bisa diuji persis.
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
 * [weightedShuffle] = true: sampling berbobot tanpa pengembalian.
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
            hiddenArtistKey(it.song.artist).ifBlank { "id:${it.song.videoId}" } !in usedArtists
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
        usedArtists += hiddenArtistKey(chosen.song.artist)
            .ifBlank { "id:${chosen.song.videoId}" }
        pool.remove(chosen)
    }
    return picked
}

/** Kunci alasan terstruktur untuk satu seed (label dibuat di UI). */
fun mixReasonKey(seed: MixSeedCandidate): String = when {
    seed.liked -> "liked"
    seed.playCount >= 3 -> "frequent"
    else -> "listened"
}

fun mixReasonArtist(seed: MixSeedCandidate): String =
    hiddenArtistDisplay(seed.song.artist).ifBlank { seed.song.title.trim() }

/**
 * Buat mix baru. Fetch related tiap seed PARALEL (dulu berurutan 5x),
 * pencampuran oleh core. [yesterdayIds] = impression Mix kemarin
 * (dikecualikan core supaya lagu sama tidak tampil berhari-hari);
 * [knownIds] disaring di sini demi penemuan lagu baru, dengan fallback
 * mengizinkan lagu dikenal bila hasil penemuan terlalu sedikit.
 * Null bila tidak ada seed atau semua fetch kosong/gagal, supaya
 * pemanggil bisa mempertahankan mix lama / cold start.
 */
suspend fun generateDailyMix(
    history: List<HistoryEntry>,
    likedSongs: List<Song>,
    knownIds: Set<String>,
    dateKey: String,
    rngSeed: Long,
    hidden: HiddenState = HiddenState(),
    skipSignals: List<SkipSignal> = emptyList(),
    yesterdayIds: Set<String> = emptySet(),
    nowMs: Long = System.currentTimeMillis(),
    fetchRelated: suspend (Song) -> List<Song>,
): DailyMix? {
    val candidates = mixSeedCandidates(history, likedSongs, hidden, skipSignals, nowMs)
    if (candidates.isEmpty()) return null
    val seeds = pickMixSeeds(candidates, rngSeed = rngSeed)
    if (seeds.isEmpty()) return null
    val relatedBySeed = coroutineScope {
        seeds.map { seed ->
            async(Dispatchers.IO) {
                try {
                    fetchRelated(seed.song)
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }.awaitAll()
    }
    if (relatedBySeed.all { it.isEmpty() }) return null

    val seedIds = seeds.map { it.song.videoId }.toSet()
    val skipExcluded = skipExcludedIds(skipSignals, nowMs)
    fun usable(song: Song, allowKnown: Boolean): Boolean =
        song.videoId.isNotBlank() && !song.isLocal &&
            song.videoId !in seedIds &&
            song.videoId !in skipExcluded &&
            !hidden.isHidden(song) &&
            (allowKnown || song.videoId !in knownIds)

    fun groups(allowKnown: Boolean): List<MixGroup> =
        seeds.mapIndexed { i, seed ->
            MixGroup(
                songs = relatedBySeed[i].filter { usable(it, allowKnown) },
                reasonKey = mixReasonKey(seed),
                reasonArtist = mixReasonArtist(seed),
                weight = seed.weight,
            )
        }

    var picks = CoreAlgo.blendMix(
        groups = groups(allowKnown = false),
        yesterdayIds = yesterdayIds,
        excludeSongs = seeds.map { it.song },
        hiddenIds = hidden.songIds,
        hiddenArtists = hidden.artists,
        limit = MIX_MAX_SONGS,
    )
    if (picks.size < MIX_MAX_SONGS / 2) {
        // Perpustakaan kecil / semua related sudah dikenal: izinkan lagu
        // dikenal (tetap bukan seed/tersembunyi/kemarin) supaya mix
        // tidak kurus.
        val wider = CoreAlgo.blendMix(
            groups = groups(allowKnown = true),
            yesterdayIds = yesterdayIds,
            excludeSongs = seeds.map { it.song },
            hiddenIds = hidden.songIds,
            hiddenArtists = hidden.artists,
            limit = MIX_MAX_SONGS,
        )
        if (wider.size > picks.size) picks = wider
    }
    if (picks.isEmpty()) return null
    return DailyMix(
        date = dateKey,
        entries = picks.map { DailyMixEntry(it.song, it.reasonKey, it.reasonArtist) },
        seeds = seeds.map { it.song },
        generatedAt = nowMs,
    )
}

/**
 * Cold start (pengguna baru / belum ada seed): Mix tidak boleh kosong.
 * [popular] hasil pencarian lagu populer (per bahasa UI) dari pemanggil,
 * dikurasi core; alasannya mengajak pengguna menyukai lagu supaya Mix
 * berikutnya personal.
 */
fun coldStartMix(
    popular: List<Song>,
    dateKey: String,
    hidden: HiddenState = HiddenState(),
    yesterdayIds: Set<String> = emptySet(),
    nowMs: Long = System.currentTimeMillis(),
): DailyMix? {
    val curated = CoreAlgo.curate(
        candidates = popular.filter { !it.isLocal && !hidden.isHidden(it) },
        excludeIds = yesterdayIds,
        hiddenIds = hidden.songIds,
        hiddenArtists = hidden.artists,
        limit = MIX_MAX_SONGS,
    )
    if (curated.isEmpty()) return null
    return DailyMix(
        date = dateKey,
        entries = curated.map { DailyMixEntry(it, "popular", "") },
        seeds = emptyList(),
        generatedAt = nowMs,
    )
}

/**
 * Cache mix persisten di filesDir (JSON atomik tmp+rename+.bak, pola
 * store lain) + impression per tanggal (lagu yang tampil di Mix hari
 * itu) supaya besoknya dikecualikan. Impression disimpan 3 hari.
 */
class DailyMixStore(context: Context) {
    private val dir: File = context.filesDir
    private val file = File(dir, "daily-mix.json")
    private val bak = File(dir, "daily-mix.json.bak")
    private val tmp = File(dir, "daily-mix.json.tmp")
    private val impressionFile = File(dir, "mix-impressions.json")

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
        recordImpression(mix.date, mix.entries.map { it.song.videoId })
    }

    /** Hapus mix tersimpan (mis. pengguna menghapus riwayat putar). */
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

    /** Id lagu yang tampil di Mix pada [dateKey]; kosong bila tidak ada. */
    fun impressionIds(dateKey: String): Set<String> {
        if (dateKey.isBlank()) return emptySet()
        return try {
            val root = JSONObject(impressionFile.readText())
            val arr = root.optJSONArray(dateKey) ?: return emptySet()
            (0 until arr.length()).mapNotNull {
                arr.optString(it).takeIf { id -> id.isNotBlank() }
            }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    @Synchronized
    fun recordImpression(dateKey: String, ids: List<String>) {
        try {
            val root = try {
                JSONObject(impressionFile.readText())
            } catch (_: Exception) {
                JSONObject()
            }
            root.put(dateKey, JSONArray(ids.distinct()))
            // Simpan 3 tanggal terakhir saja (kunci yyyy-MM-dd terurut).
            val keys = root.keys().asSequence().sorted().toList()
            for (old in keys.dropLast(3)) root.remove(old)
            val itmp = File(dir, "mix-impressions.json.tmp")
            itmp.writeText(root.toString())
            if (!itmp.renameTo(impressionFile)) {
                itmp.copyTo(impressionFile, overwrite = true)
                itmp.delete()
            }
        } catch (_: Exception) {
            // Impression gagal simpan: besok mungkin ada lagu berulang,
            // bukan kegagalan fatal.
        }
    }

    private fun serialize(mix: DailyMix): String {
        val entries = JSONArray()
        for (entry in mix.entries) {
            entries.put(
                JSONObject()
                    .put("song", songToJson(entry.song))
                    .put("reasonKey", entry.reasonKey)
                    .put("reasonArtist", entry.reasonArtist)
            )
        }
        val seeds = JSONArray()
        for (seed in mix.seeds) seeds.put(songToJson(seed))
        return JSONObject()
            .put("version", 2)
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
            // v1 menyimpan teks alasan jadi (bahasa saat dibuat): jangan
            // tampilkan bahasa lama — label generik dari reason_key.
            val reasonKey = obj.optString("reasonKey").ifBlank { "for_you" }
            entries += DailyMixEntry(song, reasonKey, obj.optString("reasonArtist"))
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
