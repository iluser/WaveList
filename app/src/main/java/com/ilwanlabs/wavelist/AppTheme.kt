package com.ilwanlabs.wavelist

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Tema WaveList (Tahap C): gelap brand yang sudah ada + terang
 * lengkap, dipilih pengguna di Pengaturan (Gelap/Terang/Ikuti
 * sistem, persisten lewat SettingsStore.themeMode).
 *
 * Kedua skema diisi PENUH (semua token Material3), bukan hanya
 * primary/background: token yang tidak diisi jatuh ke warna dasar
 * Material (ungu) dan akan bocor di dialog, menu, chip, dan
 * container. Hijau brand #9BE15D tetap aksen di tema gelap; di tema
 * terang hijau yang sama terlalu pucat untuk teks/tombol di atas
 * putih (kontras ±1,5:1), jadi primary digelapkan ke hijau brand
 * yang sama keluarganya (#3F7A12, kontras ±5,2:1 di putih) dan
 * #9BE15D pindah ke primaryContainer/inversePrimary.
 */
internal val WaveListDarkColors = darkColorScheme(
    primary = Color(0xFF9BE15D),
    onPrimary = Color(0xFF10240A),
    primaryContainer = Color(0xFF2E4D16),
    onPrimaryContainer = Color(0xFFD9F2C2),
    inversePrimary = Color(0xFF3F7A12),
    secondary = Color(0xFF7FD1C0),
    onSecondary = Color(0xFF06302C),
    secondaryContainer = Color(0xFF14453E),
    onSecondaryContainer = Color(0xFFC7EFE6),
    tertiary = Color(0xFF8FD8F2),
    onTertiary = Color(0xFF07303E),
    tertiaryContainer = Color(0xFF16485C),
    onTertiaryContainer = Color(0xFFC9EEFA),
    background = Color(0xFF0C1210),
    onBackground = Color(0xFFE7F0E9),
    surface = Color(0xFF141C18),
    onSurface = Color(0xFFE7F0E9),
    surfaceVariant = Color(0xFF1E2A23),
    onSurfaceVariant = Color(0xFFA9BDB0),
    surfaceTint = Color(0xFF9BE15D),
    inverseSurface = Color(0xFFE7F0E9),
    inverseOnSurface = Color(0xFF1E2A23),
    error = Color(0xFFFFB4A2),
    onError = Color(0xFF5F1508),
    errorContainer = Color(0xFF7A271A),
    onErrorContainer = Color(0xFFFFDAD2),
    outline = Color(0xFF7E9184),
    outlineVariant = Color(0xFF3A4A3F),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF2B3830),
    surfaceDim = Color(0xFF0C1210),
    surfaceContainerLowest = Color(0xFF070B09),
    surfaceContainerLow = Color(0xFF111814),
    surfaceContainer = Color(0xFF17211B),
    surfaceContainerHigh = Color(0xFF212D25),
    surfaceContainerHighest = Color(0xFF2B3830),
)

internal val WaveListLightColors = lightColorScheme(
    primary = Color(0xFF3F7A12),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9F2C2),
    onPrimaryContainer = Color(0xFF1E3D0A),
    inversePrimary = Color(0xFF9BE15D),
    secondary = Color(0xFF0B6B5C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC7EFE6),
    onSecondaryContainer = Color(0xFF06302C),
    tertiary = Color(0xFF0E5E7A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC9EEFA),
    onTertiaryContainer = Color(0xFF07303E),
    background = Color(0xFFF7FAF5),
    onBackground = Color(0xFF141C16),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141C16),
    surfaceVariant = Color(0xFFE2EBE0),
    onSurfaceVariant = Color(0xFF44544A),
    surfaceTint = Color(0xFF3F7A12),
    inverseSurface = Color(0xFF24302A),
    inverseOnSurface = Color(0xFFE7F0E9),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF728176),
    outlineVariant = Color(0xFFC6D2C7),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDCE5DA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F6EF),
    surfaceContainer = Color(0xFFEBF2E9),
    surfaceContainerHigh = Color(0xFFE4EEE2),
    surfaceContainerHighest = Color(0xFFDEE9DC),
)

/** Skema ini gelap atau terang, dari luminansi latarnya. */
internal val ColorScheme.isDark: Boolean
    get() = background.luminance() < 0.5f

/**
 * Terapkan tema pilihan pengguna ke seluruh UI, termasuk ikon
 * status bar / navigation bar (gelap di tema terang supaya terbaca)
 * dan warna bilahnya mengikuti latar aplikasi. Di Android 15
 * warna bilah dipaksa transparan oleh sistem; penampilan ikonnya
 * tetap berlaku.
 */
@Composable
fun WaveListTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colors = if (dark) WaveListDarkColors else WaveListLightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            window.statusBarColor = colors.background.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = colors.background.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = colors, content = content)
}
