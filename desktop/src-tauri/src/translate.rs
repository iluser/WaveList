//! Terjemahan lirik ke Bahasa Indonesia — port ringkas
//! `LyricsTranslate.kt` Android: MyMemory tanpa API key
//! (autodetect -> id), cadangan endpoint publik Google Translate
//! (gtx). Chunk dijaga <=420 karakter / <=12 baris (batas MyMemory
//! ~500 byte per permintaan), pemisah baris diverifikasi sejajar,
//! chunk gagal dicoba per baris.
//!
//! Kuota anonim MyMemory per IP terbatas, jadi hasil lengkap disimpan
//! permanen di cache file per hash baris sumber
//! (`translation-cache/<sha256>.json`) dan tidak diminta ulang.

use std::thread;
use std::time::Duration;

use serde_json::json;

use crate::store::Store;
use crate::util::{atomic_write, http, read_json, sha256_hex, urlencode};

const MAX_CHUNK_CHARS: usize = 420;
const MAX_CHUNK_LINES: usize = 12;
const CHUNK_DELAY: Duration = Duration::from_millis(350);

/// Terjemahkan baris lirik; hasil sejajar baris masukan (baris kosong
/// tetap kosong). Sebagian gagal = baris itu dikembalikan apa adanya
/// (lirik asli tetap terbaca); semua gagal = Err dengan pesan jujur.
pub fn translate_lines(store: &Store, lines: &[String]) -> Result<Vec<String>, String> {
    let hash = sha256_hex(lines.join("\n").as_bytes());
    let cache_path = store.translation_cache_dir().join(format!("{hash}.json"));
    if let Some(cached) = read_json(&cache_path) {
        if let Some(arr) = cached.get("lines").and_then(|v| v.as_array()) {
            let out: Vec<String> = arr
                .iter()
                .map(|v| v.as_str().unwrap_or_default().to_string())
                .collect();
            if out.len() == lines.len() {
                return Ok(out);
            }
        }
    }

    let todo: Vec<usize> = lines
        .iter()
        .enumerate()
        .filter(|(_, l)| !l.trim().is_empty())
        .map(|(i, _)| i)
        .collect();
    let mut result: Vec<Option<String>> = vec![None; lines.len()];
    if todo.is_empty() {
        return Ok(lines.to_vec());
    }

    // Kelompokkan baris menjadi chunk sesuai batas MyMemory.
    let mut chunks: Vec<Vec<usize>> = Vec::new();
    let mut current: Vec<usize> = Vec::new();
    let mut current_chars = 0usize;
    for &idx in &todo {
        let len = lines[idx].chars().count() + 1;
        if !current.is_empty()
            && (current_chars + len > MAX_CHUNK_CHARS || current.len() >= MAX_CHUNK_LINES)
        {
            chunks.push(std::mem::take(&mut current));
            current_chars = 0;
        }
        current.push(idx);
        current_chars += len;
    }
    if !current.is_empty() {
        chunks.push(current);
    }

    let mut last_error = String::new();
    for (ci, chunk) in chunks.iter().enumerate() {
        let texts: Vec<String> = chunk.iter().map(|&i| lines[i].clone()).collect();
        match translate_chunk(&texts) {
            Ok(translated) => {
                for (j, &line_idx) in chunk.iter().enumerate() {
                    result[line_idx] = Some(translated[j].clone());
                }
            }
            Err(e) => {
                last_error = e;
                // Chunk gagal / tidak sejajar: coba per baris.
                for &line_idx in chunk {
                    if let Ok(single) = translate_chunk(&[lines[line_idx].clone()]) {
                        result[line_idx] = single.into_iter().next();
                    }
                    thread::sleep(CHUNK_DELAY);
                }
            }
        }
        if ci + 1 < chunks.len() {
            thread::sleep(CHUNK_DELAY);
        }
    }

    let missing = todo.iter().filter(|&&i| result[i].is_none()).count();
    if missing == todo.len() {
        return Err(format!(
            "Terjemahan gagal dimuat ({}). Lirik asli tetap tampil — coba lagi nanti.",
            if last_error.is_empty() { "jaringan/kuota" } else { &last_error }
        ));
    }
    let out: Vec<String> = lines
        .iter()
        .enumerate()
        .map(|(i, original)| result[i].clone().unwrap_or_else(|| original.clone()))
        .collect();
    // Hanya hasil lengkap yang dikunci permanen; hasil sebagian boleh
    // dilengkapi lagi nanti saat kuota pulih.
    if missing == 0 {
        let payload = json!({ "version": 1, "target": "id", "lines": out });
        if let Ok(bytes) = serde_json::to_vec(&payload) {
            let _ = atomic_write(&cache_path, &bytes);
        }
    }
    Ok(out)
}

