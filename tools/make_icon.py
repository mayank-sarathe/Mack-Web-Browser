#!/usr/bin/env python3
"""Make every logo file from the two source tiles in assets/branding (white is the main one, dark for dark surfaces).

The white one is shown "clear light": the faint glass deepened while white stays white, and in the tiles the mark drawn
larger. The source pictures are left as they were given.

The adaptive icon keeps the artwork as drawn, faded at its edge into the tile's own colour (the faint globe would be lost
by keying out white), inside the 66dp safe circle of the 108dp canvas. The themed (monochrome) layer is the ribbons,
picked out by their saturation.
Usage: python3 tools/make_icon.py   (needs Pillow)
"""
from PIL import Image, ImageChops, ImageDraw, ImageEnhance, ImageFilter
import os, shutil

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
def path(p): return os.path.join(ROOT, p)
light = Image.open(path("assets/branding/mack-icon.webp")).convert("RGB")
dark = Image.open(path("assets/branding/mack-icon-dark.webp")).convert("RGB")
# The tile's bounds, the same in both pictures; found on the dark one, where it stands out from the white around it.
TILE = dark.convert("L").point(lambda v: 255 if v < 90 else 0).getbbox()

def clear(img):
    white = img.getpixel((40, 40))
    img = img.point([min(255, round(255 - max(0, white[c] - v) * 1.2)) for c in range(3) for v in range(256)])
    return ImageEnhance.Color(img).enhance(1.02).filter(ImageFilter.UnsharpMask(2, 80, 2))

ZOOM = int(light.width * .755)               # the middle of the white picture, which becomes its whole tile
EDGE = (light.width - ZOOM) // 2
big = clear(light.crop((EDGE, EDGE, EDGE + ZOOM, EDGE + ZOOM)).resize((1024, 1024), Image.LANCZOS))

def rounded(img, size, box=(TILE[0] + 5, TILE[1] + 5, TILE[2] - 5, TILE[3] - 5)):
    out = img.crop(box).resize((size * 4, size * 4), Image.LANCZOS).convert("RGBA")
    mask = Image.new("L", out.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, out.width - 1, out.height - 1), radius=int(out.width * 0.235), fill=255)
    out.putalpha(mask)
    return out.resize((size, size), Image.LANCZOS)

rounded(big, 256, (0, 0, 1024, 1024)).save(path("ui/src/main/res/drawable-nodpi/brand_logo.png"), optimize=True)
rounded(big, 256, (0, 0, 1024, 1024)).save(path("ui/src/main/res/drawable-nodpi/brand_logo_clear.webp"), quality=92, method=6)
rounded(dark, 256).save(path("ui/src/main/res/drawable-nodpi/brand_logo_dark.webp"), lossless=True)
shutil.copy(path("ui/src/main/res/drawable-nodpi/brand_logo_clear.webp"), path("ui/src/main/assets/material-you/images/brand_logo_clear.webp"))

CANVAS, HALF, ART_R = 432, 375, 350          # canvas px; half-width of the source crop; radius of the artwork in it
CX, CY = 512, 508                            # centre of the artwork in the source
SCALE = 120 / ART_R                          # a little inside the 132px safe radius
side = round(HALF * 2 * SCALE)
art = clear(light).crop((CX - HALF, CY - HALF, CX + HALF, CY + HALF)).resize((side, side), Image.LANCZOS).convert("RGBA")
fade = Image.new("L", (side, side), 0)
r = ART_R * SCALE
ImageDraw.Draw(fade).ellipse((side / 2 - r - 3, side / 2 - r - 3, side / 2 + r + 3, side / 2 + r + 3), fill=255)
art.putalpha(fade.filter(ImageFilter.GaussianBlur(4)))
fg = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
at = (CANVAS - side) // 2
fg.paste(art, (at, at))
out = path("app/src/main/res/mipmap-xxxhdpi")
fg.save(os.path.join(out, "ic_launcher_foreground.png"), optimize=True)
sat = fg.convert("RGB").convert("HSV").getchannel("S").point(lambda v: max(0, min(255, (v - 70) * 4)))
mono = Image.new("RGBA", fg.size, (0, 0, 0, 0))
mono.putalpha(ImageChops.multiply(sat, fg.getchannel("A")))
mono.save(os.path.join(out, "ic_launcher_monochrome.png"), optimize=True)
print("tile", TILE, "background #%02X%02X%02X" % light.getpixel((CX - 340, CY - 340)))
