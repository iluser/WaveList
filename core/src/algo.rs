//! Algoritma murni Tahap 1+2 (kurasi radio, shuffle bag, bobot Mix,
//! blend Mix Harian, rencana chunk terjemahan). Semua fungsi di sini
//! deterministik dan tanpa jaringan supaya bisa diuji persis dan
//! dipakai bersama Android + desktop — menghapus duplikasi Kotlin/TS.

use std::collections::{HashMap, HashSet, VecDeque};

use crate::{first_artist, normalize, MixGroup, MixPick, Song, TranslationChunk};

/// Kunci artis ternormalisasi: artis pertama, tanpa akhiran " - Topic"
/// kanal YouTube. Artis kosong diberi kunci unik per lagu supaya lagu
/// tanpa artis tidak saling memblokir spacing/batas artis.
pub(crate) fn artist_key(song: &Song) -> String {
    let a = normalize(&first_artist(&song.artist));
    let a = a.strip_suffix(" topic").unwrap_or(&a).trim();
    if a.is_empty() {
        format!("id:{}", song.video_id)
    } else {
        a.to_string()
    }
}

/// Kata penanda versi/sampah judul: bukan bagian judul asli lagu.
/// Dipakai membuang segmen kurung, ekor " - ..."/" | ...", dan token
/// versi di ekor/awal judul saat membuat kunci judul.
const TITLE_JUNK_WORDS: &[&str] = &[
    "feat", "ft", "featuring", "official", "audio", "video", "lyric",
    "lyrics", "lirik", "remaster", "remastered", "visualizer", "mv",
    "hd", "4k", "8k", "explicit", "clean", "version", "ver", "live",
    "acoustic", "akustik", "remix", "sped", "slowed", "nightcore",
    "instrumental", "karaoke", "cover", "single", "album", "edit",
    "radio", "mono", "stereo", "ost", "soundtrack", "tiktok", "viral",
    "trending", "full", "song", "music", "reverb", "bass", "boosted",
    "8d", "ncs", "terjemahan", "translation",
];

fn title_segment_is_junk(segment: &str) -> bool {
    let norm = normalize(segment);
    !norm.is_empty()
        && norm
            .split_whitespace()
            .any(|w| TITLE_JUNK_WORDS.contains(&w))
}

/// Buang segmen kurung (...) / [...] / {...} yang berisi kata versi/
/// sampah (feat./official/cover/karaoke/live/remaster/dsb). Segmen
/// kurung yang merupakan bagian judul asli (mis. "(Part 2)") dipertahankan.
/// Semua segmen diperiksa, bukan berhenti di segmen pertama.
fn strip_junk_brackets(title: &str) -> String {
    let mut t = title.to_string();
    for (open, close) in [('(', ')'), ('[', ']'), ('{', '}')] {
        let mut from = 0usize;
        loop {
            let Some(rel) = t[from..].find(open) else { break };
            let i = from + rel;
            let Some(rel_j) = t[i..].find(close) else { break };
            let j = i + rel_j;
            if title_segment_is_junk(&t[i + 1..j]) {
                t.replace_range(i..=j, " ");
                from = i;
            } else {
                from = j + close.len_utf8();
            }
        }
    }
    t
}

/// Kunci judul ternormalisasi untuk dedup judul sama (beda penyanyi
/// tetap terhitung judul sama): segmen kurung sampah dibuang, ekor
/// feat./ft. dibuang, ekor " - ..."/" | ..." berisi kata versi
/// dibuang, token versi di awal/ekor dibuang, token berulang
/// berurutan dilipat ("Stecu Stecu" = "Stecu"), diakritik + kapital
/// dilipat lewat normalize. Judul yang sesudah dibersihkan kosong
/// diberi kunci unik per lagu supaya tidak saling memblokir.
pub(crate) fn title_key_of(title: &str, video_id: &str) -> String {
    let mut t = strip_junk_brackets(title);
    // Ekor feat./ft./featuring di luar kurung.
    let lower = t.to_lowercase();
    for marker in [" feat.", " feat ", " ft.", " ft ", " featuring "] {
        if let Some(i) = lower.find(marker) {
            t.truncate(i);
            break;
        }
    }
    // Ekor " - ..." / " | ..." berisi kata versi/sampah dibuang;
    // ekor lain (mis. " - Part 2") adalah bagian judul, dipertahankan.
    for sep in [" - ", " | ", " – ", " — "] {
        if let Some(i) = t.find(sep) {
            if title_segment_is_junk(&t[i + sep.len()..]) {
                t.truncate(i);
            }
        }
    }
    // Token versi kuat di ekor/awal saja yang dibuang sebagai token
    // lepas; kata lemah ("song", "radio", "single") hanya sampah
    // bila berada di segmen kurung/ekor pemisah, bukan judul asli
    // seperti "Love Song" atau "Single Ladies".
    const TAIL_WORDS: &[&str] = &[
        "live", "remix", "cover", "karaoke", "acoustic", "akustik",
        "instrumental", "nightcore", "slowed", "sped", "official",
        "audio", "video", "lyric", "lyrics", "lirik", "visualizer",
        "remaster", "remastered", "version", "ver", "edit", "viral",
        "tiktok", "trending", "reverb", "mv", "hd", "4k",
    ];
    const HEAD_WORDS: &[&str] = &["cover", "karaoke", "official", "dj"];
    let norm = normalize(&t);
    let mut tokens: Vec<&str> = norm.split_whitespace().collect();
    // Token versi di ekor: "Song Cover", "Song Official Audio",
    // "Song Sped Up", "Song Viral 2026" (tahun ekor ikut dibuang
    // hanya bila sebelumnya ada kata sampah).
    loop {
        if tokens.len() <= 1 {
            break;
        }
        let last = tokens[tokens.len() - 1];
        let is_year = last.len() == 4 && last.chars().all(|c| c.is_ascii_digit());
        if TAIL_WORDS.contains(&last)
            || last == "up"
            || (is_year
                && tokens.len() > 2
                && TAIL_WORDS.contains(&tokens[tokens.len() - 2]))
        {
            tokens.pop();
        } else {
            break;
        }
    }
    // Token versi di awal: "Cover Song", "Karaoke Song", "DJ Song"
    // (awalan genre DJ bukan judul asli lagu yang di-remix).
    while tokens.len() > 1 && HEAD_WORDS.contains(&tokens[0]) {
        tokens.remove(0);
    }
    // Lipat token berulang berurutan: "stecu stecu" -> "stecu".
    tokens.dedup();
    let key = tokens.join(" ");
    if key.is_empty() {
        format!("id:{video_id}")
    } else {
        key
    }
}

