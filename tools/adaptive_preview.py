#!/usr/bin/env python3
"""Preview: legacy square icons + simulated adaptive (108dp layer, 72dp crop) composite."""
import sys, struct, zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import gen_icons as G

CARD = (232, 235, 240)
LAYER = 432
VISIBLE = LAYER * 2 // 3      # launcher shows the central 72/108 dp
OUT = 256


def write_png(path, size, rows):
    raw = b''.join(b'\x00' + bytes(r) for r in rows)

    def chunk(t, d):
        return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)

    png = (b'\x89PNG\r\n\x1a\n' +
           chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)) +
           chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))
    Path(path).write_bytes(png)


def over(dst, src, size, ox=0, oy=0):
    """Composite straight-alpha src over dst (both RGBA bytearrays)."""
    for y in range(size):
        for x in range(size):
            o = (y * size + x) * 4
            a = src[o + 3] / 255.0
            if a <= 0.0:
                continue
            for k in range(3):
                dst[o + k] = int(round(src[o + k] * a + dst[o + k] * (1 - a)))
            dst[o + 3] = min(255, int(round(255 * a + dst[o + 3] * (1 - a))))


def adaptive(cfg, mask_shape):
    bg = G.render_variant('x', cfg, LAYER, G.GLYPH_FG, 'background', G.FG_SX)
    bg = bytearray(bg)
    fg = G.render_variant('x', cfg, LAYER, G.GLYPH_FG, 'foreground', G.FG_SX)
    over(bg, fg, LAYER)

    off = (LAYER - VISIBLE) // 2
    # area-average downsample of the visible window
    scale = VISIBLE / float(OUT)
    rows = []
    cx = cy = OUT / 2.0
    for y in range(OUT):
        row = bytearray()
        for x in range(OUT):
            sx0 = off + int(x * scale)
            sy0 = off + int(y * scale)
            sx1 = max(sx0 + 1, off + int((x + 1) * scale))
            sy1 = max(sy0 + 1, off + int((y + 1) * scale))
            acc = [0, 0, 0]
            n = 0
            for sy in range(sy0, sy1):
                for sx in range(sx0, sx1):
                    o = (sy * LAYER + sx) * 4
                    acc[0] += bg[o]
                    acc[1] += bg[o + 1]
                    acc[2] += bg[o + 2]
                    n += 1
            r, g, b = [v // n for v in acc]
            if mask_shape == 'circle':
                d = ((x + 0.5 - cx) ** 2 + (y + 0.5 - cy) ** 2) ** 0.5
                a = max(0.0, min(1.0, (OUT / 2.0) - d))
            elif mask_shape == 'squircle':
                a = 1.0
                rad = OUT * 0.30
                px, py = x + 0.5, y + 0.5
                qx = min(max(px, rad), OUT - rad)
                qy = min(max(py, rad), OUT - rad)
                dd = ((px - qx) ** 2 + (py - qy) ** 2) ** 0.5
                a = max(0.0, min(1.0, rad - dd))
            else:
                a = 1.0
            al = a
            row += bytes((int(round(r * al + CARD[0] * (1 - al))),
                          int(round(g * al + CARD[1] * (1 - al))),
                          int(round(b * al + CARD[2] * (1 - al))), 255))
        rows.append(row)
    return rows


def square(cfg, size=192):
    buf = G.render_variant('x', cfg, size, G.GLYPH_SQUARE, 'square', G.OPT_SX)
    rows = []
    for y in range(size):
        row = bytearray()
        for x in range(size):
            o = (y * size + x) * 4
            al = buf[o + 3] / 255.0
            row += bytes((int(round(buf[o] * al + CARD[0] * (1 - al))),
                          int(round(buf[o + 1] * al + CARD[1] * (1 - al))),
                          int(round(buf[o + 2] * al + CARD[2] * (1 - al))), 255))
        rows.append(row)
    return rows


def main():
    write_png('/storage/emulated/0/Download/appine-adaptive-preview.png', OUT,
              adaptive(G.VARIANTS['aurora'], 'circle'))
    write_png('/storage/emulated/0/Download/appine-adaptive-squircle.png', OUT,
              adaptive(G.VARIANTS['aurora'], 'squircle'))
    write_png('/storage/emulated/0/Download/appine-square-final.png', OUT,
              square(G.VARIANTS['aurora'], OUT))
    print('done')


if __name__ == '__main__':
    main()
