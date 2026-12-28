'use strict';
/* WaveList Web — pemutar musik pribadi (PWA, vanilla JS).
   Data pengguna (suka, playlist, riwayat, unduhan) hanya di perangkat ini. */
const $ = (id) => document.getElementById(id);
const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const fmt = (s) => { s = Math.max(0, Math.floor(s || 0)); return Math.floor(s / 60) + ':' + String(s % 60).padStart(2, '0'); };
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));

/* ================= i18n (ID / EN / ZH) =================
   Semua teks antarmuka lewat tabel ini; kunci wajib sama di 3 bahasa. */
const STR = {
  id: {
    tabHome: 'Beranda', tabSearch: 'Cari', tabPlaylist: 'Playlist', tabDownloads: 'Unduhan',
    searchPlaceholder: 'Cari lagu atau artis…', searchResults: 'Hasil pencarian',
    searchEmpty: 'Tidak ada hasil untuk pencarianmu. Coba kata lain.',
    searchHint: 'Ketik judul lagu atau nama artis, lalu ketuk Cari.',
    searchFailed: 'Pencarian gagal. Periksa koneksimu lalu coba lagi.',
    settings: 'Pengaturan', close: 'Tutup', back: 'Kembali',
    cancel: 'Batal', save: 'Simpan', delete: 'Hapus', create: 'Buat', ok: 'Oke',
    install: 'Pasang aplikasi',
    iosBannerTitle: 'Pasang WaveList di layarmu',
    iosBannerText: 'Ketuk tombol Bagikan di Safari, lalu pilih “Tambahkan ke Layar Utama”. WaveList akan terbuka layar penuh seperti aplikasi dan musikmu lanjut di latar.',
    iosBannerDismiss: 'Nanti saja',
    greetMorning: 'Selamat pagi', greetNoon: 'Selamat siang', greetAfternoon: 'Selamat sore', greetNight: 'Selamat malam',
    greetSub: 'Mau dengar apa hari ini?',
    mixTitle: 'Mix Harian untukmu', mixRefresh: 'Buat ulang', mixPlay: 'Putar Mix',
    mixLoading: 'Menyiapkan Mix untukmu…',
    mixCold: 'Sukai atau putar beberapa lagu dulu — Mix Harianmu akan dibuat dari seleramu.',
    mixColdBtn: 'Cari lagu pertamamu',
    mixFailed: 'Mix belum bisa dibuat. Periksa koneksimu lalu coba lagi.',
    reasonLiked: 'karena kamu suka {artist}', reasonLikedSong: 'karena kamu suka lagu ini',
    reasonFrequent: 'karena kamu sering memutar {artist}', reasonFrequentSong: 'karena kamu sering memutar lagu ini',
    reasonListened: 'karena kamu dengar {artist}', reasonListenedSong: 'karena kamu mendengar lagu ini',
    reasonPopular: 'lagu populer untukmu', reasonForYou: 'dipilih untukmu',
    continueListening: 'Lanjut dengarkan', mostPlayed: 'Sering kamu putar',
    becauseYouLike: 'Karena kamu suka {artist}', likedSongs: 'Lagu disukai',
    yourPlaylists: 'Playlistmu', downloadsSummary: 'Unduhanmu',
    downloadsSummaryText: '{count} lagu tersimpan di perangkat ini · {size}',
    downloadsEmptyHome: 'Belum ada lagu yang kamu unduh untuk didengar offline.',
    seeAll: 'Lihat semua', songsCount: '{count} lagu', playsCount: '{count}× diputar',
    nowPlaying: 'Sedang diputar', queue: 'Berikutnya', lyrics: 'Lirik',
    play: 'Putar', pause: 'Jeda', next: 'Berikutnya', previous: 'Sebelumnya',
    shuffle: 'Acak', repeat: 'Ulang', like: 'Suka', unlike: 'Batal suka',
    openPlayer: 'Buka pemutar', seekLabel: 'Posisi lagu',
    playFailed: 'Lagu ini belum bisa diputar. Coba lagu lain atau periksa koneksimu.',
    noLyrics: 'Lirik tidak tersedia untuk lagu ini.', loading: 'Memuat…',
    backToLine: 'Kembali ke baris aktif',
    lyricsTranslate: 'Terjemahan', lyricsRomanize: 'Romanisasi',
    lyricsOffset: 'Geser lirik', lyricsOffsetReset: 'Atur ulang',
    lyricsRefetch: 'Cari lirik lagi', lyricsUnsynced: 'Lirik ini tidak sinkron dengan lagu.',
    menuPlayNext: 'Putar berikutnya', menuAddQueue: 'Tambah ke antrean',
    menuAddPlaylist: 'Tambah ke playlist', menuDownload: 'Unduh untuk offline',
    menuDownloaded: 'Sudah terunduh', menuHideSong: 'Sembunyikan lagu ini',
    menuHideArtist: 'Sembunyikan artis ini', menuRemoveFromPlaylist: 'Hapus dari playlist',
    addedToQueue: 'Ditambahkan ke antrean', playNextSet: 'Akan diputar berikutnya',
    addedToPlaylist: 'Ditambahkan ke {name}', alreadyInPlaylist: 'Sudah ada di {name}',
    songHidden: 'Lagu disembunyikan. Kamu bisa menampilkannya lagi di Pengaturan.',
    artistHidden: '{artist} disembunyikan. Kamu bisa menampilkannya lagi di Pengaturan.',
    removedFromPlaylist: 'Dihapus dari playlist',
    newPlaylist: 'Playlist baru', playlistNameLabel: 'Nama playlist',
    playlistNamePlaceholder: 'Mis. Lagu perjalanan', renamePlaylist: 'Ganti nama',
    deletePlaylist: 'Hapus playlist', deletePlaylistAsk: 'Hapus playlist “{name}”? Lagu di dalamnya tidak ikut terhapus dari perangkatmu.',
    playlistDeleted: 'Playlist dihapus', playlistCreated: 'Playlist “{name}” dibuat',
    playlistRenamed: 'Nama playlist diganti',
    emptyPlaylists: 'Belum ada playlist. Buat playlist pertamamu.',
    emptyPlaylistSongs: 'Playlist ini masih kosong. Tambahkan lagu dari menu ⋯ di daftar lagu.',
    playAll: 'Putar semua', shufflePlay: 'Putar acak',
    importLink: 'Impor dari tautan', importLinkTitle: 'Impor playlist dari tautan',
    importLinkHint: 'Tempel tautan playlist Spotify atau YouTube Music, lalu WaveList mengambil daftar lagunya untukmu.',
    importLinkPlaceholder: 'Tempel tautan di sini…', importBtn: 'Impor',
    importing: 'Mengambil daftar lagu…',
    importDone: 'Playlist “{name}” diimpor: {count} lagu.',
    importTruncated: 'Daftar ini mungkin belum lengkap — sebagian lagu belum ikut terbawa.',
    importFailed: 'Tautan itu belum bisa diimpor. Periksa tautannya lalu coba lagi.',
    backupExport: 'Ekspor cadangan', backupImport: 'Impor cadangan',
    backupHint: 'Cadangan berisi playlist, lagu disukai, riwayat, dan pengaturanmu. File ini juga bisa dibuka di aplikasi WaveList Android.',
    backupExported: 'Cadanganmu siap diunduh.',
    backupImported: 'Cadangan digabungkan: {playlists} playlist baru, {songs} lagu ditambahkan.',
    backupFailed: 'File itu bukan cadangan WaveList, atau isinya rusak.',
    downloadsTitle: 'Unduhan offline',
    downloadsQuota: '{used} dari {limit} terpakai',
    downloadsLimitNote: 'Batas unduhan di web ini {limit} supaya ruang perangkatmu tetap aman.',
    downloading: 'Mengunduh…', downloaded: 'Terunduh untuk offline',
    downloadFailed: 'Unduhan gagal. Periksa koneksimu lalu coba lagi.',
    downloadFull: 'Ruang unduhan penuh. Hapus lagu lain dulu, lalu coba lagi.',
    deleteDownload: 'Hapus unduhan', deleteAllDownloads: 'Hapus semua unduhan',
    deleteAllAsk: 'Hapus semua lagu yang terunduh dari perangkat ini?',
    downloadsDeleted: 'Semua unduhan dihapus', downloadDeleted: 'Unduhan dihapus',
    noDownloads: 'Belum ada unduhan. Ketuk menu ⋯ pada lagu, lalu pilih Unduh untuk offline.',
    iosEvictionNote: 'Perlu kamu tahu: di iPhone/iPad, Safari bisa menghapus unduhan ini sendiri bila ruang perangkat hampir penuh atau aplikasi lama tidak dibuka. Untuk unduhan yang awet, pakai aplikasi WaveList.',
    getApp: 'Dapatkan aplikasi WaveList',
    getAppText: 'Di aplikasi, unduhanmu awet, musik lanjut di latar tanpa batas, dan ada fitur lengkap lainnya.',
    android: 'Android', oldPhone: 'HP lama (32-bit)',
    iosInstallNote: 'Di iPhone/iPad: ketuk Bagikan → Tambahkan ke Layar Utama untuk memasang WaveList.',
    setLanguage: 'Bahasa', setLanguageSystem: 'Ikuti sistem',
    setTheme: 'Tema', themeDark: 'Gelap', themeLight: 'Terang', themeSystem: 'Ikuti sistem',
    setQuality: 'Kualitas suara', qualityHigh: 'Tinggi', qualitySaver: 'Hemat data',
    qualityHighDesc: 'Suara terbaik, pemakaian data paling besar.',
    qualitySaverDesc: 'Pemakaian data kira-kira separuh, suara tetap jernih.',
    qualityAacNote: 'Di Safari/iPhone, WaveList otomatis memakai format suara yang didukung perangkatmu.',
    setSleep: 'Timer tidur', sleepOff: 'Mati', sleepMinutes: '{count} menit',
    sleepEndOfSong: 'Akhir lagu ini',
    sleepSet: 'Musik akan berhenti dalam {count} menit.',
    sleepSetEnd: 'Musik akan berhenti di akhir lagu ini.',
    sleepOffToast: 'Timer tidur dimatikan.',
    sleepRemaining: 'Berhenti dalam {time}',
    setHidden: 'Lagu & artis tersembunyi',
    hiddenEmpty: 'Tidak ada yang kamu sembunyikan.',
    hiddenSongs: 'Lagu tersembunyi', hiddenArtists: 'Artis tersembunyi',
    unhide: 'Tampilkan lagi', unhidden: 'Ditampilkan lagi.',
    setBackup: 'Cadangan', setAbout: 'Tentang', setHelp: 'Bantuan',
    aboutTitle: 'Tentang WaveList',
    aboutText: 'WaveList adalah pemutar musik pribadi dari IlwanLabs. Versi web ini menyimpan lagu disukai, playlist, riwayat, dan unduhan hanya di perangkatmu — tidak ada akun dan tidak ada data yang dikirim ke kami.',
    privacyTitle: 'Privasi',
    privacyText: 'Semua data WaveList Web tinggal di perambanmu. Pencarian, lirik, dan lagu diambil dari layanan pihak ketiga saat kamu memintanya; riwayat dan seleramu tidak pernah meninggalkan perangkat ini.',
    disclaimerTitle: 'Catatan',
    disclaimerText: 'WaveList bukan aplikasi resmi YouTube atau YouTube Music. Katalog, lirik, dan ketersediaan lagu berasal dari layanan pihak ketiga dan dapat berubah sewaktu-waktu. Gunakan untuk mendengarkan secara pribadi.',
    helpIosTitle: 'Pasang di iPhone/iPad',
    helpIosText: 'Buka WaveList di Safari, ketuk tombol Bagikan, lalu pilih “Tambahkan ke Layar Utama”. Setelah terpasang, WaveList terbuka layar penuh dan musik lanjut saat layar mati.',
    helpBackgroundTitle: 'Musik di latar',
    helpBackgroundText: 'Setelah lagu mulai diputar, kamu bisa mengunci layar atau pindah aplikasi — lagu berikutnya lanjut sendiri. Kendalikan dari layar kunci atau pusat kendali perangkatmu. Bila musik berhenti di tengah, buka WaveList sekali lagi dan ketuk Putar.',
    helpOfflineTitle: 'Dengar offline',
    helpOfflineText: 'Unduh lagu dari menu ⋯, lalu lagu itu bisa diputar tanpa koneksi dari tab Unduhan. Batas unduhan di web ini {limit}.',
    helpMixTitle: 'Mix Harian',
    helpMixText: 'Mix dibuat dari lagu yang kamu sukai dan sering kamu putar, diperbarui tiap hari. Ketuk “Buat ulang” bila ingin pilihan baru hari ini.',
    helpBackupTitle: 'Pindah perangkat',
    helpBackupText: 'Ekspor cadangan di Pengaturan, lalu impor file itu di perangkat lain atau di aplikasi WaveList Android. Playlist dan riwayatmu digabungkan tanpa duplikat.',
    version: 'WaveList Web',
    queueEmpty: 'Antrean kosong. Lagu terkait akan muncul di sini.',
    addedLiked: 'Ditambahkan ke Lagu disukai', removedLiked: 'Dihapus dari Lagu disukai',
    choosePlaylist: 'Pilih playlist', createFirst: 'Buat playlist baru dulu, ya.',
    nameRequired: 'Isi namanya dulu, ya.',
    offlineNote: 'Kamu sedang offline. Lagu terunduh tetap bisa diputar.',
  },
  en: {
    tabHome: 'Home', tabSearch: 'Search', tabPlaylist: 'Playlists', tabDownloads: 'Downloads',
    searchPlaceholder: 'Search songs or artists…', searchResults: 'Search results',
    searchEmpty: 'No results for your search. Try different words.',
    searchHint: 'Type a song title or artist name, then tap Search.',
    searchFailed: 'Search failed. Check your connection and try again.',
    settings: 'Settings', close: 'Close', back: 'Back',
    cancel: 'Cancel', save: 'Save', delete: 'Delete', create: 'Create', ok: 'OK',
    install: 'Install app',
    iosBannerTitle: 'Put WaveList on your home screen',
    iosBannerText: 'Tap the Share button in Safari, then choose “Add to Home Screen”. WaveList will open full-screen like an app and your music keeps playing in the background.',
    iosBannerDismiss: 'Later',
    greetMorning: 'Good morning', greetNoon: 'Good afternoon', greetAfternoon: 'Good evening', greetNight: 'Good night',
    greetSub: 'What do you want to hear today?',
    mixTitle: 'Your Daily Mix', mixRefresh: 'Refresh', mixPlay: 'Play Mix',
    mixLoading: 'Preparing your Mix…',
    mixCold: 'Like or play a few songs first — your Daily Mix will be made from your taste.',
    mixColdBtn: 'Find your first song',
    mixFailed: 'Your Mix could not be made yet. Check your connection and try again.',
    reasonLiked: 'because you like {artist}', reasonLikedSong: 'because you like this song',
    reasonFrequent: 'because you often play {artist}', reasonFrequentSong: 'because you often play this song',
    reasonListened: 'because you listened to {artist}', reasonListenedSong: 'because you listened to this song',
    reasonPopular: 'popular picks for you', reasonForYou: 'picked for you',
    continueListening: 'Keep listening', mostPlayed: 'Your most played',
    becauseYouLike: 'Because you like {artist}', likedSongs: 'Liked songs',
    yourPlaylists: 'Your playlists', downloadsSummary: 'Your downloads',
    downloadsSummaryText: '{count} songs saved on this device · {size}',
    downloadsEmptyHome: 'You have not downloaded any songs for offline listening yet.',
    seeAll: 'See all', songsCount: '{count} songs', playsCount: 'played {count}×',
    nowPlaying: 'Now playing', queue: 'Up next', lyrics: 'Lyrics',
    play: 'Play', pause: 'Pause', next: 'Next', previous: 'Previous',
    shuffle: 'Shuffle', repeat: 'Repeat', like: 'Like', unlike: 'Unlike',
    openPlayer: 'Open player', seekLabel: 'Song position',
    playFailed: 'This song cannot be played yet. Try another song or check your connection.',
    noLyrics: 'Lyrics are not available for this song.', loading: 'Loading…',
    backToLine: 'Back to current line',
    lyricsTranslate: 'Translation', lyricsRomanize: 'Romanization',
    lyricsOffset: 'Lyrics timing', lyricsOffsetReset: 'Reset',
    lyricsRefetch: 'Find lyrics again', lyricsUnsynced: 'These lyrics are not synced with the song.',
    menuPlayNext: 'Play next', menuAddQueue: 'Add to queue',
    menuAddPlaylist: 'Add to playlist', menuDownload: 'Download for offline',
    menuDownloaded: 'Downloaded', menuHideSong: 'Hide this song',
    menuHideArtist: 'Hide this artist', menuRemoveFromPlaylist: 'Remove from playlist',
    addedToQueue: 'Added to queue', playNextSet: 'Will play next',
    addedToPlaylist: 'Added to {name}', alreadyInPlaylist: 'Already in {name}',
    songHidden: 'Song hidden. You can show it again in Settings.',
    artistHidden: '{artist} hidden. You can show them again in Settings.',
    removedFromPlaylist: 'Removed from playlist',
    newPlaylist: 'New playlist', playlistNameLabel: 'Playlist name',
    playlistNamePlaceholder: 'E.g. Road trip songs', renamePlaylist: 'Rename',
    deletePlaylist: 'Delete playlist', deletePlaylistAsk: 'Delete the playlist “{name}”? Its songs stay on your device.',
    playlistDeleted: 'Playlist deleted', playlistCreated: 'Playlist “{name}” created',
    playlistRenamed: 'Playlist renamed',
    emptyPlaylists: 'No playlists yet. Create your first one.',
    emptyPlaylistSongs: 'This playlist is empty. Add songs from the ⋯ menu in any song list.',
    playAll: 'Play all', shufflePlay: 'Shuffle play',
    importLink: 'Import from link', importLinkTitle: 'Import a playlist from a link',
    importLinkHint: 'Paste a Spotify or YouTube Music playlist link and WaveList will fetch its songs for you.',
    importLinkPlaceholder: 'Paste your link here…', importBtn: 'Import',
    importing: 'Fetching the song list…',
    importDone: 'Playlist “{name}” imported: {count} songs.',
    importTruncated: 'This list may be incomplete — some songs may not have come along.',
    importFailed: 'That link could not be imported yet. Check the link and try again.',
    backupExport: 'Export backup', backupImport: 'Import backup',
    backupHint: 'A backup holds your playlists, liked songs, history, and settings. The file also opens in the WaveList Android app.',
    backupExported: 'Your backup is ready to download.',
    backupImported: 'Backup merged: {playlists} new playlists, {songs} songs added.',
    backupFailed: 'That file is not a WaveList backup, or it is damaged.',
    downloadsTitle: 'Offline downloads',
    downloadsQuota: '{used} of {limit} used',
    downloadsLimitNote: 'Downloads on the web are limited to {limit} to keep your device storage safe.',
    downloading: 'Downloading…', downloaded: 'Downloaded for offline',
    downloadFailed: 'Download failed. Check your connection and try again.',
    downloadFull: 'Download space is full. Delete another song first, then try again.',
    deleteDownload: 'Delete download', deleteAllDownloads: 'Delete all downloads',
    deleteAllAsk: 'Delete every downloaded song from this device?',
    downloadsDeleted: 'All downloads deleted', downloadDeleted: 'Download deleted',
    noDownloads: 'No downloads yet. Tap the ⋯ menu on a song, then choose Download for offline.',
    iosEvictionNote: 'Worth knowing: on iPhone/iPad, Safari may delete these downloads by itself if your device storage runs low or the app stays unopened for a long time. For downloads that last, use the WaveList app.',
    getApp: 'Get the WaveList app',
    getAppText: 'In the app your downloads last, music keeps playing in the background without limits, and you get the full feature set.',
    android: 'Android', oldPhone: 'Older phone (32-bit)',
    iosInstallNote: 'On iPhone/iPad: tap Share → Add to Home Screen to install WaveList.',
    setLanguage: 'Language', setLanguageSystem: 'Follow system',
    setTheme: 'Theme', themeDark: 'Dark', themeLight: 'Light', themeSystem: 'Follow system',
    setQuality: 'Sound quality', qualityHigh: 'High', qualitySaver: 'Data saver',
    qualityHighDesc: 'Best sound, highest data use.',
    qualitySaverDesc: 'About half the data, still clear sound.',
    qualityAacNote: 'On Safari/iPhone, WaveList automatically uses the sound format your device supports.',
    setSleep: 'Sleep timer', sleepOff: 'Off', sleepMinutes: '{count} minutes',
    sleepEndOfSong: 'End of this song',
    sleepSet: 'Music will stop in {count} minutes.',
    sleepSetEnd: 'Music will stop at the end of this song.',
    sleepOffToast: 'Sleep timer turned off.',
    sleepRemaining: 'Stops in {time}',
    setHidden: 'Hidden songs & artists',
    hiddenEmpty: 'You have not hidden anything.',
    hiddenSongs: 'Hidden songs', hiddenArtists: 'Hidden artists',
    unhide: 'Show again', unhidden: 'Shown again.',
    setBackup: 'Backup', setAbout: 'About', setHelp: 'Help',
    aboutTitle: 'About WaveList',
    aboutText: 'WaveList is a personal music player by IlwanLabs. This web version keeps your liked songs, playlists, history, and downloads only on your device — no account, and no data sent to us.',
    privacyTitle: 'Privacy',
    privacyText: 'All WaveList Web data lives in your browser. Search, lyrics, and songs are fetched from third-party services when you ask for them; your history and taste never leave this device.',
    disclaimerTitle: 'Please note',
    disclaimerText: 'WaveList is not an official YouTube or YouTube Music app. The catalog, lyrics, and song availability come from third-party services and may change at any time. Please use it for personal listening.',
    helpIosTitle: 'Install on iPhone/iPad',
    helpIosText: 'Open WaveList in Safari, tap the Share button, then choose “Add to Home Screen”. Once installed, WaveList opens full-screen and music keeps playing with the screen off.',
    helpBackgroundTitle: 'Music in the background',
    helpBackgroundText: 'Once a song is playing you can lock your screen or switch apps — the next song continues on its own. Control playback from your lock screen or control center. If music stops midway, open WaveList once and tap Play.',
    helpOfflineTitle: 'Offline listening',
    helpOfflineText: 'Download a song from its ⋯ menu, then play it without a connection from the Downloads tab. Web downloads are limited to {limit}.',
    helpMixTitle: 'Daily Mix',
    helpMixText: 'Your Mix is made from songs you like and play often, refreshed every day. Tap “Refresh” if you want a new selection today.',
    helpBackupTitle: 'Moving devices',
    helpBackupText: 'Export a backup in Settings, then import that file on another device or in the WaveList Android app. Your playlists and history merge without duplicates.',
    version: 'WaveList Web',
    queueEmpty: 'The queue is empty. Related songs will appear here.',
    addedLiked: 'Added to Liked songs', removedLiked: 'Removed from Liked songs',
    choosePlaylist: 'Choose a playlist', createFirst: 'Create a playlist first.',
    nameRequired: 'Please fill in a name first.',
    offlineNote: 'You are offline. Downloaded songs still play.',
  },
  zh: {
    tabHome: '首页', tabSearch: '搜索', tabPlaylist: '歌单', tabDownloads: '下载',
    searchPlaceholder: '搜索歌曲或歌手…', searchResults: '搜索结果',
    searchEmpty: '没有找到与你的搜索相符的结果，换个词试试。',
    searchHint: '输入歌名或歌手名，然后点搜索。',
    searchFailed: '搜索失败，请检查你的网络后重试。',
    settings: '设置', close: '关闭', back: '返回',
    cancel: '取消', save: '保存', delete: '删除', create: '创建', ok: '好的',
    install: '安装应用',
    iosBannerTitle: '把 WaveList 放到你的主屏幕',
    iosBannerText: '在 Safari 中点“分享”按钮，然后选择“添加到主屏幕”。WaveList 会像应用一样全屏打开，音乐也会在后台继续播放。',
    iosBannerDismiss: '以后再说',
    greetMorning: '早上好', greetNoon: '中午好', greetAfternoon: '下午好', greetNight: '晚上好',
    greetSub: '今天想听什么？',
    mixTitle: '你的每日 Mix', mixRefresh: '重新生成', mixPlay: '播放 Mix',
    mixLoading: '正在为你准备 Mix…',
    mixCold: '先喜欢或播放几首歌——你的每日 Mix 会根据你的喜好生成。',
    mixColdBtn: '找你的第一首歌',
    mixFailed: 'Mix 还没能生成，请检查你的网络后重试。',
    reasonLiked: '因为你喜欢 {artist}', reasonLikedSong: '因为你喜欢这首歌',
    reasonFrequent: '因为你常听 {artist}', reasonFrequentSong: '因为你常听这首歌',
    reasonListened: '因为你听过 {artist}', reasonListenedSong: '因为你听过这首歌',
    reasonPopular: '为你挑选的热门歌曲', reasonForYou: '为你挑选',
    continueListening: '继续听', mostPlayed: '你常听的歌',
    becauseYouLike: '因为你喜欢 {artist}', likedSongs: '喜欢的歌',
    yourPlaylists: '你的歌单', downloadsSummary: '你的下载',
    downloadsSummaryText: '此设备上已保存 {count} 首歌 · {size}',
    downloadsEmptyHome: '你还没有下载可离线听的歌。',
    seeAll: '查看全部', songsCount: '{count} 首歌', playsCount: '播放了 {count} 次',
    nowPlaying: '正在播放', queue: '接下来', lyrics: '歌词',
    play: '播放', pause: '暂停', next: '下一首', previous: '上一首',
    shuffle: '随机', repeat: '循环', like: '喜欢', unlike: '取消喜欢',
    openPlayer: '打开播放器', seekLabel: '歌曲进度',
    playFailed: '这首歌暂时无法播放，换一首或检查你的网络。',
    noLyrics: '这首歌没有歌词。', loading: '加载中…',
    backToLine: '回到当前行',
    lyricsTranslate: '翻译', lyricsRomanize: '罗马音',
    lyricsOffset: '歌词对齐', lyricsOffsetReset: '重置',
    lyricsRefetch: '重新找歌词', lyricsUnsynced: '这份歌词与歌曲不同步。',
    menuPlayNext: '下一首播放', menuAddQueue: '加入播放队列',
    menuAddPlaylist: '加入歌单', menuDownload: '下载离线听',
    menuDownloaded: '已下载', menuHideSong: '隐藏这首歌',
    menuHideArtist: '隐藏这位歌手', menuRemoveFromPlaylist: '从歌单中移除',
    addedToQueue: '已加入播放队列', playNextSet: '将作为下一首播放',
    addedToPlaylist: '已加入 {name}', alreadyInPlaylist: '已在 {name} 中',
    songHidden: '歌曲已隐藏，你可以在设置中重新显示。',
    artistHidden: '{artist} 已隐藏，你可以在设置中重新显示。',
    removedFromPlaylist: '已从歌单中移除',
    newPlaylist: '新建歌单', playlistNameLabel: '歌单名称',
    playlistNamePlaceholder: '例如：旅途歌单', renamePlaylist: '重命名',
    deletePlaylist: '删除歌单', deletePlaylistAsk: '删除歌单“{name}”？里面的歌曲不会从你的设备上删除。',
    playlistDeleted: '歌单已删除', playlistCreated: '歌单“{name}”已创建',
    playlistRenamed: '歌单名称已修改',
    emptyPlaylists: '还没有歌单，创建你的第一个吧。',
    emptyPlaylistSongs: '这个歌单是空的，从任意歌曲列表的 ⋯ 菜单添加歌曲。',
    playAll: '全部播放', shufflePlay: '随机播放',
    importLink: '从链接导入', importLinkTitle: '从链接导入歌单',
    importLinkHint: '粘贴 Spotify 或 YouTube Music 的歌单链接，WaveList 会为你取回歌曲列表。',
    importLinkPlaceholder: '把链接粘贴到这里…', importBtn: '导入',
    importing: '正在获取歌曲列表…',
    importDone: '歌单“{name}”已导入：{count} 首歌。',
    importTruncated: '这份列表可能不完整——有些歌曲可能没有带过来。',
    importFailed: '这个链接暂时无法导入，请检查链接后重试。',
    backupExport: '导出备份', backupImport: '导入备份',
    backupHint: '备份包含你的歌单、喜欢的歌、播放记录和设置。这个文件也能在 WaveList 安卓应用中打开。',
    backupExported: '你的备份已准备好下载。',
    backupImported: '备份已合并：新增 {playlists} 个歌单，添加 {songs} 首歌。',
    backupFailed: '这个文件不是 WaveList 备份，或者已经损坏。',
    downloadsTitle: '离线下载',
    downloadsQuota: '已用 {used} / {limit}',
    downloadsLimitNote: '网页版下载上限为 {limit}，以保护你的设备存储空间。',
    downloading: '下载中…', downloaded: '已下载，可离线听',
    downloadFailed: '下载失败，请检查你的网络后重试。',
    downloadFull: '下载空间已满，先删除其他歌曲再重试。',
    deleteDownload: '删除下载', deleteAllDownloads: '删除全部下载',
    deleteAllAsk: '删除此设备上所有已下载的歌曲？',
    downloadsDeleted: '全部下载已删除', downloadDeleted: '下载已删除',
    noDownloads: '还没有下载。点歌曲的 ⋯ 菜单，然后选择“下载离线听”。',
    iosEvictionNote: '需要知道的是：在 iPhone/iPad 上，如果设备存储空间不足或长时间不打开，Safari 可能会自行删除这些下载。想要长久保存的下载，请使用 WaveList 应用。',
    getApp: '获取 WaveList 应用',
    getAppText: '在应用中，你的下载会长久保存，音乐能在后台无限制地继续播放，还有完整的功能。',
    android: 'Android', oldPhone: '旧手机（32 位）',
    iosInstallNote: '在 iPhone/iPad 上：点“分享”→“添加到主屏幕”即可安装 WaveList。',
    setLanguage: '语言', setLanguageSystem: '跟随系统',
    setTheme: '主题', themeDark: '深色', themeLight: '浅色', themeSystem: '跟随系统',
    setQuality: '音质', qualityHigh: '高', qualitySaver: '省流量',
    qualityHighDesc: '音质最好，流量用量最大。',
    qualitySaverDesc: '流量约为一半，声音依然清晰。',
    qualityAacNote: '在 Safari/iPhone 上，WaveList 会自动使用你的设备支持的声音格式。',
    setSleep: '睡眠定时', sleepOff: '关闭', sleepMinutes: '{count} 分钟',
    sleepEndOfSong: '这首歌结束时',
    sleepSet: '音乐将在 {count} 分钟后停止。',
    sleepSetEnd: '音乐将在这首歌结束时停止。',
    sleepOffToast: '睡眠定时已关闭。',
    sleepRemaining: '将在 {time} 后停止',
    setHidden: '已隐藏的歌曲和歌手',
    hiddenEmpty: '你没有隐藏任何内容。',
    hiddenSongs: '已隐藏的歌曲', hiddenArtists: '已隐藏的歌手',
    unhide: '重新显示', unhidden: '已重新显示。',
    setBackup: '备份', setAbout: '关于', setHelp: '帮助',
    aboutTitle: '关于 WaveList',
    aboutText: 'WaveList 是 IlwanLabs 的个人音乐播放器。网页版只把你喜欢的歌、歌单、播放记录和下载保存在你的设备上——没有账号，也不会把数据发送给我们。',
    privacyTitle: '隐私',
    privacyText: 'WaveList 网页版的所有数据都保存在你的浏览器中。搜索、歌词和歌曲在你需要时从第三方服务获取；你的播放记录和喜好永远不会离开这台设备。',
    disclaimerTitle: '说明',
    disclaimerText: 'WaveList 不是 YouTube 或 YouTube Music 的官方应用。曲库、歌词和歌曲可用性来自第三方服务，可能随时变化。请仅用于个人聆听。',
    helpIosTitle: '在 iPhone/iPad 上安装',
    helpIosText: '在 Safari 中打开 WaveList，点“分享”按钮，然后选择“添加到主屏幕”。安装后，WaveList 会全屏打开，熄屏时音乐也会继续播放。',
    helpBackgroundTitle: '后台播放',
    helpBackgroundText: '歌曲开始播放后，你可以锁屏或切换应用——下一首会自动继续。你可以在锁屏或控制中心控制播放。如果音乐中途停下，打开一次 WaveList 并点播放即可。',
    helpOfflineTitle: '离线聆听',
    helpOfflineText: '从 ⋯ 菜单下载歌曲，然后在“下载”页无需网络即可播放。网页版下载上限为 {limit}。',
    helpMixTitle: '每日 Mix',
    helpMixText: '你的 Mix 根据你喜欢和常听的歌生成，每天更新。想换一份今天的选择，点“重新生成”。',
    helpBackupTitle: '更换设备',
    helpBackupText: '在设置中导出备份，然后在另一台设备或 WaveList 安卓应用中导入该文件。你的歌单和播放记录会无重复地合并。',
    version: 'WaveList 网页版',
    queueEmpty: '播放队列是空的，相关歌曲会出现在这里。',
    addedLiked: '已加入喜欢的歌', removedLiked: '已从喜欢的歌中移除',
    choosePlaylist: '选择歌单', createFirst: '请先创建一个歌单。',
    nameRequired: '请先填写名称。',
    offlineNote: '你现在离线，已下载的歌曲仍可播放。',
  },
};

