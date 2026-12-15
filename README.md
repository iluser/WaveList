# WaveList

Player musik Android hibrida: kulit Kotlin tipis (Jetpack Compose Material 3,
Media3 mulai Tahap 1) + inti Rust via UniFFI. Nama awal Dengarku diganti
menjadi **WaveList** pada 16 Des 2026 atas pilihan Bos (nama general
internasional seperti Metrolist, agar orang luar Indonesia langsung paham).
Package `com.ilwanlabs.wavelist`, target pertama POCO X6 Pro (arm64-v8a saja).
Repo GitHub: `iluser/WaveList` (private, dibuat Bos 16 Des 2026) —
source Tahap 1 terunggah di sana (commit 3c40519); Tahap 2 diunggah
sesudah build-nya terverifikasi.
Blueprint: `~/workspace/your_files/music-player/BLUEPRINT-Player-Musik.md` (VM Muse).

## Status: Tahap 2 (16 Des 2026) — playlist + lagu terkait ala Spotify
Permintaan Bos 01:18 WITA: "buat aplikasinya seperti Spotify ya yang bisa
buat playlist, dan menampilkan lagu terkait di antrian pas di putar".
versionCode 5, versionName 0.3.0-tahap2, crate 0.3.0.
APK: `~/workspace/your_files/wavelist/WaveList-tahap2.apk` (VM Muse),
35.004.444 byte debug, sha256
`148ead102cc2171d8a34729140b4d06a044c326df3b4ea442cbc6425ccc7d712`
(hash VM = hash wkmserver; aapt2: package com.ilwanlabs.wavelist,
versionCode 5, versionName 0.3.0-tahap2, minSdk 29; berisi
lib/arm64-v8a/libwavelist_core.so).
Probe hidup wkmserver 16 Des 2026 (`probe -- "hindia evaluasi"`):
search 20 lagu; stream VISIONOS itag 251 GET gaya ExoPlayer 206
terbaca habis 3.271.541 byte (percobaan pertama sempat 403 sesaat,
retry langsung 206 — di aplikasi jalur retry klien cadangan menangani
kasus ini); related dari Evaluasi — Hindia (_BJpBN9ZReQ) = 49 lagu,
contoh: Cincin — Hindia, Nina — .Feast, disarankan di bandung —
Dongker & Jason Ranti, About You — The 1975, Secukupnya — Hindia;
tanpa lagu pemicu, tanpa duplikat. PROBE OK. Cargo test 5/5.

Playlist lokal ala Spotify:
- Navigasi bawah Cari | Playlist; mini-player tetap di atasnya.
- Buat/ganti nama/hapus playlist; daftar menampilkan jumlah lagu +
  sampul lagu pertama. Tambah lagu dari hasil pencarian dan layar
  player (tombol + -> pilih playlist atau buat baru); hapus lagu dari
  playlist; duplikat dalam satu playlist dicegah dan diberi tahu.
- Playlist khusus "Lagu Disukai": tombol hati di baris lagu + player,
  otomatis terisi; tidak bisa diganti nama/dihapus.
- Putar playlist dari lagu mana pun (antrean mengikuti urutan playlist)
  + tombol Acak untuk putar teracak.
- Penyimpanan persisten JSON di filesDir (`playlists.json`, tulis atomik
  tmp+rename, salinan `.bak`; baca utama -> .bak -> bawaan, file rusak
  tidak crash). Tanpa akun/server. Lihat `PlaylistStore.kt`.

Lagu terkait di antrean (autoplay radio):
- Inti Rust ekspor baru `relatedSongs(videoId)`: InnerTube endpoint
  `next` klien WEB_REMIX dengan playlist automix `RDAMVM<videoId>`,
  sesi anonim visitorData yang sama dengan search. Panel antrean
  (`playlistPanelVideoRenderer`) diparse judul/artis/album/durasi/
  thumbnail; lagu pemicu dibuang, duplikat dibuang, maks 50.
- Antrean = konteks putar (hasil cari/playlist/disukai) lalu ekor
  "Lagu terkait" (25 pertama) yang diambil otomatis. Layar player
  menampilkan "Berikutnya": seluruh antrean bisa diketuk untuk lompat,
  lagu sedang diputar ditandai, bagian terkait diberi label pemisah.
- Next/prev + transisi otomatis menembus batas konteks -> terkait.
  Sisa antrean <= 3 -> ambil related berikutnya dari lagu terakhir
  (radio tanpa henti), deduplikasi terhadap antrean.
- Prefetch: lagu berikutnya terencana di-resolve + dimasukkan jendela
  player lebih dulu; resolve lagu sesudahnya dipanaskan ke cache Rust
  dengan jeda 3 dtk agar tidak berebut jaringan lagu yang sedang bunyi.
