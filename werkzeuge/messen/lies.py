#!/usr/bin/env python3
"""Liest die Zähler der geänderten Übersetzung von außen, so wie es die App tut. Aufruf als root, mit dem Namen des Programms."""
import os, struct, subprocess, sys, time
ende = time.time() + 100
while time.time() < ende:
    time.sleep(1)
    for p in os.listdir('/proc'):
        if not p.isdigit():
            continue
        try:
            if sys.argv[1].encode() not in open(f'/proc/{p}/cmdline', 'rb').read():
                continue
            m = open(f'/proc/{p}/mem', 'rb', 0)
        except OSError:
            continue
        for i in range(8):
            try:
                m.seek(0x450000000 + i * 0x10000000)
                b = m.read(0xd000)
            except OSError:
                continue
            if b[:8] != b'PORTFEX1':
                continue
            f, *z = struct.unpack_from('<8Q', b, 8)
            z.append(struct.unpack_from('<Q', b, 64)[0])
            echt = []                                                  # Nummern der Threads, wie sie im Container heißen
            for x in os.listdir(f'/proc/{p}/task'):
                try: echt.append(open(f'/proc/{p}/task/{x}/status').read().split('NSpid:')[1].split('\n')[0].split()[-1])
                except (OSError, IndexError): pass
            t = []
            for k in range(256):
                frame, tid, da = struct.unpack_from('<QII', b, 0x3000 + k * 128)
                s = struct.unpack_from('<II13Q', b, 0x3000 + k * 128 + 16)
                if da:
                    try:
                        m.seek(frame); kopf = struct.unpack('<Q', m.read(8))[0]
                        m.seek(kopf); ab = struct.unpack('<I', m.read(4))[0]
                        m.seek(kopf + ab); _, rip, gr = struct.unpack('<3Q', m.read(24))
                    except (OSError, struct.error):
                        rip = gr = 0
                    t.append(f'{tid}/{s[1]} bei {rip:x}+{gr} JIT {s[2] / f:.2f}s Ausnahmen {s[3] / f:.2f}s Stücke {s[10]} geändert {s[5]}')
            def namen(ab):
                l = []
                for k in range(512):
                    n = struct.unpack_from('<I', b, ab + 4 * k)[0]
                    if n:
                        m.seek(struct.unpack_from('<Q', b, 0xb000 + 8 * k)[0]); l.append((n, m.read(40).split(b'\0')[0].decode()))
                return ', '.join(f'{x} {n}' for n, x in sorted(l, reverse=True)[:8])
            print(f'{time.strftime("%X")} geändert {z[0]} gelesen {z[1]} misslungen {z[2]} offen {z[3]} kopiert {z[4]} Ausnahmen {z[5]} geprüft geändert {z[7]} | Threads {sorted(echt)[:6]} | {len(t)} Threads {t[:2]} | {namen(0x1000)} | selbst: {namen(0x2000)}', flush=True)
        time.sleep(3)
