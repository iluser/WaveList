package com.ilwanlabs.wavelist

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.Coil
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.core.graphics.drawable.toBitmap
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.google.common.util.concurrent.MoreExecutors
import androidx.media3.datasource.HttpDataSource
import com.ilwanlabs.wavelist.core.Lyrics
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.StreamInfo
import com.ilwanlabs.wavelist.core.coreVersion
import com.ilwanlabs.wavelist.core.invalidateStream
import com.ilwanlabs.wavelist.core.lyrics as fetchLyrics
import com.ilwanlabs.wavelist.core.relatedSongs
import com.ilwanlabs.wavelist.core.resolveStreamExcludingManyQuality
import com.ilwanlabs.wavelist.core.resolveStreamQuality
import com.ilwanlabs.wavelist.core.searchSongs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.random.Random

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Izin notifikasi sengaja TIDAK diminta di sini: ditunda
        // sampai lagu pertama benar-benar diputar, dengan penjelasan
        // satu kalimat sebelum prompt sistem (lihat WaveListApp).
        // Jalur minta ulang ada di Pengaturan.
        // Cache thumbnail eksplisit + terbatas: memori 25% heap aplikasi,
        // disk 64 MB di cacheDir. Sampul lagu yang pernah tampil tidak
        // diunduh ulang (hemat kuota, buka playlist terasa instan).
        // HP RAM kecil (mis. Redmi 6A 2 GB): cache gambar dipangkas
        // supaya tidak menekan heap dan memicu aplikasi dibunuh MIUI.
        val am = getSystemService(android.app.ActivityManager::class.java)
        val lowRam = am?.isLowRamDevice == true || (am?.memoryClass ?: 256) <= 128
        Coil.setImageLoader(
            ImageLoader.Builder(this)
                .memoryCache {
                    MemoryCache.Builder(this)
                        .maxSizePercent(if (lowRam) 0.12 else 0.25).build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(cacheDir, "image_cache"))
                        .maxSizeBytes((if (lowRam) 32L else 64L) * 1024 * 1024)
                        .build()
                }
                .respectCacheHeaders(false)
                .build()
        )
        // Tema dibaca sebelum setContent supaya bingkai pertama sudah
        // memakai tema pilihan pengguna (splash brand -> UI, tanpa
        // kedip tema yang salah). Pilihan diubah di Pengaturan dan
        // langsung berlaku lewat state ini.
        val themeStore = SettingsStore(this)
        setContent {
            var themeMode by remember { mutableStateOf(themeStore.themeMode) }
            WaveListTheme(themeMode) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    WaveListApp(
                        themeMode = themeMode,
                        onThemeModeChange = { mode ->
                            themeMode = mode
                            themeStore.themeMode = mode
                        },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Ikon gambar-sendiri (tanpa dependensi material-icons yang berat)
// ---------------------------------------------------------------------------

enum class Glyph {
    Play, Pause, Stop, Next, Prev, Search, Close, Back, Note,
    Heart, HeartOutline, Plus, Shuffle, Repeat, Trash, Pencil, List, Download, Check, Home, Lyrics,
    Moon, Gear, Sliders, ChevronDown, Sun, Refresh, Folder, Car, More,
}

@Composable
fun GlyphIcon(glyph: Glyph, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        fun tri(x0: Float, x1: Float) = Path().apply {
            moveTo(w * x0, h * 0.18f); lineTo(w * x1, h * 0.5f); lineTo(w * x0, h * 0.82f); close()
        }
        fun heartPath() = Path().apply {
            moveTo(w * 0.5f, h * 0.84f)
            cubicTo(w * 0.12f, h * 0.58f, w * 0.08f, h * 0.34f, w * 0.24f, h * 0.2f)
            cubicTo(w * 0.38f, h * 0.08f, w * 0.5f, h * 0.18f, w * 0.5f, h * 0.3f)
            cubicTo(w * 0.5f, h * 0.18f, w * 0.62f, h * 0.08f, w * 0.76f, h * 0.2f)
            cubicTo(w * 0.92f, h * 0.34f, w * 0.88f, h * 0.58f, w * 0.5f, h * 0.84f)
            close()
        }
        when (glyph) {
            Glyph.Play -> drawPath(tri(0.28f, 0.82f), tint)
            Glyph.Pause -> {
                drawRect(tint, Offset(w * 0.26f, h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.16f, h * 0.6f))
                drawRect(tint, Offset(w * 0.58f, h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.16f, h * 0.6f))
            }
            Glyph.Stop -> {
                // Kotak stop klasik: beda jelas dari dua batang jeda.
                drawRoundRect(
                    tint,
                    Offset(w * 0.24f, h * 0.24f),
                    androidx.compose.ui.geometry.Size(w * 0.52f, h * 0.52f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.08f),
                )
            }
            Glyph.Next -> {
                drawPath(tri(0.14f, 0.62f), tint)
                drawRect(tint, Offset(w * 0.68f, h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.14f, h * 0.6f))
            }
            Glyph.Prev -> {
                drawPath(Path().apply {
                    moveTo(w * 0.86f, h * 0.18f); lineTo(w * 0.38f, h * 0.5f); lineTo(w * 0.86f, h * 0.82f); close()
                }, tint)
                drawRect(tint, Offset(w * 0.18f, h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.14f, h * 0.6f))
            }
            Glyph.Search -> {
                drawCircle(tint, radius = w * 0.3f, center = Offset(w * 0.42f, h * 0.42f),
                    style = Stroke(width = w * 0.11f))
                drawLine(tint, Offset(w * 0.64f, h * 0.64f), Offset(w * 0.88f, h * 0.88f),
                    strokeWidth = w * 0.13f, cap = StrokeCap.Round)
            }
            Glyph.Close -> {
                drawLine(tint, Offset(w * 0.24f, h * 0.24f), Offset(w * 0.76f, h * 0.76f),
                    strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.24f, h * 0.76f),
                    strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
            Glyph.Back -> {
                drawLine(tint, Offset(w * 0.72f, h * 0.5f), Offset(w * 0.3f, h * 0.5f),
                    strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.46f, h * 0.26f), Offset(w * 0.28f, h * 0.5f),
                    strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.46f, h * 0.74f), Offset(w * 0.28f, h * 0.5f),
                    strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
            Glyph.Note -> {
                drawCircle(tint, radius = w * 0.17f, center = Offset(w * 0.34f, h * 0.76f))
                drawRect(tint, Offset(w * 0.47f, h * 0.18f), androidx.compose.ui.geometry.Size(w * 0.09f, h * 0.58f))
                drawPath(Path().apply {
                    moveTo(w * 0.47f, h * 0.18f); lineTo(w * 0.8f, h * 0.3f)
                    lineTo(w * 0.8f, h * 0.48f); lineTo(w * 0.47f, h * 0.36f); close()
                }, tint)
            }
            Glyph.Heart -> drawPath(heartPath(), tint)
            Glyph.HeartOutline -> drawPath(heartPath(), tint, style = Stroke(width = w * 0.09f))
            Glyph.Plus -> {
                drawLine(tint, Offset(w * 0.5f, h * 0.2f), Offset(w * 0.5f, h * 0.8f),
                    strokeWidth = w * 0.13f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.2f, h * 0.5f), Offset(w * 0.8f, h * 0.5f),
                    strokeWidth = w * 0.13f, cap = StrokeCap.Round)
            }
            Glyph.Shuffle -> {
                val sw = w * 0.1f
                drawLine(tint, Offset(w * 0.14f, h * 0.3f), Offset(w * 0.62f, h * 0.7f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.14f, h * 0.7f), Offset(w * 0.62f, h * 0.3f), sw, StrokeCap.Round)
                drawPath(Path().apply {
                    moveTo(w * 0.6f, h * 0.16f); lineTo(w * 0.88f, h * 0.3f); lineTo(w * 0.6f, h * 0.44f); close()
                }, tint)
                drawPath(Path().apply {
                    moveTo(w * 0.6f, h * 0.56f); lineTo(w * 0.88f, h * 0.7f); lineTo(w * 0.6f, h * 0.84f); close()
                }, tint)
            }
            Glyph.Repeat -> {
                val sw = w * 0.1f
                drawLine(tint, Offset(w * 0.24f, h * 0.34f), Offset(w * 0.72f, h * 0.34f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.66f), Offset(w * 0.28f, h * 0.66f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.24f, h * 0.34f), Offset(w * 0.24f, h * 0.58f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.66f), Offset(w * 0.76f, h * 0.42f), sw, StrokeCap.Round)
                drawPath(Path().apply {
                    moveTo(w * 0.62f, h * 0.2f); lineTo(w * 0.88f, h * 0.34f); lineTo(w * 0.62f, h * 0.48f); close()
                }, tint)
                drawPath(Path().apply {
                    moveTo(w * 0.38f, h * 0.52f); lineTo(w * 0.12f, h * 0.66f); lineTo(w * 0.38f, h * 0.8f); close()
                }, tint)
            }
            Glyph.Trash -> {
                val sw = w * 0.1f
                drawLine(tint, Offset(w * 0.16f, h * 0.26f), Offset(w * 0.84f, h * 0.26f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.4f, h * 0.26f), Offset(w * 0.42f, h * 0.14f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.6f, h * 0.26f), Offset(w * 0.58f, h * 0.14f), sw, StrokeCap.Round)
                drawPath(Path().apply {
                    moveTo(w * 0.26f, h * 0.34f); lineTo(w * 0.32f, h * 0.86f)
                    lineTo(w * 0.68f, h * 0.86f); lineTo(w * 0.74f, h * 0.34f)
                }, tint, style = Stroke(width = sw))
            }
            Glyph.Pencil -> {
                drawPath(Path().apply {
                    moveTo(w * 0.2f, h * 0.8f); lineTo(w * 0.26f, h * 0.58f)
                    lineTo(w * 0.66f, h * 0.18f); lineTo(w * 0.82f, h * 0.34f)
                    lineTo(w * 0.42f, h * 0.74f); close()
                }, tint)
            }
            Glyph.Download -> {
                val sw = w * 0.12f
                drawLine(tint, Offset(w * 0.5f, h * 0.14f), Offset(w * 0.5f, h * 0.62f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.44f), Offset(w * 0.5f, h * 0.66f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.44f), Offset(w * 0.5f, h * 0.66f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.2f, h * 0.84f), Offset(w * 0.8f, h * 0.84f), sw, StrokeCap.Round)
            }
            Glyph.Check -> {
                val sw = w * 0.13f
                drawLine(tint, Offset(w * 0.18f, h * 0.54f), Offset(w * 0.42f, h * 0.78f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.42f, h * 0.78f), Offset(w * 0.84f, h * 0.24f), sw, StrokeCap.Round)
            }
            Glyph.Home -> {
                val sw = w * 0.11f
                drawPath(Path().apply {
                    moveTo(w * 0.14f, h * 0.46f); lineTo(w * 0.5f, h * 0.16f)
                    lineTo(w * 0.86f, h * 0.46f)
                }, tint, style = Stroke(width = sw))
                drawPath(Path().apply {
                    moveTo(w * 0.26f, h * 0.4f); lineTo(w * 0.26f, h * 0.84f)
                    lineTo(w * 0.74f, h * 0.84f); lineTo(w * 0.74f, h * 0.4f)
                }, tint, style = Stroke(width = sw))
            }
            Glyph.Lyrics -> {
                val sw = w * 0.11f
                drawCircle(tint, radius = w * 0.14f, center = Offset(w * 0.3f, h * 0.78f))
                drawRect(tint, Offset(w * 0.41f, h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.08f, h * 0.58f))
                drawLine(tint, Offset(w * 0.58f, h * 0.3f), Offset(w * 0.88f, h * 0.3f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.58f, h * 0.52f), Offset(w * 0.88f, h * 0.52f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.58f, h * 0.74f), Offset(w * 0.78f, h * 0.74f), sw, StrokeCap.Round)
            }
            Glyph.Moon -> {
                // Bulan sabit: lingkaran besar dipotong lingkaran offset
                // (path even-odd sederhana lewat dua busur).
                drawPath(Path().apply {
                    moveTo(w * 0.72f, h * 0.14f)
                    cubicTo(w * 0.42f, h * 0.2f, w * 0.24f, h * 0.42f, w * 0.24f, h * 0.56f)
                    cubicTo(w * 0.24f, h * 0.74f, w * 0.4f, h * 0.86f, w * 0.62f, h * 0.88f)
                    cubicTo(w * 0.48f, h * 0.78f, w * 0.4f, h * 0.66f, w * 0.42f, h * 0.5f)
                    cubicTo(w * 0.44f, h * 0.32f, w * 0.56f, h * 0.2f, w * 0.72f, h * 0.14f)
                    close()
                }, tint)
            }
            Glyph.Gear -> {
                val sw = w * 0.11f
                drawCircle(tint, radius = w * 0.16f, center = Offset(w * 0.5f, h * 0.5f),
                    style = Stroke(width = sw))
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4
                    drawLine(
                        tint,
                        Offset(w * (0.5f + 0.26f * kotlin.math.cos(a).toFloat()),
                            h * (0.5f + 0.26f * kotlin.math.sin(a).toFloat())),
                        Offset(w * (0.5f + 0.38f * kotlin.math.cos(a).toFloat()),
                            h * (0.5f + 0.38f * kotlin.math.sin(a).toFloat())),
                        sw, StrokeCap.Round,
                    )
                }
            }
            Glyph.Sliders -> {
                val sw = w * 0.1f
                for ((y, x) in listOf(0.28f to 0.62f, 0.5f to 0.34f, 0.72f to 0.7f)) {
                    drawLine(tint, Offset(w * 0.16f, h * y), Offset(w * 0.84f, h * y), sw, StrokeCap.Round)
                    drawCircle(tint, radius = w * 0.11f, center = Offset(w * x, h * y))
                }
            }
            Glyph.ChevronDown -> {
                drawLine(tint, Offset(w * 0.22f, h * 0.36f), Offset(w * 0.5f, h * 0.64f),
                    strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.36f), Offset(w * 0.5f, h * 0.64f),
                    strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
            Glyph.Sun -> {
                // Matahari: layar tetap menyala di layar lirik.
                val sw = w * 0.1f
                drawCircle(tint, radius = w * 0.2f, center = Offset(w * 0.5f, h * 0.5f))
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4
                    drawLine(
                        tint,
                        Offset(w * (0.5f + 0.3f * kotlin.math.cos(a).toFloat()),
                            h * (0.5f + 0.3f * kotlin.math.sin(a).toFloat())),
                        Offset(w * (0.5f + 0.42f * kotlin.math.cos(a).toFloat()),
                            h * (0.5f + 0.42f * kotlin.math.sin(a).toFloat())),
                        sw, StrokeCap.Round,
                    )
                }
            }
            Glyph.Refresh -> {
                // Panah melingkar: muat ulang perpustakaan lokal.
                val sw = w * 0.11f
                drawArc(
                    tint, startAngle = -40f, sweepAngle = 300f, useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.64f),
                    style = Stroke(width = sw, cap = StrokeCap.Round),
                )
                drawPath(Path().apply {
                    moveTo(w * 0.82f, h * 0.1f); lineTo(w * 0.86f, h * 0.36f)
                    lineTo(w * 0.6f, h * 0.3f); close()
                }, tint)
            }
            Glyph.Car -> {
                // Siluet mobil: kabin + badan + dua roda.
                drawPath(Path().apply {
                    moveTo(w * 0.2f, h * 0.54f)
                    lineTo(w * 0.32f, h * 0.3f)
                    quadraticTo(w * 0.35f, h * 0.24f, w * 0.42f, h * 0.24f)
                    lineTo(w * 0.62f, h * 0.24f)
                    quadraticTo(w * 0.69f, h * 0.24f, w * 0.73f, h * 0.3f)
                    lineTo(w * 0.82f, h * 0.54f)
                    close()
                }, tint)
                drawRoundRect(
                    tint,
                    Offset(w * 0.07f, h * 0.52f),
                    androidx.compose.ui.geometry.Size(w * 0.86f, h * 0.22f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.08f, w * 0.08f),
                )
                drawCircle(tint, w * 0.09f, Offset(w * 0.27f, h * 0.76f))
                drawCircle(tint, w * 0.09f, Offset(w * 0.73f, h * 0.76f))
            }
            Glyph.Folder -> {
                // Folder: perpustakaan lagu di HP sendiri.
                val sw = w * 0.1f
                drawPath(Path().apply {
                    moveTo(w * 0.12f, h * 0.28f); lineTo(w * 0.42f, h * 0.28f)
                    lineTo(w * 0.52f, h * 0.4f); lineTo(w * 0.88f, h * 0.4f)
                    lineTo(w * 0.88f, h * 0.78f); lineTo(w * 0.12f, h * 0.78f); close()
                }, tint, style = Stroke(width = sw))
            }
            Glyph.List -> {
                val sw = w * 0.11f
                for (y in listOf(0.28f, 0.5f, 0.72f)) {
                    drawCircle(tint, radius = w * 0.06f, center = Offset(w * 0.2f, h * y))
                    drawLine(tint, Offset(w * 0.36f, h * y), Offset(w * 0.86f, h * y), sw, StrokeCap.Round)
                }
            }
            Glyph.More -> {
                for (fy in listOf(0.26f, 0.5f, 0.74f)) {
                    drawCircle(tint, radius = w * 0.055f, center = Offset(w * 0.5f, h * fy))
                }
            }
        }
    }
}

/**
 * Logo WaveList di dalam aplikasi: geometri sama dengan ikon launcher
 * (assets/logo.svg) — tiga batang waveform + segitiga play di atas
 * latar indigo-teal membulat.
 */
@Composable
fun WaveListLogo(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.clip(RoundedCornerShape(22))) {
        val u = size.minDimension / 108f
        // Latar gradasi diagonal indigo -> teal gelap.
        drawRect(
            brush = androidx.compose.ui.graphics.Brush.linearGradient(
                colors = listOf(Color(0xFF101834), Color(0xFF0A2430), Color(0xFF06302C)),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            )
        )
        fun bar(x: Float, y: Float, h: Float, color: Color) {
            drawRoundRect(
                color = color,
                topLeft = Offset(x * u, y * u),
                size = androidx.compose.ui.geometry.Size(6.5f * u, h * u),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.25f * u),
            )
        }
        bar(24.75f, 41f, 26f, Color(0xFF22D3EE))
        bar(34.75f, 34f, 40f, Color(0xFF2DD4BF))
        bar(44.75f, 27f, 54f, Color(0xFF5EEAD4))
        drawPath(
            Path().apply {
                moveTo(61f * u, 38.5f * u)
                quadraticTo(61f * u, 35f * u, 64.2f * u, 36.8f * u)
                lineTo(82.8f * u, 50.4f * u)
                quadraticTo(85.6f * u, 52.4f * u, 82.8f * u, 54.4f * u)
                lineTo(64.2f * u, 68f * u)
                quadraticTo(61f * u, 69.8f * u, 61f * u, 66.3f * u)
                close()
            },
            Color(0xFF9BE15D),
        )
    }
}

// ---------------------------------------------------------------------------
// Util
// ---------------------------------------------------------------------------

/** Thumbnail persis ukuran tampil: tulis ulang parameter ukuran googleusercontent. */
fun thumbAt(url: String?, px: Int): String? {
    if (url == null) return null
    val re = Regex("""=w\d+-h\d+""")
    return if (re.containsMatchIn(url)) re.replace(url, "=w$px-h$px") else url
}

fun fmtTime(seconds: Long): String {
    if (seconds < 0) return "0:00"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * MediaItem untuk satu lagu. Bila [localFile] ada (sudah terunduh),
 * putar dari file lokal — tanpa resolve, tanpa kuota, jalan offline —
 * dan StreamInfo null. Selain itu resolve stream seperti biasa.
 */
suspend fun mediaItemFor(
    song: Song,
    excludeClientsCsv: String? = null,
    localFile: File? = null,
    quality: StreamQuality = StreamQuality.HIGH,
): Pair<MediaItem, StreamInfo?> {
    val localUri = song.localContentUri()
    if (localUri != null) {
        // Lagu dari HP sendiri: putar URI konten MediaStore langsung.
        // Tanpa resolve, tanpa kuota, jalan offline. File yang sudah
        // dihapus/dipindah akan error di player dan ditangani jujur di
        // onPlayerError (pesan + lewati), bukan diam.
        val item = MediaItem.Builder()
            .setMediaId(song.videoId)
            .setUri(localUri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(song.thumbnailUrl?.let { android.net.Uri.parse(it) })
                    .build()
            )
            .build()
        return item to null
    }
    if (localFile != null && localFile.exists() && localFile.length() > 0) {
        val item = MediaItem.Builder()
            .setMediaId(song.videoId)
            .setUri(android.net.Uri.fromFile(localFile))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.title)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(song.thumbnailUrl?.let { android.net.Uri.parse(thumbAt(it, 544)) })
                    .build()
            )
            .build()
        return item to null
    }
    val stream = withContext(Dispatchers.IO) {
        if (excludeClientsCsv.isNullOrBlank()) {
            resolveStreamQuality(song.videoId, quality.core)
        } else {
            resolveStreamExcludingManyQuality(
                song.videoId, excludeClientsCsv, quality.core
            )
        }
    }
    val item = MediaItem.Builder()
        .setMediaId(song.videoId)
        .setUri(stream.url)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(song.artist)
                .setAlbumTitle(song.album)
                .setArtworkUri(song.thumbnailUrl?.let { android.net.Uri.parse(thumbAt(it, 544)) })
                .build()
        )
        .build()
    return item to stream
}

/** Kode HTTP persis dari rantai penyebab error player, bila ada. */
fun httpCodeOf(error: PlaybackException): Int? {
    var cause: Throwable? = error
    while (cause != null) {
        if (cause is HttpDataSource.InvalidResponseCodeException) return cause.responseCode
        cause = cause.cause
    }
    return null
}

/** Satu baris antrean: lagu konteks putar atau ekor lagu terkait (radio). */
data class QueueEntry(val song: Song, val related: Boolean = false)

/** Permintaan buat playlist; [song] terisi bila sekalian menambah lagu. */
data class CreatePlaylistRequest(val song: Song? = null)


// ---------------------------------------------------------------------------
// Bahasa gerak ala Apple Music: spring lembut, tidak lebay, hanya lapisan
// UI (tidak ada recompose daftar tiap frame).
// ---------------------------------------------------------------------------

/** Spring utama transisi layar/kartu. */
fun <T> appleSpring() = spring<T>(
    dampingRatio = 0.86f,
    stiffness = Spring.StiffnessMediumLow,
)

/** Spring pop untuk hati/tombol. */
fun <T> popSpring() = spring<T>(
    dampingRatio = 0.55f,
    stiffness = Spring.StiffnessMedium,
)

/** Ikon play/pause yang berubah beranimasi (skala + fade), bukan ganti kasar. */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun AnimatedPlayPauseIcon(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    AnimatedContent(
        targetState = isPlaying,
        transitionSpec = {
            (fadeIn(tween(160)) + scaleIn(popSpring(), initialScale = 0.6f))
                .togetherWith(fadeOut(tween(120)) + scaleOut(tween(160), targetScale = 0.6f))
        },
        label = "playPause",
    ) { playing ->
        GlyphIcon(if (playing) Glyph.Pause else Glyph.Play, modifier, tint = tint)
    }
}

