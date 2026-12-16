//! Inti Rust WaveList.
//! Tahap 1: klien InnerTube YouTube Music anonim (search + resolve stream),
//! Tahap 2: + lagu terkait (radio RDAMVM endpoint next, anonim),
//! Tahap 5: + pilihan kualitas stream (hemat kuota) di resolve,
//! cache URL stream di memori. Tanpa login, tanpa DRM, tanpa token akun.
//! Pola klien mengikuti pendekatan publik ekosistem InnerTube
//! (WEB_REMIX untuk search; player VISIONOS utama, ANDROID_VR/IOS cadangan),
//! implementasi sendiri.
//!
//! Temuan fix1 (16 Des 2026, eksperimen terkendali di wkmserver): URL stream
//! ANDROID_VR/IOS hanya melayani 1 MiB pertama — Range terbuka (gaya
//! ExoPlayer "bytes=0-") dan range apa pun yang melewati 1 MiB dibalas 403,
//! dengan User-Agent apa pun. URL VISIONOS melayani file penuh + seek.
//! Itulah sebabnya Tahap 1 gagal putar di HP Bos walau probe Range 64 KB
//! lolos. Detail tabel bukti ada di README.

use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

use serde_json::{json, Value};

uniffi::setup_scaffolding!();

// ---------------------------------------------------------------------------
// Tipe yang diekspor ke Kotlin
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, uniffi::Record)]
pub struct Song {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub duration_seconds: u32,
    pub thumbnail_url: Option<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct StreamInfo {
    pub url: String,
    pub itag: i32,
    pub mime_type: String,
    pub bitrate: i64,
    pub expires_in_seconds: Option<i64>,
    /// Klien InnerTube asal URL ini (mis. "VISIONOS"). Kotlin memakainya
    /// untuk retry klien cadangan saat player kena HTTP 403.
    pub client_name: String,
    /// User-Agent klien asal; dipasang Kotlin di DataSource ExoPlayer.
    pub user_agent: String,
}

/// Kualitas stream (mode hemat kuota). Target bitrate pendekatan:
/// High = format audio terbaik yang tersedia (~160 kbps Opus),
/// Saver ~70 kbps, UltraSaver ~48 kbps. Inti memilih format ber-URL
/// langsung terdekat di bawah/di sekitar target dari yang tersedia.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum AudioQuality {
    High,
    Saver,
    UltraSaver,
}

