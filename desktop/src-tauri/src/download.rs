//! Unduhan lagu desktop: chunk Range tertutup 512 KB (anti-throttle,
//! sama seperti proxy stream), resume dari file `.part`, lirik diambil
//! paralel dan disimpan permanen di samping audio.
//!
//! Tata letak di app data dir:
//!   downloads/<videoId>.audio        audio utuh
//!   downloads/<videoId>.audio.part   unduhan belum selesai (resume)
//!   downloads/<videoId>.lyrics.json  lirik permanen
//!   downloads/index.json             {videoId: {song,sizeBytes,...}}

use std::fs::{self, OpenOptions};
use std::sync::Arc;
use std::thread;

use serde_json::{json, Value};
use wavelist_core::{AudioQuality, Song};

use crate::proxy::{Upstream, CHUNK};
use crate::store::Store;
use crate::util::{atomic_write, err_code, quality_tag, sync_parent_dir, valid_video_id};

/// Penerima event progres; di aplikasi Tauri diteruskan sebagai event
/// "download-progress" ke frontend.
pub type ProgressFn = Arc<dyn Fn(Value) + Send + Sync>;

fn emit(
    on_progress: &ProgressFn,
    video_id: &str,
    downloaded: u64,
    total: u64,
    status: &str,
    error: Option<&str>,
) {
    let percent = if total > 0 {
        (downloaded as f64 * 100.0 / total as f64).min(100.0)
    } else if status == "done" {
        100.0
    } else {
        0.0
    };
    on_progress(json!({
        "videoId": video_id,
        "percent": percent,
        "downloaded": downloaded,
        "total": total,
        "status": status,
        "error": error,
    }));
}

/// Unduh satu lagu (blocking — panggil dari thread sendiri).
/// Sudah terunduh = langsung "done". Gagal di tengah: `.part`
/// dipertahankan, panggilan berikutnya melanjutkan dari sana.
pub fn download_song(
    store: &Store,
    song: &Song,
    quality: AudioQuality,
    on_progress: ProgressFn,
) -> Result<Value, String> {
    let video_id = song.video_id.trim().to_string();
    if !valid_video_id(&video_id) {
        let e = err_code("invalid_video_id");
        emit(&on_progress, &video_id, 0, 0, "error", Some(&e));
        return Err(e);
    }
    if let Some(entry) = store.download_entry(&video_id) {
        let size = entry.get("sizeBytes").and_then(|v| v.as_u64()).unwrap_or(0);
        emit(&on_progress, &video_id, size, size, "done", None);
        return Ok(entry);
    }

    // Lirik paralel: tidak menahan audio, kegagalannya tidak
    // menggagalkan unduhan (hasLyrics=false, bisa dicoba lagi nanti
    // lewat command lyrics biasa).
    spawn_lyrics_fetch(store.clone(), song.clone());

    // Format bisa berubah di tengah unduhan bila tangga 403 pindah
    // klien (itag 251 -> 140): byte lama tidak nyambung, mulai bersih
    // dengan format baru (maks 3 putaran), bukan file rusak.
    let mut result = download_audio(store, song, &video_id, quality, &on_progress);
    for _ in 0..2 {
        match &result {
            Err(e) if *e == err_code("format_changed") => {
                let _ = fs::remove_file(store.part_path(&video_id));
                result = download_audio(store, song, &video_id, quality, &on_progress);
            }
            _ => break,
        }
    }
    match &result {
        Ok(entry) => {
            let size = entry.get("sizeBytes").and_then(|v| v.as_u64()).unwrap_or(0);
            emit(&on_progress, &video_id, size, size, "done", None);
        }
        Err(e) => emit(&on_progress, &video_id, 0, 0, "error", Some(e)),
    }
    result
}

