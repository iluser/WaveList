package com.ilwanlabs.wavelist

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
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
import android.widget.Toast
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

enum class StatsPeriod(private val labelKey: String, val days: Long) {
    WEEK("Minggu ini", 7),
    MONTH("Bulan ini", 30),
    ALL("Semua", 0);

    val label: String get() = t(labelKey)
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
            .ifBlank { t("Artis tidak diketahui") }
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
    minutes < 60 -> tf("%d menit", minutes)
    minutes % 60 == 0L -> tf("%d jam", minutes / 60)
    else -> tf("%d jam %d menit", minutes / 60, minutes % 60)
}

/**
 * Kartu recap untuk dibagikan (0.8.0): portrait 1080x1350, gradasi
 * brand indigo->teal, waveform dekoratif, angka menit besar, lagu
 * teratas + artwork, artis teratas, jam favorit. Maks ~5 blok info
 * supaya terbaca sekilas di status/chat.
 *
 * Layout/warna yang sama digambar scripts/render-recap-preview.py dari
 * data dummy — ubah di sini, ubah juga di sana.
 */

private fun recapPeriodLabel(period: StatsPeriod): String = when (period) {
    StatsPeriod.WEEK -> t("Minggu ini")
    StatsPeriod.MONTH -> t("Bulan ini")
    StatsPeriod.ALL -> t("Sepanjang waktu")
}

/** Potong teks dengan elipsis sampai muat [maxWidth] menurut [paint]. */
private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
    val clean = text.trim().ifBlank { "—" }
    if (paint.measureText(clean) <= maxWidth) return clean
    var cut = clean
    while (cut.isNotEmpty() && paint.measureText("$cut…") > maxWidth) {
        cut = cut.dropLast(1).trimEnd()
    }
    return if (cut.isEmpty()) "…" else "$cut…"
}

/**
 * Muat artwork sinkron dengan timeout pendek (panggil dari IO).
 * Gagal/timeout = null, pemanggil menggambar placeholder.
 */
private fun loadArtworkBitmap(url: String?): Bitmap? {
    val target = thumbAt(url, 360) ?: return null
    var conn: HttpURLConnection? = null
    return try {
        conn = (URL(target).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2500
            readTimeout = 2500
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "WaveList/0.8.0")
        }
        conn.inputStream.use { BitmapFactory.decodeStream(it) }
    } catch (_: Exception) {
        null
    } finally {
        conn?.disconnect()
    }
}

/** Crop tengah jadi persegi lalu skalakan ke [size]x[size]. */
private fun squareBitmap(source: Bitmap, size: Int): Bitmap {
    val side = minOf(source.width, source.height)
    val cropped = Bitmap.createBitmap(
        source, (source.width - side) / 2, (source.height - side) / 2, side, side,
    )
    return if (side == size) cropped
    else Bitmap.createScaledBitmap(cropped, size, size, true)
}

