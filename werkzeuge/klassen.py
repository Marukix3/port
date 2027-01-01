#!/usr/bin/env python3
"""Macht aus GameNatives .dex-Dateien eine .jar, gegen die sich der eigene Code übersetzen lässt. Sie kommt nicht in die App."""
import pathlib
import struct
import subprocess
import tempfile
import zipfile

T = pathlib.Path(__file__).resolve().parent.parent / 'teile'
with tempfile.TemporaryDirectory(dir=T) as t:
    zipfile.ZipFile(T / 'dex2jar.zip').extractall(t)
    with zipfile.ZipFile(T / 'gamenative.apk') as apk, zipfile.ZipFile(f'{t}/nur-dex.zip', 'w', zipfile.ZIP_DEFLATED) as z:
        for n in apk.namelist():
            if n.startswith('classes') and n.endswith('.dex'):
                z.writestr(n, apk.read(n))
    teile = ':'.join(str(p) for p in sorted(pathlib.Path(t).rglob('lib/*.jar')))
    subprocess.run(['java', '-Xmx3g', '-cp', teile, 'com.googlecode.dex2jar.tools.Dex2jarCmd', '-f', '-nc', '-e', f'{t}/fehler.zip', '-o', f'{t}/roh.jar', f'{t}/nur-dex.zip'], check=True)
    with zipfile.ZipFile(f'{t}/roh.jar') as i, zipfile.ZipFile(f'{t}/fertig.jar', 'w', zipfile.ZIP_STORED) as o:
        for n in i.namelist():
            b = i.read(n)
            # dex2jar schreibt Version 50, javac erlaubt Standardmethoden in Schnittstellen aber erst ab 52
            if n.endswith('.class') and struct.unpack('>H', b[6:8])[0] < 52:
                b = b[:6] + struct.pack('>H', 52) + b[8:]
            o.writestr(n, b)
    pathlib.Path(f'{t}/fertig.jar').rename(T / 'gamenative.jar')
