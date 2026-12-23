'use strict';
const $ = (id) => document.getElementById(id);
const lang = (navigator.language || 'id').startsWith('id') ? 'id' : 'en';
const T = {
  id: { search: 'Cari lagu atau artis…', liked: 'Lagu disukai', history: 'Terakhir diputar', results: 'Hasil pencarian', queue: 'Berikutnya', empty: 'Cari lagu pertamamu di atas.', about: 'Tentang', install: 'Pasang aplikasi', getApp: 'Dapatkan aplikasi WaveList', android: 'Android', desktop: 'Desktop', oldPhone: 'HP lama (32-bit)', ios: 'Di iPhone: ketuk Bagikan → Tambahkan ke Layar Utama untuk memasang WaveList.', loading: 'Memuat…', noLyrics: 'Lirik tidak tersedia.', aboutTitle: 'Tentang WaveList', aboutText: 'WaveList adalah pemutar musik pribadi dari IlwanLabs. Versi web ini menyimpan lagu disukai dan riwayat hanya di perangkatmu. WaveList bukan aplikasi resmi YouTube atau YouTube Music; katalog dan lirik berasal dari layanan pihak ketiga dan dapat berubah sewaktu-waktu.' },
  en: { search: 'Search songs or artists…', liked: 'Liked songs', history: 'Recently played', results: 'Search results', queue: 'Up next', empty: 'Search for your first song above.', about: 'About', install: 'Install app', getApp: 'Get the WaveList app', android: 'Android', desktop: 'Desktop', oldPhone: 'Older phone (32-bit)', ios: 'On iPhone: tap Share → Add to Home Screen to install WaveList.', loading: 'Loading…', noLyrics: 'Lyrics unavailable.', aboutTitle: 'About WaveList', aboutText: 'WaveList is a personal music player by IlwanLabs. This web version stores liked songs and history only on your device. WaveList is not an official YouTube or YouTube Music app; catalog and lyrics come from third-party services and may change at any time.' }
}[lang];
document.documentElement.lang = lang;
$('q').placeholder = T.search; $('aboutLink').textContent = T.about;
$('aboutTitle').textContent = T.aboutTitle; $('aboutText').textContent = T.aboutText;
if (location.pathname === '/tentang') $('about').hidden = false;

