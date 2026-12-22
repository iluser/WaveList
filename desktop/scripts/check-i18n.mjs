#!/usr/bin/env node
// Cek kamus i18n desktop (src/i18n.ts) + audit bahasa penuh (0.3.0):
// 1) set kunci id/en/zh sama, placeholder {nama} sama antar bahasa;
// 2) setiap kunci literal t("...") di main.ts ada di kamus;
// 3) kunci lewat variabel (ERROR_KEYS, noteKey, label nav/daftar/
//    kualitas, StoredError, catatan updater) ada di kamus;
// 4) kemurnian kamus: nilai EN tanpa kata Indonesia, nilai ZH
//    beraksara Han (kecuali daftar putih), nilai ID = kuncinya;
// 5) audit hardcoded: string UI Indonesia di main.ts di luar
//    t()/kunci kamus ditolak; atribut teks index.html wajib netral
//    (label sebenarnya dipasang dari main.ts per bahasa aktif);
// 6) tombol ikon wajib aria-label (bukan hanya tooltip).
// Nama lagu/artis/playlist pengguna tidak diterjemahkan dan tidak
// diaudit. Pakai: node scripts/check-i18n.mjs (exit 1 bila gagal)
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const i18nSrc = readFileSync(join(root, "src/i18n.ts"), "utf8");
const mainSrc = readFileSync(join(root, "src/main.ts"), "utf8");
const indexHtml = readFileSync(join(root, "index.html"), "utf8");

// Entri kamus ditulis satu per baris sebagai JSON: "kunci": "nilai",
function parseDict(name) {
  const start = i18nSrc.indexOf(`const ${name}: Record<string, string> = {`);
  if (start < 0) throw new Error(`kamus ${name} tidak ditemukan di src/i18n.ts`);
  const end = i18nSrc.indexOf("\n};", start);
  const body = i18nSrc.slice(start, end);
  const dict = new Map();
  for (const line of body.split("\n")) {
    const m = line.match(/^\s*("(?:[^"\\]|\\.)*")\s*:\s*("(?:[^"\\]|\\.)*")\s*,\s*$/);
    if (m) dict.set(JSON.parse(m[1]), JSON.parse(m[2]));
  }
  return dict;
}

const dicts = { id: parseDict("ID"), en: parseDict("EN"), zh: parseDict("ZH") };
const langs = Object.keys(dicts);
let failed = false;
const fail = (msg) => {
  failed = true;
  console.error(`GAGAL: ${msg}`);
};

for (const lang of langs) {
  console.log(`${lang}: ${dicts[lang].size} kunci`);
  if (dicts[lang].size === 0) fail(`kamus ${lang} kosong / tidak terparse`);
}

// 1) Set kunci sama di 3 bahasa.
const allKeys = new Set(langs.flatMap((l) => [...dicts[l].keys()]));
for (const key of allKeys) {
  const missing = langs.filter((l) => !dicts[l].has(key));
  if (missing.length > 0) fail(`kunci ${JSON.stringify(key)} hilang di: ${missing.join(", ")}`);
}