/** Tombol hati dengan pop spring saat disukai. */
@Composable
fun HeartButton(
    liked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
    likedTint: Color = MaterialTheme.colorScheme.primary,
    unlikedTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val scale = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(liked) {
        if (first) {
            first = false
        } else if (liked) {
            scale.snapTo(1.45f)
            scale.animateTo(1f, popSpring())
        } else {
            scale.snapTo(0.8f)
            scale.animateTo(1f, appleSpring())
        }
    }
    IconButton(
        onClick = onToggle,
        modifier = modifier.semantics {
            contentDescription = if (liked) {
                t("Hapus dari Lagu Disukai")
            } else {
                t("Tambah ke Lagu Disukai")
            }
        },
    ) {
        GlyphIcon(
            if (liked) Glyph.Heart else Glyph.HeartOutline,
            Modifier.size(iconSize).graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            },
            tint = if (liked) likedTint else unlikedTint,
        )
    }
}

/** Artwork dengan crossfade halus saat gambar/lagu berganti. */
@Composable
fun ArtworkImage(
    url: String?,
    px: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    AsyncImage(
        model = remember(url, px) {
            ImageRequest.Builder(context)
                // Sampul album lokal = URI konten MediaStore; Coil
                // memuatnya lewat ContentUriFetcher bila datanya Uri.
                .data(
                    if (url != null && url.startsWith("content://")) {
                        android.net.Uri.parse(url)
                    } else {
                        thumbAt(url, px)
                    }
                )
                .crossfade(320)
                .build()
        },
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = ContentScale.Crop,
    )
}

/** Ikon navigasi bawah yang membesar halus saat tab terpilih. */
@Composable
fun NavGlyph(glyph: Glyph, selected: Boolean) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.18f else 1f,
        animationSpec = popSpring(),
        label = "navIcon",
    )
    GlyphIcon(
        glyph,
        Modifier.size(24.dp).graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
    )
}

// Baris yang sudah pernah masuk layar tidak dianimasikan ulang saat scroll.
private val enteredRowKeys = mutableSetOf<String>()

/** Masuk halus berjenjang (stagger ringan) untuk item daftar. */
@Composable
fun Modifier.entrance(key: String, index: Int): Modifier {
    val seen = remember(key) { key in enteredRowKeys }
    val progress = remember(key) { Animatable(if (seen) 1f else 0f) }
    LaunchedEffect(key) {
        if (!seen) {
            enteredRowKeys.add(key)
            delay((index.coerceAtMost(8) * 35).toLong())
            progress.animateTo(1f, appleSpring())
        }
    }
    return this.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 28f
    }
}

// ---------------------------------------------------------------------------
// Aplikasi
// ---------------------------------------------------------------------------

/** Contoh ketuk-untuk-cari di Beranda/Cari, mengikuti bahasa UI. */
fun searchExamples(): List<String> = when (I18n.lang) {
    "en" -> listOf(
        "the 1975 about you",
        "billie eilish birds of a feather",
        "ed sheeran perfect",
    )
    "zh" -> listOf("周杰伦 晴天", "林俊杰 江南", "邓丽君 月亮代表我的心")
    else -> listOf("hindia evaluasi", "feast nina", "the 1975 about you")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class,
    ExperimentalAnimationApi::class)
