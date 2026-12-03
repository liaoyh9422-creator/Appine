#!/usr/bin/env python3
"""Generate Appine launcher icon variants (square / round / adaptive fg+bg)."""
import struct, zlib, math
from array import array
from collections import deque
from pathlib import Path

SRC = '/storage/emulated/0/Download/TablerDeviceIpadCode.png'
RES = Path('/data/user/0/ai.antigem/files/home/projects/Appine/app/src/main/res')
DENS = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
FGDENS = {'mdpi': 108, 'hdpi': 162, 'xhdpi': 216, 'xxhdpi': 324, 'xxxhdpi': 432}

# Glyph scale and optical centering: the artwork is left-heavy (tablet body on the
# left, chevrons bottom-right), so bbox centering reads as shifted left.
GLYPH_SQUARE = 0.76
GLYPH_ROUND = 0.66
GLYPH_FG = 0.507
OPT_SX = 0.032
FG_SX = 0.021

VARIANTS = {
    'aurora': dict(bg1=(8, 17, 31), bg2=(5, 46, 52), glow1=(16, 185, 129), glow2=(34, 211, 238),
                   base1=(52, 211, 153), base2=(34, 211, 238), chev=None, white=False),
    'emerald': dict(bg1=(3, 32, 30), bg2=(2, 12, 16), glow1=(16, 185, 129), glow2=(52, 211, 153),
                    base1=(240, 253, 250), base2=(167, 243, 208), chev=None, white=True),
    'blue': dict(bg1=(11, 18, 32), bg2=(16, 42, 67), glow1=(88, 166, 255), glow2=(34, 211, 238),
                 base1=(88, 166, 255), base2=(34, 211, 238), chev=None, white=False),
    'aurora_magenta': dict(bg1=(8, 17, 31), bg2=(5, 46, 52), glow1=(16, 185, 129), glow2=(34, 211, 238),
                           base1=(52, 211, 153), base2=(34, 211, 238),
                           chev=((244, 114, 182), (192, 132, 252)), white=False),
    'emerald_cyan': dict(bg1=(3, 32, 30), bg2=(2, 12, 16), glow1=(16, 185, 129), glow2=(52, 211, 153),
                         base1=(240, 253, 250), base2=(167, 243, 208),
                         chev=((34, 211, 238), (96, 165, 250)), white=True),
    'blue_teal': dict(bg1=(11, 18, 32), bg2=(16, 42, 67), glow1=(88, 166, 255), glow2=(34, 211, 238),
                      base1=(88, 166, 255), base2=(34, 211, 238),
                      chev=((52, 211, 153), (45, 212, 191)), white=False),
}


# ---------------------------------------------------------------- source decode
def decode(path):
    data = open(path, 'rb').read()
    pos, idat = 8, b''
    while pos < len(data):
        n = struct.unpack('>I', data[pos:pos + 4])[0]
        typ = data[pos + 4:pos + 8]
        chunk = data[pos + 8:pos + 8 + n]
        pos += 12 + n
        if typ == b'IHDR':
            w, h = struct.unpack('>II', chunk[:8])
        elif typ == b'IDAT':
            idat += chunk
        elif typ == b'IEND':
            break
    raw = zlib.decompress(idat)
    stride = w * 4
    prev = bytearray(stride)
    p = 0
    rows = []
    for _ in range(h):
        f = raw[p]; p += 1
        row = bytearray(raw[p:p + stride]); p += stride
        for x in range(stride):
            a = row[x - 4] if x >= 4 else 0
            b = prev[x]
            c = prev[x - 4] if x >= 4 else 0
            if f == 1:
                row[x] = (row[x] + a) & 255
            elif f == 2:
                row[x] = (row[x] + b) & 255
            elif f == 3:
                row[x] = (row[x] + ((a + b) >> 1)) & 255
            elif f == 4:
                pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                row[x] = (row[x] + (a if pa <= pb and pa <= pc else (b if pb <= pc else c))) & 255
        rows.append(row)
        prev = row
    return w, h, rows


W, H, SROW = decode(SRC)
CROP_X, CROP_Y, CROP = 75, 50, 500

# separate the two chevrons with connected components
_alpha = lambda x, y: SROW[y][x * 4 + 3]
_mask_bin = [[_alpha(x, y) > 96 for x in range(W)] for y in range(H)]
_seen = [[False] * W for _ in range(H)]
CHEV = set()
for y in range(H):
    for x in range(W):
        if _mask_bin[y][x] and not _seen[y][x]:
            q = deque([(x, y)])
            _seen[y][x] = True
            pts = []
            while q:
                cx, cy = q.popleft()
                pts.append((cx, cy))
                for dx in (-1, 0, 1):
                    for dy in (-1, 0, 1):
                        nx, ny = cx + dx, cy + dy
                        if 0 <= nx < W and 0 <= ny < H and _mask_bin[ny][nx] and not _seen[ny][nx]:
                            _seen[ny][nx] = True
                            q.append((nx, ny))
            xs = [p[0] for p in pts]
            ys = [p[1] for p in pts]
            if 3000 < len(pts) < 20000 and min(ys) > 300 and min(xs) > 300:
                CHEV.update(pts)


