package com.ilwanlabs.wavelist

import android.app.Activity
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import coil.Coil
import coil.request.ImageRequest
import com.ilwanlabs.wavelist.core.Song

/**
 * Mode mobil (0.8.0): overlay layar penuh dengan target sentuh SANGAT
 * besar dan teks kontras tinggi, aman dilirik sekilas saat berkendara.
 * Layar tetap menyala hanya selama mode ini terbuka (pola sama dengan
 * layar lirik: flag dipasang saat masuk, dilepas saat keluar/dispose).
 * Tidak menyentuh antrean/radio/shuffle — hanya kontrol putar yang sama
 * dengan player.
 *
 * SENGAJA selalu gelap di semua tema (Tahap C): layar terang
 * menyilaukan saat berkendara malam dan menurunkan kontras lirik
 * sekilas. Aksennya pun diambil dari skema gelap, bukan tema aktif
 * (primary tema terang terlalu gelap di atas latar mobil).
 */
@Composable
fun CarModeScreen(
    song: Song,
    nextSong: Song?,
    isPlaying: Boolean,
    buffering: Boolean,
    liked: Boolean,
    sleepLabel: String? = null,
    onClose: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onToggleLike: () -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    val primary = WaveListDarkColors.primary

    // Layar tetap menyala HANYA di mode mobil.
    DisposableEffect(Unit) {
        val window = (context as? Activity
            ?: (context as? ContextWrapper)?.baseContext as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Latar gelap mengikuti warna dominan artwork (helper player/lirik).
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

    @Composable
    fun bigButton(
        description: String,
        size: androidx.compose.ui.unit.Dp,
        background: Color,
        onClick: () -> Unit,
        content: @Composable () -> Unit,
    ) {
        Box(
            modifier = Modifier.size(size)
                .clip(CircleShape)
                .background(background)
                .clickable(onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) { content() }
    }

    Box(
        modifier = Modifier.fillMaxSize()
            .background(Color(0xFF050807))
            .background(
                Brush.verticalGradient(
                    colors = listOf(dominant, Color(0xFF050807)),
                )
            )
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                bigButton(
                    description = t("Keluar mode mobil"),
                    size = 72.dp,
                    background = Color.White.copy(alpha = 0.14f),
                    onClick = onClose,
                ) {
                    GlyphIcon(Glyph.Close, Modifier.size(36.dp), tint = Color.White)
                }
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        t("Mode mobil"),
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        t("Layar tetap menyala selama mode ini"),
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 15.sp,
                    )
                }
                if (sleepLabel != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlyphIcon(
                            Glyph.Moon, Modifier.size(26.dp), tint = primary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            sleepLabel,
                            color = primary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Artwork besar bila muat; ruang fleksibel di tengah.
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                if (song.thumbnailUrl != null) {
                    ArtworkImage(
                        song.thumbnailUrl, 720,
                        Modifier.size(272.dp).clip(RoundedCornerShape(28.dp)),
                    )
                } else {
                    WaveListLogo(Modifier.size(200.dp))
                }
            }

            Text(
                song.title,
                color = Color.White,
                fontSize = 34.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                song.artist,
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 24.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            if (nextSong != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    tf("Berikutnya: %s — %s", nextSong.title, nextSong.artist),
                    color = primary,
                    fontSize = 18.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(28.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                bigButton(
                    description = t("Lagu sebelumnya"),
                    size = 96.dp,
                    background = Color.White.copy(alpha = 0.14f),
                    onClick = onPrev,
                ) {
                    GlyphIcon(Glyph.Prev, Modifier.size(52.dp), tint = Color.White)
                }
                bigButton(
                    description = if (isPlaying) t("Jeda") else t("Putar"),
                    size = 132.dp,
                    background = primary,
                    onClick = onToggle,
                ) {
                    if (buffering) {
                        CircularProgressIndicator(
                            Modifier.size(56.dp),
                            color = WaveListDarkColors.onPrimary,
                            strokeWidth = 5.dp,
                        )
                    } else {
                        GlyphIcon(
                            if (isPlaying) Glyph.Pause else Glyph.Play,
                            Modifier.size(68.dp),
                            tint = WaveListDarkColors.onPrimary,
                        )
                    }
                }
                bigButton(
                    description = t("Lagu berikutnya"),
                    size = 96.dp,
                    background = Color.White.copy(alpha = 0.14f),
                    onClick = onNext,
                ) {
                    GlyphIcon(Glyph.Next, Modifier.size(52.dp), tint = Color.White)
                }
            }

            Spacer(Modifier.height(24.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(36.dp),
            ) {
                bigButton(
                    description = if (liked) {
                        t("Hapus dari Lagu Disukai")
                    } else {
                        t("Tambah ke Lagu Disukai")
                    },
                    size = 84.dp,
                    background = Color.White.copy(alpha = 0.14f),
                    onClick = onToggleLike,
                ) {
                    GlyphIcon(
                        if (liked) Glyph.Heart else Glyph.HeartOutline,
                        Modifier.size(44.dp),
                        tint = if (liked) primary else Color.White,
                    )
                }
                bigButton(
                    description = t("Berhenti memutar"),
                    size = 84.dp,
                    background = Color.White.copy(alpha = 0.14f),
                    onClick = onStop,
                ) {
                    GlyphIcon(Glyph.Stop, Modifier.size(40.dp), tint = Color.White)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
