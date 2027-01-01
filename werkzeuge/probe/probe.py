#!/usr/bin/env python3
"""Prüft die fertige APK auf einem echten ARM-Android mit zwei Bildschirmen, so wie jemand sie benutzen würde:
installieren, öffnen, Zugriff erlauben, Ordner mit EXE wählen, kopieren, starten, im Spiel bedienen, anhalten, beenden, noch einmal starten.

Das Spiel ist ein eigenes kleines Windows-Programm (probe.c) in einem Ordner, der wie ein Unreal-Spiel aufgebaut ist. Die Menüseiten werden
über die Entwicklerschnittstelle von Androids WebView gelesen, getippt wird aber mit echten Berührungen auf dem jeweiligen Bildschirm.
"""
import base64
import io
import json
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
        return min(ecken) > .9, [round(e, 2) for e in ecken]
    return min(ecken) > .9 and oben_zu_sehen(bild, ITEM) == 0 and oben_zu_sehen(bild, MENUE) == 0 and oben_zu_sehen(bild, ORT) == 0 and oben_zu_sehen(bild, GABE) == 0, [round(e, 2) for e in ecken]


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


def laufen(sekunden):
    """Hält den linken Stick, als würde die Figur laufen. Daran erkennt die App, dass gerade gespielt wird."""
    pad('ABS_X', 32000)
    time.sleep(sekunden)
    pad('ABS_X', 0)
    time.sleep(1)


ZWEI, CONTROLLER = [], False


def ablauf():
    global CONTROLLER
    r = adb('install', '-r', 'Port.apk', t=600)
    if not pruefe('APK lässt sich installieren', b'Success' in r.stdout, (r.stdout + r.stderr).decode()[-200:].strip()):
        return
    shell('settings put global overlay_display_devices 1240x1080/320; settings put secure immersive_mode_confirmations confirmed; pm disable com.android.bluetooth')
    time.sleep(3)
    ZWEI.extend(sorted(set(warte(lambda: [x for x in re.findall(r'mDisplayId=(\d+)', shell('dumpsys display')) if x != '0'], 20))))
    CONTROLLER = 'X-Box 360' in shell('dumpsys input')
    sag('Bildschirme', ZWEI, 'Controller', CONTROLLER)
    shell('mkdir -p "/sdcard/Download/Code Vein/CodeVein/Content/Paks" "/sdcard/Download/Code Vein/CodeVein/Binaries/Win64"')
    adb('push', 'CodeVein.exe', '/sdcard/Download/Code Vein/CodeVein.exe')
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
    unten.tipp('[data-a=ask]', 3)
    sag('Erlaubnisseite', vorn())
    knopf('class="android.widget.Switch"')
    shell('input -d 0 keyevent BACK')
    time.sleep(2)
    if not pruefe('Zugriff auf alle Dateien lässt sich einschalten', unten.js('Native.canRead()'), vorn()):
        return
    oben.js('bild[678960]=0;draw()')
    pruefe('Danach steht gleich die Ordnerliste da', 'Interner Speicher' in unten.text(), unten.text()[:200].replace('\n', ' | '))
    unten.tipp('text=Interner Speicher')
    unten.tipp('text=Download')
    unten.tipp('text=Code Vein')
    unten.tipp('text=CodeVein.exe', 2)
    pruefe('Größe, Unreal und Startdatei erkannt', unten.js("pk.info&&pk.info.proj==='CodeVein'&&rel()==='CodeVein.exe'"), unten.js('JSON.stringify(pk)'))
    unten.tipp('text=In die App kopieren', 1)
    ok = warte(lambda: unten.js("g().t==='exe'&&view==='start'"), 120)
    pruefe('Spiel ist in die App kopiert und eingerichtet', ok, unten.js('JSON.stringify(g())'))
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
    start(oben, unten, 'zweiter', 300)
    pruefe('Beim zweiten Start ist das Bild hoch genug für die Anzeigen', letzter().startswith('1280x1440'), letzter()[:20])
    laufen(7)
    a = foto('zweiter-start-items')
    felder_unten(a, 'zweiter Start')
    ok, ecken = spielwelt_oben(a)
    pruefe('Oben ist jetzt nur noch die Spielwelt, ganz ohne Anzeigen', ok, ecken)
    beenden(unten)
    root(f'd=$(dirname "$(find /data/data/{APP} -name protokoll.txt 2>/dev/null | head -1)"); touch "$d/innen.txt"; chmod 666 "$d/innen.txt"')
    start(oben, unten, 'dritter', 300)
    laufen(16)
    a = foto('dritter-start-innen')
    pruefe('Ein Spiel, das seine Anzeigen im 16:9-Bild festhält', 'anzeigen innen' in letzter())
    felder_unten(a, 'Anzeigen im Bild')
    beenden(unten)
    start(oben, unten, 'vierter', 300)
    pruefe('Beim nächsten Start entfällt die unnötige Höhe', letzter().startswith('1280x720'), letzter()[:20])
    time.sleep(3)
    felder_unten(foto('vierter-start-innen'), 'normales Bild')
    beenden(unten)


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
        pruefe('Das Spiel bekommt das hohe Bild', 'start 1280x1080' in b)
        pruefe('Grafikwerte landen dort, wo Unreal-Spiele sie lesen', 'ini| r.VolumetricFog=0' in b)
        pruefe('Das Spiel zeichnet über Vulkan wie Direct3D-Spiele mit DXVK', 'ausgabe vulkan 0' in b and 'ausgabe gdi' not in letzter(), re.findall(r'bild holen.*|present.*|kette.*|swapchain.*', letzter())[:8])
    if name == 'zweiter' and gut:
        pruefe('Spielstand vom ersten Lauf ist noch da', 'spielstand Lauf' in b)
    if not gut:
        raise RuntimeError('Spiel läuft nicht')


