# WaveList Web (PWA)

Versi web WaveList: cari lagu, putar dari tautan langsung `/play/<videoId>`,
antrean lagu terkait, lirik sinkron, lagu disukai + riwayat lokal, bisa
dipasang sebagai PWA. Tombol unduhan Android/Desktop mengambil rilis
terbaru dari GitHub Releases API.

Server Node kecil (`server.js`, tanpa dependensi) + helper Rust
(`helper/`, memakai `wavelist-core`) untuk pencarian/lagu terkait/lirik/
resolve stream. Stream diproksi per chunk Range 512 KB anti-throttle,
token HMAC kedaluwarsa, rate limit, cache lagu populer maks 500 MB LRU.

Jalankan: `cargo build --release --manifest-path helper/Cargo.toml` lalu
`node server.js` (bind 127.0.0.1:3011, di belakang Cloudflare Tunnel).
Rahasia token di `.secret` (mode 600, tidak masuk git), dibagi dengan bot
WA agar tautan dari bot valid.
