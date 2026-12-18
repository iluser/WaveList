#!/usr/bin/env python3
"""Probe logika Mix Harian (DailyMix.kt).

Tidak ada infra unit-test Android dan kotlinc tidak tersedia di VM,
jadi probe ini MEMIRROR persis logika murni DailyMix.kt: konstanta
bobot, formula kandidat seed, LCG MixRng (termasuk overflow 64-bit
signed Kotlin), sampling berbobot pickMixSeeds, round-robin
blendDailyMix, mixReason, dan cek kesegaran tanggal.

PENTING: ubah konstanta/formula di DailyMix.kt -> ubah juga di sini,
kalau tidak probe ini menguji algoritma yang sudah basi.

Jalankan: python3 scripts/probe-daily-mix.py
Keluar 0 bila semua asersi lolos.
"""

import sys

# --- Konstanta: sama persis dengan DailyMix.kt -----------------------------
MIX_SEED_COUNT = 5
MIX_MAX_SONGS = 28
MIX_POOL_SIZE = 30
MIX_WEIGHT_BASE = 1.0
MIX_WEIGHT_LIKED = 6.0
MIX_WEIGHT_PER_PLAY = 0.8
MIX_WEIGHT_PLAY_CAP = 20
MIX_WEIGHT_RECENT_MAX = 3.5
MIX_WEIGHT_RECENT_STEP = 0.35

MASK64 = (1 << 64) - 1


def to_signed64(value):
    value &= MASK64
    return value - (1 << 64) if value >= (1 << 63) else value


class Song:
    def __init__(self, video_id, title="", artist=""):
        self.video_id = video_id
        self.title = title
        self.artist = artist

    @property
    def is_local(self):
        return self.video_id.startswith("local:")


class HistoryEntry:
    def __init__(self, song, play_count, last_played_at):
        self.song = song
        self.play_count = play_count
        self.last_played_at = last_played_at


class Candidate:
    def __init__(self, song, weight, liked, play_count, last_played_at):
        self.song = song
        self.weight = weight
        self.liked = liked
        self.play_count = play_count
        self.last_played_at = last_played_at


def is_mix_fresh(mix_date, today_key):
    return mix_date == today_key


def mix_artist_key(artist, video_id):
    key = artist.split(",")[0].strip().lower()
    return key if key else f"id:{video_id}"


def mix_seed_candidates(history, liked_songs):
    liked_ids = {s.video_id for s in liked_songs}
    by_id = {}
    for rank, entry in enumerate(history):
        song = entry.song
        if song.is_local or not song.video_id:
            continue
        recent_bonus = max(0.0, MIX_WEIGHT_RECENT_MAX - rank * MIX_WEIGHT_RECENT_STEP)
        weight = (
            MIX_WEIGHT_BASE
            + (MIX_WEIGHT_LIKED if song.video_id in liked_ids else 0.0)
            + min(entry.play_count, MIX_WEIGHT_PLAY_CAP) * MIX_WEIGHT_PER_PLAY
            + recent_bonus
        )
        by_id[song.video_id] = Candidate(
            song, weight, song.video_id in liked_ids,
            entry.play_count, entry.last_played_at,
        )
    for song in liked_songs:
        if song.is_local or not song.video_id or song.video_id in by_id:
            continue
        by_id[song.video_id] = Candidate(
            song, MIX_WEIGHT_BASE + MIX_WEIGHT_LIKED, True, 0, 0,
        )
    return sorted(
        by_id.values(),
        key=lambda c: (-c.weight, -c.last_played_at, c.song.video_id),
    )


class MixRng:
    def __init__(self, seed):
        self.state = seed if seed != 0 else 0x2545F4914F6CDD1D

    def next_double(self):
        self.state = to_signed64(
            self.state * 6364136223846793005 + 1442695040888963407
        )
        return (self.state & MASK64) >> 11  # ushr 11, dibagi di bawah

    def next_unit(self):
        return self.next_double() / 9007199254740992.0  # 2^53


def mix_date_seed(date_key):
    hash_value = -3750763034362895579  # FNV-1a 64 offset basis (signed)
    for ch in date_key:
        hash_value = to_signed64(hash_value ^ ord(ch))
        hash_value = to_signed64(hash_value * 1099511628211)
    return hash_value


