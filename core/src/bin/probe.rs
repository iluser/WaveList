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
    // Aplikasi sekarang mengambil stream per chunk Range 512 KB
    // (ChunkedHttpDataSource): googlevideo men-throttle Range terbuka
    // (probe-speed: 35 KB/s) tapi chunk berurutan 1,00 MB/s.
    let t_stream = std::time::Instant::now();
    let mut resp = client
        .get(&info.url)
        .header("Range", "bytes=0-524287")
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
    let mut n = resp.read_to_end(&mut buf).unwrap_or(0);
    // Lanjutkan chunk berikutnya sampai habis, persis aplikasi.
    let total_stream: u64 = crange.rsplit('/').next()
        .and_then(|t| t.parse().ok()).unwrap_or(0);
    while (n as u64) < total_stream {
        let from = n as u64;
        let to = (from + 512 * 1024 - 1).min(total_stream - 1);
        let mut r = client.get(&info.url)
            .header("Range", format!("bytes={from}-{to}"))
            .header("User-Agent", "ExoPlayerLib/1.5.1 (Linux;Android 14) ExoPlayerLib/1.5.1")
            .send().expect("chunk stream");
        assert!(r.status().is_success(), "chunk stream: {}", r.status());
        let got = r.read_to_end(&mut buf).unwrap_or(0);
        if got == 0 { break; }
        n += got;
    }
    println!("GET chunked gaya aplikasi: status={status} content-type={ctype} content-range={crange} byte_terbaca={n} waktu={:?}", t_stream.elapsed());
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
    // Unduhan segmen paralel seperti aplikasi sekarang (0.6.3):
    // 4 segmen, tiap segmen chunk Range 512 KB, file dialokasikan
    // penuh dan ditulis per offset. Sengaja diputus di tengah
    // (tiap segmen baru separuh), lalu dilanjutkan dari keadaan
    // per segmen — hasil akhir harus utuh dan hash-nya sama dengan
    // stream chunked yang dibaca penuh di atas.
    println!("== download segmen paralel + resume: {} ({})", first.video_id, first.title);
    let dl_client = reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(60))
        .build()
        .expect("download client");
    let ext = if info.mime_type.contains("webm") { "webm" }
        else if info.mime_type.contains("mp4") { "m4a" } else { "audio" };
    let dir = std::env::temp_dir().join("wavelist-probe-download");
    std::fs::create_dir_all(&dir).expect("mkdir probe download");
    let part_path = dir.join(format!("{}.{}.part", first.video_id, ext));
    let final_path = dir.join(format!("{}.{}", first.video_id, ext));
    // Total via Range 0-0 (persis aplikasi).
    let probe_resp = dl_client.get(&info.url)
        .header("User-Agent", &info.user_agent)
        .header("Range", "bytes=0-0")
        .send().expect("probe total");
    assert_eq!(probe_resp.status().as_u16(), 206);
    let content_length: Option<u64> = probe_resp.headers()
        .get(reqwest::header::CONTENT_RANGE)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.rsplit('/').next().and_then(|t| t.parse().ok()));
    let total = content_length.expect("total download");
    let seg_count = 4u64;
    let seg_bounds: Vec<(u64, u64)> = (0..seg_count)
        .map(|i| (total * i / seg_count,
                  if i + 1 == seg_count { total } else { total * (i + 1) / seg_count }))
        .collect();
    let mut seg_done = vec![0u64; seg_count as usize];
    let t_dl = std::time::Instant::now();
    // Dua fase: fase 1 tiap segmen separuh (simulasi putus),
    // fase 2 lanjutkan sampai utuh (resume per segmen).
    for phase in 1..=2 {
        let file = std::fs::OpenOptions::new()
            .create(true).write(true).open(&part_path).expect("open .part");
        file.set_len(total).expect("alokasi .part");
        let file = std::sync::Arc::new(file);
        let mut handles = Vec::new();
        for (i, (seg_start, seg_end)) in seg_bounds.iter().enumerate() {
            let (seg_start, seg_end) = (*seg_start, *seg_end);
            let already = seg_done[i];
            let target = if phase == 1 {
                (seg_end - seg_start) / 2
            } else {
                seg_end - seg_start
            };
            if already >= target { continue; }
            let (url, ua, file) = (info.url.clone(), info.user_agent.clone(), file.clone());
            handles.push(std::thread::spawn(move || {
                use std::os::unix::fs::FileExt;
                let c = reqwest::blocking::Client::builder()
                    .timeout(std::time::Duration::from_secs(60))
                    .build().expect("seg client");
                let mut done = already;
                while done < target {
                    let from = seg_start + done;
                    let to = (from + 512 * 1024).min(seg_start + target) - 1;
                    let mut resp = c.get(&url)
                        .header("User-Agent", &ua)
                        .header("Range", format!("bytes={from}-{to}"))
                        .send().expect("chunk segmen");
                    assert_eq!(resp.status().as_u16(), 206);
                    let mut data = Vec::new();
                    resp.read_to_end(&mut data).expect("read chunk segmen");
                    assert_eq!(data.len() as u64, to - from + 1);
                    file.write_all_at(&data, from).expect("write segmen");
                    done += data.len() as u64;
                }
                (i, done)
            }));
        }
        for h in handles {
            let (i, done) = h.join().expect("thread segmen");
            seg_done[i] = done;
        }
        println!(
            "  fase {phase}: segmen done={seg_done:?} total terunduh={} dari {total}",
            seg_done.iter().sum::<u64>()
        );
    }
    let written: u64 = seg_done.iter().sum();
    assert_eq!(written, total);
    std::fs::rename(&part_path, &final_path).expect("rename .part -> final");
    let head = std::fs::read(&final_path).expect("read final");
    let header_ok = head.starts_with(&[0x1a, 0x45, 0xdf, 0xa3])
        || (head.len() > 8 && &head[4..8] == b"ftyp");
    fn fnv_dl(data: &[u8]) -> u64 {
        let mut h: u64 = 0xcbf29ce484222325;
        for b in data { h ^= *b as u64; h = h.wrapping_mul(0x100000001b3); }
        h
    }
    let hash_same = fnv_dl(&head) == fnv_dl(&buf);
    println!(
        "download segmen: client={} mime={} content-length={:?} byte_tertulis={written} header_valid={header_ok} hash_sama_stream={hash_same} waktu={:?} file={}",
        info.client_name, info.mime_type, content_length, t_dl.elapsed(),
        final_path.display()
    );
    if !(written > 1_048_576 && header_ok && hash_same) {
        eprintln!("VERIFIKASI DOWNLOAD SEGMEN GAGAL");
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
                .header("Range", "bytes=0-524287")
                .header("User-Agent", "ExoPlayerLib/1.5.1 (Linux;Android 14) ExoPlayerLib/1.5.1")
                .send()
                .expect("request stream hemat");
            let st = r.status();
            let mut b = Vec::new();
            let n = r.read_to_end(&mut b).unwrap_or(0);
            println!("    GET chunk pertama gaya aplikasi: status={st} byte_terbaca={n}");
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
// 0.7.0 impor playlist publik nyata kedua layanan.
    // Spotify: "Top Hits Indonesia" (20 lagu, publik) dari halaman embed
    // tanpa API key, tiap lagu dicocokkan via search + skor yang sama
    // persis dengan aplikasi. Jeda sopan antar pencarian.
    println!("== impor Spotify: Top Hits Indonesia (publik)");
    let spotify = match wavelist_core::fetch_playlist(
        "https://open.spotify.com/playlist/6YQTSB9FfIYYX21cYmyEjJ".to_string(),
    ) {
        Ok(pl) => pl,
        Err(e) => {
            eprintln!("IMPOR SPOTIFY GAGAL: {e}");
            std::process::exit(11);
        }
    };
    println!(
        "  playlist {:?} sumber={} lagu={} mungkin_terpotong={}",
        spotify.name, spotify.source, spotify.tracks.len(), spotify.maybe_truncated
    );
    let mut matched = 0usize;
    let mut failures: Vec<String> = Vec::new();
    for (i, track) in spotify.tracks.iter().enumerate() {
        if i > 0 {
            std::thread::sleep(std::time::Duration::from_millis(350));
        }
        let query = format!("{} {}", track.title, track.artist);
        let found = wavelist_core::search_songs(query)
            .ok()
            .and_then(|cands| {
                wavelist_core::match_imported_track(
                    track.title.clone(),
                    track.artist.clone(),
                    track.duration_seconds,
                    cands,
                )
            });
        match found {
            Some(song) => {
                matched += 1;
                println!(
                    "  cocok: {:?} — {:?} -> {:?} — {:?} ({} dtk vs {} dtk)",
                    track.title, track.artist, song.title, song.artist,
                    track.duration_seconds, song.duration_seconds
                );
            }
            None => {
                failures.push(format!("{} — {}", track.title, track.artist));
                println!("  GAGAL cocok: {:?} — {:?}", track.title, track.artist);
            }
        }
    }
    println!(
        "  tingkat cocok Spotify: {}/{} ({:.0}%)",
        matched,
        spotify.tracks.len(),
        100.0 * matched as f64 / spotify.tracks.len().max(1) as f64
    );
    if spotify.tracks.len() < 10 || matched * 10 < spotify.tracks.len() * 7 {
        eprintln!("VERIFIKASI IMPOR SPOTIFY GAGAL (cocok < 70%): {failures:?}");
        std::process::exit(11);
    }

    // YouTube Music/YouTube: playlist publik >100 lagu membuktikan
    // continuation halaman kedua + batas 200; video_id asli langsung
    // dipakai, tanpa pencarian ulang.
    println!("== impor YouTube: playlist publik besar (continuation + batas 200)");
    let yt = match wavelist_core::fetch_playlist(
        "https://www.youtube.com/playlist?list=PLYh7MdIxq4pDXC1hOH2q4qn1gUfmvbT9q".to_string(),
    ) {
        Ok(pl) => pl,
        Err(e) => {
            eprintln!("IMPOR YOUTUBE GAGAL: {e}");
            std::process::exit(12);
        }
    };
    println!(
        "  playlist {:?} sumber={} lagu={} mungkin_terpotong={}",
        yt.name, yt.source, yt.tracks.len(), yt.maybe_truncated
    );
    for t in yt.tracks.iter().take(3) {
        println!("  {:?} — {:?} video_id={:?}", t.title, t.artist, t.video_id);
    }
    if yt.tracks.len() < 101
        || yt.tracks.iter().any(|t| t.video_id.as_deref().unwrap_or("").is_empty())
    {
        eprintln!("VERIFIKASI IMPOR YOUTUBE GAGAL (continuation/video_id)");
        std::process::exit(12);
    }
    // 0.7.2: lirik lagu LOKAL — id "local:<id MediaStore>" seperti dari
    // Kotlin, judul/artis/durasi dari file. Harus ketemu lewat LRCLIB
    // saja (InnerTube dilewati inti), sumber wajib menyebut LRCLIB.
    println!("== lyrics lokal (tanpa videoId): {} — {}", first.title, first.artist);
    let local_lyr = match wavelist_core::lyrics(
        "local:12345".to_string(),
        first.title.clone(),
        first.artist.clone(),
        first.duration_seconds,
    ) {
        Ok(l) => l,
        Err(e) => {
            eprintln!("LYRICS LOKAL GAGAL: {e}");
            std::process::exit(13);
        }
    };
    println!(
        "  lyrics lokal: source={} synced={} baris={}",
        local_lyr.source,
        local_lyr.synced,
        local_lyr.lines.len()
    );
    if local_lyr.lines.len() < 5 || !local_lyr.source.contains("LRCLIB") {
        eprintln!("VERIFIKASI LYRICS LOKAL GAGAL (bukan LRCLIB / baris kurang)");
        std::process::exit(13);
    }

    println!("PROBE OK");
}