pub(crate) fn title_key(song: &Song) -> String {
    title_key_of(&song.title, &song.video_id)
}

pub(crate) fn song_dedup_key(song: &Song) -> String {
    format!("{}|{}", title_key(song), artist_key(song))
}

fn normalize_hidden_artist(name: &str) -> String {
    let a = normalize(&first_artist(name));
    a.strip_suffix(" topic").unwrap_or(&a).trim().to_string()
}

fn is_hidden_artist(song: &Song, hidden: &HashSet<String>) -> bool {
    if hidden.is_empty() {
        return false;
    }
    hidden.contains(&artist_key(song))
        || hidden.contains(&normalize_hidden_artist(&song.artist))
        || hidden.contains(&normalize(&song.artist))
}

/// Filter durasi kurasi: 1–10 menit; 0 = tidak diketahui, lolos.
fn duration_ok(duration_seconds: u32) -> bool {
    duration_seconds == 0 || (60..=600).contains(&duration_seconds)
}

// ---------------------------------------------------------------------------
// Pemilih terkurasi bersama (curate_songs + daily_mix_blend)
// ---------------------------------------------------------------------------

/// Item antrean pemilih: nilai + kunci artis + penanda lagu kemarin
/// (hanya relevan untuk Mix; kurasi radio selalu false).
struct PoolItem<T> {
    value: T,
    artist: String,
    title: String,
    yesterday: bool,
}

/// Pemilih greedy bertingkat:
/// 1. ketat — spacing artis sama >= 3 (tidak muncul di 2 posisi
///    sebelumnya) DAN maks 2 per artis dalam jendela 10 terakhir;
/// 2. longgarkan spacing, batas jendela tetap;
/// 3. longgarkan semua (daftar tetap terisi bila kandidat cukup).
/// Di tiap tingkat, lagu kemarin hanya boleh masuk bila hasil
/// sementara masih < limit/2 (memori Mix kemarin, tapi mix tidak
/// boleh kurus). Urutan kandidat adalah urutan prioritas: item yang
/// dilewati karena spacing dicoba lagi pada sapuan berikutnya dan
/// masuk belakangan, bukan dibuang.
struct Curator<T> {
    selected: Vec<T>,
    selected_artists: Vec<String>,
    selected_titles: Vec<String>,
    remaining: Vec<PoolItem<T>>,
}

impl<T> Curator<T> {
    fn new(remaining: Vec<PoolItem<T>>) -> Self {
        Curator {
            selected: Vec::new(),
            selected_artists: Vec::new(),
            selected_titles: Vec::new(),
            remaining,
        }
    }

    /// Lanjutkan dari pilihan yang sudah ada (pengisian bertahap
    /// sesudah pool ketat habis): spacing artis + judul terakhir
    /// pilihan sebelumnya tetap dihormati.
    fn continuing(
        selected: Vec<T>,
        selected_artists: Vec<String>,
        selected_titles: Vec<String>,
        remaining: Vec<PoolItem<T>>,
    ) -> Self {
        Curator { selected, selected_artists, selected_titles, remaining }
    }

    fn pass(
        &mut self,
        limit: usize,
        spacing: bool,
        window: bool,
        block_adjacent_title: bool,
        allow_yesterday: bool,
    ) {
        loop {
            let mut progress = false;
            let mut i = 0;
            while i < self.remaining.len() && self.selected.len() < limit {
                let item = &self.remaining[i];
                if item.yesterday && !allow_yesterday {
                    i += 1;
                    continue;
                }
                if spacing
                    && self.selected_artists.iter().rev().take(2).any(|a| a == &item.artist)
                {
                    i += 1;
                    continue;
                }
                // Judul sama tidak pernah berurutan selama masih ada
                // kandidat judul lain (pool longgar duplikat judul).
                if block_adjacent_title
                    && self.selected_titles.last() == Some(&item.title)
                {
                    i += 1;
                    continue;
                }
                if window
                    && self
                        .selected_artists
                        .iter()
                        .rev()
                        .take(9)
                        .filter(|a| *a == &item.artist)
                        .count()
                        >= 2
                {
                    i += 1;
                    continue;
                }
                let item = self.remaining.remove(i);
                self.selected_artists.push(item.artist);
                self.selected_titles.push(item.title);
                self.selected.push(item.value);
                progress = true;
            }
            if !progress || self.selected.len() >= limit {
                break;
            }
        }
    }

    /// [allow_adjacent_title] false = judul sama berurutan tidak
    /// pernah dipilih pada putaran ini; sisa pool dikembalikan
    /// supaya pemanggil bisa mencobanya lagi sesudah pool lain.
    fn run_parts(
        mut self,
        limit: usize,
        allow_adjacent_title: bool,
    ) -> (Vec<T>, Vec<String>, Vec<String>, Vec<PoolItem<T>>) {
        if limit == 0 {
            return (self.selected, self.selected_artists, self.selected_titles, self.remaining);
        }
        // Tingkat terakhir (judul sama berurutan diizinkan) hanya
        // tercapai bila semua kandidat tersisa berjudul sama dengan
        // lagu terakhir — antrean tidak kosong, lagu sama persis
        // (videoId sama) tetap tidak pernah masuk dua kali.
        let tiers: &[(bool, bool, bool)] = if allow_adjacent_title {
            &[(true, true, true), (false, true, true), (false, false, true), (false, false, false)]
        } else {
            &[(true, true, true), (false, true, true), (false, false, true)]
        };
        for &(spacing, window, block_title) in tiers {
            self.pass(limit, spacing, window, block_title, false);
            if self.selected.len() * 2 < limit {
                self.pass(limit, spacing, window, block_title, true);
            }
            if self.selected.len() >= limit {
                break;
            }
        }
        (self.selected, self.selected_artists, self.selected_titles, self.remaining)
    }
}

