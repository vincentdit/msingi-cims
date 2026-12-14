#!/usr/bin/env python3
"""
b358: finds where the demonstration college shows in the manual's screenshots, so that CIMS can print each college's manual with its
own name, logo, colours and contacts in the screens (ManualImages). Reads backend/src/main/resources/manual/img/*.jpg, writes
backend/src/main/resources/manual/marks.json:

    { "image9.jpg": [ {"kind": "NAME", "text": "Msingi Demo Technical College", "box": [x, y, w, h], "room": 640,
                       "bg": "#ffffff", "ink": "#5b6470", "weight": "Regular"}, ... ] }

kinds: NAME (the college's name), SHORT (its short name), BADGE (the round initials mark: the college's logo goes there), REG (the
NACTVET registration number), PHONE, EMAIL (the part after @ is the college's), FOOTER (the portal's footer line: name · NACTVET
registration · phone · email; "size" is the height of the name's ink, to size the type by). Run after build_manual.py:

    python tools/manual/find_marks.py

Needs tesseract (5.x), numpy and Pillow, and the Inter fonts in backend/src/main/resources/manual/fonts.
"""
import csv
import io
import json
import os
import re
import subprocess
import sys

import numpy as np
from PIL import Image, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
RES = os.path.join(ROOT, 'backend', 'src', 'main', 'resources', 'manual')
IMG = os.path.join(RES, 'img')
FONTS = {w: os.path.join(RES, 'fonts', f'Inter-{w}.otf') for w in ('Regular', 'Medium', 'SemiBold', 'Bold')}
DEMO_PRIMARY = np.array([0x1F, 0x4E, 0x8C], dtype=float)
NAME = ['msingi', 'demo', 'technical', 'college']
# the headers every screen shares, which reading the text misses (the initials mark, small type): where they are on a screenshot taken
# from the top of the page, and what they hold; a screenshot whose top-left matches the reference has them at the same place
HEADERS = [
    ('image9.jpg', [0, 0, 230, 52], [('BADGE', 'MD', [20, 9, 36, 36]), ('SHORT', 'MDTC', [66, 13, 42, 11], 'Bold'),
                                     ('NAME', 'Msingi Demo Technical College', [66, 32, 153, 10], 'Regular')]),
    ('image18.jpg', [0, 0, 240, 108], [('BADGE', 'MDTC', [32, 20, 72, 72]), ('SHORT', 'MDTC', [130, 22, 97, 25], 'Bold')]),
    ('image4.jpg', [0, 0, 200, 60], [('SHORT', 'MDTC', [17, 20, 43, 11], 'Bold')]),
]


def ocr(path):
    words = []
    for psm in ('11', '3'):
        cache = os.environ.get('OCR_CACHE') and os.path.join(os.environ['OCR_CACHE'], os.path.basename(path) + '.' + psm + '.tsv')
        if cache and os.path.exists(cache):
            out = open(cache).read()
        else:
            out = subprocess.run(['tesseract', path, '-', '--psm', psm, 'tsv'], capture_output=True, text=True).stdout
            if cache:
                open(cache, 'w').write(out)
        for r in csv.DictReader(io.StringIO(out), delimiter='\t', quoting=csv.QUOTE_NONE):
            t = (r.get('text') or '').strip()
            if not t or float(r.get('conf') or -1) < 25:
                continue
            b = [int(r['left']), int(r['top']), int(r['width']), int(r['height'])]
            if any(w['t'] == t and iou(w['b'], b) > 0.5 for w in words):
                continue
            words.append({'t': t, 'b': b})
    return words


def iou(a, b):
    x1, y1 = max(a[0], b[0]), max(a[1], b[1])
    x2, y2 = min(a[0] + a[2], b[0] + b[2]), min(a[1] + a[3], b[1] + b[3])
    inter = max(0, x2 - x1) * max(0, y2 - y1)
    return inter / float(a[2] * a[3] + b[2] * b[3] - inter or 1)


def lines(words):
    """Words on one line, left to right, close enough to be one phrase."""
    out = []
    for w in sorted(words, key=lambda w: (w['b'][1], w['b'][0])):
        cy = w['b'][1] + w['b'][3] / 2
        for ln in out:
            last = ln[-1]['b']
            if abs(cy - (last[1] + last[3] / 2)) < max(last[3], w['b'][3]) * 0.45 and 0 <= w['b'][0] - (last[0] + last[2]) < max(last[3], w['b'][3]) * 1.1:
                ln.append(w)
                break
        else:
            out.append([w])
    return out


