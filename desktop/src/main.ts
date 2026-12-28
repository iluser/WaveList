// WaveList Desktop — frontend Vite + TypeScript vanilla (tanpa framework).
// Semua data & jaringan lewat command Tauri (src-tauri); file ini murni UI,
// antrean/radio, riwayat, dan pemutaran HTMLAudioElement.
import { invoke } from "@tauri-apps/api/core";
import { emit, listen } from "@tauri-apps/api/event";
import { open as openDialog, save as saveDialog } from "@tauri-apps/plugin-dialog";
import "./style.css";
import {
  effectiveTranslateTarget,
  isKnownUiText,
  localeTag,
  setTranslateTargetPref,
  setUiLangPref,
  t,
  translateTargetPref,
  uiLang,
  uiLangPref,
  type TranslateTargetPref,
  type UiLangPref,
} from "./i18n";

// ---------------------------------------------------------------------------
// Tipe (persis kontrak backend)
// ---------------------------------------------------------------------------

type Quality = "high" | "saver" | "ultra";

interface Song {
  videoId: string;
  title: string;
  artist: string;
  album: string | null;
  durationSeconds: number;
  thumbnailUrl: string | null;
}

interface Playlist {
  id: string;
  name: string;
  liked: boolean;
  songs: Song[];
}

interface HistoryEntry {
  song: Song;
  lastPlayedAt: number;
  playCount: number;
  plays: number[];
}

type ThemePref = "dark" | "light" | "system";

interface Settings {
  quality: Quality;
  downloadQuality: Quality | null;
  sleepFadeSeconds: number; // 5 | 10 | 20 (Android 0.8.0)
  // Tahap C desktop: tema, tutup-ke-tray (bawaan aktif),
  // pemeriksaan pembaruan otomatis (bawaan aktif, maks 1x/6 jam).
  theme: ThemePref;
  closeToTray: boolean;
  autoUpdateCheck: boolean;
  // Volume terakhir (0..1), diingat antar sesi (0.5.0).
  volume: number;
}

interface DailyMixEntry {
  song: Song;
  // Kunci alasan stabil dari core ("liked"|"frequent"|"heard"|
  // "cold_start"), BUKAN label tampil: diterjemahkan saat render
  // mengikuti bahasa UI aktif. Cache lama berlabel teks dibuang.
  reasonKey: string;
  reasonArtist: string;
}

interface MixMemoryEntry {
  date: string; // yyyy-MM-dd lokal
  ids: string[];
}

interface SkipStat {
  count: number;
  lastAt: number;
  artist: string;
}

interface DailyMixCache {
  date: string; // yyyy-MM-dd lokal
  generatedAt: number;
  entries: DailyMixEntry[];
}

interface AppState {
  playlists: Playlist[];
  history: HistoryEntry[];
  settings: Settings;
  dailyMix: DailyMixCache | null;
  // Sembunyikan lagu/artis dari Mix + radio (persisten).
  hiddenSongs: string[];
  hiddenArtists: string[];
  // Impression Mix 2 hari terakhir (memori kemarin).
  mixMemory: MixMemoryEntry[];
  // Skip cepat per videoId (sinyal negatif untuk bobot Mix).
  skipStats: Record<string, SkipStat>;
  // Layar sambutan sekali-tampil sudah dilihat (Tahap B). State
  // lama tanpa field ini: pengguna lama ditandai diam-diam saat
  // init, pengguna baru melihat sambutan sekali.
  onboardingSeen: boolean;
  // Kapan pemeriksaan pembaruan terakhir BERHASIL (ms epoch);
  // throttle cek otomatis maks 1x/6 jam, cermin Android.
  updateLastCheckAt: number;
}

interface StorageInfo {
  downloadsBytes: number;
  downloadsCount: number;
  cacheBytes: number;
  totalBytes: number;
}

interface LyricLine {
  startMs: number;
  text: string;
}

interface LyricsResult {
  lines: LyricLine[];
  synced: boolean;
  source: string;
}

interface ImportTrack {
  title: string;
  artist: string;
  durationSeconds: number;
  videoId: string | null;
  thumbnailUrl: string | null;
}

interface FetchedPlaylist {
  name: string;
  source: string;
  maybeTruncated: boolean;
  tracks: ImportTrack[];
}

interface DownloadItem {
  song: Song;
  sizeBytes: number;
  hasLyrics: boolean;
}

interface DownloadProgress {
  videoId: string;
  percent: number;
  downloaded: number;
  total: number;
  status: string;
  error: string | null;
}

interface UpdateInfo {
  available: boolean;
  version: string;
  currentVersion: string;
  assetUrl: string;
  assetName: string;
  notes: string;
}

type View = "home" | "search" | "playlists" | "downloads" | "stats" | "help" | "settings";
type RepeatMode = "off" | "all" | "one";

const LIKED_ID = "liked";
const RELEASES_URL = "https://github.com/iluser/WaveList/releases";
const REPO_URL = "https://github.com/iluser/WaveList";
const LIKED_NAME = "Lagu Disukai";
const MAX_HISTORY = 200;
const MAX_PLAYS = 60;

const QUALITY_LABEL: Record<Quality, string> = {
  high: "Tinggi",
  saver: "Hemat",
  ultra: "Sangat hemat",
};
const QUALITY_DESC: Record<Quality, string> = {
  high: "Kualitas terbaik (~160 kbps). Perilaku bawaan WaveList.",
  saver: "Sekitar 70 kbps — kuota kira-kira separuh, suara tetap jernih.",
  ultra: "Sekitar 48 kbps — untuk jaringan/kuota paling ketat.",
};

// ---------------------------------------------------------------------------
// Ikon SVG inline (stroke currentColor, gaya garis)
// ---------------------------------------------------------------------------

const ICONS: Record<string, string> = {
  home: '<path d="M3 10.5 12 3l9 7.5"/><path d="M5 9.5V21h14V9.5"/><path d="M9.5 21v-6h5v6"/>',
  search: '<circle cx="11" cy="11" r="7"/><path d="m20.5 20.5-4.6-4.6"/>',
  playlist:
    '<path d="M4 6h13M4 11h13M4 16h8"/><path d="m16.5 14.5 5 3-5 3z" fill="currentColor" stroke="none"/>',
  download: '<path d="M12 3v12"/><path d="m6.5 10.5 5.5 5.5 5.5-5.5"/><path d="M4 20h16"/>',
  chart: '<path d="M4 20V10M10 20V4M16 20v-8M22 20H2" transform="translate(-1 0)"/>',
  gear: '<circle cx="12" cy="12" r="3.2"/><path d="M12 2.8v3M12 18.2v3M2.8 12h3M18.2 12h3M5.5 5.5l2.1 2.1M16.4 16.4l2.1 2.1M18.5 5.5l-2.1 2.1M7.6 16.4l-2.1 2.1"/>',
  play: '<path d="M7 4.5v15l13-7.5z" fill="currentColor" stroke="none"/>',
  pause: '<rect x="6" y="4.5" width="4" height="15" rx="1" fill="currentColor" stroke="none"/><rect x="14" y="4.5" width="4" height="15" rx="1" fill="currentColor" stroke="none"/>',
  next: '<path d="M6 5v14l9-7z" fill="currentColor" stroke="none"/><rect x="16.5" y="5" width="2.6" height="14" rx="1" fill="currentColor" stroke="none"/>',
  prev: '<path d="M18 5v14l-9-7z" fill="currentColor" stroke="none"/><rect x="4.9" y="5" width="2.6" height="14" rx="1" fill="currentColor" stroke="none"/>',
  stop: '<rect x="6" y="6" width="12" height="12" rx="2" fill="currentColor" stroke="none"/>',
  shuffle:
    '<path d="M3 7h4l10 10h4"/><path d="m18 14 3 3-3 3"/><path d="M3 17h4l2.5-2.5M13.5 9.5 17 6h4"/><path d="m18 3 3 3-3 3"/>',
  repeat:
    '<path d="M17 2.5 21 6.5l-4 4"/><path d="M3 12.5v-2a4 4 0 0 1 4-4h14"/><path d="m7 21.5-4-4 4-4"/><path d="M21 11.5v2a4 4 0 0 1-4 4H3"/>',
  heart:
    '<path d="M12 20.7C6.4 17 3 13.6 3 9.9 3 7.2 5 5 7.6 5c1.7 0 3.4.9 4.4 2.4C13 5.9 14.7 5 16.4 5 19 5 21 7.2 21 9.9c0 3.7-3.4 7.1-9 10.8z"/>',
  heartFill:
    '<path d="M12 20.7C6.4 17 3 13.6 3 9.9 3 7.2 5 5 7.6 5c1.7 0 3.4.9 4.4 2.4C13 5.9 14.7 5 16.4 5 19 5 21 7.2 21 9.9c0 3.7-3.4 7.1-9 10.8z" fill="currentColor" stroke="none"/>',
  queue: '<path d="M4 6h16M4 11h16M4 16h10"/>',
  // Lirik = balon teks berisi baris teks (ala Apple Music), BUKAN
  // mikrofon — ikon mic dikira karaoke (keluhan Bos 0.5.0).
  lyrics: '<path d="M21 11.5a8.4 8.4 0 0 1-8.4 8.4c-1.5 0-3-.4-4.2-1.1L3 20l1.3-5.2A8.4 8.4 0 1 1 21 11.5z"/><path d="M8 9.2h8M8 12.8h5.2"/>',
  x: '<path d="m5 5 14 14M19 5 5 19"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  trash: '<path d="M4 7h16M9 7V4h6v3M6.5 7l1 13h9l1-13M10 11v6M14 11v6"/>',
  edit: '<path d="M16.5 4.5a2.1 2.1 0 0 1 3 3L8 19l-4 1 1-4z"/>',
  check: '<path d="m4.5 12.5 5 5 10-11"/>',
  volume: '<path d="M4 9.5v5h3.5L13 19V5L7.5 9.5z" fill="currentColor" stroke="none"/><path d="M16 9a4.2 4.2 0 0 1 0 6M18.5 6.5a8 8 0 0 1 0 11"/>',
  mute: '<path d="M4 9.5v5h3.5L13 19V5L7.5 9.5z" fill="currentColor" stroke="none"/><path d="m16 9.5 5 5M21 9.5l-5 5"/>',
  chevronDown: '<path d="m5 9 7 7 7-7"/>',
  chevronLeft: '<path d="m14.5 5-7 7 7 7"/>',
  music: '<path d="M9 18V6l10-2v11.5"/><circle cx="6.5" cy="18" r="2.5"/><circle cx="16.5" cy="15.5" r="2.5"/>',
  clock: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/>',
  refresh: '<path d="M20 12a8 8 0 1 1-2.3-5.6M20 3.5V8h-4.5"/>',
  upload: '<path d="M12 15V3"/><path d="m6.5 7.5 5.5-5.5 5.5 5.5"/><path d="M4 20h16"/>',
  link: '<path d="M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 1 0-6.4-6.4l-1.5 1.5"/><path d="M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 1 0 6.4 6.4l1.5-1.5"/>',
  globe: '<circle cx="12" cy="12" r="8.5"/><path d="M3.5 12h17M12 3.5c2.4 2.3 3.6 5.2 3.6 8.5s-1.2 6.2-3.6 8.5c-2.4-2.3-3.6-5.2-3.6-8.5s1.2-6.2 3.6-8.5z"/>',
  alert: '<path d="M12 4 2.8 20h18.4z"/><path d="M12 10v4.5M12 17.3v.2"/>',
  moon: '<path d="M20 13.5A8.5 8.5 0 1 1 10.5 4a7 7 0 0 0 9.5 9.5z"/>',
  share: '<circle cx="6" cy="12" r="2.6"/><circle cx="17.5" cy="5.5" r="2.6"/><circle cx="17.5" cy="18.5" r="2.6"/><path d="m8.3 10.8 6.9-4M8.3 13.2l6.9 4"/>',
  copy: '<rect x="9" y="9" width="11" height="11" rx="2.5"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" transform="translate(2 2)"/>',
  image: '<rect x="3" y="5" width="18" height="14" rx="2.5"/><circle cx="8.5" cy="10" r="1.8"/><path d="m4 17 5-5 3.5 3.5L16 12l4 4"/>',
  help: '<circle cx="12" cy="12" r="9"/><path d="M9.6 9.4A2.6 2.6 0 1 1 12 12.2v1"/><path d="M12 16.8v.2"/>',
  shield: '<path d="M12 3l7 3v5c0 4.5-3 8.2-7 10-4-1.8-7-5.5-7-10V6z"/><path d="m9 11.5 2.2 2.2L15.5 9.5"/>',
  keyboard: '<rect x="3" y="7" width="18" height="11" rx="2"/><path d="M7 11h.2M11 11h.2M15 11h.2M7 14.8h10"/>',
  mini: '<rect x="3" y="5" width="18" height="14" rx="2.5"/><rect x="12.5" y="11.5" width="6" height="4.5" rx="1" fill="currentColor" stroke="none"/>',
  expand: '<path d="M9 4H4v5M15 4h5v5M9 20H4v-5M15 20h5v-5"/>',
  listPlus: '<path d="M4 6h12M4 11h12M4 16h7"/><path d="M17.5 14v6M14.5 17h6"/>',
  playNext: '<path d="M4 5v14l8-7z" fill="currentColor" stroke="none"/><path d="M15 6h6M15 11h6M15 16h4"/>',
  eyeOff: '<path d="m3 3 18 18"/><path d="M10.6 5.9A9.8 9.8 0 0 1 12 5.5c5 0 8.5 4.5 9.5 6.5a17.6 17.6 0 0 1-3 3.7M6.6 6.9A16.9 16.9 0 0 0 2.5 12c1 2 4.5 6.5 9.5 6.5 1.4 0 2.7-.3 3.9-.9"/><path d="M9.9 9.9a3 3 0 0 0 4.2 4.2"/>',
};

function icon(name: string, size = 20): string {
  return `<svg class="ic" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${ICONS[name] ?? ""}</svg>`;
}

// ---------------------------------------------------------------------------
// Util
// ---------------------------------------------------------------------------

const $ = <T extends HTMLElement = HTMLElement>(sel: string, root: ParentNode = document): T | null =>
  root.querySelector<T>(sel);
const $$ = <T extends HTMLElement = HTMLElement>(sel: string, root: ParentNode = document): T[] =>
  Array.from(root.querySelectorAll<T>(sel));

function esc(s: string): string {
  return s
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function fmtDur(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds < 0) return "0:00";
  const s = Math.round(seconds);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = s % 60;
  return h > 0
    ? `${h}:${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`
    : `${m}:${String(r).padStart(2, "0")}`;
}

function fmtBytes(bytes: number): string {
  if (bytes >= 1_000_000_000) return `${(bytes / 1e9).toFixed(1)} GB`;
  if (bytes >= 1_000_000) return `${(bytes / 1e6).toFixed(1)} MB`;
  if (bytes >= 1_000) return `${(bytes / 1e3).toFixed(0)} KB`;
  return `${bytes} B`;
}

// Kode error backend (WLERR:<kode>[:<detail>], lihat util.rs)
// dipetakan ke kunci i18n di sini supaya pesan error selalu dalam
// bahasa UI aktif — backend tidak lagi mengirim kalimat Indonesia.
const ERROR_KEYS: Record<string, string> = {
  network: "Jaringan bermasalah. Periksa koneksi internetmu, lalu coba lagi.",
  http_status: "Layanan musik sedang bermasalah. Coba lagi nanti.",
  parse_response: "Jawaban layanan musik tidak terbaca. Coba lagi nanti.",
  blocked: "YouTube sedang membatasi akses tanpa akun. Tunggu sebentar, lalu coba lagi.",
  playlist_curated: "Playlist kurasi YouTube Music tidak bisa diimpor tanpa masuk akun Google, jadi menunggu tidak akan membantu. Impor playlist publik biasa, atau simpan lagu-lagunya ke playlist buatanmu di YouTube Music lalu impor tautan playlist itu.",
  playlist_radio_mix: "Itu tautan Mix/radio otomatis YouTube, bukan playlist tetap. Buka playlist aslinya lalu bagikan tautan playlist-nya.",
  playlist_invalid_link: "Tautan tidak dikenali. Tempel tautan playlist publik Spotify (open.spotify.com/playlist/…) atau YouTube/YouTube Music (…/playlist?list=…).",
  playlist_not_readable: "Tidak ada lagu terbaca — playlist mungkin privat, kosong, atau tautannya salah. Periksa tautannya, lalu coba lagi.",
  playlist_spotify_not_found: "Playlist Spotify tidak ketemu — pastikan tautannya playlist publik yang benar, lalu coba lagi.",
  no_stream: "Lagu ini belum bisa diputar saat ini. Coba lagu lain, atau coba lagi nanti.",
  stream_forbidden: "Lagu ini ditolak layanan musik saat ini. Coba lagu lain, atau coba lagi nanti.",
  stream_http: "Lagu ini belum bisa dimuat. Periksa koneksi internetmu, lalu coba lagi.",
  stream_empty: "Lagu ini belum bisa dimuat. Coba lagi nanti.",
  stream_probe: "Lagu ini belum bisa dimuat. Coba lagi nanti.",
  range_ignored: "Unduhan dihentikan supaya file-nya tidak rusak. Coba unduh lagi nanti.",
  format_changed: "Unduhan terputus di tengah jalan. Coba unduh lagi.",
  download_too_large: "Unduhan dihentikan karena ukurannya tidak wajar, demi keamanan penyimpananmu.",
  download_incomplete: "Unduhan belum lengkap; bagian yang sudah terunduh disimpan supaya bisa dilanjutkan. Coba lagi nanti.",
  invalid_video_id: "Lagu ini tidak dikenali. Coba lagu lain.",
  background_task: "Sebagian proses belum bisa jalan. Coba lagi sebentar lagi.",
  file_open: "File belum bisa dibuka. Periksa file-nya masih ada, lalu coba lagi.",
  file_read: "File belum bisa dibaca. Periksa file-nya masih ada, lalu coba lagi.",
  file_write: "File belum bisa disimpan. Periksa ruang penyimpanan dan izin folder tujuan, lalu coba lagi.",
  file_rename: "File belum selesai disimpan. Periksa ruang penyimpanan, lalu coba lagi.",
  invalid_json: "File ini bukan cadangan WaveList yang bisa dibaca. Pilih file cadangan dari WaveList.",
  invalid_backup: "File ini bukan cadangan WaveList yang didukung. Pilih file cadangan dari WaveList.",
  backup_path_not_allowed: "Lokasi itu tidak bisa dipakai untuk cadangan. Pilih folder lain di luar folder data aplikasi.",
  path_not_allowed: "Lokasi itu tidak bisa dibuka dari WaveList. Buka lewat pengelola file komputermu.",
  url_not_allowed: "Tautan itu tidak bisa dibuka dari WaveList.",
  update_url_not_allowed: "Pembaruan ini tidak berasal dari halaman resmi WaveList, jadi tidak dipasang. Unduh pembaruan dari halaman unduhan resmi.",
  update_asset_invalid: "File pembaruan tidak dikenali, jadi tidak dipasang. Unduh lagi dari halaman unduhan resmi WaveList.",
  update_size_mismatch: "File pembaruan tidak lolos pemeriksaan keamanan, jadi tidak dipasang. Coba unduh lagi dari halaman resmi WaveList.",
  update_digest_mismatch: "File pembaruan tidak lolos pemeriksaan keamanan, jadi tidak dipasang. Coba unduh lagi dari halaman resmi WaveList.",
  update_digest_missing: "File pembaruan tidak bisa diperiksa keamanannya, jadi tidak dipasang. Coba lagi nanti dari halaman resmi WaveList.",
  update_http: "Pembaruan belum bisa diunduh. Periksa koneksi internetmu, lalu coba lagi.",
  update_download: "Unduhan pembaruan terputus di tengah jalan. Periksa koneksi internetmu, lalu coba lagi.",
  github_http: "Pembaruan belum bisa diperiksa. Periksa koneksi internetmu, lalu coba lagi nanti.",
  github_response: "Pembaruan belum bisa diperiksa. Coba lagi nanti.",
  translation_failed: "Terjemahan belum bisa dimuat. Lirik asli tetap tampil — coba lagi nanti.",
  translation_quota: "Layanan terjemahan gratis sedang penuh. Lirik asli tetap tampil — coba lagi nanti.",
  open_failed: "File atau tautan itu belum bisa dibuka dengan aplikasi bawaan komputermu.",
  downloads_active: "Tunggu unduhan yang sedang berjalan selesai dulu, lalu coba lagi.",
  proxy_bind: "Pemutaran belum bisa dimulai. Tutup lalu buka lagi WaveList, lalu coba putar lagi.",
  internal: "Terjadi kesalahan. Coba lagi sebentar lagi; bila tetap begitu, tutup lalu buka lagi WaveList.",
};

function errMsg(e: unknown): string {
  const raw = typeof e === "string" ? e : e instanceof Error ? e.message : "";
  if (raw.startsWith("WLERR:")) {
    const [, code] = raw.split(":");
    const key = ERROR_KEYS[code];
    if (key) return t(key);
    return t("Terjadi kesalahan tak terduga. Coba lagi sebentar lagi.");
  }
  if (e instanceof DOMException) {
    if (e.name === "AbortError") return t("Pemutaran dibatalkan.");
    if (e.name === "NotAllowedError") return t("Pemutaran belum diizinkan komputermu. Klik tombol putar sekali lagi.");
    if (e.name === "NotSupportedError") return t("Format lagu ini tidak didukung. Coba lagu lain.");
    return t("Terjadi kesalahan tak terduga. Coba lagi sebentar lagi.");
  }
  // Error yang kita lempar sendiri sudah berupa teks UI bahasa aktif
  // (new Error(t(...))) — hanya itu yang tampil apa adanya. Teks
  // asing mentah (pesan library, JSON, kode HTTP) tidak pernah
  // diteruskan ke pengguna.
  if (raw && isKnownUiText(raw)) return raw;
  return t("Terjadi kesalahan tak terduga. Coba lagi sebentar lagi.");
}

// Error tersimpan untuk dirender ulang (pencarian/Mix/lirik/impor):
// simpan mentahnya, terjemahkan saat render, supaya ganti bahasa
// tidak meninggalkan pesan bahasa lama di layar.
type StoredError = { raw: string } | { key: string; params?: Record<string, string | number> };
function storedErrText(err: StoredError | null): string {
  if (!err) return "";
  return "raw" in err ? errMsg(err.raw) : t(err.key, err.params);
}
function rawErr(e: unknown): StoredError {
  return { raw: typeof e === "string" ? e : e instanceof Error ? e.message : String(e) };
}

function uid(prefix: string): string {
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
}

const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));

// Normalisasi Song dari backend/cadangan (album & thumbnailUrl boleh null/hilang).
function normSong(raw: unknown): Song | null {
  if (!raw || typeof raw !== "object") return null;
  const o = raw as Record<string, unknown>;
  const videoId = typeof o.videoId === "string" ? o.videoId : "";
  if (!videoId) return null;
  return {
    videoId,
    title: typeof o.title === "string" ? o.title : "",
    artist: typeof o.artist === "string" ? o.artist : "",
    album: typeof o.album === "string" && o.album ? o.album : null,
    durationSeconds: typeof o.durationSeconds === "number" ? o.durationSeconds : 0,
    thumbnailUrl: typeof o.thumbnailUrl === "string" && o.thumbnailUrl ? o.thumbnailUrl : null,
  };
}

function normSongs(raw: unknown): Song[] {
  if (!Array.isArray(raw)) return [];
  const out: Song[] = [];
  const seen = new Set<string>();
  for (const item of raw) {
    const s = normSong(item);
    if (s && !seen.has(s.videoId)) {
      seen.add(s.videoId);
      out.push(s);
    }
  }
  return out;
}

// Kualitas dari berbagai ejaan: desktop "high|saver|ultra", cadangan Android
// nama enum Kotlin "HIGH|SAVER|ULTRA_SAVER" (juga terima "High|UltraSaver").
function normQuality(raw: unknown): Quality | null {
  if (typeof raw !== "string") return null;
  const v = raw.toLowerCase().replaceAll("_", "");
  if (v === "high") return "high";
  if (v === "saver") return "saver";
  if (v === "ultra" || v === "ultrasaver") return "ultra";
  return null;
}

// Ejaan kualitas saat menulis cadangan: nama enum Android, supaya impor di
// Android (StreamQuality.valueOf) benar-benar menerimanya.
function backupQuality(q: Quality): string {
  return q === "high" ? "HIGH" : q === "saver" ? "SAVER" : "ULTRA_SAVER";
}

// ---------------------------------------------------------------------------
// Backend (invoke) — nama & argumen persis kontrak
// ---------------------------------------------------------------------------

const isTauri = "__TAURI_INTERNALS__" in window;

async function inv<T>(cmd: string, args?: Record<string, unknown>): Promise<T> {
  if (!isTauri) throw new Error(t("Fitur ini hanya jalan di aplikasi WaveList di komputer."));
  return invoke<T>(cmd, args);
}

const api = {
  searchSongs: async (query: string) => normSongs(await inv("search_songs", { query })),
  relatedSongs: async (videoId: string) => normSongs(await inv("related_songs", { videoId })),
  lyrics: (song: Song) =>
    inv<LyricsResult>("lyrics", {
      videoId: song.videoId,
      title: song.title,
      artist: song.artist,
      durationSeconds: song.durationSeconds,
    }),
  translateLyrics: (lines: LyricLine[], priorityIndex: number, targetLang: string) =>
    inv<unknown>("translate_lyrics", { lines, priorityIndex, targetLang }),
  fetchPlaylist: (link: string) => inv<FetchedPlaylist>("fetch_playlist", { link }),
  matchTrack: async (track: ImportTrack, candidates: Song[]): Promise<Song | null> => {
    const raw = await inv<unknown>("match_track", {
      title: track.title,
      artist: track.artist,
      durationSeconds: track.durationSeconds,
      candidates,
    });
    // Terima Song langsung atau pembungkus { song, ... }.
    if (raw && typeof raw === "object" && "song" in (raw as Record<string, unknown>)) {
      return normSong((raw as Record<string, unknown>).song);
    }
    return normSong(raw);
  },
  streamUrl: (videoId: string, quality: Quality) =>
    inv<string>("stream_url", { videoId, quality }),
  downloadedUrl: (videoId: string) => inv<string | null>("downloaded_url", { videoId }),
  downloadSong: (song: Song, quality: Quality) => inv<unknown>("download_song", { song, quality }),
  listDownloads: async (): Promise<DownloadItem[]> => {
    const raw = await inv<unknown>("list_downloads");
    if (!Array.isArray(raw)) return [];
    const out: DownloadItem[] = [];
    for (const item of raw) {
      if (!item || typeof item !== "object") continue;
      const o = item as Record<string, unknown>;
      const song = normSong(o.song);
      if (!song) continue;
      out.push({
        song,
        sizeBytes: typeof o.sizeBytes === "number" ? o.sizeBytes : 0,
        hasLyrics: o.hasLyrics === true,
      });
    }
    return out;
  },
  deleteDownload: (videoId: string) => inv<unknown>("delete_download", { videoId }),
  loadState: () => inv<unknown>("load_state"),
  saveState: (state: AppState) => inv<unknown>("save_state", { state }),
  writeBackup: (path: string, state: unknown) => inv<unknown>("write_backup", { path, state }),
  readBackup: (path: string) => inv<unknown>("read_backup", { path }),
  checkUpdate: () => inv<unknown>("check_update"),
  downloadUpdate: (assetUrl: string, assetName: string) =>
    inv<unknown>("download_update", { assetUrl, assetName }),
  openPath: (path: string) => inv<unknown>("open_path", { path }),
  openUrl: (url: string) => inv<unknown>("open_url", { url }),
  appVersion: () => inv<string>("app_version"),
  setTrayLabels: (labels: { playPause: string; next: string; previous: string; show: string; quit: string }) =>
    inv<unknown>("set_tray_labels", labels).catch(() => undefined),
  setCloseToTray: (enabled: boolean) =>
    inv<unknown>("set_close_to_tray", { enabled }).catch(() => undefined),
  storageInfo: async (): Promise<StorageInfo> => normStorageInfo(await inv("storage_info")),
  clearCache: async (): Promise<StorageInfo> => normStorageInfo(await inv("clear_cache")),
  clearAllData: async (): Promise<StorageInfo> => normStorageInfo(await inv("clear_all_data")),
  // Algoritma inti bersama (core Rust, sama dengan Android).
  curateSongs: async (
    candidates: Song[], excludeIds: string[], excludeSongs: Song[],
    hiddenIds: string[], hiddenArtists: string[], limit: number,
  ) => normSongs(await inv("curate_songs", { candidates, excludeIds, excludeSongs, hiddenIds, hiddenArtists, limit })),
  searchQueueContext: async (songs: Song[], selectedIndex: number) =>
    normSongs(await inv("search_queue_context", { songs, selectedIndex })),
  shuffleBag: async (songs: Song[], currentId: string, seed: number) =>
    normSongs(await inv("shuffle_bag", { songs, currentId, seed })),
  mixSeedWeights: (items: { liked: boolean; playCount: number; daysSinceLastPlayed: number }[]) =>
    inv<number[]>("mix_seed_weights", { items }),
  dailyMixBlend: (
    groups: { songs: Song[]; reasonKey: string; reasonArtist: string; weight: number }[],
    yesterdayIds: string[], excludeSongs: Song[],
    hiddenIds: string[], hiddenArtists: string[], limit: number,
  ) => inv<unknown>("daily_mix_blend", { groups, yesterdayIds, excludeSongs, hiddenIds, hiddenArtists, limit }),
  romanizeLines: (lines: string[]) => inv<string[]>("romanize_lines", { lines }),
  // Mini-player (0.5.0): jendela kedua selalu-di-atas dari backend.
  setMiniPlayer: (show: boolean) => inv<unknown>("set_mini_player", { show }),
  showMainWindow: () => inv<unknown>("show_main_window").catch(() => undefined),
};

// check_update: bentuk persisnya milik backend; baca defensif dari field umum.
function normUpdate(raw: unknown): UpdateInfo | null {
  if (!raw || typeof raw !== "object") return null;
  const o = raw as Record<string, unknown>;
  const str = (...keys: string[]): string => {
    for (const k of keys) if (typeof o[k] === "string" && o[k]) return o[k] as string;
    return "";
  };
  const assetUrl = str("assetUrl", "downloadUrl", "url");
  const version = str("version", "latestVersion", "newVersion");
  const available =
    o.available === true || o.hasUpdate === true || o.updateAvailable === true ||
    (assetUrl !== "" && version !== "" && o.available !== false);
  if (!available) return null;
  return {
    available: true,
    version,
    currentVersion: str("currentVersion"),
    assetUrl,
    assetName: str("assetName", "fileName", "name") || "WaveList-Setup.exe",
    notes: str("notes", "releaseNotes", "body"),
  };
}

function normStorageInfo(raw: unknown): StorageInfo {
  const o = (raw ?? {}) as Record<string, unknown>;
  const num = (v: unknown): number =>
    typeof v === "number" && Number.isFinite(v) && v > 0 ? v : 0;
  return {
    downloadsBytes: num(o.downloadsBytes),
    downloadsCount: Math.floor(num(o.downloadsCount)),
    cacheBytes: num(o.cacheBytes),
    totalBytes: num(o.totalBytes),
  };
}

// ---------------------------------------------------------------------------
// State aplikasi
// ---------------------------------------------------------------------------

function defaultState(): AppState {
  return {
    playlists: [{ id: LIKED_ID, name: LIKED_NAME, liked: true, songs: [] }],
    history: [],
    settings: {
      quality: "high",
      downloadQuality: null,
      sleepFadeSeconds: 5,
      theme: "dark",
      closeToTray: true,
      autoUpdateCheck: true,
      volume: 0.9,
    },
    dailyMix: null,
    hiddenSongs: [],
    hiddenArtists: [],
    mixMemory: [],
    skipStats: {},
    onboardingSeen: false,
    updateLastCheckAt: 0,
  };
}

let state: AppState = defaultState();
let view: View = "home";
let openPlaylistId: string | null = null;
let appVersion = "";

// Daftar lagu yang sedang tampil, dirujuk baris lagu lewat data-list/data-i.
const lists: Record<string, Song[]> = {};

// Mix Harian Beranda (0.2.0, cermin Android 0.8.0): stabil sepanjang
// hari, cache persisten di state.dailyMix.
let mixLoading = false;
// Mix jangan dibuat sebelum state tersimpan termuat: render pertama
// (state kosong) akan memicu cold-start dan menimpa/mengotori Mix
// asli pengguna + meninggalkan pesan error basi di hero Beranda.
let stateLoaded = false;
let mixError: StoredError | null = null;
let mixAttemptedFor = ""; // kunci tanggal yang sudah dicoba dibuat sesi ini

// Pencarian
let searchQuery = "";
let searchResults: Song[] = [];
let searchLoading = false;
let searchError: StoredError | null = null;
let searchSeq = 0;

// Unduhan
let downloads: DownloadItem[] = [];
let downloadsLoaded = false;
let downloadsAttempted = false;
const activeDownloads = new Map<string, DownloadProgress>();

// Pembaruan
let pendingUpdate: UpdateInfo | null = null;
let updateBannerDismissed = false;
let updateDownloading = false;
let updateDownloadPercent: number | null = null; // null = belum ada progres
let updateCheckNote: { key: string; params?: Record<string, string> } | null = null;
// Cek otomatis maks 1x/6 jam (cermin Android UpdateManager).
const UPDATE_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000;

// Penyimpanan & data (Pengaturan): dimuat malas saat kartu dibuka.
let storageInfo: StorageInfo | null = null;
let storageLoading = false;
let storageBusy = false;

// Impor playlist (link Spotify/YouTube)
type ImportStatus = "pending" | "searching" | "matched" | "failed" | "duplicate";
interface ImportRow {
  track: ImportTrack;
  status: ImportStatus;
  song: Song | null;
  // Kunci i18n catatan status (bukan teks jadi) supaya ganti
  // bahasa tidak meninggalkan catatan bahasa lama.
  noteKey: string;
}
let importPhase: "idle" | "fetching" | "matching" | "done" = "idle";
let importRows: ImportRow[] = [];
let importName = "";
let importSource = "";
let importTruncated = false;
let importError: StoredError | null = null;
let importCancelled = false;

