package com.ilwanlabs.wavelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test Android pertama WaveList (0.9.0): fungsi murni yang disentuh
 * Tahap 1+2. Algoritma Mix/shuffle/terjemahan sendiri diuji di core
 * Rust (golden test); di sini yang diuji logika Kotlin di sekitarnya.
 */
class PureLogicTest {

    // --- Ambang riwayat -------------------------------------------------

    @Test
    fun `riwayat tercatat sesudah 30 detik`() {
        assertFalse(shouldCountPlay(29_999, 240_000))
        assertTrue(shouldCountPlay(30_000, 240_000))
        assertTrue(shouldCountPlay(120_000, 240_000))
    }

    @Test
    fun `lagu pendek tercatat sesudah 50 persen durasi`() {
        assertFalse(shouldCountPlay(9_999, 20_000))
        assertTrue(shouldCountPlay(10_000, 20_000))
        // Durasi tidak diketahui: hanya ambang 30 detik yang berlaku.
        assertFalse(shouldCountPlay(29_999, 0))
        assertTrue(shouldCountPlay(30_000, 0))
    }

    @Test
    fun `skip cepat di bawah 10 detik`() {
        assertFalse(isQuickSkip(0))
        assertTrue(isQuickSkip(1))
        assertTrue(isQuickSkip(9_999))
        assertFalse(isQuickSkip(10_000))
    }

    // --- Sinyal skip ------------------------------------------------------

    @Test
    fun `sinyal skip terakumulasi dan yang sering diskip dikecualikan`() {
        val now = 1_000_000_000L
        var signals = emptyList<SkipSignal>()
        repeat(2) { signals = recordSkipSignal(signals, "a", now) }
        assertEquals(2, signals.first().count)
        assertTrue(skipExcludedIds(signals, now).isEmpty())
        signals = recordSkipSignal(signals, "a", now)
        assertEquals(setOf("a"), skipExcludedIds(signals, now))
        // Sesudah jendela eksklusi lewat, tidak lagi dikecualikan.
        val later = now + SKIP_EXCLUDE_WINDOW_MS + 1
        assertTrue(skipExcludedIds(signals, later).isEmpty())
    }

    @Test
    fun `penalti skip menurunkan bobot dan mengecualikan seed`() {
        val now = 1_000_000_000L
        assertEquals(10.0, applySkipPenalty(10.0, null, now)!!, 0.001)
        val once = SkipSignal("a", 1, now)
        assertTrue(applySkipPenalty(10.0, once, now)!! < 10.0)
        val often = SkipSignal("a", 3, now)
        assertNull(applySkipPenalty(10.0, often, now))
        // Skip lama: tidak dikecualikan, penalti lebih ringan.
        val old = SkipSignal("a", 3, now - SKIP_EXCLUDE_WINDOW_MS - 1)
        val penalized = applySkipPenalty(10.0, old, now)!!
        assertTrue(penalized in 1.0..10.0)
    }

    // --- Batas byte unduhan non-Range -------------------------------------

    @Test
    fun `tulis unduhan tidak melewati contentLength`() {
        assertEquals(100L, cappedWriteBytes(100, 0, 1_000))
        assertEquals(50L, cappedWriteBytes(100, 950, 1_000))
        assertEquals(0L, cappedWriteBytes(100, 1_000, 1_000))
        assertEquals(0L, cappedWriteBytes(100, 1_500, 1_000))
        // Tanpa batas diketahui: tulis sesuai permintaan chunk.
        assertEquals(100L, cappedWriteBytes(100, 500, null))
        assertEquals(0L, cappedWriteBytes(0, 0, 1_000))
    }

    // --- Mix: tanggal, umur, alasan ---------------------------------------

    @Test
    fun `kunci tanggal mix dan kemarin`() {
        assertTrue(isMixFresh("2026-12-21", "2026-12-21"))
        assertFalse(isMixFresh("2026-12-20", "2026-12-21"))
        assertEquals("2026-12-20", mixYesterdayKey("2026-12-21"))
        assertEquals("2026-12-31", mixYesterdayKey("2027-01-01"))
        assertEquals("", mixYesterdayKey("bukan-tanggal-xyz").let {
            // parse gagal tidak boleh crash; hasilnya tanggal apa pun
            // yang valid atau kosong — yang penting tidak melempar.
            if (it.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) "" else it
        })
    }

    @Test
    fun `umur seed mix dalam hari`() {
        val now = 100L * 86_400_000L
        assertEquals(0.0, mixAgeDays(0, now), 0.001)
        assertEquals(0.0, mixAgeDays(now, now), 0.001)
        assertEquals(30.0, mixAgeDays(now - 30L * 86_400_000L, now), 0.001)
        assertEquals(365.0, mixAgeDays(1, now + 10_000L * 86_400_000L), 0.001)
    }

    @Test
    fun `rng mix deterministik per seed tanggal`() {
        val a = MixRng(mixDateSeed("2026-12-21"))
        val b = MixRng(mixDateSeed("2026-12-21"))
        repeat(5) { assertEquals(a.nextDouble(), b.nextDouble(), 0.0) }
    }

    // --- Sembunyikan lagu/artis -------------------------------------------

    @Test
    fun `kunci artis tersembunyi ternormalisasi`() {
        assertEquals("hindia", hiddenArtistKey("Hindia, Feast"))
        assertEquals("the 1975", hiddenArtistKey("  The   1975 "))
        assertEquals("Hindia", hiddenArtistDisplay("Hindia, Feast"))
    }

    @Test
    fun `sembunyi dan tampilkan lagi artis`() {
        var state = HiddenState().hideArtist("Hindia, Feast")
        assertEquals(listOf("Hindia"), state.artists)
        // Sembunyi dua kali tidak menggandakan.
        state = state.hideArtist("hindia")
        assertEquals(1, state.artists.size)
        state = state.unhideArtist("HINDIA")
        assertTrue(state.artists.isEmpty())
    }

    // --- Hash lirik untuk cache terjemahan ---------------------------------

    @Test
    fun `hash baris lirik stabil dan peka isi`() {
        val lines = listOf("satu", "dua")
        assertEquals(lyricsLinesHash(lines), lyricsLinesHash(lines.toList()))
        assertTrue(lyricsLinesHash(lines) != lyricsLinesHash(listOf("satu", "tiga")))
    }
}
