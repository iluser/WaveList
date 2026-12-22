package com.ilwanlabs.wavelist

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.Coil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Penyimpanan & data (Tahap C): ukuran unduhan/cache/total data di
 * Pengaturan, hapus cache, dan hapus semua data aplikasi.
 *
 * Batasnya tegas:
 * - Unduhan = file audio offline (filesDir/downloads) + lirik
 *   permanen miliknya (filesDir/download-lyrics).
 * - Cache = yang aman dibuat lagi: cacheDir + externalCacheDir
 *   (sampul Coil, metadata pencarian, file bagikan sementara) +
 *   cache lirik LRU. Terjemahan lirik TIDAK ikut: itu simpanan
 *   permanen per lagu (kuota penyedia terbatas), bukan cache.
 * - Total = semua data aplikasi di HP ini (files, cache, external
 *   app dir, shared_prefs), jadi unduhan + cache adalah bagian
 *   dari total, bukan tambahan di luarnya.
 */
data class StorageSizes(
    val downloadsBytes: Long,
    val cacheBytes: Long,
    val totalBytes: Long,
)

private fun dirSize(file: File?): Long {
    if (file == null || !file.exists()) return 0L
    if (file.isFile) return file.length()
    return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
}

private fun deleteChildren(dir: File?) {
    dir?.listFiles()?.forEach { it.deleteRecursively() }
}

private fun cacheSizeBytes(context: Context): Long =
    dirSize(context.cacheDir) +
        dirSize(context.externalCacheDir) +
        dirSize(File(context.filesDir, "lyrics-cache.json")) +
        dirSize(File(context.filesDir, "lyrics-cache.json.tmp"))

/** Hitung ukuran penyimpanan; panggil dari Dispatchers.IO. */
fun computeStorageSizes(context: Context): StorageSizes {
    val downloads = dirSize(File(context.filesDir, "downloads")) +
        dirSize(File(context.filesDir, "download-lyrics"))
    val sharedPrefs = File(context.dataDir, "shared_prefs")
    val total = dirSize(context.filesDir) +
        dirSize(context.cacheDir) +
        dirSize(context.externalCacheDir) +
        dirSize(context.getExternalFilesDir(null)) +
        dirSize(context.noBackupFilesDir) +
        dirSize(sharedPrefs)
    return StorageSizes(
        downloadsBytes = downloads,
        cacheBytes = cacheSizeBytes(context),
        totalBytes = total,
    )
}

/**
 * Hapus file cache saja (memori cache metadata/lirik dibersihkan
 * pemanggil lewat clear() masing-masing, supaya tidak ditulis lagi
 * dari memori). Mengembalikan perkiraan byte yang dibebaskan.
 * Panggil dari Dispatchers.IO.
 */
fun clearCacheFiles(context: Context): Long {
    val before = cacheSizeBytes(context)
    runCatching { Coil.imageLoader(context).memoryCache?.clear() }
    runCatching { Coil.imageLoader(context).diskCache?.clear() }
    deleteChildren(context.cacheDir)
    deleteChildren(context.externalCacheDir)
    File(context.filesDir, "lyrics-cache.json").delete()
    File(context.filesDir, "lyrics-cache.json.tmp").delete()
    return (before - cacheSizeBytes(context)).coerceAtLeast(0L)
}

/**
 * Hapus SEMUA file data aplikasi: playlist, riwayat, unduhan,
 * cache, file pembaruan, dan shared_prefs. Pemanggil WAJIB
 * menghentikan pemutaran + mesin unduhan dan mereset keadaan di
 * memori dulu/sesudahnya (lihat wipeAllAppData di MainActivity),
 * kalau tidak data lama ditulis lagi dari memori.
 *
 * SharedPreferences dibersihkan lewat edit().clear().commit()
 * SEBELUM file-nya dihapus: objek prefs yang masih hidup di proses
 * memegang nilai lama di memori dan akan menghidupkan file-nya
 * lagi pada tulisan berikutnya bila hanya file yang dihapus.
 * Panggil dari Dispatchers.IO.
 */
