'use strict';
const $ = (id) => document.getElementById(id);
const lang = (navigator.language || 'id').startsWith('id') ? 'id' : 'en';
const T = {
  id: { search: 'Cari lagu atau artis…', home: 'Beranda', searchTab: 'Cari', playlist: 'Playlist', downloads: 'Unduhan', liked: 'Lagu disukai', history: 'Terakhir diputar', results: 'Hasil pencarian', queue: 'Berikutnya', empty: 'Cari lagu pertamamu, lalu antrean terkait akan jalan terus.', about: 'Tentang', install: 'Pasang aplikasi', getApp: 'Dapatkan aplikasi WaveList', heroTitle: 'Musikmu, mengalir terus.', heroText: 'Cari lagu, ketuk putar, antrean terkait dan lirik sinkron mengikuti. Pasang sebagai aplikasi untuk pengalaman penuh.', android: 'Android', oldPhone: 'HP lama (32-bit)', ios: 'Di iPhone: ketuk Bagikan → Tambahkan ke Layar Utama untuk memasang WaveList.', loading: 'Memuat…', noLyrics: 'Lirik tidak tersedia untuk lagu ini.', nowPlaying: 'Sedang diputar', lyrics: 'Lirik', backToLine: 'Kembali ke baris aktif', songs: 'lagu', newPlaylist: 'Playlist baru', playlistName: 'Nama playlist:', emptyPlaylist: 'Belum ada playlist. Buat playlist pertamamu.', addTo: 'Tambah ke playlist', added: 'Ditambahkan ke', noPlaylistYet: 'Buat playlist dulu di tab Playlist.', playAll: 'Putar semua', deletePlaylist: 'Hapus playlist ini?', aboutTitle: 'Tentang WaveList', aboutText: 'WaveList adalah pemutar musik pribadi dari IlwanLabs. Versi web ini menyimpan lagu disukai, playlist, dan riwayat hanya di perangkatmu. WaveList bukan aplikasi resmi YouTube atau YouTube Music; katalog dan lirik berasal dari layanan pihak ketiga dan dapat berubah sewaktu-waktu.' },
  en: { search: 'Search songs or artists…', home: 'Home', searchTab: 'Search', playlist: 'Playlists', downloads: 'Downloads', liked: 'Liked songs', history: 'Recently played', results: 'Search results', queue: 'Up next', empty: 'Search for your first song and the related queue keeps flowing.', about: 'About', install: 'Install app', getApp: 'Get the WaveList app', heroTitle: 'Your music, flowing on.', heroText: 'Search a song, tap play, and the related queue plus synced lyrics follow. Install it as an app for the full experience.', android: 'Android', oldPhone: 'Older phone (32-bit)', ios: 'On iPhone: tap Share → Add to Home Screen to install WaveList.', loading: 'Loading…', noLyrics: 'Lyrics unavailable for this song.', nowPlaying: 'Now playing', lyrics: 'Lyrics', backToLine: 'Back to current line', songs: 'songs', newPlaylist: 'New playlist', playlistName: 'Playlist name:', emptyPlaylist: 'No playlists yet. Create your first one.', addTo: 'Add to playlist', added: 'Added to', noPlaylistYet: 'Create a playlist first in the Playlists tab.', playAll: 'Play all', deletePlaylist: 'Delete this playlist?', aboutTitle: 'About WaveList', aboutText: 'WaveList is a personal music player by IlwanLabs. This web version stores liked songs, playlists, and history only on your device. WaveList is not an official YouTube or YouTube Music app; catalog and lyrics come from third-party services and may change at any time.' }
}[lang];
document.documentElement.lang = lang;

