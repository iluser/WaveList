package com.ilwanlabs.wavelist

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Terjemahan + romanisasi lirik (0.7.1).
 *
 * Chunking, penyedia terjemahan (MyMemory utama + Google gtx cadangan
 * + circuit breaker kuota), dan romanisasi ada di inti Rust sejak
 * 0.9.0 (dulu terduplikasi Kotlin + desktop). Kotlin memegang cache
 * permanen per lagu, urutan progresif dari baris aktif, paralelisme,
 * dan deteksi aksara untuk catatan UI (Hanzi tidak diromanisasi:
 * pinyin benar butuh kamus besar — UI mengatakannya terus terang).
 *
 * Batas jujur: kuota anonim penyedia gratis per IP terbatas. Karena
 * itu hasil terjemahan disimpan PERMANEN per lagu dan hanya diminta
 * sekali; lagu yang sudah pernah diterjemahkan tidak memakai kuota
 * lagi, termasuk offline. Gagal = pesan jujur di layar lirik, lirik
 * asli tetap tampil.
 */

// ---------------------------------------------------------------------------
// Cache permanen terjemahan per lagu
// ---------------------------------------------------------------------------

class LyricsTranslationStore(context: Context) {
    private val dir = File(context.filesDir, "lyrics-translation").apply { mkdirs() }

    private fun fileFor(videoId: String, target: String = "id"): File =
        File(dir, videoId.replace(Regex("[^A-Za-z0-9_-]"), "_") + "." + target + ".json")