/* ================= penyimpanan & pengaturan ================= */
const store = {
  get(k, d) { try { const v = JSON.parse(localStorage.getItem('wave-' + k)); return v == null ? d : v; } catch { return d; } },
  set(k, v) { try { localStorage.setItem('wave-' + k, JSON.stringify(v)); } catch {} },
};
const settings = Object.assign(
  { lang: 'system', theme: 'system', quality: 'high', lyricsTranslate: false, lyricsRomanize: false },
  store.get('settings', {})
);
function saveSettings() { store.set('settings', settings); }

function systemLang() {
  const l = (navigator.language || 'id').toLowerCase();
  if (l.startsWith('zh')) return 'zh';
  if (l.startsWith('id') || l.startsWith('ms')) return 'id';
  return 'en';
}
let lang = ['id', 'en', 'zh'].includes(settings.lang) ? settings.lang : systemLang();
function t(key, vars) {
  let s = (STR[lang] && STR[lang][key]) || STR.id[key] || key;
  if (vars) for (const k of Object.keys(vars)) s = s.split('{' + k + '}').join(String(vars[k]));
  return s;
}
const LANG_NAMES = { id: 'Bahasa Indonesia', en: 'English', zh: '中文' };
const TRANSLATE_TARGET = { id: 'id', en: 'en', zh: 'zh-CN' };

