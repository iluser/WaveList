package com.ilwanlabs.wavelist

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ilwanlabs.wavelist.core.ImportedPlaylist
import com.ilwanlabs.wavelist.core.ImportedTrack
import com.ilwanlabs.wavelist.core.Song
import com.ilwanlabs.wavelist.core.fetchPlaylist
import com.ilwanlabs.wavelist.core.matchImportedTrack
import com.ilwanlabs.wavelist.core.searchSongs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Impor playlist publik (0.7.0): tempel link Spotify / YouTube /
 * YouTube Music. Lagu YouTube langsung memakai videoId aslinya;
 * lagu Spotify dicocokkan satu per satu lewat pencarian YouTube
 * Music + skor judul/artis/durasi di inti Rust, dengan jeda sopan
 * antar pencarian. Gagal sebagian tidak menggagalkan semuanya —
 * hasil per lagu tampil apa adanya sebelum disimpan.
 */

private enum class ImportRowStatus { PENDING, SEARCHING, MATCHED, FAILED, DUPLICATE }

private data class ImportRow(
    val track: ImportedTrack,
    val status: ImportRowStatus = ImportRowStatus.PENDING,
    val song: Song? = null,
    val note: String? = null,
)

private enum class ImportPhase { INPUT, FETCHING, MATCHING, DONE }