const store = {
  get(k, d) { try { return JSON.parse(localStorage.getItem('wave-' + k)) ?? d; } catch { return d; } },
  set(k, v) { localStorage.setItem('wave-' + k, JSON.stringify(v)); }
};
let queue = [], index = -1, lyrics = [], deferredInstall = null;
const audio = $('audio');
const fmt = (s) => { s = Math.max(0, Math.floor(s || 0)); return Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0'); };
const esc = (s) => String(s || '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

function songBtn(s, onclick) {
  const b = document.createElement('button'); b.className = 'song';
  b.innerHTML = `<img loading="lazy" src="${esc(s.thumbnailUrl || '')}" alt=""><span><span class="t">${esc(s.title)}</span><br><span class="a">${esc(s.artist)} · ${fmt(s.durationSeconds)}</span></span>`;
  b.onclick = onclick; return b;
}
function renderHome() {
  const home = $('home'); home.innerHTML = '';
  const banner = document.createElement('section'); banner.id = 'dlBanner';
  banner.innerHTML = `<h2>${T.getApp}</h2><div id="dlBtns">${T.loading}</div>`;
  home.appendChild(banner); loadDownloads();
  const liked = store.get('liked', []), history = store.get('history', []);
  if (liked.length) { home.insertAdjacentHTML('beforeend', `<h2>${T.liked}</h2>`); liked.slice(0, 10).forEach((s) => home.appendChild(songBtn(s, () => playSong(s, [s])))); }
  if (history.length) { home.insertAdjacentHTML('beforeend', `<h2>${T.history}</h2>`); history.slice(0, 10).forEach((s) => home.appendChild(songBtn(s, () => playSong(s, [s])))); }
  if (!liked.length && !history.length) home.insertAdjacentHTML('beforeend', `<p class="empty">${T.empty}</p>`);
}
async function loadDownloads() {
  const box = $('dlBtns'); if (!box) return;
  const ua = navigator.userAgent;
  const platform = /Android/i.test(ua) ? 'android' : /iPhone|iPad/i.test(ua) ? 'ios' : /Windows/i.test(ua) ? 'windows' : /Linux/i.test(ua) ? 'linux' : 'other';
  let rel = store.get('releases', null);
  if (!rel || Date.now() - rel.at > 6 * 3600e3) {
    try {
      const r = await fetch('https://api.github.com/repos/iluser/WaveList/releases?per_page=20');
      const all = await r.json();
      const android = all.find((x) => !x.draft && /^v\d/.test(x.tag_name));
      const desktop = all.find((x) => !x.draft && x.tag_name.startsWith('desktop-'));
      rel = { at: Date.now(), android, desktop };
      store.set('releases', rel);
    } catch {}
  }
  const mb = (n) => n ? ` · ${(n / 1048576).toFixed(1)} MB` : '';
  const asset = (r, re) => r && r.assets.find((a) => re.test(a.name));
  const btn = (label, a, primary) => a ? `<a href="${a.browser_download_url}"><button ${primary ? 'style="background:var(--accent);color:#06202a;font-weight:700"' : ''}>⬇ ${label}${mb(a.size)}</button></a>` : '';
  const arm = asset(rel && rel.android, /-arm64\.apk$/), v7 = asset(rel && rel.android, /-armeabi-v7a\.apk$/);
  const win = asset(rel && rel.desktop, /\.exe$/), deb = asset(rel && rel.desktop, /\.deb$/), app = asset(rel && rel.desktop, /\.AppImage$/);
  let html = '';
  if (platform === 'ios') html = `<p class="empty">${T.ios}</p>`;
  html += btn(`${T.android}${rel && rel.android ? ' ' + rel.android.tag_name : ''}`, arm, platform === 'android');
  html += ' ' + btn('Windows', win, platform === 'windows');
  html += ' ' + btn('Linux (.deb)', deb, platform === 'linux');
  html += ' ' + btn('Linux (AppImage)', app, false);
  html += ' ' + btn(T.oldPhone, v7, false);
  if (!arm && !win) html = `<a href="https://github.com/iluser/WaveList/releases/latest"><button>⬇ ${T.getApp}</button></a>`;
  box.innerHTML = html;
}
async function api(path) { const r = await fetch(path); const j = await r.json(); if (!r.ok) throw new Error(j.error || r.status); return j; }
$('searchForm').onsubmit = async (e) => {
  e.preventDefault();
  const q = $('q').value.trim(); if (!q) return;
  $('results').innerHTML = `<p class="empty">${T.loading}</p>`;
  try {
    const { songs } = await api('/api/search?q=' + encodeURIComponent(q));
    $('results').innerHTML = `<h2>${T.results}</h2>`;
    songs.forEach((s, i) => $('results').appendChild(songBtn(s, () => playSong(s, songs.slice(i)))));
  } catch (err) { $('results').innerHTML = `<p class="empty">${esc(err.message)}</p>`; }
};
async function playSong(song, list) {
  queue = list && list.length ? list : [song];
  index = Math.max(0, queue.findIndex((s) => s.videoId === song.videoId));
  await startCurrent(true);
  loadRelated(song); loadLyrics(song);
}
async function startCurrent(autoplay) {
  const s = queue[index]; if (!s) return;
  $('player').hidden = false;
  $('title').textContent = s.title; $('artist').textContent = s.artist;
  $('art').src = s.thumbnailUrl || '';
  document.title = `${s.title} — WaveList`;
  history.replaceState(null, '', '/play/' + s.videoId);
  const hist = store.get('history', []).filter((x) => x.videoId !== s.videoId);
  hist.unshift(s); store.set('history', hist.slice(0, 50));
  updateLike(); renderQueue();
  try {
    const urlToken = new URLSearchParams(location.search).get('t');
    const token = urlToken || (await api('/api/play-token?id=' + encodeURIComponent(s.videoId))).token;
    audio.src = `/stream/${s.videoId}?t=${encodeURIComponent(token)}`;
    if (autoplay) await audio.play().catch(() => {});
  } catch {}
  if ('mediaSession' in navigator) {
    navigator.mediaSession.metadata = new MediaMetadata({ title: s.title, artist: s.artist, album: 'WaveList', artwork: s.thumbnailUrl ? [{ src: s.thumbnailUrl, sizes: '512x512' }] : [] });
    navigator.mediaSession.setActionHandler('play', () => audio.play());
    navigator.mediaSession.setActionHandler('pause', () => audio.pause());
    navigator.mediaSession.setActionHandler('nexttrack', next);
    navigator.mediaSession.setActionHandler('previoustrack', prev);
  }
}
async function loadRelated(seed) {
  try {
    const { songs } = await api('/api/related?id=' + encodeURIComponent(seed.videoId));
    const seen = new Set(queue.map((s) => s.videoId));
    queue = queue.concat(songs.filter((s) => !seen.has(s.videoId)));
    renderQueue();
  } catch {}
}
async function loadLyrics(s) {
  lyrics = []; $('lyrics').innerHTML = `<div>${T.loading}</div>`;
  try {
    const j = await api(`/api/lyrics?id=${s.videoId}&title=${encodeURIComponent(s.title)}&artist=${encodeURIComponent(s.artist)}&dur=${s.durationSeconds || 0}`);
    lyrics = j.lines || [];
    $('lyrics').innerHTML = lyrics.length ? lyrics.map((l, i) => `<div data-i="${i}">${esc(l.text)}</div>`).join('') : `<div>${T.noLyrics}</div>`;
  } catch { $('lyrics').innerHTML = `<div>${T.noLyrics}</div>`; }
}
function renderQueue() {
  const q = $('queue'); q.innerHTML = queue.length > index + 1 ? `<h2>${T.queue}</h2>` : '';
  queue.slice(index + 1, index + 11).forEach((s) => q.appendChild(songBtn(s, () => playSong(s, queue.slice(queue.indexOf(s))))));
}
function next() { if (index + 1 < queue.length) { index++; startCurrent(true); loadLyrics(queue[index]); } }
function prev() { if (audio.currentTime > 4) { audio.currentTime = 0; return; } if (index > 0) { index--; startCurrent(true); loadLyrics(queue[index]); } }
$('nextBtn').onclick = next; $('prevBtn').onclick = prev;
$('playBtn').onclick = () => audio.paused ? audio.play() : audio.pause();
$('lyricsBtn').onclick = () => { $('lyrics').hidden = !$('lyrics').hidden; };
audio.onplay = () => $('playBtn').textContent = '⏸';
audio.onpause = () => $('playBtn').textContent = '▶';
audio.onended = next;
audio.ontimeupdate = () => {
  $('cur').textContent = fmt(audio.currentTime); $('dur').textContent = fmt(audio.duration);
  if (audio.duration) $('seek').value = Math.floor(audio.currentTime / audio.duration * 1000);
  const ms = audio.currentTime * 1000; let on = -1;
  lyrics.forEach((l, i) => { if (l.startMs >= 0 && l.startMs <= ms) on = i; });
  document.querySelectorAll('#lyrics div').forEach((d, i) => {
    const active = i === on;
    if (active && !d.classList.contains('on')) d.scrollIntoView({ block: 'center', behavior: 'smooth' });
    d.classList.toggle('on', active);
  });
};
$('seek').oninput = () => { if (audio.duration) audio.currentTime = $('seek').value / 1000 * audio.duration; };
function updateLike() {
  const s = queue[index]; if (!s) return;
  $('likeBtn').textContent = store.get('liked', []).some((x) => x.videoId === s.videoId) ? '♥' : '♡';
}
$('likeBtn').onclick = () => {
  const s = queue[index]; if (!s) return;
  let liked = store.get('liked', []);
  liked = liked.some((x) => x.videoId === s.videoId) ? liked.filter((x) => x.videoId !== s.videoId) : [s, ...liked];
  store.set('liked', liked.slice(0, 200)); updateLike(); renderHome();
};
window.addEventListener('beforeinstallprompt', (e) => {
  e.preventDefault(); deferredInstall = e;
  const b = $('installBtn'); b.hidden = false; b.textContent = T.install;
  b.onclick = () => deferredInstall.prompt();
});
if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js').catch(() => {});
renderHome();
// Deep link /play/<id>: muat lagu dari related/search id, siap ketuk putar.
(async () => {
  const m = location.pathname.match(/^\/play\/([A-Za-z0-9_-]{6,20})$/);
  if (!m) return;
  const id = m[1];
  let known = [...store.get('history', []), ...store.get('liked', [])].find((s) => s.videoId === id);
  if (!known) { try { const { songs } = await api('/api/search?q=' + encodeURIComponent(id)); known = songs.find((s) => s.videoId === id); } catch {} }
  const song = known || { videoId: id, title: 'WaveList', artist: '', durationSeconds: 0, thumbnailUrl: `https://i.ytimg.com/vi/${id}/hqdefault.jpg` };
  queue = [song]; index = 0;
  await startCurrent(false);
  loadRelated(song);
  // Judul asli dari lagu terkait pertama tidak cukup; cari via related seed metadata bila ada di antrean.
  loadLyrics(song);
})();