/** Logo WaveList di canvas: geometri sama dengan WaveListLogo/ikon. */
private fun drawRecapLogo(canvas: AndroidCanvas, left: Float, top: Float, size: Float) {
    val u = size / 108f
    val bg = Paint().apply {
        isAntiAlias = true
        shader = LinearGradient(
            left, top, left + size, top + size,
            intArrayOf(
                AndroidColor.rgb(16, 24, 52),
                AndroidColor.rgb(10, 36, 48),
                AndroidColor.rgb(6, 48, 44),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRoundRect(
        RectF(left, top, left + size, top + size), size * 0.22f, size * 0.22f, bg,
    )
    fun bar(x: Float, y: Float, h: Float, color: Int) {
        val paint = Paint().apply { isAntiAlias = true; this.color = color }
        canvas.drawRoundRect(
            RectF(left + x * u, top + y * u, left + (x + 6.5f) * u, top + (y + h) * u),
            3.25f * u, 3.25f * u, paint,
        )
    }
    bar(24.75f, 41f, 26f, AndroidColor.rgb(34, 211, 238))
    bar(34.75f, 34f, 40f, AndroidColor.rgb(45, 212, 191))
    bar(44.75f, 27f, 54f, AndroidColor.rgb(94, 234, 212))
    val play = Path().apply {
        moveTo(left + 61f * u, top + 38.5f * u)
        quadTo(left + 61f * u, top + 35f * u, left + 64.2f * u, top + 36.8f * u)
        lineTo(left + 82.8f * u, top + 50.4f * u)
        quadTo(left + 85.6f * u, top + 52.4f * u, left + 82.8f * u, top + 54.4f * u)
        lineTo(left + 64.2f * u, top + 68f * u)
        quadTo(left + 61f * u, top + 69.8f * u, left + 61f * u, top + 66.3f * u)
        close()
    }
    canvas.drawPath(play, Paint().apply {
        isAntiAlias = true
        color = AndroidColor.rgb(155, 225, 93)
    })
}

/**
 * Render bitmap recap (blocking: artwork dimuat sinkron — panggil dari
 * Dispatchers.IO, jangan dari thread UI).
 */
fun renderStatsCardBitmap(stats: ListeningStats, period: StatsPeriod): Bitmap {
    val width = 1080
    val height = 1350
    val margin = 72f
    val contentWidth = width - margin * 2
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)

    val cyan = AndroidColor.rgb(34, 211, 238)
    val teal = AndroidColor.rgb(45, 212, 191)
    val mint = AndroidColor.rgb(94, 234, 212)
    val green = AndroidColor.rgb(155, 225, 93)
    val white = AndroidColor.rgb(242, 247, 243)
    val muted = AndroidColor.rgb(169, 198, 188)

    // Latar gradasi brand indigo pekat -> teal gelap.
    canvas.drawRect(
        0f, 0f, width.toFloat(), height.toFloat(),
        Paint().apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    AndroidColor.rgb(16, 24, 52),
                    AndroidColor.rgb(10, 36, 48),
                    AndroidColor.rgb(6, 48, 44),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        },
    )
    // Lingkaran dekoratif samar.
    fun glow(cx: Float, cy: Float, r: Float, color: Int, alpha: Int) {
        canvas.drawCircle(cx, cy, r, Paint().apply {
            isAntiAlias = true
            this.color = color
            this.alpha = alpha
        })
    }
    glow(990f, 40f, 280f, cyan, 26)
    glow(-40f, 1280f, 340f, teal, 22)
    glow(1040f, 900f, 200f, green, 16)

    fun paint(
        color: Int, size: Float, bold: Boolean = false, letterSpacing: Float = 0f,
    ) = Paint().apply {
        this.color = color
        textSize = size
        isAntiAlias = true
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        this.letterSpacing = letterSpacing
    }
    fun card(left: Float, top: Float, right: Float, bottom: Float) {
        canvas.drawRoundRect(
            RectF(left, top, right, bottom), 36f, 36f,
            Paint().apply {
                isAntiAlias = true
                color = AndroidColor.WHITE
                alpha = 26
            },
        )
        canvas.drawRoundRect(
            RectF(left, top, right, bottom), 36f, 36f,
            Paint().apply {
                isAntiAlias = true
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = AndroidColor.WHITE
                alpha = 40
            },
        )
    }

    // Header: logo + nama + periode.
    drawRecapLogo(canvas, margin, 72f, 104f)
    canvas.drawText("WaveList", 204f, 138f, paint(white, 58f, bold = true))
    canvas.drawText(
        tf("Ringkasan dengarmu · %s", recapPeriodLabel(period)),
        204f, 192f, paint(muted, 37f),
    )

    // Total menit: angka sangat besar (menyusut bila angkanya panjang).
    canvas.drawText(
        t("TOTAL DENGAR"), margin, 302f,
        paint(cyan, 34f, bold = true, letterSpacing = 0.18f),
    )
    val minutesText = "%,d".format(Locale("id", "ID"), stats.totalMinutes)
    var minutesSize = 190f
    while (minutesSize > 72f &&
        paint(white, minutesSize, bold = true).measureText(minutesText) > contentWidth
    ) {
        minutesSize -= 10f
    }
    canvas.drawText(minutesText, margin, 452f, paint(white, minutesSize, bold = true))
    canvas.drawText(
        tf("menit dengar · %d putaran tercatat", stats.totalPlays),
        margin, 512f, paint(muted, 42f),
    )

    // Lagu teratas + artwork (placeholder gradasi+inisial bila gagal).
    canvas.drawText(
        t("LAGU TERATAS"), margin, 596f,
        paint(cyan, 34f, bold = true, letterSpacing = 0.18f),
    )
    card(margin, 624f, width - margin, 864f)
    val top = stats.topSongs.firstOrNull()
    val artLeft = margin + 28f
    val artTop = 654f
    val artSize = 180f
    val artRect = RectF(artLeft, artTop, artLeft + artSize, artTop + artSize)
    val artwork = top?.let { loadArtworkBitmap(it.entry.song.thumbnailUrl) }
    if (artwork != null) {
        canvas.save()
        canvas.clipPath(Path().apply {
            addRoundRect(artRect, 28f, 28f, Path.Direction.CW)
        })
        canvas.drawBitmap(squareBitmap(artwork, 360), null, artRect, Paint().apply {
            isAntiAlias = true
            isFilterBitmap = true
        })
        canvas.restore()
    } else {
        canvas.drawRoundRect(artRect, 28f, 28f, Paint().apply {
            isAntiAlias = true
            shader = LinearGradient(
                artLeft, artTop, artLeft + artSize, artTop + artSize,
                cyan, green, Shader.TileMode.CLAMP,
            )
        })
        val initial = top?.entry?.song?.title?.trim()?.firstOrNull()
            ?.uppercase() ?: "♪"
        val initialPaint = paint(AndroidColor.rgb(8, 32, 28), 84f, bold = true)
        canvas.drawText(
            initial,
            artLeft + (artSize - initialPaint.measureText(initial)) / 2f,
            artTop + artSize / 2f + 30f,
            initialPaint,
        )
    }
    val textLeft = artLeft + artSize + 32f
    val textWidth = width - margin - 28f - textLeft
    val titlePaint = paint(white, 48f, bold = true)
    canvas.drawText(
        ellipsize(top?.entry?.song?.title ?: t("Belum ada lagu teratas"), titlePaint, textWidth),
        textLeft, 716f, titlePaint,
    )
    val artistPaint = paint(muted, 40f)
    canvas.drawText(
        ellipsize(top?.entry?.song?.artist ?: "", artistPaint, textWidth),
        textLeft, 770f, artistPaint,
    )
    if (top != null) {
        canvas.drawText(
            tf("%d× diputar", top.plays), textLeft, 822f, paint(green, 36f, bold = true),
        )
    }

    // Artis teratas + jam favorit, dua kartu sejajar.
    val halfWidth = (contentWidth - 24f) / 2f
    val leftCardRight = margin + halfWidth
    val rightCardLeft = leftCardRight + 24f
    card(margin, 916f, leftCardRight, 1106f)
    card(rightCardLeft, 916f, width - margin, 1106f)
    canvas.drawText(
        t("ARTIS TERATAS"), margin + 28f, 968f,
        paint(cyan, 30f, bold = true, letterSpacing = 0.14f),
    )
    val topArtist = stats.topArtists.firstOrNull()
    val artistNamePaint = paint(white, 52f, bold = true)
    canvas.drawText(
        ellipsize(topArtist?.artist ?: "—", artistNamePaint, halfWidth - 56f),
        margin + 28f, 1034f, artistNamePaint,
    )
    canvas.drawText(
        topArtist?.let { tf("%d× diputar", it.plays) } ?: t("belum ada data"),
        margin + 28f, 1080f, paint(muted, 34f),
    )
    canvas.drawText(
        t("JAM FAVORIT"), rightCardLeft + 28f, 968f,
        paint(cyan, 30f, bold = true, letterSpacing = 0.14f),
    )
    canvas.drawText(
        stats.favoriteHour?.let { "%02d.00".format(it) } ?: "—",
        rightCardLeft + 28f, 1034f, paint(white, 52f, bold = true),
    )
    val hourSubPaint = paint(muted, 34f)
    canvas.drawText(
        ellipsize(
            if (stats.favoriteHour != null) t("paling sering dengar")
            else t("belum ada data"),
            hourSubPaint, halfWidth - 56f,
        ),
        rightCardLeft + 28f, 1080f, hourSubPaint,
    )

    // Waveform dekoratif membulat di atas footer.
    val barHeights = listOf(
        26f, 44f, 62f, 38f, 74f, 52f, 30f, 66f, 88f, 48f, 34f, 70f,
        56f, 92f, 42f, 28f, 64f, 80f, 50f, 36f, 72f, 58f, 40f, 84f,
        46f, 30f, 68f, 54f, 90f, 44f, 32f, 62f, 76f, 48f, 36f, 58f,
    )
    val barColors = listOf(cyan, teal, mint, green)
    val barWidth = 14f
    val barGap = (contentWidth - barHeights.size * barWidth) / (barHeights.size - 1)
    barHeights.forEachIndexed { index, h ->
        val left = margin + index * (barWidth + barGap)
        canvas.drawRoundRect(
            RectF(left, 1218f - h, left + barWidth, 1218f),
            barWidth / 2f, barWidth / 2f,
            Paint().apply {
                isAntiAlias = true
                color = barColors[index % barColors.size]
                alpha = 110
            },
        )
    }

    // Footer.
    canvas.drawText(
        t("WaveList · dengarkan musikmu"), margin, 1296f, paint(white, 38f, bold = true),
    )
    val footNote = t("dari riwayat di HP ini")
    val footNotePaint = paint(muted, 30f)
    canvas.drawText(
        footNote,
        width - margin - footNotePaint.measureText(footNote), 1296f, footNotePaint,
    )
    return bitmap
}

/** Render + tulis kartu recap ke cache/shared (blocking, dari IO). */
fun writeStatsCardFile(
    context: Context, stats: ListeningStats, period: StatsPeriod,
): File {
    val bitmap = renderStatsCardBitmap(stats, period)
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, "wavelist-recap.png")
    FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return file
}

