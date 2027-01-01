#!/usr/bin/env python3
"""Prüft die fertige APK auf einem echten ARM-Android mit zwei Bildschirmen, so wie jemand sie benutzen würde:
installieren, öffnen, Zugriff erlauben, Ordner mit EXE wählen, kopieren, starten, im Spiel bedienen, anhalten, beenden, noch einmal starten.

Das Spiel ist ein eigenes kleines Windows-Programm (probe.c) in einem Ordner, der wie ein Unreal-Spiel aufgebaut ist. Die Menüseiten werden
über die Entwicklerschnittstelle von Androids WebView gelesen, getippt wird aber mit echten Berührungen auf dem jeweiligen Bildschirm.
"""
import base64
import json
import pathlib
import re
import subprocess
import sys
import time
import urllib.request

import websocket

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
    global nr
    nr += 1
    try:
        (AUS / f'{nr:02d}-{name}.png').write_bytes(adb('exec-out', 'screencap', '-p').stdout)
    except Exception as e:
        sag('kein Foto', e)
    for s in seiten:
        try:
            (AUS / f'{nr:02d}-{name}-{s.rolle}.png').write_bytes(base64.b64decode(s.ruf('Page.captureScreenshot')['data']))
        except Exception as e:
            sag('kein Seitenfoto', s.rolle, e)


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


def ablauf():
    r = adb('install', '-r', 'Port.apk', t=600)
    if not pruefe('APK lässt sich installieren', b'Success' in r.stdout, (r.stdout + r.stderr).decode()[-200:].strip()):
        return
    shell('settings put global overlay_display_devices 1240x1080/320; settings put secure immersive_mode_confirmations confirmed; pm disable com.android.bluetooth')
    time.sleep(3)
    zweit = warte(lambda: [x for x in re.findall(r'mDisplayId=(\d+)', shell('dumpsys display')) if x != '0'], 20)
    sag('Bildschirme', zweit)
    shell('mkdir -p "/sdcard/Download/Code Vein/CodeVein/Content/Paks" "/sdcard/Download/Code Vein/CodeVein/Binaries/Win64"')
    adb('push', 'CodeVein.exe', '/sdcard/Download/Code Vein/CodeVein.exe')
    shell('head -c 60000000 /dev/urandom > "/sdcard/Download/Code Vein/CodeVein/Content/Paks/pakchunk0-WindowsNoEditor.pak"')
    # Der zweite Bildschirm ist hier ein Fenster über dem ersten. Androids Frage nach Benachrichtigungen nimmt verdeckt keine Berührung an.
    shell(f'pm grant {APP} android.permission.POST_NOTIFICATIONS; pm set-permission-flags {APP} android.permission.POST_NOTIFICATIONS user-set')
    shell('logcat -G 16M; logcat -c')

    symbol()
    oben, unten = Seite('oben', 0), Seite('unten', zweit[0])
    da = warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 60)
    foto('start', (oben, unten))
    if not pruefe('Startseite oben und Menü unten sind da', da, vorn()):
        return
    pruefe('Oben läuft Ports Startseite', vorn() == 'Startseite', vorn())
    sag('unten', unten.js('[innerWidth,innerHeight,devicePixelRatio,navigator.userAgent]'), 'oben', oben.js('[innerWidth,innerHeight,devicePixelRatio]'))
    pruefe('Die App sieht zwei Bildschirme', unten.js('S.zwei') is True, unten.js('JSON.stringify(S)'))

    # Zugriff und Ordnerwahl
    unten.tipp('[data-a=art]')
    unten.tipp('[data-a=kexe]')
    pruefe('Ohne Erlaubnis fragt die App zuerst', 'Zugriff' in unten.text())
    unten.tipp('[data-a=ask]', 3)
    sag('Erlaubnisseite', vorn())
    foto('erlaubnis')
    knopf('class="android.widget.Switch"')
    shell('input -d 0 keyevent BACK')
    time.sleep(2)
    if not pruefe('Zugriff auf alle Dateien lässt sich einschalten', unten.js('Native.canRead()'), vorn()):
        shell(f'appops set {APP} MANAGE_EXTERNAL_STORAGE allow; pm grant {APP} android.permission.READ_EXTERNAL_STORAGE; pm grant {APP} android.permission.WRITE_EXTERNAL_STORAGE')
        symbol()
        time.sleep(3)
        unten.js('draw()')
    pruefe('Danach steht gleich die Ordnerliste da', 'Interner Speicher' in unten.text(), unten.text()[:200].replace('\n', ' | '))
    unten.tipp('text=Interner Speicher')
    unten.tipp('text=Download')
    unten.tipp('text=Code Vein')
    unten.tipp('text=CodeVein.exe', 2)
    foto('ordner', (unten,))
    sag(unten.text().replace('\n', ' | ')[:500])
    pruefe('Größe, Unreal und Startdatei erkannt', unten.js("pk.info&&pk.info.proj==='CodeVein'&&rel()==='CodeVein.exe'"), unten.js('JSON.stringify(pk)'))
    unten.tipp('text=In die App kopieren', 1)
    ok = warte(lambda: unten.js("g().t==='exe'&&view==='tab'"), 120)
    pruefe('Spiel ist in die App kopiert und eingerichtet', ok, unten.js('JSON.stringify(g())'))
    foto('eingerichtet', (oben, unten))

    # Steam-Seite der Laufzeit
    unten.tipp('text=Bei Steam anmelden', 8)
    warte(lambda: unten.js("S.phase==='laufzeit'"), 20)
    foto('steam', (unten,))
    pruefe('Steam-Anmeldung öffnet sich, Menü bleibt unten', vorn() == 'Laufzeit' and unten.js('S.phase') == 'laufzeit', vorn() + ' ' + str(unten.js('S.phase')))
    unten.tipp('text=Fertig', 3)
    pruefe('Zurück zur Startseite', vorn() == 'Startseite' and warte(lambda: unten.js("S.phase==='leer'"), 10), vorn())

    # Starten mit der A-Taste eines Controllers
    start(oben, unten, 'erster', 1500)
    bedienen(oben, unten)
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
    beenden(unten)


