package com.ilwanlabs.wavelist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** Bahasa UI WaveList: Indonesia (default), English, 中文简体. */
object I18n {
    var pref by mutableStateOf("system") // system|id|en|zh
    val lang: String
        get() = when (pref) {
            "id", "en", "zh" -> pref
            else -> when (Locale.getDefault().language) {
                "en" -> "en"; "zh" -> "zh"; else -> "id"
            }
        }
    fun t(id: String): String = when (lang) {
        "en" -> EN[id] ?: id
        "zh" -> ZH[id] ?: id
        else -> id
    }
    private val EN = mapOf(
        "Beranda" to "Home", "Cari" to "Search", "Playlist" to "Playlists",
        "Lokal" to "Local", "Unduhan" to "Downloads", "Pengaturan" to "Settings",
        "Lirik" to "Lyrics", "Antrean" to "Queue", "Terakhir diputar" to "Recently played",
        "Sering diputar" to "Most played", "Playlist Bos" to "Your playlists",
        "Mix Harian Untuk Bos" to "Your Daily Mix", "Untuk Bos" to "For you",
        "Lagu Disukai" to "Liked Songs", "Putar semua" to "Play all", "Acak" to "Shuffle",
        "Cari lagu atau artis…" to "Search songs or artists…", "Cari lagu" to "Search songs",
        "Cari di lagu HP…" to "Search songs on this phone…",
        "Hentikan musik" to "Stop music", "Sedang diputar" to "Now playing",
        "Berikutnya" to "Up next", "Tambah ke playlist" to "Add to playlist",
        "Buat playlist baru" to "Create playlist", "Nama playlist…" to "Playlist name…",
        "Hapus" to "Delete", "Batal" to "Cancel", "Batalkan" to "Cancel", "Tutup" to "Close",
        "Buat" to "Create", "Pilih" to "Choose", "Putar" to "Play", "Bagikan" to "Share",
        "Coba lagi" to "Try again", "Impor" to "Import", "Ekspor" to "Export",
        "Statistik dengar" to "Listening stats", "Sleep timer" to "Sleep timer",
        "Akhir lagu ini" to "End of this song", "Batalkan timer" to "Cancel timer",
        "Pembaruan" to "Updates", "Cek pembaruan" to "Check for updates",
        "Cek pembaruan otomatis" to "Automatic update checks",
        "Unduh & pasang" to "Download & install", "Nanti" to "Later",
        "Lewati versi ini" to "Skip this version",
        "Kualitas stream" to "Stream quality", "Kualitas unduhan" to "Download quality",
        "Tinggi" to "High", "Hemat" to "Saver", "Sangat hemat" to "Ultra saver",
        "Sama dengan stream" to "Same as stream",
        "Bahasa" to "Language", "Ikuti sistem" to "Follow system",
        "Bahasa terjemahan lirik" to "Lyrics translation language",
        "Ikuti bahasa aplikasi" to "Follow app language",
        "Terjemahan" to "Translation", "Romanisasi" to "Romanization",
        "Cari lirik lagi" to "Search lyrics again", "Sinkron pas" to "In sync",
        "Memuat lirik…" to "Loading lyrics…",
        "Lirik tidak tersedia untuk lagu ini." to "Lyrics aren't available for this song.",
        "Kembali ke baris aktif" to "Back to current line",
        "Buka mode mobil" to "Open car mode", "Mode mobil" to "Car mode",
        "Hapus semua unduhan" to "Delete all downloads",
        "Hapus riwayat" to "Clear history", "Hapus playlist?" to "Delete playlist?",
        "Bagikan aplikasi" to "Share app", "Bagikan WaveList" to "Share WaveList",
        "Impor playlist Spotify / YouTube" to "Import Spotify / YouTube playlist",
        "Tempel link playlist di sini…" to "Paste playlist link here…",
        "Menyiapkan…" to "Preparing…", "Buang" to "Discard",
        "Izinkan akses lagu di HP" to "Allow access to songs on this phone",
        "Lagu terkait" to "Related songs", "Unduh" to "Download",
        "Sudah terunduh" to "Downloaded", "Sedang diunduh" to "Downloading",
        "Belum ada lagu terunduh" to "No downloaded songs yet",
        "Cadangan" to "Backup", "Tentang" to "About",
    )
    private val ZH = mapOf(
        "Beranda" to "首页", "Cari" to "搜索", "Playlist" to "播放列表",
        "Lokal" to "本地", "Unduhan" to "下载", "Pengaturan" to "设置",
        "Lirik" to "歌词", "Antrean" to "队列", "Terakhir diputar" to "最近播放",
        "Sering diputar" to "最常播放", "Playlist Bos" to "你的播放列表",
        "Mix Harian Untuk Bos" to "你的每日混搭", "Untuk Bos" to "为你推荐",
        "Lagu Disukai" to "喜欢的歌曲", "Putar semua" to "播放全部", "Acak" to "随机播放",
        "Cari lagu atau artis…" to "搜索歌曲或艺人…", "Cari lagu" to "搜索歌曲",
        "Cari di lagu HP…" to "搜索手机中的歌曲…",
        "Hentikan musik" to "停止音乐", "Sedang diputar" to "正在播放",
        "Berikutnya" to "接下来", "Tambah ke playlist" to "添加到播放列表",
        "Buat playlist baru" to "新建播放列表", "Nama playlist…" to "播放列表名称…",
        "Hapus" to "删除", "Batal" to "取消", "Batalkan" to "取消", "Tutup" to "关闭",
        "Buat" to "创建", "Pilih" to "选择", "Putar" to "播放", "Bagikan" to "分享",
        "Coba lagi" to "重试", "Impor" to "导入", "Ekspor" to "导出",
        "Statistik dengar" to "收听统计", "Sleep timer" to "睡眠定时器",
        "Akhir lagu ini" to "这首歌结束时", "Batalkan timer" to "取消定时器",
        "Pembaruan" to "更新", "Cek pembaruan" to "检查更新",
        "Cek pembaruan otomatis" to "自动检查更新",
        "Unduh & pasang" to "下载并安装", "Nanti" to "稍后",
        "Lewati versi ini" to "跳过此版本",
        "Kualitas stream" to "流媒体音质", "Kualitas unduhan" to "下载音质",
        "Tinggi" to "高", "Hemat" to "省流量", "Sangat hemat" to "极省流量",
        "Sama dengan stream" to "与流媒体相同",
        "Bahasa" to "语言", "Ikuti sistem" to "跟随系统",
        "Bahasa terjemahan lirik" to "歌词翻译语言",
        "Ikuti bahasa aplikasi" to "跟随应用语言",
        "Terjemahan" to "翻译", "Romanisasi" to "罗马字",
        "Cari lirik lagi" to "重新搜索歌词", "Sinkron pas" to "已同步",
        "Memuat lirik…" to "正在加载歌词…",
        "Lirik tidak tersedia untuk lagu ini." to "这首歌没有歌词。",
        "Kembali ke baris aktif" to "回到当前行",
        "Buka mode mobil" to "打开车载模式", "Mode mobil" to "车载模式",
        "Hapus semua unduhan" to "删除全部下载",
        "Hapus riwayat" to "清除历史", "Hapus playlist?" to "删除播放列表？",
        "Bagikan aplikasi" to "分享应用", "Bagikan WaveList" to "分享 WaveList",
        "Impor playlist Spotify / YouTube" to "导入 Spotify / YouTube 播放列表",
        "Tempel link playlist di sini…" to "在此粘贴播放列表链接…",
        "Menyiapkan…" to "准备中…", "Buang" to "丢弃",
        "Izinkan akses lagu di HP" to "允许访问手机中的歌曲",
        "Lagu terkait" to "相关歌曲", "Unduh" to "下载",
        "Sudah terunduh" to "已下载", "Sedang diunduh" to "正在下载",
        "Belum ada lagu terunduh" to "暂无下载的歌曲",
        "Cadangan" to "备份", "Tentang" to "关于",
    )
    /** Untuk script cek keys: jumlah entri tiap bahasa. */
    fun counts(): Pair<Int, Int> = EN.size to ZH.size
}

fun t(id: String): String = I18n.t(id)
