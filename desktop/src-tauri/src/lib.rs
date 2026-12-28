//! WaveList Desktop (Tauri v2) — backend.
//!
//! Frontend di `desktop/src` (Vite) bicara lewat command di
//! `commands.rs` + event: "download-progress", "tray-action",
//! "media-key", "update-download-progress". Pemutaran audio lewat
//! proxy lokal anti-throttle (`proxy.rs`); inti InnerTube dipakai
//! bersama Android (`wavelist-core`).
//!
//! Tahap C: satu instans saja (plugin single-instance resmi),
//! ukuran/posisi jendela diingat (`window.json` di folder data),
//! tutup jendela -> sembunyi ke tray (musik tetap jalan) bila
//! pengaturan "Tutup ke tray" aktif (bawaan aktif; Keluar dari menu
//! tray benar-benar menutup aplikasi).

pub mod algo;
pub mod commands;
pub mod download;
pub mod proxy;
pub mod store;
pub mod translate;
pub mod update;
pub mod util;

use std::collections::HashSet;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use serde_json::{json, Value};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, PhysicalPosition, PhysicalSize, RunEvent, WindowEvent};

use commands::AppState;
use proxy::ProxyServer;
use store::Store;

pub fn run() {
    let app = tauri::Builder::default()
        // Single-instance WAJIB plugin pertama (dokumentasi resmi):
        // instans kedua tidak membuka jendela baru, melainkan
        // memunculkan jendela instans yang sudah jalan.
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            show_main_window(app);
        }))
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .setup(|app| {
            let data_dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&data_dir)?;
            let store = Store::new(data_dir);
            // "Tutup ke tray" dibaca dari state.json sebelum frontend
            // termuat, supaya tombol X berperilaku benar sejak awal.
            // Belum ada state / field belum ada = aktif (bawaan).
            let close_to_tray = store
                .load_state()
                .get("settings")
                .and_then(|s| s.get("closeToTray"))
                .and_then(|v| v.as_bool())
                .unwrap_or(true);
            let proxy = ProxyServer::start(store.clone())
                .map_err(|e| -> Box<dyn std::error::Error> { e.into() })?;
            app.manage(AppState {
                store,
                proxy,
                downloading: Mutex::new(HashSet::new()),
                download_slots: std::sync::Arc::new(util::Semaphore::new(2)),
                tray_items: Mutex::new(None),
                close_to_tray: AtomicBool::new(close_to_tray),
                window_geometry: Mutex::new(WindowGeometryState::default()),
            });
            // Jendela dibuat tersembunyi (tauri.conf.json) supaya
            // geometri tersimpan diterapkan sebelum terlihat —
            // tidak ada lompat ukuran/posisi saat aplikasi dibuka.
            restore_window_geometry(app.handle());
            show_main_window(app.handle());
            build_tray(app.handle())?;
            register_media_keys(app.handle());
            Ok(())
        })
        .on_window_event(|window, event| match event {
            WindowEvent::CloseRequested { api, .. } if window.label() == "main" => {
                save_window_geometry(window.app_handle(), true);
                let close_to_tray = window
                    .app_handle()
                    .try_state::<AppState>()
                    .map(|s| s.close_to_tray.load(Ordering::Relaxed))
                    .unwrap_or(true);
                if close_to_tray {
                    // Sembunyi ke tray: proses + pemutaran tetap
                    // jalan. Keluar sungguhan lewat menu tray.
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
            WindowEvent::CloseRequested { api, .. } if window.label() == "mini" => {
                // X native mini = sembunyi (bukan hancur, bukan
                // mematikan aplikasi utama); beri tahu frontend
                // supaya tombol toggle mini ikut sinkron.
                api.prevent_close();
                let _ = window.hide();
                let _ = window.app_handle().emit("mini-closed", ());
            }
            WindowEvent::Resized(_) | WindowEvent::Moved(_) if window.label() == "main" => {
                save_window_geometry(window.app_handle(), false);
            }
            _ => {}
        })
        .invoke_handler(tauri::generate_handler![
            commands::search_songs,
            commands::related_songs,
            commands::lyrics,
            commands::translate_lyrics,
            commands::fetch_playlist,
            commands::match_track,
            commands::stream_url,
            commands::downloaded_url,
            commands::download_song,
            commands::list_downloads,
            commands::delete_download,
            commands::load_state,
            commands::save_state,
            commands::write_backup,
            commands::read_backup,
            commands::check_update,
            commands::download_update,
            commands::open_path,
            commands::open_url,
            commands::set_tray_labels,
            commands::set_close_to_tray,
            commands::set_mini_player,
            commands::show_main_window,
            commands::storage_info,
            commands::clear_cache,
            commands::clear_all_data,
            commands::app_version,
            algo::curate_songs,
            algo::search_queue_context,
            algo::shuffle_bag,
            algo::mix_seed_weight,
            algo::mix_seed_weights,
            algo::daily_mix_blend,
            algo::plan_translation_chunks,
            algo::translate_chunk,
            algo::romanize_line,
            algo::romanize_lines,
        ])
        .build(tauri::generate_context!())
        .expect("WaveList Desktop gagal jalan");
    app.run(|app, event| {
        if let RunEvent::ExitRequested { .. } = event {
            save_window_geometry(app, true);
        }
    });
}

/// Munculkan + fokuskan jendela utama (tray, single-instance).
pub fn show_main_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
    }
}

