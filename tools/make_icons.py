#!/usr/bin/env python3
"""Logo 1 'M Arrow': purple->violet->cyan gradient, white M, lime download arrow.
Generates legacy mipmaps + adaptive-icon foreground layers."""
import os
from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res")
STOPS = [(0.0, (0x4c, 0x1d, 0x95)), (0.45, (0x7c, 0x3a, 0xed)), (1.0, (0x06, 0xb6, 0xd4))]
WHITE = (255, 255, 255, 255)
LIME = (0xa3, 0xe6, 0x35, 255)

def grad_color(t):
    for i in range(len(STOPS) - 1):
        t0, c0 = STOPS[i]; t1, c1 = STOPS[i + 1]
        if t0 <= t <= t1:
            f = (t - t0) / (t1 - t0)
            return tuple(int(c0[k] + (c1[k] - c0[k]) * f) for k in range(3)) + (255,)
    return STOPS[-1][1] + (255,)

def gradient(size):
    img = Image.new("RGBA", (size, size))
    px = img.load()
    for y in range(size):
        for x in range(size):
            px[x, y] = grad_color((x + y) / (2 * (size - 1)))
    return img

def draw_mark(draw, size, scale=1.0):
    """M + arrow in a 100x100 design space, centered, scaled by `scale`."""
    off = (1 - scale) / 2 * 100
    def P(x, y):
        return ((off + x * scale) / 100 * size, (off + y * scale) / 100 * size)
    def line(pts, color, w):
        wpx = max(2, int(w * scale / 100 * size))
        draw.line([P(*p) for p in pts], fill=color, width=wpx, joint="curve")
        r = wpx / 2
        for p in pts:
            cx, cy = P(*p)
            draw.ellipse([cx - r, cy - r, cx + r, cy + r], fill=color)
    line([(14, 78), (14, 24), (36, 54), (50, 34), (64, 54), (86, 24), (86, 78)], WHITE, 11)
    line([(50, 56), (50, 79)], LIME, 9)
    line([(39, 68), (50, 80), (61, 68)], LIME, 9)

def legacy(size):
    SS = 4
    img = gradient(size * SS)
    d = ImageDraw.Draw(img)
    draw_mark(d, size * SS, 0.92)
    mask = Image.new("L", (size * SS, size * SS), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, size * SS - 1, size * SS - 1],
                                           radius=int(size * SS * 0.24), fill=255)
    img.putalpha(mask)
    return img.resize((size, size), Image.LANCZOS)

def foreground(size):
    SS = 2
    img = Image.new("RGBA", (size * SS, size * SS), (0, 0, 0, 0))
    draw_mark(ImageDraw.Draw(img), size * SS, 0.66)  # adaptive safe zone
    return img.resize((size, size), Image.LANCZOS)

DENS = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
for name, f in DENS.items():
    d = os.path.join(ROOT, f"mipmap-{name}")
    os.makedirs(d, exist_ok=True)
    legacy(int(48 * f)).save(os.path.join(d, "ic_launcher.png"))
    legacy(int(48 * f)).save(os.path.join(d, "ic_launcher_round.png"))
    foreground(int(108 * f)).save(os.path.join(d, "ic_launcher_foreground.png"))
    print(name, "ok")
# Play-store-ish preview kept in project
legacy(512).save(os.path.join(os.path.dirname(__file__), "..", "logo-preview-512.png"))
print("done")
