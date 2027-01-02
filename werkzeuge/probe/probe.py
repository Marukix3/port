#!/usr/bin/env python3
"""Prüft die fertige APK auf einem echten ARM-Android mit zwei Bildschirmen, so wie jemand sie benutzen würde:
installieren, öffnen, Spielordner wählen (vom PC und aus einer App wie GameHub Lite), kopieren, starten, im Spiel bedienen, anhalten, beenden, noch einmal starten.

Das Spiel ist ein eigenes kleines Windows-Programm (probe.c) in einem Ordner, der wie ein Unreal-Spiel aufgebaut ist. Die Menüseiten werden
über die Entwicklerschnittstelle von Androids WebView gelesen, getippt wird aber mit echten Berührungen auf dem jeweiligen Bildschirm.
"""
import base64, struct
import hashlib
import html
import io
import json
import os
import pathlib
import re
import subprocess
import sys
import time
import urllib.request

import websocket
from PIL import Image, ImageChops

GERAET, APP = 'localhost:5555', 'app.gamenative'
AUS = pathlib.Path('out')
AUS.mkdir(exist_ok=True)
T0 = time.time()
ergebnisse = []
log = open(AUS / 'ablauf.txt', 'w')


def sag(*a):
    z = f'[{time.time() - T0:6.0f}s] ' + ' '.join(str(x) for x in a)
    print(z, flush=True)
    log.write(z + '\n')
    log.flush()


def pruefe(name, ok, mehr=''):
    ergebnisse.append((name, bool(ok)))
    sag('GUT   ' if ok else 'FEHLER', name, mehr)
    return ok


def adb(*a, t=120):
    return subprocess.run(['adb', '-s', GERAET, *a], capture_output=True, timeout=t)


def shell(c, t=120):
    return adb('shell', c, t=t).stdout.decode(errors='replace').strip()


def root(c, t=120):
    return subprocess.run(['sudo', 'docker', 'exec', 'a13', 'sh', '-c', c], capture_output=True, timeout=t).stdout.decode(errors='replace').strip()


nr, SAUBER = 0, False


def foto(name, seiten=()):
    """Legt ein Foto ab und gibt es zurück. Der untere Bildschirm liegt darin halb so groß und zu 80 % deckend oben links."""
    global nr
    nr += 1
    bild = None
    try:
        if SAUBER and Seite('oben', 0).js('Object.values(bild).some(b=>b>0)'):
            raise RuntimeError('Auf dem oberen Bildschirm ist das Artwork des Herausgebers zu sehen')
    except (IndexError, StopIteration, OSError, websocket.WebSocketException):
        pass                                                         # die Startseite ist gerade nicht offen
    except RuntimeError as e:
        sag('kein Foto', e)
        return None
    try:
        png = adb('exec-out', 'screencap', '-p').stdout
        (AUS / f'{nr:02d}-{name}.png').write_bytes(png)
        bild = Image.open(io.BytesIO(png)).convert('RGB')
    except Exception as e:
        sag('kein Foto', e)
    for s in seiten:
        try:
            (AUS / f'{nr:02d}-{name}-{s.rolle}.png').write_bytes(base64.b64decode(s.ruf('Page.captureScreenshot')['data']))
        except Exception as e:
            sag('kein Seitenfoto', s.rolle, e)
    return bild


# ---- Was ist auf den Fotos wirklich zu sehen? Die Farben stehen in probe.c
ITEM, LEBEN, PUNKT, WEG, GABE, MENUE, ORT, FACH = (80, 130, 230), (200, 34, 52), (255, 210, 70), (90, 110, 124), (170, 60, 200), (24, 110, 120), (200, 130, 30), (210, 120, 170)
HIMMEL, BODEN = (40, 26, 30), (58, 40, 32)
FREI = ((660, 0, 1920, 1080), (0, 580, 660, 1080))                   # der Teil des oberen Bildschirms, den das Fenster nicht verdeckt


def anteil(bild, kasten, farbe, tol):
    """Welcher Anteil des Kastens hat ungefähr diese Farbe?"""
    t = bild.crop(kasten)
    m = None
    for k, f in zip(t.split(), farbe):
        g = k.point([255 if abs(v - f) <= tol else 0 for v in range(256)])
        m = g if m is None else ImageChops.multiply(m, g)
    return m.histogram()[255] / (t.width * t.height)


def unten_zu_sehen(bild, farbe, x0=0., y0=0., x1=1., y1=1.):
    """Anteil einer Farbe in einem Feld über der Leiste des unteren Bildschirms. Ein Fünftel der Helligkeit kommt vom Bild dahinter."""
    return anteil(bild, tuple(round(v) for v in (x0 * 620, y0 * 486, x1 * 620, y1 * 486)), tuple(.8 * f + 25 for f in farbe), 30)


def oben_zu_sehen(bild, farbe, tol=10):
    return sum(anteil(bild, k, farbe, tol) for k in FREI)


def spielwelt_oben(bild, nur_ecken=False):
    """Füllt die Spielwelt den oberen Bildschirm bis in die Ecken, ohne Anzeigen darin?"""
    ecken = [anteil(bild, k, f, 8) for k, f in (((1900, 1060, 1920, 1080), BODEN), ((0, 1060, 20, 1080), BODEN), ((1900, 0, 1920, 20), HIMMEL))]
    if nur_ecken:
        return min(ecken) > .8, [round(e, 2) for e in ecken]
    return min(ecken) > .8 and oben_zu_sehen(bild, ITEM) == 0 and oben_zu_sehen(bild, MENUE) == 0 and oben_zu_sehen(bild, ORT) == 0 and oben_zu_sehen(bild, GABE) == 0, [round(e, 2) for e in ecken]


def bewegt(a, b):
    """Anteil des oberen Bildschirms, der sich zwischen zwei Fotos geändert hat."""
    n = f = 0
    for k in FREI:
        d = ImageChops.difference(a.crop(k), b.crop(k)).convert('L').point([0] * 12 + [255] * 244)
        n += d.histogram()[255]
        f += d.width * d.height
    return n / f


def vorn():
    """Was oben gerade zu sehen ist. Die Startseite wird über ihr Symbol geöffnet und trägt deshalb dessen Namen."""
    a = re.sub(r'.*?([\w.]+/[\w.$]+).*', r'\1', shell('dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity"'))
    return {f'{APP}/.MainActivityAliasDefault': 'Startseite', f'{APP}/de.port.duo.HomeActivity': 'Startseite', f'{APP}/.MainActivity': 'Laufzeit'}.get(a, a)


def warte(was, bis=30, takt=0.5):
    ende = time.time() + bis
    while time.time() < ende:
        try:
            r = was()
            if r:
                return r
        except Exception:
            pass
        time.sleep(takt)
    return None


class Seite:
    def __init__(s, rolle, schirm):
        s.rolle, s.schirm, s.ws, s.n = rolle, schirm, None, 0

    def verbinde(s):
        pid = shell(f'pidof {APP}').split()[0]
        adb('forward', 'tcp:9222', f'localabstract:webview_devtools_remote_{pid}')
        alle = json.load(urllib.request.urlopen('http://localhost:9222/json', timeout=5))
        p = next(p for p in alle if p['url'].endswith('#' + s.rolle))
        s.ws = websocket.create_connection(p['webSocketDebuggerUrl'], suppress_origin=True, timeout=30)
        return True

    def ruf(s, methode, **p):
        for versuch in (1, 2):
            try:
                if not s.ws:
                    s.verbinde()
                s.n += 1
                s.ws.send(json.dumps({'id': s.n, 'method': methode, 'params': p}))
                while True:
                    a = json.loads(s.ws.recv())
                    if a.get('id') == s.n:
                        if 'error' in a:
                            raise RuntimeError(a['error'])
                        return a['result']
            except (websocket.WebSocketException, OSError):
                s.ws = None
                if versuch == 2:
                    raise

    def js(s, code):
        r = s.ruf('Runtime.evaluate', expression=code, returnByValue=True, awaitPromise=True)
        if 'exceptionDetails' in r:
            raise RuntimeError(r['exceptionDetails'].get('exception', {}).get('description', r['exceptionDetails']))
        return r['result'].get('value')

    def text(s):
        return s.js("document.querySelector(role==='oben'?'#oben':'#unten').innerText")

    def tipp(s, sel, warten=0.6):
        """Echte Berührung auf dem Bildschirm, in der Mitte des Elements. text=… sucht nach der Beschriftung."""
        such = (f"[...document.querySelectorAll('button')].filter(b=>b.offsetParent).find(b=>b.innerText.includes({json.dumps(sel[5:])}))" if sel.startswith('text=')
                else f'document.querySelector({json.dumps(sel)})')
        p = warte(lambda: s.js(f"(()=>{{const e={such};if(!e)return null;e.scrollIntoView({{block:'center'}});const b=e.getBoundingClientRect();"
                               "return [b.x+b.width/2,b.y+b.height/2,devicePixelRatio]})()"), 15)
        if not p:
            raise RuntimeError(f'{sel} nicht gefunden in: {s.text()[:300]}')
        shell(f'input -d {s.schirm} tap {p[0] * p[2]:.0f} {p[1] * p[2]:.0f}')
        time.sleep(warten)