// --- Geometri jendela (ukuran/posisi/maximized diingat) ---------------

/// Geometri normal terakhir (bukan saat maximized/minimized) +
/// penanda maximized + waktu simpan terakhir (throttle tulis disk
/// saat pengguna menyeret jendela).
#[derive(Default)]
pub struct WindowGeometryState {
    pub normal: Option<Value>,
    pub maximized: bool,
    pub last_saved: Option<Instant>,
}

fn window_geometry_path(app: &AppHandle) -> Option<std::path::PathBuf> {
    app.try_state::<AppState>()
        .map(|s| s.store.data_dir.join("window.json"))
}

/// Simpan geometri sekarang. `force` melewati throttle 500 ms
/// (tutup jendela / keluar aplikasi wajib tersimpan).
fn save_window_geometry(app: &AppHandle, force: bool) {
    let Some(window) = app.get_webview_window("main") else {
        return;
    };
    let Some(state) = app.try_state::<AppState>() else {
        return;
    };
    let minimized = window.is_minimized().unwrap_or(false);
    if minimized {
        return; // posisi/ukuran saat minimize tidak bermakna
    }
    let maximized = window.is_maximized().unwrap_or(false);
    let mut guard = state
        .window_geometry
        .lock()
        .unwrap_or_else(|p| p.into_inner());
    guard.maximized = maximized;
    if !maximized {
        if let (Ok(size), Ok(pos)) = (window.inner_size(), window.outer_position()) {
            if size.width >= 400 && size.height >= 300 {
                guard.normal = Some(json!({
                    "x": pos.x,
                    "y": pos.y,
                    "width": size.width,
                    "height": size.height,
                }));
            }
        }
    }
    let now = Instant::now();
    if !force {
        if let Some(last) = guard.last_saved {
            if now.duration_since(last) < Duration::from_millis(500) {
                return;
            }
        }
    }
    guard.last_saved = Some(now);
    let Some(normal) = guard.normal.clone() else {
        return;
    };
    let mut out = normal;
    out["maximized"] = json!(guard.maximized);
    drop(guard);
    if let Some(path) = window_geometry_path(app) {
        if let Ok(bytes) = serde_json::to_vec(&out) {
            let _ = util::atomic_write(&path, &bytes);
        }
    }
}

/// Terapkan geometri tersimpan (bila ada & masih masuk akal di
/// monitor yang terhubung sekarang). Monitor dicabut / resolusi
/// berubah: jendela dipusatkan, tidak hilang di luar layar.
fn restore_window_geometry(app: &AppHandle) {
    let Some(window) = app.get_webview_window("main") else {
        return;
    };
    let Some(path) = window_geometry_path(app) else {
        return;
    };
    let Some(saved) = util::read_json(&path) else {
        return;
    };
    let num = |key: &str| saved.get(key).and_then(|v| v.as_i64());
    let (Some(x), Some(y), Some(width), Some(height)) =
        (num("x"), num("y"), num("width"), num("height"))
    else {
        return;
    };
    // Batas wajar mengikuti minWidth/minHeight tauri.conf.json.
    let width = width.clamp(900, 10_000) as u32;
    let height = height.clamp(600, 10_000) as u32;
    let _ = window.set_size(PhysicalSize::new(width, height));
    // Titik tengah jendela wajib berada di salah satu monitor.
    let center = (x + i64::from(width) / 2, y + i64::from(height) / 2);
    let on_screen = window
        .available_monitors()
        .map(|monitors| {
            monitors.iter().any(|m| {
                let pos = m.position();
                let size = m.size();
                center.0 >= i64::from(pos.x)
                    && center.0 < i64::from(pos.x) + i64::from(size.width)
                    && center.1 >= i64::from(pos.y)
                    && center.1 < i64::from(pos.y) + i64::from(size.height)
            })
        })
        .unwrap_or(false);
    if on_screen {
        let _ = window.set_position(PhysicalPosition::new(x as i32, y as i32));
    } else {
        let _ = window.center();
    }
    if let Some(state) = app.try_state::<AppState>() {
        let mut guard = state
            .window_geometry
            .lock()
            .unwrap_or_else(|p| p.into_inner());
        guard.normal = Some(json!({
            "x": x, "y": y, "width": width, "height": height,
        }));
        guard.maximized = saved
            .get("maximized")
            .and_then(|v| v.as_bool())
            .unwrap_or(false);
        if guard.maximized {
            drop(guard);
            let _ = window.maximize();
        }
    }
}

