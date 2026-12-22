#!/usr/bin/env python3
"""Cek konsistensi bahasa Android WaveList.

1. Semua kunci t("...")/tf("...", ...) di app/ harus ada di kamus EN
   dan ZH (I18n.kt) — termasuk t() di dalam I18n.kt sendiri
   (localizedError) dan labelKey enum dinamis (DYNAMIC_KEYS) yang
   diterjemahkan lewat t(labelKey). Kamus EN dan ZH harus sama persis
   kuncinya.
2. Audit string hardcoded berbahasa Indonesia di luar kamus: literal
   yang mengandung kata penanda Indonesia tapi tidak dibungkus t()/tf().
   Nama lagu/artis/playlist user, kunci JSON, URL, dan komentar tidak
   dihitung. Jalankan dengan --strict untuk gagal bila audit tidak nol.
3. Audit kata/jargon terlarang di string UI (kunci kamus = teks ID):
   sapaan "Bos", kode HTTP, nama klien internal, checksum/sertifikat,
   "rate limit", "link" (pakai "tautan"), istilah Inggris yang sudah
   ada padanan bakunya (Sleep timer/Crossfade/recap/player/refresh).

Pemakaian: python3 scripts/check-i18n.py [--strict]
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/java/com/ilwanlabs/wavelist"
I18N = SRC / "I18n.kt"

STRING = r'"((?:[^"\\]|\\.)*)"'


def dict_pairs(text, name):
    m = re.search(name + r" = mapOf\((.*?)\)\n", text, re.S)
    if not m:
        return {}
    return {
        unescape(k): unescape(v)
        for k, v in re.findall(STRING + r"\s+to\s+" + STRING, m.group(1))
    }


def unescape(s):
    return s.replace('\\"', '"').replace("\\n", "\n").replace("\\\\", "\\")


# Kata penanda Bahasa Indonesia untuk audit hardcoded. Sengaja konservatif:
# kata yang hampir tidak pernah muncul di string teknis/Inggris.
ID_WORDS = {
    "yang", "untuk", "dengan", "tidak", "sudah", "belum", "lagu", "bos",
    "gagal", "memuat", "putar", "diputar", "unduh", "diunduh", "pengaturan",
    "riwayat", "antrean", "beranda", "cari", "tambah", "hapus", "batal",
    "tutup", "kembali", "lagi", "nanti", "sekarang", "hari", "malam",
    "pagi", "siang", "sore", "selamat", "terima", "kasih", "periksa",
    "koneksi", "jaringan", "coba", "ketuk", "pilih", "buat", "baru",
    "semua", "hanya", "juga", "akan", "bisa", "dapat", "dari", "pada",
    "dalam", "luar", "atas", "bawah", "sesudah", "sebelum", "saat",
    "ketika", "karena", "supaya", "agar", "jangan", "harus", "perlu",
    "tersedia", "tersimpan", "membatasi", "permintaan", "sementara", "batas", "waktu", "tanpa", "lewat", "sejenisnya", "arsitektur", "penerima", "mengizinkan", "instal", "resmi", "aman", "lengkap", "komponen", "tambahan", "catatan", "halaman", "publik", "aslinya", "mungkin", "lebih", "panjang", "pertama", "kedua", "berhasil", "selesai", "mulai", "berhenti",
    "jeda", "lanjut", "berikutnya", "sebelumnya", "terakhir", "sering",
    "disukai", "suka", "artis", "judul", "nama", "kualitas", "hemat",
    "kuota", "offline", "online", "lokal", "cadangan", "pembaruan",
    "versi", "bahasa", "terjemahan", "romanisasi", "lirik", "baris",
    "aktif", "mati", "nyala", "acak", "ulangi", "timer", "tidur",
    "bangun", "layar", "tombol", "menu", "daftar", "hasil", "pencarian",
    "ditemukan", "kosong", "penuh", "rusak", "hilang", "izin", "akses",
    "file", "folder", "gambar", "suara", "musik", "dengar", "mendengar",
    "statistik", "menit", "detik", "jam", "minggu", "bulan", "tahun",
    "kemarin", "besok", "sendiri", "bersama", "lain", "lainnya",
    "sembunyikan", "disembunyikan", "tampilkan", "radio", "terkait",
    "populer", "indonesia", "personal", "campuran", "harian", "mix",
    "menerjemahkan", "tetap", "menyala", "muat", "ulang", "sinkron",
    "judul", "durasi", "terbaru", "album", "jeda", "keluar", "masuk",
    "geser", "kekuatan", "tautan", "pemutar", "ringkasan", "dengarmu",
    "peralihan", "antarlagu", "privasi", "lisensi", "sumber",
}

# Literal yang sah bukan teks UI: kunci JSON/preferensi, format, mime, dll.
SKIP_LITERAL = re.compile(
    r"^([a-z][a-zA-Z0-9_.-]*|[A-Z][A-Z0-9_]*|%[0-9:.]*[a-zA-Z% ]*|"
    r"https?://.*|application/.*|audio/.*|image/.*|text/.*|"
    r"[A-Za-z0-9_./:+-]+)$"
)


# Literal sah bukan teks UI (dengan alasan): nama data tersimpan,
# kueri pencarian (memang Bahasa Indonesia), nama file cadangan.
ALLOWLIST = {
    ("PlaylistStore.kt", "Lagu Disukai"),  # nama playlist tersimpan; tampilan via t()
    ("MainActivity.kt", "lagu populer indonesia"),  # kueri cold start Mix
    ("MainActivity.kt", "top hits indonesia"),  # kueri cold start Mix
    ("BackupManager.kt", "wavelist-cadangan-$stamp.json"),  # nama file
    # labelKey enum: diterjemahkan lewat t(labelKey) di getter label.
    ("AppSettings.kt", "Tinggi"), ("AppSettings.kt", "Hemat"),
    ("AppSettings.kt", "Sangat hemat"),
    ("AppSettings.kt", "Suara terbaik, pemakaian data paling besar. Pilihan bawaan WaveList."),
    ("AppSettings.kt", "Pemakaian data kira-kira separuh, suara tetap jernih."),
    ("AppSettings.kt", "Pemakaian data paling kecil — untuk jaringan atau kuota paling ketat."),
    ("LocalLibrary.kt", "Judul"), ("LocalLibrary.kt", "Artis"),
    ("LocalLibrary.kt", "Album"), ("LocalLibrary.kt", "Terbaru"),
    ("LocalLibrary.kt", "Durasi"),
    ("StatsScreen.kt", "Minggu ini"), ("StatsScreen.kt", "Bulan ini"),
    ("StatsScreen.kt", "Semua"),
    ("MainActivity.kt", "Indonesia · English · 中文"),  # nama bahasa
}

# labelKey enum yang diterjemahkan dinamis lewat t(labelKey): wajib ada
# di kamus EN+ZH, kalau tidak pengguna EN/ZH menerima Bahasa Indonesia
# (bocor bahasa yang dulu tidak tertangkap karena hanya di-allowlist).
DYNAMIC_KEYS = {
    "Tinggi", "Hemat", "Sangat hemat",
    "Suara terbaik, pemakaian data paling besar. Pilihan bawaan WaveList.",
    "Pemakaian data kira-kira separuh, suara tetap jernih.",
    "Pemakaian data paling kecil — untuk jaringan atau kuota paling ketat.",
    "Judul", "Artis", "Album", "Terbaru", "Durasi",
    "Minggu ini", "Bulan ini", "Semua",
}

# Kata/jargon yang tidak boleh tampil di string UI mana pun (kunci ID).
FORBIDDEN_UI = [
    "Bos", "HTTP", "VISIONOS", "IOS_PRODUCER", "ANDROID_VR", "SHA-256",
    "checksum", "Checksum", "sertifikat", "rate limit", "klien",
    " link", "Link ", "Sleep timer", "sleep timer", "Crossfade",
    "crossfade", "gapless", "recap", "Recap", " player", "refresh",
    "stream", "JSON", " byte", "split",
]


def strip_comments(text):
    """Hapus komentar Kotlin tanpa merusak string (URL, "*/*", regex).

    Karakter komentar diganti spasi, newline dipertahankan supaya
    nomor baris audit tetap akurat.
    """
    out = []
    i, n = 0, len(text)
    while i < n:
        if text.startswith('"""', i):
            j = text.find('"""', i + 3)
            j = n if j < 0 else j + 3
            out.append(text[i:j])
            i = j
        elif text[i] == '"':
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == '"' or text[j] == "\n":
                    break
                j += 1
            out.append(text[i:j + 1])
            i = j + 1
        elif text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif text.startswith("/*", i):
            depth, j = 1, i + 2
            while j < n and depth:
                if text.startswith("/*", j):
                    depth += 1
                    j += 2
                elif text.startswith("*/", j):
                    depth -= 1
                    j += 2
                else:
                    j += 1
            out.append("".join(c if c == "\n" else " " for c in text[i:j]))
            i = j
        else:
            out.append(text[i])
            i += 1
    return "".join(out)


