package com.ilwanlabs.wavelist

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Bagikan aplikasi (0.8.0): kirim APK WaveList yang sedang terpasang ke
 * HP lain lewat share sheet sistem (Quick Share, Bluetooth, WhatsApp,
 * dll) — tanpa internet, cocok untuk berbagi di lapangan.
 *
 * WaveList dirilis sebagai split per-ABI, tapi tiap APK hasil split
 * adalah APK utuh untuk arsitektur itu (bukan app bundle), jadi base
 * APK terpasang (applicationInfo.sourceDir) cukup dibagikan apa adanya.
 * Bila suatu saat ada split tambahan (splitSourceDirs), UI menampilkan
 * catatan jujur bahwa penerima mungkin perlu rilis resmi.
 */

data class ApkShareInfo(
    val versionName: String,
    val sizeBytes: Long,
    val hasSplits: Boolean,
)

const val WAVELIST_RELEASES_URL =
    "https://github.com/iluser/WaveList/releases/latest"

/** Info APK terpasang untuk ditampilkan sebelum pengguna mengirim. */
fun installedApkInfo(context: Context): ApkShareInfo {
    val info = context.applicationInfo
    val source = File(info.sourceDir)
    val versionName = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "?"
    return ApkShareInfo(
        versionName = versionName,
        sizeBytes = if (source.exists()) source.length() else 0L,
        hasSplits = !info.splitSourceDirs.isNullOrEmpty(),
    )
}

/**
 * Salin base APK terpasang ke cacheDir/shared/WaveList-v<versi>.apk
 * (blocking — panggil dari Dispatchers.IO). Tulis atomik .part -> rename;
 * file tujuan yang sudah ada dengan ukuran sama dipakai ulang. APK versi
 * lama di folder shared dibersihkan supaya cache tidak menumpuk.
 */
fun prepareApkShareFile(context: Context): File {
    val source = File(context.applicationInfo.sourceDir)
    if (!source.exists() || source.length() <= 0L) {
        throw IllegalStateException(t("File aplikasi (APK) terpasang tidak ditemukan"))
    }
    val version = installedApkInfo(context).versionName
        .replace(Regex("[^A-Za-z0-9._-]"), "-")
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val dest = File(dir, "WaveList-v$version.apk")
    if (dest.exists() && dest.length() == source.length()) return dest

    val part = File(dir, dest.name + ".part")
    try {
        source.inputStream().use { input ->
            part.outputStream().use { output -> input.copyTo(output) }
        }
        if (part.length() != source.length()) {
            throw IllegalStateException(t("Salinan file aplikasi (APK) tidak utuh"))
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
    } catch (e: Exception) {
        part.delete()
        throw e
    }
    // Bersihkan APK versi lama hasil bagikan sebelumnya.
    dir.listFiles()?.forEach { other ->
        if (other != dest && other.name.startsWith("WaveList-v") &&
            other.name.endsWith(".apk")
        ) {
            other.delete()
        }
    }
    return dest
}

/** Buka share sheet sistem untuk file APK yang sudah disiapkan. */
fun shareApkFile(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/vnd.android.package-archive"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "WaveList")
        putExtra(
            Intent.EXTRA_TEXT,
            t("WaveList — pemutar musik ringan tanpa iklan. Pasang file aplikasi (APK) ini, atau ambil rilis resmi di ") +
                WAVELIST_RELEASES_URL,
        )
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, t("Bagikan WaveList")))
}