// 2) Placeholder {nama} sama antar bahasa (params t() tidak boleh beda).
const placeholders = (s) => [...s.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort().join(",");
for (const key of allKeys) {
  const sets = langs.map((l) => placeholders(dicts[l].get(key) ?? ""));
  if (new Set(sets).size > 1) {
    fail(`placeholder kunci ${JSON.stringify(key)} beda: ${langs.map((l, i) => `${l}={${sets[i]}}`).join(" ")}`);
  }
}

// 3) Kunci literal t("...") di main.ts wajib ada di kamus.
const usedKeys = new Set();
for (const m of mainSrc.matchAll(/\bt\(\s*("(?:[^"\\]|\\.)*")/g)) {
  usedKeys.add(JSON.parse(m[1]));
}
for (const key of usedKeys) {
  if (!allKeys.has(key)) fail(`t(${JSON.stringify(key)}) di main.ts tidak ada di kamus`);
}
console.log(`t("...") literal di main.ts: ${usedKeys.size} kunci unik`);

// 4) Kunci yang dirujuk lewat variabel wajib ada di kamus:
// nilai ERROR_KEYS, penugasan noteKey, label NAV/LIST_LABEL/
// QUALITY_*, StoredError {key: "..."}, catatan updater {key: "..."}.
const varKeys = new Set();
for (const m of mainSrc.matchAll(/\bnoteKey\s*=\s*("(?:[^"\\]|\\.)*")/g)) varKeys.add(JSON.parse(m[1]));
for (const m of mainSrc.matchAll(/\{\s*key:\s*("(?:[^"\\]|\\.)*")/g)) varKeys.add(JSON.parse(m[1]));
for (const m of mainSrc.matchAll(/\blabel:\s*("(?:[^"\\]|\\.)*")/g)) varKeys.add(JSON.parse(m[1]));
const errorBlock = mainSrc.match(/const ERROR_KEYS[^=]*=\s*\{([\s\S]*?)\n\};/);
if (!errorBlock) fail("ERROR_KEYS tidak ditemukan di main.ts");
else {
  for (const m of errorBlock[1].matchAll(/:\s*("(?:[^"\\]|\\.)*")/g)) varKeys.add(JSON.parse(m[1]));
}
for (const name of ["LIST_LABEL", "QUALITY_LABEL", "QUALITY_DESC"]) {
  const block = mainSrc.match(new RegExp(`const ${name}[^=]*=\\s*\\{([\\s\\S]*?)\\n\\};`));
  if (!block) { fail(`${name} tidak ditemukan di main.ts`); continue; }
  for (const m of block[1].matchAll(/:\s*("(?:[^"\\]|\\.)*")/g)) varKeys.add(JSON.parse(m[1]));
}
for (const key of varKeys) {
  if (!allKeys.has(key)) fail(`kunci variabel ${JSON.stringify(key)} tidak ada di kamus`);
}
console.log(`kunci lewat variabel: ${varKeys.size} kunci unik`);

// 5) Kemurnian bahasa kamus: kata fungsi/kata UI Indonesia tidak
// boleh muncul di nilai EN.
const ID_WORDS = /\b(yang|untuk|lagu|tidak|dari|dengan|putar|unduh|riwayat|pengaturan|kamu|gagal|coba|sudah|belum|atau|akan|bisa|juga|ini|itu|pada|dalam|tanpa|semua|lagi|dulu|nanti|sekarang|baru|lama|besar|kecil)\b/i;
for (const [key, value] of dicts.en) {
  if (ID_WORDS.test(value)) fail(`nilai EN masih Indonesia: ${JSON.stringify(key)} -> ${JSON.stringify(value)}`);
  if (/[\u4e00-\u9fff]/.test(value)) fail(`nilai EN mengandung Han: ${JSON.stringify(key)}`);
}
// Nilai ZH wajib beraksara Han, kecuali format angka/nama.
const ZH_ALLOW = new Set(["Jam {hour}.00"]);
for (const [key, value] of dicts.zh) {
  if (!ZH_ALLOW.has(key) && !/[\u4e00-\u9fff]/.test(value)) {
    fail(`nilai ZH tanpa aksara Han: ${JSON.stringify(key)} -> ${JSON.stringify(value)}`);
  }
}
// Sapaan personal & jargon teknis tidak boleh tampil ke pengguna
// umum (Tahap A): tanpa "Bos", tanpa placeholder error mentah,
// tanpa digest/backend/proxy/JSON/HTTP/SHA-256 di string UI mana pun.
const JARGON = /\b(Bos|digest|backend|proxy|JSON|HTTP|SHA-256)\b|\{(error|detail)\}/i;
for (const lang of langs) {
  for (const [key, value] of dicts[lang]) {
    if (JARGON.test(key) || JARGON.test(value)) {
      fail(`string UI ${lang} mengandung sapaan/jargon: ${JSON.stringify(key)} -> ${JSON.stringify(value)}`);
    }
  }
}
// Istilah ZH baku: playlist = 歌单, Daily Mix = 每日 Mix.
for (const [key, value] of dicts.zh) {
  if (/播放列表|混搭|混音/.test(value)) {
    fail(`istilah ZH tidak baku: ${JSON.stringify(key)} -> ${JSON.stringify(value)}`);
  }
}
// Nilai ID adalah kuncinya sendiri (konvensi kamus ini).
for (const [key, value] of dicts.id) {
  if (value !== key) fail(`nilai ID != kunci: ${JSON.stringify(key)} -> ${JSON.stringify(value)}`);
}

// 6) Audit hardcoded main.ts: string berkutip berisi kata UI
// Indonesia yang BUKAN kunci kamus dan bukan konteks sah ditolak.
// Konteks sah: kunci kamus (dirujuk variabel), query pencarian
// cold start (kata kunci, bukan UI), nama tersimpan Lagu Disukai,
// komentar (baris diawali //), serta string teknis tanpa spasi
// yang tidak lolos pola kata di bawah.
const HARDCODED_ALLOW = new Set([
  "lagu populer Indonesia", // query pencarian cold start
  "popular songs",
  "热门歌曲",
]);
const uiWords = /\b(lagu|putar|unduh|riwayat|pengaturan|gagal|berhasil|sudah|belum|tidak|kamu|bos|playlist baru|terjemahan|lirik|antrean|beranda|statistik|cadangan|pembaruan|sembunyikan|tampilkan|romanisasi|menunggu|kembali|tutup|batal|simpan|hapus|tambah|cari|dengar|suara|kualitas)\b/i;
let hardcoded = 0;
for (const [lineno, line] of mainSrc.split("\n").entries()) {
  const code = line.replace(/\/\/.*$/, "");
  for (const m of code.matchAll(/("(?:[^"\\]|\\.)*")/g)) {
    let value;
    try { value = JSON.parse(m[1]); } catch { continue; }
    if (!value.includes(" ") || !uiWords.test(value)) continue;
    if (allKeys.has(value) || HARDCODED_ALLOW.has(value)) continue;
    // Atribut HTML/CSS di dalam template (class=, data-, style=)
    // dan path/URL bukan teks UI.
    if (/^(https?:|\/|#|\.|data-|aria-)/.test(value)) continue;
    if (/class=|style=|data-action=/.test(value)) continue;
    hardcoded += 1;
    fail(`hardcoded main.ts:${lineno + 1}: ${JSON.stringify(value)}`);
  }
}
console.log(`audit hardcoded main.ts: ${hardcoded} temuan`);

// 7) index.html: atribut teks (aria-label/title/alt) dan teks
// terlihat wajib netral bahasa (nama produk saja); label asli
// dipasang main.ts mengikuti bahasa aktif.
for (const m of indexHtml.matchAll(/(?:aria-label|title|alt)="([^"]*)"/g)) {
  if (m[1] && !["WaveList", "Desktop"].includes(m[1])) {
    fail(`index.html atribut teks tidak netral: ${JSON.stringify(m[1])}`);
  }
}
for (const m of indexHtml.matchAll(/>([^<]+)</g)) {
  const text = m[1].trim();
  if (text && !["WaveList", "Desktop"].includes(text)) {
    fail(`index.html teks terlihat tidak netral: ${JSON.stringify(text)}`);
  }
}

// 8) Aksesibilitas (Tahap B): setiap tombol ikon (tanpa teks
// terlihat) wajib punya aria-label, bukan hanya tooltip title.
// Label dinamis (putar/jeda, hati, bisukan) diperbarui di
// updatePlayerBar/refreshHearts; audit ini menjaga label awalnya.
let iconButtons = 0;
for (const [lineno, line] of mainSrc.split("\n").entries()) {
  if (!line.includes("<button")) continue;
  if (!/class="[^"]*\b(icon-btn|play-btn|row-play|card-art)\b/.test(line)) continue;
  iconButtons += 1;
  if (!line.includes("aria-label=")) {
    fail(`tombol ikon tanpa aria-label main.ts:${lineno + 1}: ${line.trim().slice(0, 120)}`);
  }
}
console.log(`audit tombol ikon ber-aria-label: ${iconButtons} tombol`);

// 9) Peringatan: kunci kamus yang tidak dirujuk di mana pun.
const unused = [...allKeys].filter(
  (k) => !usedKeys.has(k) && !varKeys.has(k) && !mainSrc.includes(JSON.stringify(k)),
);
if (unused.length > 0) {
  console.warn(`PERINGATAN: ${unused.length} kunci kamus tidak dirujuk di main.ts:`);
  for (const k of unused) console.warn(`  - ${JSON.stringify(k)}`);
}

if (failed) {
  console.error("check-i18n: TIDAK COCOK");
  process.exit(1);
}
console.log("check-i18n: OK — kunci id/en/zh sama, placeholder sama, t()/variabel terdaftar, kamus murni, tanpa hardcoded UI.");