function normState(raw: unknown): AppState {
  const base = defaultState();
  if (!raw || typeof raw !== "object") return base;
  const o = raw as Record<string, unknown>;

  const playlists: Playlist[] = [];
  if (Array.isArray(o.playlists)) {
    for (const item of o.playlists) {
      if (!item || typeof item !== "object") continue;
      const p = item as Record<string, unknown>;
      playlists.push({
        id: typeof p.id === "string" && p.id ? p.id : uid("pl"),
        name: typeof p.name === "string" && p.name ? p.name : "Playlist",
        liked: p.liked === true,
        songs: normSongs(p.songs),
      });
    }
  }
  // Lagu Disukai selalu ada & di depan, seperti Android.
  const likedIdx = playlists.findIndex((p) => p.liked || p.id === LIKED_ID);
  if (likedIdx >= 0) {
    const [liked] = playlists.splice(likedIdx, 1);
    playlists.unshift({ ...liked, id: LIKED_ID, name: LIKED_NAME, liked: true });
  } else {
    playlists.unshift(base.playlists[0]);
  }

  const history: HistoryEntry[] = [];
  if (Array.isArray(o.history)) {
    for (const item of o.history) {
      if (!item || typeof item !== "object") continue;
      const h = item as Record<string, unknown>;
      const song = normSong(h.song);
      if (!song || history.some((e) => e.song.videoId === song.videoId)) continue;
      const plays = Array.isArray(h.plays)
        ? h.plays.filter((t): t is number => typeof t === "number" && t > 0)
            .sort((a, b) => b - a).slice(0, MAX_PLAYS)
        : [];
      history.push({
        song,
        lastPlayedAt: typeof h.lastPlayedAt === "number" ? h.lastPlayedAt : 0,
        playCount: typeof h.playCount === "number" ? Math.max(1, h.playCount) : 1,
        plays,
      });
      if (history.length >= MAX_HISTORY) break;
    }
  }
  history.sort((a, b) => b.lastPlayedAt - a.lastPlayedAt);

  const s = (o.settings ?? {}) as Record<string, unknown>;
  const fade = typeof s.sleepFadeSeconds === "number" ? s.sleepFadeSeconds : 5;
  let dailyMix: DailyMixCache | null = null;
  const dm = o.dailyMix as Record<string, unknown> | null;
  if (dm && typeof dm === "object" && typeof dm.date === "string" && Array.isArray(dm.entries)) {
    const entries: DailyMixEntry[] = [];
    const seen = new Set<string>();
    for (const item of dm.entries) {
      if (!item || typeof item !== "object") continue;
      const e = item as Record<string, unknown>;
      const song = normSong(e.song);
      if (!song || seen.has(song.videoId)) continue;
      seen.add(song.videoId);
      // Cache lama hanya punya label `reason` teks bahasa saat itu:
      // jangan dipakai lagi (label basi saat ganti bahasa) — entri
      // tanpa reasonKey membuat seluruh cache dianggap tidak ada
      // dan Mix dibuat ulang dengan kunci alasan.
      if (typeof e.reasonKey !== "string" || !e.reasonKey) continue;
      entries.push({
        song,
        reasonKey: e.reasonKey,
        reasonArtist: typeof e.reasonArtist === "string" ? e.reasonArtist : "",
      });
      if (entries.length >= 28) break;
    }
    if (entries.length > 0) {
      dailyMix = {
        date: dm.date,
        generatedAt: typeof dm.generatedAt === "number" ? dm.generatedAt : 0,
        entries,
      };
    }
  }
  const strList = (v: unknown): string[] =>
    Array.isArray(v) ? [...new Set(v.filter((x): x is string => typeof x === "string" && !!x))] : [];
  const mixMemory: MixMemoryEntry[] = [];
  if (Array.isArray(o.mixMemory)) {
    for (const item of o.mixMemory) {
      if (!item || typeof item !== "object") continue;
      const m = item as Record<string, unknown>;
      if (typeof m.date === "string") mixMemory.push({ date: m.date, ids: strList(m.ids) });
    }
  }
  const skipStats: Record<string, SkipStat> = {};
  if (o.skipStats && typeof o.skipStats === "object") {
    for (const [id, v] of Object.entries(o.skipStats as Record<string, unknown>)) {
      if (!v || typeof v !== "object") continue;
      const st = v as Record<string, unknown>;
      if (typeof st.count === "number" && st.count > 0) {
        skipStats[id] = {
          count: Math.floor(st.count),
          lastAt: typeof st.lastAt === "number" ? st.lastAt : 0,
          artist: typeof st.artist === "string" ? st.artist : "",
        };
      }
    }
  }
  return {
    playlists,
    history,
    settings: {
      quality: normQuality(s.quality) ?? "high",
      // null = ikuti kualitas stream; dipertahankan apa adanya
      // (bug lama: persist mengubahnya jadi kualitas tetap).
      downloadQuality: normQuality(s.downloadQuality),
      sleepFadeSeconds: [5, 10, 20].includes(fade) ? fade : 5,
      theme: s.theme === "light" || s.theme === "system" ? s.theme : "dark",
      // Bawaan aktif: hanya false eksplisit yang mematikan.
      closeToTray: s.closeToTray !== false,
      autoUpdateCheck: s.autoUpdateCheck !== false,
      volume:
        typeof s.volume === "number" && Number.isFinite(s.volume)
          ? Math.min(1, Math.max(0, s.volume))
          : 0.9,
    },
    dailyMix,
    hiddenSongs: strList(o.hiddenSongs),
    hiddenArtists: strList(o.hiddenArtists),
    mixMemory: mixMemory.slice(0, 3),
    skipStats,
    onboardingSeen: o.onboardingSeen === true,
    updateLastCheckAt:
      typeof o.updateLastCheckAt === "number" && o.updateLastCheckAt > 0
        ? o.updateLastCheckAt
        : 0,
  };
}

let saveTimer: number | undefined;
function persist(immediate = false): void {
  window.clearTimeout(saveTimer);
  const run = () => {
    // State disimpan apa adanya, termasuk downloadQuality null
    // ("ikuti kualitas putar online"). Bug lama menerjemahkannya jadi
    // kualitas putar online saat simpan, sehingga sesudah restart
    // pilihan "ikuti" berubah jadi kualitas tetap.
    api.saveState(state).catch(() => toast(t("Perubahanmu belum bisa disimpan di perangkat ini. Periksa ruang penyimpanan, lalu coba lagi."), "error"));
  };
  if (immediate) run();
  else saveTimer = window.setTimeout(run, 500);
}

// --- Tema (Tahap C): Gelap / Terang / Ikuti sistem -------------------
// Pilihan persisten di settings.theme (state.json) + cermin
// localStorage supaya tema benar sejak render pertama, sebelum
// state selesai dimuat dari backend. Tema efektif dipasang sebagai
// data-theme di <html>; seluruh warna lewat CSS variables.
const THEME_KEY = "wavelist.theme";
const systemLightQuery = window.matchMedia("(prefers-color-scheme: light)");

function themePrefFromStorage(): ThemePref {
  try {
    const v = window.localStorage.getItem(THEME_KEY);
    return v === "light" || v === "system" ? v : "dark";
  } catch {
    return "dark";
  }
}

function applyTheme(pref: ThemePref): void {
  const effective =
    pref === "system" ? (systemLightQuery.matches ? "light" : "dark") : pref;
  document.documentElement.dataset.theme = effective;
  document
    .querySelector('meta[name="color-scheme"]')
    ?.setAttribute("content", effective);
  try {
    window.localStorage.setItem(THEME_KEY, pref);
  } catch {
    /* localStorage ditolak: settings.theme tetap sumber kebenaran */
  }
}

// Ikuti sistem: tema ikut berubah saat OS berganti terang/gelap.
systemLightQuery.addEventListener("change", () => {
  if (state.settings.theme === "system") applyTheme("system");
});

function likedPlaylist(): Playlist {
  return state.playlists[0];
}
// Nama tampil playlist: "Lagu Disukai" diterjemahkan, nama buatan
// pengguna apa adanya. Nama tersimpan/backup tidak berubah.
function playlistDisplayName(playlist: Playlist): string {
  return playlist.liked ? t(LIKED_NAME) : playlist.name;
}
function isLiked(videoId: string): boolean {
  return likedPlaylist().songs.some((s) => s.videoId === videoId);
}
function toggleLike(song: Song): void {
  const liked = likedPlaylist();
  if (isLiked(song.videoId)) {
    liked.songs = liked.songs.filter((s) => s.videoId !== song.videoId);
    toast(t("Dihapus dari {name}", { name: t(LIKED_NAME) }), "info");
  } else {
    liked.songs = [song, ...liked.songs];
    toast(t("Ditambahkan ke {name}", { name: t(LIKED_NAME) }), "success");
  }
  persist();
  refreshHearts();
  if (isLiked(song.videoId)) {
    $$("[data-like-for]").forEach((btn) => {
      if (btn.getAttribute("data-like-for") === song.videoId) popEl(btn.querySelector("svg"), 1.45);
    });
  }
  if (view === "playlists" && openPlaylistId === LIKED_ID) renderContent();
  if (view === "home") renderContent();
}

// ---------------------------------------------------------------------------
// Toast & modal
// ---------------------------------------------------------------------------

function toast(message: string, kind: "info" | "success" | "error" = "info"): void {
  const root = $("#toast-root");
  if (!root) return;
  const el = document.createElement("div");
  el.className = `toast toast-${kind}`;
  el.innerHTML = `${icon(kind === "error" ? "alert" : kind === "success" ? "check" : "music", 16)}<span>${esc(message)}</span>`;
  root.appendChild(el);
  requestAnimationFrame(() => el.classList.add("show"));
  window.setTimeout(() => {
    el.classList.remove("show");
    window.setTimeout(() => el.remove(), 300);
  }, kind === "error" ? 6000 : 3500);
}

let modalReturnFocus: HTMLElement | null = null;
let onboardingOpen = false;

function openModal(html: string, modalClass = "", labelledBy = ""): void {
  const root = $("#modal-root");
  if (!root) return;
  // Ingat pemicu hanya saat membuka dari keadaan tertutup, supaya
  // modal berantai (mis. tambah playlist -> nama baru) tetap
  // mengembalikan fokus ke tombol asal.
  if (root.classList.contains("hidden")) {
    modalReturnFocus =
      document.activeElement instanceof HTMLElement ? document.activeElement : null;
  }
  root.innerHTML = `<div class="modal-backdrop" data-action="modal-close"><div class="modal ${modalClass}" role="dialog" aria-modal="true"${labelledBy ? ` aria-labelledby="${labelledBy}"` : ""}>${html}</div></div>`;
  root.classList.remove("hidden");
  const input = $<HTMLInputElement>(".modal input");
  if (input) {
    input.focus();
    input.select();
  } else {
    const target =
      $<HTMLElement>(".modal [data-autofocus]") ??
      $<HTMLElement>(".modal button:not(:disabled)");
    target?.focus();
  }
}
function closeModal(): void {
  const root = $("#modal-root");
  if (!root) return;
  const wasOpen = !root.classList.contains("hidden");
  root.classList.add("hidden");
  root.innerHTML = "";
  if (onboardingOpen) {
    onboardingOpen = false;
    markOnboardingSeen();
  }
  if (wasOpen && modalReturnFocus?.isConnected) modalReturnFocus.focus();
  modalReturnFocus = null;
}

// --- Layar sambutan (onboarding) sekali-tampil, Tahap B ---
// Sekali saat pertama buka untuk pengguna baru; pengguna lama
// (riwayat/playlist sudah ada) ditandai diam-diam di init supaya
// tidak diganggu. Bisa dibuka lagi kapan pun dari Bantuan.
// Tanda dilihat disimpan di state (persisten backend) + cadangan
// localStorage (mode pratinjau browser / state gagal dimuat).
const ONBOARDING_KEY = "wavelist.onboarding_seen";

function onboardingSeen(): boolean {
  if (state.onboardingSeen) return true;
  try {
    return window.localStorage.getItem(ONBOARDING_KEY) === "1";
  } catch {
    return false;
  }
}
function markOnboardingSeen(): void {
  try {
    window.localStorage.setItem(ONBOARDING_KEY, "1");
  } catch {
    /* localStorage ditolak: tanda di state tetap berlaku */
  }
  if (!state.onboardingSeen) {
    state.onboardingSeen = true;
    if (isTauri) persist(true);
  }
}

function openOnboarding(): void {
  const points: [string, string, string][] = [
    ["shield", "Tanpa akun, data tetap di komputermu",
      "Playlist, lagu disukai, riwayat, dan pengaturan tersimpan lokal di perangkat ini — tanpa daftar dan tanpa pelacakan."],
    ["download", "Dengar tanpa internet",
      "Unduh lagu favoritmu, lalu putar kapan pun dari menu Unduhan — cocok untuk perjalanan atau kuota terbatas."],
    ["link", "Impor playlist yang sudah kamu punya",
      "Tempel tautan playlist Spotify atau YouTube di Pengaturan, dan WaveList mencocokkan lagunya satu per satu."],
    ["keyboard", "Kontrol dari tray & tombol media",
      "Jeda, lanjut, dan pindah lagu dari ikon tray atau tombol media di keyboard, tanpa membuka jendela WaveList."],
  ];
  onboardingOpen = true;
  openModal(
    `<div class="onboarding-head">
       <img src="/logo.svg" alt="" class="onboarding-logo" />
       <div>
         <h3 id="onboarding-title">${t("Selamat datang di WaveList Desktop")}</h3>
         <p class="muted">${t("Musik tanpa ribet, langsung dari komputermu.")}</p>
       </div>
     </div>
     <div class="onboarding-grid">
       ${points.map(([iconName, title, body]) => `<div class="onboarding-point">
         <span class="onboarding-icon">${icon(iconName, 22)}</span>
         <div><strong>${esc(t(title))}</strong><p class="muted small">${esc(t(body))}</p></div>
       </div>`).join("")}
     </div>
     <p class="muted small onboarding-disclaimer">${t("WaveList adalah aplikasi independen dan tidak resmi. Musik berasal dari layanan pihak ketiga; gunakan untuk keperluan pribadi dan atas risikomu sendiri.")}</p>
     <div class="modal-actions">
       <button class="btn btn-primary" data-action="onboarding-start" data-autofocus>${icon("play", 16)} ${t("Mulai dengar")}</button>
     </div>`,
    "modal-wide",
    "onboarding-title",
  );
}

// Dipanggil sesudah state termuat: tampilkan hanya untuk pengguna
// yang benar-benar baru (belum ada riwayat/lagu disukai/playlist).
function maybeShowOnboarding(): void {
  if (onboardingSeen()) return;
  const isFresh =
    state.history.length === 0 &&
    likedPlaylist().songs.length === 0 &&
    state.playlists.every((pl) => pl.liked || pl.songs.length === 0);
  if (isFresh) openOnboarding();
  else markOnboardingSeen();
}

// Modal nama (buat / ganti nama playlist). onSubmit menerima nama ter-trim.
let modalSubmit: ((value: string) => void) | null = null;
function nameModal(title: string, initial: string, submitLabel: string, onSubmit: (v: string) => void): void {
  modalSubmit = onSubmit;
  openModal(`
    <h3>${esc(title)}</h3>
    <input id="modal-name-input" class="text-input" type="text" value="${esc(initial)}" placeholder="${esc(t("Nama playlist"))}" aria-label="${esc(t("Nama playlist"))}" maxlength="80" />
    <div class="modal-actions">
      <button class="btn btn-ghost" data-action="modal-close">${t("Batal")}</button>
      <button class="btn btn-primary" data-action="modal-submit">${esc(submitLabel)}</button>
    </div>`);
}

let confirmAction: (() => void) | null = null;
function confirmModal(title: string, body: string, confirmLabel: string, onConfirm: () => void): void {
  confirmAction = onConfirm;
  openModal(`
    <h3>${esc(title)}</h3>
    <p class="muted">${esc(body)}</p>
    <div class="modal-actions">
      <button class="btn btn-ghost" data-action="modal-close">${t("Batal")}</button>
      <button class="btn btn-danger" data-action="modal-confirm">${esc(confirmLabel)}</button>
    </div>`);
}

function addToPlaylistModal(song: Song): void {
  const rows = state.playlists
    .map((p) => {
      const has = p.songs.some((s) => s.videoId === song.videoId);
      return `<button class="modal-row" data-action="add-to-playlist" data-playlist="${esc(p.id)}" data-video="${esc(song.videoId)}" ${has ? "disabled" : ""}>
        <span class="modal-row-icon">${icon(p.liked ? "heart" : "playlist", 18)}</span>
        <span class="modal-row-main"><span>${esc(playlistDisplayName(p))}</span><span class="muted small">${esc(t("{n} lagu", { n: p.songs.length }))}${has ? ` · ${esc(t("sudah ada"))}` : ""}</span></span>
        ${has ? icon("check", 16) : ""}
      </button>`;
    })
    .join("");
  openModal(`
    <h3>${t("Tambah ke playlist")}</h3>
    <p class="muted small modal-song">${esc(song.title)} — ${esc(song.artist)}</p>
    <div class="modal-list">${rows}</div>
    <div class="modal-actions">
      <button class="btn btn-ghost" data-action="modal-close">${t("Tutup")}</button>
      <button class="btn btn-primary" data-action="create-playlist-for" data-video="${esc(song.videoId)}">${icon("plus", 16)} ${t("Playlist baru")}</button>
    </div>`);
  // Simpan lagu sasaran untuk aksi modal berikutnya.
  pendingModalSong = song;
}
let pendingModalSong: Song | null = null;

// Sembunyikan lagu/artis dari Mix + radio (umpan balik Mix).
function hideModal(song: Song): void {
  pendingModalSong = song;
  openModal(`
    <h3>${t("Sembunyikan dari Mix & radio")}</h3>
    <p class="muted small modal-song">${esc(song.title)} — ${esc(song.artist)}</p>
    <div class="modal-list">
      <button class="modal-row" data-action="hide-song">
        <span class="modal-row-icon">${icon("eyeOff", 18)}</span>
        <span class="modal-row-main"><span>${esc(t("Sembunyikan lagu ini"))}</span>
        <span class="muted small">${esc(t("Tidak muncul lagi di Mix Harian dan radio terkait."))}</span></span>
      </button>
      <button class="modal-row" data-action="hide-artist">
        <span class="modal-row-icon">${icon("eyeOff", 18)}</span>
        <span class="modal-row-main"><span>${esc(t("Sembunyikan artis {artist}", { artist: song.artist.split(",")[0].trim() }))}</span>
        <span class="muted small">${esc(t("Semua lagu artis ini tidak muncul di Mix dan radio."))}</span></span>
      </button>
    </div>
    <div class="modal-actions">
      <button class="btn btn-ghost" data-action="modal-close">${t("Batal")}</button>
    </div>`);
}

function applyHide(song: Song, artist: boolean): void {
  if (artist) {
    const key = mixArtistKey(song.artist, song.videoId);
    if (!state.hiddenArtists.includes(key)) state.hiddenArtists.push(key);
    toast(t("Artis {artist} disembunyikan dari Mix & radio. Batalkan di Pengaturan.", { artist: song.artist.split(",")[0].trim() }), "success");
  } else {
    if (!state.hiddenSongs.includes(song.videoId)) state.hiddenSongs.push(song.videoId);
    toast(t("“{title}” disembunyikan dari Mix & radio. Batalkan di Pengaturan.", { title: song.title }), "success");
  }
  // Keluarkan dari Mix yang sedang tampil + antrean radio ekor
  // (lagu yang sedang bunyi tidak diganggu).
  if (state.dailyMix) {
    state.dailyMix.entries = state.dailyMix.entries.filter((e) => !isHiddenSong(e.song));
  }
  const cur = currentSong()?.videoId;
  queue = queue.filter((q, i) => i <= queueIndex || q.videoId === cur || !isHiddenSong(q));
  persist(true);
  renderAll();
}

// ---------------------------------------------------------------------------
// Player & antrean
// ---------------------------------------------------------------------------

const audio = new Audio();
audio.preload = "auto";

let queue: Song[] = [];
let queueIndex = -1;
let queueLabel = "";
let queueLabelIsKey = false; // label daftar (kunci i18n) vs nama playlist pengguna
let radioTail = false;
let radioSeedId = ""; // seed konteks awal radio (bukan ekor antrean)
let radioFailures = 0;
let radioRetryTimer: number | undefined;
let radioToastShown = false;
let shuffle = false;
let shuffleBag: string[] = []; // sisa kantong shuffle (videoId), dari core
let repeat: RepeatMode = "off";
let isPlaying = false;
let isLoadingTrack = false;
let playHistoryStack: number[] = []; // indeks sebelumnya, untuk tombol prev saat shuffle
let loadToken = 0; // membatalkan resolusi URL lagu yang sudah diganti
let historyRecordedFor = -1; // loadToken yang riwayatnya sudah dicatat
// Ambang riwayat (0.3.0): dicatat sesudah didengar >= 30 dtk atau
// >= 50% durasi; meninggalkan lagu < 10 dtk = skip cepat.
let listenedSeconds = 0;
let lastTimePos = 0;
let trackStartedPlaying = false;
let retriedFor = -1; // loadToken yang sudah dicoba ulang sekali
let consecutiveFailures = 0;
let failedToken = -1; // loadToken yang kegagalannya sudah ditangani
let errorHandlingToken = -1; // loadToken yang error-nya sedang ditangani
let refilling = false;
let queueOpen = false;
let volume = 0.9;
// Sleep timer (0.2.0): hitung mundur + fade volume pilihan 5/10/20 dtk.
let sleepEndsAt: number | null = null; // epoch ms; null = mati
let sleepAtSongEnd = false;
let sleepTick: number | undefined;
let sleepFading = false;
let muted = false;
audio.volume = volume;

// Volume satu pintu (slider bilah, layar penuh, panah keyboard):
// terapkan ke audio, ingat di pengaturan, sinkronkan semua slider.
function setVolume(next: number, save = true): void {
  volume = Math.min(1, Math.max(0, next));
  if (volume > 0) muted = false;
  sleepFading = false;
  audio.volume = volume;
  audio.muted = muted || volume === 0;
  if (save) {
    state.settings.volume = volume;
    persist();
  }
  for (const id of ["#volume", "#np-volume"]) {
    const slider = $<HTMLInputElement>(id);
    if (slider && document.activeElement !== slider) slider.value = String(Math.round(volume * 100));
    slider?.style.setProperty("--fill", `${Math.round(volume * 100)}%`);
  }
  updatePlayerBar();
}

function currentSong(): Song | null {
  return queueIndex >= 0 && queueIndex < queue.length ? queue[queueIndex] : null;
}

async function playContext(
  songs: Song[], startIndex: number, label: string, radio: boolean, labelIsKey = false,
  searchContext = false,
): Promise<void> {
  if (songs.length === 0) return;
  finalizeSkip();
  // Konteks pencarian saja: sisa antrean sesudah lagu terpilih
  // dibersihkan core dari judul sama dengan terpilih + duplikat
  // judul. Playlist buatan pengguna tidak diubah isinya. Gagal
  // invoke (backend lama) = antrean hasil cari apa adanya.
  if (searchContext) {
    try {
      songs = await api.searchQueueContext(
        songs, Math.min(Math.max(startIndex, 0), songs.length - 1),
      );
    } catch { /* antrean apa adanya */ }
    if (songs.length === 0) return;
  }
  queue = [...songs];
  queueLabel = label;
  queueLabelIsKey = labelIsKey;
  radioTail = radio;
  const start = Math.min(Math.max(startIndex, 0), songs.length - 1);
  radioSeedId = songs[start]?.videoId ?? "";
  radioFailures = 0;
  radioToastShown = false;
  window.clearTimeout(radioRetryTimer);
  shuffleBag = [];
  playHistoryStack = [];
  consecutiveFailures = 0;
  void playAt(start);
  if (shuffle) void refillShuffleBag();
}

// Kantong shuffle dari core: tiap lagu sekali sebelum diisi ulang,
// lagu yang sedang bunyi tidak ikut. Gagal (backend lama) = kantong
// kosong dan nextTrack jatuh ke urutan biasa, bukan acak naif.
async function refillShuffleBag(): Promise<void> {
  if (queue.length <= 1) { shuffleBag = []; return; }
  try {
    const bag = await api.shuffleBag(queue, currentSong()?.videoId ?? "", Date.now() % 2_147_483_647);
    const inQueue = new Set(queue.map((q) => q.videoId));
    shuffleBag = bag.map((b) => b.videoId).filter((id) => inQueue.has(id));
  } catch {
    shuffleBag = [];
  }
}

async function playAt(index: number): Promise<void> {
  if (index < 0 || index >= queue.length) return;
  if (index !== queueIndex) finalizeSkip();
  queueIndex = index;
  listenedSeconds = 0;
  lastTimePos = 0;
  trackStartedPlaying = false;
  const song = queue[index];
  const token = ++loadToken;
  isLoadingTrack = true;
  updatePlayerBar();
  renderQueue();
  refreshPlayingRows();
  updateLyricsHeader();
  try {
    let url: string | null = null;
    try {
      url = await api.downloadedUrl(song.videoId);
    } catch {
      url = null; // gagal cek unduhan bukan alasan berhenti; lanjut streaming
    }
    if (token !== loadToken) return;
    if (!url) url = await api.streamUrl(song.videoId, state.settings.quality);
    if (token !== loadToken) return;
    audio.src = url;
    await audio.play();
  } catch (e) {
    if (token !== loadToken) return;
    if (e instanceof DOMException && e.name === "AbortError") {
      isLoadingTrack = false;
      updatePlayerBar();
      return;
    }
    failedToken = token;
    isLoadingTrack = false;
    isPlaying = false;
    updatePlayerBar();
    toast(t("“{title}” belum bisa diputar. Periksa koneksi internetmu, lalu coba lagi.", { title: song.title }), "error");
    advanceAfterFailure();
  }
}

// Error di tengah jalan: coba resolusi ulang stream_url sekali, lalu jujur
// tampilkan pesan dan lanjut ke lagu berikutnya (berhenti bila gagal beruntun).
async function retryCurrentOnce(): Promise<boolean> {
  const song = currentSong();
  if (!song || retriedFor === loadToken) return false;
  retriedFor = loadToken;
  const token = loadToken;
  try {
    const url = await api.streamUrl(song.videoId, state.settings.quality);
    if (token !== loadToken) return true;
    const pos = audio.currentTime;
    audio.src = url;
    audio.currentTime = Number.isFinite(pos) ? pos : 0;
    await audio.play();
    return true;
  } catch {
    return false;
  }
}

function advanceAfterFailure(): void {
  consecutiveFailures += 1;
  if (consecutiveFailures >= 3) {
    toast(t("Beberapa lagu gagal diputar beruntun — pemutaran dihentikan."), "error");
    isPlaying = false;
    updatePlayerBar();
    return;
  }
  if (hasNext()) void nextTrack(true);
  else updatePlayerBar();
}

function hasNext(): boolean {
  return queue.length > 0 && (shuffle ? queue.length > 1 : queueIndex < queue.length - 1 || repeat === "all");
}

async function nextTrack(auto = false): Promise<void> {
  if (queue.length === 0) return;
  if (auto && repeat === "one") {
    // Putaran baru lagu yang sama: penghitung dengar mulai lagi,
    // riwayat dicatat lagi sesudah ambang tercapai lagi.
    listenedSeconds = 0;
    lastTimePos = 0;
    trackStartedPlaying = false;
    historyRecordedFor = -1;
    audio.currentTime = 0;
    await audio.play().catch(() => undefined);
    return;
  }
  playHistoryStack.push(queueIndex);
  if (shuffle && queue.length > 1) {
    // Shuffle bag core: ambil dari kantong sampai habis, baru isi
    // ulang (repeat semua / radio) — lagu baru diputar tidak
    // langsung muncul lagi seperti acak naif lama.
    while (shuffleBag.length > 0) {
      const id = shuffleBag.shift() as string;
      const idx = queue.findIndex((q) => q.videoId === id);
      if (idx >= 0 && idx !== queueIndex) {
        await playAt(idx);
        void maybeRefillRadio();
        return;
      }
    }
    if (repeat === "all" || radioTail) {
      await refillShuffleBag();
      const id = shuffleBag.shift();
      const idx = id ? queue.findIndex((q) => q.videoId === id) : -1;
      if (idx >= 0) {
        await playAt(idx);
        void maybeRefillRadio();
        return;
      }
    }
    if (!auto) toast(t("Semua lagu sudah diputar sekali dalam mode acak."), "info");
    playHistoryStack.pop();
    isPlaying = false;
    updatePlayerBar();
    return;
  }
  if (queueIndex >= queue.length - 1 && radioTail && repeat !== "all") {
    await maybeRefillRadio();
  }
  if (queueIndex < queue.length - 1) {
    await playAt(queueIndex + 1);
  } else if (repeat === "all") {
    await playAt(0);
  } else if (!auto) {
    toast(t("Sudah lagu terakhir di antrean."), "info");
    playHistoryStack.pop();
  } else {
    isPlaying = false;
    updatePlayerBar();
  }
  void maybeRefillRadio();
}

async function prevTrack(): Promise<void> {
  if (queue.length === 0) return;
  // Sudah jalan >3 detik: ulangi dari awal (perilaku pemutar umumnya).
  if (audio.currentTime > 3) {
    audio.currentTime = 0;
    return;
  }
  const prev = playHistoryStack.pop();
  if (prev !== undefined && prev !== queueIndex) {
    await playAt(prev);
  } else if (queueIndex > 0) {
    await playAt(queueIndex - 1);
  } else {
    audio.currentTime = 0;
  }
}

function togglePlay(): void {
  if (!currentSong()) {
    // Belum ada antrean: putar lagu terakhir dari riwayat bila ada.
    const last = state.history[0]?.song;
    if (last) playContext([last], 0, "Terakhir diputar", true, true);
    else toast(t("Pilih lagu dulu untuk diputar."), "info");
    return;
  }
  if (audio.paused) {
    void audio.play().catch(() => toast(t("Lagu ini belum bisa diputar. Periksa koneksi internetmu, lalu coba lagi."), "error"));
  } else {
    audio.pause();
  }
}

function stopPlayback(silent = false): void {
  finalizeSkip();
  loadToken += 1;
  audio.pause();
  audio.removeAttribute("src");
  audio.load();
  queue = [];
  queueIndex = -1;
  queueLabel = "";
  queueLabelIsKey = false;
  radioTail = false;
  radioSeedId = "";
  shuffleBag = [];
  window.clearTimeout(radioRetryTimer);
  playHistoryStack = [];
  isPlaying = false;
  isLoadingTrack = false;
  updatePlayerBar();
  renderQueue();
  refreshPlayingRows();
  closeLyrics();
  cancelSleepTimer(true);
  if (!silent) toast(t("Pemutaran dihentikan, antrean dikosongkan."), "info");
}

// Ekor radio (0.3.0): seed ditambatkan ke konteks awal (bukan
// ekor antrean yang bikin genre melantur), hasil related dikurasi
// core (dedup versi, batas/spacing artis, durasi, hidden), dan
// kegagalan TIDAK mati senyap: dicoba lagi dengan jeda, seed
// digeser ke lagu antrean lain bila related-nya habis dikenal,
// dan pengguna diberi tahu sekali bila radio benar-benar berhenti.
async function maybeRefillRadio(): Promise<void> {
  if (!radioTail || refilling) return;
  const remaining = queue.length - 1 - queueIndex;
  if (remaining > 3 && radioFailures === 0) return;
  if (remaining > 3) return;
  refilling = true;
  try {
    const known = new Set(queue.map((q) => q.videoId));
    // Kandidat seed: konteks awal dulu, lalu lagu-lagu antrean
    // terakhir — supaya satu seed yang related-nya habis tidak
    // mengunci radio selamanya (bug mati senyap lama).
    const seedCandidates = [
      radioSeedId,
      currentSong()?.videoId ?? "",
      ...queue.slice(-5).map((q) => q.videoId).reverse(),
    ].filter((id, i, arr) => id && arr.indexOf(id) === i);
    let added = 0;
    for (const seedId of seedCandidates) {
      try {
        const related = await api.relatedSongs(seedId);
        const curated = await api.curateSongs(
          related, [...known], [...queue],
          state.hiddenSongs, state.hiddenArtists, 20,
        );
        const fresh = curated.filter((song) => !known.has(song.videoId));
        if (fresh.length > 0) {
          queue = [...queue, ...fresh];
          for (const song of fresh) known.add(song.videoId);
          added += fresh.length;
          // Batch cukup: berhenti. Batch tipis (kandidat
          // judul-berbeda habis): ambil kandidat seed berikutnya
          // sekarang, jangan menunggu antrean kosong.
          if (added >= 5) break;
        }
      } catch {
        // seed ini gagal; coba seed berikutnya
      }
    }
    if (added > 0) {
      radioFailures = 0;
      radioToastShown = false;
      renderQueue();
      if (shuffle) {
        // Tempel lagu radio baru ke kantong (diacak core), jangan
        // reset kantong: lagu yang sudah diputar tidak muncul lagi.
        const fresh = queue.slice(queue.length - added);
        void api.shuffleBag(fresh, "", Date.now() % 2_147_483_647)
          .then((bag) => { shuffleBag.push(...bag.map((b) => b.videoId)); })
          .catch(() => undefined);
      }
      return;
    }
    // Gagal / semua sudah dikenal: jadwalkan coba lagi (jeda
    // membesar), jangan tandai seed terkunci.
    radioFailures += 1;
    if (radioFailures <= 3) {
      window.clearTimeout(radioRetryTimer);
      radioRetryTimer = window.setTimeout(() => void maybeRefillRadio(), radioFailures * 15_000);
    } else if (!radioToastShown) {
      radioToastShown = true;
      toast(
        t("Lagu terkait berikutnya belum bisa dimuat, jadi radio berhenti. Periksa koneksi internetmu, lalu putar lagu lain untuk mulai lagi."),
        "error",
      );
    }
  } finally {
    refilling = false;
  }
}