def union(ws):
    x1 = min(w['b'][0] for w in ws)
    y1 = min(w['b'][1] for w in ws)
    x2 = max(w['b'][0] + w['b'][2] for w in ws)
    y2 = max(w['b'][1] + w['b'][3] for w in ws)
    return [x1, y1, x2 - x1, y2 - y1]


def hexc(c):
    return '#%02x%02x%02x' % tuple(int(round(v)) for v in c[:3])


def colours(a, box):
    x, y, w, h = box
    H, W = a.shape[:2]
    ring = np.concatenate([a[max(0, y - 3):y - 1, max(0, x - 2):x + w + 2].reshape(-1, 3), a[y + h + 1:y + h + 3, max(0, x - 2):x + w + 2].reshape(-1, 3),
                           a[y:y + h, max(0, x - 3):max(0, x - 1)].reshape(-1, 3), a[y:y + h, x + w + 1:x + w + 3].reshape(-1, 3)])
    bg = np.median(ring, axis=0) if len(ring) else np.array([255, 255, 255.0])
    inside = a[y:y + h, x:x + w].reshape(-1, 3)
    d = np.linalg.norm(inside - bg, axis=1)
    ink = np.median(inside[d >= np.percentile(d, 92)], axis=0) if len(inside) else np.zeros(3)
    return bg, ink


def room(a, box, bg):
    """How wide the text may grow to the right before it meets something else."""
    x, y, w, h = box
    H, W = a.shape[:2]
    col = x + w + 2
    while col < W - 4:
        strip = a[y:y + h, col]
        if np.linalg.norm(strip - bg, axis=1).max() > 40:
            break
        col += 1
    return max(w, col - x - 10)


def tight(a, box, bg):
    """The box shrunk (or grown by a pixel or two) to the ink of the text."""
    x, y, w, h = box
    x0, y0 = max(0, x - 2), max(0, y - 2)
    reg = a[y0:y + h + 2, x0:x + w + 2]
    ink = np.linalg.norm(reg - bg, axis=2) > 60
    if not ink.any():
        return box
    ys, xs = np.where(ink)
    return [int(x0 + xs.min()), int(y0 + ys.min()), int(xs.max() - xs.min() + 1), int(ys.max() - ys.min() + 1)]


def weight(a, text, box, bg):
    """The Inter weight that draws the text as wide and as dark as it is on the screen."""
    x, y, w, h = box
    d = np.linalg.norm(a[y:y + h, x:x + w] - bg, axis=2)
    density = (d / max(d.max(), 1)).mean()
    best = None
    for wname, path in FONTS.items():
        f = ImageFont.truetype(path, 100)
        l, t, r, b = f.getbbox(text)
        size = max(4, int(round(100 * h / float(b - t or 1))))
        f = ImageFont.truetype(path, size)
        l, t, r, b = f.getbbox(text)
        im = Image.new('L', (r - l + 4, b - t + 4), 0)
        from PIL import ImageDraw
        ImageDraw.Draw(im).text((2 - l, 2 - t), text, font=f, fill=255)
        m = np.asarray(im, dtype=float)[2:2 + b - t, 2:2 + r - l] / 255.0
        err = abs((r - l) - w) / w + abs(m.mean() - density) / max(density, 0.05)
        if best is None or err < best[0]:
            best = (err, wname)
    return best[1]


def badge(a, box):
    """The round mark around white initials: grows from the text out to where the colour ends."""
    x, y, w, h = box
    cx, cy = x + w // 2, y + h // 2
    H, W = a.shape[:2]

    def inside(px, py):
        if not (0 <= px < W and 0 <= py < H):
            return False
        p = a[py, px]
        return np.linalg.norm(p - DEMO_PRIMARY) < 70 or p.min() > 200

    l, r, t, b = cx, cx, cy, cy
    while inside(l - 1, cy): l -= 1
    while inside(r + 1, cy): r += 1
    while inside(cx, t - 1): t -= 1
    while inside(cx, b + 1): b += 1
    return [l, t, r - l + 1, b - t + 1]


