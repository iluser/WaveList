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
    // Tahap 3: bukti jalur unduhan offline persis seperti aplikasi —
    // GET penuh tanpa Range, User-Agent dari StreamInfo, tulis .part,
    // verifikasi ukuran vs Content-Length, rename jadi file final.
    println!("== download: {} ({})", first.video_id, first.title);
    let dl_client = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(60))
        .build()
        .expect("download client");
    let mut dl_resp = dl_client
        .get(&info.url)
        .header("User-Agent", &info.user_agent)
        .send()
        .expect("request download");
    let dl_status = dl_resp.status();
    let content_length = dl_resp.content_length();
    let ext = if info.mime_type.contains("webm") { "webm" }
        else if info.mime_type.contains("mp4") { "m4a" } else { "audio" };
    let dir = std::env::temp_dir().join("wavelist-probe-download");
    std::fs::create_dir_all(&dir).expect("mkdir probe download");
    let part_path = dir.join(format!("{}.{}.part", first.video_id, ext));
    let final_path = dir.join(format!("{}.{}", first.video_id, ext));
    let mut written: u64 = 0;
    {
        use std::io::Write;
        let mut out = std::fs::File::create(&part_path).expect("create .part");
        let mut buf = [0u8; 64 * 1024];
        loop {
            let n = dl_resp.read(&mut buf).expect("read download");
            if n == 0 { break; }
            out.write_all(&buf[..n]).expect("write .part");
            written += n as u64;
        }
    }
    if let Some(total) = content_length {
        if written != total {
            eprintln!("VERIFIKASI DOWNLOAD GAGAL: {written} dari {total} byte");
            std::process::exit(6);
        }
    }
    std::fs::rename(&part_path, &final_path).expect("rename .part -> final");
    let head = std::fs::read(&final_path).expect("read final");
    let header_ok = head.starts_with(&[0x1a, 0x45, 0xdf, 0xa3]) // EBML (webm)
        || (head.len() > 8 && &head[4..8] == b"ftyp"); // m4a/mp4
    println!(
        "download: status={dl_status} client={} mime={} content-length={:?} byte_tertulis={written} header_valid={header_ok} file={}",
        info.client_name, info.mime_type, content_length, final_path.display()
    );
    if !(dl_status.is_success() && written > 1_048_576 && header_ok) {
        eprintln!("VERIFIKASI DOWNLOAD GAGAL");
        std::process::exit(6);
    }
    // Tahap 4: lirik lagu pemicu yang sama (sinkron LRCLIB diutamakan,
    // polos YouTube Music cadangan). Laporkan sumber + contoh baris.
    println!("== lyrics: {} — {}", first.title, first.artist);
    let lyr = match wavelist_core::lyrics(
        first.video_id.clone(),
        first.title.clone(),
        first.artist.clone(),
        first.duration_seconds,
    ) {
        Ok(l) => l,
        Err(e) => {
            eprintln!("LYRICS GAGAL: {e}");
            std::process::exit(7);
        }
    };
    println!(
        "lyrics: source={} synced={} baris={}",
        lyr.source,
        lyr.synced,
        lyr.lines.len()
    );
    for line in lyr.lines.iter().take(3) {
        println!("  [{} ms] {}", line.start_ms, line.text);
    }
    if lyr.lines.len() < 5
        || (lyr.synced
            && (lyr.lines[0].start_ms < 0
                || lyr.lines.windows(2).any(|w| w[1].start_ms < w[0].start_ms)))
    {
        eprintln!("VERIFIKASI LYRICS GAGAL");
        std::process::exit(7);
    }
    // Tahap 5: mode hemat kuota — itag/bitrate terpilih per kualitas
    // untuk lagu nyata yang sama, dan URL hemat benar-benar melayani
    // file penuh gaya ExoPlayer (bukan cuma 1 MiB pertama).
    println!("== kualitas stream: {} ({})", first.video_id, first.title);
    for (label, quality) in [
        ("tinggi", wavelist_core::AudioQuality::High),
        ("hemat", wavelist_core::AudioQuality::Saver),
        ("sangat hemat", wavelist_core::AudioQuality::UltraSaver),
    ] {
        let q = match wavelist_core::resolve_stream_quality(first.video_id.clone(), quality) {
            Ok(i) => i,
            Err(e) => {
                eprintln!("KUALITAS {label} GAGAL: {e}");
                std::process::exit(8);
            }
        };
        println!(
            "  {label}: client={} itag={} mime={} bitrate={}",
            q.client_name, q.itag, q.mime_type, q.bitrate
        );
        if label != "tinggi" {
            let mut r = client
                .get(&q.url)
                .header("Range", "bytes=0-")
                .header("User-Agent", "ExoPlayerLib/1.5.1 (Linux;Android 14) ExoPlayerLib/1.5.1")
                .send()
                .expect("request stream hemat");
            let st = r.status();
            let mut b = Vec::new();
            let n = r.read_to_end(&mut b).unwrap_or(0);
            println!("    GET gaya ExoPlayer: status={st} byte_terbaca={n}");
            if !(st.is_success() && n > 0) {
                eprintln!("VERIFIKASI STREAM HEMAT GAGAL");
                std::process::exit(8);
            }
        }
    }

    // 0.6.2: resume unduhan — unduh 67% ke .part, putus, lanjutkan
    // dengan Range dari byte terakhir, file akhir harus utuh dan sama
    // persis (hash) dengan unduhan penuh. Ini jalur yang dipakai
    // aplikasi saat koneksi Bos putus di tengah unduhan.
    println!("== resume download: {} ({})", first.video_id, first.title);
    let resume_dir = std::env::temp_dir().join("wavelist-probe-resume");
    std::fs::create_dir_all(&resume_dir).expect("mkdir probe resume");
    let part_path = resume_dir.join(format!("{}.{}.part", first.video_id, ext));
    let resumed_path = resume_dir.join(format!("{}.{}", first.video_id, ext));
    let total = content_length.expect("content-length untuk resume");
    let cut = total * 67 / 100;
    let t0 = std::time::Instant::now();
    {
        use std::io::Write;
        let mut resp = dl_client
            .get(&info.url)
            .header("User-Agent", &info.user_agent)
            .header("Range", format!("bytes=0-{}", cut - 1))
            .send()
            .expect("request parsial");
        assert!(resp.status().is_success(), "parsial: {}", resp.status());
        let mut out = std::fs::File::create(&part_path).expect("create .part resume");
        let mut buf = [0u8; 128 * 1024];
        let mut got: u64 = 0;
        loop {
            let n = resp.read(&mut buf).expect("read parsial");
            if n == 0 { break; }
            out.write_all(&buf[..n]).expect("write parsial");
            got += n as u64;
        }
        assert_eq!(got, cut, "byte parsial tidak sesuai");
    }
    let part_size = std::fs::metadata(&part_path).expect("meta .part").len();
    {
        use std::io::Write;
        let mut resp = dl_client
            .get(&info.url)
            .header("User-Agent", &info.user_agent)
            .header("Range", format!("bytes={part_size}-"))
            .send()
            .expect("request resume");
        let st = resp.status();
        let crange = resp
            .headers()
            .get(reqwest::header::CONTENT_RANGE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("-")
            .to_string();
        println!("  resume dari {part_size} byte: status={st} content-range={crange}");
        if st.as_u16() != 206 {
            eprintln!("VERIFIKASI RESUME GAGAL: server tidak menjawab 206");
            std::process::exit(9);
        }
        let mut out = std::fs::OpenOptions::new()
            .append(true)
            .open(&part_path)
            .expect("append .part");
        let mut buf = [0u8; 128 * 1024];
        loop {
            let n = resp.read(&mut buf).expect("read resume");
            if n == 0 { break; }
            out.write_all(&buf[..n]).expect("write resume");
        }
    }
    std::fs::rename(&part_path, &resumed_path).expect("rename resumed");
    let resumed = std::fs::read(&resumed_path).expect("read resumed");
    // Hash sederhana FNV-1a untuk membandingkan dengan unduhan penuh.
    fn fnv(data: &[u8]) -> u64 {
        let mut h: u64 = 0xcbf29ce484222325;
        for b in data {
            h ^= *b as u64;
            h = h.wrapping_mul(0x100000001b3);
        }
        h
    }
    let full = std::fs::read(&final_path).expect("read full download");
    println!(
        "  resume selesai: {} byte (total {}), hash sama dengan unduhan penuh={}, waktu {:?}",
        resumed.len(),
        total,
        fnv(&resumed) == fnv(&full),
        t0.elapsed()
    );
    if resumed.len() as u64 != total || fnv(&resumed) != fnv(&full) {
        eprintln!("VERIFIKASI RESUME GAGAL: file akhir tidak utuh/berbeda");
        std::process::exit(9);
    }

    // 0.6.2: lirik ikut unduhan — simpan lirik ke file permanen per lagu
    // (format JSON sama dengan DownloadLyricsStore di aplikasi), lalu
    // baca kembali dari file saja (simulasi offline, tanpa jaringan).
    println!("== lirik permanen unduhan: {} — {}", first.title, first.artist);
    let lyrics_path = resume_dir.join(format!("{}.lyrics.json", first.video_id));
    let lines_json: Vec<serde_json::Value> = lyr
        .lines
        .iter()
        .map(|l| serde_json::json!({"startMs": l.start_ms, "text": l.text}))
        .collect();
    let doc = serde_json::json!({
        "synced": lyr.synced,
        "source": lyr.source,
        "lines": lines_json,
    });
    std::fs::write(&lyrics_path, doc.to_string()).expect("tulis lirik permanen");
    let read_back: serde_json::Value =
        serde_json::from_str(&std::fs::read_to_string(&lyrics_path).expect("baca lirik"))
            .expect("parse lirik permanen");
    let back_lines = read_back["lines"].as_array().expect("lines array");
    println!(
        "  lirik tersimpan: {} baris, synced={}, baris pertama dari file: [{} ms] {}",
        back_lines.len(),
        read_back["synced"],
        back_lines[0]["startMs"],
        back_lines[0]["text"].as_str().unwrap_or("-")
    );
    if back_lines.len() != lyr.lines.len()
        || back_lines[0]["text"].as_str() != Some(lyr.lines[0].text.as_str())
    {
        eprintln!("VERIFIKASI LIRIK PERMANEN GAGAL");
        std::process::exit(10);
    }
    println!("PROBE OK");
}