// Catat riwayat hanya sesudah ambang dengar tercapai.
function maybeRecordHistory(): void {
  const song = currentSong();
  if (!song || historyRecordedFor === loadToken) return;
  const dur = Number.isFinite(audio.duration) && audio.duration > 0
    ? audio.duration
    : song.durationSeconds;
  if (listenedSeconds >= 30 || (dur > 0 && listenedSeconds >= dur / 2)) {
    historyRecordedFor = loadToken;
    recordHistory(song);
  }
}

// Meninggalkan lagu yang baru bunyi < 10 dtk tanpa tercatat =
// skip cepat: sinyal negatif persisten untuk bobot Mix.
function finalizeSkip(): void {
  const song = currentSong();
  if (!song || !trackStartedPlaying) return;
  if (historyRecordedFor === loadToken || listenedSeconds >= 10) return;
  const prev = state.skipStats[song.videoId];
  state.skipStats[song.videoId] = {
    count: (prev?.count ?? 0) + 1,
    lastAt: Date.now(),
    artist: song.artist,
  };
  persist();
}

function recordHistory(song: Song): void {
  const now = Date.now();
  const existing = state.history.find((e) => e.song.videoId === song.videoId);
  if (existing) {
    existing.song = song;
    existing.lastPlayedAt = now;
    existing.playCount += 1;
    existing.plays = [now, ...existing.plays].slice(0, MAX_PLAYS);
  } else {
    state.history.unshift({ song, lastPlayedAt: now, playCount: 1, plays: [now] });
  }
  state.history.sort((a, b) => b.lastPlayedAt - a.lastPlayedAt);
  state.history = state.history.slice(0, MAX_HISTORY);
  persist();
  if (view === "home") renderContent();
}

function setupAudioEvents(): void {
  audio.addEventListener("playing", () => {
    isPlaying = true;
    isLoadingTrack = false;
    consecutiveFailures = 0;
    trackStartedPlaying = true;
    lastTimePos = audio.currentTime || 0;
    updatePlayerBar();
    refreshPlayingRows();
    void maybeRefillRadio();
  });
  audio.addEventListener("pause", () => {
    isPlaying = false;
    updatePlayerBar();
    refreshPlayingRows();
  });
  audio.addEventListener("waiting", () => {
    isLoadingTrack = true;
    updatePlayerBar();
  });
  audio.addEventListener("canplay", () => {
    isLoadingTrack = false;
    updatePlayerBar();
  });
  audio.addEventListener("ended", () => {
    // Lagu selesai alami: ambang hampir pasti tercapai; pastikan
    // tercatat walau timeupdate terakhir terlewat.
    listenedSeconds = Math.max(listenedSeconds, audio.duration || listenedSeconds);
    maybeRecordHistory();
    if (sleepAtSongEnd) { finishSleep(); return; }
    void nextTrack(true);
  });
  audio.addEventListener("error", () => {
    if (!audio.src || queueIndex < 0) return;
    if (failedToken === loadToken || errorHandlingToken === loadToken) return;
    errorHandlingToken = loadToken;
    isLoadingTrack = false;
    void (async () => {
      if (await retryCurrentOnce()) {
        errorHandlingToken = -1; // error berikutnya di lagu ini tetap ditangani
        return;
      }
      failedToken = loadToken;
      const song = currentSong();
      isPlaying = false;
      updatePlayerBar();
      toast(
        `${t("Gagal memutar “{title}”", { title: song?.title ?? t("lagu") })}${audio.error ? ` (${audio.error.message || t("error audio")})` : ""}.`,
        "error",
      );
      advanceAfterFailure();
    })();
  });
  audio.addEventListener("timeupdate", () => {
    // Akumulasi waktu dengar nyata (delta kecil saat bunyi;
    // lompatan seek tidak dihitung).
    const pos = audio.currentTime || 0;
    const delta = pos - lastTimePos;
    if (!audio.paused && delta > 0 && delta <= 2) {
      listenedSeconds += delta;
      maybeRecordHistory();
    }
    lastTimePos = pos;
    // Mode hemat: saat jendela tersembunyi/minimize, lewati update UI
    // (progress bar + sorotan lirik) — pemutaran & event ended tetap
    // jalan, jadi radio/antrean lanjut normal di latar.
    if (document.hidden) return;
    updateProgress();
    updateLyricsActive();
  });
  audio.addEventListener("durationchange", () => updateProgress());
  audio.addEventListener("loadedmetadata", () => updateProgress());
}

function setupMediaSession(): void {
  if (!("mediaSession" in navigator)) return;
  const ms = navigator.mediaSession;
  ms.setActionHandler("play", () => togglePlay());
  ms.setActionHandler("pause", () => audio.pause());
  ms.setActionHandler("nexttrack", () => void nextTrack());
  ms.setActionHandler("previoustrack", () => void prevTrack());
  ms.setActionHandler("stop", () => stopPlayback());
  ms.setActionHandler("seekto", (details) => {
    if (typeof details.seekTime === "number") audio.currentTime = details.seekTime;
  });
}

function updateMediaSession(song: Song | null): void {
  if (!("mediaSession" in navigator)) return;
  navigator.mediaSession.metadata = song
    ? new MediaMetadata({
        title: song.title,
        artist: song.artist,
        album: song.album ?? "WaveList",
        artwork: song.thumbnailUrl ? [{ src: song.thumbnailUrl }] : [{ src: "/logo.svg" }],
      })
    : null;
  navigator.mediaSession.playbackState = song ? (isPlaying ? "playing" : "paused") : "none";
}


// --- Sleep timer + fade (cermin Android 0.8.0) ---

function sleepRemainingMs(): number | null {
  return sleepEndsAt === null ? null : Math.max(0, sleepEndsAt - Date.now());
}

function fmtCountdown(ms: number): string {
  const total = Math.ceil(ms / 1000);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const sec = total % 60;
  const pad = (n: number) => String(n).padStart(2, "0");
  return h > 0 ? `${h}:${pad(m)}:${pad(sec)}` : `${m}:${pad(sec)}`;
}

function updateSleepUi(): void {
  const chip = $("#sleep-chip");
  const btn = $("#btn-sleep");
  const remaining = sleepRemainingMs();
  const active = remaining !== null || sleepAtSongEnd;
  btn?.classList.toggle("on", active);
  if (chip) {
    chip.classList.toggle("hidden", !active);
    chip.textContent = sleepAtSongEnd
      ? t("tidur di akhir lagu")
      : remaining !== null ? t("tidur {time}", { time: fmtCountdown(remaining) }) : "";
  }
}

function cancelSleepTimer(silent = false): void {
  sleepEndsAt = null;
  sleepAtSongEnd = false;
  sleepFading = false;
  window.clearInterval(sleepTick);
  sleepTick = undefined;
  audio.volume = muted ? 0 : volume; // pulihkan volume sesudah fade
  updateSleepUi();
  if (!silent) toast(t("Timer tidur dibatalkan."), "info");
}

function finishSleep(): void {
  const fadeMs = state.settings.sleepFadeSeconds * 1000;
  sleepEndsAt = null;
  sleepAtSongEnd = false;
  window.clearInterval(sleepTick);
  sleepTick = undefined;
  updateSleepUi();
  if (audio.paused || fadeMs <= 0) {
    audio.pause();
    audio.volume = muted ? 0 : volume;
    toast(t("Timer tidur selesai — musik dijeda. Selamat istirahat."), "info");
    return;
  }
  // Fade halus turun lalu jeda; volume dipulihkan untuk putar berikutnya.
  sleepFading = true;
  const startVol = audio.volume;
  const started = Date.now();
  const step = window.setInterval(() => {
    const frac = (Date.now() - started) / fadeMs;
    if (!sleepFading || frac >= 1) {
      window.clearInterval(step);
      if (sleepFading) {
        audio.pause();
        toast(t("Timer tidur selesai — musik dijeda. Selamat istirahat."), "info");
      }
      sleepFading = false;
      audio.volume = muted ? 0 : volume;
      return;
    }
    // Kurva ease-out supaya akhir fade terasa lembut.
    audio.volume = startVol * (1 - frac) * (1 - frac * 0.4);
  }, 100);
}

function startSleepTimer(minutes: number | "song-end"): void {
  cancelSleepTimer(true);
  if (minutes === "song-end") {
    if (!currentSong()) { toast(t("Putar lagu dulu untuk timer tidur akhir lagu."), "info"); return; }
    sleepAtSongEnd = true;
    toast(t("Musik akan dijeda di akhir lagu ini."), "success");
  } else {
    sleepEndsAt = Date.now() + minutes * 60_000;
    sleepTick = window.setInterval(() => {
      const remaining = sleepRemainingMs();
      updateSleepUi();
      if (remaining !== null && remaining <= 0) finishSleep();
    }, 500);
    toast(t("Timer tidur {n} menit — volume memudar {s} detik di akhir.", { n: minutes, s: state.settings.sleepFadeSeconds }), "success");
  }
  updateSleepUi();
}

function sleepTimerModal(): void {
  const remaining = sleepRemainingMs();
  const active = remaining !== null || sleepAtSongEnd;
  const opts = [5, 10, 15, 30, 45, 60]
    .map((m) => `<button class="btn btn-soft sleep-opt" data-action="sleep-set" data-minutes="${m}">${esc(t("{n} menit", { n: m }))}</button>`)
    .join("");
  openModal(`
    <h3>${icon("moon", 20)} ${t("Timer tidur")}</h3>
    <p class="muted">${esc(active
      ? sleepAtSongEnd ? t("Aktif: dijeda di akhir lagu ini.") : t("Aktif: sisa {time}.", { time: fmtCountdown(remaining ?? 0) })
      : t("Musik dijeda otomatis, volume memudar {s} detik di akhir.", { s: state.settings.sleepFadeSeconds }))}</p>
    <div class="sleep-grid">${opts}
      <button class="btn btn-soft sleep-opt" data-action="sleep-set" data-minutes="song-end">${t("Akhir lagu ini")}</button>
    </div>
    <div class="modal-actions">
      ${active ? `<button class="btn btn-soft danger" data-action="sleep-cancel">${t("Batalkan timer")}</button>` : ""}
      <button class="btn btn-ghost" data-action="modal-close">${t("Tutup")}</button>
    </div>`);
}


// --- Animasi mulus ala Apple (0.2.0): CSS + WAAPI vanilla, hanya
// transform/opacity, hormati prefers-reduced-motion & mode hemat. ---

const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)");
function motionOk(): boolean {
  return !reducedMotion.matches && !document.hidden;
}
let pendingViewAnim: "forward" | "back" | "fade" | null = null;
const VIEW_ORDER: View[] = ["home", "search", "playlists", "downloads", "stats", "help", "settings"];

function popEl(el: Element | null, scale = 1.35): void {
  if (!el || !motionOk()) return;
  el.animate(
    [{ transform: "scale(0.6)" }, { transform: `scale(${scale})`, offset: 0.55 }, { transform: "scale(1)" }],
    { duration: 380, easing: "cubic-bezier(0.34, 1.56, 0.64, 1)" },
  );
}

// FLIP shared-element: kloning artwork dari rect asal meluncur ke elemen
// tujuan (mini-player <-> overlay lirik), lalu elemen asli tampil.
function flipArtwork(fromRect: DOMRect | null, src: string | null, toEl: Element | null): void {
  if (!fromRect || !src || !toEl || !motionOk()) return;
  const toRect = toEl.getBoundingClientRect();
  if (toRect.width === 0) return;
  const clone = document.createElement("img");
  clone.src = src;
  clone.className = "flip-clone";
  clone.style.left = `${fromRect.left}px`;
  clone.style.top = `${fromRect.top}px`;
  clone.style.width = `${fromRect.width}px`;
  clone.style.height = `${fromRect.height}px`;
  document.body.appendChild(clone);
  (toEl as HTMLElement).style.opacity = "0";
  const dx = toRect.left - fromRect.left;
  const dy = toRect.top - fromRect.top;
  const sx = toRect.width / fromRect.width;
  const sy = toRect.height / fromRect.height;
  const anim = clone.animate(
    [
      { transform: "translate(0,0) scale(1,1)", borderRadius: "10px" },
      { transform: `translate(${dx}px,${dy}px) scale(${sx},${sy})`, borderRadius: "11px" },
    ],
    { duration: 460, easing: "cubic-bezier(0.32, 0.72, 0.24, 1)" },
  );
  anim.onfinish = () => {
    clone.remove();
    (toEl as HTMLElement).style.opacity = "";
  };
}

// Warna dominan artwork (canvas kecil) untuk gradasi player bar.
let artColorFor: string | null = null;
async function applyArtworkColor(song: Song | null): Promise<void> {
  const bar = $("#player-bar");
  if (!bar) return;
  if (!song?.thumbnailUrl) {
    bar.style.removeProperty("--art-glow");
    artColorFor = null;
    return;
  }
  if (artColorFor === song.videoId) return;
  artColorFor = song.videoId;
  const img = await loadImage(song.thumbnailUrl, 2000);
  if (!img || artColorFor !== song.videoId) return;
  try {
    const c = document.createElement("canvas");
    c.width = 24; c.height = 24;
    const cx = c.getContext("2d", { willReadFrequently: true })!;
    cx.drawImage(img, 0, 0, 24, 24);
    const px = cx.getImageData(0, 0, 24, 24).data;
    let r = 0, g = 0, b = 0, w = 0;
    for (let i = 0; i < px.length; i += 4) {
      const sat = Math.max(px[i], px[i + 1], px[i + 2]) - Math.min(px[i], px[i + 1], px[i + 2]);
      const weight = 1 + sat / 40; // utamakan piksel berwarna
      r += px[i] * weight; g += px[i + 1] * weight; b += px[i + 2] * weight; w += weight;
    }
    bar.style.setProperty("--art-glow", `rgba(${Math.round(r / w)},${Math.round(g / w)},${Math.round(b / w)},0.34)`);
  } catch {
    /* CORS/gagal: gradasi brand tetap dipakai */
  }
}

// ---------------------------------------------------------------------------
// Komponen render
// ---------------------------------------------------------------------------

const NAV: { view: View; label: string; icon: string }[] = [
  { view: "home", label: "Beranda", icon: "home" },
  { view: "search", label: "Cari", icon: "search" },
  { view: "playlists", label: "Playlist", icon: "playlist" },
  { view: "downloads", label: "Unduhan", icon: "download" },
  { view: "stats", label: "Statistik", icon: "chart" },
  { view: "help", label: "Bantuan", icon: "help" },
  { view: "settings", label: "Pengaturan", icon: "gear" },
];

function renderNav(): void {
  const nav = $("#main-nav");
  if (!nav) return;
  nav.innerHTML = NAV.map(
    (n) => `<button class="nav-item ${view === n.view ? "active" : ""}" data-action="nav" data-view="${n.view}"${view === n.view ? ' aria-current="page"' : ""}>
      ${icon(n.icon, 20)}<span>${esc(t(n.label))}</span>
      ${n.view === "downloads" && activeDownloads.size > 0 ? `<span class="nav-badge">${activeDownloads.size}</span>` : ""}
    </button>`,
  ).join("");
  const foot = $("#sidebar-foot");
  if (foot) {
    foot.innerHTML = `<div class="muted small">${esc(t("{n} lagu di riwayat · {m} disukai", { n: state.history.length, m: likedPlaylist().songs.length }))}</div>
      ${appVersion ? `<div class="muted small">WaveList v${esc(appVersion)}</div>` : ""}`;
  }
}

function thumb(song: Song, cls: string): string {
  return song.thumbnailUrl
    ? `<img class="${cls}" src="${esc(song.thumbnailUrl)}" alt="" width="120" height="120" loading="lazy" decoding="async" data-thumb-fallback="1" />`
    : `<div class="${cls} thumb-fallback">${icon("music", 22)}</div>`;
}

// Sampul HD (0.5.1): inti mengecilkan thumbnail ke 226px demi
// kuota daftar lagu; permukaan besar (pemutar penuh, hero)
// meminta ukuran asli lebih besar dari pola resize URL yang sama
// (=w800-h800 / =s800 terbukti valid, byte membesar nyata).
// i.ytimg naik ke maxresdefault. Gagal -> fallback URL asli.
function artUrl(url: string | null, size: number): string | null {
  if (!url) return null;
  let out = url
    .replace(/=w\d+-h\d+/, `=w${size}-h${size}`)
    .replace(/=s\d+(?=[-?]|$)/, `=s${size}`);
  if (out === url && /i\.ytimg\.com/.test(url)) {
    out = url.replace(/\/(hqdefault|mqdefault|sddefault)\.jpg/, "/maxresdefault.jpg");
  }
  return out;
}

interface RowOpts {
  list: string;
  index: number;
  removableFrom?: string; // id playlist, tampilkan tombol hapus lagu
  downloaded?: boolean;
  deleteDownload?: boolean; // tampilkan tombol hapus file unduhan
  extraBadge?: string;
}

// Baris lagu standar: putar, hati, tambah playlist, unduh (+ hapus opsional).
function songRow(song: Song, opts: RowOpts): string {
  const liked = isLiked(song.videoId);
  const isCurrent = currentSong()?.videoId === song.videoId;
  const dl = activeDownloads.get(song.videoId);
  const alreadyDownloaded = opts.downloaded || downloads.some((d) => d.song.videoId === song.videoId);
  return `<div class="song-row ${isCurrent ? "current" : ""}" data-row-for="${esc(song.videoId)}">
    <button class="row-play" data-action="play-song" data-list="${opts.list}" data-i="${opts.index}" title="${esc(t("Putar {title}", { title: song.title }))}" aria-label="${esc(t("Putar {title}", { title: song.title }))}">
      ${thumb(song, "row-thumb")}
      <span class="row-play-overlay">${icon(isCurrent && isPlaying ? "pause" : "play", 18)}</span>
    </button>
    <div class="row-main" data-action="play-song" data-list="${opts.list}" data-i="${opts.index}">
      <div class="row-title">${esc(song.title)}${opts.extraBadge ? ` <span class="badge">${esc(opts.extraBadge)}</span>` : ""}</div>
      <div class="row-sub muted">${esc(song.artist)}${song.album ? ` · ${esc(song.album)}` : ""}</div>
      ${dl ? `<div class="row-progress"><div class="progress-track"><div class="progress-fill" data-dl-fill="${esc(song.videoId)}" style="width:${Math.min(100, Math.max(0, dl.percent))}%"></div></div><span class="small muted" data-dl-label="${esc(song.videoId)}">${esc(downloadStatusLabel(dl))}</span></div>` : ""}
    </div>
    <div class="row-dur muted">${fmtDur(song.durationSeconds)}</div>
    <div class="row-actions">
      <button class="icon-btn ${liked ? "liked" : ""}" data-action="like" data-video="${esc(song.videoId)}" data-like-for="${esc(song.videoId)}" aria-pressed="${liked}" title="${esc(t(liked ? "Hapus dari {name}" : "Tambah ke {name}", { name: t(LIKED_NAME) }))}" aria-label="${esc(t(liked ? "Hapus dari {name}" : "Tambah ke {name}", { name: t(LIKED_NAME) }))}">${icon(liked ? "heartFill" : "heart", 18)}</button>
      <button class="icon-btn" data-action="add-to-playlist-open" data-list="${opts.list}" data-i="${opts.index}" title="${esc(t("Tambah ke playlist"))}" aria-label="${esc(t("Tambah ke playlist"))}">${icon("plus", 18)}</button>
      ${
        opts.removableFrom
          ? `<button class="icon-btn" data-action="remove-from-playlist" data-playlist="${esc(opts.removableFrom)}" data-video="${esc(song.videoId)}" title="${esc(t("Hapus dari playlist"))}" aria-label="${esc(t("Hapus dari playlist"))}">${icon("trash", 18)}</button>`
          : `<button class="icon-btn ${alreadyDownloaded ? "done" : ""}" data-action="download-song" data-list="${opts.list}" data-i="${opts.index}" title="${esc(t(alreadyDownloaded ? "Sudah terunduh" : "Unduh untuk offline"))}" aria-label="${esc(t(alreadyDownloaded ? "Sudah terunduh" : "Unduh untuk offline"))}" ${alreadyDownloaded || dl ? "disabled" : ""}>${icon(alreadyDownloaded ? "check" : "download", 18)}</button>`
      }
      ${opts.deleteDownload ? `<button class="icon-btn" data-action="delete-download" data-video="${esc(song.videoId)}" title="${esc(t("Hapus unduhan"))}" aria-label="${esc(t("Hapus unduhan"))}">${icon("trash", 18)}</button>` : ""}
      <button class="icon-btn" data-action="hide-open" data-list="${opts.list}" data-i="${opts.index}" title="${esc(t("Sembunyikan dari Mix & radio"))}" aria-label="${esc(t("Sembunyikan dari Mix & radio"))}">${icon("eyeOff", 18)}</button>
    </div>
  </div>`;
}

function songCard(song: Song, list: string, index: number, sub: string, reason = "", hideable = false): string {
  const isCurrent = currentSong()?.videoId === song.videoId;
  return `<div class="song-card ${isCurrent ? "current" : ""}" data-row-for="${esc(song.videoId)}">
    <button class="card-art" data-action="play-song" data-list="${list}" data-i="${index}" title="${esc(t("Putar {title}", { title: song.title }))}" aria-label="${esc(t("Putar {title}", { title: song.title }))}">
      ${thumb(song, "card-thumb")}
      <span class="card-play">${icon(isCurrent && isPlaying ? "pause" : "play", 22)}</span>
    </button>
    ${hideable ? `<button class="icon-btn small card-hide" data-action="hide-open" data-list="${list}" data-i="${index}" title="${esc(t("Sembunyikan dari Mix & radio"))}" aria-label="${esc(t("Sembunyikan dari Mix & radio"))}">${icon("eyeOff", 15)}</button>` : ""}
    <div class="card-title" title="${esc(song.title)}">${esc(song.title)}</div>
    <div class="card-sub muted" title="${esc(song.artist)}">${esc(sub)}</div>
    ${reason ? `<div class="card-reason" title="${esc(reason)}">${esc(reason)}</div>` : ""}
  </div>`;
}

function emptyState(iconName: string, title: string, body: string): string {
  return `<div class="empty">${icon(iconName, 40)}<h3>${esc(title)}</h3><p class="muted">${esc(body)}</p></div>`;
}

function refreshHearts(): void {
  $$("[data-like-for]").forEach((btn) => {
    const id = btn.getAttribute("data-like-for") ?? "";
    const liked = isLiked(id);
    btn.classList.toggle("liked", liked);
    btn.setAttribute("aria-pressed", String(liked));
    const likeLabel = t(liked ? "Hapus dari {name}" : "Tambah ke {name}", { name: t(LIKED_NAME) });
    btn.setAttribute("title", likeLabel);
    btn.setAttribute("aria-label", likeLabel);
    btn.innerHTML = icon(liked ? "heartFill" : "heart", btn.closest("#player-bar") ? 20 : 18);
  });
}

function refreshPlayingRows(): void {
  const cur = currentSong()?.videoId;
  $$("[data-row-for]").forEach((row) => {
    row.classList.toggle("current", row.getAttribute("data-row-for") === cur);
  });
}

// ---------------------------------------------------------------------------
// Player bar
// ---------------------------------------------------------------------------

// Scrub bar progres (0.5.0): hover/seret menampilkan pratinjau
// waktu tujuan; posisi lagu baru dipindah saat seret (input),
// label waktu mengikuti pratinjau selama scrub.
let scrubbing = false;
function setupSeek(seek: HTMLInputElement | null, tip: HTMLElement | null): void {
  if (!seek) return;
  const durOf = () =>
    Number.isFinite(audio.duration) && audio.duration > 0
      ? audio.duration
      : (currentSong()?.durationSeconds ?? 0);
  const showTip = (clientX: number) => {
    if (!tip) return;
    const rect = seek.getBoundingClientRect();
    if (rect.width === 0) return;
    const frac = Math.min(1, Math.max(0, (clientX - rect.left) / rect.width));
    tip.textContent = fmtDur(frac * durOf());
    tip.style.left = `${frac * 100}%`;
    tip.classList.remove("hidden");
  };
  seek.addEventListener("pointermove", (e) => showTip(e.clientX));
  seek.addEventListener("pointerdown", (e) => {
    scrubbing = true;
    showTip(e.clientX);
  });
  const endScrub = () => {
    scrubbing = false;
    tip?.classList.add("hidden");
    updateProgress();
  };
  seek.addEventListener("pointerup", endScrub);
  seek.addEventListener("pointerleave", () => {
    if (!scrubbing) tip?.classList.add("hidden");
  });
  seek.addEventListener("input", () => {
    const dur = durOf();
    if (dur > 0) {
      audio.currentTime = (Number(seek.value) / 1000) * dur;
      seek.style.setProperty("--fill", `${Number(seek.value) / 10}%`);
      updateProgress(true);
    }
  });
}

function renderPlayerBar(): void {
  const bar = $("#player-bar");
  if (!bar) return;
  bar.innerHTML = `
    <div class="player-left">
      <button class="player-open" data-action="open-player" title="${esc(t("Buka pemutar layar penuh"))}" aria-label="${esc(t("Buka pemutar layar penuh"))}">
        <span id="player-art"></span>
        <span class="player-meta">
          <span id="player-title" class="player-title">${t("Belum ada lagu")}</span>
          <span id="player-artist" class="player-artist muted">${t("Pilih lagu untuk mulai mendengar")}</span>
        </span>
        <span class="player-open-hint">${icon("expand", 15)}</span>
      </button>
      <button class="icon-btn" id="player-like" data-action="like-current" title="${esc(t("Tambah ke {name}", { name: t(LIKED_NAME) }))}" aria-label="${esc(t("Tambah ke {name}", { name: t(LIKED_NAME) }))}" aria-pressed="false" disabled>${icon("heart", 20)}</button>
    </div>
    <div class="player-center">
      <div class="player-controls">
        <button class="icon-btn toggle" id="btn-shuffle" data-action="shuffle" title="${esc(t("Acak"))}" aria-label="${esc(t("Acak"))}">${icon("shuffle", 18)}</button>
        <button class="icon-btn" data-action="prev" title="${esc(t("Sebelumnya"))}" aria-label="${esc(t("Sebelumnya"))}">${icon("prev", 22)}</button>
        <button class="play-btn" id="btn-play" data-action="toggle-play" title="${esc(t("Putar/Jeda"))}" aria-label="${esc(t("Putar/Jeda"))}">${icon("play", 24)}</button>
        <button class="icon-btn" data-action="next" title="${esc(t("Berikutnya"))}" aria-label="${esc(t("Berikutnya"))}">${icon("next", 22)}</button>
        <button class="icon-btn" data-action="stop" title="${esc(t("Berhenti & kosongkan antrean"))}" aria-label="${esc(t("Berhenti & kosongkan antrean"))}">${icon("stop", 16)}</button>
        <button class="icon-btn toggle" id="btn-repeat" data-action="repeat" title="${esc(t("Ulangi"))}" aria-label="${esc(t("Ulangi"))}">${icon("repeat", 18)}<span class="repeat-one hidden">1</span></button>
      </div>
      <div class="player-progress">
        <span id="time-current" class="time muted">0:00</span>
        <span class="seek-wrap">
          <input id="seek" type="range" min="0" max="1000" value="0" step="1" aria-label="${esc(t("Posisi lagu"))}" />
          <span class="seek-tip hidden" id="seek-tip">0:00</span>
        </span>
        <span id="time-total" class="time muted">0:00</span>
      </div>
    </div>
    <div class="player-right">
      <span id="sleep-chip" class="sleep-chip hidden"></span>
      <button class="icon-btn toggle" id="btn-sleep" data-action="sleep-open" title="${esc(t("Timer tidur"))}" aria-label="${esc(t("Timer tidur"))}">${icon("moon", 20)}</button>
      <button class="icon-btn" data-action="open-lyrics" title="${esc(t("Lirik"))}" aria-label="${esc(t("Lirik"))}">${icon("lyrics", 20)}</button>
      <button class="icon-btn toggle" id="btn-mini" data-action="toggle-mini" title="${esc(t("Pemutar mini selalu di atas"))}" aria-label="${esc(t("Pemutar mini selalu di atas"))}">${icon("mini", 20)}</button>
      <button class="icon-btn toggle" id="btn-queue" data-action="toggle-queue" title="${esc(t("Antrean"))}" aria-label="${esc(t("Antrean"))}">${icon("queue", 20)}</button>
      <button class="icon-btn" id="btn-mute" data-action="mute" title="${esc(t("Suara"))}" aria-label="${esc(t("Suara"))}">${icon("volume", 20)}</button>
      <input id="volume" type="range" min="0" max="100" value="${Math.round(volume * 100)}" style="--fill:${Math.round(volume * 100)}%" aria-label="${esc(t("Volume"))}" />
    </div>`;
  setupSeek($<HTMLInputElement>("#seek"), $("#seek-tip"));
  const vol = $<HTMLInputElement>("#volume");
  vol?.addEventListener("input", () => setVolume(Number(vol.value) / 100));
  updatePlayerBar();
}

let lastPlayerSongId: string | null = null;
function updatePlayerBar(): void {
  const song = currentSong();
  const art = $("#player-art");
  const title = $("#player-title");
  const artist = $("#player-artist");
  const likeBtn = $<HTMLButtonElement>("#player-like");
  const playBtn = $("#btn-play");
  if (!art || !title || !artist || !playBtn) return;

  if ((song?.videoId ?? null) !== lastPlayerSongId) {
    const prevArt = art.querySelector(".player-thumb");
    lastPlayerSongId = song?.videoId ?? null;
    art.innerHTML = song ? thumb(song, "player-thumb art-in") : `<div class="player-thumb thumb-fallback">${icon("music", 22)}</div>`;
    if (prevArt && motionOk()) {
      const ghost = prevArt.cloneNode(true) as HTMLElement;
      ghost.classList.add("art-ghost");
      art.appendChild(ghost);
      ghost.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 420, easing: "ease-out" })
        .onfinish = () => ghost.remove();
    }
    title.textContent = song ? song.title : t("Belum ada lagu");
    title.title = song?.title ?? "";
    artist.textContent = song ? song.artist : t("Pilih lagu untuk mulai mendengar");
    if (motionOk()) {
      title.animate(
        [{ opacity: 0, transform: "translateY(6px)" }, { opacity: 1, transform: "none" }],
        { duration: 380, easing: "cubic-bezier(0.22, 1, 0.36, 1)" },
      );
    }
    updateMediaSession(song);
    void applyArtworkColor(song);
  }
  if (likeBtn) {
    likeBtn.disabled = !song;
    likeBtn.dataset.likeFor = song?.videoId ?? "";
    const liked = song ? isLiked(song.videoId) : false;
    likeBtn.classList.toggle("liked", liked);
    likeBtn.setAttribute("aria-pressed", String(liked));
    const likeLabel = t(liked ? "Hapus dari {name}" : "Tambah ke {name}", { name: t(LIKED_NAME) });
    likeBtn.title = likeLabel;
    likeBtn.setAttribute("aria-label", likeLabel);
    likeBtn.innerHTML = icon(liked ? "heartFill" : "heart", 20);
  }
  const playIconName = isLoadingTrack ? "loading" : isPlaying ? "pause" : "play";
  if (playBtn.dataset.icon !== playIconName) {
    const first = !playBtn.dataset.icon;
    playBtn.dataset.icon = playIconName;
    playBtn.innerHTML = isLoadingTrack
      ? '<span class="spinner"></span>'
      : icon(isPlaying ? "pause" : "play", 24);
    if (!first) popEl(playBtn.querySelector("svg"), 1.18);
  }
  playBtn.title = t(isPlaying ? "Jeda" : "Putar");
  playBtn.setAttribute("aria-label", playBtn.title);

  const shuffleBtn = $("#btn-shuffle");
  shuffleBtn?.classList.toggle("on", shuffle);
  shuffleBtn?.setAttribute("aria-pressed", String(shuffle));
  const repeatBtn = $("#btn-repeat");
  repeatBtn?.classList.toggle("on", repeat !== "off");
  repeatBtn?.querySelector(".repeat-one")?.classList.toggle("hidden", repeat !== "one");
  if (repeatBtn) {
    repeatBtn.title = t(
      repeat === "off" ? "Ulangi: mati" : repeat === "all" ? "Ulangi: semua" : "Ulangi: satu lagu",
    );
    repeatBtn.setAttribute("aria-label", repeatBtn.title);
  }
  const queueBtn = $("#btn-queue");
  queueBtn?.classList.toggle("on", queueOpen);
  queueBtn?.setAttribute("aria-expanded", String(queueOpen));
  const muteBtn = $("#btn-mute");
  if (muteBtn) {
    const isMuted = muted || volume === 0;
    muteBtn.innerHTML = icon(isMuted ? "mute" : "volume", 20);
    const label = t(isMuted ? "Bunyikan suara" : "Bisukan suara");
    muteBtn.setAttribute("title", label);
    muteBtn.setAttribute("aria-label", label);
    muteBtn.setAttribute("aria-pressed", String(isMuted));
  }
  updateProgress();
  updateSleepUi();
  updateNowPlaying();
  emitMiniState();
}

function updateProgress(fromSeek = false): void {
  const seek = $<HTMLInputElement>("#seek");
  const cur = $("#time-current");
  const tot = $("#time-total");
  if (!seek || !cur || !tot) return;
  const dur = Number.isFinite(audio.duration) && audio.duration > 0
    ? audio.duration
    : (currentSong()?.durationSeconds ?? 0);
  const pos = audio.currentTime || 0;
  if (!scrubbing && !fromSeek && document.activeElement !== seek) {
    seek.value = dur > 0 ? String(Math.round((pos / dur) * 1000)) : "0";
  }
  if (!scrubbing) {
    seek.style.setProperty("--fill", `${dur > 0 ? (pos / dur) * 100 : 0}%`);
  }
  cur.textContent = fmtDur(pos);
  tot.textContent = fmtDur(dur);
  // Cermin di pemutar layar penuh (bila terbuka).
  const npSeek = $<HTMLInputElement>("#np-seek");
  if (npSeek) {
    if (!scrubbing && document.activeElement !== npSeek) {
      npSeek.value = dur > 0 ? String(Math.round((pos / dur) * 1000)) : "0";
      npSeek.style.setProperty("--fill", `${dur > 0 ? (pos / dur) * 100 : 0}%`);
    }
    const npCur = $("#np-time-current");
    const npTot = $("#np-time-total");
    if (npCur) npCur.textContent = fmtDur(pos);
    if (npTot) npTot.textContent = fmtDur(dur);
  }
  emitMiniProgress();
  if ("mediaSession" in navigator && dur > 0) {
    try {
      navigator.mediaSession.setPositionState({
        duration: dur,
        playbackRate: audio.playbackRate,
        position: Math.min(pos, dur),
      });
    } catch {
      /* posisi di luar durasi sesaat — abaikan */
    }
  }
}

