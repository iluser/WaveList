//! Helper bersama backend desktop (tanpa dependensi Tauri, supaya bisa
//! dipakai juga oleh bin `proxy-probe`).

use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::OnceLock;
use std::time::Duration;

use sha2::{Digest, Sha256};
use wavelist_core::AudioQuality;

/// Client HTTP bersama. Timeout total cukup longgar untuk satu chunk
/// 512 KB / satu permintaan API; unduhan besar berjalan per chunk,
/// bukan satu request raksasa (anti-throttle googlevideo).
pub fn http() -> &'static reqwest::blocking::Client {
    static CLIENT: OnceLock<reqwest::blocking::Client> = OnceLock::new();
    CLIENT.get_or_init(|| {
        reqwest::blocking::Client::builder()
            .connect_timeout(Duration::from_secs(10))
            .timeout(Duration::from_secs(60))
            .pool_max_idle_per_host(4)
            .build()
            .expect("client HTTP gagal dibuat")
    })
}

/// Kualitas dari frontend: "high" | "saver" | "ultra" | "aac" |
/// "aacsaver" (juga menerima "ultraSaver"/"aacSaver"/"aac_saver"/
/// huruf besar). Tidak dikenal = High, bukan error — pemutaran
/// tidak boleh gagal gara-gara label.
pub fn parse_quality(s: &str) -> AudioQuality {
    match s
        .trim()
        .to_ascii_lowercase()
        .replace(['_', '-'], "")
        .as_str()
    {
        "saver" => AudioQuality::Saver,
        "ultra" | "ultrasaver" => AudioQuality::UltraSaver,
        "aac" => AudioQuality::Aac,
        "aacsaver" => AudioQuality::AacSaver,
        _ => AudioQuality::High,
    }
}

pub fn quality_tag(q: AudioQuality) -> &'static str {
    match q {
        AudioQuality::High => "high",
        AudioQuality::Saver => "saver",
        AudioQuality::UltraSaver => "ultra",
        AudioQuality::Aac => "aac",
        AudioQuality::AacSaver => "aacsaver",
    }
}

/// videoId yang aman dipakai sebagai nama file / segmen path proxy.
/// Id YouTube hanya [A-Za-z0-9_-]; apa pun di luar itu ditolak supaya
/// tidak ada path traversal lewat `../`.
pub fn valid_video_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 64
        && id
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
}

pub fn sha256_hex(bytes: &[u8]) -> String {
    let mut h = Sha256::new();
    h.update(bytes);
    h.finalize().iter().map(|b| format!("{b:02x}")).collect()
}

/// Tulis file atomik: tulis ke `<nama>.tmp` di folder yang sama, fsync,
/// lalu rename menimpa tujuan. Pembaca tidak pernah melihat file separuh.
pub fn atomic_write(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|_| err_code("file_write"))?;
    }
    let tmp = tmp_sibling(path);
    {
        let mut f = fs::File::create(&tmp).map_err(|_| err_code("file_write"))?;
        f.write_all(bytes).map_err(|_| err_code("file_write"))?;
        // fsync wajib sebelum rename: rename tanpa flush bisa
        // meninggalkan file kosong/separuh sesudah crash/listrik mati.
        f.sync_all().map_err(|_| err_code("file_write"))?;
    }
    fs::rename(&tmp, path).map_err(|_| {
        let _ = fs::remove_file(&tmp);
        err_code("file_rename")
    })?;
    sync_parent_dir(path);
    Ok(())
}

/// fsync direktori induk sesudah rename (Unix) supaya entri nama
/// baru ikut awet; Windows tidak punya padanan sederhana, dilewati.
pub fn sync_parent_dir(path: &Path) {
    #[cfg(unix)]
    {
        if let Some(parent) = path.parent() {
            if let Ok(dir) = fs::File::open(parent) {
                let _ = dir.sync_all();
            }
        }
    }
    #[cfg(not(unix))]
    let _ = path;
}

