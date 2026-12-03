#!/usr/bin/env python3
"""Contact sheet: the six generated square icons on a light card, 3 x 2 grid."""
import sys, struct, zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import gen_icons as G

RES = G.RES / 'mipmap-xxxhdpi'
NAMES = ['aurora', 'emerald', 'blue', 'aurora_magenta', 'emerald_cyan', 'blue_teal']
CELL = 192
PAD = 12
COLS, ROWS = 3, 2
W = COLS * (CELL + 2 * PAD)
H = ROWS * (CELL + 2 * PAD)
CARD = (232, 235, 240)


def main():
    out = bytearray()
    for _ in range(W * H):
        out += bytes(CARD + (255,))
    for i, name in enumerate(NAMES):
        w, h, rows = G.decode(str(RES / ('ic_launcher_%s.png' % name)))
        ox = (i % COLS) * (CELL + 2 * PAD) + PAD
        oy = (i // COLS) * (CELL + 2 * PAD) + PAD
        for y in range(h):
            for x in range(w):
                o = (y * w + x) * 4
                src = rows[y][x * 4:x * 4 + 4]
                a = src[3] / 255.0
                d = ((oy + y) * W + ox + x) * 4
                for k in range(3):
                    out[d + k] = int(round(src[k] * a + CARD[k] * (1 - a)))
    raw = b''.join(b'\x00' + bytes(out[y * W * 4:(y + 1) * W * 4]) for y in range(H))

    def chunk(t, d):
        return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)

    png = (b'\x89PNG\r\n\x1a\n' +
           chunk(b'IHDR', struct.pack('>IIBBBBB', W, H, 8, 6, 0, 0, 0)) +
           chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))
    Path('/storage/emulated/0/Download/appine-icons-final.png').write_bytes(png)
    print('sheet', W, H)


if __name__ == '__main__':
    main()
