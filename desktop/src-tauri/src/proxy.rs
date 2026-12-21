//! Proxy stream lokal anti-throttle — inti backend desktop.
//!
//! Masalahnya (terbukti di Android, 16 Des 2026): googlevideo
//! men-throttle satu GET panjang sampai ±35 KB/s. ExoPlayer di Android
//! mengatasinya dengan ChunkedDataSource (Range tertutup 512 KB
//! berurutan). Webview desktop tidak bisa diatur begitu: elemen
//! <audio> meminta URL biasa dan melakukan Range sendiri — satu GET
//! terbuka yang akan di-throttle.
//!
//! Solusinya proxy HTTP lokal ini: webview memutar
//! `http://127.0.0.1:<port acak>/<token acak>/stream/<videoId>?q=high`,
//! dan proxy melayani Range webview dengan mengambil dari googlevideo
//! per chunk Range tertutup 512 KB berurutan — pola yang sama dengan
//! ChunkedDataSource Android. Seek = Range mulai tengah, langsung
//! dilayani dari offset itu. File unduhan dilayani dari disk di
//! `/file/<videoId>` dengan Range juga.
//!
//! Keamanan: hanya bind 127.0.0.1, port acak, token acak 128-bit di
//! path; tanpa token semua 404. Thread per koneksi.

