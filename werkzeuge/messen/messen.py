#!/usr/bin/env python3
"""Startet das Prüfprogramm über die App und lässt daneben, in derselben Umgebung, das Messprogramm mit verschiedenen Einstellungen laufen."""
import json, os, pathlib, re, shlex, subprocess, sys, time
q = pathlib.Path('werkzeuge/probe/probe.py').read_text().split('\ntry:\n    ablauf()')[0]
exec(compile(q, 'probe.py', 'exec'))

D = f'/data/data/{APP}'
SPIEL = f'/data/user/0/{APP}/CustomGames/CODE VEIN'


def vorbereiten():
    r = adb('install', 'Port.apk', t=600)
    sag(r.stdout.decode().strip())
    shell('settings put global overlay_display_devices 1240x1080/320; settings put secure immersive_mode_confirmations confirmed')
    time.sleep(3)
    ZWEI.extend(sorted(set(warte(lambda: [x for x in re.findall(r'mDisplayId=(\d+)', shell('dumpsys display')) if x != '0'], 20))))
    shell(f'pm grant {APP} android.permission.POST_NOTIFICATIONS; pm grant {APP} android.permission.READ_EXTERNAL_STORAGE; pm grant {APP} android.permission.WRITE_EXTERNAL_STORAGE')
    adb('push', 'CodeVein.exe', '/data/local/tmp/CodeVein.exe')
    for x in ('messen.exe', 'zufall.exe', 'werkzeuge/messen/soll.bin'):
        adb('push', x, '/data/local/tmp/' + x.split('/')[-1])
    root(f'''d="{D}/CustomGames/CODE VEIN"; mkdir -p "$d/CodeVein/Content/Paks" "$d/CodeVein/Binaries/Win64"; cp /data/local/tmp/CodeVein.exe /data/local/tmp/messen.exe /data/local/tmp/zufall.exe /data/local/tmp/soll.bin "$d/"; echo x > "$d/CodeVein/Content/Paks/a.pak"
        u=$(stat -c %u {D}); chown -R $u:$u {D}/CustomGames; chmod -R u+rwX {D}/CustomGames''')
    shell('logcat -G 16M; logcat -c')
    symbol()
    oben, unten = Seite('oben', 0), Seite('unten', ZWEI[0])
    warte(lambda: oben.js('window.ready') and unten.js('window.ready'), 90)
    # Das Artwork gehört dem Herausgeber und soll nicht in öffentlichen Fotos landen
    warte(lambda: oben.js('bild[678960]'), 30)
    root(f'cd /data/data/{APP}/files && rm -f duo_bild_* && mkdir -p duo_bild_678960_hero/x duo_bild_678960_logo/x')
    oben.js('bild[678960]=0;draw()')
    global SAUBER
    SAUBER = True
    unten.js(f"Object.assign(g(),{{t:'exe',path:{json.dumps(SPIEL)},exe:'CodeVein.exe',gid:678960,drm:0,proj:'CodeVein',breit:1280,hoch:0,scale:100}});save()")
    # Die Laufzeit muss einmal offen gewesen sein, sonst kennt sie das Gerät noch nicht und nimmt den falschen Windows-Teil
    unten.js('Native.library()')
    time.sleep(15)
    unten.js('Native.quit()')
    time.sleep(5)
    symbol()
    time.sleep(3)
    sag(vorn(), unten.js('JSON.stringify(g())'))
    unten.tipp('text=Starten')
    t, alt = time.time(), None
    while time.time() - t < 1200:
        p = warte(lambda: unten.js('S.phase'), 5)
        if p != alt:
            sag('Phase', p, f'nach {time.time() - t:.0f} s')
            alt = p
        if p == 'spiel' and 'bilder' in protokoll():
            return True
        if p == 'leer' and time.time() - t > 30:
            break
        f = shell('logcat -d -v time preLaunchApp:E *:S | grep -v beginning')
        if f and time.time() - t > 20:
            sag('Der Start meldet einen Fehler\n' + f[:1800])
            fehler = shell('logcat -d -v time | grep -iE "download|okhttp|http" | grep -viE "ThreadedRenderer" | tail -25')
            sag(fehler[:3000])
            unten.js('Native.quit()')
            time.sleep(6)
            shell('logcat -c')
            unten.tipp('text=Starten')
            alt = None
        time.sleep(2)
    foto('start')
    sag(unten.text()[:400])
    return False


