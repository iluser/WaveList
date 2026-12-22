<p align="center">
  <img src="assets/logo.svg" width="112" height="112" alt="WaveList logo">
</p>

# WaveList

[Bahasa Indonesia](README.md) · [English](README.en.md) · [中文](README.zh.md)

<p align="center">
  <a href="https://github.com/iluser/WaveList/releases/latest"><img src="https://img.shields.io/badge/Download_for_Android-APK-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Download for Android"></a>
  <a href="https://github.com/iluser/WaveList/releases?q=desktop&expanded=true"><img src="https://img.shields.io/badge/Download_for_Windows%2FLinux-Desktop-0078D4?style=for-the-badge&logo=windows&logoColor=white" alt="Download for Windows/Linux"></a>
</p>

**Which file?** Android: the file ending in `-arm64.apk` for most phones
(about 6 MB), `-armeabi-v7a.apk` only for old 32-bit phones. Windows: the
`.exe` file. Linux: `.deb` for Debian/Ubuntu, AppImage for other distros.
The desktop installers are small too, just a few MB.

**Listen to music without the fuss — free, no ads, no account.** WaveList
is a lightweight music player for Android, Windows, and Linux: search for
songs, play them instantly, make playlists, download songs to listen
without internet, follow lyrics that move with the song, and import public
playlists from Spotify or YouTube. Your playlists and history stay on your
own device. It's small and stays comfortable on older phones (Android 7.0
and up).

WaveList is an independent, unofficial app, not affiliated with YouTube,
YouTube Music, Spotify, or Google. The latest version is always on the
[Releases page](https://github.com/iluser/WaveList/releases) (this
release: Android 0.10.0, Desktop 0.4.0).

## How to install

### Android

1. Tap the **Download for Android** button above, then download the file
   ending in `-arm64.apk` (old 32-bit phones: `-armeabi-v7a.apk`).
2. Open the downloaded file, then tap **Install**. If your phone asks for
   permission to install from your browser or file manager, allow it for
   that app.
3. If a **Play Protect** warning appears, tap **Install anyway**. This
   warning is normal for apps installed from outside the Play Store —
   Google hasn't reviewed WaveList. What matters: only install the file
   from this official page. If you got the file from somewhere else, don't
   continue.

### Windows

1. Tap the **Download for Windows/Linux** button above, then download the
   Windows `.exe` file.
