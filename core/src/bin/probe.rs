//! Uji hidup: search nyata + resolve stream + verifikasi gaya ExoPlayer
//! (Range terbuka "bytes=0-", UA ExoPlayer, baca sampai habis — harus
//! melewati 1 MiB; URL ANDROID_VR/IOS gagal di sini, VISIONOS lolos).
//! Jalankan di wkmserver: cargo run --features probe --bin probe -- "hindia evaluasi"
use std::io::Read;

fn main() {
    let query = std::env::args().nth(1).unwrap_or_else(|| "hindia evaluasi".to_string());
    println!("== search: {query:?}");
    let songs = match wavelist_core::search_songs(query) {
        Ok(s) => s,
        Err(e) => {
            eprintln!("SEARCH GAGAL: {e}");
            std::process::exit(1);
        }
    };
    println!("hasil: {} lagu", songs.len());
    for s in songs.iter().take(5) {
        println!(
            "  {} | {} — {} | {} dtk | thumb={}",
            s.video_id,
            s.title,
            s.artist,
            s.duration_seconds,
            s.thumbnail_url.as_deref().map(|u| &u[..u.len().min(60)]).unwrap_or("-")
        );
    }
    let first = &songs[0];
    println!("== resolve stream: {} ({})", first.video_id, first.title);
    let info = match wavelist_core::resolve_stream(first.video_id.clone()) {
        Ok(i) => i,
        Err(e) => {
            eprintln!("RESOLVE GAGAL: {e}");
            std::process::exit(2);
        }
    };
    println!(
        "stream: client={} itag={} mime={} bitrate={} expires_in={:?}",
        info.client_name, info.itag, info.mime_type, info.bitrate, info.expires_in_seconds
    );
    println!("url host: {}", info.url.split('/').take(3).collect::<Vec<_>>().join("/"));

    // Verifikasi persis gaya ExoPlayer: Range terbuka, baca habis.
    let client = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(25))
        .build()
        .expect("client");
    let mut resp = client
        .get(&info.url)
        .header("Range", "bytes=0-")
        .header("User-Agent", "ExoPlayerLib/1.5.1 (Linux;Android 14) ExoPlayerLib/1.5.1")
        .send()
        .expect("request stream");
    let status = resp.status();
    let ctype = resp
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("-")
        .to_string();
    let crange = resp
        .headers()
        .get(reqwest::header::CONTENT_RANGE)
        .and_then(|v| v.to_str().ok())
        .unwrap_or("-")
        .to_string();
    let mut buf = Vec::new();
    let n = resp.read_to_end(&mut buf).unwrap_or(0);
    println!("GET gaya ExoPlayer: status={status} content-type={ctype} content-range={crange} byte_terbaca={n}");
    println!("byte pertama: {:02x?}", &buf[..buf.len().min(16)]);
    // Syarat lolos fix1: sukses DAN melewati 1 MiB (batas URL klien lama).
    if !(status.is_success() && n > 1_048_576) {
        eprintln!("VERIFIKASI STREAM GAGAL");
        std::process::exit(3);
    }
    // Cache: resolve kedua harus instan dari memori.
    let t = std::time::Instant::now();
    let again = wavelist_core::resolve_stream(first.video_id.clone()).expect("cache");
    println!("resolve kedua (cache): {:?}, url sama={}", t.elapsed(), again.url == info.url);

    // Tahap 2: lagu terkait (radio RDAMVM) dari lagu pemicu yang sama.
    println!("== related: {} ({})", first.video_id, first.title);
    let related = match wavelist_core::related_songs(first.video_id.clone()) {
        Ok(r) => r,
        Err(e) => {
            eprintln!("RELATED GAGAL: {e}");
            std::process::exit(4);
        }
    };
    println!("related: {} lagu", related.len());
    for s in related.iter().take(5) {
        println!(
            "  {} | {} — {} | {} dtk | thumb={}",
            s.video_id,
            s.title,
            s.artist,
            s.duration_seconds,
            s.thumbnail_url.as_deref().map(|u| &u[..u.len().min(60)]).unwrap_or("-")
        );
    }
    let mut ids: Vec<&str> = related.iter().map(|s| s.video_id.as_str()).collect();
    ids.sort_unstable();
    ids.dedup();
    if related.len() < 5
        || ids.len() != related.len()
        || related.iter().any(|s| s.video_id == first.video_id)
    {
        eprintln!("VERIFIKASI RELATED GAGAL (kurang/duplikat/ada lagu pemicu)");
        std::process::exit(5);
    }
    println!("PROBE OK");
}
