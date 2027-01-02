#!/usr/bin/env python3
"""Ersetzt in einer fertigen .dex-Datei den Inhalt einer Methode durch „return null“ oder „return <Zahl>“, eine Textkonstante oder eine Folge von
Befehlen durch eine gleich lange.

Der Rest der Datei bleibt Byte für Byte gleich, nur Prüfsumme und SHA-1 im Kopf werden neu berechnet.
"""
import hashlib
import struct
import zlib


def uleb(b, o):
    r = s = 0
    while True:
        x = b[o]
        o += 1
        r |= (x & 0x7f) << s
        if not x & 0x80:
            return r, o
        s += 7


class Dex:
    def __init__(s, data):
        s.b = bytearray(data)
        assert s.b[:4] == b'dex\n'
        g = lambda o: struct.unpack_from('<I', s.b, o)[0]
        s.nstr, s.ostr, s.ntyp, s.otyp, s.npro, s.opro, s.nfld, s.ofld, s.nmet, s.omet, s.ncls, s.ocls = [g(0x38 + 4 * i) for i in range(12)]

    def string(s, i):
        o = struct.unpack_from('<I', s.b, s.ostr + 4 * i)[0]
        _, o = uleb(s.b, o)
        return bytes(s.b[o:s.b.index(0, o)]).decode('utf-8', 'replace')

    def typ(s, i):
        return s.string(struct.unpack_from('<I', s.b, s.otyp + 4 * i)[0])

    def methods(s, cls):
        """Liefert (Name, Rückgabetyp, Versatz des Codes) aller Methoden einer Klasse."""
        if not hasattr(s, 'index'):
            s.index = {s.typ(struct.unpack_from('<I', s.b, s.ocls + 32 * c)[0]): c for c in range(s.ncls)}
        if cls in s.index:
            f = struct.unpack_from('<8I', s.b, s.ocls + 32 * s.index[cls])
            p = f[6]
            if not p:
                return
            sf, p = uleb(s.b, p)
            inf, p = uleb(s.b, p)
            dm, p = uleb(s.b, p)
            vm, p = uleb(s.b, p)
            for _ in range(sf + inf):
                _, p = uleb(s.b, p)
                _, p = uleb(s.b, p)
            for n in (dm, vm):
                idx = 0
                for _ in range(n):
                    d, p = uleb(s.b, p)
                    idx += d
                    _, p = uleb(s.b, p)
                    code, p = uleb(s.b, p)
                    _, pro, nam = struct.unpack_from('<HHI', s.b, s.omet + 8 * idx)
                    ret = s.typ(struct.unpack_from('<I', s.b, s.opro + 12 * pro + 4)[0])
                    yield s.string(nam), ret, code

    def users(s, code):
        """Wie viele Methoden denselben Code benutzen. R8 legt gleiche Methoden manchmal zusammen."""
        n = 0
        for c in range(s.ncls):
            n += sum(1 for m in s.methods(s.typ(struct.unpack_from('<I', s.b, s.ocls + 32 * c)[0])) if m[2] == code)
        return n

    def constant(s, cls, name, value=0):
        """Die Methode tut nichts mehr und gibt value zurück (0 heißt bei Objekten null)."""
        hit = [(r, c) for n, r, c in s.methods(cls) if n == name]
        assert len(hit) == 1, (cls, name, hit)
        ret, code = hit[0]
        assert s.users(code) == 1, 'Code wird von mehreren Methoden benutzt'
        regs, _, _, tries, _, size = struct.unpack_from('<HHHHII', s.b, code)
        assert regs >= 1 and -8 <= value <= 7
        const = 0x12 | (value & 0xf) << 12                      # const/4 v0, value
        rop = 0x0e if ret == 'V' else 0x11 if ret[0] in 'L[' else 0x10 if ret in 'JD' else 0x0f
        assert ret not in 'JD'
        new = [const, rop] if ret != 'V' else [rop]
        assert size >= len(new)
        ins = code + 16
        for i in range(size):                                   # der Rest wird zu nop, erreicht wird er nie
            struct.pack_into('<H', s.b, ins + 2 * i, new[i] if i < len(new) else 0)
        # tries_size bleibt stehen: Android prüft, dass die Code-Blöcke lückenlos aufeinander folgen, und nop ist überall ein gültiges Ziel

    def code(s, cls, name, alt, neu):
        """Ersetzt in einer Methode eine Folge von Befehlen durch eine gleich lange."""
        hit = [c for n, _, c in s.methods(cls) if n == name]
        assert len(hit) == 1 and len(alt) == len(neu), (cls, name, hit, len(alt), len(neu))
        assert s.users(hit[0]) == 1, 'Code wird von mehreren Methoden benutzt'
        ins = hit[0] + 16
        ende = ins + 2 * struct.unpack_from('<I', s.b, hit[0] + 12)[0]
        assert s.b.count(alt, ins, ende) == 1, (cls, name)
        o = s.b.index(alt, ins, ende)
        s.b[o:o + len(neu)] = neu

    def text(s, alt, neu):
        """Ersetzt eine Textkonstante durch eine gleich lange. Die Liste muss danach noch sortiert sein, sonst lehnt Android die Datei ab."""
        assert len(alt) == len(neu) and alt.isascii() and neu.isascii()
        i = next(i for i in range(s.nstr) if s.string(i) == alt)
        assert s.string(i - 1) < neu < s.string(i + 1), (s.string(i - 1), neu, s.string(i + 1))
        o = struct.unpack_from('<I', s.b, s.ostr + 4 * i)[0]
        _, o = uleb(s.b, o)
        s.b[o:o + len(neu)] = neu.encode()

    def save(s):
        s.b[12:32] = hashlib.sha1(s.b[32:]).digest()
        s.b[8:12] = struct.pack('<I', zlib.adler32(bytes(s.b[12:])) & 0xffffffff)
        return bytes(s.b)
