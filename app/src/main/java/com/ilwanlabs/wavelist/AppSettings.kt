package com.ilwanlabs.wavelist

import android.content.Context
import android.os.SystemClock
import com.ilwanlabs.wavelist.core.AudioQuality

/**
 * Kualitas stream (mode hemat kuota, Tahap 5). Berlaku untuk resolve
 * berikutnya dan unduhan baru; lagu yang sudah terunduh tidak diubah.
 */
enum class StreamQuality(
    private val labelKey: String,
    private val descriptionKey: String,
    val core: AudioQuality,
) {
    HIGH(
        "Tinggi",
        "Suara terbaik, pemakaian data paling besar. Pilihan bawaan WaveList.",
        AudioQuality.HIGH,
    ),
    SAVER(
        "Hemat",
        "Pemakaian data kira-kira separuh, suara tetap jernih.",
        AudioQuality.SAVER,
    ),
    ULTRA_SAVER(
        "Sangat hemat",
        "Pemakaian data paling kecil — untuk jaringan atau kuota paling ketat.",
        AudioQuality.ULTRA_SAVER,
    );

    /** Label/deskripsi dalam bahasa UI aktif. */
    val label: String get() = t(labelKey)
    val description: String get() = t(descriptionKey)
}

/**
 * Pilihan tema tampilan (Tahap C). Bawaan GELAP: itu tampilan
 * WaveList selama ini, jadi pengguna lama tidak kaget berubah
 * sesudah pembaruan; Terang dan Ikuti sistem dipilih sendiri di
 * Pengaturan.
 */
enum class ThemeMode { DARK, LIGHT, SYSTEM }

/**
 * Samakan bahasa UI dari pengaturan tersimpan. Dipanggil widget,
 * notifikasi, dan service yang bisa hidup sebelum UI dibuka, supaya
 * teksnya mengikuti bahasa pilihan pengguna, bukan bawaan proses.
 */
fun syncUiLanguage(context: Context) {
    I18n.pref = SettingsStore(context).uiLanguage
}

/** Pengaturan equalizer yang disimpan persisten. */
data class EqSettings(
    val enabled: Boolean = false,
    /** Indeks preset perangkat; -1 = manual (slider band). */
    val presetIndex: Int = -1,
    /** Level per band dalam miliBel, urutan band perangkat. */
    val bandLevelsMb: List<Int> = emptyList(),
    val bassEnabled: Boolean = false,
    /** Kekuatan bass boost 0..1000 (skala BassBoost Android). */
    val bassStrength: Int = 500,
)

/** Pilihan durasi fade sleep timer (detik). */
val SLEEP_FADE_CHOICES = listOf(5, 10, 20)

/**
 * Pengaturan aplikasi (SharedPreferences): kualitas stream + equalizer.
 * Kecil dan dibaca sinkron saat service mulai, jadi bukan JSON file
 * seperti playlist/unduhan.
 */
class SettingsStore(context: Context) {
    private val prefs =
        context.getSharedPreferences("wavelist_settings", Context.MODE_PRIVATE)

    var quality: StreamQuality
        get() = runCatching {
            StreamQuality.valueOf(prefs.getString(KEY_QUALITY, null) ?: "")
        }.getOrDefault(StreamQuality.HIGH)
        set(value) {
            prefs.edit().putString(KEY_QUALITY, value.name).apply()
        }

