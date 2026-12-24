import { defineConfig } from "vite";

// Konfigurasi Vite untuk frontend Tauri WaveList Desktop.
// Port 5173 strict: src-tauri/tauri.conf.json menunjuk devUrl ke sini,
// jadi port tidak boleh diam-diam pindah kalau sedang dipakai.
export default defineConfig({
  clearScreen: false,
  server: {
    host: "127.0.0.1",
    port: 5173,
    strictPort: true,
  },
  preview: {
    host: "127.0.0.1",
    port: 5173,
    strictPort: true,
  },
  envPrefix: ["VITE_", "TAURI_ENV_*"],
  build: {
    // Dua halaman: jendela utama + mini-player (mini.html).
    rollupOptions: {
      input: {
        main: "index.html",
        mini: "mini.html",
      },
    },
    target: "es2021",
    minify: "esbuild",
    sourcemap: false,
  },
});