function applyTheme() {
  const dark = settings.theme === 'dark' ||
    (settings.theme === 'system' && matchMedia('(prefers-color-scheme: dark)').matches);
  document.documentElement.dataset.theme = dark ? 'dark' : 'light';
  const meta = document.querySelector('meta[name=theme-color]');
  if (meta) meta.content = dark ? '#0c1210' : '#f4f8f4';
}
matchMedia('(prefers-color-scheme: dark)').addEventListener?.('change', () => {
  if (settings.theme === 'system') applyTheme();
});

/* Format audio: Safari/iOS tidak bisa Opus/WebM -> AAC. */
const audio = $('audio');
const AUDIO_FMT = (() => {
  try { return audio.canPlayType('audio/webm; codecs="opus"') ? 'opus' : 'aac'; }
  catch { return 'aac'; }
})();

/* ================= ikon (SVG path, gaya Material) ================= */
const ICON = {
  home: 'M12 3l9 8h-3v9a1 1 0 0 1-1 1h-4v-6h-2v6H7a1 1 0 0 1-1-1v-9H3z',
  search: 'M10.5 3a7.5 7.5 0 1 0 4.6 13.3l4.7 4.7 1.4-1.4-4.7-4.7A7.5 7.5 0 0 0 10.5 3Zm0 2a5.5 5.5 0 1 1 0 11 5.5 5.5 0 0 1 0-11Z',
  playlist: 'M4 6h13v2H4zm0 5h13v2H4zm0 5h8v2H4zm13-1v8.5a3 3 0 1 1-2-2.83V13h6v2h-4z',
  download: 'M12 3v10.6l3.6-3.6L17 11.4l-5 5-5-5 1.4-1.4L12 13.6V3zM5 19h14v2H5z',
  play: 'M8 5v14l11-7z', pause: 'M7 5h4v14H7zm6 0h4v14h-4z',
  next: 'M6 6l8.5 6L6 18zm9.5 0H18v12h-2.5z',
  prev: 'M18 6l-8.5 6L18 18zM6 6h2.5v12H6z',
  shuffle: 'M10.6 9.2 6.4 5H3v2h2.6l3.6 3.7zm7.2 9.8h-2.6l-2-2.1 1.4-1.4 1.4 1.5H21v-2h-2.6l-1.2-1.2-1.4 1.4zM21 5h-2.6l-4.2 4.2-1.4-1.4L16.2 4H21zm-2.6 6.6 1.4-1.4L21 11.4V13zM8.8 14.9 5.6 18H3v2h3.4l3.8-3.7z',
  repeat: 'M17 2l4 4-4 4V7H8a3 3 0 0 0-3 3v1H3v-1a5 5 0 0 1 5-5h9zm-10 20-4-4 4-4v3h9a3 3 0 0 0 3-3v-1h2v1a5 5 0 0 1-5 5H7z',
  heart: 'M12 21s-8-5.3-8-11a4.6 4.6 0 0 1 8-3.1A4.6 4.6 0 0 1 20 10c0 5.7-8 11-8 11z',
  heartLine: 'M12 21s-8-5.3-8-11a4.6 4.6 0 0 1 8-3.1A4.6 4.6 0 0 1 20 10c0 5.7-8 11-8 11zm0-2.2c1.7-1.3 6-4.9 6-8.8a2.7 2.7 0 0 0-4.7-1.8L12 9.5l-1.3-1.3A2.7 2.7 0 0 0 6 10c0 3.9 4.3 7.5 6 8.8z',
  chevron: 'M12 15.5 4.5 8 6 6.5l6 6 6-6L19.5 8z',
  plus: 'M11 5h2v6h6v2h-6v6h-2v-6H5v-2h6z',
  music: 'M12 3v10.6A4 4 0 1 0 14 17V7h6V3z',
  gear: 'M19.4 13a7.5 7.5 0 0 0 0-2l2-1.6-2-3.4-2.4 1a7.6 7.6 0 0 0-1.7-1L14.9 3h-4l-.4 2.6a7.6 7.6 0 0 0-1.7 1l-2.4-1-2 3.4L6.4 11a7.5 7.5 0 0 0 0 2l-2 1.6 2 3.4 2.4-1a7.6 7.6 0 0 0 1.7 1l.4 2.6h4l.4-2.6a7.6 7.6 0 0 0 1.7-1l2.4 1 2-3.4zM12 15.5A3.5 3.5 0 1 1 12 8.5a3.5 3.5 0 0 1 0 7z',
  dots: 'M12 8a2 2 0 1 1 0-4 2 2 0 0 1 0 4zm0 6a2 2 0 1 1 0-4 2 2 0 0 1 0 4zm0 6a2 2 0 1 1 0-4 2 2 0 0 1 0 4z',
  close: 'M19 6.4 17.6 5 12 10.6 6.4 5 5 6.4 10.6 12 5 17.6 6.4 19 12 13.4 17.6 19 19 17.6 13.4 12z',
  back: 'M20 11H7.8l5.6-5.6L12 4l-8 8 8 8 1.4-1.4L7.8 13H20z',
  trash: 'M6 19a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2V7H6zM19 4h-3.5l-1-1h-5l-1 1H5v2h14z',
  edit: 'M3 17.2V21h3.8L17.9 9.9l-3.8-3.8zM20.7 7a1 1 0 0 0 0-1.4l-2.3-2.3a1 1 0 0 0-1.4 0l-1.8 1.8 3.8 3.8z',
  refresh: 'M17.7 6.3A8 8 0 1 0 20 12h-2a6 6 0 1 1-1.8-4.2L13 11h7V4z',
  queue: 'M4 10h11v2H4zm0-4h11v2H4zm0 8h7v2H4zm13-1v8.5a3 3 0 1 1-2-2.83V11h6v2h-4z',
  check: 'M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4z',
  share: 'M12 3l4.5 4.5-1.4 1.4L13 6.8V16h-2V6.8L8.9 8.9 7.5 7.5zM5 13h2v6h10v-6h2v6a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2z',
  eyeOff: 'M12 7a5 5 0 0 1 5 5c0 .6-.1 1.2-.3 1.7l-6.4-6.4c.5-.2 1.1-.3 1.7-.3zm0-2C6 5 1.7 12 1.7 12S6 19 12 19c1.8 0 3.4-.6 4.8-1.5l2.3 2.3L20.5 18 6 3.5 4.6 4.9l2.2 2.2C4 9.2 1.7 12 1.7 12S6 19 12 19c.6 0 1.2-.1 1.8-.2l-1.6-1.6c-.1 0-.1 0-.2 0a5 5 0 0 1-4.9-6.2L5.5 9.4A9.4 9.4 0 0 0 3.9 12c1.3 2 4.4 5 8.1 5zm10.3 7s-1-1.6-2.7-3.2l-1.5 1.5A9.4 9.4 0 0 1 20.1 12c-.4.6-1 1.4-1.8 2.2l1.4 1.4c1.6-1.8 2.6-3.6 2.6-3.6z',
  moon: 'M12 3a9 9 0 1 0 9 9c0-.5 0-.9-.1-1.4A7 7 0 0 1 13.4 3.1C12.9 3 12.5 3 12 3z',
  link: 'M10.6 13.4a4 4 0 0 0 5.7 0l3-3a4 4 0 1 0-5.7-5.7l-1.5 1.5 1.4 1.4 1.5-1.5a2 2 0 1 1 2.9 2.9l-3 3a2 2 0 0 1-2.9 0zM13.4 10.6a4 4 0 0 0-5.7 0l-3 3a4 4 0 1 0 5.7 5.7l1.5-1.5-1.4-1.4-1.5 1.5a2 2 0 1 1-2.9-2.9l3-3a2 2 0 0 1 2.9 0z',
};
const svg = (name) => `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${ICON[name]}"/></svg>`;

/* ================= toast & modal generik ================= */
function toast(msg) {
  const root = $('toastRoot');
  const el = document.createElement('div');
  el.className = 'toast'; el.textContent = msg;
  root.appendChild(el);
  requestAnimationFrame(() => el.classList.add('on'));
  setTimeout(() => { el.classList.remove('on'); setTimeout(() => el.remove(), 350); }, 3400);
  while (root.children.length > 3) root.firstChild.remove();
}
/* Modal dalam aplikasi (pengganti prompt/confirm/alert).
   opts: {title, bodyHTML|bodyNode, input:{label,placeholder,value,type},
          actions:[{label,kind:'primary'|'danger'|'ghost',value}], }
   Mengembalikan Promise<{value, input}>; value null bila ditutup. */
function openModal(opts) {
  return new Promise((resolve) => {
    const root = $('modalRoot');
    const back = document.createElement('div'); back.className = 'modal-back';
    const card = document.createElement('div'); card.className = 'modal-card';
    card.setAttribute('role', 'dialog'); card.setAttribute('aria-modal', 'true');
    let inputEl = null;
    const head = document.createElement('div'); head.className = 'modal-head';
    head.innerHTML = `<h3>${esc(opts.title || '')}</h3>`;
    const x = document.createElement('button'); x.className = 'iconbtn small';
    x.innerHTML = svg('close'); x.setAttribute('aria-label', t('close'));
    head.appendChild(x); card.appendChild(head);
    if (opts.bodyNode) card.appendChild(opts.bodyNode);
    else if (opts.bodyHTML) {
      const b = document.createElement('div'); b.className = 'modal-body';
      b.innerHTML = opts.bodyHTML; card.appendChild(b);
    }
    if (opts.input) {
      const wrap = document.createElement('label'); wrap.className = 'modal-input';
      if (opts.input.label) wrap.innerHTML = `<span>${esc(opts.input.label)}</span>`;
      inputEl = document.createElement('input');
      inputEl.type = opts.input.type || 'text';
      inputEl.placeholder = opts.input.placeholder || '';
      inputEl.value = opts.input.value || '';
      inputEl.autocomplete = 'off';
      wrap.appendChild(inputEl); card.appendChild(wrap);
    }
    const row = document.createElement('div'); row.className = 'modal-actions';
    let done = false;
    const close = (value) => {
      if (done) return; done = true;
      back.classList.remove('on');
      setTimeout(() => back.remove(), 280);
      resolve({ value, input: inputEl ? inputEl.value : null });
    };
    (opts.actions || [{ label: t('ok'), kind: 'primary', value: 'ok' }]).forEach((a) => {
      const b = document.createElement('button');
      b.className = 'chip' + (a.kind === 'danger' ? ' danger' : a.kind === 'ghost' ? ' ghost' : '');
      b.textContent = a.label;
      b.onclick = () => close(a.value);
      row.appendChild(b);
    });
    card.appendChild(row);
    back.appendChild(card); root.appendChild(back);
    requestAnimationFrame(() => back.classList.add('on'));
    x.onclick = () => close(null);
    back.addEventListener('pointerdown', (e) => { if (e.target === back) close(null); });
    if (inputEl) {
      setTimeout(() => { inputEl.focus(); inputEl.select(); }, 80);
      inputEl.addEventListener('keydown', (e) => {
        if (e.key === 'Enter') {
          const primary = (opts.actions || []).find((a) => a.kind === 'primary') || (opts.actions || [])[0];
          close(primary ? primary.value : 'ok');
        }
      });
    }
  });
}
async function confirmModal(title, bodyHTML, confirmLabel, danger) {
  const r = await openModal({
    title, bodyHTML,
    actions: [
      { label: t('cancel'), kind: 'ghost', value: 'cancel' },
      { label: confirmLabel, kind: danger ? 'danger' : 'primary', value: 'yes' },
    ],
  });
  return r.value === 'yes';
}

/* ================= API ================= */
async function api(path, opts) {
  const r = await fetch(path, opts);
  let j = null;
  try { j = await r.json(); } catch {}
  if (!r.ok) throw new Error((j && j.error) || ('HTTP ' + r.status));
  return j || {};
}
const apiPost = (path, body) => api(path, {
  method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
});

/* ================= data pengguna ================= */
const cleanSong = (s) => s && s.videoId ? {
  videoId: String(s.videoId), title: String(s.title || ''), artist: String(s.artist || ''),
  album: s.album || null, durationSeconds: Number(s.durationSeconds) || 0,
  thumbnailUrl: s.thumbnailUrl || null,
  // Kunci judul dari core (hasil cari/related); lagu lama/playlist
  // mungkin belum punya — dedup judul hanya memakai kunci yang ada.
  ...(typeof s.titleKey === 'string' && s.titleKey ? { titleKey: s.titleKey } : {}),
} : null;
const getLiked = () => store.get('liked', []).map(cleanSong).filter(Boolean);
const setLiked = (v) => store.set('liked', v.slice(0, 500));
const isLiked = (id) => getLiked().some((s) => s.videoId === id);
function getPlaylists() {
  return store.get('playlists', []).filter((p) => p && p.name).map((p) => ({
    id: p.id || ('pl-' + Math.random().toString(36).slice(2, 10)),
    name: String(p.name), songs: (p.songs || []).map(cleanSong).filter(Boolean),
  }));
}
const setPlaylists = (v) => store.set('playlists', v);

/* Riwayat: format baru [{song,lastPlayedAt,playCount,plays}];
   format lama (array lagu) dimigrasi sekali. */
function getHistory() {
  const raw = store.get('history', []);
  if (!Array.isArray(raw)) return [];
  let migrated = false;
  const out = [];
  raw.forEach((e, i) => {
    if (e && e.song && e.song.videoId) {
      const song = cleanSong(e.song); if (!song) return;
      out.push({
        song,
        lastPlayedAt: Number(e.lastPlayedAt) || 0,
        playCount: Math.max(1, Number(e.playCount) || 1),
        plays: Array.isArray(e.plays) ? e.plays.filter((x) => x > 0).slice(0, 60) : [],
      });
    } else if (e && e.videoId) {
      const song = cleanSong(e); if (!song) return;
      migrated = true;
      out.push({ song, lastPlayedAt: Date.now() - i * 60000, playCount: 1, plays: [] });
    }
  });
  const seen = new Set();
  const dedup = out.filter((e) => !seen.has(e.song.videoId) && seen.add(e.song.videoId));
  dedup.sort((a, b) => b.lastPlayedAt - a.lastPlayedAt);
  if (migrated) store.set('history', dedup.slice(0, 200));
  return dedup;
}
function recordPlay(song) {
  const hist = getHistory();
  const now = Date.now();
  const found = hist.find((e) => e.song.videoId === song.videoId);
  if (found) {
    found.song = song; found.lastPlayedAt = now; found.playCount += 1;
    found.plays = [now, ...found.plays].slice(0, 60);
  } else {
    hist.unshift({ song, lastPlayedAt: now, playCount: 1, plays: [now] });
  }
  hist.sort((a, b) => b.lastPlayedAt - a.lastPlayedAt);
  store.set('history', hist.slice(0, 200));
}

/* Tersembunyi */
const getHidden = () => {
  const h = store.get('hidden', {});
  return {
    songs: Array.isArray(h.songs) ? h.songs.filter((s) => s && s.videoId) : [],
    artists: Array.isArray(h.artists) ? h.artists.filter((a) => typeof a === 'string' && a) : [],
  };
};
const setHidden = (h) => store.set('hidden', h);
const normArtist = (a) => String(a || '').trim().toLowerCase();
function filterHidden(songs) {
  const h = getHidden();
  if (!h.songs.length && !h.artists.length) return songs;
  const ids = new Set(h.songs.map((s) => s.videoId));
  const artists = new Set(h.artists.map(normArtist));
  return songs.filter((s) => !ids.has(s.videoId) && !artists.has(normArtist(s.artist)));
}

