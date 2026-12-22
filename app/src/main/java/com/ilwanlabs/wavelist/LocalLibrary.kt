package com.ilwanlabs.wavelist

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.ilwanlabs.wavelist.core.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

// ---------------------------------------------------------------------------
// Perpustakaan lokal (0.7.2-local-cast): lagu dari penyimpanan HP sendiri
// lewat MediaStore, berdampingan dengan lagu online.
//
// Identitas: lagu lokal memakai videoId "local:<id MediaStore>". Semua
// penyimpanan lama (playlist, Lagu Disukai, riwayat, statistik, cadangan)
// sudah berkunci videoId, jadi playlist campuran lokal+online, riwayat,
// dan statistik langsung bekerja tanpa mengubah format data lama — data
// lama tidak disentuh sama sekali. Jalur yang khusus online (resolve
// stream, lagu terkait/radio, unduhan, rekomendasi) WAJIB melewati lagu
// lokal; pemeriksaannya satu pintu lewat [Song.isLocal] di bawah.
//
// Catatan jujur: id MediaStore milik HP ini. Cadangan yang dipindah ke HP
// lain membawa entri lokalnya, tapi file-nya belum tentu ada di sana —
// pemutaran akan gagal dengan pesan jelas, bukan diam (lihat
// onPlayerError di MainActivity).
// ---------------------------------------------------------------------------

const val LOCAL_ID_PREFIX = "local:"

/** Lagu dari file di HP sendiri (bukan YouTube Music). */
val Song.isLocal: Boolean get() = videoId.startsWith(LOCAL_ID_PREFIX)

/** Id MediaStore lagu lokal, null untuk lagu online / id rusak. */
val Song.localMediaId: Long?
    get() = if (isLocal) videoId.removePrefix(LOCAL_ID_PREFIX).toLongOrNull() else null

/** URI konten untuk diputar ExoPlayer; null bila bukan lagu lokal valid. */
fun Song.localContentUri(): Uri? = localMediaId?.let { id ->
    ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
}

/**
 * Izin membaca audio di HP: API 33+ memakai READ_MEDIA_AUDIO yang sempit;
 * API lama (minSdk 24, mis. Redmi 6A Android 8.1/9/10) memakai
 * READ_EXTERNAL_STORAGE (dibatasi maxSdkVersion 32 di manifest).
 */
fun localAudioPermission(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

fun hasLocalAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, localAudioPermission()) ==
        PackageManager.PERMISSION_GRANTED

/** Satu lagu lokal + waktu masuk perpustakaan (untuk urutan "Terbaru"). */
data class LocalTrack(val song: Song, val dateAddedSeconds: Long)

/**
 * Baca semua lagu musik dari MediaStore. Blocking — thread IO.
 * Hanya IS_MUSIC (nada dering/notifikasi/rekaman suara disaring sistem),
 * durasi > 0. Tanpa izin hasilnya kosong; pemanggil memeriksa izin dulu
 * supaya bisa menampilkan penjelasan, bukan daftar kosong yang membingungkan.
 */
fun queryLocalTracks(context: Context): List<LocalTrack> {
    if (!hasLocalAudioPermission(context)) return emptyList()
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DATE_ADDED,
        MediaStore.Audio.Media.DISPLAY_NAME,
    )
    val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND " +
        "${MediaStore.Audio.Media.DURATION} > 0"
    val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
    val out = mutableListOf<LocalTrack>()
    runCatching {
        context.contentResolver.query(collection, projection, selection, null, sortOrder)
            ?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = cursor.getString(nameCol)?.trim().orEmpty()
                    val title = cursor.getString(titleCol)?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?: displayName.substringBeforeLast('.')
                            .takeIf { it.isNotBlank() }
                        ?: continue
                    val artist = cursor.getString(artistCol)?.trim()
                        ?.takeIf { it.isNotBlank() && it != "<unknown>" }
                        ?: t("Artis tidak diketahui")
                    val album = cursor.getString(albumCol)?.trim()
                        ?.takeIf { it.isNotBlank() && it != "<unknown>" }
                    val albumId = cursor.getLong(albumIdCol)
                    val durationMs = cursor.getLong(durationCol)
                    out += LocalTrack(
                        song = Song(
                            videoId = LOCAL_ID_PREFIX + id,
                            title = title,
                            artist = artist,
                            album = album,
                            durationSeconds = (durationMs / 1000)
                                .coerceIn(0, UInt.MAX_VALUE.toLong()).toUInt(),
                            // Sampul album MediaStore; Coil memuatnya
                            // sebagai URI konten (lihat ArtworkImage).
                            thumbnailUrl = if (albumId > 0) {
                                "content://media/external/audio/albumart/$albumId"
                            } else {
                                null
                            },
                        ),
                        dateAddedSeconds = cursor.getLong(dateCol),
                    )
                }
            }
    }
    return out
}

