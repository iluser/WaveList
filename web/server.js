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
function checkToken(id, token) {
  const parts = String(token || '').split('.');
  if (parts.length !== 3) return null;
  const [expS, quality, sig] = parts;
  const exp = parseInt(expS, 10);
  if (!exp || exp < Math.floor(Date.now() / 1000)) return null;
  if (!['saver', 'high', 'ultra'].includes(quality)) return null;
  const expect = sign(id, exp, quality);
  if (sig.length !== expect.length || !crypto.timingSafeEqual(Buffer.from(sig), Buffer.from(expect))) return null;
  return quality;
}
function helper(args) {
  return new Promise((resolve, reject) => {
    execFile(HELPER, args, { timeout: 30000, maxBuffer: 4 * 1024 * 1024 }, (err, stdout) => {
      if (err && !stdout) return reject(err);
      try {
        const j = JSON.parse(String(stdout).trim().split('\n').pop());
        if (!j.ok) return reject(new Error(j.error || 'helper gagal'));
        resolve(j.data);
      } catch (e) { reject(e); }
    });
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
function pruneCache() {
  try {
    const files = fs.readdirSync(CACHE_DIR).map((f) => {
      const p = path.join(CACHE_DIR, f); const st = fs.statSync(p);
      return { p, size: st.size, mtime: st.mtimeMs };
    }).sort((a, b) => a.mtime - b.mtime);
    let total = files.reduce((s, f) => s + f.size, 0);
    for (const f of files) { if (total <= CACHE_CAP) break; fs.unlinkSync(f.p); total -= f.size; }
  } catch {}
}
function sendJson(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(body);
}
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json', '.webmanifest': 'application/manifest+json', '.png': 'image/png', '.svg': 'image/svg+xml', '.ico': 'image/x-icon' };
function serveStatic(req, res, urlPath) {
  let rel = decodeURIComponent(urlPath);
  if (rel === '/' || rel.startsWith('/play/') || rel === '/tentang') rel = '/index.html';
  const file = path.normalize(path.join(PUBLIC, rel));
  if (!file.startsWith(PUBLIC) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) {
    res.writeHead(404, { 'Content-Type': 'text/plain' }); return res.end('tidak ditemukan');
  }
  const ext = path.extname(file);
  res.writeHead(200, {
    'Content-Type': MIME[ext] || 'application/octet-stream',
    'Cache-Control': rel === '/index.html' || rel === '/sw.js' ? 'no-cache' : 'public, max-age=86400',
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
      'Content-Type': 'audio/webm', 'Accept-Ranges': 'bytes', 'Content-Length': e - start + 1,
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
        if (total && fs.statSync(tmp).size === total) { fs.renameSync(tmp, cached); pruneCache(); }
        else fs.unlinkSync(tmp);
      } catch {}
    });
  }
  res.end();
}
const server = http.createServer(async (req, res) => {
  const u = new URL(req.url, 'http://x');
  const ip = (req.headers['cf-connecting-ip'] || req.socket.remoteAddress || '').toString();
  try {
    if (u.pathname === '/api/health') return sendJson(res, 200, { ok: true, app: 'wavelist-web' });
    if (u.pathname === '/api/search') {
      if (!rateOk(ip, 'search', 30)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const q = (u.searchParams.get('q') || '').slice(0, 120);
      if (!q) return sendJson(res, 400, { error: 'q kosong' });
      return sendJson(res, 200, { songs: await helper(['search', q]) });
    }
    if (u.pathname === '/api/related') {
      if (!rateOk(ip, 'related', 60)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.searchParams.get('id') || '';
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      return sendJson(res, 200, { songs: await helper(['related', id]) });
    }
    if (u.pathname === '/api/lyrics') {
      if (!rateOk(ip, 'lyrics', 60)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.searchParams.get('id') || '';
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      const data = await helper(['lyrics', id, (u.searchParams.get('title') || '').slice(0, 200),
        (u.searchParams.get('artist') || '').slice(0, 200), u.searchParams.get('dur') || '0']);
      return sendJson(res, 200, data);
    }
    if (u.pathname === '/api/play-token') {
      if (!rateOk(ip, 'token', 120)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.searchParams.get('id') || '';
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      return sendJson(res, 200, { token: makeToken(id), stream: `/stream/${id}` });
    }
    if (u.pathname.startsWith('/stream/')) {
      if (!rateOk(ip, 'stream', 240)) return sendJson(res, 429, { error: 'terlalu banyak permintaan' });
      const id = u.pathname.slice(8);
      if (!ID_RE.test(id)) return sendJson(res, 400, { error: 'id tidak valid' });
      return serveStream(req, res, id, u.searchParams.get('t'));
    }
    return serveStatic(req, res, u.pathname);
  } catch (e) {
    return sendJson(res, 502, { error: String(e.message || e).slice(0, 200) });
  }
});
server.listen(PORT, '127.0.0.1', () => console.log(`[WAVELIST-WEB] dengar 127.0.0.1:${PORT}`));
