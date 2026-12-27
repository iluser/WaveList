package com.ilwanlabs.wavelist

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import android.graphics.Color as AndroidColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ilwanlabs.wavelist.core.Lyrics
import com.ilwanlabs.wavelist.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Palet layar lirik mengikuti tema (Tahap C): tema gelap = imersif
 * gelap seperti sebelumnya (teks putih di atas gradasi artwork +
 * scrim hitam); tema terang = gradasi artwork dicampur ke latar
 * terang, teks gelap, scrim berwarna latar. [fg] adalah warna teks/
 * ikon utama, [onFg] teks di atas pill/tombol berwarna [fg].
 */
private data class LyricsPalette(
    val dark: Boolean,
    val fg: Color,
    val onFg: Color,
    val scrim: Color,
    val warning: Color,
)

@Composable
private fun lyricsPalette(): LyricsPalette {
    val scheme = MaterialTheme.colorScheme
    return if (scheme.isDark) {
        LyricsPalette(
            dark = true,
            fg = Color.White,
            onFg = Color(0xFF0B2E2A),
            scrim = Color.Black,
            warning = Color(0xFFFFD9A0),
        )
    } else {
        LyricsPalette(
            dark = false,
            fg = scheme.onSurface,
            onFg = Color.White,
            scrim = scheme.background,
            warning = Color(0xFF7A4D00),
        )
    }
}