def umgebung():
    """Übernimmt Nutzer, Umgebung und Aufruf vom laufenden Spiel."""
    pid = root('for p in /proc/[0-9]*; do tr "\\0" " " < $p/cmdline 2>/dev/null | grep -q "CodeVein.exe" && echo ${p#/proc/}; done').split()
    infos = []
    for p in pid:
        infos.append((p, root(f'readlink /proc/{p}/exe; readlink /proc/{p}/cwd; tr "\\0" "|" < /proc/{p}/cmdline; echo; stat -c %u /proc/{p}; grep -c . /proc/{p}/maps')))
    for p, i in infos:
        sag('Prozess', p, i.replace('\n', ' # '))
    sag(root('ps -ef | grep -iE "wine|exe" | cut -c1-200 | head -40'))
    infos = [x for x in infos if x[1].count('\n') >= 4 and 'A:\\CodeVein.exe|' in x[1].splitlines()[2] and 'explorer' not in x[1] and 'winhandler' not in x[1]]
    p = infos[0][0]
    karten = root(f'cat /proc/{p}/maps')
    (AUS / 'maps.txt').write_text(karten)
    fex = re.findall(r'(/\S*libarm64ecfex\.dll)', karten)
    sag('FEX liegt in', sorted(set(fex)))
    env = subprocess.run(['sudo', 'docker', 'exec', 'a13', 'cat', f'/proc/{p}/environ'], capture_output=True).stdout.decode(errors='replace').split('\0')
    env = {e.split('=', 1)[0]: e.split('=', 1)[1] for e in env if '=' in e}
    (AUS / 'umgebung.txt').write_text('\n'.join(f'{k}={v}' for k, v in sorted(env.items())))
    exe = re.sub(r'/lib/wine/.*', '/bin/wine', root(f'readlink /proc/{p}/exe'))
    return p, int(root(f'stat -c %u /proc/{p}')), env, exe, (fex or [None])[0]


def lauf(name, env, uid, exe, mehr={}, args='', t=150, befehl=None):
    e = dict(env, **mehr)
    for weg in ('WINELOADERNOEXEC', 'WINEPRELOADRESERVE', 'WINESERVERSOCKET'):
        e.pop(weg, None)
    skript = '#!/system/bin/sh\n' + ''.join(f'export {k}={shlex.quote(v)}\n' for k, v in e.items() if re.fullmatch(r'\w+', k)) + f'cd {shlex.quote(SPIEL)}\nexec {shlex.quote(exe)} ' + (befehl or f'"A:\\\\messen.exe" {shlex.quote(name)} {args}') + '\n'
    pathlib.Path('lauf.sh').write_text(skript)
    adb('push', 'lauf.sh', '/data/local/tmp/lauf.sh')
    root('chmod 755 /data/local/tmp/lauf.sh')
    t0 = time.time()
    try:
        r = subprocess.run(['sudo', 'docker', 'exec', '-u', f'{uid}:{uid}', 'a13', 'sh', '/data/local/tmp/lauf.sh'], capture_output=True, timeout=t)
        aus = (r.stdout + r.stderr).decode(errors='replace')
        code = r.returncode
    except subprocess.TimeoutExpired as x:
        aus, code = ((x.stdout or b'') + (x.stderr or b'')).decode(errors='replace'), 'Zeit um'
        root('pkill -9 -f messen.exe')
    sag(f'== {name}: {time.time() - t0:.0f} s, Ende {code}', aus[-600:])
    erg = root(f'cat "{D}/CustomGames/CODE VEIN/messen.txt"; rm -f "{D}/CustomGames/CODE VEIN/messen.txt"')
    sag('\n' + erg)
    (AUS / f'{re.sub(chr(92) + "W+", "-", name)}.txt').write_text(erg)
    return erg