def start(oben, unten, name, bis):
    if name == 'erster':
        warte(lambda: oben.js("S.phase==='leer'&&document.querySelectorAll('#oknopf button').length>1"), 10)
        sag('Auswahl oben', oben.js("[...document.querySelectorAll('#oknopf button')].map(b=>b.innerText+(b.classList.contains('wahl')?'*':''))"))
        shell('input gamepad -d 0 keyevent DPAD_RIGHT')
        time.sleep(0.5)
        shell('input gamepad -d 0 keyevent BUTTON_A')
    else:
        unten.tipp('text=Starten')
    t, alt, foto_t = time.time(), None, 0
    while time.time() - t < bis:
        try:
            p = unten.js('S.phase')
        except Exception as e:
            p = f'? {e}'[:80]
        if p != alt:
            sag(f'Phase {p} nach {time.time() - t:.0f} s')
            alt = p
            foto_t = 0
        if time.time() - foto_t > 45:
            foto(f'{name}-start-{p if len(p) < 9 else "x"}')
            foto_t = time.time()
        if p == 'spiel' and 'bilder' in protokoll().split('start ')[-1]:
            break
        if p == 'leer' and time.time() - t > 20:
            break
        time.sleep(3)
    time.sleep(6)
    foto(f'{name}-laeuft', (unten,))
    b = protokoll()
    (AUS / 'protokoll.txt').write_text(b)
    gut = pruefe(f'Windows-Programm läuft ({name} Start)', 'bilder' in b.split('start ')[-1], f'nach {time.time() - t:.0f} s')
    sag('Protokoll:\n' + b[-1800:])
    if name == 'erster' and gut:
        pruefe('Auflösung kommt an', 'start 1280x720' in b)
        pruefe('Grafikwerte landen dort, wo Unreal-Spiele sie lesen', 'ini| r.VolumetricFog=0' in b)
    if name == 'zweiter' and gut:
        pruefe('Spielstand vom ersten Lauf ist noch da', 'spielstand Lauf' in b)
    if not gut:
        raise RuntimeError('Spiel läuft nicht')


def bedienen(oben, unten):
    sag('Messwerte', unten.js('JSON.stringify(S)'))
    unten.tipp('text=Tasten')
    unten.tipp('[data-k=ESC]', 1)
    unten.tipp('[data-k=ENTER]', 1)
    m = unten.js("(()=>{const b=document.querySelector('#pad').getBoundingClientRect();return [b.x,b.y,b.width,b.height,devicePixelRatio]})()")
    x, y = (m[0] + m[2] / 3) * m[4], (m[1] + m[3] / 2) * m[4]
    shell(f'input -d {unten.schirm} swipe {x:.0f} {y:.0f} {x + 160:.0f} {y + 60:.0f} 300')
    time.sleep(0.5)
    unten.tipp('#pad', 1)
    unten.tipp('[data-k=R]', 1)
    unten.tipp('[data-a=tippen]')
    for c in 'hi2':
        unten.tipp(f'[data-t="{c}"]')
    foto('tastatur', (unten,))
    unten.tipp('[data-t=fertig]')
    b = protokoll().split('start ')[-1]
    pruefe('Tasten kommen im Windows-Programm an', 'taste 27' in b and 'taste 13' in b)
    pruefe('Maus kommt an', 'maus' in b and 'links' in b and 'rechts' in b)
    pruefe('Getippter Text kommt an', 'zeichen 72' in b and 'zeichen 105' in b and 'zeichen 50' in b, re.findall(r'zeichen \d+', b))
    # der Controller bleibt beim Spiel, auch wenn unten getippt wird
    sag('Fokus', shell('dumpsys window | grep -E "mCurrentFocus|mFocusedApp" | head -4'))
    unten.tipp('text=Pause', 2)
    a = protokoll().count('bilder')
    time.sleep(12)
    b = protokoll().count('bilder')
    foto('pause', (unten,))
    pruefe('Pause hält das Programm an', unten.js('S.phase') == 'pause' and b - a <= 1, f'{unten.js("S.phase")} {b - a}')
    unten.tipp('text=Weiter', 12)
    pruefe('Danach läuft es weiter', unten.js('S.phase') == 'spiel' and protokoll().count('bilder') > b)
    unten.tipp('text=Ziele')
    unten.tipp('[data-a=neuziel]')
    for c in 'zu':
        unten.tipp(f'[data-t="{c}"]')
    unten.tipp('[data-t=fertig]')
    pruefe('Ziele lassen sich im Spiel aufschreiben', unten.js('g().goals[0].t') == 'Zu')
    foto('ziele', (unten,))
    unten.tipp('#nav [data-i=spiel]')


def beenden(unten):
    unten.tipp('#nav [data-i=spiel]')
    unten.tipp('text=Beenden')
    unten.tipp('text=Wirklich', 2)
    ok = warte(lambda: vorn() == 'Startseite' and unten.js("S.phase==='leer'"), 60)
    foto('beendet', (unten,))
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
