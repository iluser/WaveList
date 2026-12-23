//! Helper JSON untuk WaveList Web: satu perintah per proses.
//! search <query> | related <videoId> | lyrics <id> <title> <artist> <dur> | resolve <id> <quality>
use wavelist_core::AudioQuality;

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let cmd = args.get(1).map(|s| s.as_str()).unwrap_or("");
    let out: Result<serde_json::Value, String> = (|| {
        match cmd {
            "search" => {
                let q = args.get(2).cloned().unwrap_or_default();
                let songs = wavelist_core::search_songs(q).map_err(|e| e.to_string())?;
                Ok(serde_json::to_value(songs).unwrap())
            }
            "related" => {
                let id = args.get(2).cloned().unwrap_or_default();
                let songs = wavelist_core::related_songs(id.clone()).map_err(|e| e.to_string())?;
                let curated = wavelist_core::curate_songs(songs, vec![id], vec![], vec![], 25);
                Ok(serde_json::to_value(curated).unwrap())
            }
            "lyrics" => {
                let id = args.get(2).cloned().unwrap_or_default();
                let title = args.get(3).cloned().unwrap_or_default();
                let artist = args.get(4).cloned().unwrap_or_default();
                let dur: u32 = args.get(5).and_then(|s| s.parse().ok()).unwrap_or(0);
                let ly = wavelist_core::lyrics(id, title, artist, dur).map_err(|e| e.to_string())?;
                Ok(serde_json::to_value(ly).unwrap())
            }
            "resolve" => {
                let id = args.get(2).cloned().unwrap_or_default();
                let quality = match args.get(3).map(|s| s.as_str()) {
                    Some("high") => AudioQuality::High,
                    Some("ultra") => AudioQuality::UltraSaver,
                    _ => AudioQuality::Saver,
                };
                let info = wavelist_core::resolve_stream_quality(id, quality)
                    .map_err(|e| e.to_string())?;
                Ok(serde_json::json!({
                    "url": info.url, "itag": info.itag, "mimeType": info.mime_type,
                    "bitrate": info.bitrate, "clientName": info.client_name,
                    "userAgent": info.user_agent
                }))
            }
            _ => Err("perintah tidak dikenal".into()),
        }
    })();
    match out {
        Ok(v) => println!("{}", serde_json::json!({ "ok": true, "data": v })),
        Err(e) => println!("{}", serde_json::json!({ "ok": false, "error": e })),
    }
}
