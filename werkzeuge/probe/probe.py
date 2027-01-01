#!/usr/bin/env python3
"""Prüft die fertige APK auf einem echten ARM-Android mit zwei Bildschirmen, so wie jemand sie benutzen würde:
installieren, öffnen, Zugriff erlauben, Ordner mit EXE wählen, kopieren, starten, im Spiel bedienen, anhalten, beenden, noch einmal starten.

Das Spiel ist ein eigenes kleines Windows-Programm (probe.c) in einem Ordner, der wie ein Unreal-Spiel aufgebaut ist. Die Menüseiten werden
über die Entwicklerschnittstelle von Androids WebView gelesen, getippt wird aber mit echten Berührungen auf dem jeweiligen Bildschirm.
"""
import base64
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


nr = 0


def foto(name, seiten=()):
    """Legt ein Foto ab und gibt es zurück. Der untere Bildschirm liegt darin halb so groß und zu 80 % deckend oben links."""
    global nr
    nr += 1
    bild = None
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
    """Der zweite Bildschirm ist hier ein Fenster links oben. Für die Dateiauswahl rückt es nach rechts und danach zurück."""
    a, b = (310, 1610) if weg else (1610, 310)
    shell(f'input -d 0 swipe {a} 300 {b} 300 700')
    time.sleep(1)