/** Urutan daftar perpustakaan lokal. */
enum class LocalSort(private val labelKey: String) {
    TITLE("Judul"),
    ARTIST("Artis"),
    ALBUM("Album"),
    NEWEST("Terbaru"),
    DURATION("Durasi");

    val label: String get() = t(labelKey)
}

/** Saring (judul/artis/album) + urutkan; murni, tanpa Android. */
fun filterSortLocal(
    tracks: List<LocalTrack>,
    query: String,
    sort: LocalSort,
): List<LocalTrack> {
    val q = query.trim().lowercase()
    val filtered = if (q.isEmpty()) tracks else tracks.filter { track ->
        val s = track.song
        s.title.lowercase().contains(q) ||
            s.artist.lowercase().contains(q) ||
            (s.album?.lowercase()?.contains(q) == true)
    }
    val byTitle = compareBy<LocalTrack> { it.song.title.lowercase() }
    return when (sort) {
        LocalSort.TITLE -> filtered.sortedWith(byTitle)
        LocalSort.ARTIST -> filtered.sortedWith(
            compareBy<LocalTrack> { it.song.artist.lowercase() }.then(byTitle)
        )
        LocalSort.ALBUM -> filtered.sortedWith(
            compareBy<LocalTrack> { it.song.album?.lowercase() ?: "￿" }.then(byTitle)
        )
        LocalSort.NEWEST -> filtered.sortedWith(
            compareByDescending<LocalTrack> { it.dateAddedSeconds }.then(byTitle)
        )
        LocalSort.DURATION -> filtered.sortedWith(
            compareByDescending<LocalTrack> { it.song.durationSeconds }.then(byTitle)
        )
    }
}

/**
 * Layar Perpustakaan lokal: daftar lagu di HP (cari + urut), putar semua /
 * acak, tiap lagu bisa disukai + masuk playlist campuran seperti lagu
 * online. Tanpa izin: penjelasan + tombol minta izin; fitur online di tab
 * lain tetap jalan penuh. Izin ditolak permanen: tombol ke Pengaturan HP.
 */
