'use strict';
/** WaveList Web — server kecil: PWA statis + API + proxy stream chunk. */
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { execFile } = require('child_process');

const PORT = parseInt(process.env.WAVE_PORT || '3011', 10);
const HELPER = process.env.WAVE_HELPER || path.join(__dirname, 'helper', 'target', 'release', 'wavelist-web-helper');
const SECRET_FILE = process.env.WAVE_SECRET_FILE || path.join(__dirname, '.secret');
const CACHE_DIR = process.env.WAVE_CACHE_DIR || path.join(__dirname, 'cache');
const CACHE_CAP = 500 * 1024 * 1024;
const PUBLIC = path.join(__dirname, 'public');
fs.mkdirSync(CACHE_DIR, { recursive: true });
let SECRET = '';
try { SECRET = fs.readFileSync(SECRET_FILE, 'utf8').trim(); } catch {}
if (!SECRET) { SECRET = crypto.randomBytes(32).toString('hex'); fs.writeFileSync(SECRET_FILE, SECRET, { mode: 0o600 }); }

const ID_RE = /^[A-Za-z0-9_-]{6,20}$/;
const resolveCache = new Map(); // id+quality -> {info, at}
const trackCache = new Map(); // id -> {song, at} metadata oEmbed
const rate = new Map(); // ip+bucket -> [timestamps]
function rateOk(ip, bucket, limit) {
  const now = Date.now(); const key = ip + ':' + bucket;
  const arr = (rate.get(key) || []).filter((t) => now - t < 60000);
  if (arr.length >= limit) { rate.set(key, arr); return false; }
  arr.push(now); rate.set(key, arr); return true;
}
function sign(id, exp, quality) {
  return crypto.createHmac('sha256', SECRET).update(`${id}.${exp}.${quality}`).digest('base64url');
}
function makeToken(id, ttlSec = 6 * 3600, quality = 'saver') {
  const exp = Math.floor(Date.now() / 1000) + ttlSec;
  return `${exp}.${quality}.${sign(id, exp, quality)}`;
}
const QUALITIES = ['saver', 'high', 'ultra', 'aac', 'aacsaver'];
function checkToken(id, token) {
  const parts = String(token || '').split('.');
  if (parts.length !== 3) return null;
  const [expS, quality, sig] = parts;
  const exp = parseInt(expS, 10);
  if (!exp || exp < Math.floor(Date.now() / 1000)) return null;
  if (!QUALITIES.includes(quality)) return null;
  const expect = sign(id, exp, quality);
  if (sig.length !== expect.length || !crypto.timingSafeEqual(Buffer.from(sig), Buffer.from(expect))) return null;
  return quality;
}
/** Jalankan helper satu perintah. `input` (objek) dikirim sebagai
 * JSON lewat stdin — hanya untuk perintah mix/translate-chunk/
 * romanize; perintah lain tidak membaca stdin. `timeoutMs` lebih
 * longgar untuk mix/import yang menembak jaringan berkali-kali. */
function helper(args, input = null, timeoutMs = 30000) {
  return new Promise((resolve, reject) => {
    const child = execFile(HELPER, args,
      { timeout: timeoutMs, maxBuffer: 4 * 1024 * 1024 }, (err, stdout) => {
        if (err && !stdout) return reject(err);
        try {
          const j = JSON.parse(String(stdout).trim().split('\n').pop());
          if (!j.ok) return reject(new Error(j.error || 'helper gagal'));
          resolve(j.data);
        } catch (e) { reject(e); }
      });
    // execFile async tidak punya opsi input (itu khusus versi sync):
    // tulis JSON ke stdin anak lalu tutup, supaya helper yang
    // membaca stdin tidak menggantung sampai timeout.
    child.stdin.on('error', () => {});
    child.stdin.end(input !== null ? JSON.stringify(input) : undefined);
  });
}
async function resolveStream(id, quality) {
  const key = id + ':' + quality;
  const hit = resolveCache.get(key);
  if (hit && Date.now() - hit.at < 30 * 60000) return hit.info;
  const info = await helper(['resolve', id, quality]);
  resolveCache.set(key, { info, at: Date.now() });
  return info;
}
function cacheFile(id, quality) { return path.join(CACHE_DIR, `${id}-${quality}.audio`); }
/** Meta samping cache: Content-Type asli stream (AAC = audio/mp4,
 * Opus = audio/webm) — nama file cache tidak membedakannya dan
 * Safari menolak audio/mp4 yang dilabeli webm, begitu pula sebaliknya. */
