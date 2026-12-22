package com.ilwanlabs.wavelist

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Pembaruan dalam aplikasi (0.6.7): cek rilis terbaru WaveList di
 * GitHub, beri tahu pengguna di dalam aplikasi, unduh APK yang sesuai
 * ABI perangkat langsung dari aplikasi, lalu buka installer sistem.
 *
 * Keamanan:
 * - Hanya rilis resmi repo iluser/WaveList (endpoint tetap, tanpa token).
 * - Ukuran + SHA-256 asset diverifikasi terhadap digest dari API GitHub.
 * - Package name + sertifikat penandatangan APK unduhan WAJIB sama
 *   dengan aplikasi terpasang sebelum installer dibuka; beda = ditolak.
 * - Pemasangan tetap dikonfirmasi pengguna di dialog sistem Android
 *   (tidak ada silent install tanpa root).
 *
 * Sopan ke GitHub: cek otomatis maks 1x/6 jam, memakai ETag
 * (If-None-Match) supaya jawaban 304 tidak menghabiskan rate limit.
 *
 * Rilis desktop (WaveList Desktop, tag `desktop-vX.Y.Z`) hidup di repo
 * yang sama, jadi endpoint `releases/latest` TIDAK bisa dipakai lagi:
 * rilis terbaru bisa saja rilis desktop tanpa APK. Updater membaca
 * daftar 20 rilis terakhir lalu memilih rilis Android (tag semver
 * polos `vX.Y.Z`, bukan draft/prerelease, punya APK yang cocok)
 * dengan versi tertinggi — lihat [selectAndroidUpdate].
 */

// === PROBE-EXTRACT-START ===
// Bagian murni tanpa dependensi Android (kecuali java.io.File di
// UpdateState). scripts/probe-updater-selection.py mengekstrak wilayah
// di antara kedua penanda ini apa adanya, mengompilasinya dengan
// kotlinc, dan menguji logika pemilihan rilis dengan fixture JSON.
// Jangan pakai API Android/org.json di dalam wilayah ini.

data class UpdateAsset(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    /** "sha256:<hex>" dari API GitHub, boleh null di rilis lama. */
    val digest: String?,
)

data class UpdateInfo(
    val tag: String,
    val version: List<Int>,
    val title: String,
    val whatsNew: String,
    val htmlUrl: String,
    val asset: UpdateAsset?,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(
        val info: UpdateInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateState
    data class Downloaded(val info: UpdateInfo, val file: File) : UpdateState
    data class Failed(val message: String, val info: UpdateInfo? = null) : UpdateState
}

// ---------------------------------------------------------------------------
// Fungsi murni (diuji probe/unit): semver, pilih asset, ringkasan catatan
// ---------------------------------------------------------------------------

private val SEMVER_REGEX = Regex("""^v?(\d+)\.(\d+)\.(\d+)""")

/** "v0.6.7" / "0.6.6-lyrics-awake" -> [0,6,7] / [0,6,6]; null bila bukan semver. */
fun parseSemver(raw: String?): List<Int>? {
    val match = SEMVER_REGEX.find(raw?.trim() ?: return null) ?: return null
    return match.groupValues.drop(1).map { it.toInt() }
}

/** >0 bila a lebih baru dari b, <0 bila lebih lama, 0 bila sama. */
fun compareSemver(a: List<Int>, b: List<Int>): Int {
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = (a.getOrElse(i) { 0 }) - (b.getOrElse(i) { 0 })
        if (diff != 0) return diff
    }
    return 0
}

/**
 * Pilih asset APK sesuai ABI perangkat: arm64-v8a -> *-arm64.apk,
 * armeabi-v7a -> *-armeabi-v7a.apk. Fallback: APK pertama yang ada
 * (rilis lama satu asset universal/arm64).
 */
fun pickUpdateAsset(assets: List<UpdateAsset>, supportedAbis: List<String>): UpdateAsset? {
    val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    if (apks.isEmpty()) return null
    for (abi in supportedAbis) {
        val suffix = when (abi) {
            "arm64-v8a" -> "-arm64.apk"
            "armeabi-v7a" -> "-armeabi-v7a.apk"
            else -> null
        } ?: continue
        apks.firstOrNull { it.name.endsWith(suffix, ignoreCase = true) }?.let { return it }
    }
    return apks.first()
}

private val ANDROID_RELEASE_TAG_REGEX = Regex("""^v\d+\.\d+\.\d+$""")

