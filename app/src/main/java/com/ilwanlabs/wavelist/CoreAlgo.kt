package com.ilwanlabs.wavelist

import com.ilwanlabs.wavelist.core.AudioQuality
import com.ilwanlabs.wavelist.core.MixGroup
import com.ilwanlabs.wavelist.core.MixPick
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.StreamInfo
import com.ilwanlabs.wavelist.core.ResolvePurpose
import com.ilwanlabs.wavelist.core.TranslationChunk
import com.ilwanlabs.wavelist.core.curateSongs
import com.ilwanlabs.wavelist.core.dailyMixBlend
import com.ilwanlabs.wavelist.core.mixSeedWeight
import com.ilwanlabs.wavelist.core.planTranslationChunks
import com.ilwanlabs.wavelist.core.resolveStreamPurpose
import com.ilwanlabs.wavelist.core.romanizeLine as coreRomanizeLine
import com.ilwanlabs.wavelist.core.searchQueueContext
import com.ilwanlabs.wavelist.core.shuffleBag
import com.ilwanlabs.wavelist.core.translateChunk as coreTranslateChunk

/**
 * Satu pintu ke algoritma inti Rust (0.9.0, Tahap 1+2): kurasi radio/Mix,
 * shuffle bag, bobot seed Mix (decay), blend Mix Harian, chunking +
 * penyedia terjemahan, dan romanisasi TIDAK lagi diduplikasi di Kotlin —
 * dulu Mix ada di Kotlin+TypeScript+probe Python dan terjemahan di
 * Kotlin+desktop, jadi tiap perbaikan harus dilakukan berkali-kali.
 *
 * Kotlin tetap memegang UI, progresif (chunk mana duluan, onPartial),
 * cache, dan persistensi. Semua pemanggilan binding UniFFI baru lewat
 * file ini supaya penyesuaian kontrak saat integrasi core cukup di
 * satu tempat.
 *
 * Kontrak (generated Kotlin camelCase):
 * - MixGroup(songs, reasonKey, reasonArtist, weight)
 * - MixPick(song, reasonKey, reasonArtist)
 * - TranslationChunk(indices, text)
 * - curateSongs(candidates, excludeIds, excludeSongs, hiddenIds, hiddenArtists, limit)
 * - searchQueueContext(songs, selectedIndex)
 * - shuffleBag(songs, currentId, seed)
 * - mixSeedWeight(liked, playCount, ageDays)
 * - dailyMixBlend(groups, yesterdayIds, excludeSongs, hiddenIds, hiddenArtists, limit)
 * - planTranslationChunks(lines)
 * - translateChunk(text, targetLang)
 * - romanizeLine(text) — kosong bila tak ada aksara didukung
 * - resolveStreamPurpose(videoId, excludedClientsCsv, quality, purpose)
 */
object CoreAlgo {

    /**
     * Kurasi kandidat related/radio: dedup versi, tolak judul sama
     * dengan [excludeSongs] (lagu pemicu/antrean saat ini) dan
     * duplikat judul dalam batch, batas + spacing artis, filter
     * durasi, buang [excludeIds] (sudah di antrean/dikenal/sering
     * diskip), lagu tersembunyi [hiddenIds], dan artis tersembunyi
     * [hiddenArtists] (nama artis tampilan; core menormalisasi).
     */
    fun curate(
        candidates: List<Song>,
        excludeIds: Collection<String>,
        excludeSongs: Collection<Song> = emptyList(),
        hiddenIds: Collection<String>,
        hiddenArtists: Collection<String>,
        limit: Int,
    ): List<Song> = curateSongs(
        candidates,
        excludeIds.toList(),
        excludeSongs.toList(),
        hiddenIds.toList(),
        hiddenArtists.toList(),
        limit.toUInt(),
    )