impl AudioQuality {
    fn target_bitrate(self) -> Option<i64> {
        match self {
            AudioQuality::High => None,
            AudioQuality::Saver => Some(70_000),
            AudioQuality::UltraSaver => Some(48_000),
        }
    }
    fn cache_tag(self) -> &'static str {
        match self {
            AudioQuality::High => "high",
            AudioQuality::Saver => "saver",
            AudioQuality::UltraSaver => "ultra",
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LyricLine {
    /// Milidetik dari awal lagu; -1 untuk lirik polos tanpa timestamp.
    pub start_ms: i64,
    pub text: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Lyrics {
    pub lines: Vec<LyricLine>,
    pub synced: bool,
    /// Sumber apa adanya, mis. "LRCLIB" atau "YouTube Music (Musixmatch)".
    pub source: String,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    #[error("jaringan: {0}")]
    Network(String),
    #[error("HTTP: {0}")]
    Http(String),
    #[error("respons tidak terbaca: {0}")]
    Parse(String),
    /// YouTube menolak anonim (mis. LOGIN_REQUIRED / cek bot).
    #[error("ditolak YouTube: {0}")]
    Blocked(String),
    #[error("stream tidak tersedia: {0}")]
    NoStream(String),
}

type CoreResult<T> = Result<T, CoreError>;

// ---------------------------------------------------------------------------
// HTTP + sesi anonim (visitorData)
// ---------------------------------------------------------------------------

const SEARCH_URL: &str = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false";
const PLAYER_URL: &str = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false";
const NEXT_URL: &str = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false";
const BROWSE_URL: &str = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false";
// Filter "Lagu" pada pencarian YouTube Music (parameter publik InnerTube).
const SONGS_PARAMS: &str = "EgWKAQIIAWoKEAoQAxAEEAkQBQ==";

fn http() -> &'static reqwest::blocking::Client {
    static CLIENT: OnceLock<reqwest::blocking::Client> = OnceLock::new();
    CLIENT.get_or_init(|| {
        reqwest::blocking::Client::builder()
            .timeout(Duration::from_secs(25))
            .connect_timeout(Duration::from_secs(10))
            .pool_max_idle_per_host(4)
            .build()
            .expect("client HTTP gagal dibuat")
    })
}

fn visitor_data() -> &'static Mutex<Option<String>> {
    static VD: OnceLock<Mutex<Option<String>>> = OnceLock::new();
    VD.get_or_init(|| Mutex::new(None))
}

fn remember_visitor(resp: &Value) {
    if let Some(vd) = resp
        .pointer("/responseContext/visitorData")
        .and_then(|v| v.as_str())
    {
        if let Ok(mut slot) = visitor_data().lock() {
            *slot = Some(vd.to_string());
        }
    }
}

fn current_visitor() -> Option<String> {
    visitor_data().lock().ok().and_then(|s| s.clone())
}

struct ClientProfile {
    name: &'static str,
    version: &'static str,
    client_id: &'static str,
    user_agent: &'static str,
}

const WEB_REMIX: ClientProfile = ClientProfile {
    name: "WEB_REMIX",
    version: "1.20241202.01.00",
    client_id: "67",
    user_agent: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
};

const ANDROID_VR: ClientProfile = ClientProfile {
    name: "ANDROID_VR",
    version: "1.65.10",
    client_id: "28",
    user_agent: "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
};

/// Klien utama player sejak fix1: URL-nya melayani file penuh (terbukti
/// eksperimen 16 Des 2026), tidak seperti ANDROID_VR/IOS yang berhenti
/// di 1 MiB pertama.
const VISIONOS: ClientProfile = ClientProfile {
    name: "VISIONOS",
    version: "1.02",
    client_id: "101",
    user_agent: "com.google.visionos.youtube/1.02 (Apple Vision Pro; U; CPU visionOS 2_2 like Mac OS X;)",
};

const IOS: ClientProfile = ClientProfile {
    name: "IOS",
    version: "20.03.02",
    client_id: "5",
    user_agent: "com.google.ios.youtube/20.03.02 (iPhone16,2; U; CPU iOS 18_2_1 like Mac OS X;)",
};

fn client_json(p: &ClientProfile) -> Value {
    let mut c = json!({
        "clientName": p.name,
        "clientVersion": p.version,
        "hl": "id",
        "gl": "ID",
        "utcOffsetMinutes": 540,
    });
    match p.name {
        "ANDROID_VR" => {
            c["deviceMake"] = json!("Oculus");
            c["deviceModel"] = json!("Quest 3");
            c["osName"] = json!("Android");
            c["osVersion"] = json!("12L");
            c["androidSdkVersion"] = json!(32);
        }
        "IOS" => {
            c["deviceMake"] = json!("Apple");
            c["deviceModel"] = json!("iPhone16,2");
            c["osName"] = json!("iPhone");
            c["osVersion"] = json!("18.2.1.22C161");
        }
        _ => {}
    }
    if let Some(vd) = current_visitor() {
        c["visitorData"] = json!(vd);
    }
    c
}

fn post_innertube(url: &str, p: &ClientProfile, mut body: Value) -> CoreResult<Value> {
    body["context"] = json!({ "client": client_json(p) });
    let mut req = http()
        .post(url)
        .header("Content-Type", "application/json")
        .header("User-Agent", p.user_agent)
        .header("X-Goog-Api-Format-Version", "1")
        .header("X-YouTube-Client-Name", p.client_id)
        .header("X-YouTube-Client-Version", p.version)
        .header("Origin", "https://music.youtube.com")
        .header("Referer", "https://music.youtube.com/");
    if let Some(vd) = current_visitor() {
        req = req.header("X-Goog-Visitor-Id", vd);
    }
    let resp = req
        .json(&body)
        .send()
        .map_err(|e| CoreError::Network(e.to_string()))?;
    let status = resp.status();
    let text = resp
        .text()
        .map_err(|e| CoreError::Network(e.to_string()))?;
    let value: Value = serde_json::from_str(&text).map_err(|_| {
        CoreError::Http(format!(
            "status {status}, badan bukan JSON: {}",
            text.chars().take(160).collect::<String>()
        ))
    })?;
    remember_visitor(&value);
    if !status.is_success() {
        let msg = value
            .pointer("/error/message")
            .and_then(|v| v.as_str())
            .unwrap_or("tanpa pesan");
        return Err(CoreError::Http(format!("status {status}: {msg}")));
    }
    Ok(value)
}

/// Pastikan sesi anonim punya visitorData (diperlukan player agar tidak
/// langsung kena cek bot di banyak jaringan). Diambil dari respons search
/// ringan; hasil search pengguna juga mengisinya.
fn ensure_visitor() -> CoreResult<()> {
    if current_visitor().is_some() {
        return Ok(());
    }
    let _ = post_innertube(
        SEARCH_URL,
        &WEB_REMIX,
        json!({ "query": "musik", "params": SONGS_PARAMS }),
    )?;
    Ok(())
}

// ---------------------------------------------------------------------------
// Search
// ---------------------------------------------------------------------------

fn runs_text(col: &Value) -> String {
    col.pointer("/musicResponsiveListItemFlexColumnRenderer/text/runs")
        .and_then(|r| r.as_array())
        .map(|runs| {
            runs.iter()
                .filter_map(|r| r.get("text").and_then(|t| t.as_str()))
                .collect::<String>()
        })
        .unwrap_or_default()
}

/// "3:17" / "3.17" (format Indonesia) / "1:02:03" -> detik.
fn parse_duration(s: &str) -> Option<u32> {
    let s = s.trim();
    let parts: Vec<&str> = if s.contains(':') {
        s.split(':').collect()
    } else {
        s.split('.').collect()
    };
    if parts.len() < 2 || parts.len() > 3 {
        return None;
    }
    let mut total: u32 = 0;
    for (i, part) in parts.iter().enumerate() {
        if part.is_empty() || !part.chars().all(|c| c.is_ascii_digit()) {
            return None;
        }
        if i > 0 && part.len() != 2 {
            return None;
        }
        total = total * 60 + part.parse::<u32>().ok()?;
    }
    Some(total)
}

fn parse_song_item(item: &Value) -> Option<Song> {
    let video_id = item
        .pointer("/playlistItemData/videoId")
        .and_then(|v| v.as_str())?
        .to_string();
    let cols = item.get("flexColumns")?.as_array()?;
    let title = runs_text(cols.first()?);
    if title.is_empty() {
        return None;
    }
    let meta = cols.get(1).map(runs_text).unwrap_or_default();
    // "Artis • Album • 3.17" — pemisah bisa • atau · tergantung locale.
    let segs: Vec<&str> = meta
        .split(['•', '·'])
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
        .collect();
    let mut artist = String::new();
    let mut album = None;
    let mut duration = 0u32;
    for seg in &segs {
        if let Some(d) = parse_duration(seg) {
            duration = d;
        } else if artist.is_empty() {
            artist = seg.to_string();
        } else if album.is_none() {
            album = Some(seg.to_string());
        }
    }
    // Durasi kadang di fixedColumns.
    if duration == 0 {
        if let Some(fixed) = item.get("fixedColumns").and_then(|v| v.as_array()) {
            for col in fixed {
                let t = col
                    .pointer("/musicResponsiveListItemFixedColumnRenderer/text/runs/0/text")
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                if let Some(d) = parse_duration(t) {
                    duration = d;
                }
            }
        }
    }
    let thumbnail_url = item
        .pointer("/thumbnail/musicThumbnailRenderer/thumbnail/thumbnails")
        .and_then(|v| v.as_array())
        .and_then(|arr| {
            arr.iter()
                .max_by_key(|t| t.get("width").and_then(|w| w.as_u64()).unwrap_or(0))
        })
        .and_then(|t| t.get("url"))
        .and_then(|u| u.as_str())
        .map(|u| u.to_string());
    Some(Song {
        video_id,
        title,
        artist,
        album,
        duration_seconds: duration,
        thumbnail_url,
    })
}

fn collect_songs(value: &Value, out: &mut Vec<Song>) {
    match value {
        Value::Object(map) => {
            if let Some(item) = map.get("musicResponsiveListItemRenderer") {
                if let Some(song) = parse_song_item(item) {
                    if !out.iter().any(|s| s.video_id == song.video_id) {
                        out.push(song);
                    }
                }
            }
            for v in map.values() {
                collect_songs(v, out);
            }
        }
        Value::Array(arr) => {
            for v in arr {
                collect_songs(v, out);
            }
        }
        _ => {}
    }
}

fn search_impl(query: &str) -> CoreResult<Vec<Song>> {
    let resp = post_innertube(
        SEARCH_URL,
        &WEB_REMIX,
        json!({ "query": query, "params": SONGS_PARAMS }),
    )?;
    let mut songs = Vec::new();
    collect_songs(&resp, &mut songs);
    if songs.is_empty() {
        return Err(CoreError::Parse(
            "tidak ada lagu terbaca dari respons search".to_string(),
        ));
    }
    Ok(songs)
}


// ---------------------------------------------------------------------------
// Lagu terkait (radio)
// ---------------------------------------------------------------------------

fn runs_of(value: &Value) -> String {
    value
        .get("runs")
        .and_then(|r| r.as_array())
        .map(|runs| {
            runs.iter()
                .filter_map(|r| r.get("text").and_then(|t| t.as_str()))
                .collect::<String>()
        })
        .unwrap_or_default()
}

/// Satu baris panel antrean radio (playlistPanelVideoRenderer).
/// Byline berbentuk "Artis • Album • 2019"; segmen tahun bukan album.
fn parse_panel_video(item: &Value) -> Option<Song> {
    let video_id = item.get("videoId")?.as_str()?.to_string();
    let title = runs_of(item.get("title")?);
    if title.is_empty() {
        return None;
    }
    let byline = item
        .get("longBylineText")
        .map(runs_of)
        .unwrap_or_default();
    let segs: Vec<&str> = byline
        .split(['•', '·'])
        .map(|x| x.trim())
        .filter(|x| !x.is_empty())
        .collect();
    let artist = segs.first().copied().unwrap_or_default().to_string();
    let album = segs.get(1).and_then(|seg| {
        // "2019" / "2024" adalah tahun, bukan nama album.
        if seg.len() == 4 && seg.chars().all(|c| c.is_ascii_digit()) {
            None
        } else {
            Some(seg.to_string())
        }
    });
    let duration_seconds = item
        .get("lengthText")
        .map(runs_of)
        .and_then(|t| parse_duration(&t))
        .unwrap_or(0);
    let thumbnail_url = item
        .pointer("/thumbnail/thumbnails")
        .and_then(|v| v.as_array())
        .and_then(|arr| {
            arr.iter()
                .max_by_key(|t| t.get("width").and_then(|w| w.as_u64()).unwrap_or(0))
        })
        .and_then(|t| t.get("url"))
        .and_then(|u| u.as_str())
        .map(|u| u.to_string());
    Some(Song {
        video_id,
        title,
        artist,
        album,
        duration_seconds,
        thumbnail_url,
    })
}

fn collect_panel_songs(value: &Value, seed_id: &str, out: &mut Vec<Song>) {
    match value {
        Value::Object(map) => {
            if let Some(item) = map.get("playlistPanelVideoRenderer") {
                if let Some(song) = parse_panel_video(item) {
                    // Lagu pemicu sendiri ada di baris pertama panel;
                    // buang dia dan duplikat lain.
                    if song.video_id != seed_id
                        && !out.iter().any(|s| s.video_id == song.video_id)
                    {
                        out.push(song);
                    }
                }
            }
            for v in map.values() {
                collect_panel_songs(v, seed_id, out);
            }
        }
        Value::Array(arr) => {
            for v in arr {
                collect_panel_songs(v, seed_id, out);
            }
        }
        _ => {}
    }
}

/// Radio lagu terkait ala YouTube Music: endpoint next dengan playlist
/// automix RDAMVM<videoId>, sesi anonim yang sama dengan search.
/// Terbukti hidup di wkmserver 16 Des 2026 (Evaluasi — Hindia -> 50 lagu).
fn related_impl(video_id: &str) -> CoreResult<Vec<Song>> {
    ensure_visitor()?;
    let resp = post_innertube(
        NEXT_URL,
        &WEB_REMIX,
        json!({
            "videoId": video_id,
            "playlistId": format!("RDAMVM{video_id}"),
            "isAudioOnly": true,
            "enablePersistentPlaylistPanel": true,
            "tunerSettingValue": "AUTOMIX_SETTING_NORMAL",
        }),
    )?;
    let mut songs = Vec::new();
    collect_panel_songs(&resp, video_id, &mut songs);
    songs.truncate(50);
    if songs.is_empty() {
        return Err(CoreError::Parse(
            "tidak ada lagu terkait terbaca dari respons next/radio".to_string(),
        ));
    }
    Ok(songs)
}

// ---------------------------------------------------------------------------
// Lirik (Tahap 4)
// ---------------------------------------------------------------------------
//
// Temuan eksperimen 16 Des 2026 (wkmserver, Evaluasi — Hindia): tab Lirik
// InnerTube (next -> browse MPLYt...) tersedia anonim, tetapi isinya lirik
// POLOS dari Musixmatch, tanpa timestamp. Lirik sinkron karena itu diambil
// dari LRCLIB (API publik, syncedLyrics format LRC, dicocokkan
// judul/artis/durasi); InnerTube menjadi cadangan lirik polos, lalu lirik
// polos LRCLIB. Tidak ada lirik yang dikarang: kosong = error yang jelas.

/// "[01:23.45] teks" / "[01:23] teks" (boleh banyak tag) -> baris sinkron.
/// Baris metadata ([ar:...], [ti:...]) dan baris tanpa teks dilewati.
fn parse_lrc(text: &str) -> Vec<LyricLine> {
    let mut out: Vec<LyricLine> = Vec::new();
    for raw in text.lines() {
        let mut rest = raw.trim();
        let mut stamps: Vec<i64> = Vec::new();
        while rest.starts_with('[') {
            let Some(close) = rest.find(']') else { break };
            let tag = &rest[1..close];
            let mut parts = tag.splitn(2, ':');
            let (Some(min), Some(sec)) = (parts.next(), parts.next()) else { break };
            let Ok(min): Result<i64, _> = min.trim().parse() else { break };
            let Ok(sec): Result<f64, _> = sec.trim().parse() else { break };
            if !(0.0..60.0).contains(&sec) {
                break;
            }
            stamps.push(min * 60_000 + (sec * 1000.0).round() as i64);
            rest = rest[close + 1..].trim_start();
        }
        if stamps.is_empty() || rest.is_empty() {
            continue;
        }
        for start_ms in stamps {
            out.push(LyricLine { start_ms, text: rest.to_string() });
        }
    }
    out.sort_by_key(|l| l.start_ms);
    out.dedup_by(|a, b| a.start_ms == b.start_ms && a.text == b.text);
    out
}

fn plain_lines(text: &str) -> Vec<LyricLine> {
    text.lines()
        .map(|l| l.trim_end())
        .filter(|l| !l.trim().is_empty())
        .map(|l| LyricLine { start_ms: -1, text: l.to_string() })
        .collect()
}

fn normalize(s: &str) -> String {
    s.to_lowercase()
        .chars()
        .filter(|c| c.is_alphanumeric() || c.is_whitespace())
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn lrclib_get(path_and_query: &str) -> CoreResult<Option<Value>> {
    let url = format!("https://lrclib.net/api/{path_and_query}");
    let resp = http()
        .get(&url)
        .header(
            "User-Agent",
            "WaveList/0.5.0 (https://github.com/iluser/WaveList)",
        )
        .send()
        .map_err(|e| CoreError::Network(e.to_string()))?;
    if resp.status().as_u16() == 404 {
        return Ok(None);
    }
    if !resp.status().is_success() {
        return Err(CoreError::Http(format!("LRCLIB status {}", resp.status())));
    }
    let value: Value = resp
        .json()
        .map_err(|e| CoreError::Parse(format!("LRCLIB: {e}")))?;
    Ok(Some(value))
}

fn urlencode(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}

/// Kandidat LRCLIB terbaik: sinkron diutamakan, lalu durasi terdekat
/// (toleransi 5 detik bila durasi lagu diketahui), judul/artis cocok.
fn pick_lrclib(candidates: &[Value], title: &str, artist: &str, duration: u32) -> Option<Value> {
    let want_title = normalize(title);
    let want_artist = normalize(artist);
    let mut best: Option<(i64, &Value)> = None;
    for c in candidates {
        if c.get("instrumental").and_then(|v| v.as_bool()) == Some(true) {
            continue;
        }
        let synced = c
            .get("syncedLyrics")
            .and_then(|v| v.as_str())
            .map(|s| !s.trim().is_empty())
            .unwrap_or(false);
        let plain = c
            .get("plainLyrics")
            .and_then(|v| v.as_str())
            .map(|s| !s.trim().is_empty())
            .unwrap_or(false);
        if !synced && !plain {
            continue;
        }
        let cand_title = normalize(c.get("trackName").and_then(|v| v.as_str()).unwrap_or(""));
        let cand_artist = normalize(c.get("artistName").and_then(|v| v.as_str()).unwrap_or(""));
        if cand_title != want_title
            && !cand_title.contains(&want_title)
            && !want_title.contains(&cand_title)
        {
            continue;
        }
        if !want_artist.is_empty()
            && cand_artist != want_artist
            && !cand_artist.contains(&want_artist)
            && !want_artist.contains(&cand_artist)
        {
            continue;
        }
        let cand_dur = c.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0);
        let diff = if duration > 0 && cand_dur > 0.0 {
            (cand_dur - duration as f64).abs()
        } else {
            30.0
        };
        if duration > 0 && cand_dur > 0.0 && diff > 5.0 {
            continue;
        }
        // Skor rendah = lebih baik: sinkron jauh lebih penting dari durasi.
        let score = (if synced { 0 } else { 10_000 }) + (diff * 10.0) as i64;
        if best.map(|(s, _)| score < s).unwrap_or(true) {
            best = Some((score, c));
        }
    }
    best.map(|(_, c)| c.clone())
}

fn lrclib_lyrics(title: &str, artist: &str, duration: u32) -> CoreResult<Option<Lyrics>> {
    if title.trim().is_empty() {
        return Ok(None);
    }
    let mut candidates: Vec<Value> = Vec::new();
    // /api/get dengan durasi adalah pencocokan paling presisi.
    let mut q = format!(
        "get?artist_name={}&track_name={}",
        urlencode(artist),
        urlencode(title)
    );
    if duration > 0 {
        q.push_str(&format!("&duration={duration}"));
    }
    if let Some(one) = lrclib_get(&q)? {
        candidates.push(one);
    }
    let picked = pick_lrclib(&candidates, title, artist, duration);
    let picked = match picked {
        Some(p)
            if p.get("syncedLyrics")
                .and_then(|v| v.as_str())
                .map(|s| !s.trim().is_empty())
                .unwrap_or(false) =>
        {
            Some(p)
        }
        _ => {
            // Belum sinkron / belum ketemu: cari kandidat lain.
            let q = format!(
                "search?artist_name={}&track_name={}",
                urlencode(artist),
                urlencode(title)
            );
            if let Some(Value::Array(arr)) = lrclib_get(&q)? {
                candidates.extend(arr);
            }
            pick_lrclib(&candidates, title, artist, duration).or(picked)
        }
    };
    let Some(picked) = picked else { return Ok(None) };
    if let Some(synced) = picked.get("syncedLyrics").and_then(|v| v.as_str()) {
        let lines = parse_lrc(synced);
        if lines.len() >= 2 {
            return Ok(Some(Lyrics {
                lines,
                synced: true,
                source: "LRCLIB".to_string(),
            }));
        }
    }
    if let Some(plain) = picked.get("plainLyrics").and_then(|v| v.as_str()) {
        let lines = plain_lines(plain);
        if !lines.is_empty() {
            return Ok(Some(Lyrics {
                lines,
                synced: false,
                source: "LRCLIB".to_string(),
            }));
        }
    }
    Ok(None)
}

fn find_lyrics_browse_id(value: &Value) -> Option<String> {
    match value {
        Value::Object(map) => {
            if let Some(tab) = map.get("tabRenderer") {
                let title = tab.get("title").and_then(|v| v.as_str()).unwrap_or("");
                if title.eq_ignore_ascii_case("lirik") || title.eq_ignore_ascii_case("lyrics") {
                    if let Some(id) = tab
                        .pointer("/endpoint/browseEndpoint/browseId")
                        .and_then(|v| v.as_str())
                    {
                        return Some(id.to_string());
                    }
                }
            }
            map.values().find_map(find_lyrics_browse_id)
        }
        Value::Array(arr) => arr.iter().find_map(find_lyrics_browse_id),
        _ => None,
    }
}

fn find_description_shelf(value: &Value) -> Option<(String, Option<String>)> {
    match value {
        Value::Object(map) => {
            if let Some(shelf) = map.get("musicDescriptionShelfRenderer") {
                let text = shelf
                    .get("description")
                    .map(runs_of)
                    .unwrap_or_default();
                if !text.trim().is_empty() {
                    let footer = shelf.get("footer").map(runs_of);
                    return Some((text, footer));
                }
            }
            map.values().find_map(find_description_shelf)
        }
        Value::Array(arr) => arr.iter().find_map(find_description_shelf),
        _ => None,
    }
}

/// Lirik polos YouTube Music: next -> tab Lirik -> browse (anonim).
fn innertube_lyrics(video_id: &str) -> CoreResult<Option<Lyrics>> {
    ensure_visitor()?;
    let next = post_innertube(
        NEXT_URL,
        &WEB_REMIX,
        json!({ "videoId": video_id, "isAudioOnly": true }),
    )?;
    let Some(browse_id) = find_lyrics_browse_id(&next) else {
        return Ok(None);
    };
    let resp = post_innertube(BROWSE_URL, &WEB_REMIX, json!({ "browseId": browse_id }))?;
    let Some((text, footer)) = find_description_shelf(&resp) else {
        return Ok(None);
    };
    let lines = plain_lines(&text);
    if lines.is_empty() {
        return Ok(None);
    }
    let source = match footer {
        Some(f) if !f.trim().is_empty() => format!("YouTube Music ({})", f.trim()),
        _ => "YouTube Music".to_string(),
    };
    Ok(Some(Lyrics { lines, synced: false, source }))
}

fn lyrics_impl(
    video_id: &str,
    title: &str,
    artist: &str,
    duration_seconds: u32,
) -> CoreResult<Lyrics> {
    // Sinkron dulu (LRCLIB): InnerTube anonim hanya memberi lirik polos.
    let mut errors: Vec<String> = Vec::new();
    match lrclib_lyrics(title, artist, duration_seconds) {
        Ok(Some(l)) if l.synced => return Ok(l),
        Ok(plain) => {
            // Simpan lirik polos LRCLIB sebagai cadangan terakhir,
            // utamakan polos resmi YouTube Music bila ada.
            match innertube_lyrics(video_id) {
                Ok(Some(l)) => return Ok(l),
                Ok(None) => {
                    if let Some(l) = plain {
                        return Ok(l);
                    }
                }
                Err(e) => {
                    errors.push(e.to_string());
                    if let Some(l) = plain {
                        return Ok(l);
                    }
                }
            }
        }
        Err(e) => {
            errors.push(e.to_string());
            match innertube_lyrics(video_id) {
                Ok(Some(l)) => return Ok(l),
                Ok(None) => {}
                Err(e2) => errors.push(e2.to_string()),
            }
        }
    }
    Err(CoreError::Parse(format!(
        "lirik tidak tersedia untuk lagu ini{}",
        if errors.is_empty() {
            String::new()
        } else {
            format!(" ({})", errors.join("; "))
        }
    )))
}

// ---------------------------------------------------------------------------
// Resolve stream
// ---------------------------------------------------------------------------

struct CachedStream {
    info: StreamInfo,
    valid_until: Instant,
}

fn stream_cache() -> &'static Mutex<HashMap<String, CachedStream>> {
    static CACHE: OnceLock<Mutex<HashMap<String, CachedStream>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn pick_audio(resp: &Value, profile: &ClientProfile, quality: AudioQuality) -> Option<StreamInfo> {
    let formats = resp
        .pointer("/streamingData/adaptiveFormats")?
        .as_array()?;
    let expires = resp
        .pointer("/streamingData/expiresInSeconds")
        .and_then(|v| v.as_str())
        .and_then(|s| s.parse::<i64>().ok())
        .or_else(|| {
            resp.pointer("/streamingData/expiresInSeconds")
                .and_then(|v| v.as_i64())
        });
    let bitrate_of = |f: &Value| f.get("bitrate").and_then(|b| b.as_i64()).unwrap_or(0);
    let candidates: Vec<&Value> = formats
        .iter()
        .filter(|f| {
            f.get("mimeType")
                .and_then(|m| m.as_str())
                .map(|m| m.starts_with("audio/"))
                .unwrap_or(false)
        })
        // Hanya URL langsung; format signatureCipher tidak disentuh.
        .filter(|f| f.get("url").and_then(|u| u.as_str()).is_some())
        .collect();
    let chosen = match quality.target_bitrate() {
        // Tinggi: perilaku lama, bitrate terbesar.
        None => candidates.iter().max_by_key(|f| bitrate_of(f)).copied(),
        Some(target) => {
            // Format terdekat di sekitar target: yang terbesar tapi tidak
            // melewati target +25% (mis. Saver 70k menerima itag 250 ~70k,
            // menolak 140 ~128k). Bila semua di atas itu (klien hanya
            // memberi format besar), ambil yang terkecil yang ada —
            // tetap yang paling hemat dari pilihan yang tersedia.
            let cap = target * 5 / 4;
            candidates
                .iter()
                .filter(|f| bitrate_of(f) <= cap)
                .max_by_key(|f| bitrate_of(f))
                .or_else(|| candidates.iter().min_by_key(|f| bitrate_of(f)))
                .copied()
        }
    };
    chosen.map(|f| StreamInfo {
            url: f["url"].as_str().unwrap_or_default().to_string(),
            itag: f.get("itag").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
            mime_type: f
                .get("mimeType")
                .and_then(|v| v.as_str())
                .unwrap_or_default()
                .to_string(),
            bitrate: f.get("bitrate").and_then(|v| v.as_i64()).unwrap_or(0),
            expires_in_seconds: expires,
        client_name: profile.name.to_string(),
        user_agent: profile.user_agent.to_string(),
    })
}

fn resolve_with(p: &ClientProfile, video_id: &str, quality: AudioQuality) -> CoreResult<StreamInfo> {
    let resp = post_innertube(
        PLAYER_URL,
        p,
        json!({
            "videoId": video_id,
            "racyCheckOk": true,
            "contentCheckOk": true,
        }),
    )?;
    let status = resp
        .pointer("/playabilityStatus/status")
        .and_then(|v| v.as_str())
        .unwrap_or("?");
    if status != "OK" {
        let reason = resp
            .pointer("/playabilityStatus/reason")
            .and_then(|v| v.as_str())
            .unwrap_or("tanpa alasan");
        return Err(CoreError::Blocked(format!(
            "{}: {status} — {reason}",
            p.name
        )));
    }
    pick_audio(&resp, p, quality).ok_or_else(|| {
        CoreError::NoStream(format!(
            "{}: playability OK tapi tidak ada format audio ber-URL langsung",
            p.name
        ))
    })
}

fn resolve_impl(
    video_id: &str,
    exclude_clients: &[&str],
    quality: AudioQuality,
) -> CoreResult<StreamInfo> {
    // Cache per kualitas: URL hemat tidak boleh disajikan untuk mode
    // tinggi dan sebaliknya.
    let cache_key = format!("{}|{}", video_id, quality.cache_tag());
    if let Ok(cache) = stream_cache().lock() {
        if let Some(hit) = cache.get(&cache_key) {
            // URL dari klien yang dikecualikan (terbukti 403 di player)
            // tidak boleh disajikan lagi dari cache.
            if hit.valid_until > Instant::now()
                && !exclude_clients.contains(&hit.info.client_name.as_str())
            {
                return Ok(hit.info.clone());
            }
        }
    }
    ensure_visitor()?;
    // VISIONOS utama (URL file penuh, terbukti fix1), lalu ANDROID_VR, IOS.
    let mut errors: Vec<String> = Vec::new();
    let mut info: Option<StreamInfo> = None;
    for profile in [&VISIONOS, &ANDROID_VR, &IOS] {
        if exclude_clients.contains(&profile.name) {
            continue;
        }
        match resolve_with(profile, video_id, quality) {
            Ok(found) => {
                info = Some(found);
                break;
            }
            Err(e) => errors.push(e.to_string()),
        }
    }
    let info = info.ok_or_else(|| {
        CoreError::Blocked(format!("semua klien gagal: {}", errors.join("; ")))
    })?;
    let ttl = info
        .expires_in_seconds
        .map(|e| (e - 300).max(60) as u64)
        .unwrap_or(3600);
    if let Ok(mut cache) = stream_cache().lock() {
        cache.insert(
            cache_key,
            CachedStream {
                info: info.clone(),
                valid_until: Instant::now() + Duration::from_secs(ttl),
            },
        );
    }
    Ok(info)
}

// ---------------------------------------------------------------------------
// Ekspor UniFFI
// ---------------------------------------------------------------------------

/// Versi inti Rust (dari Cargo.toml).
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

/// Sapaan dari inti Rust (bukti jembatan Tahap 0, dipertahankan).
#[uniffi::export]
pub fn greeting(name: String) -> String {
    format!("WaveList — inti Rust v{} menyapa {}", core_version(), name)
}

/// Cari lagu di YouTube Music (anonim). Blocking — panggil dari thread IO.
#[uniffi::export]
pub fn search_songs(query: String) -> CoreResult<Vec<Song>> {
    let q = query.trim();
    if q.is_empty() {
        return Ok(Vec::new());
    }
    search_impl(q)
}

/// Lagu terkait (radio) untuk videoId: daftar lagu sejenis dari YouTube
/// Music, tanpa lagu pemicu dan tanpa duplikat. Blocking — thread IO.
#[uniffi::export]
pub fn related_songs(video_id: String) -> CoreResult<Vec<Song>> {
    related_impl(video_id.trim())
}

/// Lirik lagu: sinkron (LRCLIB, dicocokkan judul/artis/durasi) bila ada,
/// selain itu lirik polos YouTube Music (InnerTube anonim). Error bila
/// memang tidak tersedia — lirik tidak pernah dikarang. Blocking — IO.
#[uniffi::export]
pub fn lyrics(
    video_id: String,
    title: String,
    artist: String,
    duration_seconds: u32,
) -> CoreResult<Lyrics> {
    lyrics_impl(
        video_id.trim(),
        title.trim(),
        artist.trim(),
        duration_seconds,
    )
}

/// Resolve URL stream audio terbaik untuk videoId. Blocking — thread IO.
/// Hasil di-cache di memori sampai mendekati expiry.
#[uniffi::export]
pub fn resolve_stream(video_id: String) -> CoreResult<StreamInfo> {
    resolve_impl(video_id.trim(), &[], AudioQuality::High)
}

/// Seperti resolve_stream, tapi memilih format sesuai kualitas
/// (mode hemat kuota). Blocking — thread IO.
#[uniffi::export]
pub fn resolve_stream_quality(
    video_id: String,
    quality: AudioQuality,
) -> CoreResult<StreamInfo> {
    resolve_impl(video_id.trim(), &[], quality)
}

/// Seperti resolve_stream, tapi melewati satu klien (yang URL-nya terbukti
/// ditolak player, mis. HTTP 403). Blocking — thread IO.
#[uniffi::export]
pub fn resolve_stream_excluding(
    video_id: String,
    excluded_client: String,
) -> CoreResult<StreamInfo> {
    resolve_impl(video_id.trim(), &[excluded_client.trim()], AudioQuality::High)
}

/// Seperti resolve_stream_excluding, dengan pilihan kualitas.
#[uniffi::export]
pub fn resolve_stream_excluding_quality(
    video_id: String,
    excluded_client: String,
    quality: AudioQuality,
) -> CoreResult<StreamInfo> {
    resolve_impl(video_id.trim(), &[excluded_client.trim()], quality)
}

/// Seperti resolve_stream_excluding_quality, tapi melewati BEBERAPA
/// klien sekaligus (daftar dipisah koma, mis. "VISIONOS,ANDROID_VR").
/// Dipakai rantai fallback player: tiap klien yang gagal di player
/// tidak dicoba lagi untuk lagu itu. Blocking — thread IO.
#[uniffi::export]
pub fn resolve_stream_excluding_many_quality(
    video_id: String,
    excluded_clients_csv: String,
    quality: AudioQuality,
) -> CoreResult<StreamInfo> {
    let excluded: Vec<&str> = excluded_clients_csv
        .split(',')
        .map(|c| c.trim())
        .filter(|c| !c.is_empty())
        .collect();
    resolve_impl(video_id.trim(), &excluded, quality)
}

/// Buang URL stream ter-cache untuk videoId (mis. sesudah player kena 403,
/// supaya URL buruk tidak dipakai ulang).
#[uniffi::export]
pub fn invalidate_stream(video_id: String) {
    if let Ok(mut cache) = stream_cache().lock() {
        let prefix = format!("{}|", video_id.trim());
        cache.retain(|key, _| !key.starts_with(&prefix));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn greeting_mentions_name_and_version() {
        let g = greeting("Bos".to_string());
        assert!(g.contains("Bos"));
        assert!(g.contains(&core_version()));
    }

    #[test]
    fn duration_formats() {
        assert_eq!(parse_duration("3:17"), Some(197));
        assert_eq!(parse_duration("3.17"), Some(197));
        assert_eq!(parse_duration("1:02:03"), Some(3723));
        assert_eq!(parse_duration("Hindia"), None);
        assert_eq!(parse_duration("104 jt pemutaran"), None);
    }

    #[test]
    fn parse_song_fixture() {
        let item = json!({
            "playlistItemData": {"videoId": "_BJpBN9ZReQ"},
            "flexColumns": [
                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Evaluasi"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                    {"text": "Hindia"}, {"text": " • "}, {"text": "Evaluasi"},
                    {"text": " • "}, {"text": "3.17"}
                ]}}}
            ],
            "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [
                {"url": "https://img/small", "width": 60},
                {"url": "https://img/big", "width": 544}
            ]}}}
        });
        let song = parse_song_item(&item).expect("lagu terbaca");
        assert_eq!(song.title, "Evaluasi");
        assert_eq!(song.artist, "Hindia");
        assert_eq!(song.album.as_deref(), Some("Evaluasi"));
        assert_eq!(song.duration_seconds, 197);
        assert_eq!(song.thumbnail_url.as_deref(), Some("https://img/big"));
    }

    #[test]
    fn parse_panel_video_fixture() {
        let item = json!({
            "videoId": "Db4cJuoltKA",
            "title": {"runs": [{"text": "Secukupnya"}]},
            "longBylineText": {"runs": [
                {"text": "Hindia"}, {"text": " • "}, {"text": "Secukupnya"},
                {"text": " • "}, {"text": "2019"}
            ]},
            "lengthText": {"runs": [{"text": "3.29"}]},
            "thumbnail": {"thumbnails": [
                {"url": "https://img/small", "width": 60},
                {"url": "https://img/big", "width": 544}
            ]}
        });
        let song = parse_panel_video(&item).expect("panel terbaca");
        assert_eq!(song.title, "Secukupnya");
        assert_eq!(song.artist, "Hindia");
        assert_eq!(song.album.as_deref(), Some("Secukupnya"));
        assert_eq!(song.duration_seconds, 209);
        // Byline tanpa album: segmen kedua tahun -> album kosong.
        let mut bare = item.clone();
        bare["longBylineText"] = json!({"runs": [
            {"text": "Hindia"}, {"text": " • "}, {"text": "2019"}
        ]});
        assert_eq!(parse_panel_video(&bare).unwrap().album, None);
        // Kolektor membuang lagu pemicu + duplikat.
        let resp = json!({"contents": [
            {"playlistPanelVideoRenderer": {"videoId": "SEED",
                "title": {"runs": [{"text": "Pemicu"}]}}},
            {"playlistPanelVideoRenderer": item.clone()},
            {"playlistPanelVideoRenderer": item}
        ]});
        let mut out = Vec::new();
        collect_panel_songs(&resp, "SEED", &mut out);
        assert_eq!(out.len(), 1);
        assert_eq!(out[0].video_id, "Db4cJuoltKA");
    }

    #[test]
    fn parse_lrc_synced_lines() {
        let lines = parse_lrc(
            "[ar:Hindia]\n[ti:Evaluasi]\n[00:02.29] Yang tak bisa terobati\n\
             [00:10.61][00:15.22] Biarlah mengering\n[01:02] Biasa saja\n\
             baris tanpa timestamp\n[00:10.61][00:15.22] Biarlah mengering\n",
        );
        assert_eq!(lines.len(), 4);
        assert_eq!(lines[0].start_ms, 2290);
        assert_eq!(lines[0].text, "Yang tak bisa terobati");
        assert_eq!(lines[1].start_ms, 10610);
        assert_eq!(lines[3].start_ms, 62000);
        assert!(parse_lrc("tanpa timestamp sama sekali").is_empty());
        let plain = plain_lines("baris satu\n\nbaris dua\n");
        assert_eq!(plain.len(), 2);
        assert_eq!(plain[0].start_ms, -1);
    }

    #[test]
    fn pick_lrclib_prefers_synced_and_close_duration() {
        let cands = vec![
            json!({"trackName":"Evaluasi","artistName":"Hindia","duration":210.0,
                   "syncedLyrics":"[00:01.00] jauh"}),
            json!({"trackName":"Evaluasi","artistName":"Hindia","duration":197.0,
                   "plainLyrics":"polos saja"}),
            json!({"trackName":"Evaluasi","artistName":"Hindia","duration":198.0,
                   "syncedLyrics":"[00:02.29] Yang tak bisa terobati"}),
            json!({"trackName":"Lagu Lain","artistName":"Hindia","duration":197.0,
                   "syncedLyrics":"[00:01.00] salah lagu"}),
        ];
        let picked = pick_lrclib(&cands, "Evaluasi", "Hindia", 197).expect("ada kandidat");
        assert_eq!(picked["duration"], json!(198.0));
        // Durasi meleset jauh semua -> tidak ada yang dipilih.
        assert!(pick_lrclib(&cands[..1], "Evaluasi", "Hindia", 197).is_none());
    }

    #[test]
    fn pick_best_audio_ignores_cipher_and_video() {
        let resp = json!({"streamingData": {"expiresInSeconds": "21540", "adaptiveFormats": [
            {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 145630, "url": "https://x/251"},
            {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 131099, "url": "https://x/140"},
            {"itag": 999, "mimeType": "audio/webm", "bitrate": 999999, "signatureCipher": "s=abc"},
            {"itag": 137, "mimeType": "video/mp4", "bitrate": 4000000, "url": "https://x/137"}
        ]}});
        let best = pick_audio(&resp, &VISIONOS, AudioQuality::High).expect("ada stream");
        assert_eq!(best.itag, 251);
        assert_eq!(best.expires_in_seconds, Some(21540));
        assert_eq!(best.client_name, "VISIONOS");
        assert!(best.user_agent.contains("visionos"));
    }

    #[test]
    fn pick_audio_quality_modes() {
        // Set format khas VISIONOS: 249 ~50k, 250 ~70k, 251 ~160k Opus,
        // 139 ~48k + 140 ~128k AAC.
        let resp = json!({"streamingData": {"expiresInSeconds": "21540", "adaptiveFormats": [
            {"itag": 249, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 49634, "url": "https://x/249"},
            {"itag": 250, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 70057, "url": "https://x/250"},
            {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 145630, "url": "https://x/251"},
            {"itag": 139, "mimeType": "audio/mp4; codecs=\"mp4a.40.5\"", "bitrate": 48190, "url": "https://x/139"},
            {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 131099, "url": "https://x/140"}
        ]}});
        let high = pick_audio(&resp, &VISIONOS, AudioQuality::High).unwrap();
        assert_eq!(high.itag, 251);
        let saver = pick_audio(&resp, &VISIONOS, AudioQuality::Saver).unwrap();
        assert_eq!(saver.itag, 250);
        let ultra = pick_audio(&resp, &VISIONOS, AudioQuality::UltraSaver).unwrap();
        assert_eq!(ultra.itag, 249);
        // Klien yang hanya memberi format besar: hemat = yang terkecil ada.
        let big_only = json!({"streamingData": {"adaptiveFormats": [
            {"itag": 251, "mimeType": "audio/webm", "bitrate": 145630, "url": "https://x/251"},
            {"itag": 140, "mimeType": "audio/mp4", "bitrate": 131099, "url": "https://x/140"}
        ]}});
        let saver_big = pick_audio(&big_only, &VISIONOS, AudioQuality::Saver).unwrap();
        assert_eq!(saver_big.itag, 140);
    }
}