@Composable
fun PlaylistImportScreen(
    onClose: () -> Unit,
    onSave: (name: String, songs: List<Song>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary

    var link by remember { mutableStateOf("") }
    var phase by remember { mutableStateOf(ImportPhase.INPUT) }
    var error by remember { mutableStateOf<String?>(null) }
    var playlist by remember { mutableStateOf<ImportedPlaylist?>(null) }
    var name by remember { mutableStateOf("") }
    var cancelled by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val rows = remember { mutableStateListOf<ImportRow>() }

    val matchedSongs = rows.filter { it.status == ImportRowStatus.MATCHED }
        .mapNotNull { it.song }
    val doneCount = rows.count {
        it.status == ImportRowStatus.MATCHED ||
            it.status == ImportRowStatus.FAILED ||
            it.status == ImportRowStatus.DUPLICATE
    }

    fun startImport() {
        val trimmed = link.trim()
        if (trimmed.isEmpty()) {
            error = "Tempel link playlist-nya dulu, Bos."
            return
        }
        error = null
        cancelled = false
        rows.clear()
        playlist = null
        phase = ImportPhase.FETCHING
        job = scope.launch {
            val fetched = try {
                withContext(Dispatchers.IO) { fetchPlaylist(trimmed) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Gagal mengambil playlist"
                phase = ImportPhase.INPUT
                return@launch
            }
            playlist = fetched
            name = fetched.name
            rows.addAll(fetched.tracks.map { ImportRow(it) })
            phase = ImportPhase.MATCHING
            val seenVideoIds = mutableSetOf<String>()
            try {
                for (i in rows.indices) {
                    val track = rows[i].track
                    rows[i] = rows[i].copy(status = ImportRowStatus.SEARCHING)
                    val directId = track.videoId
                    if (!directId.isNullOrBlank()) {
                        // YouTube: lagunya memang itu, tanpa pencarian ulang.
                        val song = Song(
                            videoId = directId,
                            title = track.title,
                            artist = track.artist,
                            album = null,
                            durationSeconds = track.durationSeconds,
                            thumbnailUrl = track.thumbnailUrl,
                        )
                        rows[i] = if (seenVideoIds.add(directId)) {
                            rows[i].copy(status = ImportRowStatus.MATCHED, song = song)
                        } else {
                            rows[i].copy(
                                status = ImportRowStatus.DUPLICATE,
                                note = "lagu yang sama sudah ada di playlist ini",
                            )
                        }
                        continue
                    }
                    if (i > 0) delay(350) // jeda sopan antar pencarian
                    val found = try {
                        withContext(Dispatchers.IO) {
                            val candidates = searchSongs("${track.title} ${track.artist}")
                            matchImportedTrack(
                                track.title, track.artist,
                                track.durationSeconds, candidates,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    rows[i] = when {
                        found == null -> rows[i].copy(
                            status = ImportRowStatus.FAILED,
                            note = "tidak ketemu yang cukup cocok",
                        )
                        !seenVideoIds.add(found.videoId) -> rows[i].copy(
                            status = ImportRowStatus.DUPLICATE,
                            song = found,
                            note = "hasil cocoknya lagu yang sama dengan lagu lain",
                        )
                        else -> rows[i].copy(status = ImportRowStatus.MATCHED, song = found)
                    }
                }
            } catch (e: CancellationException) {
                cancelled = true
                // Baris yang sedang dicari saat dibatalkan: tandai gagal jujur.
                for (i in rows.indices) {
                    if (rows[i].status == ImportRowStatus.SEARCHING ||
                        rows[i].status == ImportRowStatus.PENDING
                    ) {
                        rows[i] = rows[i].copy(
                            status = ImportRowStatus.FAILED,
                            note = "dibatalkan sebelum sempat dicocokkan",
                        )
                    }
                }
            }
            phase = ImportPhase.DONE
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {
                    job?.cancel()
                    onClose()
                }) {
                    GlyphIcon(Glyph.Back, Modifier.size(26.dp))
                }
                Column {
                    Text(
                        "Impor playlist",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Dari Spotify / YouTube / YouTube Music (publik)",
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
            }

            if (phase == ImportPhase.INPUT || phase == ImportPhase.FETCHING) {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        "Tempel link playlist publik, contoh:\n" +
                            "• open.spotify.com/playlist/…\n" +
                            "• music.youtube.com/playlist?list=…\n" +
                            "• youtube.com/playlist?list=…\n\n" +
                            "Lagu YouTube langsung masuk apa adanya. Lagu Spotify " +
                            "dicocokkan satu per satu ke YouTube Music (judul + " +
                            "artis + durasi); yang tidak ketemu dilaporkan, " +
                            "tidak asal diganti lagu lain. Maksimal 200 lagu; " +
                            "halaman publik Spotify hanya memuat 100 lagu pertama.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                    )
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = link,
                        onValueChange = { link = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(t("Tempel link playlist di sini…")) },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(16.dp),
                        enabled = phase == ImportPhase.INPUT,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row {
                        OutlinedButton(
                            onClick = {
                                clipboard.getText()?.text?.let { link = it.trim() }
                            },
                            enabled = phase == ImportPhase.INPUT,
                        ) { Text("Tempel dari clipboard") }
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = { startImport() },
                            enabled = phase == ImportPhase.INPUT,
                        ) { Text("Ambil playlist") }
                    }
                    if (phase == ImportPhase.FETCHING) {
                        Spacer(Modifier.height(16.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Mengambil daftar lagu…", color = muted)
                        }
                    }
                    error?.let {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            } else {
                val pl = playlist
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    if (pl != null) {
                        Text(
                            "${pl.name} · ${pl.source} · ${pl.tracks.size} lagu",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (pl.maybeTruncated) {
                            Text(
                                if (pl.source == "Spotify") {
                                    "Catatan: halaman publik Spotify hanya memuat " +
                                        "100 lagu pertama — playlist aslinya mungkin " +
                                        "lebih panjang dari ini."
                                } else {
                                    "Catatan: playlist ini lebih dari 200 lagu; " +
                                        "yang diimpor 200 pertama."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (rows.isNotEmpty()) {
                        LinearProgressIndicator(
                            progress = { doneCount.toFloat() / rows.size },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            when (phase) {
                                ImportPhase.MATCHING ->
                                    "Mencocokkan $doneCount dari ${rows.size} lagu… " +
                                        "(${matchedSongs.size} cocok)"
                                else ->
                                    "Selesai${if (cancelled) " (dibatalkan)" else ""}: " +
                                        "${matchedSongs.size} cocok dari ${rows.size} lagu" +
                                        if (rows.size - matchedSongs.size > 0) {
                                            ", ${rows.size - matchedSongs.size} tidak masuk"
                                        } else ""
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = muted,
                        )
                    }
                    if (phase == ImportPhase.MATCHING) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { job?.cancel() }) {
                            Text("Batalkan pencocokan")
                        }
                    }
                }
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    itemsIndexed(rows, key = { index, _ -> index }) { _, row ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            when (row.status) {
                                ImportRowStatus.MATCHED -> GlyphIcon(
                                    Glyph.Check, Modifier.size(20.dp), tint = primary,
                                )
                                ImportRowStatus.SEARCHING -> CircularProgressIndicator(
                                    Modifier.size(18.dp), strokeWidth = 2.dp,
                                )
                                ImportRowStatus.FAILED, ImportRowStatus.DUPLICATE ->
                                    GlyphIcon(
                                        Glyph.Close, Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                ImportRowStatus.PENDING -> GlyphIcon(
                                    Glyph.Note, Modifier.size(20.dp), tint = muted,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "${row.track.title} — ${row.track.artist}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sub = when (row.status) {
                                    ImportRowStatus.MATCHED ->
                                        row.song?.let { "→ ${it.title} — ${it.artist}" }
                                    ImportRowStatus.SEARCHING -> "mencari…"
                                    ImportRowStatus.PENDING -> "menunggu"
                                    else -> row.note
                                }
                                if (!sub.isNullOrBlank()) {
                                    Text(
                                        sub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                if (phase == ImportPhase.DONE) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Nama playlist di WaveList") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Row {
                            TextButton(onClick = {
                                phase = ImportPhase.INPUT
                                rows.clear()
                                playlist = null
                            }) { Text("Impor link lain") }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = {
                                    onSave(
                                        name.trim().ifBlank { "Playlist impor" },
                                        matchedSongs,
                                    )
                                },
                                enabled = matchedSongs.isNotEmpty(),
                            ) {
                                Text("Simpan ${matchedSongs.size} lagu")
                            }
                        }
                        if (matchedSongs.isEmpty()) {
                            Text(
                                "Tidak ada lagu yang cocok, jadi belum ada yang bisa disimpan.",
                                style = MaterialTheme.typography.bodySmall,
                                color = muted,
                            )
                        }
                    }
                }
            }
        }
    }
}