def pick_mix_seeds(candidates, count=MIX_SEED_COUNT, rng_seed=0,
                   weighted_shuffle=True):
    pool = list(candidates[:MIX_POOL_SIZE])
    rng = MixRng(rng_seed)
    picked = []
    used_artists = set()
    while len(picked) < count and pool:
        distinct = [
            c for c in pool
            if mix_artist_key(c.song.artist, c.song.video_id) not in used_artists
        ]
        choices = distinct if distinct else pool
        if not weighted_shuffle or len(choices) == 1:
            chosen = choices[0]
        else:
            total = sum(c.weight for c in choices)
            roll = rng.next_unit() * total
            chosen = choices[-1]
            for candidate in choices:
                roll -= candidate.weight
                if roll < 0.0:
                    chosen = candidate
                    break
        picked.append(chosen)
        used_artists.add(mix_artist_key(chosen.song.artist, chosen.song.video_id))
        pool.remove(chosen)
    return picked


def mix_reason(seed):
    who = seed.song.artist.split(",")[0].strip() or seed.song.title.strip() \
        or "lagu favorit Bos"
    if seed.liked:
        return f"karena Bos suka {who}"
    if seed.play_count >= 3:
        return f"karena Bos sering putar {who}"
    return f"karena Bos dengar {who}"


def blend_daily_mix(seeds, related_by_seed, known_ids, max_songs=MIX_MAX_SONGS):
    seed_ids = {s.song.video_id for s in seeds}
    out = []  # (song, reason)
    seen = set()

    def one_pass(allow_known):
        max_len = max((len(r) for r in related_by_seed), default=0)
        for i in range(max_len):
            for s in range(len(seeds)):
                if len(out) >= max_songs:
                    return
                if s >= len(related_by_seed) or i >= len(related_by_seed[s]):
                    continue
                song = related_by_seed[s][i]
                if not song.video_id or song.is_local:
                    continue
                if song.video_id in seed_ids or song.video_id in seen:
                    continue
                if not allow_known and song.video_id in known_ids:
                    continue
                seen.add(song.video_id)
                out.append((song, mix_reason(seeds[s])))

    one_pass(False)
    if len(out) < max_songs // 2:
        one_pass(True)
    return out


# --- Fixture + asersi --------------------------------------------------------

FAILURES = []


def check(name, condition, detail=""):
    if condition:
        print(f"PASS {name}")
    else:
        print(f"FAIL {name} {detail}")
        FAILURES.append(name)