    /**
     * Kualitas khusus unduhan; null = ikuti kualitas stream.
     * Hemat = file separuh ukuran = separuh waktu unduh di jaringan
     * lambat, dengan suara sedikit di bawah Tinggi.
     */
    var downloadQuality: StreamQuality?
        get() = prefs.getString(KEY_DOWNLOAD_QUALITY, null)?.let {
            runCatching { StreamQuality.valueOf(it) }.getOrNull()
        }
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_DOWNLOAD_QUALITY)
                else putString(KEY_DOWNLOAD_QUALITY, value.name)
            }.apply()
        }

    /**
     * Layar tetap menyala selama layar lirik terbuka (abaikan timeout
     * layar HP). Default ON atas permintaan pengguna; pilihan dimatikan
     * diingat. Hanya berlaku di layar lirik, bukan tab/player biasa.
     */
    var lyricsKeepScreenOn: Boolean
        get() = prefs.getBoolean(KEY_LYRICS_KEEP_SCREEN_ON, true)
        set(value) {
            prefs.edit().putBoolean(KEY_LYRICS_KEEP_SCREEN_ON, value).apply()
        }

    /**
     * Crossfade antar-lagu dalam detik (0-12, default 0 = perilaku lama
     * gapless tanpa tumpang-tindih). Dieksekusi PlaybackService dengan
     * player kedua; lihat komentar di sana untuk batas jujurnya.
     */
    var crossfadeSeconds: Int
        get() = prefs.getInt(KEY_CROSSFADE_SECONDS, 0).coerceIn(0, 12)
        set(value) {
            prefs.edit().putInt(KEY_CROSSFADE_SECONDS, value.coerceIn(0, 12)).apply()
        }

    /**
     * Durasi fade-out sleep timer dalam detik: 5/10/20, default 5
     * (perilaku lama). Dieksekusi PlaybackService, termasuk mode
     * "akhir lagu ini" (fade di detik-detik terakhir lagu).
     */
    var sleepFadeSeconds: Int
        get() = prefs.getInt(KEY_SLEEP_FADE_SECONDS, 5)
            .let { if (it in SLEEP_FADE_CHOICES) it else 5 }
        set(value) {
            val safe = if (value in SLEEP_FADE_CHOICES) value else 5
            prefs.edit().putInt(KEY_SLEEP_FADE_SECONDS, safe).apply()
        }

    /** Toggle terjemahan lirik ke Bahasa Indonesia (default mati). */
    var lyricsTranslate: Boolean
        get() = prefs.getBoolean(KEY_LYRICS_TRANSLATE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LYRICS_TRANSLATE, value).apply()
        }

    /** Toggle romanisasi lirik non-Latin (default mati). */
    var lyricsRomanize: Boolean
        get() = prefs.getBoolean(KEY_LYRICS_ROMANIZE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LYRICS_ROMANIZE, value).apply()
        }

    /** Offset sinkron lirik per lagu (ms, -10000..10000, default 0). */
    fun lyricsOffsetMs(videoId: String): Long =
        prefs.getLong("lyrics_offset_$videoId", 0L).coerceIn(-10_000L, 10_000L)

    fun setLyricsOffsetMs(videoId: String, offsetMs: Long) {
        prefs.edit().apply {
            if (offsetMs == 0L) remove("lyrics_offset_$videoId")
            else putLong("lyrics_offset_$videoId", offsetMs.coerceIn(-10_000L, 10_000L))
        }.apply()
    }

    /** Layar sambutan sudah pernah ditampilkan/ditutup pengguna. */
    var onboardingSeen: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_SEEN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ONBOARDING_SEEN, value).apply()
        }

    /**
     * Penjelasan izin notifikasi sudah pernah ditampilkan (sesudah
     * lagu pertama diputar). Sekali saja; jalur minta ulang yang
     * disengaja ada di Pengaturan.
     */
    var notificationPromptShown: Boolean
        get() = prefs.getBoolean(KEY_NOTIFICATION_PROMPT_SHOWN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFICATION_PROMPT_SHOWN, value).apply()
        }

    /** Tema tampilan persisten; bawaan gelap (lihat [ThemeMode]). */
    var themeMode: ThemeMode
        get() = runCatching {
            ThemeMode.valueOf(prefs.getString(KEY_THEME_MODE, null) ?: "")
        }.getOrDefault(ThemeMode.DARK)
        set(value) {
            prefs.edit().putString(KEY_THEME_MODE, value.name).apply()
        }

    var uiLanguage: String
        get() = prefs.getString("ui_language", "system") ?: "system"
        set(v) { prefs.edit().putString("ui_language", v).apply() }

    /** Bahasa tujuan terjemahan lirik: follow|id|en|zh|es|ja|ko. */
    var translationTarget: String
        get() = prefs.getString("translation_target", "follow") ?: "follow"
        set(v) { prefs.edit().putString("translation_target", v).apply() }

    fun loadEq(): EqSettings = EqSettings(
        enabled = prefs.getBoolean(KEY_EQ_ENABLED, false),
        presetIndex = prefs.getInt(KEY_EQ_PRESET, -1),
        bandLevelsMb = prefs.getString(KEY_EQ_BANDS, null)
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?: emptyList(),
        bassEnabled = prefs.getBoolean(KEY_BASS_ENABLED, false),
        bassStrength = prefs.getInt(KEY_BASS_STRENGTH, 500),
    )

    fun saveEq(eq: EqSettings) {
        prefs.edit()
            .putBoolean(KEY_EQ_ENABLED, eq.enabled)
            .putInt(KEY_EQ_PRESET, eq.presetIndex)
            .putString(KEY_EQ_BANDS, eq.bandLevelsMb.joinToString(","))
            .putBoolean(KEY_BASS_ENABLED, eq.bassEnabled)
            .putInt(KEY_BASS_STRENGTH, eq.bassStrength)
            .apply()
    }

    private companion object {
        const val KEY_QUALITY = "stream_quality"
        const val KEY_DOWNLOAD_QUALITY = "download_quality"
        const val KEY_EQ_ENABLED = "eq_enabled"
        const val KEY_EQ_PRESET = "eq_preset"
        const val KEY_EQ_BANDS = "eq_bands_mb"
        const val KEY_BASS_ENABLED = "bass_enabled"
        const val KEY_BASS_STRENGTH = "bass_strength"
        const val KEY_LYRICS_KEEP_SCREEN_ON = "lyrics_keep_screen_on"
        const val KEY_CROSSFADE_SECONDS = "crossfade_seconds"
        const val KEY_SLEEP_FADE_SECONDS = "sleep_fade_seconds"
        const val KEY_LYRICS_TRANSLATE = "lyrics_translate"
        const val KEY_LYRICS_ROMANIZE = "lyrics_romanize"
        const val KEY_ONBOARDING_SEEN = "onboarding_seen"
        const val KEY_NOTIFICATION_PROMPT_SHOWN = "notification_prompt_shown"
        const val KEY_THEME_MODE = "theme_mode"
    }
}