def primary_behind(a, box):
    bg, _ = colours(a, box)
    x, y, w, h = box
    core = a[y + h // 4:y + 3 * h // 4, x:x + w].reshape(-1, 3)
    near = np.linalg.norm(core - DEMO_PRIMARY, axis=1) < 60
    return near.mean() > 0.3


def marks(path):
    a = np.asarray(Image.open(path).convert('RGB'), dtype=float)
    found = []
    for ln in lines(ocr(path)):
        toks = [re.sub(r'[^a-z0-9@./+]', '', w['t'].lower()) for w in ln]
        i = 0
        while i < len(ln):
            t = toks[i]
            if toks[i:i + 4] == NAME:
                found.append(('NAME', 'Msingi Demo Technical College', union(ln[i:i + 4])))
                i += 4
                continue
            if t in ('mdtc', 'md') and primary_behind(a, ln[i]['b']):
                found.append(('BADGE', ln[i]['t'], badge(a, ln[i]['b'])))
            elif t == 'mdtc':
                found.append(('SHORT', 'MDTC', ln[i]['b']))
            elif re.fullmatch(r'reg/demo/001', t):
                found.append(('REG', 'REG/DEMO/001', ln[i]['b']))
            elif toks[i:i + 4] == ['+255', '700', '000', '000']:
                found.append(('PHONE', '+255 700 000 000', union(ln[i:i + 4])))
                i += 4
                continue
            elif re.fullmatch(r'[a-z]+@demo\.ac\.tz', t):
                found.append(('EMAIL', t, ln[i]['b']))
            i += 1
    for ref, (rx, ry, rw, rh), ms in HEADERS:
        r = np.asarray(Image.open(os.path.join(IMG, ref)).convert('RGB'), dtype=float)[ry:ry + rh, rx:rx + rw]
        if a.shape[0] >= ry + rh and a.shape[1] >= rx + rw and np.abs(a[ry:ry + rh, rx:rx + rw] - r).mean() < 6:
            found.extend(ms)
    out = []
    for kind, text, box, *given in sorted(found, key=lambda f: f[0] != 'BADGE'):
        if box[2] < 4 or box[3] < 4 or any(iou(o['box'], box) > 0.3 or (o['kind'] == 'BADGE' and iou(o['box'], box) > 0) for o in out):
            continue
        bg, ink = colours(a, box)
        if kind == 'BADGE':
            x, y, w, h = box
            side = a[y + h // 2, max(0, x - 6):max(1, x - 2)]
            out.append({'kind': kind, 'text': text, 'box': box, 'bg': hexc(np.median(side, axis=0)) if x > 2 else '#ffffff', 'ink': '#ffffff'})
            continue
        box = tight(a, box, bg)
        out.append({'kind': kind, 'text': text, 'box': box, 'bg': hexc(bg), 'ink': hexc(ink), 'weight': given[0] if given else weight(a, text, box, bg)})
    # the footer (name · NACTVET registration · phone · email) is laid out again as one line: the college's is longer
    foot = [m for m in out if m['kind'] in ('NAME', 'REG', 'PHONE', 'EMAIL') and m['box'][1] > a.shape[0] * 0.6]
    rows = {}
    for m in foot:
        rows.setdefault(round((m['box'][1] + m['box'][3] / 2) / 6), []).append(m)
    for row in rows.values():
        if {m['kind'] for m in row} >= {'NAME', 'EMAIL'}:
            row.sort(key=lambda m: m['box'][0])
            x1, x2 = row[0]['box'][0], max(m['box'][0] + m['box'][2] for m in row)
            y1, y2 = min(m['box'][1] for m in row), max(m['box'][1] + m['box'][3] for m in row)
            name = next(m for m in row if m['kind'] == 'NAME')
            for m in row:
                out.remove(m)
            out.append({'kind': 'FOOTER', 'text': 'Msingi Demo Technical College', 'box': [x1, y1, x2 - x1, y2 - y1], 'bg': name['bg'], 'ink': name['ink'],
                        'weight': name['weight'], 'size': name['box'][3]})
    for m in out:
        if m['kind'] != 'BADGE':
            m['room'] = int(room(a, m['box'], np.array([int(m['bg'][i:i + 2], 16) for i in (1, 3, 5)], dtype=float)))
    return out


def main():
    files = sorted(f for f in os.listdir(IMG) if f.endswith('.jpg'))
    result = {}
    for f in files:
        ms = marks(os.path.join(IMG, f))
        if ms:
            result[f] = ms
        print(f, len(ms), file=sys.stderr)
    with open(os.path.join(RES, 'marks.json'), 'w') as fh:
        json.dump(result, fh, indent=0, sort_keys=True)
    print(sum(len(v) for v in result.values()), 'marks in', len(result), 'screenshots')


if __name__ == '__main__':
    main()
