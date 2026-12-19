// WaveList Desktop — frontend Vite + TypeScript vanilla (tanpa framework).
// Semua data & jaringan lewat command Tauri (src-tauri); file ini murni UI,
// antrean/radio, riwayat, dan pemutaran HTMLAudioElement.
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { open as openDialog, save as saveDialog } from "@tauri-apps/plugin-dialog";
import "./style.css";
import {
  effectiveTranslateTarget,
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

interface Settings {
  quality: Quality;
  downloadQuality: Quality | null;
  sleepFadeSeconds: number; // 5 | 10 | 20 (Android 0.8.0)
}

interface DailyMixEntry {
  song: Song;
  reason: string;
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

type View = "home" | "search" | "playlists" | "downloads" | "stats" | "settings";
type RepeatMode = "off" | "all" | "one";

const LIKED_ID = "liked";
const RELEASES_URL = "https://github.com/iluser/WaveList/releases";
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
  lyrics: '<rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21"/>',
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

function errMsg(e: unknown): string {
  if (typeof e === "string") return e;
  if (e instanceof Error) return e.message;
  try {
    return JSON.stringify(e);
  } catch {
    return String(e);
  }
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
  if (!isTauri) throw new Error(t("Fitur ini hanya jalan di aplikasi desktop WaveList."));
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
  appVersion: () => inv<string>("app_version"),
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

// ---------------------------------------------------------------------------
// State aplikasi
// ---------------------------------------------------------------------------

function defaultState(): AppState {
  return {
    playlists: [{ id: LIKED_ID, name: LIKED_NAME, liked: true, songs: [] }],
    history: [],
    settings: { quality: "high", downloadQuality: null, sleepFadeSeconds: 5 },
    dailyMix: null,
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
let mixError = "";
let mixAttemptedFor = ""; // kunci tanggal yang sudah dicoba dibuat sesi ini

// Pencarian
let searchQuery = "";
let searchResults: Song[] = [];
let searchLoading = false;
let searchError = "";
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
let updateCheckNote: { key: string; params?: Record<string, string> } | null = null;

// Impor playlist (link Spotify/YouTube)
type ImportStatus = "pending" | "searching" | "matched" | "failed" | "duplicate";
interface ImportRow {
  track: ImportTrack;
  status: ImportStatus;
  song: Song | null;
  note: string;
}
let importPhase: "idle" | "fetching" | "matching" | "done" = "idle";
let importRows: ImportRow[] = [];
let importName = "";
let importSource = "";
let importTruncated = false;
let importError = "";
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
      entries.push({ song, reason: typeof e.reason === "string" ? e.reason : "" });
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
  return {
    playlists,
    history,
    settings: {
      quality: normQuality(s.quality) ?? "high",
      downloadQuality: normQuality(s.downloadQuality),
      sleepFadeSeconds: [5, 10, 20].includes(fade) ? fade : 5,
    },
    dailyMix,
  };
}

let saveTimer: number | undefined;
function persist(immediate = false): void {
  window.clearTimeout(saveTimer);
  const run = () => {
    // Kontrak state backend: downloadQuality string. Semantik "ikuti stream"
    // (null di memori & cadangan Android) diterjemahkan jadi kualitas stream.
    const payload: AppState = {
      ...state,
      settings: {
        ...state.settings,
        downloadQuality: state.settings.downloadQuality ?? state.settings.quality,
      },
    };
    api.saveState(payload).catch((e) => toast(t("Gagal menyimpan data: {error}", { error: errMsg(e) }), "error"));
  };
  if (immediate) run();
  else saveTimer = window.setTimeout(run, 500);
}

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

function openModal(html: string): void {
  const root = $("#modal-root");
  if (!root) return;
  root.innerHTML = `<div class="modal-backdrop" data-action="modal-close"><div class="modal" role="dialog">${html}</div></div>`;
  root.classList.remove("hidden");
  const input = $<HTMLInputElement>(".modal input");
  if (input) {
    input.focus();
    input.select();
  }
}
function closeModal(): void {
  const root = $("#modal-root");
  if (!root) return;
  root.classList.add("hidden");
  root.innerHTML = "";
}

// Modal nama (buat / ganti nama playlist). onSubmit menerima nama ter-trim.
let modalSubmit: ((value: string) => void) | null = null;
function nameModal(title: string, initial: string, submitLabel: string, onSubmit: (v: string) => void): void {
  modalSubmit = onSubmit;
  openModal(`
    <h3>${esc(title)}</h3>
    <input id="modal-name-input" class="text-input" type="text" value="${esc(initial)}" placeholder="${esc(t("Nama playlist"))}" maxlength="80" />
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

// ---------------------------------------------------------------------------
// Player & antrean
// ---------------------------------------------------------------------------

const audio = new Audio();
audio.preload = "auto";

let queue: Song[] = [];
let queueIndex = -1;
let queueLabel = "";
let radioTail = false;
let shuffle = false;
let repeat: RepeatMode = "off";
let isPlaying = false;
let isLoadingTrack = false;
let playHistoryStack: number[] = []; // indeks sebelumnya, untuk tombol prev saat shuffle
let loadToken = 0; // membatalkan resolusi URL lagu yang sudah diganti
let historyRecordedFor = -1; // loadToken yang riwayatnya sudah dicatat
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

function currentSong(): Song | null {
  return queueIndex >= 0 && queueIndex < queue.length ? queue[queueIndex] : null;
}

function playContext(songs: Song[], startIndex: number, label: string, radio: boolean): void {
  if (songs.length === 0) return;
  queue = [...songs];
  queueLabel = label;
  radioTail = radio;
  playHistoryStack = [];
  consecutiveFailures = 0;
  void playAt(Math.min(Math.max(startIndex, 0), songs.length - 1));
}

async function playAt(index: number): Promise<void> {
  if (index < 0 || index >= queue.length) return;
  queueIndex = index;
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
    toast(t("Tidak bisa memutar “{title}”: {error}", { title: song.title, error: errMsg(e) }), "error");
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
    const song = currentSong();
    if (song) recordHistory(song);
    audio.currentTime = 0;
    await audio.play().catch(() => undefined);
    return;
  }
  playHistoryStack.push(queueIndex);
  if (shuffle && queue.length > 1) {
    let next = queueIndex;
    while (next === queueIndex) next = Math.floor(Math.random() * queue.length);
    await playAt(next);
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
    if (last) playContext([last], 0, "Terakhir diputar", true); // label = kunci i18n, diterjemahkan saat render antrean
    else toast(t("Pilih lagu dulu untuk diputar."), "info");
    return;
  }
  if (audio.paused) {
    void audio.play().catch((e) => toast(t("Tidak bisa memutar: {error}", { error: errMsg(e) }), "error"));
  } else {
    audio.pause();
  }
}

function stopPlayback(): void {
  loadToken += 1;
  audio.pause();
  audio.removeAttribute("src");
  audio.load();
  queue = [];
  queueIndex = -1;
  queueLabel = "";
  radioTail = false;
  playHistoryStack = [];
  isPlaying = false;
  isLoadingTrack = false;
  updatePlayerBar();
  renderQueue();
  refreshPlayingRows();
  closeLyrics();
  cancelSleepTimer(true);
  toast(t("Pemutaran dihentikan, antrean dikosongkan."), "info");
}

// Ekor radio: lagu terkait lagu yang sedang bunyi, diisi ulang saat sisa ≤ 3.
async function maybeRefillRadio(): Promise<void> {
  if (!radioTail || refilling) return;
  const remaining = queue.length - 1 - queueIndex;
  if (remaining > 3) return;
  const seed = currentSong();
  if (!seed) return;
  refilling = true;
  try {
    const related = await api.relatedSongs(seed.videoId);
    const known = new Set(queue.map((s) => s.videoId));
    const fresh = related.filter((s) => !known.has(s.videoId));
    if (fresh.length > 0) {
      queue = [...queue, ...fresh.slice(0, 20)];
      renderQueue();
    }
  } catch {
    // Radio gagal diam saja — antrean konteks tetap jalan; error jujur hanya
    // untuk aksi yang diminta pengguna langsung.
  } finally {
    refilling = false;
  }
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
    // Riwayat dicatat saat lagu benar-benar bunyi, sekali per pemuatan.
    const song = currentSong();
    if (song && historyRecordedFor !== loadToken) {
      historyRecordedFor = loadToken;
      recordHistory(song);
    }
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
  if (!silent) toast(t("Sleep timer dibatalkan."), "info");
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
    toast(t("Sleep timer selesai — musik dijeda. Selamat istirahat, Bos."), "info");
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
        toast(t("Sleep timer selesai — musik dijeda. Selamat istirahat, Bos."), "info");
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
    if (!currentSong()) { toast(t("Putar lagu dulu untuk sleep timer akhir lagu."), "info"); return; }
    sleepAtSongEnd = true;
    toast(t("Musik akan dijeda di akhir lagu ini."), "success");
  } else {
    sleepEndsAt = Date.now() + minutes * 60_000;
    sleepTick = window.setInterval(() => {
      const remaining = sleepRemainingMs();
      updateSleepUi();
      if (remaining !== null && remaining <= 0) finishSleep();
    }, 500);
    toast(t("Sleep timer {n} menit — fade {s} detik di akhir.", { n: minutes, s: state.settings.sleepFadeSeconds }), "success");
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
    <h3>${icon("moon", 20)} ${t("Sleep timer")}</h3>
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
const VIEW_ORDER: View[] = ["home", "search", "playlists", "downloads", "stats", "settings"];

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
  { view: "settings", label: "Pengaturan", icon: "gear" },
];

function renderNav(): void {
  const nav = $("#main-nav");
  if (!nav) return;
  nav.innerHTML = NAV.map(
    (n) => `<button class="nav-item ${view === n.view ? "active" : ""}" data-action="nav" data-view="${n.view}">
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
    ? `<img class="${cls}" src="${esc(song.thumbnailUrl)}" alt="" width="120" height="120" loading="lazy" decoding="async" onerror="this.onerror=null;this.src='/logo.svg'" />`
    : `<div class="${cls} thumb-fallback">${icon("music", 22)}</div>`;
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
    <button class="row-play" data-action="play-song" data-list="${opts.list}" data-i="${opts.index}" title="${esc(t("Putar"))}">
      ${thumb(song, "row-thumb")}
      <span class="row-play-overlay">${icon(isCurrent && isPlaying ? "pause" : "play", 18)}</span>
    </button>
    <div class="row-main" data-action="play-song" data-list="${opts.list}" data-i="${opts.index}">
      <div class="row-title">${esc(song.title)}${opts.extraBadge ? ` <span class="badge">${esc(opts.extraBadge)}</span>` : ""}</div>
      <div class="row-sub muted">${esc(song.artist)}${song.album ? ` · ${esc(song.album)}` : ""}</div>
      ${dl ? `<div class="row-progress"><div class="progress-track"><div class="progress-fill" data-dl-fill="${esc(song.videoId)}" style="width:${Math.min(100, Math.max(0, dl.percent))}%"></div></div><span class="small muted" data-dl-label="${esc(song.videoId)}">${esc(t("Mengunduh {n}%", { n: Math.round(dl.percent) }))}</span></div>` : ""}
    </div>
    <div class="row-dur muted">${fmtDur(song.durationSeconds)}</div>
    <div class="row-actions">
      <button class="icon-btn ${liked ? "liked" : ""}" data-action="like" data-video="${esc(song.videoId)}" data-like-for="${esc(song.videoId)}" title="${esc(t(liked ? "Hapus dari {name}" : "Tambah ke {name}", { name: t(LIKED_NAME) }))}">${icon(liked ? "heartFill" : "heart", 18)}</button>
      <button class="icon-btn" data-action="add-to-playlist-open" data-list="${opts.list}" data-i="${opts.index}" title="${esc(t("Tambah ke playlist"))}">${icon("plus", 18)}</button>
      ${
        opts.removableFrom
          ? `<button class="icon-btn" data-action="remove-from-playlist" data-playlist="${esc(opts.removableFrom)}" data-video="${esc(song.videoId)}" title="${esc(t("Hapus dari playlist"))}">${icon("trash", 18)}</button>`
          : `<button class="icon-btn ${alreadyDownloaded ? "done" : ""}" data-action="download-song" data-list="${opts.list}" data-i="${opts.index}" title="${esc(t(alreadyDownloaded ? "Sudah terunduh" : "Unduh untuk offline"))}" ${alreadyDownloaded || dl ? "disabled" : ""}>${icon(alreadyDownloaded ? "check" : "download", 18)}</button>`
      }
      ${opts.deleteDownload ? `<button class="icon-btn" data-action="delete-download" data-video="${esc(song.videoId)}" title="${esc(t("Hapus unduhan"))}">${icon("trash", 18)}</button>` : ""}
    </div>
  </div>`;
}

function songCard(song: Song, list: string, index: number, sub: string, reason = ""): string {
  const isCurrent = currentSong()?.videoId === song.videoId;
  return `<div class="song-card ${isCurrent ? "current" : ""}" data-row-for="${esc(song.videoId)}">
    <button class="card-art" data-action="play-song" data-list="${list}" data-i="${index}" title="${esc(t("Putar {title}", { title: song.title }))}">
      ${thumb(song, "card-thumb")}
      <span class="card-play">${icon(isCurrent && isPlaying ? "pause" : "play", 22)}</span>
    </button>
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

function renderPlayerBar(): void {
  const bar = $("#player-bar");
  if (!bar) return;
  bar.innerHTML = `
    <div class="player-left">
      <div id="player-art"></div>
      <div class="player-meta">
        <div id="player-title" class="player-title">${t("Belum ada lagu")}</div>
        <div id="player-artist" class="player-artist muted">${t("Pilih lagu untuk mulai mendengar")}</div>
      </div>
      <button class="icon-btn" id="player-like" data-action="like-current" title="${esc(t(LIKED_NAME))}" disabled>${icon("heart", 20)}</button>
    </div>
    <div class="player-center">
      <div class="player-controls">
        <button class="icon-btn toggle" id="btn-shuffle" data-action="shuffle" title="${esc(t("Acak"))}">${icon("shuffle", 18)}</button>
        <button class="icon-btn" data-action="prev" title="${esc(t("Sebelumnya"))}">${icon("prev", 22)}</button>
        <button class="play-btn" id="btn-play" data-action="toggle-play" title="${esc(t("Putar/Jeda"))}">${icon("play", 24)}</button>
        <button class="icon-btn" data-action="next" title="${esc(t("Berikutnya"))}">${icon("next", 22)}</button>
        <button class="icon-btn" data-action="stop" title="${esc(t("Berhenti & kosongkan antrean"))}">${icon("stop", 16)}</button>
        <button class="icon-btn toggle" id="btn-repeat" data-action="repeat" title="${esc(t("Ulangi"))}">${icon("repeat", 18)}<span class="repeat-one hidden">1</span></button>
      </div>
      <div class="player-progress">
        <span id="time-current" class="time muted">0:00</span>
        <input id="seek" type="range" min="0" max="1000" value="0" step="1" aria-label="${esc(t("Posisi lagu"))}" />
        <span id="time-total" class="time muted">0:00</span>
      </div>
    </div>
    <div class="player-right">
      <span id="sleep-chip" class="sleep-chip hidden"></span>
      <button class="icon-btn toggle" id="btn-sleep" data-action="sleep-open" title="${esc(t("Sleep timer"))}">${icon("moon", 20)}</button>
      <button class="icon-btn" data-action="open-lyrics" title="${esc(t("Lirik"))}">${icon("lyrics", 20)}</button>
      <button class="icon-btn toggle" id="btn-queue" data-action="toggle-queue" title="${esc(t("Antrean"))}">${icon("queue", 20)}</button>
      <button class="icon-btn" id="btn-mute" data-action="mute" title="${esc(t("Suara"))}">${icon("volume", 20)}</button>
      <input id="volume" type="range" min="0" max="100" value="${Math.round(volume * 100)}" aria-label="${esc(t("Volume"))}" />
    </div>`;
  const seek = $<HTMLInputElement>("#seek");
  seek?.addEventListener("input", () => {
    const dur = audio.duration;
    if (Number.isFinite(dur) && dur > 0) {
      audio.currentTime = (Number(seek.value) / 1000) * dur;
      updateProgress(true);
    }
  });
  const vol = $<HTMLInputElement>("#volume");
  vol?.addEventListener("input", () => {
    volume = Number(vol.value) / 100;
    vol.style.setProperty("--fill", `${vol.value}%`);
    muted = volume === 0;
    sleepFading = false;
    audio.volume = volume;
    audio.muted = muted;
    updatePlayerBar();
  });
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

  const shuffleBtn = $("#btn-shuffle");
  shuffleBtn?.classList.toggle("on", shuffle);
  const repeatBtn = $("#btn-repeat");
  repeatBtn?.classList.toggle("on", repeat !== "off");
  repeatBtn?.querySelector(".repeat-one")?.classList.toggle("hidden", repeat !== "one");
  if (repeatBtn) {
    repeatBtn.title = t(
      repeat === "off" ? "Ulangi: mati" : repeat === "all" ? "Ulangi: semua" : "Ulangi: satu lagu",
    );
  }
  $("#btn-queue")?.classList.toggle("on", queueOpen);
  const lyricsFootPlay = $(".lyrics-foot .play-btn");
  if (lyricsFootPlay) lyricsFootPlay.innerHTML = icon(isPlaying ? "pause" : "play", 28);
  const muteBtn = $("#btn-mute");
  if (muteBtn) muteBtn.innerHTML = icon(muted || volume === 0 ? "mute" : "volume", 20);
  updateProgress();
  updateSleepUi();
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
  if (!fromSeek && document.activeElement !== seek) {
    seek.value = dur > 0 ? String(Math.round((pos / dur) * 1000)) : "0";
  }
  seek.style.setProperty("--fill", `${dur > 0 ? (pos / dur) * 100 : 0}%`);
  cur.textContent = fmtDur(pos);
  tot.textContent = fmtDur(dur);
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
        ${isCurrent ? "" : `<button class="icon-btn small" data-action="queue-remove" data-i="${i}" title="${esc(t("Hapus dari antrean"))}">${icon("x", 15)}</button>`}
      </div>`;
    })
    .join("");
  drawer.innerHTML = `
    <div class="drawer-head">
      <div>
        <h3>${t("Antrean")}</h3>
        <div class="muted small">${esc(queueLabel ? t(queueLabel) : "—")}${radioTail ? ` · ${esc(t("radio terkait aktif"))}` : ""} · ${esc(t("{n} lagu", { n: queue.length }))}</div>
      </div>
      <div class="drawer-head-actions">
        <button class="btn btn-ghost small" data-action="queue-clear" ${queue.length === 0 ? "disabled" : ""}>${t("Kosongkan")}</button>
        <button class="icon-btn" data-action="toggle-queue" title="${esc(t("Tutup antrean"))}">${icon("x", 18)}</button>
      </div>
    </div>
    <div class="drawer-body">
      ${queue.length === 0 ? emptyState("queue", t("Antrean kosong"), t("Putar lagu dari Beranda, Cari, atau Playlist — lagu terkait akan mengisi ekor radio otomatis.")) : items}
    </div>`;
}

// ---------------------------------------------------------------------------
// View: Beranda
// ---------------------------------------------------------------------------

function greeting(): string {
  const h = new Date().getHours();
  if (h < 4) return t("Masih terjaga, Bos?");
  if (h < 11) return t("Selamat pagi, Bos");
  if (h < 15) return t("Selamat siang, Bos");
  if (h < 19) return t("Selamat sore, Bos");
  return t("Selamat malam, Bos");
}

// --- Mix Harian: cermin persis DailyMix.kt Android 0.8.0 ---
// Konstanta/formula sama; probe scripts/probe-daily-mix.py memirror
// logika yang sama. Ubah di sini, ubah juga di Android + probe.

const MIX_SEED_COUNT = 5;
const MIX_MAX_SONGS = 28;
const MIX_POOL_SIZE = 30;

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

function mixSeedCandidates(history: HistoryEntry[], likedSongs: Song[]): MixSeedCandidate[] {
  const likedIds = new Set(likedSongs.map((s) => s.videoId));
  const byId = new Map<string, MixSeedCandidate>();
  history.forEach((entry, rank) => {
    const song = entry.song;
    if (!song.videoId) return;
    const recentBonus = Math.max(0, 3.5 - rank * 0.35);
    const weight =
      1.0 + (likedIds.has(song.videoId) ? 6.0 : 0) +
      Math.min(entry.playCount, 20) * 0.8 + recentBonus;
    byId.set(song.videoId, {
      song, weight, liked: likedIds.has(song.videoId),
      playCount: entry.playCount, lastPlayedAt: entry.lastPlayedAt,
    });
  });
  for (const song of likedSongs) {
    if (!song.videoId || byId.has(song.videoId)) continue;
    byId.set(song.videoId, { song, weight: 7.0, liked: true, playCount: 0, lastPlayedAt: 0 });
  }
  return [...byId.values()].sort(
    (a, b) => b.weight - a.weight || b.lastPlayedAt - a.lastPlayedAt ||
      a.song.videoId.localeCompare(b.song.videoId),
  );
}

// LCG 64-bit + FNV-1a tanggal, sama persis Android (BigInt supaya eksak).
function mixRng(seed: bigint): () => number {
  let st = seed === 0n ? 0x2545f4914f6cdd1dn : BigInt.asUintN(64, seed);
  return () => {
    st = BigInt.asUintN(64, st * 6364136223846793005n + 1442695040888963407n);
    return Number(st >> 11n) / 9007199254740992;
  };
}

function mixDateSeed(dateKey: string): bigint {
  let hash = 14695981039346656037n; // FNV-1a 64 offset basis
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

function mixReason(seed: MixSeedCandidate): string {
  const who = seed.song.artist.split(",")[0].trim() || seed.song.title.trim() || t("lagu favorit Bos");
  if (seed.liked) return t("karena Bos suka {who}", { who });
  if (seed.playCount >= 3) return t("karena Bos sering putar {who}", { who });
  return t("karena Bos dengar {who}", { who });
}

function blendDailyMix(
  seeds: MixSeedCandidate[], relatedBySeed: Song[][], knownIds: Set<string>,
): DailyMixEntry[] {
  const seedIds = new Set(seeds.map((s) => s.song.videoId));
  const out: DailyMixEntry[] = [];
  const seen = new Set<string>();
  const pass = (allowKnown: boolean) => {
    const maxLen = Math.max(0, ...relatedBySeed.map((l) => l.length));
    for (let i = 0; i < maxLen; i++) {
      for (let sIdx = 0; sIdx < seeds.length; sIdx++) {
        if (out.length >= MIX_MAX_SONGS) return;
        const song = relatedBySeed[sIdx]?.[i];
        if (!song || !song.videoId) continue;
        if (seedIds.has(song.videoId) || seen.has(song.videoId)) continue;
        if (!allowKnown && knownIds.has(song.videoId)) continue;
        seen.add(song.videoId);
        out.push({ song, reason: mixReason(seeds[sIdx]) });
      }
    }
  };
  pass(false);
  if (out.length < MIX_MAX_SONGS / 2) pass(true);
  return out;
}

async function generateDailyMix(force: boolean): Promise<void> {
  const today = mixDateKey();
  if (!force && state.dailyMix?.date === today) return;
  if (!force && mixAttemptedFor === today) return;
  const candidates = mixSeedCandidates(state.history, likedPlaylist().songs);
  if (candidates.length === 0) return;
  mixAttemptedFor = today;
  mixLoading = true;
  mixError = "";
  if (view === "home") renderContent();
  try {
    const seedBase = force ? BigInt(Date.now()) : mixDateSeed(today);
    const seeds = pickMixSeeds(candidates, seedBase);
    const relatedBySeed = await Promise.all(
      seeds.map((seed) => api.relatedSongs(seed.song.videoId).catch(() => [] as Song[])),
    );
    if (relatedBySeed.every((l) => l.length === 0)) {
      throw new Error(t("lagu terkait tidak tersedia (offline?)"));
    }
    const known = new Set<string>([
      ...state.history.map((e) => e.song.videoId),
      ...state.playlists.flatMap((pl) => pl.songs.map((s) => s.videoId)),
    ]);
    const entries = blendDailyMix(seeds, relatedBySeed, known);
    if (entries.length === 0) throw new Error(t("mix kosong"));
    state.dailyMix = { date: today, generatedAt: Date.now(), entries };
    persist(true);
  } catch (e) {
    // Offline/gagal: cache terakhir tetap tampil, tidak dikosongkan.
    mixError = errMsg(e);
  } finally {
    mixLoading = false;
    if (view === "home") renderContent();
  }
}

function homeView(): string {
  const recent = [...state.history].sort((a, b) => b.lastPlayedAt - a.lastPlayedAt).slice(0, 12);
  const frequent = [...state.history]
    .filter((e) => e.playCount > 1)
    .sort((a, b) => b.playCount - a.playCount || b.lastPlayedAt - a.lastPlayedAt)
    .slice(0, 12);
  lists["home-recent"] = recent.map((e) => e.song);
  lists["home-frequent"] = frequent.map((e) => e.song);
  lists["home-reco"] = (state.dailyMix?.entries ?? []).map((e) => e.song);

  const totalDownloadBytes = downloads.reduce((n, d) => n + d.sizeBytes, 0);
  const userPlaylists = state.playlists.filter((p) => !p.liked);

  let html = `<div class="page">
    <header class="page-head">
      <h1>${greeting()}</h1>
      <p class="muted">${t("Mau dengar apa hari ini?")}</p>
    </header>`;

  if (state.history.length === 0 && likedPlaylist().songs.length === 0) {
    html += `<section class="hero-card">
      <img src="/logo.svg" alt="" class="hero-logo" />
      <div>
        <h2>${t("Selamat datang di WaveList Desktop")}</h2>
        <p class="muted">${t("Cari lagu pertamamu — sesudah diputar, Beranda akan terisi terakhir & sering diputar plus rekomendasi lagu terkait.")}</p>
        <button class="btn btn-primary" data-action="nav" data-view="search">${icon("search", 16)} ${t("Cari lagu")}</button>
      </div>
    </section>`;
  } else {
    if (recent.length > 0) html += `<section>
      <div class="section-head"><h2>${t("Terakhir diputar")}</h2></div>
      <div class="card-row">${recent.map((e, i) => songCard(e.song, "home-recent", i, e.song.artist)).join("")}</div>
    </section>`;
    if (frequent.length > 0) {
      html += `<section>
        <div class="section-head"><h2>${t("Sering diputar")}</h2></div>
        <div class="card-row">${frequent.map((e, i) => songCard(e.song, "home-frequent", i, `${e.song.artist} · ${e.playCount}×`)).join("")}</div>
      </section>`;
    }
    const mix = state.dailyMix;
    const mixFresh = mix?.date === mixDateKey();
    html += `<section>
      <div class="section-head"><h2>${t("Mix Harian Untuk Bos")}</h2>
        <span class="muted small">${esc(t(mix ? (mixFresh ? "diperbarui besok" : "mix terakhir — memperbarui…") : "dari lagu disukai & sering diputar"))}</span>
        <button class="btn btn-ghost small section-refresh" data-action="mix-refresh" ${mixLoading ? "disabled" : ""} title="${esc(t("Buat mix baru sekarang"))}">${icon("refresh", 15)} ${t("Refresh")}</button>
      </div>
      ${
        mixLoading && !mix
          ? `<div class="skeleton-row">${"<div class=\"skeleton-card\"><div class=\"skeleton-art shimmer\"></div><div class=\"skeleton-line shimmer\"></div><div class=\"skeleton-line short shimmer\"></div></div>".repeat(6)}</div>`
          : mix && mix.entries.length > 0
            ? `${mixError ? `<p class="muted small">${esc(t("Mix baru gagal diambil ({error}) — menampilkan mix terakhir.", { error: mixError }))}</p>` : ""}
               <div class="card-row">${mix.entries.map((e, i) => songCard(e.song, "home-reco", i, e.song.artist, e.reason)).join("")}</div>`
            : mixError
              ? `<p class="error-line">${icon("alert", 16)} ${esc(t("Mix Harian gagal dibuat: {error}", { error: mixError }))} <button class="btn btn-ghost small" data-action="mix-refresh">${t("Coba lagi")}</button></p>`
              : `<p class="muted">${t("Mix Harian sedang disiapkan…")}</p>`
      }
    </section>`
  }

  html += `<section>
    <div class="section-head"><h2>${t("Koleksimu")}</h2></div>
    <div class="summary-grid">
      <button class="summary-card" data-action="open-playlist" data-playlist="${LIKED_ID}">
        <span class="summary-icon liked-icon">${icon("heartFill", 24)}</span>
        <span class="summary-main"><span class="summary-title">${esc(t(LIKED_NAME))}</span>
        <span class="muted small">${esc(t("{n} lagu", { n: likedPlaylist().songs.length }))}</span></span>
      </button>
      <button class="summary-card" data-action="nav" data-view="playlists">
        <span class="summary-icon">${icon("playlist", 24)}</span>
        <span class="summary-main"><span class="summary-title">${t("Playlist")}</span>
        <span class="muted small">${esc(t("{n} playlist · {m} lagu", { n: userPlaylists.length, m: userPlaylists.reduce((n, p) => n + p.songs.length, 0) }))}</span></span>
      </button>
      <button class="summary-card" data-action="nav" data-view="downloads">
        <span class="summary-icon">${icon("download", 24)}</span>
        <span class="summary-main"><span class="summary-title">${t("Unduhan")}</span>
        <span class="muted small">${esc(downloadsLoaded ? `${t("{n} lagu", { n: downloads.length })} · ${fmtBytes(totalDownloadBytes)}` : t("putar tanpa internet"))}</span></span>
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
      <input id="search-input" type="text" placeholder="${esc(t("Cari lagu…"))}" value="${esc(searchQuery)}" autocomplete="off" spellcheck="false" />
      ${searchLoading ? '<span class="spinner"></span>' : searchQuery ? `<button class="icon-btn small" data-action="search-clear" title="${esc(t("Bersihkan"))}">${icon("x", 16)}</button>` : ""}
    </div>
    <div id="search-results">${searchResultsHtml()}</div>
  </div>`;
}

function searchResultsHtml(): string {
  if (searchError) {
    return `<p class="error-line">${icon("alert", 16)} ${esc(t("Pencarian gagal: {error}", { error: searchError }))}</p>`;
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
    searchError = "";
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
        searchError = "";
      } catch (e) {
        if (seq !== searchSeq) return;
        searchResults = [];
        searchError = errMsg(e);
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
        `<button class="icon-btn small" data-action="search-clear" title="${esc(t("Bersihkan"))}">${icon("x", 16)}</button>`,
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
      return `<div class="playlist-card" data-action="open-playlist" data-playlist="${esc(p.id)}" role="button" tabindex="0">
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
        <p class="muted">${esc(t("{n} lagu", { n: playlist.songs.length }))}${playlist.songs.length ? ` · ${fmtDur(total)}` : ""}${playlist.liked ? ` · ${esc(t("lagu yang kamu beri hati"))}` : ""}</p>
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
    toast(t("Gagal memuat daftar unduhan: {error}", { error: errMsg(e) }), "error");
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
          <div class="row-title">${esc(p.videoId)}</div>
          <div class="row-progress"><div class="progress-track"><div class="progress-fill" data-dl-fill="${esc(p.videoId)}" style="width:${Math.min(100, Math.max(0, p.percent))}%"></div></div>
          <span class="small muted" data-dl-label="${esc(p.videoId)}">${esc(t("Mengunduh {n}%", { n: Math.round(p.percent) }))}${p.total > 0 ? ` · ${fmtBytes(p.downloaded)} / ${fmtBytes(p.total)}` : ""}</span></div>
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
        <button class="btn btn-primary" data-action="recap-download">${icon("image", 16)} ${t("Unduh recap PNG")}</button>
        <button class="btn btn-soft" data-action="recap-copy">${icon("copy", 16)} ${t("Salin recap")}</button>
      </div>
    </header>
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
    periodLabel: "Sepanjang waktu",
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
  ctx.fillText(`Recap dengar · ${data.periodLabel}`, 204, 192);

  label("TOTAL DENGAR", M, 302);
  const minutesText = data.totalMinutes.toLocaleString(localeTag());
  let minutesSize = 190;
  ctx.font = font(minutesSize, true);
  while (minutesSize > 72 && ctx.measureText(minutesText).width > CW) {
    minutesSize -= 10; ctx.font = font(minutesSize, true);
  }
  ctx.fillStyle = white; ctx.fillText(minutesText, M, 452);
  ctx.font = font(42); ctx.fillStyle = muted;
  ctx.fillText(`menit dengar · ${data.totalPlays} putaran tercatat`, M, 512);

  label("LAGU TERATAS", M, 596);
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
  ctx.fillText(ellipsize(data.topSong?.song.title ?? "Belum ada lagu teratas", textW), textX, 716);
  ctx.font = font(40); ctx.fillStyle = muted;
  ctx.fillText(ellipsize(data.topSong?.song.artist ?? "", textW), textX, 770);
  if (data.topSong) {
    ctx.font = font(36, true); ctx.fillStyle = green;
    ctx.fillText(`${data.topSong.plays}× diputar`, textX, 822);
  }

  const halfW = (CW - 24) / 2, rightX = M + halfW + 24;
  card(M, 916, halfW, 190); card(rightX, 916, halfW, 190);
  label("ARTIS TERATAS", M + 28, 968, 30);
  ctx.font = font(52, true); ctx.fillStyle = white;
  ctx.fillText(ellipsize(data.topArtist?.artist ?? "—", halfW - 56), M + 28, 1034);
  ctx.font = font(34); ctx.fillStyle = muted;
  ctx.fillText(data.topArtist ? `${data.topArtist.plays}× diputar` : "belum ada data", M + 28, 1080);
  label("JAM FAVORIT", rightX + 28, 968, 30);
  ctx.font = font(52, true); ctx.fillStyle = white;
  ctx.fillText(data.favoriteHour !== null ? `${String(data.favoriteHour).padStart(2, "0")}.00` : "—", rightX + 28, 1034);
  ctx.font = font(34); ctx.fillStyle = muted;
  ctx.fillText(ellipsize(data.favoriteHour !== null ? "paling sering dengar" : "belum ada data", halfW - 56), rightX + 28, 1080);

  const heights = [26,44,62,38,74,52,30,66,88,48,34,70,56,92,42,28,64,80,50,36,72,58,40,84,46,30,68,54,90,44,32,62,76,48,36,58];
  const colors = [cyan, teal, mint, green];
  const barW = 14, gap = (CW - heights.length * barW) / (heights.length - 1);
  heights.forEach((h, i) => {
    ctx.globalAlpha = 0.43; ctx.fillStyle = colors[i % colors.length];
    rr(M + i * (barW + gap), 1218 - h, barW, h, barW / 2); ctx.fill();
  });
  ctx.globalAlpha = 1;
  ctx.font = font(34, true); ctx.fillStyle = white;
  ctx.fillText("WaveList · dengarkan musikmu", M, 1296);
  ctx.font = font(26); ctx.fillStyle = muted;
  const note = "dari riwayat di perangkat ini";
  ctx.fillText(note, W - M - ctx.measureText(note).width, 1296);
  return canvas;
}

function recapBlob(canvas: HTMLCanvasElement): Promise<Blob> {
  return new Promise((resolve, reject) =>
    canvas.toBlob((b) => (b ? resolve(b) : reject(new Error(t("render PNG gagal")))), "image/png"));
}

async function downloadRecap(): Promise<void> {
  try {
    const canvas = await renderRecapCanvas(recapData());
    const blob = await recapBlob(canvas);
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url; a.download = "wavelist-recap.png"; a.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 4000);
    toast(t("Recap PNG diunduh — siap dibagikan ke sosmed."), "success");
  } catch (e) {
    toast(t("Buat recap gagal: {error}", { error: errMsg(e) }), "error");
  }
}

async function copyRecap(): Promise<void> {
  try {
    const canvas = await renderRecapCanvas(recapData());
    const blob = await recapBlob(canvas);
    await navigator.clipboard.write([new ClipboardItem({ "image/png": blob })]);
    toast(t("Recap disalin — tempel di chat/sosmed favoritmu."), "success");
  } catch (e) {
    toast(t("Salin recap gagal ({error}). Coba tombol Unduh recap PNG.", { error: errMsg(e) }), "error");
  }
}

// ---------------------------------------------------------------------------
// View: Pengaturan
// ---------------------------------------------------------------------------

function qualityOptions(selected: Quality | null, allowFollow: boolean): string {
  const follow = allowFollow
    ? `<option value="" ${selected === null ? "selected" : ""}>${esc(t("Ikuti kualitas stream"))}</option>`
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
      return { text: row.note || t("Duplikat, dilewati"), cls: "muted" };
    case "failed":
      return { text: row.note || t("Tidak ketemu yang cukup cocok"), cls: "error" };
  }
}

function settingsView(): string {
  const matched = importRows.filter((r) => r.status === "matched").length;
  const doneCount = importRows.filter((r) => r.status !== "pending" && r.status !== "searching").length;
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
        <span class="muted small">${t("Tujuan terjemahan tombol Terjemahan di overlay lirik.")}</span>
      </label>
    </section>

    <section class="settings-card">
      <h2>${t("Kualitas audio")}</h2>
      <label class="field">
        <span>${t("Kualitas stream")}</span>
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
      <h2>${t("Sleep timer")}</h2>
      <p class="muted">${t("Jeda musik otomatis dari tombol bulan di player bar. Di akhir, volume memudar halus lalu berhenti.")}</p>
      <label class="field">
        <span>${t("Durasi fade")}</span>
        <select id="setting-sleep-fade" class="select">
          ${[5, 10, 20].map((v) => `<option value="${v}" ${state.settings.sleepFadeSeconds === v ? "selected" : ""}>${esc(t("{n} detik", { n: v }))}</option>`).join("")}
        </select>
        <span class="muted small">${t("Berlaku untuk sleep timer berikutnya.")}</span>
      </label>
      <div class="head-actions">
        <button class="btn btn-soft" data-action="sleep-open">${icon("moon", 16)} ${t("Atur sleep timer")}</button>
      </div>
    </section>

    <section class="settings-card">
      <h2>${t("Bagikan aplikasi")}</h2>
      <p class="muted">${t("Kirim WaveList ke teman: salin link rilisnya atau buka halaman rilis untuk memilih installer Windows/Linux/Android. Di Android, WaveList juga bisa dibagikan langsung sebagai APK lewat Quick Share.")}</p>
      <div class="head-actions">
        <button class="btn btn-primary" data-action="share-copy-link">${icon("copy", 16)} ${t("Salin link rilis")}</button>
        <button class="btn btn-soft" data-action="share-open-release">${icon("globe", 16)} ${t("Buka halaman rilis")}</button>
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
                 ${updateDownloading ? `<span class="spinner"></span> ${esc(t("Mengunduh installer…"))}` : `${icon("download", 16)} ${t("Unduh installer")}`}
               </button>
             </div>`
          : `<p class="muted">${esc(updateCheckNote ? t(updateCheckNote.key, updateCheckNote.params) : t("Periksa apakah ada versi WaveList Desktop yang lebih baru."))}</p>
             <div class="head-actions">
               <button class="btn btn-soft" data-action="check-update">${icon("refresh", 16)} ${t("Cek pembaruan")}</button>
             </div>`
      }
    </section>

    <section class="settings-card">
      <h2>${t("Cadangan")}</h2>
      <p class="muted">${esc(t("Satu file JSON berisi playlist (termasuk {name}), riwayat putar, dan pengaturan — format sama dengan WaveList Android, bisa saling impor. Unduhan tidak ikut; file audio bisa diunduh lagi dari playlist-nya.", { name: t(LIKED_NAME) }))}</p>
      <div class="head-actions">
        <button class="btn btn-soft" data-action="export-backup">${icon("upload", 16)} ${t("Ekspor cadangan")}</button>
        <button class="btn btn-soft" data-action="import-backup">${icon("download", 16)} ${t("Impor cadangan")}</button>
      </div>
      <p class="muted small">${t("Impor menggabung, bukan menimpa: playlist se-nama digabung tanpa duplikat, riwayat diambil hitungan terbesarnya.")}</p>
    </section>

    <section class="settings-card">
      <h2>${t("Impor playlist dari link")}</h2>
      <p class="muted">${t("Tempel link playlist Spotify atau YouTube. Tiap lagu dicocokkan satu per satu; yang tidak ketemu ditandai jujur, tidak diam-diam dilewati.")}</p>
      <div class="import-link-row">
        <input id="import-link" class="text-input" type="text" placeholder="${esc(t("https://open.spotify.com/playlist/… atau https://youtube.com/playlist?list=…"))}" autocomplete="off" spellcheck="false" ${importPhase === "fetching" || importPhase === "matching" ? "disabled" : ""} />
        ${
          importPhase === "matching"
            ? `<button class="btn btn-soft danger" data-action="import-cancel">${t("Batalkan")}</button>`
            : `<button class="btn btn-primary" data-action="import-start" ${importPhase === "fetching" ? "disabled" : ""}>
                 ${importPhase === "fetching" ? `<span class="spinner"></span> ${esc(t("Mengambil…"))}` : `${icon("link", 16)} ${t("Impor")}`}
               </button>`
        }
      </div>
      ${importError ? `<p class="error-line">${icon("alert", 16)} ${esc(importError)}</p>` : ""}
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

    <section class="settings-card about">
      <img src="/logo.svg" alt="${esc(t("Logo WaveList"))}" class="about-logo" />
      <div>
        <h2>WaveList Desktop${appVersion ? ` v${esc(appVersion)}` : ""}</h2>
        <p class="muted">${t("Pemutar musik ringan untuk Windows, pasangan WaveList Android. Cari, putar, unduh offline, lirik tersinkron — tanpa akun, data tersimpan di perangkat ini.")}</p>
      </div>
    </section>
  </div>`;
}

// --- Impor playlist: fetch -> cocokkan per lagu (cermin perilaku Android) ---

async function startPlaylistImport(link: string): Promise<void> {
  const trimmed = link.trim();
  if (!trimmed) {
    importError = t("Tempel link playlist-nya dulu, Bos.");
    renderContent();
    return;
  }
  importError = "";
  importCancelled = false;
  importRows = [];
  importPhase = "fetching";
  renderContent();
  let fetched: FetchedPlaylist;
  try {
    fetched = await api.fetchPlaylist(trimmed);
  } catch (e) {
    importPhase = "idle";
    importError = t("Gagal mengambil playlist: {error}", { error: errMsg(e) });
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
    note: "",
  }));
  importPhase = "matching";
  renderContent();

  const seen = new Set<string>();
  for (let i = 0; i < importRows.length; i++) {
    if (importCancelled) break;
    const row = importRows[i];
    row.status = "searching";
    if (view === "settings") renderContent();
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
        row.note = t("Lagu yang sama sudah ada di playlist ini");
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
      row.note = t("Tidak ketemu yang cukup cocok");
    } else if (seen.has(found.videoId)) {
      row.status = "duplicate";
      row.song = found;
      row.note = t("Hasil cocoknya lagu yang sama dengan lagu lain");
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
        row.note = t("Dibatalkan sebelum sempat dicocokkan");
      }
    }
  }
  importPhase = "done";
  if (view === "settings") renderContent();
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
  importError = "";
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
      filters: [{ name: t("Cadangan WaveList (JSON)"), extensions: ["json"] }],
    });
    if (!path) return;
    await api.writeBackup(path, buildBackup());
    toast(t("Cadangan tersimpan. File yang sama bisa diimpor di WaveList Android."), "success");
  } catch (e) {
    toast(t("Ekspor gagal: {error}", { error: errMsg(e) }), "error");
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
    throw new Error(t("file ini bukan cadangan WaveList"));
  }
  if (root.format !== "wavelist-backup") throw new Error(t("file ini bukan cadangan WaveList"));
  const version = typeof root.version === "number" ? root.version : 0;
  if (version < 1 || version > 1) throw new Error(t("versi cadangan {n} belum didukung aplikasi ini", { n: version }));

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
      filters: [{ name: t("Cadangan WaveList (JSON)"), extensions: ["json"] }],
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
    toast(t("Impor cadangan gagal: {error}", { error: errMsg(e) }), "error");
  }
}

