package com.ilwanlabs.wavelist

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar

/**
 * Statistik dengar (0.7.0) dari riwayat putar lokal.
 *
 * Kejujuran data: riwayat hanya mencatat lagu yang benar-benar mulai
 * bunyi di WaveList (maks 200 lagu terakhir), dan waktu tiap putaran
 * baru dicatat sejak 0.7.0. Putaran lama hanya punya total hitungan +
 * waktu terakhir, jadi angka minggu/bulan untuk data lama adalah
 * perkiraan. Total menit = durasi lagu × jumlah putar (perkiraan,
 * menganggap lagu didengar sampai habis).
 */

enum class StatsPeriod(val label: String, val days: Long) {
    WEEK("Minggu ini", 7),
    MONTH("Bulan ini", 30),
    ALL("Semua", 0),
}

data class SongStat(val entry: HistoryEntry, val plays: Int) {
    val minutes: Long get() = entry.song.durationSeconds.toLong() * plays / 60
}

data class ArtistStat(val artist: String, val plays: Int, val minutes: Long)

data class ListeningStats(
    val totalPlays: Int,
    val totalMinutes: Long,
    val topSongs: List<SongStat>,
    val topArtists: List<ArtistStat>,
    /** Putaran per jam (0..23). */
    val hourCounts: List<Int>,
    val favoriteHour: Int?,
    val hasLegacyOnly: Boolean,
)

fun playsInPeriod(entry: HistoryEntry, period: StatsPeriod, now: Long): Int {
    if (period == StatsPeriod.ALL) return entry.playCount
    val since = now - period.days * 24 * 60 * 60 * 1000
    return if (entry.playTimestamps.isNotEmpty()) {
        entry.playTimestamps.count { it >= since }
    } else if (entry.lastPlayedAt >= since) {
        // Data lama tanpa timestamp per putaran: seluruh hitungan
        // diatribusikan ke waktu terakhir diputar (perkiraan).
        entry.playCount
    } else {
        0
    }
}

fun computeStats(
    history: List<HistoryEntry>,
    period: StatsPeriod,
    now: Long = System.currentTimeMillis(),
): ListeningStats {
    val songStats = history
        .map { SongStat(it, playsInPeriod(it, period, now)) }
        .filter { it.plays > 0 }
        .sortedWith(
            compareByDescending<SongStat> { it.plays }
                .thenByDescending { it.entry.lastPlayedAt }
        )
    val totalPlays = songStats.sumOf { it.plays }
    val totalMinutes = songStats.sumOf {
        it.entry.song.durationSeconds.toLong() * it.plays
    } / 60
    val byArtist = mutableMapOf<String, Pair<Int, Long>>()
    for (s in songStats) {
        val artist = s.entry.song.artist.substringBefore(",").trim()
            .ifBlank { "Artis tidak diketahui" }
        val (plays, seconds) = byArtist[artist] ?: (0 to 0L)
        byArtist[artist] = (plays + s.plays) to
            (seconds + s.entry.song.durationSeconds.toLong() * s.plays)
    }
    val topArtists = byArtist.entries
        .map { ArtistStat(it.key, it.value.first, it.value.second / 60) }
        .sortedByDescending { it.plays }
        .take(10)

    val since = if (period == StatsPeriod.ALL) 0L
    else now - period.days * 24 * 60 * 60 * 1000
    val hourCounts = MutableList(24) { 0 }
    var anyTimestamp = false
    val cal = Calendar.getInstance()
    for (entry in history) {
        for (ts in entry.playTimestamps) {
            if (ts >= since) {
                cal.timeInMillis = ts
                hourCounts[cal.get(Calendar.HOUR_OF_DAY)]++
                anyTimestamp = true
            }
        }
    }
    if (!anyTimestamp) {
        // Belum ada timestamp per putaran: pakai jam terakhir diputar
        // tiap lagu sebagai pendekatan (disebutkan di UI).
        for (entry in history) {
            if (entry.lastPlayedAt >= since && entry.lastPlayedAt > 0) {
                cal.timeInMillis = entry.lastPlayedAt
                hourCounts[cal.get(Calendar.HOUR_OF_DAY)]++
            }
        }
    }
    val favoriteHour = hourCounts.indices
        .maxByOrNull { hourCounts[it] }
        ?.takeIf { hourCounts[it] > 0 }
    return ListeningStats(
        totalPlays = totalPlays,
        totalMinutes = totalMinutes,
        topSongs = songStats.take(10),
        topArtists = topArtists,
        hourCounts = hourCounts,
        favoriteHour = favoriteHour,
        hasLegacyOnly = history.isNotEmpty() &&
            history.all { it.playTimestamps.isEmpty() },
    )
}