// ---------------------------------------------------------------------------
// Drawer antrean
// ---------------------------------------------------------------------------

function renderQueue(): void {
  const drawer = $("#queue-drawer");
  if (!drawer) return;
  drawer.classList.toggle("hidden", !queueOpen);
  if (!queueOpen) return;
  const items = queue
    .map((song, i) => {
      const isCurrent = i === queueIndex;
      return `<div class="queue-row ${isCurrent ? "current" : ""}">
        <button class="queue-main" data-action="queue-jump" data-i="${i}">
          ${thumb(song, "queue-thumb")}
          <span class="queue-meta">
            <span class="queue-title">${esc(song.title)}</span>
            <span class="queue-sub muted">${esc(song.artist)}${isCurrent ? ` · ${esc(t(isPlaying ? "sedang diputar" : "dijeda"))}` : ""}</span>
          </span>
          <span class="muted small">${fmtDur(song.durationSeconds)}</span>
        </button>
        ${isCurrent ? "" : `<button class="icon-btn small" data-action="queue-remove" data-i="${i}" title="${esc(t("Hapus dari antrean"))}" aria-label="${esc(t("Hapus dari antrean"))}">${icon("x", 15)}</button>`}
      </div>`;
    })
    .join("");
  drawer.innerHTML = `
    <div class="drawer-head">
      <div>
        <h3>${t("Antrean")}</h3>
        <div class="muted small">${esc(queueLabel ? (queueLabelIsKey ? t(queueLabel) : queueLabel) : "—")}${radioTail ? ` · ${esc(t("radio terkait aktif"))}` : ""} · ${esc(t("{n} lagu", { n: queue.length }))}</div>
      </div>
      <div class="drawer-head-actions">
        <button class="btn btn-ghost small" data-action="queue-clear" ${queue.length === 0 ? "disabled" : ""}>${t("Kosongkan")}</button>
        <button class="icon-btn" data-action="toggle-queue" title="${esc(t("Tutup antrean"))}" aria-label="${esc(t("Tutup antrean"))}">${icon("x", 18)}</button>
      </div>
    </div>
    <div class="drawer-body">
      ${queue.length === 0 ? emptyState("queue", t("Antrean kosong"), t("Putar lagu dari Beranda, Cari, atau Playlist — lagu terkait akan terus mengisi antrean secara otomatis.")) : items}
    </div>`;
}

// ---------------------------------------------------------------------------
// View: Beranda
// ---------------------------------------------------------------------------

function greeting(): string {
  const h = new Date().getHours();
  if (h < 4) return t("Masih terjaga?");
  if (h < 11) return t("Selamat pagi");
  if (h < 15) return t("Selamat siang");
  if (h < 19) return t("Selamat sore");
  return t("Selamat malam");
}

// --- Mix Harian (0.3.0): algoritma di core Rust bersama ---
// Bobot seed (decay half-life 30 hari, hanya komponen play yang
// meluruh) dari mix_seed_weights, blend+kurasi+memori kemarin+
// hidden dari daily_mix_blend. Di sini hanya orkestrasi: pilih
// seed, ambil related paralel, cold start, cache berkunci alasan.

const MIX_SEED_COUNT = 5;
const MIX_MAX_SONGS = 28;
const MIX_POOL_SIZE = 30;
const MIX_MIN_SONGS = 8;

interface MixSeedCandidate {
  song: Song;
  weight: number;
  liked: boolean;
  playCount: number;
  lastPlayedAt: number;
}

function mixDateKey(now = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

function mixArtistKey(artist: string, videoId: string): string {
  const key = artist.split(",")[0].trim().toLowerCase();
  return key || `id:${videoId}`;
}

function isHiddenSong(song: Song): boolean {
  return (
    state.hiddenSongs.includes(song.videoId) ||
    state.hiddenArtists.includes(mixArtistKey(song.artist, song.videoId))
  );
}

// Kandidat seed dari riwayat + disukai; bobot dari core (decay),
// lalu penalti skip cepat lokal (sinyal yang tidak dikenal core):
// tiap skip (maks 3 dihitung) memotong bobot jadi separuh.
async function mixSeedCandidates(): Promise<MixSeedCandidate[]> {
  const likedSongs = likedPlaylist().songs;
  const likedIds = new Set(likedSongs.map((s) => s.videoId));
  const byId = new Map<string, Omit<MixSeedCandidate, "weight">>();
  for (const entry of state.history) {
    if (!entry.song.videoId || isHiddenSong(entry.song)) continue;
    byId.set(entry.song.videoId, {
      song: entry.song,
      liked: likedIds.has(entry.song.videoId),
      playCount: entry.playCount,
      lastPlayedAt: entry.lastPlayedAt,
    });
  }
  for (const song of likedSongs) {
    if (!song.videoId || byId.has(song.videoId) || isHiddenSong(song)) continue;
    byId.set(song.videoId, { song, liked: true, playCount: 0, lastPlayedAt: 0 });
  }
  const base = [...byId.values()];
  if (base.length === 0) return [];
  const now = Date.now();
  const weights = await api.mixSeedWeights(
    base.map((c) => ({
      liked: c.liked,
      playCount: c.playCount,
      // Belum pernah diputar: umur besar, komponen play nol anyway.
      daysSinceLastPlayed: c.lastPlayedAt > 0 ? Math.max(0, (now - c.lastPlayedAt) / 86_400_000) : 3650,
    })),
  );
  return base
    .map((c, i) => {
      const skips = Math.min(state.skipStats[c.song.videoId]?.count ?? 0, 3);
      return { ...c, weight: (weights[i] ?? 1) * Math.pow(0.5, skips) };
    })
    .sort(
      (a, b) => b.weight - a.weight || b.lastPlayedAt - a.lastPlayedAt ||
        a.song.videoId.localeCompare(b.song.videoId),
    );
}

// LCG 64-bit + FNV-1a tanggal untuk pilihan seed harian yang
// stabil sepanjang hari (orkestrasi, bukan algoritma blend).
function mixRng(seed: bigint): () => number {
  let st = seed === 0n ? 0x2545f4914f6cdd1dn : BigInt.asUintN(64, seed);
  return () => {
    st = BigInt.asUintN(64, st * 6364136223846793005n + 1442695040888963407n);
    return Number(st >> 11n) / 9007199254740992;
  };
}

function mixDateSeed(dateKey: string): bigint {
  let hash = 14695981039346656037n;
  for (const ch of dateKey) {
    hash ^= BigInt(ch.codePointAt(0) ?? 0);
    hash = BigInt.asUintN(64, hash * 1099511628211n);
  }
  return hash;
}

function pickMixSeeds(candidates: MixSeedCandidate[], rngSeed: bigint): MixSeedCandidate[] {
  const pool = candidates.slice(0, MIX_POOL_SIZE);
  const rng = mixRng(rngSeed);
  const picked: MixSeedCandidate[] = [];
  const usedArtists = new Set<string>();
  while (picked.length < MIX_SEED_COUNT && pool.length > 0) {
    const distinct = pool.filter((c) => !usedArtists.has(mixArtistKey(c.song.artist, c.song.videoId)));
    const choices = distinct.length > 0 ? distinct : pool;
    let chosen = choices[0];
    if (choices.length > 1) {
      const total = choices.reduce((n, c) => n + c.weight, 0);
      let roll = rng() * total;
      chosen = choices[choices.length - 1];
      for (const c of choices) {
        roll -= c.weight;
        if (roll < 0) { chosen = c; break; }
      }
    }
    picked.push(chosen);
    usedArtists.add(mixArtistKey(chosen.song.artist, chosen.song.videoId));
    pool.splice(pool.indexOf(chosen), 1);
  }
  return picked;
}

// Label alasan dari reasonKey core, dalam bahasa UI AKTIF.
function mixReasonLabel(entry: DailyMixEntry): string {
  const who = entry.reasonArtist.split(",")[0].trim();
  switch (entry.reasonKey) {
    case "liked":
      return t("karena kamu suka {who}", { who: who || t("lagu yang kamu sukai") });
    case "frequent":
      return t("karena kamu sering memutar {who}", { who: who || t("lagu yang kamu sukai") });
    case "cold_start":
      return t("lagu populer untuk mulai dengar");
    default: // "heard" dan kunci tak dikenal
      return t("karena kamu mendengarkan {who}", { who: who || t("lagu yang kamu sukai") });
  }
}

function normMixPicks(raw: unknown): DailyMixEntry[] {
  if (!Array.isArray(raw)) return [];
  const out: DailyMixEntry[] = [];
  const seen = new Set<string>();
  for (const item of raw) {
    if (!item || typeof item !== "object") continue;
    const o = item as Record<string, unknown>;
    const song = normSong(o.song);
    if (!song || seen.has(song.videoId)) continue;
    seen.add(song.videoId);
    out.push({
      song,
      reasonKey: typeof o.reasonKey === "string" && o.reasonKey ? o.reasonKey : "heard",
      reasonArtist: typeof o.reasonArtist === "string" ? o.reasonArtist : song.artist,
    });
  }
  return out;
}

// Cold start: pengguna baru / Mix terlalu tipis diisi lagu populer
// (query mengikuti bahasa UI efektif: id/en/zh, bahasa sistem lain
// sudah jatuh ke English di uiLang()), tetap lewat blend core + hidden.
async function coldStartGroup(): Promise<{ songs: Song[]; reasonKey: string; reasonArtist: string; weight: number } | null> {
  const query = uiLang() === "en" ? "popular songs" : uiLang() === "zh" ? "热门歌曲" : "lagu populer Indonesia";
  try {
    const songs = await api.searchSongs(query);
    if (songs.length === 0) return null;
    return { songs, reasonKey: "cold_start", reasonArtist: "", weight: 1 };
  } catch {
    return null;
  }
}

async function generateDailyMix(force: boolean): Promise<void> {
  if (!stateLoaded) return;
  const today = mixDateKey();
  if (!force && state.dailyMix?.date === today) mixError = null;
  if (!force && state.dailyMix?.date === today) return;
  if (!force && mixAttemptedFor === today) return;
  mixAttemptedFor = today;
  mixLoading = true;
  mixError = null;
  if (view === "home") renderContent();
  try {
    const candidates = await mixSeedCandidates();
    const seedBase = force ? BigInt(Date.now()) : mixDateSeed(today);
    const seeds = pickMixSeeds(candidates, seedBase);
    const relatedBySeed = await Promise.all(
      seeds.map((seed) => api.relatedSongs(seed.song.videoId).catch(() => [] as Song[])),
    );
    const groups = seeds
      .map((seed, i) => ({
        songs: relatedBySeed[i].filter((s) => s.videoId !== seed.song.videoId),
        reasonKey: seed.liked ? "liked" : seed.playCount >= 3 ? "frequent" : "heard",
        reasonArtist: seed.song.artist,
        weight: seed.weight,
      }))
      .filter((g) => g.songs.length > 0);
    // Memori kemarin: impression 2 hari terakhir + cache Mix lama.
    const yesterdayIds = [
      ...new Set([
        ...state.mixMemory.filter((m) => m.date !== today).flatMap((m) => m.ids),
        ...(state.dailyMix && state.dailyMix.date !== today
          ? state.dailyMix.entries.map((e) => e.song.videoId)
          : []),
      ]),
    ];
    const blend = (gs: typeof groups) =>
      api.dailyMixBlend(
        gs, yesterdayIds, seeds.map((seed) => seed.song),
        state.hiddenSongs, state.hiddenArtists, MIX_MAX_SONGS,
      ).then(normMixPicks);
    let entries = groups.length > 0 ? await blend(groups) : [];
    if (entries.length < MIX_MIN_SONGS) {
      const cold = await coldStartGroup();
      if (cold) entries = await blend([...groups, cold]);
    }
    if (entries.length === 0) {
      throw new Error(t("lagu terkait belum tersedia — periksa koneksi internetmu"));
    }
    state.dailyMix = { date: today, generatedAt: Date.now(), entries };
    state.mixMemory = [
      { date: today, ids: entries.map((e) => e.song.videoId) },
      ...state.mixMemory.filter((m) => m.date !== today),
    ].slice(0, 3);
    persist(true);
  } catch (e) {
    // Offline/gagal: cache terakhir tetap tampil, tidak dikosongkan.
    mixError = rawErr(e);
  } finally {
    mixLoading = false;
    if (view === "home") renderContent();
  }
}

// Beranda berlapis (0.5.0) ala Apple Music/Spotify: hero Mix
// Harian bergradasi sampul, Lanjut dengarkan, Sering diputar,
// Karena kamu suka {artis}, kartu playlist, ringkasan unduhan.
// Semua dari data lokal; keadaan kosong tetap ramah.
function homeView(): string {
  const recent = [...state.history].sort((a, b) => b.lastPlayedAt - a.lastPlayedAt).slice(0, 12);
  const frequent = [...state.history]
    .filter((e) => e.playCount > 1)
    .sort((a, b) => b.playCount - a.playCount || b.lastPlayedAt - a.lastPlayedAt)
    .slice(0, 12);
  const mix = state.dailyMix;
  const mixFresh = mix?.date === mixDateKey();
  lists["home-recent"] = recent.map((e) => e.song);
  lists["home-continue"] = recent.map((e) => e.song);
  lists["home-frequent"] = frequent.map((e) => e.song);
  lists["home-reco"] = (mix?.entries ?? []).map((e) => e.song);
  lists["home-mix"] = lists["home-reco"];

  // "Karena kamu suka X": artis teratas dari riwayat+disukai,
  // lagunya dari Mix yang alasannya artis itu; bila Mix belum
  // punya, pakai lagu artis itu dari riwayat/disukai.
  const artistScore = new Map<string, { name: string; score: number }>();
  for (const e of state.history) {
    const name = e.song.artist.split(",")[0].trim();
    if (!name) continue;
    const cur = artistScore.get(name.toLowerCase()) ?? { name, score: 0 };
    cur.score += e.playCount;
    artistScore.set(name.toLowerCase(), cur);
  }
  for (const song of likedPlaylist().songs) {
    const name = song.artist.split(",")[0].trim();
    if (!name) continue;
    const cur = artistScore.get(name.toLowerCase()) ?? { name, score: 0 };
    cur.score += 3;
    artistScore.set(name.toLowerCase(), cur);
  }
  const topArtist = [...artistScore.values()].sort((a, b) => b.score - a.score)[0];
  let becauseSongs: Song[] = [];
  let becauseReasons: string[] = [];
  if (topArtist && mix) {
    const entries = mix.entries.filter(
      (e) => e.reasonArtist.split(",")[0].trim().toLowerCase() === topArtist.name.toLowerCase(),
    );
    becauseSongs = entries.map((e) => e.song);
    becauseReasons = entries.map((e) => mixReasonLabel(e));
  }
  if (topArtist && becauseSongs.length < 4) {
    const own = [
      ...state.history.map((e) => e.song),
      ...likedPlaylist().songs,
    ].filter(
      (song, i, arr) =>
        song.artist.split(",")[0].trim().toLowerCase() === topArtist.name.toLowerCase() &&
        arr.findIndex((x) => x.videoId === song.videoId) === i &&
        !becauseSongs.some((x) => x.videoId === song.videoId),
    );
    becauseSongs = [...becauseSongs, ...own].slice(0, 12);
    becauseReasons = becauseSongs.map((_, i) => becauseReasons[i] ?? "");
  }
  lists["home-because"] = becauseSongs;

  const totalDownloadBytes = downloads.reduce((n, d) => n + d.sizeBytes, 0);
  const userPlaylists = state.playlists.filter((pl) => !pl.liked);
  const isColdStart = state.history.length === 0 && likedPlaylist().songs.length === 0;
  const heroSong = mix?.entries[0]?.song ?? recent[0]?.song ?? null;

  let html = `<div class="page">
    <header class="page-head">
      <h1>${greeting()}</h1>
      <p class="muted">${t("Mau dengar apa hari ini?")}</p>
    </header>`;

  // --- Hero: Mix Harian (atau sambutan pengguna baru) ---
  if (isColdStart && !mix) {
    html += `<section class="hero-card">
      <img src="/logo.svg" alt="" class="hero-logo" />
      <div>
        <h2>${t("Selamat datang di WaveList Desktop")}</h2>
        <p class="muted">${t("Cari lagu pertamamu — sesudah diputar, Beranda akan terisi terakhir & sering diputar plus rekomendasi lagu terkait.")}</p>
        <button class="btn btn-primary" data-action="nav" data-view="search">${icon("search", 16)} ${t("Cari lagu")}</button>
      </div>
    </section>`;
  } else {
    html += `<section class="mix-hero">
      ${heroSong?.thumbnailUrl ? `<div class="mix-hero-bg" style="background-image:url('${esc(artUrl(heroSong.thumbnailUrl, 800) ?? heroSong.thumbnailUrl)}')"></div>` : ""}
      <div class="mix-hero-shade"></div>
      <div class="mix-hero-body">
        <div class="mix-hero-kicker">${icon("music", 15)} ${t("Mix Harian untukmu")}</div>
        <h2>${mix && mix.entries.length > 0 ? esc(t("{n} lagu pilihan hari ini", { n: mix.entries.length })) : t("Mix Harian sedang disiapkan…")}</h2>
        <p class="mix-hero-sub">${esc(
          mixError && mix
            ? t("Mix baru belum bisa diambil — menampilkan Mix terakhir.")
            : mix
              ? (mixFresh ? t("diperbarui besok") : t("Mix terakhir — memperbarui…"))
              : t("dari lagu disukai & sering diputar"),
        )}</p>
        <div class="head-actions">
          <button class="btn btn-primary" data-action="mix-play" ${mix && mix.entries.length > 0 ? "" : "disabled"}>${icon("play", 16)} ${t("Putar Mix")}</button>
          <button class="btn btn-soft hero-soft" data-action="mix-shuffle" ${mix && mix.entries.length > 0 ? "" : "disabled"}>${icon("shuffle", 16)} ${t("Acak")}</button>
          <button class="btn btn-ghost hero-ghost" data-action="mix-refresh" ${mixLoading ? "disabled" : ""} title="${esc(t("Buat Mix baru sekarang"))}">${icon("refresh", 15)} ${t("Muat ulang")}</button>
        </div>
      </div>
      ${heroSong ? `<button class="mix-hero-art" data-action="play-song" data-list="home-mix" data-i="0" title="${esc(t("Putar {title}", { title: heroSong.title }))}" aria-label="${esc(t("Putar {title}", { title: heroSong.title }))}">${thumb(heroSong, "mix-hero-thumb")}<span class="card-play">${icon("play", 24)}</span></button>` : ""}
    </section>`;
  }

  // --- Lanjut dengarkan ---
  if (recent.length > 0) {
    html += `<section>
      <div class="section-head"><h2>${t("Lanjut dengarkan")}</h2></div>
      <div class="card-row">${recent.map((e, i) => songCard(e.song, "home-continue", i, e.song.artist)).join("")}</div>
    </section>`;
  }

  // --- Sering diputar ---
  if (frequent.length > 0) {
    html += `<section>
      <div class="section-head"><h2>${t("Sering diputar")}</h2></div>
      <div class="card-row">${frequent.map((e, i) => songCard(e.song, "home-frequent", i, `${e.song.artist} · ${e.playCount}×`)).join("")}</div>
    </section>`;
  }

  // --- Karena kamu suka X ---
  if (topArtist && becauseSongs.length > 0) {
    html += `<section>
      <div class="section-head"><h2>${esc(t("Karena kamu suka {who}", { who: topArtist.name }))}</h2></div>
      <div class="card-row">${becauseSongs.map((song, i) => songCard(song, "home-because", i, song.artist, becauseReasons[i] ?? "", true)).join("")}</div>
    </section>`;
  }

  // --- Mix Harian (daftar lengkap) ---
  html += `<section>
    <div class="section-head"><h2>${t("Mix Harian untukmu")}</h2>
      <button class="btn btn-ghost small section-refresh" data-action="mix-refresh" ${mixLoading ? "disabled" : ""} title="${esc(t("Buat Mix baru sekarang"))}">${icon("refresh", 15)} ${t("Muat ulang")}</button>
    </div>
    ${
      mixLoading && !mix
        ? `<div class="skeleton-row">${"<div class=\"skeleton-card\"><div class=\"skeleton-art shimmer\"></div><div class=\"skeleton-line shimmer\"></div><div class=\"skeleton-line short shimmer\"></div></div>".repeat(6)}</div>`
        : mix && mix.entries.length > 0
          ? `${mixError ? `<p class="muted small">${esc(`${t("Mix baru belum bisa diambil — menampilkan Mix terakhir.")} ${storedErrText(mixError)}`)}</p>` : ""}
             <div class="card-row">${mix.entries.map((e, i) => songCard(e.song, "home-reco", i, e.song.artist, mixReasonLabel(e), true)).join("")}</div>`
          : mixError
            ? `<p class="error-line">${icon("alert", 16)} ${esc(`${t("Mix Harian belum bisa dibuat.")} ${storedErrText(mixError)}`)} <button class="btn btn-ghost small" data-action="mix-refresh">${t("Coba lagi")}</button></p>`
            : `<p class="muted">${t("Mix Harian sedang disiapkan…")}</p>`
    }
  </section>`;

  // --- Playlist kamu ---
  html += `<section>
    <div class="section-head"><h2>${t("Playlist kamu")}</h2>
      <button class="btn btn-ghost small section-refresh" data-action="nav" data-view="playlists">${t("Lihat semua")}</button>
    </div>
    <div class="playlist-row">
      <button class="home-playlist-card" data-action="open-playlist" data-playlist="${LIKED_ID}">
        <span class="playlist-cover liked-cover">${icon("heartFill", 36)}</span>
        <span class="playlist-card-title">${esc(t(LIKED_NAME))}</span>
        <span class="muted small">${esc(t("{n} lagu", { n: likedPlaylist().songs.length }))}</span>
      </button>
      ${userPlaylists.slice(0, 7).map((pl) => `
      <button class="home-playlist-card" data-action="open-playlist" data-playlist="${esc(pl.id)}">
        <span class="playlist-cover">${pl.songs[0] ? thumb(pl.songs[0], "playlist-thumb") : icon("playlist", 36)}</span>
        <span class="playlist-card-title">${esc(playlistDisplayName(pl))}</span>
        <span class="muted small">${esc(t("{n} lagu", { n: pl.songs.length }))}</span>
      </button>`).join("")}
      <button class="home-playlist-card new" data-action="create-playlist">
        <span class="playlist-cover new-cover">${icon("plus", 32)}</span>
        <span class="playlist-card-title">${t("Playlist baru")}</span>
        <span class="muted small">${t("Buat playlistmu sendiri")}</span>
      </button>
    </div>
  </section>`;

  // --- Koleksi & unduhan ---
  html += `<section>
    <div class="section-head"><h2>${t("Koleksimu")}</h2></div>
    <div class="summary-grid">
      <button class="summary-card" data-action="nav" data-view="downloads">
        <span class="summary-icon">${icon("download", 24)}</span>
        <span class="summary-main"><span class="summary-title">${t("Unduhan")}</span>
        <span class="muted small">${esc(downloadsLoaded ? `${t("{n} lagu", { n: downloads.length })} · ${fmtBytes(totalDownloadBytes)} · ${t("putar tanpa internet")}` : t("putar tanpa internet"))}</span></span>
      </button>
      <button class="summary-card" data-action="nav" data-view="playlists">
        <span class="summary-icon">${icon("playlist", 24)}</span>
        <span class="summary-main"><span class="summary-title">${t("Playlist")}</span>
        <span class="muted small">${esc(t("{n} playlist · {m} lagu", { n: userPlaylists.length, m: userPlaylists.reduce((n, pl) => n + pl.songs.length, 0) }))}</span></span>
      </button>
      <button class="summary-card" data-action="nav" data-view="stats">
        <span class="summary-icon">${icon("chart", 24)}</span>
        <span class="summary-main"><span class="summary-title">${t("Statistik")}</span>
        <span class="muted small">${esc(t("{n} kali putar tercatat", { n: state.history.reduce((n, e) => n + e.playCount, 0) }))}</span></span>
      </button>
    </div>
  </section></div>`;
  return html;
}

// ---------------------------------------------------------------------------
// View: Cari
// ---------------------------------------------------------------------------

function searchView(): string {
  lists["search"] = searchResults;
  return `<div class="page">
    <header class="page-head"><h1>${t("Cari")}</h1><p class="muted">${t("Lagu, artis, atau album.")}</p></header>
    <div class="search-box">
      ${icon("search", 20)}
      <input id="search-input" type="text" placeholder="${esc(t("Cari lagu…"))}" aria-label="${esc(t("Cari lagu"))}" value="${esc(searchQuery)}" autocomplete="off" spellcheck="false" />
      ${searchLoading ? '<span class="spinner"></span>' : searchQuery ? `<button class="icon-btn small" data-action="search-clear" title="${esc(t("Bersihkan"))}" aria-label="${esc(t("Bersihkan"))}">${icon("x", 16)}</button>` : ""}
    </div>
    <div id="search-results">${searchResultsHtml()}</div>
  </div>`;
}

function searchResultsHtml(): string {
  if (searchError) {
    return `<p class="error-line">${icon("alert", 16)} ${esc(`${t("Pencarian belum berhasil.")} ${storedErrText(searchError)}`)}</p>`;
  }
  if (searchLoading && searchResults.length === 0) {
    return `<div class="skeleton-list" aria-label="${esc(t("Mencari {query}", { query: searchQuery }))}">${'<div class="skeleton-row-item"><div class="skeleton-thumb shimmer"></div><div class="skeleton-lines"><div class="skeleton-line shimmer"></div><div class="skeleton-line short shimmer"></div></div></div>'.repeat(6)}</div>`;
  }
  if (!searchQuery.trim()) {
    return emptyState("search", t("Mau dengar apa?"), t("Ketik judul lagu atau nama artis di atas. Hasil muncul otomatis."));
  }
  if (searchResults.length === 0) {
    return emptyState("music", t("Tidak ketemu"), t("Tidak ada hasil untuk “{query}”. Coba kata kunci lain.", { query: searchQuery }));
  }
  return `<div class="song-list">${searchResults.map((s, i) => songRow(s, { list: "search", index: i })).join("")}</div>`;
}

let searchTimer: number | undefined;
function onSearchInput(value: string): void {
  searchQuery = value;
  window.clearTimeout(searchTimer);
  const seq = ++searchSeq;
  if (!value.trim()) {
    searchResults = [];
    searchLoading = false;
    searchError = null;
    refreshSearchResults();
    return;
  }
  searchLoading = true;
  refreshSearchResults();
  searchTimer = window.setTimeout(() => {
    void (async () => {
      try {
        const results = await api.searchSongs(value.trim());
        if (seq !== searchSeq) return;
        searchResults = results;
        searchError = null;
      } catch (e) {
        if (seq !== searchSeq) return;
        searchResults = [];
        searchError = rawErr(e);
      } finally {
        if (seq === searchSeq) {
          searchLoading = false;
          refreshSearchResults();
        }
      }
    })();
  }, 400);
}

function refreshSearchResults(): void {
  const box = $("#search-results");
  if (box) {
    lists["search"] = searchResults;
    box.innerHTML = searchResultsHtml();
  }
  // Spinner/tombol bersihkan di kotak pencarian tanpa kehilangan fokus input.
  const searchBox = $(".search-box");
  if (searchBox) {
    const tail = searchBox.querySelector(".spinner, .icon-btn");
    tail?.remove();
    if (searchLoading) searchBox.insertAdjacentHTML("beforeend", '<span class="spinner"></span>');
    else if (searchQuery)
      searchBox.insertAdjacentHTML(
        "beforeend",
        `<button class="icon-btn small" data-action="search-clear" title="${esc(t("Bersihkan"))}" aria-label="${esc(t("Bersihkan"))}">${icon("x", 16)}</button>`,
      );
  }
}

// ---------------------------------------------------------------------------
// View: Playlist
// ---------------------------------------------------------------------------

function playlistsView(): string {
  if (openPlaylistId) {
    const playlist = state.playlists.find((p) => p.id === openPlaylistId);
    if (playlist) return playlistDetailView(playlist);
    openPlaylistId = null;
  }
  const cards = state.playlists
    .map((p) => {
      const cover = p.songs[0];
      return `<div class="playlist-card" data-action="open-playlist" data-playlist="${esc(p.id)}" role="button" tabindex="0" aria-label="${esc(playlistDisplayName(p))}, ${esc(t("{n} lagu", { n: p.songs.length }))}">
        <div class="playlist-cover ${p.liked ? "liked-cover" : ""}">
          ${p.liked ? icon("heartFill", 44) : cover ? thumb(cover, "playlist-thumb") : icon("playlist", 44)}
        </div>
        <div class="playlist-card-title">${esc(playlistDisplayName(p))}</div>
        <div class="muted small">${esc(t("{n} lagu", { n: p.songs.length }))}${p.songs.length ? ` · ${fmtDur(p.songs.reduce((n, s) => n + s.durationSeconds, 0))}` : ""}</div>
      </div>`;
    })
    .join("");
  return `<div class="page">
    <header class="page-head row-head">
      <div><h1>${t("Playlist")}</h1><p class="muted">${esc(t("{n} playlist, termasuk {name}.", { n: state.playlists.length, name: t(LIKED_NAME) }))}</p></div>
      <button class="btn btn-primary" data-action="create-playlist">${icon("plus", 16)} ${t("Playlist baru")}</button>
    </header>
    <div class="playlist-grid">${cards}</div>
    ${playlistToolsHtml()}
  </div>`;
}

function playlistDetailView(playlist: Playlist): string {
  lists["playlist"] = playlist.songs;
  const total = playlist.songs.reduce((n, s) => n + s.durationSeconds, 0);
  return `<div class="page">
    <button class="btn btn-ghost small back-btn" data-action="close-playlist">${icon("chevronLeft", 16)} ${t("Semua playlist")}</button>
    <header class="playlist-head">
      <div class="playlist-cover big ${playlist.liked ? "liked-cover" : ""}">
        ${playlist.liked ? icon("heartFill", 64) : playlist.songs[0] ? thumb(playlist.songs[0], "playlist-thumb") : icon("playlist", 64)}
      </div>
      <div class="playlist-head-main">
        <h1>${esc(playlistDisplayName(playlist))}</h1>
        <p class="muted">${esc(t("{n} lagu", { n: playlist.songs.length }))}${playlist.songs.length ? ` · ${fmtDur(total)}` : ""}${playlist.liked ? ` · ${esc(t("lagu yang kamu sukai"))}` : ""}</p>
        <div class="head-actions">
          <button class="btn btn-primary" data-action="playlist-play-all" ${playlist.songs.length === 0 ? "disabled" : ""}>${icon("play", 16)} ${t("Putar semua")}</button>
          <button class="btn btn-soft" data-action="playlist-shuffle" ${playlist.songs.length === 0 ? "disabled" : ""}>${icon("shuffle", 16)} ${t("Acak")}</button>
          ${
            playlist.liked
              ? ""
              : `<button class="btn btn-soft" data-action="rename-playlist" data-playlist="${esc(playlist.id)}">${icon("edit", 16)} ${t("Ganti nama")}</button>
                 <button class="btn btn-soft danger" data-action="delete-playlist" data-playlist="${esc(playlist.id)}">${icon("trash", 16)} ${t("Hapus")}</button>`
          }
        </div>
      </div>
    </header>
    ${
      playlist.songs.length === 0
        ? emptyState(
            playlist.liked ? "heart" : "playlist",
            t(playlist.liked ? "Belum ada lagu disukai" : "Playlist masih kosong"),
            t(playlist.liked
              ? "Tekan ikon hati pada lagu mana pun untuk menyimpannya di sini."
              : "Tambahkan lagu dari hasil pencarian atau Beranda lewat tombol +."),
          )
        : `<div class="song-list">${playlist.songs
            .map((s, i) => songRow(s, { list: "playlist", index: i, removableFrom: playlist.id }))
            .join("")}</div>`
    }
  </div>`;
}

// ---------------------------------------------------------------------------
// View: Unduhan
// ---------------------------------------------------------------------------

async function refreshDownloads(rerender = true): Promise<void> {
  downloadsAttempted = true;
  try {
    downloads = await api.listDownloads();
    downloadsLoaded = true;
  } catch (e) {
    toast(t("Daftar unduhan belum bisa dimuat. Coba muat ulang sebentar lagi."), "error");
  }
  if (rerender && (view === "downloads" || view === "home")) renderContent();
}

function downloadsView(): string {
  lists["downloads"] = downloads.map((d) => d.song);
  const total = downloads.reduce((n, d) => n + d.sizeBytes, 0);
  const activeRows = [...activeDownloads.values()]
    .filter((p) => !downloads.some((d) => d.song.videoId === p.videoId))
    .map(
      (p) => `<div class="song-row">
        <div class="row-thumb thumb-fallback">${icon("download", 20)}</div>
        <div class="row-main">
          <div class="row-title">${esc(findSongAnywhere(p.videoId)?.title ?? p.videoId)}</div>
          <div class="row-progress"><div class="progress-track"><div class="progress-fill" data-dl-fill="${esc(p.videoId)}" style="width:${Math.min(100, Math.max(0, p.percent))}%"></div></div>
          <span class="small muted" data-dl-label="${esc(p.videoId)}">${esc(downloadStatusLabel(p))}</span></div>
        </div>
      </div>`,
    )
    .join("");
  return `<div class="page">
    <header class="page-head row-head">
      <div><h1>${t("Unduhan")}</h1><p class="muted">${esc(t("{n} lagu · total {size} · bisa diputar tanpa internet.", { n: downloads.length, size: fmtBytes(total) }))}</p></div>
      <div class="head-actions">
        <button class="btn btn-soft" data-action="downloads-play-all" ${downloads.length === 0 ? "disabled" : ""}>${icon("play", 16)} ${t("Putar semua")}</button>
        <button class="btn btn-ghost" data-action="downloads-refresh">${icon("refresh", 16)} ${t("Muat ulang")}</button>
      </div>
    </header>
    ${activeRows ? `<section><div class="section-head"><h2>${t("Sedang mengunduh")}</h2></div><div class="song-list">${activeRows}</div></section>` : ""}
    ${
      downloads.length === 0
        ? emptyState("download", t("Belum ada unduhan"), t("Tekan ikon unduh pada lagu mana pun untuk menyimpannya dan memutarnya offline."))
        : `<div class="song-list">${downloads
            .map((d, i) =>
              songRow(d.song, {
                list: "downloads",
                index: i,
                downloaded: true,
                deleteDownload: true,
                extraBadge: `${fmtBytes(d.sizeBytes)}${d.hasLyrics ? ` · ${t("Lirik offline")}` : ""}`,
              }),
            )
            .join("")}</div>
           <p class="muted small">${t("Menghapus unduhan hanya menghapus file offline-nya; lagu tetap ada di playlist dan riwayat.")}</p>`
    }
  </div>`;
}

// ---------------------------------------------------------------------------
// View: Statistik
// ---------------------------------------------------------------------------

function statsView(): string {
  const totalPlays = state.history.reduce((n, e) => n + e.playCount, 0);
  const totalSeconds = state.history.reduce((n, e) => n + e.playCount * e.song.durationSeconds, 0);
  const totalMinutes = Math.round(totalSeconds / 60);
  const topSongs = [...state.history]
    .sort((a, b) => b.playCount - a.playCount || b.lastPlayedAt - a.lastPlayedAt)
    .slice(0, 10);
  lists["stats-top"] = topSongs.map((e) => e.song);

  const artistPlays = new Map<string, number>();
  for (const e of state.history) {
    artistPlays.set(e.song.artist, (artistPlays.get(e.song.artist) ?? 0) + e.playCount);
  }
  const topArtists = [...artistPlays.entries()].sort((a, b) => b[1] - a[1]).slice(0, 8);
  const maxArtist = topArtists[0]?.[1] ?? 1;

  const hours = new Array<number>(24).fill(0);
  for (const e of state.history) {
    for (const ts of e.plays) hours[new Date(ts).getHours()] += 1;
  }
  const maxHour = Math.max(1, ...hours);
  const favHour = hours.indexOf(Math.max(...hours));
  const hasHourData = hours.some((n) => n > 0);

  if (state.history.length === 0) {
    return `<div class="page">
      <header class="page-head"><h1>${t("Statistik")}</h1><p class="muted">${t("Kebiasaan mendengarmu, dari riwayat di perangkat ini.")}</p></header>
      ${emptyState("chart", t("Belum ada data"), t("Putar beberapa lagu dulu — statistiknya muncul di sini."))}
    </div>`;
  }

  return `<div class="page">
    <header class="page-head row-head">
      <div><h1>${t("Statistik")}</h1><p class="muted">${esc(t("Dari riwayat putar di perangkat ini (maks {n} lagu terakhir).", { n: MAX_HISTORY }))}</p></div>
      <div class="head-actions">
        <button class="btn btn-primary" data-action="recap-download">${icon("image", 16)} ${t("Unduh ringkasan dengarmu (gambar)")}</button>
        <button class="btn btn-soft" data-action="recap-copy">${icon("copy", 16)} ${t("Salin ringkasan dengarmu")}</button>
      </div>
    </header>
    ${Object.values(state.skipStats).reduce((n, x) => n + x.count, 0) > 0
      ? `<p class="muted small">${esc(t("{n} lagu dilewati cepat (kurang dari 10 detik) — Mix belajar dari itu.", { n: Object.values(state.skipStats).reduce((n, x) => n + x.count, 0) }))}</p>`
      : ""}
    <div class="summary-grid">
      <div class="summary-card static"><span class="summary-icon">${icon("clock", 24)}</span>
        <span class="summary-main"><span class="summary-title">${esc(t("{n} menit", { n: totalMinutes.toLocaleString(localeTag()) }))}</span>
        <span class="muted small">${t("total waktu mendengar (perkiraan dari durasi × kali putar)")}</span></span></div>
      <div class="summary-card static"><span class="summary-icon">${icon("play", 24)}</span>
        <span class="summary-main"><span class="summary-title">${esc(t("{n} kali putar", { n: totalPlays.toLocaleString(localeTag()) }))}</span>
        <span class="muted small">${esc(t("{n} lagu berbeda", { n: state.history.length }))}</span></span></div>
      <div class="summary-card static"><span class="summary-icon">${icon("heart", 24)}</span>
        <span class="summary-main"><span class="summary-title">${esc(t("{n} lagu disukai", { n: likedPlaylist().songs.length }))}</span>
        <span class="muted small">${esc(t("{n} playlist buatanmu", { n: state.playlists.length - 1 }))}</span></span></div>
      <div class="summary-card static"><span class="summary-icon">${icon("chart", 24)}</span>
        <span class="summary-main"><span class="summary-title">${esc(hasHourData ? t("Jam {hour}.00", { hour: String(favHour).padStart(2, "0") }) : "—")}</span>
        <span class="muted small">${t("jam favoritmu mendengar")}</span></span></div>
    </div>

    <section>
      <div class="section-head"><h2>${t("Jam favorit")}</h2><span class="muted small">${t("jumlah putar per jam (waktu setempat)")}</span></div>
      ${
        hasHourData
          ? `<div class="hour-chart">${hours
              .map(
                (n, h) => `<div class="hour-col" title="${esc(t("Jam {hour}.00 — {n} kali putar", { hour: String(h).padStart(2, "0"), n }))}">
                  <div class="hour-bar ${h === favHour && n > 0 ? "fav" : ""}" style="height:${Math.max(3, (n / maxHour) * 100)}%"></div>
                  <span class="hour-label">${h % 3 === 0 ? String(h).padStart(2, "0") : ""}</span>
                </div>`,
              )
              .join("")}</div>`
          : `<p class="muted">${t("Belum ada cap waktu putar yang cukup.")}</p>`
      }
    </section>

    <div class="stats-columns">
      <section>
        <div class="section-head"><h2>${t("Lagu teratas")}</h2></div>
        <div class="song-list">${topSongs
          .map((e, i) => songRow(e.song, { list: "stats-top", index: i, extraBadge: `${e.playCount}×` }))
          .join("")}</div>
      </section>
      <section>
        <div class="section-head"><h2>${t("Artis teratas")}</h2></div>
        <div class="artist-list">${topArtists
          .map(
            ([artist, plays], i) => `<div class="artist-row">
              <span class="artist-rank">${i + 1}</span>
              <span class="artist-main"><span class="artist-name">${esc(artist)}</span>
              <span class="progress-track slim"><span class="progress-fill" style="width:${(plays / maxArtist) * 100}%"></span></span></span>
              <span class="muted small">${plays}×</span>
            </div>`,
          )
          .join("")}</div>
      </section>
    </div>
  </div>`;
}


// ---------------------------------------------------------------------------
// Recap Wrapped (0.2.0): kartu 1080x1350, desain sama dengan Android
// renderStatsCardBitmap (StatsScreen.kt). Digambar di canvas, bisa
// diunduh PNG / disalin ke clipboard untuk dibagikan ke sosmed.
// ---------------------------------------------------------------------------

interface RecapData {
  periodLabel: string;
  totalMinutes: number;
  totalPlays: number;
  topSong: { song: Song; plays: number } | null;
  topArtist: { artist: string; plays: number } | null;
  favoriteHour: number | null;
}

function recapData(): RecapData {
  const totalPlays = state.history.reduce((n, e) => n + e.playCount, 0);
  const totalMinutes = Math.round(
    state.history.reduce((n, e) => n + e.playCount * e.song.durationSeconds, 0) / 60,
  );
  const top = [...state.history].sort(
    (a, b) => b.playCount - a.playCount || b.lastPlayedAt - a.lastPlayedAt,
  )[0];
  const artistPlays = new Map<string, number>();
  for (const e of state.history) {
    artistPlays.set(e.song.artist, (artistPlays.get(e.song.artist) ?? 0) + e.playCount);
  }
  const topArtistEntry = [...artistPlays.entries()].sort((a, b) => b[1] - a[1])[0];
  const hours = new Array<number>(24).fill(0);
  for (const e of state.history) for (const ts of e.plays) hours[new Date(ts).getHours()] += 1;
  const fav = Math.max(...hours);
  return {
    periodLabel: t("Sepanjang waktu"),
    totalMinutes,
    totalPlays,
    topSong: top ? { song: top.song, plays: top.playCount } : null,
    topArtist: topArtistEntry ? { artist: topArtistEntry[0], plays: topArtistEntry[1] } : null,
    favoriteHour: fav > 0 ? hours.indexOf(fav) : null,
  };
}

function loadImage(url: string, timeoutMs = 2500): Promise<HTMLImageElement | null> {
  return new Promise((resolve) => {
    const img = new Image();
    img.crossOrigin = "anonymous";
    const timer = window.setTimeout(() => resolve(null), timeoutMs);
    img.onload = () => { window.clearTimeout(timer); resolve(img); };
    img.onerror = () => { window.clearTimeout(timer); resolve(null); };
    img.src = url;
  });
}

async function renderRecapCanvas(data: RecapData): Promise<HTMLCanvasElement> {
  const W = 1080, H = 1350, M = 72, CW = W - M * 2;
  const canvas = document.createElement("canvas");
  canvas.width = W; canvas.height = H;
  const ctx = canvas.getContext("2d")!;
  const cyan = "#22d3ee", teal = "#2dd4bf", mint = "#5eead4", green = "#9be15d";
  const white = "#f2f7f3", muted = "#a9c6bc";
  const font = (size: number, bold = false) =>
    `${bold ? "700" : "400"} ${size}px "Segoe UI", system-ui, -apple-system, Arial, sans-serif`;
  const rr = (x: number, y: number, w: number, h: number, r: number) => {
    ctx.beginPath();
    ctx.roundRect(x, y, w, h, r);
  };
  const ellipsize = (text: string, maxW: number): string => {
    const clean = text.trim() || "—";
    if (ctx.measureText(clean).width <= maxW) return clean;
    let cut = clean;
    while (cut && ctx.measureText(`${cut}…`).width > maxW) cut = cut.slice(0, -1).trimEnd();
    return cut ? `${cut}…` : "…";
  };
  const card = (x: number, y: number, w: number, h: number) => {
    rr(x, y, w, h, 36);
    ctx.fillStyle = "rgba(255,255,255,0.10)"; ctx.fill();
    ctx.strokeStyle = "rgba(255,255,255,0.16)"; ctx.lineWidth = 2; ctx.stroke();
  };
  const label = (text: string, x: number, y: number, size = 34) => {
    ctx.font = font(size, true); ctx.fillStyle = cyan;
    try { (ctx as unknown as { letterSpacing: string }).letterSpacing = "6px"; } catch { /* lama */ }
    ctx.fillText(text, x, y);
    try { (ctx as unknown as { letterSpacing: string }).letterSpacing = "0px"; } catch { /* lama */ }
  };

  const bg = ctx.createLinearGradient(0, 0, W, H);
  bg.addColorStop(0, "#101834"); bg.addColorStop(0.55, "#0a2430"); bg.addColorStop(1, "#06302c");
  ctx.fillStyle = bg; ctx.fillRect(0, 0, W, H);
  const glow = (cx: number, cy: number, r: number, color: string, alpha: number) => {
    ctx.globalAlpha = alpha; ctx.fillStyle = color;
    ctx.beginPath(); ctx.arc(cx, cy, r, 0, Math.PI * 2); ctx.fill(); ctx.globalAlpha = 1;
  };
  glow(990, 40, 280, cyan, 0.10); glow(-40, 1280, 340, teal, 0.09); glow(1040, 900, 200, green, 0.06);

  // Logo (geometri sama ikon aplikasi).
  const logo = await loadImage("/logo.svg", 1500);
  if (logo) { rr(M, 72, 104, 104, 23); ctx.save(); ctx.clip(); ctx.drawImage(logo, M, 72, 104, 104); ctx.restore(); }
  ctx.font = font(58, true); ctx.fillStyle = white;
  ctx.fillText("WaveList", 204, 138);
  ctx.font = font(37); ctx.fillStyle = muted;
  ctx.fillText(`${t("Ringkasan dengarmu")} · ${data.periodLabel}`, 204, 192);

  label(t("TOTAL DENGAR"), M, 302);
  const minutesText = data.totalMinutes.toLocaleString(localeTag());
  let minutesSize = 190;
  ctx.font = font(minutesSize, true);
  while (minutesSize > 72 && ctx.measureText(minutesText).width > CW) {
    minutesSize -= 10; ctx.font = font(minutesSize, true);
  }
  ctx.fillStyle = white; ctx.fillText(minutesText, M, 452);
  ctx.font = font(42); ctx.fillStyle = muted;
  ctx.fillText(t("menit dengar · {n} putaran tercatat", { n: data.totalPlays }), M, 512);

  label(t("LAGU TERATAS"), M, 596);
  card(M, 624, CW, 240);
  const artX = M + 28, artY = 654, artS = 180;
  const artwork = data.topSong?.song.thumbnailUrl
    ? await loadImage(data.topSong.song.thumbnailUrl) : null;
  if (artwork) {
    ctx.save(); rr(artX, artY, artS, artS, 28); ctx.clip();
    const side = Math.min(artwork.width, artwork.height);
    ctx.drawImage(artwork, (artwork.width - side) / 2, (artwork.height - side) / 2, side, side, artX, artY, artS, artS);
    ctx.restore();
  } else {
    const g = ctx.createLinearGradient(artX, artY, artX + artS, artY + artS);
    g.addColorStop(0, cyan); g.addColorStop(1, green);
    rr(artX, artY, artS, artS, 28); ctx.fillStyle = g; ctx.fill();
    const initial = (data.topSong?.song.title.trim()[0] ?? "♪").toUpperCase();
    ctx.font = font(84, true); ctx.fillStyle = "#08201c";
    ctx.fillText(initial, artX + (artS - ctx.measureText(initial).width) / 2, artY + artS / 2 + 30);
  }
  const textX = artX + artS + 32, textW = W - M - 28 - textX;
  ctx.font = font(48, true); ctx.fillStyle = white;
  ctx.fillText(ellipsize(data.topSong?.song.title ?? t("Belum ada lagu teratas"), textW), textX, 716);
  ctx.font = font(40); ctx.fillStyle = muted;
  ctx.fillText(ellipsize(data.topSong?.song.artist ?? "", textW), textX, 770);
  if (data.topSong) {
    ctx.font = font(36, true); ctx.fillStyle = green;
    ctx.fillText(t("{n}× diputar", { n: data.topSong.plays }), textX, 822);
  }

  const halfW = (CW - 24) / 2, rightX = M + halfW + 24;
  card(M, 916, halfW, 190); card(rightX, 916, halfW, 190);
  label(t("ARTIS TERATAS"), M + 28, 968, 30);
  ctx.font = font(52, true); ctx.fillStyle = white;
  ctx.fillText(ellipsize(data.topArtist?.artist ?? "—", halfW - 56), M + 28, 1034);
  ctx.font = font(34); ctx.fillStyle = muted;
  ctx.fillText(data.topArtist ? t("{n}× diputar", { n: data.topArtist.plays }) : t("belum ada data"), M + 28, 1080);
  label(t("JAM FAVORIT"), rightX + 28, 968, 30);
  ctx.font = font(52, true); ctx.fillStyle = white;
  ctx.fillText(data.favoriteHour !== null ? `${String(data.favoriteHour).padStart(2, "0")}.00` : "—", rightX + 28, 1034);
  ctx.font = font(34); ctx.fillStyle = muted;
  ctx.fillText(ellipsize(data.favoriteHour !== null ? t("paling sering dengar") : t("belum ada data"), halfW - 56), rightX + 28, 1080);

  const heights = [26,44,62,38,74,52,30,66,88,48,34,70,56,92,42,28,64,80,50,36,72,58,40,84,46,30,68,54,90,44,32,62,76,48,36,58];
  const colors = [cyan, teal, mint, green];
  const barW = 14, gap = (CW - heights.length * barW) / (heights.length - 1);
  heights.forEach((h, i) => {
    ctx.globalAlpha = 0.43; ctx.fillStyle = colors[i % colors.length];
    rr(M + i * (barW + gap), 1218 - h, barW, h, barW / 2); ctx.fill();
  });
  ctx.globalAlpha = 1;
  ctx.font = font(34, true); ctx.fillStyle = white;
  ctx.fillText(`WaveList · ${t("dengarkan musikmu")}`, M, 1296);
  ctx.font = font(26); ctx.fillStyle = muted;
  const note = t("dari riwayat di perangkat ini");
  ctx.fillText(note, W - M - ctx.measureText(note).width, 1296);
  return canvas;
}

function recapBlob(canvas: HTMLCanvasElement): Promise<Blob> {
  return new Promise((resolve, reject) =>
    canvas.toBlob((b) => (b ? resolve(b) : reject(new Error(t("gambar ringkasan belum bisa dibuat")))), "image/png"));
}

async function downloadRecap(): Promise<void> {
  try {
    const canvas = await renderRecapCanvas(recapData());
    const blob = await recapBlob(canvas);
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url; a.download = "wavelist-recap.png"; a.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 4000);
    toast(t("Gambar ringkasan dengarmu terunduh — siap dibagikan."), "success");
  } catch (e) {
    toast(t("Gambar ringkasan dengarmu belum bisa dibuat. Coba lagi sebentar lagi."), "error");
  }
}