def laufen(sekunden):
    """Hält den linken Stick, als würde die Figur laufen. Daran erkennt die App, dass gerade gespielt wird."""
    pad('ABS_X', 32000)
    time.sleep(sekunden)
    pad('ABS_X', 0)
    time.sleep(1)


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
    shell('mkdir -p "/sdcard/Download/Code Vein/CodeVein/Content/Paks" "/sdcard/Download/Code Vein/CodeVein/Binaries/Win64"')
    adb('push', 'CodeVein.exe', '/sdcard/Download/Code Vein/CodeVein.exe')
    # eine zweite Startdatei tief im Ordner, wie bei Unreal üblich, und ein Hilfsprogramm, das nicht zur Wahl stehen soll
    shell('cd "/sdcard/Download/Code Vein" && cp CodeVein.exe CodeVein/Binaries/Win64/CodeVein-Win64-Shipping.exe && cp CodeVein.exe vcredist_x64.exe')
    shell('head -c 60000000 /dev/urandom > "/sdcard/Download/Code Vein/CodeVein/Content/Paks/pakchunk0-WindowsNoEditor.pak"')
    # Der zweite Bildschirm ist hier ein Fenster über dem ersten. Androids Frage nach Benachrichtigungen nimmt verdeckt keine Berührung an.
    shell(f'pm grant {APP} android.permission.POST_NOTIFICATIONS; pm set-permission-flags {APP} android.permission.POST_NOTIFICATIONS user-set')
    shell('logcat -G 16M; logcat -c')

    symbol()
    oben, unten = Seite('oben', 0), Seite('unten', ZWEI[0])
    da = warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    b = warte(lambda: oben.js('bild[678960]'), 30)
    pruefe('Titelbild und Logo kommen aus dem Steam-Shop', b == 2, b)
    # Das Artwork gehört dem Herausgeber und soll nicht in öffentlichen Prüffotos landen
    root(f'rm -f /data/data/{APP}/files/duo_bild_*')
    oben.js('bild[678960]=0;draw()')
    foto('start', (oben, unten))
    if not pruefe('Startseite oben und Einrichtung unten sind da', da, vorn()):
        return
    pruefe('Die App sieht zwei Bildschirme', unten.js('S.zwei') is True, unten.js('JSON.stringify(S)'))

    unten.tipp('[data-a=art]')
    unten.tipp('[data-a=kexe]')
    pruefe('Ohne Erlaubnis fragt die App zuerst', 'Zugriff' in unten.text())
    # Ohne Zugriff auf alle Dateien gibt es für die App keinen Pfad. Es ist derselbe Weg wie bei einem USB-Stick
    zwei = lambda: unten.js('JSON.parse(Native.status()).zwei')
    unten.tipp('[data-a=android]', 4)
    pruefe('Solange oben die Android-Auswahl offen ist, sagt der untere Bildschirm, was zu tun ist', 'documentsui' in vorn() and zwei() and 'Dateien von Android' in unten.text(), f'{vorn()} {zwei()} {unten.text()[:160]!r}')
    foto('auswahl-hinweis')
    unten.tipp('[data-a=zurueck]', 2.5)
    pruefe('Ein Knopf unten führt von dort zurück', vorn() == 'Startseite' and zwei() and 'Ganzen Ordner' in unten.text(), vorn())
    unten.tipp('[data-a=android]', 4)
    shell('input -d 0 keyevent HOME')
    time.sleep(2.5)
    pruefe('Geht man oben ganz woanders hin, macht die App auch unten Platz', zwei() is False, vorn())
    symbol()
    time.sleep(3)
    for _ in range(2):
        if vorn() != 'Startseite':
            shell('input -d 0 keyevent BACK')
            time.sleep(2.5)
    pruefe('Danach ist die App wieder auf beiden Bildschirmen', vorn() == 'Startseite' and zwei() and 'Ganzen Ordner' in unten.text(), f'{vorn()} {unten.text()[:120]!r}')
    unten.tipp('[data-a=android]', 4)
    beiseite(True)
    foto('auswahl-ordner')
    ok = dateien('Download') and dateien('Code Vein') and dateien('Use this folder') and dateien('Allow')
    l = warte(lambda: unten.js("view==='exen'&&fund.exen.join('|')"), 30)
    beiseite(False)
    pruefe('Ganzer Ordner aus der Android-Auswahl: Die App findet die Startdateien', ok and l == 'CodeVein.exe|CodeVein/Binaries/Win64/CodeVein-Win64-Shipping.exe', f'{l} {vorn()}')
    unten.tipp('text=CodeVein.exe', 1)
    pruefe('Ohne Pfad lässt sich das Spiel nur kopieren', unten.js("!!pk.baum&&pk.info.size>6e7&&rel()==='CodeVein.exe'") and 'dort lassen' not in unten.text(), unten.js('JSON.stringify(pk)'))
    unten.tipp('text=In die App kopieren', 1)
    ok = warte(lambda: unten.js("g().t==='exe'&&view==='start'"), 180)
    pruefe('Spiel ist in die App kopiert und eingerichtet', ok and unten.js("g().exe==='CodeVein.exe'&&g().proj==='CodeVein'"), unten.js('JSON.stringify(g())'))
    summen = lambda d: set(root(f'cd "{d}" && find . -type f | while read f; do md5sum "$f"; done').splitlines())
    da, soll = summen(unten.js('g().path').replace('/data/user/0/', '/data/data/')), summen('/data/media/0/Download/Code Vein')
    pruefe('Jede kopierte Datei ist Bit für Bit gleich', len(soll) == 4 and soll <= da, f'fehlt {soll - da}, dazu kamen {da - soll}')

    unten.js('A.neu()')
    unten.tipp('[data-a=kexe]')
    unten.tipp('[data-a=ask]', 3)
    sag('Erlaubnisseite', vorn())
    pruefe('Auch bei der Erlaubnis steht unten, was oben zu tun ist', 'Einstellung von Android' in unten.text() and zwei(), unten.text()[:160])
    knopf('class="android.widget.Switch"')
    shell('input -d 0 keyevent BACK')
    time.sleep(2)
    if not pruefe('Zugriff auf alle Dateien lässt sich einschalten', unten.js('Native.canRead()'), vorn()):
        return
    oben.js('bild[678960]=0;draw()')
    pruefe('Danach steht gleich die Ordnerliste da', 'Interner Speicher' in unten.text() and 'Android-Dateiauswahl' in unten.text(), unten.text()[:200].replace('\n', ' | '))
    unten.tipp('[data-a=android]', 4)
    beiseite(True)
    ok = dateien('Download') and dateien('Code Vein')
    foto('auswahl-dateien')
    ok = ok and dateien('CodeVein.exe')
    l = warte(lambda: unten.js("view==='pruefen'&&!pk.baum&&pk.exe"), 20)
    beiseite(False)
    pruefe('Eine in der Android-Auswahl angetippte EXE wird zu ihrem Dateipfad', ok and l == '/storage/emulated/0/Download/Code Vein/CodeVein.exe', f'{l} {vorn()}')
    warte(lambda: unten.js('!!(pk&&pk.info)'), 20)
    foto('auswahl-exe', (unten,))
    pruefe('Größe, Unreal und Startdatei erkannt', unten.js("pk.info&&pk.info.proj==='CodeVein'&&rel()==='CodeVein.exe'&&pk.dirs[pk.i].endsWith('/Code Vein')"), unten.js('JSON.stringify(pk)'))
    unten.tipp('[data-a=back]')
    for t in ('Interner Speicher', 'Download', 'Code Vein', 'CodeVein.exe'):
        unten.tipp('text=' + t)
    pruefe('Die eigene Liste führt zur selben EXE', unten.js('pk&&pk.exe') == '/storage/emulated/0/Download/Code Vein/CodeVein.exe', unten.js('JSON.stringify(pk)'))
    unten.js('A.weg();A.weg()')
    pruefe('Danach ist wieder das erste Spiel gewählt', unten.js("st.games.length===1&&g().id==='codevein'&&g().t==='exe'"), unten.js('JSON.stringify(st.games.map(x=>x.n))'))
    if os.environ.get('KURZ') == 'true':                            # nur das Einrichten prüfen
        return
    unten.tipp('text=Bei Steam anmelden', 8)
    warte(lambda: unten.js("S.phase==='laufzeit'"), 20)
    foto('steam', (unten,))
    pruefe('Steam-Anmeldung öffnet sich, unten bleibt die App', vorn() == 'Laufzeit' and unten.js('S.phase') == 'laufzeit', vorn() + ' ' + str(unten.js('S.phase')))
    unten.tipp('text=Fertig', 3)
    pruefe('Zurück zur Startseite', vorn() == 'Startseite' and warte(lambda: unten.js("S.phase==='leer'"), 10), vorn())
    oben.js('bild[678960]=0;draw()')
    root(f'rm -f /data/data/{APP}/files/duo_bild_*')

    start(oben, unten, 'erster', 1500)
    geteilt(unten)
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
    pruefe('Der Bericht zeigt, wo es passiert ist', 'Signal SIGSEGV' in x and re.search(r'#0 [0-9a-f]+ \S', x), x[:900])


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
    t, alt, foto_t = time.time(), None, 0
    while time.time() - t < bis:
        try:
            p = unten.js('Native.status()&&JSON.parse(Native.status()).phase')
        except Exception as e:
            p = f'? {e}'[:80]
        if p != alt:
            sag(f'Phase {p} nach {time.time() - t:.0f} s')
            alt = p
            foto_t = 0
        if time.time() - foto_t > 45:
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
        pruefe('Grafikwerte landen dort, wo Unreal-Spiele sie lesen', 'ini| r.VolumetricFog=0' in b and 'ini| r.ScreenPercentage=70' in b)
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