/**
 * Sleep timer (Tahap 5). Keadaan dipegang objek ini; yang mengeksekusi
 * (hitung mundur, fade volume, pause) adalah PlaybackService, jadi
 * timer tetap jalan walau UI ditutup — service foreground tetap hidup
 * selama musik bunyi. UI dan service satu proses, jadi keadaan dibaca
 * langsung tanpa IPC.
 */
object SleepTimer {
    /** Waktu habis (elapsedRealtime); 0 = tidak ada timer berdurasi. */
    @Volatile
    var endAtElapsedMs: Long = 0L
        private set

    /** Berhenti di akhir lagu yang sedang diputar. */
    @Volatile
    var endOfTrack: Boolean = false
        private set

    val active: Boolean
        get() = endOfTrack || endAtElapsedMs > SystemClock.elapsedRealtime()

    fun remainingMs(): Long =
        (endAtElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

    fun armMinutes(minutes: Int) {
        endOfTrack = false
        endAtElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L
        PlaybackService.instance?.refreshSleepTimer()
    }

    fun armEndOfTrack() {
        endAtElapsedMs = 0L
        endOfTrack = true
        PlaybackService.instance?.refreshSleepTimer()
    }

    fun cancel() {
        endAtElapsedMs = 0L
        endOfTrack = false
        PlaybackService.instance?.refreshSleepTimer()
    }

    /** Dipanggil service saat timer benar-benar habis. */
    fun clearFromService() {
        endAtElapsedMs = 0L
        endOfTrack = false
    }
}
