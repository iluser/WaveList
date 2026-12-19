//! Diagnosis unduhan 403 (19 Des 2026): lagu persis Bos "Teh Hijau — Tulus".
//! Menguji, bukan mengasumsikan: probe bytes=0-0 vs chunk playback,
//! chunk berurutan file penuh, 4 segmen paralel file penuh, tiap klien
//! (VISIONOS/ANDROID_VR/IOS) di chunk awal + melewati 1 MiB, tiap
//! kualitas unduhan, UA playback vs UA klien, Range terbuka.
//! Jalankan di wkmserver:
//!   cargo run --features probe --bin probe-download -- "teh hijau tulus"
use std::io::Read;
use std::sync::Arc;
use wavelist_core::{AudioQuality, StreamInfo};

fn fnv(data: &[u8]) -> u64 {
    let mut h: u64 = 0xcbf29ce484222325;
    for b in data { h ^= *b as u64; h = h.wrapping_mul(0x100000001b3); }
    h
}

fn client() -> reqwest::blocking::Client {
    reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(60))
        .build().expect("client")
}

/// Satu Range; kembalikan (status, byte terbaca habis, content-range).
fn fetch(c: &reqwest::blocking::Client, info: &StreamInfo, range: &str, ua: &str)
    -> (u16, Vec<u8>, String)
{
    let mut resp = match c.get(&info.url).header("User-Agent", ua).header("Range", range).send() {
        Ok(r) => r,
        Err(e) => return (0, Vec::new(), format!("ERR {e}")),
    };
    let status = resp.status().as_u16();
    let cr = resp.headers().get(reqwest::header::CONTENT_RANGE)
        .and_then(|v| v.to_str().ok()).unwrap_or("-").to_string();
    let mut buf = Vec::new();
    let _ = resp.read_to_end(&mut buf);
    (status, buf, cr)
}

fn total_of(cr: &str) -> u64 {
    cr.rsplit('/').next().and_then(|t| t.trim().parse().ok()).unwrap_or(0)
}

/// File penuh chunk 512KB berurutan (jalur playback/desktop download).
fn sequential(info: &StreamInfo, total: u64) -> (bool, u64, String) {
    let c = client();
    let mut buf: Vec<u8> = Vec::new();
    let mut pos = 0u64;
    while pos < total {
        let to = (pos + 512 * 1024 - 1).min(total - 1);
        let (st, data, _) = fetch(&c, info, &format!("bytes={pos}-{to}"), &info.user_agent);
        if st != 206 || data.len() as u64 != to - pos + 1 {
            return (false, fnv(&buf), format!("chunk {pos}-{to} status={st} byte={}", data.len()));
        }
        buf.extend_from_slice(&data);
        pos = to + 1;
    }
    (buf.len() as u64 == total, fnv(&buf), format!("{} byte", buf.len()))
}

/// File penuh 4 segmen paralel, chunk 512KB per segmen (jalur Android).
fn parallel(info: &StreamInfo, total: u64) -> (bool, u64, String) {
    let info = Arc::new(info.clone());
    let seg = 4u64;
    let mut handles = Vec::new();
    for i in 0..seg {
        let (start, end) = (total * i / seg, if i + 1 == seg { total } else { total * (i + 1) / seg });
        let info = info.clone();
        handles.push(std::thread::spawn(move || {
            let c = client();
            let mut out: Vec<u8> = Vec::new();
            let mut pos = start;
            while pos < end {
                let to = (pos + 512 * 1024).min(end) - 1;
                let (st, data, _) = fetch(&c, &info, &format!("bytes={pos}-{to}"), &info.user_agent);
                if st != 206 || data.len() as u64 != to - pos + 1 {
                    return Err(format!("seg{i} chunk {pos}-{to} status={st} byte={}", data.len()));
                }
                out.extend_from_slice(&data);
                pos = to + 1;
            }
            Ok(out)
        }));
    }
    let mut buf: Vec<u8> = Vec::new();
    for h in handles {
        match h.join().expect("thread segmen") {
            Ok(data) => buf.extend_from_slice(&data),
            Err(e) => return (false, 0, e),
        }
    }
    (buf.len() as u64 == total, fnv(&buf), format!("{} byte", buf.len()))
}