const ICON = {
  home: 'M12 3l9 8h-3v9a1 1 0 0 1-1 1h-4v-6h-2v6H7a1 1 0 0 1-1-1v-9H3z',
  search: 'M10.5 3a7.5 7.5 0 1 0 4.6 13.3l4.7 4.7 1.4-1.4-4.7-4.7A7.5 7.5 0 0 0 10.5 3Zm0 2a5.5 5.5 0 1 1 0 11 5.5 5.5 0 0 1 0-11Z',
  playlist: 'M4 6h13v2H4zm0 5h13v2H4zm0 5h8v2H4zm13-1v8.5a3 3 0 1 1-2-2.83V13h6v2h-4z',
  download: 'M12 3v10.6l3.6-3.6L17 11.4l-5 5-5-5 1.4-1.4L12 13.6V3zM5 19h14v2H5z',
  play: 'M8 5v14l11-7z',
  pause: 'M7 5h4v14H7zm6 0h4v14h-4z',
  next: 'M6 6l8.5 6L6 18zm9.5 0H18v12h-2.5z',
  prev: 'M18 6l-8.5 6L18 18zM6 6h2.5v12H6z',
  shuffle: 'M10.6 9.2 6.4 5H3v2h2.6l3.6 3.7zm7.2 9.8h-2.6l-2-2.1 1.4-1.4 1.4 1.5H21v-2h-2.6l-1.2-1.2-1.4 1.4zM21 5h-2.6l-4.2 4.2-1.4-1.4L16.2 4H21zm-2.6 6.6 1.4-1.4L21 11.4V13zM8.8 14.9 5.6 18H3v2h3.4l3.8-3.7z',
  repeat: 'M17 2l4 4-4 4V7H8a3 3 0 0 0-3 3v1H3v-1a5 5 0 0 1 5-5h9zm-10 20-4-4 4-4v3h9a3 3 0 0 0 3-3v-1h2v1a5 5 0 0 1-5 5H7z',
  heart: 'M12 21s-8-5.3-8-11a4.6 4.6 0 0 1 8-3.1A4.6 4.6 0 0 1 20 10c0 5.7-8 11-8 11z',
  heartLine: 'M12 21s-8-5.3-8-11a4.6 4.6 0 0 1 8-3.1A4.6 4.6 0 0 1 20 10c0 5.7-8 11-8 11zm0-2.2c1.7-1.3 6-4.9 6-8.8a2.7 2.7 0 0 0-4.7-1.8L12 9.5l-1.3-1.3A2.7 2.7 0 0 0 6 10c0 3.9 4.3 7.5 6 8.8z',
  chevron: 'M12 15.5 4.5 8 6 6.5l6 6 6-6L19.5 8z',
  plus: 'M11 5h2v6h6v2h-6v6h-2v-6H5v-2h6z',
  music: 'M12 3v10.6A4 4 0 1 0 14 17V7h6V3z'
};
const svg = (name) => `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${ICON[name]}"/></svg>`;