def _bilinear(get, u, v):
    x = min(max(0.0, u), CROP - 1.001)
    y = min(max(0.0, v), CROP - 1.001)
    x0 = int(x); y0 = int(y)
    fx = x - x0; fy = y - y0
    return (get(x0, y0) * (1 - fx) * (1 - fy) + get(x0 + 1, y0) * fx * (1 - fy) +
            get(x0, y0 + 1) * (1 - fx) * fy + get(x0 + 1, y0 + 1) * fx * fy)


def glyph_alpha(u, v):
    return _bilinear(lambda x, y: SROW[CROP_Y + y][(CROP_X + x) * 4 + 3], u, v) / 255.0


def chev_alpha(u, v):
    return _bilinear(
        lambda x, y: SROW[CROP_Y + y][(CROP_X + x) * 4 + 3] if (CROP_X + x, CROP_Y + y) in CHEV else 0,
        u, v) / 255.0


# ---------------------------------------------------------------- helpers
def lerp(a, b, t):
    return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t)


def box_blur(src, size, radius):
    if radius < 1:
        return src
    tmp = array('f', bytes(4 * size * size))
    out = array('f', bytes(4 * size * size))
    for y in range(size):
        base = y * size
        pref = [0.0] * (size + 1)
        s = 0.0
        for x in range(size):
            s += src[base + x]
            pref[x + 1] = s
        for x in range(size):
            l = x - radius
            if l < 0:
                l = 0
            r = x + radius + 1
            if r > size:
                r = size
            tmp[base + x] = (pref[r] - pref[l]) / (r - l)
    for x in range(size):
        pref = [0.0] * (size + 1)
        s = 0.0
        for y in range(size):
            s += tmp[y * size + x]
            pref[y + 1] = s
        for y in range(size):
            l = y - radius
            if l < 0:
                l = 0
            r = y + radius + 1
            if r > size:
                r = size
            out[y * size + x] = (pref[r] - pref[l]) / (r - l)
    return out


def masks(size, ratio, sx=0.0, sy=0.0):
    glyph = max(1, int(round(size * ratio)))
    off_x = (size - glyph) / 2.0 + size * sx
    off_y = (size - glyph) / 2.0 + size * sy
    m = array('f', bytes(4 * size * size))
    c = array('f', bytes(4 * size * size))
    step = CROP / float(glyph)
    for y in range(size):
        v = (y - off_y) * step
        if v < 0.0 or v >= CROP:
            continue
        base = y * size
        for x in range(size):
            u = (x - off_x) * step
            if u < 0.0 or u >= CROP:
                continue
            a = glyph_alpha(u, v)
            if a <= 0.002:
                continue
            m[base + x] = a
            ca = chev_alpha(u, v)
            if ca > 0.002:
                c[base + x] = ca
    return m, c


def write_png(path, size, buf):
    raw = b''.join(b'\x00' + bytes(buf[y * size * 4:(y + 1) * size * 4]) for y in range(size))

    def chunk(t, d):
        return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)

    png = (b'\x89PNG\r\n\x1a\n' +
           chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)) +
           chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))
    Path(path).write_bytes(png)


def rrect_cov(size, x, y):
    """Antialiased rounded-square coverage for legacy (non-adaptive) icons."""
    rad = size * 0.22
    hit = 0
    for sy in range(2):
        for sx in range(2):
            px = x + (sx + 0.5) / 2.0
            py = y + (sy + 0.5) / 2.0
            cx = min(max(px, rad), size - rad)
            cy = min(max(py, rad), size - rad)
            if (px - cx) ** 2 + (py - cy) ** 2 <= rad * rad:
                hit += 1
    return hit / 4.0


def circle_cov(size, x, y):
    r = size / 2.0
    cx = cy = r
    hit = 0
    for sy in range(4):
        for sx in range(4):
            dx = x + (sx + 0.5) / 4.0 - cx
            dy = y + (sy + 0.5) / 4.0 - cy
            if dx * dx + dy * dy <= r * r:
                hit += 1
    return hit / 16.0