fn main() {
    let query = std::env::args().nth(1).unwrap_or_else(|| "teh hijau tulus".to_string());
    let songs = wavelist_core::search_songs(query.clone()).expect("search");
    for s in songs.iter().take(5) {
        println!("  {} | {} — {} | {} dtk", s.video_id, s.title, s.artist, s.duration_seconds);
    }
    let song = songs.iter()
        .find(|s| s.title.eq_ignore_ascii_case("Teh Hijau") && s.artist.to_lowercase().contains("tulus"))
        .unwrap_or(&songs[0]);
    println!("== lagu: {} {} — {}", song.video_id, song.title, song.artist);
    let c = client();
    let exo_ua = "ExoPlayerLib/1.5.1 (Linux;Android 14) ExoPlayerLib/1.5.1";

    // Tiap kualitas: resolve segar, probe 0-0, berurutan penuh, paralel penuh.
    for (label, q) in [("tinggi", AudioQuality::High), ("hemat", AudioQuality::Saver),
                       ("sangat-hemat", AudioQuality::UltraSaver)] {
        wavelist_core::invalidate_stream(song.video_id.clone());
        let info = match wavelist_core::resolve_stream_quality(song.video_id.clone(), q) {
            Ok(i) => i,
            Err(e) => { println!("[{label}] resolve GAGAL: {e}"); continue; }
        };
        let (st, data, cr) = fetch(&c, &info, "bytes=0-0", &info.user_agent);
        let total = total_of(&cr);
        println!("[{label}] client={} itag={} bitrate={} probe0-0 status={st} byte={} total={total}",
            info.client_name, info.itag, info.bitrate, data.len());
        if total == 0 { continue; }
        let (ok_s, hash_s, msg_s) = sequential(&info, total);
        println!("[{label}] berurutan penuh: ok={ok_s} hash={hash_s:016x} {msg_s}");
        let (ok_p, hash_p, msg_p) = parallel(&info, total);
        println!("[{label}] paralel4 penuh: ok={ok_p} hash={hash_p:016x} {msg_p} hash_sama={}",
            ok_s && ok_p && hash_s == hash_p);
    }

    // Tiap klien (kualitas tinggi): chunk awal, chunk melewati 1MiB,
    // probe 0-0, UA playback vs UA klien, Range terbuka dari 0.
    for exclude in ["", "VISIONOS", "VISIONOS,IOS_PRODUCER", "VISIONOS,IOS_PRODUCER,ANDROID_VR"] {
        wavelist_core::invalidate_stream(song.video_id.clone());
        let info = match wavelist_core::resolve_stream_excluding_many_quality(
            song.video_id.clone(), exclude.to_string(), AudioQuality::High) {
            Ok(i) => i,
            Err(e) => { println!("[exclude={exclude:?}] resolve GAGAL: {e}"); continue; }
        };
        let (st0, d0, cr) = fetch(&c, &info, "bytes=0-0", &info.user_agent);
        let total = total_of(&cr);
        let (st1, d1, _) = fetch(&c, &info, "bytes=0-524287", &info.user_agent);
        let beyond = 1_048_576u64.min(total.saturating_sub(1));
        let (st2, d2, _) = fetch(&c, &info,
            &format!("bytes={beyond}-{}", (beyond + 524_287).min(total - 1)), &info.user_agent);
        let (st3, d3, _) = fetch(&c, &info, "bytes=0-524287", exo_ua);
        println!("[{}] itag={} total={total} probe0-0={st0}/{}B chunk0={st1}/{}B chunk>1MiB@{beyond}={st2}/{}B chunk0-UAplayback={st3}/{}B",
            info.client_name, info.itag, d0.len(), d1.len(), d2.len(), d3.len());
        if total > 0 {
            let (ok_s, hash_s, msg_s) = sequential(&info, total);
            println!("[{}] berurutan penuh: ok={ok_s} hash={hash_s:016x} {msg_s}", info.client_name);
        }
    }
    println!("DIAGNOSIS SELESAI");
}
