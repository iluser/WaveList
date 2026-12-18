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

use crate::util::{atomic_write, read_json, valid_video_id};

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
        let bytes = serde_json::to_vec(state).map_err(|e| e.to_string())?;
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
        let bytes = serde_json::to_vec_pretty(index).map_err(|e| e.to_string())?;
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

    pub fn upsert_download(&self, song: &Song, size_bytes: u64, mime: &str) -> Result<Value, String> {
        let _guard = Self::index_lock().lock().unwrap_or_else(|p| p.into_inner());
        let mut index = self.load_index();
        let entry = json!({
            "song": serde_json::to_value(song).map_err(|e| e.to_string())?,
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

    /// Hapus audio + .part + lirik + entri index. true bila ada yang
    /// terhapus.
    pub fn delete_download(&self, video_id: &str) -> Result<bool, String> {
        if !valid_video_id(video_id) {
            return Err("videoId tidak valid".to_string());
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

/// Tulis JSON apa adanya ke path pilihan pengguna (backup ekspor).
pub fn write_json_file(path: &Path, value: &Value) -> Result<(), String> {
    let bytes = serde_json::to_vec_pretty(value).map_err(|e| e.to_string())?;
    atomic_write(path, &bytes)
}

pub fn read_json_file(path: &Path) -> Result<Value, String> {
    let text = fs::read_to_string(path)
        .map_err(|e| format!("baca {}: {e}", path.display()))?;
    serde_json::from_str(&text)
        .map_err(|e| format!("{} bukan JSON yang valid: {e}", path.display()))
}
