//! Command Tauri yang dipanggil frontend (invoke). Nama command dan
//! argumen camelCase adalah kontrak dengan frontend — jangan diubah
//! tanpa mengubah frontend-nya juga.
//!
//! Semua kerja jaringan/disk berjalan di thread blocking
//! (spawn_blocking), tidak pernah di thread UI.

use std::collections::HashSet;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use serde_json::{json, Value};
use tauri::{AppHandle, Emitter, Manager, State};
use wavelist_core::{ImportedPlaylist, Lyrics, Song};

use crate::download;
use crate::proxy::ProxyServer;
use crate::store::{read_backup_file, write_backup_file, Store};
use crate::translate;
use crate::update;
use crate::util::{core_err_code, err_code, parse_quality, valid_video_id, Semaphore};

pub struct AppState {
    pub store: Store,
    pub proxy: Arc<ProxyServer>,
    /// videoId yang sedang diunduh (anti unduh dobel).
    pub downloading: Mutex<HashSet<String>>,
    /// Maks 2 unduhan berjalan bersamaan (RAM/CPU kecil); sisanya antre.
    pub download_slots: Arc<Semaphore>,
    /// Item menu tray, diisi lib.rs sesudah tray dibangun; labelnya
    /// diganti frontend mengikuti bahasa UI (set_tray_labels).
    pub tray_items: Mutex<Option<TrayItems>>,
    /// Tutup jendela -> sembunyi ke tray (bawaan aktif). Nilai awal
    /// dari state.json di lib.rs; frontend menyinkronkan perubahan
    /// Pengaturan lewat set_close_to_tray + persist settings.
    pub close_to_tray: AtomicBool,
    /// Geometri jendela terakhir (lib.rs; throttle simpan disk).
    pub window_geometry: Mutex<crate::WindowGeometryState>,
}

/// Pegangan item menu tray untuk ganti label per bahasa.
pub struct TrayItems {
    pub play_pause: tauri::menu::MenuItem<tauri::Wry>,
    pub next: tauri::menu::MenuItem<tauri::Wry>,
    pub previous: tauri::menu::MenuItem<tauri::Wry>,
    pub show: tauri::menu::MenuItem<tauri::Wry>,
    pub quit: tauri::menu::MenuItem<tauri::Wry>,
}

pub async fn blocking<T, F>(f: F) -> Result<T, String>
where
    T: Send + 'static,
    F: FnOnce() -> Result<T, String> + Send + 'static,
{
    tauri::async_runtime::spawn_blocking(f)
        .await
        .map_err(|_| err_code("background_task"))?
}

// --- Katalog / radio / lirik -------------------------------------------

#[tauri::command]
pub async fn search_songs(query: String) -> Result<Vec<Song>, String> {
    blocking(move || wavelist_core::search_songs(query).map_err(|e| core_err_code(&e))).await
}

#[tauri::command]
pub async fn related_songs(video_id: String) -> Result<Vec<Song>, String> {
    blocking(move || wavelist_core::related_songs(video_id).map_err(|e| core_err_code(&e))).await
}

#[tauri::command]
pub async fn lyrics(
    state: State<'_, AppState>,
    video_id: String,
    title: String,
    artist: String,
    duration_seconds: u32,
) -> Result<Lyrics, String> {
    let store = state.store.clone();
    blocking(move || {
        // Lirik permanen hasil unduhan dulu (offline), baru jaringan.
        if let Some(cached) = download::cached_lyrics(&store, &video_id) {
            return Ok(cached);
        }
        wavelist_core::lyrics(video_id, title, artist, duration_seconds)
            .map_err(|e| core_err_code(&e))
    })
    .await
}