// ---------------------------------------------------------------------------
// Kurasi radio/antrean
// ---------------------------------------------------------------------------

/// Pool bertingkat menurut kunci judul:
/// - ketat: judul tidak sama dengan lagu pemicu/baru diputar
///   (exclude_songs) dan unik dalam batch;
/// - duplikat judul: judul sama dengan lagu lain dalam batch
///   (beda penyanyi), tapi bukan judul pemicu;
/// - judul pemicu: judul sama dengan pemicu/baru diputar.
/// Dua tingkat longgar hanya dipakai bila pool ketat menghasilkan
/// kurang dari batch minimum (3 lagu) — pemanggil radio diharapkan
/// mengambil kandidat dari seed lain dulu sebelum antrean kosong,
/// jadi batch ketat yang pendek dikembalikan apa adanya.
struct TierPools<T> {
    strict: Vec<PoolItem<T>>,
    dup_title: Vec<PoolItem<T>>,
    excluded_title: Vec<PoolItem<T>>,
}

fn build_tier_pools<T>(
    items: Vec<(T, Song, bool)>,
    exclude_songs: &[Song],
) -> TierPools<T> {
    let excluded_titles: HashSet<String> =
        exclude_songs.iter().map(title_key).collect();
    let mut seen_versions: HashSet<String> = HashSet::new();
    let mut seen_titles: HashSet<String> = HashSet::new();
    let mut pools = TierPools {
        strict: Vec::new(),
        dup_title: Vec::new(),
        excluded_title: Vec::new(),
    };
    for (value, song, yesterday) in items {
        // Versi lagu yang sama persis (judul + artis sama) tidak
        // pernah masuk dua kali, di tingkat mana pun.
        if !seen_versions.insert(song_dedup_key(&song)) {
            continue;
        }
        let item = PoolItem {
            value,
            artist: artist_key(&song),
            title: title_key(&song),
            yesterday,
        };
        if excluded_titles.contains(&item.title) {
            pools.excluded_title.push(item);
        } else if seen_titles.insert(item.title.clone()) {
            pools.strict.push(item);
        } else {
            pools.dup_title.push(item);
        }
    }
    pools
}

fn run_tier_pools<T>(pools: TierPools<T>, limit: usize) -> Vec<T> {
    if limit == 0 {
        return Vec::new();
    }
    let (mut selected, mut artists, mut titles, _) =
        Curator::new(pools.strict).run_parts(limit, true);
    // Batch minimum supaya refill radio tidak langsung kosong:
    // longgarkan bertahap (duplikat judul dulu, judul pemicu
    // terakhir) hanya sampai 3 lagu, bukan sampai limit — sisa
    // kebutuhan diisi pemanggil dari kandidat/seed lain. Judul
    // sama berurutan dihindari selama pool lain masih punya
    // judul berbeda; tingkat paling longgar hanya bila memang
    // tidak ada pilihan lain.
    let min_batch = limit.min(3);
    if selected.len() >= min_batch {
        return selected;
    }
    let mut dup = pools.dup_title;
    let mut excluded = pools.excluded_title;
    for allow_adjacent in [false, true] {
        for pool in [&mut dup, &mut excluded] {
            if selected.len() >= min_batch {
                return selected;
            }
            let taken = std::mem::take(pool);
            let (sel, art, tit, remaining) =
                Curator::continuing(selected, artists, titles, taken)
                    .run_parts(min_batch, allow_adjacent);
            selected = sel;
            artists = art;
            titles = tit;
            *pool = remaining;
        }
    }
    selected
}

pub(crate) fn curate_songs_impl(
    candidates: Vec<Song>,
    exclude_ids: &[String],
    exclude_songs: &[Song],
    hidden_ids: &[String],
    hidden_artists: &[String],
    limit: u32,
) -> Vec<Song> {
    let excluded: HashSet<&str> = exclude_ids
        .iter()
        .chain(hidden_ids.iter())
        .map(|s| s.as_str())
        .chain(exclude_songs.iter().map(|s| s.video_id.as_str()))
        .collect();
    let hidden: HashSet<String> = hidden_artists
        .iter()
        .map(|a| normalize_hidden_artist(a))
        .filter(|a| !a.is_empty())
        .collect();
    let mut seen_ids: HashSet<String> = HashSet::new();
    let mut items: Vec<(Song, Song, bool)> = Vec::new();
    for song in candidates {
        if song.video_id.is_empty() || excluded.contains(song.video_id.as_str()) {
            continue;
        }
        if is_hidden_artist(&song, &hidden) || !duration_ok(song.duration_seconds) {
            continue;
        }
        if !seen_ids.insert(song.video_id.clone()) {
            continue;
        }
        items.push((song.clone(), song, false));
    }
    run_tier_pools(build_tier_pools(items, exclude_songs), limit as usize)
}