async function copyRecap(): Promise<void> {
  try {
    const canvas = await renderRecapCanvas(recapData());
    const blob = await recapBlob(canvas);
    await navigator.clipboard.write([new ClipboardItem({ "image/png": blob })]);
    toast(t("Ringkasan dengarmu disalin — tempel di chat atau media sosial favoritmu."), "success");
  } catch (e) {
    toast(t("Ringkasan dengarmu belum bisa disalin. Coba tombol Unduh ringkasan dengarmu (gambar)."), "error");
  }
}

// ---------------------------------------------------------------------------
// View: Pengaturan
// ---------------------------------------------------------------------------

function qualityOptions(selected: Quality | null, allowFollow: boolean): string {
  const follow = allowFollow
    ? `<option value="" ${selected === null ? "selected" : ""}>${esc(t("Ikuti kualitas putar online"))}</option>`
    : "";
  return (
    follow +
    (Object.keys(QUALITY_LABEL) as Quality[])
      .map(
        (q) =>
          `<option value="${q}" ${selected === q ? "selected" : ""}>${esc(t(QUALITY_LABEL[q]))} — ${esc(t(QUALITY_DESC[q]))}</option>`,
      )
      .join("")
  );
}

function importStatusLabel(row: ImportRow): { text: string; cls: string } {
  switch (row.status) {
    case "pending":
      return { text: t("Menunggu"), cls: "muted" };
    case "searching":
      return { text: t("Mencocokkan…"), cls: "accent" };
    case "matched":
      return { text: row.song ? t("Cocok: {title} — {artist}", { title: row.song.title, artist: row.song.artist }) : t("Cocok"), cls: "success" };
    case "duplicate":
      return { text: row.noteKey ? t(row.noteKey) : t("Duplikat, dilewati"), cls: "muted" };
    case "failed":
      return { text: row.noteKey ? t(row.noteKey) : t("Tidak ketemu yang cukup cocok"), cls: "error" };
  }
}

// Impor playlist + cadangan (0.5.0): pindah dari Pengaturan ke
// tab Playlist — urusan playlist tinggal bersama playlist-nya.
function playlistToolsHtml(): string {
  const matched = importRows.filter((r) => r.status === "matched").length;
  const doneCount = importRows.filter((r) => r.status !== "pending" && r.status !== "searching").length;
  return `<div class="playlist-tools">
    <section class="settings-card">
      <h2>${t("Impor playlist dari tautan")}</h2>
      <p class="muted">${t("Tempel tautan playlist Spotify atau YouTube. Tiap lagu dicocokkan satu per satu; yang tidak ketemu akan ditandai dengan jelas.")}</p>
      <div class="import-link-row">
        <input id="import-link" class="text-input" type="text" aria-label="${esc(t("Tautan playlist"))}" placeholder="${esc(t("https://open.spotify.com/playlist/… atau https://youtube.com/playlist?list=…"))}" autocomplete="off" spellcheck="false" ${importPhase === "fetching" || importPhase === "matching" ? "disabled" : ""} />
        ${
          importPhase === "matching"
            ? `<button class="btn btn-soft danger" data-action="import-cancel">${t("Batalkan")}</button>`
            : `<button class="btn btn-primary" data-action="import-start" ${importPhase === "fetching" ? "disabled" : ""}>
                 ${importPhase === "fetching" ? `<span class="spinner"></span> ${esc(t("Mengambil…"))}` : `${icon("link", 16)} ${t("Impor")}`}
               </button>`
        }
      </div>
      ${importError ? `<p class="error-line">${icon("alert", 16)} ${esc(storedErrText(importError))}</p>` : ""}
      ${
        importRows.length > 0
          ? `<div class="import-progress">
               <div class="progress-track"><div class="progress-fill" style="width:${importRows.length ? (doneCount / importRows.length) * 100 : 0}%"></div></div>
               <span class="muted small">${esc(t("{done}/{total} lagu diproses · {matched} cocok", { done: doneCount, total: importRows.length, matched }))}${importSource ? ` · ${esc(t("sumber {source}", { source: importSource }))}` : ""}${importTruncated ? ` · ${esc(t("playlist mungkin terpotong di sumbernya"))}` : ""}</span>
             </div>
             <div class="import-rows">${importRows
               .map((row) => {
                 const label = importStatusLabel(row);
                 return `<div class="import-row">
                   ${row.track.thumbnailUrl ? `<img class="queue-thumb" src="${esc(row.track.thumbnailUrl)}" alt="" width="48" height="48" loading="lazy" decoding="async" />` : `<div class="queue-thumb thumb-fallback">${icon("music", 16)}</div>`}
                   <span class="queue-meta">
                     <span class="queue-title">${esc(row.track.title)}</span>
                     <span class="queue-sub ${label.cls}">${esc(label.text)}</span>
                   </span>
                   <span class="muted small">${fmtDur(row.track.durationSeconds)}</span>
                 </div>`;
               })
               .join("")}</div>
             ${
               importPhase === "done"
                 ? `<label class="field"><span>${t("Nama playlist")}</span>
                      <input id="import-name" class="text-input" type="text" value="${esc(importName)}" maxlength="80" />
                    </label>
                    <div class="head-actions">
                      <button class="btn btn-primary" data-action="import-save" ${matched === 0 ? "disabled" : ""}>${icon("check", 16)} ${esc(t("Simpan {n} lagu sebagai playlist", { n: matched }))}</button>
                      <button class="btn btn-ghost" data-action="import-reset">${t("Buang hasil impor")}</button>
                    </div>`
                 : ""
             }`
          : ""
      }
    </section>

    <section class="settings-card">
      <h2>${t("Cadangan")}</h2>
      <p class="muted">${esc(t("Satu file cadangan berisi playlist (termasuk {name}), riwayat putar, dan pengaturan — formatnya sama dengan WaveList Android, bisa saling impor. Unduhan tidak ikut; file audio bisa diunduh lagi dari playlist-nya.", { name: t(LIKED_NAME) }))}</p>
      <div class="head-actions">
        <button class="btn btn-soft" data-action="export-backup">${icon("upload", 16)} ${t("Ekspor cadangan")}</button>
        <button class="btn btn-soft" data-action="import-backup">${icon("download", 16)} ${t("Impor cadangan")}</button>
      </div>
      <p class="muted small">${t("Impor menggabung, bukan menimpa: playlist se-nama digabung tanpa duplikat, riwayat diambil hitungan terbesarnya.")}</p>
    </section>

  </div>`;
}

function settingsView(): string {
  return `<div class="page narrow">
    <header class="page-head"><h1>${t("Pengaturan")}</h1></header>

    <section class="settings-card">
      <h2>${t("Bahasa")}</h2>
      <label class="field">
        <span>${t("Bahasa aplikasi")}</span>
        <select id="setting-ui-lang" class="select">
          <option value="system" ${uiLangPref() === "system" ? "selected" : ""}>${t("Ikuti sistem")}</option>
          <option value="id" ${uiLangPref() === "id" ? "selected" : ""}>Indonesia</option>
          <option value="en" ${uiLangPref() === "en" ? "selected" : ""}>English</option>
          <option value="zh" ${uiLangPref() === "zh" ? "selected" : ""}>中文简体</option>
        </select>
        <span class="muted small">${t("Berlaku langsung tanpa restart.")}</span>
      </label>
      <label class="field">
        <span>${t("Bahasa terjemahan lirik")}</span>
        <select id="setting-translate-target" class="select">
          <option value="follow" ${translateTargetPref() === "follow" ? "selected" : ""}>${t("Ikuti bahasa aplikasi")}</option>
          <option value="id" ${translateTargetPref() === "id" ? "selected" : ""}>Indonesia</option>
          <option value="en" ${translateTargetPref() === "en" ? "selected" : ""}>English</option>
          <option value="zh" ${translateTargetPref() === "zh" ? "selected" : ""}>中文</option>
          <option value="es" ${translateTargetPref() === "es" ? "selected" : ""}>Español</option>
          <option value="ja" ${translateTargetPref() === "ja" ? "selected" : ""}>日本語</option>
          <option value="ko" ${translateTargetPref() === "ko" ? "selected" : ""}>한국어</option>
        </select>
        <span class="muted small">${t("Bahasa tujuan tombol Terjemahan di layar lirik.")}</span>
      </label>
    </section>

    <section class="settings-card">
      <h2>${t("Tampilan")}</h2>
      <label class="field">
        <span>${t("Tema")}</span>
        <select id="setting-theme" class="select">
          <option value="dark" ${state.settings.theme === "dark" ? "selected" : ""}>${t("Gelap")}</option>
          <option value="light" ${state.settings.theme === "light" ? "selected" : ""}>${t("Terang")}</option>
          <option value="system" ${state.settings.theme === "system" ? "selected" : ""}>${t("Ikuti sistem")}</option>
        </select>
        <span class="muted small">${t("Berlaku langsung tanpa restart. Ikuti sistem menyesuaikan tema terang/gelap komputermu.")}</span>
      </label>
    </section>

    <section class="settings-card">
      <h2>${t("Kualitas audio")}</h2>
      <label class="field">
        <span>${t("Kualitas putar online")}</span>
        <select id="setting-quality" class="select">${qualityOptions(state.settings.quality, false)}</select>
        <span class="muted small">${t("Berlaku untuk lagu berikutnya yang diputar.")}</span>
      </label>
      <label class="field">
        <span>${t("Kualitas unduhan")}</span>
        <select id="setting-download-quality" class="select">${qualityOptions(state.settings.downloadQuality, true)}</select>
        <span class="muted small">${t("Untuk unduhan baru; lagu yang sudah terunduh tidak diubah.")}</span>
      </label>
    </section>

    <section class="settings-card">
      <h2>${t("Timer tidur")}</h2>
      <p class="muted">${t("Jeda musik otomatis dari tombol bulan di bilah pemutar. Di akhir, volume memudar halus lalu berhenti.")}</p>
      <label class="field">
        <span>${t("Durasi memudar")}</span>
        <select id="setting-sleep-fade" class="select">
          ${[5, 10, 20].map((v) => `<option value="${v}" ${state.settings.sleepFadeSeconds === v ? "selected" : ""}>${esc(t("{n} detik", { n: v }))}</option>`).join("")}
        </select>
        <span class="muted small">${t("Berlaku untuk timer tidur berikutnya.")}</span>
      </label>
      <div class="head-actions">
        <button class="btn btn-soft" data-action="sleep-open">${icon("moon", 16)} ${t("Atur timer tidur")}</button>
      </div>
    </section>

    <section class="settings-card">
      <h2>${t("Jendela & tray")}</h2>
      <label class="switch-row">
        <span class="switch-main">
          <span class="switch-title">${t("Tutup ke tray")}</span>
          <span class="muted small">${t("Menutup jendela menyembunyikan WaveList ke tray dan musik tetap jalan. Klik ikon tray untuk membuka lagi; untuk benar-benar keluar, pakai menu Keluar di tray. Matikan pilihan ini bila menutup jendela harus langsung keluar.")}</span>
        </span>
        <input id="setting-close-to-tray" type="checkbox" class="switch" ${state.settings.closeToTray ? "checked" : ""} />
      </label>
      <p class="muted small">${t("Ukuran dan posisi jendela diingat untuk pembukaan berikutnya. Membuka WaveList lagi saat sudah berjalan hanya memunculkan jendela yang ada.")}</p>
    </section>

    <section class="settings-card">
      <h2>${t("Bagikan aplikasi")}</h2>
      <p class="muted">${t("Kirim WaveList ke teman: salin tautan unduhannya atau buka halaman unduhan untuk memilih versi Windows, Linux, atau Android. Di Android, WaveList juga bisa dibagikan langsung sebagai file aplikasi (APK) lewat Quick Share.")}</p>
      <div class="head-actions">
        <button class="btn btn-primary" data-action="share-copy-link">${icon("copy", 16)} ${t("Salin tautan unduhan")}</button>
        <button class="btn btn-soft" data-action="share-open-release">${icon("globe", 16)} ${t("Buka halaman unduhan")}</button>
      </div>
      <p class="muted small share-url">${RELEASES_URL}</p>
    </section>

    <section class="settings-card">
      <h2>${t("Pembaruan")}</h2>
      ${
        pendingUpdate
          ? `<p>${t("Versi baru <strong>v{version}</strong> tersedia", { version: esc(pendingUpdate.version) })}${appVersion ? ` ${esc(t("(sekarang v{version})", { version: appVersion }))}` : ""}.</p>
             ${pendingUpdate.notes ? `<p class="muted small update-notes">${esc(pendingUpdate.notes)}</p>` : ""}
             <div class="head-actions">
               <button class="btn btn-primary" data-action="download-update" ${updateDownloading ? "disabled" : ""}>
                 ${updateDownloading ? `<span class="spinner"></span> ${esc(updateDownloadLabel())}` : `${icon("download", 16)} ${t("Unduh installer")}`}
               </button>
             </div>
             ${updateDownloading ? `<div class="import-progress"><span class="progress-track"><span class="progress-fill" style="width:${updateDownloadPercent ?? 0}%"></span></span><span class="muted small">${esc(updateDownloadLabel())}</span></div>` : ""}`
          : `<p class="muted">${esc(updateCheckNote ? t(updateCheckNote.key, updateCheckNote.params) : t("Periksa apakah ada versi WaveList Desktop yang lebih baru."))}</p>
             <div class="head-actions">
               <button class="btn btn-soft" data-action="check-update">${icon("refresh", 16)} ${t("Cek pembaruan")}</button>
             </div>`
      }
      <label class="switch-row">
        <span class="switch-main">
          <span class="switch-title">${t("Periksa pembaruan otomatis")}</span>
          <span class="muted small">${t("Pemeriksaan otomatis paling sering 1x/6 jam agar hemat kuota. Pemberitahuan hanya di dalam aplikasi; installer hanya diunduh saat kamu menekan tombolnya.")}</span>
        </span>
        <input id="setting-auto-update" type="checkbox" class="switch" ${state.settings.autoUpdateCheck ? "checked" : ""} />
      </label>
      <p class="muted small">${esc(state.updateLastCheckAt > 0 ? t("Terakhir diperiksa: {time}", { time: new Date(state.updateLastCheckAt).toLocaleString(localeTag()) }) : t("Belum pernah diperiksa."))}</p>
    </section>

    <section class="settings-card">
      <h2>${t("Penyimpanan & data")}</h2>
      ${storageInfo
        ? `<div class="storage-rows">
             <div class="storage-row"><span>${t("Unduhan offline")}</span><span class="muted">${esc(t("{n} lagu", { n: storageInfo.downloadsCount }))} · ${fmtBytes(storageInfo.downloadsBytes)}</span></div>
             <div class="storage-row"><span>${t("Cache")}</span><span class="muted">${fmtBytes(storageInfo.cacheBytes)}</span></div>
             <div class="storage-row"><span>${t("Total data WaveList")}</span><span class="muted">${fmtBytes(storageInfo.totalBytes)}</span></div>
           </div>`
        : `<p class="muted">${t("Menghitung ukuran penyimpanan…")}</p>`}
      <p class="muted small">${t("Cache berisi terjemahan lirik dan unduhan yang belum selesai; menghapusnya aman dan tidak menyentuh playlist, riwayat, atau lagu yang sudah terunduh.")}</p>
      <div class="head-actions">
        <button class="btn btn-soft" data-action="clear-cache" ${storageBusy || !storageInfo || storageInfo.cacheBytes === 0 ? "disabled" : ""}>${icon("trash", 16)} ${t("Hapus cache")}</button>
        <button class="btn btn-soft danger" data-action="clear-all-data" ${storageBusy ? "disabled" : ""}>${icon("trash", 16)} ${t("Hapus semua data")}</button>
      </div>
    </section>

    <section class="settings-card">
      <h2>${t("Tersembunyi dari Mix & radio")}</h2>
      <p class="muted">${t("Lagu dan artis yang kamu sembunyikan tidak muncul di Mix Harian dan radio terkait. Playlist, riwayat, dan pencarian tidak terpengaruh.")}</p>
      ${
        state.hiddenSongs.length === 0 && state.hiddenArtists.length === 0
          ? `<p class="muted small">${t("Belum ada yang disembunyikan. Pakai tombol sembunyikan pada lagu di Mix atau daftar lagu.")}</p>`
          : `<div class="import-rows">
              ${state.hiddenSongs.map((id) => {
                const song = findSongAnywhere(id);
                return `<div class="import-row"><span class="queue-meta">
                  <span class="queue-title">${esc(song?.title ?? id)}</span>
                  <span class="queue-sub muted">${esc(song?.artist ?? "")}</span></span>
                  <button class="btn btn-ghost small" data-action="unhide-song" data-video="${esc(id)}">${t("Tampilkan lagi")}</button></div>`;
              }).join("")}
              ${state.hiddenArtists.map((key) => `<div class="import-row"><span class="queue-meta">
                  <span class="queue-title">${esc(key)}</span>
                  <span class="queue-sub muted">${t("artis")}</span></span>
                  <button class="btn btn-ghost small" data-action="unhide-artist" data-artist="${esc(key)}">${t("Tampilkan lagi")}</button></div>`).join("")}
            </div>
            <div class="head-actions">
              <button class="btn btn-soft" data-action="clear-hidden">${t("Tampilkan semuanya lagi")}</button>
            </div>`
      }
    </section>

    <section class="settings-card about">
      <img src="/logo.svg" alt="${esc(t("Logo WaveList"))}" class="about-logo" />
      <div>
        <h2>${t("Tentang WaveList")}</h2>
        <p class="muted">${t("Pemutar musik ringan untuk Windows dan Linux, pasangan WaveList Android. Cari, putar, unduh untuk didengar tanpa internet, dan ikuti lirik tersinkron — gratis, tanpa iklan, tanpa akun.")}</p>
        <p class="muted small">${esc(t("Dibuat oleh IlwanLabs · Versi {version}", { version: appVersion || "0.5.0" }))}</p>
        <p class="muted small">${t("© IlwanLabs. Gratis untuk penggunaan pribadi.")}</p>
        <div class="head-actions">
          <button class="btn btn-soft" data-action="about-open-repo">${icon("globe", 16)} ${t("Buka halaman proyek")}</button>
          <button class="btn btn-soft" data-action="about-open-issues">${icon("alert", 16)} ${t("Laporkan masalah")}</button>
        </div>
        <p class="muted small share-url">${REPO_URL}</p>
      </div>
    </section>

    <section class="settings-card">
      <h2>${t("Privasi")}</h2>
      <p class="muted">${t("WaveList tidak punya akun dan tidak mengumpulkan analitik atau pelacakan. Playlist, lagu disukai, riwayat dengar, unduhan, dan pengaturan tersimpan di perangkat ini.")}</p>
      <p class="muted">${t("Agar bisa bekerja, aplikasi menghubungi layanan lain: kata pencarian dan permintaan lagu dikirim ke YouTube Music; judul lagu dan nama artis dikirim ke LRCLIB untuk mencari lirik; saat kamu menekan Terjemahan, baris lirik dikirim ke layanan terjemahan; dan pemeriksaan pembaruan menghubungi GitHub. Layanan tersebut dapat melihat alamat IP perangkatmu, seperti koneksi internet pada umumnya.")}</p>
      <p class="muted">${t("Cadangan hanya dibuat saat kamu mengekspornya sendiri. File itu berisi playlist, riwayat, dan pengaturanmu — simpan dan bagikan dengan hati-hati.")}</p>
    </section>

    <section class="settings-card">
      <h2>${t("Penafian")}</h2>
      <p class="muted">${t("WaveList adalah aplikasi independen dan tidak resmi, tidak berafiliasi dengan YouTube, YouTube Music, Spotify, atau Google. Musik dan lirik berasal dari layanan pihak ketiga dan haknya milik pemilik masing-masing. Menggunakan klien tidak resmi dapat melanggar ketentuan layanan tersebut; gunakan untuk keperluan pribadi dan atas risikomu sendiri. WaveList disediakan apa adanya, tanpa jaminan akan selalu berfungsi.")}</p>
    </section>
  </div>`;
}