// --- Pembaruan ---

async function checkForUpdate(manual: boolean): Promise<void> {
  try {
    const raw = await api.checkUpdate();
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
    if (manual) toast(t("Cek pembaruan gagal: {error}", { error: errMsg(e) }), "error");
    // Cek otomatis saat mulai gagal diam saja — bukan salah pengguna.
  }
}

async function downloadAndOpenUpdate(): Promise<void> {
  if (!pendingUpdate || updateDownloading) return;
  updateDownloading = true;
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
    if (!path) throw new Error(t("installer selesai diunduh tapi lokasinya tidak diketahui"));
    toast(t("Installer terunduh, membuka…"), "success");
    await api.openPath(path);
  } catch (e) {
    toast(t("Unduh installer gagal: {error}", { error: errMsg(e) }), "error");
  } finally {
    updateDownloading = false;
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
      ${updateDownloading ? `<span class="spinner"></span> ${esc(t("Mengunduh…"))}` : esc(t("Unduh installer"))}
    </button>
    <button class="icon-btn small" data-action="dismiss-update" title="${esc(t("Nanti saja"))}">${icon("x", 15)}</button>`;
}

// ---------------------------------------------------------------------------
// Overlay lirik imersif
// ---------------------------------------------------------------------------

let lyricsOpen = false;
let lyricsFor: string | null = null;
let lyricsData: LyricsResult | null = null;
let lyricsLoading = false;
let lyricsError = "";
let lyricsTranslated: string[] | null = null;
let lyricsTranslatedTarget = ""; // bahasa tujuan lyricsTranslated saat ini
let showTranslation = false;
let translating = false;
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

async function openLyrics(): Promise<void> {
  const song = currentSong();
  if (!song) {
    toast(t("Putar lagu dulu untuk melihat liriknya."), "info");
    return;
  }
  const fromRect = $("#player-art .player-thumb")?.getBoundingClientRect() ?? null;
  const wasOpen = lyricsOpen;
  lyricsOpen = true;
  renderLyricsOverlay();
  if (!wasOpen) flipArtwork(fromRect, song.thumbnailUrl, $(".lyrics-thumb"));
  if (lyricsFor !== song.videoId) {
    lyricsFor = song.videoId;
    lyricsOffsetMs = loadLyricsOffset(song.videoId);
    lyricsData = null;
    lyricsTranslated = null;
    lyricsTranslatedTarget = "";
    showTranslation = false;
    activeLyricIndex = -1;
    lyricsLoading = true;
    lyricsError = "";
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
      if (lyricsFor === song.videoId && seq === lyricsFetchSeq) lyricsError = errMsg(e);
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
  const fromRect = $(".lyrics-thumb")?.getBoundingClientRect() ?? null;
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
  const body = lyricsLoading
    ? `<div class="lyrics-status"><span class="spinner big"></span><p>${t("Mengambil lirik…")}</p></div>`
    : lyricsError
      ? `<div class="lyrics-status">${icon("alert", 36)}<p>${esc(t("Lirik gagal diambil: {error}", { error: lyricsError }))}</p>
         <button class="btn btn-soft" data-action="lyrics-retry">${t("Coba lagi")}</button></div>`
      : lines.length === 0
        ? `<div class="lyrics-status">${icon("lyrics", 36)}<p>${t("Lirik untuk lagu ini tidak ditemukan.")}</p></div>`
        : `<div class="lyrics-lines" id="lyrics-lines">
             ${lines
               .map((line, i) => {
                 const translated = showTranslation ? lyricsTranslated?.[i] : undefined;
                 return `<button class="lyric-line ${i === activeLyricIndex ? "active" : ""}" data-action="lyric-seek" data-i="${i}" data-start="${line.startMs}">
                   <span class="lyric-text">${esc(line.text || "♪")}</span>
                   ${translated ? `<span class="lyric-translation">${esc(translated)}</span>` : ""}
                 </button>`;
               })
               .join("")}
           </div>`;
  overlay.innerHTML = `
    <div class="lyrics-bg" ${song.thumbnailUrl ? `style="background-image:url('${esc(song.thumbnailUrl)}')"` : ""}></div>
    <div class="lyrics-gradient"></div>
    <div class="lyrics-content">
      <header class="lyrics-head">
        <div class="lyrics-song">
          ${thumb(song, "lyrics-thumb")}
          <div>
            <div class="lyrics-title">${esc(song.title)}</div>
            <div class="lyrics-artist">${esc(song.artist)}${lyricsData?.source ? ` · ${esc(t("lirik {source}", { source: lyricsData.source }))}${lyricsData.synced ? ` ${esc(t("tersinkron"))}` : ""}` : ""}</div>
          </div>
        </div>
        <div class="lyrics-head-actions">
          ${lyricsData?.synced && lines.length > 0 ? `<span class="lyrics-offset" role="group" aria-label="${esc(t("Klik untuk reset offset lirik"))}">
            <button class="btn btn-soft small" data-action="lyrics-offset-dec" title="${esc(t("Geser lirik mundur 0,5 detik"))}" ${lyricsOffsetMs <= -LYRICS_OFFSET_MAX_MS ? "disabled" : ""}>${lyricsOffsetStepLabel(-1)}</button>
            <button class="lyrics-offset-label" id="lyrics-offset-label" data-action="lyrics-offset-reset" title="${esc(t("Klik untuk reset offset lirik"))}">${esc(fmtLyricsOffset(lyricsOffsetMs))}</button>
            <button class="btn btn-soft small" data-action="lyrics-offset-inc" title="${esc(t("Geser lirik maju 0,5 detik"))}" ${lyricsOffsetMs >= LYRICS_OFFSET_MAX_MS ? "disabled" : ""}>${lyricsOffsetStepLabel(1)}</button>
          </span>` : ""}
          <button class="btn btn-soft small" data-action="lyrics-retry" ${lyricsLoading ? "disabled" : ""}>${icon("refresh", 15)} ${esc(t("Cari lirik lagi"))}</button>
          <button class="btn btn-soft small ${showTranslation ? "on" : ""}" data-action="lyrics-translate" ${lines.length === 0 || translating ? "disabled" : ""}>
            ${translating ? '<span class="spinner"></span>' : icon("globe", 15)} ${esc(t("Terjemahan"))}
          </button>
          <button class="icon-btn" data-action="close-lyrics" title="${esc(t("Tutup lirik (Esc)"))}">${icon("chevronDown", 24)}</button>
        </div>
      </header>
      ${body}
      <footer class="lyrics-foot">
        <button class="icon-btn" data-action="prev" title="${esc(t("Sebelumnya"))}">${icon("prev", 24)}</button>
        <button class="play-btn big" data-action="toggle-play" title="${esc(t("Putar/Jeda"))}">${icon(isPlaying ? "pause" : "play", 28)}</button>
        <button class="icon-btn" data-action="next" title="${esc(t("Berikutnya"))}">${icon("next", 24)}</button>
      </footer>
    </div>`;
  const linesBox = $("#lyrics-lines");
  linesBox?.addEventListener("wheel", () => {
    lyricsUserScrollUntil = Date.now() + 4000;
  }, { passive: true });
  updateLyricsActive(true);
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
  // Tombol play di kaki overlay ikut status.
  const footPlay = $(".lyrics-foot .play-btn");
  if (footPlay) footPlay.innerHTML = icon(isPlaying ? "pause" : "play", 28);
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
    toast(t("Terjemahan gagal: {error}", { error: errMsg(e) }), "error");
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
    status: "downloading",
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
    toast(t("Unduh “{title}” gagal: {error}", { title: song.title, error: errMsg(e) }), "error");
  }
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
    toast(t("Unduhan gagal: {error}", { error: p.error || t("error tidak diketahui") }), "error");
    return;
  }
  activeDownloads.set(p.videoId, p);
  renderNav();
  // Perbarui bar progres di tempat tanpa render ulang (jaga scroll & fokus).
  const fill = $(`[data-dl-fill="${CSS.escape(p.videoId)}"]`);
  const label = $(`[data-dl-label="${CSS.escape(p.videoId)}"]`);
  if (fill) fill.style.width = `${Math.min(100, Math.max(0, p.percent))}%`;
  if (label) {
    label.textContent = `${t("Mengunduh {n}%", { n: Math.round(p.percent) })}${p.total > 0 ? ` · ${fmtBytes(p.downloaded)} / ${fmtBytes(p.total)}` : ""}`;
  }
  if (!fill && view === "downloads") renderContent();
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
    case "playlists":
      content.innerHTML = playlistsView();
      break;
    case "downloads":
      content.innerHTML = downloadsView();
      break;
    case "stats":
      content.innerHTML = statsView();
      break;
    case "settings": {
      // Jaga isi input link impor saat render ulang karena progres.
      const prevLink = $<HTMLInputElement>("#import-link")?.value ?? "";
      content.innerHTML = settingsView();
      const linkInput = $<HTMLInputElement>("#import-link");
      if (linkInput && prevLink) linkInput.value = prevLink;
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
          toast(t("Kualitas stream: {label}.", { label: t(QUALITY_LABEL[q]) }), "success");
        }
      });
      $<HTMLSelectElement>("#setting-download-quality")?.addEventListener("change", (e) => {
        const v = (e.target as HTMLSelectElement).value;
        state.settings.downloadQuality = v === "" ? null : normQuality(v);
        persist();
        toast(
          state.settings.downloadQuality
            ? t("Kualitas unduhan: {label}.", { label: t(QUALITY_LABEL[state.settings.downloadQuality]) })
            : t("Kualitas unduhan mengikuti kualitas stream."),
          "success",
        );
      });
      $<HTMLSelectElement>("#setting-sleep-fade")?.addEventListener("change", (e) => {
        const v = Number((e.target as HTMLSelectElement).value);
        if ([5, 10, 20].includes(v)) {
          state.settings.sleepFadeSeconds = v;
          persist();
          toast(t("Fade sleep timer: {n} detik.", { n: v }), "success");
        }
      });
      linkInput?.addEventListener("keydown", (e) => {
        if (e.key === "Enter") void startPlaylistImport(linkInput.value);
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
function applyLanguageChange(): void {
  document.documentElement.lang = uiLang() === "zh" ? "zh-CN" : uiLang();
  $("#main-nav")?.setAttribute("aria-label", t("Navigasi utama"));
  $("#queue-drawer")?.setAttribute("aria-label", t("Antrean putar"));
  $("#lyrics-overlay")?.setAttribute("aria-label", t("Lirik"));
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
      const label =
        listName === "playlist" && openPlaylistId
          ? (state.playlists.find((p) => p.id === openPlaylistId)?.name ?? "Playlist")
          : (LIST_LABEL[listName] ?? "Antrean");
      // Unduhan: tanpa ekor radio (niatnya offline). Lainnya: konteks + radio.
      playContext(list, i, label, listName !== "downloads");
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
        playContext(playlist.songs, 0, playlist.name, true);
      }
      break;
    }
    case "playlist-shuffle": {
      const playlist = state.playlists.find((p) => p.id === openPlaylistId);
      if (playlist && playlist.songs.length > 0) {
        shuffle = true;
        const start = Math.floor(Math.random() * playlist.songs.length);
        playContext(playlist.songs, start, playlist.name, true);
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
              toast(t("Hapus unduhan gagal: {error}", { error: errMsg(e) }), "error");
            }
          })();
        },
      );
      break;
    }
    case "downloads-play-all":
      if (downloads.length > 0) {
        shuffle = false;
        playContext(downloads.map((d) => d.song), 0, "Unduhan", false);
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
      renderQueue();
      break;
    }
    case "queue-clear":
      stopPlayback();
      break;
    case "open-lyrics":
      await openLyrics();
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
      searchError = "";
      renderContent();
      $<HTMLInputElement>("#search-input")?.focus();
      break;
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
        toast(t("Link rilis disalin — tempel ke chat temanmu."), "success");
      } catch (e) {
        toast(t("Salin link gagal: {error}", { error: errMsg(e) }), "error");
      }
      break;
    case "share-open-release":
      try {
        await api.openPath(RELEASES_URL);
      } catch (e) {
        toast(t("Buka halaman rilis gagal: {error}", { error: errMsg(e) }), "error");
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
      importError = "";
      renderContent();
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

function setupGlobalEvents(): void {
  document.addEventListener("click", (e) => {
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

  document.addEventListener("keydown", (e) => {
    const target = e.target as HTMLElement;
    const typing =
      target instanceof HTMLInputElement ||
      target instanceof HTMLTextAreaElement ||
      target instanceof HTMLSelectElement;
    if (e.key === "Escape") {
      if (!$("#modal-root")?.classList.contains("hidden")) closeModal();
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
    if (e.code === "Space") {
      e.preventDefault();
      togglePlay();
    } else if (e.key === "ArrowRight" && currentSong()) {
      audio.currentTime = Math.min(audio.duration || 0, audio.currentTime + 10);
    } else if (e.key === "ArrowLeft" && currentSong()) {
      audio.currentTime = Math.max(0, audio.currentTime - 10);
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
    const onControl = (action: string) => {
      if (action === "playpause" || action === "play" || action === "pause") togglePlay();
      else if (action === "next") void nextTrack();
      else if (action === "prev" || action === "previous") void prevTrack();
      else if (action === "stop") stopPlayback();
    };
    await listen<{ action: string }>("tray-action", (event) => onControl(event.payload?.action ?? ""));
    await listen<{ action: string }>("media-key", (event) => onControl(event.payload?.action ?? ""));
  } catch (e) {
    toast(t("Event backend tidak terhubung: {error}", { error: errMsg(e) }), "error");
  }
}

// ---------------------------------------------------------------------------
// Init
// ---------------------------------------------------------------------------

async function init(): Promise<void> {
  document.documentElement.lang = uiLang() === "zh" ? "zh-CN" : uiLang();
  $("#main-nav")?.setAttribute("aria-label", t("Navigasi utama"));
  $("#queue-drawer")?.setAttribute("aria-label", t("Antrean putar"));
  $("#lyrics-overlay")?.setAttribute("aria-label", t("Lirik"));
  renderPlayerBar();
  setupAudioEvents();
  setupMediaSession();
  setupGlobalEvents();
  setupVisibilitySaver();
  renderAll();

  if (!isTauri) {
    toast(t("Mode pratinjau browser — data & pemutaran hanya jalan di aplikasi desktop."), "info");
    return;
  }
  try {
    state = normState(await api.loadState());
  } catch (e) {
    toast(t("Data tersimpan gagal dimuat, mulai dari kosong: {error}", { error: errMsg(e) }), "error");
    state = defaultState();
  }
  renderAll();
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