use std::io::{Read, Seek, SeekFrom, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::Arc;
use std::thread;
use std::time::Duration;

use wavelist_core::{AudioQuality, ResolvePurpose, StreamInfo};

use crate::store::Store;
use crate::util::{
    core_err_code, err_code, err_code_detail, http, parse_quality, quality_tag, random_token,
    valid_video_id, Semaphore,
};

/// Ukuran chunk Range ke googlevideo — sama dengan Android.
pub const CHUNK: u64 = 512 * 1024;

pub struct ProxyServer {
    port: u16,
    token: String,
}

struct Ctx {
    token: String,
    store: Store,
    /// Maks 8 koneksi dilayani bersamaan (RAM/CPU kecil); sisanya
    /// antre di thread-nya masing-masing.
    slots: Semaphore,
}

impl ProxyServer {
    pub fn start(store: Store) -> Result<Arc<Self>, String> {
        let listener = TcpListener::bind(("127.0.0.1", 0)).map_err(|_| err_code("proxy_bind"))?;
        let port = listener
            .local_addr()
            .map_err(|_| err_code("proxy_bind"))?
            .port();
        // Token dari CSPRNG OS; gagal = proxy tidak start (jujur),
        // bukan token lemah yang bisa ditebak proses lokal lain.
        let token = random_token()?;
        let ctx = Arc::new(Ctx {
            token: token.clone(),
            store,
            slots: Semaphore::new(8),
        });
        thread::Builder::new()
            .name("wavelist-proxy".to_string())
            .spawn(move || {
                for conn in listener.incoming() {
                    match conn {
                        Ok(stream) => {
                            let ctx = ctx.clone();
                            thread::spawn(move || handle(stream, &ctx));
                        }
                        Err(_) => thread::sleep(Duration::from_millis(50)),
                    }
                }
            })
            .map_err(|_| err_code("proxy_bind"))?;
        Ok(Arc::new(ProxyServer { port, token }))
    }

    pub fn stream_url(&self, video_id: &str, quality: AudioQuality) -> String {
        format!(
            "http://127.0.0.1:{}/{}/stream/{}?q={}",
            self.port,
            self.token,
            video_id,
            quality_tag(quality)
        )
    }

    pub fn file_url(&self, video_id: &str) -> String {
        format!(
            "http://127.0.0.1:{}/{}/file/{}",
            self.port, self.token, video_id
        )
    }

    pub fn port(&self) -> u16 {
        self.port
    }
}

// ---------------------------------------------------------------------------
// HTTP minimal (request webview -> respons Range)
// ---------------------------------------------------------------------------

struct Request {
    method: String,
    path: String,
    query: String,
    range: Option<String>,
}

fn read_request(stream: &mut TcpStream) -> Option<Request> {
    stream.set_read_timeout(Some(Duration::from_secs(15))).ok();
    let mut buf: Vec<u8> = Vec::with_capacity(4096);
    let mut chunk = [0u8; 4096];
    loop {
        if buf.windows(4).any(|w| w == b"\r\n\r\n") || buf.len() > 16 * 1024 {
            break;
        }
        match stream.read(&mut chunk) {
            Ok(0) => break,
            Ok(n) => buf.extend_from_slice(&chunk[..n]),
            Err(_) => return None,
        }
    }
    let text = String::from_utf8_lossy(&buf);
    let mut lines = text.lines();
    let first = lines.next()?;
    let mut parts = first.split_whitespace();
    let method = parts.next()?.to_string();
    let target = parts.next()?.to_string();
    let (path, query) = match target.split_once('?') {
        Some((p, q)) => (p.to_string(), q.to_string()),
        None => (target, String::new()),
    };
    let mut range = None;
    for line in lines {
        if line.is_empty() {
            break;
        }
        if let Some((name, value)) = line.split_once(':') {
            if name.trim().eq_ignore_ascii_case("range") {
                range = Some(value.trim().to_string());
            }
        }
    }
    Some(Request {
        method,
        path,
        query,
        range,
    })
}

fn query_param(query: &str, key: &str) -> Option<String> {
    query.split('&').find_map(|pair| {
        let (k, v) = pair.split_once('=')?;
        if k == key {
            Some(v.to_string())
        } else {
            None
        }
    })
}

/// "bytes=a-b" / "bytes=a-" / "bytes=-n" terhadap total.
/// None = header tidak ada/tidak terbaca (layani penuh).
/// Err(()) = range di luar file (416).
fn parse_range(header: Option<&str>, total: u64) -> Result<Option<(u64, u64)>, ()> {
    let Some(h) = header else { return Ok(None) };
    let Some(spec) = h.trim().strip_prefix("bytes=") else {
        return Ok(None);
    };
    // Multi-range tidak dipakai webview untuk audio; ambil yang pertama.
    let spec = spec.split(',').next().unwrap_or("").trim();
    let Some((a, b)) = spec.split_once('-') else {
        return Ok(None);
    };
    let (a, b) = (a.trim(), b.trim());
    if total == 0 {
        return Err(());
    }
    if a.is_empty() {
        // Suffix: n byte terakhir.
        let n: u64 = b.parse().map_err(|_| ())?;
        if n == 0 {
            return Err(());
        }
        let start = total.saturating_sub(n);
        return Ok(Some((start, total - 1)));
    }
    let start: u64 = a.parse().map_err(|_| ())?;
    if start >= total {
        return Err(());
    }
    let end = if b.is_empty() {
        total - 1
    } else {
        b.parse::<u64>().map_err(|_| ())?.min(total - 1)
    };
    if end < start {
        return Err(());
    }
    Ok(Some((start, end)))
}

fn write_status(stream: &mut TcpStream, code: u16, text: &str, body: &str) {
    let resp = format!(
        "HTTP/1.1 {code} {text}\r\nContent-Type: text/plain; charset=utf-8\r\n\
         Content-Length: {}\r\nConnection: close\r\n\r\n{body}",
        body.len()
    );
    let _ = stream.write_all(resp.as_bytes());
}

fn write_media_headers(
    stream: &mut TcpStream,
    mime: &str,
    total: u64,
    range: Option<(u64, u64)>,
) -> std::io::Result<()> {
    let (code, text, len, content_range) = match range {
        Some((start, end)) => (
            206,
            "Partial Content",
            end - start + 1,
            format!("Content-Range: bytes {start}-{end}/{total}\r\n"),
        ),
        None => (200, "OK", total, String::new()),
    };
    let resp = format!(
        "HTTP/1.1 {code} {text}\r\nContent-Type: {mime}\r\n\
         Accept-Ranges: bytes\r\nContent-Length: {len}\r\n{content_range}\
         Cache-Control: no-store\r\nConnection: close\r\n\r\n"
    );
    stream.write_all(resp.as_bytes())
}

fn handle(mut stream: TcpStream, ctx: &Ctx) {
    stream.set_write_timeout(Some(Duration::from_secs(60))).ok();
    stream.set_nodelay(true).ok();
    let Some(req) = read_request(&mut stream) else {
        return;
    };
    if req.method != "GET" && req.method != "HEAD" {
        write_status(&mut stream, 405, "Method Not Allowed", "method not allowed");
        return;
    }
    // /<token>/stream/<videoId> atau /<token>/file/<videoId>
    let segs: Vec<&str> = req.path.split('/').filter(|s| !s.is_empty()).collect();
    if segs.len() != 3 || segs[0] != ctx.token {
        write_status(&mut stream, 404, "Not Found", "not found");
        return;
    }
    let (kind, video_id) = (segs[1], segs[2]);
    if !valid_video_id(video_id) {
        write_status(&mut stream, 404, "Not Found", "not found");
        return;
    }
    let head_only = req.method == "HEAD";
    let _slot = ctx.slots.acquire();
    match kind {
        "stream" => {
            let quality = parse_quality(&query_param(&req.query, "q").unwrap_or_default());
            serve_stream(
                &mut stream,
                video_id,
                quality,
                req.range.as_deref(),
                head_only,
            );
        }
        "file" => serve_file(&mut stream, ctx, video_id, req.range.as_deref(), head_only),
        _ => write_status(&mut stream, 404, "Not Found", "not found"),
    }
    let _ = stream.shutdown(std::net::Shutdown::Write);
}

// ---------------------------------------------------------------------------
// Stream dari googlevideo (chunk Range tertutup 512 KB)
// ---------------------------------------------------------------------------

/// Sesi upstream satu lagu: URL hasil resolve + klien yang sudah
/// terbukti ditolak (403) supaya fallback klien berikutnya.
#[derive(Clone)]
pub struct Upstream {
    video_id: String,
    quality: AudioQuality,
    purpose: ResolvePurpose,
    pub info: StreamInfo,
    pub total: u64,
    excluded: Vec<String>,
    /// Sudah pernah resolve segar klien yang sama sesudah 403?
    fresh_retried: bool,
    /// Upstream mengabaikan Range (balas 200 untuk bytes=0-0): chunk
    /// tidak bisa dipakai, layani satu GET penuh dengan skip.
    range_ignored: bool,
}

impl Upstream {
    pub fn resolve(video_id: &str, quality: AudioQuality) -> Result<Self, String> {
        Self::resolve_purpose(video_id, quality, ResolvePurpose::Play)
    }

    /// Resolve dengan tujuan eksplisit. Unduhan memakai
    /// ResolvePurpose::Download: core hanya mencoba klien
    /// file-penuh (VISIONOS/IOS_PRODUCER), tidak membuang putaran
    /// tangga 403 ke ANDROID_VR/IOS yang hanya melayani 1 MiB.
    pub fn resolve_purpose(
        video_id: &str,
        quality: AudioQuality,
        purpose: ResolvePurpose,
    ) -> Result<Self, String> {
        let mut excluded: Vec<String> = Vec::new();
        let mut last_err = String::new();
        // Maks 3 klien InnerTube (VISIONOS -> ANDROID_VR -> IOS).
        for _ in 0..4 {
            let info = wavelist_core::resolve_stream_purpose(
                video_id.to_string(),
                excluded.join(","),
                quality,
                purpose,
            )
            .map_err(|e| core_err_code(&e))?;
            match probe_total(&info) {
                Ok((total, range_ignored)) => {
                    return Ok(Upstream {
                        video_id: video_id.to_string(),
                        quality,
                        purpose,
                        info,
                        total,
                        excluded,
                        fresh_retried: false,
                        range_ignored,
                    });
                }
                Err(ProbeError::Forbidden) => {
                    // URL klien ini ditolak googlevideo: buang dari
                    // cache core dan coba klien berikutnya.
                    wavelist_core::invalidate_stream(video_id.to_string());
                    excluded.push(info.client_name.clone());
                    last_err = err_code_detail("stream_forbidden", &info.client_name);
                }
                Err(ProbeError::Other(e)) => return Err(e),
            }
        }
        Err(if last_err.is_empty() {
            err_code("stream_forbidden")
        } else {
            last_err
        })
    }

    /// Resolve ulang melewati klien yang baru saja kena 403 di tengah
    /// stream. Total bisa berubah bila formatnya beda; pemanggil tetap
    /// melayani rentang yang sudah dijanjikan ke webview.
    fn reresolve(&mut self, exclude_current: bool) -> Result<(), String> {
        wavelist_core::invalidate_stream(self.video_id.clone());
        if exclude_current {
            self.excluded.push(self.info.client_name.clone());
            self.fresh_retried = false;
        }
        let info = wavelist_core::resolve_stream_purpose(
            self.video_id.clone(),
            self.excluded.join(","),
            self.quality,
            self.purpose,
        )
        .map_err(|e| core_err_code(&e))?;
        let (total, range_ignored) = probe_total(&info).map_err(|e| match e {
            ProbeError::Forbidden => err_code("stream_forbidden"),
            ProbeError::Other(m) => m,
        })?;
        self.info = info;
        self.total = total;
        self.range_ignored = range_ignored;
        Ok(())
    }

    /// Ambil [start, end] dari googlevideo sebagai satu Range
    /// tertutup dan tulis langsung ke `out` dengan buffer kecil
    /// 64 KB — chunk 512 KB tidak ditampung utuh, apalagi file penuh.
    /// Mengembalikan jumlah byte tertulis. 403 -> resolve ulang klien
    /// cadangan lalu coba sekali lagi (hanya sebelum byte pertama
    /// tertulis; sesudah itu error diteruskan apa adanya).
    pub fn fetch_chunk_to(
        &mut self,
        start: u64,
        end: u64,
        out: &mut dyn Write,
    ) -> Result<u64, String> {
        self.fetch_chunk_to_mode(start, end, out, false)
    }

    /// Varian ketat untuk unduhan/resume: balasan 200 untuk Range
    /// dengan start > 0 DITOLAK (range_ignored). Menerimanya dengan
    /// skip seperti jalur stream berisiko menempel file utuh ke
    /// .part bila upstream berubah perilaku di tengah jalan —
    /// untuk file persisten, gagal jujur lebih aman daripada korup.
    pub fn fetch_chunk_to_strict(
        &mut self,
        start: u64,
        end: u64,
        out: &mut dyn Write,
    ) -> Result<u64, String> {
        self.fetch_chunk_to_mode(start, end, out, true)
    }

    /// Ambil chunk ke memori (maks 512 KB) untuk prefetch pipeline
    /// di serve_stream.
    pub fn fetch_chunk_vec(&mut self, start: u64, end: u64) -> Result<Vec<u8>, String> {
        let mut buf: Vec<u8> = Vec::with_capacity((end - start + 1) as usize);
        let n = self.fetch_chunk_to(start, end, &mut buf)?;
        if n != end - start + 1 {
            // Chunk pendek (upstream tutup lebih awal): kembalikan
            // apa adanya; pemanggil melanjutkan dari pos + n.
            buf.truncate(n as usize);
        }
        Ok(buf)
    }

    fn fetch_chunk_to_mode(
        &mut self,
        start: u64,
        end: u64,
        out: &mut dyn Write,
        strict_resume: bool,
    ) -> Result<u64, String> {
        // Tangga 403 (19 Des 2026): dulu hanya satu reresolve ke
        // klien berikutnya (ANDROID_VR/IOS yang hanya melayani chunk
        // pertama lalu 403) — unduhan buntu. Sekarang: URL segar
        // klien sama + sesi anonim baru dulu, lalu klien berikutnya
        // (IOS_PRODUCER file-penuh), jeda sopan antar percobaan.
        for attempt in 0..6 {
            let mut resp = http()
                .get(&self.info.url)
                .header("User-Agent", &self.info.user_agent)
                .header("Accept-Encoding", "identity")
                .header("Range", format!("bytes={start}-{end}"))
                .send()
                .map_err(|_| err_code("network"))?;
            let status = resp.status().as_u16();
            if status == 403 || status == 401 {
                if attempt == 5 {
                    return Err(err_code("stream_forbidden"));
                }
                if !self.fresh_retried {
                    self.fresh_retried = true;
                    wavelist_core::refresh_session();
                    self.reresolve(false)?;
                } else {
                    wavelist_core::refresh_session();
                    self.reresolve(true)?;
                }
                std::thread::sleep(Duration::from_millis(500 * (attempt as u64 + 1)));
                continue;
            }
            if status != 206 && status != 200 {
                return Err(err_code_detail("stream_http", &status.to_string()));
            }
            if strict_resume && status == 200 && start > 0 {
                return Err(err_code("range_ignored"));
            }
            // 200 untuk Range tertutup berarti Range diabaikan dan
            // badan = file penuh: lewati `start` byte, ambil sisanya
            // sebatas rentang yang diminta.
            let mut skip: u64 = if status == 200 { start } else { 0 };
            let mut remaining: u64 = end - start + 1;
            let mut written: u64 = 0;
            let mut buf = [0u8; 64 * 1024];
            while remaining > 0 {
                let n = resp.read(&mut buf).map_err(|_| err_code("network"))?;
                if n == 0 {
                    break;
                }
                let mut slice = &buf[..n];
                if skip > 0 {
                    let s = (skip as usize).min(slice.len());
                    slice = &slice[s..];
                    skip -= s as u64;
                }
                if slice.is_empty() {
                    continue;
                }
                let take = (remaining as usize).min(slice.len());
                out.write_all(&slice[..take])
                    .map_err(|_| err_code("file_write"))?;
                written += take as u64;
                remaining -= take as u64;
            }
            if written == 0 {
                return Err(err_code("stream_empty"));
            }
            return Ok(written);
        }
        Err(err_code("stream_empty"))
    }
}

enum ProbeError {
    Forbidden,
    Other(String),
}

/// Total ukuran file via Range bytes=0-0 (Content-Range), sekalian
/// membuktikan URL benar-benar dilayani sebelum header dikirim ke
/// webview. Balasan 200 = Range diabaikan upstream.
fn probe_total(info: &StreamInfo) -> Result<(u64, bool), ProbeError> {
    let resp = http()
        .get(&info.url)
        .header("User-Agent", &info.user_agent)
        .header("Range", "bytes=0-0")
        .send()
        .map_err(|_| ProbeError::Other(err_code("network")))?;
    let status = resp.status().as_u16();
    if status == 403 || status == 401 {
        return Err(ProbeError::Forbidden);
    }
    if status == 206 {
        let total = resp
            .headers()
            .get(reqwest::header::CONTENT_RANGE)
            .and_then(|v| v.to_str().ok())
            .and_then(|s| {
                s.rsplit('/')
                    .next()
                    .and_then(|t| t.trim().parse::<u64>().ok())
            })
            .ok_or_else(|| ProbeError::Other(err_code("stream_probe")))?;
        return Ok((total, false));
    }
    if status == 200 {
        let total = resp
            .headers()
            .get(reqwest::header::CONTENT_LENGTH)
            .and_then(|v| v.to_str().ok())
            .and_then(|s| s.trim().parse::<u64>().ok())
            .ok_or_else(|| ProbeError::Other(err_code("stream_probe")))?;
        return Ok((total, true));
    }
    Err(ProbeError::Other(err_code_detail(
        "stream_http",
        &status.to_string(),
    )))
}

fn serve_stream(
    stream: &mut TcpStream,
    video_id: &str,
    quality: AudioQuality,
    range_header: Option<&str>,
    head_only: bool,
) {
    let mut up = match Upstream::resolve(video_id, quality) {
        Ok(u) => u,
        Err(e) => {
            write_status(stream, 502, "Bad Gateway", &e);
            return;
        }
    };
    let range = match parse_range(range_header, up.total) {
        Ok(r) => r,
        Err(()) => {
            let resp = format!(
                "HTTP/1.1 416 Range Not Satisfiable\r\n\
                 Content-Range: bytes */{}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
                up.total
            );
            let _ = stream.write_all(resp.as_bytes());
            return;
        }
    };
    let (start, end) = range.unwrap_or((0, up.total.saturating_sub(1)));
    if write_media_headers(stream, &up.info.mime_type, up.total, range).is_err() || head_only {
        return;
    }
    if up.range_ignored {
        // Jalur darurat (tidak pernah teramati di VISIONOS): satu GET
        // penuh, lewati `start` byte, tulis sisanya. Lambat karena
        // throttle, tapi benar.
        serve_full_get_skip(stream, &up, start, end);
        return;
    }
    // Inti anti-throttle: chunk Range tertutup 512 KB berurutan,
    // dengan prefetch chunk BERIKUTNYA (0.3.0): selagi chunk N
    // ditulis ke webview, thread latar mengambil chunk N+1 ke
    // memori (maks 512 KB), jadi jeda resolve/RTT antar-chunk
    // tidak lagi mengosongkan buffer audio. Upstream hasil
    // prefetch (mungkin sudah reresolve sesudah 403) diadopsi
    // untuk chunk sesudahnya supaya tangga 403 tidak diulang.
    let mut pos = start;
    let mut prefetched: Option<(u64, Vec<u8>, Upstream)> = None;
    while pos <= end {
        let chunk_end = (pos + CHUNK - 1).min(end);
        let (bytes, next_up) = match prefetched.take() {
            Some((ppos, bytes, pup)) if ppos == pos && !bytes.is_empty() => (bytes, pup),
            _ => match up.fetch_chunk_vec(pos, chunk_end) {
                Ok(bytes) if !bytes.is_empty() => {
                    let adopted = up.clone();
                    (bytes, adopted)
                }
                Ok(_) => return,
                Err(e) => {
                    eprintln!("[proxy] stream {video_id} berhenti di {pos}/{end}: {e}");
                    return;
                }
            },
        };
        up = next_up;
        let written = bytes.len() as u64;
        // Mulai prefetch chunk berikut SEBELUM menulis chunk ini.
        let next_pos = pos + written;
        let prefetch_handle = if next_pos <= end {
            let mut pup = up.clone();
            let pend = (next_pos + CHUNK - 1).min(end);
            Some(thread::spawn(move || {
                let fetched = pup.fetch_chunk_vec(next_pos, pend);
                (next_pos, fetched, pup)
            }))
        } else {
            None
        };
        if stream.write_all(&bytes).is_err() {
            // Webview putus (seek/ganti lagu): tutup koneksi,
            // webview akan retry sendiri. Thread prefetch dibiarkan
            // selesai sendiri (maks satu chunk), hasilnya dibuang.
            return;
        }
        pos = next_pos;
        if let Some(handle) = prefetch_handle {
            match handle.join() {
                Ok((ppos, Ok(bytes), pup)) if !bytes.is_empty() => {
                    prefetched = Some((ppos, bytes, pup));
                }
                Ok((_, Ok(_), _)) => return, // chunk kosong: berhenti jujur
                Ok((_, Err(e), _)) => {
                    eprintln!("[proxy] stream {video_id} prefetch berhenti di {pos}/{end}: {e}");
                    return;
                }
                Err(_) => return,
            }
        }
    }
}

fn serve_full_get_skip(stream: &mut TcpStream, up: &Upstream, start: u64, end: u64) {
    let Ok(mut resp) = http()
        .get(&up.info.url)
        .header("User-Agent", &up.info.user_agent)
        .send()
    else {
        return;
    };
    let mut remaining_skip = start;
    let mut remaining = end - start + 1;
    let mut buf = [0u8; 64 * 1024];
    loop {
        match resp.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => {
                let mut slice = &buf[..n];
                if remaining_skip > 0 {
                    let skip = (remaining_skip as usize).min(slice.len());
                    slice = &slice[skip..];
                    remaining_skip -= skip as u64;
                }
                if slice.is_empty() {
                    continue;
                }
                let take = (remaining as usize).min(slice.len());
                if stream.write_all(&slice[..take]).is_err() {
                    return;
                }
                remaining -= take as u64;
                if remaining == 0 {
                    break;
                }
            }
            Err(_) => break,
        }
    }
}

