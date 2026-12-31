"""Draws the Vita's icon and start screen. The Vita only installs 8-bit palette PNGs."""
from PIL import Image, ImageDraw, ImageFont
import os
S = 4
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'vita', 'sce_sys')
BLUE, GOLD, WHITE = (92, 200, 255), (255, 209, 102), (234, 240, 255)
FONT = '/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf'

def back(w, h):
    im = Image.new('RGB', (w * S, h * S))
    d = ImageDraw.Draw(im)
    for y in range(h * S):
        t = y / (h * S)
        d.line([(0, y), (w * S, y)], fill=(int(14 + 16 * t), int(20 + 26 * t), int(36 + 52 * t)))
    return im, d

def mark(d, cx, cy, u):  # a handheld with a shining screen
    u *= S; cx *= S; cy *= S
    d.rounded_rectangle([cx - 25 * u, cy - 14 * u, cx + 25 * u, cy + 14 * u], 7 * u, outline=BLUE, width=int(3 * u))
    for x in (-19, 19): d.ellipse([cx + (x - 2.4) * u, cy - 2.4 * u, cx + (x + 2.4) * u, cy + 2.4 * u], fill=BLUE)
    a, b = 9.5 * u, 2.6 * u
    d.polygon([(cx, cy - a), (cx + b, cy - b), (cx + a, cy), (cx + b, cy + b), (cx, cy + a), (cx - b, cy + b), (cx - a, cy), (cx - b, cy - b)], fill=GOLD)

def words(d, x, y, s, size, fill, anchor='mm'): d.text((x * S, y * S), s, font=ImageFont.truetype(FONT, size * S), fill=fill, anchor=anchor)
def save(im, w, h, name): im.resize((w, h), Image.LANCZOS).quantize(128, dither=Image.Dither.NONE).save(os.path.join(OUT, name), optimize=True)

im, d = back(128, 128); mark(d, 64, 64, 2.1); save(im, 128, 128, 'icon0.png')
im, d = back(840, 500); mark(d, 420, 120, 4); words(d, 420, 225, 'PhoneShine', 44, WHITE); save(im, 840, 500, 'livearea/contents/bg.png')
im, d = back(280, 158); mark(d, 140, 62, 2.2); words(d, 140, 125, 'Start', 24, WHITE); save(im, 280, 158, 'livearea/contents/startup.png')