function cacheMetaFile(cached) { return cached + '.meta.json'; }
function cachedContentType(cached, quality) {
  try {
    const meta = JSON.parse(fs.readFileSync(cacheMetaFile(cached), 'utf8'));
    if (typeof meta.contentType === 'string' && /^audio\/[a-z0-9.+-]+$/i.test(meta.contentType)) {
      return meta.contentType;
    }
  } catch {}
  // Cache lama tanpa meta: tebak dari kualitas token.
  return quality.startsWith('aac') ? 'audio/mp4' : 'audio/webm';
}
function pruneCache() {
  try {
    const files = fs.readdirSync(CACHE_DIR)
      .filter((f) => f.endsWith('.audio'))
      .map((f) => {
        const p = path.join(CACHE_DIR, f); const st = fs.statSync(p);
        return { p, size: st.size, mtime: st.mtimeMs };
      }).sort((a, b) => a.mtime - b.mtime);
    let total = files.reduce((s, f) => s + f.size, 0);
    for (const f of files) {
      if (total <= CACHE_CAP) break;
      fs.unlinkSync(f.p);
      try { fs.unlinkSync(cacheMetaFile(f.p)); } catch {}
      total -= f.size;
    }
  } catch {}
}
function sendJson(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(body);
}
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json', '.webmanifest': 'application/manifest+json', '.png': 'image/png', '.svg': 'image/svg+xml', '.ico': 'image/x-icon' };
/** Preview share per lagu: /play/<id> menyuntikkan meta OG lagu itu
 * (judul, artis, sampul) ke index.html di server, supaya crawler
 * WhatsApp/Telegram/X menampilkan lagu yang dibagikan, bukan logo
 * generik. Manusia tetap menerima aplikasi yang sama. Metadata dari
 * oEmbed YouTube, di-cache 24 jam per id (termasuk kegagalan, agar
 * crawler berulang tidak menghajar upstream). */
