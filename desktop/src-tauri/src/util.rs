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

/// Kualitas dari frontend: "high" | "saver" | "ultra" (juga menerima
/// "ultraSaver"/"ultra_saver"/huruf besar). Tidak dikenal = High,
/// bukan error — pemutaran tidak boleh gagal gara-gara label.
pub fn parse_quality(s: &str) -> AudioQuality {
    match s.trim().to_ascii_lowercase().replace(['_', '-'], "").as_str() {
        "saver" => AudioQuality::Saver,
        "ultra" | "ultrasaver" => AudioQuality::UltraSaver,
        _ => AudioQuality::High,
    }
}

pub fn quality_tag(q: AudioQuality) -> &'static str {
    match q {
        AudioQuality::High => "high",
        AudioQuality::Saver => "saver",
        AudioQuality::UltraSaver => "ultra",
    }
}

/// videoId yang aman dipakai sebagai nama file / segmen path proxy.
/// Id YouTube hanya [A-Za-z0-9_-]; apa pun di luar itu ditolak supaya
/// tidak ada path traversal lewat `../`.
pub fn valid_video_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 64
        && id.chars().all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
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
        fs::create_dir_all(parent).map_err(|e| format!("buat folder {}: {e}", parent.display()))?;
    }
    let tmp = tmp_sibling(path);
    {
        let mut f = fs::File::create(&tmp)
            .map_err(|e| format!("tulis {}: {e}", tmp.display()))?;
        f.write_all(bytes).map_err(|e| format!("tulis {}: {e}", tmp.display()))?;
        f.sync_all().ok();
    }
    fs::rename(&tmp, path).map_err(|e| {
        let _ = fs::remove_file(&tmp);
        format!("rename ke {}: {e}", path.display())
    })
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

/// Token acak hex untuk path proxy lokal. Sumber entropi: waktu +
/// pid + alamat stack dicampur SHA-256; cukup untuk mencegah proses
/// lokal lain menebak URL stream (bukan rahasia kriptografis).
pub fn random_token() -> String {
    use std::time::{SystemTime, UNIX_EPOCH};
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let seed = format!("{}-{}-{:p}", nanos, std::process::id(), &nanos);
    sha256_hex(seed.as_bytes())[..32].to_string()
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
        Semaphore { state: std::sync::Mutex::new(0), freed: std::sync::Condvar::new(), max }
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
        assert_eq!(parse_quality("ngawur"), AudioQuality::High);
    }

    #[test]
    fn video_id_safety() {
        assert!(valid_video_id("_BJpBN9ZReQ"));
        assert!(!valid_video_id("../etc/passwd"));
        assert!(!valid_video_id(""));
        assert!(!valid_video_id("a/b"));
    }
}