def felder_unten(bild, wo):
    """Stehen Item und Leben groß unten, darüber links die Gaben und rechts die Minikarte?"""
    f = {'Item': unten_zu_sehen(bild, ITEM, .11, .51, .89, .98), 'Leben': unten_zu_sehen(bild, LEBEN, .11, .51, .89, .98), 'Gaben': unten_zu_sehen(bild, GABE, .02, .03, .60, .48),
         'Minikarte': unten_zu_sehen(bild, PUNKT, .63, .03, .98, .48)}
    return pruefe(f'Unten sind Item, Leben, Gaben und Minikarte aus dem Spiel zu sehen ({wo})', f['Item'] > .02 and f['Leben'] > .03 and f['Gaben'] > .01 and f['Minikarte'] > .0008,
                  {k: round(v, 4) for k, v in f.items()})


def geteilt(unten):
    """Die Aufteilung: Items, Menü und Karte aus dem echten Spielbild, bedient mit Fingern und Controller."""
    status = lambda: json.loads(unten.js('Native.status()'))
    s = status()
    time.sleep(2)
    t = status()
    pruefe('Der untere Bildschirm bekommt laufend echte Spielbilder', t.get('bilder', 0) > s.get('bilder', 0) + 8, f"{s.get('bilder')} -> {t.get('bilder')}")
    laufen(7)
    a = foto('geteilt-items')
    felder_unten(a, 'erster Start')
    ok, ecken = spielwelt_oben(a, True)
    pruefe('Oben füllt die Spielwelt den Bildschirm', ok, ecken)
    time.sleep(1)
    b = foto('geteilt-items-etwas-später')
    pruefe('Oben läuft das Spiel sichtbar weiter', bewegt(a, b) > .002, round(bewegt(a, b), 4))
    n = letzter().count('aktion benutzen')
    unten_tipp(.5, .67)
    pruefe('Tippen auf das Item benutzt es', letzter().count('aktion benutzen') == n + 1)
    shell(f'input -d {ZWEI[0]} swipe 800 720 400 720 150')
    time.sleep(1)
    unten_tipp(.05, .67)
    pruefe('Wischen und Pfeile wechseln das Item', 'aktion weiter' in letzter() and 'aktion davor' in letzter())

    reiter(1, 5, 3.5)
    a = foto('geteilt-menue')
    pruefe('Menü unten öffnet das Menü des Spiels', letzter().count('aktion menue') == 1 and status().get('unten') == 1, status().get('unten'))
    pruefe('Unten ist das echte Menü des Spiels zu sehen', unten_zu_sehen(a, MENUE) > .08, round(unten_zu_sehen(a, MENUE), 4))
    time.sleep(1)
    b = foto('geteilt-menue-etwas-später')
    pruefe('Oben bleibt dabei die Spielwelt stehen', spielwelt_oben(a, True)[0] and bewegt(a, b) < .0005, f'{bewegt(a, b):.5f}')
    # dritter Menüpunkt: im Spiel bei x = 1/16..6/16 der Breite, y = H/4 + 2,4 * H/12
    k = min(1240 / 1280, 1080 * .9 / 1080)
    unten_tipp((620 + (200 - 640) * k) / 1240, (486 + (270 + 2.4 * 90 - 540) * k) / 1080)
    pruefe('Tippen trifft den richtigen Menüpunkt', 'menuepunkt 2' in letzter(), re.findall(r'links.*|menuepunkt.*', letzter()))

    reiter(2, 5, 3)
    n = letzter().count('aktion ')
    a = foto('geteilt-karte')
    pruefe('Karte zeigt unten die Minikarte groß, das Spiel läuft dabei weiter', status().get('unten') == 2 and unten_zu_sehen(a, WEG) > .05 and unten_zu_sehen(a, PUNKT) > .0015 and letzter().count('aktion menue') == 1,
           f'{unten_zu_sehen(a, WEG):.4f} {unten_zu_sehen(a, PUNKT):.4f}')
    reiter(4, 5, 3.5)
    a = foto('geteilt-ganze-karte')
    pruefe('Ganze Karte öffnet das Menü mit der Karte des Gebiets', letzter().count('aktion menue') == 2 and status().get('unten') == 1 and unten_zu_sehen(a, ORT) > .03, round(unten_zu_sehen(a, ORT), 4))
    reiter(0, 5, 3)
    pruefe('Items schließt das Menü wieder', letzter().rstrip().rfind('aktion zurueck') > letzter().rfind('aktion menue') and status().get('unten') == 0, letzter()[-120:])

    reiter(4, 5, 3)
    a = foto('geteilt-schnellmenue')
    pruefe('Alle Items öffnet das Schnellmenü des Spiels', letzter().count('aktion schnell') == 1 and status().get('unten') == 5 and unten_zu_sehen(a, FACH) > .03, round(unten_zu_sehen(a, FACH), 4))
    unten_tipp((620 + (360 - 640) * k) / 1240, (486 + (580 - 540) * k) / 1080)
    pruefe('Tippen trifft das richtige Fach', 'schnellfeld 0' in letzter(), re.findall(r'schnellfeld.*', letzter()))
    reiter(0, 5, 2)
    pruefe('Danach ist es wieder zu', letzter().count('aktion schnell') == 2 and status().get('unten') == 0, letzter().count('aktion schnell'))

    knopf_am_controller('BTN_START', 2)
    pruefe('Öffnet der Controller das Menü, zieht der untere Bildschirm mit', status().get('unten') == 1, status().get('unten'))
    knopf_am_controller('BTN_START', 2)
    pruefe('Und schaltet danach zurück', status().get('unten') == 0, status().get('unten'))
    if CONTROLLER:
        pruefe('Der Controller kommt auch nach Berührungen unten beim Spiel an', 'controller verbunden' in letzter() and 'knoepfe 0010' in letzter() and 'stick 3' in letzter(), re.findall(r'controller.*|stick.*|knoepfe.*', letzter())[:8])
    reiter(3, 5, 1.5)
    unten.js('Native.split(4)')
    time.sleep(1.5)
    a = foto('geteilt-anpassen')
    pruefe('Zum Anpassen ist unten das ganze Spielbild zu sehen', unten_zu_sehen(a, ITEM) > .003 and unten_zu_sehen(a, LEBEN) > .002, f'{unten_zu_sehen(a, ITEM):.4f} {unten_zu_sehen(a, LEBEN):.4f}')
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
    reiter(0)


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
