#!/usr/bin/env python3
"""SimpleIPTV logo: a recognisable TV set (antenna + screen + stand),
light-green theme. Drawn at 4x and downscaled for clean edges."""
from PIL import Image, ImageDraw
import os

SS = 4                      # supersample factor
LIGHT = (126, 217, 87)      # #7ED957 light green (theme)
DARK = (20, 83, 45)         # #14532D deep green (lines, for contrast)
WHITE = (255, 255, 255)

def draw_tv(d, s):
    """Draw the TV mark in a 512-unit grid, s = pixels per unit."""
    def P(x, y): return (x * s, y * s)
    # antenna
    d.line([P(256, 152), P(170, 60)], fill=DARK, width=int(15 * s))
    d.line([P(256, 152), P(342, 60)], fill=DARK, width=int(15 * s))
    for cx, cy in [(170, 60), (342, 60)]:
        r = 14 * s
        d.ellipse([cx * s - r, cy * s - r, cx * s + r, cy * s + r], fill=DARK)
    # body: white screen with deep-green outline
    d.rounded_rectangle([92 * s, 148 * s, 420 * s, 352 * s],
                        radius=26 * s, fill=WHITE, outline=DARK, width=int(21 * s))
    # play triangle inside the screen
    d.polygon([P(230, 198), P(230, 302), P(320, 250)], fill=DARK)
    # neck + foot stand
    d.rectangle([238 * s, 352 * s, 274 * s, 380 * s], fill=DARK)
    d.rounded_rectangle([176 * s, 380 * s, 336 * s, 398 * s], radius=9 * s, fill=DARK)

def make_mark():
    m = Image.new('RGBA', (512 * SS, 512 * SS), (0, 0, 0, 0))
    draw_tv(ImageDraw.Draw(m), SS)
    return m

def make_icon(size, mark):
    img = Image.new('RGBA', (512 * SS, 512 * SS), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, 512 * SS - 1, 512 * SS - 1], radius=92 * SS, fill=LIGHT + (255,))
    img.alpha_composite(mark)
    return img.resize((size, size), Image.LANCZOS)

def make_banner(w, h, mark):
    img = Image.new('RGBA', (1280, 720), LIGHT + (255,))
    crop = mark.crop((80 * SS, 28 * SS, 432 * SS, 410 * SS))   # tight box around the TV
    th = 560
    tw = int(crop.width * th / crop.height)
    crop = crop.resize((tw, th), Image.LANCZOS)
    img.alpha_composite(crop, ((1280 - tw) // 2, (720 - th) // 2))
    return img.resize((w, h), Image.LANCZOS).convert('RGB')

def main():
    here = os.path.dirname(os.path.abspath(__file__))
    build_res = os.path.expanduser('~/workspace/simpleiptv-v2-build/app/src/main/res')
    mark = make_mark()
    # master 512
    make_icon(512, mark).save(os.path.join(here, 'logo-master-512.png'))
    # launcher densities
    for name, size in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]:
        out = os.path.join(build_res, f'mipmap-{name}')
        os.makedirs(out, exist_ok=True)
        make_icon(size, mark).save(os.path.join(out, 'ic_launcher.png'))
    # TV banner 320x180
    out = os.path.join(build_res, 'drawable-xhdpi')
    os.makedirs(out, exist_ok=True)
    make_banner(320, 180, mark).save(os.path.join(out, 'banner.png'))
    print('logo assets written')

if __name__ == '__main__':
    main()