/* Sampul HD: googleusercontent -> =w800-h800, i.ytimg -> maxresdefault. */
function hdArt(url, size) {
  if (!url) return url;
  const n = size || 800;
  if (/googleusercontent\.com/.test(url)) {
    if (/=[whs]\d+/.test(url)) return url.replace(/=[^/?#]*$/, `=w${n}-h${n}`);
    return url + `=w${n}-h${n}`;
  }
  if (/i\.ytimg\.com\/vi\//.test(url)) {
    return url.replace(/\/(default|mqdefault|hqdefault|sddefault|maxresdefault)\.jpg/, '/maxresdefault.jpg');
  }
  return url;
}
const fmtBytes = (n) => {
  if (!n) return '0 MB';
  if (n < 1048576) return Math.max(1, Math.round(n / 1024)) + ' KB';
  if (n < 1073741824) return (n / 1048576).toFixed(1).replace(/\.0$/, '') + ' MB';
  return (n / 1073741824).toFixed(2) + ' GB';
};
const localDateKey = (d) => {
  const x = d || new Date();
  return x.getFullYear() + '-' + String(x.getMonth() + 1).padStart(2, '0') + '-' + String(x.getDate()).padStart(2, '0');
};

/* ================= unduhan offline (Cache Storage) ================= */
const AUDIO_CACHE = 'wavelist-audio-v1';
const DOWNLOAD_LIMIT = 200 * 1048576; // 200 MB
const downloadKey = (id) => '/offline/' + encodeURIComponent(id);
const getDownloadsMeta = () => store.get('downloads', {}); // id -> {song,size,at,fmt}
const setDownloadsMeta = (m) => store.set('downloads', m);
const downloadsTotal = () => Object.values(getDownloadsMeta()).reduce((a, d) => a + (d.size || 0), 0);
const isDownloaded = (id) => !!getDownloadsMeta()[id];
async function cachedAudioUrl(id) {
  if (!('caches' in window) || !isDownloaded(id)) return null;
  try {
    const cache = await caches.open(AUDIO_CACHE);
    const res = await cache.match(downloadKey(id));
    if (!res) return null;
    const blob = await res.blob();
    return URL.createObjectURL(blob);
  } catch { return null; }
}

/* ================= pemutaran ================= */
let queue = [], index = -1, shuffle = false, repeat = 0; // repeat: 0 mati, 1 semua, 2 satu
let currentBlobUrl = null, playSeq = 0;
const tokenCache = new Map(); // videoId -> {url, at}
const TOKEN_TTL = 25 * 60 * 1000;

async function fetchStreamUrl(song) {
  const hit = tokenCache.get(song.videoId);
  if (hit && Date.now() - hit.at < TOKEN_TTL) return hit.url;
  const j = await api(`/api/play-token?id=${encodeURIComponent(song.videoId)}&q=${settings.quality}&fmt=${AUDIO_FMT}`);
  const url = j.stream
    ? j.stream + (j.stream.includes('?') ? '&' : '?') + 't=' + encodeURIComponent(j.token || '')
    : `/stream/${song.videoId}?t=${encodeURIComponent(j.token || '')}`;
  tokenCache.set(song.videoId, { url, at: Date.now() });
  return url;
}
/* Prefetch token lagu berikutnya supaya pergantian lagu di latar
   (layar mati) tidak menunggu jaringan. */
function nextIndexPreview() {
  if (repeat === 2 || shuffle || !queue.length) return -1;
  if (index + 1 < queue.length) return index + 1;
  if (repeat === 1) return 0;
  return -1;
}
function prefetchNext() {
  const ni = nextIndexPreview();
  if (ni < 0 || ni === index) return;
  const s = queue[ni];
  if (!s || isDownloaded(s.videoId)) return;
  const hit = tokenCache.get(s.videoId);
  if (hit && Date.now() - hit.at < TOKEN_TTL) return;
  fetchStreamUrl(s).catch(() => {});
}

async function playSong(song, list, opts) {
  song = cleanSong(song); if (!song) return;
  queue = (list && list.length ? list : [song]).map(cleanSong).filter(Boolean);
  index = Math.max(0, queue.findIndex((s) => s.videoId === song.videoId));
  if (index < 0) { queue = [song]; index = 0; }
  // Konteks pencarian saja: sisa antrean sesudah lagu terpilih
  // dibuang yang berkunci judul sama dengan terpilih (titleKey
  // dari core) dan duplikat kunci judul sesamanya. Playlist
  // buatan pengguna tidak diubah isinya.
  if (opts && opts.searchContext) {
    const seenKeys = new Set();
    const selectedKey = queue[index].titleKey;
    if (selectedKey) seenKeys.add(selectedKey);
    queue = queue.filter((s, i) => {
      if (i <= index) return true;
      if (!s.titleKey) return true;
      if (seenKeys.has(s.titleKey)) return false;
      seenKeys.add(s.titleKey);
      return true;
    });
  }
  openPlayer();
  await startCurrent(true);
  loadRelated(song); loadLyrics(song, false);
}

async function startCurrent(autoplay) {
  const s = queue[index]; if (!s) return;
  const seq = ++playSeq;
  $('mini').hidden = false;
  $('title').textContent = s.title; $('artist').textContent = s.artist;
  $('miniTitle').textContent = s.title; $('miniArtist').textContent = s.artist;
  $('lyricsTitle').textContent = s.title;
  const art = hdArt(s.thumbnailUrl, 800);
  $('art').src = art || ''; $('miniArt').src = s.thumbnailUrl || '';
  $('art').onerror = () => { if ($('art').src !== s.thumbnailUrl) $('art').src = s.thumbnailUrl || ''; };
  document.title = `${s.title} — WaveList`;
  try { history.replaceState(null, '', '/play/' + s.videoId); } catch {}
  recordPlay(s);
  updateLike(); renderQueue(); paintDynamic(s); resetProgress(); updateMediaSession(s);
  if (currentBlobUrl) { URL.revokeObjectURL(currentBlobUrl); currentBlobUrl = null; }
  /* Unduhan lokal didahulukan (blob URL, tanpa jaringan). Selain itu
     token prefetched dipasang sinkron sebisa mungkin supaya pergantian
     lagu di latar tidak menunggu jaringan. */
  let src = null;
  if (isDownloaded(s.videoId)) {
    const blobUrl = await cachedAudioUrl(s.videoId);
    if (seq !== playSeq) { if (blobUrl) URL.revokeObjectURL(blobUrl); return; }
    if (blobUrl) { currentBlobUrl = blobUrl; src = blobUrl; }
  }
  if (!src) {
    const cached = tokenCache.get(s.videoId);
    if (cached && Date.now() - cached.at < TOKEN_TTL) src = cached.url;
  }
  if (!src) {
    try { src = await fetchStreamUrl(s); }
    catch { if (seq === playSeq) toast(t('playFailed')); return; }
    if (seq !== playSeq) return;
  }
  audio.src = src;
  audio.volume = sleepFadeVolume();
  if (autoplay) audio.play().catch(() => {});
  syncPlayIcons();
  prefetchNext();
}

function next(auto) {
  if (sleepEndOfSong && auto) { stopForSleep(); return; }
  if (repeat === 2 && auto) { audio.currentTime = 0; audio.play().catch(() => {}); return; }
  if (!queue.length) return;
  if (shuffle && queue.length > 1) {
    let n; do { n = Math.floor(Math.random() * queue.length); } while (n === index);
    index = n;
  } else if (index + 1 < queue.length) index++;
  else if (repeat === 1) index = 0;
  else return;
  startCurrent(true); loadLyrics(queue[index], false);
}
function prev() {
  if (audio.currentTime > 4) { audio.currentTime = 0; return; }
  if (index > 0) { index--; startCurrent(true); loadLyrics(queue[index], false); }
}
const togglePlay = () => { audio.paused ? audio.play().catch(() => {}) : audio.pause(); };

async function loadRelated(seed) {
  try {
    const { songs } = await api('/api/related?id=' + encodeURIComponent(seed.videoId)
      + '&title=' + encodeURIComponent(seed.title || ''));
    const seen = new Set(queue.map((s) => s.videoId));
    // Judul yang sudah ada di antrean (kunci dari core) tidak
    // diulang ekor radio, beda penyanyi sekalipun.
    const seenKeys = new Set(queue.map((s) => s.titleKey).filter(Boolean));
    const fresh = filterHidden((songs || []).map(cleanSong).filter(Boolean))
      .filter((s) => !seen.has(s.videoId)
        && !(s.titleKey && seenKeys.has(s.titleKey)));
    if (fresh.length) { queue = queue.concat(fresh); renderQueue(); prefetchNext(); }
  } catch {}
}

/* MediaSession: sampul HD, status, posisi, semua handler. */
function updateMediaSession(s) {
  if (!('mediaSession' in navigator)) return;
  try {
    const art = hdArt(s.thumbnailUrl, 800);
    navigator.mediaSession.metadata = new MediaMetadata({
      title: s.title, artist: s.artist, album: s.album || 'WaveList',
      artwork: art ? [
        { src: art, sizes: '800x800', type: 'image/jpeg' },
        { src: s.thumbnailUrl, sizes: '512x512', type: 'image/jpeg' },
      ] : [],
    });
  } catch {}
}
function setupMediaSessionHandlers() {
  if (!('mediaSession' in navigator)) return;
  const ms = navigator.mediaSession;
  const set = (action, fn) => { try { ms.setActionHandler(action, fn); } catch {} };
  set('play', () => audio.play().catch(() => {}));
  set('pause', () => audio.pause());
  set('nexttrack', () => next(false));
  set('previoustrack', prev);
  set('seekto', (d) => {
    if (d.seekTime == null) return;
    if (d.fastSeek && 'fastSeek' in audio) audio.fastSeek(d.seekTime);
    else audio.currentTime = d.seekTime;
    paintPositionState();
  });
  set('seekbackward', (d) => { audio.currentTime = Math.max(0, audio.currentTime - (d.seekOffset || 10)); paintPositionState(); });
  set('seekforward', (d) => {
    const dur = audio.duration || 0;
    audio.currentTime = dur ? Math.min(dur, audio.currentTime + (d.seekOffset || 10)) : audio.currentTime + (d.seekOffset || 10);
    paintPositionState();
  });
  set('stop', () => audio.pause());
}
let lastPositionPaint = 0;
function paintPositionState(force) {
  if (!('mediaSession' in navigator) || !navigator.mediaSession.setPositionState) return;
  const now = Date.now();
  if (!force && now - lastPositionPaint < 1000) return;
  lastPositionPaint = now;
  try {
    navigator.mediaSession.playbackState = audio.paused ? 'paused' : 'playing';
    if (audio.duration && isFinite(audio.duration)) {
      navigator.mediaSession.setPositionState({
        duration: audio.duration,
        playbackRate: audio.playbackRate || 1,
        position: clamp(audio.currentTime || 0, 0, audio.duration),
      });
    }
  } catch {}
}

/* Warna dinamis player dari sampul. */
function paintDynamic(s) {
  const fallback = () => {
    let h = 0; for (const c of s.videoId) h = (h * 31 + c.charCodeAt(0)) % 360;
    document.documentElement.style.setProperty('--dyn', `hsl(${h} 45% 20%)`);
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
      r = Math.round(r / n * .5); g = Math.round(g / n * .5); b = Math.round(b / n * .5);
      document.documentElement.style.setProperty('--dyn', `rgb(${r},${g},${b})`);
    } catch { fallback(); }
  };
  img.onerror = fallback;
  img.src = s.thumbnailUrl;
}

/* ================= timer tidur ================= */
let sleepTimerId = null, sleepDeadline = 0, sleepEndOfSong = false, sleepFadeId = null;
function sleepFadeVolume() { return 1; }
function clearSleep() {
  if (sleepTimerId) clearTimeout(sleepTimerId);
  if (sleepFadeId) clearInterval(sleepFadeId);
  sleepTimerId = null; sleepFadeId = null; sleepDeadline = 0; sleepEndOfSong = false;
  audio.volume = 1;
}
function stopForSleep() {
  clearSleep();
  audio.pause();
  audio.volume = 1;
}
function setSleepTimer(minutes) {
  clearSleep();
  if (!minutes) { toast(t('sleepOffToast')); return; }
  if (minutes === 'end') { sleepEndOfSong = true; toast(t('sleepSetEnd')); return; }
  sleepDeadline = Date.now() + minutes * 60000;
  toast(t('sleepSet', { count: minutes }));
  /* Fade volume 20 detik terakhir, lalu berhenti. */
  const fadeMs = Math.min(20000, minutes * 60000);
  sleepTimerId = setTimeout(() => {
    const started = Date.now();
    sleepFadeId = setInterval(() => {
      const left = fadeMs - (Date.now() - started);
      audio.volume = clamp(left / fadeMs, 0, 1);
      if (left <= 0) stopForSleep();
    }, 200);
  }, minutes * 60000 - fadeMs);
}
const sleepActive = () => sleepEndOfSong || sleepDeadline > Date.now();

/* ================= baris lagu & menu ⋯ ================= */
function syncPlayIcons() {
  const icon = audio.paused ? svg('play') : svg('pause');
  $('playBtn').innerHTML = icon; $('miniPlay').innerHTML = icon;
  $('playBtn').setAttribute('aria-label', audio.paused ? t('play') : t('pause'));
  $('miniPlay').setAttribute('aria-label', audio.paused ? t('play') : t('pause'));
  $('player').classList.toggle('playing', !audio.paused);
  const cur = queue[index];
  document.querySelectorAll('.song').forEach((el) => {
    el.classList.toggle('playing', !!cur && el.dataset.vid === cur.videoId && !audio.paused);
    el.classList.toggle('current', !!cur && el.dataset.vid === cur.videoId);
  });
  paintPositionState(true);
}
function songRow(song, opts) {
  opts = opts || {};
  const wrap = document.createElement('div');
  wrap.className = 'song'; wrap.dataset.vid = song.videoId;
  const main = document.createElement('button'); main.className = 'song-main';
  const sub = opts.sub || song.artist;
  main.innerHTML =
    `<img loading="lazy" decoding="async" src="${esc(song.thumbnailUrl || '')}" alt="">` +
    `<span class="meta"><span class="t">${esc(song.title)}</span>` +
    `<span class="a">${esc(sub)}</span>` +
    (opts.reason ? `<span class="reason">${esc(opts.reason)}</span>` : '') +
    `</span><span class="eq"><i></i><i></i><i></i></span>` +
    (isDownloaded(song.videoId) ? `<span class="dl-mark" title="${esc(t('menuDownloaded'))}">${svg('download')}</span>` : '') +
    `<span class="dur">${song.durationSeconds ? fmt(song.durationSeconds) : ''}</span>`;
  main.onclick = opts.onclick;
  const dots = document.createElement('button');
  dots.className = 'iconbtn small song-dots';
  dots.innerHTML = svg('dots');
  dots.setAttribute('aria-label', song.title);
  dots.onclick = (e) => { e.stopPropagation(); openSongMenu(song, opts); };
  wrap.appendChild(main); wrap.appendChild(dots);
  return wrap;
}
function songList(songs, onclickFor, optsFor) {
  const wrap = document.createElement('div'); wrap.className = 'grid2';
  songs.forEach((s, i) => {
    const o = (optsFor && optsFor(s, i)) || {};
    o.onclick = () => onclickFor(s, i);
    wrap.appendChild(songRow(s, o));
  });
  return wrap;
}
function skeletons(n) {
  const wrap = document.createElement('div'); wrap.className = 'grid2';
  wrap.innerHTML = Array.from({ length: n }, () =>
    '<div class="skel"><i class="s-art"></i><span class="s-lines"><i class="s-l1"></i><i class="s-l2"></i></span></div>').join('');
  return wrap;
}
function sectionTitle(text, actionLabel, actionFn) {
  const row = document.createElement('div'); row.className = 'section-head';
  row.innerHTML = `<h2>${esc(text)}</h2>`;
  if (actionLabel) {
    const b = document.createElement('button'); b.className = 'chip ghost small';
    b.textContent = actionLabel; b.onclick = actionFn; row.appendChild(b);
  }
  return row;
}

async function openSongMenu(song, opts) {
  opts = opts || {};
  const body = document.createElement('div'); body.className = 'menu-list';
  const item = (icon, label, fn, danger) => {
    const b = document.createElement('button');
    b.className = 'menu-item' + (danger ? ' danger' : '');
    b.innerHTML = svg(icon) + `<span>${esc(label)}</span>`;
    b.onclick = () => { closeMenu(); fn(); };
    body.appendChild(b); return b;
  };
  let closeMenu = () => {};
  item('next', t('menuPlayNext'), () => {
    if (!queue.length || index < 0) { playSong(song, [song]); return; }
    queue.splice(index + 1, 0, song); renderQueue(); prefetchNext(); toast(t('playNextSet'));
  });
  item('queue', t('menuAddQueue'), () => {
    if (!queue.length || index < 0) { playSong(song, [song]); return; }
    queue.push(song); renderQueue(); toast(t('addedToQueue'));
  });
  item('playlist', t('menuAddPlaylist'), () => addToPlaylistPicker(song));
  if (isDownloaded(song.videoId)) {
    item('check', t('menuDownloaded'), () => switchTab('downloads'));
  } else {
    item('download', t('menuDownload'), () => downloadSong(song));
  }
  if (opts.playlistId) {
    item('trash', t('menuRemoveFromPlaylist'), () => {
      const pls = getPlaylists();
      const p = pls.find((x) => x.id === opts.playlistId);
      if (p) { p.songs = p.songs.filter((x) => x.videoId !== song.videoId); setPlaylists(pls); }
      toast(t('removedFromPlaylist'));
      if (opts.onRemoved) opts.onRemoved();
    }, true);
  }
  item('eyeOff', t('menuHideSong'), () => {
    const h = getHidden();
    if (!h.songs.some((s) => s.videoId === song.videoId)) h.songs.unshift(cleanSong(song));
    setHidden(h); toast(t('songHidden')); refreshCurrentView();
  });
  item('eyeOff', t('menuHideArtist'), () => {
    const h = getHidden();
    if (song.artist && !h.artists.some((a) => normArtist(a) === normArtist(song.artist))) h.artists.unshift(song.artist);
    setHidden(h); toast(t('artistHidden', { artist: song.artist })); refreshCurrentView();
  });
  const head = document.createElement('div'); head.className = 'menu-song';
  head.innerHTML = `<img src="${esc(song.thumbnailUrl || '')}" alt=""><span class="meta"><span class="t">${esc(song.title)}</span><span class="a">${esc(song.artist)}</span></span>`;
  const wrap = document.createElement('div');
  wrap.appendChild(head); wrap.appendChild(body);
  const promise = openModal({ title: song.title, bodyNode: wrap, actions: [{ label: t('cancel'), kind: 'ghost', value: 'cancel' }] });
  /* openModal menutup lewat tombol; item menu menutup dengan klik latar tiruan. */
  closeMenu = () => {
    const back = document.querySelector('#modalRoot .modal-back:last-child');
    if (back) back.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
  };
  await promise;
}

async function addToPlaylistPicker(song) {
  const pls = getPlaylists();
  if (!pls.length) {
    const r = await openModal({
      title: t('menuAddPlaylist'), bodyHTML: `<p class="empty">${esc(t('createFirst'))}</p>`,
      actions: [
        { label: t('cancel'), kind: 'ghost', value: 'cancel' },
        { label: t('newPlaylist'), kind: 'primary', value: 'new' },
      ],
    });
    if (r.value === 'new') {
      const created = await createPlaylistDialog();
      if (created) addSongToPlaylist(created.id, song);
    }
    return;
  }
  const body = document.createElement('div'); body.className = 'menu-list';
  let chosen = null;
  pls.forEach((p) => {
    const b = document.createElement('button'); b.className = 'menu-item';
    const cover = p.songs[0] && p.songs[0].thumbnailUrl
      ? `<img class="menu-cover" src="${esc(p.songs[0].thumbnailUrl)}" alt="">` : svg('music');
    b.innerHTML = cover + `<span>${esc(p.name)}<small>${esc(t('songsCount', { count: p.songs.length }))}</small></span>`;
    b.onclick = () => {
      chosen = p;
      const back = document.querySelector('#modalRoot .modal-back:last-child');
      if (back) back.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
    };
    body.appendChild(b);
  });
  await openModal({ title: t('choosePlaylist'), bodyNode: body, actions: [{ label: t('cancel'), kind: 'ghost', value: 'cancel' }] });
  if (chosen) addSongToPlaylist(chosen.id, song);
}
function addSongToPlaylist(playlistId, song) {
  const pls = getPlaylists();
  const p = pls.find((x) => x.id === playlistId);
  if (!p) return;
  if (p.songs.some((x) => x.videoId === song.videoId)) { toast(t('alreadyInPlaylist', { name: p.name })); return; }
  p.songs.push(cleanSong(song)); setPlaylists(pls);
  toast(t('addedToPlaylist', { name: p.name }));
}

/* ================= unduh / hapus offline ================= */
const downloadingIds = new Set();
async function downloadSong(song) {
  song = cleanSong(song); if (!song) return;
  if (isDownloaded(song.videoId) || downloadingIds.has(song.videoId)) return;
  if (!('caches' in window)) { toast(t('downloadFailed')); return; }
  downloadingIds.add(song.videoId);
  toast(t('downloading'));
  try {
    tokenCache.delete(song.videoId);
    const url = await fetchStreamUrl(song);
    const res = await fetch(url);
    if (!res.ok) throw new Error('stream');
    const blob = await res.blob();
    if (!blob.size) throw new Error('empty');
    if (downloadsTotal() + blob.size > DOWNLOAD_LIMIT) { toast(t('downloadFull')); return; }
    const cache = await caches.open(AUDIO_CACHE);
    await cache.put(downloadKey(song.videoId), new Response(blob, {
      headers: { 'Content-Type': blob.type || (AUDIO_FMT === 'aac' ? 'audio/mp4' : 'audio/webm') },
    }));
    const meta = getDownloadsMeta();
    meta[song.videoId] = { song, size: blob.size, at: Date.now(), fmt: AUDIO_FMT };
    setDownloadsMeta(meta);
    if (navigator.storage && navigator.storage.persist) navigator.storage.persist().catch(() => {});
    toast(t('downloaded'));
    refreshCurrentView();
  } catch { toast(t('downloadFailed')); }
  finally { downloadingIds.delete(song.videoId); }
}
async function deleteDownload(id) {
  try {
    const cache = await caches.open(AUDIO_CACHE);
    await cache.delete(downloadKey(id));
  } catch {}
  const meta = getDownloadsMeta();
  delete meta[id]; setDownloadsMeta(meta);
}

/* ================= beranda ================= */
function greeting() {
  const h = new Date().getHours();
  if (h < 11) return t('greetMorning');
  if (h < 15) return t('greetNoon');
  if (h < 19) return t('greetAfternoon');
  return t('greetNight');
}
function reasonLabel(pick) {
  const who = (pick.reasonArtist || '').trim();
  switch (pick.reasonKey) {
    case 'liked': return who ? t('reasonLiked', { artist: who }) : t('reasonLikedSong');
    case 'frequent': return who ? t('reasonFrequent', { artist: who }) : t('reasonFrequentSong');
    case 'listened': return who ? t('reasonListened', { artist: who }) : t('reasonListenedSong');
    case 'popular': case 'popular_id': return t('reasonPopular');
    default: return t('reasonForYou');
  }
}
/* Seed Mix: liked + history berbobot playCount (pola Android). */
function mixSeeds() {
  const liked = getLiked();
  const hist = getHistory();
  const byId = new Map();
  hist.forEach((e) => byId.set(e.song.videoId, {
    song: e.song, playCount: e.playCount, liked: false, lastPlayedAt: e.lastPlayedAt,
  }));
  liked.forEach((s) => {
    const cur = byId.get(s.videoId);
    if (cur) cur.liked = true;
    else byId.set(s.videoId, { song: s, playCount: 0, liked: true, lastPlayedAt: 0 });
  });
  const now = Date.now();
  return [...byId.values()].map((c) => {
    const ageDays = c.lastPlayedAt ? (now - c.lastPlayedAt) / 86400000 : 30;
    const weight = (c.liked ? 3 : 0) + Math.min(c.playCount, 10) * 0.8 + Math.max(0, 2 - ageDays * 0.15);
    return {
      song: c.song, weight: Math.round(weight * 100) / 100,
      reasonKey: c.liked ? 'liked' : c.playCount >= 3 ? 'frequent' : 'listened',
      reasonArtist: c.song.artist || c.song.title,
    };
  }).sort((a, b) => b.weight - a.weight).slice(0, 8);
}
let mixLoading = false;
async function loadMix(force) {
  const today = localDateKey();
  const cached = store.get('mix', null);
  if (!force && cached && cached.date === today && cached.picks && cached.picks.length) return cached;
  const seeds = mixSeeds();
  if (!seeds.length) return null; // cold start
  if (mixLoading) return cached;
  mixLoading = true;
  try {
    const yesterday = localDateKey(new Date(Date.now() - 86400000));
    const yesterdayIds = cached && cached.date === yesterday
      ? cached.picks.map((p) => p.song.videoId) : [];
    const h = getHidden();
    const j = await apiPost('/api/mix', {
      seeds, yesterdayIds,
      hiddenIds: h.songs.map((s) => s.videoId),
      hiddenArtists: h.artists,
      limit: 20,
    });
    const picks = (j.picks || [])
      .map((p) => ({ song: cleanSong(p.song), reasonKey: p.reasonKey || 'for_you', reasonArtist: p.reasonArtist || '' }))
      .filter((p) => p.song);
    const picksFiltered = filterHidden(picks.map((p) => p.song))
      .map((s) => picks.find((p) => p.song.videoId === s.videoId));
    const mix = { date: today, picks: picksFiltered, at: Date.now() };
    if (picksFiltered.length) store.set('mix', mix);
    return mix;
  } finally { mixLoading = false; }
}

async function renderHome() {
  const home = $('view-home');
  home.innerHTML = '';
  const head = document.createElement('div'); head.className = 'greet';
  head.innerHTML = `<h1>${esc(greeting())}</h1><p>${esc(t('greetSub'))}</p>`;
  home.appendChild(head);
  if (!navigator.onLine) home.insertAdjacentHTML('beforeend', `<p class="empty note-box">${esc(t('offlineNote'))}</p>`);

  /* Hero Mix Harian */
  const hero = document.createElement('section'); hero.className = 'hero';
  hero.innerHTML = `<div class="hero-top"><h2>${esc(t('mixTitle'))}</h2>` +
    `<button class="chip ghost-light small" id="mixRefreshBtn">${svg('refresh')}<span>${esc(t('mixRefresh'))}</span></button></div>` +
    `<div id="mixBody"><p class="hero-note">${esc(t('mixLoading'))}</p></div>`;
  home.appendChild(hero);
  const paintMix = async (force) => {
    const body = hero.querySelector('#mixBody');
    if (!body) return;
    if (force) body.innerHTML = `<p class="hero-note">${esc(t('mixLoading'))}</p>`;
    let mix = null, failed = false;
    try { mix = await loadMix(force); } catch { failed = true; }
    if (!hero.isConnected) return;
    if (failed || (mix && !mix.picks.length)) {
      body.innerHTML = `<p class="hero-note">${esc(t('mixFailed'))}</p>`;
      return;
    }
    if (!mix) {
      body.innerHTML = `<p class="hero-note">${esc(t('mixCold'))}</p>`;
      const b = document.createElement('button'); b.className = 'chip';
      b.textContent = t('mixColdBtn'); b.onclick = () => switchTab('search');
      body.appendChild(b); return;
    }
    body.innerHTML = '';
    const songs = mix.picks.map((p) => p.song);
    const playBtn = document.createElement('button'); playBtn.className = 'chip hero-play';
    playBtn.innerHTML = svg('play') + `<span>${esc(t('mixPlay'))}</span>`;
    playBtn.onclick = () => playSong(songs[0], songs);
    body.appendChild(playBtn);
    const list = document.createElement('div'); list.className = 'mix-list';
    mix.picks.slice(0, 8).forEach((p, i) => {
      list.appendChild(songRow(p.song, {
        reason: reasonLabel(p),
        onclick: () => playSong(p.song, songs.slice(i).concat(songs.slice(0, i))),
      }));
    });
    body.appendChild(list);
    syncPlayIcons();
  };
  hero.querySelector('#mixRefreshBtn').onclick = () => paintMix(true);
  paintMix(false);

  const hist = getHistory();
  const liked = getLiked();
  if (hist.length) {
    const recent = hist.slice(0, 10).map((e) => e.song);
    home.appendChild(sectionTitle(t('continueListening')));
    home.appendChild(songList(recent, (s, i) => playSong(s, recent.slice(i))));
  }
  const frequent = hist.filter((e) => e.playCount >= 2)
    .sort((a, b) => b.playCount - a.playCount).slice(0, 10);
  if (frequent.length) {
    const songs = frequent.map((e) => e.song);
    home.appendChild(sectionTitle(t('mostPlayed')));
    home.appendChild(songList(songs, (s, i) => playSong(s, songs.slice(i)),
      (s, i) => ({ sub: `${s.artist} · ${t('playsCount', { count: frequent[i].playCount })}` })));
  }
  /* Karena kamu suka {artis teratas} */
  const topArtist = (() => {
    const score = new Map();
    hist.forEach((e) => { if (e.song.artist) score.set(e.song.artist, (score.get(e.song.artist) || 0) + e.playCount); });
    liked.forEach((s) => { if (s.artist) score.set(s.artist, (score.get(s.artist) || 0) + 3); });
    const top = [...score.entries()].sort((a, b) => b[1] - a[1])[0];
    return top ? top[0] : null;
  })();
  if (topArtist) {
    const seed = hist.find((e) => e.song.artist === topArtist)?.song ||
      liked.find((s) => s.artist === topArtist);
    if (seed) {
      const holder = document.createElement('div');
      home.appendChild(holder);
      api('/api/related?id=' + encodeURIComponent(seed.videoId)).then(({ songs }) => {
        const fresh = filterHidden((songs || []).map(cleanSong).filter(Boolean))
          .filter((s) => s.videoId !== seed.videoId).slice(0, 10);
        if (!fresh.length || !holder.isConnected) return;
        holder.appendChild(sectionTitle(t('becauseYouLike', { artist: topArtist })));
        holder.appendChild(songList(fresh, (s, i) => playSong(s, fresh.slice(i))));
        syncPlayIcons();
      }).catch(() => {});
    }
  }
  if (liked.length) {
    home.appendChild(sectionTitle(t('likedSongs'), t('seeAll'), () => { switchTab('playlist'); openPlaylistView('liked'); }));
    home.appendChild(songList(liked.slice(0, 6), (s, i) => playSong(s, liked.slice(i))));
  }
  const pls = getPlaylists();
  if (pls.length) {
    home.appendChild(sectionTitle(t('yourPlaylists'), t('seeAll'), () => switchTab('playlist')));
    const row = document.createElement('div'); row.className = 'pl-row';
    pls.slice(0, 10).forEach((p) => row.appendChild(playlistCard(p, () => { switchTab('playlist'); openPlaylistView(p.id); })));
    home.appendChild(row);
  }
  /* Ringkasan unduhan */
  const meta = getDownloadsMeta();
  const dlCount = Object.keys(meta).length;
  home.appendChild(sectionTitle(t('downloadsSummary'), t('seeAll'), () => switchTab('downloads')));
  const card = document.createElement('button'); card.className = 'summary-card';
  card.innerHTML = `<span class="summary-ic">${svg('download')}</span><span>` +
    esc(dlCount
      ? t('downloadsSummaryText', { count: dlCount, size: fmtBytes(downloadsTotal()) })
      : t('downloadsEmptyHome')) + '</span>';
  card.onclick = () => switchTab('downloads');
  home.appendChild(card);
  syncPlayIcons();
}

/* ================= pencarian ================= */
let searchSeq = 0;
async function doSearch(q) {
  const seq = ++searchSeq;
  const box = $('results');
  box.innerHTML = '';
  box.appendChild(sectionTitle(t('searchResults')));
  box.appendChild(skeletons(6));
  try {
    const { songs } = await api('/api/search?q=' + encodeURIComponent(q));
    if (seq !== searchSeq) return;
    const found = filterHidden((songs || []).map(cleanSong).filter(Boolean));
    box.innerHTML = '';
    box.appendChild(sectionTitle(t('searchResults')));
    if (!found.length) { box.insertAdjacentHTML('beforeend', `<p class="empty">${esc(t('searchEmpty'))}</p>`); return; }
    box.appendChild(songList(found, (s, i) => playSong(s, found.slice(i), { searchContext: true })));
    syncPlayIcons();
  } catch {
    if (seq !== searchSeq) return;
    box.innerHTML = `<p class="empty">${esc(t('searchFailed'))}</p>`;
  }
}

/* ================= playlist ================= */
function playlistCard(p, onclick) {
  const b = document.createElement('button'); b.className = 'plcard';
  const cover = p.songs[0] && p.songs[0].thumbnailUrl
    ? `<img loading="lazy" src="${esc(p.songs[0].thumbnailUrl)}" alt="">` : svg('music');
  b.innerHTML = `<span class="cover">${cover}</span><span class="meta"><span class="t">${esc(p.name)}</span>` +
    `<span class="a">${esc(t('songsCount', { count: p.songs.length }))}</span></span>`;
  b.onclick = onclick;
  return b;
}
let openPlaylistId = null; // null = daftar, 'liked', atau id playlist
function renderPlaylists() {
  if (openPlaylistId) { openPlaylistView(openPlaylistId); return; }
  const v = $('view-playlist'); v.innerHTML = '';
  v.appendChild(sectionTitle(t('tabPlaylist')));
  const liked = getLiked();
  const likedCard = document.createElement('button'); likedCard.className = 'plcard';
  likedCard.innerHTML = `<span class="cover liked-cover">${svg('heart')}</span><span class="meta">` +
    `<span class="t">${esc(t('likedSongs'))}</span><span class="a">${esc(t('songsCount', { count: liked.length }))}</span></span>`;
  likedCard.onclick = () => openPlaylistView('liked');
  v.appendChild(likedCard);
  const pls = getPlaylists();
  pls.forEach((p) => v.appendChild(playlistCard(p, () => openPlaylistView(p.id))));
  if (!pls.length) v.insertAdjacentHTML('beforeend', `<p class="empty">${esc(t('emptyPlaylists'))}</p>`);
  const actions = document.createElement('div'); actions.className = 'dlrow'; actions.style.marginTop = '18px';
  const add = document.createElement('button'); add.className = 'chip';
  add.innerHTML = svg('plus') + `<span>${esc(t('newPlaylist'))}</span>`;
  add.onclick = async () => { if (await createPlaylistDialog()) renderPlaylists(); };
  const imp = document.createElement('button'); imp.className = 'chip ghost';
  imp.innerHTML = svg('link') + `<span>${esc(t('importLink'))}</span>`;
  imp.onclick = importLinkDialog;
  actions.appendChild(add); actions.appendChild(imp);
  v.appendChild(actions);
  syncPlayIcons();
}
function openPlaylistView(id) {
  openPlaylistId = id;
  const v = $('view-playlist'); v.innerHTML = '';
  const isLikedList = id === 'liked';
  const pls = getPlaylists();
  const p = isLikedList ? null : pls.find((x) => x.id === id);
  if (!isLikedList && !p) { openPlaylistId = null; renderPlaylists(); return; }
  const name = isLikedList ? t('likedSongs') : p.name;
  const songs = isLikedList ? getLiked() : p.songs;
  const head = document.createElement('div'); head.className = 'pl-head';
  const back = document.createElement('button'); back.className = 'iconbtn';
  back.innerHTML = svg('back'); back.setAttribute('aria-label', t('back'));
  back.onclick = () => { openPlaylistId = null; renderPlaylists(); };
  head.appendChild(back);
  head.insertAdjacentHTML('beforeend', `<h2>${esc(name)}</h2><span class="a">${esc(t('songsCount', { count: songs.length }))}</span>`);
  v.appendChild(head);
  const row = document.createElement('div'); row.className = 'dlrow'; row.style.margin = '6px 0 14px';
  if (songs.length) {
    const playAll = document.createElement('button'); playAll.className = 'chip';
    playAll.innerHTML = svg('play') + `<span>${esc(t('playAll'))}</span>`;
    playAll.onclick = () => playSong(songs[0], songs);
    const shuf = document.createElement('button'); shuf.className = 'chip ghost';
    shuf.innerHTML = svg('shuffle') + `<span>${esc(t('shufflePlay'))}</span>`;
    shuf.onclick = () => {
      const mixed = [...songs].sort(() => Math.random() - 0.5);
      shuffle = true; $('shuffleBtn').classList.add('active');
      playSong(mixed[0], mixed);
    };
    row.appendChild(playAll); row.appendChild(shuf);
  }
  if (!isLikedList) {
    const rename = document.createElement('button'); rename.className = 'chip ghost';
    rename.innerHTML = svg('edit') + `<span>${esc(t('renamePlaylist'))}</span>`;
    rename.onclick = async () => {
      const r = await openModal({
        title: t('renamePlaylist'),
        input: { label: t('playlistNameLabel'), value: p.name, placeholder: t('playlistNamePlaceholder') },
        actions: [
          { label: t('cancel'), kind: 'ghost', value: 'cancel' },
          { label: t('save'), kind: 'primary', value: 'save' },
        ],
      });
      if (r.value !== 'save') return;
      const newName = (r.input || '').trim();
      if (!newName) { toast(t('nameRequired')); return; }
      const all = getPlaylists();
      const target = all.find((x) => x.id === p.id);
      if (target) { target.name = newName; setPlaylists(all); }
      toast(t('playlistRenamed')); openPlaylistView(p.id);
    };
    const del = document.createElement('button'); del.className = 'chip ghost';
    del.innerHTML = svg('trash') + `<span>${esc(t('deletePlaylist'))}</span>`;
    del.onclick = async () => {
      if (!await confirmModal(t('deletePlaylist'), `<p class="empty">${esc(t('deletePlaylistAsk', { name: p.name }))}</p>`, t('delete'), true)) return;
      setPlaylists(getPlaylists().filter((x) => x.id !== p.id));
      openPlaylistId = null; toast(t('playlistDeleted')); renderPlaylists();
    };
    row.appendChild(rename); row.appendChild(del);
  }
  v.appendChild(row);
  if (songs.length) {
    v.appendChild(songList(songs, (s, i) => playSong(s, songs.slice(i)),
      () => isLikedList ? {} : { playlistId: p.id, onRemoved: () => openPlaylistView(p.id) }));
  } else {
    v.insertAdjacentHTML('beforeend', `<p class="empty">${esc(t('emptyPlaylistSongs'))}</p>`);
  }
  syncPlayIcons();
}
async function createPlaylistDialog() {
  const r = await openModal({
    title: t('newPlaylist'),
    input: { label: t('playlistNameLabel'), placeholder: t('playlistNamePlaceholder') },
    actions: [
      { label: t('cancel'), kind: 'ghost', value: 'cancel' },
      { label: t('create'), kind: 'primary', value: 'create' },
    ],
  });
  if (r.value !== 'create') return null;
  const name = (r.input || '').trim();
  if (!name) { toast(t('nameRequired')); return null; }
  const p = { id: 'pl-' + Date.now().toString(36), name, songs: [] };
  const pls = getPlaylists(); pls.push(p); setPlaylists(pls);
  toast(t('playlistCreated', { name }));
  return p;
}
async function importLinkDialog() {
  const r = await openModal({
    title: t('importLinkTitle'),
    bodyHTML: `<p class="empty">${esc(t('importLinkHint'))}</p>`,
    input: { placeholder: t('importLinkPlaceholder'), type: 'url' },
    actions: [
      { label: t('cancel'), kind: 'ghost', value: 'cancel' },
      { label: t('importBtn'), kind: 'primary', value: 'import' },
    ],
  });
  if (r.value !== 'import') return;
  const link = (r.input || '').trim();
  if (!link) return;
  toast(t('importing'));
  try {
    const j = await apiPost('/api/import', { link });
    const songs = (j.songs || []).map(cleanSong).filter(Boolean);
    const name = (j.name || '').trim() || t('tabPlaylist');
    const p = { id: 'pl-' + Date.now().toString(36), name, songs };
    const pls = getPlaylists(); pls.push(p); setPlaylists(pls);
    toast(t('importDone', { name, count: songs.length }));
    if (j.maybeTruncated) setTimeout(() => toast(t('importTruncated')), 600);
    openPlaylistId = p.id; switchTab('playlist');
  } catch { toast(t('importFailed')); }
}

/* ================= cadangan (format wavelist-backup v1) ================= */
function buildBackup() {
  const playlists = [
    { id: 'liked', name: t('likedSongs'), liked: true, songs: getLiked() },
    ...getPlaylists().map((p) => ({ id: p.id, name: p.name, liked: false, songs: p.songs })),
  ];
  return {
    format: 'wavelist-backup', version: 1, exportedAt: Date.now(), app: 'WaveList',
    playlists,
    history: getHistory().map((e) => ({
      song: e.song, lastPlayedAt: e.lastPlayedAt, playCount: e.playCount, plays: e.plays,
    })),
    settings: {
      quality: settings.quality === 'saver' ? 'SAVER' : 'HIGH',
      downloadQuality: null, lyricsKeepScreenOn: true, crossfadeSeconds: 0,
      themeMode: settings.theme === 'light' ? 'LIGHT' : settings.theme === 'dark' ? 'DARK' : 'SYSTEM',
      eq: { enabled: false, presetIndex: -1, bandLevelsMb: [], bassEnabled: false, bassStrength: 500 },
    },
  };
}
function exportBackup() {
  const blob = new Blob([JSON.stringify(buildBackup(), null, 2)], { type: 'application/json' });
  const a = document.createElement('a');
  const d = new Date();
  const stamp = d.getFullYear() + String(d.getMonth() + 1).padStart(2, '0') + String(d.getDate()).padStart(2, '0') +
    '-' + String(d.getHours()).padStart(2, '0') + String(d.getMinutes()).padStart(2, '0');
  a.href = URL.createObjectURL(blob);
  a.download = `wavelist-cadangan-${stamp}.json`;
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 4000);
  toast(t('backupExported'));
}
async function importBackupFile(file) {
  let data;
  try { data = JSON.parse(await file.text()); } catch { toast(t('backupFailed')); return; }
  if (!data || data.format !== 'wavelist-backup' || !(data.version >= 1)) { toast(t('backupFailed')); return; }
  let playlistsAdded = 0, songsAdded = 0;
  const pls = getPlaylists();
  let liked = getLiked();
  (data.playlists || []).forEach((incoming) => {
    if (!incoming) return;
    const songs = (incoming.songs || []).map(cleanSong).filter(Boolean);
    if (incoming.liked || incoming.id === 'liked') {
      const known = new Set(liked.map((s) => s.videoId));
      const fresh = songs.filter((s) => !known.has(s.videoId));
      liked = liked.concat(fresh); songsAdded += fresh.length;
      return;
    }
    const name = String(incoming.name || 'Playlist');
    const existing = pls.find((p) => p.name.toLowerCase() === name.toLowerCase());
    if (existing) {
      const known = new Set(existing.songs.map((s) => s.videoId));
      const fresh = songs.filter((s) => !known.has(s.videoId));
      existing.songs = existing.songs.concat(fresh); songsAdded += fresh.length;
    } else {
      pls.push({ id: 'pl-' + Date.now().toString(36) + '-' + playlistsAdded, name, songs });
      playlistsAdded++; songsAdded += songs.length;
    }
  });
  setLiked(liked); setPlaylists(pls);
  /* Riwayat: gabung per lagu, playCount terbesar, timestamp unik. */
  const hist = getHistory();
  const byId = new Map(hist.map((e) => [e.song.videoId, e]));
  (data.history || []).forEach((e) => {
    const song = e && cleanSong(e.song); if (!song) return;
    const cur = byId.get(song.videoId);
    const plays = Array.isArray(e.plays) ? e.plays.filter((x) => x > 0) : [];
    if (!cur) {
      byId.set(song.videoId, {
        song, lastPlayedAt: Number(e.lastPlayedAt) || 0,
        playCount: Math.max(1, Number(e.playCount) || 1), plays: plays.slice(0, 60),
      });
    } else {
      cur.lastPlayedAt = Math.max(cur.lastPlayedAt, Number(e.lastPlayedAt) || 0);
      cur.playCount = Math.max(cur.playCount, Number(e.playCount) || 1);
      cur.plays = [...new Set([...cur.plays, ...plays])].sort((a, b) => b - a).slice(0, 60);
    }
  });
  store.set('history', [...byId.values()].sort((a, b) => b.lastPlayedAt - a.lastPlayedAt).slice(0, 200));
  const st = data.settings || {};
  if (st.quality === 'SAVER' || st.quality === 'ULTRA_SAVER') settings.quality = 'saver';
  else if (st.quality === 'HIGH') settings.quality = 'high';
  if (st.themeMode === 'LIGHT') settings.theme = 'light';
  else if (st.themeMode === 'DARK') settings.theme = 'dark';
  else if (st.themeMode === 'SYSTEM') settings.theme = 'system';
  saveSettings(); applyTheme();
  toast(t('backupImported', { playlists: playlistsAdded, songs: songsAdded }));
  renderAll();
}

