# WaveList Desktop — backend (Tauri v2)

Frontend di `../src` (Vite, dev di http://localhost:5173, build ke
`../dist`). Backend ini menyediakan command + event berikut.

## Command (invoke)

Semua argumen camelCase; lagu berbentuk
`{videoId,title,artist,album,durationSeconds,thumbnailUrl}`.

| Command | Argumen | Hasil |
|---|---|---|
| `search_songs` | `{query}` | `Song[]` |
| `related_songs` | `{videoId}` | `Song[]` |
| `lyrics` | `{videoId,title,artist,durationSeconds}` | `{lines:[{startMs,text}],synced,source}` — cache lirik unduhan dibaca dulu |
| `translate_lyrics` | `{lines:(string\|{startMs,text})[]}` | `string[]` sejajar baris (MyMemory, cache per hash) |
| `fetch_playlist` | `{link}` | `{name,source,tracks:[{title,artist,durationSeconds,videoId,thumbnailUrl}],maybeTruncated}` |
| `match_track` | `{title,artist,durationSeconds,candidates:Song[]}` | `Song \| null` |
| `stream_url` | `{videoId,quality:"high"\|"saver"\|"ultra"}` | URL proxy lokal untuk `<audio src>` |
| `downloaded_url` | `{videoId}` | URL proxy file unduhan \| `null` |
| `download_song` | `{song,quality}` | `{videoId,status:"downloading"}` / entri unduhan; progres via event |
| `list_downloads` | — | `[{song,sizeBytes,hasLyrics,mime,downloadedAt}]` |
| `delete_download` | `{videoId}` | `bool` |
| `load_state` / `save_state` | — / `{state}` | JSON bebas frontend (`state.json` + `.bak`, atomik) |
| `write_backup` / `read_backup` | `{path,state}` / `{path}` | JSON apa adanya (format wavelist-backup v1) |
| `check_update` | — | `{available,currentVersion,version,tag,notes,assetName,assetUrl,size,digest} \| null` (tag `desktop-v*`) |
| `download_update` | `{assetUrl,assetName}` | path installer di folder Downloads (SHA-256 diverifikasi) |
| `open_path` | `{path}` | buka installer/file dengan aplikasi OS |
| `app_version` | — | `"0.1.0"` |

## Event

- `download-progress` `{videoId,percent,downloaded,total,status:"downloading"|"done"|"error",error}`
- `tray-action` `{action:"playpause"|"next"|"previous"}` (menu tray;
  "Buka WaveList"/"Keluar" ditangani backend)
- `media-key` `{action:"playpause"|"next"|"previous"}` (tombol media
  keyboard; registrasi bisa gagal bila dipakai aplikasi lain)

## Proxy stream anti-throttle

`stream_url` mengembalikan
`http://127.0.0.1:<port acak>/<token>/stream/<videoId>?q=high`.
Proxy melayani Range webview (termasuk seek + HEAD) dengan mengambil
dari googlevideo per chunk Range tertutup 512 KB berurutan — satu GET
panjang di-throttle googlevideo ±35 KB/s, chunk tidak. Klien yang
kena 403 diganti klien InnerTube berikutnya di tengah stream.
Unduhan dilayani dari disk di `/file/<videoId>`.

## Data (app data dir)

```
state.json (+ .bak)
downloads/<videoId>.audio / .audio.part (resume) / .lyrics.json
downloads/index.json
translation-cache/<sha256>.json
```

## Build

Butuh Rust + dependensi sistem Tauri v2 (Linux: webkit2gtk-4.1,
gtk3, soup3, ayatana-appindicator3, rsvg2; Windows: WebView2 + MSVC).
Bundle: Linux AppImage+deb, Windows NSIS (lihat
`tauri.linux.conf.json` / `tauri.windows.conf.json`).

Probe anti-throttle tanpa GUI:
`cargo run --release --bin proxy-probe -- "evaluasi hindia"`