fn tmp_sibling(path: &Path) -> PathBuf {
    use std::sync::atomic::{AtomicU64, Ordering};
    static COUNTER: AtomicU64 = AtomicU64::new(0);
    let name = path
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_else(|| "file".to_string());
    let n = COUNTER.fetch_add(1, Ordering::Relaxed);
    path.with_file_name(format!(".{name}.tmp-{}-{n}", std::process::id()))
}

pub fn read_json(path: &Path) -> Option<serde_json::Value> {
    let text = fs::read_to_string(path).ok()?;
    serde_json::from_str(&text).ok()
}

/// URL-encode satu segmen query (RFC 3986 unreserved dibiarkan).
pub fn urlencode(s: &str) -> String {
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

#[cfg(windows)]
#[link(name = "bcrypt")]
extern "system" {
    fn BCryptGenRandom(alg: *mut std::ffi::c_void, buf: *mut u8, len: u32, flags: u32) -> i32;
}

/// Byte acak dari CSPRNG sistem operasi (0.3.0): /dev/urandom di
/// Unix, BCryptGenRandom di Windows. Gagal = Err jujur, TIDAK jatuh
/// ke entropi lemah waktu/pid seperti versi lama.
pub fn os_random_bytes(buf: &mut [u8]) -> Result<(), String> {
    #[cfg(windows)]
    {
        // BCryptGenRandom dengan handle algoritma null +
        // BCRYPT_USE_SYSTEM_PREFERRED_RNG (0x2): RNG sistem.
        let status = unsafe {
            BCryptGenRandom(
                std::ptr::null_mut(),
                buf.as_mut_ptr(),
                buf.len() as u32,
                0x0000_0002,
            )
        };
        if status != 0 {
            return Err(err_code("internal"));
        }
        Ok(())
    }
    #[cfg(not(windows))]
    {
        use std::io::Read;
        let mut f = fs::File::open("/dev/urandom").map_err(|_| err_code("internal"))?;
        f.read_exact(buf).map_err(|_| err_code("internal"))
    }
}

/// Token acak hex 128-bit untuk path proxy lokal, dari CSPRNG OS.
pub fn random_token() -> Result<String, String> {
    let mut bytes = [0u8; 16];
    os_random_bytes(&mut bytes)?;
    Ok(bytes.iter().map(|b| format!("{b:02x}")).collect())
}

// ---------------------------------------------------------------------------
// Kode error terstruktur (0.3.0, bahasa penuh): backend TIDAK lagi
// mengirim kalimat Indonesia ke frontend. Semua error yang bisa
// sampai ke UI berbentuk `WLERR:<kode>` atau `WLERR:<kode>:<detail>`
// (detail hanya data netral bahasa: angka status, nama klien).
// Frontend memetakan kode -> string bahasa aktif (lihat errMsg di
// main.ts + kamus i18n). Komentar/log internal tetap Indonesia.
// ---------------------------------------------------------------------------

pub fn err_code(code: &str) -> String {
    format!("WLERR:{code}")
}

pub fn err_code_detail(code: &str, detail: &str) -> String {
    // Detail tidak boleh mengandung pemisah/baris baru.
    let clean: String = detail
        .chars()
        .filter(|c| *c != ':' && *c != '|' && !c.is_control())
        .take(80)
        .collect();
    if clean.is_empty() {
        err_code(code)
    } else {
        format!("WLERR:{code}:{clean}")
    }
}

/// Petakan error inti bersama ke kode; teks mentah core (Indonesia)
/// tidak diteruskan ke UI. Untuk HTTP, status 3 digit pertama yang
/// muncul di pesan dipertahankan sebagai detail netral.
pub fn core_err_code(e: &wavelist_core::CoreError) -> String {
    use wavelist_core::CoreError;
    match e {
        CoreError::Network(_) => err_code("network"),
        CoreError::Http(msg) => match extract_http_status(msg) {
            Some(status) => err_code_detail("http_status", &status.to_string()),
            None => err_code("http_status"),
        },
        CoreError::Parse(_) => err_code("parse_response"),
        CoreError::Blocked(_) => err_code("blocked"),
        CoreError::Import(code) => match code.as_str() {
            "curated_ytm" => err_code("playlist_curated"),
            "radio_mix" => err_code("playlist_radio_mix"),
            "invalid_link" => err_code("playlist_invalid_link"),
            "spotify_not_found" => err_code("playlist_spotify_not_found"),
            _ => err_code("playlist_not_readable"),
        },
        CoreError::NoStream(_) => err_code("no_stream"),
    }
}

fn extract_http_status(msg: &str) -> Option<u16> {
    let bytes = msg.as_bytes();
    for i in 0..bytes.len().saturating_sub(2) {
        if bytes[i].is_ascii_digit()
            && bytes[i + 1].is_ascii_digit()
            && bytes[i + 2].is_ascii_digit()
        {
            let n: u16 = msg[i..i + 3].parse().ok()?;
            if (400..=599).contains(&n) {
                return Some(n);
            }
        }
    }
    None
}

/// Semaphore hitung sederhana untuk membatasi konkurensi (unduhan
/// maks 2, koneksi proxy maks 8) supaya RAM/CPU tetap kecil.
pub struct Semaphore {
    state: std::sync::Mutex<usize>,
    freed: std::sync::Condvar,
    max: usize,
}

pub struct SemaphoreGuard<'a>(&'a Semaphore);

