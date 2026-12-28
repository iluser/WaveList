//! Command Tauri pembungkus algoritma inti bersama (0.3.0, Tahap 1+2):
//! kurasi radio, shuffle bag, bobot seed Mix (decay), blend Mix
//! Harian, perencanaan chunk terjemahan, terjemahan satu chunk, dan
//! romanisasi lirik. Logika algoritmanya hidup SEKALI di
//! `wavelist-core` (dipakai Android + desktop); file ini hanya
//! menerjemahkan tipe JSON frontend <-> tipe core.
//!
//! Kontrak core (record serde camelCase di JSON: reasonKey,
//! reasonArtist; nama field Rust snake_case):
//! - `MixGroup { songs, reason_key, reason_artist, weight }`
//! - `MixPick { song, reason_key, reason_artist }`
//! - `TranslationChunk { indices, text }` — indices semua
//!   kemunculan, dikelompokkan per baris unik urutan `text`.
//! - `curate_songs`, `shuffle_bag`, `mix_seed_weight`,
//!   `daily_mix_blend`, `plan_translation_chunks`,
//!   `translate_chunk`, `romanize_line`
//!
//! `reason_key` adalah KUNCI stabil (mis. "liked"/"frequent"/
//! "listened"/"cold_start"), bukan label tampil: frontend
//! menerjemahkannya ke bahasa UI aktif saat render, dan cache Mix
//! menyimpan kunci ini — bukan teks bahasa lama.

use serde::{Deserialize, Serialize};
use wavelist_core::Song;

use crate::commands::blocking;
use crate::util::core_err_code;

/// Cermin JSON `wavelist_core::MixGroup` (camelCase).
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MixGroupDto {
    pub songs: Vec<Song>,
    pub reason_key: String,
    pub reason_artist: String,
    pub weight: f64,
}

/// Cermin JSON `wavelist_core::MixPick` (camelCase).
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MixPickDto {
    pub song: Song,
    pub reason_key: String,
    pub reason_artist: String,
}

/// Cermin JSON `wavelist_core::TranslationChunk`.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranslationChunkDto {
    pub indices: Vec<u32>,
    pub text: String,
}

impl From<MixGroupDto> for wavelist_core::MixGroup {
    fn from(d: MixGroupDto) -> Self {
        wavelist_core::MixGroup {
            songs: d.songs,
            reason_key: d.reason_key,
            reason_artist: d.reason_artist,
            weight: d.weight,
        }
    }
}

impl From<wavelist_core::MixPick> for MixPickDto {
    fn from(p: wavelist_core::MixPick) -> Self {
        MixPickDto {
            song: p.song,
            reason_key: p.reason_key,
            reason_artist: p.reason_artist,
        }
    }
}

impl From<TranslationChunkDto> for wavelist_core::TranslationChunk {
    fn from(d: TranslationChunkDto) -> Self {
        wavelist_core::TranslationChunk {
            indices: d.indices,
            text: d.text,
        }
    }
}

impl From<wavelist_core::TranslationChunk> for TranslationChunkDto {
    fn from(c: wavelist_core::TranslationChunk) -> Self {
        TranslationChunkDto {
            indices: c.indices,
            text: c.text,
        }
    }
}

/// Kurasi kandidat radio/related: dedup versi, tolak judul sama
/// dengan `exclude_songs` (pemicu/antrean saat ini) + duplikat
/// judul dalam batch, batas per artis, spacing artis, filter
/// durasi — semua di core. `exclude_ids` adalah lagu yang sudah
/// dikenal antrean/konteks.
#[tauri::command]
pub async fn curate_songs(
    candidates: Vec<Song>,
    exclude_ids: Vec<String>,
    exclude_songs: Vec<Song>,
    hidden_ids: Vec<String>,
    hidden_artists: Vec<String>,
    limit: u32,
) -> Result<Vec<Song>, String> {
    blocking(move || {
        Ok(wavelist_core::curate_songs(
            candidates,
            exclude_ids,
            exclude_songs,
            hidden_ids,
            hidden_artists,
            limit,
        ))
    })
    .await
}

/// Antrean konteks hasil pencarian: sesudah lagu terpilih, buang
/// judul sama dengan terpilih + duplikat judul sesamanya (core).
/// Playlist buatan pengguna tidak lewat command ini.
#[tauri::command]
pub async fn search_queue_context(
    songs: Vec<Song>,
    selected_index: u32,
) -> Result<Vec<Song>, String> {
    blocking(move || Ok(wavelist_core::search_queue_context(songs, selected_index))).await
}