@Composable
fun LocalLibraryScreen(
    currentVideoId: String?,
    isPlaying: Boolean,
    resolvingVideoId: String?,
    isLiked: (Song) -> Boolean,
    onToggleLike: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onPlaySongs: (List<Song>, Int, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(hasLocalAudioPermission(context)) }
    var askedOnce by remember { mutableStateOf(false) }
    var tracks by remember { mutableStateOf<List<LocalTrack>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(LocalSort.TITLE) }

    fun reload() {
        if (!hasLocalAudioPermission(context)) {
            granted = false
            tracks = null
            return
        }
        granted = true
        loading = true
        scope.launch {
            val found = withContext(Dispatchers.IO) { queryLocalTracks(context) }
            tracks = found
            loading = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok ->
        askedOnce = true
        granted = ok
        if (ok) reload()
    }

    // Muat saat pertama dibuka dan tiap izin berubah (mis. baru diberikan
    // dari Pengaturan HP lalu kembali ke aplikasi).
    LaunchedEffect(granted) { if (granted && tracks == null) reload() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    t("Perpustakaan lokal"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when {
                        !granted -> t("Lagu dari penyimpanan HP ini")
                        tracks == null -> t("Membaca lagu di HP…")
                        else -> {
                            val list = tracks.orEmpty()
                            val totalSec = list.sumOf { it.song.durationSeconds.toLong() }
                            tf("%d lagu di HP · %s · tanpa kuota", list.size, fmtTime(totalSec))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (granted) {
                IconButton(
                    onClick = { reload() },
                    modifier = Modifier.semantics {
                        contentDescription = t("Muat ulang")
                    },
                ) {
                    GlyphIcon(
                        Glyph.Refresh, Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (!granted) {
            // Tanpa izin bukan jalan buntu: jelaskan, beri tombol, dan
            // tegaskan fitur online tidak ikut terkunci.
            val activity = context as? Activity
            val permanentlyDenied = askedOnce && activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(
                    activity, localAudioPermission(),
                )
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                GlyphIcon(
                    Glyph.Note, Modifier.size(56.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    t("Putar lagu dari HP ini"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    t("WaveList bisa memutar file musik yang sudah ada di HP (MP3, FLAC, M4A, dan sejenisnya) tanpa kuota, dicampur dengan lagu online dalam satu playlist dan antrean.\n\nUntuk itu WaveList perlu izin membaca audio di HP. Izin ini hanya untuk menampilkan dan memutar lagu kamu — tidak ada file yang diunggah ke mana pun.\n\nTanpa izin pun pencarian, putar online, playlist, dan unduhan online tetap jalan seperti biasa."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                if (permanentlyDenied) {
                    Text(
                        t("Izin pernah ditolak permanen, jadi dialog sistem tidak muncul lagi. Berikan izin Musik dan audio untuk WaveList di Pengaturan HP."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                )
                            )
                        }
                    }) { Text(t("Buka Pengaturan HP")) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { reload() }) {
                        Text(t("Sudah diberikan, periksa lagi"))
                    }
                } else {
                    Button(onClick = {
                        permissionLauncher.launch(localAudioPermission())
                    }) { Text(t("Izinkan akses lagu di HP")) }
                }
            }
            return@Column
        }

        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        val all = tracks.orEmpty()
        if (tracks != null && all.isEmpty() && !loading) {
            EmptyState(
                title = t("Belum ada lagu di HP"),
                body = t("Tidak ada file musik yang terbaca di penyimpanan HP ini. Salin file MP3/FLAC/M4A ke HP (folder Music), lalu ketuk tombol muat ulang di kanan atas. Lagu online tetap bisa diputar dari tab Cari."),
                actionLabel = t("Muat ulang"),
                onAction = { reload() },
            )
            return@Column
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            placeholder = { Text(t("Cari di lagu HP…")) },
            singleLine = true,
            leadingIcon = { GlyphIcon(Glyph.Search, Modifier.size(22.dp)) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { query = "" },
                        modifier = Modifier.semantics {
                            contentDescription = t("Bersihkan pencarian")
                        },
                    ) {
                        GlyphIcon(Glyph.Close, Modifier.size(20.dp))
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(16.dp),
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(LocalSort.entries, key = { _, s -> s.name }) { _, option ->
                FilterChip(
                    selected = sort == option,
                    onClick = { sort = option },
                    label = { Text(option.label) },
                )
            }
        }

        val shown = remember(all, query, sort) { filterSortLocal(all, query, sort) }
        if (shown.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        onPlaySongs(shown.map { it.song }, 0, t("Perpustakaan lokal"))
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    GlyphIcon(
                        Glyph.Play, Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(tf("Putar semua (%d)", shown.size))
                }
                OutlinedButton(
                    onClick = {
                        onPlaySongs(
                            shown.map { it.song }.shuffled(Random), 0,
                            t("Perpustakaan lokal (acak)"),
                        )
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    GlyphIcon(Glyph.Shuffle, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("Acak"))
                }
            }
        }

        if (shown.isEmpty() && tracks != null && !loading) {
            EmptyState(
                title = t("Tidak ketemu di HP"),
                body = tf("Tidak ada lagu lokal untuk %s. Coba kata lain, atau cari online di tab Cari.", query),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                itemsIndexed(shown, key = { _, t -> t.song.videoId }) { index, track ->
                    SongRow(
                        modifier = Modifier.animateItem()
                            .entrance("local-" + track.song.videoId, index),
                        song = track.song,
                        isCurrent = currentVideoId == track.song.videoId,
                        isPlaying = isPlaying,
                        resolving = resolvingVideoId == track.song.videoId,
                        liked = isLiked(track.song),
                        onToggleLike = { onToggleLike(track.song) },
                        onAddToPlaylist = { onAddToPlaylist(track.song) },
                        onClick = {
                            onPlaySongs(
                                shown.map { it.song }, index, t("Perpustakaan lokal"),
                            )
                        },
                    )
                }
            }
        }
        if (loading && tracks == null) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
        }
    }
}
