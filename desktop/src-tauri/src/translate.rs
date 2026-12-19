//! Terjemahan lirik ke bahasa tujuan pilihan pengguna (0.2.2:
//! id/en/zh/es/ja/ko, cermin Android) — port ringkas
//! `LyricsTranslate.kt` Android: MyMemory tanpa API key
//! (autodetect -> target), cadangan endpoint publik Google Translate
//! (gtx, tl=target). Chunk dijaga <=480 karakter / <=24 baris (batas
//! MyMemory ~500 byte per permintaan), pemisah baris diverifikasi
//! sejajar, chunk gagal dicoba per baris.
//!
//! Kuota anonim MyMemory per IP terbatas, jadi hasil disimpan
//! permanen di cache file per hash baris sumber + bahasa tujuan
//! (`translation-cache/<sha256>.<target>.json`) dan tidak diminta
//! ulang. Cache lama tanpa target (`<sha256>.json`, era tujuan id)
//! tetap dibaca untuk target id.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;

use serde_json::json;

use crate::store::Store;
use crate::util::{atomic_write, read_json, sha256_hex, urlencode};

const MAX_CHUNK_CHARS: usize = 480;
const MAX_CHUNK_LINES: usize = 24;

/// Kode tujuan yang diterima; selain ini jatuh ke "id" (frontend
/// hanya mengirim daftar ini, backend tidak percaya begitu saja).
/// "zh" dinormalisasi "zh-CN" untuk MyMemory/Google + nama cache.
fn normalize_target(target: &str) -> &'static str {
    match target {
        "en" => "en",
        "zh" | "zh-CN" => "zh-CN",
        "es" => "es",
        "ja" => "ja",
        "ko" => "ko",
        _ => "id",
    }
}

