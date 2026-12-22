//! Penyimpanan lokal desktop: state.json (+ .bak), folder unduhan +
//! index.json, cache lirik/terjemahan. Semua di bawah app data dir
//! Tauri (Linux: ~/.local/share/com.ilwanlabs.wavelist.desktop,
//! Windows: %APPDATA%\com.ilwanlabs.wavelist.desktop).

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

use serde_json::{json, Value};
use wavelist_core::Song;

use crate::util::{atomic_write, err_code, read_json, valid_video_id};

#[derive(Clone)]
pub struct Store {
    pub data_dir: PathBuf,
}

impl Store {
    pub fn new(data_dir: PathBuf) -> Self {
        let store = Store { data_dir };
        let _ = fs::create_dir_all(store.downloads_dir());
        let _ = fs::create_dir_all(store.translation_cache_dir());
        store
    }

    pub fn state_path(&self) -> PathBuf {
        self.data_dir.join("state.json")
    }
    pub fn downloads_dir(&self) -> PathBuf {
        self.data_dir.join("downloads")
    }
    pub fn index_path(&self) -> PathBuf {
        self.downloads_dir().join("index.json")
    }
    pub fn translation_cache_dir(&self) -> PathBuf {
        self.data_dir.join("translation-cache")
    }
    pub fn audio_path(&self, video_id: &str) -> PathBuf {
        self.downloads_dir().join(format!("{video_id}.audio"))
    }
    pub fn part_path(&self, video_id: &str) -> PathBuf {
        self.downloads_dir().join(format!("{video_id}.audio.part"))
    }
    pub fn lyrics_path(&self, video_id: &str) -> PathBuf {
        self.downloads_dir().join(format!("{video_id}.lyrics.json"))
    }

    // --- state.json ---------------------------------------------------

    /// State tersimpan; {} bila belum ada. File utama rusak -> coba
    /// .bak; dua-duanya rusak -> {} (frontend mulai dari awal, bukan
    /// aplikasi gagal dibuka).
    pub fn load_state(&self) -> Value {
        if let Some(v) = read_json(&self.state_path()) {
            return v;
        }
        let bak = self.data_dir.join("state.json.bak");
        read_json(&bak).unwrap_or_else(|| json!({}))
    }

    /// Simpan atomik; versi sebelumnya dipertahankan sebagai .bak.
    pub fn save_state(&self, state: &Value) -> Result<(), String> {
        let path = self.state_path();
        if path.exists() {
            let _ = fs::copy(&path, self.data_dir.join("state.json.bak"));
        }
        let bytes = serde_json::to_vec(state).map_err(|_| err_code("internal"))?;
        atomic_write(&path, &bytes)
    }

    // --- index unduhan --------------------------------------------------
    //
    // index.json = { "<videoId>": {song, sizeBytes, hasLyrics, mime,
    // downloadedAt} }. Satu mutex global menjaga baca-ubah-tulis antar
    // thread unduhan/lirik tidak saling menimpa.