- Shuffle + repeat (mati/semua/satu) di player; repeat-satu tidak
  memicu refill radio, shuffle tidak mengacak lagu yang sedang diputar
  (rencana berikutnya dipilih acak, prev mengikuti riwayat).
- Related gagal (jaringan/endpoint berubah) tidak menghentikan lagu
  yang sedang bunyi; error kecil tampil di bagian antrean.

Tidak regresi: search, resolve VISIONOS + fallback 403, session
activity notifikasi (tap membuka WaveList), background/lockscreen.
Bukti final di POCO Bos (playlist persisten sesudah restart aplikasi,
antrean terkait, shuffle/repeat, tap notifikasi) menunggu tes Bos.

## Status: WaveList 0.2.2-wavelist (16 Des 2026) — rename dari Dengarku
Rename menyeluruh tanpa mengubah logika player/InnerTube: nama aplikasi,
package `com.ilwanlabs.wavelist`, crate `wavelist-core` (lib
`wavelist_core`), UniFFI package `com.ilwanlabs.wavelist.core`,
versionCode 4, versionName 0.2.2-wavelist. Package baru berarti aplikasi
baru di HP (berdampingan dengan Dengarku lama, bukan upgrade di tempat).
APK: `~/workspace/your_files/wavelist/WaveList-tahap1.apk` (VM Muse).
Fix1 Dengarku sebelumnya sudah dikonfirmasi Bos bunyi di POCO X6 Pro
(16 Des 2026 01:02 WITA); WaveList hasil rename menunggu tes pasang Bos.
Sekalian diperbaiki (laporan Bos 16 Des 01:12 WITA): tap player di
notification bar/quick settings membuka YouTube, bukan aplikasi sendiri,
karena MediaSession belum punya session activity. Kini PlaybackService
memasang `setSessionActivity` PendingIntent eksplisit ke MainActivity
(FLAG_ACTIVITY_SINGLE_TOP | CLEAR_TOP, MainActivity launchMode singleTop);
DefaultMediaNotification Media3 memakai session activity itu sebagai
content intent. Bukti final tap-notifikasi membuka WaveList menunggu
tes Bos di POCO — belum teruji di perangkat.

## Status: Tahap 1 fix1 (16 Des 2026) — perbaikan gagal putar di POCO Bos
Tes Bos 00:41 WITA: search berhasil di HP, tap lagu -> mini-player muncul,
tapi `ERROR_CODE_IO_BAD_HTTP_STATUS`. Akar masalah dibuktikan eksperimen
terkendali dari wkmserver (lagu Beautiful As You, itag 251, clen 3.538.907):

| Kombinasi | Hasil |
|---|---|
| ANDROID_VR/IOS, Range 0-65535, UA apa pun (6 varian) | 206 |
| ANDROID_VR/IOS, tanpa Range / Range terbuka `bytes=0-` | **403** |
| ANDROID_VR/IOS, range di dalam 1 MiB pertama | 206 |
| ANDROID_VR/IOS, range melewati 1 MiB (termasuk ekor file, URL segar) | **403** |
| ANDROID_VR/IOS, URL + `&range=` penuh/per-chunk | 403/416 |
| ANDROID 20.10.38, Range terbuka / chunk 2 MiB | 403 |
| **VISIONOS 1.02, Range terbuka, UA ExoPlayer, baca habis** | **206, file penuh** |
| VISIONOS, seek `bytes=3000000-` | 206 |

Kesimpulan: bukan User-Agent (semua UA sama), bukan IP. URL stream
ANDROID_VR/IOS hanya melayani 1 MiB pertama; ExoPlayer meminta Range
terbuka sehingga langsung ditolak 403. Probe Tahap 1 lolos palsu karena
hanya membaca Range 64 KB. Klien lain yang dicoba dan gugur:
ANDROID_MUSIC/IOS_MUSIC (LOGIN_REQUIRED), WEB/WEB_REMIX/MWEB/TVHTML5
(UNPLAYABLE), TV embedded (403), ANDROID embedded (404).

Perbaikan fix1:
- Inti Rust: klien player utama **VISIONOS 1.02**, cadangan ANDROID_VR
  lalu IOS. `StreamInfo` kini membawa `clientName` + `userAgent`;
  ekspor baru `resolveStreamExcluding` + `invalidateStream`; URL dari
  klien yang dikecualikan tidak disajikan dari cache.
- Android: DataSource ExoPlayer memakai UA VISIONOS; saat player error
  HTTP, UI menampilkan kode HTTP persis + nama klien, URL buruk dibuang
  dari cache, lalu resolve ulang klien cadangan dan putar lagi sekali
  dari posisi terakhir.