/**
 * Tag rilis Android = semver polos `vX.Y.Z` persis. Tag desktop
 * (`desktop-vX.Y.Z`) dan tag ber-suffix lain bukan rilis Android.
 */
fun isAndroidReleaseTag(tag: String?): Boolean =
    tag != null && ANDROID_RELEASE_TAG_REGEX.matches(tag.trim())

/** Prefix URL unduhan asset resmi repo ini; asset lain ditolak. */
const val RELEASE_DOWNLOAD_PREFIX =
    "https://github.com/iluser/WaveList/releases/download/"

/**
 * Bentuk [UpdateInfo] dari satu rilis GitHub, atau null bila rilis itu
 * bukan kandidat pembaruan Android: draft/prerelease, tag bukan
 * `vX.Y.Z` (mis. `desktop-v0.1.0`), atau tidak punya APK yang cocok
 * untuk ABI perangkat. Asset dari luar repo resmi dibuang.
 */
fun parseReleaseInfo(
    tag: String?,
    draft: Boolean,
    prerelease: Boolean,
    title: String?,
    body: String?,
    htmlUrl: String?,
    assets: List<UpdateAsset>,
    supportedAbis: List<String>,
): UpdateInfo? {
    if (draft || prerelease) return null
    val cleanTag = tag?.trim()?.takeIf { isAndroidReleaseTag(it) } ?: return null
    val version = parseSemver(cleanTag) ?: return null
    val officialAssets = assets.filter { it.url.startsWith(RELEASE_DOWNLOAD_PREFIX) }
    val asset = pickUpdateAsset(officialAssets, supportedAbis) ?: return null
    return UpdateInfo(
        tag = cleanTag,
        version = version,
        title = title?.ifBlank { null } ?: "WaveList $cleanTag",
        whatsNew = extractWhatsNew(body),
        htmlUrl = htmlUrl ?: "",
        asset = asset,
    )
}

/**
 * Pilih pembaruan Android dari daftar rilis: hanya tag `vX.Y.Z` yang
 * punya APK cocok, versi semver tertinggi menang. Urutan daftar dari
 * GitHub (terbaru dibuat duluan) tidak menentukan — rilis desktop
 * yang lebih baru tidak boleh menutupi rilis Android di bawahnya.
 */
fun selectAndroidUpdate(candidates: List<UpdateInfo>): UpdateInfo? =
    candidates
        .filter { isAndroidReleaseTag(it.tag) && it.asset != null }
        .maxWithOrNull { a, b -> compareSemver(a.version, b.version) }

/** Ambil bagian "What's new" catatan rilis, dibersihkan dari markdown. */
fun extractWhatsNew(body: String?): String {
    if (body.isNullOrBlank()) return ""
    val lines = body.lines()
    val start = lines.indexOfFirst {
        it.trimStart('#', ' ').startsWith("What's new", ignoreCase = true)
    }
    val section = if (start >= 0) {
        lines.drop(start + 1).takeWhile { !it.startsWith("## ") }
    } else {
        lines.takeWhile { !it.startsWith("## ") }
    }
    return section
        .map { it.trim().removePrefix("- ").removePrefix("* ").trim() }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .joinToString("\n") { "• $it" }
        .take(600)
}


/** Identitas unduhan pembaruan: .part hanya boleh dilanjutkan untuk asset yang sama persis. */
fun updatePartIdentity(asset: UpdateAsset): String =
    listOf(asset.name, asset.sizeBytes.toString(), asset.digest ?: "", asset.url)
        .joinToString("\n")

/** True hanya bila meta .part cocok nama+ukuran+digest+URL asset sekarang. */
fun isReusableUpdatePart(meta: String?, asset: UpdateAsset): Boolean =
    meta != null && meta.trim() == updatePartIdentity(asset)

/** Nama file di folder updates yang bukan milik asset sekarang = sisa basi, buang. */
fun isStaleUpdateFile(fileName: String, asset: UpdateAsset): Boolean =
    fileName != asset.name && fileName != asset.name + ".part" &&
        fileName != asset.name + ".part.meta"

enum class CertVerdict { MATCH, MISMATCH, UNKNOWN }

/**
 * Bandingkan himpunan hash penandatangan archive vs terpasang.
 * Irisan tidak kosong = cocok (termasuk riwayat rotasi kunci).
 * Kosong di sisi mana pun = UNKNOWN, BUKAN vonis beda: sebagian
 * perangkat mengembalikan signingInfo kosong untuk archive.
 */
