//! Terjemahan lirik desktop (0.3.0): perencanaan chunk + panggilan
//! penyedia (MyMemory -> Google gtx, circuit breaker, verifikasi
//! kesejajaran baris) hidup di `wavelist-core`
//! (`plan_translation_chunks` + `translate_chunk`), dipakai bersama
//! Android. File ini hanya orkestrasi desktop: cache file permanen
//! per hash baris sumber + bahasa tujuan
//! (`translation-cache/<sha256>.<target>.json`), dedup chorus,
//! chunk terdekat baris aktif dulu, maks 4 paralel, progres
//! dilaporkan per chunk selesai. Cache lama tanpa target
//! (`<sha256>.json`, era tujuan id) tetap dibaca untuk target id.
//!
//! Error yang sampai ke UI berupa kode terstruktur `WLERR:...`
//! (lihat util::err_code) — frontend menerjemahkannya.

use std::collections::{HashMap, VecDeque};
use std::sync::{Arc, Mutex};
use std::thread;

use serde_json::json;

use crate::store::Store;
use crate::util::{atomic_write, core_err_code, err_code, read_json, sha256_hex};

/// Kode tujuan yang diterima; selain ini jatuh ke "id" (frontend
/// hanya mengirim daftar ini, backend tidak percaya begitu saja).
/// "zh" dinormalisasi "zh-CN" untuk penyedia + nama cache.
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
/// Err berkode (translation_failed / translation_quota).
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
    let mut by_text: HashMap<String, Vec<usize>> = HashMap::new();
    for (i, l) in lines.iter().enumerate() {
        if !l.trim().is_empty() && result[i].is_none() {
            by_text.entry(l.clone()).or_default().push(i);
        }
    }
    // Urutan todo stabil (indeks pertama menaik) supaya rencana
    // chunk core deterministik dan prioritas baris aktif bermakna.
    let mut todo: Vec<usize> = by_text.values().map(|v| v[0]).collect();
    todo.sort_unstable();
    if todo.is_empty() {
        return Ok(lines
            .iter()
            .enumerate()
            .map(|(i, o)| result[i].clone().unwrap_or_else(|| o.clone()))
            .collect());
    }
    let todo_texts: Vec<String> = todo.iter().map(|&i| lines[i].clone()).collect();

    // Rencana chunk dari core: indices menunjuk posisi di todo_texts.
    let mut chunks = wavelist_core::plan_translation_chunks(todo_texts.clone());
    if chunks.is_empty() {
        return Err(err_code("translation_failed"));
    }
    // Chunk terdekat baris aktif diterjemahkan dulu (progresif).
    chunks.sort_by_key(|chunk| {
        chunk
            .indices
            .iter()
            .filter_map(|&ti| todo.get(ti as usize))
            .map(|&line_idx| line_idx.abs_diff(priority_index))
            .min()
            .unwrap_or(usize::MAX)
    });

    let by_text = Arc::new(by_text);
    let todo = Arc::new(todo);
    let result = Arc::new(Mutex::new(result));
    let last_error = Arc::new(Mutex::new(String::new()));
    let done = Arc::new(Mutex::new(0usize));
    let total_chunks = chunks.len();
    let lines_arc: Arc<Vec<String>> = Arc::new(lines.to_vec());
    let queue = Arc::new(Mutex::new(VecDeque::from(chunks)));
    thread::scope(|scope| {
        for _ in 0..4 {
            let queue = queue.clone();
            let result = result.clone();
            let last_error = last_error.clone();
            let done = done.clone();
            let lines_arc = lines_arc.clone();
            let by_text = by_text.clone();
            let todo = todo.clone();
            scope.spawn(move || loop {
                let chunk = { queue.lock().unwrap().pop_front() };
                let Some(chunk) = chunk else { break };
                let indices = chunk.indices.clone();
                // Masukan rencana adalah baris UNIK (todo), jadi
                // indices sejajar 1:1 dengan baris text chunk.
                let translated_lines: Result<Vec<String>, String> =
                    wavelist_core::translate_chunk(chunk.text.clone(), target.to_string())
                        .map(|out| {
                            out.lines()
                                .map(|l| l.trim().to_string())
                                .collect::<Vec<_>>()
                        })
                        .map_err(|e| core_err_code(&e));
                match translated_lines {
                    Ok(translated) if translated.len() == indices.len() => {
                        let mut guard = result.lock().unwrap();
                        for (j, &ti) in indices.iter().enumerate() {
                            let Some(&line_idx) = todo.get(ti as usize) else {
                                continue;
                            };
                            if let Some(dups) = by_text.get(&lines_arc[line_idx]) {
                                for &dup in dups {
                                    guard[dup] = Some(translated[j].clone());
                                }
                            }
                        }
                    }
                    Ok(_) => {
                        *last_error.lock().unwrap() = err_code("translation_failed");
                    }
                    Err(e) => {
                        *last_error.lock().unwrap() = e;
                    }
                }
                let snapshot: Vec<String> = {
                    let guard = result.lock().unwrap();
                    lines_arc
                        .iter()
                        .enumerate()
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

    let missing = lines
        .iter()
        .enumerate()
        .filter(|(i, l)| !l.trim().is_empty() && result[*i].is_none())
        .count();
    let todo_total = lines.iter().filter(|l| !l.trim().is_empty()).count();
    if missing == todo_total {
        // Kuota penyedia (403/429) dibedakan supaya UI bisa bilang
        // "coba lagi nanti" dengan jujur, bukan error generik.
        if last_error.contains(":403") || last_error.contains(":429") {
            return Err(err_code("translation_quota"));
        }
        return Err(err_code("translation_failed"));
    }
    let out: Vec<String> = lines
        .iter()
        .enumerate()
        .map(|(i, original)| result[i].clone().unwrap_or_else(|| original.clone()))
        .collect();
    // Hasil sebagian pun disimpan; retry hanya baris bolong.
    let payload = json!({ "version": 1, "target": target, "lines": out });
    if let Ok(bytes) = serde_json::to_vec(&payload) {
        let _ = atomic_write(&cache_path, &bytes);
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn target_allowlist() {
        assert_eq!(normalize_target("en"), "en");
        assert_eq!(normalize_target("zh"), "zh-CN");
        assert_eq!(normalize_target("zh-CN"), "zh-CN");
        assert_eq!(normalize_target("xx"), "id");
        assert_eq!(normalize_target(""), "id");
    }
}
