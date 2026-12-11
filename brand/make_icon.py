"""Draws the Band OTP icon (countdown ring + one star on green) and writes the band's 100x100 PNG.

Usage: python make_icon.py <output.png> [size]
The same shapes are in android/app/src/main/res/drawable/ic_launcher_foreground.xml; keep them in step.
"""
import math
import sys

from PIL import Image, ImageDraw

GREEN = (15, 140, 108, 255)      # #0F8C6C, the code colour in the band app
TRACK = (10, 107, 82, 255)       # #0A6B52, the unlit part of the ring
WHITE = (255, 255, 255, 255)
SCALE = 8                         # supersampling factor


def draw(size):
    unit = size * SCALE / 100.0   # the design is on a 100x100 grid

    def u(v):
        return v * unit

    img = Image.new("RGBA", (size * SCALE, size * SCALE), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, u(100) - 1, u(100) - 1], radius=u(24), fill=GREEN)

    def ring(start_deg, end_deg, colour):
        box = [u(50 - 35), u(50 - 35), u(50 + 35), u(50 + 35)]   # radius 31, stroke 8
        d.arc(box, start_deg, end_deg, fill=colour, width=round(u(8)))

    def dot(x, y, r, colour):
        d.ellipse([u(x - r), u(y - r), u(x + r), u(y + r)], fill=colour)

    ring(0, 360, TRACK)
    ring(-90, 180, WHITE)         # three quarters, from the top clockwise to the left
    dot(50, 19, 4, WHITE)         # round ends of the white arc
    dot(19, 50, 4, WHITE)

    for angle in (90, 30, 150):   # the three strokes of the star
        dx = 15 * math.cos(math.radians(angle))
        dy = 15 * math.sin(math.radians(angle))
        d.line([u(50 - dx), u(50 - dy), u(50 + dx), u(50 + dy)], fill=WHITE, width=round(u(7)))
        dot(50 - dx, 50 - dy, 3.5, WHITE)
        dot(50 + dx, 50 + dy, 3.5, WHITE)

    return img.resize((size, size), Image.LANCZOS)


if __name__ == "__main__":
    out = sys.argv[1]
    size = int(sys.argv[2]) if len(sys.argv) > 2 else 100
    draw(size).save(out)