/* ================= tab unduhan + aplikasi ================= */
const isIOS = () => /iPhone|iPad|iPod/i.test(navigator.userAgent) ||
  (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
const isStandalone = () => window.matchMedia('(display-mode: standalone)').matches ||
  navigator.standalone === true;

function downloadButtonsHTML(rel, platform) {
  const mb = (n) => n ? ` · ${(n / 1048576).toFixed(1)} MB` : '';
  const asset = (r, re) => r && r.assets && r.assets.find((a) => re.test(a.name));
  const btn = (label, a, primary) => a
    ? `<a href="${esc(a.browser_download_url)}"><span class="dlbtn${primary ? ' primary' : ''}">${svg('download')}${esc(label)}${mb(a.size)}</span></a>` : '';
  const arm = asset(rel && rel.android, /-arm64\.apk$/), v7 = asset(rel && rel.android, /-armeabi-v7a\.apk$/);
  const win = asset(rel && rel.desktop, /\.exe$/), deb = asset(rel && rel.desktop, /\.deb$/), app = asset(rel && rel.desktop, /\.AppImage$/);
  let html = '';
  if (platform === 'ios') html = `<p class="empty">${esc(t('iosInstallNote'))}</p>`;
  html += btn(`${t('android')}${rel && rel.android ? ' ' + rel.android.tag_name : ''}`, arm, platform === 'android');
  html += btn('Windows', win, platform === 'windows');
  html += btn('Linux (.deb)', deb, platform === 'linux');
  html += btn('Linux (AppImage)', app, false);
  html += btn(t('oldPhone'), v7, false);
  if (!arm && !win) html = `<a href="https://github.com/iluser/WaveList/releases/latest"><span class="dlbtn primary">${svg('download')}${esc(t('getApp'))}</span></a>`;
  return html;
}
async function loadAppButtons(box) {
  if (!box) return;
  const ua = navigator.userAgent;
  const platform = isIOS() ? 'ios' : /Android/i.test(ua) ? 'android'
    : /Windows/i.test(ua) ? 'windows' : /Linux/i.test(ua) ? 'linux' : 'other';
  let rel = store.get('releases', null);
  if (!rel || Date.now() - rel.at > 6 * 3600e3) {
    try {
      const r = await fetch('https://api.github.com/repos/iluser/WaveList/releases?per_page=20');
      const all = await r.json();
      rel = {
        at: Date.now(),
        android: all.find((x) => !x.draft && /^v\d/.test(x.tag_name)),
        desktop: all.find((x) => !x.draft && x.tag_name.startsWith('desktop-')),
      };
      store.set('releases', rel);
    } catch {}
  }
  box.innerHTML = downloadButtonsHTML(rel, platform);
}

function renderDownloads() {
  const v = $('view-downloads'); v.innerHTML = '';
  v.appendChild(sectionTitle(t('downloadsTitle')));
  const used = downloadsTotal();
  const pct = clamp(used / DOWNLOAD_LIMIT * 100, 0, 100);
  const quota = document.createElement('div'); quota.className = 'quota-card';
  quota.innerHTML =
    `<div class="quota-bar"><i style="width:${pct}%"></i></div>` +
    `<p>${esc(t('downloadsQuota', { used: fmtBytes(used), limit: fmtBytes(DOWNLOAD_LIMIT) }))}</p>` +
    `<p class="empty">${esc(t('downloadsLimitNote', { limit: fmtBytes(DOWNLOAD_LIMIT) }))}</p>` +
    (isIOS() ? `<p class="empty warn">${esc(t('iosEvictionNote'))}</p>` : '');
  v.appendChild(quota);
  const meta = getDownloadsMeta();
  const entries = Object.values(meta).sort((a, b) => b.at - a.at);
  if (!entries.length) {
    v.insertAdjacentHTML('beforeend', `<p class="empty">${esc(t('noDownloads'))}</p>`);
  } else {
    const songs = entries.map((e) => cleanSong(e.song)).filter(Boolean);
    const list = document.createElement('div'); list.className = 'grid2';
    entries.forEach((e, i) => {
      const s = cleanSong(e.song); if (!s) return;
      const row = songRow(s, {
        sub: `${s.artist} · ${fmtBytes(e.size)}`,
        onclick: () => playSong(s, songs.slice(i)),
      });
      const del = document.createElement('button');
      del.className = 'iconbtn small'; del.innerHTML = svg('trash');
      del.setAttribute('aria-label', t('deleteDownload'));
      del.onclick = async (ev) => {
        ev.stopPropagation();
        await deleteDownload(s.videoId);
        toast(t('downloadDeleted')); renderDownloads();
      };
      row.appendChild(del);
      list.appendChild(row);
    });
    v.appendChild(list);
    const delAll = document.createElement('button'); delAll.className = 'chip ghost';
    delAll.style.marginTop = '16px';
    delAll.innerHTML = svg('trash') + `<span>${esc(t('deleteAllDownloads'))}</span>`;
    delAll.onclick = async () => {
      if (!await confirmModal(t('deleteAllDownloads'), `<p class="empty">${esc(t('deleteAllAsk'))}</p>`, t('delete'), true)) return;
      for (const id of Object.keys(getDownloadsMeta())) await deleteDownload(id);
      toast(t('downloadsDeleted')); renderDownloads();
    };
    v.appendChild(delAll);
  }
  v.appendChild(sectionTitle(t('getApp')));
  v.insertAdjacentHTML('beforeend', `<p class="empty">${esc(t('getAppText'))}</p>`);
  const dl = document.createElement('div'); dl.className = 'dlrow'; dl.style.marginTop = '12px';
  dl.innerHTML = `<span class="dlbtn">${esc(t('loading'))}</span>`;
  v.appendChild(dl);
  loadAppButtons(dl);
  syncPlayIcons();
}

/* ================= pengaturan ================= */
function segControl(options, current, onPick) {
  const wrap = document.createElement('div'); wrap.className = 'seg';
  options.forEach((o) => {
    const b = document.createElement('button');
    b.className = 'seg-btn' + (o.value === current ? ' on' : '');
    b.textContent = o.label;
    b.onclick = () => {
      wrap.querySelectorAll('.seg-btn').forEach((x) => x.classList.remove('on'));
      b.classList.add('on'); onPick(o.value);
    };
    wrap.appendChild(b);
  });
  return wrap;
}
function settingsSection(title) {
  const sec = document.createElement('section'); sec.className = 'set-sec';
  sec.innerHTML = `<h3>${esc(title)}</h3>`;
  return sec;
}
function renderSettings() {
  const body = $('settingsBody'); body.innerHTML = '';
  $('settingsTitle').textContent = t('settings');

  const langSec = settingsSection(t('setLanguage'));
  langSec.appendChild(segControl([
    { value: 'system', label: t('setLanguageSystem') },
    { value: 'id', label: LANG_NAMES.id },
    { value: 'en', label: LANG_NAMES.en },
    { value: 'zh', label: LANG_NAMES.zh },
  ], settings.lang, (v) => {
    settings.lang = v; saveSettings();
    lang = ['id', 'en', 'zh'].includes(v) ? v : systemLang();
    renderAll(); renderSettings();
    if (queue[index]) loadLyrics(queue[index], false);
  }));
  body.appendChild(langSec);

  const themeSec = settingsSection(t('setTheme'));
  themeSec.appendChild(segControl([
    { value: 'dark', label: t('themeDark') },
    { value: 'light', label: t('themeLight') },
    { value: 'system', label: t('themeSystem') },
  ], settings.theme, (v) => { settings.theme = v; saveSettings(); applyTheme(); }));
  body.appendChild(themeSec);

  const qSec = settingsSection(t('setQuality'));
  qSec.appendChild(segControl([
    { value: 'high', label: t('qualityHigh') },
    { value: 'saver', label: t('qualitySaver') },
  ], settings.quality, (v) => {
    settings.quality = v; saveSettings(); tokenCache.clear(); prefetchNext();
    renderSettings();
  }));
  qSec.insertAdjacentHTML('beforeend',
    `<p class="empty">${esc(settings.quality === 'saver' ? t('qualitySaverDesc') : t('qualityHighDesc'))}</p>` +
    (AUDIO_FMT === 'aac' ? `<p class="empty">${esc(t('qualityAacNote'))}</p>` : ''));
  body.appendChild(qSec);

  const sleepSec = settingsSection(t('setSleep'));
  const sleepNow = sleepEndOfSong ? 'end' : sleepDeadline > Date.now() ? 'on' : 'off';
  const sleepOpts = [
    { value: 'off', label: t('sleepOff') },
    ...[5, 10, 15, 30, 45, 60].map((m) => ({ value: String(m), label: t('sleepMinutes', { count: m }) })),
    { value: 'end', label: t('sleepEndOfSong') },
  ];
  sleepSec.appendChild(segControl(sleepOpts, sleepNow === 'on' ? 'off' : sleepNow, (v) => {
    if (v === 'off') setSleepTimer(0);
    else if (v === 'end') setSleepTimer('end');
    else setSleepTimer(Number(v));
    renderSettings();
  }));
  if (sleepDeadline > Date.now()) {
    const left = Math.max(0, sleepDeadline - Date.now());
    sleepSec.insertAdjacentHTML('beforeend',
      `<p class="empty">${esc(t('sleepRemaining', { time: fmt(left / 1000) }))}</p>`);
  }
  body.appendChild(sleepSec);

  const hiddenSec = settingsSection(t('setHidden'));
  const h = getHidden();
  if (!h.songs.length && !h.artists.length) {
    hiddenSec.insertAdjacentHTML('beforeend', `<p class="empty">${esc(t('hiddenEmpty'))}</p>`);
  } else {
    const mkRow = (label, sub, onUnhide) => {
      const row = document.createElement('div'); row.className = 'hidden-row';
      row.innerHTML = `<span class="meta"><span class="t">${esc(label)}</span>` +
        (sub ? `<span class="a">${esc(sub)}</span>` : '') + '</span>';
      const b = document.createElement('button'); b.className = 'chip ghost small';
      b.textContent = t('unhide');
      b.onclick = () => { onUnhide(); toast(t('unhidden')); renderSettings(); refreshCurrentView(); };
      row.appendChild(b); return row;
    };
    if (h.artists.length) {
      hiddenSec.insertAdjacentHTML('beforeend', `<h4>${esc(t('hiddenArtists'))}</h4>`);
      h.artists.forEach((a) => hiddenSec.appendChild(mkRow(a, '', () => {
        const cur = getHidden(); cur.artists = cur.artists.filter((x) => x !== a); setHidden(cur);
      })));
    }
    if (h.songs.length) {
      hiddenSec.insertAdjacentHTML('beforeend', `<h4>${esc(t('hiddenSongs'))}</h4>`);
      h.songs.forEach((s) => hiddenSec.appendChild(mkRow(s.title, s.artist, () => {
        const cur = getHidden(); cur.songs = cur.songs.filter((x) => x.videoId !== s.videoId); setHidden(cur);
      })));
    }
  }
  body.appendChild(hiddenSec);

  const backupSec = settingsSection(t('setBackup'));
  backupSec.insertAdjacentHTML('beforeend', `<p class="empty">${esc(t('backupHint'))}</p>`);
  const brow = document.createElement('div'); brow.className = 'dlrow'; brow.style.marginTop = '10px';
  const exp = document.createElement('button'); exp.className = 'chip';
  exp.innerHTML = svg('download') + `<span>${esc(t('backupExport'))}</span>`;
  exp.onclick = exportBackup;
  const imp = document.createElement('button'); imp.className = 'chip ghost';
  imp.innerHTML = svg('share') + `<span>${esc(t('backupImport'))}</span>`;
  const file = document.createElement('input');
  file.type = 'file'; file.accept = 'application/json,.json'; file.hidden = true;
  file.onchange = () => { if (file.files[0]) importBackupFile(file.files[0]); file.value = ''; };
  imp.onclick = () => file.click();
  brow.appendChild(exp); brow.appendChild(imp); brow.appendChild(file);
  backupSec.appendChild(brow);
  body.appendChild(backupSec);

  const helpSec = settingsSection(t('setHelp'));
  const helpItems = [
    ['helpIosTitle', 'helpIosText', {}],
    ['helpBackgroundTitle', 'helpBackgroundText', {}],
    ['helpOfflineTitle', 'helpOfflineText', { limit: fmtBytes(DOWNLOAD_LIMIT) }],
    ['helpMixTitle', 'helpMixText', {}],
    ['helpBackupTitle', 'helpBackupText', {}],
  ];
  helpItems.forEach(([title, text, vars]) => {
    helpSec.insertAdjacentHTML('beforeend',
      `<h4>${esc(t(title))}</h4><p class="empty">${esc(t(text, vars))}</p>`);
  });
  body.appendChild(helpSec);

  const aboutSec = settingsSection(t('setAbout'));
  aboutSec.insertAdjacentHTML('beforeend',
    `<h4>${esc(t('aboutTitle'))}</h4><p class="empty">${esc(t('aboutText'))}</p>` +
    `<h4>${esc(t('privacyTitle'))}</h4><p class="empty">${esc(t('privacyText'))}</p>` +
    `<h4>${esc(t('disclaimerTitle'))}</h4><p class="empty">${esc(t('disclaimerText'))}</p>` +
    `<p class="empty version">${esc(t('version'))}</p>`);
  body.appendChild(aboutSec);
}
function openSettings() {
  renderSettings();
  $('settingsView').classList.add('open');
  $('settingsView').setAttribute('aria-hidden', 'false');
  document.body.classList.add('settings-open');
}
function closeSettings() {
  $('settingsView').classList.remove('open');
  document.body.classList.remove('settings-open');
  $('settingsView').setAttribute('aria-hidden', 'true');
}

/* ================= lirik ================= */
let lyrics = [], lyricsSynced = true, activeLine = -1, lyricsManualUntil = 0;
let lyricsSongId = null, lyricsSeq = 0;
let lyricTranslation = new Map(); // indeks baris -> teks terjemahan
let lyricRoman = new Map();       // indeks baris -> romanisasi
const getLyricOffset = (id) => Number(store.get('lyricOffsets', {})[id]) || 0;
function setLyricOffset(id, sec) {
  const all = store.get('lyricOffsets', {});
  if (sec) all[id] = sec; else delete all[id];
  store.set('lyricOffsets', all);
}

async function loadLyrics(song, fresh) {
  const seq = ++lyricsSeq;
  lyricsSongId = song.videoId;
  lyrics = []; activeLine = -1;
  lyricTranslation = new Map(); lyricRoman = new Map();
  renderLyricsTools(song);
  $('lyrics').innerHTML = `<div class="note">${esc(t('loading'))}</div>`;
  $('lyricsPill').hidden = true;
  try {
    const j = await api(`/api/lyrics?id=${encodeURIComponent(song.videoId)}` +
      `&title=${encodeURIComponent(song.title)}&artist=${encodeURIComponent(song.artist)}` +
      `&dur=${song.durationSeconds || 0}` + (fresh ? '&fresh=1' : ''));
    if (seq !== lyricsSeq) return;
    lyrics = (j.lines || []).filter((l) => l && typeof l.text === 'string');
    lyricsSynced = j.synced !== false && lyrics.some((l) => l.startMs >= 0);
    paintLyrics(song);
    if (settings.lyricsTranslate) translateLyrics(song, seq);
    if (settings.lyricsRomanize) romanizeLyrics(song, seq);
  } catch {
    if (seq !== lyricsSeq) return;
    lyrics = [];
    $('lyrics').innerHTML = `<div class="note">${esc(t('noLyrics'))}</div>`;
  }
}
function paintLyrics(song) {
  const box = $('lyrics');
  if (!lyrics.length) { box.innerHTML = `<div class="note">${esc(t('noLyrics'))}</div>`; return; }
  box.innerHTML = (lyricsSynced ? '' : `<div class="note">${esc(t('lyricsUnsynced'))}</div>`) +
    lyrics.map((l, i) =>
      `<div class="lyr" data-i="${i}"><span class="lyr-main">${esc(l.text) || '♪'}</span>` +
      `<span class="lyr-sub" data-sub="${i}"></span></div>`).join('');
  box.querySelectorAll('.lyr').forEach((d) => {
    d.onclick = () => {
      const l = lyrics[Number(d.dataset.i)];
      if (l && l.startMs >= 0) {
        audio.currentTime = Math.max(0, l.startMs / 1000 - getLyricOffset(song.videoId));
        audio.play().catch(() => {});
        lyricsManualUntil = 0; $('lyricsPill').hidden = true;
      }
    };
  });
  paintLyricSubs();
  activeLine = -1; syncLyrics(true);
}
function paintLyricSubs() {
  document.querySelectorAll('#lyrics .lyr-sub').forEach((el) => {
    const i = Number(el.dataset.sub);
    const parts = [];
    if (settings.lyricsRomanize && lyricRoman.has(i)) parts.push(lyricRoman.get(i));
    if (settings.lyricsTranslate && lyricTranslation.has(i)) parts.push(lyricTranslation.get(i));
    el.textContent = parts.join('\n');
    el.hidden = !parts.length;
  });
}
/* Chunk dedup <=480 char / 24 baris. */
function lyricChunks() {
  const chunks = [];
  let cur = [], chars = 0;
  lyrics.forEach((l, i) => {
    const text = l.text.trim();
    if (!text) return;
    if (cur.length >= 24 || (chars + text.length + 1 > 480 && cur.length)) {
      chunks.push(cur); cur = []; chars = 0;
    }
    cur.push({ i, text }); chars += text.length + 1;
  });
  if (cur.length) chunks.push(cur);
  return chunks;
}
async function runChunkPool(chunks, worker) {
  /* Chunk dekat baris aktif dulu, lalu sisanya; paralel 4. */
  const anchor = Math.max(0, activeLine);
  const order = [...chunks].sort((a, b) =>
    Math.abs(a[0].i - anchor) - Math.abs(b[0].i - anchor));
  let nextIdx = 0;
  const lanes = Array.from({ length: Math.min(4, order.length) }, async () => {
    while (nextIdx < order.length) {
      const chunk = order[nextIdx++];
      await worker(chunk);
    }
  });
  await Promise.all(lanes);
}
async function translateLyrics(song, seq) {
  const target = TRANSLATE_TARGET[lang];
  const seen = new Map(); // teks unik -> terjemahan (dedup)
  const chunks = lyricChunks();
  await runChunkPool(chunks, async (chunk) => {
    if (seq !== lyricsSeq || !settings.lyricsTranslate) return;
    const need = chunk.filter((c) => !seen.has(c.text));
    if (need.length) {
      try {
        const j = await apiPost('/api/translate-chunk', {
          text: need.map((c) => c.text).join('\n'), target,
        });
        const lines = String(j.text || '').split('\n');
        need.forEach((c, k) => seen.set(c.text, (lines[k] || '').trim()));
      } catch { need.forEach((c) => seen.set(c.text, '')); }
    }
    if (seq !== lyricsSeq) return;
    chunk.forEach((c) => {
      const tr = seen.get(c.text);
      if (tr && tr.toLowerCase() !== c.text.toLowerCase()) lyricTranslation.set(c.i, tr);
    });
    paintLyricSubs();
  });
}
async function romanizeLyrics(song, seq) {
  const chunks = lyricChunks();
  await runChunkPool(chunks, async (chunk) => {
    if (seq !== lyricsSeq || !settings.lyricsRomanize) return;
    try {
      const j = await apiPost('/api/romanize', { lines: chunk.map((c) => c.text) });
      if (seq !== lyricsSeq) return;
      (j.lines || []).forEach((line, k) => {
        const c = chunk[k]; if (!c) return;
        const rom = String(line || '').trim();
        if (rom && rom.toLowerCase() !== c.text.toLowerCase()) lyricRoman.set(c.i, rom);
      });
      paintLyricSubs();
    } catch {}
  });
}
function renderLyricsTools(song) {
  const tools = $('lyricsTools');
  tools.innerHTML = '';
  const mkToggle = (label, on, fn) => {
    const b = document.createElement('button');
    b.className = 'chip ghost-light small' + (on ? ' on' : '');
    b.textContent = label;
    b.onclick = () => fn(b);
    tools.appendChild(b); return b;
  };
  mkToggle(t('lyricsTranslate'), settings.lyricsTranslate, (b) => {
    settings.lyricsTranslate = !settings.lyricsTranslate; saveSettings();
    b.classList.toggle('on', settings.lyricsTranslate);
    if (settings.lyricsTranslate) translateLyrics(song, lyricsSeq);
    else paintLyricSubs();
  });
  mkToggle(t('lyricsRomanize'), settings.lyricsRomanize, (b) => {
    settings.lyricsRomanize = !settings.lyricsRomanize; saveSettings();
    b.classList.toggle('on', settings.lyricsRomanize);
    if (settings.lyricsRomanize) romanizeLyrics(song, lyricsSeq);
    else paintLyricSubs();
  });
  const offsetWrap = document.createElement('span'); offsetWrap.className = 'offset-ctl';
  const offsetLabel = document.createElement('span'); offsetLabel.className = 'offset-label';
  const paintOffset = () => {
    const v = getLyricOffset(song.videoId);
    offsetLabel.textContent = `${t('lyricsOffset')} ${v > 0 ? '+' : ''}${v.toFixed(1).replace('.', ',')}s`;
  };
  const minus = document.createElement('button'); minus.className = 'chip ghost-light small'; minus.textContent = '−0,5';
  minus.onclick = () => { setLyricOffset(song.videoId, Math.round((getLyricOffset(song.videoId) - 0.5) * 10) / 10); paintOffset(); activeLine = -1; syncLyrics(true); };
  const plus = document.createElement('button'); plus.className = 'chip ghost-light small'; plus.textContent = '+0,5';
  plus.onclick = () => { setLyricOffset(song.videoId, Math.round((getLyricOffset(song.videoId) + 0.5) * 10) / 10); paintOffset(); activeLine = -1; syncLyrics(true); };
  const reset = document.createElement('button'); reset.className = 'chip ghost-light small'; reset.textContent = t('lyricsOffsetReset');
  reset.onclick = () => { setLyricOffset(song.videoId, 0); paintOffset(); activeLine = -1; syncLyrics(true); };
  offsetWrap.appendChild(offsetLabel); offsetWrap.appendChild(minus);
  offsetWrap.appendChild(plus); offsetWrap.appendChild(reset);
  tools.appendChild(offsetWrap);
  paintOffset();
  const refetch = document.createElement('button');
  refetch.className = 'chip ghost-light small';
  refetch.innerHTML = svg('refresh') + `<span>${esc(t('lyricsRefetch'))}</span>`;
  refetch.onclick = () => loadLyrics(song, true);
  tools.appendChild(refetch);
}
function syncLyrics(force) {
  if (!lyrics.length || !lyricsSynced) return;
  const offset = queue[index] ? getLyricOffset(queue[index].videoId) : 0;
  const ms = (audio.currentTime + offset) * 1000;
  let on = -1;
  for (let i = 0; i < lyrics.length; i++) {
    if (lyrics[i].startMs >= 0 && lyrics[i].startMs <= ms) on = i;
    else if (lyrics[i].startMs > ms) break;
  }
  if (on === activeLine && !force) return;
  activeLine = on;
  const lines = document.querySelectorAll('#lyrics .lyr');
  lines.forEach((d, i) => {
    d.classList.toggle('on', i === on);
    d.classList.toggle('near', Math.abs(i - on) === 1);
    d.classList.toggle('past', i < on);
  });
  if (on >= 0 && lines[on] && Date.now() > lyricsManualUntil &&
      $('lyricsView').classList.contains('open')) {
    lines[on].scrollIntoView({ block: 'center', behavior: 'smooth' });
  }
}

/* ================= antrean & player ================= */
function renderQueue() {
  const q = $('queue');
  q.innerHTML = '';
  const upcoming = queue.slice(index + 1, index + 21);
  if (!upcoming.length) {
    q.innerHTML = `<h2>${esc(t('queue'))}</h2><p class="empty light">${esc(t('queueEmpty'))}</p>`;
    return;
  }
  q.appendChild(sectionTitle(t('queue')));
  upcoming.forEach((s) => {
    q.appendChild(songRow(s, {
      onclick: () => { index = queue.indexOf(s); startCurrent(true); loadLyrics(s, false); },
    }));
  });
  syncPlayIcons();
}
function updateLike() {
  const s = queue[index]; if (!s) return;
  const liked = isLiked(s.videoId);
  $('likeBtn').innerHTML = svg(liked ? 'heart' : 'heartLine');
  $('likeBtn').classList.toggle('liked', liked);
  $('likeBtn').setAttribute('aria-label', liked ? t('unlike') : t('like'));
}
function openPlayer() {
  $('player').classList.add('open');
  $('player').setAttribute('aria-hidden', 'false');
  document.body.classList.add('player-open');
  document.body.style.overflow = 'hidden';
}
function closePlayer() {
  $('player').classList.remove('open');
  document.body.classList.remove('player-open');
  $('player').setAttribute('aria-hidden', 'true');
  $('lyricsView').classList.remove('open');
  $('lyricsView').setAttribute('aria-hidden', 'true');
  document.body.style.overflow = '';
  if (currentTab === 'home') renderHome();
}

/* Progres & seek */
let scrubbing = false, prefetchArmed = false;
function resetProgress() {
  $('seekFill').style.width = '0%'; $('seekKnob').style.left = '0%';
  $('miniProg').firstElementChild.style.width = '0%';
  $('cur').textContent = '0:00';
  $('dur').textContent = fmt(queue[index] && queue[index].durationSeconds);
  prefetchArmed = false;
}
function paintProgress() {
  if (!audio.duration || scrubbing) return;
  const p = audio.currentTime / audio.duration * 100;
  $('seekFill').style.width = p + '%'; $('seekKnob').style.left = p + '%';
  $('miniProg').firstElementChild.style.width = p + '%';
  $('cur').textContent = fmt(audio.currentTime); $('dur').textContent = fmt(audio.duration);
  $('seekWrap').setAttribute('aria-valuenow', String(Math.round(p)));
}
function wirePlayer() {
  $('closePlayer').innerHTML = svg('chevron');
  $('closePlayer').setAttribute('aria-label', t('close'));
  $('closeLyrics').innerHTML = svg('chevron');
  $('closeLyrics').setAttribute('aria-label', t('back'));
  $('playerMenuBtn').innerHTML = svg('dots');
  $('prevBtn').innerHTML = svg('prev'); $('nextBtn').innerHTML = svg('next');
  $('miniNext').innerHTML = svg('next');
  $('shuffleBtn').innerHTML = svg('shuffle'); $('repeatBtn').innerHTML = svg('repeat');
  $('prevBtn').setAttribute('aria-label', t('previous'));
  $('nextBtn').setAttribute('aria-label', t('next'));
  $('miniNext').setAttribute('aria-label', t('next'));
  $('shuffleBtn').setAttribute('aria-label', t('shuffle'));
  $('repeatBtn').setAttribute('aria-label', t('repeat'));
  $('miniMain').setAttribute('aria-label', t('openPlayer'));
  $('seekWrap').setAttribute('aria-label', t('seekLabel'));
  $('nowLabel').textContent = t('nowPlaying');
  $('lyricsBtn').textContent = '♪ ' + t('lyrics');
  $('queueBtn').textContent = t('queue');
  $('lyricsPill').textContent = t('backToLine');
  updateLike(); syncPlayIcons();
}
$('nextBtn').onclick = () => next(false);
$('miniNext').onclick = () => next(false);
$('prevBtn').onclick = prev;
$('playBtn').onclick = togglePlay;
$('miniPlay').onclick = togglePlay;
$('miniMain').onclick = openPlayer;
$('closePlayer').onclick = closePlayer;
$('playerMenuBtn').onclick = () => { const s = queue[index]; if (s) openSongMenu(s, {}); };
$('shuffleBtn').onclick = () => {
  shuffle = !shuffle;
  $('shuffleBtn').classList.toggle('active', shuffle);
};
$('repeatBtn').onclick = () => {
  repeat = (repeat + 1) % 3;
  $('repeatBtn').classList.toggle('active', repeat > 0);
  $('repeatBtn').classList.toggle('repeat-one', repeat === 2);
};
$('likeBtn').onclick = () => {
  const s = queue[index]; if (!s) return;
  let liked = getLiked();
  if (liked.some((x) => x.videoId === s.videoId)) {
    liked = liked.filter((x) => x.videoId !== s.videoId);
    toast(t('removedLiked'));
  } else {
    liked = [s, ...liked];
    toast(t('addedLiked'));
  }
  setLiked(liked); updateLike();
};
$('lyricsBtn').onclick = () => {
  $('lyricsView').classList.add('open');
  $('lyricsView').setAttribute('aria-hidden', 'false');
  activeLine = -1; syncLyrics(true);
};
$('closeLyrics').onclick = () => {
  $('lyricsView').classList.remove('open');
  $('lyricsView').setAttribute('aria-hidden', 'true');
};
$('queueBtn').onclick = () => {
  $('queue').scrollIntoView({ behavior: 'smooth', block: 'start' });
};
audio.addEventListener('play', () => { syncPlayIcons(); paintPositionState(true); });
audio.addEventListener('pause', () => { syncPlayIcons(); paintPositionState(true); });
audio.addEventListener('ended', () => next(true));
audio.addEventListener('loadedmetadata', () => { paintProgress(); paintPositionState(true); });
audio.addEventListener('timeupdate', () => {
  paintProgress(); syncLyrics(); paintPositionState(false);
  /* Prefetch token berikutnya saat sisa <30 detik. */
  if (audio.duration && audio.duration - audio.currentTime < 30 && !prefetchArmed) {
    prefetchArmed = true; prefetchNext();
  }
  if (audio.duration && audio.duration - audio.currentTime >= 30) prefetchArmed = false;
});
audio.addEventListener('error', () => {
  /* Token mungkin kedaluwarsa: buang cache supaya coba berikutnya segar. */
  const s = queue[index];
  if (s) tokenCache.delete(s.videoId);
});
const seekWrap = $('seekWrap');
function seekToEvent(e) {
  const r = $('seekBar').getBoundingClientRect();
  const p = clamp((e.clientX - r.left) / r.width, 0, 1);
  $('seekFill').style.width = p * 100 + '%'; $('seekKnob').style.left = p * 100 + '%';
  if (audio.duration) $('cur').textContent = fmt(p * audio.duration);
  return p;
}
seekWrap.addEventListener('pointerdown', (e) => {
  scrubbing = true; seekWrap.classList.add('scrubbing');
  try { seekWrap.setPointerCapture(e.pointerId); } catch {}
  seekToEvent(e);
});
seekWrap.addEventListener('pointermove', (e) => { if (scrubbing) seekToEvent(e); });
seekWrap.addEventListener('pointerup', (e) => {
  const p = seekToEvent(e);
  scrubbing = false; seekWrap.classList.remove('scrubbing');
  if (audio.duration) { audio.currentTime = p * audio.duration; paintPositionState(true); }
});
seekWrap.addEventListener('keydown', (e) => {
  if (!audio.duration) return;
  if (e.key === 'ArrowRight') { audio.currentTime = Math.min(audio.duration, audio.currentTime + 5); e.preventDefault(); }
  if (e.key === 'ArrowLeft') { audio.currentTime = Math.max(0, audio.currentTime - 5); e.preventDefault(); }
});
/* Geser turun untuk menutup player. */
let dragY = null;
const playerScroll = $('playerScroll');
playerScroll.addEventListener('touchstart', (e) => {
  if (playerScroll.scrollTop <= 0) dragY = e.touches[0].clientY;
}, { passive: true });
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
/* Lirik: gulir manual -> pill kembali. */
const markLyricsManual = () => {
  if (!$('lyricsView').classList.contains('open')) return;
  lyricsManualUntil = Date.now() + 6000;
  $('lyricsPill').hidden = false;
};
$('lyrics').addEventListener('wheel', markLyricsManual, { passive: true });
$('lyrics').addEventListener('touchmove', markLyricsManual, { passive: true });
$('lyricsPill').onclick = () => {
  lyricsManualUntil = 0; $('lyricsPill').hidden = true;
  const lines = document.querySelectorAll('#lyrics .lyr');
  if (activeLine >= 0 && lines[activeLine]) lines[activeLine].scrollIntoView({ block: 'center', behavior: 'smooth' });
};
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    if (document.querySelector('#modalRoot .modal-back')) return;
    if ($('settingsView').classList.contains('open')) closeSettings();
    else if ($('lyricsView').classList.contains('open')) $('closeLyrics').click();
    else closePlayer();
  }
  if (e.code === 'Space' && $('player').classList.contains('open') &&
      !/INPUT|TEXTAREA/.test(document.activeElement.tagName)) {
    e.preventDefault(); togglePlay();
  }
});

