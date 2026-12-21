//! WaveList Desktop (Tauri v2) — backend.
//!
//! Frontend di `desktop/src` (Vite) bicara lewat command di
//! `commands.rs` + event: "download-progress", "tray-action",
//! "media-key". Pemutaran audio lewat proxy lokal anti-throttle
//! (`proxy.rs`); inti InnerTube dipakai bersama Android
//! (`wavelist-core`).

pub mod algo;
pub mod commands;
pub mod download;
pub mod proxy;
pub mod store;
pub mod translate;
pub mod update;
pub mod util;

use std::collections::HashSet;
use std::sync::Mutex;

use serde_json::json;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::TrayIconBuilder;
use tauri::{AppHandle, Emitter, Manager};

use commands::AppState;
use proxy::ProxyServer;
use store::Store;

pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .setup(|app| {
            let data_dir = app.path().app_data_dir()?;
            std::fs::create_dir_all(&data_dir)?;
            let store = Store::new(data_dir);
            let proxy = ProxyServer::start(store.clone())
                .map_err(|e| -> Box<dyn std::error::Error> { e.into() })?;
            app.manage(AppState {
                store,
                proxy,
                downloading: Mutex::new(HashSet::new()),
                download_slots: std::sync::Arc::new(util::Semaphore::new(2)),
                tray_items: Mutex::new(None),
            });
            build_tray(app.handle())?;
            register_media_keys(app.handle());
            Ok(())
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
            commands::app_version,
            algo::curate_songs,
            algo::shuffle_bag,
            algo::mix_seed_weight,
            algo::mix_seed_weights,
            algo::daily_mix_blend,
            algo::plan_translation_chunks,
            algo::translate_chunk,
            algo::romanize_line,
            algo::romanize_lines,
        ])
        .run(tauri::generate_context!())
        .expect("WaveList Desktop gagal jalan");
}

/// Tray icon: Putar/Jeda, Berikutnya, Sebelumnya diteruskan ke
/// frontend sebagai event "tray-action" {action}; Buka WaveList
/// memunculkan jendela; Keluar menutup aplikasi.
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
        .show_menu_on_left_click(true)
        .on_menu_event(|app, event| match event.id().as_ref() {
            "play-pause" | "next" | "previous" => {
                // Nama action kontrak frontend: playpause/next/previous.
                let action = match event.id().as_ref() {
                    "play-pause" => "playpause",
                    other => other,
                };
                let _ = app.emit("tray-action", json!({ "action": action }));
            }
            "show" => {
                if let Some(window) = app.get_webview_window("main") {
                    let _ = window.unminimize();
                    let _ = window.show();
                    let _ = window.set_focus();
                }
            }
            "quit" => app.exit(0),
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