/// Antrean konteks hasil pencarian: lagu terpilih dan lagu sebelum
/// dia dipertahankan apa adanya (urutan hasil cari), sisa sesudah
/// lagu terpilih dibuang yang berkunci judul sama dengan lagu
/// terpilih dan duplikat kunci judul sesamanya (versi judul sama
/// beda penyanyi tidak lagi berderet sesudahnya). Playlist buatan
/// pengguna TIDAK lewat fungsi ini.
pub(crate) fn search_queue_context_impl(
    songs: Vec<Song>,
    selected_index: usize,
) -> Vec<Song> {
    if songs.is_empty() {
        return songs;
    }
    let selected = selected_index.min(songs.len() - 1);
    let selected_title = title_key(&songs[selected]);
    let mut seen_titles: HashSet<String> = HashSet::new();
    seen_titles.insert(selected_title);
    let mut seen_ids: HashSet<String> =
        songs[..=selected].iter().map(|s| s.video_id.clone()).collect();
    let mut out: Vec<Song> = songs[..=selected].to_vec();
    for song in songs.into_iter().skip(selected + 1) {
        if !seen_ids.insert(song.video_id.clone()) {
            continue;
        }
        if !seen_titles.insert(title_key(&song)) {
            continue;
        }
        out.push(song);
    }
    out
}

// ---------------------------------------------------------------------------
// Shuffle bag
// ---------------------------------------------------------------------------

/// RNG deterministik kecil (SplitMix64): seed sama = urutan sama di
/// semua platform, tanpa dependensi rand.
struct Rng(u64);