// ---------------------------------------------------------------------------
// View: Bantuan / FAQ (Tahap B) — jawaban dalam aplikasi, 3 bahasa.
// <details>/<summary> bawaan: bisa dibuka dengan keyboard dan
// dibaca pembaca layar tanpa JS tambahan.
// ---------------------------------------------------------------------------

function helpView(): string {
  const faq: [string, string][] = [
    ["Apakah WaveList perlu akun?",
     "Tidak. Buka aplikasi, cari lagu, langsung putar. Playlist, lagu disukai, riwayat, dan unduhan tersimpan di komputermu."],
    ["Kenapa lagu tidak bunyi atau gagal diputar?",
     "Periksa koneksi internetmu, lalu coba lagi. Bila satu lagu tetap gagal, coba lagu lain — kadang lagu tertentu dibatasi layanan musiknya. Unduhan yang sudah tersimpan tetap bisa diputar tanpa internet."],
    ["Bagaimana cara mendengar tanpa internet?",
     "Tekan ikon unduh pada lagu, tunggu sampai selesai, lalu buka menu Unduhan. Lagu di sana bisa diputar offline, termasuk liriknya bila tersedia."],
    ["Bisakah playlist Spotify atau YouTube saya dipindahkan?",
     "Bisa. Buka Playlist → Impor playlist dari tautan, tempel tautannya, lalu simpan hasil yang cocok sebagai playlist baru. Lagu yang tidak ketemu ditandai dengan jelas."],
    ["Kalau ganti komputer, playlist saya hilang?",
     "Tidak harus. Di Playlist → Cadangan, ekspor file cadangan lalu impor di komputer baru — formatnya sama dengan WaveList Android. File audio unduhan tidak ikut, tetapi bisa diunduh lagi dari playlist-nya."],
    ["Bagaimana cara memperbarui WaveList?",
     "WaveList memeriksa pembaruan secara otomatis paling sering 1x/6 jam dan memberi tahu bila ada versi baru; pemeriksaan otomatis bisa dimatikan di Pengaturan → Pembaruan. Kamu juga bisa memeriksanya sendiri di sana, lalu mengunduh installer resminya."],
    ["Bisakah mengontrol musik dari tray atau keyboard?",
     "Bisa. Menutup jendela menyembunyikan WaveList ke tray dan musik tetap jalan; klik ikon tray untuk membuka lagi, atau pakai menu tray untuk Putar/Jeda, Berikutnya, Sebelumnya, Buka WaveList, dan Keluar. Perilaku tutup ini bisa diubah di Pengaturan → Jendela & tray. Tombol media di keyboard juga bekerja, dan tombol Spasi memutar/menjeda saat fokus tidak berada di tombol atau kolom isian."],
    ["Kenapa lirik tidak muncul?",
     "Tidak semua lagu punya lirik di sumber liriknya. Coba tombol Cari lirik lagi, atau putar lagu lain. Bila lirik tersedia, kamu bisa menerjemahkannya dan menampilkan cara baca huruf Latin dari layar lirik."],
    ["Apakah data saya dikirim ke mana-mana?",
     "Playlist dan riwayatmu tersimpan lokal, dan WaveList tidak memakai pelacakan. Agar bisa bekerja, pencarian dan permintaan lagu dikirim ke layanan musik, dan judul lagu dikirim ke layanan lirik. Rinciannya ada di Pengaturan → Privasi."],
    ["Apakah WaveList aplikasi resmi YouTube?",
     "Bukan. WaveList adalah aplikasi independen dan tidak berafiliasi dengan YouTube, YouTube Music, Spotify, atau Google. Musik dan lirik berasal dari layanan pihak ketiga dan haknya milik pemilik masing-masing; gunakan untuk keperluan pribadi dan atas risikomu sendiri."],
  ];
  return `<div class="page narrow">
    <header class="page-head">
      <h1>${t("Bantuan & pertanyaan umum")}</h1>
      <p class="muted">${t("Jawaban singkat untuk hal yang paling sering ditanyakan.")}</p>
    </header>
    <section class="settings-card">
      <div class="head-actions">
        <button class="btn btn-primary" data-action="onboarding-open">${icon("play", 16)} ${t("Lihat layar sambutan lagi")}</button>
        <button class="btn btn-soft" data-action="about-open-issues">${icon("alert", 16)} ${t("Laporkan masalah")}</button>
        <button class="btn btn-soft" data-action="about-open-repo">${icon("globe", 16)} ${t("Buka halaman proyek")}</button>
      </div>
    </section>
    <section class="settings-card">
      ${faq.map(([q, a]) => `<details class="faq-item">
        <summary>${esc(t(q))}</summary>
        <p class="muted">${esc(t(a))}</p>
      </details>`).join("")}
    </section>
    <section class="settings-card">
      <h2>${t("Pintasan keyboard")}</h2>
      <ul class="shortcut-list muted">
        <li>${t("Spasi — Putar/Jeda (saat fokus tidak berada di tombol atau kolom isian)")}</li>
        <li>${t("Panah kiri/kanan — mundur/maju 10 detik")}</li>
        <li>${t("Panah atas/bawah — volume naik/turun")}</li>
        <li>${t("Ctrl+F — cari cepat di bilah samping")}</li>
        <li>${t("L — buka/tutup pemutar layar penuh")}</li>
        <li>${t("M — bisukan/bunyikan suara")}</li>
        <li>${t("N — lagu berikutnya · P — lagu sebelumnya")}</li>
        <li>${t("Klik kanan lagu — menu putar berikutnya, antrean, playlist, unduh, dan lainnya")}</li>
        <li>${t("Esc — tutup dialog, pemutar, atau antrean")}</li>
      </ul>
    </section>
  </div>`;
}

// --- Impor playlist: fetch -> cocokkan per lagu (cermin perilaku Android) ---

async function startPlaylistImport(link: string): Promise<void> {
  const trimmed = link.trim();
  if (!trimmed) {
    importError = { key: "Tempel tautan playlist-nya dulu, ya." };
    renderContent();
    return;
  }
  importError = null;
  importCancelled = false;
  importRows = [];
  importPhase = "fetching";
  renderContent();
  let fetched: FetchedPlaylist;
  try {
    fetched = await api.fetchPlaylist(trimmed);
  } catch (e) {
    importPhase = "idle";
    importError = rawErr(e);
    renderContent();
    return;
  }
  importName = fetched.name || t("Playlist impor");
  importSource = fetched.source || "";
  importTruncated = fetched.maybeTruncated === true;
  importRows = (fetched.tracks ?? []).map((track) => ({
    track: {
      title: track.title ?? "",
      artist: track.artist ?? "",
      durationSeconds: track.durationSeconds ?? 0,
      videoId: track.videoId || null,
      thumbnailUrl: track.thumbnailUrl || null,
    },
    status: "pending" as ImportStatus,
    song: null,
    noteKey: "",
  }));
  importPhase = "matching";
  renderContent();

  const seen = new Set<string>();
  for (let i = 0; i < importRows.length; i++) {
    if (importCancelled) break;
    const row = importRows[i];
    row.status = "searching";
    if (view === "playlists") renderContent();
    const directId = row.track.videoId;
    if (directId) {
      // YouTube: lagunya memang itu, tanpa pencarian ulang.
      const song: Song = {
        videoId: directId,
        title: row.track.title,
        artist: row.track.artist,
        album: null,
        durationSeconds: row.track.durationSeconds,
        thumbnailUrl: row.track.thumbnailUrl,
      };
      if (seen.has(directId)) {
        row.status = "duplicate";
        row.song = song;
        row.noteKey = "Lagu yang sama sudah ada di playlist ini";
      } else {
        seen.add(directId);
        row.status = "matched";
        row.song = song;
      }
      continue;
    }
    if (i > 0) await sleep(350); // jeda sopan antar pencarian
    if (importCancelled) break;
    let found: Song | null = null;
    try {
      const candidates = await api.searchSongs(`${row.track.title} ${row.track.artist}`);
      found = await api.matchTrack(row.track, candidates);
    } catch {
      found = null;
    }
    if (!found) {
      row.status = "failed";
      row.noteKey = "Tidak ketemu yang cukup cocok";
    } else if (seen.has(found.videoId)) {
      row.status = "duplicate";
      row.song = found;
      row.noteKey = "Hasil cocoknya lagu yang sama dengan lagu lain";
    } else {
      seen.add(found.videoId);
      row.status = "matched";
      row.song = found;
    }
  }
  if (importCancelled) {
    for (const row of importRows) {
      if (row.status === "searching" || row.status === "pending") {
        row.status = "failed";
        row.noteKey = "Dibatalkan sebelum sempat dicocokkan";
      }
    }
  }
  importPhase = "done";
  if (view === "playlists") renderContent();
  const matched = importRows.filter((r) => r.status === "matched").length;
  toast(
    t("Impor selesai: {matched} dari {total} lagu cocok.", { matched, total: importRows.length }),
    matched > 0 ? "success" : "error",
  );
}

function saveImportedPlaylist(name: string): void {
  const songs = importRows
    .filter((r) => r.status === "matched" && r.song)
    .map((r) => r.song as Song);
  if (songs.length === 0) return;
  const finalName = name.trim() || importName || t("Playlist impor");
  const existing = state.playlists.find(
    (p) => !p.liked && p.name.toLowerCase() === finalName.toLowerCase(),
  );
  if (existing) {
    const known = new Set(existing.songs.map((s) => s.videoId));
    const fresh = songs.filter((s) => !known.has(s.videoId));
    existing.songs = [...existing.songs, ...fresh];
    toast(
      t("Digabung ke playlist “{name}”: {fresh} lagu baru ({existing} sudah ada).", {
        name: existing.name, fresh: fresh.length, existing: songs.length - fresh.length,
      }),
      "success",
    );
    openPlaylistId = existing.id;
  } else {
    const playlist: Playlist = { id: uid("pl"), name: finalName, liked: false, songs };
    state.playlists.push(playlist);
    toast(t("Playlist “{name}” dibuat dengan {n} lagu.", { name: finalName, n: songs.length }), "success");
    openPlaylistId = playlist.id;
  }
  persist(true);
  importPhase = "idle";
  importRows = [];
  importError = null;
  view = "playlists";
  renderAll();
}

// --- Cadangan format Android wavelist-backup v1 ---

function buildBackup(): unknown {
  return {
    format: "wavelist-backup",
    version: 1,
    exportedAt: Date.now(),
    app: "WaveList",
    playlists: state.playlists.map((p) => ({
      id: p.id,
      name: p.name,
      liked: p.liked,
      songs: p.songs,
    })),
    history: state.history.map((e) => ({
      song: e.song,
      lastPlayedAt: e.lastPlayedAt,
      playCount: e.playCount,
      plays: e.plays,
    })),
    hiddenSongs: state.hiddenSongs,
    hiddenArtists: state.hiddenArtists,
    mixMemory: state.mixMemory,
    skipStats: state.skipStats,
    settings: {
      quality: backupQuality(state.settings.quality),
      downloadQuality: state.settings.downloadQuality
        ? backupQuality(state.settings.downloadQuality)
        : null,
      lyricsKeepScreenOn: true,
      crossfadeSeconds: 0,
      eq: {
        enabled: false,
        presetIndex: -1,
        bandLevelsMb: [],
        bassEnabled: false,
        bassStrength: 500,
      },
    },
  };
}

function backupFileName(now = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `wavelist-cadangan-${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}.json`;
}

async function exportBackup(): Promise<void> {
  try {
    const path = await saveDialog({
      title: t("Ekspor cadangan WaveList"),
      defaultPath: backupFileName(),
      filters: [{ name: t("Cadangan WaveList"), extensions: ["json"] }],
    });
    if (!path) return;
    await api.writeBackup(path, buildBackup());
    toast(t("Cadangan tersimpan. File yang sama bisa diimpor di WaveList Android."), "success");
  } catch (e) {
    toast(t("Cadangan belum bisa disimpan. Periksa ruang penyimpanan dan izin folder tujuan, lalu coba lagi."), "error");
  }
}

// Gabung cadangan ke state sekarang — cermin mergeBackup Android.
function mergeBackup(raw: unknown): { playlistsAdded: number; songsAdded: number; historyMerged: number } {
  let root: Record<string, unknown>;
  if (typeof raw === "string") {
    root = JSON.parse(raw) as Record<string, unknown>;
  } else if (raw && typeof raw === "object") {
    root = raw as Record<string, unknown>;
  } else {
    throw new Error(t("file ini bukan cadangan WaveList — pilih file cadangan yang dibuat dari WaveList"));
  }
  if (root.format !== "wavelist-backup") throw new Error(t("file ini bukan cadangan WaveList — pilih file cadangan yang dibuat dari WaveList"));
  const version = typeof root.version === "number" ? root.version : 0;
  if (version < 1 || version > 1) throw new Error(t("cadangan ini dibuat versi WaveList yang lebih baru — perbarui aplikasi dulu, lalu impor lagi", { n: version }));

  let playlistsAdded = 0;
  let songsAdded = 0;
  const incomingPlaylists = Array.isArray(root.playlists) ? root.playlists : [];
  for (const item of incomingPlaylists) {
    if (!item || typeof item !== "object") continue;
    const p = item as Record<string, unknown>;
    const incoming: Playlist = {
      id: typeof p.id === "string" ? p.id : "",
      name: typeof p.name === "string" && p.name ? p.name : "Playlist",
      liked: p.liked === true,
      songs: normSongs(p.songs),
    };
    const idx =
      incoming.liked || incoming.id === LIKED_ID
        ? state.playlists.findIndex((x) => x.liked || x.id === LIKED_ID)
        : state.playlists.findIndex(
            (x) => !x.liked && x.name.toLowerCase() === incoming.name.toLowerCase(),
          );
    if (idx >= 0) {
      const existing = state.playlists[idx];
      const known = new Set(existing.songs.map((s) => s.videoId));
      const fresh = incoming.songs.filter((s) => !known.has(s.videoId));
      if (fresh.length > 0) {
        existing.songs = [...existing.songs, ...fresh];
        songsAdded += fresh.length;
      }
    } else {
      state.playlists.push({ ...incoming, id: uid("pl"), liked: false });
      playlistsAdded += 1;
      songsAdded += incoming.songs.length;
    }
  }

  let historyMerged = 0;
  const incomingHistory = Array.isArray(root.history) ? root.history : [];
  for (const item of incomingHistory) {
    if (!item || typeof item !== "object") continue;
    const h = item as Record<string, unknown>;
    const song = normSong(h.song);
    if (!song) continue;
    const plays = Array.isArray(h.plays)
      ? h.plays.filter((t): t is number => typeof t === "number" && t > 0)
      : [];
    const incoming: HistoryEntry = {
      song,
      lastPlayedAt: typeof h.lastPlayedAt === "number" ? h.lastPlayedAt : 0,
      playCount: typeof h.playCount === "number" ? Math.max(1, h.playCount) : 1,
      plays: [...plays].sort((a, b) => b - a).slice(0, MAX_PLAYS),
    };
    const existing = state.history.find((e) => e.song.videoId === song.videoId);
    if (!existing) {
      state.history.push(incoming);
      historyMerged += 1;
    } else {
      const mergedPlays = [...new Set([...existing.plays, ...incoming.plays])]
        .sort((a, b) => b - a)
        .slice(0, MAX_PLAYS);
      const merged: HistoryEntry = {
        song: existing.song,
        lastPlayedAt: Math.max(existing.lastPlayedAt, incoming.lastPlayedAt),
        playCount: Math.max(existing.playCount, incoming.playCount),
        plays: mergedPlays,
      };
      if (
        merged.lastPlayedAt !== existing.lastPlayedAt ||
        merged.playCount !== existing.playCount ||
        merged.plays.length !== existing.plays.length
      ) {
        historyMerged += 1;
      }
      Object.assign(existing, merged);
    }
  }
  state.history.sort((a, b) => b.lastPlayedAt - a.lastPlayedAt);
  state.history = state.history.slice(0, MAX_HISTORY);

  // Field opsional desktop (cadangan Android lama tidak punya):
  // gabung tanpa menimpa yang sudah ada.
  if (Array.isArray(root.hiddenSongs)) {
    for (const id of root.hiddenSongs) {
      if (typeof id === "string" && !state.hiddenSongs.includes(id)) state.hiddenSongs.push(id);
    }
  }
  if (Array.isArray(root.hiddenArtists)) {
    for (const a of root.hiddenArtists) {
      if (typeof a === "string" && !state.hiddenArtists.includes(a)) state.hiddenArtists.push(a);
    }
  }
  if (root.skipStats && typeof root.skipStats === "object") {
    for (const [id, v] of Object.entries(root.skipStats as Record<string, unknown>)) {
      if (!v || typeof v !== "object") continue;
      const st = v as Record<string, unknown>;
      if (typeof st.count !== "number") continue;
      const prev = state.skipStats[id];
      if (!prev || st.count > prev.count) {
        state.skipStats[id] = {
          count: Math.floor(st.count),
          lastAt: typeof st.lastAt === "number" ? st.lastAt : 0,
          artist: typeof st.artist === "string" ? st.artist : "",
        };
      }
    }
  }
  const s = (root.settings ?? {}) as Record<string, unknown>;
  const quality = normQuality(s.quality);
  if (quality) state.settings.quality = quality;
  if ("downloadQuality" in s) {
    state.settings.downloadQuality = normQuality(s.downloadQuality);
  }
  return { playlistsAdded, songsAdded, historyMerged };
}

async function importBackup(): Promise<void> {
  try {
    const path = await openDialog({
      title: t("Impor cadangan WaveList"),
      multiple: false,
      filters: [{ name: t("Cadangan WaveList"), extensions: ["json"] }],
    });
    if (!path || Array.isArray(path)) return;
    const raw = await api.readBackup(path);
    const result = mergeBackup(raw);
    persist(true);
    renderAll();
    toast(
      t("Cadangan digabung: {p} playlist baru, {s} lagu ditambahkan, {h} riwayat digabung.", {
        p: result.playlistsAdded, s: result.songsAdded, h: result.historyMerged,
      }),
      "success",
    );
  } catch (e) {
    toast(t("Cadangan belum bisa diimpor. Pastikan file-nya cadangan WaveList, lalu coba lagi."), "error");
  }
}

// --- Pembaruan ---

// Label progres unduhan installer (banner + Pengaturan).
function updateDownloadLabel(): string {
  return updateDownloadPercent !== null
    ? t("Mengunduh installer… {n}%", { n: updateDownloadPercent })
    : t("Mengunduh installer…");
}

async function checkForUpdate(manual: boolean): Promise<void> {
  // Cek otomatis: hormati opt-out + throttle 1x/6 jam persisten
  // (cermin Android). Cek manual selalu jalan. Timestamp hanya
  // dicatat saat pemeriksaan berhasil, sama seperti Android —
  // kegagalan jaringan tidak mengunci pemeriksaan berikutnya.
  if (!manual) {
    if (!state.settings.autoUpdateCheck) return;
    if (Date.now() - state.updateLastCheckAt < UPDATE_CHECK_INTERVAL_MS) return;
  }
  try {
    const raw = await api.checkUpdate();
    state.updateLastCheckAt = Date.now();
    persist(true);
    const update = normUpdate(raw);
    if (update) {
      pendingUpdate = update;
      updateBannerDismissed = false;
      updateCheckNote = null;
      renderUpdateBanner();
      if (view === "settings") renderContent();
      if (manual) toast(t("Versi baru v{version} tersedia.", { version: update.version }), "success");
    } else {
      pendingUpdate = null;
      updateCheckNote = appVersion
        ? { key: "Sudah versi terbaru (v{version}).", params: { version: appVersion } }
        : { key: "Sudah versi terbaru." };
      renderUpdateBanner();
      if (view === "settings") renderContent();
      if (manual) toast(t(updateCheckNote.key, updateCheckNote.params), "success");
    }
  } catch (e) {
    if (manual) toast(t("Pembaruan belum bisa diperiksa. Periksa koneksi internetmu, lalu coba lagi."), "error");
    // Cek otomatis saat mulai gagal diam saja — bukan salah pengguna.
  }
}

async function downloadAndOpenUpdate(): Promise<void> {
  if (!pendingUpdate || updateDownloading) return;
  updateDownloading = true;
  updateDownloadPercent = null;
  renderUpdateBanner();
  if (view === "settings") renderContent();
  try {
    const raw = await api.downloadUpdate(pendingUpdate.assetUrl, pendingUpdate.assetName);
    const path =
      typeof raw === "string"
        ? raw
        : raw && typeof raw === "object" && typeof (raw as Record<string, unknown>).path === "string"
          ? ((raw as Record<string, unknown>).path as string)
          : "";
    if (!path) throw new Error(t("file pembaruan selesai diunduh, tapi tidak bisa dibuka otomatis — unduh lagi dari halaman unduhan WaveList"));
    toast(t("Installer terunduh, membuka…"), "success");
    await api.openPath(path);
  } catch (e) {
    toast(t("Pembaruan belum bisa diunduh. Periksa koneksi internetmu, lalu coba lagi."), "error");
  } finally {
    updateDownloading = false;
    updateDownloadPercent = null;
    renderUpdateBanner();
    if (view === "settings") renderContent();
  }
}

function renderUpdateBanner(): void {
  const banner = $("#update-banner");
  if (!banner) return;
  if (!pendingUpdate || updateBannerDismissed) {
    banner.classList.add("hidden");
    banner.innerHTML = "";
    return;
  }
  banner.classList.remove("hidden");
  banner.innerHTML = `
    <span class="banner-icon">${icon("download", 18)}</span>
    <span class="banner-text">${t("WaveList Desktop <strong>v{version}</strong> tersedia", { version: esc(pendingUpdate.version) })}${appVersion ? ` ${esc(t("— kamu di v{version}", { version: appVersion }))}` : ""}.</span>
    <button class="btn btn-primary small" data-action="download-update" ${updateDownloading ? "disabled" : ""}>
      ${updateDownloading ? `<span class="spinner"></span> ${esc(updateDownloadPercent !== null ? t("Mengunduh… {n}%", { n: updateDownloadPercent }) : t("Mengunduh…"))}` : esc(t("Unduh installer"))}
    </button>
    <button class="icon-btn small" data-action="dismiss-update" title="${esc(t("Tutup pemberitahuan pembaruan"))}" aria-label="${esc(t("Tutup pemberitahuan pembaruan"))}">${icon("x", 15)}</button>`;
}

// --- Penyimpanan & data (Pengaturan) ---

async function refreshStorageInfo(): Promise<void> {
  if (!isTauri || storageLoading) return;
  storageLoading = true;
  try {
    storageInfo = await api.storageInfo();
  } catch {
    storageInfo = null;
  } finally {
    storageLoading = false;
    if (view === "settings") renderContent();
  }
}

async function clearCacheAction(): Promise<void> {
  if (storageBusy) return;
  storageBusy = true;
  if (view === "settings") renderContent();
  try {
    storageInfo = await api.clearCache();
    toast(t("Cache dibersihkan."), "success");
  } catch (e) {
    toast(errMsg(e), "error");
  } finally {
    storageBusy = false;
    if (view === "settings") renderContent();
  }
}

function clearAllDataAction(): void {
  confirmModal(
    t("Hapus semua data?"),
    t("Playlist, lagu disukai, riwayat, pengaturan, dan semua unduhan offline di komputer ini akan dihapus permanen. File cadangan yang sudah kamu ekspor tidak ikut terhapus. Tindakan ini tidak bisa dibatalkan."),
    t("Hapus semua data"),
    () => void performClearAllData(),
  );
}

async function performClearAllData(): Promise<void> {
  if (storageBusy) return;
  storageBusy = true;
  try {
    const info = await api.clearAllData();
    // Mulai dari kosong seperti pemasangan baru.
    stopPlayback(true);
    state = defaultState();
    downloads = [];
    downloadsLoaded = false;
    downloadsAttempted = false;
    activeDownloads.clear();
    pendingUpdate = null;
    updateBannerDismissed = false;
    updateCheckNote = null;
    storageInfo = info;
    try {
      const keys: string[] = [];
      for (let i = 0; i < window.localStorage.length; i++) {
        const key = window.localStorage.key(i);
        if (key?.startsWith("wavelist.")) keys.push(key);
      }
      keys.forEach((key) => window.localStorage.removeItem(key));
    } catch {
      /* localStorage ditolak: state backend sudah kosong */
    }
    applyTheme(state.settings.theme);
    if (isTauri) void api.setCloseToTray(state.settings.closeToTray);
    applyStaticLabels();
    lastPlayerSongId = null;
    renderPlayerBar();
    renderAll();
    toast(t("Semua data WaveList di komputer ini sudah dihapus."), "success");
    maybeShowOnboarding();
  } catch (e) {
    toast(errMsg(e), "error");
  } finally {
    storageBusy = false;
    if (view === "settings") renderContent();
  }
}

// ---------------------------------------------------------------------------
// Overlay lirik imersif
// ---------------------------------------------------------------------------

let lyricsOpen = false;
// Pemutar layar penuh (0.5.0): overlay yang sama kini dua tab —
// lirik imersif dan antrean — di samping sampul besar + kontrol.
let npTab: "lyrics" | "queue" = "lyrics";
let lyricsFor: string | null = null;
let lyricsData: LyricsResult | null = null;
let lyricsLoading = false;
let lyricsError: StoredError | null = null;
let lyricsTranslated: string[] | null = null;
let lyricsTranslatedTarget = ""; // bahasa tujuan lyricsTranslated saat ini
let showTranslation = false;
let translating = false;
// Romanisasi (0.3.0, core): baris kosong dari core = aksara tidak
// didukung, baris itu tidak menampilkan romanisasi.
let lyricsRomanized: string[] | null = null;
let showRomanization = false;
let romanizing = false;
let activeLyricIndex = -1;
let lyricsUserScrollUntil = 0;
let lyricsFetchSeq = 0; // abaikan hasil fetch lirik yang sudah diganti retry
// Offset sinkron manual per lagu (cermin Android): +-0,5 dtk, maks
// +-10 dtk, persisten localStorage per videoId.
let lyricsOffsetMs = 0;
const LYRICS_OFFSET_MAX_MS = 10_000;
function loadLyricsOffset(videoId: string): number {
  try {
    const v = Number(window.localStorage.getItem(`wavelist.lyrics_offset_${videoId}`));
    return Number.isFinite(v)
      ? Math.min(LYRICS_OFFSET_MAX_MS, Math.max(-LYRICS_OFFSET_MAX_MS, Math.round(v)))
      : 0;
  } catch {
    return 0;
  }
}
function setLyricsOffset(ms: number): void {
  const song = currentSong();
  lyricsOffsetMs = Math.min(
    LYRICS_OFFSET_MAX_MS,
    Math.max(-LYRICS_OFFSET_MAX_MS, Math.round(ms)),
  );
  if (song) {
    try {
      const key = `wavelist.lyrics_offset_${song.videoId}`;
      if (lyricsOffsetMs === 0) window.localStorage.removeItem(key);
      else window.localStorage.setItem(key, String(lyricsOffsetMs));
    } catch {
      /* localStorage ditolak: offset berlaku sesi ini saja */
    }
  }
  const label = $("#lyrics-offset-label");
  if (label) label.textContent = fmtLyricsOffset(lyricsOffsetMs);
  updateLyricsActive(true);
}
function fmtLyricsOffset(ms: number): string {
  if (ms === 0) return t("Sinkron pas");
  const num = (ms / 1000).toFixed(1).replace(".", uiLang() === "id" ? "," : ".");
  return t("Geser {offset} dtk", { offset: ms > 0 ? `+${num}` : num });
}
function lyricsOffsetStepLabel(sign: 1 | -1): string {
  const num = uiLang() === "id" ? "0,5" : "0.5";
  const unit = uiLang() === "en" ? "s" : uiLang() === "zh" ? " 秒" : " dtk";
  return `${sign > 0 ? "+" : "-"}${num}${unit}`;
}

async function openLyrics(tab: "lyrics" | "queue" = "lyrics"): Promise<void> {
  const song = currentSong();
  if (!song) {
    toast(t("Putar lagu dulu untuk melihat liriknya."), "info");
    return;
  }
  npTab = tab;
  const fromRect = $("#player-art .player-thumb")?.getBoundingClientRect() ?? null;
  const wasOpen = lyricsOpen;
  lyricsOpen = true;
  renderLyricsOverlay();
  if (!wasOpen) flipArtwork(fromRect, song.thumbnailUrl, $(".np-art-img"));
  if (lyricsFor !== song.videoId) {
    lyricsFor = song.videoId;
    lyricsOffsetMs = loadLyricsOffset(song.videoId);
    lyricsData = null;
    lyricsRomanized = null;
    showRomanization = false;
    lyricsTranslated = null;
    lyricsTranslatedTarget = "";
    showTranslation = false;
    activeLyricIndex = -1;
    lyricsLoading = true;
    lyricsError = null;
    const seq = ++lyricsFetchSeq;
    renderLyricsOverlay();
    try {
      const result = await api.lyrics(song);
      if (lyricsFor !== song.videoId || seq !== lyricsFetchSeq) return;
      lyricsData = {
        lines: Array.isArray(result.lines) ? result.lines : [],
        synced: result.synced === true,
        source: result.source ?? "",
      };
    } catch (e) {
      if (lyricsFor === song.videoId && seq === lyricsFetchSeq) lyricsError = rawErr(e);
    } finally {
      if (seq === lyricsFetchSeq) {
        lyricsLoading = false;
        renderLyricsOverlay();
        updateLyricsActive(true);
      }
    }
  } else {
    updateLyricsActive(true);
  }
}

function closeLyrics(): void {
  if (!lyricsOpen) return;
  lyricsOpen = false;
  const overlay = $("#lyrics-overlay");
  const song = currentSong();
  const fromRect = $(".np-art-img")?.getBoundingClientRect() ?? null;
  if (overlay && motionOk()) {
    overlay.classList.add("lyrics-closing");
    window.setTimeout(() => {
      overlay.classList.add("hidden");
      overlay.classList.remove("lyrics-closing");
      overlay.innerHTML = "";
    }, 300);
    flipArtwork(fromRect, song?.thumbnailUrl ?? null, $("#player-art .player-thumb"));
  } else if (overlay) {
    overlay.classList.add("hidden");
    overlay.innerHTML = "";
  }
}

function updateLyricsHeader(): void {
  // Lagu berganti saat overlay terbuka: muat lirik lagu baru.
  const song = currentSong();
  if (lyricsOpen && song && lyricsFor !== song.videoId) void openLyrics();
  else if (lyricsOpen && !song) closeLyrics();
}

