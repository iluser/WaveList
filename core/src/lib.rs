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

mod algo;
mod romanize;
mod translate;

uniffi::setup_scaffolding!();

// ---------------------------------------------------------------------------
// Tipe yang diekspor ke Kotlin (UniFFI) dan ke frontend desktop (serde,
// camelCase: videoId, durationSeconds, thumbnailUrl, ...)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Song {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub duration_seconds: u32,
    pub thumbnail_url: Option<String>,
}

/// Satu lagu dari playlist luar (impor 0.7.0). `video_id` terisi untuk
/// YouTube/YouTube Music (lagunya langsung ketemu, tanpa pencarian);
/// kosong untuk Spotify, yang dicocokkan lewat pencarian + skor.
#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportedTrack {
    pub title: String,
    pub artist: String,
    pub duration_seconds: u32,
    pub video_id: Option<String>,
    pub thumbnail_url: Option<String>,
}

/// Hasil mengambil playlist publik dari link luar.
#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportedPlaylist {
    pub name: String,
    /// "Spotify" atau "YouTube Music".
    pub source: String,
    pub tracks: Vec<ImportedTrack>,
    /// true bila sumber mungkin punya lagu lebih banyak dari yang
    /// dikembalikan (batas 200 WaveList / batas 100 halaman embed
    /// Spotify) — UI wajib menyebutkannya, tidak diam-diam memotong.
    pub maybe_truncated: bool,
}

#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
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
/// Aac/AacSaver khusus AAC (audio/mp4) untuk pemutar yang tidak bisa
/// Opus/WebM (mis. Safari iOS di WaveList Web): Aac = itag 140
/// ~128 kbps (cadangan 139), AacSaver = itag 139 ~48 kbps
/// (cadangan 140). Klien yang tidak memberi AAC sama sekali dilewati
/// (pick_audio None -> klien berikut dicoba), tidak diam-diam
/// diganti Opus yang justru tidak bisa diputar peminta.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum AudioQuality {
    High,
    Saver,
    UltraSaver,
    Aac,
    AacSaver,
}

impl AudioQuality {
    fn target_bitrate(self) -> Option<i64> {
        match self {
            AudioQuality::High => None,
            AudioQuality::Saver => Some(70_000),
            AudioQuality::UltraSaver => Some(48_000),
            AudioQuality::Aac => Some(128_000),
            AudioQuality::AacSaver => Some(48_000),
        }
    }
    fn cache_tag(self) -> &'static str {
        match self {
            AudioQuality::High => "high",
            AudioQuality::Saver => "saver",
            AudioQuality::UltraSaver => "ultra",
            AudioQuality::Aac => "aac",
            AudioQuality::AacSaver => "aacsaver",
        }
    }
    /// (itag utama, itag cadangan) untuk varian AAC; None untuk
    /// kualitas bebas-codec.
    fn aac_itags(self) -> Option<(i64, i64)> {
        match self {
            AudioQuality::Aac => Some((140, 139)),
            AudioQuality::AacSaver => Some((139, 140)),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LyricLine {
    /// Milidetik dari awal lagu; -1 untuk lirik polos tanpa timestamp.
    pub start_ms: i64,
    pub text: String,
}

#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Lyrics {
    pub lines: Vec<LyricLine>,
    pub synced: bool,
    /// Sumber apa adanya, mis. "LRCLIB" atau "YouTube Music (Musixmatch)".
    pub source: String,
}

/// Satu grup kandidat Mix Harian: lagu terkait dari satu seed +
/// alasan terstruktur (reason_key mis. "liked"/"frequent"/"heard",
/// reason_artist nama artis seed) + bobot seed (mix_seed_weight).
#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MixGroup {
    pub songs: Vec<Song>,
    pub reason_key: String,
    pub reason_artist: String,
    pub weight: f64,
}

/// Satu lagu terpilih Mix Harian beserta alasan grup asalnya.
#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MixPick {
    pub song: Song,
    pub reason_key: String,
    pub reason_artist: String,
}

/// Satu chunk terjemahan dari plan_translation_chunks: `text` =
/// baris unik digabung "\n" (<= 480 char, <= 24 baris), `indices` =
/// semua indeks kemunculan baris-baris itu di daftar asal,
/// dikelompokkan per baris unik mengikuti urutan baris di `text`.
#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationChunk {
    pub indices: Vec<u32>,
    pub text: String,
}

/// Tujuan resolve stream. Download mengecualikan ANDROID_VR/IOS:
/// URL kedua klien itu hanya melayani 1 MiB pertama (terbukti fix1),
/// jadi untuk unduhan hanya klien file-penuh yang dicoba.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ResolvePurpose {
    Play,
    Download,
}

impl ResolvePurpose {
    fn cache_tag(self) -> &'static str {
        match self {
            ResolvePurpose::Play => "play",
            ResolvePurpose::Download => "download",
        }
    }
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
    /// Gagal impor playlist dengan kode stabil (curated_ytm,
    /// radio_mix, invalid_link, not_readable, spotify_not_found).
    /// UI memetakan kode -> kalimat per bahasa; pesan mentah ini
    /// tidak ditampilkan apa adanya.
    #[error("impor_playlist:{0}")]
    Import(String),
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

pub(crate) fn http() -> &'static reqwest::blocking::Client {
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

/// Cadangan file-penuh kedua (19 Des 2026): ANDROID_VR/IOS terbukti
/// hanya melayani 1 MiB pertama lalu 403 (butuh PO token), jadi
/// fallback unduhan ke keduanya buntu di tengah file. IOS_PRODUCER
/// (profil yt-dlp) melayani file penuh tanpa token, format AAC saja
/// (itag 140) — cukup untuk audio dan resume tetap per itag.
const IOS_PRODUCER: ClientProfile = ClientProfile {
    name: "IOS_PRODUCER",
    version: "0.147.945",
    client_id: "92",
    user_agent: "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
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
        "IOS_PRODUCER" => {
            c["deviceMake"] = json!("Apple");
            c["deviceModel"] = json!("iPhone16,2");
            c["osName"] = json!("iPhone");
            c["osVersion"] = json!("18.3.2.22D82");
        }
        _ => {}
    }
    if let Some(vd) = current_visitor() {
        c["visitorData"] = json!(vd);
    }
    c
}

fn post_innertube(url: &str, p: &ClientProfile, body: Value) -> CoreResult<Value> {
    post_innertube_timeout(url, p, body, None)
}