    fn index_lock() -> &'static Mutex<()> {
        static LOCK: std::sync::OnceLock<Mutex<()>> = std::sync::OnceLock::new();
        LOCK.get_or_init(|| Mutex::new(()))
    }

    pub fn load_index(&self) -> Value {
        read_json(&self.index_path())
            .filter(|v| v.is_object())
            .unwrap_or_else(|| json!({}))
    }

    fn save_index(&self, index: &Value) -> Result<(), String> {
        let bytes = serde_json::to_vec_pretty(index).map_err(|_| err_code("internal"))?;
        atomic_write(&self.index_path(), &bytes)
    }

    /// Semua unduhan yang file audionya benar-benar ada, terbaru dulu.
    /// Entri index tanpa file (dihapus manual) disembunyikan.
    pub fn list_downloads(&self) -> Vec<Value> {
        let index = self.load_index();
        let mut out: Vec<Value> = Vec::new();
        if let Some(map) = index.as_object() {
            for (video_id, entry) in map {
                if !valid_video_id(video_id) || !self.audio_path(video_id).exists() {
                    continue;
                }
                let mut e = entry.clone();
                e["hasLyrics"] = json!(self.lyrics_path(video_id).exists());
                out.push(e);
            }
        }
        out.sort_by_key(|e| {
            std::cmp::Reverse(e.get("downloadedAt").and_then(|v| v.as_i64()).unwrap_or(0))
        });
        out
    }

    pub fn download_entry(&self, video_id: &str) -> Option<Value> {
        if !valid_video_id(video_id) || !self.audio_path(video_id).exists() {
            return None;
        }
        let index = self.load_index();
        let mut entry = index.get(video_id)?.clone();
        entry["hasLyrics"] = json!(self.lyrics_path(video_id).exists());
        Some(entry)
    }

    pub fn upsert_download(
        &self,
        song: &Song,
        size_bytes: u64,
        mime: &str,
    ) -> Result<Value, String> {
        let _guard = Self::index_lock().lock().unwrap_or_else(|p| p.into_inner());
        let mut index = self.load_index();
        let entry = json!({
            "song": serde_json::to_value(song).map_err(|_| err_code("internal"))?,
            "sizeBytes": size_bytes,
            "hasLyrics": self.lyrics_path(&song.video_id).exists(),
            "mime": mime,
            "downloadedAt": now_ms(),
        });
        index[song.video_id.clone()] = entry.clone();
        self.save_index(&index)?;
        Ok(entry)
    }

    pub fn mark_lyrics(&self, video_id: &str) {
        let _guard = Self::index_lock().lock().unwrap_or_else(|p| p.into_inner());
        let mut index = self.load_index();
        if let Some(entry) = index.get_mut(video_id) {
            entry["hasLyrics"] = json!(true);
            let _ = self.save_index(&index);
        }
    }

    // --- penyimpanan & data (Pengaturan, Tahap C) ---------------------
    //
    // Tiga angka yang ditampilkan ke pengguna:
    // - unduhan: seluruh folder downloads/ (audio + lirik offline +
    //   index + file .part yang belum selesai);
    // - cache: cache terjemahan lirik + file .part basi (bukan yang
    //   sedang diunduh) — aman dihapus, dibuat lagi saat dibutuhkan;
    // - total: seluruh folder data aplikasi.
    // Cache webview bawaan OS tidak dikelola aplikasi dan tidak
    // ikut dihitung/dihapus di sini.

    fn dir_size(dir: &Path) -> u64 {
        let mut total: u64 = 0;
        let Ok(entries) = fs::read_dir(dir) else {
            return 0;
        };
        for entry in entries.flatten() {
            let Ok(meta) = entry.metadata() else {
                continue;
            };
            if meta.is_dir() {
                total += Self::dir_size(&entry.path());
            } else {
                total += meta.len();
            }
        }
        total
    }

    /// File .part di folder unduhan yang TIDAK sedang diunduh.
    fn stale_part_files(&self, active: &std::collections::HashSet<String>) -> Vec<PathBuf> {
        let mut out = Vec::new();
        if let Ok(entries) = fs::read_dir(self.downloads_dir()) {
            for entry in entries.flatten() {
                let name = entry.file_name().to_string_lossy().into_owned();
                if let Some(video_id) = name.strip_suffix(".audio.part") {
                    if !active.contains(video_id) {
                        out.push(entry.path());
                    }
                }
            }
        }
        out
    }

    fn cache_bytes(&self, active: &std::collections::HashSet<String>) -> u64 {
        let parts: u64 = self
            .stale_part_files(active)
            .iter()
            .filter_map(|p| fs::metadata(p).ok())
            .map(|m| m.len())
            .sum();
        Self::dir_size(&self.translation_cache_dir()) + parts
    }

    pub fn storage_info(&self, active: &std::collections::HashSet<String>) -> Value {
        json!({
            "downloadsBytes": Self::dir_size(&self.downloads_dir()),
            "downloadsCount": self.list_downloads().len(),
            "cacheBytes": self.cache_bytes(active),
            "totalBytes": Self::dir_size(&self.data_dir),
        })
    }

    /// Hapus cache saja (terjemahan lirik + .part basi). Playlist,
    /// riwayat, pengaturan, dan unduhan selesai tidak disentuh.
    /// Mengembalikan info penyimpanan sesudahnya.
    pub fn clear_cache(&self, active: &std::collections::HashSet<String>) -> Result<Value, String> {
        let cache_dir = self.translation_cache_dir();
        if cache_dir.exists() {
            fs::remove_dir_all(&cache_dir).map_err(|_| err_code("file_write"))?;
        }
        let _ = fs::create_dir_all(&cache_dir);
        for part in self.stale_part_files(active) {
            let _ = fs::remove_file(part);
        }
        Ok(self.storage_info(active))
    }

    /// Hapus SEMUA data aplikasi di folder data: unduhan, cache,
    /// state (playlist/riwayat/pengaturan), geometri jendela.
    /// Folder-nya sendiri dipertahankan (aplikasi tetap jalan dan
    /// mulai dari kosong). Pemanggil wajib memastikan tidak ada
    /// unduhan berjalan. File cadangan di luar folder data dan
    /// installer di folder Downloads pengguna tidak disentuh.
    pub fn clear_all_data(&self) -> Result<Value, String> {
        for dir in [self.downloads_dir(), self.translation_cache_dir()] {
            if dir.exists() {
                fs::remove_dir_all(&dir).map_err(|_| err_code("file_write"))?;
            }
            let _ = fs::create_dir_all(&dir);
        }
        for name in ["state.json", "state.json.bak", "window.json"] {
            let _ = fs::remove_file(self.data_dir.join(name));
        }
        Ok(self.storage_info(&std::collections::HashSet::new()))
    }

    /// Hapus audio + .part + lirik + entri index. true bila ada yang
    /// terhapus.
    pub fn delete_download(&self, video_id: &str) -> Result<bool, String> {
        if !valid_video_id(video_id) {
            return Err(err_code("invalid_video_id"));
        }
        let mut removed = false;
        for path in [
            self.audio_path(video_id),
            self.part_path(video_id),
            self.lyrics_path(video_id),
        ] {
            if fs::remove_file(&path).is_ok() {
                removed = true;
            }
        }
        let _guard = Self::index_lock().lock().unwrap_or_else(|p| p.into_inner());
        let mut index = self.load_index();
        if let Some(map) = index.as_object_mut() {
            if map.remove(video_id).is_some() {
                removed = true;
                self.save_index(&index)?;
            }
        }
        Ok(removed)
    }
}