impl Semaphore {
    pub fn new(max: usize) -> Self {
        Semaphore {
            state: std::sync::Mutex::new(0),
            freed: std::sync::Condvar::new(),
            max,
        }
    }
    pub fn acquire(&self) -> SemaphoreGuard<'_> {
        let mut used = self.state.lock().unwrap_or_else(|p| p.into_inner());
        while *used >= self.max {
            used = self.freed.wait(used).unwrap_or_else(|p| p.into_inner());
        }
        *used += 1;
        SemaphoreGuard(self)
    }
}

impl Drop for SemaphoreGuard<'_> {
    fn drop(&mut self) {
        let mut used = self.0.state.lock().unwrap_or_else(|p| p.into_inner());
        *used = used.saturating_sub(1);
        self.0.freed.notify_one();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quality_labels() {
        assert_eq!(parse_quality("high"), AudioQuality::High);
        assert_eq!(parse_quality("Saver"), AudioQuality::Saver);
        assert_eq!(parse_quality("ultra"), AudioQuality::UltraSaver);
        assert_eq!(parse_quality("ultraSaver"), AudioQuality::UltraSaver);
        assert_eq!(parse_quality("aac"), AudioQuality::Aac);
        assert_eq!(parse_quality("aacSaver"), AudioQuality::AacSaver);
        assert_eq!(parse_quality("aac_saver"), AudioQuality::AacSaver);
        assert_eq!(quality_tag(AudioQuality::Aac), "aac");
        assert_eq!(quality_tag(AudioQuality::AacSaver), "aacsaver");
        assert_eq!(parse_quality("ngawur"), AudioQuality::High);
    }

    #[test]
    fn token_csprng_shape_and_uniqueness() {
        let a = random_token().expect("token a");
        let b = random_token().expect("token b");
        assert_eq!(a.len(), 32);
        assert!(a.chars().all(|c| c.is_ascii_hexdigit()));
        assert_ne!(a, b);
    }

    #[test]
    fn error_codes_are_structured() {
        assert_eq!(err_code("network"), "WLERR:network");
        assert_eq!(
            err_code_detail("http_status", "403"),
            "WLERR:http_status:403"
        );
        assert_eq!(err_code_detail("x", "a:b\nc"), "WLERR:x:abc");
        assert_eq!(extract_http_status("HTTP 429 terlalu banyak"), Some(429));
        assert_eq!(extract_http_status("tanpa status"), None);
    }

    #[test]
    fn video_id_safety() {
        assert!(valid_video_id("_BJpBN9ZReQ"));
        assert!(!valid_video_id("../etc/passwd"));
        assert!(!valid_video_id(""));
        assert!(!valid_video_id("a/b"));
    }
}
