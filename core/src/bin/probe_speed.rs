//! Ukur kecepatan unduh: 1 koneksi vs chunk Range vs segmen paralel.
//! cargo run --release --features probe --bin probe-speed -- "beautiful as you zach hood"
use std::io::Read;
use std::time::Instant;

fn client() -> reqwest::blocking::Client {
    reqwest::blocking::Client::builder()
        .timeout(std::time::Duration::from_secs(180))
        .build()
        .expect("client")
}

fn fetch_range(url: &str, ua: &str, range: Option<(u64, u64)>) -> (u64, f64, u16) {
    let c = client();
    let mut req = c.get(url).header("User-Agent", ua);
    if let Some((a, b)) = range {
        req = req.header("Range", format!("bytes={a}-{b}"));
    }
    let t = Instant::now();
    let mut resp = req.send().expect("send");
    let status = resp.status().as_u16();
    let mut buf = [0u8; 128 * 1024];
    let mut got: u64 = 0;
    loop {
        let n = resp.read(&mut buf).expect("read");
        if n == 0 { break; }
        got += n as u64;
    }
    (got, t.elapsed().as_secs_f64(), status)
}

fn report(label: &str, bytes: u64, secs: f64) {
    println!(
        "  {label}: {bytes} byte {secs:.2} dtk = {:.2} MB/s ({:.0} KB/s)",
        bytes as f64 / secs / 1e6,
        bytes as f64 / secs / 1e3
    );
}

fn total_of(url: &str, ua: &str) -> u64 {
    let resp = client().get(url).header("User-Agent", ua)
        .header("Range", "bytes=0-0").send().expect("range 0-0");
    resp.headers().get(reqwest::header::CONTENT_RANGE)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.rsplit('/').next().and_then(|t| t.parse().ok()))
        .expect("total content-range")
}

fn main() {
    let query = std::env::args().nth(1).unwrap_or_else(|| "beautiful as you zach hood".into());
    let songs = wavelist_core::search_songs(query).expect("search");
    let song = &songs[0];
    println!("lagu: {} — {} ({}) {} dtk", song.title, song.artist, song.video_id, song.duration_seconds);

    let info = wavelist_core::resolve_stream_quality(
        song.video_id.clone(), wavelist_core::AudioQuality::High).expect("resolve high");
    let keys: Vec<&str> = info.url.split('?').nth(1).unwrap_or("")
        .split('&').filter_map(|p| p.split('=').next()).collect();
    println!("Tinggi: client={} itag={} bitrate={} url-params={keys:?}",
        info.client_name, info.itag, info.bitrate);
    let total = total_of(&info.url, &info.user_agent);
    println!("  total {total} byte ({:.2} MB)", total as f64 / 1e6);

    let (got, secs, st) = fetch_range(&info.url, &info.user_agent, None);
    // no assert
    report(&format!("1 koneksi penuh status={st}"), got, secs);

    // Chunk Range berurutan 512KB, satu koneksi bergantian.
    let t = Instant::now();
    let mut got = 0u64;
    let chunk = 512 * 1024u64;
    let mut a = 0u64;
    while a < total {
        let b = (a + chunk - 1).min(total - 1);
        let (g, _s, st) = fetch_range(&info.url, &info.user_agent, Some((a, b)));
        // no assert
        got += g;
        a = b + 1;
    }
    // no assert
    report("chunk 512KB berurutan", got, t.elapsed().as_secs_f64());

    for segs in [4u64, 8] {
        let t = Instant::now();
        let mut handles = Vec::new();
        for i in 0..segs {
            let a = total * i / segs;
            let b = if i + 1 == segs { total - 1 } else { total * (i + 1) / segs - 1 };
            let (url, ua) = (info.url.clone(), info.user_agent.clone());
            handles.push(std::thread::spawn(move || fetch_range(&url, &ua, Some((a, b)))));
        }
        let mut got = 0u64;
        for h in handles {
            let (g, _s, st) = h.join().expect("thread");
            // no assert
            got += g;
        }
        // no assert
        report(&format!("paralel {segs} segmen"), got, t.elapsed().as_secs_f64());
    }

    for (label, q) in [
        ("Hemat", wavelist_core::AudioQuality::Saver),
        ("Sangat hemat", wavelist_core::AudioQuality::UltraSaver),
    ] {
        let qi = wavelist_core::resolve_stream_quality(song.video_id.clone(), q).expect("resolve");
        let qt = total_of(&qi.url, &qi.user_agent);
        println!("{label}: itag={} bitrate={} total {qt} byte ({:.2} MB)",
            qi.itag, qi.bitrate, qt as f64 / 1e6);
        let (got, secs, st) = fetch_range(&qi.url, &qi.user_agent, None);
        // no assert
        report(&format!("{label} 1 koneksi status={st}"), got, secs);
    }
    println!("SPEED PROBE OK");
}
