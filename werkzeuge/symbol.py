#!/usr/bin/env python3
"""Zeichnet das App-Symbol aus app/icon/icon.svg in allen Größen. Braucht playwright und Pillow; das Ergebnis liegt fertig im Repository."""
import io
import pathlib
from PIL import Image, ImageDraw
from playwright.sync_api import sync_playwright

ordner = pathlib.Path(__file__).resolve().parent.parent / 'app/icon'
svg = (ordner / 'icon.svg').read_text()
with sync_playwright() as p:
    seite = p.chromium.launch().new_page(viewport={'width': 864, 'height': 864})

    def bild(weg):
        seite.set_content('<style>html,body{margin:0;background:none}svg{display:block;width:864px;height:864px}%s</style>%s' % (weg, svg))
        return Image.open(io.BytesIO(seite.screenshot(omit_background=True))).convert('RGBA')
    ganz, hinten, vorn = bild(''), bild('#vorn{display:none}'), bild('#hinten{display:none}')
for name, k in (('mdpi', 1), ('hdpi', 1.5), ('xhdpi', 2), ('xxhdpi', 3), ('xxxhdpi', 4)):
    ziel = ordner / name
    ziel.mkdir(exist_ok=True)
    g = int(108 * k)
    hinten.convert('RGB').resize((g, g), Image.LANCZOS).save(ziel / 'hinten.webp', quality=90, method=6)
    vorn.resize((g, g), Image.LANCZOS).save(ziel / 'vorn.webp', lossless=True, method=6)
    r = ganz.crop((144, 144, 720, 720))                         # der sichtbare Teil eines adaptiven Symbols
    m = Image.new('L', r.size)
    ImageDraw.Draw(m).ellipse((0, 0, r.size[0] - 1, r.size[1] - 1), fill=255)
    r.putalpha(m)
    r.resize((int(48 * k),) * 2, Image.LANCZOS).save(ziel / 'rund.webp', quality=92, method=6)
