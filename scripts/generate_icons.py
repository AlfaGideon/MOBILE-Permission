#!/usr/bin/env python3
"""
Генерация PNG-иконок приложения (без внешних зависимостей).

Создаёт иконку «щит с замком» в плотностях mipmap-*:
    mipmap-mdpi/48, hdpi/72, xhdpi/96, xxhdpi/144, xxxhdpi/192

Использование:
    python3 scripts/generate_icons.py
"""
import math
import os
import struct
import zlib

DENSITIES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}

BG_DARK = (11, 18, 32)
BG_MID = (24, 40, 68)
GREEN = (61, 220, 132)
GREEN_DARK = (28, 168, 96)
SAMPLES = 3  # суперсэмплинг по каждой оси


def lerp(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def bezier(p0, p1, p2, steps=24):
    """Квадратичная кривая Безье — список точек."""
    pts = []
    for i in range(steps + 1):
        t = i / steps
        inv = 1 - t
        x = inv * inv * p0[0] + 2 * inv * t * p1[0] + t * t * p2[0]
        y = inv * inv * p0[1] + 2 * inv * t * p1[1] + t * t * p2[1]
        pts.append((x, y))
    return pts


def shield_polygon(cx, s):
    """Вершины щита в координатах холста 108x108."""
    top, bottom = 20 * s, 88 * s
    half = 25 * s
    pts = [(cx - half, top), (cx + half, top)]
    # Правая сторона: плавный переход в остриё
    pts += bezier((cx + half, top), (cx + half, bottom - 8 * s), (cx, bottom))[1:]
    # Левая сторона: зеркально
    pts += bezier((cx, bottom), (cx - half, bottom - 8 * s), (cx - half, top))[1:]
    return pts


def point_in_polygon(x, y, poly):
    inside = False
    n = len(poly)
    j = n - 1
    for i in range(n):
        xi, yi = poly[i]
        xj, yj = poly[j]
        if (yi > y) != (yj > y):
            if x < (xj - xi) * (y - yi) / (yj - yi) + xi:
                inside = not inside
        j = i
    return inside


def render(size):
    """Возвращает RGBA-пиксели иконки заданного размера."""
    s = size / 108.0
    cx = cy = (size - 1) / 2.0

    shield = shield_polygon(cx, s)
    lock_body = (cx - 11 * s, 51 * s, cx + 11 * s, 70 * s)
    shackle_cx, shackle_cy = cx, 51 * s
    shackle_r, shackle_w = 7.5 * s, 4.6 * s

    px = [[(0, 0, 0, 0) for _ in range(size)] for _ in range(size)]
    step = 1.0 / SAMPLES
    offset = step / 2.0

    for y in range(size):
        for x in range(size):
            bg_hits = 0
            shield_hits = 0
            lock_hits = 0

            for sy in range(SAMPLES):
                for sx in range(SAMPLES):
                    fx = x + offset + sx * step
                    fy = y + offset + sy * step
                    dist = math.hypot(fx - cx, fy - cy)
                    if dist <= size * 0.49:
                        bg_hits += 1
                    if point_in_polygon(fx, fy, shield):
                        shield_hits += 1
                    in_body = (
                        lock_body[0] <= fx <= lock_body[2]
                        and lock_body[1] <= fy <= lock_body[3]
                    )
                    if not in_body and fy <= shackle_cy:
                        d = math.hypot(fx - shackle_cx, fy - shackle_cy)
                        if shackle_r - shackle_w / 2 <= d <= shackle_r + shackle_w / 2:
                            in_body = True
                    if in_body:
                        lock_hits += 1

            total = SAMPLES * SAMPLES
            if bg_hits == 0 and shield_hits == 0 and lock_hits == 0:
                continue

            if lock_hits > 0:
                color, alpha = BG_DARK, lock_hits / total
            elif shield_hits > 0:
                t = max(0.0, min(1.0, (x + y) / (2.0 * size)))
                color = lerp(GREEN, GREEN_DARK, t * 0.55)
                alpha = shield_hits / total
            else:
                t = max(0.0, min(1.0, (x + y) / (2.0 * size)))
                color = lerp(BG_MID, BG_DARK, t)
                alpha = bg_hits / total

            px[y][x] = (color[0], color[1], color[2], int(round(alpha * 255)))

    return px


def write_png(path, pixels):
    size = len(pixels)
    raw = bytearray()
    for row in pixels:
        raw.append(0)  # filter type 0
        for r, g, b, a in row:
            raw += bytes((r, g, b, a))

    def chunk(tag, data):
        out = struct.pack(">I", len(data)) + tag + data
        return out + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(bytes(raw), 9))
    png += chunk(b"IEND", b"")

    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as fh:
        fh.write(png)


def main():
    root = os.path.join(
        os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app", "src", "main", "res"
    )
    for density, size in DENSITIES.items():
        pixels = render(size)
        for name in ("ic_launcher", "ic_launcher_round"):
            path = os.path.join(root, f"mipmap-{density}", f"{name}.png")
            write_png(path, pixels)
            print(f"✅ {path} ({size}x{size})")


if __name__ == "__main__":
    main()
