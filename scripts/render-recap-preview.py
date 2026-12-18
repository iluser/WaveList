#!/usr/bin/env python3
"""Render contoh kartu recap WaveList (1080x1350) dari data dummy.

Menggambar desain yang SAMA dengan renderStatsCardBitmap di
StatsScreen.kt — layout, warna, dan ukuran font proporsional persis —
supaya Bos bisa menilai desainnya tanpa build APK. Judul dummy sengaja
sangat panjang untuk membuktikan truncate elipsis.

Butuh Pillow (pip install --user pillow).
Jalankan: python3 scripts/render-recap-preview.py [path-output]
Default output: ~/workspace/your_files/wavelist/recap-preview.png
"""

import os
import sys

from PIL import Image, ImageDraw, ImageFont

W, H = 1080, 1350
MARGIN = 72
CONTENT_W = W - MARGIN * 2

CYAN = (34, 211, 238)
TEAL = (45, 212, 191)
MINT = (94, 234, 212)
GREEN = (155, 225, 93)
WHITE = (242, 247, 243)
MUTED = (169, 198, 188)
GRADIENT = [(16, 24, 52), (10, 36, 48), (6, 48, 44)]

FONT_CANDIDATES_BOLD = [
    "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
]
FONT_CANDIDATES_REGULAR = [
    "/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
]

# Data dummy (judul/artis sengaja sangat panjang: bukti truncate).
DUMMY = {
    "period": "Bulan ini",
    "total_minutes": 1284,
    "total_plays": 342,
    "top_title": "Evaluasi (Versi Sangat Panjang Sekali Sampai Tidak Muat "
                 "Di Kartu Recap Mana Pun Juga)",
    "top_artist": "Hindia, Baskara Putra, dan kawan-kawan yang namanya "
                  "panjang sekali",
    "top_plays": 27,
    "top_artist_name": ".Feast",
    "top_artist_plays": 64,
    "favorite_hour": 19,
}


def font(size, bold=False):
    candidates = FONT_CANDIDATES_BOLD if bold else FONT_CANDIDATES_REGULAR
    for path in candidates:
        if os.path.exists(path):
            return ImageFont.truetype(path, size)
    return ImageFont.load_default()


def lerp(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def gradient_color(t):
    """Gradasi 3 titik sama seperti LinearGradient Kotlin (0/.55/1)."""
    if t < 0.55:
        return lerp(GRADIENT[0], GRADIENT[1], t / 0.55)
    return lerp(GRADIENT[1], GRADIENT[2], (t - 0.55) / 0.45)


def diagonal_gradient(width, height):
    img = Image.new("RGB", (width, height))
    px = img.load()
    for y in range(height):
        for x in range(width):
            px[x, y] = gradient_color((x + y) / (width + height))
    return img


def ellipsize(draw, text, fnt, max_width):
    clean = text.strip() or "—"
    if draw.textlength(clean, font=fnt) <= max_width:
        return clean
    cut = clean
    while cut and draw.textlength(cut + "…", font=fnt) > max_width:
        cut = cut[:-1].rstrip()
    return (cut + "…") if cut else "…"


def draw_tracked(draw, xy, text, fnt, fill, tracking):
    """Teks ber-letter-spacing (Paint.letterSpacing di Kotlin)."""
    x, y = xy
    for ch in text:
        draw.text((x, y), ch, font=fnt, fill=fill)
        x += draw.textlength(ch, font=fnt) + tracking


def draw_logo(img, left, top, size):
    draw = ImageDraw.Draw(img, "RGBA")
    u = size / 108.0
    # Latar gradasi membulat.
    bg = diagonal_gradient(size, size)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, size - 1, size - 1], radius=size * 0.22, fill=255)
    img.paste(bg, (left, top), mask)
    draw = ImageDraw.Draw(img, "RGBA")

    def bar(x, y, h, color):
        draw.rounded_rectangle(
            [left + x * u, top + y * u, left + (x + 6.5) * u,
             top + (y + h) * u],
            radius=3.25 * u, fill=color)

    bar(24.75, 41, 26, CYAN)
    bar(34.75, 34, 40, TEAL)
    bar(44.75, 27, 54, MINT)
    draw.polygon(
        [(left + 61 * u, top + 37 * u), (left + 84 * u, top + 52.4 * u),
         (left + 61 * u, top + 68 * u)],
        fill=GREEN)


def card(img, left, top, right, bottom):
    # Overlay + alpha_composite: ImageDraw RGBA mengganti alpha,
    # tidak mem-blend seperti Canvas Android.
    overlay = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(overlay).rounded_rectangle(
        [left, top, right, bottom], radius=36,
        fill=(255, 255, 255, 26), outline=(255, 255, 255, 40), width=2)
    img.alpha_composite(overlay)