/// Tray icon: klik kiri membuka jendela; menu (klik kanan) berisi
/// Putar/Jeda, Berikutnya, Sebelumnya (diteruskan ke frontend
/// sebagai event "tray-action"), Buka WaveList, dan Keluar yang
/// benar-benar menutup aplikasi. Catatan Linux: sebagian desktop
/// (AppIndicator) tidak mengirim klik kiri tray — menu klik kanan
/// tetap jalan di sana.
fn build_tray(app: &AppHandle) -> tauri::Result<()> {
    let play_pause = MenuItem::with_id(app, "play-pause", "Putar/Jeda", true, None::<&str>)?;
    let next = MenuItem::with_id(app, "next", "Berikutnya", true, None::<&str>)?;
    let previous = MenuItem::with_id(app, "previous", "Sebelumnya", true, None::<&str>)?;
    let show = MenuItem::with_id(app, "show", "Buka WaveList", true, None::<&str>)?;
    let quit = MenuItem::with_id(app, "quit", "Keluar", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&play_pause, &next, &previous, &show, &quit])?;
    // Simpan pegangan item supaya frontend bisa mengganti label
    // mengikuti bahasa UI (set_tray_labels). Label awal Indonesia
    // hanya tampil sesaat sebelum frontend selesai init.
    if let Some(state) = app.try_state::<AppState>() {
        *state.tray_items.lock().unwrap_or_else(|p| p.into_inner()) = Some(commands::TrayItems {
            play_pause: play_pause.clone(),
            next: next.clone(),
            previous: previous.clone(),
            show: show.clone(),
            quit: quit.clone(),
        });
    }

    let mut builder = TrayIconBuilder::with_id("main")
        .tooltip("WaveList")
        .menu(&menu)
        // Klik kiri = buka jendela (bukan menu); menu di klik kanan.
        .show_menu_on_left_click(false)
        .on_tray_icon_event(|tray, event| {
            if let TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            } = event
            {
                show_main_window(tray.app_handle());
            }
        })
        .on_menu_event(|app, event| match event.id().as_ref() {
            "play-pause" | "next" | "previous" => {
                // Nama action kontrak frontend: playpause/next/previous.
                let action = match event.id().as_ref() {
                    "play-pause" => "playpause",
                    other => other,
                };
                let _ = app.emit("tray-action", json!({ "action": action }));
            }
            "show" => show_main_window(app),
            "quit" => {
                save_window_geometry(app, true);
                app.exit(0);
            }
            _ => {}
        });
    if let Some(icon) = app.default_window_icon().cloned() {
        builder = builder.icon(icon);
    }
    builder.build(app)?;
    Ok(())
}

/// Tombol media keyboard sebagai global shortcut; diteruskan ke
/// frontend sebagai event "media-key" {action}. Registrasi yang gagal
/// (sudah dipakai aplikasi lain / tidak didukung OS) diabaikan —
/// tidak boleh membuat aplikasi crash.
fn register_media_keys(app: &AppHandle) {
    use tauri_plugin_global_shortcut::{GlobalShortcutExt, Shortcut, ShortcutState};

    let bindings: [(&[&str], &str); 3] = [
        (&["MediaPlayPause", "MediaPlay"], "playpause"),
        (&["MediaNextTrack", "MediaTrackNext"], "next"),
        (&["MediaPreviousTrack", "MediaTrackPrevious"], "previous"),
    ];
    for (names, action) in bindings {
        for name in names {
            let Ok(shortcut) = name.parse::<Shortcut>() else {
                continue;
            };
            let action = action.to_string();
            let registered = app
                .global_shortcut()
                .on_shortcut(shortcut, move |app, _shortcut, event| {
                    if event.state() == ShortcutState::Pressed {
                        let _ = app.emit("media-key", json!({ "action": action }));
                    }
                })
                .is_ok();
            if registered {
                break;
            }
        }
    }
}