pub fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Batas ukuran file cadangan (playlist+riwayat JSON; 50 MB sudah
/// jauh di atas kebutuhan, mencegah baca/tulis file raksasa).
pub const MAX_BACKUP_BYTES: u64 = 50 * 1024 * 1024;

/// Validasi path cadangan dari frontend (0.3.0, allowlist command):
/// wajib ekstensi .json, bukan di dalam folder data aplikasi
/// (menimpa state.json/index.json lewat command backup = dilarang),
/// dan untuk tulis folder induknya wajib sudah ada (path hasil
/// dialog simpan selalu begitu; path karangan XSS tidak).
pub fn validate_backup_path(
    path: &Path,
    app_data_dir: &Path,
    must_exist: bool,
) -> Result<(), String> {
    let ext_ok = path
        .extension()
        .and_then(|e| e.to_str())
        .map(|e| e.eq_ignore_ascii_case("json"))
        .unwrap_or(false);
    if !ext_ok || path.file_name().is_none() {
        return Err(err_code("backup_path_not_allowed"));
    }
    // Bandingkan sesudah kanonikalisasi induk supaya ".." / symlink
    // tidak bisa menyelinap ke folder data aplikasi.
    let parent = path.parent().filter(|p| !p.as_os_str().is_empty());
    let parent_canon = match parent {
        Some(p) => fs::canonicalize(p).map_err(|_| err_code("backup_path_not_allowed"))?,
        None => return Err(err_code("backup_path_not_allowed")),
    };
    if let Ok(data_canon) = fs::canonicalize(app_data_dir) {
        if parent_canon.starts_with(&data_canon) {
            return Err(err_code("backup_path_not_allowed"));
        }
    }
    if must_exist {
        let meta = fs::metadata(path).map_err(|_| err_code("file_read"))?;
        if !meta.is_file() || meta.len() > MAX_BACKUP_BYTES {
            return Err(err_code("backup_path_not_allowed"));
        }
    }
    Ok(())
}

/// Isi cadangan wajib format wavelist-backup v1 (sama Android);
/// command tulis tidak lagi menulis JSON sembarang ke disk.
pub fn validate_backup_value(value: &Value) -> Result<(), String> {
    let format_ok = value.get("format").and_then(|v| v.as_str()) == Some("wavelist-backup");
    let version_ok = value.get("version").and_then(|v| v.as_u64()) == Some(1);
    if !format_ok || !version_ok {
        return Err(err_code("invalid_backup"));
    }
    Ok(())
}

/// Tulis cadangan tervalidasi ke path pilihan pengguna.
pub fn write_backup_file(path: &Path, value: &Value, app_data_dir: &Path) -> Result<(), String> {
    validate_backup_path(path, app_data_dir, false)?;
    validate_backup_value(value)?;
    let bytes = serde_json::to_vec_pretty(value).map_err(|_| err_code("internal"))?;
    if bytes.len() as u64 > MAX_BACKUP_BYTES {
        return Err(err_code("backup_path_not_allowed"));
    }
    atomic_write(path, &bytes)
}

/// Baca cadangan tervalidasi (ukuran + JSON + format).
pub fn read_backup_file(path: &Path, app_data_dir: &Path) -> Result<Value, String> {
    validate_backup_path(path, app_data_dir, true)?;
    let text = fs::read_to_string(path).map_err(|_| err_code("file_read"))?;
    let value: Value = serde_json::from_str(&text).map_err(|_| err_code("invalid_json"))?;
    validate_backup_value(&value)?;
    Ok(value)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn backup_value_shape() {
        assert!(validate_backup_value(&json!({"format":"wavelist-backup","version":1})).is_ok());
        assert!(validate_backup_value(&json!({"format":"lain","version":1})).is_err());
        assert!(validate_backup_value(&json!({"format":"wavelist-backup","version":2})).is_err());
        assert!(validate_backup_value(&json!({})).is_err());
    }

    #[test]
    fn backup_path_rules() {
        let dir = std::env::temp_dir().join(format!("wl-backup-test-{}", std::process::id()));
        let data = dir.join("appdata");
        fs::create_dir_all(&data).unwrap();
        // Di dalam folder data aplikasi: ditolak walau .json.
        assert!(validate_backup_path(&data.join("state.json"), &data, false).is_err());
        // Ekstensi bukan .json: ditolak.
        assert!(validate_backup_path(&dir.join("cadangan.txt"), &data, false).is_err());
        // .json di luar folder data, induk ada: diterima.
        assert!(validate_backup_path(&dir.join("cadangan.json"), &data, false).is_ok());
        // Induk tidak ada: ditolak.
        assert!(validate_backup_path(&dir.join("tidak-ada/x.json"), &data, false).is_err());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn storage_info_cache_and_clear_all() {
        let dir = std::env::temp_dir().join(format!("wl-storage-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let store = Store::new(dir.clone());
        fs::write(store.audio_path("abc123"), vec![0u8; 1000]).unwrap();
        fs::write(store.part_path("basi456"), vec![0u8; 300]).unwrap();
        fs::write(store.part_path("aktif789"), vec![0u8; 200]).unwrap();
        fs::write(
            store.translation_cache_dir().join("x.id.json"),
            vec![0u8; 50],
        )
        .unwrap();
        store.save_state(&json!({"settings": {}})).unwrap();

        let active: std::collections::HashSet<String> =
            ["aktif789".to_string()].into_iter().collect();
        let info = store.storage_info(&active);
        assert_eq!(info["downloadsBytes"].as_u64(), Some(1500));
        // Cache = terjemahan 50 + .part basi 300; .part aktif tidak ikut.
        assert_eq!(info["cacheBytes"].as_u64(), Some(350));
        assert!(info["totalBytes"].as_u64().unwrap() >= 1550);

        let after = store.clear_cache(&active).unwrap();
        assert_eq!(after["cacheBytes"].as_u64(), Some(0));
        assert!(store.audio_path("abc123").exists(), "unduhan selesai utuh");
        assert!(store.part_path("aktif789").exists(), ".part aktif utuh");
        assert!(!store.part_path("basi456").exists(), ".part basi terhapus");
        assert!(
            store.state_path().exists(),
            "state utuh sesudah hapus cache"
        );

        let wiped = store.clear_all_data().unwrap();
        assert_eq!(wiped["downloadsBytes"].as_u64(), Some(0));
        assert_eq!(wiped["cacheBytes"].as_u64(), Some(0));
        assert!(!store.state_path().exists());
        assert!(store.downloads_dir().exists(), "folder dipertahankan");
        let _ = fs::remove_dir_all(&dir);
    }
}
