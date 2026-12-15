package com.ilwanlabs.wavelist

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import coil.compose.AsyncImage
import com.google.common.util.concurrent.MoreExecutors
import androidx.media3.datasource.HttpDataSource
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.StreamInfo
import com.ilwanlabs.wavelist.core.coreVersion
import com.ilwanlabs.wavelist.core.invalidateStream
import com.ilwanlabs.wavelist.core.resolveStream
import com.ilwanlabs.wavelist.core.resolveStreamExcluding
import com.ilwanlabs.wavelist.core.searchSongs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val WaveListColors = darkColorScheme(
    primary = Color(0xFF9BE15D),
    onPrimary = Color(0xFF10240A),
    secondary = Color(0xFF7FD1C0),
    background = Color(0xFF0C1210),
    surface = Color(0xFF141C18),
    surfaceVariant = Color(0xFF1E2A23),
    onBackground = Color(0xFFE7F0E9),
    onSurface = Color(0xFFE7F0E9),
    onSurfaceVariant = Color(0xFFA9BDB0),
    error = Color(0xFFFFB4A2),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1,
            )
        }
        setContent {
            MaterialTheme(colorScheme = WaveListColors) {
                Surface(modifier = Modifier.fillMaxSize()) { WaveListApp() }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Ikon gambar-sendiri (tanpa dependensi material-icons yang berat)
// ---------------------------------------------------------------------------

enum class Glyph { Play, Pause, Next, Prev, Search, Close, Back, Note }

@Composable
fun GlyphIcon(glyph: Glyph, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        fun tri(x0: Float, x1: Float) = Path().apply {
            moveTo(w * x0, h * 0.18f); lineTo(w * x1, h * 0.5f); lineTo(w * x0, h * 0.82f); close()
        }
        when (glyph) {
            Glyph.Play -> drawPath(tri(0.28f, 0.82f), tint)
            Glyph.Pause -> {
                drawRect(tint, Offset(w * 0.26f, h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.16f, h * 0.6f))
                drawRect(tint, Offset(w * 0.58f, h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.16f, h * 0.6f))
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
        }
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

suspend fun mediaItemFor(song: Song, excludeClient: String? = null): Pair<MediaItem, StreamInfo> {
    val stream = withContext(Dispatchers.IO) {
        if (excludeClient == null) resolveStream(song.videoId)
        else resolveStreamExcluding(song.videoId, excludeClient)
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

// ---------------------------------------------------------------------------
// Aplikasi
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WaveListApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var controller by remember { mutableStateOf<MediaController?>(null) }
    var query by remember { mutableStateOf("") }
    var lastQuery by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var searchedOnce by remember { mutableStateOf(false) }

    var queue by remember { mutableStateOf<List<Song>>(emptyList()) }
    var windowStart by remember { mutableIntStateOf(0) } // indeks queue dari item player pertama
    var currentIndex by remember { mutableIntStateOf(-1) } // indeks di queue
    var isPlaying by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var resolvingIndex by remember { mutableIntStateOf(-1) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var showPlayer by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    var expandJob by remember { mutableStateOf<Job?>(null) }
    // Klien InnerTube asal URL tiap lagu (untuk retry saat HTTP 403) dan
    // penanda retry yang sudah dicoba (videoId+client), sekali per klien.
    val streamClientByVideo = remember { mutableStateMapOf<String, String>() }
    val retriedKeys = remember { mutableSetOf<String>() }

    val currentSong = queue.getOrNull(currentIndex)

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

    fun expandWindow() {
        val c = controller ?: return
        val gen = generation
        expandJob?.cancel()
        expandJob = scope.launch {
            // Jendela antrean di player: [sebelumnya, sekarang, berikutnya],
            // diperluas tiap lagu berganti supaya next/prev headset tetap jalan
            // tanpa me-resolve 20 lagu sekaligus (hemat jaringan, hindari flag bot).
            runCatching {
                val cur = currentIndex
                if (cur > 0 && windowStart > cur - 1) {
                    val (prev, prevInfo) = mediaItemFor(queue[cur - 1])
                    streamClientByVideo[queue[cur - 1].videoId] = prevInfo.clientName
                    if (gen == generation) {
                        c.addMediaItem(0, prev)
                        windowStart = cur - 1
                    }
                }
                val windowEnd = windowStart + c.mediaItemCount - 1
                if (cur >= 0 && cur + 1 < queue.size && windowEnd < cur + 1) {
                    val (next, nextInfo) = mediaItemFor(queue[cur + 1])
                    streamClientByVideo[queue[cur + 1].videoId] = nextInfo.clientName
                    if (gen == generation) c.addMediaItem(next)
                }
            } // gagal prefetch tidak fatal: next manual akan resolve ulang
        }
    }

    fun playAt(index: Int) {
        val c = controller ?: return
        val song = queue.getOrNull(index) ?: return
        generation++
        val gen = generation
        resolvingIndex = index
        playerError = null
        scope.launch {
            try {
                val (item, info) = mediaItemFor(song)
                streamClientByVideo[song.videoId] = info.clientName
                if (gen != generation) return@launch
                c.setMediaItem(item)
                c.prepare()
                c.play()
                windowStart = index
                currentIndex = index
                expandWindow()
            } catch (e: Exception) {
                if (gen == generation) {
                    playerError = "Gagal memutar \"${song.title}\": ${e.message ?: e.javaClass.simpleName}"
                }
            } finally {
                if (gen == generation) resolvingIndex = -1
            }
        }
    }

    fun playFromResults(index: Int) {
        queue = results
        playAt(index)
    }

    fun next() {
        val c = controller ?: return
        if (c.hasNextMediaItem()) c.seekToNextMediaItem()
        else if (currentIndex + 1 < queue.size) playAt(currentIndex + 1)
    }

    fun prev() {
        val c = controller ?: return
        when {
            c.currentPosition > 3_000 -> c.seekTo(0)
            c.hasPreviousMediaItem() -> c.seekToPreviousMediaItem()
            currentIndex > 0 -> playAt(currentIndex - 1)
            else -> c.seekTo(0)
        }
    }

    // Listener player + polling posisi.
    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                val idx = queue.indexOfFirst { it.videoId == item?.mediaId }
                if (idx >= 0) {
                    currentIndex = idx
                    expandWindow()
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                val http = httpCodeOf(error)
                val song = queue.getOrNull(currentIndex)
                val failedClient = song?.let { streamClientByVideo[it.videoId] }
                val retryKey = if (song != null && failedClient != null)
                    "${song.videoId}+$failedClient" else null
                // HTTP ditolak server stream (mis. 403 batas 1 MiB klien
                // lama): buang URL buruk dari cache, resolve ulang dengan
                // klien lain, putar lagi sekali dari posisi terakhir.
                if (http != null && song != null && failedClient != null &&
                    retryKey != null && retriedKeys.add(retryKey)
                ) {
                    playerError =
                        "Player error HTTP $http (${error.errorCodeName}, klien $failedClient)" +
                            " — mencoba klien cadangan…"
                    val pos = c.currentPosition.coerceAtLeast(0)
                    val windowIndex = c.currentMediaItemIndex
                    generation++
                    val gen = generation
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { invalidateStream(song.videoId) }
                            val (item, info) = mediaItemFor(song, excludeClient = failedClient)
                            if (gen != generation) return@launch
                            streamClientByVideo[song.videoId] = info.clientName
                            c.replaceMediaItem(windowIndex, item)
                            c.prepare()
                            if (pos > 0) c.seekTo(pos)
                            c.play()
                            playerError = null
                            expandWindow()
                        } catch (e: Exception) {
                            if (gen == generation) {
                                playerError =
                                    "Player error HTTP $http (${error.errorCodeName}, " +
                                        "klien $failedClient); retry klien cadangan gagal: " +
                                        (e.message ?: e.javaClass.simpleName)
                            }
                        }
                    }
                } else {
                    playerError =
                        "Player error" + (if (http != null) " HTTP $http" else "") +
                            ": ${error.errorCodeName} — ${error.message ?: ""}" +
                            (if (failedClient != null) " (klien $failedClient)" else "")
                }
            }
        }
        c.addListener(listener)
        onDispose { c.removeListener(listener) }
    }
    LaunchedEffect(controller) {
        while (true) {
            controller?.let {
                positionMs = it.currentPosition.coerceAtLeast(0)
                durationMs = it.duration.coerceAtLeast(0)
            }
            delay(500)
        }
    }

    fun doSearch(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty() || trimmed == lastQuery) return
        lastQuery = trimmed
        searching = true
        searchError = null
        scope.launch {
            try {
                results = withContext(Dispatchers.IO) { searchSongs(trimmed) }
                searchedOnce = true
            } catch (e: Exception) {
                searchError = e.message ?: e.javaClass.simpleName
                results = emptyList()
                searchedOnce = true
            } finally {
                searching = false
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

    BackHandler(enabled = showPlayer) { showPlayer = false }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("WaveList", fontWeight = FontWeight.Bold)
                        Text(
                            "inti Rust v${remember { coreVersion() }} · Tahap 1 fix1",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (currentSong != null && !showPlayer) {
                MiniPlayer(
                    song = currentSong,
                    isPlaying = isPlaying,
                    buffering = buffering || resolvingIndex >= 0,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onToggle = {
                        controller?.let { if (it.isPlaying) it.pause() else it.play() }
                    },
                    onNext = { next() },
                    onOpen = { showPlayer = true },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Cari lagu atau artis…") },
                        singleLine = true,
                        leadingIcon = { GlyphIcon(Glyph.Search, Modifier.size(22.dp)) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = ""; lastQuery = "" }) {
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
                        Text("Cari")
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
                        title = "Pencarian gagal",
                        body = searchError!!,
                    )
                    results.isEmpty() && !searchedOnce -> EmptyState(
                        title = "Mau dengar apa, Bos?",
                        body = "Ketik judul atau artis, hasilnya langsung bisa diputar.\nCoba ketuk contoh ini:",
                        actionLabel = "hindia evaluasi",
                        onAction = { query = "hindia evaluasi"; doSearch("hindia evaluasi") },
                    )
                    results.isEmpty() && searchedOnce && !searching -> EmptyState(
                        title = "Tidak ketemu",
                        body = "Tidak ada lagu untuk \"$lastQuery\". Coba kata lain.",
                    )
                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(results, key = { _, s -> s.videoId }) { index, song ->
                            SongRow(
                                song = song,
                                isCurrent = queue === results && index == currentIndex ||
                                    (currentSong?.videoId == song.videoId && queue.isNotEmpty()),
                                isPlaying = isPlaying,
                                resolving = resolvingIndex == index && queue === results,
                                onClick = { playFromResults(index) },
                            )
                        }
                    }
                }
            }

            if (showPlayer && currentSong != null) {
                PlayerScreen(
                    song = currentSong,
                    isPlaying = isPlaying,
                    buffering = buffering || resolvingIndex >= 0,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    onClose = { showPlayer = false },
                    onToggle = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
                    onNext = { next() },
                    onPrev = { prev() },
                    onSeek = { controller?.seekTo(it) },
                )
            }
        }
    }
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
fun SongRow(song: Song, isCurrent: Boolean, isPlaying: Boolean, resolving: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(
                if (isCurrent) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = thumbAt(song.thumbnailUrl, 168),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            if (resolving) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else if (isCurrent) GlyphIcon(
                if (isPlaying) Glyph.Pause else Glyph.Play,
                Modifier.size(26.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(12.dp))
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
        }
        Spacer(Modifier.width(8.dp))
        Text(
            fmtTime(song.durationSeconds.toLong()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun MiniPlayer(
    song: Song, isPlaying: Boolean, buffering: Boolean,
    positionMs: Long, durationMs: Long,
    onToggle: () -> Unit, onNext: () -> Unit, onOpen: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 4.dp) {
        Column {
            if (durationMs > 0) {
                LinearProgressIndicator(
                    progress = { (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = thumbAt(song.thumbnailUrl, 144),
                    contentDescription = null,
                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(song.title, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (buffering) {
                    CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                IconButton(onClick = onToggle) {
                    GlyphIcon(if (isPlaying) Glyph.Pause else Glyph.Play, Modifier.size(30.dp))
                }
                IconButton(onClick = onNext) {
                    GlyphIcon(Glyph.Next, Modifier.size(28.dp))
                }
            }
        }
    }
}

@Composable
fun PlayerScreen(
    song: Song, isPlaying: Boolean, buffering: Boolean,
    positionMs: Long, durationMs: Long,
    onClose: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit,
    onPrev: () -> Unit, onSeek: (Long) -> Unit,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shownPosition = dragging?.let { (it * durationMs).toLong() } ?: positionMs

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { GlyphIcon(Glyph.Back, Modifier.size(26.dp)) }
                Text("Sedang diputar", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(16.dp))
            AsyncImage(
                model = thumbAt(song.thumbnailUrl, 1080),
                contentDescription = song.title,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.height(24.dp))
            Text(song.title, style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(song.artist, song.album).filter { !it.isNullOrBlank() }.joinToString(" • "),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(20.dp))
            Slider(
                value = if (durationMs > 0) (shownPosition.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { onSeek((it * durationMs).toLong()) }
                    dragging = null
                },
                enabled = durationMs > 0,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmtTime(shownPosition / 1000), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(fmtTime(durationMs / 1000), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                IconButton(onClick = onPrev, modifier = Modifier.size(64.dp)) {
                    GlyphIcon(Glyph.Prev, Modifier.size(38.dp))
                }
                Spacer(Modifier.width(16.dp))
                Box(
                    modifier = Modifier.size(76.dp).clip(RoundedCornerShape(38.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(onClick = onToggle),
                    contentAlignment = Alignment.Center,
                ) {
                    if (buffering) CircularProgressIndicator(
                        Modifier.size(34.dp), strokeWidth = 3.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    else GlyphIcon(
                        if (isPlaying) Glyph.Pause else Glyph.Play,
                        Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Spacer(Modifier.width(16.dp))
                IconButton(onClick = onNext, modifier = Modifier.size(64.dp)) {
                    GlyphIcon(Glyph.Next, Modifier.size(38.dp))
                }
            }
        }
    }
}