fun certVerdict(archiveCerts: Set<String>, installedCerts: Set<String>): CertVerdict = when {
    archiveCerts.isEmpty() || installedCerts.isEmpty() -> CertVerdict.UNKNOWN
    archiveCerts.intersect(installedCerts).isNotEmpty() -> CertVerdict.MATCH
    else -> CertVerdict.MISMATCH
}

enum class VerifyProblem {
    SIZE, DIGEST, UNREADABLE, WRONG_PACKAGE, NOT_NEWER,
    CERT_MISMATCH, CERT_UNKNOWN, INSTALLED_UNREADABLE,
}

/** Masalah yang layak dicoba ulang sekali dengan unduhan segar dari nol. */
fun shouldRedownloadFresh(problem: VerifyProblem): Boolean = when (problem) {
    VerifyProblem.SIZE, VerifyProblem.DIGEST,
    VerifyProblem.UNREADABLE, VerifyProblem.CERT_UNKNOWN -> true
    else -> false
}

/** Parse header Content-Range "bytes start-end/total"; null bila tidak terbaca. */
fun parseContentRangeStart(header: String?): Long? {
    if (header == null) return null
    val m = Regex("""bytes\s+(\d+)-\d+/(?:\d+|\*)""").find(header.trim()) ?: return null
    return m.groupValues[1].toLongOrNull()
}

// === PROBE-EXTRACT-END ===

// ---------------------------------------------------------------------------

object UpdateManager {

    /**
     * Teks error updater per bahasa: pesan yang dibuat updater sendiri
     * sudah t()/tf(); error jaringan mentah dipetakan localizedError.
     */
    private fun updateErrorText(error: Throwable, fallbackKey: String): String =
        if (error is java.io.IOException) localizedError(error, fallbackKey)
        else error.message ?: t(fallbackKey)
    // Daftar rilis, BUKAN releases/latest: rilis terbaru repo bisa
    // rilis desktop (tag desktop-v*) tanpa APK. 20 cukup untuk
    // melewati beberapa rilis desktop berturut-turut.
    private const val RELEASES_URL =
        "https://api.github.com/repos/iluser/WaveList/releases?per_page=20"
    private const val CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000
    private const val SNOOZE_MS = 3L * 24 * 60 * 60 * 1000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appContext: Context? = null
    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    @Volatile private var cancelDownload = false

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    /** Info rilis terbaru yang diketahui (dari cache/cek terakhir). */
    var latestKnown by mutableStateOf<UpdateInfo?>(null)
        private set

    var autoCheck by mutableStateOf(true)
        private set

    /** Banner Beranda boleh tampil (ada versi baru, tidak di-snooze/skip). */
    var bannerVisible by mutableStateOf(false)
        private set

    val updateAvailable: Boolean
        get() = latestKnown?.let { isNewer(it) } == true

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("wavelist_updater", Context.MODE_PRIVATE)