#[tauri::command]
pub async fn translate_lyrics(
    app: AppHandle,
    state: State<'_, AppState>,
    lines: Vec<Value>,
    priority_index: Option<usize>,
    // Bahasa tujuan terjemahan (id/en/zh/es/ja/ko); kosong = id.
    target_lang: Option<String>,
) -> Result<Vec<String>, String> {
    // Terima string[] maupun baris lirik {startMs, text} dari frontend.
    let texts: Vec<String> = lines
        .iter()
        .map(|l| match l {
            Value::String(s) => s.clone(),
            other => other
                .get("text")
                .and_then(|t| t.as_str())
                .unwrap_or_default()
                .to_string(),
        })
        .collect();
    let store = state.store.clone();
    // Progresif: tiap chunk selesai di-emit sebagai
    // "translation-progress" {lines, done, total} untuk langsung
    // ditampilkan frontend, tidak menunggu semua baris.
    let target = target_lang.unwrap_or_else(|| "id".to_string());
    blocking(move || {
        let emit_app = app.clone();
        let emit_target = target.clone();
        translate::translate_lines(
            &store,
            &texts,
            &target,
            priority_index.unwrap_or(0),
            &move |lines, done, total| {
                let _ = emit_app.emit(
                    "translation-progress",
                    json!({ "lines": lines, "done": done, "total": total, "target": emit_target }),
                );
            },
        )
    })
    .await
}

// --- Impor playlist ------------------------------------------------------

#[tauri::command]
pub async fn fetch_playlist(link: String) -> Result<ImportedPlaylist, String> {
    blocking(move || wavelist_core::fetch_playlist(link).map_err(|e| core_err_code(&e))).await
}

#[tauri::command]
pub async fn match_track(
    title: String,
    artist: String,
    duration_seconds: u32,
    candidates: Vec<Song>,
) -> Result<Option<Song>, String> {
    blocking(move || {
        Ok(wavelist_core::match_imported_track(
            title,
            artist,
            duration_seconds,
            candidates,
        ))
    })
    .await
}

// --- Pemutaran -----------------------------------------------------------

/// URL proxy lokal untuk diputar webview. Resolve stream sebenarnya
/// terjadi malas di proxy saat webview meminta byte pertama.
#[tauri::command]
pub fn stream_url(
    state: State<'_, AppState>,
    video_id: String,
    quality: String,
) -> Result<String, String> {
    if !valid_video_id(&video_id) {
        return Err(err_code("invalid_video_id"));
    }
    Ok(state.proxy.stream_url(&video_id, parse_quality(&quality)))
}

/// URL proxy file unduhan bila lagu sudah terunduh, selain itu null.
#[tauri::command]
pub fn downloaded_url(state: State<'_, AppState>, video_id: String) -> Option<String> {
    state
        .store
        .download_entry(&video_id)
        .map(|_| state.proxy.file_url(&video_id))
}

// --- Unduhan -------------------------------------------------------------

/// Mulai unduhan di latar; progres lewat event "download-progress"
/// {videoId, percent, downloaded, total, status, error}.
/// Mengembalikan {videoId, status:"downloading"} atau entri unduhan
/// bila sudah ada.
#[tauri::command]
pub fn download_song(
    app: AppHandle,
    state: State<'_, AppState>,
    song: Song,
    quality: String,
) -> Result<Value, String> {
    let video_id = song.video_id.trim().to_string();
    if !valid_video_id(&video_id) {
        return Err(err_code("invalid_video_id"));
    }
    if let Some(mut entry) = state.store.download_entry(&video_id) {
        entry["status"] = json!("done");
        return Ok(entry);
    }
    {
        let mut active = state.downloading.lock().unwrap_or_else(|p| p.into_inner());
        if !active.insert(video_id.clone()) {
            return Ok(json!({ "videoId": video_id, "status": "downloading" }));
        }
    }
    let store = state.store.clone();
    let slots = state.download_slots.clone();
    let quality = parse_quality(&quality);
    let thread_video_id = video_id.clone();
    std::thread::spawn(move || {
        let emit_app = app.clone();
        let on_progress: download::ProgressFn = Arc::new(move |payload: Value| {
            let _ = emit_app.emit("download-progress", payload);
        });
        let _slot = slots.acquire();
        let _ = download::download_song(&store, &song, quality, on_progress);
        if let Some(state) = app.try_state::<AppState>() {
            state
                .downloading
                .lock()
                .unwrap_or_else(|p| p.into_inner())
                .remove(&thread_video_id);
        }
    });
    Ok(json!({ "videoId": video_id, "status": "downloading" }))
}

#[tauri::command]
pub async fn list_downloads(state: State<'_, AppState>) -> Result<Vec<Value>, String> {
    let store = state.store.clone();
    blocking(move || Ok(store.list_downloads())).await
}