/**
 * Layar lirik imersif ala Spotify/Apple Music: layar penuh di atas semua
 * tab (tanpa header aplikasi dan bottom nav), latar gradasi warna dominan
 * artwork, baris aktif besar di tengah layar, kontrol player tetap di
 * bawah. Lirik sinkron per baris (LRCLIB) — bukan per kata; efek sapuan
 * pada baris aktif hanya mengikuti progres durasi baris itu.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LyricsScreen(
    song: Song,
    lyrics: Lyrics?,
    lyricsLoading: Boolean,
    lyricsError: String?,
    liked: Boolean,
    isPlaying: Boolean,
    buffering: Boolean,
    durationMs: Long,
    // Posisi dibaca lewat lambda supaya layar ini tidak recompose 4x/detik;
    // hanya baris aktif + kontrol bawah yang mengikuti posisi.
    positionProvider: () -> Long,
    onClose: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleLike: () -> Unit,
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: () -> Unit,
    onRetryLyrics: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = lyricsPalette()

    // Layar tetap menyala HANYA selama layar lirik ini terbuka dan opsi
    // aktif: flag window dipasang saat masuk, dilepas saat opsi dimatikan
    // atau layar lirik ditutup (dispose). Tab/player biasa tidak pernah
    // menahan layar. Sengaja tanpa timeout sendiri — dijeda lama pun
    // layar tetap menyala sesuai opsi; trade-off baterai ada di Pengaturan.
    DisposableEffect(keepScreenOn) {
        val window = (context as? Activity
            ?: (context as? ContextWrapper)?.baseContext as? Activity)?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    val listState = rememberLazyListState()

    // --- Terjemahan (ID) + romanisasi (0.7.1) ------------------------------
    // Toggle diingat persisten; terjemahan diminta sekali lalu disimpan
    // permanen per lagu (LyricsTranslationStore), romanisasi murni lokal.
    val settingsStore = remember { SettingsStore(context) }
    var offsetMs by remember(song.videoId) {
        mutableStateOf(settingsStore.lyricsOffsetMs(song.videoId))
    }
    fun setOffset(value: Long) {
        offsetMs = value.coerceIn(-10_000L, 10_000L)
        settingsStore.setLyricsOffsetMs(song.videoId, offsetMs)
    }
    var translateOn by remember { mutableStateOf(settingsStore.lyricsTranslate) }
    var romanizeOn by remember { mutableStateOf(settingsStore.lyricsRomanize) }
    var translation by remember(song.videoId) { mutableStateOf<List<String?>?>(null) }
    var translationLoading by remember(song.videoId) { mutableStateOf(false) }
    var translationProgress by remember(song.videoId) { mutableStateOf("") }
    var translationError by remember(song.videoId) { mutableStateOf<String?>(null) }
    var translationRetry by remember(song.videoId) { mutableIntStateOf(0) }
    val translationStore = remember { LyricsTranslationStore(context) }
    val effectiveTarget = settingsStore.translationTarget
        .takeIf { it != "follow" } ?: I18n.lang
    // Penjaga race: lagu bisa berganti selagi terjemahan dimuat; hasil
    // untuk lagu lama tidak boleh menempel ke lagu baru.
    val currentVideoId by rememberUpdatedState(song.videoId)

    LaunchedEffect(song.videoId, lyrics, translateOn, translationRetry) {
        val current = lyrics ?: return@LaunchedEffect
        if (!translateOn) return@LaunchedEffect
        val forVideoId = song.videoId
        val sourceLines = current.lines.map { it.text }
        val cached = withContext(Dispatchers.IO) {
            translationStore.get(song.videoId, sourceLines, effectiveTarget)
        }
        val cachedComplete = cached != null && sourceLines.indices.all {
            sourceLines[it].isBlank() || cached[it] != null
        }
        if (cachedComplete) {
            if (currentVideoId != forVideoId) return@LaunchedEffect
            translation = cached
            translationError = null
            return@LaunchedEffect
        }
        if (cached != null) translation = cached
        if (translation != null && translationRetry == 0) return@LaunchedEffect
        translationLoading = true
        translationError = null
        try {
            // Progresif: baris sekitar posisi putar diterjemahkan
            // dulu dan tiap bagian langsung tampil, tidak menunggu
            // semua selesai.
            val priority = current.lines.indexOfLast {
                it.startMs in 0..positionProvider()
            }.coerceAtLeast(0)
            val result = LyricsTranslator.translateToIndonesian(
                    targetLang = effectiveTarget,
                sourceLines, priorityIndex = priority, initial = cached,
            ) { partial, done, total ->
                if (currentVideoId == forVideoId) {
                    translation = partial
                    translationProgress =
                        if (total > 1) tf("Menerjemahkan… %d/%d bagian", done, total)
                        else t("Menerjemahkan…")
                }
            }
            if (currentVideoId != forVideoId) return@LaunchedEffect
            translation = result.lines
            translationError = result.error
            withContext(Dispatchers.IO) {
                translationStore.save(forVideoId, sourceLines, result.lines, effectiveTarget)
            }
        } catch (e: Exception) {
            // Lirik asli tetap tampil; kegagalan hanya jadi catatan jujur.
            translationError = localizedError(e, "Terjemahan gagal dimuat.")
        } finally {
            translationLoading = false
            translationProgress = ""
        }
    }

    val lyricTexts = remember(lyrics) { lyrics?.lines?.map { it.text } ?: emptyList() }
    val scripts = remember(lyricTexts) { lyricsScripts(lyricTexts) }
    val romanizable = remember(lyricTexts) { hasRomanizableScript(lyricTexts) }
    val romanizedLines = remember(lyricTexts, romanizeOn) {
        if (!romanizeOn) emptyList()
        else lyricTexts.map { CoreAlgo.romanize(it) }
    }
    // Terjemahan yang hampir semua sama dengan aslinya = lirik memang
    // sudah Bahasa Indonesia; katakan terus terang, jangan pura-pura.
    val translationLooksIndonesian = remember(translation, lyricTexts) {
        val t = translation ?: return@remember false
        val pairs = lyricTexts.indices.filter {
            lyricTexts[it].isNotBlank() && t.getOrNull(it) != null
        }
        pairs.size >= 4 && pairs.count {
            t[it].equals(lyricTexts[it], ignoreCase = true)
        } >= pairs.size * 4 / 5
    }

    // --- Warna dominan artwork -------------------------------------------
    var dominant by remember { mutableStateOf(Color(0xFF0B2E2A)) }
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
    val animatedDominant by animateColorAsState(
        targetValue = dominant, animationSpec = tween(900), label = "lyricsBg",
    )

    // --- Baris aktif -------------------------------------------------------
    val synced = lyrics?.synced == true
    var activeIndex by remember(song.videoId, lyrics) { mutableIntStateOf(-1) }
    LaunchedEffect(song.videoId, lyrics, offsetMs) {
        if (!synced) {
            activeIndex = -1
            return@LaunchedEffect
        }
        val lines = lyrics!!.lines
        snapshotFlow { positionProvider() }.collect { pos ->
            val idx = lines.indexOfLast { it.startMs in 0..(pos + offsetMs) }
            if (idx != activeIndex) activeIndex = idx
        }
    }

    // Intro instrumental panjang: titik-titik bernapas sebelum baris pertama.
    val firstStartMs = lyrics?.lines?.firstOrNull()?.startMs ?: -1L
    val showIntroDots = synced && firstStartMs > 8_000
    val itemOffset = if (showIntroDots) 1 else 0

    // --- Scroll manual vs auto-scroll --------------------------------------
    var browsing by remember(song.videoId) { mutableStateOf(false) }
    var resumeJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    resumeJob?.cancel()
                    browsing = true
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    resumeJob?.cancel()
                    resumeJob = scope.launch {
                        // Beri waktu membaca; sesudah itu kembali mengikuti lagu.
                        delay(5_000)
                        browsing = false
                    }
                }
            }
        }
    }

    suspend fun scrollToActive(animate: Boolean) {
        val target = when {
            !synced -> return
            activeIndex >= 0 -> itemOffset + activeIndex
            showIntroDots -> 0
            else -> return
        }
        val viewport = listState.layoutInfo.viewportSize.height
        val itemSize = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == target }?.size ?: 140
        // Baris aktif di sekitar tengah area lirik, bukan menempel di atas.
        val offset = -(viewport * 0.44f - itemSize / 2f).toInt()
        runCatching {
            if (animate) listState.animateScrollToItem(target, offset)
            else listState.scrollToItem(target, offset)
        }
    }

    // Lompat langsung saat lirik baru termuat / lagu berganti, lalu animasi
    // halus tiap baris aktif berganti (kecuali pengguna sedang scroll manual).
    var positionedFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(song.videoId, lyrics) {
        if (lyrics != null) {
            browsing = false
            scrollToActive(animate = false)
            positionedFor = song.videoId
        }
    }
    LaunchedEffect(activeIndex, browsing) {
        if (!browsing && positionedFor == song.videoId) {
            scrollToActive(animate = true)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Latar: gradasi warna dominan + artwork redup + scrim.
        // Tema terang: warna dominan (dipaksa gelap) dicampur ke
        // latar terang dan scrimnya berwarna latar, bukan hitam.
        val lyricsBackground = MaterialTheme.colorScheme.background
        val gradientTop = if (palette.dark) {
            animatedDominant
        } else {
            lerp(animatedDominant, lyricsBackground, 0.80f)
        }
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colors = listOf(
                        gradientTop,
                        gradientTop.copy(alpha = 0.82f),
                        if (palette.dark) Color(0xFF050807) else lyricsBackground,
                    ),
                )
            )
        )
        AsyncImage(
            model = thumbAt(song.thumbnailUrl, 540),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = if (palette.dark) 0.26f else 0.16f
            },
        )
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colors = if (palette.dark) {
                        listOf(
                            palette.scrim.copy(alpha = 0.34f),
                            palette.scrim.copy(alpha = 0.52f),
                            palette.scrim.copy(alpha = 0.86f),
                        )
                    } else {
                        listOf(
                            palette.scrim.copy(alpha = 0.18f),
                            palette.scrim.copy(alpha = 0.38f),
                            palette.scrim.copy(alpha = 0.72f),
                        )
                    },
                )
            )
        )

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            // Header ramping: tutup + judul satu baris + sumber lirik.
            // Font besar: pill layar-menyala + sumber turun ke baris
            // chip sendiri (FlowRow) supaya judul tidak pecah vertikal
            // dan chip tidak bertumpuk/kepotong.
            val largeFont = LocalDensity.current.fontScale >= 1.25f
            val keepPill = @Composable {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (keepScreenOn) palette.fg.copy(alpha = 0.92f)
                            else palette.scrim.copy(alpha = 0.38f),
                        )
                        .clickable(onClick = onToggleKeepScreenOn)
                        .semantics {
                            contentDescription = if (keepScreenOn) {
                                t("Layar tetap menyala aktif. Ketuk untuk mematikan.")
                            } else {
                                t("Layar tetap menyala mati. Ketuk untuk mengaktifkan.")
                            }
                        }
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(
                        Glyph.Sun, Modifier.size(17.dp),
                        tint = if (keepScreenOn) palette.onFg
                        else palette.fg.copy(alpha = 0.75f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (keepScreenOn) t("Tetap menyala") else t("Layar normal"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (keepScreenOn) palette.onFg
                        else palette.fg.copy(alpha = 0.85f),
                        maxLines = 1, softWrap = false,
                    )
                }
            }
            val sourceText = @Composable {
                if (lyrics != null) {
                    Text(
                        if (synced) tf("Sinkron · %s", lyrics.source) else lyrics.source,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.fg.copy(alpha = 0.65f),
                        maxLines = 1, softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(48.dp).semantics {
                        contentDescription = t("Tutup lirik")
                    },
                ) {
                    GlyphIcon(Glyph.ChevronDown, Modifier.size(30.dp), tint = palette.fg)
                }
                Text(
                    t("Lirik"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.fg,
                    maxLines = 1, softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!largeFont) {
                    keepPill()
                    Spacer(Modifier.width(10.dp))
                    sourceText()
                    Spacer(Modifier.width(4.dp))
                }
            }
            if (largeFont) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    keepPill()
                    sourceText()
                }
            }

            // Toggle terjemahan + romanisasi (hanya bila lirik ada).
            if (lyrics != null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LyricsTogglePill(
                        label = t("Terjemahan"),
                        active = translateOn,
                        onClick = {
                            translateOn = !translateOn
                            settingsStore.lyricsTranslate = translateOn
                        },
                    )
                    if (scripts.isNotEmpty()) {
                        LyricsTogglePill(
                            label = t("Huruf Latin"),
                            active = romanizeOn,
                            onClick = {
                                romanizeOn = !romanizeOn
                                settingsStore.lyricsRomanize = romanizeOn
                            },
                        )
                    }
                    when {
                        translateOn && translationLoading -> Text(
                            translationProgress.ifBlank { t("Menerjemahkan…") },
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.fg.copy(alpha = 0.75f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        translateOn && effectiveTarget == "id" && translationLooksIndonesian -> Text(
                            t("Lirik tampaknya sudah Bahasa Indonesia"),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.fg.copy(alpha = 0.75f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        romanizeOn && !romanizable &&
                            LyricsScript.HANZI in scripts -> Text(
                            t("Cara baca huruf Latin untuk aksara Hanzi belum didukung"),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.fg.copy(alpha = 0.75f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (translateOn && translationError != null) {
                    Text(
                        translationError!! + " " + t("Ketuk di sini untuk coba lagi."),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.warning,
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                translation = null
                                translationRetry++
                            }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }

            // Offset sinkron manual + cari ulang: sumber lirik kadang
            // beda versi intro, jadi geser +-0,5 dtk per lagu (tersimpan).
            FlowRow(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (synced) {
                    LyricsTogglePill(label = t("-0,5 dtk"), active = false,
                        onClick = { setOffset(offsetMs - 500L) })
                    Text(
                        if (offsetMs == 0L) t("Sinkron pas")
                        else tf(
                            "Geser %s dtk",
                            (if (offsetMs > 0) "+" else "") + (offsetMs / 1000.0),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.fg.copy(alpha = 0.8f), maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .clickable { setOffset(0L) }
                            .padding(horizontal = 4.dp, vertical = 14.dp),
                    )
                    LyricsTogglePill(label = t("+0,5 dtk"), active = false,
                        onClick = { setOffset(offsetMs + 500L) })
                }
                LyricsTogglePill(label = t("Cari lirik lagi"), active = false,
                    onClick = onRetryLyrics)
            }

            // Area lirik.
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    lyricsLoading && lyrics == null -> Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = palette.fg)
                        Spacer(Modifier.height(14.dp))
                        Text(
                            t("Memuat lirik…"),
                            color = palette.fg.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    lyrics == null -> Column(
                        modifier = Modifier.align(Alignment.Center)
                            .padding(horizontal = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        GlyphIcon(
                            Glyph.Lyrics, Modifier.size(44.dp),
                            tint = palette.fg.copy(alpha = 0.55f),
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            lyricsError ?: t("Lirik tidak tersedia untuk lagu ini."),
                            color = palette.fg.copy(alpha = 0.9f),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            t("Musik tetap berjalan — tutup layar ini untuk kembali ke pemutar."),
                            color = palette.fg.copy(alpha = 0.6f),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 28.dp, end = 28.dp, top = 48.dp, bottom = 120.dp,
                        ),
                    ) {
                        if (showIntroDots) {
                            item(key = "intro-dots") {
                                IntroDots(
                                    active = activeIndex < 0,
                                    positionProvider = { positionProvider() + offsetMs },
                                    firstStartMs = firstStartMs,
                                )
                            }
                        }
                        itemsIndexed(
                            lyrics.lines,
                            key = { index, line -> "lyric-$index-${line.startMs}" },
                        ) { index, line ->
                            val nextStart = lyrics.lines.getOrNull(index + 1)?.startMs
                                ?.takeIf { it > line.startMs }
                                ?: durationMs.takeIf { it > line.startMs }
                                ?: (line.startMs + 4_000)
                            LyricLineRow(
                                text = line.text,
                                subLines = listOfNotNull(
                                    romanizedLines.getOrNull(index)
                                        ?.takeIf { romanizeOn },
                                    translation?.getOrNull(index)
                                        ?.takeIf { translateOn },
                                ),
                                synced = synced,
                                active = synced && index == activeIndex,
                                distance = if (synced && activeIndex >= 0) {
                                    index - activeIndex
                                } else 0,
                                startMs = line.startMs,
                                nextStartMs = nextStart,
                                positionProvider = { positionProvider() + offsetMs },
                                onClick = if (synced && line.startMs >= 0) {
                                    {
                                        browsing = false
                                        resumeJob?.cancel()
                                        onSeek((line.startMs - offsetMs).coerceAtLeast(0L))
                                    }
                                } else null,
                            )
                        }
                    }
                }

                // Tombol sinkronkan lagi saat pengguna scroll manual.
                if (browsing && synced) {
                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp)
                            .clip(RoundedCornerShape(50))
                            .background(palette.fg.copy(alpha = 0.88f))
                            .clickable {
                                browsing = false
                                resumeJob?.cancel()
                                scope.launch { scrollToActive(animate = true) }
                            }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlyphIcon(Glyph.Lyrics, Modifier.size(17.dp), tint = palette.onFg)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            t("Kembali ke baris aktif"),
                            color = palette.onFg,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1, softWrap = false,
                        )
                    }
                }
            }

            // Kontrol player tetap di bawah, tanpa keluar dari lirik.
            LyricsControls(
                song = song,
                liked = liked,
                isPlaying = isPlaying,
                buffering = buffering,
                durationMs = durationMs,
                positionProvider = positionProvider,
                onToggle = onToggle,
                onNext = onNext,
                onPrev = onPrev,
                onSeek = onSeek,
                onToggleLike = onToggleLike,
            )
        }
    }
}

@Composable
private fun LyricLineRow(
    text: String,
    subLines: List<String> = emptyList(),
    synced: Boolean,
    active: Boolean,
    distance: Int,
    startMs: Long,
    nextStartMs: Long,
    positionProvider: () -> Long,
    onClick: (() -> Unit)?,
) {
    val palette = lyricsPalette()
    // Baris kosong di data lirik = jeda instrumental: tampilkan titik redup.
    if (text.isBlank()) {
        Box(
            modifier = Modifier.fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = 12.dp),
        ) {
            Text(
                "•••",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = palette.fg.copy(alpha = if (active) 0.95f else 0.3f),
            )
        }
        return
    }

    val targetAlpha = when {
        !synced -> 0.94f
        active -> 1f
        distance == -1 -> 0.42f
        distance == 1 -> 0.58f
        distance == -2 -> 0.3f
        distance == 2 -> 0.4f
        distance < 0 -> 0.2f
        else -> 0.26f
    }
    val alpha by animateFloatAsState(
        targetValue = targetAlpha, animationSpec = tween(450), label = "lyricAlpha",
    )
    val scale by animateFloatAsState(
        targetValue = if (active) 1f else 0.94f,
        animationSpec = tween(450), label = "lyricScale",
    )

    // Sapuan karaoke sebatas durasi baris (data hanya per baris, bukan
    // per kata): hanya baris aktif yang mengikuti posisi.
    var fraction by remember(startMs) { mutableStateOf(0f) }
    LaunchedEffect(active, startMs, nextStartMs) {
        if (!active) return@LaunchedEffect
        snapshotFlow { positionProvider() }.collect { pos ->
            val span = (nextStartMs - startMs).coerceAtLeast(1L)
            fraction = ((pos - startMs).toFloat() / span).coerceIn(0f, 1f)
        }
    }
    val animatedFraction by animateFloatAsState(
        targetValue = if (active) fraction else 0f,
        animationSpec = tween(240, easing = LinearEasing), label = "lyricSweep",
    )

    val lyricScale = LocalDensity.current.fontScale.coerceIn(1f, 1.35f)
    val baseStyle = TextStyle(
        fontSize = (28f / lyricScale).sp,
        lineHeight = (36f / lyricScale).sp,
        fontWeight = if (active || !synced) FontWeight.ExtraBold else FontWeight.Bold,
        color = palette.fg,
    )
    val style = if (active) {
        baseStyle.copy(
            brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to palette.fg,
                    (animatedFraction - 0.12f).coerceIn(0f, 1f) to palette.fg,
                    (animatedFraction + 0.12f).coerceIn(0f, 1f) to
                        palette.fg.copy(alpha = 0.62f),
                    1f to palette.fg.copy(alpha = 0.62f),
                ),
            ),
        )
    } else baseStyle

    Column(
        modifier = Modifier.fillMaxWidth()
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 11.dp),
    ) {
        Text(text = text, style = style)
        // Romanisasi lalu terjemahan, lebih kecil dan redup di bawah
        // baris asli; baris aktif membuat keduanya ikut terang lewat
        // alpha kolom ini.
        for (sub in subLines) {
            Text(
                text = sub,
                fontSize = (17f / lyricScale).sp,
                lineHeight = (23f / lyricScale).sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.fg.copy(alpha = if (active) 0.88f else 0.72f),
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

@Composable
private fun LyricsTogglePill(label: String, active: Boolean, onClick: () -> Unit) {
    val palette = lyricsPalette()
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .background(
                if (active) palette.fg.copy(alpha = 0.92f)
                else palette.scrim.copy(alpha = 0.38f),
            )
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = if (active) {
                    tf("%s aktif. Ketuk untuk mematikan.", label)
                } else {
                    tf("%s mati. Ketuk untuk mengaktifkan.", label)
                }
            }
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (active) palette.onFg
            else palette.fg.copy(alpha = 0.85f),
            maxLines = 1, softWrap = false,
        )
    }
}

@Composable
private fun IntroDots(
    active: Boolean,
    positionProvider: () -> Long,
    firstStartMs: Long,
) {
    val palette = lyricsPalette()
    var fraction by remember(firstStartMs) { mutableStateOf(0f) }
    LaunchedEffect(active, firstStartMs) {
        if (!active) return@LaunchedEffect
        snapshotFlow { positionProvider() }.collect { pos ->
            fraction = (pos.toFloat() / firstStartMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        }
    }
    val transition = rememberInfiniteTransition(label = "introDots")
    Row(
        modifier = Modifier.padding(vertical = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(3) { i ->
            val pulse by transition.animateFloat(
                initialValue = 0.35f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(700, delayMillis = i * 180),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "introDot$i",
            )
            val filled = fraction >= (i + 1) / 3f
            Box(
                modifier = Modifier.size(13.dp).clip(CircleShape).background(
                    palette.fg.copy(
                        alpha = when {
                            !active -> 0.22f
                            filled -> 0.95f
                            else -> 0.3f + 0.45f * pulse
                        },
                    ),
                ),
            )
        }
    }
}

@Composable
private fun LyricsControls(
    song: Song,
    liked: Boolean,
    isPlaying: Boolean,
    buffering: Boolean,
    durationMs: Long,
    positionProvider: () -> Long,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleLike: () -> Unit,
) {
    var positionMs by remember { mutableLongStateOf(positionProvider()) }
    LaunchedEffect(Unit) {
        snapshotFlow { positionProvider() }.collect { positionMs = it }
    }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shownPosition = dragging?.let { (it * durationMs).toLong() } ?: positionMs
    val accent = MaterialTheme.colorScheme.primary
    val palette = lyricsPalette()

    Column(
        modifier = Modifier.fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ArtworkImage(
                song.thumbnailUrl, 168,
                Modifier.size(if (LocalDensity.current.fontScale >= 1.25f) 46.dp else 54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.fg.copy(alpha = 0.12f)),
                contentDescription = song.title,
            )
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    song.title,
                    color = palette.fg,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(song.artist, song.album)
                        .filter { !it.isNullOrBlank() }.joinToString(" • "),
                    color = palette.fg.copy(alpha = 0.68f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            HeartButton(
                liked = liked, onToggle = onToggleLike, iconSize = 27.dp,
                likedTint = accent, unlikedTint = palette.fg.copy(alpha = 0.85f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Slider(
            value = if (durationMs > 0) {
                (shownPosition.toFloat() / durationMs).coerceIn(0f, 1f)
            } else 0f,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { onSeek((it * durationMs).toLong()) }
                dragging = null
            },
            enabled = durationMs > 0,
            colors = SliderDefaults.colors(
                thumbColor = palette.fg,
                activeTrackColor = palette.fg,
                inactiveTrackColor = palette.fg.copy(alpha = 0.3f),
            ),
            modifier = Modifier.fillMaxWidth().height(28.dp).semantics {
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
            Text(
                fmtTime(shownPosition / 1000),
                color = palette.fg.copy(alpha = 0.72f),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "-" + fmtTime(((durationMs - shownPosition).coerceAtLeast(0)) / 1000),
                color = palette.fg.copy(alpha = 0.72f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            IconButton(
                onClick = onPrev,
                modifier = Modifier.size(56.dp).semantics {
                    contentDescription = t("Lagu sebelumnya")
                },
            ) {
                GlyphIcon(Glyph.Prev, Modifier.size(36.dp), tint = palette.fg)
            }
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier.size(68.dp).clip(CircleShape)
                    .background(palette.fg)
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
                if (buffering) {
                    CircularProgressIndicator(
                        Modifier.size(30.dp), strokeWidth = 3.dp, color = palette.onFg,
                    )
                } else {
                    AnimatedPlayPauseIcon(
                        isPlaying, Modifier.size(36.dp), tint = palette.onFg,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            IconButton(
                onClick = onNext,
                modifier = Modifier.size(56.dp).semantics {
                    contentDescription = t("Lagu berikutnya")
                },
            ) {
                GlyphIcon(Glyph.Next, Modifier.size(36.dp), tint = palette.fg)
            }
        }
    }
}

/**
 * Warna dominan artwork tanpa dependency Palette: rata-rata piksel yang
 * dibobot kejenuhan warna (area abu/putih/hitam tidak mendominasi), lalu
 * digelapkan supaya teks putih selalu terbaca di atasnya.
 */