const store = {
  get(k, d) { try { return JSON.parse(localStorage.getItem('wave-' + k)) ?? d; } catch { return d; } },
  set(k, v) { try { localStorage.setItem('wave-' + k, JSON.stringify(v)); } catch {} }
};
let queue = [], index = -1, lyrics = [], deferredInstall = null;
let shuffle = false, repeat = 0; // 0 off, 1 all, 2 one
let lyricsManualUntil = 0, activeLine = -1;
const audio = $('audio');
const fmt = (s) => { s = Math.max(0, Math.floor(s || 0)); return Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0'); };
const esc = (s) => String(s || '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
async function api(path) { const r = await fetch(path); const j = await r.json(); if (!r.ok) throw new Error(j.error || r.status); return j; }

/* ---------- tabs ---------- */
const TABS = [['home', T.home, 'home'], ['search', T.searchTab, 'search'], ['playlist', T.playlist, 'playlist'], ['downloads', T.downloads, 'download']];
document.querySelectorAll('#bottomnav button').forEach((b) => {
  const t = TABS.find((x) => x[0] === b.dataset.tab);
  b.innerHTML = svg(t[2]) + `<span>${t[1]}</span>`;
  b.onclick = () => switchTab(t[0]);
});
function switchTab(name) {
  document.querySelectorAll('#bottomnav button').forEach((b) => b.classList.toggle('on', b.dataset.tab === name));
  document.querySelectorAll('.view').forEach((v) => v.classList.toggle('on', v.id === 'view-' + name));
  window.scrollTo({ top: 0 });
  if (name === 'search') setTimeout(() => $('q').focus({ preventScroll: true }), 60);
  if (name === 'playlist') renderPlaylists();
  if (name === 'downloads') renderDownloads();
}
$('aboutBtn').textContent = T.about;
$('aboutBtn').onclick = () => { switchTab('downloads'); setTimeout(() => $('aboutBox')?.scrollIntoView({ behavior: 'smooth' }), 80); };
$('q').placeholder = T.search;
$('nowLabel').textContent = T.nowPlaying;
$('lyricsBtn').textContent = '♪ ' + T.lyrics;
$('lyricsPill').textContent = T.backToLine;
$('closePlayer').innerHTML = svg('chevron');
$('closeLyrics').innerHTML = svg('chevron');
$('addToPlaylistBtn').innerHTML = svg('plus');
$('prevBtn').innerHTML = svg('prev'); $('nextBtn').innerHTML = svg('next');
$('miniNext').innerHTML = svg('next');
$('shuffleBtn').innerHTML = svg('shuffle'); $('repeatBtn').innerHTML = svg('repeat');
function syncPlayIcons() {
  const icon = audio.paused ? svg('play') : svg('pause');
  $('playBtn').innerHTML = icon; $('miniPlay').innerHTML = icon;
  $('player').classList.toggle('playing', !audio.paused);
  document.querySelectorAll('.song').forEach((el) => el.classList.toggle('playing', !!queue[index] && el.dataset.vid === queue[index].videoId && !audio.paused));
}
syncPlayIcons();

/* ---------- song rows ---------- */
function songBtn(s, onclick) {
  const b = document.createElement('button'); b.className = 'song'; b.dataset.vid = s.videoId;
  b.innerHTML = `<img loading="lazy" decoding="async" src="${esc(s.thumbnailUrl || '')}" alt=""><span class="meta"><span class="t">${esc(s.title)}</span><span class="a">${esc(s.artist)}</span></span><span class="eq"><i></i><i></i><i></i></span><span class="dur">${s.durationSeconds ? fmt(s.durationSeconds) : ''}</span>`;
  b.onclick = onclick; return b;
}
function songList(songs, onclickFor) {
  const wrap = document.createElement('div'); wrap.className = 'grid2';
  songs.forEach((s, i) => wrap.appendChild(songBtn(s, () => onclickFor(s, i))));
  return wrap;
}
function skeletons(n) {
  return Array.from({ length: n }, () => '<div class="skel"><i class="s-art"></i><span class="s-lines"><i class="s-l1"></i><i class="s-l2"></i></span></div>').join('');
}

/* ---------- home / downloads ---------- */
function downloadButtonsHTML(rel, platform) {
  const mb = (n) => n ? ` · ${(n / 1048576).toFixed(1)} MB` : '';
  const asset = (r, re) => r && r.assets.find((a) => re.test(a.name));
  const btn = (label, a, primary) => a ? `<a href="${a.browser_download_url}"><span class="dlbtn${primary ? ' primary' : ''}">⬇ ${label}${mb(a.size)}</span></a>` : '';
  const arm = asset(rel && rel.android, /-arm64\.apk$/), v7 = asset(rel && rel.android, /-armeabi-v7a\.apk$/);
  const win = asset(rel && rel.desktop, /\.exe$/), deb = asset(rel && rel.desktop, /\.deb$/), app = asset(rel && rel.desktop, /\.AppImage$/);
  let html = '';
  if (platform === 'ios') html = `<p class="empty">${T.ios}</p>`;
  html += btn(`${T.android}${rel && rel.android ? ' ' + rel.android.tag_name : ''}`, arm, platform === 'android');
  html += btn('Windows', win, platform === 'windows');
  html += btn('Linux (.deb)', deb, platform === 'linux');
  html += btn('Linux (AppImage)', app, false);
  html += btn(T.oldPhone, v7, false);
  if (!arm && !win) html = `<a href="https://github.com/iluser/WaveList/releases/latest"><span class="dlbtn primary">⬇ ${T.getApp}</span></a>`;
  return html;
}
async function loadDownloadsInto(box) {
  if (!box) return;
  const ua = navigator.userAgent;
  const platform = /Android/i.test(ua) ? 'android' : /iPhone|iPad/i.test(ua) ? 'ios' : /Windows/i.test(ua) ? 'windows' : /Linux/i.test(ua) ? 'linux' : 'other';
  let rel = store.get('releases', null);
  if (!rel || Date.now() - rel.at > 6 * 3600e3) {
    try {
      const r = await fetch('https://api.github.com/repos/iluser/WaveList/releases?per_page=20');
      const all = await r.json();
      rel = { at: Date.now(), android: all.find((x) => !x.draft && /^v\d/.test(x.tag_name)), desktop: all.find((x) => !x.draft && x.tag_name.startsWith('desktop-')) };
      store.set('releases', rel);
    } catch {}
  }
  box.innerHTML = downloadButtonsHTML(rel, platform);
}
function renderHome() {
  const home = $('view-home'); home.innerHTML = '';
  const hero = document.createElement('section'); hero.className = 'hero';
  hero.innerHTML = `<h1>${T.heroTitle}</h1><p>${T.heroText}</p><div class="dlrow" id="dlBtns"><span class="dlbtn">${T.loading}</span></div>`;
  home.appendChild(hero); loadDownloadsInto(hero.querySelector('#dlBtns'));
  const liked = store.get('liked', []), history = store.get('history', []);
  if (liked.length) { home.insertAdjacentHTML('beforeend', `<h2>${T.liked}</h2>`); home.appendChild(songList(liked.slice(0, 10), (s, i) => playSong(s, liked.slice(i)))); }
  if (history.length) { home.insertAdjacentHTML('beforeend', `<h2>${T.history}</h2>`); home.appendChild(songList(history.slice(0, 10), (s, i) => playSong(s, history.slice(i)))); }
  if (!liked.length && !history.length) home.insertAdjacentHTML('beforeend', `<p class="empty">${T.empty}</p>`);
  syncPlayIcons();
}
function renderDownloads() {
  const v = $('view-downloads');
  v.innerHTML = `<h2>${T.getApp}</h2><div class="dlrow" id="dlBtns2"><span class="dlbtn">${T.loading}</span></div>
    <div id="aboutBox"><h2>${T.aboutTitle}</h2><p class="empty">${T.aboutText}</p></div>`;
  loadDownloadsInto(v.querySelector('#dlBtns2'));
}

/* ---------- playlists ---------- */
function renderPlaylists() {
  const v = $('view-playlist'); v.innerHTML = `<h2>${T.playlist}</h2>`;
  const liked = store.get('liked', []);
  const mk = (cover, title, sub, onclick) => {
    const b = document.createElement('button'); b.className = 'plcard';
    b.innerHTML = `<span class="cover">${cover}</span><span><span class="t">${esc(title)}</span><div class="a">${esc(sub)}</div></span>`;
    b.onclick = onclick; return b;
  };
  v.appendChild(mk(svg('heart'), T.liked, `${liked.length} ${T.songs}`, () => openPlaylist(T.liked, liked)));
  const pls = store.get('playlists', []);
  pls.forEach((p, pi) => {
    const cover = p.songs[0]?.thumbnailUrl ? `<img loading="lazy" src="${esc(p.songs[0].thumbnailUrl)}" alt="">` : svg('music');
    v.appendChild(mk(cover, p.name, `${p.songs.length} ${T.songs}`, () => openPlaylist(p.name, p.songs, pi)));
  });
  if (!pls.length) v.insertAdjacentHTML('beforeend', `<p class="empty">${T.emptyPlaylist}</p>`);
  const add = document.createElement('button'); add.className = 'chip'; add.style.marginTop = '16px';
  add.textContent = '+ ' + T.newPlaylist;
  add.onclick = () => {
    const name = prompt(T.playlistName); if (!name?.trim()) return;
    pls.push({ name: name.trim(), songs: [] }); store.set('playlists', pls); renderPlaylists();
  };
  v.appendChild(add);
}
function openPlaylist(name, songs, pi) {
  const v = $('view-playlist');
  v.innerHTML = `<h2>${esc(name)}</h2>`;
  const row = document.createElement('div'); row.className = 'dlrow'; row.style.marginBottom = '12px';
  if (songs.length) {
    const playAll = document.createElement('button'); playAll.className = 'chip'; playAll.textContent = '▶ ' + T.playAll;
    playAll.onclick = () => playSong(songs[0], songs); row.appendChild(playAll);
  }
  if (pi !== undefined) {
    const del = document.createElement('button'); del.className = 'chip ghost'; del.textContent = '🗑';
    del.onclick = () => { if (!confirm(T.deletePlaylist)) return; const pls = store.get('playlists', []); pls.splice(pi, 1); store.set('playlists', pls); renderPlaylists(); };
    row.appendChild(del);
  }
  v.appendChild(row);
  if (songs.length) v.appendChild(songList(songs, (s, i) => playSong(s, songs.slice(i))));
  else v.insertAdjacentHTML('beforeend', `<p class="empty">${T.empty}</p>`);
  syncPlayIcons();
}
$('addToPlaylistBtn').onclick = () => {
  const s = queue[index]; if (!s) return;
  const pls = store.get('playlists', []);
  if (!pls.length) { alert(T.noPlaylistYet); return; }
  const pick = prompt(T.addTo + ':\n' + pls.map((p, i) => `${i + 1}. ${p.name}`).join('\n'));
  const p = pls[Number(pick) - 1]; if (!p) return;
  if (!p.songs.some((x) => x.videoId === s.videoId)) p.songs.push(s);
  store.set('playlists', pls); alert(`${T.added} ${p.name}`);
};

/* ---------- search ---------- */
$('searchForm').onsubmit = async (e) => {
  e.preventDefault();
  const q = $('q').value.trim(); if (!q) return;
  $('results').innerHTML = `<h2>${T.results}</h2>` + skeletons(6);
  try {
    const { songs } = await api('/api/search?q=' + encodeURIComponent(q));
    $('results').innerHTML = `<h2>${T.results}</h2>`;
    $('results').appendChild(songList(songs, (s, i) => playSong(s, songs.slice(i))));
    syncPlayIcons();
  } catch (err) { $('results').innerHTML = `<p class="empty">${esc(err.message)}</p>`; }
};

/* ---------- playback ---------- */
async function playSong(song, list) {
  queue = list && list.length ? list : [song];
  index = Math.max(0, queue.findIndex((s) => s.videoId === song.videoId));
  openPlayer();
  await startCurrent(true);
  loadRelated(song); loadLyrics(song);
}
async function startCurrent(autoplay) {
  const s = queue[index]; if (!s) return;
  $('mini').hidden = false;
  $('title').textContent = s.title; $('artist').textContent = s.artist;
  $('miniTitle').textContent = s.title; $('miniArtist').textContent = s.artist;
  $('lyricsTitle').textContent = s.title;
  $('art').src = s.thumbnailUrl || ''; $('miniArt').src = s.thumbnailUrl || '';
  document.title = `${s.title} — WaveList`;
  history.replaceState(null, '', '/play/' + s.videoId);
  const hist = store.get('history', []).filter((x) => x.videoId !== s.videoId);
  hist.unshift(s); store.set('history', hist.slice(0, 50));
  updateLike(); renderQueue(); paintDynamic(s); resetProgress();
  try {
    const urlToken = new URLSearchParams(location.search).get('t');
    const token = urlToken || (await api('/api/play-token?id=' + encodeURIComponent(s.videoId))).token;
    audio.src = `/stream/${s.videoId}?t=${encodeURIComponent(token)}`;
    if (autoplay) await audio.play().catch(() => {});
  } catch {}
  syncPlayIcons();
  if ('mediaSession' in navigator) {
    navigator.mediaSession.metadata = new MediaMetadata({ title: s.title, artist: s.artist, album: 'WaveList', artwork: s.thumbnailUrl ? [{ src: s.thumbnailUrl, sizes: '512x512' }] : [] });
    navigator.mediaSession.setActionHandler('play', () => audio.play());
    navigator.mediaSession.setActionHandler('pause', () => audio.pause());
    navigator.mediaSession.setActionHandler('nexttrack', next);
    navigator.mediaSession.setActionHandler('previoustrack', prev);
    try { navigator.mediaSession.setActionHandler('seekto', (d) => { if (d.seekTime != null) audio.currentTime = d.seekTime; }); } catch {}
  }
}
function paintDynamic(s) {
  const fallback = () => {
    let h = 0; for (const c of s.videoId) h = (h * 31 + c.charCodeAt(0)) % 360;
    document.documentElement.style.setProperty('--dyn', `hsl(${h} 45% 22%)`);
  };
  if (!s.thumbnailUrl) return fallback();
  const img = new Image(); img.crossOrigin = 'anonymous';
  img.onload = () => {
    try {
      const c = document.createElement('canvas'); c.width = c.height = 16;
      const x = c.getContext('2d'); x.drawImage(img, 0, 0, 16, 16);
      const d = x.getImageData(0, 0, 16, 16).data;
      let r = 0, g = 0, b = 0, n = 0;
      for (let i = 0; i < d.length; i += 16) { r += d[i]; g += d[i + 1]; b += d[i + 2]; n++; }
      r = Math.round(r / n * .55); g = Math.round(g / n * .55); b = Math.round(b / n * .55);
      document.documentElement.style.setProperty('--dyn', `rgb(${r},${g},${b})`);
    } catch { fallback(); }
  };
  img.onerror = fallback;
  img.src = s.thumbnailUrl;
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
  lyrics = []; activeLine = -1;
  $('lyrics').innerHTML = `<div class="note">${T.loading}</div>`;
  try {
    const j = await api(`/api/lyrics?id=${s.videoId}&title=${encodeURIComponent(s.title)}&artist=${encodeURIComponent(s.artist)}&dur=${s.durationSeconds || 0}`);
    lyrics = j.lines || [];
    $('lyrics').innerHTML = lyrics.length
      ? lyrics.map((l, i) => `<div data-i="${i}">${esc(l.text) || '♪'}</div>`).join('')
      : `<div class="note">${T.noLyrics}</div>`;
    document.querySelectorAll('#lyrics div[data-i]').forEach((d) => {
      d.onclick = () => { const l = lyrics[Number(d.dataset.i)]; if (l && l.startMs >= 0) { audio.currentTime = l.startMs / 1000; audio.play().catch(() => {}); } };
    });
  } catch { $('lyrics').innerHTML = `<div class="note">${T.noLyrics}</div>`; }
}
function renderQueue() {
  const q = $('queue');
  q.innerHTML = queue.length > index + 1 ? `<h2>${T.queue}</h2>` : '';
  queue.slice(index + 1, index + 16).forEach((s) => q.appendChild(songBtn(s, () => { index = queue.indexOf(s); startCurrent(true); loadLyrics(s); })));
  syncPlayIcons();
}
function next() {
  if (repeat === 2) { audio.currentTime = 0; audio.play().catch(() => {}); return; }
  if (shuffle && queue.length > 1) {
    let n; do { n = Math.floor(Math.random() * queue.length); } while (n === index);
    index = n;
  } else if (index + 1 < queue.length) index++;
  else if (repeat === 1 && queue.length) index = 0;
  else return;
  startCurrent(true); loadLyrics(queue[index]);
}
function prev() {
  if (audio.currentTime > 4) { audio.currentTime = 0; return; }
  if (index > 0) { index--; startCurrent(true); loadLyrics(queue[index]); }
}
$('nextBtn').onclick = next; $('miniNext').onclick = next; $('prevBtn').onclick = prev;
const togglePlay = () => audio.paused ? audio.play().catch(() => {}) : audio.pause();
$('playBtn').onclick = togglePlay; $('miniPlay').onclick = togglePlay;
$('shuffleBtn').onclick = () => { shuffle = !shuffle; $('shuffleBtn').classList.toggle('active', shuffle); };
$('repeatBtn').onclick = () => { repeat = (repeat + 1) % 3; $('repeatBtn').classList.toggle('active', repeat > 0); $('repeatBtn').style.opacity = repeat === 2 ? '1' : ''; $('repeatBtn').title = repeat === 2 ? '1' : ''; };
audio.onplay = syncPlayIcons; audio.onpause = syncPlayIcons; audio.onended = next;

/* progress + seek */
let scrubbing = false;
function resetProgress() { $('seekFill').style.width = '0%'; $('seekKnob').style.left = '0%'; $('miniProg').firstElementChild.style.width = '0%'; $('cur').textContent = '0:00'; $('dur').textContent = fmt(queue[index]?.durationSeconds); }
function paintProgress() {
  if (!audio.duration || scrubbing) return;
  const p = audio.currentTime / audio.duration * 100;
  $('seekFill').style.width = p + '%'; $('seekKnob').style.left = p + '%';
  $('miniProg').firstElementChild.style.width = p + '%';
  $('cur').textContent = fmt(audio.currentTime); $('dur').textContent = fmt(audio.duration);
}
audio.ontimeupdate = () => { paintProgress(); syncLyrics(); };
audio.onloadedmetadata = paintProgress;
const seekWrap = $('seekWrap');
function seekToEvent(e) {
  const r = $('seekBar').getBoundingClientRect();
  const p = Math.min(1, Math.max(0, (e.clientX - r.left) / r.width));
  $('seekFill').style.width = p * 100 + '%'; $('seekKnob').style.left = p * 100 + '%';
  if (audio.duration) $('cur').textContent = fmt(p * audio.duration);
  return p;
}
seekWrap.addEventListener('pointerdown', (e) => { scrubbing = true; seekWrap.classList.add('scrubbing'); seekWrap.setPointerCapture(e.pointerId); seekToEvent(e); });
seekWrap.addEventListener('pointermove', (e) => { if (scrubbing) seekToEvent(e); });
seekWrap.addEventListener('pointerup', (e) => {
  const p = seekToEvent(e); scrubbing = false; seekWrap.classList.remove('scrubbing');
  if (audio.duration) audio.currentTime = p * audio.duration;
});

/* lyrics sync */
function syncLyrics() {
  if (!lyrics.length) return;
  const ms = audio.currentTime * 1000; let on = -1;
  for (let i = 0; i < lyrics.length; i++) { if (lyrics[i].startMs >= 0 && lyrics[i].startMs <= ms) on = i; else if (lyrics[i].startMs > ms) break; }
  if (on === activeLine) return;
  activeLine = on;
  const lines = document.querySelectorAll('#lyrics div[data-i]');
  lines.forEach((d, i) => {
    d.classList.toggle('on', i === on);
    d.classList.toggle('near', Math.abs(i - on) === 1);
  });
  if (on >= 0 && lines[on] && Date.now() > lyricsManualUntil && $('lyricsView').classList.contains('open')) {
    lines[on].scrollIntoView({ block: 'center', behavior: 'smooth' });
  }
}
$('lyrics').addEventListener('wheel', () => { lyricsManualUntil = Date.now() + 6000; $('lyricsPill').hidden = false; }, { passive: true });
$('lyrics').addEventListener('touchmove', () => { lyricsManualUntil = Date.now() + 6000; $('lyricsPill').hidden = false; }, { passive: true });
$('lyricsPill').onclick = () => {
  lyricsManualUntil = 0; $('lyricsPill').hidden = true;
  const lines = document.querySelectorAll('#lyrics div[data-i]');
  if (activeLine >= 0 && lines[activeLine]) lines[activeLine].scrollIntoView({ block: 'center', behavior: 'smooth' });
};
$('lyricsBtn').onclick = () => { $('lyricsView').classList.add('open'); $('lyricsView').setAttribute('aria-hidden', 'false'); activeLine = -1; syncLyrics(); };
$('closeLyrics').onclick = () => { $('lyricsView').classList.remove('open'); $('lyricsView').setAttribute('aria-hidden', 'true'); };

/* player open/close + swipe down */
function openPlayer() { $('player').classList.add('open'); $('player').setAttribute('aria-hidden', 'false'); document.body.style.overflow = 'hidden'; }
function closePlayer() {
  $('player').classList.remove('open'); $('player').setAttribute('aria-hidden', 'true');
  $('lyricsView').classList.remove('open'); document.body.style.overflow = '';
  renderHome();
}
$('miniMain').onclick = openPlayer;
$('closePlayer').onclick = closePlayer;
let dragY = null;
const playerScroll = $('playerScroll');
playerScroll.addEventListener('touchstart', (e) => { if (playerScroll.scrollTop <= 0) dragY = e.touches[0].clientY; }, { passive: true });
playerScroll.addEventListener('touchmove', (e) => {
  if (dragY === null) return;
  const dy = e.touches[0].clientY - dragY;
  if (dy > 0) { $('player').classList.add('dragging'); playerScroll.style.transform = `translateY(${dy}px)`; }
}, { passive: true });
playerScroll.addEventListener('touchend', (e) => {
  if (dragY === null) return;
  const dy = e.changedTouches[0].clientY - dragY; dragY = null;
  $('player').classList.remove('dragging'); playerScroll.style.transform = '';
  if (dy > 110) closePlayer();
});
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') { if ($('lyricsView').classList.contains('open')) $('closeLyrics').click(); else closePlayer(); }
  if (e.code === 'Space' && $('player').classList.contains('open') && !/INPUT|TEXTAREA/.test(document.activeElement.tagName)) { e.preventDefault(); togglePlay(); }
});