    /**
     * Antrean konteks hasil pencarian: sesudah lagu terpilih,
     * buang judul sama dengan terpilih dan duplikat judul
     * sesamanya. Hanya konteks pencarian — playlist pengguna
     * tidak diubah isinya.
     */
    fun searchQueue(songs: List<Song>, selectedIndex: Int): List<Song> =
        searchQueueContext(songs, selectedIndex.coerceAtLeast(0).toUInt())

    /**
     * Urutan shuffle bag: semua lagu tepat sekali sebelum ada yang
     * berulang; [currentId] tidak muncul di depan (lagu yang sedang
     * bunyi tidak langsung keulang saat bag diisi ulang).
     */
    fun shuffleBagOrder(
        songs: List<Song>,
        currentId: String?,
        seed: Long,
    ): List<Song> = shuffleBag(songs, currentId ?: "", seed.toULong())

    /**
     * Bobot seed Mix: decay waktu HANYA pada komponen playCount
     * (basis + liked tetap), [ageDays] = umur sejak terakhir diputar.
     * Lagu lama yang dulu sering diputar tidak lagi mengalahkan lagu
     * yang baru disukai selamanya, tapi lagu disukai tidak ikut lapuk.
     */
    fun seedWeight(liked: Boolean, playCount: Int, ageDays: Double): Double =
        mixSeedWeight(liked, playCount.coerceAtLeast(0).toUInt(), ageDays)

    /**
     * Campur grup related per seed jadi Mix Harian: batas artis, tolak
     * judul sama dengan seed [excludeSongs] + duplikat judul, pengecualian impression kemarin [yesterdayIds] dan yang
     * disembunyikan. Alasan terstruktur (reasonKey + reasonArtist)
     * diterjemahkan jadi teks UI di DailyMix.kt.
     */
    fun blendMix(
        groups: List<MixGroup>,
        yesterdayIds: Collection<String>,
        excludeSongs: Collection<Song> = emptyList(),
        hiddenIds: Collection<String>,
        hiddenArtists: Collection<String>,
        limit: Int,
    ): List<MixPick> = dailyMixBlend(
        groups,
        yesterdayIds.toList(),
        excludeSongs.toList(),
        hiddenIds.toList(),
        hiddenArtists.toList(),
        limit.toUInt(),
    )

    /**
     * Rencana chunk terjemahan untuk [lines]: indices berkelompok per
     * baris unik mengikuti urutan text (baris chorus yang sama satu
     * kelompok), text = gabungan baris unik siap kirim ke penyedia.
     * Pemetaan hasil kembali ke baris asli lewat teks sumbernya.
     */
    fun planChunks(lines: List<String>): List<TranslationChunk> =
        planTranslationChunks(lines)

    /**
     * Terjemahkan satu chunk lewat penyedia inti (MyMemory utama,
     * Google gtx cadangan, circuit breaker kuota di core). Hasil teks
     * dengan pemisah baris sejajar chunk. Melempar exception berpesan
     * jujur bila semua penyedia gagal/kuota habis.
     */
    fun translateChunkText(text: String, targetLang: String): String =
        coreTranslateChunk(text, targetLang)

    /** Romanisasi satu baris; null bila tidak ada aksara yang didukung
     *  (core mengembalikan string kosong untuk kasus itu). */
    fun romanize(text: String): String? =
        coreRomanizeLine(text).ifBlank { null }

    /**
     * Resolve stream untuk UNDUHAN: purpose Download membuat core hanya
     * memakai klien file-penuh (VISIONOS/IOS_PRODUCER) — klien yang
     * hanya melayani chunk pertama tidak membuang satu putaran tangga
     * 403 unduhan. [excludedClientsCsv] kosong = tidak ada yang dikecualikan.
     */
    fun resolveForDownload(
        videoId: String,
        excludedClientsCsv: String,
        quality: AudioQuality,
    ): StreamInfo = resolveStreamPurpose(
        videoId, excludedClientsCsv, quality, ResolvePurpose.DOWNLOAD,
    )
}
