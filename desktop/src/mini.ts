// Mini-player WaveList (0.5.0) — jendela kedua selalu-di-atas.
// Cermin ringan jendela utama: terima "mini-state", kirim
// "mini-action". Label bahasa dikirim jendela utama di payload,
// jadi file ini tidak menarik kamus i18n (bundle tetap kecil).
import { emit, listen } from "@tauri-apps/api/event";

interface MiniState {
  title: string;
  artist: string;
  thumbnailUrl: string | null;
  isPlaying: boolean;
  isLoading: boolean;
  position: number;
  duration: number;
  theme: string;
  labels: {
    play: string;
    pause: string;
    previous: string;
    next: string;
    expand: string;
    close: string;
  };
}

const $ = <T extends HTMLElement = HTMLElement>(sel: string): T | null =>
  document.querySelector<T>(sel);

const ICON = {
  play: '<svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M7 4.5v15l13-7.5z"/></svg>',
  pause: '<svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><rect x="6" y="4.5" width="4" height="15" rx="1"/><rect x="14" y="4.5" width="4" height="15" rx="1"/></svg>',
  prev: '<svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M18 5v14l-9-7z"/><rect x="4.9" y="5" width="2.6" height="14" rx="1"/></svg>',
  next: '<svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M6 5v14l9-7z"/><rect x="16.5" y="5" width="2.6" height="14" rx="1"/></svg>',
  expand: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 4H4v5M15 4h5v5M9 20H4v-5M15 20h5v-5"/></svg>',
  close: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" aria-hidden="true"><path d="m5 5 14 14M19 5 5 19"/></svg>',
};

let labels: MiniState["labels"] | null = null;
let playing = false;

function render(state: MiniState): void {
  labels = state.labels;
  playing = state.isPlaying;
  document.documentElement.dataset.theme = state.theme === "light" ? "light" : "dark";
  const art = $<HTMLImageElement>("#art");
  if (art) {
    const src = state.thumbnailUrl || "/logo.svg";
    if (art.getAttribute("src") !== src) art.src = src;
    art.classList.toggle("playing", state.isPlaying);
  }
  const title = $("#title");
  if (title) {
    title.textContent = state.title;
    title.title = state.title;
  }
  const artist = $("#artist");
  if (artist) {
    artist.textContent = state.artist;
    artist.title = state.artist;
  }
  const fill = $("#fill");
  if (fill) {
    const pct = state.duration > 0
      ? Math.min(100, Math.max(0, (state.position / state.duration) * 100))
      : 0;
    fill.style.width = `${pct}%`;
  }
  const play = $("#play");
  if (play) {
    play.innerHTML = state.isLoading
      ? '<span class="spinner"></span>'
      : state.isPlaying ? ICON.pause : ICON.play;
    const label = state.isPlaying ? labels.pause : labels.play;
    play.title = label;
    play.setAttribute("aria-label", label);
  }
  const setBtn = (id: string, icon: string, label: string) => {
    const btn = $(id);
    if (!btn) return;
    if (!btn.innerHTML) btn.innerHTML = icon;
    btn.title = label;
    btn.setAttribute("aria-label", label);
  };
  setBtn("#prev", ICON.prev, labels.previous);
  setBtn("#next", ICON.next, labels.next);
  setBtn("#expand", ICON.expand, labels.expand);
  setBtn("#close", ICON.close, labels.close);
}

function send(action: string): void {
  void emit("mini-action", { action }).catch(() => undefined);
}

$("#prev")?.addEventListener("click", () => send("previous"));
$("#next")?.addEventListener("click", () => send("next"));
$("#play")?.addEventListener("click", () => send("playpause"));
$("#expand")?.addEventListener("click", () => send("expand"));
$("#close")?.addEventListener("click", () => send("close"));

// Spasi di mini = putar/jeda (fokus tombol tidak dibajak).
document.addEventListener("keydown", (e) => {
  if (e.code === "Space" && !(e.target instanceof HTMLButtonElement)) {
    e.preventDefault();
    send("playpause");
  }
});

void (async () => {
  try {
    await listen<MiniState>("mini-state", (event) => render(event.payload));
  } catch {
    /* di luar Tauri (pratinjau browser): tampil statis saja */
  }
  send("ready");
})();

// Jaga referensi supaya tree-shaking tidak membuang status.
void playing;
