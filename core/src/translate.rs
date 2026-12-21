//! Terjemahan chunk lirik: MyMemory dulu, Google gtx cadangan —
//! dipindahkan dari Android LyricsTranslate.kt supaya satu
//! implementasi untuk Android + desktop. Jumlah baris hasil WAJIB
//! sejajar dengan masukan; bila tidak, error dikembalikan supaya
//! pemanggil bisa fallback per baris (bukan diam-diam menggeser
//! terjemahan ke baris yang salah).

use std::time::Duration;

use serde_json::Value;

use crate::{http, urlencode, CoreError, CoreResult};

/// Timeout ketat per penyedia: chunk terjemahan tidak boleh
/// menggantung UI lirik; dua penyedia gagal = error cepat.
const PROVIDER_TIMEOUT: Duration = Duration::from_secs(8);

fn http_get(url: &str) -> CoreResult<String> {
    let resp = http()
        .get(url)
        .timeout(PROVIDER_TIMEOUT)
        .header("User-Agent", "WaveList/0.8.2")
        .header("Accept", "application/json")
        .send()
        .map_err(|e| CoreError::Network(e.to_string()))?;
    let status = resp.status();
    let body = resp
        .text()
        .map_err(|e| CoreError::Network(e.to_string()))?;
    if !status.is_success() {
        return Err(CoreError::Http(format!("HTTP {status}")));
    }
    Ok(body)
}

fn my_memory(text: &str, target_lang: &str) -> CoreResult<String> {
    let url = format!(
        "https://api.mymemory.translated.net/get?q={}&langpair={}",
        urlencode(text),
        urlencode(&format!("autodetect|{target_lang}"))
    );
    let body = http_get(&url)?;
    let obj: Value = serde_json::from_str(&body)
        .map_err(|e| CoreError::Parse(format!("MyMemory: {e}")))?;
    let status = obj
        .get("responseStatus")
        .and_then(|v| v.as_i64().or_else(|| v.as_str().and_then(|s| s.parse().ok())))
        .unwrap_or(0);
    let translated = obj
        .pointer("/responseData/translatedText")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    if status != 200
        || translated.is_empty()
        || translated.to_uppercase().contains("QUERY LENGTH LIMIT")
        || translated
            .to_uppercase()
            .contains("YOU USED ALL AVAILABLE FREE TRANSLATIONS")
    {
        return Err(CoreError::Http(if status == 403 || status == 429 {
            "kuota terjemahan gratis habis (MyMemory)".to_string()
        } else {
            format!("MyMemory status {status}")
        }));
    }
    Ok(translated)
}

fn google_gtx(text: &str, target_lang: &str) -> CoreResult<String> {
    let url = format!(
        "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl={}&dt=t&q={}",
        urlencode(target_lang),
        urlencode(text)
    );
    let body = http_get(&url)?;
    let root: Value = serde_json::from_str(&body)
        .map_err(|e| CoreError::Parse(format!("Google gtx: {e}")))?;
    let segments = root
        .get(0)
        .and_then(|v| v.as_array())
        .ok_or_else(|| CoreError::Parse("respons Google kosong".to_string()))?;
    let out: String = segments
        .iter()
        .filter_map(|s| s.get(0).and_then(|v| v.as_str()))
        .collect::<String>()
        .trim()
        .to_string();
    if out.is_empty() {
        return Err(CoreError::Parse("respons Google kosong".to_string()));
    }
    Ok(out)
}

/// Sejajarkan hasil penyedia dengan baris masukan: jumlah baris sama
/// dan tidak ada baris hasil kosong. None = tidak sejajar.
fn align_lines(input: &str, output: &str) -> Option<String> {
    let want = input.split('\n').count();
    let lines: Vec<&str> = output.trim().split('\n').map(|l| l.trim()).collect();
    if lines.len() != want || lines.iter().any(|l| l.is_empty()) {
        return None;
    }
    Some(lines.join("\n"))
}

pub(crate) fn translate_chunk_impl(text: &str, target_lang: &str) -> CoreResult<String> {
    let text = text.trim_end_matches('\n');
    if text.trim().is_empty() {
        return Ok(String::new());
    }
    let target = if target_lang.trim().is_empty() { "id" } else { target_lang.trim() };
    let mut errors: Vec<String> = Vec::new();
    for (name, attempt) in [
        ("MyMemory", my_memory as fn(&str, &str) -> CoreResult<String>),
        ("Google", google_gtx as fn(&str, &str) -> CoreResult<String>),
    ] {
        match attempt(text, target) {
            Ok(out) => match align_lines(text, &out) {
                Some(aligned) => return Ok(aligned),
                None => errors.push(format!("{name}: jumlah baris hasil tidak sejajar")),
            },
            Err(e) => errors.push(e.to_string()),
        }
    }
    Err(CoreError::Parse(format!(
        "terjemahan chunk gagal: {}",
        errors.join("; ")
    )))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn align_lines_wajib_sejajar() {
        assert_eq!(
            align_lines("satu\ndua", "one\ntwo").as_deref(),
            Some("one\ntwo")
        );
        assert_eq!(align_lines("satu", " one ").as_deref(), Some("one"));
        // Baris hasil kurang/lebih/kosong = tidak sejajar.
        assert_eq!(align_lines("satu\ndua", "one two"), None);
        assert_eq!(align_lines("satu", "one\ntwo"), None);
        assert_eq!(align_lines("satu\ndua", "one\n\n"), None);
        assert_eq!(align_lines("satu\ndua", ""), None);
    }
}