def render(data):
    img = diagonal_gradient(W, H).convert("RGBA")
    draw = ImageDraw.Draw(img, "RGBA")

    # Lingkaran dekoratif samar (overlay supaya alpha ter-blend).
    overlay = Image.new("RGBA", img.size, (0, 0, 0, 0))
    odraw = ImageDraw.Draw(overlay)
    for cx, cy, r, color, alpha in [
        (990, 40, 280, CYAN, 26), (-40, 1280, 340, TEAL, 22),
        (1040, 900, 200, GREEN, 16),
    ]:
        odraw.ellipse([cx - r, cy - r, cx + r, cy + r],
                      fill=color + (alpha,))
    img.alpha_composite(overlay)
    draw = ImageDraw.Draw(img, "RGBA")

    # Header. (Baseline Kotlin -> anchor="ls" di Pillow.)
    draw_logo(img, MARGIN, 72, 104)
    draw = ImageDraw.Draw(img, "RGBA")
    draw.text((204, 138), "WaveList", font=font(58, bold=True),
              fill=WHITE, anchor="ls")
    draw.text((204, 192), f"Recap dengar · {data['period']}",
              font=font(37), fill=MUTED, anchor="ls")

    # Total menit angka besar.
    draw_tracked(draw, (MARGIN, 302 - 34), "TOTAL DENGAR",
                 font(34, bold=True), CYAN, tracking=34 * 0.18)
    minutes_text = f"{data['total_minutes']:,}".replace(",", ".")
    size = 190
    while size > 72 and draw.textlength(
            minutes_text, font=font(size, bold=True)) > CONTENT_W:
        size -= 10
    draw.text((MARGIN, 452), minutes_text, font=font(size, bold=True),
              fill=WHITE, anchor="ls")
    draw.text((MARGIN, 512),
              f"menit dengar · {data['total_plays']} putaran tercatat",
              font=font(42), fill=MUTED, anchor="ls")

    # Lagu teratas + placeholder artwork (dummy tanpa URL).
    draw_tracked(draw, (MARGIN, 596 - 34), "LAGU TERATAS",
                 font(34, bold=True), CYAN, tracking=34 * 0.18)
    card(img, MARGIN, 624, W - MARGIN, 864)
    draw = ImageDraw.Draw(img, "RGBA")
    art_left, art_top, art_size = MARGIN + 28, 654, 180
    art = Image.new("RGB", (art_size, art_size))
    px = art.load()
    for y in range(art_size):
        for x in range(art_size):
            px[x, y] = lerp(CYAN, GREEN, (x + y) / (2 * art_size))
    mask = Image.new("L", (art_size, art_size), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, art_size - 1, art_size - 1], radius=28, fill=255)
    img.paste(art, (art_left, art_top), mask)
    draw = ImageDraw.Draw(img, "RGBA")
    initial = data["top_title"].strip()[:1].upper() or "♪"
    draw.text((art_left + art_size / 2, art_top + art_size / 2 + 30),
              initial, font=font(84, bold=True), fill=(8, 32, 28),
              anchor="ms")
    text_left = art_left + art_size + 32
    text_width = W - MARGIN - 28 - text_left
    title_font = font(48, bold=True)
    draw.text((text_left, 716),
              ellipsize(draw, data["top_title"], title_font, text_width),
              font=title_font, fill=WHITE, anchor="ls")
    artist_font = font(40)
    draw.text((text_left, 770),
              ellipsize(draw, data["top_artist"], artist_font, text_width),
              font=artist_font, fill=MUTED, anchor="ls")
    draw.text((text_left, 822), f"{data['top_plays']}× diputar",
              font=font(36, bold=True), fill=GREEN, anchor="ls")

    # Artis teratas + jam favorit.
    half = (CONTENT_W - 24) / 2
    left_right = MARGIN + half
    right_left = left_right + 24
    card(img, MARGIN, 916, left_right, 1106)
    card(img, right_left, 916, W - MARGIN, 1106)
    draw = ImageDraw.Draw(img, "RGBA")
    draw_tracked(draw, (MARGIN + 28, 968 - 30), "ARTIS TERATAS",
                 font(30, bold=True), CYAN, tracking=30 * 0.14)
    name_font = font(52, bold=True)
    draw.text((MARGIN + 28, 1034),
              ellipsize(draw, data["top_artist_name"], name_font, half - 56),
              font=name_font, fill=WHITE, anchor="ls")
    draw.text((MARGIN + 28, 1080),
              f"{data['top_artist_plays']}× diputar",
              font=font(34), fill=MUTED, anchor="ls")
    draw_tracked(draw, (right_left + 28, 968 - 30), "JAM FAVORIT",
                 font(30, bold=True), CYAN, tracking=30 * 0.14)
    draw.text((right_left + 28, 1034), f"{data['favorite_hour']:02d}.00",
              font=font(52, bold=True), fill=WHITE, anchor="ls")
    sub_font = font(34)
    draw.text((right_left + 28, 1080),
              ellipsize(draw, "paling sering dengar", sub_font, half - 56),
              font=sub_font, fill=MUTED, anchor="ls")

    # Waveform dekoratif.
    heights = [26, 44, 62, 38, 74, 52, 30, 66, 88, 48, 34, 70,
               56, 92, 42, 28, 64, 80, 50, 36, 72, 58, 40, 84,
               46, 30, 68, 54, 90, 44, 32, 62, 76, 48, 36, 58]
    colors = [CYAN, TEAL, MINT, GREEN]
    bar_w = 14
    gap = (CONTENT_W - len(heights) * bar_w) / (len(heights) - 1)
    overlay = Image.new("RGBA", img.size, (0, 0, 0, 0))
    odraw = ImageDraw.Draw(overlay)
    for i, h in enumerate(heights):
        left = MARGIN + i * (bar_w + gap)
        odraw.rounded_rectangle(
            [left, 1218 - h, left + bar_w, 1218], radius=bar_w / 2,
            fill=colors[i % len(colors)] + (110,))
    img.alpha_composite(overlay)
    draw = ImageDraw.Draw(img, "RGBA")

    # Footer.
    draw.text((MARGIN, 1296), "WaveList · dengarkan musikmu",
              font=font(38, bold=True), fill=WHITE, anchor="ls")
    note = "dari riwayat di HP ini"
    note_font = font(30)
    draw.text((W - MARGIN - draw.textlength(note, font=note_font), 1296),
              note, font=note_font, fill=MUTED, anchor="ls")
    return img.convert("RGB")


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.expanduser(
        "~/workspace/your_files/wavelist/recap-preview.png")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    img = render(DUMMY)
    img.save(out, "PNG")
    print(f"{out}: {img.width}x{img.height}, {os.path.getsize(out)} bytes")


if __name__ == "__main__":
    main()