def zufall(name, env, uid, exe, mehr, sek=100, n=4, folgen=12500, stoer=''):
    """Zufallsprogramme, mehrere nebeneinander, gegen die Ergebnisse eines echten PC-Prozessors"""
    e = dict(env, **mehr)
    for weg in ('WINELOADERNOEXEC', 'WINEPRELOADRESERVE', 'WINESERVERSOCKET'):
        e.pop(weg, None)
    pr = []
    for k in range(n):
        pathlib.Path('lauf.sh').write_text('#!/system/bin/sh\n' + ''.join(f'export {a}={shlex.quote(v)}\n' for a, v in e.items() if re.fullmatch(r'\w+', a)) + f'cd {shlex.quote(SPIEL)}\nexec {shlex.quote(exe)} "A:\\\\zufall.exe" pruefe {folgen} {sek} {k + 1} zufall{k}.txt {stoer}\n')
        adb('push', 'lauf.sh', f'/data/local/tmp/lauf{k}.sh')
        root(f'chmod 755 /data/local/tmp/lauf{k}.sh')
        pr.append(subprocess.Popen(['sudo', 'docker', 'exec', '-u', f'{uid}:{uid}', 'a13', 'sh', f'/data/local/tmp/lauf{k}.sh'], stdout=open(f'out/zufall{k}.aus', 'w'), stderr=subprocess.STDOUT))
    t0, enden = time.time(), []
    for p in pr:
        try: enden.append(p.wait(max(1, sek * 2 + 200 - (time.time() - t0))))
        except subprocess.TimeoutExpired: enden.append('Zeit um')
    if 'Zeit um' in enden:
        root('pkill -9 -f zufall.exe')
    for k in range(n):
        erg = root(f'cat "{D}/CustomGames/CODE VEIN/zufall{k}.txt"; rm -f "{D}/CustomGames/CODE VEIN/zufall{k}.txt"')
        sag(f'ZUFALL {name} {k}: Ende {enden[k]}\n' + erg[:6000])
        sag('Ausgabe', open(f'out/zufall{k}.aus', errors='replace').read()[-400:])


THOR = {'FEX_TSOENABLED': '1', 'FEX_VECTORTSOENABLED': '0', 'FEX_MEMCPYSETTSOENABLED': '0', 'FEX_HALFBARRIERTSOENABLED': '1', 'FEX_MULTIBLOCK': '1', 'FEX_X87REDUCEDPRECISION': '1', 'FEX_HIDEHYBRID': '1'}

