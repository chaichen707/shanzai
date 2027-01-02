#!/usr/bin/env python3
# 生成简单的应用图标：蓝底白色下载箭头
import struct, zlib, os

def png(path, size):
    W = H = size
    bg = (30, 136, 229, 255)      # 蓝色
    fg = (255, 255, 255, 255)     # 白色
    rows = []
    cx = W / 2
    shaft_w = W * 0.16
    shaft_top, shaft_bot = H * 0.18, H * 0.52
    head_bot = H * 0.74
    bar_top, bar_bot = H * 0.82, H * 0.88
    bar_half = W * 0.30
    for y in range(H):
        row = bytearray([0])
        for x in range(W):
            c = bg
            # 圆角
            r = W * 0.18
            dx = min(x, W - 1 - x); dy = min(y, H - 1 - y)
            if dx < r and dy < r:
                if (r - dx) ** 2 + (r - dy) ** 2 > r * r:
                    c = (0, 0, 0, 0)
            if isinstance(c, tuple) and len(c) == 4 and c[3] > 0:
                if shaft_top <= y <= shaft_bot and abs(x - cx) <= shaft_w / 2:
                    c = fg
                elif shaft_bot < y <= head_bot:
                    t = (y - shaft_bot) / (head_bot - shaft_bot)
                    half = W * 0.30 * (1 - t)
                    if abs(x - cx) <= half:
                        c = fg
                elif bar_top <= y <= bar_bot and abs(x - cx) <= bar_half:
                    c = fg
            row.extend(c)
        rows.append(bytes(row))
    raw = b"".join(rows)
    def chunk(typ, data):
        return struct.pack(">I", len(data)) + typ + data + struct.pack(">I", zlib.crc32(typ + data) & 0xffffffff)
    ihdr = struct.pack(">IIBBBBB", W, H, 8, 6, 0, 0, 0)
    out = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(out)

base = os.path.join(os.path.dirname(__file__), "app", "res")
for d, s in [("mipmap-mdpi", 48), ("mipmap-hdpi", 72), ("mipmap-xhdpi", 96), ("mipmap-xxhdpi", 144), ("mipmap-xxxhdpi", 192)]:
    png(os.path.join(base, d, "ic_launcher.png"), s)
print("icons ok")
