//! Helper JSON untuk WaveList Web: satu perintah per proses.
//! search <query> | related <videoId> |
//! lyrics|lyrics-fresh <id> <title> <artist> <dur> |
//! resolve <id> <saver|high|ultra|aac|aacsaver> | import <link> |
//! mix / translate-chunk / romanize (JSON lewat stdin).
//! Keluaran selalu satu baris JSON {ok:true,data} / {ok:false,error}.
use std::io::Read;

use serde_json::{json, Value};
use wavelist_core::{AudioQuality, MixGroup, Song};

/// Baca + parse JSON stdin. HANYA dipanggil perintah mix /
/// translate-chunk / romanize; perintah lain tidak menyentuh stdin
/// supaya tidak menggantung menunggu masukan yang tidak datang.
fn stdin_json() -> Result<Value, String> {
    let mut text = String::new();
    std::io::stdin()
        .read_to_string(&mut text)
        .map_err(|e| format!("stdin tidak terbaca: {e}"))?;
    serde_json::from_str(&text).map_err(|e| format!("JSON stdin tidak valid: {e}"))
}

/// Serialisasi lagu + titleKey dari core (normalisasi judul yang
/// sama persis dengan Android/desktop) supaya klien web bisa
/// membersihkan antrean konteks pencarian tanpa menduplikasi
/// aturan normalisasi di JavaScript.
fn songs_json(songs: Vec<Song>) -> Value {
    Value::Array(
        songs
            .into_iter()
            .map(|song| {
                let mut v = serde_json::to_value(&song).unwrap();
                if let Some(obj) = v.as_object_mut() {
                    obj.insert(
                        "titleKey".to_string(),
                        Value::String(wavelist_core::song_title_key(song)),
                    );
                }
                v
            })
            .collect(),
    )
}

fn string_list(v: Option<&Value>) -> Vec<String> {
    v.and_then(|x| x.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|x| x.as_str().map(|s| s.to_string()))
                .collect()
        })
        .unwrap_or_default()
}

/// Mix Harian: stdin {seeds:[{song,weight,reasonKey,reasonArtist}],
/// yesterdayIds, hiddenIds, hiddenArtists, limit}. Maks 5 seed;
/// seed yang related-nya gagal dilewati (mix tetap jalan dari seed
/// lain), bukan menggagalkan seluruh permintaan.
fn cmd_mix() -> Result<Value, String> {
    let input = stdin_json()?;
    let seeds = input
        .get("seeds")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    // Parse seed dulu (song wajib berbentuk Song camelCase);
    // seed rusak dilewati seperti seed yang related-nya gagal.
    let mut parsed: Vec<(Song, f64, String, String)> = Vec::new();
    for seed in seeds.into_iter().take(5) {
        let Some(mut song_value) = seed.get("song").cloned() else {
            continue;
        };
        // Song tidak punya serde default: lengkapi field opsional
        // yang mungkin tidak dikirim klien supaya seed tidak gugur
        // hanya karena album/thumbnailUrl absen.
        if let Some(obj) = song_value.as_object_mut() {
            obj.entry("album").or_insert(Value::Null);
            obj.entry("thumbnailUrl").or_insert(Value::Null);
            obj.entry("durationSeconds").or_insert(json!(0));
            obj.entry("title").or_insert(json!(""));
            obj.entry("artist").or_insert(json!(""));
        }
        let Ok(song) = serde_json::from_value::<Song>(song_value) else {
            continue;
        };
        if song.video_id.trim().is_empty() {
            continue;
        }
        let weight = seed
            .get("weight")
            .and_then(|v| v.as_f64())
            .filter(|w| w.is_finite() && *w > 0.0)
            .unwrap_or(1.0);
        let reason_key = seed
            .get("reasonKey")
            .and_then(|v| v.as_str())
            .unwrap_or_default()
            .to_string();
        let reason_artist = seed
            .get("reasonArtist")
            .and_then(|v| v.as_str())
            .filter(|s| !s.trim().is_empty())
            .unwrap_or(&song.artist)
            .to_string();
        parsed.push((song, weight, reason_key, reason_artist));
    }
    let seed_songs: Vec<Song> = parsed.iter().map(|(song, ..)| song.clone()).collect();
    // related_songs per seed paralel (maks 5): berurutan bisa
    // 5x latensi radio dan menembus timeout server.
    let groups: Vec<MixGroup> = std::thread::scope(|scope| {
        let handles: Vec<_> = parsed
            .into_iter()
            .map(|(song, weight, reason_key, reason_artist)| {
                scope.spawn(move || {
                    wavelist_core::related_songs(song.video_id.clone())
                        .ok()
                        .map(|songs| MixGroup {
                            songs,
                            reason_key,
                            reason_artist,
                            weight,
                        })
                })
            })
            .collect();
        handles
            .into_iter()
            .filter_map(|h| h.join().ok().flatten())
            .collect()
    });
    let limit = input
        .get("limit")
        .and_then(|v| v.as_u64())
        .map(|n| n.min(200) as u32)
        .unwrap_or(30);
    let picks = wavelist_core::daily_mix_blend(
        groups,
        string_list(input.get("yesterdayIds")),
        seed_songs,
        string_list(input.get("hiddenIds")),
        string_list(input.get("hiddenArtists")),
        limit,
    );
    // MixPick terserialisasi camelCase: [{song,reasonKey,reasonArtist}].
    Ok(serde_json::to_value(picks).unwrap())
}

