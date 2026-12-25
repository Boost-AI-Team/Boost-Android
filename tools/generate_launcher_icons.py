"""Regenerate the legacy launcher bitmaps from logo.png.

The adaptive icon is vector (drawable/ic_launcher_foreground.xml); these PNGs
are the fallback used by launchers that ask for the raw bitmap.
"""
import os

from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "logo.png")
RES = os.path.join(ROOT, "app", "src", "main", "res")

INK_TOP = (27, 32, 38)
INK_BOTTOM = (7, 9, 11)
ORANGE = (232, 117, 12, 255)

# legacy icon size, adaptive foreground size
DENSITIES = {
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}


def load_mark():
    """Alpha mask of the ink in logo.png, cropped to the mark."""
    grey = Image.open(SRC).convert("L")
    alpha = grey.point(lambda v: max(0, min(255, int((247 - v) * 1.05))))
    return alpha.crop(alpha.getbbox())


def gradient(size):
    w, h = size
    strip = Image.new("RGB", (1, h))
    px = strip.load()
    for y in range(h):
        t = y / max(1, h - 1)
        px[0, y] = tuple(int(INK_TOP[i] + (INK_BOTTOM[i] - INK_TOP[i]) * t) for i in range(3))
    return strip.resize((w, h), Image.BILINEAR)


def tinted_mark(mark, box):
    """Scale the mark into box pixels and paint it in the brand orange."""
    scale = box / max(mark.size)
    size = (max(1, int(mark.width * scale)), max(1, int(mark.height * scale)))
    resized = mark.resize(size, Image.LANCZOS)
    layer = Image.new("RGBA", size, ORANGE)
    layer.putalpha(resized)
    return layer


def build(size, round_shape, mark_ratio, with_background):
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    if with_background:
        canvas = gradient((size, size)).convert("RGBA")
    mark = tinted_mark(MARK, int(size * mark_ratio))
    canvas.alpha_composite(mark, ((size - mark.width) // 2, (size - mark.height) // 2))
    if not with_background:
        return canvas

    mask = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(mask)
    if round_shape:
        draw.ellipse((0, 0, size - 1, size - 1), fill=255)
    else:
        draw.rounded_rectangle((0, 0, size - 1, size - 1), radius=int(size * 0.22), fill=255)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(canvas, (0, 0), mask)
    return out


MARK = load_mark()

for density, (legacy, foreground) in DENSITIES.items():
    folder = os.path.join(RES, "mipmap-" + density)
    os.makedirs(folder, exist_ok=True)
    build(legacy, False, 0.66, True).save(os.path.join(folder, "ic_launcher.png"))
    build(legacy, True, 0.66, True).save(os.path.join(folder, "ic_launcher_round.png"))
    build(foreground, False, 0.62, False).save(os.path.join(folder, "ic_launcher_foreground.png"))
    print(density, "ok")

print("done")
