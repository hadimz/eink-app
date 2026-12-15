#!/usr/bin/env python3
"""Draws the launcher icon (white house on a black rounded square) as PNGs, no dependencies."""
import os
import struct
import sys
import zlib

SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144}


def inside_house(x, y):
    # Coordinates in a 0..1 square.
    roof = y >= 0.22 and y <= 0.50 and abs(x - 0.5) <= (y - 0.22) / 0.28 * 0.34
    body = 0.30 <= x <= 0.70 and 0.48 <= y <= 0.80
    door = 0.44 <= x <= 0.56 and 0.62 <= y <= 0.80
    return (roof or body) and not door


def inside_rounded(x, y, r=0.18):
    cx = min(max(x, r), 1 - r)
    cy = min(max(y, r), 1 - r)
    return (x - cx) ** 2 + (y - cy) ** 2 <= r * r


def pixel(n, px, py):
    ss = 4  # supersampling for smooth edges
    a = w = 0
    for i in range(ss):
        for j in range(ss):
            x = (px + (i + 0.5) / ss) / n
            y = (py + (j + 0.5) / ss) / n
            if inside_rounded(x, y):
                a += 1
                if inside_house(x, y):
                    w += 1
    if a == 0:
        return (0, 0, 0, 0)
    g = round(255 * w / a)
    return (g, g, g, round(255 * a / (ss * ss)))


def png(n):
    raw = bytearray()
    for y in range(n):
        raw.append(0)
        for x in range(n):
            raw.extend(pixel(n, x, y))

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", n, n, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(bytes(raw), 9))
            + chunk(b"IEND", b""))


def main(res_dir):
    for density, n in SIZES.items():
        d = os.path.join(res_dir, "drawable-" + density)
        os.makedirs(d, exist_ok=True)
        with open(os.path.join(d, "ic_launcher.png"), "wb") as f:
            f.write(png(n))


if __name__ == "__main__":
    main(sys.argv[1])