#[tauri::command]
pub async fn delete_download(state: State<'_, AppState>, video_id: String) -> Result<bool, String> {
    let store = state.store.clone();
    blocking(move || store.delete_download(&video_id)).await
}

// --- State + backup --------------------------------------------------------

#[tauri::command]
pub async fn load_state(state: State<'_, AppState>) -> Result<Value, String> {
    let store = state.store.clone();
    blocking(move || Ok(store.load_state())).await
}

#[tauri::command]
pub async fn save_state(app_state: State<'_, AppState>, state: Value) -> Result<(), String> {
    // Argumen JS: {state}. State Tauri dikenali dari tipenya.
    let store = app_state.store.clone();
    blocking(move || store.save_state(&state)).await
}

/// Tulis cadangan (format wavelist-backup v1, sama Android) ke path
/// pilihan pengguna. Path + isi divalidasi backend (allowlist
/// 0.3.0): .json di luar folder data aplikasi, isi format resmi.
#[tauri::command]
pub async fn write_backup(
    app_state: State<'_, AppState>,
    path: String,
    state: Value,
) -> Result<(), String> {
    let data_dir = app_state.store.data_dir.clone();
    blocking(move || write_backup_file(Path::new(&path), &state, &data_dir)).await
}

#[tauri::command]
pub async fn read_backup(app_state: State<'_, AppState>, path: String) -> Result<Value, String> {
    let data_dir = app_state.store.data_dir.clone();
    blocking(move || read_backup_file(Path::new(&path), &data_dir)).await
}

// --- Pembaruan -------------------------------------------------------------

#[tauri::command]
pub async fn check_update() -> Result<Option<Value>, String> {
    blocking(update::check_update).await
}

/// Unduh installer; progres lewat event "update-download-progress"
/// {downloaded, total, percent} (persen bilangan bulat, di-emit
/// hanya saat berubah supaya tidak membanjiri frontend).
/// Verifikasi ukuran + SHA-256 digest tetap wajib di update.rs —
/// progres tidak mengubah gerbang keamanan itu.
#[tauri::command]
pub async fn download_update(
    app: AppHandle,
    asset_url: String,
    asset_name: String,
) -> Result<String, String> {
    let downloads_dir = app
        .path()
        .download_dir()
        .unwrap_or_else(|_| std::env::temp_dir());
    blocking(move || {
        let emit_app = app.clone();
        let mut last_percent: i64 = -1;
        update::download_update(
            &downloads_dir,
            &asset_url,
            &asset_name,
            &mut |downloaded, total| {
                let percent = if total > 0 {
                    ((downloaded as f64 / total as f64) * 100.0).floor() as i64
                } else {
                    0
                }
                .clamp(0, 100);
                if percent != last_percent {
                    last_percent = percent;
                    let _ = emit_app.emit(
                        "update-download-progress",
                        json!({ "downloaded": downloaded, "total": total, "percent": percent }),
                    );
                }
            },
        )
    })
    .await
}

/// Buka installer tervalidasi (allowlist ekstensi + file ada).
#[tauri::command]
pub fn open_path(path: String) -> Result<(), String> {
    update::open_path(&path)
}

/// Buka URL allowlist (repo/rilis resmi) di browser sistem.
#[tauri::command]
pub fn open_url(url: String) -> Result<(), String> {
    update::open_url(&url)
}

/// Ganti label menu tray mengikuti bahasa UI aktif. Frontend
/// mengirim string yang sudah diterjemahkan; backend tidak
/// menyimpan kamus sendiri. Panjang dibatasi wajar.
#[tauri::command]
pub fn set_tray_labels(
    state: State<'_, AppState>,
    play_pause: String,
    next: String,
    previous: String,
    show: String,
    quit: String,
) -> Result<(), String> {
    let labels = [&play_pause, &next, &previous, &show, &quit];
    if labels
        .iter()
        .any(|l| l.is_empty() || l.chars().count() > 64)
    {
        return Err(err_code("internal"));
    }
    let guard = state.tray_items.lock().unwrap_or_else(|p| p.into_inner());
    if let Some(items) = guard.as_ref() {
        let _ = items.play_pause.set_text(&play_pause);
        let _ = items.next.set_text(&next);
        let _ = items.previous.set_text(&previous);
        let _ = items.show.set_text(&show);
        let _ = items.quit.set_text(&quit);
    }
    Ok(())
}