    /**
     * Terjemahan tersimpan untuk [videoId] bila hash baris aslinya sama
     * dengan [sourceLines] (lirik bisa berganti sumber/versi — terjemahan
     * lama yang tidak sejajar baris tidak boleh dipakai).
     */
    fun get(videoId: String, sourceLines: List<String>, target: String = "id"): List<String?>? = try {
        val f = fileFor(videoId, target)
        if (!f.exists()) {
            null
        } else {
            val obj = JSONObject(f.readText())
            if (obj.optString("sourceHash") != lyricsLinesHash(sourceLines)) {
                null
            } else {
                val arr = obj.optJSONArray("lines") ?: JSONArray()
                if (arr.length() != sourceLines.size) {
                    null
                } else {
                    (0 until arr.length()).map { i ->
                        if (arr.isNull(i)) null else arr.optString(i).ifBlank { null }
                    }
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    @Synchronized
    fun save(videoId: String, sourceLines: List<String>, translated: List<String?>, target: String = "id") {
        if (translated.size != sourceLines.size) return
        // Hasil sebagian pun disimpan (19 Des 2026): retry hanya
        // mengambil baris yang bolong, tidak membakar kuota ulang
        // untuk chunk yang sudah berhasil.
        try {
            val arr = JSONArray()
            translated.forEach { arr.put(it ?: JSONObject.NULL) }
            val obj = JSONObject()
                .put("version", 1)
                .put("target", target)
                .put("sourceHash", lyricsLinesHash(sourceLines))
                .put("lines", arr)
            val targetFile = fileFor(videoId, target)
            val tmp = File(dir, targetFile.name + ".tmp")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(targetFile)) {
                tmp.copyTo(targetFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Gagal simpan bukan fatal: terjemahan sesi ini tetap tampil.
        }
    }
}

fun lyricsLinesHash(lines: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(lines.joinToString("\n").toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

// ---------------------------------------------------------------------------
// Klien terjemahan progresif (chunking + penyedia di inti Rust)
// ---------------------------------------------------------------------------

data class LyricsTranslationResult(
    /** Sejajar baris asli; null = baris kosong / gagal diterjemahkan. */
    val lines: List<String?>,
    val complete: Boolean,
    /** Pesan jujur bila tidak lengkap; null bila lengkap. */
    val error: String?,
)

object LyricsTranslator {

    /**
     * Terjemahan progresif: chunk direncanakan core
     * ([CoreAlgo.planChunks]) atas baris unik yang belum terterjemahkan
     * (chorus diterjemahkan sekali, hasil disebar ke semua kemunculan),
     * diurutkan dari yang terdekat [priorityIndex] (baris aktif), maks
     * 4 request paralel, tiap chunk selesai langsung dilaporkan lewat
     * [onPartial] untuk ditampilkan. Penyedia + circuit breaker kuota
     * di core ([CoreAlgo.translateChunkText]).
     */
    suspend fun translateToIndonesian(
        targetLang: String = "id",
        sourceLines: List<String>,
        priorityIndex: Int = 0,
        initial: List<String?>? = null,
        onPartial: (lines: List<String?>, doneChunks: Int, totalChunks: Int) -> Unit =
            { _, _, _ -> },
    ): LyricsTranslationResult = withContext(Dispatchers.IO) {
        val result = MutableList<String?>(sourceLines.size) { i ->
            initial?.getOrNull(i)
        }
        val byText = LinkedHashMap<String, MutableList<Int>>()
        sourceLines.indices
            .filter { sourceLines[it].isNotBlank() && result[it] == null }
            .forEach { byText.getOrPut(sourceLines[it]) { mutableListOf() } += it }
        val uniqueTexts = byText.keys.toList()
        if (uniqueTexts.isEmpty()) {
            return@withContext LyricsTranslationResult(result, true, null)
        }
        val chunks = CoreAlgo.planChunks(uniqueTexts)
        // Baris sekitar posisi putar dulu; sisanya menyusul.
        val ordered = chunks.sortedBy { chunk ->
            chunk.indices.minOfOrNull { uniqueIdx ->
                val original = byText[uniqueTexts[uniqueIdx.toInt()]]
                    ?.firstOrNull() ?: priorityIndex
                kotlin.math.abs(original - priorityIndex)
            } ?: Int.MAX_VALUE
        }

        val lock = Any()
        var doneChunks = 0
        var lastError: String? = null
        val semaphore = Semaphore(4)
        coroutineScope {
            ordered.map { chunk ->
                async {
                    semaphore.withPermit {
                        val outcome = runCatching {
                            val out = CoreAlgo.translateChunkText(chunk.text, targetLang)
                            val lines = out.split("\n").map { it.trim() }
                            // Sejajar dengan indices chunk; bila core
                            // mendedup baris di dalam chunk, sejajar
                            // dengan teks unik chunk secara berurutan.
                            val chunkTexts = chunk.indices.map {
                                uniqueTexts[it.toInt()]
                            }
                            val distinctTexts = chunkTexts.distinct()
                            when {
                                lines.size == chunkTexts.size &&
                                    lines.all { it.isNotBlank() } ->
                                    chunkTexts.zip(lines)
                                lines.size == distinctTexts.size &&
                                    lines.all { it.isNotBlank() } ->
                                    distinctTexts.zip(lines)
                                else -> throw IllegalStateException(
                                    "translation line count mismatch"
                                )
                            }
                        }
                        synchronized(lock) {
                            outcome.onSuccess { pairs ->
                                for ((text, translated) in pairs) {
                                    byText[text]?.forEach { dup ->
                                        result[dup] = translated
                                    }
                                }
                            }.onFailure { e ->
                                lastError = localizedError(
                                    e, "Terjemahan gagal dimuat."
                                )
                            }
                            doneChunks++
                            onPartial(result.toList(), doneChunks, ordered.size)
                        }
                    }
                }
            }.forEach { it.await() }
        }

        val missing = sourceLines.indices.count {
            sourceLines[it].isNotBlank() && result[it] == null
        }
        val complete = missing == 0
        LyricsTranslationResult(
            lines = result,
            complete = complete,
            error = when {
                complete -> null
                missing == byText.values.sumOf { it.size } ->
                    t("Terjemahan gagal dimuat. Lirik asli tetap tampil — ketuk untuk coba lagi nanti.") +
                        (lastError?.let { " ($it)" } ?: "")
                else ->
                    t("Sebagian baris belum diterjemahkan. Ketuk untuk melengkapi nanti saat koneksi tersedia.")
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Deteksi aksara untuk catatan UI (romanisasinya sendiri di inti Rust:
// CoreAlgo.romanize — Hangul/Kana/Kiril/Arab; Hanzi dibiarkan apa adanya)
// ---------------------------------------------------------------------------

enum class LyricsScript { HANGUL, KANA, CYRILLIC, ARABIC, HANZI, OTHER_NON_LATIN }

fun lyricsScripts(lines: List<String>): Set<LyricsScript> {
    val found = mutableSetOf<LyricsScript>()
    for (line in lines) {
        for (c in line) {
            when (c.code) {
                in 0xAC00..0xD7A3, in 0x1100..0x11FF, in 0x3130..0x318F ->
                    found += LyricsScript.HANGUL
                in 0x3040..0x30FF, in 0x31F0..0x31FF -> found += LyricsScript.KANA
                in 0x0400..0x04FF -> found += LyricsScript.CYRILLIC
                in 0x0600..0x06FF, in 0x0750..0x077F, in 0xFB50..0xFDFF,
                in 0xFE70..0xFEFF -> found += LyricsScript.ARABIC
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> found += LyricsScript.HANZI
                else -> if (c.isLetter() && c.code > 0x024F) {
                    found += LyricsScript.OTHER_NON_LATIN
                }
            }
        }
    }
    return found
}

/** True bila ada aksara yang romanisasi core-nya didukung. */
fun hasRomanizableScript(lines: List<String>): Boolean =
    lyricsScripts(lines).any {
        it == LyricsScript.HANGUL || it == LyricsScript.KANA ||
            it == LyricsScript.CYRILLIC || it == LyricsScript.ARABIC
    }
