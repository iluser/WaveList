//! Probe nyata Tahap 1+2 algoritma: search "teh hijau tulus"
//! (dedup versi + re-ranking, 5 teratas) lalu related lagu teratas
//! yang dikurasi curate_songs. Jalankan di mesin build:
//! cargo run --features probe --bin probe-algo -- ["query"]
use std::collections::HashMap;

fn main() {
    let query = std::env::args()
        .nth(1)
        .unwrap_or_else(|| "teh hijau tulus".to_string());
    println!("== search: {query:?}");
    let songs = match wavelist_core::search_songs(query) {
        Ok(s) => s,
        Err(e) => {
            eprintln!("SEARCH GAGAL: {e}");
            std::process::exit(1);
        }
    };
    println!("hasil sesudah dedup+rerank: {} lagu", songs.len());
    for (i, s) in songs.iter().take(5).enumerate() {
        println!(
            "  {}. {} | {} — {} | {} dtk | thumb={}",
            i + 1,
            s.video_id,
            s.title,
            s.artist,
            s.duration_seconds,
            s.thumbnail_url.as_deref().unwrap_or("-")
        );
    }
    // Antrean konteks pencarian sesudah lagu pertama dipilih:
    // sisa antrean tanpa judul sama dengan terpilih / duplikat judul.
    let queue = wavelist_core::search_queue_context(songs.clone(), 0);
    println!("antrean konteks pencarian: {} dari {} hasil", queue.len(), songs.len());
    for (i, s) in queue.iter().take(10).enumerate() {
        println!(
            "  antrean {}. [{}] {} — {}",
            i + 1,
            wavelist_core::song_title_key(s.clone()),
            s.title,
            s.artist
        );
    }
    let queue_keys: Vec<String> = queue
        .iter()
        .skip(1)
        .map(|s| wavelist_core::song_title_key(s.clone()))
        .collect();
    let mut uniq = queue_keys.clone();
    uniq.sort();
    uniq.dedup();
    println!(
        "sisa antrean tanpa duplikat kunci judul: {}",
        queue_keys.len() == uniq.len()
            && queue.first().map(|s| wavelist_core::song_title_key(s.clone()))
                .map(|k| !queue_keys.contains(&k))
                .unwrap_or(true)
    );
    let Some(seed) = songs.first() else {
        eprintln!("search kosong, related dilewati");
        return;
    };
    println!("== related: {} ({})", seed.video_id, seed.title);
    let related = match wavelist_core::related_songs(seed.video_id.clone()) {
        Ok(r) => r,
        Err(e) => {
            eprintln!("RELATED GAGAL: {e}");
            std::process::exit(2);
        }
    };
    println!("related mentah: {} lagu", related.len());
    let curated = wavelist_core::curate_songs(
        related,
        vec![seed.video_id.clone()],
        vec![seed.clone()],
        vec![],
        vec![],
        20,
    );
    println!("sesudah curate (limit 20): {} lagu", curated.len());
    let mut per_artist: HashMap<&str, usize> = HashMap::new();
    for (i, s) in curated.iter().enumerate() {
        *per_artist.entry(s.artist.as_str()).or_default() += 1;
        if i < 10 {
            println!(
                "  {}. [{}] {} — {} | {} dtk",
                i + 1,
                wavelist_core::song_title_key(s.clone()),
                s.title,
                s.artist,
                s.duration_seconds
            );
        }
    }
    let mut counts: Vec<_> = per_artist.iter().collect();
    counts.sort_by(|a, b| b.1.cmp(a.1));
    println!(
        "artis terbanyak: {}",
        counts
            .iter()
            .take(5)
            .map(|(a, n)| format!("{a} x{n}"))
            .collect::<Vec<_>>()
            .join(", ")
    );
    let spacing_ok = curated
        .windows(3)
        .all(|w| w[0].artist != w[1].artist && w[0].artist != w[2].artist && w[1].artist != w[2].artist);
    println!("spacing artis >=3 di seluruh hasil: {spacing_ok}");
    let curated_keys: Vec<String> = curated
        .iter()
        .map(|s| wavelist_core::song_title_key(s.clone()))
        .collect();
    let mut uniq = curated_keys.clone();
    uniq.sort();
    uniq.dedup();
    println!(
        "related terkurasi tanpa duplikat kunci judul: {}",
        curated_keys.len() == uniq.len()
    );
    println!(
        "related terkurasi tanpa judul pemicu: {}",
        !curated_keys.contains(&wavelist_core::song_title_key(seed.clone()))
    );
    println!(
        "romanize contoh: {:?} -> {:?}",
        "사랑해",
        wavelist_core::romanize_line("사랑해".to_string())
    );

    // Resolve tujuan unduhan (hedged, hanya klien file-penuh).
    let t = std::time::Instant::now();
    match wavelist_core::resolve_stream_purpose(
        seed.video_id.clone(),
        String::new(),
        wavelist_core::AudioQuality::High,
        wavelist_core::ResolvePurpose::Download,
    ) {
        Ok(info) => println!(
            "resolve download: client={} itag={} bitrate={} dalam {:?}",
            info.client_name, info.itag, info.bitrate, t.elapsed()
        ),
        Err(e) => println!("resolve download GAGAL: {e}"),
    }

    // Terjemahan chunk nyata 2 baris (kesejajaran baris dijaga).
    let t = std::time::Instant::now();
    match wavelist_core::translate_chunk(
        "I love you\nforever and always".to_string(),
        "id".to_string(),
    ) {
        Ok(out) => println!("translate_chunk ({:?}): {:?}", t.elapsed(), out),
        Err(e) => println!("translate_chunk GAGAL ({:?}): {e}", t.elapsed()),
    }
}