/** Buka share sheet untuk file kartu recap yang sudah ditulis. */
fun shareStatsCardFile(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(
        context, "${context.packageName}.fileprovider", file,
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, t("Ringkasan dengarmu di WaveList"))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, t("Bagikan ringkasan dengarmu")))
}

/** Render kartu recap lalu bagikan (blocking — panggil dari IO). */
fun shareStatsCard(context: Context, stats: ListeningStats, period: StatsPeriod) {
    shareStatsCardFile(context, writeStatsCardFile(context, stats, period))
}

@Composable
fun StatsScreen(
    history: List<HistoryEntry>,
    onClose: () -> Unit,
    onPlaySongs: (List<com.ilwanlabs.wavelist.core.Song>, Int, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharingCard by remember { mutableStateOf(false) }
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
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.semantics {
                            contentDescription = t("Kembali")
                        },
                    ) {
                        GlyphIcon(Glyph.Back, Modifier.size(26.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            t("Statistik dengarmu"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            t("Dari riwayat putar di HP ini saja"),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                    if (stats.totalPlays > 0) {
                        Button(
                            onClick = {
                                if (!sharingCard) {
                                    sharingCard = true
                                    scope.launch {
                                        try {
                                            // Render + muat artwork di IO,
                                            // share sheet dibuka di UI.
                                            val file = withContext(Dispatchers.IO) {
                                                writeStatsCardFile(context, stats, period)
                                            }
                                            shareStatsCardFile(context, file)
                                        } catch (e: Exception) {
                                            Toast.makeText(
                                                context,
                                                localizedError(e, "Bagikan ringkasan dengarmu gagal."),
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        } finally {
                                            sharingCard = false
                                        }
                                    }
                                }
                            },
                            enabled = !sharingCard,
                        ) {
                            if (sharingCard) {
                                CircularProgressIndicator(
                                    Modifier.size(16.dp), strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(t("Menyiapkan…"))
                            } else {
                                Text(t("Bagikan"))
                            }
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
                            if (history.isEmpty()) t("Belum ada riwayat putar") else t("Tidak ada putaran pada periode ini"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            t("Statistik dihitung hanya dari lagu yang benar-benar diputar di WaveList dan masih ada di riwayat (maksimal 200 lagu terakhir). Putar beberapa lagu dulu, nanti angkanya muncul di sini."),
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
                            tf("%d putaran · %d lagu teratas di bawah ini · perkiraan dari durasi × jumlah putar", stats.totalPlays, stats.topSongs.size),
                            style = MaterialTheme.typography.bodyMedium,
                            color = muted,
                        )
                        stats.favoriteHour?.let { hour ->
                            Spacer(Modifier.height(8.dp))
                            Text(
                                tf("Jam favorit: %02d.00–%02d.00", hour, (hour + 1) % 24),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            t("Putaran per jam"),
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
                                t("Catatan: waktu tiap putaran baru dicatat sejak versi ini, jadi jam favorit di atas masih dari jam terakhir tiap lagu diputar. Makin sering dipakai, makin akurat."),
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                        Spacer(Modifier.height(18.dp))
                        Text(
                            t("Lagu teratas"),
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
                                tf("%s · %d× diputar · ±%s", s.entry.song.artist, s.plays, fmtMinutes(s.minutes)),
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = {
                                onPlaySongs(
                                    stats.topSongs.map { it.entry.song },
                                    index,
                                    t("Lagu teratas"),
                                )
                            },
                            modifier = Modifier.semantics {
                                contentDescription = tf(
                                    "Putar %s oleh %s",
                                    s.entry.song.title,
                                    s.entry.song.artist,
                                )
                            },
                        ) {
                            GlyphIcon(Glyph.Play, Modifier.size(22.dp), tint = primary)
                        }
                    }
                }
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            t("Artis teratas"),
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
                                tf("%d× diputar · ±%s", a.plays, fmtMinutes(a.minutes)),
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                }
                item {
                    Text(
                        t("Statistik hanya sejak riwayat dicatat di HP ini dan hanya dari 200 lagu terakhir di riwayat — bukan seluruh sejarah dengarmu di layanan lain. Menghapus riwayat di Beranda juga mengosongkan statistik ini."),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}
