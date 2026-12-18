package com.ilwanlabs.wavelist

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Terjemahan + romanisasi lirik (0.7.1).
 *
 * Terjemahan ke Bahasa Indonesia lewat jalur gratis tanpa API key:
 * utama MyMemory (api.mymemory.translated.net, autodetect -> id,
 * terbukti menjaga pemisah baris pada uji 18 Des 2026 dari wkmserver
 * untuk lirik EN/KO/JA), cadangan endpoint publik Google Translate
 * (translate_a/single client=gtx — dari IP wkmserver kena 429, tapi
 * dari IP HP bisa saja lolos; karena itu hanya cadangan).
 *
 * Batas jujur: kuota anonim MyMemory per IP terbatas (orde ribuan
 * karakter/hari). Karena itu hasil terjemahan disimpan PERMANEN per
 * lagu (seperti lirik unduhan) dan hanya diminta sekali; lagu yang
 * sudah pernah diterjemahkan tidak memakai kuota lagi, termasuk
 * offline. Gagal = pesan jujur di layar lirik, lirik asli tetap tampil.
 *
 * Romanisasi murni lokal (tanpa jaringan/pustaka): Hangul
 * (dekomposisi suku kata), Kana (Hepburn), Kiril, dan Arab
 * (kerangka konsonan — vokal pendek Arab umumnya tidak ditulis,
 * jadi hasilnya perkiraan). Hanzi TIDAK diromanisasi: pinyin yang
 * benar butuh kamus per karakter yang besar; baris Hanzi dibiarkan
 * apa adanya dan UI mengatakannya terus terang.
 */

// ---------------------------------------------------------------------------
// Cache permanen terjemahan per lagu
// ---------------------------------------------------------------------------

class LyricsTranslationStore(context: Context) {
    private val dir = File(context.filesDir, "lyrics-translation").apply { mkdirs() }

