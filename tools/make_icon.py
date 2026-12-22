#!/usr/bin/env python3
"""Extract a transparent adaptive-icon foreground from assets/branding/mackdex-browser-icon.webp.

The source art sits on a white rounded tile. We turn white into transparency (distance from white),
crop to the ribbon artwork, then scale it so every visible pixel lies inside the 66dp safe circle of the 108dp
adaptive canvas (432px at xxxhdpi). Also writes a single-colour monochrome layer for themed icons.
Usage: python3 tools/make_icon.py   (needs Pillow)
"""
from PIL import Image
import math, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "assets/branding/mackdex-browser-icon.webp")
OUT = os.path.join(ROOT, "app/src/main/res/mipmap-xxxhdpi")
CANVAS, SAFE_R = 432, 66 / 108 * 432 / 2          # 432px canvas, safe-zone radius in px
FLOOR, FULL = 0.09, 0.35                          # distance from white: below FLOOR (tile + shadow) is transparent, above FULL is opaque

src = Image.open(SRC).convert("RGB")
W, H = src.size
# Ribbon artwork bounds inside the tile (found by inspection), with margin; excludes the tile edge and shadow.
box = (255, 315, 765, 782)
crop = src.crop(box)
px = crop.load()
out = Image.new("RGBA", crop.size)
op = out.load()
for y in range(crop.height):
    for x in range(crop.width):
        r, g, b = px[x, y]
        d = max(255 - r, 255 - g, 255 - b) / 255.0          # how far from white
        a = max(0.0, min(1.0, (d - FLOOR) / (FULL - FLOOR)))
        op[x, y] = (r, g, b, round(a * 255)) if a > 0 else (0, 0, 0, 0)  # keep the true colour; the icon background is white

bbox = out.getchannel("A").point(lambda v: 255 if v > 8 else 0).getbbox()
art = out.crop(bbox)
# Smallest circle enclosing every visible pixel (Badoiu-Clarkson), so the art fills the safe zone evenly.
ap = art.load(); aw, ah = art.size
pts = [(x, y) for y in range(0, ah, 2) for x in range(0, aw, 2) if ap[x, y][3] > 40]
cx = sum(p[0] for p in pts) / len(pts); cy = sum(p[1] for p in pts) / len(pts)
for i in range(1, 2000):
    fx, fy = max(pts, key=lambda p: (p[0] - cx) ** 2 + (p[1] - cy) ** 2)
    cx += (fx - cx) / (i + 1); cy += (fy - cy) / (i + 1)
radius = max(math.hypot(p[0] - cx, p[1] - cy) for p in pts) + 3
scale = (SAFE_R - 2) / radius
art = art.resize((max(1, round(aw * scale)), max(1, round(ah * scale))), Image.LANCZOS)

fg = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
fg.paste(art, (round(CANVAS / 2 - cx * scale), round(CANVAS / 2 - cy * scale)), art)
fg.save(os.path.join(OUT, "ic_launcher_foreground.png"), optimize=True)

mono = Image.new("RGBA", fg.size, (0, 0, 0, 0))
mono.putalpha(fg.getchannel("A"))
mono.save(os.path.join(OUT, "ic_launcher_monochrome.png"), optimize=True)
print("art %dx%d scaled x%.2f on %d canvas; safe radius %.1fpx" % (aw, ah, scale, CANVAS, SAFE_R))