/// Satu chunk: MyMemory dulu, Google gtx cadangan. Jumlah baris hasil
/// wajib sejajar dan tidak ada yang kosong.
fn translate_chunk(texts: &[String]) -> Result<Vec<String>, String> {
    let joined = texts.join("\n");
    let mut errors: Vec<String> = Vec::new();
    for attempt in [my_memory as fn(&str) -> Result<String, String>, google_gtx] {
        match attempt(&joined) {
            Ok(out) => {
                let lines: Vec<String> =
                    out.lines().map(|l| l.trim().to_string()).collect();
                if lines.len() == texts.len() && lines.iter().all(|l| !l.is_empty()) {
                    return Ok(lines);
                }
                errors.push("jumlah baris hasil tidak sejajar".to_string());
            }
            Err(e) => errors.push(e),
        }
    }
    Err(errors.join("; "))
}

fn my_memory(text: &str) -> Result<String, String> {
    let url = format!(
        "https://api.mymemory.translated.net/get?q={}&langpair={}",
        urlencode(text),
        urlencode("autodetect|id")
    );
    let value = http_get_json(&url)?;
    let status = value
        .get("responseStatus")
        .and_then(|v| v.as_i64().or_else(|| v.as_str().and_then(|s| s.parse().ok())))
        .unwrap_or(0);
    let translated = value
        .pointer("/responseData/translatedText")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    // Kuota habis dilaporkan MyMemory sebagai teks peringatan di
    // translatedText dengan status 403/429 — jangan tampilkan sebagai
    // "terjemahan".
    let upper = translated.to_uppercase();
    if status != 200
        || translated.is_empty()
        || upper.contains("QUERY LENGTH LIMIT")
        || upper.contains("YOU USED ALL AVAILABLE FREE TRANSLATIONS")
    {
        return Err(if status == 403 || status == 429 {
            "kuota terjemahan gratis habis".to_string()
        } else {
            format!("MyMemory status {status}")
        });
    }
    Ok(translated)
}

fn google_gtx(text: &str) -> Result<String, String> {
    let url = format!(
        "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=id&dt=t&q={}",
        urlencode(text)
    );
    let value = http_get_json(&url)?;
    let segments = value
        .get(0)
        .and_then(|v| v.as_array())
        .ok_or_else(|| "respons Google kosong".to_string())?;
    let out: String = segments
        .iter()
        .filter_map(|seg| seg.get(0).and_then(|v| v.as_str()))
        .collect();
    let out = out.trim().to_string();
    if out.is_empty() {
        return Err("respons Google kosong".to_string());
    }
    Ok(out)
}

fn http_get_json(url: &str) -> Result<serde_json::Value, String> {
    let resp = http()
        .get(url)
        .header("User-Agent", "WaveList-Desktop/0.1.0")
        .header("Accept", "application/json")
        .send()
        .map_err(|e| e.to_string())?;
    let status = resp.status();
    if !status.is_success() {
        return Err(format!("HTTP {status}"));
    }
    resp.json().map_err(|e| e.to_string())
}
