#!/usr/bin/env python3
"""Render padding/optical-centering candidates as preview PNGs on a light card."""
import sys, struct, zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import gen_icons as G

OUT = 256
CANDIDATES = [
    ('pad-a', 0.80, 0.020, 'A · 轻微右移'),
    ('pad-b', 0.76, 0.032, 'B · 缩小 + 右移'),
    ('pad-c', 0.80, 0.035, 'C · 强右移'),
]
CARD = (232, 235, 240)


def write_png(path, size, rows):
    raw = b''.join(b'\x00' + bytes(r) for r in rows)

    def chunk(t, d):
        return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)

    png = (b'\x89PNG\r\n\x1a\n' +
           chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)) +
           chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))
    Path(path).write_bytes(png)


def main():
    cfg = G.VARIANTS['aurora']
    for name, ratio, sx, label in CANDIDATES:
        buf = G.render_variant('aurora', cfg, OUT, ratio, 'square', sx)
        rows = []
        for y in range(OUT):
            row = bytearray()
            for x in range(OUT):
                o = (y * OUT + x) * 4
                r, g, b, a = buf[o], buf[o + 1], buf[o + 2], buf[o + 3]
                al = a / 255.0
                row += bytes((round(r * al + CARD[0] * (1 - al)),
                              round(g * al + CARD[1] * (1 - al)),
                              round(b * al + CARD[2] * (1 - al)), 255))
            rows.append(row)
        path = '/storage/emulated/0/Download/appine-%s.png' % name
        write_png(path, OUT, rows)

        # report margins + mass centroid on the glyph mask
        m, _ = G.masks(OUT, ratio, sx, 0.0)
        xs = []
        ys = []
        for y in range(OUT):
            for x in range(OUT):
                if m[y * OUT + x] > 0.02:
                    xs.append(x)
                    ys.append(y)
        cx = sum(xs) / len(xs)
        print('%-6s %s  margin L %.1f%% R %.1f%%  centroid x %.1f / center %.1f'
              % (name, label, 100.0 * min(xs) / OUT, 100.0 * (OUT - 1 - max(xs)) / OUT,
                 cx, (OUT - 1) / 2.0))


if __name__ == '__main__':
    main()