fn download_audio(
    store: &Store,
    song: &Song,
    video_id: &str,
    quality: AudioQuality,
    on_progress: &ProgressFn,
) -> Result<Value, String> {
    let mut up =
        Upstream::resolve_purpose(video_id, quality, wavelist_core::ResolvePurpose::Download)?;
    let total = up.total;
    // Batas byte total (0.3.0): audio satu lagu tidak masuk akal
    // di atas 1 GB; total sebesar itu = upstream/probe rusak, dan
    // meneruskannya berisiko memenuhi disk.
    const MAX_DOWNLOAD_BYTES: u64 = 1024 * 1024 * 1024;
    if total == 0 || total > MAX_DOWNLOAD_BYTES {
        return Err(err_code("download_too_large"));
    }
    let mime = up.info.mime_type.clone();
    let part = store.part_path(video_id);
    let meta_path = store
        .downloads_dir()
        .join(format!("{video_id}.audio.part.json"));

    // Resume hanya bila .part berasal dari format yang sama (kualitas +
    // total + itag); selain itu byte-nya tidak nyambung, mulai ulang.
    let want_meta = json!({
        "quality": quality_tag(quality),
        "total": total,
        "itag": up.info.itag,
        "mime": mime,
    });
    let mut offset = fs::metadata(&part).map(|m| m.len()).unwrap_or(0);
    let meta_ok = crate::util::read_json(&meta_path)
        .map(|m| {
            m.get("quality") == want_meta.get("quality")
                && m.get("total") == want_meta.get("total")
                && m.get("itag") == want_meta.get("itag")
        })
        .unwrap_or(false);
    if offset > total || (offset > 0 && !meta_ok) {
        let _ = fs::remove_file(&part);
        offset = 0;
    }
    atomic_write(
        &meta_path,
        &serde_json::to_vec(&want_meta).map_err(|_| err_code("internal"))?,
    )?;

    emit(on_progress, video_id, offset, total, "downloading", None);
    let mut file = OpenOptions::new()
        .create(true)
        .append(true)
        .open(&part)
        .map_err(|_| err_code("file_open"))?;

    let start_itag = up.info.itag;
    let mut pos = offset;
    while pos < total {
        let end = (pos + CHUNK - 1).min(total - 1);
        // Tulis streaming buffer 64 KB; gagal di tengah chunk
        // meninggalkan .part apa adanya dan resume berikutnya
        // melanjutkan dari ukuran file yang sebenarnya.
        // Ketat: 200 saat resume (start > 0) ditolak di proxy;
        // byte tertulis dibatasi rentang chunk di fetch itu sendiri
        // dan diverifikasi ulang di sini (tidak boleh melewati total).
        let n = up.fetch_chunk_to_strict(pos, end, &mut file)?;
        if up.info.itag != start_itag || up.total != total {
            return Err(err_code("format_changed"));
        }
        if n == 0 {
            return Err(err_code("stream_empty"));
        }
        if n > end - pos + 1 || pos + n > total {
            return Err(err_code("download_incomplete"));
        }
        pos += n;
        emit(on_progress, video_id, pos, total, "downloading", None);
    }
    // fsync wajib + verifikasi ukuran persis sebelum rename:
    // .part yang belum ter-flush tidak boleh diakui utuh.
    file.sync_all().map_err(|_| err_code("file_write"))?;
    drop(file);
    let on_disk = fs::metadata(&part).map(|m| m.len()).unwrap_or(0);
    if on_disk != total {
        return Err(err_code("download_incomplete"));
    }

    let audio = store.audio_path(video_id);
    fs::rename(&part, &audio).map_err(|_| err_code("file_rename"))?;
    sync_parent_dir(&audio);
    let _ = fs::remove_file(&meta_path);
    store.upsert_download(song, total, &mime)
}

fn spawn_lyrics_fetch(store: Store, song: Song) {
    if store.lyrics_path(&song.video_id).exists() {
        return;
    }
    thread::spawn(move || {
        let Ok(lyrics) = wavelist_core::lyrics(
            song.video_id.clone(),
            song.title.clone(),
            song.artist.clone(),
            song.duration_seconds,
        ) else {
            return;
        };
        if let Ok(bytes) = serde_json::to_vec(&lyrics) {
            if atomic_write(&store.lyrics_path(&song.video_id), &bytes).is_ok() {
                store.mark_lyrics(&song.video_id);
            }
        }
    });
}

/// Lirik permanen hasil unduhan bila ada (command `lyrics` membaca ini
/// dulu sebelum jaringan).
pub fn cached_lyrics(store: &Store, video_id: &str) -> Option<wavelist_core::Lyrics> {
    if !valid_video_id(video_id) {
        return None;
    }
    let value = crate::util::read_json(&store.lyrics_path(video_id))?;
    serde_json::from_value(value).ok()
}
