//! Probe proxy stream anti-throttle (tanpa GUI).
//!
//! Menjalankan ProxyServer yang sama persis dengan aplikasi, lalu
//! untuk satu lagu nyata mengukur:
//!   1. unduh file penuh lewat proxy lokal (chunk Range 512 KB),
//!   2. GET langsung satu koneksi ke googlevideo (yang di-throttle),
//!   3. Range seek dari tengah + HEAD lewat proxy.
//! Hash kedua unduhan dibandingkan — byte harus identik.
//!
//! Jalankan: cargo run --release --bin proxy-probe -- "evaluasi hindia"
//!
//! Modul backend dimuat lewat #[path] supaya bin ini tidak menarik
//! Tauri/webview; yang diuji tetap kode proxy yang sama.

#[path = "../util.rs"]
#[allow(dead_code)]
mod util;
#[path = "../store.rs"]
#[allow(dead_code)]
mod store;
#[path = "../proxy.rs"]
#[allow(dead_code)]
mod proxy;

use std::io::Read;
use std::time::Instant;

use sha2::{Digest, Sha256};

fn report(label: &str, bytes: u64, secs: f64) {
    println!(
        "  {label}: {bytes} byte dalam {secs:.2} dtk = {:.2} MB/s ({:.0} KB/s)",
        bytes as f64 / secs / 1e6,
        bytes as f64 / secs / 1e3
    );
}

fn main() {
    let query = std::env::args()
        .nth(1)
        .unwrap_or_else(|| "evaluasi hindia".to_string());
    let songs = wavelist_core::search_songs(query).expect("search gagal");
    let song = &songs[0];
    println!(
        "lagu: {} — {} ({}) {} dtk",
        song.title, song.artist, song.video_id, song.duration_seconds
    );

    let data_dir = std::env::temp_dir().join("wavelist-proxy-probe");
    let store = store::Store::new(data_dir);
    let proxy = proxy::ProxyServer::start(store).expect("proxy gagal start");
    let url = proxy.stream_url(&song.video_id, wavelist_core::AudioQuality::High);
    println!("proxy: {url}");

    let client = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(300))
        .build()
        .expect("client");

    // 1) File penuh lewat proxy.
    let t = Instant::now();
    let mut resp = client.get(&url).send().expect("GET proxy gagal");
    assert_eq!(resp.status().as_u16(), 200, "GET proxy bukan 200");
    let mut proxy_bytes: Vec<u8> = Vec::new();
    resp.read_to_end(&mut proxy_bytes).expect("baca proxy gagal");
    let proxy_secs = t.elapsed().as_secs_f64();
    report("proxy chunked 512KB", proxy_bytes.len() as u64, proxy_secs);
    let proxy_hash = format!("{:x}", Sha256::digest(&proxy_bytes));

    // 2) Seek: Range dari tengah file.
    let total = proxy_bytes.len() as u64;
    let seek_start = total / 2;
    let seek_end = (seek_start + 99_999).min(total - 1);
    let resp = client
        .get(&url)
        .header("Range", format!("bytes={seek_start}-{seek_end}"))
        .send()
        .expect("seek proxy gagal");
    assert_eq!(resp.status().as_u16(), 206, "seek bukan 206");
    let content_range = resp
        .headers()
        .get(reqwest::header::CONTENT_RANGE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("")
        .to_string();
    let seek_bytes = resp.bytes().expect("baca seek gagal");
    assert_eq!(
        content_range,
        format!("bytes {seek_start}-{seek_end}/{total}"),
        "Content-Range seek salah"
    );
    assert_eq!(
        &seek_bytes[..],
        &proxy_bytes[seek_start as usize..=seek_end as usize],
        "byte seek tidak sama dengan file penuh"
    );
    println!("  seek Range {seek_start}-{seek_end}: 206 OK, byte identik");

    // 3) HEAD.
    let resp = client.head(&url).send().expect("HEAD proxy gagal");
    assert_eq!(resp.status().as_u16(), 200, "HEAD bukan 200");
    let head_len: u64 = resp
        .headers()
        .get(reqwest::header::CONTENT_LENGTH)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.parse().ok())
        .unwrap_or(0);
    assert_eq!(head_len, total, "Content-Length HEAD salah");
    println!("  HEAD: 200 OK, Content-Length {head_len}");

    // 4) GET langsung satu koneksi ke googlevideo (pembanding throttle).
    let info = wavelist_core::resolve_stream_quality(
        song.video_id.clone(),
        wavelist_core::AudioQuality::High,
    )
    .expect("resolve gagal");
    println!(
        "  upstream: klien {} itag {} bitrate {} mime {}",
        info.client_name, info.itag, info.bitrate, info.mime_type
    );
    let t = Instant::now();
    let mut resp = client
        .get(&info.url)
        .header("User-Agent", &info.user_agent)
        .send()
        .expect("GET langsung gagal");
    assert_eq!(resp.status().as_u16(), 200, "GET langsung bukan 200");
    let mut direct_bytes: Vec<u8> = Vec::new();
    resp.read_to_end(&mut direct_bytes).expect("baca langsung gagal");
    let direct_secs = t.elapsed().as_secs_f64();
    report("GET langsung 1 koneksi", direct_bytes.len() as u64, direct_secs);
    let direct_hash = format!("{:x}", Sha256::digest(&direct_bytes));

    assert_eq!(proxy_bytes.len(), direct_bytes.len(), "ukuran beda");
    assert_eq!(proxy_hash, direct_hash, "hash proxy vs langsung beda");
    println!(
        "  byte identik (sha256 {}…), proxy {:.1}x lebih cepat",
        &proxy_hash[..12],
        direct_secs / proxy_secs
    );
}