/// Impor playlist publik: track ber-videoId (YouTube) langsung jadi
/// Song; track Spotify dicocokkan lewat search "judul artis" +
/// match_imported_track, maks 50 track dicocokkan (tiap pencocokan =
/// satu pencarian jaringan) — sisanya dibuang dan maybeTruncated
/// dipaksa true supaya UI menyebutkannya, tidak diam-diam memotong.
fn cmd_import(link: &str) -> Result<Value, String> {
    const MAX_MATCHED: usize = 50;
    let playlist =
        wavelist_core::fetch_playlist(link.to_string()).map_err(|e| e.to_string())?;
    let mut maybe_truncated = playlist.maybe_truncated;
    // slots menjaga urutan playlist walau pencocokan paralel.
    let mut slots: Vec<Option<Song>> = vec![None; playlist.tracks.len()];
    let mut to_match: Vec<(usize, wavelist_core::ImportedTrack)> = Vec::new();
    for (i, track) in playlist.tracks.into_iter().enumerate() {
        match &track.video_id {
            Some(video_id) if !video_id.trim().is_empty() => {
                slots[i] = Some(Song {
                    video_id: video_id.clone(),
                    title: track.title,
                    artist: track.artist,
                    album: None,
                    duration_seconds: track.duration_seconds,
                    thumbnail_url: track.thumbnail_url,
                });
            }
            _ => {
                if to_match.len() < MAX_MATCHED {
                    to_match.push((i, track));
                } else {
                    maybe_truncated = true;
                }
            }
        }
    }
    // Cocokkan per batch 5 paralel: 50 pencarian berurutan terlalu
    // lama untuk satu permintaan HTTP. Track yang pencariannya gagal
    // atau tidak ada kandidat yakin dilewati, bukan error total.
    for batch in to_match.chunks(5) {
        let results: Vec<(usize, Option<Song>)> = std::thread::scope(|scope| {
            let handles: Vec<_> = batch
                .iter()
                .map(|(i, track)| {
                    scope.spawn(move || {
                        let query = format!("{} {}", track.title, track.artist);
                        let found = wavelist_core::search_songs(query)
                            .ok()
                            .and_then(|candidates| {
                                wavelist_core::match_imported_track(
                                    track.title.clone(),
                                    track.artist.clone(),
                                    track.duration_seconds,
                                    candidates,
                                )
                            });
                        (*i, found)
                    })
                })
                .collect();
            handles
                .into_iter()
                .filter_map(|h| h.join().ok())
                .collect()
        });
        for (i, song) in results {
            slots[i] = song;
        }
    }
    let songs: Vec<Song> = slots.into_iter().flatten().collect();
    Ok(json!({
        "name": playlist.name,
        "source": playlist.source,
        "maybeTruncated": maybe_truncated,
        "songs": songs,
    }))
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let cmd = args.get(1).map(|s| s.as_str()).unwrap_or("");
    let out: Result<Value, String> = (|| {
        match cmd {
            "search" => {
                let q = args.get(2).cloned().unwrap_or_default();
                let songs = wavelist_core::search_songs(q).map_err(|e| e.to_string())?;
                Ok(songs_json(songs))
            }
            "related" => {
                let id = args.get(2).cloned().unwrap_or_default();
                // Judul lagu pemicu (argumen sesudah id, boleh
                // mengandung spasi): related berjudul sama dengan
                // pemicu + duplikat judul dalam batch ditolak core.
                let seed_title = args[3..].join(" ");
                let songs = wavelist_core::related_songs(id.clone()).map_err(|e| e.to_string())?;
                let seed = Song {
                    video_id: id.clone(),
                    title: seed_title,
                    artist: String::new(),
                    album: None,
                    duration_seconds: 0,
                    thumbnail_url: None,
                };
                let curated = wavelist_core::curate_songs(
                    songs,
                    vec![id],
                    vec![seed],
                    vec![],
                    vec![],
                    25,
                );
                Ok(songs_json(curated))
            }
            "lyrics" | "lyrics-fresh" => {
                let id = args.get(2).cloned().unwrap_or_default();
                let title = args.get(3).cloned().unwrap_or_default();
                let artist = args.get(4).cloned().unwrap_or_default();
                let dur: u32 = args.get(5).and_then(|s| s.parse().ok()).unwrap_or(0);
                let ly = if cmd == "lyrics-fresh" {
                    wavelist_core::lyrics_fresh(id, title, artist, dur)
                } else {
                    wavelist_core::lyrics(id, title, artist, dur)
                }
                .map_err(|e| e.to_string())?;
                Ok(serde_json::to_value(ly).unwrap())
            }
            "resolve" => {
                let id = args.get(2).cloned().unwrap_or_default();
                let quality = match args.get(3).map(|s| s.as_str()) {
                    Some("high") => AudioQuality::High,
                    Some("ultra") => AudioQuality::UltraSaver,
                    Some("aac") => AudioQuality::Aac,
                    Some("aacsaver") => AudioQuality::AacSaver,
                    _ => AudioQuality::Saver,
                };
                let info = wavelist_core::resolve_stream_quality(id, quality)
                    .map_err(|e| e.to_string())?;
                Ok(json!({
                    "url": info.url, "itag": info.itag, "mimeType": info.mime_type,
                    "bitrate": info.bitrate, "clientName": info.client_name,
                    "userAgent": info.user_agent
                }))
            }
            "mix" => cmd_mix(),
            "import" => {
                // Link boleh mengandung spasi (tempelan dari chat):
                // gabung semua argumen sesudah perintah.
                let link = args[2..].join(" ");
                if link.trim().is_empty() {
                    return Err("link kosong".into());
                }
                cmd_import(link.trim())
            }
            "translate-chunk" => {
                let input = stdin_json()?;
                let text = input
                    .get("text")
                    .and_then(|v| v.as_str())
                    .ok_or("text wajib string")?;
                let target = input
                    .get("target")
                    .and_then(|v| v.as_str())
                    .ok_or("target wajib string")?;
                let hasil = wavelist_core::translate_chunk(text.to_string(), target.to_string())
                    .map_err(|e| e.to_string())?;
                Ok(json!({ "text": hasil }))
            }
            "romanize" => {
                let input = stdin_json()?;
                // Panjang + urutan wajib sejajar baris masukan:
                // elemen bukan string jadi "" di posisinya, bukan
                // dibuang (menggeser indeks baris berikutnya).
                let hasil: Vec<String> = input
                    .get("lines")
                    .and_then(|v| v.as_array())
                    .map(|arr| {
                        arr.iter()
                            .map(|l| {
                                l.as_str()
                                    .map(|s| wavelist_core::romanize_line(s.to_string()))
                                    .unwrap_or_default()
                            })
                            .collect()
                    })
                    .unwrap_or_default();
                Ok(json!({ "lines": hasil }))
            }
            _ => Err("perintah tidak dikenal".into()),
        }
    })();
    match out {
        Ok(v) => println!("{}", json!({ "ok": true, "data": v })),
        Err(e) => println!("{}", json!({ "ok": false, "error": e })),
    }
}