def main():
    # Tanggal: segar hanya di hari yang sama.
    check("fresh-same-day", is_mix_fresh("2026-12-18", "2026-12-18"))
    check("stale-next-day", not is_mix_fresh("2026-12-18", "2026-12-19"))

    # Kandidat: bobot liked+playCount+terbaru, lokal dibuang, urutan benar.
    hindia = Song("a1", "Evaluasi", "Hindia")
    feast = Song("b1", "Nina", ".Feast")
    lokal = Song("local:42", "File HP", "Lokal")
    tulus = Song("c1", "Hati-Hati di Jalan", "Tulus")
    history = [
        HistoryEntry(feast, play_count=2, last_played_at=300),
        HistoryEntry(hindia, play_count=10, last_played_at=200),
        HistoryEntry(lokal, play_count=99, last_played_at=400),
    ]
    candidates = mix_seed_candidates(history, [hindia, tulus])
    ids = [c.song.video_id for c in candidates]
    check("local-excluded", "local:42" not in ids, str(ids))
    check("liked-only-included", "c1" in ids, str(ids))
    # Hindia: 1 + 6 (liked) + 10*0.8 + (3.5-0.35) = 18.15 -> teratas.
    check("weight-order", ids[0] == "a1", str(ids))
    hindia_c = next(c for c in candidates if c.song.video_id == "a1")
    check("weight-formula", abs(hindia_c.weight - 18.15) < 1e-9,
          str(hindia_c.weight))
    # Tulus liked saja: 1 + 6 = 7; Feast: 1 + 1.6 + 3.5 = 6.1.
    check("liked-beats-recent", ids.index("c1") < ids.index("b1"), str(ids))

    # Seed artis berbeda + deterministik per seed RNG.
    many_history = [
        HistoryEntry(Song(f"h{i}", f"Lagu {i}", "Hindia"),
                     play_count=20 - i, last_played_at=1000 - i)
        for i in range(6)
    ] + [
        HistoryEntry(Song(f"x{i}", f"Lain {i}", f"Artis {i}"),
                     play_count=5, last_played_at=500 - i)
        for i in range(6)
    ]
    pool = mix_seed_candidates(many_history, [])
    seeds_a = pick_mix_seeds(pool, rng_seed=mix_date_seed("2026-12-18"))
    seeds_b = pick_mix_seeds(pool, rng_seed=mix_date_seed("2026-12-18"))
    check("seed-count", len(seeds_a) == MIX_SEED_COUNT, str(len(seeds_a)))
    artists = [mix_artist_key(s.song.artist, s.song.video_id) for s in seeds_a]
    check("distinct-artists", len(set(artists)) == len(artists), str(artists))
    check(
        "deterministic-same-seed",
        [s.song.video_id for s in seeds_a]
        == [s.song.video_id for s in seeds_b],
    )
    # Tanpa shuffle: murni bobot, artis berbeda -> Hindia sekali saja.
    seeds_top = pick_mix_seeds(pool, weighted_shuffle=False)
    top_artists = [s.song.artist for s in seeds_top]
    check("top-weight-distinct", top_artists.count("Hindia") == 1,
          str(top_artists))
    check("top-weight-first", seeds_top[0].song.video_id == "h0",
          seeds_top[0].song.video_id)
    # Pool sempit satu artis: pass kedua mengizinkan artis sama.
    narrow = mix_seed_candidates(many_history[:3], [])
    check("narrow-pool-fills", len(pick_mix_seeds(narrow)) == 3)

    # Alasan per lagu.
    check("reason-liked", mix_reason(hindia_c) == "karena Bos suka Hindia")
    feast_c = next(c for c in candidates if c.song.video_id == "b1")
    check("reason-heard", mix_reason(feast_c) == "karena Bos dengar .Feast")
    often = Candidate(Song("z", "Judul", "Artis Z"), 9.0, False, 7, 0)
    check("reason-often", mix_reason(often) == "karena Bos sering putar Artis Z")

    # Blend round-robin: urutan selang-seling, dedup, seed dibuang,
    # lagu dikenal dilewati di pass pertama.
    seed1 = Candidate(Song("s1", "Seed 1", "Artis 1"), 10.0, True, 0, 0)
    seed2 = Candidate(Song("s2", "Seed 2", "Artis 2"), 9.0, False, 5, 0)
    related = [
        [Song("s1"), Song("r1"), Song("known1"), Song("r3")],
        [Song("r2"), Song("r1"), Song("r4"), Song("local:9")],
    ]
    blended = blend_daily_mix([seed1, seed2], related, {"known1", "s1", "s2"})
    blended_ids = [song.video_id for song, _ in blended]
    check("blend-round-robin", blended_ids[:2] == ["r2", "r1"]
          or blended_ids[:2] == ["r1", "r2"], str(blended_ids))
    # Persis: i=0 -> s1(seed,skip), r2; i=1 -> r1, r1(dup); i=2 -> known
    # (skip pass1), r4; i=3 -> r3, lokal(skip). Hasil < 14 -> pass 2
    # menambah known1 di akhir.
    check("blend-exact-order",
          blended_ids == ["r2", "r1", "r4", "r3", "known1"],
          str(blended_ids))
    check("blend-reasons",
          blended[0][1] == "karena Bos sering putar Artis 2"
          and blended[1][1] == "karena Bos suka Artis 1",
          str([r for _, r in blended]))

    # Cap 28 lagu.
    big_related = [
        [Song(f"a{i}") for i in range(40)],
        [Song(f"b{i}") for i in range(40)],
    ]
    capped = blend_daily_mix([seed1, seed2], big_related, set())
    check("blend-cap", len(capped) == MIX_MAX_SONGS, str(len(capped)))
    check("blend-cap-balanced",
          sum(1 for song, _ in capped if song.video_id.startswith("a")) == 14)

    # Seed tanggal beda -> seed RNG beda (mix berganti tiap hari).
    check("date-seed-differs",
          mix_date_seed("2026-12-18") != mix_date_seed("2026-12-19"))

    if FAILURES:
        print(f"\n{len(FAILURES)} GAGAL: {FAILURES}")
        return 1
    print("\nSemua probe Mix Harian lolos.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