fun fmtMinutes(minutes: Long): String = when {
    minutes < 60 -> "$minutes menit"
    minutes % 60 == 0L -> "${minutes / 60} jam"
    else -> "${minutes / 60} jam ${minutes % 60} menit"
}

/** Render kartu statistik jadi gambar lalu bagikan (share sheet). */
fun shareStatsCard(context: Context, stats: ListeningStats, period: StatsPeriod) {
    val width = 1080
    val height = 1350
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    canvas.drawColor(AndroidColor.rgb(12, 18, 16))
    val accent = AndroidColor.rgb(155, 225, 93)
    val white = AndroidColor.rgb(231, 240, 233)
    val muted = AndroidColor.rgb(169, 189, 176)
    fun paint(color: Int, size: Float, bold: Boolean = false) = Paint().apply {
        this.color = color
        textSize = size
        isAntiAlias = true
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    var y = 140f
    canvas.drawText("WaveList", 80f, y, paint(accent, 64f, bold = true))
    y += 80f
    canvas.drawText("Statistik dengar · ${period.label}", 80f, y, paint(white, 46f, bold = true))
    y += 110f
    canvas.drawText(fmtMinutes(stats.totalMinutes), 80f, y, paint(accent, 96f, bold = true))
    y += 64f
    canvas.drawText(
        "${stats.totalPlays} putaran tercatat" +
            (stats.favoriteHour?.let { " · jam favorit %02d.00".format(it) } ?: ""),
        80f, y, paint(muted, 40f),
    )
    y += 110f
    canvas.drawText("Lagu teratas", 80f, y, paint(white, 44f, bold = true))
    y += 70f
    for ((index, s) in stats.topSongs.take(5).withIndex()) {
        val title = s.entry.song.title.take(34)
        canvas.drawText("${index + 1}. $title", 80f, y, paint(white, 42f))
        y += 52f
        canvas.drawText(
            "    ${s.entry.song.artist.take(36)} · ${s.plays}×",
            80f, y, paint(muted, 36f),
        )
        y += 72f
    }
    if (stats.topArtists.isNotEmpty()) {
        y += 30f
        canvas.drawText("Artis teratas", 80f, y, paint(white, 44f, bold = true))
        y += 70f
        for ((index, a) in stats.topArtists.take(3).withIndex()) {
            canvas.drawText(
                "${index + 1}. ${a.artist.take(34)} · ${a.plays}×",
                80f, y, paint(white, 42f),
            )
            y += 64f
        }
    }
    canvas.drawText(
        "Dihitung dari riwayat putar di HP ini",
        80f, height - 80f, paint(muted, 34f),
    )
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, "wavelist-statistik.png")
    FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "Statistik dengar WaveList")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Bagikan statistik"))
}