/// Sinkronkan pilihan "Tutup ke tray" dari Pengaturan. Persistensi
/// milik frontend (settings.closeToTray di state.json); backend
/// hanya memegang nilai aktif untuk handler tombol X.
#[tauri::command]
pub fn set_close_to_tray(state: State<'_, AppState>, enabled: bool) -> Result<(), String> {
    state.close_to_tray.store(enabled, Ordering::Relaxed);
    Ok(())
}

// --- Penyimpanan & data ----------------------------------------------------

fn active_downloads(state: &AppState) -> HashSet<String> {
    state
        .downloading
        .lock()
        .unwrap_or_else(|p| p.into_inner())
        .clone()
}

/// Ukuran unduhan/cache/total folder data (Pengaturan).
#[tauri::command]
pub async fn storage_info(state: State<'_, AppState>) -> Result<Value, String> {
    let store = state.store.clone();
    let active = active_downloads(&state);
    blocking(move || Ok(store.storage_info(&active))).await
}

/// Hapus cache saja; mengembalikan info penyimpanan sesudahnya.
#[tauri::command]
pub async fn clear_cache(state: State<'_, AppState>) -> Result<Value, String> {
    let store = state.store.clone();
    let active = active_downloads(&state);
    blocking(move || store.clear_cache(&active)).await
}

/// Hapus semua data aplikasi. Ditolak selagi ada unduhan berjalan
/// (file yang sedang ditulis tidak boleh dicabut di tengah jalan);
/// frontend juga meminta konfirmasi eksplisit sebelum memanggil.
#[tauri::command]
pub async fn clear_all_data(state: State<'_, AppState>) -> Result<Value, String> {
    if !active_downloads(&state).is_empty() {
        return Err(err_code("downloads_active"));
    }
    let store = state.store.clone();
    blocking(move || store.clear_all_data()).await
}

#[tauri::command]
pub fn app_version() -> String {
    update::app_version().to_string()
}

// --- Mini-player (0.5.0) ---------------------------------------------------
// Jendela kedua kecil selalu-di-atas (label "mini", mini.html).
// Audio/antrean tetap milik jendela utama; mini hanya cermin +
// tombol lewat event "mini-state"/"mini-action" antar-webview.

/// Tampilkan/sembunyikan mini-player. Dibuat malas saat pertama
/// diminta, sesudah itu dipakai ulang (sembunyi, bukan hancur)
/// supaya buka-tutup berikutnya instan dan ringan.
// WAJIB async (0.5.1): di Windows membuat WebviewWindow dari
// command sinkron (main thread) deadlock — jendela mini tampil
// putih kosong dan tombol X native pun mati (laporan Bos).
// Command async jalan di threadpool; builder mengantre pembuatan
// webview ke event loop dengan benar.
#[tauri::command]
pub async fn set_mini_player(app: AppHandle, show: bool) -> Result<(), String> {
    if let Some(mini) = app.get_webview_window("mini") {
        if show {
            let _ = mini.unminimize();
            let _ = mini.show();
            let _ = mini.set_always_on_top(true);
        } else {
            let _ = mini.hide();
        }
        return Ok(());
    }
    if !show {
        return Ok(());
    }
    tauri::WebviewWindowBuilder::new(&app, "mini", tauri::WebviewUrl::App("mini.html".into()))
        .title("WaveList")
        .inner_size(380.0, 132.0)
        .min_inner_size(320.0, 116.0)
        .max_inner_size(560.0, 220.0)
        .always_on_top(true)
        .skip_taskbar(true)
        .resizable(true)
        .visible(true)
        .build()
        .map_err(|_| err_code("mini_window"))?;
    if let Some(mini) = app.get_webview_window("mini") {
        let _ = mini.show();
        let _ = mini.set_focus();
    }
    Ok(())
}

/// Munculkan jendela utama (tombol perluas di mini-player).
#[tauri::command]
pub fn show_main_window(app: AppHandle) -> Result<(), String> {
    crate::show_main_window(&app);
    Ok(())
}
