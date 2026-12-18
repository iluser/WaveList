// Probe Mix Harian desktop: ekstrak fungsi asli dari desktop/src/main.ts,
// transpile dengan TypeScript dari desktop/node_modules, uji perilakunya.
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
const require = createRequire(new URL("../desktop/package.json", import.meta.url));
const ts = require("typescript");
const src = readFileSync(new URL("../desktop/src/main.ts", import.meta.url), "utf8");
const start = src.indexOf("const MIX_SEED_COUNT");
const end = src.indexOf("async function generateDailyMix");
if (start < 0 || end < 0) throw new Error("blok Mix Harian tidak ditemukan");
const block = src.slice(start, end);
const js = ts.transpileModule(block, { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText;
const fn = new Function(`${js}; return { mixDateKey, mixSeedCandidates, pickMixSeeds, blendDailyMix, mixDateSeed, mixReason };`);
const M = fn();
let pass = 0;
const ok = (cond, name) => { if (!cond) throw new Error(`FAIL: ${name}`); pass++; console.log(`PASS ${name}`); };
const song = (id, artist) => ({ videoId: id, title: `Lagu ${id}`, artist, album: null, durationSeconds: 200, thumbnailUrl: null });
const history = [
  { song: song("a1", "Hindia"), lastPlayedAt: 500, playCount: 12, plays: [] },
  { song: song("b1", "Feast"), lastPlayedAt: 400, playCount: 8, plays: [] },
  { song: song("c1", "Nadin"), lastPlayedAt: 300, playCount: 3, plays: [] },
  { song: song("d1", "Hindia"), lastPlayedAt: 200, playCount: 20, plays: [] },
  { song: song("e1", "Tulus"), lastPlayedAt: 100, playCount: 1, plays: [] },
  { song: song("f1", "Sal"), lastPlayedAt: 50, playCount: 2, plays: [] },
];
const liked = [song("b1", "Feast"), song("g1", "Isyana")];
const cand = M.mixSeedCandidates(history, liked);
ok(cand.length === 7, "kandidat gabungan riwayat+disukai tanpa duplikat");
ok(cand.find(c=>c.song.videoId==="b1").weight > 16 && cand.find(c=>c.song.videoId==="g1").weight === 7, "bobot disukai+sering diputar");
const seeds1 = M.pickMixSeeds(cand, M.mixDateSeed("2026-12-18"));
const seeds2 = M.pickMixSeeds(cand, M.mixDateSeed("2026-12-18"));
ok(JSON.stringify(seeds1.map(s=>s.song.videoId)) === JSON.stringify(seeds2.map(s=>s.song.videoId)), "seed hari sama stabil");
ok(new Set(seeds1.map(s=>s.song.artist)).size === seeds1.length, "seed artis berbeda");
ok(M.mixDateSeed("2026-12-18") !== M.mixDateSeed("2026-12-19"), "seed ganti hari berbeda");
const related = seeds1.map((s, i) => [song(`r${i}a`, "Baru"), song("dup", "Baru"), song(s.song.videoId, s.song.artist), song(`r${i}b`, "Baru")]);
const known = new Set(["r0a"]);
const mix = M.blendDailyMix(seeds1, related, known);
const ids = mix.map(e => e.song.videoId);
ok(new Set(ids).size === ids.length, "mix dedup");
ok(!ids.some(id => seeds1.some(s => s.song.videoId === id)), "seed sendiri dibuang");
ok(mix.every(e => e.reason.startsWith("karena Bos")), "alasan per lagu");
ok(mix.length <= 28, "maks 28 lagu");
ok(M.mixDateKey(new Date(2026, 11, 18, 23, 59)) === "2026-12-18", "kunci tanggal lokal");
console.log(`\n${pass} asersi PASS`);