function npQueueHtml(): string {
  if (queue.length === 0) {
    return emptyState("queue", t("Antrean kosong"), t("Putar lagu dari Beranda, Cari, atau Playlist — lagu terkait akan terus mengisi antrean secara otomatis."));
  }
  return `<div class="np-queue-list">${queue
    .map((song, i) => {
      const isCurrent = i === queueIndex;
      return `<div class="queue-row ${isCurrent ? "current" : ""}" data-row-for="${esc(song.videoId)}">
        <button class="queue-main" data-action="queue-jump" data-i="${i}">
          ${thumb(song, "queue-thumb")}
          <span class="queue-meta">
            <span class="queue-title">${esc(song.title)}</span>
            <span class="queue-sub muted">${esc(song.artist)}${isCurrent ? ` · ${esc(t(isPlaying ? "sedang diputar" : "dijeda"))}` : ""}</span>
          </span>
          <span class="muted small">${fmtDur(song.durationSeconds)}</span>
        </button>
        ${isCurrent ? "" : `<button class="icon-btn small" data-action="queue-remove" data-i="${i}" title="${esc(t("Hapus dari antrean"))}" aria-label="${esc(t("Hapus dari antrean"))}">${icon("x", 15)}</button>`}
      </div>`;
    })
    .join("")}</div>`;
}

// Pemutar layar penuh (0.5.0) ala Apple Music/Spotify: sampul besar
// bernapas halus saat bunyi, judul/artis, scrub berpratinjau,
// kontrol lengkap (acak/sebelumnya/putar/berikutnya/ulangi, hati,
// timer tidur, volume, mini), dan panel kanan tab Lirik | Antrean.
function renderLyricsOverlay(): void {
  const overlay = $("#lyrics-overlay");
  const song = currentSong();
  if (!overlay) return;
  if (!lyricsOpen || !song) {
    overlay.classList.add("hidden");
    return;
  }
  overlay.classList.remove("hidden");
  const lines = lyricsData?.lines ?? [];
  const lyricsBody = lyricsLoading
    ? `<div class="lyrics-status"><span class="spinner big"></span><p>${t("Mengambil lirik…")}</p></div>`
    : lyricsError
      ? `<div class="lyrics-status">${icon("alert", 36)}<p>${esc(`${t("Lirik belum bisa diambil.")} ${storedErrText(lyricsError)}`)}</p>
         <button class="btn btn-soft" data-action="lyrics-retry">${t("Coba lagi")}</button></div>`
      : lines.length === 0
        ? `<div class="lyrics-status">${icon("lyrics", 36)}<p>${t("Lirik untuk lagu ini tidak ditemukan.")}</p></div>`
        : `<div class="lyrics-lines" id="lyrics-lines">
             ${lines
               .map((line, i) => {
                 const translated = showTranslation ? lyricsTranslated?.[i] : undefined;
                 const romanized = showRomanization ? lyricsRomanized?.[i] : undefined;
                 return `<button class="lyric-line ${i === activeLyricIndex ? "active" : ""}" data-action="lyric-seek" data-i="${i}" data-start="${line.startMs}">
                   <span class="lyric-text">${esc(line.text || "♪")}</span>
                   ${romanized ? `<span class="lyric-romanization">${esc(romanized)}</span>` : ""}
                   ${translated ? `<span class="lyric-translation">${esc(translated)}</span>` : ""}
                 </button>`;
               })
               .join("")}
           </div>`;
  const liked = isLiked(song.videoId);
  overlay.innerHTML = `
    <div class="lyrics-bg" ${song.thumbnailUrl ? `style="background-image:url('${esc(artUrl(song.thumbnailUrl, 544) ?? song.thumbnailUrl)}')"` : ""}></div>
    <div class="lyrics-gradient"></div>
    <div class="np-content">
      <header class="np-head">
        <span class="np-head-label muted">${esc(queueLabel ? (queueLabelIsKey ? t(queueLabel) : queueLabel) : t("Sedang diputar"))}</span>
        <div class="lyrics-head-actions">
          ${npTab === "lyrics" ? `<span class="lyrics-offset ${lyricsData?.synced && lines.length > 0 ? "" : "np-chip-reserve"}" ${lyricsData?.synced && lines.length > 0 ? `role="group" aria-label="${esc(t("Klik untuk mengembalikan geseran lirik ke awal"))}"` : `aria-hidden="true" inert`}>
            <button class="btn btn-soft small" data-action="lyrics-offset-dec" title="${esc(t("Geser lirik mundur 0,5 detik"))}" aria-label="${esc(t("Geser lirik mundur 0,5 detik"))}" ${lyricsOffsetMs <= -LYRICS_OFFSET_MAX_MS ? "disabled" : ""}>${lyricsOffsetStepLabel(-1)}</button>
            <button class="lyrics-offset-label" id="lyrics-offset-label" data-action="lyrics-offset-reset" title="${esc(t("Klik untuk mengembalikan geseran lirik ke awal"))}" aria-label="${esc(t("Klik untuk mengembalikan geseran lirik ke awal"))}">${esc(fmtLyricsOffset(lyricsOffsetMs))}</button>
            <button class="btn btn-soft small" data-action="lyrics-offset-inc" title="${esc(t("Geser lirik maju 0,5 detik"))}" aria-label="${esc(t("Geser lirik maju 0,5 detik"))}" ${lyricsOffsetMs >= LYRICS_OFFSET_MAX_MS ? "disabled" : ""}>${lyricsOffsetStepLabel(1)}</button>
          </span>` : ""}
          ${npTab === "lyrics" ? `<button class="btn btn-soft small" data-action="lyrics-retry" ${lyricsLoading ? "disabled" : ""}>${icon("refresh", 15)} ${esc(t("Cari lirik lagi"))}</button>
          <button class="btn btn-soft small ${showTranslation ? "on" : ""}" data-action="lyrics-translate" aria-pressed="${showTranslation}" ${lines.length === 0 || translating ? "disabled" : ""}>
            ${translating ? '<span class="spinner"></span>' : icon("globe", 15)} ${esc(t("Terjemahan"))}
          </button>
          <button class="btn btn-soft small ${showRomanization ? "on" : ""}" data-action="lyrics-romanize" aria-pressed="${showRomanization}" ${lines.length === 0 || romanizing ? "disabled" : ""} title="${esc(t("Tampilkan cara baca huruf Latin untuk lirik Korea/Jepang/Rusia/Arab"))}">
            ${romanizing ? '<span class="spinner"></span>' : icon("lyrics", 15)} ${esc(t("Cara baca huruf Latin"))}
          </button>` : ""}
          <button class="icon-btn" data-action="close-lyrics" title="${esc(t("Tutup pemutar (Esc)"))}" aria-label="${esc(t("Tutup pemutar (Esc)"))}">${icon("chevronDown", 24)}</button>
        </div>
      </header>
      <div class="np-main">
        <section class="np-left">
          <div class="np-art ${isPlaying ? "playing" : ""}" id="np-art">
            ${song.thumbnailUrl
              ? `<img class="np-art-img" src="${esc(artUrl(song.thumbnailUrl, 800) ?? song.thumbnailUrl)}" alt="" decoding="async" data-thumb-fallback="1" data-thumb-original="${esc(song.thumbnailUrl)}" />`
              : `<div class="np-art-img thumb-fallback">${icon("music", 72)}</div>`}
          </div>
          <div class="np-meta">
            <div class="np-title" title="${esc(song.title)}">${esc(song.title)}</div>
            <div class="np-artist">${esc(song.artist)}${song.album ? ` · ${esc(song.album)}` : ""}${lyricsData?.source && npTab === "lyrics" ? ` · ${esc(t("lirik {source}", { source: lyricsData.source }))}${lyricsData.synced ? ` ${esc(t("tersinkron"))}` : ""}` : ""}</div>
          </div>
          <div class="player-progress np-progress">
            <span id="np-time-current" class="time muted">0:00</span>
            <span class="seek-wrap">
              <input id="np-seek" type="range" min="0" max="1000" value="0" step="1" aria-label="${esc(t("Posisi lagu"))}" />
              <span class="seek-tip hidden" id="np-seek-tip">0:00</span>
            </span>
            <span id="np-time-total" class="time muted">0:00</span>
          </div>
          <div class="np-controls">
            <button class="icon-btn toggle ${shuffle ? "on" : ""}" id="np-shuffle" data-action="shuffle" title="${esc(t("Acak"))}" aria-label="${esc(t("Acak"))}" aria-pressed="${shuffle}">${icon("shuffle", 20)}</button>
            <button class="icon-btn" data-action="prev" title="${esc(t("Sebelumnya"))}" aria-label="${esc(t("Sebelumnya"))}">${icon("prev", 26)}</button>
            <button class="play-btn big" id="np-play" data-action="toggle-play" title="${esc(t(isPlaying ? "Jeda" : "Putar"))}" aria-label="${esc(t(isPlaying ? "Jeda" : "Putar"))}">${icon(isPlaying ? "pause" : "play", 30)}</button>
            <button class="icon-btn" data-action="next" title="${esc(t("Berikutnya"))}" aria-label="${esc(t("Berikutnya"))}">${icon("next", 26)}</button>
            <button class="icon-btn toggle ${repeat !== "off" ? "on" : ""}" id="np-repeat" data-action="repeat" title="${esc(t(repeat === "off" ? "Ulangi: mati" : repeat === "all" ? "Ulangi: semua" : "Ulangi: satu lagu"))}" aria-label="${esc(t(repeat === "off" ? "Ulangi: mati" : repeat === "all" ? "Ulangi: semua" : "Ulangi: satu lagu"))}">${icon("repeat", 20)}<span class="repeat-one ${repeat === "one" ? "" : "hidden"}">1</span></button>
          </div>
          <div class="np-sub-controls">
            <button class="icon-btn ${liked ? "liked" : ""}" id="np-like" data-action="like-current" data-like-for="${esc(song.videoId)}" title="${esc(t(liked ? "Hapus dari {name}" : "Tambah ke {name}", { name: t(LIKED_NAME) }))}" aria-label="${esc(t(liked ? "Hapus dari {name}" : "Tambah ke {name}", { name: t(LIKED_NAME) }))}" aria-pressed="${liked}">${icon(liked ? "heartFill" : "heart", 20)}</button>
            <button class="icon-btn toggle" id="np-sleep" data-action="sleep-open" title="${esc(t("Timer tidur"))}" aria-label="${esc(t("Timer tidur"))}">${icon("moon", 20)}</button>
            <span id="np-sleep-chip" class="sleep-chip hidden"></span>
            <span class="np-volume-wrap">
              <button class="icon-btn" id="np-mute" data-action="mute" title="${esc(t("Suara"))}" aria-label="${esc(t("Suara"))}">${icon(muted || volume === 0 ? "mute" : "volume", 20)}</button>
              <input id="np-volume" type="range" min="0" max="100" value="${Math.round(volume * 100)}" style="--fill:${Math.round(volume * 100)}%" aria-label="${esc(t("Volume"))}" />
            </span>
            <button class="icon-btn toggle ${miniOpen ? "on" : ""}" id="np-mini" data-action="toggle-mini" title="${esc(t("Pemutar mini selalu di atas"))}" aria-label="${esc(t("Pemutar mini selalu di atas"))}">${icon("mini", 20)}</button>
          </div>
        </section>
        <section class="np-right">
          <div class="np-tabs" role="tablist">
            <button class="np-tab ${npTab === "lyrics" ? "active" : ""}" data-action="np-tab" data-tab="lyrics" role="tab" aria-selected="${npTab === "lyrics"}">${icon("lyrics", 16)} ${t("Lirik")}</button>
            <button class="np-tab ${npTab === "queue" ? "active" : ""}" data-action="np-tab" data-tab="queue" role="tab" aria-selected="${npTab === "queue"}">${icon("queue", 16)} ${t("Antrean")} <span class="muted small">${queue.length}</span></button>
          </div>
          ${npTab === "lyrics" ? lyricsBody : `<div class="np-queue" id="np-queue">${npQueueHtml()}</div>`}
        </section>
      </div>
    </div>`;
  setupSeek($<HTMLInputElement>("#np-seek"), $("#np-seek-tip"));
  const npVol = $<HTMLInputElement>("#np-volume");
  npVol?.addEventListener("input", () => setVolume(Number(npVol.value) / 100));
  const linesBox = $("#lyrics-lines");
  linesBox?.addEventListener("wheel", () => {
    lyricsUserScrollUntil = Date.now() + 4000;
  }, { passive: true });
  updateProgress();
  updateNowPlaying();
  updateLyricsActive(true);
}

// Sinkron ringan kontrol layar penuh tanpa render ulang (dipanggil
// updatePlayerBar): ikon putar, acak/ulangi, hati, bisu, napas
// sampul, chip timer tidur, antrean tab bila berubah.
let npQueueSignature = "";
function updateNowPlaying(): void {
  if (!lyricsOpen) return;
  const song = currentSong();
  if (!song) return;
  const art = $("#np-art");
  art?.classList.toggle("playing", isPlaying);
  const playBtn = $("#np-play");
  if (playBtn) {
    const name = isLoadingTrack ? "loading" : isPlaying ? "pause" : "play";
    if (playBtn.dataset.icon !== name) {
      playBtn.dataset.icon = name;
      playBtn.innerHTML = isLoadingTrack ? '<span class="spinner"></span>' : icon(isPlaying ? "pause" : "play", 30);
    }
    const label = t(isPlaying ? "Jeda" : "Putar");
    playBtn.title = label;
    playBtn.setAttribute("aria-label", label);
  }
  const shuffleBtn = $("#np-shuffle");
  shuffleBtn?.classList.toggle("on", shuffle);
  shuffleBtn?.setAttribute("aria-pressed", String(shuffle));
  const repeatBtn = $("#np-repeat");
  if (repeatBtn) {
    repeatBtn.classList.toggle("on", repeat !== "off");
    repeatBtn.querySelector(".repeat-one")?.classList.toggle("hidden", repeat !== "one");
    const label = t(repeat === "off" ? "Ulangi: mati" : repeat === "all" ? "Ulangi: semua" : "Ulangi: satu lagu");
    repeatBtn.title = label;
    repeatBtn.setAttribute("aria-label", label);
  }
  const likeBtn = $("#np-like");
  if (likeBtn) {
    const liked = isLiked(song.videoId);
    likeBtn.classList.toggle("liked", liked);
    likeBtn.setAttribute("aria-pressed", String(liked));
    likeBtn.innerHTML = icon(liked ? "heartFill" : "heart", 20);
  }
  const muteBtn = $("#np-mute");
  if (muteBtn) {
    const isMuted = muted || volume === 0;
    muteBtn.innerHTML = icon(isMuted ? "mute" : "volume", 20);
    const label = t(isMuted ? "Bunyikan suara" : "Bisukan suara");
    muteBtn.title = label;
    muteBtn.setAttribute("aria-label", label);
  }
  const chip = $("#np-sleep-chip");
  if (chip) {
    const remaining = sleepRemainingMs();
    const active = remaining !== null || sleepAtSongEnd;
    chip.classList.toggle("hidden", !active);
    if (active) chip.textContent = sleepAtSongEnd ? t("akhir lagu") : fmtCountdown(remaining ?? 0);
  }
  $("#np-sleep")?.classList.toggle("on", sleepEndsAt !== null || sleepAtSongEnd);
  if (npTab === "queue") {
    const signature = `${queueIndex}:${isPlaying}:${queue.map((q) => q.videoId).join(",")}`;
    const box = $("#np-queue");
    if (box && signature !== npQueueSignature) {
      npQueueSignature = signature;
      box.innerHTML = npQueueHtml();
    }
  }
}

function updateLyricsActive(forceScroll = false): void {
  if (!lyricsOpen || !lyricsData?.synced) return;
  const posMs = audio.currentTime * 1000 + lyricsOffsetMs;
  const lines = lyricsData.lines;
  let idx = -1;
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].startMs <= posMs) idx = i;
    else break;
  }
  if (idx === activeLyricIndex && !forceScroll) return;
  activeLyricIndex = idx;
  const els = $$(".lyric-line");
  els.forEach((el, i) => el.classList.toggle("active", i === idx));
  if (idx >= 0 && (forceScroll || Date.now() > lyricsUserScrollUntil)) {
    els[idx]?.scrollIntoView({ block: "center", behavior: forceScroll ? "auto" : "smooth" });
  }
}

async function toggleRomanization(): Promise<void> {
  if (!lyricsData || lyricsData.lines.length === 0 || romanizing) return;
  if (showRomanization) {
    showRomanization = false;
    renderLyricsOverlay();
    return;
  }
  if (lyricsRomanized) {
    showRomanization = true;
    renderLyricsOverlay();
    return;
  }
  romanizing = true;
  renderLyricsOverlay();
  try {
    const out = await api.romanizeLines(lyricsData.lines.map((l) => l.text));
    lyricsRomanized = lyricsData.lines.map((_, i) => (typeof out[i] === "string" ? out[i] : ""));
    if (lyricsRomanized.every((r) => !r.trim())) {
      showRomanization = false;
      toast(t("Cara baca huruf Latin tidak tersedia untuk lirik ini."), "info");
    } else {
      showRomanization = true;
    }
  } catch (e) {
    toast(t("Cara baca huruf Latin belum bisa dimuat. Lirik asli tetap tampil — coba lagi nanti."), "error");
  } finally {
    romanizing = false;
    renderLyricsOverlay();
  }
}

async function toggleTranslation(): Promise<void> {
  if (!lyricsData || lyricsData.lines.length === 0 || translating) return;
  if (showTranslation) {
    showTranslation = false;
    renderLyricsOverlay();
    return;
  }
  const target = effectiveTranslateTarget();
  if (lyricsTranslated && lyricsTranslatedTarget === target) {
    showTranslation = true;
    renderLyricsOverlay();
    return;
  }
  translating = true;
  showTranslation = true;
  lyricsTranslatedTarget = target;
  lyricsTranslated = lyricsData.lines.map((l) => l.text);
  renderLyricsOverlay();
  try {
    const raw = await api.translateLyrics(
      lyricsData.lines,
      Math.max(0, activeLyricIndex),
      target,
    );
    // Terima: string[], {lines:[...]}, atau objek baris {text|translation}.
    let arr: unknown[] = [];
    if (Array.isArray(raw)) arr = raw;
    else if (raw && typeof raw === "object" && Array.isArray((raw as Record<string, unknown>).lines)) {
      arr = (raw as Record<string, unknown>).lines as unknown[];
    }
    lyricsTranslated = lyricsData.lines.map((_, i) => {
      const item = arr[i];
      if (typeof item === "string") return item;
      if (item && typeof item === "object") {
        const o = item as Record<string, unknown>;
        if (typeof o.translation === "string") return o.translation;
        if (typeof o.translated === "string") return o.translated;
        if (typeof o.text === "string") return o.text;
      }
      return "";
    });
    showTranslation = true;
  } catch (e) {
    toast(t("Terjemahan belum bisa dimuat. Lirik asli tetap tampil — coba lagi nanti."), "error");
  } finally {
    translating = false;
    renderLyricsOverlay();
  }
}

// ---------------------------------------------------------------------------
// Unduh lagu
// ---------------------------------------------------------------------------

async function startDownload(song: Song): Promise<void> {
  if (downloads.some((d) => d.song.videoId === song.videoId)) {
    toast(t("“{title}” sudah terunduh.", { title: song.title }), "info");
    return;
  }
  if (activeDownloads.has(song.videoId)) return;
  activeDownloads.set(song.videoId, {
    videoId: song.videoId,
    percent: 0,
    downloaded: 0,
    total: 0,
    status: "queued",
    error: null,
  });
  renderNav();
  renderContent();
  try {
    const res = (await api.downloadSong(
      song,
      state.settings.downloadQuality ?? state.settings.quality,
    )) as { status?: string } | null;
    // Backend mengunduh di latar dan membalas status "downloading";
    // selesai/gagal datang lewat event download-progress. Hanya status
    // "done" (sudah terunduh sebelumnya) yang langsung ditutup di sini.
    if (res?.status === "done" && activeDownloads.has(song.videoId)) {
      activeDownloads.delete(song.videoId);
      renderNav();
      await refreshDownloads();
      toast(t("“{title}” terunduh, siap diputar offline.", { title: song.title }), "success");
    }
  } catch (e) {
    activeDownloads.delete(song.videoId);
    renderNav();
    renderContent();
    toast(t("“{title}” belum bisa diunduh. Periksa koneksi internetmu, lalu coba lagi.", { title: song.title }), "error");
  }
}

function downloadStatusLabel(p: DownloadProgress): string {
  if (p.status === "queued") return t("Menunggu antrean unduhan…");
  return `${t("Mengunduh {n}%", { n: Math.round(p.percent) })}${p.total > 0 ? ` · ${fmtBytes(p.downloaded)} / ${fmtBytes(p.total)}` : ""}`;
}

function onDownloadProgress(p: DownloadProgress): void {
  const status = (p.status ?? "").toLowerCase();
  if (status === "done" || status === "complete" || status === "completed" || status === "finished") {
    if (activeDownloads.delete(p.videoId)) {
      renderNav();
      void refreshDownloads();
      toast(t("Unduhan selesai, siap diputar offline."), "success");
    }
    return;
  }
  if (status === "error" || status === "failed") {
    activeDownloads.delete(p.videoId);
    renderNav();
    renderContent();
    toast(p.error ? errMsg(p.error) : t("Unduhan belum selesai. Periksa koneksi internetmu, lalu coba lagi."), "error");
    return;
  }
  activeDownloads.set(p.videoId, p);
  renderNav();
  // Perbarui bar progres di tempat tanpa render ulang (jaga scroll & fokus).
  const fill = $(`[data-dl-fill="${CSS.escape(p.videoId)}"]`);
  const label = $(`[data-dl-label="${CSS.escape(p.videoId)}"]`);
  if (fill) fill.style.width = `${Math.min(100, Math.max(0, p.percent))}%`;
  if (label) {
    label.textContent = downloadStatusLabel(p);
  }
  if (!fill && view === "downloads") renderContent();
}

// ---------------------------------------------------------------------------
// Mini-player (0.5.0): jendela kedua selalu-di-atas. Jendela utama
// pemilik audio/antrean; mini hanya cermin + tombol lewat event
// Tauri ("mini-state" ke mini, "mini-action" dari mini).
// ---------------------------------------------------------------------------

let miniOpen = false;
let miniStateSignature = "";
let miniProgressSecond = -1;

function miniPayload(): Record<string, unknown> {
  const song = currentSong();
  return {
    title: song?.title ?? t("Belum ada lagu"),
    artist: song?.artist ?? t("Pilih lagu untuk mulai mendengar"),
    thumbnailUrl: song?.thumbnailUrl ?? null,
    isPlaying,
    isLoading: isLoadingTrack,
    position: audio.currentTime || 0,
    duration: Number.isFinite(audio.duration) && audio.duration > 0
      ? audio.duration
      : (song?.durationSeconds ?? 0),
    theme: document.documentElement.dataset.theme === "light" ? "light" : "dark",
    labels: {
      play: t("Putar"),
      pause: t("Jeda"),
      previous: t("Sebelumnya"),
      next: t("Berikutnya"),
      expand: t("Buka jendela utama"),
      close: t("Tutup pemutar mini"),
    },
  };
}

function emitMiniState(force = false): void {
  if (!isTauri || !miniOpen) return;
  const payload = miniPayload();
  const signature = JSON.stringify({ ...payload, position: 0 });
  if (!force && signature === miniStateSignature) return;
  miniStateSignature = signature;
  void emit("mini-state", payload).catch(() => undefined);
}

// Progres mini cukup 1x/detik (ringan, tidak membanjiri IPC).
function emitMiniProgress(): void {
  if (!isTauri || !miniOpen) return;
  const second = Math.floor(audio.currentTime || 0);
  if (second === miniProgressSecond) return;
  miniProgressSecond = second;
  void emit("mini-state", miniPayload()).catch(() => undefined);
}

async function toggleMiniPlayer(): Promise<void> {
  if (!isTauri) {
    toast(t("Pemutar mini hanya jalan di aplikasi WaveList di komputer."), "info");
    return;
  }
  miniOpen = !miniOpen;
  try {
    await api.setMiniPlayer(miniOpen);
  } catch {
    miniOpen = !miniOpen;
    toast(t("Pemutar mini belum bisa dibuka. Coba lagi sebentar lagi."), "error");
    return;
  }
  $("#btn-mini")?.classList.toggle("on", miniOpen);
  $("#np-mini")?.classList.toggle("on", miniOpen);
  if (miniOpen) {
    miniStateSignature = "";
    emitMiniState(true);
    toast(t("Pemutar mini terbuka dan selalu di atas jendela lain."), "success");
  }
}

// ---------------------------------------------------------------------------
// Render utama
// ---------------------------------------------------------------------------

function renderContent(): void {
  const content = $("#content");
  if (!content) return;
  const scrollTop = content.scrollTop;
  switch (view) {
    case "home":
      content.innerHTML = homeView();
      void generateDailyMix(false);
      if (!downloadsAttempted) void refreshDownloads(false).then(() => {
        if (view === "home") renderContent();
      });
      break;
    case "search": {
      content.innerHTML = searchView();
      const input = $<HTMLInputElement>("#search-input");
      input?.addEventListener("input", () => onSearchInput(input.value));
      break;
    }
    case "playlists": {
      // Jaga isi input link impor saat render ulang karena progres.
      const prevLink = $<HTMLInputElement>("#import-link")?.value ?? "";
      content.innerHTML = playlistsView();
      const linkInput = $<HTMLInputElement>("#import-link");
      if (linkInput && prevLink) linkInput.value = prevLink;
      linkInput?.addEventListener("keydown", (e) => {
        if (e.key === "Enter") void startPlaylistImport(linkInput.value);
      });
      break;
    }
    case "downloads":
      content.innerHTML = downloadsView();
      break;
    case "stats":
      content.innerHTML = statsView();
      break;
    case "help":
      content.innerHTML = helpView();
      break;
    case "settings": {
      content.innerHTML = settingsView();
      $<HTMLSelectElement>("#setting-ui-lang")?.addEventListener("change", (e) => {
        setUiLangPref((e.target as HTMLSelectElement).value as UiLangPref);
        applyLanguageChange();
      });
      $<HTMLSelectElement>("#setting-translate-target")?.addEventListener("change", (e) => {
        setTranslateTargetPref((e.target as HTMLSelectElement).value as TranslateTargetPref);
        refreshTranslationForTarget();
      });
      $<HTMLSelectElement>("#setting-quality")?.addEventListener("change", (e) => {
        const q = normQuality((e.target as HTMLSelectElement).value);
        if (q) {
          state.settings.quality = q;
          persist();
          toast(t("Kualitas putar online: {label}.", { label: t(QUALITY_LABEL[q]) }), "success");
        }
      });
      $<HTMLSelectElement>("#setting-download-quality")?.addEventListener("change", (e) => {
        const v = (e.target as HTMLSelectElement).value;
        state.settings.downloadQuality = v === "" ? null : normQuality(v);
        persist();
        toast(
          state.settings.downloadQuality
            ? t("Kualitas unduhan: {label}.", { label: t(QUALITY_LABEL[state.settings.downloadQuality]) })
            : t("Kualitas unduhan mengikuti kualitas putar online."),
          "success",
        );
      });
      $<HTMLSelectElement>("#setting-theme")?.addEventListener("change", (e) => {
        const v = (e.target as HTMLSelectElement).value;
        state.settings.theme = v === "light" || v === "system" ? v : "dark";
        applyTheme(state.settings.theme);
        persist();
      });
      $<HTMLInputElement>("#setting-close-to-tray")?.addEventListener("change", (e) => {
        state.settings.closeToTray = (e.target as HTMLInputElement).checked;
        persist(true);
        if (isTauri) void api.setCloseToTray(state.settings.closeToTray);
        toast(
          state.settings.closeToTray
            ? t("Menutup jendela kini menyembunyikan WaveList ke tray; musik tetap jalan.")
            : t("Menutup jendela kini langsung keluar dari WaveList."),
          "success",
        );
      });
      $<HTMLInputElement>("#setting-auto-update")?.addEventListener("change", (e) => {
        state.settings.autoUpdateCheck = (e.target as HTMLInputElement).checked;
        persist(true);
        // Baru diaktifkan: periksa sekarang, tetap kena throttle
        // 6 jam (cermin Android updateAutoCheck).
        if (state.settings.autoUpdateCheck) void checkForUpdate(false);
      });
      if (isTauri && !storageInfo && !storageLoading) void refreshStorageInfo();
      $<HTMLSelectElement>("#setting-sleep-fade")?.addEventListener("change", (e) => {
        const v = Number((e.target as HTMLSelectElement).value);
        if ([5, 10, 20].includes(v)) {
          state.settings.sleepFadeSeconds = v;
          persist();
          toast(t("Volume memudar {n} detik di akhir timer tidur.", { n: v }), "success");
        }
      });
      break;
    }
  }
  content.scrollTop = scrollTop;
  refreshPlayingRows();
  if (pendingViewAnim && motionOk()) {
    const page = content.querySelector(".page");
    page?.classList.add(`view-enter-${pendingViewAnim}`);
  }
  pendingViewAnim = null;
}

// Ganti bahasa UI: render ulang semua permukaan tanpa restart.
// Player bar dibangun ulang (judul tombol statis), overlay lirik
// ikut bila terbuka; target terjemahan "follow" bisa ikut berubah.
function applyStaticLabels(): void {
  document.documentElement.lang = uiLang() === "zh" ? "zh-CN" : uiLang();
  $("#main-nav")?.setAttribute("aria-label", t("Navigasi utama"));
  $("#queue-drawer")?.setAttribute("aria-label", t("Antrean putar"));
  $("#lyrics-overlay")?.setAttribute("aria-label", t("Pemutar layar penuh"));
  $("#brand-logo")?.setAttribute("alt", t("Logo WaveList"));
  if (isTauri) {
    void api.setTrayLabels({
      playPause: t("Putar/Jeda"),
      next: t("Berikutnya"),
      previous: t("Sebelumnya"),
      show: t("Buka WaveList"),
      quit: t("Keluar"),
    });
  }
}

function applyLanguageChange(): void {
  applyStaticLabels();
  lastPlayerSongId = null;
  renderPlayerBar();
  renderAll();
  if (lyricsOpen) renderLyricsOverlay();
  refreshTranslationForTarget();
}

// Target efektif berubah: terjemahan lama tidak boleh tampil sebagai
// bahasa baru. Bila sedang tampil, ambil ulang ke target baru.
function refreshTranslationForTarget(): void {
  if (!lyricsTranslated || lyricsTranslatedTarget === effectiveTranslateTarget()) return;
  const wasShowing = showTranslation;
  lyricsTranslated = null;
  lyricsTranslatedTarget = "";
  showTranslation = false;
  if (wasShowing && lyricsData && lyricsData.lines.length > 0 && !translating) {
    void toggleTranslation();
  } else if (lyricsOpen) {
    renderLyricsOverlay();
  }
}

function renderAll(): void {
  renderQuickSearch();
  renderNav();
  renderContent();
  renderQueue();
  updatePlayerBar();
  renderUpdateBanner();
}

function navigate(next: View): void {
  if (next !== view) {
    pendingViewAnim = VIEW_ORDER.indexOf(next) >= VIEW_ORDER.indexOf(view) ? "forward" : "back";
  }
  view = next;
  if (next !== "playlists") openPlaylistId = null;
  renderNav();
  renderContent();
  $("#content")?.scrollTo({ top: 0 });
  if (next === "search") $<HTMLInputElement>("#search-input")?.focus();
  if (next === "downloads") void refreshDownloads();
  // Angka penyimpanan selalu segar saat Pengaturan dibuka.
  if (next === "settings") void refreshStorageInfo();
}

// ---------------------------------------------------------------------------
// Aksi global (event delegation)
// ---------------------------------------------------------------------------

function songFromList(el: HTMLElement): Song | null {
  const list = el.dataset.list ?? "";
  const i = Number(el.dataset.i ?? -1);
  return lists[list]?.[i] ?? null;
}

function findSongAnywhere(videoId: string): Song | null {
  if (currentSong()?.videoId === videoId) return currentSong();
  for (const list of Object.values(lists)) {
    const found = list.find((s) => s.videoId === videoId);
    if (found) return found;
  }
  for (const p of state.playlists) {
    const found = p.songs.find((s) => s.videoId === videoId);
    if (found) return found;
  }
  return state.history.find((e) => e.song.videoId === videoId)?.song ?? null;
}

const LIST_LABEL: Record<string, string> = {
  "home-recent": "Terakhir diputar",
  "home-frequent": "Sering diputar",
  "home-reco": "Mix Harian",
  search: "Hasil pencarian",
  playlist: "Playlist",
  downloads: "Unduhan",
  "stats-top": "Lagu teratas",
  quick: "Hasil pencarian",
  "home-mix": "Mix Harian",
  "home-because": "Karena kamu suka",
  "home-continue": "Lanjut dengarkan",
};