@Composable
fun WaveListApp(
    themeMode: ThemeMode = ThemeMode.DARK,
    onThemeModeChange: (ThemeMode) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { PlaylistStore(context) }
    // Mesin unduhan hidup di foreground service + antrean persisten;
    // UI hanya membaca keadaannya (lihat DownloadService.kt).
    LaunchedEffect(Unit) { DownloadEngine.init(context) }
    // Pembaruan dalam aplikasi: muat cache rilis + cek otomatis
    // maks 1x/6 jam (lihat UpdateManager.kt).
    LaunchedEffect(Unit) { UpdateManager.init(context) }
    val metadataCache = remember { MetadataCache(context) }
    val historyStore = remember { HistoryStore(context) }
    val lyricsCache = remember { LyricsCache(context) }
    val settingsStore = remember { SettingsStore(context).also { I18n.pref = it.uiLanguage } }
    var streamQuality by remember { mutableStateOf(settingsStore.quality) }
    // Kualitas efektif sesi ini: bisa diturunkan otomatis saat jaringan
    // tidak cukup (buffering lama), naik lagi untuk lagu berikutnya
    // saat buffer sehat. Pilihan pengguna di Pengaturan tidak diubah.
    var effectiveQuality by remember { mutableStateOf(settingsStore.quality) }
    var downloadQuality by remember {
        mutableStateOf(settingsStore.downloadQuality)
    }
    var showSettings by remember { mutableStateOf(false) }
    // Naik sesudah hapus-semua-data: Pengaturan di-remount supaya
    // state lokalnya (EQ, bahasa) tidak menampilkan nilai lama.
    var settingsResetKey by remember { mutableIntStateOf(0) }
    var showHelp by remember { mutableStateOf(false) }
    var showCarMode by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    // Layar tetap menyala khusus layar lirik (default ON, persisten).
    var lyricsKeepScreenOn by remember {
        mutableStateOf(settingsStore.lyricsKeepScreenOn)
    }
    fun setLyricsKeepScreenOn(value: Boolean) {
        lyricsKeepScreenOn = value
        settingsStore.lyricsKeepScreenOn = value
    }
    // Crossfade antar-lagu (detik, 0 = mati/gapless biasa).
    var crossfadeSeconds by remember {
        mutableIntStateOf(settingsStore.crossfadeSeconds)
    }
    fun setCrossfadeSeconds(value: Int) {
        crossfadeSeconds = value.coerceIn(0, 12)
        settingsStore.crossfadeSeconds = crossfadeSeconds
    }
    var showSleepDialog by remember { mutableStateOf(false) }
    // Durasi fade sleep timer (5/10/20 dtk, persisten, default 5).
    var sleepFadeSeconds by remember {
        mutableIntStateOf(settingsStore.sleepFadeSeconds)
    }
    // Denyut 1 detik untuk label hitung mundur sleep timer.
    var sleepNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            sleepNowMs = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val sleepActive = SleepTimer.active
    val sleepLabel = when {
        SleepTimer.endOfTrack -> t("akhir lagu")
        sleepActive -> {
            val totalSec = (SleepTimer.remainingMs() + 999) / 1000
            if (totalSec >= 3600) "%d:%02d:%02d".format(totalSec / 3600, (totalSec % 3600) / 60, totalSec % 60)
            else "%02d:%02d".format(totalSec / 60, totalSec % 60)
        }
        else -> null
    }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var tab by remember { mutableIntStateOf(0) } // 0 Beranda, 1 Cari, 2 Playlist, 3 Lokal, 4 Unduhan
    var query by remember { mutableStateOf("") }
    var lastQuery by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var searchedOnce by remember { mutableStateOf(false) }

    // Playlist lokal persisten (termasuk "Lagu Disukai" di posisi pertama).
    var playlists by remember { mutableStateOf(store.load()) }
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
    var addToPlaylistSong by remember { mutableStateOf<Song?>(null) }
    var createRequest by remember { mutableStateOf<CreatePlaylistRequest?>(null) }
    var renameTarget by remember { mutableStateOf<Playlist?>(null) }
    var deleteTarget by remember { mutableStateOf<Playlist?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }

    // Unduhan offline dari DownloadEngine (persisten + foreground service).
    val downloads = DownloadEngine.records
    val downloadStates = DownloadEngine.states
    var deleteAllDownloadsTarget by remember { mutableStateOf(false) }
    // Toast dari mesin unduhan (selesai/gagal/batal) tampil di UI.
    LaunchedEffect(DownloadEngine.event) {
        DownloadEngine.event?.let { toast = it.second }
    }

    // Riwayat putar persisten + Mix Harian Beranda + lirik lagu berjalan.
    var playHistory by remember { mutableStateOf(historyStore.load()) }
    var clearHistoryTarget by remember { mutableStateOf(false) }
    // Sembunyikan lagu/artis + sinyal skip cepat: umpan balik negatif
    // persisten untuk Mix + radio (lihat HiddenStore.kt/HistoryStore.kt).
    val hiddenStore = remember { HiddenStore(context) }
    var hidden by remember { mutableStateOf(hiddenStore.load()) }
    val skipStore = remember { SkipStore(context) }
    var skipSignals by remember { mutableStateOf(skipStore.load()) }
    // Pelacakan dengar nyata lagu berjalan: riwayat hanya tercatat
    // >=30 dtk atau >=50% durasi; skip <10 dtk jadi sinyal skip.
    var trackVideoId by remember { mutableStateOf<String?>(null) }
    var trackListenedMs by remember { mutableLongStateOf(0L) }
    var trackCounted by remember { mutableStateOf(false) }
    // Mix Harian: stabil sepanjang hari (lihat DailyMix.kt). Tidak
    // diregenerasi hanya karena pengguna memutar lagu lain.
    val dailyMixStore = remember { DailyMixStore(context) }
    var dailyMix by remember { mutableStateOf<DailyMix?>(null) }
    var dailyMixLoading by remember { mutableStateOf(false) }
    var dailyMixNote by remember { mutableStateOf<String?>(null) }
    var currentLyrics by remember { mutableStateOf<Lyrics?>(null) }
    var lyricsForVideoId by remember { mutableStateOf<String?>(null) }
    var lyricsLoading by remember { mutableStateOf(false) }
    var lyricsError by remember { mutableStateOf<String?>(null) }
    var lyricsRetry by remember { mutableIntStateOf(0) }

    // Antrean ala Spotify: konteks putar (hasil cari/playlist) + ekor
    // lagu terkait yang diambil otomatis dan diisi ulang (radio).
    var queue by remember { mutableStateOf<List<QueueEntry>>(emptyList()) }
    var queueLabel by remember { mutableStateOf("") }
    var currentIndex by remember { mutableIntStateOf(-1) }
    var plannedNext by remember { mutableStateOf<Int?>(null) }
    var shuffleOn by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) } // 0 mati, 1 semua, 2 satu
    val history = remember { mutableStateListOf<Int>() }
    // Indeks queue dari tiap item yang benar-benar ada di player (jendela
    // [sebelumnya, sekarang, berikutnya-terencana], tidak harus berurutan).
    val windowIndices = remember { mutableStateListOf<Int>() }
    var relatedLoading by remember { mutableStateOf(false) }
    var relatedError by remember { mutableStateOf<String?>(null) }
    // Seed radio yang fetch-nya SUDAH sukses (ditandai sesudah sukses,
    // bukan sebelum — dulu fetch gagal mengunci radio selamanya).
    val refillSeeds = remember { mutableSetOf<String>() }
    // Jangkar konteks awal radio: refill ditambatkan ke lagu konteks
    // ini, bukan ekor antrean hasil related (anti drift genre).
    var radioAnchor by remember { mutableStateOf<Song?>(null) }
    var radioRetryJob by remember { mutableStateOf<Job?>(null) }
    // Shuffle bag (id lagu tersisa, urutan core): tidak mengulang
    // sampai bag habis. Id-based supaya tahan pangkas/append antrean.
    val shuffleBag = remember { mutableStateListOf<String>() }
    var shuffleBagReady by remember { mutableStateOf(false) }
    var queueGen by remember { mutableIntStateOf(0) }

    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var resolvingVideoId by remember { mutableStateOf<String?>(null) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var showPlayer by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var windowJob by remember { mutableStateOf<Job?>(null) }
    var suppressHistoryOnce by remember { mutableStateOf(false) }
    val streamClientByVideo = remember { mutableStateMapOf<String, String>() }
    val triedClients = remember { mutableMapOf<String, MutableSet<String>>() }
    var bufferingNotice by remember { mutableStateOf<String?>(null) }
    // Lagu lokal yang gagal beruntun (file hilang/izin dicabut): lewati
    // otomatis tapi terbatas, jangan loop tanpa henti di antrean rusak.
    var localFailStreak by remember { mutableIntStateOf(0) }

    val currentSong = queue.getOrNull(currentIndex)?.song
    val selectedPlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }

    // Sambutan sekali-tampil untuk pengguna yang benar-benar baru.
    // Pengguna lama (sudah ada riwayat/isi playlist) tidak diganggu;
    // sambutan tetap bisa dibuka lagi dari Bantuan.
    var showWelcome by remember {
        mutableStateOf(
            !settingsStore.onboardingSeen &&
                playHistory.isEmpty() &&
                playlists.all { it.songs.isEmpty() }
        )
    }
    LaunchedEffect(Unit) {
        if (!showWelcome && !settingsStore.onboardingSeen) {
            settingsStore.onboardingSeen = true
        }
    }
    fun closeWelcome() {
        settingsStore.onboardingSeen = true
        showWelcome = false
    }

    // Izin notifikasi ditunda sampai lagu pertama diputar: penjelasan
    // satu kalimat dulu, baru prompt sistem bila pengguna setuju.
    // Sekali ditampilkan saja; minta ulang lewat Pengaturan.
    var showNotificationExplain by remember { mutableStateOf(false) }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* hasil apa pun: jalur berikutnya ada di Pengaturan */ }
    LaunchedEffect(isPlaying) {
        if (isPlaying && Build.VERSION.SDK_INT >= 33 &&
            !settingsStore.notificationPromptShown &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            // Biarkan musik bunyi dulu; bila dijeda sebelum jeda ini
            // selesai, efek batal dan dicoba lagi di putaran berikut.
            delay(1_500)
            showNotificationExplain = true
        }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2600)
            toast = null
        }
    }

    // --- Playlist -----------------------------------------------------------
    fun updatePlaylists(new: List<Playlist>) {
        playlists = new
        scope.launch(Dispatchers.IO) { store.save(new) }
    }

    fun isLiked(song: Song): Boolean =
        playlists.firstOrNull { it.liked }?.songs?.any { it.videoId == song.videoId } == true

    fun toggleLike(song: Song) {
        val liked = isLiked(song)
        updatePlaylists(playlists.map { pl ->
            if (!pl.liked) pl
            else if (liked) pl.copy(songs = pl.songs.filter { it.videoId != song.videoId })
            else pl.copy(songs = pl.songs + song)
        })
        toast = if (liked) t("Dihapus dari Lagu Disukai") else t("Ditambahkan ke Lagu Disukai")
    }

    fun addToPlaylist(playlist: Playlist, song: Song) {
        if (playlist.songs.any { it.videoId == song.videoId }) {
            toast = tf("%s sudah ada di %s", song.title, playlist.displayName())
            return
        }
        updatePlaylists(playlists.map {
            if (it.id == playlist.id) it.copy(songs = it.songs + song) else it
        })
        toast = tf("Ditambahkan ke %s", playlist.displayName())
    }

    fun createPlaylist(name: String, pendingSong: Song?) {
        val clean = name.trim().ifBlank { t("Playlist baru") }
        val pl = Playlist(
            id = "pl-${System.currentTimeMillis()}",
            name = clean,
            songs = listOfNotNull(pendingSong),
        )
        updatePlaylists(playlists + pl)
        toast = if (pendingSong != null) tf("Playlist %s dibuat, lagu ditambahkan", clean)
        else tf("Playlist %s dibuat", clean)
    }

    // --- Cadangan (ekspor/impor JSON via SAF + share sheet) ---------------
    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val json = withContext(Dispatchers.IO) {
                        buildBackupJson(playlists, playHistory, settingsStore)
                    }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use {
                            it.write(json.toByteArray(Charsets.UTF_8))
                        } ?: error(t("tidak bisa membuka file tujuan"))
                    }
                    toast = t("Cadangan tersimpan (playlist, riwayat, pengaturan)")
                } catch (e: Exception) {
                    toast = localizedError(e, "Ekspor cadangan gagal.")
                }
            }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val text = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use {
                            it.readBytes().toString(Charsets.UTF_8)
                        } ?: error(t("tidak bisa membaca file"))
                    }
                    val backup = parseBackupJson(text)
                    val merged = mergeBackup(playlists, playHistory, backup)
                    updatePlaylists(merged.playlists)
                    playHistory = merged.history
                    scope.launch(Dispatchers.IO) { historyStore.save(merged.history) }
                    backup.quality?.let {
                        streamQuality = it
                        effectiveQuality = it
                        settingsStore.quality = it
                    }
                    if (backup.downloadQualitySet) {
                        downloadQuality = backup.downloadQuality
                        settingsStore.downloadQuality = backup.downloadQuality
                    }
                    backup.lyricsKeepScreenOn?.let { setLyricsKeepScreenOn(it) }
                    backup.crossfadeSeconds?.let { setCrossfadeSeconds(it) }
                    backup.themeMode?.let { onThemeModeChange(it) }
                    backup.eq?.let { eq ->
                        settingsStore.saveEq(eq)
                        PlaybackService.instance?.applyEqSettings(eq)
                    }
                    toast = tf("Cadangan digabung: %d lagu baru, %d playlist baru, %d riwayat digabung (tanpa duplikat)", merged.songsAdded, merged.playlistsAdded, merged.historyMerged)
                } catch (e: Exception) {
                    toast = localizedError(e, "Impor cadangan gagal.")
                }
            }
        }
    }

    // --- Unduhan offline (DownloadEngine + foreground service) -------------
    fun localFileFor(song: Song): File? = DownloadEngine.localFileFor(song)

    fun downloadStateFor(song: Song): DownloadState? = downloadStates[song.videoId]

    fun enqueueDownloads(songs: List<Song>) {
        // Lagu lokal sudah ada di HP; mengunduhnya tidak masuk akal.
        val online = songs.filter { !it.isLocal }
        if (online.isEmpty()) {
            if (songs.isNotEmpty()) {
                toast = t("Lagu lokal sudah ada di HP — tidak perlu diunduh")
            }
            return
        }
        if (online.size < songs.size) {
            toast = tf("%d lagu lokal dilewati (sudah di HP)", songs.size - online.size)
        }
        DownloadEngine.enqueue(context, online, downloadQuality ?: streamQuality)
    }

    fun deleteDownload(song: Song) {
        if (currentSong?.videoId == song.videoId && isPlaying) {
            toast = t("Lagu ini sedang diputar — jeda dulu sebelum menghapus unduhannya")
            return
        }
        DownloadEngine.deleteDownload(song)
    }

    fun deleteAllDownloads() {
        val keepId = currentSong?.videoId?.takeIf { isPlaying }
        DownloadEngine.deleteAllDownloads(keepId)
    }

    // --- Antrean ------------------------------------------------------------
    /** Isi ulang shuffle bag dari antrean saat ini lewat core. */
    fun refillShuffleBag() {
        val currentId = queue.getOrNull(currentIndex)?.song?.videoId
        val order = CoreAlgo.shuffleBagOrder(
            queue.map { it.song },
            currentId,
            System.nanoTime() xor (queueGen.toLong() shl 32),
        )
        shuffleBag.clear()
        shuffleBag.addAll(order.map { it.videoId }.filter { it != currentId })
        shuffleBagReady = true
    }

    fun resetShuffleBag() {
        shuffleBag.clear()
        shuffleBagReady = false
    }

    /**
     * Lagu berikutnya terencana. Shuffle = bag core: tiap lagu tepat
     * sekali sebelum berulang, repeat dihormati (1 = bag diisi ulang
     * saat habis, 2 = lagu ini lagi, 0 = berhenti saat bag habis —
     * radio related yang kemudian menambah lagu ke bag).
     */
    fun computePlannedNext(): Int? {
        if (currentIndex < 0 || queue.isEmpty()) return null
        if (shuffleOn) {
            if (repeatMode == 2) return currentIndex
            // Rencana yang sudah diambil dari bag tidak diambil ulang
            // hanya karena fungsi ini dipanggil lagi (toggle repeat dll).
            plannedNext?.let { planned ->
                if (planned != currentIndex && planned in queue.indices) {
                    return planned
                }
            }
            if (!shuffleBagReady) refillShuffleBag()
            val queueIds = queue.map { it.song.videoId }.toSet()
            while (shuffleBag.isNotEmpty() && shuffleBag.first() !in queueIds) {
                shuffleBag.removeAt(0)
            }
            if (shuffleBag.isEmpty()) {
                if (repeatMode != 1 || queue.size <= 1) return null
                refillShuffleBag()
                if (shuffleBag.isEmpty()) return null
            }
            val nextId = shuffleBag.removeAt(0)
            return queue.indexOfFirst { it.song.videoId == nextId }
                .takeIf { it >= 0 }
        }
        if (currentIndex + 1 < queue.size) return currentIndex + 1
        if (repeatMode == 1 && queue.size > 1) return 0
        return null
    }

    /** Lagu baru masuk antrean (radio) ikut bag bila shuffle menyala. */
    fun extendShuffleBag(newSongs: List<Song>) {
        if (!shuffleOn || !shuffleBagReady || newSongs.isEmpty()) return
        val currentId = queue.getOrNull(currentIndex)?.song?.videoId
        val order = CoreAlgo.shuffleBagOrder(
            newSongs, currentId, System.nanoTime(),
        )
        shuffleBag.addAll(order.map { it.videoId }.filter { it != currentId })
    }

    /**
     * Akhiri pelacakan lagu berjalan. Skip manual sebelum 10 detik
     * didengar (dan belum tercatat riwayat) = sinyal skip persisten.
     */
    fun finalizeTrack(manualSkip: Boolean) {
        val id = trackVideoId
        if (manualSkip && id != null && !trackCounted &&
            isQuickSkip(trackListenedMs)
        ) {
            val song = queue.firstOrNull { it.song.videoId == id }?.song
            if (song != null && !song.isLocal) {
                val updated = recordSkipSignal(skipSignals, id)
                skipSignals = updated
                scope.launch(Dispatchers.IO) { skipStore.save(updated) }
            }
        }
        trackVideoId = null
        trackListenedMs = 0L
        trackCounted = false
    }

    /** Mulai pelacakan lagu yang baru bunyi (instance baru). */
    fun beginTrack(videoId: String) {
        trackVideoId = videoId
        trackListenedMs = 0L
        trackCounted = false
    }

    fun persistHidden(new: HiddenState) {
        hidden = new
        scope.launch(Dispatchers.IO) { hiddenStore.save(new) }
        // Mix yang sedang tampil langsung dibersihkan dari yang
        // disembunyikan; radio berikutnya dikurasi core dengan daftar ini.
        dailyMix?.let { mix ->
            val kept = mix.entries.filter { !new.isHidden(it.song) }
            if (kept.size != mix.entries.size) {
                dailyMix = mix.copy(entries = kept)
            }
        }
    }

    fun hideSong(song: Song) {
        if (song.isLocal) return
        persistHidden(hidden.hideSong(song))
        toast = tf(
            "%s disembunyikan dari Mix & radio. Batalkan di Pengaturan.",
            song.title,
        )
    }

    fun hideArtist(song: Song) {
        if (song.isLocal) return
        val artist = hiddenArtistDisplay(song.artist)
        if (artist.isBlank()) return
        persistHidden(hidden.hideArtist(song.artist))
        toast = tf(
            "Artis %s disembunyikan dari Mix & radio. Batalkan di Pengaturan.",
            artist,
        )
    }

    fun desiredPrev(): Int? =
        history.lastOrNull() ?: if (!shuffleOn && currentIndex > 0) currentIndex - 1 else null

    /**
     * Selaraskan jendela player dengan antrean: item sebelumnya dan lagu
     * berikutnya yang terencana (prefetch resolve-nya sekalian, jadi next
     * nyaris instan) tanpa me-resolve seluruh antrean.
     */
    fun syncWindow() {
        val c = controller ?: return
        if (currentIndex < 0) return
        val curPos = windowIndices.indexOf(currentIndex)
        if (curPos < 0) return
        // Buang item sesudah sekarang yang bukan lagi rencana berikutnya
        // (mis. shuffle baru dinyalakan/dimatikan).
        while (windowIndices.size > curPos + 1 && windowIndices.last() != plannedNext) {
            c.removeMediaItem(windowIndices.lastIndex)
            windowIndices.removeAt(windowIndices.lastIndex)
        }
        val wantPrev = desiredPrev()
        val wantNext = plannedNext
        val needPrev = wantPrev != null && wantPrev !in windowIndices
        val needNext = wantNext != null && wantNext !in windowIndices
        if (!needPrev && !needNext) return
        windowJob?.cancel()
        val gen = generation
        windowJob = scope.launch {
            runCatching {
                if (needPrev && wantPrev != null) {
                    val song = queue.getOrNull(wantPrev)?.song ?: return@runCatching
                    val (item, info) = mediaItemFor(song, localFile = localFileFor(song), quality = effectiveQuality)
                    if (info != null) streamClientByVideo[song.videoId] = info.clientName
                    if (gen == generation && wantPrev !in windowIndices) {
                        c.addMediaItem(0, item)
                        windowIndices.add(0, wantPrev)
                    }
                }
                if (needNext && wantNext != null) {
                    val song = queue.getOrNull(wantNext)?.song ?: return@runCatching
                    val (item, info) = mediaItemFor(song, localFile = localFileFor(song), quality = effectiveQuality)
                    if (info != null) streamClientByVideo[song.videoId] = info.clientName
                    if (gen == generation && plannedNext == wantNext &&
                        wantNext !in windowIndices
                    ) {
                        c.addMediaItem(item)
                        windowIndices.add(wantNext)
                    }
                }
            } // gagal prefetch tidak fatal: next manual resolve ulang
            // Prefetch resolve lagu sesudah berikutnya ke cache Rust, ditunda
            // supaya tidak berebut jaringan dengan lagu yang sedang bunyi.
            delay(3_000)
            val after = plannedNext?.let { if (shuffleOn) null else it + 1 }
            val afterSong = after?.let { queue.getOrNull(it)?.song }
            // Lagu terunduh tidak perlu dipanaskan resolve-nya (hemat kuota).
            if (gen == generation && afterSong != null && !afterSong.isLocal &&
                localFileFor(afterSong) == null && !DownloadEngine.isWorking
            ) {
                runCatching { withContext(Dispatchers.IO) { resolveStreamQuality(afterSong.videoId, effectiveQuality.core) } }
            }
        }
    }

    /**
     * Pangkas antrean yang sudah sangat panjang: buang lagu related
     * yang jauh di belakang posisi sekarang. Semua indeks (sekarang,
     * rencana, riwayat lompat, jendela player) digeser bersama; bag
     * shuffle berbasis id jadi tidak terpengaruh.
     */
    fun pruneQueue() {
        if (queue.size <= 120 || currentIndex <= 20) return
        val drop = minOf(currentIndex - 10, queue.size - 80)
        if (drop <= 0) return
        queue = queue.drop(drop)
        currentIndex -= drop
        plannedNext = plannedNext?.minus(drop)?.takeIf { it >= 0 }
        val keptHistory = history.map { it - drop }.filter { it >= 0 }
        history.clear()
        history.addAll(keptHistory)
        val keptWindow = windowIndices.map { it - drop }.filter { it >= 0 }
        windowIndices.clear()
        windowIndices.addAll(keptWindow)
    }

    /**
     * Ambil ekor related untuk radio. Seed ditandai HANYA sesudah fetch
     * sukses (dulu sebelum fetch: sekali gagal, radio mati senyap
     * selamanya). Gagal = retry terbatas dengan backoff, lalu pesan
     * jujur + percobaan ulang terjadwal; seed tetap belum terpakai.
     * Hasil dikurasi core (batas/spacing artis, dedup versi, filter
     * durasi, tersembunyi + sering diskip dikeluarkan).
     * [chain] membatasi lompatan ke seed alternatif bila hasil kosong.
     */
    /**
     * Seed radio berikutnya, ditambatkan ke konteks awal: jangkar
     * konteks dulu, lalu lagu sekarang, lalu lagu konteks terdekat —
     * ekor related hanya pilihan terakhir (anti drift genre). Seed
     * yang fetch-nya sudah sukses dilewati.
     */
    fun nextRadioSeed(exclude: String? = null): Song? {
        val candidates = mutableListOf<Song>()
        radioAnchor?.let { candidates += it }
        queue.getOrNull(currentIndex)?.song?.let { candidates += it }
        // Lagu konteks (bukan related) terdekat dari posisi sekarang.
        candidates += queue.withIndex()
            .filter { !it.value.related }
            .sortedBy { kotlin.math.abs(it.index - currentIndex) }
            .map { it.value.song }
        // Pilihan terakhir: lagu online terakhir di antrean.
        queue.lastOrNull { !it.song.isLocal }?.song?.let { candidates += it }
        return candidates.firstOrNull {
            !it.isLocal && it.videoId != exclude &&
                it.videoId !in refillSeeds
        }
    }

    fun fetchRelatedTail(
        seed: Song,
        gen: Int,
        initial: Boolean,
        chain: Int = 0,
    ) {
        // Lagu lokal tidak punya lagu terkait di YouTube Music: antrean
        // berhenti di akhir konteks (atau repeat), tanpa radio karangan.
        if (seed.isLocal) {
            relatedLoading = false
            relatedError = null
            return
        }
        relatedLoading = true
        scope.launch {
            var lastError: Exception? = null
            var related: List<Song>? = null
            // Retry terbatas: 3 percobaan, backoff 2/5/12 detik.
            for (attempt in 0..2) {
                try {
                    related = withContext(Dispatchers.IO) {
                        metadataCache.related(seed.videoId)
                            ?: relatedSongs(seed.videoId).also {
                                metadataCache.putRelated(seed.videoId, it)
                            }
                    }
                    break
                } catch (e: Exception) {
                    lastError = e
                    if (gen != queueGen) return@launch
                    if (attempt < 2) delay(listOf(2_000L, 5_000L, 12_000L)[attempt])
                }
            }
            if (gen != queueGen) return@launch
            if (related == null) {
                // Gagal total: seed TIDAK ditandai, pesan jujur, dan
                // satu percobaan ulang terjadwal supaya radio pulih
                // sendiri saat jaringan kembali — bukan mati senyap.
                relatedLoading = false
                relatedError = tf(
                    "Lagu terkait belum bisa dimuat (%s). Akan dicoba lagi otomatis.",
                    localizedError(lastError, "koneksi bermasalah"),
                )
                radioRetryJob?.cancel()
                radioRetryJob = scope.launch {
                    delay(45_000)
                    if (gen == queueGen) fetchRelatedTail(seed, gen, initial)
                }
                return@launch
            }
            // Fetch sukses: barulah seed ditandai terpakai.
            refillSeeds.add(seed.videoId)
            val known = queue.map { it.song.videoId }.toSet()
            val freshSongs = CoreAlgo.curate(
                candidates = related,
                excludeIds = known + skipExcludedIds(skipSignals),
                // Judul sama dengan lagu pemicu/antrean saat ini dan
                // duplikat judul dalam batch ditolak core.
                excludeSongs = queue.map { it.song },
                hiddenIds = hidden.songIds,
                hiddenArtists = hidden.artists,
                limit = 20,
            )
            if (freshSongs.isNotEmpty()) {
                pruneQueue()
                queue = queue + freshSongs.map { QueueEntry(it, related = true) }
                extendShuffleBag(freshSongs)
                relatedError = null
                if (plannedNext == null) plannedNext = computePlannedNext()
                syncWindow()
                // Batch tipis (kandidat judul-berbeda habis): ambil
                // kandidat dari seed alternatif, jangan menunggu
                // antrean kosong dulu.
                val alternate = if (freshSongs.size < 5 && chain < 3) {
                    nextRadioSeed(exclude = seed.videoId)
                } else {
                    null
                }
                if (alternate != null) {
                    fetchRelatedTail(alternate, gen, initial, chain + 1)
                } else {
                    relatedLoading = false
                }
            } else {
                // Semua related sudah dikenal/tersembunyi: coba seed
                // alternatif dari konteks awal (terbatas), jangan diam.
                val alternate = if (chain < 3) nextRadioSeed(exclude = seed.videoId)
                    else null
                if (alternate != null) {
                    fetchRelatedTail(alternate, gen, initial, chain + 1)
                } else {
                    relatedLoading = false
                    relatedError = if (initial) {
                        t("Lagu terkait tidak tersedia untuk lagu ini.")
                    } else {
                        t("Belum ada lagu terkait baru untuk antrean ini. Putar lagu lain untuk melanjutkan radio.")
                    }
                }
            }
        }
    }

    /** Radio tanpa henti: antrean hampir habis -> related dari jangkar konteks. */
    fun maybeRefill() {
        if (repeatMode == 2 || relatedLoading) return
        if (currentIndex < 0 || queue.isEmpty()) return
        if (queue.size - 1 - currentIndex > 3) return
        val seed = nextRadioSeed() ?: return
        fetchRelatedTail(seed, queueGen, initial = false)
    }

    fun playAt(index: Int, pushHistory: Boolean = true) {
        val c = controller ?: return
        val song = queue.getOrNull(index)?.song ?: return
        if (currentIndex >= 0 && currentIndex != index) {
            // Lompat manual dari lagu yang baru sebentar bunyi = skip.
            finalizeTrack(manualSkip = pushHistory)
            shuffleBag.remove(song.videoId)
        }
        if (pushHistory && currentIndex >= 0 && currentIndex != index) {
            history.add(currentIndex)
        }
        generation++
        val gen = generation
        resolvingVideoId = song.videoId
        playerError = null
        scope.launch {
            try {
                val (item, info) = mediaItemFor(song, localFile = localFileFor(song), quality = effectiveQuality)
                if (info != null) streamClientByVideo[song.videoId] = info.clientName
                else streamClientByVideo.remove(song.videoId)
                if (gen != generation) return@launch
                c.repeatMode = if (repeatMode == 2) Player.REPEAT_MODE_ONE
                else Player.REPEAT_MODE_OFF
                c.setMediaItem(item)
                c.prepare()
                c.play()
                windowIndices.clear()
                windowIndices.add(index)
                currentIndex = index
                plannedNext = computePlannedNext()
                syncWindow()
                maybeRefill()
            } catch (e: Exception) {
                if (gen == generation) {
                    playerError = tf("Gagal memutar %s: %s", song.title, localizedError(e, "Gagal memutar lagu ini."))
                }
            } finally {
                if (gen == generation) resolvingVideoId = null
            }
        }
    }

    /**
     * Putar dari konteks (hasil cari/playlist/disukai) + ekor lagu
     * terkait. [searchContext] hanya untuk hasil pencarian: sisa
     * antrean sesudah lagu terpilih dibersihkan core dari judul
     * sama dengan terpilih + duplikat judul. Playlist buatan
     * pengguna tidak diubah isinya.
     */
    fun playContext(
        songs: List<Song>,
        index: Int,
        label: String,
        searchContext: Boolean = false,
    ) {
        if (songs.isEmpty()) return
        queueGen++
        val gen = queueGen
        val contextSongs = if (searchContext) {
            CoreAlgo.searchQueue(songs, index.coerceIn(0, songs.lastIndex))
        } else {
            songs
        }
        queue = contextSongs.distinctBy { it.videoId }.map { QueueEntry(it) }
        queueLabel = label
        history.clear()
        relatedError = null
        refillSeeds.clear()
        radioRetryJob?.cancel()
        resetShuffleBag()
        plannedNext = null
        val start = index.coerceIn(0, queue.lastIndex)
        val seed = queue[start].song
        // Jangkar radio = lagu konteks awal; seed ditandai hanya
        // sesudah fetch related-nya sukses (lihat fetchRelatedTail).
        radioAnchor = seed
        playAt(start, pushHistory = false)
        fetchRelatedTail(seed, gen, initial = true)
    }

    fun next() {
        val c = controller ?: return
        val target = plannedNext ?: computePlannedNext()
        if (target == null) {
            if (repeatMode == 1 && queue.size > 1) playAt(0)
            return
        }
        val pos = windowIndices.indexOf(target)
        when {
            pos >= 0 && pos == c.currentMediaItemIndex + 1 -> c.seekToNextMediaItem()
            pos >= 0 -> {
                c.seekTo(pos, 0)
                c.play()
            }
            else -> playAt(target)
        }
    }

    fun prev() {
        val c = controller ?: return
        when {
            c.currentPosition > 3_000 -> c.seekTo(0)
            else -> {
                val target = desiredPrev()
                if (target == null) {
                    c.seekTo(0)
                } else {
                    if (history.lastOrNull() == target) {
                        history.removeAt(history.lastIndex)
                    }
                    val pos = windowIndices.indexOf(target)
                    if (pos >= 0) {
                        suppressHistoryOnce = true
                        c.seekTo(pos, 0)
                        c.play()
                    } else {
                        playAt(target, pushHistory = false)
                    }
                }
            }
        }
    }

    fun toggleShuffle() {
        shuffleOn = !shuffleOn
        resetShuffleBag()
        plannedNext = null
        plannedNext = computePlannedNext()
        syncWindow()
        toast = if (shuffleOn) t("Acak nyala") else t("Acak mati")
    }

    fun cycleRepeat() {
        val wasRepeatOne = repeatMode == 2
        repeatMode = (repeatMode + 1) % 3
        controller?.repeatMode = if (repeatMode == 2) Player.REPEAT_MODE_ONE
        else Player.REPEAT_MODE_OFF
        if (wasRepeatOne) plannedNext = null
        plannedNext = computePlannedNext()
        syncWindow()
        toast = when (repeatMode) {
            1 -> t("Ulangi semua")
            2 -> t("Ulangi lagu ini")
            else -> t("Ulangi mati")
        }
    }

    /**
     * Bersihkan seluruh keadaan putar di UI. Dipakai stop dari UI maupun
     * stop dari luar (notifikasi/Android Auto) supaya tidak ada antrean
     * hantu yang tertinggal sesudah musik berhenti.
     */
    fun clearPlaybackState() {
        generation++
        queueGen++
        windowJob?.cancel()
        windowJob = null
        queue = emptyList()
        queueLabel = ""
        currentIndex = -1
        plannedNext = null
        history.clear()
        windowIndices.clear()
        refillSeeds.clear()
        radioAnchor = null
        radioRetryJob?.cancel()
        resetShuffleBag()
        finalizeTrack(manualSkip = false)
        relatedLoading = false
        relatedError = null
        resolvingVideoId = null
        buffering = false
        isPlaying = false
        positionMs = 0L
        durationMs = 0L
        playerError = null
        bufferingNotice = null
        currentLyrics = null
        lyricsForVideoId = null
        lyricsLoading = false
        lyricsError = null
        showPlayer = false
        showLyrics = false
    }

    /**
     * Hentikan musik total (bukan jeda): posisi kembali 0, antrean
     * dibersihkan, notifikasi + mini-player hilang, service lepas
     * foreground. Sleep timer ikut dibatalkan (tidak ada lagi yang
     * perlu dihentikan nanti). Unduhan TIDAK disentuh — mesin unduhan
     * hidup di service terpisah.
     */
    fun stopPlayback() {
        if (queue.isEmpty() && controller?.mediaItemCount == 0) return
        SleepTimer.cancel()
        val service = PlaybackService.instance
        if (service != null) {
            service.stopPlaybackAndForeground()
        } else {
            controller?.stop()
            controller?.clearMediaItems()
        }
        clearPlaybackState()
        toast = t("Musik dihentikan")
    }

    /**
     * Hapus cache saja (Pengaturan > Penyimpanan & data): sampul,
     * metadata pencarian, cache lirik. Playlist/riwayat/unduhan dan
     * terjemahan lirik permanen tidak disentuh; pemutaran lanjut.
     */
    suspend fun clearAppCache() {
        val freed = withContext(Dispatchers.IO) {
            metadataCache.clear()
            lyricsCache.clear()
            clearCacheFiles(context)
        }
        toast = if (freed > 0) {
            tf("Cache dihapus (%s dibebaskan)", fmtBytes(freed))
        } else {
            t("Cache sudah kosong")
        }
    }

    /**
     * Hapus SEMUA data aplikasi (Pengaturan > Penyimpanan & data),
     * sesudah konfirmasi eksplisit di dialog. Urutan aman:
     * 1. Hentikan pemutaran dulu (file unduhan yang sedang diputar
     *    tidak dihapus dari bawah player) + batalkan timer tidur.
     * 2. Batalkan mesin unduhan/pembaruan, tahan penulisan ulangnya.
     * 3. Reset semua keadaan di memori ke seperti baru (termasuk
     *    tema/bahasa/EQ — tulisan prefs-nya terjadi sebelum langkah
     *    4, jadi ikut terhapus).
     * 4. Hapus file + shared_prefs terakhir.
     * Layar sambutan tampil lagi pada pembukaan berikutnya, sama
     * seperti aplikasi baru dipasang.
     */
    suspend fun wipeAllAppData() {
        SleepTimer.cancel()
        val service = PlaybackService.instance
        if (service != null) {
            service.stopPlaybackAndForeground()
        } else {
            controller?.stop()
            controller?.clearMediaItems()
        }
        clearPlaybackState()
        showPlayer = false
        showLyrics = false
        showCarMode = false

        DownloadEngine.wipeAll()
        UpdateManager.resetForWipe()
        try {
            // Keadaan di memori: seperti aplikasi baru.
            playlists = defaultPlaylists()
            selectedPlaylistId = null
            addToPlaylistSong = null
            createRequest = null
            renameTarget = null
            deleteTarget = null
            playHistory = emptyList()
            clearHistoryTarget = false
            hidden = HiddenState()
            skipSignals = emptyList()
            dailyMix = null
            dailyMixNote = null
            dailyMixLoading = false
            query = ""
            lastQuery = ""
            results = emptyList()
            searching = false
            searchError = null
            searchedOnce = false
            shuffleOn = false
            repeatMode = 0
            controller?.repeatMode = Player.REPEAT_MODE_OFF
            streamQuality = StreamQuality.HIGH
            effectiveQuality = StreamQuality.HIGH
            downloadQuality = null
            lyricsKeepScreenOn = true
            crossfadeSeconds = 0
            sleepFadeSeconds = 5
            I18n.pref = "system"
            onThemeModeChange(ThemeMode.DARK)
            PlaybackService.instance?.applyEqSettings(EqSettings())
            metadataCache.clear()
            lyricsCache.clear()
            WidgetState.clear(context)
            WaveListWidgetUpdater.clearCachedArtwork()

            withContext(Dispatchers.IO) { wipeAppDataFiles(context) }
        } finally {
            DownloadEngine.finishWipe()
        }
        WaveListWidgetUpdater.updateAll(context)
        settingsResetKey++
        toast = t("Semua data aplikasi dihapus. WaveList kembali seperti baru.")
    }

    // Sambungkan MediaController ke PlaybackService.
    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            runCatching { future.get() }.onSuccess { c ->
                controller = c
                isPlaying = c.isPlaying
            }
        }, MoreExecutors.directExecutor())
        onDispose { MediaController.releaseFuture(future) }
    }

    // Listener player + polling posisi.
    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) {
                    queue.getOrNull(currentIndex)?.song?.let {
                        triedClients.remove(it.videoId)
                        // Pelacakan dengar nyata dimulai saat bunyi;
                        // riwayat dicatat polling sesudah ambang
                        // >=30 dtk / >=50% durasi (bukan saat mulai).
                        if (trackVideoId != it.videoId) beginTrack(it.videoId)
                    }
                    localFailStreak = 0
                    bufferingNotice = null
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED && repeatMode == 1 &&
                    queue.size > 1 && currentIndex == queue.lastIndex
                ) {
                    playAt(0)
                }
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                // Stop dari luar UI (tombol stop notifikasi / Android
                // Auto): player kosong, jadi antrean UI ikut dibersihkan
                // supaya mini-player tidak menampilkan lagu hantu.
                if (item == null) {
                    if (queue.isNotEmpty()) clearPlaybackState()
                    return
                }
                val idx = windowIndices.getOrNull(c.currentMediaItemIndex)
                    ?: queue.indexOfFirst { it.song.videoId == item?.mediaId }
                if (idx >= 0 && idx == currentIndex &&
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                ) {
                    // Repeat satu: putaran baru lagu sama, pelacakan
                    // dengar mulai dari nol lagi.
                    finalizeTrack(manualSkip = false)
                    queue.getOrNull(idx)?.song?.let { beginTrack(it.videoId) }
                }
                if (idx >= 0 && idx != currentIndex) {
                    // Next manual (tombol/notifikasi) sebelum 10 dtk
                    // didengar = sinyal skip; transisi otomatis sesudah
                    // lagu selesai bukan skip.
                    finalizeTrack(
                        manualSkip = reason ==
                            Player.MEDIA_ITEM_TRANSITION_REASON_SEEK,
                    )
                    queue.getOrNull(idx)?.song?.let { song ->
                        beginTrack(song.videoId)
                        shuffleBag.remove(song.videoId)
                    }
                    if (suppressHistoryOnce) {
                        suppressHistoryOnce = false
                    } else if (currentIndex >= 0) {
                        history.add(currentIndex)
                    }
                    currentIndex = idx
                    plannedNext = computePlannedNext()
                    syncWindow()
                    maybeRefill()
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                val http = httpCodeOf(error)
                val song = queue.getOrNull(currentIndex)?.song
                if (song != null && song.isLocal) {
                    // File lokal tidak bisa dibuka: sudah dihapus/dipindah,
                    // format tidak didukung HP, atau izin audio dicabut.
                    // Pesan jujur + lewati ke lagu berikutnya (terbatas
                    // beruntun supaya antrean yang semuanya rusak tidak
                    // berputar tanpa henti).
                    localFailStreak++
                    val target = plannedNext ?: computePlannedNext()
                    if (target != null && localFailStreak <= 5 &&
                        repeatMode != 2
                    ) {
                        playerError = tf("File lokal %s tidak bisa dibuka (mungkin sudah dihapus/dipindah, atau izin audio dicabut) — lagu dilewati.", song.title)
                        playAt(target)
                    } else {
                        playerError = tf("File lokal %s tidak bisa dibuka (mungkin sudah dihapus/dipindah, format tidak didukung, atau izin audio dicabut). Periksa file-nya di tab Lokal.", song.title)
                    }
                    return
                }
                val failedClient = song?.let { streamClientByVideo[it.videoId] }
                // Rantai fallback berurutan sampai bunyi: tiap klien yang
                // gagal (HTTP 403, timeout jaringan, dll) dicatat dan
                // tidak dicoba lagi untuk lagu ini; resolve berikutnya
                // mengecualikan SEMUA klien yang sudah gagal. Dulu hanya
                // satu retry dan hanya untuk error HTTP — error jaringan
                // langsung menyerah tanpa penjelasan yang terlihat.
                val tried = song?.let {
                    triedClients.getOrPut(it.videoId) { mutableSetOf() }
                }
                if (failedClient != null) tried?.add(failedClient)
                val online = song != null && !song.isLocal && localFileFor(song) == null
                if (song != null && online && tried != null && tried.size < 3) {
                    playerError = when {
                        http != null ->
                            t("Lagu belum bisa dimuat — mencoba cara lain…")
                        else ->
                            t("Koneksi bermasalah — mencoba lagi…")
                    }
                    val pos = c.currentPosition.coerceAtLeast(0)
                    val windowIndex = c.currentMediaItemIndex
                    generation++
                    val gen = generation
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                invalidateStream(song.videoId)
                            }
                            val (item, info) = mediaItemFor(
                                song,
                                excludeClientsCsv = tried.joinToString(","),
                                quality = effectiveQuality,
                            )
                            if (gen != generation) return@launch
                            if (info != null) {
                                streamClientByVideo[song.videoId] = info.clientName
                            }
                            c.replaceMediaItem(windowIndex, item)
                            c.prepare()
                            if (pos > 0) c.seekTo(pos)
                            c.play()
                            playerError = null
                            syncWindow()
                        } catch (e: Exception) {
                            if (gen == generation) {
                                playerError = tf("%s belum bisa diputar. %s Ketuk lagu untuk mencoba lagi.", song.title, localizedError(e, "Gagal memutar lagu ini."))
                            }
                        }
                    }
                } else {
                    playerError = when {
                        http != null ->
                            t("Lagu belum bisa diputar saat ini. Periksa koneksi, lalu ketuk lagu untuk mencoba lagi.")
                        else ->
                            t("Lagu belum bisa diputar: koneksi putus atau terlalu lambat. Lagu terunduh tetap bisa diputar tanpa internet dari tab Unduhan.")
                    }
                }
            }
        }
        c.addListener(listener)
        onDispose { c.removeListener(listener) }
    }
    // Ganti kualitas lagu berjalan di tempat (posisi dipertahankan).
    fun switchCurrentQuality(newQuality: StreamQuality, reason: String) {
        val c = controller ?: return
        val song = queue.getOrNull(currentIndex)?.song ?: return
        if (song.isLocal || localFileFor(song) != null) return
        effectiveQuality = newQuality
        val pos = c.currentPosition.coerceAtLeast(0)
        val windowIndex = c.currentMediaItemIndex
        generation++
        val gen = generation
        scope.launch {
            try {
                val (item, info) = mediaItemFor(song, quality = newQuality)
                if (gen != generation) return@launch
                if (info != null) streamClientByVideo[song.videoId] = info.clientName
                c.replaceMediaItem(windowIndex, item)
                c.prepare()
                if (pos > 0) c.seekTo(pos)
                c.play()
                toast = reason
                syncWindow()
            } catch (e: Exception) {
                if (gen == generation) {
                    playerError = localizedError(e, "Gagal mengganti kualitas.")
                }
            }
        }
    }

    LaunchedEffect(controller) {
        var bufferingSinceMs = 0L
        var lastDropMs = 0L
        var lastPollMs = 0L
        while (true) {
            controller?.let { c ->
                positionMs = c.currentPosition.coerceAtLeast(0)
                durationMs = c.duration.coerceAtLeast(0)
                // Akumulasi waktu bunyi nyata (jeda/buffering tidak
                // dihitung, seek tidak menambah) untuk ambang riwayat.
                val nowPoll = System.currentTimeMillis()
                if (c.isPlaying && trackVideoId != null) {
                    val delta = if (lastPollMs == 0L) 250L
                        else (nowPoll - lastPollMs).coerceIn(0L, 1_000L)
                    trackListenedMs += delta
                    val trackSong = queue.getOrNull(currentIndex)?.song
                    if (!trackCounted && trackSong != null &&
                        trackSong.videoId == trackVideoId
                    ) {
                        val dur = if (durationMs > 0) durationMs
                            else trackSong.durationSeconds.toLong() * 1000
                        if (shouldCountPlay(trackListenedMs, dur)) {
                            trackCounted = true
                            val updated = recordPlay(playHistory, trackSong)
                            playHistory = updated
                            scope.launch(Dispatchers.IO) {
                                historyStore.save(updated)
                            }
                        }
                    }
                }
                lastPollMs = nowPoll
                val song = queue.getOrNull(currentIndex)?.song
                val online = song != null && !song.isLocal && localFileFor(song) == null
                val now = System.currentTimeMillis()
                if (buffering && online && c.playWhenReady) {
                    if (bufferingSinceMs == 0L) bufferingSinceMs = now
                    val waited = now - bufferingSinceMs
                    bufferingNotice = when {
                        waited > 5_000 && effectiveQuality != StreamQuality.ULTRA_SAVER ->
                            tf("Memuat… jaringan lambat untuk kualitas %s, sebentar lagi kualitas diturunkan otomatis.", effectiveQuality.label)
                        waited > 5_000 ->
                            t("Memuat… jaringan sangat lambat, bahkan kualitas Sangat hemat belum cukup. Lagu terunduh tetap bisa diputar offline.")
                        else -> null
                    }
                    // Buffering >8 dtk: throughput nyata tidak cukup untuk
                    // kualitas ini (mis. Tinggi butuh ±18 KB/s terus).
                    // Turun satu tingkat, beri tahu pengguna, jangan diam.
                    if (waited > 8_000 && now - lastDropMs > 20_000) {
                        val lower = when (effectiveQuality) {
                            StreamQuality.HIGH -> StreamQuality.SAVER
                            StreamQuality.SAVER -> StreamQuality.ULTRA_SAVER
                            StreamQuality.ULTRA_SAVER -> null
                        }
                        if (lower != null) {
                            lastDropMs = now
                            bufferingSinceMs = now
                            switchCurrentQuality(
                                lower,
                                tf("Jaringan lambat — kualitas diturunkan ke %s supaya musik tetap berjalan", lower.label),
                            )
                        }
                    }
                } else {
                    bufferingSinceMs = 0L
                    if (!buffering) bufferingNotice = null
                    // Buffer sehat lama: kualitas efektif naik lagi untuk
                    // lagu berikutnya (tanpa mengganggu lagu berjalan).
                    val aheadSec = (c.bufferedPosition - c.currentPosition) / 1000
                    if (online && c.isPlaying && aheadSec > 45 &&
                        effectiveQuality != streamQuality
                    ) {
                        effectiveQuality = streamQuality
                    }
                }
            }
            delay(250)
        }
    }

    fun doSearch(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty() || trimmed == lastQuery) return
        lastQuery = trimmed
        searching = true
        searchError = null
        scope.launch {
            // Cache pintar: tampilkan hasil cache seketika, lalu segarkan
            // dari jaringan. Offline pun hasil cache tetap tampil.
            val cached = withContext(Dispatchers.IO) { metadataCache.search(trimmed) }
            if (cached != null && lastQuery == trimmed) {
                results = cached
                searchedOnce = true
            }
            try {
                val fresh = withContext(Dispatchers.IO) { searchSongs(trimmed) }
                withContext(Dispatchers.IO) { metadataCache.putSearch(trimmed, fresh) }
                if (lastQuery == trimmed) {
                    results = fresh
                    searchedOnce = true
                }
            } catch (e: Exception) {
                if (lastQuery == trimmed) {
                    if (cached == null) {
                        searchError = localizedError(e, "Pencarian gagal.")
                        results = emptyList()
                    }
                    searchedOnce = true
                }
            } finally {
                if (lastQuery == trimmed) searching = false
            }
        }
    }

    // Cari otomatis sesudah berhenti mengetik (rasa cepat), Enter tetap bisa.
    LaunchedEffect(query) {
        if (query.trim().length >= 3) {
            delay(600)
            doSearch(query)
        }
    }

    // Lirik lagu berjalan: cache disk dulu (offline tetap tampil),
    // lalu inti Rust. Kegagalan lirik tidak mengganggu putaran.
    LaunchedEffect(currentSong?.videoId, lyricsRetry) {
        val song = currentSong ?: return@LaunchedEffect
        if (lyricsRetry == 0 && lyricsForVideoId == song.videoId &&
            (currentLyrics != null || lyricsLoading)) {
            return@LaunchedEffect
        }
        lyricsForVideoId = song.videoId
        currentLyrics = null
        lyricsError = null
        // Lagu terunduh: lirik permanennya selalu ada offline.
        val saved = if (lyricsRetry == 0) DownloadEngine.savedLyrics(song.videoId) else null
        if (saved != null) {
            if (lyricsForVideoId == song.videoId) currentLyrics = saved
            return@LaunchedEffect
        }
        val cached = if (lyricsRetry == 0) {
            withContext(Dispatchers.IO) { lyricsCache.get(song.videoId) }
        } else null
        if (cached != null) {
            if (lyricsForVideoId == song.videoId) currentLyrics = cached
            return@LaunchedEffect
        }
        lyricsLoading = true
        try {
            val fresh = withContext(Dispatchers.IO) {
                // Lagu lokal: tidak ada videoId YouTube, lirik dicari
                // murni dari judul/artis/durasi file lewat LRCLIB
                // (inti Rust melewati InnerTube untuk id kosong/lokal).
                fetchLyrics(
                    if (song.isLocal) "" else song.videoId,
                    song.title, song.artist,
                    song.durationSeconds,
                )
            }
            withContext(Dispatchers.IO) { lyricsCache.put(song.videoId, fresh) }
            if (downloads.containsKey(song.videoId)) {
                DownloadEngine.saveLyricsForDownload(song.videoId, fresh)
            }
            if (lyricsForVideoId == song.videoId) currentLyrics = fresh
        } catch (e: Exception) {
            if (lyricsForVideoId == song.videoId) {
                lyricsError = t("Lirik tidak tersedia untuk lagu ini.")
            }
        } finally {
            if (lyricsForVideoId == song.videoId) lyricsLoading = false
        }
    }

    // Mix Harian Beranda (0.8.0): dibuat sekali per hari dari seed
    // Lagu Disukai + sering diputar + riwayat terbaru, lalu stabil —
    // memutar lagu lain TIDAK mengubahnya. Ganti hari atau tombol
    // refresh yang membuatnya ulang. Antrean radio related saat
    // memutar tidak berubah.
    val hasMixSeeds = playHistory.any { !it.song.isLocal } ||
        playlists.firstOrNull { it.liked }?.songs?.any { !it.isLocal } == true
    suspend fun ensureDailyMix(force: Boolean) {
        if (dailyMixLoading) return
        val today = mixDateKey()
        val cached = dailyMix ?: withContext(Dispatchers.IO) { dailyMixStore.load() }
        if (cached != null) {
            // Sembunyikan yang sudah disembunyikan pengguna dari mix cache.
            dailyMix = cached.copy(
                entries = cached.entries.filter { !hidden.isHidden(it.song) }
            )
        }
        if (!force && cached != null && isMixFresh(cached.date, today)) {
            dailyMixNote = null
            return
        }
        dailyMixLoading = true
        try {
            val likedSongs = playlists.firstOrNull { it.liked }?.songs ?: emptyList()
            val known = (playHistory.map { it.song.videoId } +
                playlists.flatMap { pl -> pl.songs.map { it.videoId } }).toSet()
            val historySnapshot = playHistory
            val hiddenSnapshot = hidden
            val skipSnapshot = skipSignals
            // Impression kemarin dikecualikan; refresh manual hari ini
            // juga mengecualikan isi mix sekarang supaya terasa baru.
            val yesterdayIds = withContext(Dispatchers.IO) {
                dailyMixStore.impressionIds(mixYesterdayKey(today))
            } + if (force && cached != null && cached.date == today) {
                cached.entries.map { it.song.videoId }.toSet()
            } else {
                emptySet()
            }
            var generated: DailyMix? = null
            if (hasMixSeeds) {
                generated = generateDailyMix(
                    history = historySnapshot,
                    likedSongs = likedSongs,
                    knownIds = known,
                    dateKey = today,
                    // Harian: seed dari tanggal (stabil, beda tiap hari).
                    // Refresh manual: seed waktu sekarang, terasa baru.
                    rngSeed = if (force) System.currentTimeMillis()
                    else mixDateSeed(today),
                    hidden = hiddenSnapshot,
                    skipSignals = skipSnapshot,
                    yesterdayIds = yesterdayIds,
                    fetchRelated = { seed ->
                        // Dijalankan paralel per seed oleh generateDailyMix.
                        withContext(Dispatchers.IO) {
                            metadataCache.related(seed.videoId)
                                ?: relatedSongs(seed.videoId).also {
                                    metadataCache.putRelated(seed.videoId, it)
                                }
                        }
                    },
                )
            }
            if (generated == null) {
                // Cold start / seed belum menghasilkan apa-apa: fallback
                // lagu populer mengikuti bahasa UI, jangan tampil kosong.
                // Alasan per lagu mengajak pengguna menyukai lagu
                // (lihat DailyMix).
                val popular = withContext(Dispatchers.IO) {
                    val queries = when (I18n.lang) {
                        "en" -> listOf("popular songs", "top hits")
                        "zh" -> listOf("热门歌曲", "华语流行歌曲")
                        else -> listOf(
                            "lagu populer indonesia",
                            "top hits indonesia",
                        )
                    }
                    queries.flatMap { q ->
                        try {
                            metadataCache.search(q)
                                ?: searchSongs(q).also {
                                    metadataCache.putSearch(q, it)
                                }
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }.distinctBy { it.videoId }
                }
                generated = withContext(Dispatchers.IO) {
                    coldStartMix(popular, today, hiddenSnapshot, yesterdayIds)
                }
            }
            if (generated != null) {
                dailyMix = generated
                dailyMixNote = if (generated.seeds.isEmpty()) {
                    t("Mix awal dari lagu populer. Sukai lagu yang kamu suka, besok Mix-nya jadi personal untukmu.")
                } else {
                    null
                }
                withContext(Dispatchers.IO) { dailyMixStore.save(generated) }
            } else {
                // Gagal/offline: pertahankan mix terakhir, jangan kosongkan.
                dailyMixNote = if (cached != null) {
                    tf(
                        "Mix dari %s belum bisa diperbarui. Periksa koneksimu, lalu ketuk Muat ulang.",
                        cached.date,
                    )
                } else {
                    t("Mix belum bisa dibuat. Periksa koneksimu, lalu ketuk Muat ulang.")
                }
            }
        } catch (_: Exception) {
            dailyMixNote = if (cached != null) {
                tf(
                    "Mix dari %s belum bisa diperbarui. Periksa koneksimu, lalu ketuk Muat ulang.",
                    cached.date,
                )
            } else {
                t("Mix belum bisa dibuat. Periksa koneksimu, lalu ketuk Muat ulang.")
            }
        } finally {
            dailyMixLoading = false
        }
    }
    // Hanya jalan saat masuk Beranda atau seed pertama muncul; riwayat
    // yang berubah karena memutar lagu tidak memicu regenerasi.
    LaunchedEffect(tab, hasMixSeeds) {
        if (tab == 0) ensureDailyMix(force = false)
    }

    BackHandler(enabled = showLyrics) { showLyrics = false }
    BackHandler(enabled = showPlayer && !showLyrics) { showPlayer = false }
    BackHandler(enabled = showSettings) { showSettings = false }
    BackHandler(enabled = showHelp) { showHelp = false }
    BackHandler(enabled = showWelcome) { closeWelcome() }
    BackHandler(enabled = showImport) { showImport = false }
    BackHandler(enabled = showStats) { showStats = false }
    BackHandler(enabled = showCarMode) { showCarMode = false }
    BackHandler(enabled = !showPlayer && selectedPlaylistId != null) {
        selectedPlaylistId = null
    }

    SharedTransitionLayout {
    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("WaveList", fontWeight = FontWeight.Bold)
                        Text(
                            "WaveList v${remember {
                                UpdateManager.currentVersionName(context)
                            }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (sleepLabel != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable { showSleepDialog = true }
                                .semantics {
                                    contentDescription = t("Atur timer tidur")
                                }
                                .padding(end = 4.dp),
                        ) {
                            GlyphIcon(
                                Glyph.Moon, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                sleepLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { showSettings = true },
                            modifier = Modifier.semantics {
                                contentDescription = t("Pengaturan")
                            },
                        ) {
                            GlyphIcon(Glyph.Gear, Modifier.size(24.dp))
                        }
                        // Titik penanda ada pembaruan menunggu di Pengaturan.
                        if (UpdateManager.updateAvailable) {
                            Box(
                                modifier = Modifier.align(Alignment.TopEnd)
                                    .padding(top = 6.dp, end = 6.dp)
                                    .size(9.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column {
                // Error putar + status buffering lama: tampil di tab mana
                // pun, bukan hanya tab Cari seperti dulu.
                AnimatedVisibility(
                    visible = playerError != null || bufferingNotice != null,
                    enter = slideInVertically(appleSpring()) { it } + fadeIn(tween(220)),
                    exit = slideOutVertically(appleSpring()) { it } + fadeOut(tween(180)),
                ) {
                    Surface(
                        color = if (playerError != null) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            playerError ?: bufferingNotice ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (playerError != null) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.fillMaxWidth()
                                .clickable { playerError = null }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = toast != null,
                    enter = slideInVertically(appleSpring()) { it } + fadeIn(tween(220)),
                    exit = slideOutVertically(appleSpring()) { it } + fadeOut(tween(180)),
                ) {
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(
                            toast ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = currentSong != null && !showPlayer,
                    enter = slideInVertically(appleSpring()) { it } + fadeIn(tween(240)),
                    exit = slideOutVertically(appleSpring()) { it } + fadeOut(tween(200)),
                ) {
                  currentSong?.let { miniSong ->
                    MiniPlayer(
                        song = miniSong,
                        sharedTransitionScope = this@SharedTransitionLayout,
                        animatedVisibilityScope = this,
                        isPlaying = isPlaying,
                        buffering = buffering || resolvingVideoId != null,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        onToggle = {
                            controller?.let { if (it.isPlaying) it.pause() else it.play() }
                        },
                        onNext = { next() },
                        onStop = { stopPlayback() },
                        onOpen = { showPlayer = true },
                    )
                  }
                }
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0; selectedPlaylistId = null },
                        icon = { NavGlyph(Glyph.Home, selected = tab == 0) },
                        label = { NavLabel(t("Beranda")) },
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        icon = { NavGlyph(Glyph.Search, selected = tab == 1) },
                        label = { NavLabel(t("Cari")) },
                    )
                    NavigationBarItem(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        icon = { NavGlyph(Glyph.List, selected = tab == 2) },
                        label = { NavLabel(t("Playlist")) },
                    )
                    NavigationBarItem(
                        selected = tab == 3,
                        onClick = { tab = 3; selectedPlaylistId = null },
                        icon = { NavGlyph(Glyph.Folder, selected = tab == 3) },
                        label = { NavLabel(t("Lokal")) },
                    )
                    NavigationBarItem(
                        selected = tab == 4,
                        onClick = { tab = 4 },
                        icon = { NavGlyph(Glyph.Download, selected = tab == 4) },
                        label = { NavLabel(t("Unduhan")) },
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
          AnimatedContent(
            targetState = tab,
            transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally(appleSpring()) { dir * it / 6 } + fadeIn(tween(260)))
                    .togetherWith(
                        slideOutHorizontally(appleSpring()) { -dir * it / 6 } +
                            fadeOut(tween(200))
                    )
            },
            label = "tab",
          ) { currentTab ->
            if (currentTab == 0) {
              Column(modifier = Modifier.fillMaxSize()) {
                UpdateBanner()
                Box(modifier = Modifier.weight(1f)) {
                HomeScreen(
                    history = playHistory,
                    playlists = playlists,
                    downloadsCount = downloads.size,
                    downloadsBytes = downloads.values.sumOf { it.sizeBytes },
                    dailyMix = dailyMix,
                    dailyMixLoading = dailyMixLoading,
                    dailyMixNote = dailyMixNote,
                    onRefreshDailyMix = {
                        scope.launch { ensureDailyMix(force = true) }
                    },
                    currentVideoId = currentSong?.videoId,
                    isPlaying = isPlaying,
                    resolvingVideoId = resolvingVideoId,
                    isLiked = { isLiked(it) },
                    downloadedIds = downloads.keys,
                    downloadState = { downloadStateFor(it) },
                    onPlaySongs = { songs, index, label -> playContext(songs, index, label) },
                    onToggleLike = { toggleLike(it) },
                    onAddToPlaylist = { addToPlaylistSong = it },
                    onDownload = { enqueueDownloads(listOf(it)) },
                    onOpenPlaylist = { tab = 2; selectedPlaylistId = it.id },
                    onOpenDownloads = { tab = 4 },
                    onOpenLocal = { tab = 3 },
                    onGoSearch = { example ->
                        tab = 1
                        if (example != null) { query = example; doSearch(example) }
                    },
                    onClearHistory = { clearHistoryTarget = true },
                    onOpenStats = { showStats = true },
                    onOpenHelp = { showHelp = true },
                    onHideSong = { hideSong(it) },
                    onHideArtist = { hideArtist(it) },
                )
                }
              }
            } else if (currentTab == 1) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text(t("Cari lagu atau artis…")) },
                            singleLine = true,
                            leadingIcon = { GlyphIcon(Glyph.Search, Modifier.size(22.dp)) },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(
                                        onClick = { query = ""; lastQuery = "" },
                                        modifier = Modifier.semantics {
                                            contentDescription =
                                                t("Bersihkan pencarian")
                                        },
                                    ) {
                                        GlyphIcon(Glyph.Close, Modifier.size(20.dp))
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { doSearch(query) }),
                            shape = RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { doSearch(query) }, enabled = !searching) {
                            Text(t("Cari"), maxLines = 1, softWrap = false)
                        }
                    }

                    if (searching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

                    playerError?.let { err ->
                        Text(
                            err,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }

                    when {
                        searchError != null -> EmptyState(
                            title = t("Pencarian gagal"),
                            body = searchError!!,
                        )
                        results.isEmpty() && !searchedOnce -> EmptyState(
                            title = t("Mau dengar apa hari ini?"),
                            body = t("Ketik judul atau artis, hasilnya langsung bisa diputar.\nLagu terkait akan mengisi antrean otomatis.\nCoba ketuk contoh ini:"),
                            actionLabel = searchExamples().first(),
                            onAction = {
                                val example = searchExamples().first()
                                query = example; doSearch(example)
                            },
                        )
                        results.isEmpty() && searchedOnce && !searching -> EmptyState(
                            title = t("Tidak ketemu"),
                            body = tf("Tidak ada lagu untuk %s. Coba kata lain.", lastQuery),
                        )
                        else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                            itemsIndexed(results, key = { _, s -> s.videoId }) { index, song ->
                                SongRow(
                                    modifier = Modifier.animateItem()
                                        .entrance("search-" + song.videoId, index),
                                    song = song,
                                    isCurrent = currentSong?.videoId == song.videoId,
                                    isPlaying = isPlaying,
                                    resolving = resolvingVideoId == song.videoId,
                                    liked = isLiked(song),
                                    onToggleLike = { toggleLike(song) },
                                    onAddToPlaylist = { addToPlaylistSong = song },
                                    downloaded = downloads.containsKey(song.videoId),
                                    downloadState = downloadStateFor(song),
                                    onDownload = { enqueueDownloads(listOf(song)) },
                                    onHideSong = { hideSong(song) },
                                    onHideArtist = { hideArtist(song) },
                                    onClick = { playContext(results, index, t("Hasil pencarian"), searchContext = true) },
                                )
                            }
                        }
                    }
                }
            } else if (currentTab == 3) {
                LocalLibraryScreen(
                    currentVideoId = currentSong?.videoId,
                    isPlaying = isPlaying,
                    resolvingVideoId = resolvingVideoId,
                    isLiked = { isLiked(it) },
                    onToggleLike = { toggleLike(it) },
                    onAddToPlaylist = { addToPlaylistSong = it },
                    onPlaySongs = { songs, index, label ->
                        playContext(songs, index, label)
                    },
                )
            } else if (currentTab == 4) {
                DownloadsScreen(
                    records = downloads.values.sortedByDescending { it.downloadedAt },
                    downloadStates = downloadStates,
                    queuedSongs = DownloadEngine.items.map { it.song },
                    currentVideoId = currentSong?.videoId,
                    isPlaying = isPlaying,
                    resolvingVideoId = resolvingVideoId,
                    isLiked = { isLiked(it) },
                    onPlay = { index, songs -> playContext(songs, index, t("Unduhan")) },
                    onShufflePlay = { songs ->
                        playContext(songs.shuffled(Random), 0, t("Unduhan (acak)"))
                    },
                    onToggleLike = { toggleLike(it) },
                    onAddToPlaylist = { addToPlaylistSong = it },
                    onRetryDownload = { DownloadEngine.retry(it) },
                    onCancelDownload = { DownloadEngine.cancel(it) },
                    lyricsSavedIds = DownloadEngine.lyricsSavedIds,
                    onDelete = { deleteDownload(it) },
                    onDeleteAll = { deleteAllDownloadsTarget = true },
                    onGoSearch = { tab = 1 },
                )
            } else {
                AnimatedContent(
                    targetState = selectedPlaylistId,
                    transitionSpec = {
                        val opening = targetState != null
                        (slideInHorizontally(appleSpring()) { if (opening) it / 5 else -it / 5 } +
                            fadeIn(tween(260)))
                            .togetherWith(
                                slideOutHorizontally(appleSpring()) {
                                    if (opening) -it / 5 else it / 5
                                } + fadeOut(tween(200))
                            )
                    },
                    label = "playlistDetail",
                ) { playlistId ->
                val detail = playlists.firstOrNull { it.id == playlistId }
                if (detail == null) {
                    PlaylistListScreen(
                        playlists = playlists,
                        onOpen = { selectedPlaylistId = it.id },
                        onCreate = { createRequest = CreatePlaylistRequest() },
                        onImport = { showImport = true },
                    )
                } else {
                    PlaylistDetailScreen(
                        playlist = detail,
                        currentVideoId = currentSong?.videoId,
                        isPlaying = isPlaying,
                        resolvingVideoId = resolvingVideoId,
                        isLiked = { isLiked(it) },
                        onBack = { selectedPlaylistId = null },
                        onPlay = { index -> playContext(detail.songs, index, detail.displayName()) },
                        onShufflePlay = {
                            playContext(
                                detail.songs.shuffled(Random), 0, tf("%s (acak)", detail.displayName()),
                            )
                        },
                        onToggleLike = { toggleLike(it) },
                        onAddToPlaylist = { addToPlaylistSong = it },
                        onRemove = { song ->
                            updatePlaylists(playlists.map { pl ->
                                if (pl.id == detail.id) {
                                    pl.copy(songs = pl.songs.filter {
                                        it.videoId != song.videoId
                                    })
                                } else pl
                            })
                            toast = tf("Dihapus dari %s", detail.displayName())
                        },
                        onRename = { renameTarget = detail },
                        onDelete = { deleteTarget = detail },
                        downloadedIds = downloads.keys,
                        downloadState = { downloadStateFor(it) },
                        onDownloadSong = { enqueueDownloads(listOf(it)) },
                        onDownloadAll = { enqueueDownloads(detail.songs) },
                    )
                }
                } // AnimatedContent playlistDetail
            }
          } // AnimatedContent tab

        }
    }

    // Player penuh + Pengaturan adalah overlay LAYAR PENUH di luar
    // Scaffold: header aplikasi dan bottom nav tertutup total (opak),
    // jadi tidak ada lagi isi tab membayang di belakang player dan
    // tidak ada tab yang terasa tertutup player. Keluar lewat
    // chevron-down / swipe-down / Back kembali ke tab asal.
          AnimatedVisibility(
              visible = showPlayer && currentSong != null,
              enter = slideInVertically(appleSpring()) { it / 3 } + fadeIn(tween(280)),
              exit = slideOutVertically(appleSpring()) { it / 3 } + fadeOut(tween(220)),
          ) {
            currentSong?.let { playerSong ->
              PlayerScreen(
                  song = playerSong,
                  sharedTransitionScope = this@SharedTransitionLayout,
                  animatedVisibilityScope = this,
                  queue = queue,
                  queueLabel = queueLabel,
                  currentIndex = currentIndex,
                  relatedLoading = relatedLoading,
                  relatedError = relatedError,
                  shuffleOn = shuffleOn,
                  repeatMode = repeatMode,
                  liked = isLiked(playerSong),
                  isLiked = { isLiked(it) },
                  isPlaying = isPlaying,
                  buffering = buffering || resolvingVideoId != null,
                  positionMs = positionMs,
                  durationMs = durationMs,
                  onClose = { showPlayer = false },
                  onStop = { stopPlayback() },
                  onToggle = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
                  onNext = { next() },
                  onPrev = { prev() },
                  onSeek = { controller?.seekTo(it) },
                  onToggleShuffle = { toggleShuffle() },
                  onCycleRepeat = { cycleRepeat() },
                  onToggleLike = { toggleLike(playerSong) },
                  onToggleLikeSong = { toggleLike(it) },
                  onAddToPlaylist = { addToPlaylistSong = playerSong },
                  onAddSongToPlaylist = { addToPlaylistSong = it },
                  onJump = { index -> if (index != currentIndex) playAt(index) },
                  downloadedIds = downloads.keys,
                  downloadState = { downloadStateFor(it) },
                  onDownloadSong = { enqueueDownloads(listOf(it)) },
                  onOpenLyrics = { showLyrics = true },
                  sleepLabel = sleepLabel,
                  onSleepTimer = { showSleepDialog = true },
                  onOpenSettings = { showSettings = true },
                  onOpenCarMode = { showCarMode = true },
                  onHideSong = { song ->
                      hideSong(song)
                      if (song.videoId == currentSong?.videoId) next()
                  },
                  onHideArtist = { song ->
                      hideArtist(song)
                      if (song.videoId == currentSong?.videoId) next()
                  },
              )
            }
          }
          AnimatedVisibility(
              visible = showSettings,
              enter = slideInVertically(appleSpring()) { it / 4 } + fadeIn(tween(260)),
              exit = slideOutVertically(appleSpring()) { it / 4 } + fadeOut(tween(200)),
          ) {
            key(settingsResetKey) {
              SettingsScreen(
                  themeMode = themeMode,
                  onThemeModeChange = onThemeModeChange,
                  onClearCache = { clearAppCache() },
                  onWipeAllData = { wipeAllAppData() },
                  quality = streamQuality,
                  downloadQuality = downloadQuality,
                  onDownloadQualityChange = { quality ->
                      downloadQuality = quality
                      settingsStore.downloadQuality = quality
                      toast = if (quality == null) {
                          t("Kualitas unduhan: ikuti kualitas putar online")
                      } else {
                          tf("Kualitas unduhan: %s (unduhan baru)", quality.label)
                      }
                  },
                  onQualityChange = { quality ->
                      streamQuality = quality
                      effectiveQuality = quality
                      settingsStore.quality = quality
                      toast = tf("Kualitas putar online: %s (berlaku untuk lagu berikutnya)", quality.label)
                  },
                  sleepLabel = sleepLabel,
                  onSleepTimer = { showSleepDialog = true },
                  sleepFadeSeconds = sleepFadeSeconds,
                  onSleepFadeChange = { seconds ->
                      sleepFadeSeconds = seconds
                      settingsStore.sleepFadeSeconds = seconds
                      toast = tf("Memudar sebelum timer tidur berhenti: %d detik", seconds)
                  },
                  lyricsKeepScreenOn = lyricsKeepScreenOn,
                  onLyricsKeepScreenOnChange = { setLyricsKeepScreenOn(it) },
                  crossfadeSeconds = crossfadeSeconds,
                  onCrossfadeChange = { setCrossfadeSeconds(it) },
                  onOpenImport = { showSettings = false; showImport = true },
                  onOpenCarMode = {
                      if (currentSong != null) {
                          showSettings = false
                          showCarMode = true
                      } else {
                          toast = t("Putar lagu dulu — mode mobil mengikuti lagu yang sedang diputar")
                      }
                  },
                  onOpenStats = { showSettings = false; showStats = true },
                  onOpenHelp = { showSettings = false; showHelp = true },
                  onExportBackup = {
                      exportBackupLauncher.launch(backupFileName())
                  },
                  onShareBackup = {
                      scope.launch {
                          try {
                              val json = withContext(Dispatchers.IO) {
                                  buildBackupJson(playlists, playHistory, settingsStore)
                              }
                              shareBackupFile(context, json)
                          } catch (e: Exception) {
                              toast = localizedError(e, "Bagikan cadangan gagal.")
                          }
                      }
                  },
                  onImportBackup = {
                      importBackupLauncher.launch(
                          arrayOf("application/json", "text/plain", "*/*")
                      )
                  },
                  hidden = hidden,
                  onUnhideSong = { id ->
                      persistHidden(hidden.unhideSong(id))
                      toast = t("Lagu ditampilkan lagi di Mix & radio.")
                  },
                  onUnhideArtist = { artist ->
                      persistHidden(hidden.unhideArtist(artist))
                      toast = t("Artis ditampilkan lagi di Mix & radio.")
                  },
                  onClose = { showSettings = false },
              )
            }
          }
          AnimatedVisibility(
              visible = showImport,
              enter = slideInVertically(appleSpring()) { it / 4 } + fadeIn(tween(260)),
              exit = slideOutVertically(appleSpring()) { it / 4 } + fadeOut(tween(200)),
          ) {
              PlaylistImportScreen(
                  onClose = { showImport = false },
                  onSave = { name, songs ->
                      val pl = Playlist(
                          id = "pl-${System.currentTimeMillis()}",
                          name = name,
                          songs = songs.distinctBy { it.videoId },
                      )
                      updatePlaylists(playlists + pl)
                      showImport = false
                      tab = 2
                      selectedPlaylistId = pl.id
                      toast = tf("Playlist %s diimpor: %d lagu", name, pl.songs.size)
                  },
              )
          }
          AnimatedVisibility(
              visible = showStats,
              enter = slideInVertically(appleSpring()) { it / 4 } + fadeIn(tween(260)),
              exit = slideOutVertically(appleSpring()) { it / 4 } + fadeOut(tween(200)),
          ) {
              StatsScreen(
                  history = playHistory,
                  onClose = { showStats = false },
                  onPlaySongs = { songs, index, label ->
                      showStats = false
                      playContext(songs, index, label)
                  },
              )
          }
    // Mode mobil: overlay paling atas, layar tetap menyala di dalamnya.
    AnimatedVisibility(
        visible = showCarMode && currentSong != null,
        enter = slideInVertically(appleSpring()) { it / 5 } + fadeIn(tween(320)),
        exit = slideOutVertically(appleSpring()) { it / 5 } + fadeOut(tween(240)),
    ) {
      currentSong?.let { carSong ->
        CarModeScreen(
            song = carSong,
            nextSong = (plannedNext?.let { queue.getOrNull(it) }
                ?: queue.getOrNull(currentIndex + 1))?.song,
            isPlaying = isPlaying,
            buffering = buffering || resolvingVideoId != null,
            liked = isLiked(carSong),
            sleepLabel = sleepLabel,
            onClose = { showCarMode = false },
            onToggle = {
                controller?.let { if (it.isPlaying) it.pause() else it.play() }
            },
            onNext = { next() },
            onPrev = { prev() },
            onToggleLike = { toggleLike(carSong) },
            onStop = {
                showCarMode = false
                stopPlayback()
            },
        )
      }
    }
    AnimatedVisibility(
        visible = showLyrics && currentSong != null,
        enter = slideInVertically(appleSpring()) { it / 5 } + fadeIn(tween(320)),
        exit = slideOutVertically(appleSpring()) { it / 5 } + fadeOut(tween(240)),
    ) {
      currentSong?.let { lyricsSong ->
        LyricsScreen(
            song = lyricsSong,
            lyrics = currentLyrics,
            lyricsLoading = lyricsLoading,
            lyricsError = lyricsError,
            liked = isLiked(lyricsSong),
            isPlaying = isPlaying,
            buffering = buffering || resolvingVideoId != null,
            durationMs = durationMs,
            positionProvider = { positionMs },
            onClose = { showLyrics = false },
            onToggle = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
            onNext = { next() },
            onPrev = { prev() },
            onSeek = { controller?.seekTo(it) },
            onToggleLike = { toggleLike(lyricsSong) },
            keepScreenOn = lyricsKeepScreenOn,
            onRetryLyrics = { lyricsRetry++ },
            onToggleKeepScreenOn = {
                setLyricsKeepScreenOn(!lyricsKeepScreenOn)
                toast = if (lyricsKeepScreenOn) {
                    t("Layar tetap menyala saat lirik dibuka")
                } else {
                    t("Layar mengikuti timeout HP lagi")
                }
            },
        )
      }
    }
    // Bantuan/FAQ: overlay layar penuh dari Beranda/Pengaturan.
    AnimatedVisibility(
        visible = showHelp,
        enter = slideInVertically(appleSpring()) { it / 4 } + fadeIn(tween(260)),
        exit = slideOutVertically(appleSpring()) { it / 4 } + fadeOut(tween(200)),
    ) {
        HelpScreen(
            onClose = { showHelp = false },
            onShowWelcome = { showHelp = false; showWelcome = true },
        )
    }
    // Sambutan pertama buka (sekali tampil) / dibuka lagi dari Bantuan.
    AnimatedVisibility(
        visible = showWelcome,
        enter = fadeIn(tween(300)),
        exit = fadeOut(tween(220)),
    ) {
        WelcomeScreen(onStart = { closeWelcome() })
    }
    } // Box SharedTransition
    } // SharedTransitionLayout

    if (showSleepDialog) {
        SleepTimerDialog(
            activeLabel = sleepLabel,
            onDismiss = { showSleepDialog = false },
            onPickMinutes = { minutes ->
                SleepTimer.armMinutes(minutes)
                showSleepDialog = false
                toast = tf("Timer tidur %d menit — musik berhenti sendiri", minutes)
            },
            onPickEndOfTrack = {
                SleepTimer.armEndOfTrack()
                showSleepDialog = false
                toast = t("Timer tidur: berhenti di akhir lagu ini")
            },
            onCancelTimer = {
                SleepTimer.cancel()
                showSleepDialog = false
                toast = t("Timer tidur dibatalkan")
            },
        )
    }

    if (showNotificationExplain) {
        AlertDialog(
            onDismissRequest = {
                settingsStore.notificationPromptShown = true
                showNotificationExplain = false
            },
            title = { Text(t("Notifikasi pemutar")) },
            text = {
                Text(t("Izinkan notifikasi supaya kamu bisa menjeda, melanjutkan, dan mengganti lagu dari layar kunci dan panel notifikasi."))
            },
            confirmButton = {
                TextButton(onClick = {
                    settingsStore.notificationPromptShown = true
                    showNotificationExplain = false
                    if (Build.VERSION.SDK_INT >= 33) {
                        notificationLauncher.launch(
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    }
                }) { Text(t("Izinkan")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    settingsStore.notificationPromptShown = true
                    showNotificationExplain = false
                }) { Text(t("Nanti")) }
            },
        )
    }

    // --- Dialog -------------------------------------------------------------
    addToPlaylistSong?.let { song ->
        AlertDialog(
            onDismissRequest = { addToPlaylistSong = null },
            title = { Text(t("Tambah ke playlist")) },
            text = {
                Column {
                    Text(
                        tf("%s — %s", song.title, song.artist),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.height(320.dp)) {
                        items(playlists, key = { it.id }) { pl ->
                            val contains = pl.songs.any { it.videoId == song.videoId }
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        addToPlaylist(pl, song)
                                        addToPlaylistSong = null
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PlaylistCover(pl, Modifier.size(44.dp))
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pl.displayName(), fontWeight = FontWeight.Bold)
                                    Text(
                                        if (contains) t("Sudah ada di sini")
                                        else tf("%d lagu", pl.songs.size),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (contains) {
                                    GlyphIcon(
                                        Glyph.Heart, Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    createRequest = CreatePlaylistRequest(song)
                    addToPlaylistSong = null
                }) { Text(t("Buat playlist baru")) }
            },
            dismissButton = {
                TextButton(onClick = { addToPlaylistSong = null }) { Text(t("Batal")) }
            },
        )
    }

    createRequest?.let { req ->
        NameDialog(
            title = t("Buat playlist"),
            initial = "",
            confirmLabel = t("Buat"),
            onDismiss = { createRequest = null },
            onConfirm = { name ->
                createPlaylist(name, req.song)
                createRequest = null
            },
        )
    }

    renameTarget?.let { target ->
        NameDialog(
            title = t("Ganti nama playlist"),
            initial = target.name,
            confirmLabel = t("Simpan"),
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                val clean = name.trim()
                if (clean.isNotEmpty()) {
                    updatePlaylists(playlists.map {
                        if (it.id == target.id) it.copy(name = clean) else it
                    })
                    toast = tf("Nama playlist diganti jadi %s", clean)
                }
                renameTarget = null
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(t("Hapus playlist?")) },
            text = {
                Text(
                    tf("Playlist %s (%d lagu) akan dihapus dari HP ini. Lagunya sendiri tidak ikut hilang dari pencarian.", target.displayName(), target.songs.size)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    updatePlaylists(playlists.filter { it.id != target.id })
                    if (selectedPlaylistId == target.id) selectedPlaylistId = null
                    toast = tf("Playlist %s dihapus", target.displayName())
                    deleteTarget = null
                }) { Text(t("Hapus"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(t("Batal")) }
            },
        )
    }

    if (clearHistoryTarget) {
        AlertDialog(
            onDismissRequest = { clearHistoryTarget = false },
            title = { Text(t("Hapus riwayat putar?")) },
            text = {
                Text(
                    t("Daftar Terakhir diputar, Sering diputar, dan Mix Harian di Beranda akan dikosongkan. Playlist, Lagu Disukai, dan unduhan tidak ikut hilang.")
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    playHistory = emptyList()
                    dailyMix = null
                    dailyMixNote = null
                    scope.launch(Dispatchers.IO) {
                        historyStore.save(emptyList())
                        dailyMixStore.clear()
                    }
                    toast = t("Riwayat putar dihapus")
                    clearHistoryTarget = false
                }) { Text(t("Hapus"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { clearHistoryTarget = false }) { Text(t("Batal")) }
            },
        )
    }

    if (deleteAllDownloadsTarget) {
        val total = downloads.values.sumOf { it.sizeBytes }
        AlertDialog(
            onDismissRequest = { deleteAllDownloadsTarget = false },
            title = { Text(t("Hapus semua unduhan?")) },
            text = {
                Text(
                    tf("%d lagu (%s) akan dihapus dari HP ini. Playlist dan Lagu Disukai tidak ikut hilang; lagu bisa diunduh lagi kapan pun.", downloads.size, fmtBytes(total))
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteAllDownloads()
                    deleteAllDownloadsTarget = false
                }) { Text(t("Hapus semua"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteAllDownloadsTarget = false }) { Text(t("Batal")) }
            },
        )
    }
}

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text(t("Nama playlist…")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (name.isNotBlank()) onConfirm(name) }
                ),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Batal")) }
        },
    )
}