/* ================= tab & kerangka ================= */
let currentTab = 'home';
const TABS = [
  ['home', 'tabHome', 'home'], ['search', 'tabSearch', 'search'],
  ['playlist', 'tabPlaylist', 'playlist'], ['downloads', 'tabDownloads', 'download'],
];
function renderTabs() {
  const nav = $('bottomnav'); nav.innerHTML = '';
  TABS.forEach(([name, labelKey, icon]) => {
    const b = document.createElement('button');
    b.dataset.tab = name;
    b.className = name === currentTab ? 'on' : '';
    b.innerHTML = svg(icon) + `<span>${esc(t(labelKey))}</span>`;
    b.onclick = () => switchTab(name);
    nav.appendChild(b);
  });
}
function switchTab(name) {
  currentTab = name;
  document.querySelectorAll('#bottomnav button').forEach((b) =>
    b.classList.toggle('on', b.dataset.tab === name));
  document.querySelectorAll('.view').forEach((v) =>
    v.classList.toggle('on', v.id === 'view-' + name));
  window.scrollTo({ top: 0 });
  if (name === 'home') renderHome();
  if (name === 'search') setTimeout(() => $('q').focus({ preventScroll: true }), 60);
  if (name === 'playlist') renderPlaylists();
  if (name === 'downloads') renderDownloads();
}
function refreshCurrentView() {
  if (currentTab === 'home') renderHome();
  else if (currentTab === 'playlist') renderPlaylists();
  else if (currentTab === 'downloads') renderDownloads();
  else if (currentTab === 'search' && $('q').value.trim()) doSearch($('q').value.trim());
}
function renderAll() {
  document.documentElement.lang = lang === 'zh' ? 'zh-CN' : lang;
  renderTabs(); wirePlayer(); renderIosBanner();
  $('q').placeholder = t('searchPlaceholder');
  $('settingsBtn').setAttribute('aria-label', t('settings'));
  if (deferredInstall) $('installBtn').textContent = t('install');
  refreshCurrentView();
  if (queue[index]) { renderQueue(); renderLyricsTools(queue[index]); paintLyrics(queue[index]); }
}