async function handleAction(action: string, el: HTMLElement): Promise<void> {
  switch (action) {
    case "nav":
      navigate(el.dataset.view as View);
      break;
    case "play-song": {
      const listName = el.dataset.list ?? "";
      const list = lists[listName] ?? [];
      const i = Number(el.dataset.i ?? 0);
      const song = list[i];
      if (!song) break;
      // Klik lagu yang sedang bunyi = jeda/lanjut.
      if (currentSong()?.videoId === song.videoId && queue.length > 0) {
        togglePlay();
        break;
      }
      // Label antrean: nama playlist apa adanya, label daftar sebagai
      // kunci i18n (diterjemahkan saat render antrean).
      const fromPlaylist = listName === "playlist" && openPlaylistId;
      const playlist = fromPlaylist
        ? state.playlists.find((p) => p.id === openPlaylistId)
        : undefined;
      const label = playlist
        ? playlistDisplayName(playlist)
        : (LIST_LABEL[listName] ?? "Antrean");
      // Unduhan: tanpa ekor radio (niatnya offline). Lainnya: konteks + radio.
      // Nama playlist pengguna tidak diterjemahkan; label daftar
      // adalah kunci i18n.
      void playContext(
        list, i, label, listName !== "downloads", !playlist,
        listName === "search" || listName === "quick",
      );
      break;
    }
    case "toggle-play":
      togglePlay();
      break;
    case "next":
      await nextTrack();
      break;
    case "prev":
      await prevTrack();
      break;
    case "stop":
      stopPlayback();
      break;
    case "shuffle":
      shuffle = !shuffle;
      if (shuffle) void refillShuffleBag();
      else shuffleBag = [];
      updatePlayerBar();
      toast(t(shuffle ? "Acak nyala." : "Acak mati."), "info");
      break;
    case "repeat":
      repeat = repeat === "off" ? "all" : repeat === "all" ? "one" : "off";
      updatePlayerBar();
      toast(
        t(repeat === "off" ? "Ulangi mati." : repeat === "all" ? "Ulangi semua lagu." : "Ulangi satu lagu ini."),
        "info",
      );
      break;
    case "mute":
      muted = !muted;
      audio.muted = muted;
      updatePlayerBar();
      break;
    case "like": {
      const song = findSongAnywhere(el.dataset.video ?? "");
      if (song) toggleLike(song);
      break;
    }
    case "like-current": {
      const song = currentSong();
      if (song) toggleLike(song);
      break;
    }
    case "hide-open": {
      const song = songFromList(el);
      if (song) hideModal(song);
      break;
    }
    case "hide-song":
      closeModal();
      if (pendingModalSong) applyHide(pendingModalSong, false);
      break;
    case "hide-artist":
      closeModal();
      if (pendingModalSong) applyHide(pendingModalSong, true);
      break;
    case "unhide-song":
      state.hiddenSongs = state.hiddenSongs.filter((id) => id !== el.dataset.video);
      persist(true);
      renderContent();
      toast(t("Lagu ditampilkan lagi di Mix & radio."), "success");
      break;
    case "unhide-artist":
      state.hiddenArtists = state.hiddenArtists.filter((a) => a !== el.dataset.artist);
      persist(true);
      renderContent();
      toast(t("Artis ditampilkan lagi di Mix & radio."), "success");
      break;
    case "clear-hidden":
      state.hiddenSongs = [];
      state.hiddenArtists = [];
      persist(true);
      renderContent();
      toast(t("Semua lagu dan artis ditampilkan lagi."), "success");
      break;
    case "add-to-playlist-open": {
      const song = songFromList(el);
      if (song) addToPlaylistModal(song);
      break;
    }
    case "add-to-playlist": {
      const song = pendingModalSong;
      const playlist = state.playlists.find((p) => p.id === el.dataset.playlist);
      if (song && playlist && !playlist.songs.some((s) => s.videoId === song.videoId)) {
        playlist.songs = [...playlist.songs, song];
        persist();
        toast(t("“{title}” ditambahkan ke “{name}”.", { title: song.title, name: playlistDisplayName(playlist) }), "success");
        refreshHearts();
        if (view === "playlists" || view === "home") renderContent();
      }
      closeModal();
      break;
    }
    case "create-playlist-for": {
      const song = pendingModalSong;
      nameModal(t("Playlist baru"), "", t("Buat & tambahkan"), (name) => {
        const playlist: Playlist = {
          id: uid("pl"),
          name,
          liked: false,
          songs: song ? [song] : [],
        };
        state.playlists.push(playlist);
        persist(true);
        toast(song ? t("Playlist “{name}” dibuat, “{title}” ditambahkan.", { name, title: song.title }) : t("Playlist “{name}” dibuat.", { name }), "success");
        renderAll();
      });
      break;
    }
    case "create-playlist":
      nameModal(t("Playlist baru"), "", t("Buat playlist"), (name) => {
        state.playlists.push({ id: uid("pl"), name, liked: false, songs: [] });
        persist(true);
        toast(t("Playlist “{name}” dibuat.", { name }), "success");
        renderAll();
      });
      break;
    case "open-playlist":
      pendingViewAnim = "forward";
      openPlaylistId = el.dataset.playlist ?? null;
      view = "playlists";
      renderNav();
      renderContent();
      $("#content")?.scrollTo({ top: 0 });
      break;
    case "close-playlist":
      pendingViewAnim = "back";
      openPlaylistId = null;
      renderContent();
      break;
    case "rename-playlist": {
      const playlist = state.playlists.find((p) => p.id === el.dataset.playlist);
      if (!playlist || playlist.liked) break;
      nameModal(t("Ganti nama playlist"), playlist.name, t("Simpan"), (name) => {
        playlist.name = name;
        persist(true);
        toast(t("Nama playlist jadi “{name}”.", { name }), "success");
        renderAll();
      });
      break;
    }
    case "delete-playlist": {
      const playlist = state.playlists.find((p) => p.id === el.dataset.playlist);
      if (!playlist || playlist.liked) break;
      confirmModal(
        t("Hapus playlist “{name}”?", { name: playlist.name }),
        t("{n} lagu di dalamnya ikut hilang dari playlist ini. Unduhan dan riwayat tidak terpengaruh.", { n: playlist.songs.length }),
        t("Hapus playlist"),
        () => {
          state.playlists = state.playlists.filter((p) => p.id !== playlist.id);
          if (openPlaylistId === playlist.id) openPlaylistId = null;
          persist(true);
          toast(t("Playlist “{name}” dihapus.", { name: playlist.name }), "success");
          renderAll();
        },
      );
      break;
    }
    case "remove-from-playlist": {
      const playlist = state.playlists.find((p) => p.id === el.dataset.playlist);
      const videoId = el.dataset.video ?? "";
      if (!playlist) break;
      const song = playlist.songs.find((s) => s.videoId === videoId);
      playlist.songs = playlist.songs.filter((s) => s.videoId !== videoId);
      persist();
      toast(t("“{title}” dihapus dari “{name}”.", { title: song?.title ?? t("Lagu"), name: playlistDisplayName(playlist) }), "info");
      refreshHearts();
      renderContent();
      renderNav();
      break;
    }
    case "playlist-play-all": {
      const playlist = state.playlists.find((p) => p.id === openPlaylistId);
      if (playlist && playlist.songs.length > 0) {
        shuffle = false;
        playContext(playlist.songs, 0, playlistDisplayName(playlist), true);
      }
      break;
    }
    case "playlist-shuffle": {
      const playlist = state.playlists.find((p) => p.id === openPlaylistId);
      if (playlist && playlist.songs.length > 0) {
        shuffle = true;
        // Urutan awal dari shuffle bag core, bukan acak naif.
        let start = 0;
        try {
          const bag = await api.shuffleBag(playlist.songs, "", Date.now() % 2_147_483_647);
          const firstId = bag[0]?.videoId;
          const idx = playlist.songs.findIndex((song) => song.videoId === firstId);
          if (idx >= 0) start = idx;
        } catch { /* backend lama: mulai dari lagu pertama */ }
        playContext(playlist.songs, start, playlistDisplayName(playlist), true);
        updatePlayerBar();
      }
      break;
    }
    case "download-song": {
      const song = songFromList(el);
      if (song) await startDownload(song);
      break;
    }
    case "delete-download": {
      const videoId = el.dataset.video ?? "";
      const item = downloads.find((d) => d.song.videoId === videoId);
      confirmModal(
        t("Hapus unduhan?"),
        t("File offline “{title}” ({size}) dihapus dari perangkat. Lagunya tetap ada di playlist dan bisa diunduh lagi.", {
          title: item?.song.title ?? videoId, size: fmtBytes(item?.sizeBytes ?? 0),
        }),
        t("Hapus unduhan"),
        () => {
          void (async () => {
            try {
              await api.deleteDownload(videoId);
              toast(t("Unduhan dihapus."), "success");
              await refreshDownloads();
            } catch (e) {
              toast(t("Unduhan belum bisa dihapus. Coba lagi sebentar lagi."), "error");
            }
          })();
        },
      );
      break;
    }
    case "downloads-play-all":
      if (downloads.length > 0) {
        shuffle = false;
        playContext(downloads.map((d) => d.song), 0, "Unduhan", false, true);
      }
      break;
    case "downloads-refresh":
      await refreshDownloads();
      break;
    case "toggle-queue":
      queueOpen = !queueOpen;
      renderQueue();
      updatePlayerBar();
      break;
    case "queue-jump": {
      const i = Number(el.dataset.i ?? -1);
      if (i >= 0 && i !== queueIndex) {
        playHistoryStack.push(queueIndex);
        await playAt(i);
      } else if (i === queueIndex) {
        togglePlay();
      }
      break;
    }
    case "queue-remove": {
      const i = Number(el.dataset.i ?? -1);
      if (i < 0 || i === queueIndex) break;
      queue.splice(i, 1);
      if (i < queueIndex) queueIndex -= 1;
      playHistoryStack = playHistoryStack
        .filter((h) => h !== i)
        .map((h) => (h > i ? h - 1 : h));
      shuffleBag = shuffleBag.filter((id) => queue.some((q) => q.videoId === id));
      renderQueue();
      break;
    }
    case "queue-clear":
      stopPlayback();
      break;
    case "open-player":
      await openLyrics(npTab);
      break;
    case "open-lyrics":
      await openLyrics("lyrics");
      break;
    case "np-tab": {
      const tab = el.dataset.tab === "queue" ? "queue" : "lyrics";
      if (tab !== npTab) {
        npTab = tab;
        npQueueSignature = "";
        renderLyricsOverlay();
      }
      break;
    }
    case "toggle-mini":
      await toggleMiniPlayer();
      break;
    case "close-lyrics":
      closeLyrics();
      break;
    case "lyrics-retry":
      lyricsFor = null;
      await openLyrics();
      break;
    case "lyrics-translate":
      await toggleTranslation();
      break;
    case "lyrics-romanize":
      await toggleRomanization();
      break;
    case "lyrics-offset-dec":
      setLyricsOffset(lyricsOffsetMs - 500);
      renderLyricsOverlay();
      break;
    case "lyrics-offset-inc":
      setLyricsOffset(lyricsOffsetMs + 500);
      renderLyricsOverlay();
      break;
    case "lyrics-offset-reset":
      setLyricsOffset(0);
      renderLyricsOverlay();
      break;
    case "lyric-seek": {
      if (!lyricsData?.synced) break;
      const startMs = Number(el.dataset.start ?? 0);
      audio.currentTime = Math.max(0, startMs - lyricsOffsetMs) / 1000;
      if (audio.paused) void audio.play().catch(() => undefined);
      lyricsUserScrollUntil = 0;
      updateLyricsActive();
      break;
    }
    case "search-clear":
      searchQuery = "";
      searchResults = [];
      searchError = null;
      renderContent();
      $<HTMLInputElement>("#search-input")?.focus();
      break;
    case "mix-play": {
      const entries = state.dailyMix?.entries ?? [];
      if (entries.length > 0) {
        shuffle = false;
        playContext(entries.map((e) => e.song), 0, "Mix Harian", true, true);
        updatePlayerBar();
      }
      break;
    }
    case "mix-shuffle": {
      const entries = state.dailyMix?.entries ?? [];
      if (entries.length > 0) {
        shuffle = true;
        let start = 0;
        try {
          const bag = await api.shuffleBag(entries.map((e) => e.song), "", Date.now() % 2_147_483_647);
          const idx = entries.findIndex((e) => e.song.videoId === bag[0]?.videoId);
          if (idx >= 0) start = idx;
        } catch { /* backend lama: mulai dari lagu pertama */ }
        playContext(entries.map((e) => e.song), start, "Mix Harian", true, true);
        updatePlayerBar();
      }
      break;
    }
    case "mix-refresh":
      mixAttemptedFor = "";
      await generateDailyMix(true);
      break;
    case "sleep-open":
      sleepTimerModal();
      break;
    case "sleep-set": {
      const v = el.dataset.minutes ?? "";
      closeModal();
      startSleepTimer(v === "song-end" ? "song-end" : Number(v));
      break;
    }
    case "sleep-cancel":
      closeModal();
      cancelSleepTimer();
      break;
    case "share-copy-link":
      try {
        await navigator.clipboard.writeText(
          t("WaveList — pemutar musik ringan Android, Windows & Linux: {url}", { url: RELEASES_URL }),
        );
        toast(t("Tautan unduhan disalin — tempel ke chat temanmu."), "success");
      } catch (e) {
        toast(t("Tautan unduhan belum bisa disalin. Coba lagi sebentar lagi."), "error");
      }
      break;
    case "share-open-release":
      try {
        await api.openUrl(RELEASES_URL);
      } catch (e) {
        toast(t("Halaman unduhan belum bisa dibuka. Periksa koneksi internetmu, lalu coba lagi."), "error");
      }
      break;
    case "about-open-repo":
    case "about-open-issues":
      try {
        await api.openUrl(action === "about-open-issues" ? `${REPO_URL}/issues` : REPO_URL);
      } catch (e) {
        toast(t("Halaman proyek belum bisa dibuka. Periksa koneksi internetmu, lalu coba lagi."), "error");
      }
      break;
    case "recap-download":
      await downloadRecap();
      break;
    case "recap-copy":
      await copyRecap();
      break;
    case "check-update":
      updateCheckNote = { key: "Memeriksa…" };
      renderContent();
      await checkForUpdate(true);
      break;
    case "download-update":
      await downloadAndOpenUpdate();
      break;
    case "dismiss-update":
      updateBannerDismissed = true;
      renderUpdateBanner();
      break;
    case "clear-cache":
      await clearCacheAction();
      break;
    case "clear-all-data":
      clearAllDataAction();
      break;
    case "export-backup":
      await exportBackup();
      break;
    case "import-backup":
      await importBackup();
      break;
    case "import-start": {
      const link = $<HTMLInputElement>("#import-link")?.value ?? "";
      await startPlaylistImport(link);
      break;
    }
    case "import-cancel":
      importCancelled = true;
      toast(t("Impor dibatalkan — hasil yang sudah cocok tetap bisa disimpan."), "info");
      break;
    case "import-save": {
      const name = $<HTMLInputElement>("#import-name")?.value ?? importName;
      saveImportedPlaylist(name);
      break;
    }
    case "import-reset":
      importPhase = "idle";
      importRows = [];
      importError = null;
      renderContent();
      break;
    case "onboarding-open":
      openOnboarding();
      break;
    case "onboarding-start":
      closeModal();
      navigate("search");
      break;
    case "modal-close":
      closeModal();
      break;
    case "modal-submit": {
      const value = $<HTMLInputElement>("#modal-name-input")?.value.trim() ?? "";
      if (!value) {
        toast(t("Nama playlist tidak boleh kosong."), "error");
        break;
      }
      closeModal();
      modalSubmit?.(value);
      modalSubmit = null;
      break;
    }
    case "modal-confirm":
      closeModal();
      confirmAction?.();
      confirmAction = null;
      break;
  }
}

// ---------------------------------------------------------------------------
// Menu konteks klik kanan lagu (0.5.0): putar, putar berikutnya,
// tambah antrean, tambah ke playlist, unduh/hapus unduhan,
// sembunyikan, salin tautan. Berlaku di baris/kartu/antrean mana pun.
// ---------------------------------------------------------------------------

let ctxSong: Song | null = null;
let ctxList = "";
let ctxIndex = -1;

function closeContextMenu(): void {
  $("#ctx-menu")?.classList.add("hidden");
  ctxSong = null;
}

function openContextMenu(x: number, y: number, song: Song, list: string, index: number): void {
  ctxSong = song;
  ctxList = list;
  ctxIndex = index;
  let menu = $("#ctx-menu");
  if (!menu) {
    menu = document.createElement("div");
    menu.id = "ctx-menu";
    menu.setAttribute("role", "menu");
    document.body.appendChild(menu);
  }
  const downloaded = downloads.some((d) => d.song.videoId === song.videoId);
  const item = (action: string, iconName: string, label: string, danger = false) =>
    `<button class="ctx-item ${danger ? "danger" : ""}" data-ctx="${action}" role="menuitem">${icon(iconName, 16)}<span>${esc(label)}</span></button>`;
  menu.innerHTML = `
    <div class="ctx-head">
      ${thumb(song, "ctx-thumb")}
      <span class="queue-meta">
        <span class="queue-title">${esc(song.title)}</span>
        <span class="queue-sub muted">${esc(song.artist)}</span>
      </span>
    </div>
    ${item("play", "play", t("Putar"))}
    ${item("play-next", "playNext", t("Putar berikutnya"))}
    ${item("add-queue", "listPlus", t("Tambah ke antrean"))}
    ${item("add-playlist", "plus", t("Tambah ke playlist"))}
    ${downloaded
      ? item("delete-download", "trash", t("Hapus unduhan"), true)
      : item("download", "download", t("Unduh untuk offline"))}
    ${item("hide", "eyeOff", t("Sembunyikan dari Mix & radio"))}
    ${item("copy-link", "link", t("Salin tautan lagu"))}`;
  menu.classList.remove("hidden");
  // Jaga menu tetap di dalam jendela.
  const rect = menu.getBoundingClientRect();
  const left = Math.min(x, window.innerWidth - rect.width - 10);
  const top = Math.min(y, window.innerHeight - rect.height - 10);
  menu.style.left = `${Math.max(8, left)}px`;
  menu.style.top = `${Math.max(8, top)}px`;
  if (motionOk()) {
    menu.animate(
      [{ opacity: 0, transform: "translateY(-4px) scale(0.98)" }, { opacity: 1, transform: "none" }],
      { duration: 160, easing: "cubic-bezier(0.22, 1, 0.36, 1)" },
    );
  }
  menu.querySelector<HTMLElement>(".ctx-item")?.focus();
}

function queueInsert(song: Song, afterCurrent: boolean): void {
  if (queue.length === 0 || queueIndex < 0) {
    playContext([song], 0, "Antrean", true, true);
    return;
  }
  if (afterCurrent) {
    queue.splice(queueIndex + 1, 0, song);
    toast(t("“{title}” akan diputar berikutnya.", { title: song.title }), "success");
  } else {
    queue.push(song);
    toast(t("“{title}” ditambahkan ke antrean.", { title: song.title }), "success");
  }
  if (shuffle) shuffleBag.push(song.videoId);
  renderQueue();
  updateNowPlaying();
}

async function ctxAction(action: string): Promise<void> {
  const song = ctxSong;
  const list = ctxList;
  const index = ctxIndex;
  closeContextMenu();
  if (!song) return;
  switch (action) {
    case "play": {
      if (list === "__queue" && index >= 0) {
        if (index !== queueIndex) {
          playHistoryStack.push(queueIndex);
          await playAt(index);
        } else togglePlay();
      } else if (lists[list]?.[index]) {
        const fromPlaylist = list === "playlist" && openPlaylistId;
        const playlist = fromPlaylist
          ? state.playlists.find((pl) => pl.id === openPlaylistId)
          : undefined;
        void playContext(
          lists[list], index,
          playlist ? playlistDisplayName(playlist) : (LIST_LABEL[list] ?? "Antrean"),
          list !== "downloads", !playlist,
          list === "search" || list === "quick",
        );
      } else {
        playContext([song], 0, "Antrean", true, true);
      }
      break;
    }
    case "play-next":
      queueInsert(song, true);
      break;
    case "add-queue":
      queueInsert(song, false);
      break;
    case "add-playlist":
      addToPlaylistModal(song);
      break;
    case "download":
      await startDownload(song);
      break;
    case "delete-download": {
      const item = downloads.find((d) => d.song.videoId === song.videoId);
      confirmModal(
        t("Hapus unduhan?"),
        t("File offline “{title}” ({size}) dihapus dari perangkat. Lagunya tetap ada di playlist dan bisa diunduh lagi.", {
          title: song.title, size: fmtBytes(item?.sizeBytes ?? 0),
        }),
        t("Hapus unduhan"),
        () => {
          void (async () => {
            try {
              await api.deleteDownload(song.videoId);
              toast(t("Unduhan dihapus."), "success");
              await refreshDownloads();
            } catch {
              toast(t("Unduhan belum bisa dihapus. Coba lagi sebentar lagi."), "error");
            }
          })();
        },
      );
      break;
    }
    case "hide":
      hideModal(song);
      break;
    case "copy-link":
      try {
        await navigator.clipboard.writeText(`https://music.youtube.com/watch?v=${song.videoId}`);
        toast(t("Tautan lagu disalin."), "success");
      } catch {
        toast(t("Tautan lagu belum bisa disalin. Coba lagi sebentar lagi."), "error");
      }
      break;
  }
}

// ---------------------------------------------------------------------------
// Pencarian cepat di sidebar (0.5.0): ketik -> hasil langsung di
// bawahnya, klik hasil memutar, Enter membuka halaman Cari penuh.
// ---------------------------------------------------------------------------

let quickQuery = "";
let quickResults: Song[] = [];
let quickLoading = false;
let quickSeq = 0;
let quickTimer: number | undefined;

function renderQuickSearch(): void {
  const box = $("#quick-search");
  if (!box) return;
  const active = document.activeElement?.id === "quick-input";
  const value = $<HTMLInputElement>("#quick-input")?.value ?? quickQuery;
  box.innerHTML = `
    <div class="quick-box">
      ${icon("search", 16)}
      <input id="quick-input" type="text" placeholder="${esc(t("Cari cepat…"))}" aria-label="${esc(t("Cari cepat"))}" value="${esc(value)}" autocomplete="off" spellcheck="false" />
      <kbd class="quick-kbd">Ctrl F</kbd>
    </div>
    <div id="quick-results" class="${quickQuery.trim() ? "" : "hidden"}">${quickResultsHtml()}</div>`;
  const input = $<HTMLInputElement>("#quick-input");
  input?.addEventListener("input", () => onQuickInput(input.value));
  input?.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      openFullSearch(input.value);
    } else if (e.key === "Escape") {
      quickQuery = "";
      quickResults = [];
      renderQuickSearch();
      input.blur();
    }
  });
  if (active && input) {
    input.focus();
    input.setSelectionRange(input.value.length, input.value.length);
  }
}

function quickResultsHtml(): string {
  if (quickLoading && quickResults.length === 0) {
    return `<div class="quick-status"><span class="spinner"></span> ${esc(t("Mencari {query}", { query: quickQuery }))}</div>`;
  }
  if (quickResults.length === 0) {
    return `<div class="quick-status muted">${esc(t("Tidak ada hasil untuk “{query}”. Coba kata kunci lain.", { query: quickQuery }))}</div>`;
  }
  lists["quick"] = quickResults;
  return quickResults
    .map(
      (song, i) => `<button class="quick-row" data-action="play-song" data-list="quick" data-i="${i}" title="${esc(t("Putar {title}", { title: song.title }))}">
        ${thumb(song, "quick-thumb")}
        <span class="queue-meta">
          <span class="queue-title">${esc(song.title)}</span>
          <span class="queue-sub muted">${esc(song.artist)}</span>
        </span>
        <span class="muted small">${fmtDur(song.durationSeconds)}</span>
      </button>`,
    )
    .join("");
}

function onQuickInput(value: string): void {
  quickQuery = value;
  const seq = ++quickSeq;
  window.clearTimeout(quickTimer);
  const resultsBox = $("#quick-results");
  if (!value.trim()) {
    quickResults = [];
    quickLoading = false;
    resultsBox?.classList.add("hidden");
    return;
  }
  quickLoading = true;
  if (resultsBox) {
    resultsBox.classList.remove("hidden");
    resultsBox.innerHTML = quickResultsHtml();
  }
  quickTimer = window.setTimeout(() => {
    void (async () => {
      try {
        const songs = await api.searchSongs(value.trim());
        if (seq !== quickSeq) return;
        quickResults = songs.slice(0, 6);
      } catch {
        if (seq !== quickSeq) return;
        quickResults = [];
      } finally {
        if (seq === quickSeq) {
          quickLoading = false;
          const box = $("#quick-results");
          if (box) box.innerHTML = quickResultsHtml();
        }
      }
    })();
  }, 350);
}

function openFullSearch(query: string): void {
  navigate("search");
  searchQuery = query;
  const input = $<HTMLInputElement>("#search-input");
  if (input) input.value = query;
  if (query.trim()) onSearchInput(query);
  input?.focus();
}

function setupGlobalEvents(): void {
  // Fallback thumbnail rusak tanpa handler inline (CSP ketat).
  document.addEventListener("error", (e) => {
    const img = e.target as HTMLImageElement;
    if (img?.tagName === "IMG" && img.dataset.thumbFallback) {
      const original = img.dataset.thumbOriginal;
      if (original && img.src !== original) {
        // Versi HD gagal (mis. maxres tidak ada): turun ke asli.
        delete img.dataset.thumbOriginal;
        img.src = original;
        return;
      }
      delete img.dataset.thumbFallback;
      img.src = "/logo.svg";
    }
  }, true);
  // Klik kanan lagu di mana pun -> menu konteks WaveList.
  document.addEventListener("contextmenu", (e) => {
    const target = e.target as HTMLElement;
    if (target.closest("input, textarea, select")) return; // menu teks bawaan
    const row = target.closest<HTMLElement>("[data-row-for]");
    const queueRow = target.closest<HTMLElement>(".queue-row");
    let song: Song | null = null;
    let list = "";
    let index = -1;
    if (row) {
      const playBtn = row.querySelector<HTMLElement>('[data-action="play-song"]');
      list = playBtn?.dataset.list ?? "";
      index = Number(playBtn?.dataset.i ?? -1);
      song = lists[list]?.[index] ?? findSongAnywhere(row.dataset.rowFor ?? "");
    } else if (queueRow) {
      const jump = queueRow.querySelector<HTMLElement>('[data-action="queue-jump"]');
      index = Number(jump?.dataset.i ?? -1);
      list = "__queue";
      song = queue[index] ?? null;
    }
    if (!song) return;
    e.preventDefault();
    openContextMenu(e.clientX, e.clientY, song, list, index);
  });
  document.addEventListener("click", (e) => {
    const ctxItem = (e.target as HTMLElement).closest<HTMLElement>("[data-ctx]");
    if (ctxItem) {
      void ctxAction(ctxItem.dataset.ctx ?? "");
      return;
    }
    if (!(e.target as HTMLElement).closest("#ctx-menu")) closeContextMenu();
    const target = (e.target as HTMLElement).closest<HTMLElement>("[data-action]");
    if (!target) return;
    const action = target.dataset.action ?? "";
    // Klik backdrop modal menutup; klik isi modal tidak.
    if (action === "modal-close" && target.classList.contains("modal-backdrop") && e.target !== target) {
      return;
    }
    if ((target as HTMLButtonElement).disabled) return;
    void handleAction(action, target);
  });

  window.addEventListener("resize", closeContextMenu);
  $("#content")?.addEventListener("scroll", closeContextMenu, { passive: true });
  document.addEventListener("keydown", (e) => {
    const target = e.target as HTMLElement;
    const typing =
      target instanceof HTMLInputElement ||
      target instanceof HTMLTextAreaElement ||
      target instanceof HTMLSelectElement;
    // Ctrl/Cmd+F: fokus pencarian cepat sidebar (dari mana pun,
    // termasuk saat mengetik di kolom lain).
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "f") {
      e.preventDefault();
      const quick = $<HTMLInputElement>("#quick-input");
      quick?.focus();
      quick?.select();
      return;
    }
    if (e.key === "Escape") {
      if (!$("#ctx-menu")?.classList.contains("hidden")) closeContextMenu();
      else if (!$("#modal-root")?.classList.contains("hidden")) closeModal();
      else if (lyricsOpen) closeLyrics();
      else if (queueOpen) {
        queueOpen = false;
        renderQueue();
        updatePlayerBar();
      }
      return;
    }
    if (typing) {
      if (e.key === "Enter" && target.id === "modal-name-input") {
        void handleAction("modal-submit", target);
      }
      return;
    }
    // Spasi tidak membajak kontrol terfokus (Tahap B): tombol,
    // tautan, summary FAQ, dan kontrol interaktif lain menerima
    // aktivasi bawaannya. Spasi hanya Putar/Jeda bila fokus bukan
    // di kontrol interaktif dan tidak ada dialog terbuka.
    const interactive = target.closest(
      'button, a[href], summary, [role="button"], [contenteditable="true"]',
    );
    if (interactive && (e.code === "Space" || e.key === "Enter")) {
      // Elemen role=button non-bawaan (kartu playlist) tidak punya
      // aktivasi keyboard sendiri: klik-kan secara manual.
      if (interactive.getAttribute("role") === "button" && interactive.tagName !== "BUTTON") {
        e.preventDefault();
        if (!e.repeat) (interactive as HTMLElement).click();
      }
      return;
    }
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    if (!$("#modal-root")?.classList.contains("hidden")) return;
    if (e.code === "Space") {
      e.preventDefault();
      if (!e.repeat) togglePlay();
    } else if (e.key === "ArrowRight" && currentSong()) {
      e.preventDefault();
      audio.currentTime = Math.min(audio.duration || 0, audio.currentTime + 10);
      updateProgress();
    } else if (e.key === "ArrowLeft" && currentSong()) {
      e.preventDefault();
      audio.currentTime = Math.max(0, audio.currentTime - 10);
      updateProgress();
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      setVolume(volume + 0.05);
    } else if (e.key === "ArrowDown") {
      e.preventDefault();
      setVolume(volume - 0.05);
    } else if (!e.repeat && e.key.toLowerCase() === "l") {
      // L: buka/tutup pemutar layar penuh tab lirik.
      if (lyricsOpen) closeLyrics();
      else void openLyrics("lyrics");
    } else if (!e.repeat && e.key.toLowerCase() === "m") {
      muted = !muted;
      audio.muted = muted;
      updatePlayerBar();
    } else if (!e.repeat && e.key.toLowerCase() === "n") {
      void nextTrack();
    } else if (!e.repeat && e.key.toLowerCase() === "p") {
      void prevTrack();
    }
  });
}

// Mode hemat saat jendela tersembunyi: matikan animasi/transisi CSS
// (kelas doc-hidden) dan segarkan UI sekali saat kembali terlihat.
function setupVisibilitySaver(): void {
  const apply = () => {
    document.documentElement.classList.toggle("doc-hidden", document.hidden);
    if (!document.hidden) {
      updateProgress();
      updateLyricsActive(true);
    }
  };
  document.addEventListener("visibilitychange", apply);
  window.addEventListener("blur", () => document.documentElement.classList.add("doc-blurred"));
  window.addEventListener("focus", () => document.documentElement.classList.remove("doc-blurred"));
  apply();
}

// Event dari backend: progres unduhan, tray, tombol media.
async function setupBackendEvents(): Promise<void> {
  if (!isTauri) return;
  try {
    await listen<{ lines: string[]; done: number; total: number; target?: string }>(
      "translation-progress",
      (event) => {
        if (!translating || !lyricsData) return;
        if (event.payload?.target && event.payload.target !== lyricsTranslatedTarget) return;
        const lines = event.payload?.lines;
        if (Array.isArray(lines) && lines.length === lyricsData.lines.length) {
          lyricsTranslated = lines;
          showTranslation = true;
          renderLyricsOverlay();
        }
      },
    );
    await listen<DownloadProgress>("download-progress", (event) => {
      onDownloadProgress(event.payload);
    });
    await listen<{ downloaded: number; total: number; percent: number }>(
      "update-download-progress",
      (event) => {
        if (!updateDownloading) return;
        const percent = event.payload?.percent;
        if (typeof percent !== "number") return;
        updateDownloadPercent = Math.min(100, Math.max(0, Math.round(percent)));
        renderUpdateBanner();
        if (view === "settings") renderContent();
      },
    );
    const onControl = (action: string) => {
      if (action === "playpause" || action === "play" || action === "pause") togglePlay();
      else if (action === "next") void nextTrack();
      else if (action === "prev" || action === "previous") void prevTrack();
      else if (action === "stop") stopPlayback();
    };
    await listen<{ action: string }>("mini-action", (event) => {
      const action = event.payload?.action ?? "";
      if (action === "ready") {
        miniOpen = true;
        miniStateSignature = "";
        emitMiniState(true);
      } else if (action === "close") {
        miniOpen = false;
        $("#btn-mini")?.classList.remove("on");
        $("#np-mini")?.classList.remove("on");
        void api.setMiniPlayer(false).catch(() => undefined);
      } else if (action === "expand") {
        void api.showMainWindow();
      } else {
        onControl(action);
      }
    });
    await listen("mini-closed", () => {
      miniOpen = false;
      $("#btn-mini")?.classList.remove("on");
      $("#np-mini")?.classList.remove("on");
    });
    await listen<{ action: string }>("tray-action", (event) => onControl(event.payload?.action ?? ""));
    await listen<{ action: string }>("media-key", (event) => onControl(event.payload?.action ?? ""));
  } catch (e) {
    toast(t("Sebagian fitur belum terhubung. Tutup lalu buka lagi WaveList; bila tetap begitu, perbarui aplikasi."), "error");
  }
}

// ---------------------------------------------------------------------------
// Init
// ---------------------------------------------------------------------------

async function init(): Promise<void> {
  // Tema dari cermin localStorage dulu (render pertama langsung
  // benar), diselaraskan dari settings sesudah state termuat.
  applyTheme(themePrefFromStorage());
  applyStaticLabels();
  renderPlayerBar();
  setupAudioEvents();
  setupMediaSession();
  setupGlobalEvents();
  setupVisibilitySaver();
  renderAll();

  if (!isTauri) {
    stateLoaded = true;
    renderAll();
    toast(t("Mode pratinjau browser — data dan pemutaran hanya jalan di aplikasi WaveList di komputer."), "info");
    maybeShowOnboarding();
    return;
  }
  try {
    state = normState(await api.loadState());
  } catch (e) {
    toast(t("Data tersimpanmu belum bisa dimuat, jadi WaveList mulai dari kosong. Playlist dan riwayat lama tidak ditampilkan kali ini."), "error");
    state = defaultState();
  }
  stateLoaded = true;
  applyTheme(state.settings.theme);
  volume = state.settings.volume;
  muted = volume === 0;
  audio.volume = volume;
  audio.muted = muted;
  void api.setCloseToTray(state.settings.closeToTray);
  renderAll();
  maybeShowOnboarding();
  await setupBackendEvents();
  try {
    appVersion = await api.appVersion();
    renderNav();
    if (view === "settings") renderContent();
  } catch {
    appVersion = "";
  }
  void refreshDownloads(false);
  void checkForUpdate(false);
}

void init();