internal fun dominantColor(bitmap: Bitmap): Color {
    var rSum = 0.0
    var gSum = 0.0
    var bSum = 0.0
    var weightSum = 0.0
    val stepX = (bitmap.width / 32).coerceAtLeast(1)
    val stepY = (bitmap.height / 32).coerceAtLeast(1)
    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            val pixel = bitmap.getPixel(x, y)
            val hsv = FloatArray(3)
            AndroidColor.colorToHSV(pixel, hsv)
            // Bobot: warna jenuh dan tidak terlalu gelap/terang menang.
            val weight = 0.15 + hsv[1] * hsv[1] * 2.2 +
                (if (hsv[2] in 0.18f..0.92f) 0.35 else 0.0)
            rSum += AndroidColor.red(pixel) * weight
            gSum += AndroidColor.green(pixel) * weight
            bSum += AndroidColor.blue(pixel) * weight
            weightSum += weight
            x += stepX
        }
        y += stepY
    }
    if (weightSum == 0.0) return Color(0xFF0B2E2A)
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(
        AndroidColor.rgb(
            (rSum / weightSum).toInt(),
            (gSum / weightSum).toInt(),
            (bSum / weightSum).toInt(),
        ),
        hsv,
    )
    // Jaga kesan warna artwork, tapi paksa cukup gelap untuk teks putih.
    hsv[1] = hsv[1].coerceIn(0.38f, 0.85f)
    hsv[2] = hsv[2].coerceIn(0.16f, 0.42f)
    val darkened = AndroidColor.HSVToColor(hsv)
    return Color(
        red = AndroidColor.red(darkened),
        green = AndroidColor.green(darkened),
        blue = AndroidColor.blue(darkened),
    )
}