    fun currentVersionName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
    }.getOrNull() ?: "?"

    private fun currentSemver(ctx: Context): List<Int> =
        parseSemver(currentVersionName(ctx)) ?: listOf(0, 0, 0)

    private fun isNewer(info: UpdateInfo): Boolean {
        val ctx = appContext ?: return false
        return compareSemver(info.version, currentSemver(ctx)) > 0
    }

    fun init(context: Context) {
        if (appContext != null) return
        val ctx = context.applicationContext
        appContext = ctx
        val p = prefs(ctx)
        autoCheck = p.getBoolean(KEY_AUTO_CHECK, true)
        latestKnown = loadCached(ctx)
        refreshDerivedState()
        val lastCheck = p.getLong(KEY_LAST_CHECK, 0L)
        if (autoCheck && System.currentTimeMillis() - lastCheck >= CHECK_INTERVAL_MS) {
            check(manual = false)
        }
    }

    /**
     * Hapus semua data (Pengaturan): hentikan cek/unduh pembaruan
     * dan kembalikan keadaan ke seperti baru. File APK + prefs
     * dihapus pemanggil (wipeAppDataFiles); hasil cek yang datang
     * terlambat sesudah ini hanya menulis cache rilis kecil lagi,
     * sama seperti cek pertama aplikasi baru.
     */
    fun resetForWipe() {
        cancelDownload = true
        checkJob?.cancel()
        downloadJob?.cancel()
        state = UpdateState.Idle
        latestKnown = null
        autoCheck = true
        bannerVisible = false
    }

    fun updateAutoCheck(value: Boolean) {
        autoCheck = value
        appContext?.let { prefs(it).edit().putBoolean(KEY_AUTO_CHECK, value).apply() }
        if (value) check(manual = false, force = false)
    }

    private fun refreshDerivedState() {
        val ctx = appContext ?: return
        val info = latestKnown
        val newer = info != null && isNewer(info)
        if (state !is UpdateState.Downloading && state !is UpdateState.Downloaded) {
            state = when {
                newer -> UpdateState.Available(info!!)
                info != null -> UpdateState.UpToDate
                else -> UpdateState.Idle
            }
        }
        bannerVisible = newer && info != null && !isSuppressed(ctx, info)
    }

    private fun isSuppressed(ctx: Context, info: UpdateInfo): Boolean {
        val p = prefs(ctx)
        if (p.getString(KEY_SKIPPED_TAG, null) == info.tag) return true
        val snoozedTag = p.getString(KEY_SNOOZED_TAG, null)
        val snoozeUntil = p.getLong(KEY_SNOOZE_UNTIL, 0L)
        // Snooze hanya untuk versi itu; versi lebih baru lagi tetap tampil.
        return snoozedTag == info.tag && System.currentTimeMillis() < snoozeUntil
    }

    /** t("Nanti"): sembunyikan banner versi ini, ingatkan lagi maks 3 hari. */
    fun snooze() {
        val ctx = appContext ?: return
        val info = latestKnown ?: return
        prefs(ctx).edit()
            .putString(KEY_SNOOZED_TAG, info.tag)
            .putLong(KEY_SNOOZE_UNTIL, System.currentTimeMillis() + SNOOZE_MS)
            .apply()
        bannerVisible = false
    }

    /** t("Lewati versi ini"): banner tidak tampil lagi untuk versi itu. */
    fun skipVersion() {
        val ctx = appContext ?: return
        val info = latestKnown ?: return
        prefs(ctx).edit().putString(KEY_SKIPPED_TAG, info.tag).apply()
        bannerVisible = false
    }

    fun check(manual: Boolean, force: Boolean = manual) {
        val ctx = appContext ?: return
        if (checkJob?.isActive == true) return
        if (!force) {
            val lastCheck = prefs(ctx).getLong(KEY_LAST_CHECK, 0L)
            if (System.currentTimeMillis() - lastCheck < CHECK_INTERVAL_MS) return
        }
        if (state !is UpdateState.Downloading && state !is UpdateState.Downloaded) {
            state = UpdateState.Checking
        }
        checkJob = scope.launch {
            val result = withContext(Dispatchers.IO) { fetchLatest(ctx) }
            result.onSuccess { fetched ->
                if (fetched != null) {
                    latestKnown = fetched
                    saveCached(ctx, fetched)
                }
                prefs(ctx).edit()
                    .putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
                if (manual) {
                    // Cek manual = pengguna memang ingin tahu: cabut
                    // snooze/skip untuk versi yang ditemukan.
                    prefs(ctx).edit()
                        .remove(KEY_SNOOZED_TAG).remove(KEY_SNOOZE_UNTIL)
                        .remove(KEY_SKIPPED_TAG).apply()
                }
                refreshDerivedState()
            }.onFailure { error ->
                // Gagal cek otomatis tidak mengganggu; cache lama tetap
                // dipakai. Cek manual menampilkan alasannya.
                if (manual) {
                    state = UpdateState.Failed(
                        updateErrorText(error, "Gagal memeriksa pembaruan."),
                        latestKnown?.takeIf { isNewer(it) },
                    )
                } else {
                    refreshDerivedState()
                }
            }
        }
    }

    /**
     * Ambil daftar rilis lalu pilih pembaruan Android tertinggi.
     * null = 304 Not Modified (cache masih berlaku).
     */
    private fun fetchLatest(ctx: Context): Result<UpdateInfo?> = runCatching {
        val conn = (URL(RELEASES_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "WaveList/${currentVersionName(ctx)} (Android)")
            prefs(ctx).getString(KEY_ETAG, null)?.let {
                setRequestProperty("If-None-Match", it)
            }
        }
        try {
            when (conn.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> null
                HttpURLConnection.HTTP_OK -> {
                    conn.getHeaderField("ETag")?.let { etag ->
                        prefs(ctx).edit().putString(KEY_ETAG, etag).apply()
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    parseReleaseList(body)
                        ?: throw IllegalStateException(
                            t("Belum ada pembaruan Android yang tersedia untuk perangkat ini.")
                        )
                }
                403, 429 -> throw IllegalStateException(
                    t("Terlalu banyak permintaan pemeriksaan saat ini. Coba lagi beberapa saat lagi.")
                )
                else -> throw IllegalStateException(
                    t("Pemeriksaan pembaruan belum berhasil. Periksa koneksi, lalu coba lagi.")
                )
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Parse jawaban `GET /releases?per_page=20` (array JSON) dan pilih
     * rilis Android tertinggi yang punya APK cocok. Rilis desktop,
     * draft, prerelease, dan rilis tanpa APK dilewati oleh
     * [parseReleaseInfo]/[selectAndroidUpdate].
     */
    private fun parseReleaseList(jsonText: String): UpdateInfo? {
        val releases = JSONArray(jsonText)
        val candidates = mutableListOf<UpdateInfo>()
        for (i in 0 until releases.length()) {
            val root = releases.optJSONObject(i) ?: continue
            parseRelease(root)?.let { candidates += it }
        }
        return selectAndroidUpdate(candidates)
    }

    private fun parseRelease(root: JSONObject): UpdateInfo? {
        val assets = mutableListOf<UpdateAsset>()
        val arr = root.optJSONArray("assets")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                assets += UpdateAsset(
                    name = a.optString("name"),
                    url = a.optString("browser_download_url"),
                    sizeBytes = a.optLong("size", 0L),
                    digest = a.optString("digest").ifBlank { null },
                )
            }
        }
        // Penyaringan draft/prerelease/tag/URL resmi/APK ada di
        // parseReleaseInfo (murni, teruji probe).
        return parseReleaseInfo(
            tag = root.optString("tag_name"),
            draft = root.optBoolean("draft"),
            prerelease = root.optBoolean("prerelease"),
            title = root.optString("name"),
            body = root.optString("body"),
            htmlUrl = root.optString("html_url"),
            assets = assets,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
        )
    }

    // --- Unduh + pasang ------------------------------------------------------

    fun downloadAndInstall() {
        val ctx = appContext ?: return
        val info = latestKnown?.takeIf { isNewer(it) } ?: return
        val asset = info.asset
        if (asset == null) {
            state = UpdateState.Failed(
                tf("Pembaruan %s belum tersedia untuk perangkat ini.", info.tag), info,
            )
            return
        }
        if (downloadJob?.isActive == true) return
        cancelDownload = false
        state = UpdateState.Downloading(info, 0L, asset.sizeBytes)
        downloadJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                downloadApk(ctx, info, asset) { downloaded, total ->
                    scope.launch {
                        if (state is UpdateState.Downloading) {
                            state = UpdateState.Downloading(info, downloaded, total)
                        }
                    }
                }
            }
            result.onSuccess { file ->
                // Sesudah hapus-semua-data latestKnown kosong: jangan
                // pasang APK dari unduhan sebelum penghapusan.
                if (latestKnown == null) return@onSuccess
                state = UpdateState.Downloaded(info, file)
                install(ctx, file)
            }.onFailure { error ->
                if (latestKnown == null) return@onFailure
                state = if (cancelDownload) {
                    UpdateState.Available(info)
                } else {
                    UpdateState.Failed(
                        updateErrorText(error, "Unduhan pembaruan gagal."), info,
                    )
                }
            }
        }
    }

    fun cancelDownload() {
        cancelDownload = true
        downloadJob?.cancel()
    }

    private fun updateDir(ctx: Context): File =
        File(ctx.filesDir, "updates").apply { mkdirs() }

    private fun downloadApk(
        ctx: Context,
        info: UpdateInfo,
        asset: UpdateAsset,
        onProgress: (Long, Long) -> Unit,
    ): Result<File> = runCatching {
        val dir = updateDir(ctx)
        // Buang sisa unduhan versi/asset lain: tidak pernah di-resume silang.
        dir.listFiles()?.forEach { f ->
            if (f.isFile && isStaleUpdateFile(f.name, asset)) f.delete()
        }
        val finalFile = File(dir, asset.name)
        val part = File(dir, asset.name + ".part")
        val meta = File(dir, asset.name + ".part.meta")

        // File final dari unduhan sebelumnya yang masih valid: pakai lagi.
        if (finalFile.exists() && finalFile.length() == asset.sizeBytes) {
            if (verifyApk(ctx, finalFile, asset) == null) {
                onProgress(asset.sizeBytes, asset.sizeBytes)
                return@runCatching finalFile
            }
            finalFile.delete()
        }

        // Maksimal dua percobaan: bila hasil verifikasi menunjukkan file
        // rusak/tidak terbaca, buang semuanya dan unduh segar sekali.
        var lastProblem: VerifyProblem? = null
        for (attempt in 0..1) {
            fetchApkPart(ctx, asset, part, meta, fresh = attempt > 0, onProgress)
            onProgress(part.length(), asset.sizeBytes)
            if (part.length() != asset.sizeBytes) {
                throw IllegalStateException(
                    t("Unduhan pembaruan belum selesai. Ketuk Coba lagi untuk melanjutkan.")
                )
            }
            if (!part.renameTo(finalFile)) {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            }
            meta.delete()
            val problem = verifyApk(ctx, finalFile, asset)
            if (problem == null) return@runCatching finalFile
            lastProblem = problem
            finalFile.delete()
            if (attempt == 0 && shouldRedownloadFresh(problem)) continue
            break
        }
        throw IllegalStateException(verifyProblemText(lastProblem!!))
    }

    /** Unduh/resume .part yang terikat identitas asset (nama+ukuran+digest+URL). */
    private fun fetchApkPart(
        ctx: Context,
        asset: UpdateAsset,
        part: File,
        meta: File,
        fresh: Boolean,
        onProgress: (Long, Long) -> Unit,
    ) {
        if (fresh) {
            part.delete()
            meta.delete()
        }
        var downloaded = if (part.exists()) part.length() else 0L
        val savedMeta = runCatching { meta.readText() }.getOrNull()
        if (downloaded > 0 && !isReusableUpdatePart(savedMeta, asset)) {
            // .part tanpa identitas cocok = sisa asset/versi lain, jangan sambung.
            part.delete()
            downloaded = 0L
        }
        if (downloaded > asset.sizeBytes) {
            part.delete()
            downloaded = 0L
        }
        runCatching { meta.writeText(updatePartIdentity(asset)) }
        if (downloaded >= asset.sizeBytes) return
        val conn = (URL(asset.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "WaveList/${currentVersionName(ctx)} (Android)")
            if (downloaded > 0) setRequestProperty("Range", "bytes=$downloaded-")
        }
        try {
            when (conn.responseCode) {
                HttpURLConnection.HTTP_OK -> downloaded = 0L // server abaikan Range
                HttpURLConnection.HTTP_PARTIAL -> {
                    val start = parseContentRangeStart(conn.getHeaderField("Content-Range"))
                    if (start != null && start != downloaded) {
                        // Sambungan tidak sejajar: mulai dari nol, jangan jahit.
                        conn.disconnect()
                        part.delete()
                        meta.delete()
                        fetchApkPart(ctx, asset, part, meta, fresh = true, onProgress)
                        return
                    }
                }
                else -> throw IllegalStateException(
                    t("Unduhan pembaruan belum berhasil. Periksa koneksi, lalu coba lagi.")
                )
            }
            onProgress(downloaded, asset.sizeBytes)
            conn.inputStream.use { input ->
                FileOutputStream(part, downloaded > 0).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        if (cancelDownload) {
                            throw IllegalStateException(t("Unduhan dibatalkan."))
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        val room = asset.sizeBytes - downloaded
                        if (room <= 0) break
                        val write = minOf(read.toLong(), room).toInt()
                        output.write(buffer, 0, write)
                        downloaded += write
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 200) {
                            lastReport = now
                            onProgress(downloaded, asset.sizeBytes)
                        }
                    }
                    output.flush()
                    runCatching { output.fd.sync() }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Pesan manusiawi per sebab verifikasi, tanpa jargon. */
    private fun verifyProblemText(problem: VerifyProblem): String = when (problem) {
        VerifyProblem.SIZE, VerifyProblem.DIGEST, VerifyProblem.UNREADABLE ->
            t("File pembaruan rusak saat diunduh, jadi tidak dipasang. Ketuk Coba lagi untuk mengunduh ulang dari awal.")
        VerifyProblem.WRONG_PACKAGE ->
            t("File pembaruan bukan WaveList, jadi tidak dipasang. Unduh hanya dari halaman resmi WaveList.")
        VerifyProblem.NOT_NEWER ->
            t("File pembaruan bukan versi yang lebih baru dari yang terpasang, jadi tidak dipasang.")
        VerifyProblem.CERT_MISMATCH ->
            t("WaveList yang terpasang berasal dari sumber berbeda, jadi pembaruan resmi tidak bisa menimpanya. Cadangkan data di Pengaturan, hapus aplikasi ini, lalu pasang WaveList dari halaman resmi.")
        VerifyProblem.CERT_UNKNOWN ->
            t("Keaslian file pembaruan belum bisa dipastikan di perangkat ini, jadi tidak dipasang. Pasang file pembaruan resmi secara manual dari halaman WaveList.")
        VerifyProblem.INSTALLED_UNREADABLE ->
            t("WaveList yang terpasang tidak bisa diperiksa, jadi pembaruan tidak dipasang. Coba lagi nanti.")
    }

    /**
     * Verifikasi APK unduhan. Return null bila lolos; selain itu sebab
     * spesifiknya: ukuran, digest GitHub, package, versi lebih baru,
     * dan penandatangan sama dengan aplikasi terpasang.
     */
    private fun verifyApk(ctx: Context, file: File, asset: UpdateAsset): VerifyProblem? {
        if (file.length() != asset.sizeBytes) return VerifyProblem.SIZE
        val expectedSha = asset.digest
            ?.removePrefix("sha256:")?.lowercase()?.takeIf { it.length == 64 }
        if (expectedSha != null && sha256Hex(file) != expectedSha) {
            return VerifyProblem.DIGEST
        }
        val pm = ctx.packageManager
        val archive = archivePackageInfo(pm, file) ?: return VerifyProblem.UNREADABLE
        if (archive.packageName != ctx.packageName) return VerifyProblem.WRONG_PACKAGE
        val installed = runCatching { installedPackageInfo(pm, ctx.packageName) }.getOrNull()
            ?: return VerifyProblem.INSTALLED_UNREADABLE
        if (versionCodeOf(archive) <= versionCodeOf(installed)) {
            return VerifyProblem.NOT_NEWER
        }
        return when (certVerdict(signingCertHashes(pm, archive, file), signingCertHashes(pm, installed, null))) {
            CertVerdict.MATCH -> null
            CertVerdict.MISMATCH -> VerifyProblem.CERT_MISMATCH
            CertVerdict.UNKNOWN -> VerifyProblem.CERT_UNKNOWN
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Suppress("DEPRECATION")
    private fun archivePackageInfo(pm: PackageManager, file: File): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
    }

    @Suppress("DEPRECATION")
    private fun installedPackageInfo(pm: PackageManager, packageName: String): PackageInfo {
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return pm.getPackageInfo(packageName, flags)
    }

    @Suppress("DEPRECATION")
    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else info.versionCode.toLong()

    /**
     * Himpunan hash penandatangan dari SEMUA jalur yang tersedia:
     * apkContentsSigners + signingCertificateHistory (rotasi kunci),
     * dan bila kosong, baca ulang dengan GET_SIGNATURES lama — sebagian
     * perangkat mengembalikan signingInfo kosong untuk file archive,
     * dan kosong tidak boleh langsung divonis beda.
     */
    @Suppress("DEPRECATION")
    private fun signingCertHashes(
        pm: PackageManager,
        info: PackageInfo,
        archiveFile: File?,
    ): Set<String> {
        val certs = mutableListOf<ByteArray>()
        if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.let { si ->
                si.apkContentsSigners?.forEach { certs += it.toByteArray() }
                runCatching { si.signingCertificateHistory }
                    .getOrNull()?.forEach { certs += it.toByteArray() }
            }
        }
        info.signatures?.forEach { certs += it.toByteArray() }
        if (certs.isEmpty()) {
            val legacy = runCatching {
                if (archiveFile != null) {
                    pm.getPackageArchiveInfo(
                        archiveFile.absolutePath, PackageManager.GET_SIGNATURES,
                    )
                } else {
                    pm.getPackageInfo(info.packageName, PackageManager.GET_SIGNATURES)
                }
            }.getOrNull()
            legacy?.signatures?.forEach { certs += it.toByteArray() }
        }
        return certs.map { bytes ->
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    /** True bila WaveList sudah diizinkan memasang APK (API 26+). */
    fun canInstallPackages(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** Buka pengaturan "izinkan instal dari aplikasi ini" (API 26+). */
    fun openInstallPermissionSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${ctx.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }
    }

    /**
     * Buka installer sistem untuk APK yang sudah terverifikasi.
     * Pengguna tetap menekan "Pasang" di dialog sistem.
     */
    fun install(ctx: Context, file: File) {
        if (!canInstallPackages(ctx)) {
            // UI menampilkan tombol izin; jangan lompat sendiri supaya
            // pengguna paham kenapa diarahkan ke Pengaturan.
            return
        }
        val uri = FileProvider.getUriForFile(
            ctx, "${ctx.packageName}.fileprovider", file,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { ctx.startActivity(intent) }.onFailure {
            state = UpdateState.Failed(
                tf("Pemasang sistem tidak bisa dibuka: %s", localizedError(it, "Pemasang sistem tidak bisa dibuka.")), latestKnown,
            )
        }
    }

    /** Tombol "Pasang sekarang" sesudah unduhan selesai / izin diberikan. */
    fun installDownloaded() {
        val ctx = appContext ?: return
        val downloaded = state as? UpdateState.Downloaded ?: return
        install(ctx, downloaded.file)
    }

    // --- Cache rilis terakhir -------------------------------------------------

    private fun saveCached(ctx: Context, info: UpdateInfo) {
        val asset = info.asset
        prefs(ctx).edit()
            .putString(KEY_CACHE_TAG, info.tag)
            .putString(KEY_CACHE_TITLE, info.title)
            .putString(KEY_CACHE_WHATS_NEW, info.whatsNew)
            .putString(KEY_CACHE_HTML_URL, info.htmlUrl)
            .putString(KEY_CACHE_ASSET_NAME, asset?.name)
            .putString(KEY_CACHE_ASSET_URL, asset?.url)
            .putLong(KEY_CACHE_ASSET_SIZE, asset?.sizeBytes ?: 0L)
            .putString(KEY_CACHE_ASSET_DIGEST, asset?.digest)
            .apply()
    }

    private fun loadCached(ctx: Context): UpdateInfo? {
        val p = prefs(ctx)
        val tag = p.getString(KEY_CACHE_TAG, null) ?: return null
        val version = parseSemver(tag) ?: return null
        val assetName = p.getString(KEY_CACHE_ASSET_NAME, null)
        val assetUrl = p.getString(KEY_CACHE_ASSET_URL, null)
        return UpdateInfo(
            tag = tag,
            version = version,
            title = p.getString(KEY_CACHE_TITLE, null) ?: "WaveList $tag",
            whatsNew = p.getString(KEY_CACHE_WHATS_NEW, null) ?: "",
            htmlUrl = p.getString(KEY_CACHE_HTML_URL, null) ?: "",
            asset = if (assetName != null && assetUrl != null) {
                UpdateAsset(
                    name = assetName,
                    url = assetUrl,
                    sizeBytes = p.getLong(KEY_CACHE_ASSET_SIZE, 0L),
                    digest = p.getString(KEY_CACHE_ASSET_DIGEST, null),
                )
            } else null,
        )
    }

    private const val KEY_AUTO_CHECK = "auto_check"
    private const val KEY_LAST_CHECK = "last_check_ms"
    // Kunci baru sejak endpoint pindah ke daftar rilis: ETag lama
    // milik releases/latest tidak berlaku untuk URL ini.
    private const val KEY_ETAG = "etag_releases_list"
    private const val KEY_SNOOZED_TAG = "snoozed_tag"
    private const val KEY_SNOOZE_UNTIL = "snooze_until_ms"
    private const val KEY_SKIPPED_TAG = "skipped_tag"
    private const val KEY_CACHE_TAG = "cache_tag"
    private const val KEY_CACHE_TITLE = "cache_title"
    private const val KEY_CACHE_WHATS_NEW = "cache_whats_new"
    private const val KEY_CACHE_HTML_URL = "cache_html_url"
    private const val KEY_CACHE_ASSET_NAME = "cache_asset_name"
    private const val KEY_CACHE_ASSET_URL = "cache_asset_url"
    private const val KEY_CACHE_ASSET_SIZE = "cache_asset_size"
    private const val KEY_CACHE_ASSET_DIGEST = "cache_asset_digest"
}