- Probe diperkeras: fetch gaya ExoPlayer (Range `bytes=0-`, UA
  ExoPlayerLib, baca habis, wajib >1 MiB). Hasil lagu Bos persis
  (Beautiful as You — Studio Life, aUb_JwoaF4s): client=VISIONOS,
  itag 251, 206, 3.232.313 byte terbaca habis. Evaluasi — Hindia juga
  206 file penuh 3.271.541 byte + seek ekor 206.
- APK: `~/workspace/your_files/dengarku/Dengarku-tahap1-fix1.apk`,
  34 MB debug, sha256
  `1550c0ecc4bdaa5faa7312804b52f2480cc1f7e5877276c19b2a47ab4dd29f79`,
  versionCode 3, versionName 0.2.1-tahap1-fix1.
- Caveat saat itu: bunyi di POCO Bos belum teruji — kemudian Bos
  mengonfirmasi fix1 sudah bisa memutar musik (16 Des 2026 01:02 WITA).

## Status: Tahap 1 SELESAI terbangun (16 Des 2026) — cari lagu lalu bunyi
Inti Rust kini klien InnerTube YouTube Music anonim: `searchSongs(query)`
dan `resolveStream(videoId)` via UniFFI (Record `Song`/`StreamInfo`,
error enum `CoreException`). Search memakai klien WEB_REMIX + filter lagu;
resolve memakai VISIONOS 1.02 utama, cadangan ANDROID_VR 1.65.10
lalu IOS 20.03.02 (lihat fix1 di atas), sesi
anonim visitorData dari respons search, hanya format audio ber-URL
langsung (signatureCipher tidak disentuh), URL stream di-cache di memori
sampai 5 menit sebelum expiry. Tanpa login, tanpa DRM.
Android: Media3 MediaSessionService (background, notifikasi, lockscreen,
headset/Bluetooth), buffer 20–60 dtk untuk jaringan tidak stabil, UI Cari
(auto-cari sesudah berhenti mengetik + Enter/tombol), daftar hasil
thumbnail/judul/artis/durasi, tap = putar, antrean = daftar hasil dengan
jendela player [sebelumnya, sekarang, berikutnya] yang diperluas saat lagu
berganti, mini-player + layar player (artwork, seek, next/prev).
Thumbnail Coil 2.7.0, ukuran URL ditulis ulang persis kebutuhan tampil
(168px daftar, 144px mini, 1080px player) — dipilih karena cache
memori+disk dan integrasi Compose matang; manual akan mengulang itu.

Uji hidup dari wkmserver (binary `core/src/bin/probe.rs`,
`cargo run --features probe --bin probe -- "hindia evaluasi"`):
search 20 lagu, hasil pertama Evaluasi — Hindia (197 dtk);
resolve itag 251 audio/webm opus bitrate 145630, expiresIn 21540 dtk;
Range GET 0-65535 -> 206 Partial Content, content-type audio/webm,
total 3.271.541 byte, header EBML valid; resolve kedua dari cache 17 µs.
Caveat: IP wkmserver bisa diperlakukan YouTube beda dari HP Bos —
bunyi di POCO Bos adalah bukti berikutnya, belum teruji.
Catatan: tanpa visitorData, player dari IP wkmserver menjawab
LOGIN_REQUIRED (cek bot); dengan visitorData sesi search, OK.

APK: `~/workspace/your_files/dengarku/Dengarku-tahap1.apk` (VM Muse),
34 MB debug, sha256 `4de9fdf329447f8cd5fdb8f7174859e24783e97faf2fcd5c7e30c72ae4ce8506`,
versionCode 2, versionName 0.2.0-tahap1, minSdk 29, target/compileSdk 35.
Di dalam APK: `lib/arm64-v8a/libdengarku_core.so` 2,8 MB (reqwest+rustls)
+ `libjnidispatch.so`. Ukuran debug tanpa minify, bukan ukuran rilis.

## Tahap 0 (16 Des 2026)
Bukti rantai build hibrida: APK debug, UI menampilkan teks dari fungsi
Rust `greeting("Bos")` via UniFFI. APK tahap0 22 MB,
sha256 `1e6331827c3f8f2a0d3d3913ba5f4f6c663b4c663bb7e052517123d5a1bc86a7`.

## Lokasi
- Sumber utama + mesin build: wkmserver `~/wavelist` (user ict).
- Cerminan sumber di VM Muse: `~/workspace/wavelist` (tanpa build output,
  tanpa .so/binding hasil generate — keduanya dibuat ulang skrip build).
- Toolchain wkmserver (semua user-level, tanpa sudo):
  Rust `~/.cargo` (rustup), Android SDK `~/Android/Sdk`.

