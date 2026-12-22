package com.ilwanlabs.wavelist

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Layar sambutan sekali-tampil saat pertama membuka WaveList.
 * Isinya sengaja ringkas: tiga hal yang paling perlu diketahui
 * pengguna baru, penafian sumber musik, lalu satu tombol mulai.
 * Bisa dibuka lagi kapan pun dari Bantuan.
 */
@Composable
fun WelcomeScreen(onStart: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
        ) {
            item {
                Spacer(Modifier.height(36.dp))
                WaveListLogo(Modifier.size(84.dp))
                Spacer(Modifier.height(20.dp))
                Text(
                    t("Selamat datang di WaveList"),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    t("Musik tanpa ribet, langsung dari HP kamu."),
                    style = MaterialTheme.typography.bodyLarge,
                    color = muted,
                )
                Spacer(Modifier.height(28.dp))
            }
            item {
                WelcomePoint(
                    glyph = Glyph.Heart,
                    title = t("Tanpa akun, data di HP ini"),
                    body = t("Playlist, Lagu Disukai, riwayat, dan pengaturan tersimpan lokal di HP ini — tidak perlu daftar atau masuk."),
                )
                WelcomePoint(
                    glyph = Glyph.Download,
                    title = t("Unduh, dengar tanpa internet"),
                    body = t("Ketuk ikon unduh di lagu atau playlist. Lagu terunduh tetap bisa diputar saat offline, lengkap dengan liriknya."),
                )
                WelcomePoint(
                    glyph = Glyph.List,
                    title = t("Bawa playlist-mu, dengar di mana saja"),
                    body = t("Impor playlist publik Spotify atau YouTube, lalu lanjutkan lewat widget layar utama dan Android Auto."),
                )
            }
            item {
                Spacer(Modifier.height(8.dp))
                Text(
                    t("WaveList adalah pemutar, bukan layanan musik: lagu dan lirik berasal dari layanan pihak ketiga dan haknya milik pemilik masing-masing. WaveList tidak berafiliasi dengan YouTube, Google, Spotify, atau LRCLIB. Gunakan WaveList sesuai hukum dan ketentuan layanan yang berlaku di tempatmu."),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
                Spacer(Modifier.height(24.dp))
                Button(
                    onClick = onStart,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text(
                        t("Mulai dengar"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun WelcomePoint(glyph: Glyph, title: String, body: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(
                glyph, Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Bantuan/FAQ dalam aplikasi: jawaban singkat untuk hal yang paling
 * sering ditanyakan pengguna baru, plus jalan membuka lagi layar
 * sambutan. Dibuka dari Beranda dan Pengaturan.
 */
@Composable
fun HelpScreen(onClose: () -> Unit, onShowWelcome: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val faqs = listOf(
        t("Lagu tidak bunyi, harus bagaimana?") to
            t("Periksa koneksi internet, lalu ketuk lagu sekali lagi. Bila jaringan lambat, turunkan Kualitas putar online di Pengaturan, atau putar lagu yang sudah terunduh dari tab Unduhan — lagu terunduh tidak butuh internet."),
        t("Bagaimana cara mendengar tanpa internet?") to
            t("Ketuk ikon unduh di baris lagu, atau unduh satu playlist sekaligus dari halaman playlist. Sesudah selesai, lagu ada di tab Unduhan dan bisa diputar offline beserta liriknya."),
        t("Bagaimana cara mengimpor playlist?") to
            t("Buka tab Playlist lalu ketuk Impor playlist, atau lewat Pengaturan. Tempel tautan playlist publik Spotify atau YouTube/YouTube Music. Playlist privat dan playlist kurasi YouTube Music tidak bisa diimpor tanpa login, jadi simpan dulu lagu-lagunya ke playlist buatanmu lalu impor tautan itu."),
        t("Bagaimana cara memperbarui WaveList?") to
            t("WaveList memeriksa pembaruan di dalam aplikasi dan memberi tahu bila ada versi baru. Kamu juga bisa memeriksa sendiri di Pengaturan, bagian Pembaruan, lalu ketuk Unduh & pasang. Android akan meminta konfirmasi pemasangan seperti biasa."),
        t("Ganti HP — playlist dan riwayatku hilang?") to
            t("Buat file cadangan dulu di Pengaturan, simpan atau kirim file itu ke tempat yang aman, lalu impor di HP baru. Cadangan berisi playlist, Lagu Disukai, riwayat, dan pengaturan; file unduhan tidak ikut, tetapi lagunya bisa diunduh lagi sesudah cadangan dipulihkan."),
        t("Apakah WaveList mengumpulkan dataku?") to
            t("Tidak ada akun, iklan, atau pelacakan analitik, dan data musikmu tersimpan di HP ini. Permintaan pencarian dan pemutaran dikirim ke YouTube Music, judul lagu ke LRCLIB untuk lirik, dan pemeriksaan pembaruan ke GitHub. Rincian lengkapnya ada di Pengaturan, bagian Tentang WaveList."),
    )
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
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
                            t("Bantuan"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            t("Jawaban cepat untuk hal yang paling sering ditanyakan"),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                }
            }
            items(faqs) { (question, answer) ->
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        question,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        answer,
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                    )
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onShowWelcome,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    Text(t("Lihat sambutan lagi"))
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}
