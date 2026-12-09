"""The landing's light phone screens from the app's captures (shared/ui LandingShots, `LARMU_SHOTS=<dir>`): the top 1600 px of
each (the dark captures were cut the same way), as webp next to the dark ones, `<name>-light.webp`.

    python3 design/landing-v4/tools/screens.py <LARMU_SHOTS dir> web/src/site/landing/screens [prototype screens dir]

With a third folder the same files go there too under the prototype's names (ring-group is the prototype's ring.webp), for
rendering the light posters (design/landing-v4/README.md).
"""
import os
import sys

from PIL import Image

NAMES = ['ring-group', 'ring-personal', 'today', 'group', 'together', 'members']
PROTOTYPE = {'ring-group': 'ring'}


def main():
    src, dest = sys.argv[1], sys.argv[2]
    proto = sys.argv[3] if len(sys.argv) > 3 else None
    for name in NAMES:
        im = Image.open(os.path.join(src, f'{name}.png')).convert('RGB')
        if im.width != 720:
            raise SystemExit(f'{name}: {im.width} px wide, not 720')
        im = im.crop((0, 0, 720, 1600))
        out = os.path.join(dest, f'{name}-light.webp')
        im.save(out, 'WEBP', quality=82, method=6)
        print(out, os.path.getsize(out))
        if proto:
            im.save(os.path.join(proto, f'{PROTOTYPE.get(name, name)}.webp'), 'WEBP', quality=82, method=6)


if __name__ == '__main__':
    main()