## Versi terpasang & terpin (terbukti build)
| Komponen | Versi |
|---|---|
| rustc / cargo | 1.100.1 (stable, target aarch64-linux-android) |
| cargo-ndk | 4.1.2 |
| UniFFI | 0.28.3 (proc-macro, binding Kotlin via JNA) |
| JNA | 5.14.0 (aar) |
| Java (sistem wkmserver) | OpenJDK 21.0.13.1 — JDK 17 TIDAK diperlukan, terbukti |
| Gradle (wrapper) | 8.9 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin + Compose compiler | 2.0.21 |
| Compose BOM | 2024.12.01 |
| activity-compose / core-ktx | 1.9.3 / 1.15.0 |
| Android cmdline-tools | 11076708 |
| platform-tools | r37.0.3 (adb 1.0.41) |
| platforms;android-35, build-tools | 35 / 35.0.0 |
| NDK | 27.2.12479018 (r27c) |
| Media3 (exoplayer + session) | 1.5.1 |
| Coil (coil-compose) | 2.7.0 |
| kotlinx-coroutines-android | 1.8.1 |
| reqwest (blocking, rustls-webpki-roots) | 0.12.28 |
| serde_json / thiserror | 1.0 / 2.0 |

Catatan pin: sengaja memakai set yang kompatibel compileSdk 35, bukan yang
terbaru (Compose BOM 2026.12 menuntut compileSdk 37 + AGP 9). Naik versi
dilakukan sadar, satu set sekaligus, bukan campur.

## Struktur
- `app/` — modul Android: `MainActivity.kt` (UI Cari/Playlist +
  mini-player + layar player/antrean, MediaController),
  `PlaylistStore.kt` (playlist JSON persisten), `PlaybackService.kt`
  (MediaSessionService pemilik ExoPlayer).
- `core/` — crate Rust `wavelist-core` (lib `wavelist_core`), ekspor UniFFI
  `search_songs`, `related_songs`, `resolve_stream`,
  `resolve_stream_excluding`, `invalidate_stream`, `core_version`, `greeting`;
  `src/bin/probe.rs` uji hidup (fitur `probe`), `uniffi.toml` package Kotlin.
  Fitur cargo `cli` hanya untuk binary `uniffi-bindgen` di mesin build,
  tidak ikut ke .so Android.
- `scripts/build-rust.sh` — cargo test → build host → generate binding Kotlin
  (wajib dijalankan dari dalam `core/`, kalau tidak uniffi-bindgen gagal
  `error running cargo metadata`) → cross-compile arm64 release via cargo-ndk
  (platform 29, RUSTFLAGS alignment halaman 16 KB) ke `app/src/main/jniLibs`.
- `scripts/build.sh` — build-rust + `./gradlew assembleDebug`.

## Build ulang persis (di wkmserver)
```bash
cd ~/wavelist
./scripts/build.sh
# hasil: app/build/outputs/apk/debug/app-debug.apk
~/Android/Sdk/build-tools/35.0.0/aapt2 dump badging app/build/outputs/apk/debug/app-debug.apk
```

## Install toolchain dari nol (user-level, tanpa sudo)
```bash
curl -sSf https://sh.rustup.rs | sh -s -- -y --default-toolchain stable --profile minimal --no-modify-path
export PATH="$HOME/.cargo/bin:$PATH"
rustup target add aarch64-linux-android
cargo install cargo-ndk --locked
mkdir -p ~/Android/Sdk/cmdline-tools
curl -sSfL -o /tmp/cmdtools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip -q /tmp/cmdtools.zip -d /tmp && mv /tmp/cmdline-tools ~/Android/Sdk/cmdline-tools/latest
yes | ~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=$HOME/Android/Sdk --licenses
~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=$HOME/Android/Sdk \
  "platform-tools" "platforms;android-35" "build-tools;35.0.0" "ndk;27.2.12479018"
```

## Prinsip kecepatan (dari blueprint)
Prefetch URL stream + awal lagu berikutnya, cache-dulu-untuk-search/home,
thumbnail persis ukuran tampil, progress player terisolasi dari recompose,
APK arm64 saja, buffer Media3 dituning jaringan tambang.

## Tahap berikutnya
1. ~~Search → putar~~ SELESAI Tahap 1, terbukti bunyi di POCO Bos (fix1).
2. ~~Antrean penuh/shuffle/repeat/radio + prefetch~~ SELESAI Tahap 2.
3. ~~Playlist/suka~~ SELESAI Tahap 2; sisa: unduh offline + cache pintar.
4. Lirik sinkron + Beranda + riwayat.
5. Poles: widget, EQ, sleep timer, Android Auto, mode hemat kuota,
   build release R8 + Baseline Profile + kunci signing sendiri.