def main():
    strict = "--strict" in sys.argv
    i18n_text = I18N.read_text()
    en_map, zh_map = dict_pairs(i18n_text, "EN"), dict_pairs(i18n_text, "ZH")
    en, zh = set(en_map), set(zh_map)

    used = {k: "(labelKey dinamis)" for k in DYNAMIC_KEYS}
    audit = []
    for path in sorted(SRC.glob("*.kt")):
        text = strip_comments(path.read_text())
        wrapped_spans = []
        for m in re.finditer(r"\btf?\(\s*" + STRING, text):
            key = unescape(m.group(1))
            used.setdefault(key, path.name)
            wrapped_spans.append((m.start(1) - 1, m.end(1) + 1))
        # localizedError(e, "kunci fallback") menerjemahkan fallback-nya.
        for m in re.finditer(r"(?:localizedError|updateErrorText)\([^,]+,\s*" + STRING, text):
            key = unescape(m.group(1))
            used.setdefault(key, path.name)
            wrapped_spans.append((m.start(1) - 1, m.end(1) + 1))
        if path == I18N:
            # Kamus itu sendiri bukan hardcoded; tapi t()/tf() di
            # localizedError (di bawah kamus) tetap wajib terdaftar.
            continue
        for m in re.finditer(STRING, text):
            if any(a <= m.start() < b for a, b in wrapped_spans):
                continue
            lit = unescape(m.group(1))
            if len(lit) < 3 or SKIP_LITERAL.match(lit):
                continue
            words = set(re.findall(r"[a-z]+", lit.lower()))
            if words & ID_WORDS and (path.name, lit) not in ALLOWLIST:
                line = text[: m.start()].count("\n") + 1
                audit.append((path.name, line, lit))

    missing_en = sorted(set(used) - en)
    missing_zh = sorted(set(used) - zh)
    unused = sorted((en & zh) - set(used))
    print(f"keys used={len(used)} EN={len(en)} ZH={len(zh)}")
    if en != zh:
        print(f"EN/ZH beda: hanya-EN={sorted(en - zh)} hanya-ZH={sorted(zh - en)}")
    if missing_en:
        print(f"MISSING EN ({len(missing_en)}):")
        for k in missing_en:
            print(f"  {used[k]}: {k!r}")
    if missing_zh:
        print(f"MISSING ZH ({len(missing_zh)}):")
        for k in missing_zh:
            print(f"  {used[k]}: {k!r}")
    if unused:
        print(f"unused dictionary keys ({len(unused)}): {unused}")
    print(f"hardcoded audit: {len(audit)} literal")
    for name, line, lit in audit:
        print(f"  {name}:{line}: {lit!r}")

    forbidden = []
    for key in sorted(en | zh):
        for word in FORBIDDEN_UI:
            if word in key:
                forbidden.append((word, key))
    for lang, d in (("EN", en_map), ("ZH", zh_map)):
        for key, val in d.items():
            if "Bos" in val:
                forbidden.append((f"Bos di nilai {lang}", key))
    print(f"forbidden UI audit: {len(forbidden)} temuan")
    for word, key in forbidden:
        print(f"  {word!r} dalam {key!r}")

    fail = bool(missing_en or missing_zh or en != zh or forbidden)
    if strict and audit:
        fail = True
    sys.exit(1 if fail else 0)


if __name__ == "__main__":
    main()