2. Open the file. If the blue **SmartScreen** screen appears ("Windows
   protected your PC"), click **More info** → **Run anyway**. This warning
   appears because the WaveList installer doesn't use a paid digital
   signature yet, not because a virus was detected. Still, only download
   from this official page.

### Linux

- **Debian/Ubuntu:** download the `.deb` file, then open it with your
  package installer, or run `sudo apt install ./WaveList-Desktop-*.deb`.
- **Other distros:** download the `.AppImage` file, make it executable
  (`chmod +x WaveList-Desktop-*.AppImage`), then open it.

## Frequently asked questions

**Is WaveList safe?**
Only download from the official Releases page above. WaveList is free,
with no ads, no account, and no analytics or tracking collection; in-app
Android updates are verified before they're installed. The Play
Protect/SmartScreen warnings appear because WaveList is installed from
outside the official app stores and its installer isn't digitally signed
with a paid certificate yet. No app can honestly be promised 100% safe,
so stay careful and don't install WaveList files from other sources.

**Why isn't it on the Play Store?**
WaveList is an unofficial client for a third-party music service, and
Play Store policy doesn't allow apps like this. That's why WaveList is
distributed directly through the Releases page.

**Does it work on iPhone?**
Not yet. WaveList is available for Android, Windows, and Linux.

**The APK won't install — why?**
It's almost always the wrong file: most phones use `-arm64.apk`;
`-armeabi-v7a.apk` is only for old 32-bit phones. Also make sure your
phone runs Android 7.0 or newer. If the download was interrupted, delete
the file and download it again, and allow installs from your
browser/file manager if asked.

**A song won't play — what should I do?**
Check your internet connection, then try another song — sometimes a
specific song is restricted by the music service. If every song fails,
update WaveList to the latest version. Downloaded songs still play
without internet.

**I'm changing phones — will I lose my playlists?**
You don't have to. On the old phone open Settings → Export backup, then
import that backup file on the new phone (or in WaveList Desktop).
Playlists, liked songs, and history move with you; downloaded files
don't, but they can be downloaded again from their playlists.

**Where does my data go?**
Playlists, history, downloads, and settings are stored on your device.
To work, the app sends search words and song requests to YouTube Music,
song titles and artist names to LRCLIB to find lyrics, lyric lines to a
translation service when you tap Translation, and checks GitHub for
updates.

**How do I update?**
Android: WaveList tells you when a new version exists and can download it
in-app; or download the latest APK from Releases and install it over the
old one — your data stays. Desktop: check in Settings → Updates, or
download the latest installer and install it over the old one. The latest
version is always on the Releases page.

**Found a problem?**
Report it in [Issues](https://github.com/iluser/WaveList/issues) — mention
your device and WaveList version, and the steps that make the problem
appear.

## For developers

All the technical content — detailed features, architecture, project
structure, build instructions, and design decisions — is below.

[Features](#features) · [Architecture](#architecture) ·
[Project structure](#project-structure) · [Core API](#core-api) ·
[How playback works](#how-playback-works) ·
[Desktop (Linux & Windows)](#desktop-linux--windows) ·
[Build from source (Android)](#build-from-source-android) ·
[Development](#development) ·
[Design decisions](#design-decisions-and-hard-won-lessons) ·
[Roadmap](#roadmap) · [Disclaimer](#disclaimer) · [License](#license)

## Features

**Playback**

- Search songs with debounced auto-search; tap a result to play instantly.
- Background playback with media notification, lock-screen controls, and
  headset/Bluetooth support via a Media3 `MediaLibraryService`.
- Seek, next/previous, shuffle, and repeat (off / all / one). The full
  player is an opaque full-screen sheet (artwork-colour gradient, drag
  handle, chevron-down / swipe-down / Back to return to the tab you came
  from) — the tab bar is never left half-covered behind it. A real
  **stop** (distinct from pause) lives in the player, as an ✕ on the
  mini-player, and as a stop button in the media notification: it ends
  playback, clears the queue, dismisses the notification and
  mini-player, and cancels any sleep timer, while downloads keep
  running in their own service.
- **Gapless + optional crossfade** (`0.7.1-lyrics-xfade`): sequential
  queue/album playback transitions without a pause (the next track is
  prefetched into the player window and `pauseAtEndOfMediaItems` is
  explicitly off). Settings adds a **crossfade slider, 0–12 seconds,
  default 0** (0 = the previous gapless behavior, unchanged). Above 0,
  a second, session-less ExoPlayer plays the start of the next track
  while equal-power volume ramps overlap the two; the main player —
  which keeps owning the MediaSession, notification, widget, Android
  Auto, and the EQ audio session — then advances to the next track at
  the same position and the second player stops. It works for the
  related-songs radio, shuffle, repeat-all, downloads, and Android
  Auto queues, and any failure (second player buffering/error, user
  skip/pause/seek, sleep timer, stop) cancels the overlap and restores
  volume — main playback never depends on it. Repeat-one and an active
  sleep timer skip crossfade. Honest limit, stated in Settings: during
  the overlap seconds the incoming track is not yet through the
  equalizer/bass boost (different audio session); EQ applies in full
  again after the handover.
- Next-track prefetching so skipping feels instant, with a playback buffer
  tuned for unstable networks. Streams are fetched in bounded 512 KB
  Range chunks (see the throttling lesson below), playback errors retry
  through the remaining InnerTube clients in order, and if buffering
  shows the network cannot sustain the chosen quality, quality steps
  down automatically (with an on-screen explanation) and recovers for
  later tracks when the buffer is healthy again.

**Queue and related songs**

- Every playback context (search results, a playlist, liked songs) is
  followed by an automatically generated **related songs** tail — an
  endless radio in the style of mainstream streaming apps.
- The player shows the full **Up next** queue; tap any entry to jump to it.
- When the queue runs low it refills itself from the last track, with
  deduplication, so playback never just stops.

**Playlists**

- Create, rename, and delete playlists; add songs from search results or
  the player; remove songs; duplicates are prevented.
- A built-in **Liked Songs** playlist, filled via the heart button.
- Play a playlist in order or shuffled. Playlists are stored locally as
  JSON with atomic writes and a backup copy — no account, no server, and a
  corrupted file cannot crash the app.

**Playlist import, backup, and listening stats** (`0.7.0-import`)

- **Import a public playlist** by pasting a Spotify
  (`open.spotify.com/playlist/…`) or YouTube / YouTube Music
  (`…/playlist?list=…`) link. YouTube tracks keep their original
  video IDs (InnerTube `browse` with continuation, max 200 tracks).
  Spotify needs no API key or account: title/artist/duration come from
  the public embed page, then each track is matched against YouTube
  Music search with a title + artist + duration score in the Rust core
  (karaoke/cover/live/remix candidates are penalized unless asked
  for). Matching runs one track at a time with a polite delay, shows
  per-track progress and matched/failed results, and only saves after
  you confirm the playlist name — a partial failure never sinks the
  whole import, and unmatched tracks are reported, never silently
  replaced. Honest limits, stated in the UI: Spotify's public embed
  page only exposes the first 100 tracks, and WaveList imports at
  most 200. Private playlists and auto-generated Mix/radio links
  cannot be imported.
- **Backup export/import**: one JSON file with playlists (including
  Liked Songs), listening history, and important settings (stream /
  download quality, lyrics keep-screen-on, crossfade, equalizer), via the system
  file picker (SAF) or the share sheet. Import **merges** without
  duplicates (same-name playlists merge their songs, history merges
  per track) and applies the backed-up settings. Downloaded audio is
  deliberately not included — it is large and can be re-downloaded
  from the restored playlists; the UI says so.
- **Listening stats** from the local play history: estimated total
  minutes (track duration × play count), top tracks and artists for
  the last week / month / all time, favorite listening hour with a
  24-hour bar chart, and a shareable stats card image. Per-play
  timestamps are recorded from this version onward; older history
  only has totals + last-played time, so early week/month and
  favorite-hour figures are approximations — the screen says so.
  Stats cover only what WaveList recorded on this phone (max 200
  history entries), never your history on other services.

**Local library — music files on your phone** (`0.7.2-local-cast`)

- A **Local** tab lists the music already on the phone via MediaStore
  (title/artist/album/duration, album artwork, search, and sorting by
  title/artist/album/newest/duration; play-all and shuffle included).
  Permission is the narrow `READ_MEDIA_AUDIO` on API 33+ and legacy
  `READ_EXTERNAL_STORAGE` (capped at API 32) on older phones. Without
  permission the tab explains why it is needed and offers the request
  button (or a shortcut to system Settings after a permanent denial) —
  every online feature keeps working either way, and nothing is uploaded.
- Local tracks are first-class queue citizens: they play from their
  MediaStore content URI (no resolving, no data usage, works offline),
  mix freely with online tracks in playlists, Liked Songs, the queue,
  history, and listening stats, and appear in Android Auto browse when
  permission is granted. Internally a local track's ID is
  `local:<MediaStore id>`, so existing playlists/history/backup files
  needed no format change. Online-only paths (stream resolving, the
  related-songs radio, recommendations, downloads) skip local tracks
  explicitly; a mixed playlist downloads only its online tracks and the
  UI says how many local tracks were skipped. Lyrics for local tracks
  are matched by file title/artist/duration through LRCLIB (synced when
  available; InnerTube is never queried with a made-up ID).
- Honest limits: a local entry refers to a MediaStore ID on *this*
  phone — a backup restored on another phone keeps the entries, but the
  files may not exist there. A missing/moved file (or revoked audio
  permission) fails with a clear message and the queue skips to the next
  track (bounded, so an all-broken queue cannot loop forever) instead of
  hanging silently. Ringtones/notifications/voice recordings are
  filtered out by MediaStore's `IS_MUSIC` flag.

**Offline downloads**

- Download any song from search results, a playlist, or the player, or
  download a whole playlist at once. Downloads run one at a time in a
  **foreground service** with a progress notification (percent, speed,
  ETA, cancel), so they keep going with the UI closed and survive
  Doze/OEM battery killers. The queue — including failed items with a
  human-readable reason and one-tap retry — is persistent across app
  restarts; a failed download is never silently dropped. Network drops
  retry automatically with backoff and **resume from the `.part` file**
  via HTTP Range instead of restarting from zero, which matters on
  slow/unstable connections. Each track downloads as **4 parallel
  segments** of bounded 512 KB Range chunks — googlevideo throttles a
  single long request to roughly playback pacing (measured: 35 KB/s
  for a 3.5 MB track vs 5.3 MB/s segmented) — with per-segment resume
  state, adaptive connection count on very slow networks, and playback
  always taking priority over download bandwidth. A separate
  **download quality** setting (follow stream / High / Saver / Ultra
  saver) trades file size for download time. Progress rings and bars
  show the true byte percentage with smoothed speed and ETA.
- Downloaded songs play from local files — no resolving, no data usage,
  and they keep playing in airplane mode. A dedicated **Downloads** tab
  lists them with total size, play-all/shuffle, and delete (single or all).
- Files are written to a `.part` file first, verified against
  `Content-Length` when available, and only then renamed into place, so a
  half-finished download is never mistaken for a complete one. An HTTP 403
  mid-download retries once through the fallback InnerTube client, exactly
  like playback. Download metadata is persistent JSON with atomic writes
  and a backup copy, same as playlists.
- Note: downloads keep the source format (usually WebM/Opus). WaveList
  plays them natively; some external players may not.

**Smart cache**

- Search results and related-song lists are cached on disk as small JSON
  (bounded entry counts, 1-day / 7-day expiry). Repeat searches render
  instantly from cache and refresh in the background; offline, the cached
  result still shows. This is metadata only — audio is cached solely via
  explicit downloads.
- Artwork uses an explicit Coil cache: 25% of heap in memory, 64 MB on
  disk, at exact display sizes.

**Lyrics**

- Immersive full-screen lyrics (Spotify/Apple Music style): a gradient
  background derived from the artwork's dominant color, large typography
  with the active line centered and neighboring lines fading by distance,
  smooth auto-scroll that yields while you scroll manually (with a
  "back to active line" pill), tap-a-line-to-seek, breathing dots during
  long instrumental intros, and full player controls pinned at the
  bottom. Sync is per line (the data source has no word timestamps); a
  subtle sweep across the active line follows that line's duration. Synced
  lyrics come from the public [LRCLIB](https://lrclib.net) API, matched by
  title/artist/duration; plain lyrics from YouTube Music (anonymous
  InnerTube) are the fallback, then plain LRCLIB lyrics. Lyrics are never
  invented — unavailable means an honest "not available" state.
- Keep-screen-on while lyrics are open (on by default, toggle in the
  lyrics header or Settings): the display ignores the phone's screen
  timeout only on the lyrics screen, never on tabs or the player.
- **Lyrics translation + romanization** (`0.7.1-lyrics-xfade`): toggles
  in the lyrics header. Translation to Indonesian uses a free, key-less
  path — MyMemory (`autodetect|id`, line breaks preserved, verified
  live from the build server on English/Korean/Japanese lines) with the
  public Google Translate endpoint as fallback — requested in small
  line-aligned chunks with progress, then **cached permanently per
  song** (validated against a hash of the source lines), so a song is
  only ever translated once and works offline afterwards. Honest
  limits, stated in the UI: the anonymous MyMemory quota per IP is
  limited, so a failure or partial result shows an honest message with
  tap-to-retry while the original lyrics keep displaying; lyrics that
  are already Indonesian are called out as such. Romanization is fully
  local (no network, no library): Hangul syllable decomposition, Kana
  (Hepburn, including yoon/sokuon/long vowels), Cyrillic, and Arabic
  (consonant skeleton — short vowels are usually unwritten, so it is an
  approximation). Hanzi is deliberately **not** romanized: correct
  pinyin needs a large per-character dictionary, so Hanzi lines stay
  as-is and the UI says so. Romanization/translation appear as smaller
  lines under each original line and follow the active-line emphasis.
- Lyrics are cached on disk per song (bounded, LRU). Downloaded songs
  additionally get a **permanent per-song lyrics file** fetched in
  parallel with the audio (older downloads are backfilled when online),
  so a downloaded track always has its lyrics offline; deleting the
  download deletes its lyrics. A lyrics failure never interrupts
  playback or the audio download.
- Motion follows Apple Music conventions throughout the app: spring
  transitions between tabs, playlist list/detail, mini-player → player
  (shared-element artwork), player → immersive lyrics, animated
  play/pause and like buttons, artwork crossfades, a player background
  that follows the artwork color, and staggered list entrances — UI
  layer only, no per-frame list recomposition.

**Home and history**

- A **Home** tab with a greeting, **Recently played**, **Most played**
  (with play counts), personal **recommendations** seeded from the last
  played/liked song, your playlists, and a downloads summary. A first-run
  empty state points at search with example queries instead of a blank
  screen.
- Listening history is persistent local JSON (atomic writes + backup,
  max 200 entries, consecutive duplicates merged) and can be cleared from
  Home. Only tracks that actually started playing are recorded.

**Widget, sleep timer, equalizer, Android Auto, data saver**

- A resizable **home-screen widget** (artwork, title/artist,
  previous/play-pause/next; tap opens the app). It follows playback state
  from the service and shows the logo with a "tap to play" prompt when
  nothing has played yet.
- **Sleep timer** in the player and Settings: 5/10/15/30/45/60 minutes or
  end of the current track, with a live countdown and a short volume fade
  before pausing. The service executes it, so it keeps working with the
  UI closed.
- **Equalizer** on the player's audio session: device presets, manual
  per-band sliders, and bass boost. Settings persist and are re-applied
  when the service starts; devices without an equalizer get an honest
  message instead of a broken screen.
- **Android Auto**: WaveList declares itself as a media app and exposes a
  browse tree (Recently played / Liked Songs / Playlists / Downloads /
  Local library when audio permission is granted)
  through `MediaLibraryService`. Selecting a track resolves it (local
  download when available) plus the next few tracks from the same list,
  so next works in the car. Voice search is not implemented.
- **Data-saver quality** in Settings: High (best format, ~160 kbps),
  Saver (~70 kbps), or Ultra saver (~48 kbps). The Rust core picks the
  direct-URL audio format closest to the target; the choice applies to
  the next resolve and to new downloads, never to existing download files.
- **In-app updates**: WaveList checks the official GitHub Releases of
  this repository (at most once per 6 hours automatically, with ETag
  caching, plus a manual check in Settings). A new version shows a
  quiet card on Home (with *Later* snooze and *Skip this version*) and
  a dot on the Settings gear — never a system-notification spam. The
  APK matching the device ABI downloads inside the app with progress
  and resume, is verified against the release size + SHA-256 digest,
  package name, and the installed app's signing certificate, and then
  opens the system installer (Android still asks the user to confirm;
  on Android 8+ the one-time "install from this app" permission is
  requested in context).

**Interface**

- Dark Material 3 UI (Jetpack Compose), bottom navigation
  (**Home | Search | Playlists | Local | Downloads**), mini-player, a full
  player screen with artwork, progress, queue, immersive lyrics,
  shuffle/repeat, like, add-to-playlist, and sleep timer, plus a
  **Settings** screen (stream quality, equalizer, sleep timer).
- Thumbnails are requested at exactly their display size to save bandwidth
  and memory.

## Architecture

WaveList is deliberately split into a **thin Kotlin shell** and a **Rust
core**, connected with [UniFFI](https://mozilla.github.io/uniffi-rs/):

```mermaid
flowchart LR
    subgraph Android["Android app (Kotlin)"]
        UI["Compose UI<br/>Home · Search · Playlists · Downloads · Player · Lyrics"]
        MC["MediaController"]
        SVC["PlaybackService<br/>MediaSessionService + ExoPlayer"]
        STORE["Playlist/Download/History stores<br/>local JSON + audio files"]
        UI --> MC --> SVC
        UI --> STORE
    end

    subgraph Core["Rust core (wavelist-core)"]
        SEARCH["search_songs"]
        RELATED["related_songs"]
        RESOLVE["resolve_stream<br/>+ cache + client fallback"]
        LYRICS["lyrics<br/>LRCLIB synced · InnerTube plain"]
    end

    UI -- "UniFFI (JNA)" --> SEARCH
    UI -- "UniFFI (JNA)" --> RELATED
    UI -- "UniFFI (JNA)" --> RESOLVE
    UI -- "UniFFI (JNA)" --> LYRICS
    SEARCH --> YTM["YouTube Music<br/>InnerTube API (anonymous)"]
    RELATED --> YTM
    RESOLVE --> YTM
    LYRICS --> YTM
    LYRICS --> LRCLIB["LRCLIB API<br/>synced lyrics"]
    SVC --> CDN["Audio stream CDN"]
```

**Why this split?**

- The bottleneck in a music player is network latency, buffering, and
  artwork — not UI code. Kotlin/Compose/Media3 is the mature path for
  Android playback (notifications, lock screen, audio focus, Bluetooth),
  so the shell stays thin and idiomatic.
- Everything that talks to the network and parses responses lives in Rust:
  one place for session handling, caching, retries, and client fallback,
  with memory safety and no GC pauses on the hot path.
- UniFFI generates the Kotlin bindings from the Rust API, so the boundary
  is typed on both sides.

## Project structure

```
.
├── app/                        Android application module
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/ilwanlabs/wavelist/
│       │   ├── MainActivity.kt     UI (Home/Search/Playlists/Downloads/
│       │   │                       Player/Lyrics/Settings), queue logic
│       │   ├── PlaybackService.kt  MediaLibraryService: ExoPlayer, Android
│       │   │                       Auto browse, EQ, sleep timer, widget
│       │   ├── AppSettings.kt      Stream quality + EQ settings, sleep state
│       │   ├── WaveListWidget.kt   Home-screen widget (RemoteViews)
│       │   ├── PlaylistStore.kt    Persistent local playlists (JSON)
│       │   ├── HistoryStore.kt     Persistent listening history (JSON)
│       │   ├── LyricsCache.kt      On-disk lyrics cache (JSON, LRU)
│       │   ├── LyricsTranslate.kt  Lyrics translation (MyMemory/Google,
│       │   │                       permanent per-song cache) + local
│       │   │                       romanization (Hangul/Kana/Cyrillic/Arabic)
│       │   ├── DownloadStore.kt    Offline downloads, resume, persistent queue
│       │   ├── DownloadService.kt  Download engine + foreground service
│       │   ├── MetadataCache.kt    Bounded search/related metadata cache
│       │   ├── PlaylistImport.kt   Spotify/YouTube playlist import UI
│       │   ├── BackupManager.kt    JSON backup export/import (merge)
│       │   ├── StatsScreen.kt      Listening stats + share card
│       │   └── core/               UniFFI-generated Kotlin bindings
│       │                           (generated at build time, not in Git)
│       ├── res/                    Widget layout/drawables, Android Auto
│       │                           declaration, adaptive icon
│       ├── baselineProfiles/       Hand-written Baseline Profile rules
│       └── jniLibs/arm64-v8a/      libwavelist_core.so
│                                   (generated at build time, not in Git)
├── core/                       Rust crate `wavelist-core`
│   ├── Cargo.toml
│   ├── uniffi.toml             Kotlin binding package name
│   └── src/
│       ├── lib.rs              InnerTube client, cache, UniFFI exports
│       └── bin/
│           ├── probe.rs        Live smoke test (search → stream → import)
│           └── uniffi-bindgen.rs
├── assets/logo.svg             Logo (same geometry as the adaptive icon)
├── gradle/libs.versions.toml   Pinned dependency versions
└── scripts/
    ├── build-rust.sh           Test → bindgen → cross-compile .so
    ├── build.sh                Full build: Rust + assembleDebug
    └── build-release.sh        Debug + signed release (R8)
```

## Core API

The Rust core exports a small, blocking API through UniFFI. **All calls
block** and must be made from an IO dispatcher/thread.

| Function | Description |
| --- | --- |
| `searchSongs(query)` | Search YouTube Music (anonymous session). Returns up to ~20 songs. |
| `relatedSongs(videoId)` | Related/radio songs for a track (automix panel, deduplicated, max 50). |
| `lyrics(videoId, title, artist, durationSeconds)` | Synced lyrics from LRCLIB (matched by title/artist/duration), else plain lyrics from YouTube Music, else plain LRCLIB. Errors when unavailable. |
| `resolveStream(videoId)` | Resolve the best direct audio stream URL. Cached in memory until shortly before expiry. |
| `resolveStreamExcluding(videoId, client)` | Like `resolveStream`, but skips one InnerTube client — used to retry after an HTTP 403 from the player. |
| `resolveStreamQuality(videoId, quality)` | Like `resolveStream`, but picks the format closest to the quality target (`HIGH` best, `SAVER` ~70 kbps, `ULTRA_SAVER` ~48 kbps). Cached per quality. |
| `resolveStreamExcludingQuality(videoId, client, quality)` | Quality-aware variant of `resolveStreamExcluding`. |
| `invalidateStream(videoId)` | Drop a cached stream URL so a bad one is never reused. |
| `fetchPlaylist(link)` | Fetch a public Spotify / YouTube / YouTube Music playlist (max 200 tracks). YouTube tracks carry their original `videoId`; Spotify tracks must be matched via search. |
| `matchImportedTrack(title, artist, durationSeconds, candidates)` | Best search candidate for an imported track by title/artist/duration score, or `null` when nothing is a confident match. |
| `coreVersion()` | Rust crate version. |

Types crossing the boundary:

```kotlin
data class Song(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationSeconds: UInt,
    val thumbnailUrl: String?,
)

data class StreamInfo(
    val url: String,
    val itag: Int,
    val mimeType: String,
    val bitrate: Long,
    val expiresInSeconds: Long?,
    val clientName: String,   // InnerTube client that produced this URL
    val userAgent: String,    // User-Agent the player must send
)
```

```kotlin
enum class AudioQuality { HIGH, SAVER, ULTRA_SAVER }

data class LyricLine(val startMs: Long, val text: String) // startMs = -1 when plain
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean, val source: String)
```

Errors are returned as a typed `CoreException` (`Network`, `Http`, `Parse`,
`Rejected`, …) so the UI can show a precise message instead of a generic
failure.

## How playback works

1. **Search** runs against the InnerTube `search` endpoint with a song
   filter. The response also establishes an anonymous session
   (`visitorData`) that later requests reuse — without it, the player
   endpoint answers `LOGIN_REQUIRED` from some networks.
2. **Related songs** come from the InnerTube `next` endpoint using the
   automix playlist `RDAMVM<videoId>`. The queue panel is parsed into
   `Song`s; the seed track and duplicates are removed.
3. **Stream resolution** asks the InnerTube `player` endpoint for direct
   audio formats only (no signature deciphering, no DRM circumvention).
   Clients are tried in order — `VISIONOS` first, then `ANDROID_VR`, then
   `IOS` — for reasons documented below. The chosen URL, its client name,
   and the required User-Agent are handed to ExoPlayer.
4. **Failure recovery:** if ExoPlayer reports an HTTP error (typically
   403), the UI shows the exact status code and client, invalidates the
   cached URL, re-resolves excluding that client, and resumes from the
   last position.
5. **Lyrics** are fetched per track and cached on disk. Anonymous
   InnerTube only exposes *plain* lyrics (next → lyrics tab → browse,
   sourced from Musixmatch — verified experimentally), so synced lines
   come from LRCLIB's public API with duration-aware matching; the
   InnerTube plain text is the fallback.
6. **Stream quality** (data saver) is chosen in the core: `HIGH` takes the
   highest-bitrate direct format; `SAVER`/`ULTRA_SAVER` take the largest
   format at or below target +25% (~70/~48 kbps), or the smallest
   available when a client only offers large formats. URLs are cached per
   quality, so switching modes never serves the wrong rendition.
7. **Queue management** lives in the UI layer: a window of
   previous/current/next media items is materialized in the player and
   expanded as tracks change, while the full logical queue (context +
   related tail) is kept as data. The next track is prefetched and the
   one after it is cache-warmed with a delay so prefetching never starves
   the track that is currently playing.

## Desktop (Linux & Windows)

WaveList Desktop is a [Tauri v2](https://v2.tauri.app) companion app in
`desktop/` that brings the core WaveList experience — search, streaming
playback with an endless related-songs queue, local playlists and liked
songs, and synced lyrics, still with no account required — to Linux and
Windows. The UI runs in the system webview (WebKitGTK on Linux, WebView2
on Windows) and the networking lives in a Rust backend, so the installers
stay small compared to Electron-style apps. Since `v0.2.1` the desktop app
also has a Daily Mix that stays stable all day (liked + most-played + history
seeds, a reason per song), a 1080×1350 Wrapped recap card to share (PNG
download / clipboard copy), a sleep timer with 5/10/20-second fade, a
share-release-link button, and smooth Apple-style animation/transitions
(view transitions, shared-element artwork into the lyrics screen, list
stagger, skeleton shimmer) that respect `prefers-reduced-motion` and pause
when the window is unfocused/minimized.

**Anti-throttling stream proxy.** As measured on Android (see *Design
decisions*), googlevideo throttles long plain-GET downloads to roughly
35 KB/s, which is too slow for smooth playback. The desktop backend
therefore serves audio to the webview through a local proxy on
`127.0.0.1` that fetches the stream upstream in ranged chunks, the same
trick the Android player uses — the webview never talks to googlevideo
directly.

### Download

Desktop builds are published on the
[Releases page](https://github.com/iluser/WaveList/releases) under
`desktop-vX.Y.Z` tags, separate from the Android `vX.Y.Z` tags:

| Platform | File |
| --- | --- |
| Linux (portable) | `WaveList-Desktop-<version>-linux-x64.AppImage` |
| Linux (Debian/Ubuntu) | `WaveList-Desktop-<version>-linux-x64.deb` |
| Windows | `WaveList-Desktop-<version>-windows-x64-setup.exe` |

The builds are **unsigned**, so expect first-run warnings:

- **Windows:** SmartScreen may say "Windows protected your PC". Click
  *More info* → *Run anyway*.
- **Linux AppImage:** make it executable first, then run it:

  ```bash
  chmod +x WaveList-Desktop-<version>-linux-x64.AppImage
  ./WaveList-Desktop-<version>-linux-x64.AppImage
  ```

- **Linux .deb:** `sudo apt install ./WaveList-Desktop-<version>-linux-x64.deb`

Desktop updates can be checked in Settings → Updates inside the app, or
manually: download the newer `desktop-v*` release and install it over the
old one. The Android in-app updater is
unaffected by desktop releases — it reads the release list and picks the
highest Android `vX.Y.Z` release that ships a matching APK, ignoring
`desktop-v*` tags entirely.

### Build from source

Prerequisites: Node.js 22 and Rust (stable). On Linux also install the
Tauri system dependencies:

```bash
sudo apt install libwebkit2gtk-4.1-dev libappindicator3-dev \
  librsvg2-dev patchelf libgtk-3-dev libsoup-3.0-dev \
  build-essential libssl-dev file wget
```

On Windows, install the Visual Studio C++ Build Tools; WebView2 ships
with Windows 10/11 (the installer bootstraps it when missing). Then, on
either platform:

```bash
cd desktop
npm ci
npx "@tauri-apps/cli@^2" build
# Installers: desktop/src-tauri/target/release/bundle/
#   appimage/*.AppImage, deb/*.deb        (Linux)
#   nsis/*-setup.exe                      (Windows)
```

Release builds run in GitHub Actions
(`.github/workflows/desktop.yml`): pushing a `desktop-v*` tag builds
Linux (ubuntu-22.04) and Windows installers and attaches them to that
tag's GitHub Release; the workflow can also be run manually
(`workflow_dispatch`) to get test installers as run artifacts.

## Build from source (Android)

### Prerequisites

| Component | Version used |
| --- | --- |
| JDK | 21 (17 target bytecode) |
| Rust | stable, target `aarch64-linux-android` |
| cargo-ndk | 4.1.2 |
| Android SDK | platform 35, build-tools 35.0.0 |
| Android NDK | 27.2.12479018 (r27c) |
| Gradle | 8.9 (wrapper) |
| Android Gradle Plugin | 8.7.3 |
| Kotlin / Compose compiler | 2.0.21 |
| Compose BOM | 2024.12.01 |
| Media3 | 1.5.1 |
| UniFFI | 0.28.3 |

Versions are pinned in `gradle/libs.versions.toml` and `core/Cargo.toml`.
The set is intentionally the newest combination that is mutually
compatible with `compileSdk 35`; upgrade it as one set, not piecemeal.

### Build

```bash
git clone https://github.com/iluser/WaveList.git
cd WaveList
./scripts/build.sh
# APK: app/build/outputs/apk/debug/app-debug.apk
```

`scripts/build.sh` runs the full pipeline: Rust unit tests → host build →
UniFFI Kotlin binding generation → `cargo-ndk` cross-compile for
`arm64-v8a` → `assembleDebug`.

### Release build

```bash
./scripts/build-release.sh
# APKs: app/build/outputs/apk/debug/app-debug.apk
#       app/build/outputs/apk/release/app-release.apk
```

The release build uses R8 minification + resource shrinking and a
hand-written Baseline Profile (`app/src/main/baselineProfiles/`, installed
via ProfileInstaller). UniFFI/JNA keep rules in `app/proguard-rules.pro`
are deliberately conservative — the generated bindings are reached via
reflection/JNI and must not be obfuscated.

Signing credentials live **outside the repository**: create
`~/wavelist-signing.properties` (mode `600`) on the build machine pointing
at your keystore:

```properties
storeFile=/home/you/wavelist-release.keystore
storePassword=…
keyAlias=wavelist
keyPassword=…
```

Without that file, `assembleRelease` produces an unsigned APK. **Back up
the keystore**: losing it means future releases cannot upgrade the
installed app in place. Note that a release-signed APK also cannot
install over a debug-signed one (different certificate) — uninstall the
debug build first, which removes its on-device playlists/downloads.

> **Note:** `gradle/wrapper/gradle-wrapper.jar` is a binary file and may be
> absent from some source snapshots. If `./gradlew` fails to start,
> regenerate the wrapper once with a local Gradle install:
> `gradle wrapper --gradle-version 8.9`.

### Install the toolchain from scratch (Linux, user-level, no sudo)

```bash
curl -sSf https://sh.rustup.rs | sh -s -- -y --default-toolchain stable --profile minimal --no-modify-path
export PATH="$HOME/.cargo/bin:$PATH"
rustup target add aarch64-linux-android
cargo install cargo-ndk --locked

mkdir -p ~/Android/Sdk/cmdline-tools
curl -sSfL -o /tmp/cmdtools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
unzip -q /tmp/cmdtools.zip -d /tmp && mv /tmp/cmdline-tools ~/Android/Sdk/cmdline-tools/latest
yes | ~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=$HOME/Android/Sdk --licenses
~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root=$HOME/Android/Sdk \
  "platform-tools" "platforms;android-35" "build-tools;35.0.0" "ndk;27.2.12479018"
```

The build scripts default to `~/Android/Sdk`; override with `ANDROID_HOME`
and `ANDROID_NDK_HOME` if your SDK lives elsewhere.

## Development

**Run the Rust tests**

```bash
cargo test --manifest-path core/Cargo.toml
```

**Run the live probe** — an end-to-end smoke test against the real
service: search → resolve → read the full stream the way the app does
(bounded 512 KB Range chunks, read to EOF, must exceed 1 MiB) → fetch
related songs → download the track exactly like the app does (4 parallel
segments, deliberately interrupted halfway and resumed per segment,
final hash compared with the streamed bytes) → lyrics → the itag/bitrate
chosen per stream-quality mode, with the saver renditions read back
ExoPlayer-style → import a real public Spotify playlist (every track
matched through search + scoring, match rate printed, ≥70% required)
and a real public YouTube playlist larger than one browse page
(continuation + the 200-track cap verified).

```bash
cd core
cargo run --features probe --bin probe -- "hindia evaluasi"
```

The probe is intentionally strict. An earlier version only read the first
64 KiB and passed while real playback failed on device — see below.

**Inspect a built APK**

```bash
~/Android/Sdk/build-tools/35.0.0/aapt2 dump badging \
  app/build/outputs/apk/debug/app-debug.apk
```

**Conventions**

- Generated code is never committed: UniFFI bindings
  (`app/src/main/java/com/ilwanlabs/wavelist/core/`) and native libraries
  (`app/src/main/jniLibs/`) are produced by `scripts/build-rust.sh`.
- UniFFI binding generation must run from inside `core/`; from the repo
  root it fails with `error running cargo metadata`. The script already
  handles this.
- The `cli` Cargo feature exists only for the build-machine
  `uniffi-bindgen` binary and is never compiled into the Android `.so`.
- UI strings are in Indonesian; code identifiers are in English. This
  README is available in Indonesian (default), English, and Simplified
  Chinese — use the language selector at the top.

## Design decisions and hard-won lessons

**Stream URLs are client-specific in a non-obvious way.**
URLs issued to the `ANDROID_VR` and `IOS` InnerTube clients only serve the
first 1 MiB of the file. Small range requests inside that window return
`206` with any User-Agent, but an open-ended range (`bytes=0-`, exactly
what ExoPlayer sends) or any range past 1 MiB returns `403`. This was
proven with controlled experiments varying client, range, and User-Agent
independently; it is not a User-Agent or IP problem. URLs issued to the
`VISIONOS` client serve the full file, including seeks. Hence the client
order in `resolveStream`, the `clientName`/`userAgent` fields in
`StreamInfo`, and the exclude-and-retry path on HTTP errors.

**Long stream requests are throttled; bounded Range chunks are not.**
Measured on a real track (3.54 MB, itag 251): one full GET took 101.9 s
(35 KB/s — pacing proportional to bitrate; the Saver rendition took the
same 101 s at 18 KB/s), sequential 512 KB Range chunks took 3.5 s
(1.00 MB/s), and 4 parallel segments took 0.66 s (5.35 MB/s), against a
14.5 MB/s server-network baseline. The same pacing hurt playback: an
open-ended ExoPlayer range fills the buffer at throttled speed, which
stacks with a slow user network until nothing plays. Hence
`ChunkedHttpDataSource` for playback and segmented chunk downloads —
and honest UI: buffering/error banners on every tab, a client fallback
chain, and automatic quality step-down instead of a silent spinner.

**A media session needs an explicit session activity.**
Without `MediaSession.Builder.setSessionActivity(...)`, tapping the media
notification on some OEM skins (observed on MIUI) opens the stream URL —
and therefore the YouTube app — instead of WaveList. `PlaybackService`
sets an explicit `PendingIntent` to `MainActivity`
(`FLAG_ACTIVITY_SINGLE_TOP | FLAG_ACTIVITY_CLEAR_TOP`), which Media3's
default notification provider uses as its content intent.

**Anonymous sessions need `visitorData`.**
Search first, then reuse the session's `visitorData` for `player` and
`next` requests. Skipping this yields `LOGIN_REQUIRED` from datacenter
IPs even though the same request works from a phone.

**Speed is a feature.**
Prefetch the next stream URL and warm the one after it, request artwork at
exact display size, keep progress updates from recomposing the whole
player screen, ship `arm64-v8a` only, and buffer generously (20–60 s) so
playback survives poor networks.

**Public playlist import without API keys.** Spotify's embed page
(`open.spotify.com/embed/playlist/<id>`) embeds a `__NEXT_DATA__` JSON
with the playlist name and `trackList` (title, artist subtitle,
duration in ms) — but only the first 100 tracks, even for longer
editorial playlists (proven against a 150-track playlist returning
exactly 100). YouTube/YouTube Music playlists browse anonymously via
InnerTube `browse` with `browseId = "VL" + listId`, 100 tracks per
page plus a continuation token; auto-generated Mix/radio (`RD…`) lists
are rejected with an explanation instead of importing a shifting
queue. Matching Spotify tracks by search is scored (title 55%, artist
30%, duration 15%, penalties for karaoke/cover/live/remix/sped-up
unless the source title asks for them) with a confidence threshold —
below it the track is honestly reported unmatched. On 18 Dec 2026 the
probe matched 20/20 tracks of the public *Top Hits Indonesia* Spotify
playlist and imported 200 tracks (cap, flagged as truncated) from a
public YouTube playlist.

## Roadmap

- [x] Search → play (Rust core + Media3 player)
- [x] Playlists + Liked Songs (local, persistent)
- [x] Related-songs queue / endless radio, shuffle, repeat, prefetch
- [x] Offline downloads and a smarter metadata/artwork cache
- [x] Synced lyrics, home/recommendations, listening history, app logo
- [x] Widget, equalizer, sleep timer, Android Auto, data-saver mode
- [x] Signed release build (R8, Baseline Profile)
- [x] Playlist import (Spotify/YouTube), JSON backup, listening stats
- [x] Lyrics translation (Indonesian) + romanization, gapless + crossfade
- [x] Local library (MediaStore files mixed with online tracks)
- [x] Desktop app (Tauri v2, Linux + Windows) with `desktop-v*` releases
      built by GitHub Actions; Android updater ignores desktop tags
- [ ] Signed desktop builds (Windows code signing) — builds are unsigned
      for now; in-app update checks already exist
- [ ] Chromecast / DLNA — evaluated in `0.7.2-local-cast`, deliberately
  **not** shipped half-working. Findings: the Default Media Receiver
  needs no developer-console registration (custom/styled receivers do,
  one-time US$5), and Google lists Opus/WebM among supported Cast audio
  formats, so WaveList's usual itag 251 *might* play — but that is
  unverified, the receiver would fetch the googlevideo URL directly
  (IP-bound URLs, and the plain-GET throttling measured earlier bypasses
  the app's chunked fetching), local/downloaded files would need an
  on-phone LAN HTTP server, and the sender stack
  (play-services-cast-framework + mediarouter + AppCompat, ≈3.4 MB of
  AARs before R8 against a ≈5.7 MB release APK, `FragmentActivity` +
  AppCompat theme, Google Play Services required) is a large dependency
  for a feature that cannot be tested here — no Cast device or DLNA
  renderer is available to the build server. Requirements to do it
  properly later: a real Chromecast/Google TV (and ideally a DLNA
  renderer) to test against, a cast-specific AAC format pick in the Rust
  core as the safe path, an on-phone HTTP server for local files, and a
  session-player swap design that preserves queue/related/crossfade/EQ
  behavior. Until then WaveList does not pretend to cast.

## Disclaimer

WaveList is an independent, unofficial client. It is not affiliated with
YouTube, YouTube Music, Spotify, or Google. It uses the InnerTube API
anonymously, without accounts, and does not circumvent DRM or signature
protection; only directly playable audio formats are used. Accessing
YouTube Music through unofficial clients may violate YouTube's Terms of
Service — use at your own risk, for personal use.

## License

© IlwanLabs. WaveList is free for personal use. Redistribution (sharing
the app or its code onward) is not permitted without written permission
from IlwanLabs.