impl Rng {
    fn next_u64(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    fn below(&mut self, n: usize) -> usize {
        (self.next_u64() % n as u64) as usize
    }
}

pub(crate) fn shuffle_bag_impl(songs: Vec<Song>, current_id: &str, seed: u64) -> Vec<Song> {
    let mut bag: Vec<Song> = songs
        .into_iter()
        .filter(|s| current_id.is_empty() || s.video_id != current_id)
        .collect();
    let mut rng = Rng(seed ^ 0xA076_1D64_78BD_642F);
    // Fisher–Yates: permutasi penuh (bag), bukan acak-satu-satu yang
    // bisa mengulang lagu yang baru diputar.
    for i in (1..bag.len()).rev() {
        let j = rng.below(i + 1);
        bag.swap(i, j);
    }
    // Kelompokkan per artis (urutan dalam kelompok = hasil acak di
    // atas), lalu susun ulang greedy supaya artis sama tidak beruntun
    // sebisa mungkin: artis dominan yang terancam terjebak di ekor
    // (sisa > separuh) diprioritaskan, selain itu pilihan acak
    // berbobot sisa lagu per artis.
    let mut groups: Vec<(String, VecDeque<Song>)> = Vec::new();
    for song in bag {
        let key = artist_key(&song);
        match groups.iter_mut().find(|(k, _)| *k == key) {
            Some((_, q)) => q.push_back(song),
            None => groups.push((key, VecDeque::from([song]))),
        }
    }
    let mut out: Vec<Song> = Vec::new();
    let mut prev_artist: Option<String> = None;
    loop {
        let total: usize = groups.iter().map(|(_, q)| q.len()).sum();
        if total == 0 {
            break;
        }
        let eligible: Vec<usize> = groups
            .iter()
            .enumerate()
            .filter(|(_, (k, q))| !q.is_empty() && Some(k) != prev_artist.as_ref())
            .map(|(i, _)| i)
            .collect();
        let eligible = if eligible.is_empty() {
            groups
                .iter()
                .enumerate()
                .filter(|(_, (_, q))| !q.is_empty())
                .map(|(i, _)| i)
                .collect::<Vec<_>>()
        } else {
            eligible
        };
        let max_count = eligible.iter().map(|&i| groups[i].1.len()).max().unwrap_or(0);
        let chosen = if max_count * 2 > total {
            let top: Vec<usize> = eligible
                .iter()
                .copied()
                .filter(|&i| groups[i].1.len() == max_count)
                .collect();
            top[rng.below(top.len())]
        } else {
            let weight_sum: usize = eligible.iter().map(|&i| groups[i].1.len()).sum();
            let mut roll = rng.below(weight_sum);
            let mut pick = *eligible.last().unwrap();
            for &i in &eligible {
                if roll < groups[i].1.len() {
                    pick = i;
                    break;
                }
                roll -= groups[i].1.len();
            }
            pick
        };
        let song = groups[chosen].1.pop_front().expect("kelompok tidak kosong");
        prev_artist = Some(groups[chosen].0.clone());
        out.push(song);
    }
    out
}

// ---------------------------------------------------------------------------
// Mix Harian: bobot seed + blend
// ---------------------------------------------------------------------------

/// Bobot seed Mix: basis 1 + liked 6 + playCount (maks 20) x 0,8,
/// dengan komponen playCount meluruh half-life 30 hari sejak terakhir
/// diputar. Basis + liked sengaja TIDAK meluruh: lagu disukai adalah
/// sinyal eksplisit, tidak boleh kalah selamanya oleh lagu lama yang
/// dulu sering diputar (masalah lama: 20x setahun lalu = ±17–20,5
/// mengalahkan liked belum diputar = 7; sekarang lagu itu turun ke
/// mendekati basisnya).
pub(crate) fn mix_seed_weight_impl(liked: bool, play_count: u32, age_days: f64) -> f64 {
    let age = if age_days.is_finite() { age_days.max(0.0) } else { 0.0 };
    let decay = 0.5f64.powf(age / 30.0);
    1.0 + if liked { 6.0 } else { 0.0 }
        + play_count.min(20) as f64 * 0.8 * decay
}

pub(crate) fn daily_mix_blend_impl(
    groups: Vec<MixGroup>,
    yesterday_ids: &[String],
    exclude_songs: &[Song],
    hidden_ids: &[String],
    hidden_artists: &[String],
    limit: u32,
) -> Vec<MixPick> {
    // Grup berbobot lebih besar diprioritaskan dalam urutan
    // round-robin (satu lagu per grup per putaran, grup terberat
    // duluan di tiap putaran).
    let mut order: Vec<usize> = (0..groups.len()).collect();
    order.sort_by(|&a, &b| {
        let wa = if groups[a].weight.is_finite() { groups[a].weight } else { 0.0 };
        let wb = if groups[b].weight.is_finite() { groups[b].weight } else { 0.0 };
        wb.partial_cmp(&wa).unwrap_or(std::cmp::Ordering::Equal)
    });
    let max_len = groups.iter().map(|g| g.songs.len()).max().unwrap_or(0);
    let mut sequence: Vec<MixPick> = Vec::new();
    for i in 0..max_len {
        for &g in &order {
            if let Some(song) = groups[g].songs.get(i) {
                sequence.push(MixPick {
                    song: song.clone(),
                    reason_key: groups[g].reason_key.clone(),
                    reason_artist: groups[g].reason_artist.clone(),
                });
            }
        }
    }
    let yesterday: HashSet<&str> = yesterday_ids.iter().map(|s| s.as_str()).collect();
    let hidden_id_set: HashSet<&str> = hidden_ids.iter().map(|s| s.as_str()).collect();
    let hidden: HashSet<String> = hidden_artists
        .iter()
        .map(|a| normalize_hidden_artist(a))
        .filter(|a| !a.is_empty())
        .collect();
    let exclude_ids: HashSet<&str> =
        exclude_songs.iter().map(|s| s.video_id.as_str()).collect();
    let mut seen_ids: HashSet<String> = HashSet::new();
    let mut items: Vec<(MixPick, Song, bool)> = Vec::new();
    for pick in sequence {
        let song = &pick.song;
        if song.video_id.is_empty()
            || hidden_id_set.contains(song.video_id.as_str())
            || exclude_ids.contains(song.video_id.as_str())
        {
            continue;
        }
        if is_hidden_artist(song, &hidden) || !duration_ok(song.duration_seconds) {
            continue;
        }
        if !seen_ids.insert(song.video_id.clone()) {
            continue;
        }
        let was_yesterday = yesterday.contains(song.video_id.as_str());
        items.push((pick.clone(), song.clone(), was_yesterday));
    }
    // Judul sama dengan seed Mix / duplikat judul dalam batch
    // ditolak pool ketat (lihat build_tier_pools).
    run_tier_pools(build_tier_pools(items, exclude_songs), limit as usize)
}

// ---------------------------------------------------------------------------
// Rencana chunk terjemahan
// ---------------------------------------------------------------------------

/// Dedup baris unik (chorus diterjemahkan sekali), lalu kemas baris
/// unik berurutan kemunculan pertama ke chunk <= 480 char (termasuk
/// pemisah \n) dan <= 24 baris unik. Baris kosong dilewati. Satu
/// baris yang sendirian melebihi 480 char tetap jadi chunk sendiri
/// (memotongnya merusak kesejajaran baris).
///
/// `indices` = SEMUA indeks kemunculan baris-baris unik chunk itu,
/// dikelompokkan per baris unik mengikuti urutan baris di `text`:
/// pemanggil memetakan hasil baris ke-i ke indeks-indeksnya lewat
/// teks sumber (lines[idx] sama dengan baris unik ke-i).
pub(crate) fn plan_translation_chunks_impl(lines: &[String]) -> Vec<TranslationChunk> {
    let mut order: Vec<String> = Vec::new();
    let mut occurrences: HashMap<String, Vec<u32>> = HashMap::new();
    for (i, line) in lines.iter().enumerate() {
        if line.trim().is_empty() {
            continue;
        }
        match occurrences.get_mut(line) {
            Some(idxs) => idxs.push(i as u32),
            None => {
                occurrences.insert(line.clone(), vec![i as u32]);
                order.push(line.clone());
            }
        }
    }
    let mut chunks: Vec<TranslationChunk> = Vec::new();
    let mut current: Vec<String> = Vec::new();
    let mut current_chars = 0usize;
    let flush = |current: &mut Vec<String>, chunks: &mut Vec<TranslationChunk>| {
        if current.is_empty() {
            return;
        }
        let mut indices: Vec<u32> = Vec::new();
        for text in current.iter() {
            if let Some(idxs) = occurrences.get(text) {
                indices.extend(idxs.iter().copied());
            }
        }
        chunks.push(TranslationChunk { indices, text: current.join("\n") });
        current.clear();
    };
    for line in order {
        let len = line.chars().count();
        let added = len + if current.is_empty() { 0 } else { 1 };
        if !current.is_empty() && (current_chars + added > 480 || current.len() >= 24) {
            flush(&mut current, &mut chunks);
            current_chars = 0;
        }
        current_chars += len + if current.is_empty() { 0 } else { 1 };
        current.push(line);
    }
    flush(&mut current, &mut chunks);
    chunks
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk(id: &str, title: &str, artist: &str, dur: u32) -> Song {
        Song {
            video_id: id.to_string(),
            title: title.to_string(),
            artist: artist.to_string(),
            album: None,
            duration_seconds: dur,
            thumbnail_url: None,
        }
    }

    #[test]
    fn curate_dedup_filter_dan_sembunyi() {
        let cands = vec![
            mk("a", "Teh Hijau", "Tulus", 224),
            mk("a", "Teh Hijau", "Tulus", 224),                 // videoId sama
            mk("b", "Teh Hijau (Official Audio)", "Tulus - Topic", 224), // versi sama
            mk("c", "Teh Hijau - Live", "Tulus", 260),          // versi live = lagu sama
            mk("d", "Pendek", "Tulus", 30),                     // < 60 dtk
            mk("e", "Panjang", "Tulus", 3600),                  // > 600 dtk
            mk("f", "Pas Bawah", "Hindia", 60),
            mk("g", "Pas Atas", "Hindia", 600),
            mk("h", "Tanpa Durasi", "Hindia", 0),               // unknown lolos
            mk("i", "Dikecualikan", "Hindia", 200),
            mk("j", "Disembunyikan", "Hindia", 200),
            mk("k", "Artis Sembunyi", "Raisa", 200),
        ];
        let out = curate_songs_impl(
            cands,
            &["i".to_string()],
            &[],
            &["j".to_string()],
            &["raisa".to_string()],
            25,
        );
        let ids: Vec<&str> = out.iter().map(|s| s.video_id.as_str()).collect();
        assert_eq!(ids.len(), 4, "hasil: {ids:?}");
        for want in ["a", "f", "g", "h"] {
            assert!(ids.contains(&want), "{want} hilang dari {ids:?}");
        }
        assert_eq!(curate_songs_impl(vec![mk("x", "X", "A", 200)], &[], &[], &[], &[], 0).len(), 0);
    }

    #[test]
    fn curate_spacing_dan_batas_artis() {
        // Kandidat didominasi satu artis di depan (pola related YTM).
        let mut cands: Vec<Song> = (0..6)
            .map(|i| mk(&format!("a{i}"), &format!("Lagu A{i}"), "Artis A", 200))
            .collect();
        for (artist, tag) in [("Artis B", "b"), ("Artis C", "c"), ("Artis D", "d"), ("Artis E", "e")] {
            for i in 0..4 {
                cands.push(mk(&format!("{tag}{i}"), &format!("Lagu {tag}{i}"), artist, 200));
            }
        }
        let out = curate_songs_impl(cands, &[], &[], &[], &[], 10);
        assert_eq!(out.len(), 10);
        // Spacing >= 3: artis sama tidak muncul di 2 posisi sebelumnya.
        for i in 0..out.len() {
            for j in i.saturating_sub(2)..i {
                assert_ne!(out[i].artist, out[j].artist, "spacing dilanggar di {i}");
            }
        }
        // Maks 2 per artis dalam jendela 10 mana pun.
        for w in out.windows(10) {
            for artist in ["Artis A", "Artis B", "Artis C", "Artis D", "Artis E"] {
                assert!(w.iter().filter(|s| s.artist == artist).count() <= 2);
            }
        }
        // Kandidat sempit tetap mengisi (relaksasi bertingkat).
        let narrow: Vec<Song> = (0..5)
            .map(|i| mk(&format!("n{i}"), &format!("N{i}"), "Satu Artis", 200))
            .collect();
        assert_eq!(curate_songs_impl(narrow, &[], &[], &[], &[], 5).len(), 5);
    }

    #[test]
    fn shuffle_bag_permutasi_deterministik_tanpa_beruntun() {
        let mut songs: Vec<Song> = Vec::new();
        for (artist, tag) in [("A", "a"), ("B", "b"), ("C", "c"), ("D", "d")] {
            for i in 0..3 {
                songs.push(mk(&format!("{tag}{i}"), &format!("Lagu {tag}{i}"), artist, 200));
            }
        }
        let out1 = shuffle_bag_impl(songs.clone(), "a0", 42);
        let out2 = shuffle_bag_impl(songs.clone(), "a0", 42);
        let ids1: Vec<&str> = out1.iter().map(|s| s.video_id.as_str()).collect();
        let ids2: Vec<&str> = out2.iter().map(|s| s.video_id.as_str()).collect();
        assert_eq!(ids1, ids2, "seed sama harus urutan sama");
        assert_eq!(out1.len(), 11, "current dikeluarkan, sisanya semua");
        assert!(!ids1.contains(&"a0"));
        let mut sorted = ids1.clone();
        sorted.sort();
        sorted.dedup();
        assert_eq!(sorted.len(), 11, "permutasi tanpa pengulangan");
        for w in out1.windows(2) {
            assert_ne!(w[0].artist, w[1].artist, "artis sama beruntun: {ids1:?}");
        }
        // Seed beda (hampir pasti) urutan beda.
        let out3 = shuffle_bag_impl(songs.clone(), "a0", 43);
        assert_ne!(ids1, out3.iter().map(|s| s.video_id.as_str()).collect::<Vec<_>>());
        // Current tidak ada di daftar: semua ikut. Semua seartis: tetap permutasi.
        assert_eq!(shuffle_bag_impl(songs.clone(), "zzz", 1).len(), 12);
        let same: Vec<Song> = (0..4).map(|i| mk(&format!("s{i}"), "S", "A", 200)).collect();
        assert_eq!(shuffle_bag_impl(same, "", 7).len(), 4);
        assert!(shuffle_bag_impl(vec![], "a", 1).is_empty());
    }

    #[test]
    fn mix_seed_weight_decay_half_life() {
        assert_eq!(mix_seed_weight_impl(false, 0, 0.0), 1.0);
        assert_eq!(mix_seed_weight_impl(true, 0, 0.0), 7.0);
        assert!((mix_seed_weight_impl(false, 20, 0.0) - 17.0).abs() < 1e-9);
        // Half-life 30 hari: komponen playCount separuh di hari ke-30.
        assert!((mix_seed_weight_impl(false, 20, 30.0) - 9.0).abs() < 1e-9);
        assert!((mix_seed_weight_impl(false, 20, 60.0) - 5.0).abs() < 1e-9);
        // Setahun: lagu dulu-sering-diputar tidak lagi mengalahkan liked.
        assert!(mix_seed_weight_impl(false, 20, 365.0) < mix_seed_weight_impl(true, 0, 365.0));
        // Cap playCount 20; umur negatif/NaN diperlakukan 0.
        assert_eq!(mix_seed_weight_impl(false, 100, 0.0), mix_seed_weight_impl(false, 20, 0.0));
        assert_eq!(mix_seed_weight_impl(false, 5, -10.0), mix_seed_weight_impl(false, 5, 0.0));
        assert_eq!(mix_seed_weight_impl(false, 5, f64::NAN), mix_seed_weight_impl(false, 5, 0.0));
    }

    fn group(songs: Vec<Song>, reason_key: &str, reason_artist: &str, weight: f64) -> MixGroup {
        MixGroup {
            songs,
            reason_key: reason_key.to_string(),
            reason_artist: reason_artist.to_string(),
            weight,
        }
    }

    #[test]
    fn blend_round_robin_berbobot_dedup_dan_alasan() {
        let low = group(
            vec![mk("l1", "Low Satu", "Artis L", 200), mk("l2", "Low Dua", "Artis L", 200)],
            "heard", "Artis L", 1.0,
        );
        let high = group(
            vec![
                mk("h1", "High Satu", "Artis H", 200),
                mk("l1", "Low Satu", "Artis L", 200), // duplikat lintas grup
                mk("h2", "High Dua", "Artis H", 200),
            ],
            "liked", "Artis H", 10.0,
        );
        let out = daily_mix_blend_impl(vec![low, high], &[], &[], &[], &[], 10);
        let ids: Vec<&str> = out.iter().map(|p| p.song.video_id.as_str()).collect();
        // Grup berat duluan tiap putaran; duplikat hanya sekali.
        assert_eq!(ids.first(), Some(&"h1"), "hasil: {ids:?}");
        assert_eq!(ids.iter().filter(|id| **id == "l1").count(), 1);
        assert_eq!(out.len(), 4);
        assert_eq!(out[0].reason_key, "liked");
        assert_eq!(out[0].reason_artist, "Artis H");
    }

    #[test]
    fn blend_memori_kemarin_dan_sembunyi() {
        let mk_group = |tag: &str, artist: &str, n: usize| {
            group(
                (0..n)
                    .map(|i| mk(&format!("{tag}{i}"), &format!("Lagu {tag}{i}"), artist, 200))
                    .collect(),
                "heard", artist, 5.0,
            )
        };
        // Cukup lagu baru: lagu kemarin tidak masuk sama sekali.
        let groups = vec![mk_group("a", "Artis A", 6), mk_group("b", "Artis B", 6),
                          mk_group("c", "Artis C", 6), mk_group("d", "Artis D", 6)];
        let yesterday: Vec<String> = vec!["a0".into(), "b0".into(), "c0".into()];
        let out = daily_mix_blend_impl(groups.clone(), &yesterday, &[], &[], &[], 12);
        assert_eq!(out.len(), 12);
        assert!(out.iter().all(|p| !yesterday.contains(&p.song.video_id)));
        // Lagu baru sedikit (< limit/2): kemarin boleh masuk belakangan.
        let few = vec![group(
            vec![mk("baru", "Baru", "Artis A", 200),
                 mk("kemarin1", "Kemarin Satu", "Artis B", 200),
                 mk("kemarin2", "Kemarin Dua", "Artis C", 200)],
            "heard", "Artis A", 5.0,
        )];
        let out = daily_mix_blend_impl(
            few,
            &["kemarin1".to_string(), "kemarin2".to_string()],
            &[], &[], &[], 10,
        );
        let ids: Vec<&str> = out.iter().map(|p| p.song.video_id.as_str()).collect();
        assert_eq!(ids, vec!["baru", "kemarin1", "kemarin2"]);
        // Hidden tidak pernah masuk, termasuk lewat jalur kemarin.
        let out = daily_mix_blend_impl(
            groups,
            &yesterday,
            &[],
            &["a1".to_string()],
            &["Artis B".to_string()],
            12,
        );
        assert!(out.iter().all(|p| p.song.video_id != "a1" && p.song.artist != "Artis B"));
    }

    #[test]
    fn title_key_normalisasi_versi_dan_diakritik() {
        let key = |t: &str| title_key_of(t, "x");
        // Versi judul sama beda penyanyi -> kunci sama.
        for variant in [
            "Stecu Stecu",
            "STECU",
            "Stecu (Official Music Video)",
            "Stecu [Cover]",
            "Stecu - Karaoke",
            "Stecu feat. Seseorang",
            "Stecu (feat. Seseorang) [Official Audio]",
            "DJ Stecu Stecu",
            "Stecu Stecu Viral 2026",
            "Cover Stecu",
            "Stecu - Live at Jakarta",
            "Stecu (Remastered 2024)",
            "Stecu | Lirik",
        ] {
            assert_eq!(key(variant), "stecu", "{variant}");
        }
        // Diakritik + kapital dilipat.
        assert_eq!(key("Café del Mar"), key("CAFE DEL MAR"));
        assert_eq!(key("Señorita"), "senorita");
        assert_eq!(key("Crème Brûlée"), "creme brulee");
        // Kata lemah bukan sampah sebagai judul asli.
        assert_eq!(key("Love Song"), "love song");
        assert_eq!(key("Single Ladies"), "single ladies");
        assert_eq!(key("Live Forever"), "live forever");
        // Kurung bagian judul dipertahankan.
        assert_eq!(key("Halo (Part 2)"), "halo part 2");
        assert_ne!(key("Halo (Part 2)"), key("Halo"));
        // Judul beda yang mengandung kata sama tetap beda.
        assert_ne!(key("Dia Stecu Padahal Suka"), key("Stecu"));
        // Judul kosong/sampah semua: kunci unik per lagu.
        assert_eq!(title_key_of("(Official Audio)", "abc"), "id:abc");
        assert_ne!(title_key_of("", "a"), title_key_of("", "b"));
    }

    #[test]
    fn search_queue_context_buang_judul_sama_sesudah_pilihan() {
        let results = vec![
            mk("0", "Lagu Pembuka", "Artis 0", 200),
            mk("1", "Stecu Stecu", "Faris Adam", 224),
            mk("2", "Stecu", "Sela Joe", 260),
            mk("3", "Stecu Stecu (Cover)", "Maman Fvndy", 213),
            mk("4", "Dia Stecu Padahal Suka", "Reza Basudara", 230),
            mk("5", "Tabola Bale", "Silet Open Up", 200),
            mk("6", "Tabola Bale - Live", "Penyanyi Lain", 210),
            mk("7", "Ngapain Repot", "Toton Caribo", 200),
        ];
        let queue = search_queue_context_impl(results.clone(), 1);
        let ids: Vec<&str> = queue.iter().map(|s| s.video_id.as_str()).collect();
        // Sebelum + terpilih utuh; sesudahnya judul sama dengan
        // terpilih dan duplikat judul sesamanya dibuang, urutan lain tetap.
        assert_eq!(ids, vec!["0", "1", "4", "5", "7"]);
        // Pilihan di awal: tidak ada judul sama berderet sesudahnya.
        let queue = search_queue_context_impl(results, 0);
        let keys: Vec<String> = queue.iter().skip(1).map(title_key).collect();
        let mut uniq = keys.clone();
        uniq.sort();
        uniq.dedup();
        assert_eq!(keys.len(), uniq.len());
        assert!(search_queue_context_impl(vec![], 0).is_empty());
    }

    #[test]
    fn curate_tolak_judul_pemicu_dan_duplikat_judul() {
        let trigger = mk("seed", "Stecu Stecu", "Faris Adam", 224);
        let mut cands = vec![
            mk("c1", "Stecu", "Sela Joe", 260),
            mk("c2", "Stecu Stecu (Cover)", "Maman Fvndy", 213),
            mk("a", "Tabola Bale", "Silet Open Up", 200),
            mk("b", "Tabola Bale", "Penyanyi Lain", 200),
            mk("c", "Ngapain Repot", "Toton Caribo", 200),
            mk("d", "Body Pata Pata", "Faris Adam", 200),
            mk("e", "Dola", "Angga Dermawan", 200),
        ];
        let out = curate_songs_impl(
            cands.clone(), &[], std::slice::from_ref(&trigger), &[], &[], 20,
        );
        let ids: Vec<&str> = out.iter().map(|s| s.video_id.as_str()).collect();
        assert!(!ids.contains(&"c1") && !ids.contains(&"c2"), "judul pemicu lolos: {ids:?}");
        assert_eq!(ids.iter().filter(|id| **id == "a" || **id == "b").count(), 1);
        assert_eq!(out.len(), 4, "hasil: {ids:?}");
        // Kandidat habis (semua judul pemicu): antrean tidak kosong,
        // lagu sama persis tidak pernah masuk, judul sama tidak
        // berurutan selama ada judul lain di pool longgar.
        cands.retain(|s| s.video_id.starts_with('c') && s.video_id.len() == 2);
        cands.push(mk("x", "Lain Sendiri", "Artis X", 200));
        cands.push(mk("x2", "Lain Sendiri", "Artis Y", 200));
        let out = curate_songs_impl(
            cands, &[], std::slice::from_ref(&trigger), &[], &[], 20,
        );
        assert_eq!(out.len(), 3, "batch minimum longgar: {:?}", out.iter().map(|s| &s.video_id).collect::<Vec<_>>());
        assert!(out.iter().all(|s| s.video_id != "seed"));
        for w in out.windows(2) {
            assert_ne!(title_key(&w[0]), title_key(&w[1]), "judul sama berurutan");
        }
        // Semua kandidat judul pemicu saja: tetap terisi (beda
        // penyanyi), tidak kosong.
        let only = vec![
            mk("c1", "Stecu", "Sela Joe", 260),
            mk("c2", "Stecu Stecu", "Maman Fvndy", 213),
        ];
        let out = curate_songs_impl(only, &[], &[trigger], &[], &[], 20);
        assert_eq!(out.len(), 2);
    }

    #[test]
    fn blend_tolak_judul_seed_dan_duplikat_judul() {
        let seed = mk("seed", "Stecu Stecu", "Faris Adam", 224);
        let g = group(
            vec![
                mk("c1", "Stecu", "Sela Joe", 260),
                mk("a", "Tabola Bale", "Silet Open Up", 200),
                mk("b", "Tabola Bale (Cover)", "Penyanyi Lain", 200),
                mk("c", "Ngapain Repot", "Toton Caribo", 200),
                mk("d", "Dola", "Angga Dermawan", 200),
            ],
            "liked", "Faris Adam", 10.0,
        );
        let out = daily_mix_blend_impl(vec![g], &[], &[seed], &[], &[], 28);
        let ids: Vec<&str> = out.iter().map(|p| p.song.video_id.as_str()).collect();
        assert!(!ids.contains(&"c1"), "judul seed lolos: {ids:?}");
        assert_eq!(ids.iter().filter(|id| **id == "a" || **id == "b").count(), 1);
        assert_eq!(out.len(), 3);
    }

    #[test]
    fn plan_chunks_dedup_dan_batas() {
        let lines: Vec<String> = vec![
            "chorus baris".into(), "verse satu".into(), "".into(),
            "chorus baris".into(), "verse dua".into(), "chorus baris".into(),
        ];
        let chunks = plan_translation_chunks_impl(&lines);
        assert_eq!(chunks.len(), 1);
        assert_eq!(chunks[0].text, "chorus baris\nverse satu\nverse dua");
        // Semua indeks kemunculan, dikelompokkan per baris unik.
        assert_eq!(chunks[0].indices, vec![0, 3, 5, 1, 4]);
        // Batas 24 baris unik per chunk.
        let many: Vec<String> = (0..30).map(|i| format!("baris {i}")).collect();
        let chunks = plan_translation_chunks_impl(&many);
        assert_eq!(chunks.len(), 2);
        assert_eq!(chunks[0].text.lines().count(), 24);
        assert_eq!(chunks[1].text.lines().count(), 6);
        // Batas 480 char termasuk pemisah.
        let long: Vec<String> = (0..10).map(|i| format!("{i}{}", "x".repeat(99))).collect();
        let chunks = plan_translation_chunks_impl(&long);
        for c in &chunks {
            assert!(c.text.chars().count() <= 480, "chunk {} char", c.text.chars().count());
        }
        assert_eq!(chunks.iter().map(|c| c.indices.len()).sum::<usize>(), 10);
        // Satu baris raksasa: chunk sendiri, tidak dipotong.
        let giant = vec!["y".repeat(600), "pendek".to_string()];
        let chunks = plan_translation_chunks_impl(&giant);
        assert_eq!(chunks.len(), 2);
        assert_eq!(chunks[0].text.chars().count(), 600);
        assert!(plan_translation_chunks_impl(&[]).is_empty());
        assert!(plan_translation_chunks_impl(&["  ".to_string()]).is_empty());
    }
}
