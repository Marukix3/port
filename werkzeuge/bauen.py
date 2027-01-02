#!/usr/bin/env python3
"""Baut die Port-APK aus der fertigen GameNative-APK und dem Code in app/.

GameNative (GPL-3.0) bringt den Windows-Teil mit. Hinein kommen: der eigene Code als classes8.dex, die Oberfläche unter
assets/duo, ein geändertes Manifest und das eigene Symbol. In GameNatives Code werden nur ein paar Methoden stillgelegt (DEX), ein Text (TEXT) und
eine Methode (CODE) geändert.
Alles andere wird Byte für Byte übernommen. Gleiche Eingaben ergeben immer dieselbe Datei, deshalb kann die Signatur
(app/signatur.bin) auf einem anderen Rechner entstehen als der Bau: Der private Schlüssel liegt nie in diesem Repository.

  bauen.py --laufzeit gamenative.apk --android android.jar --klassen gamenative.jar --ziel port.apk [--signatur app/signatur.bin]
"""
import argparse
import hashlib
import pathlib
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zlib

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import axml                                                      # noqa: E402
from axml import El, T_HEX, T_REF, a                             # noqa: E402
from dexpatch import Dex                                         # noqa: E402

REPO = pathlib.Path(__file__).resolve().parent.parent
APP = REPO / 'app'
NAME, VERSION = 'Code Vein Port', (3306, '1.5')               # höher als GameNatives eigene Nummer (33)
LAUFZEIT = '59fbf06f9cbcdb426678a8397f6fe333564645c67b7a0d0e615b96e8305d7b0d'  # gamenative-v1.4.3.apk

# Stillgelegte Methoden: (Datei, Klasse, Methode, Rückgabewert)
DEX = [
    ('classes3.dex', 'Lapp/gamenative/utils/UpdateChecker;', 'checkForUpdate', 0),               # würde GameNative statt Port anbieten
    ('classes3.dex', 'Lcom/posthog/android/PostHogAndroid$Companion;', 'setup', 0),              # Nutzungsstatistik
    ('classes.dex', 'Lapp/gamenative/PrefManager;', 'getUsageAnalyticsEnabled', 0),
    ('classes.dex', 'Lapp/gamenative/PrefManager;', 'getFexCodeMapUploadEnabled', 0),            # Uploads an GameNatives Server
    ('classes2.dex', 'Lapp/gamenative/shadercache/FossilizeManager;', 'uploadPendingAsync', 0),
]
# GameNative 1.4.3 trägt neuen Spielen eine Proton-Version ein, die in seiner eigenen Liste der nachladbaren Bausteine nicht vorkommt. Dann fehlt
# der Windows-Teil und jedes Spiel endet sofort. Die Liste kennt dieselbe Fassung unter 11.0-3.
TEXT = [('classes3.dex', 'proton-12.0-3-arm64ec-12', 'proton-11.0-3-arm64ec-12')]
# GameNative liest die Liste der laufenden Programme aus „ps“ und hält die Überschrift manchmal für eine Zeile davon. An „PID“ statt einer Zahl
# stürzt dann die ganze App ab, meist beim Beenden eines Spiels. Der Vergleich mit dem eigenen Benutzer steht jetzt vor dem Lesen der Zahlen.
CODE = [('classes4.dex', 'Lcom/winlator/core/ProcessHelper;', 'listSubProcesses',
         '1217 4607 0507 7110 3bf9 0700 0a09 1227 4607 0507 7110 3bf9 0700 0a0a 1247 4607 0507 7110 48f9 0700 0b07 130b 0800 460b 050b'
         ' 6e20 99f9 4600 0a05 3805 cbff',
         '6e20 99f9 4600 0a06 3806 e4ff'
         ' 1217 4607 0507 7110 3bf9 0700 0a09 1227 4607 0507 7110 3bf9 0700 0a0a 1247 4607 0507 7110 48f9 0700 0b07 130b 0800 460b 050b')]
SYMBOL = {'rund': 'ic_launcher_alt', 'hinten': 'ic_launcher_alt_background', 'vorn': 'ic_launcher_alt_foreground'}
SYMBOL_XML = 'res/mipmap-anydpi-v26/ic_launcher_alt.xml'