    private fun fileFor(videoId: String): File =
        File(dir, videoId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    /**
     * Terjemahan tersimpan untuk [videoId] bila hash baris aslinya sama
     * dengan [sourceLines] (lirik bisa berganti sumber/versi — terjemahan
     * lama yang tidak sejajar baris tidak boleh dipakai).
     */
    fun get(videoId: String, sourceLines: List<String>): List<String?>? = try {
        val f = fileFor(videoId)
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
    fun save(videoId: String, sourceLines: List<String>, translated: List<String?>) {
        if (translated.size != sourceLines.size) return
        // Hanya simpan yang lengkap; hasil sebagian boleh dicoba lagi nanti
        // (kuota pulih) tanpa terkunci permanen dalam keadaan bolong.
        if (translated.any { it == null }) return
        try {
            val arr = JSONArray()
            translated.forEach { arr.put(it ?: JSONObject.NULL) }
            val obj = JSONObject()
                .put("version", 1)
                .put("target", "id")
                .put("sourceHash", lyricsLinesHash(sourceLines))
                .put("lines", arr)
            val target = fileFor(videoId)
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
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
// Klien terjemahan (blocking; panggil dari Dispatchers.IO)
// ---------------------------------------------------------------------------

data class LyricsTranslationResult(
    /** Sejajar baris asli; null = baris kosong / gagal diterjemahkan. */
    val lines: List<String?>,
    val complete: Boolean,
    /** Pesan jujur bila tidak lengkap; null bila lengkap. */
    val error: String?,
)

object LyricsTranslator {

    // MyMemory membatasi q sekitar 500 byte per permintaan; chunk dijaga
    // jauh di bawah itu dan jumlah baris dibatasi supaya pemisah baris
    // yang kembali mudah diverifikasi sejajar.
    private const val MAX_CHUNK_CHARS = 420
    private const val MAX_CHUNK_LINES = 12
    private const val CHUNK_DELAY_MS = 350L

    fun translateToIndonesian(
        sourceLines: List<String>,
        onProgress: (doneChunks: Int, totalChunks: Int) -> Unit = { _, _ -> },
    ): LyricsTranslationResult {
        val result = MutableList<String?>(sourceLines.size) { null }
        // Indeks baris yang perlu diterjemahkan (baris kosong dilewati).
        val todo = sourceLines.indices.filter { sourceLines[it].isNotBlank() }
        if (todo.isEmpty()) {
            return LyricsTranslationResult(result, complete = true, error = null)
        }
        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentChars = 0
        for (idx in todo) {
            val len = sourceLines[idx].length + 1
            if (current.isNotEmpty() &&
                (currentChars + len > MAX_CHUNK_CHARS || current.size >= MAX_CHUNK_LINES)
            ) {
                chunks += current
                current = mutableListOf()
                currentChars = 0
            }
            current += idx
            currentChars += len
        }
        if (current.isNotEmpty()) chunks += current

        var failures = 0
        var lastError: String? = null
        chunks.forEachIndexed { chunkIndex, chunk ->
            onProgress(chunkIndex, chunks.size)
            val texts = chunk.map { sourceLines[it] }
            val translated = runCatching { translateChunk(texts) }
                .getOrElse { e ->
                    lastError = e.message ?: e.javaClass.simpleName
                    null
                }
            if (translated != null && translated.size == chunk.size) {
                chunk.forEachIndexed { i, lineIdx -> result[lineIdx] = translated[i] }
            } else {
                // Chunk gagal / jumlah baris tidak sejajar: coba per baris
                // untuk chunk ini saja sebelum menyerah.
                var chunkOk = true
                for (lineIdx in chunk) {
                    val single = runCatching {
                        translateChunk(listOf(sourceLines[lineIdx]))
                    }.getOrNull()?.firstOrNull()
                    if (single != null) {
                        result[lineIdx] = single
                    } else {
                        chunkOk = false
                    }
                    Thread.sleep(CHUNK_DELAY_MS)
                }
                if (!chunkOk) failures++
            }
            if (chunkIndex < chunks.lastIndex) Thread.sleep(CHUNK_DELAY_MS)
        }
        onProgress(chunks.size, chunks.size)

        val missing = todo.count { result[it] == null }
        val complete = missing == 0
        return LyricsTranslationResult(
            lines = result,
            complete = complete,
            error = when {
                complete -> null
                missing == todo.size ->
                    "Terjemahan gagal dimuat (${lastError ?: "jaringan/kuota"}). " +
                        "Lirik asli tetap tampil — ketuk untuk coba lagi nanti."
                else ->
                    "Sebagian baris belum terterjemahkan (kuota/jaringan). " +
                        "Ketuk untuk melengkapi nanti."
            },
        )
    }

    /** Satu chunk: MyMemory dulu, Google gtx sebagai cadangan. */
    private fun translateChunk(texts: List<String>): List<String> {
        val joined = texts.joinToString("\n")
        val errors = mutableListOf<String>()
        for (attempt in listOf(::myMemory, ::googleGtx)) {
            try {
                val out = attempt(joined)
                val lines = out.split("\n").map { it.trim() }
                if (lines.size == texts.size && lines.all { it.isNotBlank() }) {
                    return lines
                }
                errors += "jumlah baris hasil tidak sejajar"
            } catch (e: Exception) {
                errors += e.message ?: e.javaClass.simpleName
            }
        }
        throw IllegalStateException(errors.joinToString("; "))
    }

    private fun myMemory(text: String): String {
        val url = "https://api.mymemory.translated.net/get?q=" +
            URLEncoder.encode(text, "UTF-8") +
            "&langpair=" + URLEncoder.encode("autodetect|id", "UTF-8")
        val obj = JSONObject(httpGet(url))
        val status = obj.optInt("responseStatus", 0)
        val translated = obj.optJSONObject("responseData")
            ?.optString("translatedText")?.trim().orEmpty()
        // Kuota habis dilaporkan MyMemory sebagai teks peringatan di
        // translatedText dengan status 403/429 — jangan tampilkan sebagai
        // "terjemahan".
        if (status != 200 || translated.isBlank() ||
            translated.contains("QUERY LENGTH LIMIT", ignoreCase = true) ||
            translated.contains("YOU USED ALL AVAILABLE FREE TRANSLATIONS", ignoreCase = true)
        ) {
            throw IllegalStateException(
                if (status == 403 || status == 429) "kuota terjemahan gratis habis"
                else "MyMemory status $status"
            )
        }
        return translated
    }

    private fun googleGtx(text: String): String {
        val url = "https://translate.googleapis.com/translate_a/single" +
            "?client=gtx&sl=auto&tl=id&dt=t&q=" + URLEncoder.encode(text, "UTF-8")
        val root = JSONArray(httpGet(url))
        val segments = root.optJSONArray(0)
            ?: throw IllegalStateException("respons Google kosong")
        val sb = StringBuilder()
        for (i in 0 until segments.length()) {
            sb.append(segments.optJSONArray(i)?.optString(0).orEmpty())
        }
        val out = sb.toString().trim()
        if (out.isBlank()) throw IllegalStateException("respons Google kosong")
        return out
    }

    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("User-Agent", "WaveList/0.7.1 (Android)")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.readText().orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }
}

// ---------------------------------------------------------------------------
// Romanisasi lokal (Hangul / Kana / Kiril / Arab; Hanzi dibiarkan)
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

/** True bila ada aksara yang romanisasinya didukung lokal. */
fun hasRomanizableScript(lines: List<String>): Boolean =
    lyricsScripts(lines).any {
        it == LyricsScript.HANGUL || it == LyricsScript.KANA ||
            it == LyricsScript.CYRILLIC || it == LyricsScript.ARABIC
    }

/**
 * Romanisasi satu baris; null bila baris tidak mengandung aksara yang
 * didukung (baris Latin murni tidak perlu baris kedua). Karakter yang
 * tidak dikenal (termasuk Hanzi) diteruskan apa adanya.
 */
fun romanizeLine(line: String): String? {
    if (!hasRomanizableScript(listOf(line))) return null
    val out = romanizeHangulAndOthers(line)
    return out.trim().ifBlank { null }
}

private fun romanizeHangulAndOthers(line: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            c.code in 0xAC00..0xD7A3 -> {
                sb.append(hangulSyllable(c))
                i++
            }
            isKana(c) -> {
                val (text, consumed) = romanizeKanaRun(line, i)
                sb.append(text)
                i += consumed
            }
            c.code in 0x0400..0x04FF -> {
                sb.append(cyrillicChar(c))
                i++
            }
            isArabic(c) -> {
                val (text, consumed) = romanizeArabicRun(line, i)
                sb.append(text)
                i += consumed
            }
            else -> {
                sb.append(c)
                i++
            }
        }
    }
    return sb.toString().replace(Regex(" {2,}"), " ")
}

// --- Hangul: dekomposisi suku kata, ejaan mendekati bunyi (tanpa aturan
// perubahan bunyi antar-suku-kata seperti asimilasi/연음 — perkiraan yang
// terbaca, bukan transkripsi fonetik resmi). -------------------------------

private val HANGUL_INITIAL = arrayOf(
    "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s",
    "ss", "", "j", "jj", "ch", "k", "t", "p", "h",
)
private val HANGUL_MEDIAL = arrayOf(
    "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa",
    "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i",
)
private val HANGUL_FINAL = arrayOf(
    "", "k", "k", "k", "n", "n", "n", "t", "l", "k",
    "m", "l", "l", "l", "p", "l", "m", "p", "p", "t",
    "t", "ng", "t", "t", "k", "t", "p", "h",
)

private fun hangulSyllable(c: Char): String {
    val s = c.code - 0xAC00
    val initial = s / (21 * 28)
    val medial = (s / 28) % 21
    val final = s % 28
    return HANGUL_INITIAL[initial] + HANGUL_MEDIAL[medial] + HANGUL_FINAL[final]
}

// --- Kana: Hepburn. Katakana dinormalkan ke hiragana dulu. ----------------

private fun isKana(c: Char): Boolean =
    c.code in 0x3040..0x30FF || c.code in 0x31F0..0x31FF

private val KANA_MAP: Map<Char, String> = buildMap {
    val rows = listOf(
        "あa いi うu えe おo",
        "かka きki くku けke こko",
        "さsa しshi すsu せse そso",
        "たta ちchi つtsu てte とto",
        "なna にni ぬnu ねne のno",
        "はha ひhi ふfu へhe ほho",
        "まma みmi むmu めme もmo",
        "やya ゆyu よyo",
        "らra りri るru れre ろro",
        "わwa をo んn",
        "がga ぎgi ぐgu げge ごgo",
        "ざza じji ずzu ぜze ぞzo",
        "だda ぢji づzu でde どdo",
        "ばba びbi ぶbu べbe ぼbo",
        "ぱpa ぴpi ぷpu ぺpe ぽpo",
        "ぁa ぃi ぅu ぇe ぉo ゎwa",
        "ゐi ゑe",
    )
    for (row in rows) {
        for (pair in row.split(" ")) {
            if (pair.length >= 2) put(pair[0], pair.substring(1))
        }
    }
}

private fun toHiragana(c: Char): Char = when (c.code) {
    in 0x30A1..0x30F6 -> (c.code - 0x60).toChar()
    else -> c
}

/** Romanisasi rentetan kana mulai [start]; hasil + jumlah karakter terpakai. */
private fun romanizeKanaRun(line: String, start: Int): Pair<String, Int> {
    val sb = StringBuilder()
    var i = start
    var doubleNext = false
    while (i < line.length && isKana(line[i])) {
        val c = toHiragana(line[i])
        when (c) {
            'っ' -> {
                doubleNext = true
                i++
            }
            'ー' -> {
                // Vokal panjang: ulangi vokal terakhir.
                val lastVowel = sb.lastOrNull { it in "aiueo" }
                if (lastVowel != null) sb.append(lastVowel)
                i++
            }
            'ゃ', 'ゅ', 'ょ' -> {
                // Yoon tanpa kana dasar (jarang): bunyi y-nya saja.
                sb.append(
                    when (c) {
                        'ゃ' -> "ya"
                        'ゅ' -> "yu"
                        else -> "yo"
                    }
                )
                i++
            }
            else -> {
                var roman = KANA_MAP[c]
                if (roman == null) {
                    sb.append(line[i])
                    i++
                    continue
                }
                // Yoon: kana dasar + ゃ/ゅ/ょ (きゃ kya, しゃ sha, ちゃ cha).
                val next = line.getOrNull(i + 1)?.let { toHiragana(it) }
                if (next == 'ゃ' || next == 'ゅ' || next == 'ょ') {
                    val vowel = when (next) {
                        'ゃ' -> "a"
                        'ゅ' -> "u"
                        else -> "o"
                    }
                    roman = when {
                        roman.endsWith("shi") -> "sh$vowel"
                        roman.endsWith("chi") -> "ch$vowel"
                        roman.endsWith("ji") -> "j$vowel"
                        roman.endsWith("i") -> roman.dropLast(1) + "y$vowel"
                        else -> roman
                    }
                    i++
                } else if (next in listOf('ぁ', 'ぃ', 'ぅ', 'ぇ', 'ぉ')) {
                    // Kombinasi asing: ふぁ fa, てぃ ti, うぃ wi, dsb.
                    val smallVowel = KANA_MAP[next] ?: ""
                    roman = roman.dropLastWhile { it in "aiueo" } + smallVowel
                    if (roman == "u$smallVowel") roman = "w$smallVowel"
                    i++
                }
                if (doubleNext) {
                    // Sokuon: gandakan konsonan awal (がっこう gakkou);
                    // sebelum ch- menjadi t (まっちゃ matcha).
                    when {
                        roman.startsWith("ch") -> sb.append('t')
                        roman.firstOrNull()?.let { it !in "aiueon" } == true ->
                            sb.append(roman.first())
                    }
                    doubleNext = false
                }
                sb.append(roman)
                i++
            }
        }
    }
    return sb.toString() to (i - start)
}

// --- Kiril ------------------------------------------------------------------

private val CYRILLIC_MAP: Map<Char, String> = buildMap {
    val pairs = listOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d",
        'е' to "e", 'ё' to "yo", 'ж' to "zh", 'з' to "z", 'и' to "i",
        'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n",
        'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t",
        'у' to "u", 'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch",
        'ш' to "sh", 'щ' to "shch", 'ъ' to "", 'ы' to "y", 'ь' to "",
        'э' to "e", 'ю' to "yu", 'я' to "ya",
        // Ukraina / Belarusia / Serbia / Makedonia yang umum.
        'є' to "ye", 'і' to "i", 'ї' to "yi", 'ґ' to "g", 'ў' to "u",
        'ђ' to "dj", 'ѓ' to "gj", 'ѕ' to "dz", 'ј' to "j", 'љ' to "lj",
        'њ' to "nj", 'ћ' to "c", 'ќ' to "kj", 'џ' to "dzh",
    )
    for ((lower, roman) in pairs) {
        put(lower, roman)
        put(lower.uppercaseChar(), roman.replaceFirstChar { it.uppercaseChar() })
    }
}

private fun cyrillicChar(c: Char): String = CYRILLIC_MAP[c] ?: c.toString()

// --- Arab: kerangka konsonan + harakat bila ditulis. ------------------------

private fun isArabic(c: Char): Boolean =
    c.code in 0x0600..0x06FF || c.code in 0x0750..0x077F ||
        c.code in 0xFB50..0xFDFF || c.code in 0xFE70..0xFEFF

private val ARABIC_MAP: Map<Char, String> = mapOf(
    'ا' to "a", 'ب' to "b", 'ت' to "t", 'ث' to "th", 'ج' to "j",
    'ح' to "h", 'خ' to "kh", 'د' to "d", 'ذ' to "dh", 'ر' to "r",
    'ز' to "z", 'س' to "s", 'ش' to "sh", 'ص' to "s", 'ض' to "d",
    'ط' to "t", 'ظ' to "z", 'ع' to "'", 'غ' to "gh", 'ف' to "f",
    'ق' to "q", 'ك' to "k", 'ل' to "l", 'م' to "m", 'ن' to "n",
    'ه' to "h", 'و' to "w", 'ي' to "y", 'ة' to "h", 'ى' to "a",
    'ؤ' to "'", 'ئ' to "'", 'آ' to "a", 'أ' to "a", 'إ' to "i",
    'ء' to "'", 'پ' to "p", 'چ' to "ch", 'گ' to "g", 'ڤ' to "v",
    'ٹ' to "t", 'ڈ' to "d", 'ڑ' to "r", 'ے' to "e",
    // Harakat (vokal pendek yang ditulis).
    'ً' to "an", 'ٌ' to "un", 'ٍ' to "in",
    'َ' to "a", 'ُ' to "u", 'ِ' to "i", 'ْ' to "", 'ٰ' to "a",
)

private fun romanizeArabicRun(line: String, start: Int): Pair<String, Int> {
    val sb = StringBuilder()
    var i = start
    while (i < line.length && isArabic(line[i])) {
        val c = line[i]
        when {
            c == 'ّ' -> {
                // Syaddah: gandakan konsonan terakhir.
                sb.lastOrNull()?.let { if (it.isLetter()) sb.append(it) }
            }
            c.code in 0x064B..0x0652 || c == 'ٰ' -> sb.append(ARABIC_MAP[c].orEmpty())
            ARABIC_MAP.containsKey(c) -> sb.append(ARABIC_MAP[c])
            c.isLetter() -> sb.append(c)
            // Tanda baca Arab (، ؟) diteruskan.
            else -> sb.append(c)
        }
        i++
    }
    return sb.toString() to (i - start)
}
