#!/usr/bin/env python3
"""Signiert die ungesignte APK mit dem eigenen Schlüssel und legt nur den öffentlichen Signaturblock ab (app/signatur.bin).

Der Schlüssel selbst bleibt außerhalb des Repositorys. Das Kennwort steht in der Umgebungsvariable PORT_KENNWORT.
  signieren.py port-roh.apk port.jks app/signatur.bin
"""
import pathlib
import struct
import subprocess
import sys
import tempfile


def verzeichnis(b):
    return struct.unpack_from('<I', b, b.rindex(b'PK\5\6') + 16)[0]


roh, schluessel, ziel = sys.argv[1:]
with tempfile.TemporaryDirectory(dir=pathlib.Path(roh).parent) as t:
    fertig = pathlib.Path(t, 'fertig.apk')
    subprocess.run(['apksigner', 'sign', '--ks', schluessel, '--ks-pass', 'env:PORT_KENNWORT', '--v1-signing-enabled', 'false', '--v2-signing-enabled', 'true',
                    '--v3-signing-enabled', 'true', '--v4-signing-enabled', 'false', '--out', str(fertig), roh], check=True)
    a, b = pathlib.Path(roh).read_bytes(), fertig.read_bytes()
x, y = verzeichnis(a), verzeichnis(b)
assert a[:x] == b[:x] and a[x:-6] == b[y:-6], 'apksigner hat mehr geändert als den Signaturblock'
pathlib.Path(ziel).write_bytes(b[x:y])
print(f'{ziel}: {y - x} Byte')