/// Urutan shuffle-bag: tiap lagu muncul sekali sebelum kantong
/// diisi ulang, artis sama tidak beruntun bila bisa dihindari.
/// Lagu yang sedang bunyi (`current_id`, kosong bila tidak ada)
/// tidak ikut kantong.
#[tauri::command]
pub async fn shuffle_bag(
    songs: Vec<Song>,
    current_id: String,
    seed: u64,
) -> Result<Vec<Song>, String> {
    blocking(move || Ok(wavelist_core::shuffle_bag(songs, current_id, seed))).await
}

/// Bobot satu seed Mix dengan decay waktu (half-life di core).
/// `days_since_last_played` negatif/NaN dinormalisasi frontend
/// menjadi besar (belum pernah diputar).
#[tauri::command]
pub async fn mix_seed_weight(
    liked: bool,
    play_count: u32,
    days_since_last_played: f64,
) -> Result<f64, String> {
    blocking(move || {
        Ok(wavelist_core::mix_seed_weight(
            liked,
            play_count,
            days_since_last_played,
        ))
    })
    .await
}

/// Bentuk batch dari `mix_seed_weight`: satu invoke untuk seluruh
/// kandidat seed (riwayat + disukai bisa ratusan), urutan hasil
/// sama dengan urutan masukan.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MixSeedWeightInput {
    pub liked: bool,
    pub play_count: u32,
    pub days_since_last_played: f64,
}

#[tauri::command]
pub async fn mix_seed_weights(items: Vec<MixSeedWeightInput>) -> Result<Vec<f64>, String> {
    blocking(move || {
        Ok(items
            .iter()
            .map(|i| {
                wavelist_core::mix_seed_weight(i.liked, i.play_count, i.days_since_last_played)
            })
            .collect())
    })
    .await
}

/// Blend grup related per seed menjadi Mix Harian (round-robin
/// berbobot + kurasi keberagaman di core). Memori impression
/// kemarin (`yesterday_ids`) dan lagu/artis tersembunyi
/// ditegakkan core; lagu kemarin hanya boleh masuk belakangan
/// bila hasil < limit/2.
#[tauri::command]
pub async fn daily_mix_blend(
    groups: Vec<MixGroupDto>,
    yesterday_ids: Vec<String>,
    exclude_songs: Vec<Song>,
    hidden_ids: Vec<String>,
    hidden_artists: Vec<String>,
    limit: u32,
) -> Result<Vec<MixPickDto>, String> {
    blocking(move || {
        let groups: Vec<wavelist_core::MixGroup> = groups.into_iter().map(Into::into).collect();
        Ok(
            wavelist_core::daily_mix_blend(
                groups,
                yesterday_ids,
                exclude_songs,
                hidden_ids,
                hidden_artists,
                limit,
            )
            .into_iter()
            .map(Into::into)
            .collect(),
        )
    })
    .await
}

/// Rencanakan chunk terjemahan (dedup chorus + batas karakter/
/// baris penyedia) di core; hasil dipakai `translate_chunk`.
#[tauri::command]
pub async fn plan_translation_chunks(
    lines: Vec<String>,
) -> Result<Vec<TranslationChunkDto>, String> {
    blocking(move || {
        Ok(wavelist_core::plan_translation_chunks(lines)
            .into_iter()
            .map(Into::into)
            .collect())
    })
    .await
}

/// Terjemahkan satu chunk (baris digabung "\n") ke `target_lang`
/// (id/en/zh/es/ja/ko). Jumlah baris hasil wajib sejajar dengan
/// masukan; bila tidak core mengembalikan error.
#[tauri::command]
pub async fn translate_chunk(text: String, target_lang: String) -> Result<String, String> {
    blocking(move || {
        wavelist_core::translate_chunk(text, target_lang).map_err(|e| core_err_code(&e))
    })
    .await
}

/// Romanisasi satu baris lirik (Hangul/Kana/Kiril/Arab -> Latin);
/// string KOSONG bila aksara baris tidak didukung (frontend
/// menyembunyikan baris romanisasi untuk lagu seperti itu).
#[tauri::command]
pub async fn romanize_line(text: String) -> Result<String, String> {
    blocking(move || Ok(wavelist_core::romanize_line(text))).await
}

/// Bentuk batch `romanize_line` untuk seluruh lirik satu lagu —
/// satu invoke, bukan satu per baris.
#[tauri::command]
pub async fn romanize_lines(lines: Vec<String>) -> Result<Vec<String>, String> {
    blocking(move || {
        Ok(lines
            .into_iter()
            .map(wavelist_core::romanize_line)
            .collect())
    })
    .await
}