/* like */
function updateLike() {
  const s = queue[index]; if (!s) return;
  const liked = store.get('liked', []).some((x) => x.videoId === s.videoId);
  $('likeBtn').innerHTML = svg(liked ? 'heart' : 'heartLine');
  $('likeBtn').classList.toggle('liked', liked);
}
$('likeBtn').onclick = () => {
  const s = queue[index]; if (!s) return;
  let liked = store.get('liked', []);
  liked = liked.some((x) => x.videoId === s.videoId) ? liked.filter((x) => x.videoId !== s.videoId) : [s, ...liked];
  store.set('liked', liked.slice(0, 200)); updateLike();
};

/* install + SW */
window.addEventListener('beforeinstallprompt', (e) => {
  e.preventDefault(); deferredInstall = e;
  const b = $('installBtn'); b.hidden = false; b.textContent = T.install;
  b.onclick = () => deferredInstall.prompt();
});
if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js').catch(() => {});
renderHome();
if (location.pathname === '/tentang') switchTab('downloads');

/* deep link /play/<id> */
(async () => {
  const m = location.pathname.match(/^\/play\/([A-Za-z0-9_-]{6,20})$/);
  if (!m) return;
  const id = m[1];
  let known = [...store.get('history', []), ...store.get('liked', [])].find((s) => s.videoId === id);
  if (!known) { try { const { songs } = await api('/api/search?q=' + encodeURIComponent(id)); known = songs.find((s) => s.videoId === id); } catch {} }
  const song = known || { videoId: id, title: 'WaveList', artist: '', durationSeconds: 0, thumbnailUrl: `https://i.ytimg.com/vi/${id}/hqdefault.jpg` };
  queue = [song]; index = 0;
  openPlayer();
  await startCurrent(false);
  loadRelated(song); loadLyrics(song);
})();