@Composable
fun StatsScreen(
    history: List<HistoryEntry>,
    onClose: () -> Unit,
    onPlaySongs: (List<com.ilwanlabs.wavelist.core.Song>, Int, String) -> Unit,
) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    var period by remember { mutableStateOf(StatsPeriod.ALL) }
    val stats = remember(history, period) { computeStats(history, period) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            modifier = Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        GlyphIcon(Glyph.Back, Modifier.size(26.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Statistik dengar",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Dari riwayat putar di HP ini saja",
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                    if (stats.totalPlays > 0) {
                        Button(onClick = { shareStatsCard(context, stats, period) }) {
                            Text("Bagikan")
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (p in StatsPeriod.entries) {
                        if (p == period) {
                            Button(onClick = { period = p }) { Text(p.label) }
                        } else {
                            OutlinedButton(onClick = { period = p }) { Text(p.label) }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            if (history.isEmpty() || stats.totalPlays == 0) {
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            if (history.isEmpty()) "Belum ada riwayat putar"
                            else "Tidak ada putaran pada periode ini",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Statistik dihitung hanya dari lagu yang benar-benar " +
                                "diputar di WaveList dan masih ada di riwayat " +
                                "(maksimal 200 lagu terakhir). Putar beberapa lagu " +
                                "dulu, nanti angkanya muncul di sini.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = muted,
                        )
                    }
                }
            } else {
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            fmtMinutes(stats.totalMinutes),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                        )
                        Text(
                            "${stats.totalPlays} putaran · ${stats.topSongs.size} lagu teratas " +
                                "di bawah ini · perkiraan dari durasi × jumlah putar",
                            style = MaterialTheme.typography.bodyMedium,
                            color = muted,
                        )
                        stats.favoriteHour?.let { hour ->
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Jam favorit: %02d.00–%02d.00".format(hour, (hour + 1) % 24),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "Putaran per jam",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                        )
                        Spacer(Modifier.height(8.dp))
                        val maxCount = stats.hourCounts.maxOrNull()?.coerceAtLeast(1) ?: 1
                        val barColor = primary
                        val favColor = MaterialTheme.colorScheme.secondary
                        Canvas(
                            modifier = Modifier.fillMaxWidth().height(120.dp),
                        ) {
                            val slot = size.width / 24f
                            val barWidth = slot * 0.62f
                            for (hour in 0 until 24) {
                                val count = stats.hourCounts[hour]
                                val h = (count.toFloat() / maxCount) * (size.height - 8f)
                                if (h <= 0f) continue
                                drawRoundRect(
                                    color = if (hour == stats.favoriteHour) favColor else barColor,
                                    topLeft = Offset(hour * slot + (slot - barWidth) / 2, size.height - h),
                                    size = Size(barWidth, h),
                                    cornerRadius = CornerRadius(4f, 4f),
                                )
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth()) {
                            for (label in listOf("00", "06", "12", "18", "23")) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        if (stats.hasLegacyOnly) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Catatan: waktu tiap putaran baru dicatat sejak " +
                                    "versi ini, jadi jam favorit di atas masih dari " +
                                    "jam terakhir tiap lagu diputar. Makin sering " +
                                    "dipakai, makin akurat.",
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                        Spacer(Modifier.height(18.dp))
                        Text(
                            "Lagu teratas",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                        )
                    }
                }
                itemsIndexed(
                    stats.topSongs,
                    key = { _, s -> "stat-" + s.entry.song.videoId },
                ) { index, s ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${index + 1}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                            modifier = Modifier.width(30.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                s.entry.song.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${s.entry.song.artist} · ${s.plays}× diputar · ±${fmtMinutes(s.minutes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = {
                            onPlaySongs(
                                stats.topSongs.map { it.entry.song },
                                index,
                                "Lagu teratas",
                            )
                        }) {
                            GlyphIcon(Glyph.Play, Modifier.size(22.dp), tint = primary)
                        }
                    }
                }
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "Artis teratas",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
                itemsIndexed(stats.topArtists, key = { _, a -> "artist-" + a.artist }) { index, a ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${index + 1}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                            modifier = Modifier.width(30.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                a.artist,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${a.plays}× diputar · ±${fmtMinutes(a.minutes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                }
                item {
                    Text(
                        "Statistik hanya sejak riwayat dicatat di HP ini dan " +
                            "hanya dari 200 lagu terakhir di riwayat — bukan " +
                            "seluruh sejarah dengar Bos di layanan lain. " +
                            "Menghapus riwayat di Beranda juga mengosongkan statistik ini.",
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}