def dex(android, klassen):
    """Übersetzt app/src mit javac und dx."""
    with tempfile.TemporaryDirectory() as t:
        quellen = sorted(str(p) for p in (APP / 'src').rglob('*.java'))
        subprocess.run(['javac', '-nowarn', '-Xlint:-options', '-Xlint:-deprecation', '-Xlint:-unchecked', '-encoding', 'UTF-8', '-g:source,lines',
                        '-source', '8', '-target', '8', '-bootclasspath', android, '-cp', f'{android}:{klassen}', '-d', t + '/k', *quellen], check=True)
        subprocess.run([shutil.which('dx') or 'dalvik-exchange', '--dex', '--min-sdk-version=26', f'--output={t}/o.dex', t + '/k'], check=True)
        return pathlib.Path(t, 'o.dex').read_bytes()


def manifest(roh):
    wurzel, ns = axml.read(roh)

    def setze(e, name, *wert):
        e.attrs = [x for x in e.attrs if x.name != name] + [a(name, *wert)]
    setze(wurzel, 'versionCode', VERSION[0])
    setze(wurzel, 'versionName', VERSION[1])
    app = wurzel.find('application')
    setze(app, 'label', NAME)
    setze(app, 'icon', 0x7f100001, T_REF)
    for e in app.kids:
        if e.name == 'activity-alias':                           # das Symbol im Startmenü öffnet jetzt Ports Startseite
            setze(e, 'label', NAME)
            setze(e, 'icon', 0x7f100001, T_REF)
            setze(e, 'targetActivity', 'de.port.duo.HomeActivity')
    start = El('activity', [a('name', 'de.port.duo.HomeActivity'), a('theme', 0x0103022f, T_REF), a('exported', False), a('screenOrientation', 6),
                            a('configChanges', 0x1ff8, T_HEX), a('resizeableActivity', True)])
    app.kids.insert(next(i for i, e in enumerate(app.kids) if e.name == 'activity-alias'), start)
    # öffnet Androids Dateiauswahl, selbst durchsichtig (Theme.Translucent.NoTitleBar)
    app.kids.append(El('activity', [a('name', 'de.port.duo.Pick'), a('theme', 0x01030010, T_REF), a('exported', False), a('configChanges', 0x1ff8, T_HEX)]))
    app.kids.append(El('provider', [a('name', 'de.port.duo.Init'), a('authorities', 'app.gamenative.portduo'), a('exported', False), a('initOrder', 1000)]))
    return axml.write(wurzel, ns)


def symbol_xml(roh):
    """Ohne die einfarbige Ebene, die sonst weiter GameNatives Zeichen zeigen würde."""
    wurzel, ns = axml.read(roh)
    wurzel.kids = [e for e in wurzel.kids if e.name != 'monochrome']
    return axml.write(wurzel, ns)


class Zip:
    """Liest eine APK und schreibt eine neue. Übernommene Dateien bleiben gepackt, wie sie sind, eigene werden ungepackt abgelegt."""
    def __init__(s, pfad):
        s.b = pfad.read_bytes()
        e = s.b.rindex(b'PK\5\6')
        n, groesse, o = struct.unpack_from('<HII', s.b, e + 10)
        s.da = []
        for _ in range(n):
            f = struct.unpack_from('<IHHHHHHIIIHHHHHII', s.b, o)
            assert f[0] == 0x02014b50 and not f[3] & 8
            s.da.append((s.b[o + 46:o + 46 + f[10]].decode(), f))
            o += 46 + f[10] + f[11] + f[12]

    def daten(s, name):
        f = next(f for n, f in s.da if n == name)
        n, x = struct.unpack_from('<HH', s.b, f[16] + 26)
        o = f[16] + 30 + n + x
        r = s.b[o:o + f[8]]
        return r if f[4] == 0 else zlib.decompress(r, -15)

    def schreibe(s, ziel, ersatz, neu):
        zentral, o = [], 0
        with open(ziel, 'wb') as z:
            def lege(name, flags, art, zeit, datum, crc, gepackt, gross, aussen, daten):
                nonlocal o
                n = name.encode()
                x = b''
                if art == 0 and (o + 30 + len(n)) % 4:           # ungepackte Dateien müssen auf 4 Byte ausgerichtet sein
                    k = -(o + 30 + len(n) + 6) % 4
                    x = struct.pack('<HHH', 0xd935, 2 + k, 4) + b'\0' * k
                z.write(struct.pack('<IHHHHHIIIHH', 0x04034b50, 20, flags, art, zeit, datum, crc, gepackt, gross, len(n), len(x)) + n + x)
                z.write(daten)
                zentral.append(struct.pack('<IHHHHHHIIIHHHHHII', 0x02014b50, 20, 20, flags, art, zeit, datum, crc, gepackt, gross, len(n), 0, 0, 0, 0, aussen, o) + n)
                o += 30 + len(n) + len(x) + len(daten)

            def eigene(name, d):
                lege(name, 0x800 if not name.isascii() else 0, 0, 0x821, 0x221, zlib.crc32(d), len(d), len(d), 0, d)
            for name, f in s.da:
                if re.fullmatch(r'META-INF/(MANIFEST\.MF|[^/]+\.(SF|RSA|DSA|EC))', name):   # GameNatives alte Signatur
                    continue
                if name in ersatz:
                    eigene(name, ersatz[name])
                    continue
                n, x = struct.unpack_from('<HH', s.b, f[16] + 26)
                p = f[16] + 30 + n + x
                lege(name, f[3], f[4], f[5], f[6], f[7], f[8], f[9], f[15], memoryview(s.b)[p:p + f[8]])
            for name in sorted(neu):
                eigene(name, neu[name])
            c = b''.join(zentral)
            z.write(c + struct.pack('<IHHHHIIH', 0x06054b50, 0, 0, len(zentral), len(zentral), len(c), o, 0))
        return o