/* Banner pasang iOS: hanya iPhone/iPad & belum standalone. */
function renderIosBanner() {
  const banner = $('iosBanner');
  if (!isIOS() || isStandalone() || store.get('iosBannerDismissed', false)) {
    banner.hidden = true; banner.innerHTML = ''; return;
  }
  banner.hidden = false;
  banner.innerHTML =
    `<img src="/icon-180.png" alt="" width="44" height="44">` +
    `<div class="ios-text"><strong>${esc(t('iosBannerTitle'))}</strong><p>${esc(t('iosBannerText'))}</p></div>`;
  const x = document.createElement('button');
  x.className = 'iconbtn small'; x.innerHTML = svg('close');
  x.setAttribute('aria-label', t('iosBannerDismiss'));
  x.onclick = () => { store.set('iosBannerDismissed', true); banner.hidden = true; };
  banner.appendChild(x);
}

/* Pasang aplikasi (Android/desktop). */
let deferredInstall = null;
window.addEventListener('beforeinstallprompt', (e) => {
  e.preventDefault(); deferredInstall = e;
  const b = $('installBtn');
  b.hidden = false; b.textContent = t('install');
  b.onclick = async () => {
    deferredInstall.prompt();
    try { await deferredInstall.userChoice; } catch {}
    deferredInstall = null; b.hidden = true;
  };
});