fun wipeAppDataFiles(context: Context) {
    for (name in listOf("wavelist_settings", "wavelist_updater", "wavelist_widget")) {
        runCatching {
            context.getSharedPreferences(name, Context.MODE_PRIVATE)
                .edit().clear().commit()
        }
    }
    runCatching { Coil.imageLoader(context).memoryCache?.clear() }
    runCatching { Coil.imageLoader(context).diskCache?.clear() }
    deleteChildren(context.filesDir)
    deleteChildren(context.cacheDir)
    deleteChildren(context.externalCacheDir)
    deleteChildren(context.getExternalFilesDir(null))
    deleteChildren(context.noBackupFilesDir)
    deleteChildren(File(context.dataDir, "shared_prefs"))
    deleteChildren(File(context.dataDir, "databases"))
}

/**
 * Bagian Penyimpanan & data di Pengaturan. [onClearCache] dan
 * [onWipeAllData] dijalankan pemanggil (yang memegang keadaan UI
 * dan pemutar); bagian ini hanya menampilkan ukuran, konfirmasi,
 * dan menyegarkan angka sesudahnya.
 */
@Composable
fun StorageSettingsSection(
    onClearCache: suspend () -> Unit,
    onWipeAllData: suspend () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sizes by remember { mutableStateOf<StorageSizes?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var showWipeConfirm by remember { mutableStateOf(false) }
    // Jumlah lagu terunduh dari mesin unduhan (keadaan hidup UI).
    val downloadCount = DownloadEngine.records.size

    LaunchedEffect(refreshKey, downloadCount) {
        sizes = withContext(Dispatchers.IO) { computeStorageSizes(context) }
    }

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: Exception) {
                Toast.makeText(
                    context,
                    localizedError(e, "Menghapus gagal. Coba lagi."),
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                busy = false
                refreshKey++
            }
        }
    }

    SettingsHeader(
        t("Penyimpanan & data"),
        t("Ukuran unduhan, cache, dan semua data WaveList di HP ini"),
    )
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        StorageSizeRow(
            t("Unduhan"),
            sizes?.downloadsBytes,
            if (downloadCount > 0) {
                tf("%d lagu terunduh untuk didengar tanpa internet.", downloadCount)
            } else {
                t("Belum ada lagu terunduh.")
            },
        )
        StorageSizeRow(
            t("Cache aplikasi"),
            sizes?.cacheBytes,
            t("Gambar sampul, hasil pencarian, dan lirik sementara. Menghapus cache tidak menghapus playlist, riwayat, atau unduhan."),
        )
        StorageSizeRow(
            t("Total data aplikasi"),
            sizes?.totalBytes,
            t("Semua data WaveList di HP ini, termasuk unduhan dan cache di atas."),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { runAction(onClearCache) },
                enabled = !busy,
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp), strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(t("Hapus cache"))
            }
            Button(
                onClick = { showWipeConfirm = true },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text(t("Hapus semua data aplikasi")) }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text(t("Hapus semua data aplikasi?")) },
            text = {
                Text(
                    t("Playlist (termasuk Lagu Disukai), riwayat putar, unduhan, lagu/artis disembunyikan, statistik, dan semua pengaturan akan hilang permanen dari HP ini. Musik yang sedang diputar dan unduhan yang berjalan akan dihentikan dulu.\n\nCadangan yang sudah kamu simpan di luar aplikasi tidak ikut hilang. Tindakan ini tidak bisa dibatalkan."),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWipeConfirm = false
                        runAction(onWipeAllData)
                    },
                ) {
                    Text(
                        t("Hapus semua data"),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) {
                    Text(t("Batal"))
                }
            },
        )
    }
}

@Composable
private fun StorageSizeRow(label: String, bytes: Long?, description: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Bold)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            bytes?.let { fmtBytes(it) } ?: t("Menghitung ukuran…"),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