if vorbereiten():
    p, uid, env, exe, _ = umgebung()
    for k in [k for k in env if k.startswith('FEX_')]:
        sag('Voreinstellung', k, env.pop(k))
    fex = root(f"find {env.get('GN_OVERLAY_UPPER', D)} -name libarm64ecfex.dll | head -1")
    sag('FEX liegt in', fex, root(f'ls -la {fex}; md5sum {fex}; cat {D}/files/imagefs/home/xuser/.fex-emu/Config.json; find {D}/files/imagefs/home/xuser/ -maxdepth 4 -iname "*fex*"'))
    GEPRUEFT = dict(THOR, FEX_VALIDATEDCODE='1', FEX_STRICTINPROCESSSPLITLOCKS='1', FEX_X87REDUCEDPRECISION='0')
    EXAKT = dict(GEPRUEFT, FEX_VECTORTSOENABLED='1', FEX_MULTIBLOCK='0')
    def dauer(name, e, s=100):
        x = lauf(name, env, uid, exe, e, f'dauer {s}', s + 90)
        sag('ERGEBNIS', name, '|', len(re.findall('FALSCH', x)), 'falsche Werte |', len(re.findall('^dauer', x, re.M)), 'von 10 fertig')
    for neu in sorted(pathlib.Path('werkzeuge/messen').glob('fex-*.dll')):
        adb('push', str(neu), '/data/local/tmp/neu.dll')
        root(f'cp -p {fex} {fex}.alt; cp /data/local/tmp/neu.dll {fex}.neu; chown {uid}:{uid} {fex}.neu; chmod 700 {fex}.neu; mv {fex}.neu {fex}')
        nt = root(f"ls {D}/files/imagefs_shared/proton/*/lib/wine/aarch64-windows/ntdll.dll; find {env.get('GN_OVERLAY_UPPER', D)} -name ntdll.dll | grep -i system32").split()
        sag('ntdll liegt in', nt)
        adb('push', 'werkzeuge/messen/ntdll-neu.dll', '/data/local/tmp/ntdll.dll')
        for x in nt:
            root(f'cp /data/local/tmp/ntdll.dll "{x}.neu"; chown {uid}:{uid} "{x}.neu"; chmod 755 "{x}.neu"; chcon --reference="{x}" "{x}.neu"; mv "{x}.neu" "{x}"')
            sag(root(f'ls -laZ "{x}"'))
        zufall(neu.stem + ', geprueft', env, uid, exe, GEPRUEFT, 40)
        zufall(neu.stem + ', geprueft, angehalten', env, uid, exe, GEPRUEFT, 40, 3, stoer='1')
        zufall(neu.stem + ', genau, angehalten', env, uid, exe, EXAKT, 40, 3, stoer='1')
        zufall(neu.stem + ', alter Weg, angehalten', env, uid, exe, dict(GEPRUEFT, FEX_SPLITLOCKCALLS='0'), 40, 3, stoer='1')
        zufall(neu.stem + ', mit Fahrtenschreiber', env, uid, exe, dict(GEPRUEFT, FEX_PORTTRACE='16384'), 40, 3, stoer='1')
        root(f'find {env.get("GN_OVERLAY_UPPER", D)} {D}/files/imagefs_shared -name "duo_spur*" -delete')
        zufall(neu.stem + ', Absturz mit Fahrtenschreiber', env, uid, exe, dict(GEPRUEFT, FEX_PORTTRACE='16384'), 5, 1, stoer='1 sturz')
        spur = root(f'find {env.get("GN_OVERLAY_UPPER", D)} {D}/files/imagefs_shared -name "duo_spur*" | xargs ls -la')
        sag('Spur', spur)
        for k, x in enumerate(re.findall(r'(/\S*duo_spur\S*)', spur)):
            root(f'cp "{x}" /data/local/tmp/spur{k}.bin; chmod 644 /data/local/tmp/spur{k}.bin')
            adb('pull', f'/data/local/tmp/spur{k}.bin', f'out/spur{k}.bin')
        zufall(neu.stem + ', ohne SVE wie der Thor', env, uid, exe, dict(GEPRUEFT, FEX_HOSTFEATURES='disablesve'), 40)
        lauf(neu.stem + ' x87', env, uid, exe, GEPRUEFT, 'richtig', 60)
        lauf(neu.stem + ', Sperren an gesperrten Seiten', env, uid, exe, GEPRUEFT, 'kreuz', 60)
        continue
        leser = subprocess.Popen(['sudo', 'python3', 'werkzeuge/messen/lies.py', 'messen.exe'], stdout=open('out/zaehler.txt', 'w'), stderr=subprocess.STDOUT)
        lauf(neu.stem + ' geprueft, Schleifen', env, uid, exe, GEPRUEFT, 'schleifen', 90)
        lauf(neu.stem + ' ohne Pruefung, Schleifen', env, uid, exe, THOR, 'schleifen', 90)
        lauf(neu.stem + ' prueft sich selbst', env, uid, exe, dict(GEPRUEFT, FEX_PORTSTATS='0'))
        lauf(neu.stem + ' prueft allen Code', env, uid, exe, dict(GEPRUEFT, FEX_PORTSTATS='1', FEX_VALIDATEDCODE='2'))
        lauf('Waechter ' + neu.stem + ' prueft sich selbst', env, uid, exe, dict(GEPRUEFT, FEX_PORTSTATS='1'), 'waechter', 15)
        subprocess.run(['sudo', 'pkill', '-f', 'lies.py'])
        z = open('out/zaehler.txt').read().splitlines()
        sag('Zähler\n' + '\n'.join(x[:900] for x in z[:2] + z[-3:]))
        root(f'mv {fex}.alt {fex}')
(AUS / 'logcat.txt').write_text(shell('logcat -d -v time | tail -3000', 120))
