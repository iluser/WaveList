#!/usr/bin/env node
// Cek kamus i18n desktop (src/i18n.ts): set kunci id/en/zh wajib sama,
// placeholder {nama} tiap kunci wajib sama antar bahasa, dan setiap
// kunci literal t("...") di src/main.ts wajib ada di kamus.
// Kunci kamus yang tidak muncul sebagai literal di main.ts dilaporkan
// sebagai peringatan (mungkin dipakai lewat variabel, mis. label nav).
// Pakai: node scripts/check-i18n.mjs  (exit 1 bila ada yang tidak cocok)
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const i18nSrc = readFileSync(join(root, "src/i18n.ts"), "utf8");
const mainSrc = readFileSync(join(root, "src/main.ts"), "utf8");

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

// 4) Peringatan: kunci kamus yang tidak muncul sebagai literal di main.ts
//    (bisa sah bila dirujuk lewat variabel; tetap dilaporkan supaya jujur).
// Literal persis "..." di sumber (termasuk di dalam ternary/template).
const unused = [...allKeys].filter(
  (k) => !usedKeys.has(k) && !mainSrc.includes(JSON.stringify(k)),
);
if (unused.length > 0) {
  console.warn(`PERINGATAN: ${unused.length} kunci kamus tidak muncul sebagai literal di main.ts:`);
  for (const k of unused) console.warn(`  - ${JSON.stringify(k)}`);
}

if (failed) {
  console.error("check-i18n: TIDAK COCOK");
  process.exit(1);
}
console.log("check-i18n: OK — kunci id/en/zh sama, placeholder sama, semua t() literal terdaftar.");