// ---------------------------------------------------------------------------
// Beranda (Tahap 4): terakhir/sering diputar, playlist, rekomendasi
// ---------------------------------------------------------------------------

@Composable
fun HomeSectionHeader(title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        action?.invoke()
    }
}

@Composable
fun HomeScreen(
    history: List<HistoryEntry>,
    playlists: List<Playlist>,
    downloadsCount: Int,
    downloadsBytes: Long,
    dailyMix: DailyMix?,
    dailyMixLoading: Boolean,
    dailyMixNote: String?,
    onRefreshDailyMix: () -> Unit,
    currentVideoId: String?,
    isPlaying: Boolean,
    resolvingVideoId: String?,
    isLiked: (Song) -> Boolean,
    downloadedIds: Set<String>,
    downloadState: (Song) -> DownloadState?,
    onPlaySongs: (List<Song>, Int, String) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onDownload: (Song) -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenLocal: () -> Unit = {},
    onGoSearch: (String?) -> Unit,
    onClearHistory: () -> Unit,
    onOpenStats: () -> Unit = {},
    onOpenHelp: () -> Unit = {},
    onHideSong: (Song) -> Unit = {},
    onHideArtist: (Song) -> Unit = {},
) {
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val greeting = when (hour) {
        in 4..10 -> t("Selamat pagi")
        in 11..14 -> t("Selamat siang")
        in 15..18 -> t("Selamat sore")
        else -> t("Selamat malam")
    }
    val recent = history.take(10)
    val mostPlayed = history.sortedWith(
        compareByDescending<HistoryEntry> { it.playCount }.thenByDescending { it.lastPlayedAt }
    ).take(10)
    val hasLibrary = playlists.any { it.songs.isNotEmpty() } || downloadsCount > 0

    @Composable
    fun songRow(
        song: Song, songs: List<Song>, index: Int, label: String,
        modifier: Modifier = Modifier,
    ) {
        SongRow(
            modifier = modifier,
            song = song,
            isCurrent = currentVideoId == song.videoId,
            isPlaying = isPlaying,
            resolving = resolvingVideoId == song.videoId,
            liked = isLiked(song),
            onToggleLike = { onToggleLike(song) },
            onAddToPlaylist = { onAddToPlaylist(song) },
            downloaded = song.videoId in downloadedIds,
            downloadState = downloadState(song),
            onDownload = { onDownload(song) },
            onHideSong = { onHideSong(song) },
            onHideArtist = { onHideArtist(song) },
            onClick = { onPlaySongs(songs, index, label) },
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WaveListLogo(Modifier.size(52.dp))
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                Text(greeting, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (history.isEmpty()) t("Mau dengar apa hari ini?")
                    else t("Lanjutkan dengar lagu yang kamu sukai."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                }
                TextButton(onClick = onOpenHelp) { Text(t("Bantuan")) }
            }
        }

        if (history.isNotEmpty()) {
            item {
                val stats = remember(history) {
                    computeStats(history, StatsPeriod.ALL)
                }
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable { onOpenStats() }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(
                        Glyph.List, Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            t("Statistik dengarmu"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            tf("±%s · %d putaran%s", fmtMinutes(stats.totalMinutes), stats.totalPlays, stats.favoriteHour?.let { tf(" · jam favorit %02d.00", it) } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GlyphIcon(
                        Glyph.Next, Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (history.isEmpty() && !hasLibrary) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    WaveListLogo(Modifier.size(72.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        t("Berandamu masih kosong"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        t("Cari dan putar satu lagu dulu. Sesudah itu Beranda akan menampilkan terakhir diputar, yang sering diputar, dan Mix Harian dari seleramu."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = { onGoSearch(null) }) { Text(t("Cari lagu")) }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        t("Atau coba contoh ini:"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (example in searchExamples()) {
                            OutlinedButton(onClick = { onGoSearch(example) }) { Text(example) }
                        }
                    }
                }
            }
        }

        if (recent.isNotEmpty()) {
            item {
                HomeSectionHeader(t("Terakhir diputar")) {
                    TextButton(onClick = onClearHistory) {
                        Text(t("Hapus riwayat"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            itemsIndexed(recent, key = { _, e -> "recent-" + e.song.videoId }) { index, entry ->
                songRow(entry.song, recent.map { it.song }, index, t("Terakhir diputar"),
                    Modifier.animateItem().entrance("recent-" + entry.song.videoId, index))
            }
        }

        if (mostPlayed.any { it.playCount > 1 }) {
            item { HomeSectionHeader(t("Sering diputar")) }
            itemsIndexed(mostPlayed, key = { _, e -> "most-" + e.song.videoId }) { index, entry ->
                Column {
                    songRow(entry.song, mostPlayed.map { it.song }, index, t("Sering diputar"),
                        Modifier.animateItem().entrance("most-" + entry.song.videoId, index))
                    Text(
                        tf("diputar %d×", entry.playCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 84.dp, bottom = 4.dp),
                    )
                }
            }
        }

        // Mix Harian: selalu tampil supaya pengguna tahu tempatnya, termasuk
        // keadaan kosong jujur sebelum ada riwayat/disukai.
        item {
            HomeSectionHeader(
                t("Mix Harian untukmu"),
                subtitle = t("Mix harian · diperbarui besok"),
            ) {
                if (dailyMixLoading) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(
                        onClick = onRefreshDailyMix,
                        modifier = Modifier.semantics {
                            contentDescription = t("Muat ulang Mix Harian")
                        },
                    ) {
                        GlyphIcon(
                            Glyph.Refresh, Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            if (dailyMixNote != null) {
                Text(
                    dailyMixNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
        }
        val mixEntries = dailyMix?.entries ?: emptyList()
        if (mixEntries.isNotEmpty()) {
            val mixSongs = mixEntries.map { it.song }
            itemsIndexed(mixEntries, key = { _, e -> "mix-" + e.song.videoId }) { index, entry ->
                Column {
                    songRow(entry.song, mixSongs, index, t("Mix Harian"),
                        Modifier.animateItem().entrance("mix-" + entry.song.videoId, index))
                    // Label alasan diregenerasi dari reason_key sesuai
                    // bahasa UI aktif (tidak meng-cache bahasa lama).
                    val reasonLabel = mixReasonLabel(entry)
                    if (reasonLabel.isNotBlank()) {
                        Text(
                            reasonLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 84.dp, end = 16.dp, bottom = 4.dp),
                        )
                    }
                }
            }
        } else {
            item {
                Text(
                    when {
                        dailyMixLoading -> t("Menyiapkan Mix untukmu…")
                        history.none { !it.song.isLocal } &&
                            playlists.firstOrNull { it.liked }?.songs
                                ?.none { !it.isLocal } != false ->
                            t("Putar atau sukai beberapa lagu dulu — Mix Harian akan dibuat dari seleramu.")
                        else -> t("Mix belum tersedia. Ketuk Muat ulang di atas untuk coba lagi.")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }

        item { HomeSectionHeader(t("Playlist-mu")) }
        item {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            ) {
                items(playlists, key = { it.id }) { pl ->
                    Column(
                        modifier = Modifier.width(128.dp).clickable { onOpenPlaylist(pl) },
                    ) {
                        PlaylistCover(pl, Modifier.size(128.dp))
                        Spacer(Modifier.height(6.dp))
                        Text(
                            pl.displayName(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            tf("%d lagu", pl.songs.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item {
                    Column(
                        modifier = Modifier.width(128.dp).clickable { onOpenLocal() },
                    ) {
                        Box(
                            modifier = Modifier.size(128.dp).clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlyphIcon(
                                Glyph.Folder, Modifier.size(44.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            t("Perpustakaan lokal"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            t("Lagu dari HP ini"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item {
                    Column(
                        modifier = Modifier.width(128.dp).clickable { onOpenDownloads() },
                    ) {
                        Box(
                            modifier = Modifier.size(128.dp).clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            GlyphIcon(
                                Glyph.Download, Modifier.size(44.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            t("Unduhan"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (downloadsCount == 0) t("Belum ada")
                            else tf("%d lagu · %s", downloadsCount, fmtBytes(downloadsBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------------------------------------------------------------------------
// Layar playlist
// ---------------------------------------------------------------------------

@Composable
fun PlaylistCover(playlist: Playlist, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.clip(RoundedCornerShape(10.dp))
            .background(
                if (playlist.liked) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant
            ),
        contentAlignment = Alignment.Center,
    ) {
        val first = playlist.songs.firstOrNull()
        if (playlist.liked) {
            GlyphIcon(
                Glyph.Heart, Modifier.size(26.dp),
                tint = MaterialTheme.colorScheme.onPrimary,
            )
        } else if (first != null) {
            ArtworkImage(first.thumbnailUrl, 168, Modifier.fillMaxSize())
        } else {
            GlyphIcon(
                Glyph.Note, Modifier.size(26.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
fun PlaylistListScreen(
    playlists: List<Playlist>,
    onOpen: (Playlist) -> Unit,
    onCreate: () -> Unit,
    onImport: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                t("Playlist-mu"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onCreate) {
                GlyphIcon(Glyph.Plus, Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onPrimary)
                Spacer(Modifier.width(6.dp))
                Text(t("Buat"))
            }
        }
        OutlinedButton(
            onClick = onImport,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
        ) {
            GlyphIcon(Glyph.Download, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(t("Impor playlist dari Spotify / YouTube"))
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(playlists, key = { _, pl -> pl.id }) { index, pl ->
                Row(
                    modifier = Modifier.animateItem()
                        .entrance("playlist-" + pl.id, index)
                        .fillMaxWidth()
                        .clickable { onOpen(pl) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlaylistCover(pl, Modifier.size(56.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            pl.displayName(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (pl.songs.isEmpty()) t("Belum ada lagu")
                            else tf("%d lagu", pl.songs.size),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GlyphIcon(
                        Glyph.Next, Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Text(
                    t("Playlist tersimpan di HP ini saja, tanpa akun. Tambah lagu lewat tombol + di hasil pencarian atau layar pemutar, atau ketuk hati untuk masuk Lagu Disukai."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
fun PlaylistDetailScreen(
    playlist: Playlist,
    currentVideoId: String?,
    isPlaying: Boolean,
    resolvingVideoId: String?,
    isLiked: (Song) -> Boolean,
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
    onShufflePlay: () -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    downloadedIds: Set<String> = emptySet(),
    downloadState: (Song) -> DownloadState? = { null },
    onDownloadSong: (Song) -> Unit = {},
    onDownloadAll: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.semantics {
                    contentDescription = t("Kembali")
                },
            ) { GlyphIcon(Glyph.Back, Modifier.size(26.dp)) }
            PlaylistCover(playlist, Modifier.size(52.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    playlist.displayName(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    tf("%d lagu", playlist.songs.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!playlist.liked) {
                IconButton(
                    onClick = onRename,
                    modifier = Modifier.semantics {
                        contentDescription = t("Ganti nama playlist")
                    },
                ) {
                    GlyphIcon(Glyph.Pencil, Modifier.size(22.dp))
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.semantics {
                        contentDescription = t("Hapus playlist ini")
                    },
                ) {
                    GlyphIcon(Glyph.Trash, Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (playlist.songs.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(onClick = { onPlay(0) }, modifier = Modifier.weight(1f)) {
                    GlyphIcon(Glyph.Play, Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(6.dp))
                    Text(t("Putar"))
                }
                OutlinedButton(onClick = onShufflePlay, modifier = Modifier.weight(1f)) {
                    GlyphIcon(Glyph.Shuffle, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("Acak"))
                }
            }
            val onlineSongs = playlist.songs.filter { !it.isLocal }
            val localCount = playlist.songs.size - onlineSongs.size
            val downloadedCount = onlineSongs.count { it.videoId in downloadedIds }
            OutlinedButton(
                onClick = onDownloadAll,
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            ) {
                GlyphIcon(Glyph.Download, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        onlineSongs.isEmpty() ->
                            t("Semua lagu lokal, sudah ada di HP")
                        downloadedCount == onlineSongs.size ->
                            t("Semua lagu online sudah terunduh") + if (localCount > 0) tf(" (%d lokal di HP)", localCount) else ""
                        else ->
                            tf("Unduh playlist ini (%d/%d terunduh)", downloadedCount, onlineSongs.size) + if (localCount > 0) tf(" · %d lokal", localCount) else ""
                    }
                )
            }
        }
        if (playlist.songs.isEmpty()) {
            EmptyState(
                title = t("Playlist ini masih kosong"),
                body = if (playlist.liked)
                    t("Ketuk hati di lagu mana pun, lagunya otomatis masuk sini.")
                else
                    t("Cari lagu, lalu ketuk tombol + dan pilih playlist ini."),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                itemsIndexed(playlist.songs, key = { _, s -> s.videoId }) { index, song ->
                    SongRow(
                        modifier = Modifier.animateItem()
                            .entrance("pl-" + song.videoId, index),
                        song = song,
                        isCurrent = currentVideoId == song.videoId,
                        isPlaying = isPlaying,
                        resolving = resolvingVideoId == song.videoId,
                        liked = isLiked(song),
                        onToggleLike = { onToggleLike(song) },
                        onAddToPlaylist = { onAddToPlaylist(song) },
                        onRemove = { onRemove(song) },
                        downloaded = song.videoId in downloadedIds,
                        downloadState = downloadState(song),
                        onDownload = { onDownloadSong(song) },
                        onClick = { onPlay(index) },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Baris lagu, mini-player, layar player
// ---------------------------------------------------------------------------


/**
 * Label tab bawah: satu baris selalu. Skala font label dibatasi (bukan
 * mengunci font aplikasi) supaya "Playlists"/"Downloads" tidak pecah
 * dua baris saat font sistem dibesarkan; isi layar tetap mengikuti
 * font sistem sepenuhnya.
 */
@Composable
fun NavLabel(text: String) {
    val density = LocalDensity.current
    val capped = Density(density.density, density.fontScale.coerceAtMost(1.15f))
    CompositionLocalProvider(LocalDensity provides capped) {
        Text(
            text,
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** True bila font sistem besar / layar sempit: aksi baris lagu dilipat. */
@Composable
fun rememberCompactActions(maxWidthDp: Float): Boolean {
    val fontScale = LocalDensity.current.fontScale
    return fontScale >= 1.25f || maxWidthDp < 360f
}

@Composable
fun EmptyState(title: String, body: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GlyphIcon(Glyph.Note, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
fun SongRow(
    song: Song,
    modifier: Modifier = Modifier,
    isCurrent: Boolean,
    isPlaying: Boolean,
    resolving: Boolean,
    liked: Boolean,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onRemove: (() -> Unit)? = null,
    removeLabel: String? = null,
    downloaded: Boolean = false,
    downloadState: DownloadState? = null,
    onDownload: (() -> Unit)? = null,
    onHideSong: (() -> Unit)? = null,
    onHideArtist: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val rowBg by animateColorAsState(
        targetValue = if (isCurrent) MaterialTheme.colorScheme.surfaceVariant
        else Color.Transparent,
        animationSpec = tween(350),
        label = "songRowBg",
    )
    // Font besar / layar sempit: judul+artis dapat ruang prioritas,
    // aksi sekunder (tambah/unduh/hapus/sembunyikan) dilipat ke menu
    // overflow supaya judul tidak terpotong jadi "S...".
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compact = rememberCompactActions(maxWidth.value)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(
                    onClickLabel = tf("Putar %s oleh %s", song.title, song.artist),
                    onClick = onClick,
                )
                .background(rowBg)
                .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(if (compact) 48.dp else 56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(
                    Glyph.Note, Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                ArtworkImage(song.thumbnailUrl, 168, Modifier.fillMaxSize())
                if (resolving) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else if (isCurrent) AnimatedPlayPauseIcon(
                    isPlaying, Modifier.size(26.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(song.artist, song.album).filter { !it.isNullOrBlank() }.joinToString(" • "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    fmtTime(song.durationSeconds.toLong()) + when {
                        song.isLocal -> t(" · lokal di HP, tanpa kuota")
                        downloaded && DownloadEngine.hasSavedLyrics(song.videoId) ->
                            t(" · terunduh · lirik tersimpan, bisa offline")
                        downloaded -> t(" · terunduh, bisa offline")
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (downloaded || song.isLocal) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            HeartButton(liked = liked, onToggle = onToggleLike, modifier = Modifier.size(48.dp))
            if (!compact) {
                IconButton(
                    onClick = onAddToPlaylist,
                    modifier = Modifier.size(48.dp).semantics {
                        contentDescription = t("Tambah ke playlist")
                    },
                ) {
                    GlyphIcon(Glyph.Plus, Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // Lagu lokal sudah di HP: tombol unduh tidak ditampilkan.
                if (onDownload != null && !song.isLocal) {
                    DownloadButton(
                        downloaded = downloaded,
                        state = downloadState,
                        onDownload = onDownload,
                    )
                }
                if (onRemove != null) {
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.size(48.dp).semantics {
                            contentDescription = removeLabel
                                ?: t("Hapus lagu ini dari playlist")
                        },
                    ) {
                        GlyphIcon(Glyph.Trash, Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            val hasOverflow = compact || (!song.isLocal &&
                (onHideSong != null || onHideArtist != null))
            if (hasOverflow) {
                var menuOpen by remember { mutableStateOf(false) }
                Box {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.size(48.dp).semantics {
                            contentDescription = t("Opsi lagu lainnya")
                        },
                    ) {
                        GlyphIcon(Glyph.More, Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                    ) {
                        if (compact) {
                            DropdownMenuItem(
                                text = { Text(t("Tambah ke playlist")) },
                                onClick = { menuOpen = false; onAddToPlaylist() },
                            )
                            if (onDownload != null && !song.isLocal) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            when {
                                                downloaded -> t("Sudah terunduh")
                                                downloadState is DownloadState.Failed ->
                                                    t("Unduhan gagal. Ketuk untuk mencoba lagi.")
                                                else -> t("Unduh lagu ini")
                                            },
                                        )
                                    },
                                    onClick = { menuOpen = false; onDownload() },
                                )
                            }
                            if (onRemove != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(removeLabel
                                            ?: t("Hapus lagu ini dari playlist"))
                                    },
                                    onClick = { menuOpen = false; onRemove() },
                                )
                            }
                        }
                        if (!song.isLocal && onHideSong != null) {
                            DropdownMenuItem(
                                text = { Text(t("Sembunyikan lagu ini")) },
                                onClick = { menuOpen = false; onHideSong() },
                            )
                        }
                        if (!song.isLocal && onHideArtist != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(tf(
                                        "Sembunyikan artis %s",
                                        hiddenArtistDisplay(song.artist),
                                    ))
                                },
                                onClick = { menuOpen = false; onHideArtist() },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalAnimationApi::class)
@Composable
fun MiniPlayer(
    song: Song, isPlaying: Boolean, buffering: Boolean,
    positionMs: Long, durationMs: Long,
    onToggle: () -> Unit, onNext: () -> Unit, onStop: () -> Unit = {},
    onOpen: () -> Unit,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope? = null,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 4.dp) {
        Column {
            if (durationMs > 0) {
                val miniProgress by animateFloatAsState(
                    targetValue = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f),
                    animationSpec = tween(300),
                    label = "miniProgress",
                )
                LinearProgressIndicator(
                    progress = { miniProgress },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable(
                        onClickLabel = tf("Buka pemutar, %s", song.title),
                        onClick = onOpen,
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Artwork membesar mulus jadi artwork player (shared element).
                val artworkModifier = if (sharedTransitionScope != null &&
                    animatedVisibilityScope != null
                ) {
                    with(sharedTransitionScope) {
                        Modifier.sharedElement(
                            rememberSharedContentState(key = "artwork-${song.videoId}"),
                            animatedVisibilityScope,
                        )
                    }
                } else Modifier
                ArtworkImage(
                    song.thumbnailUrl, 144,
                    artworkModifier
                        .size(if (LocalDensity.current.fontScale >= 1.25f) 42.dp else 48.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
                Spacer(Modifier.width(12.dp))
                AnimatedContent(
                    targetState = song,
                    transitionSpec = {
                        (slideInVertically(appleSpring()) { it / 2 } + fadeIn(tween(240)))
                            .togetherWith(
                                slideOutVertically(appleSpring()) { -it / 2 } +
                                    fadeOut(tween(180))
                            )
                    },
                    label = "miniSong",
                    modifier = Modifier.weight(1f),
                ) { shown ->
                    Column {
                        Text(shown.title, style = MaterialTheme.typography.titleSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(shown.artist, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (buffering) {
                    CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                IconButton(
                    onClick = onToggle,
                    modifier = Modifier.size(48.dp).semantics {
                        contentDescription = if (isPlaying) {
                            t("Jeda")
                        } else {
                            t("Putar")
                        }
                    },
                ) {
                    AnimatedPlayPauseIcon(isPlaying, Modifier.size(30.dp))
                }
                IconButton(
                    onClick = onNext,
                    modifier = Modifier.size(48.dp).semantics {
                        contentDescription = t("Lagu berikutnya")
                    },
                ) {
                    GlyphIcon(Glyph.Next, Modifier.size(28.dp))
                }
                // X = hentikan total + tutup mini-player (bukan jeda).
                IconButton(
                    onClick = onStop,
                    modifier = Modifier.size(48.dp).semantics {
                        contentDescription = t("Hentikan musik")
                    },
                ) {
                    GlyphIcon(
                        Glyph.Close, Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalAnimationApi::class)
@Composable
fun PlayerScreen(
    song: Song,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: androidx.compose.animation.AnimatedVisibilityScope? = null,
    queue: List<QueueEntry>,
    queueLabel: String,
    currentIndex: Int,
    relatedLoading: Boolean,
    relatedError: String?,
    shuffleOn: Boolean,
    repeatMode: Int,
    liked: Boolean,
    isLiked: (Song) -> Boolean,
    isPlaying: Boolean,
    buffering: Boolean,
    positionMs: Long,
    durationMs: Long,
    onClose: () -> Unit,
    onStop: () -> Unit = {},
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleLikeSong: (Song) -> Unit,
    onAddToPlaylist: () -> Unit,
    onAddSongToPlaylist: (Song) -> Unit,
    onJump: (Int) -> Unit,
    downloadedIds: Set<String> = emptySet(),
    downloadState: (Song) -> DownloadState? = { null },
    onDownloadSong: (Song) -> Unit = {},
    onOpenLyrics: () -> Unit = {},
    sleepLabel: String? = null,
    onSleepTimer: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenCarMode: () -> Unit = {},
    onHideSong: (Song) -> Unit = {},
    onHideArtist: (Song) -> Unit = {},
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val listState = rememberLazyListState()
    val shownPosition = dragging?.let { (it * durationMs).toLong() } ?: positionMs
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val context = LocalContext.current
    // Latar mengikuti warna dominan artwork, berganti halus antar lagu.
    // Warna dominan dipaksa gelap (dominantColor, demi teks putih di
    // lirik); di tema terang ia dicampur ke latar terang supaya teks
    // gelap pemutar tetap terbaca, kesan warna artwork tetap ada.
    val playerBackground = MaterialTheme.colorScheme.background
    var dominant by remember { mutableStateOf(playerBackground) }
    LaunchedEffect(song.videoId) {
        val url = thumbAt(song.thumbnailUrl, 360) ?: return@LaunchedEffect
        val color = runCatching {
            val result = Coil.imageLoader(context).execute(
                ImageRequest.Builder(context).data(url)
                    .size(96).allowHardware(false).build()
            )
            result.drawable?.toBitmap(96, 96)?.let { dominantColor(it) }
        }.getOrNull()
        if (color != null) dominant = color
    }
    val gradientTop = if (MaterialTheme.colorScheme.isDark) {
        dominant
    } else {
        lerp(dominant, playerBackground, 0.78f)
    }
    val animatedDominant by animateColorAsState(
        targetValue = gradientTop, animationSpec = tween(900), label = "playerBg",
    )

    // Swipe-down pada header/artwork menutup player ke mini-player,
    // mengikuti jari lalu spring kembali bila belum melewati ambang.
    val dragOffset = remember { Animatable(0f) }
    val playerScope = rememberCoroutineScope()
    val swipeDownModifier = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragEnd = {
                if (dragOffset.value > 220f) {
                    onClose()
                    playerScope.launch { dragOffset.snapTo(0f) }
                } else {
                    playerScope.launch { dragOffset.animateTo(0f, appleSpring()) }
                }
            },
            onDragCancel = {
                playerScope.launch { dragOffset.animateTo(0f, appleSpring()) }
            },
        ) { change, dragAmount ->
            // Hanya tarikan ke bawah; scroll daftar tetap milik LazyColumn
            // di area lain.
            if (dragAmount > 0 || dragOffset.value > 0f) {
                change.consume()
                playerScope.launch {
                    dragOffset.snapTo((dragOffset.value + dragAmount).coerceAtLeast(0f))
                }
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize()
            // OPAK penuh: dasar background + gradasi warna artwork tanpa
            // alpha, jadi isi tab di belakang tidak membayang lagi.
            .background(MaterialTheme.colorScheme.background)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        animatedDominant,
                        MaterialTheme.colorScheme.background,
                    ),
                )
            )
            .graphicsLayer { translationY = dragOffset.value }
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Handle tarik ala Apple Music: petunjuk swipe-down.
                    Box(
                        modifier = Modifier.fillMaxWidth().then(swipeDownModifier)
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier.size(width = 44.dp, height = 5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(muted.copy(alpha = 0.55f)),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().then(swipeDownModifier),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.semantics {
                                contentDescription = t("Tutup pemutar")
                            },
                        ) {
                            GlyphIcon(Glyph.ChevronDown, Modifier.size(28.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(t("Sedang diputar"),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (queueLabel.isNotBlank()) {
                                Text(
                                    tf("dari %s", queueLabel),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (sleepLabel != null) {
                            Text(
                                sleepLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = primary,
                                maxLines = 1, softWrap = false,
                            )
                        }
                        IconButton(
                            onClick = onSleepTimer,
                            modifier = Modifier.semantics {
                                contentDescription = t("Atur timer tidur")
                            },
                        ) {
                            GlyphIcon(
                                Glyph.Moon, Modifier.size(24.dp),
                                tint = if (sleepLabel != null) primary else muted,
                            )
                        }
                        IconButton(
                            onClick = onOpenCarMode,
                            modifier = Modifier.semantics {
                                contentDescription = t("Mode mobil")
                            },
                        ) {
                            GlyphIcon(Glyph.Car, Modifier.size(26.dp), tint = muted)
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.semantics {
                                contentDescription = t("Pengaturan")
                            },
                        ) {
                            GlyphIcon(Glyph.Sliders, Modifier.size(24.dp), tint = muted)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val artworkModifier = if (sharedTransitionScope != null &&
                        animatedVisibilityScope != null
                    ) {
                        with(sharedTransitionScope) {
                            Modifier.sharedElement(
                                rememberSharedContentState(key = "artwork-${song.videoId}"),
                                animatedVisibilityScope,
                            )
                        }
                    } else Modifier
                    AnimatedContent(
                        targetState = song,
                        transitionSpec = {
                            (fadeIn(tween(420)) + scaleIn(appleSpring(), initialScale = 0.96f))
                                .togetherWith(fadeOut(tween(300)))
                        },
                        label = "playerArtwork",
                    ) { shown ->
                        ArtworkImage(
                            shown.thumbnailUrl, 1080,
                            artworkModifier.fillMaxWidth(0.92f).aspectRatio(1f)
                                .then(swipeDownModifier)
                                .clip(RoundedCornerShape(20.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentDescription = shown.title,
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AnimatedContent(
                            targetState = song,
                            transitionSpec = {
                                (slideInVertically(appleSpring()) { it / 3 } +
                                    fadeIn(tween(300)))
                                    .togetherWith(
                                        slideOutVertically(appleSpring()) { -it / 3 } +
                                            fadeOut(tween(200))
                                    )
                            },
                            label = "playerTitle",
                            modifier = Modifier.weight(1f),
                        ) { shown ->
                            Column {
                                Text(shown.title, style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOf(shown.artist, shown.album)
                                        .filter { !it.isNullOrBlank() }.joinToString(" • "),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = muted,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HeartButton(
                            liked = liked, onToggle = onToggleLike,
                            iconSize = 28.dp, unlikedTint = muted,
                            modifier = Modifier.size(48.dp),
                        )
                        val playerCompact = LocalDensity.current.fontScale >= 1.25f
                        if (!playerCompact) IconButton(
                            onClick = onAddToPlaylist,
                            modifier = Modifier.semantics {
                                contentDescription = t("Tambah ke playlist")
                            },
                        ) {
                            GlyphIcon(Glyph.Plus, Modifier.size(28.dp), tint = muted)
                        }
                        if (!song.isLocal) {
                            if (!playerCompact) DownloadButton(
                                downloaded = song.videoId in downloadedIds,
                                state = downloadState(song),
                                onDownload = { onDownloadSong(song) },
                                size = 48.dp,
                                iconSize = 26.dp,
                            )
                            var playerMenuOpen by remember(song.videoId) {
                                mutableStateOf(false)
                            }
                            Box {
                                IconButton(
                                    onClick = { playerMenuOpen = true },
                                    modifier = Modifier.semantics {
                                        contentDescription = t("Opsi lagu lainnya")
                                    },
                                ) {
                                    GlyphIcon(Glyph.More, Modifier.size(26.dp), tint = muted)
                                }
                                DropdownMenu(
                                    expanded = playerMenuOpen,
                                    onDismissRequest = { playerMenuOpen = false },
                                ) {
                                    if (playerCompact) {
                                        DropdownMenuItem(
                                            text = { Text(t("Tambah ke playlist")) },
                                            onClick = {
                                                playerMenuOpen = false
                                                onAddToPlaylist()
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (song.videoId in downloadedIds) {
                                                        t("Sudah terunduh")
                                                    } else {
                                                        t("Unduh lagu ini")
                                                    },
                                                )
                                            },
                                            onClick = {
                                                playerMenuOpen = false
                                                onDownloadSong(song)
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(t("Sembunyikan lagu ini")) },
                                        onClick = {
                                            playerMenuOpen = false
                                            onHideSong(song)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(tf(
                                                "Sembunyikan artis %s",
                                                hiddenArtistDisplay(song.artist),
                                            ))
                                        },
                                        onClick = {
                                            playerMenuOpen = false
                                            onHideArtist(song)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Slider(
                        value = if (durationMs > 0)
                            (shownPosition.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                        onValueChange = { dragging = it },
                        onValueChangeFinished = {
                            dragging?.let { onSeek((it * durationMs).toLong()) }
                            dragging = null
                        },
                        enabled = durationMs > 0,
                        modifier = Modifier.semantics {
                            contentDescription = tf(
                                "Posisi lagu, %s dari %s",
                                fmtTime(shownPosition / 1000),
                                fmtTime(durationMs / 1000),
                            )
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(fmtTime(shownPosition / 1000),
                            style = MaterialTheme.typography.bodySmall, color = muted)
                        Text(fmtTime(durationMs / 1000),
                            style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IconButton(
                            onClick = onToggleShuffle,
                            modifier = Modifier.size(52.dp).semantics {
                                contentDescription = if (shuffleOn) {
                                    t("Acak nyala")
                                } else {
                                    t("Acak mati")
                                }
                            },
                        ) {
                            GlyphIcon(Glyph.Shuffle, Modifier.size(26.dp),
                                tint = if (shuffleOn) primary else muted)
                        }
                        IconButton(
                            onClick = onPrev,
                            modifier = Modifier.size(60.dp).semantics {
                                contentDescription = t("Lagu sebelumnya")
                            },
                        ) {
                            GlyphIcon(Glyph.Prev, Modifier.size(36.dp))
                        }
                        val playScale = remember { Animatable(1f) }
                        LaunchedEffect(isPlaying) {
                            playScale.snapTo(0.9f)
                            playScale.animateTo(1f, popSpring())
                        }
                        Box(
                            modifier = Modifier.size(76.dp)
                                .graphicsLayer {
                                    scaleX = playScale.value
                                    scaleY = playScale.value
                                }
                                .clip(RoundedCornerShape(38.dp))
                                .background(primary)
                                .clickable(onClick = onToggle)
                                .semantics {
                                    contentDescription = if (isPlaying) {
                                        t("Jeda")
                                    } else {
                                        t("Putar")
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (buffering) CircularProgressIndicator(
                                Modifier.size(34.dp), strokeWidth = 3.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            else AnimatedPlayPauseIcon(
                                isPlaying, Modifier.size(40.dp),
                                tint = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                        IconButton(
                            onClick = onNext,
                            modifier = Modifier.size(60.dp).semantics {
                                contentDescription = t("Lagu berikutnya")
                            },
                        ) {
                            GlyphIcon(Glyph.Next, Modifier.size(36.dp))
                        }
                        Box(contentAlignment = Alignment.TopEnd) {
                            IconButton(
                                onClick = onCycleRepeat,
                                modifier = Modifier.size(52.dp).semantics {
                                    contentDescription = when (repeatMode) {
                                        1 -> t("Ulangi semua")
                                        2 -> t("Ulangi lagu ini")
                                        else -> t("Ulangi mati")
                                    }
                                },
                            ) {
                                GlyphIcon(Glyph.Repeat, Modifier.size(26.dp),
                                    tint = if (repeatMode != 0) primary else muted)
                            }
                            if (repeatMode == 2) {
                                Text(
                                    "1",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = primary,
                                    modifier = Modifier.padding(top = 6.dp, end = 8.dp),
                                )
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = {
                            // Daftar antrean ada di item ke-3 LazyColumn
                            // ini (pemutar, tombol, header Berikutnya).
                            playerScope.launch {
                                listState.animateScrollToItem(2)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        GlyphIcon(
                            Glyph.List, Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(t("Antrean"), maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = onOpenLyrics,
                        modifier = Modifier.weight(1f),
                    ) {
                        GlyphIcon(Glyph.Lyrics, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(t("Lirik"), maxLines = 1, softWrap = false)
                    }
                }
                // Stop eksplisit, beda dari jeda: musik berhenti total,
                // antrean dibersihkan, notifikasi + mini-player hilang.
                OutlinedButton(
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                        .semantics { contentDescription = t("Hentikan musik") },
                ) {
                    GlyphIcon(Glyph.Stop, Modifier.size(16.dp), tint = muted)
                    Spacer(Modifier.width(8.dp))
                    Text(t("Hentikan musik"), color = muted)
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(Glyph.List, Modifier.size(22.dp), tint = primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        t("Berikutnya"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1, softWrap = false,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        tf("%d lagu di antrean", queue.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (relatedLoading) {
                        Spacer(Modifier.width(10.dp))
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                }
                if (relatedLoading && queue.none { it.related }) {
                    Text(
                        t("Memuat lagu terkait…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                }
                relatedError?.let { err ->
                    Text(
                        err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                }
            }

            itemsIndexed(queue, key = { _, e -> e.song.videoId }) { index, entry ->
                if (entry.related && (index == 0 || !queue[index - 1].related)) {
                    Text(
                        t("Lagu terkait"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = primary,
                        modifier = Modifier.padding(
                            start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp,
                        ),
                    )
                }
                SongRow(
                    modifier = Modifier.animateItem().entrance(
                        "queue-" + entry.song.videoId, index,
                    ),
                    song = entry.song,
                    isCurrent = index == currentIndex,
                    isPlaying = isPlaying,
                    resolving = false,
                    liked = isLiked(entry.song),
                    onToggleLike = { onToggleLikeSong(entry.song) },
                    onAddToPlaylist = { onAddSongToPlaylist(entry.song) },
                    downloaded = entry.song.videoId in downloadedIds,
                    downloadState = downloadState(entry.song),
                    onDownload = { onDownloadSong(entry.song) },
                    onHideSong = { onHideSong(entry.song) },
                    onHideArtist = { onHideArtist(entry.song) },
                    onClick = { onJump(index) },
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}


// ---------------------------------------------------------------------------
// Unduhan offline
// ---------------------------------------------------------------------------

/** Tombol unduh per lagu: panah / antre / ring persen asli / gagal / centang. */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun DownloadButton(
    downloaded: Boolean,
    state: DownloadState?,
    onDownload: () -> Unit,
    size: androidx.compose.ui.unit.Dp = 48.dp,
    iconSize: androidx.compose.ui.unit.Dp = 21.dp,
) {
    // Ring mengikuti persen ASLI byte terunduh (dulu ring indeterminate
    // berputar terus sehingga angka persen terbaca seperti detik).
    val percent = (state as? DownloadState.Downloading)?.progress?.percent
    val animatedPercent by animateFloatAsState(
        targetValue = (percent ?: 0).toFloat(),
        animationSpec = tween(500),
        label = "downloadPercent",
    )
    AnimatedContent(
        targetState = when {
            downloaded -> "done"
            state is DownloadState.Downloading -> "downloading"
            state is DownloadState.Queued -> "queued"
            state is DownloadState.Failed -> "failed"
            else -> "idle"
        },
        transitionSpec = {
            (fadeIn(tween(200)) + scaleIn(popSpring(), initialScale = 0.7f))
                .togetherWith(fadeOut(tween(150)) + scaleOut(tween(180), targetScale = 0.7f))
        },
        label = "downloadButton",
    ) { mode ->
        when (mode) {
            "done" -> Box(
                modifier = Modifier.size(size).semantics {
                    contentDescription = t("Sudah terunduh")
                },
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(
                    Glyph.Check, Modifier.size(iconSize),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            "downloading" -> Box(
                modifier = Modifier.size(size).semantics {
                    contentDescription = if (percent != null) {
                        tf("Sedang diunduh, %d persen", percent)
                    } else {
                        t("Sedang diunduh")
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                if (percent != null) {
                    CircularProgressIndicator(
                        progress = { (animatedPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.size(30.dp),
                        strokeWidth = 3.dp,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Text(
                        "${animatedPercent.toInt()}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
            "queued" -> Box(
                modifier = Modifier.size(size).semantics {
                    contentDescription = t("Menunggu giliran unduh")
                },
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(
                    Glyph.Download, Modifier.size(iconSize),
                    tint = MaterialTheme.colorScheme.secondary,
                )
            }
            "failed" -> IconButton(
                onClick = onDownload,
                modifier = Modifier.size(size).semantics {
                    contentDescription =
                        t("Unduhan gagal. Ketuk untuk mencoba lagi.")
                },
            ) {
                Text(
                    "!",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            else -> IconButton(
                onClick = onDownload,
                modifier = Modifier.size(size).semantics {
                    contentDescription = t("Unduh lagu ini")
                },
            ) {
                GlyphIcon(
                    Glyph.Download, Modifier.size(iconSize),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun DownloadsScreen(
    records: List<DownloadRecord>,
    downloadStates: Map<String, DownloadState>,
    queuedSongs: List<Song>,
    currentVideoId: String?,
    isPlaying: Boolean,
    resolvingVideoId: String?,
    isLiked: (Song) -> Boolean,
    onPlay: (Int, List<Song>) -> Unit,
    onShufflePlay: (List<Song>) -> Unit,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onRetryDownload: (Song) -> Unit,
    onCancelDownload: (Song) -> Unit,
    lyricsSavedIds: Set<String>,
    onDelete: (Song) -> Unit,
    onDeleteAll: () -> Unit,
    onGoSearch: () -> Unit,
) {
    val songs = records.map { it.song }
    val totalBytes = records.sumOf { it.sizeBytes }
    val recordIds = records.map { it.song.videoId }.toSet()
    val active = queuedSongs.filter { it.videoId !in recordIds }
    val failedCount = active.count { downloadStates[it.videoId] is DownloadState.Failed }
    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                t("Unduhan"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                when {
                    records.isEmpty() && active.isEmpty() -> t("Belum ada lagu terunduh")
                    records.isEmpty() ->
                        tf("%d lagu sedang diunduh/antre", active.size) + if (failedCount > 0) tf(" · %d gagal, bisa coba lagi", failedCount) else ""
                    else -> tf("%d lagu · %s · bisa diputar offline, tanpa kuota", records.size, fmtBytes(totalBytes)) + if (active.isNotEmpty()) tf(" · %d dalam antrean", active.size) else ""
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (records.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(onClick = { onPlay(0, songs) }, modifier = Modifier.weight(1f)) {
                    GlyphIcon(Glyph.Play, Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(6.dp))
                    Text(t("Putar semua"))
                }
                OutlinedButton(onClick = { onShufflePlay(songs) }, modifier = Modifier.weight(1f)) {
                    GlyphIcon(Glyph.Shuffle, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("Acak"))
                }
            }
            OutlinedButton(
                onClick = onDeleteAll,
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            ) {
                GlyphIcon(Glyph.Trash, Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp))
                Text(t("Hapus semua unduhan"), color = MaterialTheme.colorScheme.error)
            }
        }
        if (records.isEmpty() && active.isEmpty()) {
            EmptyState(
                title = t("Dengarkan tanpa internet"),
                body = t("Ketuk ikon unduh di lagu mana pun, atau unduh satu playlist sekaligus. Lagu terunduh diputar dari file di HP ini — mode pesawat pun tetap bisa diputar. Liriknya ikut tersimpan."),
                actionLabel = t("Cari lagu"),
                onAction = onGoSearch,
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (active.isNotEmpty()) {
                    item {
                        Text(
                            t("Sedang diunduh / antre"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(
                                start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp,
                            ),
                        )
                    }
                    itemsIndexed(active, key = { _, s -> "dl-" + s.videoId }) { index, song ->
                        val state = downloadStates[song.videoId]
                        Column(
                            modifier = Modifier.animateItem()
                                .entrance("dl-" + song.videoId, index),
                        ) {
                            SongRow(
                                song = song,
                                isCurrent = currentVideoId == song.videoId,
                                isPlaying = isPlaying,
                                resolving = resolvingVideoId == song.videoId,
                                liked = isLiked(song),
                                onToggleLike = { onToggleLike(song) },
                                onAddToPlaylist = { onAddToPlaylist(song) },
                                downloaded = false,
                                downloadState = state,
                                onDownload = { onRetryDownload(song) },
                                onClick = { },
                            )
                            // Status jujur di bawah baris: persen + kecepatan +
                            // sisa waktu, atau alasan gagal + tombol coba lagi.
                            // Dulu lagu gagal hilang dari layar ini sama sekali.
                            when (state) {
                                is DownloadState.Downloading -> {
                                    val prog = state.progress
                                    val pct = prog?.percent
                                    val animatedPct by animateFloatAsState(
                                        targetValue = (pct ?: 0).toFloat(),
                                        animationSpec = tween(500),
                                        label = "dlBar",
                                    )
                                    Column(
                                        modifier = Modifier.fillMaxWidth()
                                            .padding(start = 84.dp, end = 16.dp, bottom = 8.dp),
                                    ) {
                                        if (pct != null) {
                                            LinearProgressIndicator(
                                                progress = {
                                                    (animatedPct / 100f).coerceIn(0f, 1f)
                                                },
                                                modifier = Modifier.fillMaxWidth().height(4.dp)
                                                    .clip(RoundedCornerShape(2.dp)),
                                            )
                                            Spacer(Modifier.height(4.dp))
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                buildString {
                                                    if (pct != null) append("$pct%")
                                                    if (prog != null && prog.totalBytes != null) {
                                                        if (isNotEmpty()) append(" · ")
                                                        append(
                                                            tf("%s dari %s", fmtBytes(prog.downloadedBytes), fmtBytes(prog.totalBytes))
                                                        )
                                                    }
                                                    if (prog != null && prog.speedBps > 0) {
                                                        if (isNotEmpty()) append(" · ")
                                                        append(fmtSpeed(prog.speedBps))
                                                    }
                                                    prog?.etaSeconds?.let {
                                                        if (isNotEmpty()) append(" · ")
                                                        append(fmtEta(it))
                                                    }
                                                    prog?.note?.let {
                                                        if (isNotEmpty()) append(" · ")
                                                        append(it)
                                                    }
                                                    if (isEmpty()) append(t("Menyiapkan…"))
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.weight(1f),
                                            )
                                            TextButton(onClick = { onCancelDownload(song) }) {
                                                Text(t("Batalkan"))
                                            }
                                        }
                                    }
                                }
                                is DownloadState.Queued -> Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(start = 84.dp, end = 16.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        t("Antre — jalan otomatis, tetap lanjut walau aplikasi ditutup"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { onCancelDownload(song) }) {
                                        Text(t("Batalkan"))
                                    }
                                }
                                is DownloadState.Failed -> Column(
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(start = 84.dp, end = 16.dp, bottom = 8.dp),
                                ) {
                                    Text(
                                        tf("Gagal%s: %s", state.percent?.let { tf(" di %d%%", it) } ?: "", state.message),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                    Row {
                                        Button(onClick = { onRetryDownload(song) }) {
                                            Text(
                                                if (state.percent != null && state.percent > 0)
                                                    tf("Coba lagi (lanjut dari %d%%)", state.percent)
                                                else t("Coba lagi")
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        TextButton(onClick = { onCancelDownload(song) }) {
                                            Text(t("Buang"))
                                        }
                                    }
                                }
                                null -> Unit
                            }
                        }
                    }
                }
                itemsIndexed(records, key = { _, r -> r.song.videoId }) { index, record ->
                    SongRow(
                        modifier = Modifier.animateItem()
                            .entrance("rec-" + record.song.videoId, index),
                        song = record.song,
                        isCurrent = currentVideoId == record.song.videoId,
                        isPlaying = isPlaying,
                        resolving = resolvingVideoId == record.song.videoId,
                        liked = isLiked(record.song),
                        onToggleLike = { onToggleLike(record.song) },
                        onAddToPlaylist = { onAddToPlaylist(record.song) },
                        onRemove = { onDelete(record.song) },
                        removeLabel = t("Hapus unduhan lagu ini"),
                        downloaded = true,
                        downloadState = null,
                        onDownload = null,
                        onClick = { onPlay(index, songs) },
                    )
                }
                item {
                    Text(
                        t("Lagu terunduh diputar dari file lokal beserta liriknya, jadi tidak memakai kuota dan tetap jalan saat offline. Unduhan tetap jalan di latar belakang dan melanjutkan dari bagian yang sudah terunduh bila koneksi putus."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Pengaturan + sleep timer (Tahap 5)
// ---------------------------------------------------------------------------

@Composable
fun SleepTimerDialog(
    activeLabel: String?,
    onDismiss: () -> Unit,
    onPickMinutes: (Int) -> Unit,
    onPickEndOfTrack: () -> Unit,
    onCancelTimer: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Timer tidur")) },
        text = {
            Column {
                if (activeLabel != null) {
                    Text(
                        tf("Aktif: berhenti dalam %s. Pilih lagi untuk mengganti.", activeLabel),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(10.dp))
                } else {
                    Text(
                        t("Musik memudar lalu berhenti sendiri. Timer tetap jalan walau aplikasi ditutup."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                for (minutes in listOf(5, 10, 15, 30, 45, 60)) {
                    TextButton(
                        onClick = { onPickMinutes(minutes) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(tf("%d menit", minutes), modifier = Modifier.fillMaxWidth())
                    }
                }
                TextButton(
                    onClick = onPickEndOfTrack,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(t("Akhir lagu ini"), modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            if (activeLabel != null) {
                TextButton(onClick = onCancelTimer) {
                    Text(t("Batalkan timer"), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("Tutup")) }
        },
    )
}

private fun fmtFreqHz(hz: Int): String =
    if (hz >= 1000) {
        val khz = hz / 1000.0
        if (khz % 1.0 == 0.0) "${khz.toInt()} kHz" else "%.1f kHz".format(khz)
    } else "$hz Hz"

/**
 * Layar Pengaturan: kualitas stream (hemat kuota), equalizer + bass
 * boost perangkat, sleep timer. EQ diterapkan langsung ke audio
 * session player lewat PlaybackService dan disimpan persisten.
 */
@Composable
fun SettingsScreen(
    themeMode: ThemeMode = ThemeMode.DARK,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onClearCache: suspend () -> Unit = {},
    onWipeAllData: suspend () -> Unit = {},
    quality: StreamQuality,
    onQualityChange: (StreamQuality) -> Unit,
    downloadQuality: StreamQuality?,
    onDownloadQualityChange: (StreamQuality?) -> Unit,
    sleepLabel: String?,
    onSleepTimer: () -> Unit,
    sleepFadeSeconds: Int = 5,
    onSleepFadeChange: (Int) -> Unit = {},
    lyricsKeepScreenOn: Boolean,
    onLyricsKeepScreenOnChange: (Boolean) -> Unit,
    crossfadeSeconds: Int = 0,
    onCrossfadeChange: (Int) -> Unit = {},
    onOpenImport: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onOpenHelp: () -> Unit = {},
    onOpenCarMode: () -> Unit = {},
    onExportBackup: () -> Unit = {},
    onShareBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    hidden: HiddenState = HiddenState(),
    onUnhideSong: (String) -> Unit = {},
    onUnhideArtist: (String) -> Unit = {},
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settingsStore = remember { SettingsStore(context) }
    var eq by remember { mutableStateOf(settingsStore.loadEq()) }
    // Bagikan aplikasi: info APK terpasang + status menyiapkan salinan.
    val apkInfo = remember { runCatching { installedApkInfo(context) }.getOrNull() }
    var sharingApk by remember { mutableStateOf(false) }
    var eqInfo by remember { mutableStateOf<EqInfo?>(null) }
    var eqChecked by remember { mutableStateOf(false) }
    // Service bisa belum hidup sesaat sesudah aplikasi dibuka.
    LaunchedEffect(Unit) {
        repeat(12) {
            val info = PlaybackService.instance?.eqInfo()
            if (info != null) {
                eqInfo = info
                eqChecked = true
                return@LaunchedEffect
            }
            delay(400)
        }
        eqChecked = true
    }
    fun updateEq(new: EqSettings) {
        eq = new
        val service = PlaybackService.instance
        if (service != null) service.applyEqSettings(new)
        else settingsStore.saveEq(new)
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary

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
                    Column {
                        Text(
                            t("Pengaturan"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "WaveList v${remember {
                                UpdateManager.currentVersionName(context)
                            }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                }
            }

            item { UpdateSettingsSection() }

            item {
                SettingsHeader(
                    t("Lagu & artis disembunyikan"),
                    t("Tidak ditawarkan di Mix Harian & radio. Playlist dan unduhan tidak terpengaruh."),
                )
                if (hidden.songs.isEmpty() && hidden.artists.isEmpty()) {
                    Text(
                        t("Belum ada yang disembunyikan. Pakai menu titik tiga di baris lagu atau pemutar."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                for (song in hidden.songs) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(song.title, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { onUnhideSong(song.videoId) }) {
                            Text(t("Tampilkan lagi"))
                        }
                    }
                }
                for (artist in hidden.artists) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(artist, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(t("Artis"),
                                style = MaterialTheme.typography.bodySmall,
                                color = muted)
                        }
                        TextButton(onClick = { onUnhideArtist(artist) }) {
                            Text(t("Tampilkan lagi"))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(
                    t("Tema"),
                    t("Tampilan gelap, terang, atau mengikuti HP"),
                )
                for ((mode, label, description) in listOf(
                    Triple(
                        ThemeMode.DARK, t("Gelap"),
                        t("Tampilan gelap khas WaveList."),
                    ),
                    Triple(
                        ThemeMode.LIGHT, t("Terang"),
                        t("Tampilan terang untuk ruangan bercahaya."),
                    ),
                    Triple(
                        ThemeMode.SYSTEM, t("Ikuti sistem"),
                        t("Mengikuti tema gelap/terang HP ini."),
                    ),
                )) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onThemeModeChange(mode) }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(label, fontWeight = FontWeight.Bold)
                            Text(
                                description,
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                }
                Text(
                    t("Mode mobil tetap gelap di semua tema supaya tidak menyilaukan saat berkendara."),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                Spacer(Modifier.height(16.dp))
            }

            item {
                val langStore = remember { SettingsStore(context) }
                var uiLang by remember { mutableStateOf(langStore.uiLanguage) }
                var trTarget by remember { mutableStateOf(langStore.translationTarget) }
                SettingsHeader(t("Bahasa"), "Indonesia · English · 中文")
                for ((code, label) in listOf(
                    "system" to t("Ikuti sistem"), "id" to "Indonesia",
                    "en" to "English", "zh" to "中文简体",
                )) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                uiLang = code; langStore.uiLanguage = code; I18n.pref = code
                            }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = uiLang == code, onClick = {
                            uiLang = code; langStore.uiLanguage = code; I18n.pref = code
                        })
                        Spacer(Modifier.width(8.dp)); Text(label, fontWeight = FontWeight.Bold)
                    }
                }
                SettingsHeader(t("Bahasa terjemahan lirik"), t("Ikuti bahasa aplikasi"))
                for ((code, label) in listOf(
                    "follow" to t("Ikuti bahasa aplikasi"), "id" to "Indonesia",
                    "en" to "English", "zh" to "中文", "es" to "Español",
                    "ja" to "日本語", "ko" to "한국어",
                )) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { trTarget = code; langStore.translationTarget = code }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = trTarget == code, onClick = {
                            trTarget = code; langStore.translationTarget = code
                        })
                        Spacer(Modifier.width(8.dp)); Text(label, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(t("Kualitas putar online"), t("Mode hemat kuota untuk putar online"))
                for (option in StreamQuality.entries) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onQualityChange(option) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = quality == option,
                            onClick = { onQualityChange(option) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(option.label, fontWeight = FontWeight.Bold)
                            Text(
                                option.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                }
                Text(
                    t("Berlaku untuk lagu berikutnya. Bila jaringan terlalu lambat, kualitas diturunkan otomatis supaya musik tetap berjalan."),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(
                    t("Kualitas unduhan"),
                    t("File lebih kecil = unduhan lebih cepat selesai"),
                )
                val options: List<Pair<StreamQuality?, String>> = listOf(
                    null to t("Ikuti kualitas putar online di atas."),
                    StreamQuality.HIGH to t("Kualitas terbaik, file paling besar."),
                    StreamQuality.SAVER to
                        t("File kira-kira separuh — unduhan ±2x lebih cepat, suara sedikit di bawah Tinggi."),
                    StreamQuality.ULTRA_SAVER to
                        t("File kira-kira sepertiga — tercepat untuk jaringan lambat."),
                )
                for ((option, description) in options) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onDownloadQualityChange(option) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = downloadQuality == option,
                            onClick = { onDownloadQualityChange(option) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                option?.label ?: t("Sama dengan putar online"),
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                description,
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(t("Timer tidur"), t("Berhenti sendiri sesudah durasi / akhir lagu"))
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable(onClick = onSleepTimer)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(
                        Glyph.Moon, Modifier.size(26.dp),
                        tint = if (sleepLabel != null) primary else muted,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (sleepLabel != null) tf("Aktif — %s lagi", sleepLabel)
                            else t("Atur timer tidur"),
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            t("5–60 menit atau akhir lagu ini, dengan volume memudar."),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                    Text(t("Pilih"), color = primary, fontWeight = FontWeight.Bold)
                }
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        t("Durasi memudar sebelum berhenti"),
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t("Volume memudar halus selama durasi ini, juga pada mode akhir lagu. Hitung mundur tampil di bar atas dan pemutar (mm:ss)."),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (seconds in SLEEP_FADE_CHOICES) {
                            if (seconds == sleepFadeSeconds) {
                                Button(onClick = { onSleepFadeChange(seconds) }) {
                                    Text(tf("%d dtk", seconds))
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onSleepFadeChange(seconds) },
                                ) { Text(tf("%d dtk", seconds)) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(
                    t("Layar lirik"),
                    t("Layar tetap menyala selama lirik dibuka"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            onLyricsKeepScreenOnChange(!lyricsKeepScreenOn)
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(
                        Glyph.Sun, Modifier.size(26.dp),
                        tint = if (lyricsKeepScreenOn) primary else muted,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            t("Layar tetap menyala"),
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            t("Saat layar lirik terbuka, layar tidak mati kena batas waktu nyala HP — juga saat lagu dijeda. Hanya di layar lirik, bukan di tab atau pemutar biasa. Layar yang terus menyala memakai baterai lebih banyak."),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                    Switch(
                        checked = lyricsKeepScreenOn,
                        onCheckedChange = onLyricsKeepScreenOnChange,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(
                    t("Peralihan antarlagu"),
                    t("Tumpang-tindih halus antar-lagu, atau tanpa jeda"),
                )
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (crossfadeSeconds == 0) {
                                t("Peralihan antarlagu mati — lagu berganti tanpa jeda")
                            } else {
                                tf("Peralihan antarlagu %d detik", crossfadeSeconds)
                            },
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            tf("%d dtk", crossfadeSeconds),
                            color = primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Slider(
                        value = crossfadeSeconds.toFloat(),
                        onValueChange = { onCrossfadeChange(it.toInt()) },
                        valueRange = 0f..12f,
                        steps = 11,
                        modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = t("Peralihan antarlagu")
                        },
                    )
                    Text(
                        t("0 detik: lagu berikutnya langsung menyambung tanpa jeda. Di atas 0, akhir lagu memudar sementara awal lagu berikutnya masuk bersamaan. Berlaku untuk antrean berurutan, acak, radio, dan Android Auto; tidak berlaku saat mengulangi satu lagu atau timer tidur aktif. Selama detik tumpang-tindih, lagu yang masuk belum dipengaruhi equalizer dan bass boost — sesudahnya berlaku penuh lagi."),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(
                    t("Impor, cadangan & statistik"),
                    t("Playlist dari layanan lain, file cadangan, statistik dengar"),
                )
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    OutlinedButton(
                        onClick = onOpenImport,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(t("Impor playlist Spotify / YouTube")) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onOpenStats,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(t("Statistik dengarmu")) }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        t("Cadangan berisi playlist (termasuk Lagu Disukai), riwayat putar, dan pengaturan penting dalam satu file cadangan. File unduhan TIDAK ikut — lagunya bisa diunduh lagi dari playlist sesudah cadangan dipulihkan. Impor menggabung tanpa duplikat; pengaturan dari cadangan diterapkan."),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onExportBackup) { Text(t("Ekspor")) }
                        OutlinedButton(onClick = onShareBackup) { Text(t("Bagikan")) }
                        OutlinedButton(onClick = onImportBackup) { Text(t("Impor")) }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(
                    t("Mode mobil"),
                    t("Tombol sangat besar, layar tetap menyala"),
                )
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        t("Layar khusus berkendara: tombol sebelumnya, putar/jeda, berikutnya, hati, dan berhenti berukuran besar dengan teks kontras tinggi, plus lagu berikutnya. Layar tetap menyala hanya selama mode mobil terbuka. Juga bisa dibuka dari ikon mobil di pemutar."),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onOpenCarMode,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        GlyphIcon(
                            Glyph.Car, Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(t("Buka mode mobil"))
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(
                    t("Bagikan aplikasi"),
                    t("Kirim file aplikasi (APK) WaveList ke HP lain, tanpa internet"),
                )
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        if (apkInfo != null) {
                            tf("WaveList v%s · %s — file aplikasi (APK) yang sedang terpasang di HP ini, dikirim lewat Quick Share, Bluetooth, WhatsApp, dan sejenisnya.", apkInfo.versionName, fmtBytes(apkInfo.sizeBytes))
                        } else {
                            t("Kirim file aplikasi (APK) WaveList yang sedang terpasang di HP ini lewat Quick Share, Bluetooth, WhatsApp, dan sejenisnya.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        t("Penerima mungkin perlu mengizinkan pemasangan dari sumber ini (aplikasi pengirim file) di HP-nya. File aplikasi (APK) ini untuk jenis HP ini; HP lain sebaiknya mengambil rilis resmi di GitHub."),
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                    if (apkInfo?.hasSplits == true) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            t("Catatan: file aplikasi (APK) yang dikirim mungkin tidak lengkap untuk HP penerima — mengambil rilis resmi di GitHub lebih aman."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            if (!sharingApk) {
                                sharingApk = true
                                scope.launch {
                                    try {
                                        val file = withContext(Dispatchers.IO) {
                                            prepareApkShareFile(context)
                                        }
                                        shareApkFile(context, file)
                                    } catch (e: Exception) {
                                        Toast.makeText(
                                            context,
                                            localizedError(e, "Bagikan aplikasi gagal."),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    } finally {
                                        sharingApk = false
                                    }
                                }
                            }
                        },
                        enabled = !sharingApk,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (sharingApk) {
                            CircularProgressIndicator(
                                Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(t("Menyiapkan file aplikasi (APK)…"))
                        } else {
                            Text(t("Bagikan WaveList"))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                SettingsHeader(t("Equalizer"), t("Preset + band manual + bass boost perangkat"))
                val info = eqInfo
                when {
                    info == null && !eqChecked -> Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(t("Memeriksa equalizer perangkat…"), color = muted)
                    }
                    info == null -> Text(
                        t("Perangkat ini tidak menyediakan equalizer untuk aplikasi, atau pemutar belum siap. Putar lagu dulu lalu buka lagi pengaturan ini."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                    else -> {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t("Equalizer aktif"), fontWeight = FontWeight.Bold)
                                Text(
                                    tf("%d band · %d sampai +%d dB", info.bandFreqHz.size, info.minLevelMb / 100, info.maxLevelMb / 100),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                )
                            }
                            Switch(
                                checked = eq.enabled,
                                onCheckedChange = { updateEq(eq.copy(enabled = it)) },
                            )
                        }
                        if (info.presets.isNotEmpty()) {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                itemsIndexed(info.presets) { index, name ->
                                    if (eq.presetIndex == index) {
                                        Button(onClick = {}) { Text(name) }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                updateEq(
                                                    eq.copy(enabled = true, presetIndex = index)
                                                )
                                            }
                                        ) { Text(name) }
                                    }
                                }
                            }
                            if (eq.presetIndex >= 0) {
                                Text(
                                    tf("Preset \"%s\" dipakai. Geser slider band untuk manual.", info.presets.getOrNull(eq.presetIndex) ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                        info.bandFreqHz.forEachIndexed { band, freq ->
                            val level = eq.bandLevelsMb.getOrNull(band) ?: 0
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    fmtFreqHz(freq),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                    modifier = Modifier.width(64.dp),
                                )
                                Slider(
                                    value = level.toFloat(),
                                    onValueChange = { value ->
                                        val levels = MutableList(info.bandFreqHz.size) { i ->
                                            eq.bandLevelsMb.getOrNull(i) ?: 0
                                        }
                                        levels[band] = value.toInt()
                                        // Manual: lepas preset, terapkan saat geser selesai
                                        // (state lokal dulu supaya slider mulus).
                                        eq = eq.copy(
                                            enabled = true,
                                            presetIndex = -1,
                                            bandLevelsMb = levels,
                                        )
                                    },
                                    onValueChangeFinished = { updateEq(eq) },
                                    valueRange = info.minLevelMb.toFloat()..info.maxLevelMb.toFloat(),
                                    modifier = Modifier.weight(1f).semantics {
                                        contentDescription =
                                            tf("Equalizer %s", fmtFreqHz(freq))
                                    },
                                )
                                Text(
                                    "%+d dB".format(level / 100),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                    modifier = Modifier.width(52.dp),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t("Bass boost"), fontWeight = FontWeight.Bold)
                                Text(
                                    t("Menebalkan frekuensi rendah."),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                )
                            }
                            Switch(
                                checked = eq.bassEnabled,
                                onCheckedChange = { updateEq(eq.copy(bassEnabled = it)) },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                t("Kekuatan"),
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                                modifier = Modifier.width(64.dp),
                            )
                            Slider(
                                value = eq.bassStrength.toFloat(),
                                onValueChange = { value ->
                                    eq = eq.copy(
                                        bassEnabled = true,
                                        bassStrength = value.toInt(),
                                    )
                                },
                                onValueChangeFinished = { updateEq(eq) },
                                valueRange = 0f..1000f,
                                modifier = Modifier.weight(1f).semantics {
                                    contentDescription = t("Kekuatan bass boost")
                                },
                            )
                            Text(
                                "${eq.bassStrength / 10}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                                modifier = Modifier.width(52.dp),
                            )
                        }
                        Text(
                            t("Pengaturan EQ tersimpan dan diterapkan lagi setiap WaveList mulai memutar."),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item {
                StorageSettingsSection(
                    onClearCache = onClearCache,
                    onWipeAllData = onWipeAllData,
                )
            }

            item { NotificationSettingsSection() }

            item {
                SettingsHeader(
                    t("Bantuan"),
                    t("Jawaban cepat untuk hal yang paling sering ditanyakan"),
                )
                OutlinedButton(
                    onClick = onOpenHelp,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                ) { Text(t("Bantuan")) }
                Spacer(Modifier.height(16.dp))
            }

            item { AboutSettingsSection() }
        }
    }
}

/**
 * Bagian Notifikasi pemutar di Pengaturan: status izin + jalur minta
 * ulang bila penjelasan sesudah lagu pertama dulu ditolak. Bila
 * penolakan sudah permanen (dialog sistem tidak muncul lagi), jalan
 * keluarnya Pengaturan HP — pola yang sama dengan izin audio lokal.
 */
@Composable
fun NotificationSettingsSection() {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasPermission()) }
    var askedOnce by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok ->
        askedOnce = true
        granted = ok
    }
    val activity = context as? android.app.Activity
    val permanentlyDenied = askedOnce && !granted && activity != null &&
        Build.VERSION.SDK_INT >= 33 &&
        !ActivityCompat.shouldShowRequestPermissionRationale(
            activity, Manifest.permission.POST_NOTIFICATIONS,
        )
    SettingsHeader(
        t("Notifikasi pemutar"),
        t("Kontrol lagu dari layar kunci dan panel notifikasi"),
    )
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            when {
                granted -> t("Notifikasi pemutar sudah aktif.")
                permanentlyDenied ->
                    t("Izin notifikasi pernah ditolak, jadi dialog sistem tidak muncul lagi. Aktifkan notifikasi WaveList di Pengaturan HP.")
                else ->
                    t("Notifikasi pemutar belum diizinkan. Tanpa izin ini musik tetap jalan, tetapi kontrol dari layar kunci tidak tampil.")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
        )
        if (!granted) {
            Spacer(Modifier.height(10.dp))
            if (permanentlyDenied) {
                Button(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                android.provider.Settings
                                    .ACTION_APP_NOTIFICATION_SETTINGS,
                            ).putExtra(
                                android.provider.Settings.EXTRA_APP_PACKAGE,
                                context.packageName,
                            )
                        )
                    }
                }) { Text(t("Buka Pengaturan HP")) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { granted = hasPermission() }) {
                    Text(t("Sudah diberikan, periksa lagi"))
                }
            } else {
                Button(onClick = {
                    if (Build.VERSION.SDK_INT >= 33) {
                        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }) { Text(t("Izinkan notifikasi")) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/**
 * Kartu Tentang di akhir Pengaturan: versi aplikasi + versi komponen
 * inti, lisensi, privasi (aliran data keluar diungkap apa adanya),
 * penafian sumber musik, dan tautan kontak/repo resmi.
 */
@Composable
fun AboutSettingsSection() {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }
    SettingsHeader(
        t("Tentang WaveList"),
        t("Versi, lisensi, privasi, dan sumber musik"),
    )
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(
            t("WaveList adalah pemutar musik ringan tanpa iklan dan tanpa akun. Cari dan putar lagu, buat playlist, unduh untuk didengar tanpa internet, dan baca lirik — semuanya dari satu aplikasi kecil."),
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            tf(
                "Versi aplikasi: %s",
                remember { UpdateManager.currentVersionName(context) },
            ),
            fontWeight = FontWeight.Bold,
        )
        Text(
            tf("Versi komponen inti: %s", remember { coreVersion() }),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Spacer(Modifier.height(14.dp))
        Text(t("Lisensi"), fontWeight = FontWeight.Bold)
        Text(
            t("© IlwanLabs. WaveList gratis untuk penggunaan pribadi. Nama dan logo WaveList adalah milik IlwanLabs; jangan mengaku sebagai pembuatnya atau menjual ulang aplikasi ini."),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Spacer(Modifier.height(14.dp))
        Text(t("Privasi"), fontWeight = FontWeight.Bold)
        Text(
            t("WaveList tidak punya akun, iklan, atau pelacakan analitik. Playlist, Lagu Disukai, riwayat putar, unduhan, dan pengaturan tersimpan di HP ini dan tidak dicadangkan ke cloud oleh WaveList.\n\nAgar fitur online bekerja, sebagian permintaan memang dikirim keluar:\n• Pencarian dan pemutaran lagu dikirim ke YouTube Music.\n• Judul dan artis lagu dikirim ke LRCLIB untuk mencari lirik.\n• Baris lirik dikirim ke layanan terjemahan hanya saat kamu meminta terjemahan.\n• Pemeriksaan pembaruan menanyakan rilis terbaru ke GitHub.\n\nSaat pindah ke HP baru lewat transfer perangkat Android, playlist, riwayat, dan pengaturan bisa ikut bila kamu memilihnya; file unduhan tidak ikut. Kamu juga bisa membuat file cadangan sendiri di Pengaturan dan menyimpannya di tempat yang kamu pilih."),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Spacer(Modifier.height(14.dp))
        Text(t("Sumber musik"), fontWeight = FontWeight.Bold)
        Text(
            t("WaveList adalah pemutar, bukan layanan musik: lagu dan lirik berasal dari layanan pihak ketiga dan haknya milik pemilik masing-masing. WaveList tidak berafiliasi dengan YouTube, Google, Spotify, atau LRCLIB. Gunakan WaveList sesuai hukum dan ketentuan layanan yang berlaku di tempatmu."),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                openUrl("https://github.com/iluser/WaveList")
            }) { Text(t("Halaman resmi WaveList")) }
            OutlinedButton(onClick = {
                openUrl("https://github.com/iluser/WaveList/issues")
            }) { Text(t("Laporkan masalah")) }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { openUrl("mailto:ini.ilwan@gmail.com") }) {
            Text(t("Kirim email"))
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
fun SettingsHeader(title: String, subtitle: String) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------
// Pembaruan dalam aplikasi (0.6.7): banner Beranda + bagian Pengaturan
// ---------------------------------------------------------------------------

/**
 * Tombol aksi pembaruan bersama (banner + Pengaturan): unduh & pasang,
 * progres unduhan, izin instal, pasang sekarang, coba lagi.
 */
@Composable
fun UpdateActions(info: UpdateInfo, compact: Boolean = false) {
    val context = LocalContext.current
    val state = UpdateManager.state
    // Izin instal bisa berubah saat pengguna kembali dari Pengaturan
    // sistem; periksa ulang tiap resume.
    var canInstall by remember {
        mutableStateOf(UpdateManager.canInstallPackages(context))
    }
    DisposableEffect(context) {
        val activity = context as? ComponentActivity
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                canInstall = UpdateManager.canInstallPackages(context)
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    when (state) {
        is UpdateState.Downloading -> {
            val total = state.totalBytes.coerceAtLeast(1L)
            val percent = (state.downloadedBytes * 100 / total).toInt()
            Column(modifier = Modifier.fillMaxWidth()) {
                LinearProgressIndicator(
                    progress = { state.downloadedBytes.toFloat() / total },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tf("Mengunduh %s… %d%% (%s dari %s)", info.tag, percent, fmtBytes(state.downloadedBytes), fmtBytes(state.totalBytes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { UpdateManager.cancelDownload() }) {
                        Text(t("Batalkan"))
                    }
                }
            }
        }
        is UpdateState.Downloaded -> {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!canInstall) {
                    Text(
                        t("Unduhan selesai dan lolos pemeriksaan keamanan. Android perlu izin sekali: izinkan WaveList memasang aplikasi, lalu kembali ke sini."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { UpdateManager.openInstallPermissionSettings(context) },
                    ) { Text(t("Izinkan WaveList memasang aplikasi")) }
                } else {
                    Text(
                        t("Unduhan selesai dan lolos pemeriksaan keamanan. Ketuk untuk membuka pemasang — Android tetap meminta konfirmasi pemasangan."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { UpdateManager.installDownloaded() }) {
                        Text(tf("Pasang %s sekarang", info.tag))
                    }
                }
            }
        }
        is UpdateState.Failed -> {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { UpdateManager.downloadAndInstall() }) {
                    Text(t("Coba lagi"))
                }
            }
        }
        else -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = { UpdateManager.downloadAndInstall() }) {
                    GlyphIcon(
                        Glyph.Download, Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(t("Unduh & pasang"))
                }
                if (!compact) {
                    Text(
                        info.asset?.let { fmtBytes(it.sizeBytes) } ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Kartu pemberitahuan pembaruan di Beranda (tidak mengganggu). */
@Composable
fun UpdateBanner() {
    val info = UpdateManager.latestKnown ?: return
    if (!UpdateManager.bannerVisible &&
        UpdateManager.state !is UpdateState.Downloading &&
        UpdateManager.state !is UpdateState.Downloaded
    ) return
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(
                    Glyph.Download, Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        tf("Pembaruan tersedia: WaveList %s", info.tag),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        t("Unduh dan pasang langsung dari aplikasi ini."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (info.whatsNew.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    info.whatsNew,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            UpdateActions(info)
            if (UpdateManager.state !is UpdateState.Downloading &&
                UpdateManager.state !is UpdateState.Downloaded
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { UpdateManager.snooze() }) {
                        Text(t("Nanti"))
                    }
                    TextButton(onClick = { UpdateManager.skipVersion() }) {
                        Text(t("Lewati versi ini"))
                    }
                }
            }
        }
    }
}

/** Bagian t("Pembaruan") di Pengaturan: versi, cek manual, cek otomatis. */
@Composable
fun UpdateSettingsSection() {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val state = UpdateManager.state
    val info = UpdateManager.latestKnown
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsHeader(t("Pembaruan"), t("Versi baru dari rilis resmi GitHub WaveList"))
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(
                tf("Versi terpasang: %s", UpdateManager.currentVersionName(context)),
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            when {
                state is UpdateState.Checking -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(t("Memeriksa pembaruan…"), color = muted)
                }
                UpdateManager.updateAvailable && info != null -> {
                    Text(
                        tf("Ada versi baru: WaveList %s", info.tag),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    if (info.whatsNew.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            info.whatsNew,
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    UpdateActions(info)
                }
                state is UpdateState.Failed -> Text(
                    state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                state is UpdateState.UpToDate -> Text(
                    t("Sudah versi terbaru") + (info?.let { tf(" (rilis terakhir %s)", it.tag) } ?: "") + ".",
                    color = muted,
                )
                else -> Text(
                    t("Belum diperiksa. Pemeriksaan otomatis berjalan paling sering 1x/6 jam bila diaktifkan di bawah."),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { UpdateManager.check(manual = true) },
                enabled = state !is UpdateState.Checking &&
                    state !is UpdateState.Downloading,
            ) { Text(t("Periksa pembaruan")) }
        }
        Row(
            modifier = Modifier.fillMaxWidth()
                .clickable { UpdateManager.updateAutoCheck(!UpdateManager.autoCheck) }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t("Periksa pembaruan otomatis"), fontWeight = FontWeight.Bold)
                Text(
                    t("Pemeriksaan ke GitHub paling sering 1x/6 jam agar hemat kuota. Pemberitahuan hanya di dalam aplikasi."),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
            Switch(
                checked = UpdateManager.autoCheck,
                onCheckedChange = { UpdateManager.updateAutoCheck(it) },
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}