fn post_innertube_timeout(
    url: &str,
    p: &ClientProfile,
    mut body: Value,
    timeout: Option<Duration>,
) -> CoreResult<Value> {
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
    if let Some(t) = timeout {
        req = req.timeout(t);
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
    let _ = post_innertube_timeout(
        SEARCH_URL,
        &WEB_REMIX,
        json!({ "query": "musik", "params": SONGS_PARAMS }),
        Some(Duration::from_secs(10)),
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

/// Kecilkan thumbnail ke maks 226px bila URL mendukung resize
/// (pola googleusercontent `=w544-h544-...` / `=s544-...`): daftar
/// lagu tidak butuh 544px, boros kuota. URL tanpa pola resize
/// (mis. i.ytimg.com/.../hqdefault.jpg) dibiarkan apa adanya.
fn shrink_thumbnail(url: &str) -> String {
    const MAX_PX: u32 = 226;
    // Pola =w<lebar>-h<tinggi>
    if let Some(pos) = url.find("=w") {
        let rest = &url[pos + 2..];
        let w_end = rest.find(|c: char| !c.is_ascii_digit()).unwrap_or(rest.len());
        if w_end > 0 && rest[w_end..].starts_with("-h") {
            let h_rest = &rest[w_end + 2..];
            let h_end = h_rest.find(|c: char| !c.is_ascii_digit()).unwrap_or(h_rest.len());
            if h_end > 0 {
                if let (Ok(w), Ok(h)) = (rest[..w_end].parse::<u32>(), h_rest[..h_end].parse::<u32>()) {
                    if w > MAX_PX || h > MAX_PX {
                        let scale = MAX_PX as f64 / w.max(h) as f64;
                        let nw = ((w as f64 * scale).round() as u32).max(1);
                        let nh = ((h as f64 * scale).round() as u32).max(1);
                        return format!(
                            "{}=w{}-h{}{}",
                            &url[..pos],
                            nw,
                            nh,
                            &h_rest[h_end..]
                        );
                    }
                    return url.to_string();
                }
            }
        }
    }
    // Pola =s<ukuran>
    if let Some(pos) = url.find("=s") {
        let rest = &url[pos + 2..];
        let end = rest.find(|c: char| !c.is_ascii_digit()).unwrap_or(rest.len());
        if end > 0 {
            if let Ok(size) = rest[..end].parse::<u32>() {
                if size > MAX_PX {
                    return format!("{}=s{}{}", &url[..pos], MAX_PX, &rest[end..]);
                }
            }
        }
    }
    url.to_string()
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
        .map(shrink_thumbnail);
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

/// Skor re-ranking hasil search: urutan YouTube Music tetap fondasi
/// (posisi awal lebih tinggi), match_score menambah kecocokan
/// judul + penalti cover/live/karaoke/remix/dsb. HANYA bila kata itu
/// tidak ada di query, dan token artis yang disebut query memberi
/// bonus. Penalti 0,22 setara turun ±11 posisi.
fn search_score(query: &str, position: usize, song: &Song) -> f64 {
    let mut score = 2.0 - position as f64 * 0.02 + match_score(query, "", 0, song);
    let q = normalize(query);
    let q_tokens: Vec<&str> = q.split_whitespace().collect();
    // Penalti tambahan khusus search: kata versi di nama artis
    // (mis. "SCORPIO REMIX") dan akustik/mix di judul, hanya bila
    // query tidak memintanya.
    let artist_norm = normalize(&song.artist);
    for bad in ["cover", "live", "karaoke", "remix"] {
        if artist_norm.split_whitespace().any(|w| w == bad) && !q_tokens.contains(&bad) {
            score -= 0.22;
        }
    }
    let title_norm = normalize(&song.title);
    for bad in ["akustik", "acoustic", "mix"] {
        if title_norm.split_whitespace().any(|w| w == bad) && !q_tokens.contains(&bad) {
            score -= 0.15;
        }
    }
    let artist = algo::artist_key(song);
    if !artist.starts_with("id:") {
        let hits = artist
            .split_whitespace()
            .filter(|w| q_tokens.contains(w))
            .count();
        if hits > 0 {
            score += 0.15 + 0.1 * hits as f64;
        }
    }
    score
}

/// Dedup versi (judul ternormalisasi + artis sama, durasi kompatibel)
/// menyimpan versi berskor tertinggi, lalu urutkan ulang stabil
/// menurut skor. Versi live yang durasinya jauh beda (>20 dtk)
/// tetap tampil, hanya kena penalti peringkat.
fn rerank_search(query: &str, songs: Vec<Song>) -> Vec<Song> {
    let mut kept: Vec<(f64, Song)> = Vec::new();
    for (position, song) in songs.into_iter().enumerate() {
        let score = search_score(query, position, &song);
        let key = algo::song_dedup_key(&song);
        let dup = kept.iter_mut().find(|(_, other)| {
            algo::song_dedup_key(other) == key
                && (other.duration_seconds == 0
                    || song.duration_seconds == 0
                    || other.duration_seconds.abs_diff(song.duration_seconds) <= 20)
        });
        match dup {
            Some(slot) => {
                if score > slot.0 {
                    *slot = (score, song);
                }
            }
            None => kept.push((score, song)),
        }
    }
    kept.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
    kept.into_iter().map(|(_, song)| song).collect()
}

fn search_impl(query: &str) -> CoreResult<Vec<Song>> {
    let resp = post_innertube(
        SEARCH_URL,
        &WEB_REMIX,
        json!({ "query": query, "params": SONGS_PARAMS }),
    )?;
    let mut songs = Vec::new();
    collect_songs(&resp, &mut songs);
    // Hasil kosong = daftar kosong ("tidak ditemukan" di UI),
    // bukan error.
    Ok(rerank_search(query, songs))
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
        .map(shrink_thumbnail);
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

pub(crate) fn normalize(s: &str) -> String {
    s.to_lowercase()
        .chars()
        // Lipat diakritik Latin (termasuk bentuk terurai: tanda
        // gabung bukan alfanumerik sehingga gugur di filter bawah).
        .map(|c| match c {
            'à'|'á'|'â'|'ã'|'ä'|'å'|'ā'|'ă'|'ą'|'ǎ'|'ȁ'|'ȃ'|'ạ'|'ả'|'ấ'|'ầ'|'ẩ'|'ẫ'|'ậ'|'ắ'|'ằ'|'ẳ'|'ẵ'|'ặ'|'æ' => 'a',
            'è'|'é'|'ê'|'ë'|'ē'|'ĕ'|'ė'|'ę'|'ě'|'ȅ'|'ȇ'|'ẹ'|'ẻ'|'ẽ'|'ế'|'ề'|'ể'|'ễ'|'ệ' => 'e',
            'ì'|'í'|'î'|'ï'|'ĩ'|'ī'|'ĭ'|'į'|'ı'|'ị'|'ỉ' => 'i',
            'ò'|'ó'|'ô'|'õ'|'ö'|'ø'|'ō'|'ŏ'|'ő'|'ǒ'|'ȍ'|'ȏ'|'ọ'|'ỏ'|'ố'|'ồ'|'ổ'|'ỗ'|'ộ'|'ớ'|'ờ'|'ở'|'ỡ'|'ợ'|'œ' => 'o',
            'ù'|'ú'|'û'|'ü'|'ũ'|'ū'|'ŭ'|'ů'|'ű'|'ų'|'ụ'|'ủ'|'ứ'|'ừ'|'ử'|'ữ'|'ự' => 'u',
            'ý'|'ÿ'|'ỳ'|'ỵ'|'ỷ'|'ỹ' => 'y', 'ñ'|'ń'|'ņ'|'ň' => 'n',
            'ç'|'ć'|'ĉ'|'ċ'|'č' => 'c', 'ś'|'ş'|'ŝ'|'š'|'ș'|'ß' => 's',
            'ź'|'ż'|'ž' => 'z', 'ł'|'ĺ'|'ļ'|'ľ'|'ŀ' => 'l',
            'ŕ'|'ŗ'|'ř' => 'r', 'ĝ'|'ğ'|'ġ'|'ģ' => 'g', 'ĥ'|'ħ' => 'h',
            'ĵ' => 'j', 'ķ' => 'k', 'ţ'|'ť'|'ŧ'|'ț' => 't',
            'ď'|'đ'|'ð' => 'd', 'ŵ' => 'w', 'ŷ' => 'y', other => other,
        })
        .collect::<String>()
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

pub(crate) fn urlencode(s: &str) -> String {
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

/// Bersihkan judul untuk pencocokan: buang segmen kurung/suffix yang
/// bukan judul asli (feat., official audio/video, remaster, lyrics...).
/// Kata "live/acoustic/remix" dipertahankan di judul bersih hanya bila
/// di luar kurung; di dalam kurung dibuang karena LRCLIB sering
/// menyimpan versi studio dengan judul polos — skor durasi yang
/// menjaga dari versi yang benar-benar beda.
pub(crate) fn clean_lyrics_title(title: &str) -> String {
    let mut t = title.to_string();
    // Buang segmen (...) dan [...] berisi kata kunci non-judul.
    for (open, close) in [('(', ')'), ('[', ']')] {
        loop {
            let Some(i) = t.find(open) else { break };
            let Some(j) = t[i..].find(close).map(|k| i + k) else { break };
            let inner = t[i + 1..j].to_lowercase();
            let junk = [
                "feat", "ft.", "official", "audio", "video", "lyric", "remaster",
                "visualizer", "mv", "hd", "4k", "explicit", "clean version",
                "taylor's version", "version", "live", "acoustic", "remix",
                "sped up", "slowed", "instrumental", "karaoke", "cover",
            ]
            .iter()
            .any(|k| inner.contains(k));
            if junk {
                t.replace_range(i..=j, " ");
            } else {
                break;
            }
        }
    }
    // Suffix " - ..." berisi kata kunci dibuang.
    if let Some(i) = t.find(" - ") {
        let tail = t[i + 3..].to_lowercase();
        if ["official", "audio", "video", "lyric", "remaster", "feat", "visualizer"]
            .iter()
            .any(|k| tail.contains(k))
        {
            t.truncate(i);
        }
    }
    // Ekor feat./ft. di luar kurung.
    let lower = t.to_lowercase();
    for marker in [" feat.", " feat ", " ft.", " featuring "] {
        if let Some(i) = lower.find(marker) {
            t.truncate(i);
            break;
        }
    }
    t.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Artis pertama saja: "A, B & C feat. D" -> "A".
pub(crate) fn first_artist(artist: &str) -> String {
    let mut a = artist.trim().to_string();
    let lower = a.to_lowercase();
    for marker in [" feat.", " feat ", " ft.", " featuring "] {
        if let Some(i) = lower.find(marker) {
            a.truncate(i);
            break;
        }
    }
    for sep in [',', '&'] {
        if let Some(i) = a.find(sep) {
            a.truncate(i);
        }
    }
    a.trim().trim_end_matches('-').trim().to_string()
}

fn token_overlap(a: &str, b: &str) -> f64 {
    let ta: Vec<&str> = a.split_whitespace().collect();
    let tb: Vec<&str> = b.split_whitespace().collect();
    if ta.is_empty() || tb.is_empty() {
        return 0.0;
    }
    let hit = ta.iter().filter(|w| tb.contains(w)).count();
    hit as f64 / ta.len().max(tb.len()) as f64
}

/// Kandidat LRCLIB terbaik dengan skor: sinkron >> judul/artis cocok
/// (setelah normalisasi) >> durasi terdekat. Toleransi durasi
/// bertingkat: <=5 dtk ideal, <=15 diterima, <=30 diterima hanya
/// bila judul+artis sangat cocok (versi beda intro/outro) — offset
/// manual di UI menutup selisih sinkronnya. Di atas itu ditolak.
fn pick_lrclib(candidates: &[Value], title: &str, artist: &str, duration: u32) -> Option<Value> {
    let want_title = normalize(&clean_lyrics_title(title));
    let raw_title = normalize(title);
    let want_artist = normalize(&first_artist(artist));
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
        let cand_title_raw = c.get("trackName").and_then(|v| v.as_str()).unwrap_or("");
        let cand_title = normalize(&clean_lyrics_title(cand_title_raw));
        let title_exact = cand_title == want_title || normalize(cand_title_raw) == raw_title;
        let title_sim = token_overlap(&cand_title, &want_title);
        if !title_exact && title_sim < 0.8 {
            continue;
        }
        let cand_artist = normalize(&first_artist(
            c.get("artistName").and_then(|v| v.as_str()).unwrap_or(""),
        ));
        let artist_exact = want_artist.is_empty()
            || cand_artist == want_artist
            || cand_artist.contains(&want_artist)
            || want_artist.contains(&cand_artist);
        let artist_sim = token_overlap(&cand_artist, &want_artist);
        if !want_artist.is_empty() && !artist_exact && artist_sim < 0.5 {
            continue;
        }
        let cand_dur = c.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0);
        let diff = if duration > 0 && cand_dur > 0.0 {
            (cand_dur - duration as f64).abs()
        } else {
            30.0
        };
        if duration > 0 && cand_dur > 0.0 {
            let limit = if title_exact && artist_exact { 30.0 } else { 15.0 };
            if diff > limit {
                continue;
            }
        }
        let mut score: i64 = if synced { 0 } else { 100_000 };
        if !title_exact {
            score += ((1.0 - title_sim) * 10_000.0) as i64;
        }
        if !artist_exact {
            score += ((1.0 - artist_sim) * 5_000.0) as i64;
        }
        // Durasi: tier ketat jauh lebih murah dari tier longgar.
        score += if diff <= 5.0 {
            (diff * 10.0) as i64
        } else if diff <= 15.0 {
            500 + (diff * 10.0) as i64
        } else {
            2_000 + (diff * 10.0) as i64
        };
        if best.map(|(s, _)| score < s).unwrap_or(true) {
            best = Some((score, c));
        }
    }
    best.map(|(_, c)| c.clone())
}

fn has_synced(v: &Value) -> bool {
    v.get("syncedLyrics")
        .and_then(|x| x.as_str())
        .map(|s| !s.trim().is_empty())
        .unwrap_or(false)
}

/// Hasil LRCLIB + pesan error bila ada varian yang gagal jaringan/
/// HTTP (untuk membedakan "memang tidak ada lirik" dari kegagalan
/// sementara — yang terakhir tidak boleh masuk negative cache).
fn lrclib_lyrics(title: &str, artist: &str, duration: u32) -> (Option<Lyrics>, Option<String>) {
    if title.trim().is_empty() {
        return (None, None);
    }
    let cleaned = clean_lyrics_title(title);
    let first = first_artist(artist);
    let mut candidates: Vec<Value> = Vec::new();
    // Varian query berurutan, berhenti begitu sinkron ketemu:
    // 1) get presisi judul/artis asli + durasi
    // 2) search asli, 3) search judul bersih + artis pertama,
    // 4) search bebas q=judul bersih + artis pertama.
    let mut queries: Vec<String> = Vec::new();
    let mut q = format!(
        "get?artist_name={}&track_name={}",
        urlencode(artist),
        urlencode(title)
    );
    if duration > 0 {
        q.push_str(&format!("&duration={duration}"));
    }
    queries.push(q);
    queries.push(format!(
        "search?artist_name={}&track_name={}",
        urlencode(artist),
        urlencode(title)
    ));
    if cleaned != title || first != artist {
        queries.push(format!(
            "search?artist_name={}&track_name={}",
            urlencode(&first),
            urlencode(&cleaned)
        ));
    }
    queries.push(format!(
        "search?q={}",
        urlencode(&format!("{cleaned} {first}"))
    ));
    queries.dedup();
    let mut picked: Option<Value> = None;
    let mut last_error: Option<String> = None;
    // Varian query dijalankan paralel maks 2 sekaligus (latensi lagu
    // tanpa lirik tidak lagi 4 request berurutan); berhenti sesudah
    // batch yang menghasilkan kandidat sinkron. Urutan kandidat
    // tetap urutan varian, bukan urutan selesai.
    for batch in queries.chunks(2) {
        let results: Vec<CoreResult<Option<Value>>> = std::thread::scope(|scope| {
            let handles: Vec<_> = batch
                .iter()
                .map(|q| scope.spawn(move || lrclib_get(q)))
                .collect();
            handles
                .into_iter()
                .map(|h| h.join().unwrap_or_else(|_| {
                    Err(CoreError::Network("thread LRCLIB panik".to_string()))
                }))
                .collect()
        });
        for result in results {
            match result {
                Ok(Some(Value::Array(arr))) => candidates.extend(arr),
                Ok(Some(one)) => candidates.push(one),
                Ok(None) => {}
                // Satu varian gagal != semua gagal, tapi dicatat.
                Err(e) => last_error = Some(e.to_string()),
            }
        }
        picked = pick_lrclib(&candidates, title, artist, duration);
        if picked.as_ref().map(has_synced).unwrap_or(false) {
            break;
        }
    }
    let Some(picked) = picked else { return (None, last_error) };
    if let Some(synced) = picked.get("syncedLyrics").and_then(|v| v.as_str()) {
        let lines = parse_lrc(synced);
        if lines.len() >= 2 {
            return (Some(Lyrics {
                lines,
                synced: true,
                source: "LRCLIB".to_string(),
            }), last_error);
        }
    }
    if let Some(plain) = picked.get("plainLyrics").and_then(|v| v.as_str()) {
        let lines = plain_lines(plain);
        if !lines.is_empty() {
            return (Some(Lyrics {
                lines,
                synced: false,
                source: "LRCLIB".to_string(),
            }), last_error);
        }
    }
    (None, last_error)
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

/// Id yang boleh ditanyakan ke InnerTube. Lagu lokal (0.7.2, id
/// "local:<id MediaStore>" dari Kotlin, dikirim kosong) tidak punya
/// video YouTube: liriknya murni LRCLIB dari judul/artis/durasi file,
/// dan InnerTube tidak boleh ditanya dengan id karangan.
fn innertube_id(video_id: &str) -> Option<&str> {
    let id = video_id.trim();
    if id.is_empty() || id.starts_with("local:") {
        None
    } else {
        Some(id)
    }
}

/// Negative cache lirik in-memory: lagu yang terbukti tidak punya
/// lirik (semua sumber menjawab kosong, bukan error jaringan) tidak
/// ditanyakan lagi selama 7 hari — dulu tiap membuka lagu tanpa
/// lirik mengulang 4–6 request. Terbatas 256 entri.
fn lyrics_negative_cache() -> &'static Mutex<HashMap<String, Instant>> {
    static CACHE: OnceLock<Mutex<HashMap<String, Instant>>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(HashMap::new()))
}

fn lyrics_cache_key(video_id: &str, title: &str, artist: &str, duration_seconds: u32) -> String {
    format!(
        "{}|{}|{}|{}",
        video_id,
        normalize(title),
        normalize(artist),
        duration_seconds
    )
}

fn lyrics_impl(
    video_id: &str,
    title: &str,
    artist: &str,
    duration_seconds: u32,
) -> CoreResult<Lyrics> {
    let cache_key = lyrics_cache_key(video_id, title, artist, duration_seconds);
    if let Ok(cache) = lyrics_negative_cache().lock() {
        if let Some(until) = cache.get(&cache_key) {
            if *until > Instant::now() {
                return Err(CoreError::Parse(
                    "lirik tidak tersedia untuk lagu ini".to_string(),
                ));
            }
        }
    }
    // Sinkron dulu (LRCLIB): InnerTube anonim hanya memberi lirik polos.
    let online_id = innertube_id(video_id);
    let mut errors: Vec<String> = Vec::new();
    let (lrclib, lrclib_error) = lrclib_lyrics(title, artist, duration_seconds);
    if let Some(l) = &lrclib {
        if l.synced {
            return Ok(l.clone());
        }
    }
    if let Some(e) = lrclib_error {
        errors.push(e);
    }
    // Lirik polos LRCLIB disimpan sebagai cadangan terakhir;
    // utamakan polos resmi YouTube Music bila ada (lagu online).
    let inner = match online_id {
        Some(id) => innertube_lyrics(id),
        None => Ok(None),
    };
    match inner {
        Ok(Some(l)) => return Ok(l),
        Ok(None) => {}
        Err(e) => errors.push(e.to_string()),
    }
    if let Some(l) = lrclib {
        return Ok(l);
    }
    if errors.is_empty() {
        // Semua sumber menjawab kosong: memang tidak ada lirik.
        if let Ok(mut cache) = lyrics_negative_cache().lock() {
            let now = Instant::now();
            cache.retain(|_, until| *until > now);
            while cache.len() >= 256 {
                let Some(oldest) = cache.iter().min_by_key(|(_, until)| **until).map(|(k, _)| k.clone()) else {
                    break;
                };
                cache.remove(&oldest);
            }
            cache.insert(cache_key, now + Duration::from_secs(7 * 24 * 3600));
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
    let chosen = if let Some((want_itag, fallback_itag)) = quality.aac_itags() {
        // AAC saja (audio/mp4): itag target dulu, lalu cadangannya,
        // lalu AAC lain terdekat ke target bitrate. Tanpa AAC sama
        // sekali -> None, supaya resolve mencoba klien berikutnya
        // (mis. IOS_PRODUCER yang memang hanya memberi AAC) alih-alih
        // menyerahkan Opus ke pemutar yang tidak bisa memutarnya.
        let aac: Vec<&Value> = candidates
            .iter()
            .copied()
            .filter(|f| {
                f.get("mimeType")
                    .and_then(|m| m.as_str())
                    .map(|m| m.starts_with("audio/mp4"))
                    .unwrap_or(false)
            })
            .collect();
        let by_itag = |itag: i64| {
            aac.iter()
                .copied()
                .find(|f| f.get("itag").and_then(|v| v.as_i64()) == Some(itag))
        };
        let target = quality.target_bitrate().unwrap_or(128_000);
        by_itag(want_itag)
            .or_else(|| by_itag(fallback_itag))
            .or_else(|| {
                aac.iter()
                    .copied()
                    .min_by_key(|f| (bitrate_of(f) - target).abs())
            })
    } else {
        match quality.target_bitrate() {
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
    let resp = post_innertube_timeout(
        PLAYER_URL,
        p,
        json!({
            "videoId": video_id,
            "racyCheckOk": true,
            "contentCheckOk": true,
        }),
        Some(Duration::from_secs(10)),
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

/// Peringkat preferensi klien player (lebih kecil = lebih baik):
/// VISIONOS + IOS_PRODUCER file-penuh, ANDROID_VR/IOS hanya 1 MiB.
fn client_rank(name: &str) -> usize {
    match name {
        "VISIONOS" => 0,
        "IOS_PRODUCER" => 1,
        "ANDROID_VR" => 2,
        "IOS" => 3,
        _ => 4,
    }
}

fn resolve_clients(purpose: ResolvePurpose, exclude_clients: &[&str]) -> Vec<&'static ClientProfile> {
    // VISIONOS utama (URL file penuh, terbukti fix1), IOS_PRODUCER
    // cadangan file-penuh, lalu ANDROID_VR/IOS (hanya 1 MiB pertama,
    // pilihan terakhir putar untuk lagu sangat pendek). Unduhan
    // tidak pernah mencoba dua klien terakhir itu.
    let all: [&'static ClientProfile; 4] = [&VISIONOS, &IOS_PRODUCER, &ANDROID_VR, &IOS];
    all.into_iter()
        .filter(|p| purpose == ResolvePurpose::Play || client_rank(p.name) <= 1)
        .filter(|p| !exclude_clients.contains(&p.name))
        .collect()
}

/// Hedged resolve: klien pertama mulai duluan; bila 1,2 dtk belum
/// ada jawaban sukses (atau klien gagal lebih cepat), klien
/// berikutnya ikut mulai. Sukses pertama menang — latensi ekor
/// tidak lagi timeout berurutan 4 klien. Thread yang kalah dibiarkan
/// selesai sendiri (timeout per klien 10 dtk, hasilnya dibuang).
fn hedged_resolve(
    clients: Vec<&'static ClientProfile>,
    video_id: &str,
    quality: AudioQuality,
) -> CoreResult<StreamInfo> {
    use std::sync::mpsc;
    if clients.is_empty() {
        return Err(CoreError::Blocked(
            "semua klien player dikecualikan".to_string(),
        ));
    }
    let (tx, rx) = mpsc::channel::<CoreResult<StreamInfo>>();
    let mut started = 0usize;
    let mut finished = 0usize;
    let mut errors: Vec<String> = Vec::new();
    let start_next = |started: &mut usize| {
        let profile = clients[*started];
        *started += 1;
        let tx = tx.clone();
        let id = video_id.to_string();
        std::thread::spawn(move || {
            let _ = tx.send(resolve_with(profile, &id, quality));
        });
    };
    start_next(&mut started);
    loop {
        let wait = if started < clients.len() {
            Duration::from_millis(1200)
        } else {
            Duration::from_secs(11)
        };
        match rx.recv_timeout(wait) {
            Ok(Ok(info)) => return Ok(info),
            Ok(Err(e)) => {
                finished += 1;
                errors.push(e.to_string());
                if finished >= clients.len() {
                    break;
                }
                if started < clients.len() {
                    start_next(&mut started);
                }
            }
            Err(mpsc::RecvTimeoutError::Timeout) => {
                if started < clients.len() {
                    start_next(&mut started);
                } else if finished >= clients.len() {
                    break;
                }
            }
            Err(mpsc::RecvTimeoutError::Disconnected) => break,
        }
    }
    Err(CoreError::Blocked(format!(
        "semua klien gagal: {}",
        errors.join("; ")
    )))
}

/// Kunci singleflight per videoId+kualitas+tujuan: request resolve
/// bersamaan untuk lagu yang sama (player + prefetch + unduhan)
/// berbagi satu pekerjaan, bukan menembak InnerTube dobel.
fn flight_locks() -> &'static Mutex<HashMap<String, std::sync::Arc<Mutex<()>>>> {
    static LOCKS: OnceLock<Mutex<HashMap<String, std::sync::Arc<Mutex<()>>>>> = OnceLock::new();
    LOCKS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn cached_stream(
    cache_key: &str,
    exclude_clients: &[&str],
    purpose: ResolvePurpose,
) -> Option<StreamInfo> {
    let cache = stream_cache().lock().ok()?;
    let hit = cache.get(cache_key)?;
    // URL dari klien yang dikecualikan (terbukti 403 di player) atau
    // klien 1 MiB untuk unduhan tidak boleh disajikan dari cache.
    if hit.valid_until > Instant::now()
        && !exclude_clients.contains(&hit.info.client_name.as_str())
        && (purpose == ResolvePurpose::Play || client_rank(&hit.info.client_name) <= 1)
    {
        Some(hit.info.clone())
    } else {
        None
    }
}

/// Simpan ke cache tanpa poisoning: entri sehat yang masih berlaku
/// tidak ditimpa hasil resolve berklien lebih buruk (mis. resolve
/// dengan exclude menimpa URL VISIONOS sehat dengan cadangan).
/// Cache dibatasi 128 entri (kedaluwarsa dibuang dulu, lalu yang
/// paling dekat kedaluwarsa).
fn store_stream(cache_key: String, info: &StreamInfo, exclude_clients: &[&str]) {
    let ttl = info
        .expires_in_seconds
        .map(|e| (e - 300).max(60) as u64)
        .unwrap_or(3600);
    if let Ok(mut cache) = stream_cache().lock() {
        if let Some(existing) = cache.get(&cache_key) {
            let keep_existing = existing.valid_until > Instant::now()
                && !exclude_clients.contains(&existing.info.client_name.as_str())
                && client_rank(&existing.info.client_name) <= client_rank(&info.client_name);
            if keep_existing {
                return;
            }
        }
        cache.insert(
            cache_key,
            CachedStream {
                info: info.clone(),
                valid_until: Instant::now() + Duration::from_secs(ttl),
            },
        );
        let now = Instant::now();
        cache.retain(|_, v| v.valid_until > now);
        while cache.len() > 128 {
            let Some(oldest) = cache
                .iter()
                .min_by_key(|(_, v)| v.valid_until)
                .map(|(k, _)| k.clone())
            else {
                break;
            };
            cache.remove(&oldest);
        }
    }
}

fn resolve_impl(
    video_id: &str,
    exclude_clients: &[&str],
    quality: AudioQuality,
) -> CoreResult<StreamInfo> {
    resolve_purpose_impl(video_id, exclude_clients, quality, ResolvePurpose::Play)
}

fn resolve_purpose_impl(
    video_id: &str,
    exclude_clients: &[&str],
    quality: AudioQuality,
    purpose: ResolvePurpose,
) -> CoreResult<StreamInfo> {
    // Cache per kualitas + tujuan: URL hemat tidak boleh disajikan
    // untuk mode tinggi, URL klien 1 MiB tidak untuk unduhan.
    let cache_key = format!("{}|{}|{}", video_id, quality.cache_tag(), purpose.cache_tag());
    if let Some(hit) = cached_stream(&cache_key, exclude_clients, purpose) {
        return Ok(hit);
    }
    // Singleflight: satu resolve per lagu+kualitas+tujuan pada satu
    // waktu; penunggu memeriksa cache lagi sesudah gilirannya.
    let flight = {
        let mut locks = flight_locks()
            .lock()
            .map_err(|_| CoreError::Network("kunci singleflight rusak".to_string()))?;
        if locks.len() > 256 {
            locks.retain(|_, v| std::sync::Arc::strong_count(v) > 1);
        }
        locks
            .entry(cache_key.clone())
            .or_insert_with(|| std::sync::Arc::new(Mutex::new(())))
            .clone()
    };
    let _guard = flight
        .lock()
        .map_err(|_| CoreError::Network("kunci singleflight rusak".to_string()))?;
    if let Some(hit) = cached_stream(&cache_key, exclude_clients, purpose) {
        return Ok(hit);
    }
    ensure_visitor()?;
    let info = hedged_resolve(resolve_clients(purpose, exclude_clients), video_id, quality)?;
    store_stream(cache_key, &info, exclude_clients);
    Ok(info)
}

// ---------------------------------------------------------------------------
// Impor playlist publik (0.7.0): Spotify (halaman embed, tanpa API key)
// + YouTube/YouTube Music (InnerTube browse VL<listId> + continuation).
// Terbukti hidup di wkmserver 18 Des 2026: embed Spotify mengembalikan
// __NEXT_DATA__ berisi entity.trackList (judul/subtitle=artis/durasi ms,
// maks 100 lagu pertama); browse WEB_REMIX mengembalikan 100 lagu per
// halaman + continuationItemRenderer untuk halaman berikutnya.
// ---------------------------------------------------------------------------

pub const MAX_IMPORT_TRACKS: usize = 200;

enum PlaylistLink {
    Spotify(String),
    YouTube(String),
}

/// Kenali link playlist publik. Menerima bentuk yang biasa dibagikan:
/// open.spotify.com/playlist/<id> (+ /intl-xx/, /embed/, ?si=...,
/// spotify:playlist:<id>), music.youtube.com/playlist?list=...,
/// youtube.com/playlist?list=..., youtube.com/watch?v=...&list=...,
/// youtu.be/...?list=... Teks lain di sekitar link (hasil tempel dari
/// aplikasi chat) ditoleransi dengan mencari pola di dalam teks.
fn parse_playlist_link(input: &str) -> Option<PlaylistLink> {
    let text = input.trim();
    // Spotify: .../playlist/<22 char alnum> atau spotify:playlist:<id>
    for marker in ["spotify.com/playlist/", "spotify.com/embed/playlist/", "spotify:playlist:"] {
        if let Some(pos) = text.find(marker) {
            let rest = &text[pos + marker.len()..];
            let id: String = rest.chars().take_while(|c| c.is_ascii_alphanumeric()).collect();
            if id.len() >= 10 {
                return Some(PlaylistLink::Spotify(id));
            }
        }
    }
    // Spotify dengan segmen bahasa: open.spotify.com/intl-id/playlist/<id>
    if text.contains("spotify.com/") && text.contains("/playlist/") {
        if let Some(pos) = text.find("/playlist/") {
            let rest = &text[pos + "/playlist/".len()..];
            let id: String = rest.chars().take_while(|c| c.is_ascii_alphanumeric()).collect();
            if id.len() >= 10 {
                return Some(PlaylistLink::Spotify(id));
            }
        }
    }
    // YouTube: parameter list= pada host youtube/youtu.be.
    let lower = text.to_lowercase();
    if lower.contains("youtube.com") || lower.contains("youtu.be") {
        for marker in ["list=", "list%3d"] {
            if let Some(pos) = lower.find(marker) {
                let rest = &text[pos + marker.len()..];
                let id: String = rest
                    .chars()
                    .take_while(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
                    .collect();
                // RD... = radio/mix otomatis, bukan playlist yang bisa
                // diimpor utuh; tolak dengan jelas di pemanggil lewat
                // ketiadaan hasil + pesan generik tidak cukup — jadi
                // kembalikan apa adanya dan browse akan gagal terbaca.
                if id.len() >= 10 {
                    return Some(PlaylistLink::YouTube(id));
                }
            }
        }
    }
    None
}

fn parse_spotify_embed(html: &str) -> CoreResult<ImportedPlaylist> {
    let marker = "id=\"__NEXT_DATA__\"";
    let start = html
        .find(marker)
        .and_then(|p| html[p..].find('>').map(|q| p + q + 1))
        .ok_or_else(|| CoreError::Parse(
            "halaman embed Spotify tidak memuat data playlist (playlist privat?)".to_string(),
        ))?;
    let end = html[start..]
        .find("</script>")
        .map(|q| start + q)
        .ok_or_else(|| CoreError::Parse("data embed Spotify terpotong".to_string()))?;
    let data: Value = serde_json::from_str(&html[start..end])
        .map_err(|e| CoreError::Parse(format!("data embed Spotify: {e}")))?;
    let entity = data
        .pointer("/props/pageProps/state/data/entity")
        .ok_or_else(|| CoreError::Parse(
            "struktur embed Spotify berubah / playlist tidak publik".to_string(),
        ))?;
    let name = entity
        .get("name")
        .or_else(|| entity.get("title"))
        .and_then(|v| v.as_str())
        .unwrap_or("Playlist Spotify")
        .trim()
        .to_string();
    let list = entity
        .get("trackList")
        .and_then(|v| v.as_array())
        .ok_or_else(|| CoreError::Parse("daftar lagu Spotify kosong".to_string()))?;
    let mut tracks = Vec::new();
    for t in list {
        if t.get("entityType").and_then(|v| v.as_str()).unwrap_or("track") != "track" {
            continue; // episode podcast dsb. bukan lagu
        }
        let title = t.get("title").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
        if title.is_empty() {
            continue;
        }
        let artist = t
            .get("subtitle")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .replace('\u{00a0}', " ")
            .trim()
            .to_string();
        let duration_seconds = t
            .get("duration")
            .and_then(|v| v.as_u64())
            .map(|ms| ((ms + 500) / 1000) as u32)
            .unwrap_or(0);
        tracks.push(ImportedTrack {
            title,
            artist,
            duration_seconds,
            video_id: None,
            thumbnail_url: None,
        });
        if tracks.len() >= MAX_IMPORT_TRACKS {
            break;
        }
    }
    if tracks.is_empty() {
        return Err(CoreError::Parse("tidak ada lagu di playlist Spotify ini".to_string()));
    }
    // Halaman embed hanya memuat 100 lagu pertama (terbukti: playlist
    // editorial 150 lagu kembali tepat 100). Tepat 100 = mungkin terpotong.
    let maybe_truncated = list.len() >= 100;
    Ok(ImportedPlaylist {
        name,
        source: "Spotify".to_string(),
        tracks,
        maybe_truncated,
    })
}

fn fetch_spotify_playlist(id: &str) -> CoreResult<ImportedPlaylist> {
    let url = format!("https://open.spotify.com/embed/playlist/{id}");
    let resp = http()
        .get(&url)
        .header("User-Agent", WEB_REMIX.user_agent)
        .header("Accept-Language", "id,en;q=0.8")
        .send()
        .map_err(|e| CoreError::Network(e.to_string()))?;
    let status = resp.status();
    if status.as_u16() == 404 {
        return Err(CoreError::Import("spotify_not_found".to_string()));
    }
    if !status.is_success() {
        return Err(CoreError::Http(format!("Spotify embed status {status}")));
    }
    let html = resp.text().map_err(|e| CoreError::Network(e.to_string()))?;
    parse_spotify_embed(&html)
}

/// Judul playlist dari header browse (musicResponsiveHeaderRenderer/
/// musicDetailHeaderRenderer -> title runs), dicari rekursif.
fn find_playlist_title(value: &Value) -> Option<String> {
    match value {
        Value::Object(map) => {
            for key in ["musicResponsiveHeaderRenderer", "musicDetailHeaderRenderer"] {
                if let Some(h) = map.get(key) {
                    let title = h.get("title").map(runs_of).unwrap_or_default();
                    if !title.trim().is_empty() {
                        return Some(title.trim().to_string());
                    }
                }
            }
            map.values().find_map(find_playlist_title)
        }
        Value::Array(arr) => arr.iter().find_map(find_playlist_title),
        _ => None,
    }
}

fn find_continuation_token(value: &Value) -> Option<String> {
    match value {
        Value::Object(map) => {
            if let Some(tok) = value
                .pointer("/continuationItemRenderer/continuationEndpoint/continuationCommand/token")
                .and_then(|v| v.as_str())
            {
                return Some(tok.to_string());
            }
            map.values().find_map(find_continuation_token)
        }
        Value::Array(arr) => arr.iter().find_map(find_continuation_token),
        _ => None,
    }
}

fn fetch_youtube_playlist(list_id: &str) -> CoreResult<ImportedPlaylist> {
    // RDCLAK5uy_... = playlist kurasi YouTube Music. Terbukti
    // 21 Des 2026 dari wkmserver: browse VL+RDCLAK anonim kembali
    // kosong (hanya microformat), ANDROID_MUSIC 404, next tanpa lagu
    // + signInEndpoint — isinya tidak dibuka tanpa login Google.
    // Tetap dicoba browse di bawah: bila YouTube suatu hari
    // membukanya anonim, impor langsung berhasil; bila kosong,
    // error-nya spesifik curated_ytm, bukan "coba lagi nanti".
    let curated_ytm = list_id.starts_with("RDCLAK");
    if list_id.starts_with("RD") && !curated_ytm {
        // RDAMVM/RD... lain = Mix/radio otomatis, bukan playlist tetap.
        return Err(CoreError::Import("radio_mix".to_string()));
    }
    ensure_visitor()?;
    // Album/EP YouTube Music: list OLAK5uy_... browseId-nya VL + list.
    let browse_id = if list_id.starts_with("VL") {
        list_id.to_string()
    } else {
        format!("VL{list_id}")
    };
    let mut resp = post_innertube(BROWSE_URL, &WEB_REMIX, json!({ "browseId": browse_id }))?;
    let name = find_playlist_title(&resp).unwrap_or_else(|| "Playlist YouTube".to_string());
    let mut songs: Vec<Song> = Vec::new();
    let mut maybe_truncated = false;
    loop {
        collect_songs(&resp, &mut songs);
        if songs.len() >= MAX_IMPORT_TRACKS {
            songs.truncate(MAX_IMPORT_TRACKS);
            maybe_truncated = find_continuation_token(&resp).is_some();
            break;
        }
        match find_continuation_token(&resp) {
            Some(token) => {
                resp = post_innertube(BROWSE_URL, &WEB_REMIX, json!({ "continuation": token }))?;
            }
            None => break,
        }
    }
    if songs.is_empty() {
        return Err(CoreError::Import(
            if curated_ytm { "curated_ytm" } else { "not_readable" }.to_string(),
        ));
    }
    let tracks = songs
        .into_iter()
        .map(|s| ImportedTrack {
            title: s.title,
            artist: s.artist,
            duration_seconds: s.duration_seconds,
            video_id: Some(s.video_id),
            thumbnail_url: s.thumbnail_url,
        })
        .collect();
    Ok(ImportedPlaylist {
        name,
        source: "YouTube Music".to_string(),
        tracks,
        maybe_truncated,
    })
}

fn fetch_playlist_impl(link: &str) -> CoreResult<ImportedPlaylist> {
    match parse_playlist_link(link) {
        Some(PlaylistLink::Spotify(id)) => fetch_spotify_playlist(&id),
        Some(PlaylistLink::YouTube(id)) => fetch_youtube_playlist(&id),
        None => Err(CoreError::Import("invalid_link".to_string())),
    }
}

// --- Pencocokan lagu Spotify -> hasil pencarian YouTube Music -----------

/// Judul dibersihkan untuk perbandingan: buang "(feat. …)", "[…]",
/// akhiran " - Remastered …"/" - Single Version" dsb.
fn clean_title(s: &str) -> String {
    let mut t = s.to_string();
    for (open, close) in [('(', ')'), ('[', ']')] {
        loop {
            let Some(a) = t.find(open) else { break };
            let Some(b) = t[a..].find(close).map(|q| a + q) else { break };
            let inner = t[a + 1..b].to_lowercase();
            if inner.contains("feat") || inner.contains("ft.") || inner.contains("with ") {
                t.replace_range(a..=b, " ");
            } else {
                break;
            }
        }
    }
    let lower = t.to_lowercase();
    for kw in [" feat.", " feat ", " ft.", " featuring "] {
        if let Some(p) = lower.find(kw) {
            t.truncate(p);
            break;
        }
    }
    if let Some(p) = t.find(" - ") {
        let tail = t[p + 3..].to_lowercase();
        if ["remaster", "single version", "radio edit", "album version", "mono", "stereo"]
            .iter()
            .any(|k| tail.contains(k))
        {
            t.truncate(p);
        }
    }
    normalize(&t)
}

fn token_dice(a: &str, b: &str) -> f64 {
    let sa: std::collections::HashSet<&str> = a.split_whitespace().collect();
    let sb: std::collections::HashSet<&str> = b.split_whitespace().collect();
    if sa.is_empty() || sb.is_empty() {
        return 0.0;
    }
    let inter = sa.intersection(&sb).count() as f64;
    2.0 * inter / (sa.len() + sb.len()) as f64
}

fn text_sim(want: &str, got: &str) -> f64 {
    if want.is_empty() || got.is_empty() {
        return 0.0;
    }
    if want == got {
        return 1.0;
    }
    if got.contains(want) || want.contains(got) {
        return 0.92;
    }
    token_dice(want, got)
}

/// Skor 0..1 kandidat terhadap lagu sumber: judul 55%, artis 30%,
/// durasi 15%. Kandidat karaoke/cover/live/remix/sped-up dsb. yang
/// tidak diminta judul sumber kena penalti besar.
fn match_score(title: &str, artist: &str, duration: u32, cand: &Song) -> f64 {
    let want_title = clean_title(title);
    let got_title = clean_title(&cand.title);
    let title_sim = text_sim(&want_title, &got_title);
    // Artis: cocok bila salah satu nama sumber muncul di artis kandidat
    // (atau sebaliknya); nama kanal "X - Topic" dinormalisasi biasa saja.
    let want_artist = normalize(artist);
    let got_artist = normalize(&cand.artist);
    let mut artist_sim = text_sim(&want_artist, &got_artist);
    for part in artist.split([',', '&']) {
        let p = normalize(part.trim());
        if p.len() >= 3 && (got_artist.contains(&p) || (!got_artist.is_empty() && p.contains(&got_artist))) {
            artist_sim = artist_sim.max(0.95);
        }
    }
    if want_artist.is_empty() {
        artist_sim = 0.5;
    }
    let dur_sim = if duration == 0 || cand.duration_seconds == 0 {
        0.5
    } else {
        let diff = (duration as i64 - cand.duration_seconds as i64).abs();
        match diff {
            0..=2 => 1.0,
            3..=5 => 0.9,
            6..=10 => 0.7,
            11..=20 => 0.4,
            _ => 0.05,
        }
    };
    let mut score = 0.55 * title_sim + 0.30 * artist_sim + 0.15 * dur_sim;
    let raw_want = normalize(title);
    let raw_got = normalize(&cand.title);
    for bad in [
        "karaoke", "cover", "live", "remix", "sped up", "slowed", "nightcore",
        "instrumental", "8d audio", "lyric video", "official video",
    ] {
        if raw_got.contains(bad) && !raw_want.contains(bad) {
            score -= 0.22;
        }
    }
    score
}

/// Kandidat terbaik bila cukup yakin (skor >= 0,62 dan judul mirip);
/// None = jujur gagal, bukan asal pilih hasil pertama.
fn pick_match(title: &str, artist: &str, duration: u32, candidates: &[Song]) -> Option<Song> {
    let mut best: Option<(f64, &Song)> = None;
    for cand in candidates {
        let score = match_score(title, artist, duration, cand);
        if best.map(|(s, _)| score > s).unwrap_or(true) {
            best = Some((score, cand));
        }
    }
    let (score, song) = best?;
    let title_sim = text_sim(&clean_title(title), &clean_title(&song.title));
    if score >= 0.62 && title_sim >= 0.5 {
        Some(song.clone())
    } else {
        None
    }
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
/// selain itu lirik polos YouTube Music (InnerTube anonim). Untuk lagu
/// lokal kirim video_id kosong (atau "local:..."): InnerTube dilewati,
/// lirik murni LRCLIB dari judul/artis file. Error bila memang tidak
/// tersedia — lirik tidak pernah dikarang. Blocking — IO.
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

/// Seperti `lyrics`, tapi membuang negative-cache lagu ini dulu
/// supaya sumber ditanya ulang (tombol "coba lagi" WaveList Web
/// sesudah lirik pernah dinyatakan tidak tersedia). Sengaja BUKAN
/// ekspor UniFFI: hanya dipakai helper web, binding Android/desktop
/// tidak berubah. Blocking — thread IO.
pub fn lyrics_fresh(
    video_id: String,
    title: String,
    artist: String,
    duration_seconds: u32,
) -> CoreResult<Lyrics> {
    let (video_id, title, artist) = (video_id.trim(), title.trim(), artist.trim());
    let key = lyrics_cache_key(video_id, title, artist, duration_seconds);
    if let Ok(mut cache) = lyrics_negative_cache().lock() {
        cache.remove(&key);
    }
    lyrics_impl(video_id, title, artist, duration_seconds)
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

/// Ambil daftar lagu playlist publik dari link Spotify / YouTube /
/// YouTube Music (maks 200 lagu). Blocking — panggil dari thread IO.
/// Lagu YouTube membawa video_id asli; lagu Spotify harus dicocokkan
/// lewat search_songs + match_imported_track.
#[uniffi::export]
pub fn fetch_playlist(link: String) -> CoreResult<ImportedPlaylist> {
    fetch_playlist_impl(link.trim())
}

/// Pilih hasil pencarian yang paling cocok untuk satu lagu sumber
/// (skor judul+artis+durasi). None bila tidak ada yang cukup yakin.
#[uniffi::export]
pub fn match_imported_track(
    title: String,
    artist: String,
    duration_seconds: u32,
    candidates: Vec<Song>,
) -> Option<Song> {
    pick_match(title.trim(), artist.trim(), duration_seconds, &candidates)
}

/// Resolve dengan tujuan eksplisit: Download hanya mencoba klien
/// file-penuh (VISIONOS, IOS_PRODUCER) — ANDROID_VR/IOS yang hanya
/// melayani 1 MiB pertama tidak pernah dicoba untuk unduhan.
/// excluded_clients_csv seperti resolve_stream_excluding_many_quality.
/// Blocking — thread IO.
#[uniffi::export]
pub fn resolve_stream_purpose(
    video_id: String,
    excluded_clients_csv: String,
    quality: AudioQuality,
    purpose: ResolvePurpose,
) -> CoreResult<StreamInfo> {
    let excluded: Vec<&str> = excluded_clients_csv
        .split(',')
        .map(|c| c.trim())
        .filter(|c| !c.is_empty())
        .collect();
    resolve_purpose_impl(video_id.trim(), &excluded, quality, purpose)
}

/// Kurasi kandidat radio/antrean: dedup videoId + versi lagu,
/// tolak judul sama dengan [exclude_songs] (lagu pemicu/baru
/// diputar/antrean saat ini) dan duplikat judul dalam satu batch
/// (beda penyanyi tetap judul sama), buang exclude/hidden (id +
/// artis), filter durasi 60–600 dtk (0 = tidak diketahui, lolos),
/// maks 2 lagu per artis per jendela 10 dan spacing artis sama
/// >= 3 bila memungkinkan. Bila kandidat judul-berbeda habis
/// sampai hasil < 3 lagu, dilonggarkan bertahap (duplikat judul,
/// lalu judul pemicu) supaya antrean tidak kosong; lagu sama
/// persis tidak pernah masuk dua kali.
#[uniffi::export]
pub fn curate_songs(
    candidates: Vec<Song>,
    exclude_ids: Vec<String>,
    exclude_songs: Vec<Song>,
    hidden_ids: Vec<String>,
    hidden_artists: Vec<String>,
    limit: u32,
) -> Vec<Song> {
    algo::curate_songs_impl(
        candidates,
        &exclude_ids,
        &exclude_songs,
        &hidden_ids,
        &hidden_artists,
        limit,
    )
}

/// Antrean konteks hasil pencarian sesudah lagu di
/// [selected_index] dipilih: sisa antrean dibuang yang berkunci
/// judul sama dengan lagu terpilih dan duplikat kunci judul
/// sesamanya, urutan hasil cari lain dipertahankan. Hanya untuk
/// konteks pencarian — playlist buatan pengguna tidak diubah.
#[uniffi::export]
pub fn search_queue_context(songs: Vec<Song>, selected_index: u32) -> Vec<Song> {
    algo::search_queue_context_impl(songs, selected_index as usize)
}

/// Kunci judul ternormalisasi satu lagu (feat/official/cover/
/// karaoke/live/remaster/kurung sampah dibuang, diakritik +
/// kapital dilipat). Dipakai helper web supaya antrean pencarian
/// web memakai normalisasi yang sama persis dengan core.
#[uniffi::export]
pub fn song_title_key(song: Song) -> String {
    algo::title_key(&song)
}

/// Shuffle bag: permutasi semua lagu selain current_id,
/// deterministik per seed (seed sama = urutan sama), artis sama
/// dihindari beruntun sebisa mungkin.
#[uniffi::export]
pub fn shuffle_bag(songs: Vec<Song>, current_id: String, seed: u64) -> Vec<Song> {
    algo::shuffle_bag_impl(songs, current_id.trim(), seed)
}

/// Bobot seed Mix Harian: 1 + liked 6 + min(play_count, 20) x 0,8
/// dengan komponen play_count meluruh half-life 30 hari menurut
/// age_days (hari sejak terakhir diputar).
#[uniffi::export]
pub fn mix_seed_weight(liked: bool, play_count: u32, age_days: f64) -> f64 {
    algo::mix_seed_weight_impl(liked, play_count, age_days)
}

/// Campur grup Mix Harian round-robin berbobot (weight menentukan
/// urutan/prioritas grup): dedup judul (judul sama dengan seed di
/// [exclude_songs] dan duplikat judul dalam batch ditolak), batas
/// artis + spacing seperti curate_songs, hidden dibuang, lagu
/// yesterday_ids dikecualikan kecuali hasil < limit/2 lalu boleh
/// masuk belakangan.
#[uniffi::export]
pub fn daily_mix_blend(
    groups: Vec<MixGroup>,
    yesterday_ids: Vec<String>,
    exclude_songs: Vec<Song>,
    hidden_ids: Vec<String>,
    hidden_artists: Vec<String>,
    limit: u32,
) -> Vec<MixPick> {
    algo::daily_mix_blend_impl(
        groups,
        &yesterday_ids,
        &exclude_songs,
        &hidden_ids,
        &hidden_artists,
        limit,
    )
}

/// Rencana chunk terjemahan: dedup baris unik, chunk <= 480 char
/// dan <= 24 baris unik, indices = semua indeks kemunculan baris
/// chunk itu (dikelompokkan per baris unik, urutan baris di text).
#[uniffi::export]
pub fn plan_translation_chunks(lines: Vec<String>) -> Vec<TranslationChunk> {
    algo::plan_translation_chunks_impl(&lines)
}

/// Terjemahkan satu chunk (baris digabung "\n") ke target_lang:
/// MyMemory dulu, Google gtx cadangan, timeout ketat per penyedia.
/// Jumlah baris hasil wajib sejajar; bila tidak, error supaya
/// pemanggil fallback per baris. Blocking — thread IO.
#[uniffi::export]
pub fn translate_chunk(text: String, target_lang: String) -> CoreResult<String> {
    translate::translate_chunk_impl(&text, &target_lang)
}

/// Romanisasi satu baris lirik (Hangul/Kana/Kiril/Arab). String
/// kosong bila baris tidak mengandung aksara yang didukung.
#[uniffi::export]
pub fn romanize_line(text: String) -> String {
    romanize::romanize_line_impl(&text)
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

/// Sesi anonim baru: buang visitorData + semua URL stream ter-cache.
/// Dipakai tangga retry unduhan sesudah 403 beruntun — URL googlevideo
/// terikat sesi/IP saat resolve, jadi pindah jaringan (WiFi<->data)
/// atau sesi yang ditandai bot membuat URL lama ditolak walau belum
/// kedaluwarsa; resolve segar dengan visitor baru adalah obatnya.
/// Visitor baru diambil malas pada request InnerTube berikutnya.
#[uniffi::export]
pub fn refresh_session() {
    if let Ok(mut slot) = visitor_data().lock() {
        *slot = None;
    }
    if let Ok(mut cache) = stream_cache().lock() {
        cache.clear();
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
    fn innertube_id_skips_local_songs() {
        // Lagu lokal tidak boleh ditanyakan ke InnerTube.
        assert_eq!(innertube_id(""), None);
        assert_eq!(innertube_id("   "), None);
        assert_eq!(innertube_id("local:12345"), None);
        assert_eq!(innertube_id("_BJpBN9ZReQ"), Some("_BJpBN9ZReQ"));
        assert_eq!(innertube_id("  _BJpBN9ZReQ "), Some("_BJpBN9ZReQ"));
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
            json!({"trackName":"Evaluasi","artistName":"Hindia","duration":240.0,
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
    fn clean_lyrics_title_and_first_artist() {
        assert_eq!(clean_lyrics_title("Sesi Potret (feat. Ari Lesmana)"), "Sesi Potret");
        assert_eq!(clean_lyrics_title("Bohemian Rhapsody (Remastered 2011)"), "Bohemian Rhapsody");
        assert_eq!(clean_lyrics_title("Teh Hijau (Official Audio)"), "Teh Hijau");
        assert_eq!(clean_lyrics_title("Stay feat. Someone"), "Stay");
        assert_eq!(first_artist("eńau & Ari Lesmana"), "eńau");
        assert_eq!(first_artist("The Kid LAROI, Justin Bieber"), "The Kid LAROI");
        assert_eq!(first_artist("Lady Gaga, Bruno Mars"), "Lady Gaga");
    }

    #[test]
    fn pick_lrclib_tiered_duration_and_variants() {
        // Durasi beda 25 dtk tapi judul+artis persis: diterima tier longgar.
        let cands = vec![json!({"trackName":"Sial","artistName":"Mahalini","duration":244.0,
            "syncedLyrics":"[00:01.00] sial"})];
        assert!(pick_lrclib(&cands, "Sial (Official Audio)", "Mahalini", 219).is_some());
        // Beda 60 dtk: tetap ditolak.
        assert!(pick_lrclib(&cands, "Sial", "Mahalini", 184).is_none());
        // Judul feat. cocok dengan kandidat polos.
        let cands2 = vec![json!({"trackName":"Sesi Potret","artistName":"enau","duration":243.0,
            "syncedLyrics":"[00:01.00] potret"})];
        assert!(pick_lrclib(&cands2, "Sesi Potret (feat. Ari Lesmana)", "eńau & Ari Lesmana", 243).is_some());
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

    #[test]
    fn pick_audio_aac_modes() {
        // Set format khas VISIONOS: Opus 249/250/251 + AAC 139/140.
        let resp = json!({"streamingData": {"expiresInSeconds": "21540", "adaptiveFormats": [
            {"itag": 249, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 49634, "url": "https://x/249"},
            {"itag": 250, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 70057, "url": "https://x/250"},
            {"itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 145630, "url": "https://x/251"},
            {"itag": 139, "mimeType": "audio/mp4; codecs=\"mp4a.40.5\"", "bitrate": 48190, "url": "https://x/139"},
            {"itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 131099, "url": "https://x/140"}
        ]}});
        // Aac = 140 (~128k), AacSaver = 139 (~48k); Opus tidak pernah
        // dipilih walau bitrate-nya lebih dekat/lebih besar.
        let aac = pick_audio(&resp, &VISIONOS, AudioQuality::Aac).unwrap();
        assert_eq!(aac.itag, 140);
        assert!(aac.mime_type.starts_with("audio/mp4"));
        let aac_saver = pick_audio(&resp, &VISIONOS, AudioQuality::AacSaver).unwrap();
        assert_eq!(aac_saver.itag, 139);
        assert_eq!(AudioQuality::Aac.cache_tag(), "aac");
        assert_eq!(AudioQuality::AacSaver.cache_tag(), "aacsaver");
        assert_eq!(AudioQuality::Aac.target_bitrate(), Some(128_000));
        assert_eq!(AudioQuality::AacSaver.target_bitrate(), Some(48_000));

        // Cadangan: hanya satu AAC tersedia -> varian lain memakainya.
        let only_139 = json!({"streamingData": {"adaptiveFormats": [
            {"itag": 251, "mimeType": "audio/webm", "bitrate": 145630, "url": "https://x/251"},
            {"itag": 139, "mimeType": "audio/mp4", "bitrate": 48190, "url": "https://x/139"}
        ]}});
        assert_eq!(pick_audio(&only_139, &VISIONOS, AudioQuality::Aac).unwrap().itag, 139);
        let only_140 = json!({"streamingData": {"adaptiveFormats": [
            {"itag": 249, "mimeType": "audio/webm", "bitrate": 49634, "url": "https://x/249"},
            {"itag": 140, "mimeType": "audio/mp4", "bitrate": 131099, "url": "https://x/140"}
        ]}});
        assert_eq!(pick_audio(&only_140, &VISIONOS, AudioQuality::AacSaver).unwrap().itag, 140);

        // Tanpa AAC sama sekali (atau AAC-nya cuma signatureCipher):
        // None, supaya klien berikut dicoba — bukan jatuh ke Opus.
        let opus_only = json!({"streamingData": {"adaptiveFormats": [
            {"itag": 249, "mimeType": "audio/webm", "bitrate": 49634, "url": "https://x/249"},
            {"itag": 251, "mimeType": "audio/webm", "bitrate": 145630, "url": "https://x/251"},
            {"itag": 140, "mimeType": "audio/mp4", "bitrate": 131099, "signatureCipher": "s=abc"}
        ]}});
        assert!(pick_audio(&opus_only, &VISIONOS, AudioQuality::Aac).is_none());
        assert!(pick_audio(&opus_only, &VISIONOS, AudioQuality::AacSaver).is_none());
        // Kualitas bebas-codec tidak ikut berubah.
        assert_eq!(pick_audio(&opus_only, &VISIONOS, AudioQuality::High).unwrap().itag, 251);
    }

    #[test]
    fn playlist_link_forms() {
        let spotify = |l: &str| match parse_playlist_link(l) {
            Some(PlaylistLink::Spotify(id)) => id,
            _ => panic!("bukan spotify: {l}"),
        };
        assert_eq!(spotify("https://open.spotify.com/playlist/6YQTSB9FfIYYX21cYmyEjJ?si=abc"),
                   "6YQTSB9FfIYYX21cYmyEjJ");
        assert_eq!(spotify("https://open.spotify.com/intl-id/playlist/37i9dQZF1DXcBWIGoYBM5M"),
                   "37i9dQZF1DXcBWIGoYBM5M");
        assert_eq!(spotify("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"),
                   "37i9dQZF1DXcBWIGoYBM5M");
        let yt = |l: &str| match parse_playlist_link(l) {
            Some(PlaylistLink::YouTube(id)) => id,
            _ => panic!("bukan youtube: {l}"),
        };
        assert_eq!(yt("https://music.youtube.com/playlist?list=PL4fGSI1pDJn4lW6MJA2q37CfnraqAizqE"),
                   "PL4fGSI1pDJn4lW6MJA2q37CfnraqAizqE");
        assert_eq!(yt("https://www.youtube.com/watch?v=abc123&list=PLYh7MdIxq4pDXC1hOH2q4qn1gUfmvbT9q"),
                   "PLYh7MdIxq4pDXC1hOH2q4qn1gUfmvbT9q");
        // Tempelan dari chat sering membawa titik/koma/kurung di akhir
        // (screenshot Bos 21 Des 2026: URL berakhir titik) — id harus
        // tetap bersih, parameter ekstra dibuang.
        assert_eq!(yt("https://music.youtube.com/playlist?list=RDCLAK5uy_m5qG4ExqLirXAM7qVrS."),
                   "RDCLAK5uy_m5qG4ExqLirXAM7qVrS");
        assert_eq!(yt("cek ini https://music.youtube.com/playlist?list=PL4fGSI1pDJn4lW6MJA2q37CfnraqAizqE&si=xyz, bagus"),
                   "PL4fGSI1pDJn4lW6MJA2q37CfnraqAizqE");
        assert_eq!(spotify("https://open.spotify.com/playlist/6YQTSB9FfIYYX21cYmyEjJ."),
                   "6YQTSB9FfIYYX21cYmyEjJ");
        assert!(parse_playlist_link("https://open.spotify.com/track/abc").is_none());
        assert!(parse_playlist_link("halo dunia").is_none());
    }

    #[test]
    fn spotify_embed_fixture() {
        let html = r#"<html><script id="__NEXT_DATA__" type="application/json">
        {"props":{"pageProps":{"state":{"data":{"entity":{
          "name":"Top Hits Indonesia",
          "trackList":[
            {"title":"Teh Hijau","subtitle":"Tulus","duration":223935,"entityType":"track"},
            {"title":"Sesi Potret","subtitle":"eńau, Ari Lesmana","duration":251667,"entityType":"track"},
            {"title":"Episode 1","subtitle":"Podcast","duration":1000,"entityType":"episode"}
          ]}}}}}}
        </script></html>"#;
        let pl = parse_spotify_embed(html).expect("embed terbaca");
        assert_eq!(pl.name, "Top Hits Indonesia");
        assert_eq!(pl.tracks.len(), 2);
        assert_eq!(pl.tracks[0].duration_seconds, 224);
        assert_eq!(pl.tracks[1].artist, "eńau, Ari Lesmana");
        assert!(!pl.maybe_truncated);
        assert!(parse_spotify_embed("<html>tanpa data</html>").is_err());
    }

    #[test]
    fn match_scoring_picks_real_song_not_cover() {
        let mk = |id: &str, title: &str, artist: &str, dur: u32| Song {
            video_id: id.to_string(),
            title: title.to_string(),
            artist: artist.to_string(),
            album: None,
            duration_seconds: dur,
            thumbnail_url: None,
        };
        let cands = vec![
            mk("cover", "Evaluasi (Cover)", "Kanal Cover", 197),
            mk("karaoke", "Evaluasi Karaoke", "Karaoke Indo", 197),
            mk("asli", "Evaluasi", "Hindia", 198),
            mk("lain", "Secukupnya", "Hindia", 209),
        ];
        let picked = pick_match("Evaluasi", "Hindia", 197, &cands).expect("ada yang cocok");
        assert_eq!(picked.video_id, "asli");
        // Lagu yang memang tidak ada: jujur None, bukan asal pilih.
        assert!(pick_match("Judul Antah Berantah Xyz", "Artis Xyz", 123, &cands).is_none());
        // Judul Spotify ber-feat cocok dengan judul polos YTM.
        let feat = vec![mk("x", "Sesi Potret", "eńau, Ari Lesmana", 252)];
        assert!(pick_match("Sesi Potret (feat. Ari Lesmana)", "eńau, Ari Lesmana", 252, &feat).is_some());
    }
    #[test]
    fn thumbnail_dikecilkan_bila_bisa() {
        assert_eq!(
            shrink_thumbnail("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj"),
            "https://lh3.googleusercontent.com/abc=w226-h226-l90-rj"
        );
        assert_eq!(
            shrink_thumbnail("https://lh3.googleusercontent.com/abc=w1200-h630-p"),
            "https://lh3.googleusercontent.com/abc=w226-h119-p"
        );
        assert_eq!(
            shrink_thumbnail("https://yt3.ggpht.com/abc=s176-c-k"),
            "https://yt3.ggpht.com/abc=s176-c-k"
        );
        assert_eq!(
            shrink_thumbnail("https://yt3.ggpht.com/abc=s544-c-k"),
            "https://yt3.ggpht.com/abc=s226-c-k"
        );
        // Tanpa pola resize: apa adanya.
        assert_eq!(
            shrink_thumbnail("https://i.ytimg.com/vi/abc/hqdefault.jpg"),
            "https://i.ytimg.com/vi/abc/hqdefault.jpg"
        );
        assert_eq!(shrink_thumbnail("https://img/big"), "https://img/big");
    }

    #[test]
    fn search_dedup_versi_dan_reranking() {
        let mk = |id: &str, title: &str, artist: &str, dur: u32| Song {
            video_id: id.to_string(),
            title: title.to_string(),
            artist: artist.to_string(),
            album: None,
            duration_seconds: dur,
            thumbnail_url: None,
        };
        let hasil = rerank_search("teh hijau tulus", vec![
            mk("cover", "Teh Hijau (Cover)", "Kanal Cover", 224),
            mk("album", "Teh Hijau", "Tulus", 224),
            mk("single", "Teh Hijau", "Tulus - Topic", 225),
            mk("karaoke", "Teh Hijau Karaoke", "Karaoke Indo", 224),
            mk("live", "Teh Hijau (Live)", "Tulus", 300),
            mk("lain", "Monokrom", "Tulus", 210),
        ]);
        let ids: Vec<&str> = hasil.iter().map(|s| s.video_id.as_str()).collect();
        // Asli di atas, versi album/single terdedup jadi satu,
        // cover/karaoke kena penalti turun.
        assert!(ids[0] == "album" || ids[0] == "single", "hasil: {ids:?}");
        assert_eq!(ids.iter().filter(|id| **id == "album" || **id == "single").count(), 1);
        assert!(ids.iter().position(|id| *id == "cover").unwrap() > 0);
        assert!(ids.iter().position(|id| *id == "karaoke").unwrap() > 0);
        // Query memang mencari cover: tidak ada penalti cover.
        let hasil_cover = rerank_search("teh hijau cover", vec![
            mk("cover", "Teh Hijau (Cover)", "Kanal Cover", 224),
            mk("asli", "Teh Hijau", "Tulus", 224),
        ]);
        assert_eq!(hasil_cover[0].video_id, "cover");
        // Hasil kosong tetap kosong.
        assert!(rerank_search("apa pun", vec![]).is_empty());
    }

    #[test]
    fn serde_record_baru_camel_case() {
        let group = MixGroup {
            songs: vec![],
            reason_key: "liked".into(),
            reason_artist: "Tulus".into(),
            weight: 7.0,
        };
        let v = serde_json::to_value(&group).unwrap();
        assert_eq!(v["reasonKey"], json!("liked"));
        assert_eq!(v["reasonArtist"], json!("Tulus"));
        let chunk: TranslationChunk =
            serde_json::from_value(json!({"indices": [0, 3], "text": "satu"})).unwrap();
        assert_eq!(chunk.indices, vec![0, 3]);
        assert_eq!(
            serde_json::to_value(ResolvePurpose::Download).unwrap(),
            json!("download")
        );
        // Klien unduhan tidak pernah ANDROID_VR/IOS.
        let download: Vec<&str> = resolve_clients(ResolvePurpose::Download, &[])
            .iter().map(|p| p.name).collect();
        assert_eq!(download, vec!["VISIONOS", "IOS_PRODUCER"]);
        let play: Vec<&str> = resolve_clients(ResolvePurpose::Play, &["VISIONOS"])
            .iter().map(|p| p.name).collect();
        assert_eq!(play, vec!["IOS_PRODUCER", "ANDROID_VR", "IOS"]);
    }

    #[test]
    fn serde_camel_case_untuk_desktop() {
        let song = Song {
            video_id: "abc".into(), title: "T".into(), artist: "A".into(),
            album: None, duration_seconds: 197, thumbnail_url: None,
        };
        let v = serde_json::to_value(&song).unwrap();
        assert_eq!(v["videoId"], json!("abc"));
        assert_eq!(v["durationSeconds"], json!(197));
        assert_eq!(v["thumbnailUrl"], Value::Null);
        let back: Song = serde_json::from_value(v).unwrap();
        assert_eq!(back.video_id, "abc");
        assert_eq!(serde_json::to_value(AudioQuality::UltraSaver).unwrap(), json!("ultraSaver"));
        let pl: ImportedPlaylist = serde_json::from_value(json!({
            "name": "P", "source": "Spotify", "maybeTruncated": true,
            "tracks": [{"title": "T", "artist": "A", "durationSeconds": 10,
                        "videoId": null, "thumbnailUrl": null}]
        })).unwrap();
        assert!(pl.maybe_truncated);
        assert_eq!(pl.tracks[0].duration_seconds, 10);
    }
}
