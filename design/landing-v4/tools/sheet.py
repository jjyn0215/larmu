"""Contact sheets for design/landing-v4 captures (capture.mjs): one per language, scheme and width, the scroll positions in
order, and a before/after pair when both folders are given.

    python3 design/landing-v4/tools/sheet.py ~/device-runs/landing-v4/after [~/device-runs/landing-v4/before]
"""
import glob
import os
import sys

from PIL import Image, ImageDraw

THUMB_W = {1440: 480, 1024: 400, 390: 220}
COLS = {1440: 4, 1024: 4, 390: 6}


def combos(folder):
    out = {}
    for f in sorted(glob.glob(os.path.join(folder, '*.png'))):
        base = os.path.basename(f)[:-4]
        parts = base.split('-')
        if len(parts) < 4 or not parts[2].isdigit():
            continue
        lang, scheme, width = parts[0], parts[1], int(parts[2])
        out.setdefault((lang, scheme, width), []).append(f)
    return out


def sheet(files, width, title):
    tw = THUMB_W.get(width, 300)
    cols = COLS.get(width, 4)
    thumbs = []
    for f in files:
        im = Image.open(f).convert('RGB')
        th = round(im.height * tw / im.width)
        thumbs.append((os.path.basename(f)[:-4].split('-', 3)[3], im.resize((tw, th), Image.LANCZOS)))
    th = max(t.height for _, t in thumbs)
    rows = (len(thumbs) + cols - 1) // cols
    pad, label = 12, 22
    out = Image.new('RGB', (cols * (tw + pad) + pad, 40 + rows * (th + label + pad)), (240, 240, 244))
    d = ImageDraw.Draw(out)
    d.text((pad, 12), title, fill=(20, 20, 30))
    for i, (name, t) in enumerate(thumbs):
        x = pad + (i % cols) * (tw + pad)
        y = 40 + (i // cols) * (th + label + pad)
        d.text((x, y + 4), name, fill=(40, 40, 60))
        out.paste(t, (x, y + label))
    return out


def main():
    after = sys.argv[1]
    before = sys.argv[2] if len(sys.argv) > 2 else None
    dest = os.path.join(os.path.dirname(after.rstrip('/')), 'sheets' if before else f'sheets-{os.path.basename(after.rstrip("/"))}')
    os.makedirs(dest, exist_ok=True)
    a = combos(after)
    b = combos(before) if before else {}
    for key, files in sorted(a.items()):
        lang, scheme, width = key
        tag = f'{lang}-{scheme}-{width}'
        s = sheet(files, width, f'{os.path.basename(after.rstrip("/"))} {tag}')
        if key in b:
            p = sheet(b[key], width, f'{os.path.basename(before.rstrip("/"))} {tag}')
            both = Image.new('RGB', (max(s.width, p.width), s.height + p.height + 8), (255, 255, 255))
            both.paste(p, (0, 0))
            both.paste(s, (0, p.height + 8))
            s = both
        s.save(os.path.join(dest, f'sheet-{tag}.png'))
        print(os.path.join(dest, f'sheet-{tag}.png'), s.size)


if __name__ == '__main__':
    main()