# ---------------------------------------------------------------- rendering
def render_variant(name, cfg, size, ratio, mode, sx=0.0, sy=0.0):
    """mode: square | round | foreground | background"""
    m, c = masks(size, ratio, sx, sy)
    draw_glyph = mode != 'background'
    glow = box_blur(m, size, max(1, int(size * 0.043))) if mode != 'foreground' else None
    chevglow = None
    if c is not None and cfg['chev'] and mode != 'foreground' and max(c) > 0:
        chevglow = box_blur(c, size, max(1, int(size * 0.032)))
    buf = bytearray(size * size * 4)
    inv = 2.0 * (size - 1) if size > 1 else 1.0
    base1, base2 = cfg['base1'], cfg['base2']
    white = cfg['white']
    for y in range(size):
        for x in range(size):
            if mode == 'foreground':
                r = g = b = 0.0
                a = 0.0
                idx = y * size + x
                ma = m[idx]
                if ma > 0.002:
                    t = (x + y) / inv
                    col = (245.0, 255.0, 252.0) if white else lerp(base1, base2, t)
                    if c[idx] > 0.002 and cfg['chev']:
                        mix = min(1.0, c[idx] / ma)
                        col = lerp(col, lerp(cfg['chev'][0], cfg['chev'][1], t), mix)
                    r, g, b = col
                    a = ma
                o = (y * size + x) * 4
                buf[o] = int(round(r))
                buf[o + 1] = int(round(g))
                buf[o + 2] = int(round(b))
                buf[o + 3] = int(round(a * 255))
                continue

            t = (x + y) / inv
            r, g, b = lerp(cfg['bg1'], cfg['bg2'], t)
            for cx, cy, col, st in ((size * 0.78, size * 0.82, cfg['glow1'], 0.30),
                                    (size * 0.20, size * 0.18, cfg['glow2'], 0.18)):
                dx = (x - cx) / size
                dy = (y - cy) / size
                d = math.sqrt(dx * dx + dy * dy)
                a = (1.0 - d * 1.7) * st
                if a > 0.0:
                    r += (col[0] - r) * a
                    g += (col[1] - g) * a
                    b += (col[2] - b) * a
            if glow is not None:
                ga = glow[y * size + x] * 0.26
                if ga > 0.004:
                    gc = base2
                    r += (gc[0] - r) * ga
                    g += (gc[1] - g) * ga
                    b += (gc[2] - b) * ga
            if chevglow is not None:
                ga = chevglow[y * size + x] * 0.30
                if ga > 0.004:
                    gc = cfg['chev'][1]
                    r += (gc[0] - r) * ga
                    g += (gc[1] - g) * ga
                    b += (gc[2] - b) * ga
            if m is not None and draw_glyph:
                ma = m[y * size + x]
                if ma > 0.002:
                    col = (245.0, 255.0, 252.0) if white else lerp(base1, base2, t)
                    if c[y * size + x] > 0.002 and cfg['chev']:
                        mix = min(1.0, c[y * size + x] / ma)
                        col = lerp(col, lerp(cfg['chev'][0], cfg['chev'][1], t), mix)
                    r += (col[0] - r) * ma
                    g += (col[1] - g) * ma
                    b += (col[2] - b) * ma
            alpha = 1.0
            if mode == 'round':
                alpha = circle_cov(size, x, y)
            elif mode == 'square':
                alpha = rrect_cov(size, x, y)
            o = (y * size + x) * 4
            if alpha <= 0.002:
                buf[o] = buf[o + 1] = buf[o + 2] = buf[o + 3] = 0
            else:
                buf[o] = int(round(min(255.0, max(0.0, r))))
                buf[o + 1] = int(round(min(255.0, max(0.0, g))))
                buf[o + 2] = int(round(min(255.0, max(0.0, b))))
                buf[o + 3] = int(round(alpha * 255))
    return buf


def main():
    for d, size in DENS.items():
        folder = RES / ('mipmap-' + d)
        folder.mkdir(parents=True, exist_ok=True)
        for name, cfg in VARIANTS.items():
            write_png(folder / ('ic_launcher_%s.png' % name), size,
                      render_variant(name, cfg, size, GLYPH_SQUARE, 'square', OPT_SX))
            write_png(folder / ('ic_launcher_%s_round.png' % name), size,
                      render_variant(name, cfg, size, GLYPH_ROUND, 'round', OPT_SX))
        print('density', d, 'done', flush=True)

    for d, size in FGDENS.items():
        folder = RES / ('mipmap-' + d)
        folder.mkdir(parents=True, exist_ok=True)
        for name, cfg in VARIANTS.items():
            write_png(folder / ('ic_launcher_%s_foreground.png' % name), size,
                      render_variant(name, cfg, size, GLYPH_FG, 'foreground', FG_SX))
            write_png(folder / ('ic_launcher_%s_background.png' % name), size,
                      render_variant(name, cfg, size, GLYPH_FG, 'background', FG_SX))
        print('fg density', d, 'done', flush=True)

    anydpi = RES / 'mipmap-anydpi-v26'
    anydpi.mkdir(parents=True, exist_ok=True)
    tpl = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/ic_launcher_%(n)s_background" />
    <foreground android:drawable="@mipmap/ic_launcher_%(n)s_foreground" />
    <monochrome android:drawable="@mipmap/ic_launcher_%(n)s_foreground" />
</adaptive-icon>
'''
    for name in VARIANTS:
        (anydpi / ('ic_launcher_%s.xml' % name)).write_text(tpl % {'n': name})
    print('adaptive xml done')


if __name__ == '__main__':
    main()
