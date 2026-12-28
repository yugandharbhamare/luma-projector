"""Paints Luma's background: a snow peak at dusk. Original artwork, no source photo. Usage: landscape.py out.jpg"""
import sys

import numpy as np
from PIL import Image, ImageFilter

W, H = 1280, 720
rng = np.random.default_rng(11)


def noise(cells_x, cells_y, octaves=6, ridged=False):
    total, weight = np.zeros((H, W), np.float32), 0.0
    for o in range(octaves):
        size = (max(2, cells_x << o), max(2, cells_y << o))
        layer = Image.fromarray(rng.random((size[1], size[0]), np.float32)).resize((W, H), Image.BICUBIC)
        layer = np.asarray(layer)
        if ridged:
            layer = 1 - np.abs(2 * layer - 1)
        total += layer * 0.5 ** o
        weight += 0.5 ** o
    return total / weight


def ridge(base, height, cells, rough=0.5):
    line, amp, x = np.zeros(W), 1.0, np.arange(W)
    for o in range(7):
        n = cells * 2 ** o + 1
        line += np.interp(x, np.linspace(0, W, n), rng.random(n) - 0.5) * amp
        amp *= rough
    return base - height * line


yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
stops = [0, 0.25, 0.5, 0.68, 1]
colours = np.array([[14, 22, 48], [38, 52, 92], [110, 98, 132], [214, 150, 128], [226, 170, 140]], np.float32)
sky = np.stack([np.interp(yy / (H * 0.8), stops, colours[:, c]) for c in range(3)], -1)
cloud = np.clip(noise(3, 8) - 0.52, 0, 1)[..., None] * 2.2 * np.clip(yy / 300, 0, 1)[..., None]
image = sky * (1 - cloud * 0.5) + np.array([236, 176, 160], np.float32) * cloud * 0.5

# The peak: a broad dome with steep shoulders.
x = np.arange(W)
d = (x - 800) / 330.0
dome = 150 + 330 * (1 - np.exp(-np.abs(d) ** 1.7 * 1.25))
peak = dome + (ridge(0, 34, 9, 0.55))
# Gullies fan out from above the summit, so light and shade follow the slope.
rock = noise(10, 7, 6, ridged=True)
angle = np.arctan2(xx - 800, yy - 40) + (noise(5, 5, 5) - 0.5) * 0.34
reach = np.linspace(-1.8, 1.8, 2400)
gully = np.zeros(2400)
for cells, amp in [(13, 1.0), (29, 0.6), (61, 0.35), (127, 0.2)]:
    gully += np.interp(reach, np.linspace(-1.8, 1.8, cells), rng.random(cells) - 0.5) * amp
slope = np.convolve(np.gradient(gully) * 160, np.hanning(21) / 10, "same")
light = np.clip(0.52 + np.interp(angle, reach, slope) * 0.2 - np.tanh((xx - 815 - (yy - 150) * 0.12 + (rock - 0.6) * 150) / 45) * 0.24 + (np.roll(rock, (3, 4), (0, 1)) - rock) * 2.2, 0, 1)
ledge = np.sin((yy + (xx - 800) * 0.12 + rock * 50) / 6.0) * 0.5 + 0.5
snow = np.clip(1.25 - np.abs(light - 0.42) * 0.5 - ledge * 0.55 * np.clip((yy - 190) / 160, 0, 1) * rock * 1.6, 0, 1)
lit = np.array([255, 214, 190], np.float32) * light[..., None] + np.array([84, 92, 142], np.float32) * (1 - light[..., None])
bare = np.array([126, 96, 104], np.float32) * light[..., None] + np.array([50, 52, 88], np.float32) * (1 - light[..., None])
body = lit * snow[..., None] + bare * (1 - snow[..., None])
haze = np.clip((yy - 260) / 330, 0, 0.75)[..., None]
body = body * (1 - haze) + np.array([176, 134, 142], np.float32) * haze
mask = np.clip(yy - peak[None, :], 0, 1)[..., None]
image = image * (1 - mask) + body * mask

for base, height, cells, near, far in [
        (455, 120, 5, (98, 82, 116), (150, 116, 136)), (520, 110, 4, (58, 54, 90), (96, 80, 114)),
        (590, 100, 3, (30, 32, 60), (54, 52, 86)), (668, 80, 3, (12, 15, 32), (24, 27, 50))]:
    line = ridge(base, height, cells, 0.48)
    depth = np.clip((yy - line[None, :]) / 110, 0, 1)[..., None]
    colour = np.array(far, np.float32) * depth + np.array(near, np.float32) * (1 - depth)
    mask = np.clip(yy - line[None, :], 0, 1)[..., None]
    image = image * (1 - mask) + colour * mask

out = Image.fromarray(np.clip(image + rng.normal(0, 1.2, image.shape), 0, 255).astype(np.uint8))
out.filter(ImageFilter.GaussianBlur(0.5)).save(sys.argv[1], quality=88)