/* ================= init ================= */
applyTheme();
$('settingsBtn').innerHTML = svg('gear');
$('settingsBtn').onclick = openSettings;
$('closeSettings').innerHTML = svg('back');
$('closeSettings').onclick = closeSettings;
$('qClear').innerHTML = svg('close');
$('searchForm').onsubmit = (e) => {
  e.preventDefault();
  const q = $('q').value.trim();
  if (q) doSearch(q);
};
$('q').addEventListener('input', () => { $('qClear').hidden = !$('q').value; });
$('qClear').onclick = () => {
  $('q').value = ''; $('qClear').hidden = true;
  $('results').innerHTML = `<p class="empty">${esc(t('searchHint'))}</p>`;
  $('q').focus();
};
$('results').innerHTML = `<p class="empty">${esc(t('searchHint'))}</p>`;
setupMediaSessionHandlers();
renderAll();
if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js').catch(() => {});
if (location.pathname === '/tentang') switchTab('downloads');

/* Tautan langsung /play/<id> */
(async () => {
  const m = location.pathname.match(/^\/play\/([A-Za-z0-9_-]{6,20})$/);
  if (!m) return;
  const id = m[1];
  let known = [...getHistory().map((e) => e.song), ...getLiked()].find((s) => s.videoId === id);
  if (!known) {
    try {
      const { song } = await api('/api/track?id=' + encodeURIComponent(id));
      known = cleanSong(song);
    } catch {}
  }
  if (!known) {
    try {
      const { songs } = await api('/api/search?q=' + encodeURIComponent(id));
      known = (songs || []).map(cleanSong).filter(Boolean).find((s) => s.videoId === id);
    } catch {}
  }
  const song = known || {
    videoId: id, title: 'WaveList', artist: '', album: null, durationSeconds: 0,
    thumbnailUrl: `https://i.ytimg.com/vi/${id}/hqdefault.jpg`,
  };
  queue = [song]; index = 0;
  openPlayer();
  await startCurrent(false);
  loadRelated(song); loadLyrics(song, false);
})();