// ---------------------------------------------------------------------------
// File unduhan dari disk
// ---------------------------------------------------------------------------

fn serve_file(
    stream: &mut TcpStream,
    ctx: &Ctx,
    video_id: &str,
    range_header: Option<&str>,
    head_only: bool,
) {
    let path = ctx.store.audio_path(video_id);
    let Ok(meta) = std::fs::metadata(&path) else {
        write_status(stream, 404, "Not Found", "unduhan tidak ketemu");
        return;
    };
    let total = meta.len();
    let mime = ctx
        .store
        .download_entry(video_id)
        .and_then(|e| {
            e.get("mime")
                .and_then(|m| m.as_str())
                .map(|s| s.to_string())
        })
        .unwrap_or_else(|| "audio/webm".to_string());
    let range = match parse_range(range_header, total) {
        Ok(r) => r,
        Err(()) => {
            let resp = format!(
                "HTTP/1.1 416 Range Not Satisfiable\r\n\
                 Content-Range: bytes */{total}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            );
            let _ = stream.write_all(resp.as_bytes());
            return;
        }
    };
    let (start, end) = range.unwrap_or((0, total.saturating_sub(1)));
    if write_media_headers(stream, &mime, total, range).is_err() || head_only || total == 0 {
        return;
    }
    let Ok(mut file) = std::fs::File::open(&path) else {
        return;
    };
    if file.seek(SeekFrom::Start(start)).is_err() {
        return;
    }
    let mut remaining = end - start + 1;
    let mut buf = [0u8; 64 * 1024];
    while remaining > 0 {
        let want = (remaining as usize).min(buf.len());
        match file.read(&mut buf[..want]) {
            Ok(0) => break,
            Ok(n) => {
                if stream.write_all(&buf[..n]).is_err() {
                    return;
                }
                remaining -= n as u64;
            }
            Err(_) => break,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn range_parsing() {
        assert_eq!(parse_range(None, 1000).unwrap(), None);
        assert_eq!(parse_range(Some("bytes=0-"), 1000).unwrap(), Some((0, 999)));
        assert_eq!(
            parse_range(Some("bytes=500-599"), 1000).unwrap(),
            Some((500, 599))
        );
        assert_eq!(
            parse_range(Some("bytes=500-99999"), 1000).unwrap(),
            Some((500, 999))
        );
        assert_eq!(
            parse_range(Some("bytes=-100"), 1000).unwrap(),
            Some((900, 999))
        );
        assert_eq!(parse_range(Some("bytes=0-0"), 1000).unwrap(), Some((0, 0)));
        assert!(parse_range(Some("bytes=1000-"), 1000).is_err());
        assert!(parse_range(Some("bytes=-0"), 1000).is_err());
        assert_eq!(parse_range(Some("ngawur"), 1000).unwrap(), None);
    }
}