const ogCache = new Map(); // id -> {meta|null, at}
function escAttr(s) {
  return String(s).replace(/&/g, '&amp;').replace(/"/g, '&quot;')
    .replace(/</g, '&lt;').replace(/>/g, '&gt;');
}
async function songMeta(id) {
  const hit = ogCache.get(id);
  if (hit && Date.now() - hit.at < 24 * 3600 * 1000) return hit.meta;
  let meta = null;
  try {
    const r = await fetch('https://www.youtube.com/oembed?format=json&url='
      + encodeURIComponent('https://www.youtube.com/watch?v=' + id),
      { signal: AbortSignal.timeout(5000) });
    if (r.ok) {
      const j = await r.json();
      const title = String(j.title || '').trim();
      // Kanal "Artis - Topic" adalah kanal otomatis YouTube Music.
      const author = String(j.author_name || '').trim().replace(/ - Topic$/, '');
      if (title) {
        // Sampul HD bila ada, selain itu hqdefault 480x360.
        let image = `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
        let iw = 480, ih = 360;
        try {
          const h = await fetch(`https://i.ytimg.com/vi/${id}/maxresdefault.jpg`,
            { method: 'HEAD', signal: AbortSignal.timeout(4000) });
          if (h.ok) { image = `https://i.ytimg.com/vi/${id}/maxresdefault.jpg`; iw = 1280; ih = 720; }
        } catch {}
        const hasAuthor = author && title.toLowerCase().includes(author.toLowerCase());
        meta = {
          title: hasAuthor || !author ? title : `${title} — ${author}`,
          author, image, iw, ih
        };
      }
    }
  } catch {}
  ogCache.set(id, { meta, at: Date.now() });
  return meta;
}
async function servePlay(req, res, id, ip) {
  const indexFile = path.join(PUBLIC, 'index.html');
  let html = fs.readFileSync(indexFile, 'utf8');
  const meta = rateOk(ip, 'og', 60) ? await songMeta(id) : null;
  if (meta) {
    const pageTitle = `${meta.title} | WaveList`;
    const desc = `Dengarkan "${meta.title}" di WaveList — gratis tanpa akun, `
      + 'dengan lirik sinkron dan terjemahan. Bisa dipasang di iPhone maupun Android.';
    const url = `https://wave.ilwanlabs.com/play/${id}`;
    const setMeta = (re, val) => { html = html.replace(re, (m, pre) => pre + escAttr(val) + '"'); };
    html = html.replace(/<title>[^<]*<\/title>/, `<title>${escAttr(pageTitle)}</title>`);
    setMeta(/(<meta name="description" content=")[^"]*"/, desc);
    setMeta(/(<meta property="og:title" content=")[^"]*"/, meta.title);
    setMeta(/(<meta property="og:description" content=")[^"]*"/, desc);
    setMeta(/(<meta property="og:url" content=")[^"]*"/, url);
    setMeta(/(<meta property="og:image" content=")[^"]*"/, meta.image);
    setMeta(/(<meta property="og:image:width" content=")[^"]*"/, String(meta.iw));
    setMeta(/(<meta property="og:image:height" content=")[^"]*"/, String(meta.ih));
    setMeta(/(<meta property="og:image:alt" content=")[^"]*"/, `Sampul ${meta.title}`);
    setMeta(/(<meta name="twitter:title" content=")[^"]*"/, meta.title);
    setMeta(/(<meta name="twitter:description" content=")[^"]*"/, desc);
    setMeta(/(<meta name="twitter:image" content=")[^"]*"/, meta.image);
    setMeta(/(<meta name="twitter:image:alt" content=")[^"]*"/, `Sampul ${meta.title}`);
    html = html.replace('<meta property="og:type" content="website">',
      '<meta property="og:type" content="music.song">');
  }
  res.writeHead(200, {
    'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-cache',
    'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer'
  });
  res.end(req.method === 'HEAD' ? undefined : html);
}
function serveStatic(req, res, urlPath) {
  let rel = decodeURIComponent(urlPath);
  if (rel === '/' || rel === '/tentang') rel = '/index.html';
  const file = path.normalize(path.join(PUBLIC, rel));
  if (!file.startsWith(PUBLIC) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) {
    res.writeHead(404, { 'Content-Type': 'text/plain' }); return res.end('tidak ditemukan');
  }
  const ext = path.extname(file);
  // Kode aplikasi + SW selalu revalidasi (no-cache) supaya deploy
  // baru langsung kepakai dan versioning SW tidak nyangkut di versi
  // lama; ikon/manifest/logo boleh sehari.
  const noCache = ['/index.html', '/sw.js', '/app.js', '/style.css'].includes(rel);
  res.writeHead(200, {
    'Content-Type': MIME[ext] || 'application/octet-stream',
    'Cache-Control': noCache ? 'no-cache' : 'public, max-age=86400',
    'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer'
  });
  fs.createReadStream(file).pipe(res);
}
async function serveStream(req, res, id, token) {
  const quality = checkToken(id, token);
  if (!quality) return sendJson(res, 403, { error: 'token tidak valid atau kedaluwarsa' });
  const range = req.headers.range;
  let start = 0, end = null;
  if (range) { const m = /bytes=(\d+)-(\d*)/.exec(range); if (m) { start = +m[1]; end = m[2] ? +m[2] : null; } }
  const cached = cacheFile(id, quality);
  if (fs.existsSync(cached)) {
    const size = fs.statSync(cached).size;
    const e = end === null ? size - 1 : Math.min(end, size - 1);
    if (start >= size) { res.writeHead(416, { 'Content-Range': `bytes */${size}` }); return res.end(); }
    fs.utimesSync(cached, new Date(), new Date());
    res.writeHead(range ? 206 : 200, {
      'Content-Type': cachedContentType(cached, quality), 'Accept-Ranges': 'bytes', 'Content-Length': e - start + 1,
      ...(range ? { 'Content-Range': `bytes ${start}-${e}/${size}` } : {})
    });
    return fs.createReadStream(cached, { start, end: e }).pipe(res);
  }
  let info;
  try { info = await resolveStream(id, quality); } catch (e) { return sendJson(res, 502, { error: 'stream tidak tersedia' }); }
  // Ambil total dari chunk pertama, lalu alirkan per 512KB anti-throttle.
  const CH = 512 * 1024;
  let total = null; let pos = start;
  const tmp = cached + '.part-' + process.pid + '-' + Date.now();
  const cacheStream = start === 0 ? fs.createWriteStream(tmp) : null;
  let headersSent = false; let aborted = false;
  req.on('close', () => { aborted = true; });
  try {
    while (!aborted && (total === null || pos < total) && (end === null || pos <= end)) {
      const chunkEnd = end === null ? pos + CH - 1 : Math.min(pos + CH - 1, end);
      const r = await fetch(info.url, { headers: { Range: `bytes=${pos}-${chunkEnd}`, 'User-Agent': info.userAgent } });
      if (r.status !== 206 && r.status !== 200) throw new Error('upstream ' + r.status);
      const cr = r.headers.get('content-range') || '';
      const tm = /\/(\d+)$/.exec(cr); if (tm) total = +tm[1];
      const buf = Buffer.from(await r.arrayBuffer());
      if (!buf.length) break;
      if (!headersSent) {
        const e = end === null ? (total ? total - 1 : start + buf.length - 1) : Math.min(end, (total || end + 1) - 1);
        res.writeHead(range ? 206 : 200, {
          'Content-Type': info.mimeType.split(';')[0] || 'audio/webm', 'Accept-Ranges': 'bytes',
          ...(total ? { 'Content-Length': e - start + 1 } : {}),
          ...(range && total ? { 'Content-Range': `bytes ${start}-${e}/${total}` } : {})
        });
        headersSent = true;
      }
      if (cacheStream) cacheStream.write(buf);
      if (!res.write(buf)) await new Promise((r2) => res.once('drain', r2));
      pos += buf.length;
      if (buf.length < CH && total === null) break;
    }
  } catch (e) {
    if (cacheStream) { cacheStream.destroy(); try { fs.unlinkSync(tmp); } catch {} }
    if (!headersSent) return sendJson(res, 502, { error: 'stream gagal diambil' });
    return res.end();
  }
  if (cacheStream) {
    cacheStream.end(() => {
      try {
        if (total && fs.statSync(tmp).size === total) {
          fs.renameSync(tmp, cached);
          // Meta ditulis hanya sesudah cache utuh terpasang.
          fs.writeFileSync(cacheMetaFile(cached), JSON.stringify({
            contentType: info.mimeType.split(';')[0] || 'audio/webm',
            itag: info.itag, quality, cachedAt: new Date().toISOString()
          }));
          pruneCache();
        } else fs.unlinkSync(tmp);
      } catch {}
    });
  }
  res.end();
}
const MAX_BODY = 256 * 1024;
/** Baca badan JSON POST maks 256 KB. Melempar {status,error}
 * untuk badan terlalu besar / bukan JSON / bukan objek. */
function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    let overflow = false;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY) {
        // Buang chunk berlebih tapi tetap kuras sampai selesai
        // supaya klien menerima 413 bersih, bukan socket putus.
        // Badan yang jauh melampaui batas diputus paksa.
        overflow = true;
        chunks.length = 0;
        if (size > MAX_BODY * 16) req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (overflow) return reject({ status: 413, error: 'badan permintaan terlalu besar' });
      try {
        const body = JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}');
        if (!body || typeof body !== 'object' || Array.isArray(body)) {
          return reject({ status: 400, error: 'badan harus objek JSON' });
        }
        resolve(body);
      } catch {
        reject({ status: 400, error: 'JSON tidak valid' });
      }
    });
    req.on('error', () => reject({ status: 400, error: 'badan tidak terbaca' }));
  });
}
function stringArray(v, maxItems, maxLen) {
  if (!Array.isArray(v)) return [];
  return v.filter((x) => typeof x === 'string').slice(0, maxItems)
    .map((x) => x.slice(0, maxLen));
}
const server = http.createServer(async (req, res) => {
  const u = new URL(req.url, 'http://x');
  const ip = (req.headers['cf-connecting-ip'] || req.socket.remoteAddress || '').toString();
  try {
    if (u.pathname === '/api/health') return sendJson(res, 200, { ok: true, app: 'wavelist-web', version: 2 });
    if (u.pathname === '/api/search') {
      if (!rateOk(ip, 'search', 30)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const q = (u.searchParams.get('q') || '').slice(0, 120);
      if (!q) return sendJson(res, 400, { error: 'q kosong' });
      return sendJson(res, 200, { songs: await helper(['search', q]) });
    }
    if (u.pathname === '/api/track') {
      // Metadata satu lagu dari ID (tautan /play/<id> dari bot):
      // oEmbed YouTube memberi judul + nama channel asli, pencarian
      // berdasarkan ID sering tidak mengembalikan lagu itu sendiri.
      if (!rateOk(ip, 'track', 60)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.searchParams.get('id') || '';
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      const hit = trackCache.get(id);
      if (hit && Date.now() - hit.at < 24 * 3600 * 1000) return sendJson(res, 200, { song: hit.song });
      try {
        const r = await fetch('https://www.youtube.com/oembed?format=json&url=' +
          encodeURIComponent('https://www.youtube.com/watch?v=' + id),
          { signal: AbortSignal.timeout(8000) });
        if (!r.ok) return sendJson(res, 404, { error: 'lagu tidak ditemukan' });
        const j = await r.json();
        const song = {
          videoId: id,
          title: String(j.title || '').slice(0, 200),
          artist: String(j.author_name || '').replace(/\s*-\s*Topic$/i, '').slice(0, 120),
          album: null, durationSeconds: 0,
          thumbnailUrl: `https://i.ytimg.com/vi/${id}/hqdefault.jpg`
        };
        if (!song.title) return sendJson(res, 404, { error: 'lagu tidak ditemukan' });
        trackCache.set(id, { song, at: Date.now() });
        return sendJson(res, 200, { song });
      } catch {
        return sendJson(res, 502, { error: 'metadata lagu gagal diambil' });
      }
    }
    if (u.pathname === '/api/related') {
      if (!rateOk(ip, 'related', 60)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.searchParams.get('id') || '';
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      // Judul pemicu diteruskan ke helper/core supaya related
      // berjudul sama dengan pemicu ditolak kurasi.
      const title = (u.searchParams.get('title') || '').slice(0, 200);
      return sendJson(res, 200, { songs: await helper(['related', id, title]) });
    }
    if (u.pathname === '/api/lyrics') {
      if (!rateOk(ip, 'lyrics', 60)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.searchParams.get('id') || '';
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      // fresh=1: buang negative-cache lirik, tanya sumber ulang.
      const cmd = u.searchParams.get('fresh') === '1' ? 'lyrics-fresh' : 'lyrics';
      const data = await helper([cmd, id, (u.searchParams.get('title') || '').slice(0, 200),
        (u.searchParams.get('artist') || '').slice(0, 200), u.searchParams.get('dur') || '0']);
      return sendJson(res, 200, data);
    }
    if (u.pathname === '/api/play-token') {
      if (!rateOk(ip, 'token', 120)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.searchParams.get('id') || '';
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      // q=high|saver + fmt=aac|opus. fmt=aac (Safari/iOS tidak bisa
      // Opus): saver->aacsaver (~48k), selain itu aac (~128k).
      // fmt=opus/absen: high->high, selain itu saver — default lama
      // saver, token bot WA lama (kualitas saver) tetap valid.
      const q = u.searchParams.get('q') || '';
      const fmt = u.searchParams.get('fmt') || '';
      let quality;
      if (fmt === 'aac') quality = q === 'saver' ? 'aacsaver' : 'aac';
      else if (fmt === 'opus') quality = q === 'high' ? 'high' : 'saver';
      // Tanpa fmt: terima juga kualitas langsung (aac/ultra/dst),
      // selain itu default lama saver.
      else quality = QUALITIES.includes(q) ? q : 'saver';
      return sendJson(res, 200, { token: makeToken(id, 6 * 3600, quality), stream: `/stream/${id}`, quality });
    }
    if (['/api/mix', '/api/import', '/api/translate-chunk', '/api/romanize'].includes(u.pathname)) {
      if (req.method !== 'POST') return sendJson(res, 405, { error: 'wajib POST' });
      const limits = { '/api/mix': 20, '/api/import': 10, '/api/translate-chunk': 60, '/api/romanize': 60 };
      if (!rateOk(ip, u.pathname.slice(5), limits[u.pathname])) {
        return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      }
      let body;
      try { body = await readJsonBody(req); }
      catch (e) { return sendJson(res, e.status || 400, { error: e.error || 'badan tidak valid' }); }
      if (u.pathname === '/api/mix') {
        if (!Array.isArray(body.seeds)) return sendJson(res, 400, { error: 'seeds wajib array' });
        const limit = Number.isFinite(body.limit)
          ? Math.max(1, Math.min(50, Math.floor(body.limit))) : 30;
        const data = await helper(['mix'], {
          seeds: body.seeds.slice(0, 5),
          yesterdayIds: stringArray(body.yesterdayIds, 500, 64),
          hiddenIds: stringArray(body.hiddenIds, 500, 64),
          hiddenArtists: stringArray(body.hiddenArtists, 200, 200),
          limit
        }, 60000);
        return sendJson(res, 200, { picks: data });
      }
      if (u.pathname === '/api/import') {
        const link = typeof body.link === 'string' ? body.link.trim() : '';
        if (!link || link.length > 2000) return sendJson(res, 400, { error: 'link tidak valid' });
        const data = await helper(['import', link], null, 120000);
        return sendJson(res, 200, data);
      }
      if (u.pathname === '/api/translate-chunk') {
        const text = typeof body.text === 'string' ? body.text : null;
        const target = typeof body.target === 'string' ? body.target : '';
        if (text === null || text.length > 2000) return sendJson(res, 400, { error: 'text tidak valid (maks 2000)' });
        if (!['id', 'en', 'zh', 'es', 'ja', 'ko'].includes(target)) {
          return sendJson(res, 400, { error: 'target tidak didukung' });
        }
        const data = await helper(['translate-chunk'], { text, target });
        return sendJson(res, 200, data);
      }
      // /api/romanize
      if (!Array.isArray(body.lines) || body.lines.length > 300
          || body.lines.some((l) => typeof l !== 'string')) {
        return sendJson(res, 400, { error: 'lines wajib array string maks 300' });
      }
      const data = await helper(['romanize'], {
        lines: body.lines.map((l) => l.slice(0, 1000))
      });
      return sendJson(res, 200, data);
    }
    if (u.pathname.startsWith('/stream/')) {
      if (!rateOk(ip, 'stream', 240)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.pathname.slice(8);
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      return serveStream(req, res, id, u.searchParams.get('t'));
    }
    const playMatch = /^\/play\/([A-Za-z0-9_-]{6,20})$/.exec(u.pathname);
    if (playMatch) return servePlay(req, res, playMatch[1], ip);
    return serveStatic(req, res, u.pathname);
  } catch (e) {
    return sendJson(res, 502, { error: String(e.message || e).slice(0, 200) });
  }
});
server.listen(PORT, '127.0.0.1', () => console.log(`[WAVELIST-WEB] dengar 127.0.0.1:${PORT}`));