def mit_signatur(pfad, anfang, block):
    """Setzt den fertigen Signaturblock zwischen Dateien und Inhaltsverzeichnis."""
    with open(pfad, 'r+b') as z:
        z.seek(anfang)
        rest = bytearray(z.read())
        struct.pack_into('<I', rest, len(rest) - 6, anfang + len(block))
        z.seek(anfang)
        z.write(block + rest)


def main():
    p = argparse.ArgumentParser()
    for n in ('laufzeit', 'android', 'klassen', 'ziel'):
        p.add_argument('--' + n, required=True)
    p.add_argument('--signatur')
    w = p.parse_args()
    quelle = pathlib.Path(w.laufzeit)
    with open(quelle, 'rb') as f:
        ist = hashlib.file_digest(f, 'sha256').hexdigest()
    assert ist == LAUFZEIT, f'Das ist nicht GameNative 1.4.3: {ist}'
    z = Zip(quelle)
    namen = {n for n, _ in z.da}
    ersatz = {'AndroidManifest.xml': manifest(z.daten('AndroidManifest.xml')), SYMBOL_XML: symbol_xml(z.daten(SYMBOL_XML))}
    for datei in sorted({d[0] for d in DEX + TEXT + CODE}):
        x = Dex(z.daten(datei))
        for _, klasse, methode, wert in (d for d in DEX if d[0] == datei):
            x.constant(klasse, methode, wert)
        for _, alt, neu in (t for t in TEXT if t[0] == datei):
            x.text(alt, neu)
        for _, klasse, methode, alt, neu in (c for c in CODE if c[0] == datei):
            x.code(klasse, methode, bytes.fromhex(alt), bytes.fromhex(neu))
        ersatz[datei] = x.save()
    for groesse in ('mdpi', 'hdpi', 'xhdpi', 'xxhdpi', 'xxxhdpi'):
        for eigen, name in SYMBOL.items():
            ersatz[f'res/mipmap-{groesse}-v4/{name}.webp'] = (APP / 'icon' / groesse / f'{eigen}.webp').read_bytes()
    assert ersatz.keys() <= namen, ersatz.keys() - namen
    assert 'classes7.dex' in namen and 'classes8.dex' not in namen
    neu = {'classes8.dex': dex(w.android, w.klassen)}
    for f in (APP / 'assets').rglob('*'):
        if f.is_file():
            neu['assets/' + f.relative_to(APP / 'assets').as_posix()] = f.read_bytes()
    assert not neu.keys() & namen
    ende = z.schreibe(w.ziel, ersatz, neu)
    if w.signatur:
        mit_signatur(w.ziel, ende, pathlib.Path(w.signatur).read_bytes())
    with open(w.ziel, 'rb') as f:
        print(f'{w.ziel}: {pathlib.Path(w.ziel).stat().st_size} Byte, SHA-256 {hashlib.file_digest(f, "sha256").hexdigest()}, eigener Code {len(neu["classes8.dex"])} Byte')


if __name__ == '__main__':
    main()