def knopf(muster):
    """Tippt oben auf einen Knopf eines Systemfensters."""
    shell('uiautomator dump /sdcard/u.xml')
    x = shell('cat /sdcard/u.xml')
    m = re.search(muster + r'[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    if m:
        a = [int(v) for v in m.groups()[-4:]]
        shell(f'input -d 0 tap {(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}')
        time.sleep(1.5)
    return bool(m)


def netz(an):
    """Trennt Android vom Internet oder verbindet es wieder. adb läuft über das Docker-Netz und bleibt dabei verbunden."""
    root('ip rule del prio 5' if an else 'ip rule add not to 172.16.0.0/12 prio 5 unreachable')
    return root('ip rule | head -4; toybox nc -w 3 1.1.1.1 443 < /dev/null > /dev/null 2>&1 && echo verbunden || echo getrennt')


def protokoll():
    return root(f'cat "$(find /data/data/{APP} /data/media/0 -name protokoll.txt 2>/dev/null | head -1)" 2>/dev/null')


def symbol():
    """Wie ein Tipp auf das App-Symbol."""
    shell(f'am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {APP}/{APP}.MainActivityAliasDefault -f 0x10200000')


def unten_tipp(x, y, warten=0.8):
    """Berührung auf dem unteren Bildschirm, Angaben als Anteil der Fläche."""
    shell(f'input -d {ZWEI[0]} tap {x * 1240:.0f} {y * 1080:.0f}')
    time.sleep(warten)


def reiter(i, n=4, warten=1.2):
    unten_tipp((i + .5) / n, .95, warten)


def pad(name, wert):
    # ohne sudo: In /tmp darf nur der Eigentümer in die Warteschlange schreiben
    r = subprocess.run(['sh', '-c', f'echo "{name} {wert}" > /tmp/pad'], capture_output=True, timeout=10)
    if r.returncode:
        sag('Controller-Taste ging nicht raus', r.stderr.decode().strip())


def knopf_am_controller(name, warten=1.2):
    """Ein echter Tastendruck am nachgebauten Controller, sonst über Androids Eingabebefehl."""
    if CONTROLLER:
        for w in (1, 0):
            pad(name, w)
            time.sleep(0.12)
    else:
        shell('input gamepad -d 0 keyevent ' + {'BTN_START': 'BUTTON_START', 'BTN_SELECT': 'BUTTON_SELECT', 'BTN_EAST': 'BUTTON_B', 'BTN_SOUTH': 'BUTTON_A'}[name])
    time.sleep(warten)


def finger(ax, ay, bx, by, cx, cy, ex, ey, ms=500):
    """Zwei Finger auf dem unteren Bildschirm, von a und b nach c und e."""
    pad('FINGER', f'{ax} {ay} {bx} {by} {cx} {cy} {ex} {ey} {ms}')
    time.sleep(ms / 1000 + 1)


GANZ, KARTE = (0, 0, 1920, 1080), (1046, 46, 1822, 914)


def unten_bei(x, y, feld=GANZ):
    """Wo eine Stelle des Spielbilds unten erscheint, in Bildpunkten. Angaben für ein Spielbild mit 1920 x 1080."""
    b, h = feld[2] - feld[0], feld[3] - feld[1]
    k = min(1240 / b, 972 / h)
    return 620 + (x - feld[0] - b / 2) * k, 486 + (y - feld[1] - h / 2) * k


def vom_bild(text):
    """Sucht einen Text auf dem oberen Bildschirm mit Texterkennung und liefert seine Mitte. Helle Schrift auf dunklen Knöpfen braucht das umgekehrte Bild."""
    try:
        bild = Image.open(io.BytesIO(adb('exec-out', 'screencap', '-p').stdout)).convert('L')
    except Exception:
        return None
    wunsch = text.lower().split()
    for b in (bild, ImageChops.invert(bild)):
        b.resize((b.width * 3 // 2, b.height * 3 // 2)).save('/tmp/lesen.png')
        t = subprocess.run(['tesseract', '/tmp/lesen.png', '-', '--psm', '11', 'tsv'], capture_output=True, timeout=90).stdout.decode(errors='replace')
        w = [z.split('\t') for z in t.splitlines()[1:]]
        w = [(z[11].strip().lower(), *(int(v) * 2 // 3 for v in z[6:10])) for z in w if len(z) > 11 and z[11].strip()]
        for i in range(len(w) - len(wunsch) + 1):
            k = w[i:i + len(wunsch)]
            if [x[0] for x in k] == wunsch and abs(k[0][2] - k[-1][2]) < 20:
                return (k[0][1] + k[-1][1] + k[-1][3]) // 2, k[0][2] + k[0][4] // 2
    return None


def dateien(text, bis=40):
    """Tippt in Androids Dateiauswahl auf einen Eintrag. Androids eigenes Auslesewerkzeug stürzt in diesem Fenster manchmal ab, dann hilft das Bild."""
    ende = time.time() + bis
    while time.time() < ende:
        shell('uiautomator dump --compressed /sdcard/ui.xml >/dev/null 2>&1')
        x = shell('cat /sdcard/ui.xml 2>/dev/null; rm -f /sdcard/ui.xml')
        ort = None
        for n in re.findall(r'<node [^>]*>', x):
            if html.unescape(re.search(r' text="([^"]*)"', n)[1]).lower() == text.lower():
                k = [int(v) for v in re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups()]
                ort = (k[0] + k[2]) // 2, (k[1] + k[3]) // 2
                break
        ort = ort or vom_bild(text)
        if ort:
            shell(f'input -d 0 tap {ort[0]} {ort[1]}')
            time.sleep(2.5)
            return True
        time.sleep(1)
    sag('In der Auswahl fehlt', text)
    foto('auswahl-fehlt')
    return False


def beiseite(weg):
    """
    Der zweite Bildschirm ist hier ein Fenster links oben. Für die Dateiauswahl rückt es nach rechts und danach zurück. Gezogen wird weiter als nötig:
    Android hält das Fenster am Rand fest, so liegt es danach immer genau in der Ecke.
    """
    a, b = (310, 1910) if weg else (1610, 10)
    shell(f'input -d 0 swipe {a} 300 {b} 300 700')
    time.sleep(1)


def laufen(sekunden):
    """Hält den linken Stick, als würde die Figur laufen. Daran erkennt die App, dass gerade gespielt wird."""
    pad('ABS_X', 32000)
    time.sleep(sekunden)
    pad('ABS_X', 0)
    time.sleep(1)


def speicher(wann):
    """Arbeitsspeicher aller Prozesse der App und des ganzen Geräts, in MB."""
    z = root(f'''u=$(stat -c %u /data/data/{APP}); for p in $(ls /proc | grep -E "^[0-9]+$"); do [ "$(stat -c %u /proc/$p 2>/dev/null)" = "$u" ] || grep -q webview /proc/$p/cmdline 2>/dev/null || continue
        echo "$(awk '/^Pss:/{{p=$2}} /^Pss_Anon/{{a=$2}} /^Pss_Shmem/{{s=$2}} END{{printf "%d %d %d", p/1024, a/1024, s/1024}}' /proc/$p/smaps_rollup 2>/dev/null) $(tr "\\0" " " < /proc/$p/cmdline | cut -c1-70)"; done | sort -rn; grep -E "MemFree|MemAvail|^Cached|Dirty|Shmem:" /proc/meminfo | tr -s " " | tr "\\n" " "''')
    zeilen = [x for x in z.splitlines() if re.match(r'\d+ \d+ \d+ ', x)]
    sag(f'Speicher {wann}: {sum(int(x.split()[0]) for x in zeilen)} MB in {len(zeilen)} Prozessen (gesamt, eigener, geteilter)\n  ' + '\n  '.join(zeilen[:9]) + '\n  ' + z.splitlines()[-1])


LITE, SPIELE = 'gamehub.lite', '/data/data/gamehub.lite/files/Steam/steamapps'


def spielordner():
    """Zwei Spielordner zum Auswählen: einer vom PC im Ordner Download und einer, der wie bei GameHub Lite im gesperrten Ordner einer anderen App liegt."""
    d = '/sdcard/Download/Vom PC/Code Vein'
    shell(f'mkdir -p "{d}/CodeVein/Content/Paks" "{d}/CodeVein/Binaries/Win64"')
    adb('push', 'CodeVein.exe', d + '/CodeVein.exe')
    # eine zweite Startdatei tief im Ordner, wie bei Unreal üblich, und ein Hilfsprogramm, das nicht zur Wahl stehen soll
    shell(f'cd "{d}" && cp CodeVein.exe CodeVein/Binaries/Win64/CodeVein-Win64-Shipping.exe && cp CodeVein.exe vcredist_x64.exe && head -c 60000000 /dev/urandom > CodeVein/Content/Paks/pakchunk0-WindowsNoEditor.pak')
    r = adb('install', 'GameHubLite-Nachbau.apk')
    sag('Nachbau von GameHub Lite', r.stdout.decode().strip())
    root(f'''mkdir -p "{SPIELE}/common/ELDEN RING/Game" && cp -r "/data/media/0/Download/Vom PC/Code Vein" "{SPIELE}/common/CODE VEIN" && cd {SPIELE} && for i in 0 1; do head -c 700000000 /dev/urandom > "common/CODE VEIN/CodeVein/Content/Paks/pakchunk$i-WindowsNoEditor.pak"; done
        cp "common/CODE VEIN/CodeVein.exe" "common/ELDEN RING/Game/eldenring.exe"
        printf '"AppState"\\n{{\\n\\t"appid"\\t\\t"678960"\\n\\t"name"\\t\\t"CODE VEIN"\\n\\t"installdir"\\t\\t"CODE VEIN"\\n}}\\n' > appmanifest_678960.acf
        printf '"AppState"\\n{{\\n\\t"appid"\\t\\t"1245620"\\n\\t"installdir"\\t\\t"ELDEN RING"\\n}}\\n' > appmanifest_1245620.acf
        u=$(stat -c %u /data/data/{LITE}); chown -R $u:$u /data/data/{LITE}/files; chmod -R u+rwX,go-rwx /data/data/{LITE}/files; restorecon -R /data/data/{LITE} 2>/dev/null''')
    sag(root(f'ls -laR {SPIELE} | head -40; getenforce'))


def summen(d):
    """Prüfsumme, Datum und Pfad jeder Datei eines Ordners."""
    return set(root(f'cd "{d}" && find . -type f ! -name .gamenative ! -name "*.extracted.ico" | while read f; do echo "$(md5sum "$f") $(stat -c %Y "$f")"; done').splitlines())


def einrichten(oben, unten):
    """Der ganze Weg zum Spiel: ein Ordner vom PC, dann Code Vein aus einer anderen App, mit Unterbrechung beim Kopieren."""
    zwei = lambda: unten.js('JSON.parse(Native.status()).zwei')
    pruefe('Die App erkennt, dass GameHub Lite Spiele anbietet', 'Aus GameHub Lite holen' in unten.text(), unten.text()[:200].replace('\n', ' | '))
    unten.tipp('text=Spielordner wählen', 4)
    pruefe('Solange oben die Ordnerauswahl offen ist, sagt der untere Bildschirm, was zu tun ist', 'documentsui' in vorn() and zwei() and 'Diesen Ordner verwenden' in unten.text(), f'{vorn()} {zwei()} {unten.text()[:160]!r}')
    foto('auswahl-hinweis')
    unten.tipp('[data-a=zurueck]', 2.5)
    pruefe('Ein Knopf unten führt von dort zurück', vorn() == 'Startseite' and zwei() and 'fehlt noch' in unten.text(), vorn())
    unten.tipp('text=Spielordner wählen', 4)
    shell('input -d 0 keyevent HOME')
    time.sleep(2.5)
    pruefe('Geht man oben ganz woanders hin, macht die App auch unten Platz', zwei() is False, vorn())
    symbol()
    time.sleep(3)
    for _ in range(2):
        if vorn() != 'Startseite':
            shell('input -d 0 keyevent BACK')
            time.sleep(2.5)
    pruefe('Danach ist die App wieder auf beiden Bildschirmen', vorn() == 'Startseite' and zwei() and 'fehlt noch' in unten.text(), f'{vorn()} {unten.text()[:120]!r}')

    # Ordner vom PC, absichtlich eine Ebene zu hoch angetippt, und er soll liegen bleiben
    unten.tipp('text=Spielordner wählen', 4)
    beiseite(True)
    foto('auswahl-ordner')
    ok = dateien('Download') and dateien('Vom PC') and dateien('Use this folder') and dateien('Allow')
    ok = warte(lambda: unten.js("view==='pruefen'&&!!fund"), 30) and ok
    beiseite(False)
    foto('gefunden', (unten,))
    pruefe('Die App findet das Spiel auch, wenn man den Ordner darüber wählt', ok and unten.js("fund.name==='Code Vein'&&fund.pfad==='/storage/emulated/0/Download/Vom PC/Code Vein'&&fund.size>6e7"), unten.js('JSON.stringify(fund)'))
    pruefe('Startdatei ist CodeVein.exe, Hilfsprogramme stehen nicht zur Wahl', unten.js("fund.exe+'|'+fund.exen.join('|')") == 'CodeVein.exe|CodeVein.exe|CodeVein/Binaries/Win64/CodeVein-Win64-Shipping.exe', unten.js('fund&&fund.exen.join()'))
    unten.tipp('text=Ordner dort lassen', 3)
    sag('Erlaubnisfrage', vorn())
    pruefe('Erst jetzt fragt Android nach dem Zugriff, und unten steht, was zu tun ist', 'ermission' in vorn() and 'Zulassen' in unten.text(), f'{vorn()} {unten.text()[:120]!r}')
    foto('erlaubnis')
    # Der zweite Bildschirm liegt hier als Fenster über der Frage, und dann nimmt Android dort keine Berührung an. Die Erlaubnis kommt deshalb von außen
    shell(f'pm grant {APP} android.permission.READ_EXTERNAL_STORAGE; pm grant {APP} android.permission.WRITE_EXTERNAL_STORAGE; input -d 0 keyevent BACK')
    ok = warte(lambda: unten.js("g().t==='exe'&&view==='start'"), 30)
    pruefe('Der Ordner ist dort eingerichtet, wo er liegt', ok and unten.js("g().path==='/storage/emulated/0/Download/Vom PC/Code Vein'&&g().exe==='CodeVein.exe'&&g().proj==='CodeVein'"), unten.js('JSON.stringify(g())'))
    # Bis 1.5 war das echte Steam bei Code Vein ausgeschaltet. Nach dem Update soll es an sein, und danach gilt, was man selbst einstellt
    neu = unten.js("(()=>{const a=g().online,alt=N.load(),l=(v,o)=>{const s=JSON.parse(alt);s.v=v;for(const x of s.games)x.online=o;N.save(P(s));laden();return g().online},b=l(5,0),c=l(6,0);N.save(alt);laden();draw();return [a,b,c,g().online].join()})()")
    pruefe('Code Vein läuft ohne Zutun mit dem echten Steam, auch nach einem Update', neu == '1,1,0,1', neu)

    # Denselben Ordner in die App kopieren. Hier liest Android über seinen Speicherdienst, auch das muss stimmen
    unten.tipp('text=Anderen Ordner wählen', 4)
    beiseite(True)
    ok = dateien('Download') and dateien('Vom PC') and dateien('Use this folder') and dateien('Allow')
    warte(lambda: unten.js("view==='pruefen'&&!!fund"), 30)
    beiseite(False)
    unten.tipp('text=In die App kopieren', 1)
    ok = warte(lambda: unten.js("view==='start'&&g().path.endsWith('/CustomGames/CODE VEIN')"), 120) and ok
    da, soll = summen(f'/data/data/{APP}/CustomGames/CODE VEIN'), summen('/data/media/0/Download/Vom PC/Code Vein')
    pruefe('Ein Ordner vom PC lässt sich Bit für Bit gleich kopieren', ok and len(soll) == 4 and soll == da, f'fehlt {soll - da}, dazu kamen {da - soll}')
    root(f'rm -rf "/data/data/{APP}/CustomGames/CODE VEIN"')
    unten.js("g().path='/storage/emulated/0/Download/Vom PC/Code Vein';save()")

    # Code Vein aus dem gesperrten Ordner einer anderen App
    unten.tipp('[data-a=spiele]')
    unten.tipp('text=Aus GameHub Lite holen', 4)
    beiseite(True)
    foto('auswahl-gamehub')
    pruefe('Die Ordnerauswahl ist gleich in GameHub Lite offen', 'documentsui' in vorn() and warte(lambda: vom_bild('data'), 15, 1), vorn())
    ok = dateien('Use this folder') and dateien('Allow')
    l = warte(lambda: unten.js("view==='waehlen'&&liste.map(x=>x.n+':'+x.gid).join('|')"), 30)
    beiseite(False)
    foto('gamehub-spiele', (unten,))
    pruefe('Die App findet dort alle Spiele aus Steam mit ihrer Nummer', ok and l == 'CODE VEIN:678960|ELDEN RING:1245620', l)
    unten.tipp('text=CODE VEIN', 1)
    ok = warte(lambda: unten.js("view==='pruefen'&&!!fund"), 30)
    speicher('vor dem Kopieren')
    pruefe('Code Vein aus GameHub Lite lässt sich nur kopieren', ok and unten.js("fund.name==='Code Vein'&&fund.gid===678960&&fund.exe==='CodeVein.exe'&&fund.size>1.4e9&&!fund.pfad") and 'dort lassen' not in unten.text(), unten.js('JSON.stringify(fund)'))
    foto('gamehub-gefunden', (unten,))
    teil = f'/data/data/{APP}/CustomGames/.kopie-CODE VEIN/CodeVein/Content/Paks'
    unten.tipp('text=In die App kopieren', 0)
    erste = warte(lambda: root(f'[ -f "{teil}/pakchunk1-WindowsNoEditor.pak" ] && [ -f "{teil}/pakchunk0-WindowsNoEditor.pak" ] && stat -c "%i %s" "{teil}/"*'), 60, .05)
    sag('mitten beim Kopieren', unten.js('JSON.stringify(cp)'), erste)
    root(f'kill -9 $(pidof {APP})')                               # so endet es auch, wenn Android Speicher braucht
    time.sleep(1)
    halb = root(f'stat -c "%n %i %s %Y" "{teil}/"* | sed "s#.*/##"; cat /data/system/uri_grants.xml 2>/dev/null | tr -d "\\0" | grep -a -c gamehub')
    sag('nach dem Abbruch', halb)
    time.sleep(2)
    symbol()
    warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    oben.js('bild[678960]=0;draw()')
    pruefe('Nach einem Abbruch beim Kopieren sagt die App, was war und wie es weitergeht', 'Kopieren wurde unterbrochen' in unten.text() and 'geht dort weiter' in unten.text(), unten.text()[:300].replace('\n', ' | '))
    foto('kopieren-unterbrochen', (unten,))
    pruefe('Nach der Unterbrechung bleibt das bisher eingerichtete Spiel erhalten', unten.js("g().path==='/storage/emulated/0/Download/Vom PC/Code Vein'"), unten.js('JSON.stringify(g())'))
    unten.tipp('[data-a=spiele]')
    unten.tipp('text=Aus GameHub Lite holen', 4)
    beiseite(True)
    ok = dateien('Use this folder') and dateien('Allow')
    warte(lambda: unten.js("view==='waehlen'"), 30)
    beiseite(False)
    unten.tipp('text=CODE VEIN', 1)
    warte(lambda: unten.js("view==='pruefen'&&!!fund"), 30)
    subprocess.run(['sudo', 'sh', '-c', 'sync; echo 3 > /proc/sys/vm/drop_caches'], timeout=60)
    puffer = lambda: {z.split(':')[0]: int(z.split()[1]) // 1024 for z in open('/proc/meminfo')}
    davor = puffer()
    unten.tipp('text=In die App kopieren', 1)
    ok = warte(lambda: unten.js("view==='start'&&g().path.endsWith('/CustomGames/CODE VEIN')"), 180) and ok
    danach = puffer()
    # Beim Kopieren über den Dateipuffer kämen hier 1400 MB dazu. Auf dem AYN Thor hat das den ganzen Arbeitsspeicher gefüllt
    pruefe('Das Kopieren füllt den Arbeitsspeicher nicht', danach['Cached'] - davor['Cached'] < 400, {k: f'{davor[k]} -> {danach[k]}' for k in ('MemFree', 'Cached', 'Dirty')})
    pruefe('Der Hinweis auf die Unterbrechung ist danach weg', 'unterbrochen' not in unten.text(), unten.text()[:160].replace('\n', ' | '))
    pruefe('Das Spiel ist in die App kopiert und eingerichtet', ok and unten.js("st.games.length===1&&g().gid===678960&&g().exe==='CodeVein.exe'&&g().proj==='CodeVein'&&g().breit===1920"), unten.js('JSON.stringify(st.games)'))
    speicher('nach dem Kopieren')
    foto('kopiert', (unten,))
    fertig = f'/data/data/{APP}/CustomGames/CODE VEIN'
    ganz = root(f'stat -c "%n %i %s %Y" "{fertig}/CodeVein/Content/Paks/"* | sed "s#.*/##"')
    vorher = {z.split()[0]: z.split()[1:] for z in halb.splitlines() if '.pak' in z}
    nachher = {z.split()[0]: z.split()[1:] for z in ganz.splitlines()}
    gleich = [n for n in vorher if vorher[n] == nachher.get(n)]
    pruefe('Nach einer Unterbrechung geht das Kopieren weiter: Die fertigen Dateien bleiben', 'pakchunk0-WindowsNoEditor.pak' in gleich or 'pakchunk1-WindowsNoEditor.pak' in gleich, f'{vorher} -> {nachher}')
    da, soll = summen(fertig), summen(SPIELE + '/common/CODE VEIN')
    pruefe('Jede kopierte Datei ist Bit für Bit gleich', len(soll) == 5 and soll == da, f'fehlt {soll - da}, dazu kamen {da - soll}')
    pruefe('Im Ordner der anderen App hat sich nichts verändert', len(soll) == 5 and root(f'ls "{SPIELE}/common"') == 'CODE VEIN\nELDEN RING', root(f'ls "{SPIELE}/common"'))
    pruefe('Der Zugriff auf die andere App ist danach zurückgegeben', 'gamehub' not in shell('dumpsys activity permissions').lower(), shell('dumpsys activity permissions | grep -i -B2 -A6 gamehub')[:600])
    root(f'rm "{fertig}/CodeVein/Content/Paks/"*; pm uninstall {LITE}')


def steam_liste():
    """Trägt Code Vein und eine Lizenz als Beispiel in die Spieleliste der Laufzeit ein, denn ein Konto gibt es hier nicht."""
    import sqlite3
    shell(f'am force-stop {APP}')
    d = f'/data/data/{APP}/databases'
    namen = root(f'ls {d}')
    db = next((n for n in namen.split() if n.startswith('pluvia') and n.endswith('.db')), None)
    if not db:
        pruefe('Spieleliste der Laufzeit gefunden', False, namen)
        return None
    for e in ('', '-wal', '-shm'):
        pathlib.Path('steam.db' + e).unlink(missing_ok=True)
        root(f'[ -f {d}/{db}{e} ] && cp {d}/{db}{e} /data/local/tmp/steam.db{e} && chmod 666 /data/local/tmp/steam.db{e}')
        adb('pull', f'/data/local/tmp/steam.db{e}', 'steam.db' + e)
    k = sqlite3.connect('steam.db')

    def zeile(tabelle, **w):
        spalten = k.execute(f'pragma table_info({tabelle})').fetchall()
        v = {n: w.get(n, 0 if 'INT' in t.upper() else '') for _, n, t, _, std, _ in spalten if n in w or std is None}
        k.execute(f'insert or replace into {tabelle} ({",".join(f"`{n}`" for n in v)}) values ({",".join("?" * len(v))})', list(v.values()))
    zeile('steam_app', id=678960, package_id=4711, owner_account_id='[]', received_pics=1, depots='{}', branches='{}', name='CODE VEIN', type=1, os_list=1, small_capsule='{}', header_image='{}', library_assets='{}', dlc_app_ids='[]',
          install_dir='CODE VEIN', config='{"installDir":"CODE VEIN","steamControllerTemplateIndex":1}', ufs='{}')
    zeile('steam_license', packageId=4711, owner_account_id='[]', app_ids='[678960]', depot_ids='[]')
    k.commit()
    k.execute('pragma wal_checkpoint(truncate)')
    k.execute('pragma journal_mode=delete')
    k.close()
    adb('push', 'steam.db', '/data/local/tmp/steam.db')
    root(f'cat /data/local/tmp/steam.db > {d}/{db} && rm -f {d}/{db}-wal {d}/{db}-shm /data/local/tmp/steam.db*')
    return f'{d}/{db}'


def steam_zuordnung(oben, unten):
    """Mit angemeldetem Konto muss aus dem Ordner das Steam-Spiel werden. Geprüft wird hier nur die Zuordnung."""
    db = steam_liste()
    if not db:
        return
    symbol()
    warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    oben.js('bild[678960]=0;draw()')
    unten.js('Native.play(JSON.stringify({...g(),konto:1,drm:0}))')
    kennung = lambda: root(f'grep -o "kennung_codevein[^<]*<*" /data/data/{APP}/shared_prefs/duo.xml')
    ok = warte(lambda: 'STEAM_678960' in kennung(), 40)
    time.sleep(6)
    foto('steam-zuordnung')
    pruefe('Mit Steam-Konto wird aus dem kopierten Ordner das Steam-Spiel Code Vein', ok, kennung() + ' ' + root(f'ls -a "/data/data/{APP}/CustomGames/CODE VEIN"').replace('\n', ' '))
    # Womit die Laufzeit Code Vein starten würde
    haus = f'/data/data/{APP}/files/imagefs/home/xuser-STEAM_678960'
    (AUS / 'einstellungen.json').write_text(root(f'cat {haus}/.container'))
    (AUS / 'einstellungen-vorher.json').write_text(root(f'cat {haus}/applied_config.json; echo; cat {haus}/applied_match_type'))
    shell(f'am force-stop {APP}')
    root(f'sed -i "/kennung_codevein/d" /data/data/{APP}/shared_prefs/duo.xml')
    for e in ('', '-wal', '-shm'):
        root(f'rm -f {db}{e}')                                      # wieder ohne Konto weiter
    root(f'rm -rf /data/data/{APP}/files/imagefs/home/xuser-STEAM_678960')
    symbol()
    warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    oben.js('bild[678960]=0;draw()')


ZWEI, CONTROLLER = [], False


def ablauf():
    global CONTROLLER
    if pathlib.Path('alt.apk').is_file():                           # die zuletzt veröffentlichte Fassung
        adb('install', 'alt.apk', t=600)
        alt = shell(f'dumpsys package {APP} | grep -m1 versionName')
        root(f'echo da > /data/data/{APP}/marke')
    else:
        alt = ''
    r = adb('install', '-r', 'Port.apk', t=600)
    if not pruefe('APK lässt sich installieren', b'Success' in r.stdout, (r.stdout + r.stderr).decode()[-200:].strip()):
        return
    if alt:
        neu = shell(f'dumpsys package {APP} | grep -m1 versionName')
        pruefe('Die neue Fassung geht über die alte, und deren Daten bleiben', root(f'cat /data/data/{APP}/marke') == 'da', f'{alt.strip()} -> {neu.strip()}')
    shell('settings put global overlay_display_devices 1240x1080/320; settings put secure immersive_mode_confirmations confirmed; pm disable com.android.bluetooth')
    time.sleep(3)
    ZWEI.extend(sorted(set(warte(lambda: [x for x in re.findall(r'mDisplayId=(\d+)', shell('dumpsys display')) if x != '0'], 20))))
    CONTROLLER = 'X-Box 360' in shell('dumpsys input')
    sag('Bildschirme', ZWEI, 'Controller', CONTROLLER, 'Finger', shell('dumpsys input | grep -A12 "Port Finger" | grep -iE "display|Port Finger"')[:400])
    spielordner()
    # Der zweite Bildschirm ist hier ein Fenster über dem ersten. Androids Frage nach Benachrichtigungen nimmt verdeckt keine Berührung an.
    shell(f'pm grant {APP} android.permission.POST_NOTIFICATIONS; pm set-permission-flags {APP} android.permission.POST_NOTIFICATIONS user-set')
    shell('logcat -G 16M; logcat -c')

    symbol()
    oben, unten = Seite('oben', 0), Seite('unten', ZWEI[0])
    da = warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    b = warte(lambda: oben.js('bild[678960]'), 30)
    pruefe('Titelbild und Logo kommen aus dem Steam-Shop', b == 2, b)
    # Das Artwork gehört dem Herausgeber und soll nicht in öffentlichen Prüffotos landen. Ordner an seiner Stelle verhindern, dass die App es neu ablegt
    root(f'cd /data/data/{APP}/files && rm -f duo_bild_* && mkdir -p duo_bild_678960_hero/x duo_bild_678960_logo/x')
    oben.js('bild[678960]=0;draw()')
    global SAUBER
    SAUBER = True
    foto('start', (oben, unten))
    if not pruefe('Startseite oben und Einrichtung unten sind da', da, vorn()):
        return
    pruefe('Die App sieht zwei Bildschirme', unten.js('S.zwei') is True, unten.js('JSON.stringify(S)'))

    einrichten(oben, unten)
    if os.environ.get('KURZ') == 'true':                            # nur das Einrichten prüfen
        steam_zuordnung(oben, unten)
        return
    # Ab hier wie auf einem frischen Gerät: Die Oberfläche der Laufzeit war noch nie offen, und der erste Download misslingt auch noch
    unten.js('g().drm=0;save()')                                 # das Prüfprogramm braucht kein Steam
    sag('Ohne Internet', netz(False))
    speicher('vor dem Start')
    start(oben, unten, 'erster', 1500)
    speicher('im Spiel')
    geteilt(unten)
    speicher('im Spiel, später')
    if os.environ.get('SPEICHER') == 'true':
        for _ in range(4):
            time.sleep(45)
            speicher('im Spiel, noch später')
        return
    bedienen(unten)
    shell('input -d 0 keyevent HOME')
    time.sleep(3)
    symbol()
    time.sleep(4)
    pruefe('Nach dem Ausflug zum Startbildschirm läuft das Spiel weiter', vorn() == 'Laufzeit' and unten.js('S.phase') == 'spiel', vorn() + ' ' + str(unten.js('S.phase')))
    beenden(unten)
    unten.tipp('text=Jetzt sichern', 3)
    l = root('ls -la /data/media/0/Documents/Port-Spielstände/CodeVein')
    pruefe('Spielstand lässt sich sichern', '.zip' in l, l)
    anmeldung(oben, unten)
    steam_zuordnung(oben, unten)
    # Jetzt wie ein anderes Spiel, das seine Anzeigen im hohen Bild in die Ecken rückt
    ordner = f'd=$(dirname "$(find /data/data/{APP} -name protokoll.txt 2>/dev/null | head -1)")'
    root(ordner + '; touch "$d/aussen.txt"; chmod 666 "$d/aussen.txt"')
    unten.js('Object.assign(g(),{breit:1280,hoch:3,scale:100});save()')
    start(oben, unten, 'zweiter', 300)
    pruefe('Mit mehr Höhe auf Automatisch bekommt das Spiel zuerst ein etwas höheres Bild', letzter().startswith('1280x1080'), letzter()[:20])
    laufen(7)
    felder_unten(foto('zweiter-start-items'), 'Anzeigen in den Ecken', ECKEN)
    beenden(unten)
    start(oben, unten, 'dritter', 300)
    pruefe('Beim nächsten Start ist es hoch genug für die Anzeigen', letzter().startswith('1280x1440'), letzter()[:20])
    laufen(7)
    a = foto('dritter-start-items')
    felder_unten(a, 'hohes Bild', ECKEN)
    ok, ecken = spielwelt_oben(a)
    pruefe('Oben ist dann nur noch die Spielwelt, ganz ohne Anzeigen', ok, ecken)
    beenden(unten)
    root(ordner + '; rm -f "$d/aussen.txt"')
    start(oben, unten, 'vierter', 300)
    pruefe('Danach bleibt es bei dieser Höhe', letzter().startswith('1280x1440'), letzter()[:20])
    laufen(30)                                                   # Die App schaut alle halbe Sekunde hin, auf dem überlasteten Prüfrechner nur etwa jede Sekunde
    felder_unten(foto('vierter-start-innen'), 'hohes Bild, Anzeigen im 16:9-Teil')
    beenden(unten)
    start(oben, unten, 'fünfter', 300)
    pruefe('Bleiben die Ränder leer, entfällt die zusätzliche Höhe', letzter().startswith('1280x720'), letzter()[:20])
    time.sleep(3)
    felder_unten(foto('fünfter-start-innen'), '720p')
    beenden(unten)
    unten.js('Object.assign(g(),{breit:1920,hoch:0,scale:70});save()')
    schwarz(oben, unten)
    halbtot(oben, unten)
    einzeln(oben, unten)
    ueber_steam(oben, unten)
    absturz()


def absturz():
    """Stürzt die App ab, nennt sie beim nächsten Öffnen den Grund, und der Bericht zeigt die Stelle."""
    import zipfile
    pid = shell(f'pidof {APP}')
    root(f'kill -SEGV {pid}')
    warte(lambda: shell(f'pidof {APP}') != pid, 20)
    time.sleep(5)
    symbol()
    s = Seite('unten', ZWEI[0])
    warte(lambda: s.js('window.ready'), 60)
    t = s.text()
    foto('nach-absturz')
    if not pruefe('Nach einem Absturz nennt die App den Grund', 'unerwartet beendet' in t and 'Grafik' in t, t[:200].replace('\n', ' | ')):
        return
    s.tipp('[data-a=bericht]', 1)
    warte(lambda: s.js('schreibt===false'), 90, 1)
    adb('pull', '/sdcard/Documents/Port-Bericht.zip', 'bericht2.zip')
    x = zipfile.ZipFile('bericht2.zip').read('bericht.txt').decode(errors='replace')
    x = x[x.find('== Frühere Beendigungen'):][:3000]
    # Den Weg durch den Code liefert Android nur, wenn sein Absturzsammler läuft. In diesem Container tut er das nicht
    pruefe('Der Bericht nennt den Absturz', re.search(r'app\.gamenative, Grund 5, Status 11', x), x[:900])


def merkwerte(**w):
    """Ändert gemerkte Zahlen der App, während sie nicht läuft."""
    shell(f'am force-stop {APP}')
    f = f'/data/data/{APP}/shared_prefs/duo.xml'
    for n, v in w.items():
        root(f"sed -i '/name=\"{n}\"/d' {f}")
        if v is not None:
            root(f"sed -i 's#</map>#    <int name=\"{n}\" value=\"{v}\" />\\n</map>#' {f}")
    symbol()


def gemerkt(muster):
    return root(f'grep -E "{muster}" /data/data/{APP}/shared_prefs/duo.xml')


def schwarz(oben, unten):
    """Bleibt das Bild schwarz, sagt die App, was los ist, und startet von selbst mit der nächsten Grafikeinstellung neu."""
    ordner = f'd=$(dirname "$(find /data/data/{APP} -name protokoll.txt 2>/dev/null | head -1)")'
    merkwerte(frist=25, weg_codevein=None, lief_codevein=None)
    warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    root(ordner + '; touch "$d/schwarz.txt"; chmod 666 "$d/schwarz.txt"')
    laeufe = protokoll().count('start ')
    unten.tipp('text=Starten')
    ok = warte(lambda: unten.js("S.phase==='laden'") and 'noch schwarz' in unten.text(), 120, .3)
    pruefe('Solange das Bild schwarz ist, steht unten, was gerade passiert', ok, unten.text()[:260].replace('\n', ' | '))
    oben_text = warte(lambda: vom_bild('schwarz'), 15, 1)
    foto('schwarz', (unten,))
    pruefe('Oben steht solange das Titelbild mit dem Stand statt eines schwarzen Bilds', oben_text, oben_text)
    ok = warte(lambda: unten.js("S.phase==='start'") and 'nächsten Grafikeinstellung' in unten.text(), 90, .3)
    pruefe('Kommt kein Bild, geht die App von selbst zur nächsten Grafikeinstellung', ok, unten.text()[:260].replace('\n', ' | '))
    ok = warte(lambda: unten.js("S.phase==='spiel'"), 180, 1)
    time.sleep(4)
    foto('nach-schwarz')
    pruefe('Der nächste Versuch läuft von selbst an und zeigt das Spiel', ok and protokoll().count('start ') == laeufe + 2 and 'bleibt schwarz' not in letzter(), f"{unten.js('S.phase')} {protokoll().count('start ') - laeufe}")
    g = gemerkt('weg_codevein|lief_codevein')
    pruefe('Die Einstellung, mit der es ging, bleibt', 'lief_codevein" value="1"' in g and 'weg_codevein" value="1"' in g, g)
    k = root(f'cat /data/data/{APP}/files/imagefs/home/xuser-CUSTOM*/.container | grep -o "dxwrapperConfig[^}}]*version=[^,]*" | head -2')
    pruefe('Der zweite Versuch nimmt ältere Treiber', '2.4.1-gplasync' in k, k)
    felder_unten(foto('nach-schwarz-items'), 'nach dem zweiten Versuch')
    beenden(unten)

    # Beendet sich das Spiel selbst, obwohl diese Einstellung schon einmal ging, nennt die App das und lässt die Einstellung in Ruhe
    root(ordner + '; touch "$d/ende.txt"; chmod 666 "$d/ende.txt"')
    unten.tipp('text=Starten')
    ok = warte(lambda: 'nicht gestartet' in unten.text(), 150, 1)
    foto('selbst-beendet', (unten,))
    pruefe('Beendet sich das Spiel gleich wieder, sagt die App das', ok and ('selbst beendet' in unten.text() or 'wieder beendet' in unten.text()) and vorn() == 'Startseite', unten.text()[:260].replace('\n', ' | '))
    sag('Starts\n' + '\n'.join(gemerkt('startversuche').replace('&#10;', '\n').splitlines()[-14:]))


def halbtot(oben, unten):
    """Wie Code Vein beim ersten Versuch mit echtem Steam: Das Startbild steht, dahinter ist der Hauptthread tot. Das kleine Startprogramm wartet weiter."""
    import zipfile
    ordner = f'd=$(dirname "$(find /data/data/{APP} -name protokoll.txt 2>/dev/null | head -1)")'
    merkwerte(frist=None, weg_codevein=None, lief_codevein=None)
    warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    root(ordner + '; touch "$d/halbtot.txt"; chmod 666 "$d/halbtot.txt"')
    laeufe = protokoll().count('start ')
    unten.tipp('text=Starten')
    ok = warte(lambda: 'sein Startbild' in unten.text(), 150, .3)
    foto('startbild', (unten,))
    pruefe('Solange nur das Startbild steht, sagt die App, dass das Spiel noch lädt', ok and unten.js("S.phase") in ('laden', 'boot'), unten.text()[:260].replace('\n', ' | '))
    ok = warte(lambda: 'abgestürzt' in unten.text(), 60, .3)
    foto('halbtot', (unten,))
    pruefe('Stirbt das Spiel hinter seinem Startbild, merkt die App das und versucht es von selbst neu', ok, unten.text()[:300].replace('\n', ' | '))
    ok = warte(lambda: unten.js("S.phase==='spiel'"), 180, 1)
    pruefe('Der nächste Versuch zeigt dann das Spiel', ok and protokoll().count('start ') == laeufe + 2, f"{unten.js('S.phase')} {protokoll().count('start ') - laeufe}")
    time.sleep(3)
    unten.js("A.bericht()")
    warte(lambda: unten.js('schreibt===false'), 90, 1)
    adb('pull', '/sdcard/Documents/Port-Bericht.zip', 'bericht3.zip')
    z = zipfile.ZipFile('bericht3.zip')
    x = z.read('bericht.txt').decode(errors='replace')
    (AUS / 'bericht-halbtot.txt').write_text(x[:200000])
    spuren = {n: z.read(n) for n in z.namelist() if n.startswith('duo_spur_')}
    mine = [b for n, b in spuren.items() if n.startswith('duo_spur_1_') and b[:8] == b'DUOSPUR1' and struct.unpack_from('<Q', b, 24)[0] == 0x1234]
    pruefe('Was vor einem verbotenen Zugriff geschah, liegt als Spur dabei', len(mine) == 1 and b'CodeVein-Win64-Shipping.exe' in mine[0], {n: (b[:8], len(b), [hex(v) for v in struct.unpack_from('<8Q', b, 8)]) for n, b in spuren.items()})
    e = x[x.find('== Ende des Spiels'):].split('\n== ')[0]
    pruefe('Der Bericht hält fest, was beim Absturz noch da war', 'Von CodeVein-Win64-Shipping.exe sind noch' in e and 'ends with 3, called by the main thread' in e and '-- Android dazu' in e, e[:1800])
    v = x[x.find('== Verlauf des Starts'):].split('\n== ')[0]
    pruefe('Er zeigt auch den Verlauf des Starts', 'CodeVein-Win64-Shipping.exe' in v and re.search(r'\n\d+:\d\d  \d+ \(\d+\) \d+ %', v) and 'zuletzt' in v and re.search(r'Systemaufrufe seit dem Start: Nt\w+ \d+x', v), v[:3000])
    unten.js('Native.quit()')
    warte(lambda: unten.js("S.phase==='leer'"), 60)
    root(ordner + '; rm -f "$d/CodeVein-Win64-Shipping.exe"')
    sag('Starts\n' + '\n'.join(gemerkt('startversuche').replace('&#10;', '\n').splitlines()[-16:]))


def einzeln(oben, unten):
    """Die dritte Einstellung: andere Bildausgabe ohne Aufteilung. Ob sie in diesem Container läuft, ist offen, deshalb nur zur Auskunft."""
    merkwerte(frist=40, weg_codevein=2, lief_codevein=None)
    warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    unten.tipp('text=Starten')
    ok = warte(lambda: unten.js("S.phase==='spiel'") or 'nicht gestartet' in unten.text(), 150, 1)
    time.sleep(5)
    foto('einzeln', (unten,))
    sag('ohne Aufteilung:', ok, unten.js('JSON.stringify(S)'), letzter()[:600], unten.text()[:300].replace('\n', ' | '))
    if unten.js("S.phase==='spiel'"):
        pruefe('Ohne geteiltes Bild zeigt unten die Seite mit den Knöpfen', 'Item benutzen' in unten.text(), unten.text()[:200].replace('\n', ' | '))
    unten.js('Native.quit()')
    warte(lambda: unten.js("S.phase==='leer'"), 60)
    sag('Starts\n' + '\n'.join(gemerkt('startversuche').replace('&#10;', '\n').splitlines()[-8:]))


def qr_code():
    """Liest den QR-Code vom oberen Bildschirm. Das Foto dafür wird nicht veröffentlicht."""
    pathlib.Path('/tmp/qr.png').write_bytes(adb('exec-out', 'screencap', '-p').stdout)
    return subprocess.run(['zbarimg', '-q', '--raw', '/tmp/qr.png'], capture_output=True, timeout=60).stdout.decode(errors='replace').strip()


def anmeldung(oben, unten):
    """Der erste Start von Code Vein ohne Steam-Konto: Die App zeigt selbst den QR-Code, den Steam schickt. Bestätigen kann ihn hier niemand."""
    unten.js('g().drm=1;save()')
    pruefe('„Starten“ gibt es bei Code Vein auch ohne Steam-Konto', unten.js("!!document.querySelector('[data-a=play]')") and 'QR-Code' in unten.text(), unten.text()[:260].replace('\n', ' | '))
    unten.tipp('text=Starten', 1)
    ok = warte(lambda: unten.js("S.phase==='anmelden'&&!!(S.qr&&S.qr.code)"), 120, 1)
    url = warte(qr_code, 20, 2) or ''
    pruefe('Beim ersten Mal erscheint oben der QR-Code von Steam', ok and url.startswith('https://s.team/q/') and vorn() == 'Startseite', f"{url[:18]} {vorn()} {unten.js('S.phase')}")
    pruefe('Unten steht, was damit zu tun ist', 'Steam-App' in unten.text() and 'Abbrechen' in unten.text(), unten.text()[:300].replace('\n', ' | '))
    unten.tipp('text=Abbrechen', 3)
    pruefe('Abbrechen führt zurück zur Startseite', warte(lambda: unten.js("S.phase==='leer'"), 10) and not warte(qr_code, 1), unten.js('S.phase'))
    unten.tipp('text=Starten', 3)
    unten.tipp('text=Mit Name und Passwort', 8)
    warte(lambda: unten.js("S.phase==='laufzeit'"), 20)
    pruefe('Name und Passwort gehen auch, dafür öffnet sich die Seite der Laufzeit', vorn() == 'Laufzeit' and 'Melde dich oben' in unten.text(), f"{vorn()} {unten.text()[:160]!r}")
    unten.tipp('text=Abbrechen', 3)
    pruefe('Auch von dort geht es zurück', vorn() == 'Startseite' and warte(lambda: unten.js("S.phase==='leer'"), 10), vorn())
    oben.js('bild[678960]=0;draw()')
    unten.js('g().drm=0;save()')
    time.sleep(2)                                                    # die nächste Prüfung beendet die App hart, bis dahin muss das gespeichert sein


def ueber_steam(oben, unten):
    """Der Weg, den Code Vein mit angemeldetem Konto nimmt. Die Verbindung zu Steam ist hier gesperrt, die Laufzeit startet das Spiel dann offline."""
    merkwerte(frist=120, weg_codevein=None, lief_codevein=None)
    shell(f'am force-stop {APP}')
    sag('Sperre', root('for h in api.steampowered.com cm0-ord1.cm.steampowered.com; do echo "127.0.0.1 $h" >> /system/etc/hosts; done; tail -3 /system/etc/hosts; ping -c1 -W1 api.steampowered.com | head -1'))
    if not steam_liste():
        return
    # Ein gespeichertes Konto ohne echte Zugangsdaten. Die Datei ist ein Protobuf, angehängte Einträge gelten zusätzlich
    def feld(nr, b):
        n, l = len(b), b''
        while n > 127:
            l, n = l + bytes([n & 127 | 128]), n >> 7
        return bytes([nr << 3 | 2]) + l + bytes([n]) + b
    eintrag = lambda k, wert: feld(1, feld(1, k.encode()) + feld(2, wert))
    pathlib.Path('konto.bin').write_bytes(eintrag('user_name', feld(5, b'pruefung')) + eintrag('refresh_token_enc', feld(8, bytes(48))))
    adb('push', 'konto.bin', '/data/local/tmp/konto.bin')
    sag('Konto', root(f'f=/data/data/{APP}/files/datastore/PluviaPreferences.preferences_pb; cat /data/local/tmp/konto.bin >> $f; rm /data/local/tmp/konto.bin; ls -la $f'))
    symbol()
    warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    unten.js('g().drm=1;g().online=0;save();konto();draw()')         # das echte Steam käme ohne echtes Konto und ohne Netz nicht weit
    pruefe('Mit gespeichertem Konto steht dort, dass du angemeldet bist', 'Bei Steam angemeldet' in unten.text() and 'Noch nicht' not in unten.text() and unten.js("!!document.querySelector('[data-a=play]')"), unten.text()[:200].replace('\n', ' | '))
    laeufe = protokoll().count('start ')
    unten.tipp('text=Starten')
    alt, t = None, time.time()
    while time.time() - t < 420:
        p = (unten.js('S.phase'), unten.js('S.start&&S.start.t'))
        if p != alt:
            sag(f'Steam-Start {p} nach {time.time() - t:.0f} s')
            alt = p
            foto('steam-start')
        if p[0] in ('spiel', 'leer') and time.time() - t > 15:
            break
        time.sleep(1.5)
    time.sleep(5)
    foto('steam-spiel', (unten,))
    sag('Prozesse', root('for p in /proc/[0-9]*; do tr "\\0" " " < $p/cmdline 2>/dev/null | grep -iE "exe|wine" | cut -c1-160; done | sort -u | head -20'))
    pruefe('Code Vein startet auch als Steam-Spiel und zeigt ein Bild', unten.js("S.phase==='spiel'") and protokoll().count('start ') > laeufe, f"{unten.js('JSON.stringify(S)')} {gemerkt('kennung_codevein')}")
    haus = f'/data/data/{APP}/files/imagefs/home/xuser-STEAM_678960'
    (AUS / 'einstellungen.json').write_text(root(f'cat {haus}/.container'))
    (AUS / 'einstellungen-vorher.json').write_text(root(f'cat {haus}/applied_config.json; echo; cat {haus}/applied_match_type'))
    n = gemerkt('startversuche').replace('&#10;', '\n').split('Start mit')[-1]
    sag('Starts\n' + n)
    pruefe('Die App lässt den Kopierschutz der EXE in Ruhe', 'CodeVein.exe' in n and 'Steamless' not in n and not root(f'find /data/data/{APP}/CustomGames -name "*.unpacked.exe" -o -name "*.original.exe"'), root(f'ls "/data/data/{APP}/CustomGames/CODE VEIN"').replace('\n', ' '))
    unten.js('Native.quit()')
    warte(lambda: unten.js("S.phase==='leer'"), 60)
    time.sleep(3)
    unten.tipp('[data-a=opt]', 1)
    unten.tipp('text=Steam abmelden', 1)
    unten.tipp('text=Wirklich abmelden', 1)
    ok = warte(lambda: unten.js("!JSON.parse(Native.steam()).konto"), 60, 1)
    pruefe('Das Steam-Konto lässt sich wieder abmelden', ok and warte(lambda: unten.js("view='start',draw(),1") and 'Noch nicht bei Steam angemeldet' in unten.text(), 10), unten.text()[:200].replace('\n', ' | '))


def letzter():
    return protokoll().split('start ')[-1]


def start(oben, unten, name, bis):
    if name == 'erster':
        # Die letzte Berührung war unten, der Tastenfokus liegt also dort. Der Controller muss trotzdem oben ankommen.
        warte(lambda: oben.js("S.phase==='leer'&&document.querySelectorAll('#oknopf button').length>0"), 10)
        sag('Tastenfokus', shell('dumpsys input | grep -iE -A3 "FocusedDisplayId|FocusedWindows:"').replace('\n', ' | ')[:400])
        knopf_am_controller('BTN_SOUTH')
    else:
        unten.tipp('text=Starten')
    t, alt, foto_t, gesperrt = time.time(), None, 0, True
    while time.time() - t < bis:
        try:
            p = unten.js('Native.status()&&JSON.parse(Native.status()).phase')
        except Exception as e:
            p = f'? {e}'[:80]
        if p != alt:
            sag(f'Phase {p} nach {time.time() - t:.0f} s')
            alt = p
            foto_t = 0
        if name == 'erster' and gesperrt and gemerkt('Vorbereiten misslungen'):
            gesperrt = False
            netz(True)
            pruefe('Misslingt der Download, sagt die App das und fängt von selbst noch einmal an', warte(lambda: 'versucht es gleich noch einmal' in unten.text(), 5, .2), unten.text()[:200].replace('\n', ' | '))
        if time.time() - foto_t > 45 and p != 'anmelden':
            foto(f'{name}-start-{p if len(p) < 9 else "x"}')
            foto_t = time.time()
        if p == 'spiel' and 'bilder' in letzter():
            break
        if p == 'leer' and time.time() - t > 20:
            break
        time.sleep(3)
    time.sleep(6)
    b = protokoll()
    (AUS / 'protokoll.txt').write_text(b)
    gut = pruefe(f'Windows-Programm läuft ({name} Start)', 'bilder' in letzter(), f'nach {time.time() - t:.0f} s')
    sag('Protokoll:\n' + b[-1500:])
    if name == 'erster' and gut:
        pruefe('Code Vein bekommt ein scharfes 16:9-Bild', letzter().startswith('1920x1080'), letzter()[:20])
        pruefe('Grafikwerte landen dort, wo Unreal-Spiele sie lesen', 'ini| r.VolumetricFog=0' in b and 'ini| r.ScreenPercentage=70' in b and 'ini| r.Streaming.PoolSize=2048' in b)
        pruefe('Der Download hat beim zweiten Anlauf geklappt', not gesperrt, gemerkt('startversuche')[-700:])
        pruefe('Das Spiel darf seinen eigenen, schon gelaufenen Code reparieren', 'reparieren vorher 64 falsch 0 selbst 64' in b, re.findall(r'reparieren.*|lesen in Code.*', b))
        pruefe('Fehler in geschütztem Code behandelt Windows wie auf dem PC, statt dass das Spiel verschwindet', 'fehler behandelt 4 von 4' in b, re.findall(r'fehler.*', b))
        soll = hashlib.sha256((pathlib.Path(__file__).resolve().parents[2] / 'app/assets/duo/ntdll.dll').read_bytes()).hexdigest()
        h = root(f'sha256sum $(find /data/data/{APP}/files -path "*lib/wine/aarch64-windows/ntdll.dll") /data/data/{APP}/files/imagefs/home/xuser-CUSTOM*/.wine/drive_c/windows/system32/ntdll.dll; sha256sum /data/data/{APP}/files/duo_ntdll.dll; find /data/data/{APP}/files -name ntdll.dll | grep system32')
        pruefe('Dafür liegt die korrigierte ntdll.dll schon beim allerersten Start an ihrem Platz', h.count(soll) == 2 and '790a6bd8f3b1' in h, h)
        m = re.search(r'neben Code: Uhrzeit 0{8} Prozess 0{8}, 200000 mal geschrieben in (\d+) ms', b)
        pruefe('Neben seinem Code darf es schreiben, schnell und auch über Windows', m and int(m[1]) < 2000, re.findall(r'neben Code.*', b))
        k = root(f'cat /data/data/{APP}/files/imagefs/home/xuser-CUSTOM*/.container | grep -oE "fexcore(Version|Preset)[^,}}]*|FEX_VALIDATEDCODE=1"; ls /data/data/{APP}/files/contents/FEXCore')
        pruefe('Dafür läuft die mitgelieferte Übersetzung', 'fexcoreVersion":"2611-port-' in k and 'INTERMEDIATE' in k and 'FEX_VALIDATEDCODE=1' in k, k)
        u = root('for p in $(pidof -x CodeVein.exe 2>/dev/null) $(grep -l "CodeVein.exe" /proc/[0-9]*/cmdline 2>/dev/null | cut -d/ -f3); do tr "\\0" "\\n" < /proc/$p/environ 2>/dev/null | grep DXVK_CONFIG; done | sort -u')
        pruefe('Das Spiel bekommt eine Grenze für den Grafikspeicher', 'dxgi.maxDeviceMemory = 4096' in u, u[:300])
        pruefe('Das Spiel zeichnet über Vulkan wie Direct3D-Spiele mit DXVK', 'ausgabe vulkan 0' in b and 'ausgabe gdi' not in letzter(), re.findall(r'bild holen.*|present.*|kette.*|swapchain.*', letzter())[:8])
    if name == 'zweiter' and gut:
        pruefe('Spielstand vom ersten Lauf ist noch da', 'spielstand Lauf' in b)
    if not gut:
        raise RuntimeError('Spiel läuft nicht')


# Was auf der Seite Items wo stehen muss: Farbe, Feld und Mindestanteil darin
VEIN = {'Item': (ITEM, (.065, .51, .415, .957), .1), 'Leben': (LEBEN, (.475, .51, .98, .735), .1), 'Begleiter': (LEBEN, (.475, .775, .781, .957), .03), 'Gaben': (GABE, (.02, .03, .60, .46), .05),
        'Minikarte': (PUNKT, (.63, .03, .98, .46), .002)}
ECKEN = {'Item': (ITEM, (.11, .51, .89, .98), .02), 'Leben': (LEBEN, (.11, .51, .89, .98), .03), 'Gaben': (GABE, (.02, .03, .60, .48), .01), 'Minikarte': (PUNKT, (.63, .03, .98, .48), .0008)}


def felder_unten(bild, wo, soll=None):
    """Stehen die Anzeigen des Spiels groß unten, jede an ihrem Platz?"""
    soll = soll or VEIN
    ist = {k: round(unten_zu_sehen(bild, farbe, *feld), 4) for k, (farbe, feld, _) in soll.items()}
    return pruefe(f'Unten sind {", ".join(soll)} aus dem Spiel zu sehen ({wo})', all(ist[k] > soll[k][2] for k in soll), ist)


def geteilt(unten):
    """Die Aufteilung: Items, Menü und Karte aus dem echten Spielbild, bedient mit Fingern und Controller."""
    status = lambda: json.loads(unten.js('Native.status()'))
    wie_oft = lambda was: letzter().count(was)
    s = status()
    time.sleep(2)
    t = status()
    pruefe('Der untere Bildschirm bekommt laufend echte Spielbilder', t.get('bilder', 0) > s.get('bilder', 0) + 5, f"{s.get('bilder')} -> {t.get('bilder')}")
    a = foto('geteilt-items')
    felder_unten(a, 'wie bei Code Vein gemessen')
    ok, ecken = spielwelt_oben(a, True)
    pruefe('Oben füllt das Spiel den Bildschirm', ok, ecken)
    time.sleep(1)
    b = foto('geteilt-items-etwas-später')
    pruefe('Oben läuft das Spiel sichtbar weiter', bewegt(a, b) > .002, round(bewegt(a, b), 4))
    n = wie_oft('aktion benutzen')
    unten_tipp(.24, .66)
    pruefe('Tippen auf das Item benutzt es', wie_oft('aktion benutzen') == n + 1)
    shell(f'input -d {ZWEI[0]} swipe 480 720 200 720 150')
    time.sleep(1)
    unten_tipp(.03, .66)
    n, v = wie_oft('aktion weiter'), wie_oft('aktion davor')
    unten_tipp(.447, .66)
    pruefe('Wischen und Pfeile wechseln das Item', n == 1 and v == 1 and wie_oft('aktion weiter') == 2, f'{n} {v} {wie_oft("aktion weiter")}')
    unten_tipp(.75, .60)
    pruefe('Tippen auf die Lebensanzeige löst nichts aus', wie_oft('aktion ') == 4, wie_oft('aktion '))

    reiter(1, 5, 3.5)
    a = foto('geteilt-menue')
    pruefe('Menü unten öffnet das Menü des Spiels', wie_oft('aktion menue') == 1 and status().get('unten') == 1, status().get('unten'))
    pruefe('Unten ist das echte Menü des Spiels zu sehen', unten_zu_sehen(a, MENUE) > .004 and unten_zu_sehen(a, ORT) > .01, f'{unten_zu_sehen(a, MENUE):.4f} {unten_zu_sehen(a, ORT):.4f}')
    time.sleep(1)
    b = foto('geteilt-menue-etwas-später')
    pruefe('Oben bleibt dabei die Spielwelt stehen', spielwelt_oben(a, True)[0] and bewegt(a, b) < .0005, f'{bewegt(a, b):.5f}')
    punkte = lambda: re.findall(r'menuepunkt (\d+)', letzter())
    symbol_bei = lambda i: unten_bei(338 + 54 * i, 196)
    x, y = symbol_bei(2)
    unten_tipp(x / 1240, y / 1080)
    pruefe('Tippen trifft das richtige Symbol im Menü', punkte() == ['2'], punkte())
    # Zwei Finger gehen an dieser Stelle auseinander. Sie bleibt darunter, das übernächste Symbol liegt dann weiter weg. Die ersten 44 Punkte zählen nicht
    f = (240 - 44) / 80
    finger(x - 40, y, x + 40, y, x - 120, y, x + 120, y)
    a = foto('geteilt-menue-vergroessert')
    unten_tipp(x / 1240, y / 1080)
    unten_tipp((x + f * (symbol_bei(4)[0] - x)) / 1240, y / 1080)
    pruefe('Zwei Finger vergrößern das Menü, und Tippen trifft weiter genau', punkte()[1:] == ['2', '4'] and unten_zu_sehen(a, MENUE) > .02, f'{punkte()} {unten_zu_sehen(a, MENUE):.4f}')
    finger(x - 40, y, x + 40, y, x - 140, y + 40, x - 60, y + 40)
    unten_tipp((x - 100) / 1240, (y + 40) / 1080)
    pruefe('Zwei Finger schieben das vergrößerte Menü', punkte()[3:] == ['2'], punkte())
    finger(200, 500, 800, 500, 450, 500, 550, 500)
    unten_tipp(symbol_bei(7)[0] / 1240, y / 1080)
    pruefe('Zusammenziehen zeigt wieder alles', punkte()[4:] == ['7'], punkte())
    finger(500, 400, 600, 400, 500, 640, 600, 640)
    pruefe('Ohne Vergrößerung sind zwei Finger das Mausrad', 'rad ' in letzter(), re.findall(r'rad.*', letzter())[:4])

    reiter(2, 5, 3)
    a = foto('geteilt-karte')
    pruefe('Karte zeigt unten die Minikarte groß, das Spiel läuft dabei weiter', status().get('unten') == 2 and wie_oft('aktion zurueck') == 1 and unten_zu_sehen(a, WEG) > .04 and unten_zu_sehen(a, PUNKT) > .002,
           f'{unten_zu_sehen(a, WEG):.4f} {unten_zu_sehen(a, PUNKT):.4f}')
    reiter(4, 5, 3.5)
    a = foto('geteilt-ganze-karte')
    pruefe('Ganze Karte zeigt nur das Kartenfeld aus dem Menü, groß', wie_oft('aktion menue') == 2 and status().get('unten') == 6 and unten_zu_sehen(a, ORT) > .04 and unten_zu_sehen(a, MENUE) < .001,
           f'{unten_zu_sehen(a, ORT):.4f} {unten_zu_sehen(a, MENUE):.4f}')
    x, y = unten_bei(1051 + 765 * .25, 101 + 764 * .75, KARTE)
    unten_tipp(x / 1240, y / 1080)
    m = re.findall(r'kartenpunkt (\d+) (\d+)', letzter())
    pruefe('Tippen auf die Karte trifft dieselbe Stelle im Spiel', bool(m) and abs(int(m[-1][0]) - 25) < 2 and abs(int(m[-1][1]) - 75) < 2, m)
    reiter(1, 5, 2)
    pruefe('Von der Karte zum Menü bleibt das Menü offen', wie_oft('aktion menue') == 2 and wie_oft('aktion zurueck') == 1 and status().get('unten') == 1)
    reiter(0, 5, 3)
    pruefe('Items schließt das Menü wieder', wie_oft('aktion zurueck') == 2 and status().get('unten') == 0, wie_oft('aktion zurueck'))

    reiter(4, 5, 3)
    a = foto('geteilt-schnellmenue')
    pruefe('Alle Items öffnet das Schnellmenü des Spiels', wie_oft('aktion schnell') == 1 and status().get('unten') == 5 and unten_zu_sehen(a, FACH) > .03, round(unten_zu_sehen(a, FACH), 4))
    x, y = unten_bei(480 + 50, 540 + 50)
    unten_tipp(x / 1240, y / 1080)
    pruefe('Tippen trifft das richtige Fach', 'schnellfeld 0' in letzter(), re.findall(r'schnellfeld.*', letzter()))
    reiter(0, 5, 2)
    pruefe('Danach ist es wieder zu', wie_oft('aktion schnell') == 2 and status().get('unten') == 0, wie_oft('aktion schnell'))

    knopf_am_controller('BTN_START', 2)
    pruefe('Öffnet der Controller das Menü, zieht der untere Bildschirm mit', status().get('unten') == 1, status().get('unten'))
    knopf_am_controller('BTN_START', 2)
    pruefe('Und schaltet danach zurück', status().get('unten') == 0, status().get('unten'))
    laufen(3)
    if CONTROLLER:
        pruefe('Der Controller kommt auch nach Berührungen unten beim Spiel an', 'controller verbunden' in letzter() and 'knoepfe 0010' in letzter() and 'stick 3' in letzter(), re.findall(r'controller.*|stick.*|knoepfe.*', letzter())[:8])
    reiter(3, 5, 1.5)
    unten.js('Native.split(4)')
    time.sleep(1.5)
    a = foto('geteilt-anpassen')
    pruefe('Zum Anpassen ist unten das ganze Spielbild zu sehen', unten_zu_sehen(a, ITEM) > .001 and unten_zu_sehen(a, LEBEN) > .002, f'{unten_zu_sehen(a, ITEM):.4f} {unten_zu_sehen(a, LEBEN):.4f}')
    reiter(0, 2)


def bericht(unten):
    """Der Bericht: entsteht im laufenden Spiel, enthält ein Bild und den Datenaufbau, aber nichts über Konten."""
    import zipfile
    unten.tipp('text=Bericht speichern', 1)
    ok = warte(lambda: unten.js('schreibt===false'), 90, 1)
    adb('pull', '/sdcard/Documents/Port-Bericht.zip', 'bericht.zip')
    try:
        z = zipfile.ZipFile('bericht.zip')
        teile = {n: z.read(n) for n in z.namelist()}
    except Exception as e:
        return pruefe('Bericht lässt sich speichern', False, e)
    txt, spiel = teile.get('bericht.txt', b'').decode(errors='replace'), teile.get('spiel.txt', b'').decode(errors='replace')
    pruefe('Bericht lässt sich speichern', ok and len(txt) > 2000 and len(teile.get('bild.jpg', b'')) > 20000, {k: len(v) for k, v in teile.items()})
    pruefe('Er nennt den Aufbau der Spieldaten', '218 ItemCount Int' in spiel and 'K CVItemSlot < Widget' in spiel and 'W CVItemSlot ItemSlot_0 in WB_HUD' in spiel, spiel[:900])
    pruefe('Er nennt jede Stelle, an der es einen Fehler gab', re.search(r'place 0: exception c0000005 .*parameters 2 ', txt) and 'rsp ' in txt, re.findall(r'.*place \d+: .*', txt)[:6])
    a = txt[txt.find('== Auslastung'):].split('\n== ')[0]
    pruefe('Er sagt, womit das Spiel beschäftigt ist', re.search(r'Spiel CodeVein\S*\n', a) and 'Prozess CodeVein.exe' in a and 'Übersetzung seit dem Start' in a and 'NtReadFile' in a and re.search(r'\d+x (EXE|\S+\.(dll|exe))\+', a), a[:1800])
    pruefe('Er enthält nichts über Konten', not re.search(r'7656\d{13}|refresh.?token|password', txt, re.I))
    (AUS / 'bericht.txt').write_text(txt[:60000])
    (AUS / 'spiel.txt').write_text(spiel[:20000])
    unten.js("$('toast').hidden=true")                              # der Hinweis liegt sonst noch über den nächsten Knöpfen


def bedienen(unten):
    reiter(3, 5, 1.5)
    foto('mehr', (unten,))
    sag('Messwerte', unten.js('JSON.stringify(S)'))
    bericht(unten)
    unten.tipp('[data-a=tasten]')
    unten.tipp('[data-k=TAB]', 1)
    m = unten.js("(()=>{const b=document.querySelector('#pad').getBoundingClientRect();return [b.x,b.y,b.width,b.height,devicePixelRatio]})()")
    x, y = (m[0] + m[2] / 3) * m[4], (m[1] + m[3] / 2) * m[4]
    shell(f'input -d {unten.schirm} swipe {x:.0f} {y:.0f} {x + 160:.0f} {y + 60:.0f} 300')
    time.sleep(0.5)
    unten.tipp('[data-k=R]', 1)
    unten.tipp('[data-a=back]')
    unten.tipp('[data-a=tippen]')
    for c in 'hi2':
        unten.tipp(f'[data-t="{c}"]')
    unten.tipp('[data-t=fertig]')
    b = letzter()
    pruefe('Tasten, Maus und Text kommen an', 'taste 9' in b and 'maus' in b and 'rechts' in b and 'zeichen 72' in b and 'zeichen 50' in b, re.findall(r'zeichen \d+', b))
    unten.tipp('text=Anhalten', 2)
    a = protokoll().count('bilder')
    time.sleep(12)
    b = protokoll().count('bilder')
    pruefe('Anhalten hält das Programm an', unten.js('S.phase') == 'pause' and b - a <= 1, f'{unten.js("S.phase")} {b - a}')
    unten.tipp('text=Weiterspielen', 12)
    pruefe('Danach läuft es weiter', unten.js('S.phase') == 'spiel' and protokoll().count('bilder') > b)
    reiter(0, 5)


def beenden(unten):
    reiter(3, 5, 2)
    unten.tipp('text=Beenden')
    unten.tipp('text=Wirklich', 2)
    ok = warte(lambda: vorn() == 'Startseite' and unten.js("S.phase==='leer'"), 60)
    pruefe('Beenden führt zurück zur Startseite', ok, vorn() + ' ' + str(unten.js('S.phase')))


try:
    ablauf()
except Exception as e:
    import traceback
    pruefe('Ablauf', False, traceback.format_exc()[-1500:])
    foto('abbruch')
(AUS / 'logcat.txt').write_text(shell('logcat -d -v time | grep -vE "chatty|SurfaceFlinger|EGL_emulation|hwcomposer|FileUtils|PermissionCache|Extraction" | tail -60000', 120))
(AUS / 'absturz.txt').write_text(shell('logcat -b crash -d -v time | tail -300'))
(AUS / 'dateien.txt').write_text(root(f'ls -la /data/data/{APP} /data/data/{APP}/files /data/data/{APP}/files/imagefs 2>&1; df -h /data; free -m'))
schlecht = [n for n, ok in ergebnisse if not ok]
sag(f'{len(ergebnisse) - len(schlecht)} von {len(ergebnisse)} Prüfungen gut', schlecht)
sys.exit(bool(schlecht))