/// Terjemahkan baris lirik ke `target`; hasil sejajar baris masukan
/// (baris kosong tetap kosong). Sebagian gagal = baris itu
/// dikembalikan apa adanya (lirik asli tetap terbaca); semua gagal =
/// Err dengan pesan jujur.
pub fn translate_lines(
    store: &Store,
    lines: &[String],
    target: &str,
    priority_index: usize,
    on_partial: &(dyn Fn(Vec<String>, usize, usize) + Send + Sync),
) -> Result<Vec<String>, String> {
    let target = normalize_target(target);
    let hash = sha256_hex(lines.join("\n").as_bytes());
    let cache_dir = store.translation_cache_dir();
    let cache_path = cache_dir.join(format!("{hash}.{target}.json"));
    // Cache parsial pun dipakai: retry hanya mengambil baris bolong.
    // Target id juga membaca cache lama tanpa suffix target.
    let mut result: Vec<Option<String>> = vec![None; lines.len()];
    let cached = read_json(&cache_path).or_else(|| {
        if target == "id" {
            read_json(&cache_dir.join(format!("{hash}.json")))
        } else {
            None
        }
    });
    if let Some(cached) = cached {
        if let Some(arr) = cached.get("lines").and_then(|v| v.as_array()) {
            if arr.len() == lines.len() {
                for (i, v) in arr.iter().enumerate() {
                    if let Some(t) = v.as_str() {
                        if !t.is_empty() && t != lines[i] {
                            result[i] = Some(t.to_string());
                        }
                    }
                }
            }
        }
    }
    // Dedup baris identik (chorus diterjemahkan sekali).
    let mut by_text: std::collections::HashMap<String, Vec<usize>> =
        std::collections::HashMap::new();
    for (i, l) in lines.iter().enumerate() {
        if !l.trim().is_empty() && result[i].is_none() {
            by_text.entry(l.clone()).or_default().push(i);
        }
    }
    let todo: Vec<usize> = by_text.values().map(|v| v[0]).collect();
    if todo.is_empty() {
        return Ok(lines.iter().enumerate()
            .map(|(i, o)| result[i].clone().unwrap_or_else(|| o.clone()))
            .collect());
    }
    let by_text = Arc::new(by_text);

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

    // Progresif (19 Des 2026): chunk terdekat baris aktif dulu, maks
    // 3 request paralel, tiap chunk selesai dilaporkan untuk langsung
    // ditampilkan. Penyedia kena kuota dimatikan untuk sisa lagu ini;
    // kegagalan penyedia tidak diulang per baris (membakar kuota).
    chunks.sort_by_key(|chunk| {
        chunk.iter().map(|&i| i.abs_diff(priority_index)).min().unwrap_or(usize::MAX)
    });
    let providers = Arc::new(Providers::default());
    let result = Arc::new(Mutex::new(result));
    let last_error = Arc::new(Mutex::new(String::new()));
    let done = Arc::new(Mutex::new(0usize));
    let total_chunks = chunks.len();
    let lines_arc: Arc<Vec<String>> = Arc::new(lines.to_vec());
    // Tiga pekerja menarik chunk dari antrean bersama.
    let queue = Arc::new(Mutex::new(std::collections::VecDeque::from(chunks)));
    thread::scope(|scope| {
        for _ in 0..4 {
            let queue = queue.clone();
            let providers = providers.clone();
            let result = result.clone();
            let last_error = last_error.clone();
            let done = done.clone();
            let lines_arc = lines_arc.clone();
            let by_text = by_text.clone();
            scope.spawn(move || loop {
                let chunk = { queue.lock().unwrap().pop_front() };
                let Some(chunk) = chunk else { break };
                let texts: Vec<String> =
                    chunk.iter().map(|&i| lines_arc[i].clone()).collect();
                match translate_chunk(&texts, &providers, target) {
                    Ok(translated) => {
                        let mut guard = result.lock().unwrap();
                        for (j, &line_idx) in chunk.iter().enumerate() {
                            if let Some(dups) = by_text.get(&lines_arc[line_idx]) {
                                for &dup in dups {
                                    guard[dup] = Some(translated[j].clone());
                                }
                            }
                        }
                    }
                    Err(e) => {
                        *last_error.lock().unwrap() = e;
                    }
                }
                let snapshot: Vec<String> = {
                    let guard = result.lock().unwrap();
                    lines_arc.iter().enumerate()
                        .map(|(i, orig)| guard[i].clone().unwrap_or_else(|| orig.clone()))
                        .collect()
                };
                let done_now = {
                    let mut d = done.lock().unwrap();
                    *d += 1;
                    *d
                };
                on_partial(snapshot, done_now, total_chunks);
            });
        }
    });
    let result = Arc::try_unwrap(result).unwrap().into_inner().unwrap();
    let last_error = Arc::try_unwrap(last_error).unwrap().into_inner().unwrap();

    let missing = lines.iter().enumerate()
        .filter(|(i, l)| !l.trim().is_empty() && result[*i].is_none()).count();
    let todo_total = lines.iter().filter(|l| !l.trim().is_empty()).count();
    if missing == todo_total {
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
    // Hasil sebagian pun disimpan; retry hanya baris bolong.
    {
        let _ = missing;
        let payload = json!({ "version": 1, "target": target, "lines": out });
        if let Ok(bytes) = serde_json::to_vec(&payload) {
            let _ = atomic_write(&cache_path, &bytes);
        }
    }
    Ok(out)
}

/// Satu chunk: MyMemory dulu, Google gtx cadangan. Jumlah baris hasil
/// wajib sejajar dan tidak ada yang kosong.
#[derive(Default)]
struct Providers {
    my_memory_dead: AtomicBool,
    google_dead: AtomicBool,
}

fn translate_chunk(
    texts: &[String],
    providers: &Providers,
    target: &str,
) -> Result<Vec<String>, String> {
    let joined = texts.join("\n");
    let mut errors: Vec<String> = Vec::new();
    let mut misaligned = false;
    for (name, attempt) in [
        ("MyMemory", my_memory as fn(&str, &str) -> Result<String, String>),
        ("Google", google_gtx),
    ] {
        let dead = if name == "MyMemory" {
            &providers.my_memory_dead
        } else {
            &providers.google_dead
        };
        if dead.load(Ordering::Relaxed) {
            continue;
        }
        match attempt(&joined, target) {
            Ok(out) => {
                let lines: Vec<String> =
                    out.lines().map(|l| l.trim().to_string()).collect();
                if lines.len() == texts.len() && lines.iter().all(|l| !l.is_empty()) {
                    return Ok(lines);
                }
                misaligned = true;
                errors.push(format!("{name}: jumlah baris hasil tidak sejajar"));
            }
            Err(e) => {
                let upper = e.to_uppercase();
                if upper.contains("KUOTA") || upper.contains("429") || upper.contains("403") {
                    dead.store(true, Ordering::Relaxed);
                }
                errors.push(e);
            }
        }
    }
    if misaligned && texts.len() > 1 {
        let singles: Vec<Option<String>> = texts
            .iter()
            .map(|single| {
                translate_chunk(std::slice::from_ref(single), providers, target)
                    .ok()
                    .and_then(|v| v.into_iter().next())
            })
            .collect();
        if singles.iter().all(|s| s.is_some()) {
            return Ok(singles.into_iter().map(|s| s.unwrap()).collect());
        }
    }
    Err(errors.join("; "))
}

fn my_memory(text: &str, target: &str) -> Result<String, String> {
    let url = format!(
        "https://api.mymemory.translated.net/get?q={}&langpair={}",
        urlencode(text),
        urlencode(&format!("autodetect|{target}"))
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

fn google_gtx(text: &str, target: &str) -> Result<String, String> {
    let url = format!(
        "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl={target}&dt=t&q={}",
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
    // Client khusus terjemahan: timeout total 12 dtk, bukan client
    // unduhan 60 dtk yang membuat chunk macet menggantung semenit.
    static CLIENT: std::sync::OnceLock<reqwest::blocking::Client> =
        std::sync::OnceLock::new();
    let client = CLIENT.get_or_init(|| {
        reqwest::blocking::Client::builder()
            .connect_timeout(std::time::Duration::from_secs(5))
            .timeout(std::time::Duration::from_secs(12))
            .build()
            .expect("client terjemahan")
    });
    let resp = client
        .get(url)
        .header("User-Agent", "WaveList-Desktop/0.2.2")
        .header("Accept", "application/json")
        .send()
        .map_err(|e| e.to_string())?;
    let status = resp.status();
    if !status.is_success() {
        return Err(format!("HTTP {status}"));
    }
    resp.json().map_err(|e| e.to_string())
}
