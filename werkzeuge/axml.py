#!/usr/bin/env python3
"""Liest, ändert und schreibt Androids binäres XML (AXML), zum Beispiel ein fertiges AndroidManifest.xml.

Nur das, was für ein Manifest nötig ist: Namensräume, Elemente, Attribute mit Typ. Die Reihenfolge der Attribute bleibt
nach Ressourcennummer sortiert, weil Android sie beim Lesen so erwartet.
"""
import struct

T_NULL, T_REF, T_STR, T_FLOAT, T_INT, T_HEX, T_BOOL = 0, 1, 3, 4, 0x10, 0x11, 0x12
NONE = 0xffffffff
ANDROID = 'http://schemas.android.com/apk/res/android'


class Attr:
    def __init__(s, ns, name, typ, val, res=None, raw=None):
        s.ns, s.name, s.typ, s.val, s.res, s.raw = ns, name, typ, val, res, raw


class El:
    def __init__(s, name, attrs=None, ns=None, line=1):
        s.name, s.attrs, s.kids, s.ns, s.line = name, attrs or [], [], ns, line

    def get(s, name):
        for a in s.attrs:
            if a.name == name:
                return a.val
        return None

    def find(s, tag, name=None):
        for k in s.kids:
            if k.name == tag and (name is None or k.get('name') == name):
                return k
        return None


def _pool(b, o):
    _, hs, size, n, ns, flags, start, _ = struct.unpack_from('<HHIIIIII', b, o)
    offs = struct.unpack_from('<%dI' % n, b, o + hs)
    out = []
    for x in offs:
        p = o + start + x
        if flags & 0x100:
            def ln(p):
                v = b[p]
                return (((v & 0x7f) << 8) | b[p + 1], p + 2) if v & 0x80 else (v, p + 1)
            _, p = ln(p)
            k, p = ln(p)
            out.append(b[p:p + k].decode('utf-8'))
        else:
            k, = struct.unpack_from('<H', b, p)
            p += 2
            if k & 0x8000:
                lo, = struct.unpack_from('<H', b, p)
                k = ((k & 0x7fff) << 16) | lo
                p += 2
            out.append(b[p:p + 2 * k].decode('utf-16-le'))
    return out, size


def read(b):
    typ, hs, size = struct.unpack_from('<HHI', b, 0)
    assert typ == 3 and size == len(b), (typ, size, len(b))
    o, strs, res, root, stack, nss = hs, [], [], None, [], []
    while o < size:
        t, h, n = struct.unpack_from('<HHI', b, o)
        if t == 1:
            strs, _ = _pool(b, o)
        elif t == 0x180:
            res = list(struct.unpack_from('<%dI' % ((n - h) // 4), b, o + h))
        elif t == 0x100:
            p, u = struct.unpack_from('<II', b, o + h)
            nss.append((strs[p], strs[u]))
        elif t == 0x102:
            line, = struct.unpack_from('<I', b, o + 8)
            ns, name, astart, asize, ac, _, _, _ = struct.unpack_from('<IIHHHHHH', b, o + h)
            e = El(strs[name], ns=None if ns == NONE else strs[ns], line=line)
            for i in range(ac):
                q = o + h + astart + i * asize
                ans, an, raw, _, _, dt, d = struct.unpack_from('<IIIHBBI', b, q)
                r = res[an] if an < len(res) else None
                e.attrs.append(Attr(None if ans == NONE else strs[ans], strs[an], dt, strs[d] if dt == T_STR else d, r or None,
                                    None if raw == NONE else strs[raw]))
            if stack:
                stack[-1].kids.append(e)
            else:
                root = e
            stack.append(e)
        elif t == 0x103:
            stack.pop()
        o += n
    return root, nss


def write(root, nss):
    resnames, others = {}, []
    seen = set()

    def add(s):
        if s is not None and s not in seen:
            seen.add(s)
            others.append(s)

    def walk(e):
        add(e.ns)
        add(e.name)
        for a in e.attrs:
            if a.res:
                resnames[(a.name, a.res)] = 1
            else:
                add(a.name)
            add(a.ns)
            add(a.raw)
            if a.typ == T_STR:
                add(a.val)
        for k in e.kids:
            walk(k)
    for p, u in nss:
        add(p)
        add(u)
    walk(root)
    rn = sorted(resnames, key=lambda x: x[1])
    strs = [x[0] for x in rn] + others
    resix = {x: i for i, x in enumerate(rn)}
    six = {x: i + len(rn) for i, x in enumerate(others)}
    data, offs = b'', []
    for s in strs:
        offs.append(len(data))
        u = s.encode('utf-16-le')
        k = len(u) // 2
        data += (struct.pack('<H', k) if k < 0x8000 else struct.pack('<HH', 0x8000 | (k >> 16), k & 0xffff)) + u + b'\0\0'
    data += b'\0' * (-len(data) % 4)
    pool = struct.pack('<HHIIIIII', 1, 28, 28 + 4 * len(strs) + len(data), len(strs), 0, 0, 28 + 4 * len(strs), 0)
    pool += struct.pack('<%dI' % len(strs), *offs) + data
    out = [pool, struct.pack('<HHI', 0x180, 8, 8 + 4 * len(rn)) + b''.join(struct.pack('<I', x[1]) for x in rn)]
    ix = lambda s: NONE if s is None else six[s]
    for p, u in nss:
        out.append(struct.pack('<HHIIIII', 0x100, 16, 24, 1, NONE, six[p], six[u]))

    def emit(e):
        at = sorted(e.attrs, key=lambda a: (a.res is None, a.res or 0))
        idx = {'id': 0, 'class': 0, 'style': 0}
        for i, a in enumerate(at):
            if a.ns is None and a.name in idx:
                idx[a.name] = i + 1
        o = struct.pack('<HHIII', 0x102, 16, 16 + 20 + 20 * len(at), e.line, NONE)
        o += struct.pack('<IIHHHHHH', ix(e.ns), six[e.name], 20, 20, len(at), idx['id'], idx['class'], idx['style'])
        for a in at:
            n = resix[(a.name, a.res)] if a.res else six[a.name]
            if a.typ == T_STR:
                o += struct.pack('<IIIHBBI', ix(a.ns), n, six[a.val], 8, 0, T_STR, six[a.val])
            else:
                o += struct.pack('<IIIHBBI', ix(a.ns), n, ix(a.raw), 8, 0, a.typ, a.val & 0xffffffff)
        out.append(o)
        for k in e.kids:
            emit(k)
        out.append(struct.pack('<HHIIIII', 0x103, 16, 24, e.line, NONE, ix(e.ns), six[e.name]))
    emit(root)
    for p, u in reversed(nss):
        out.append(struct.pack('<HHIIIII', 0x101, 16, 24, 1, NONE, six[p], six[u]))
    body = b''.join(out)
    return struct.pack('<HHI', 3, 8, 8 + len(body)) + body


# Nummern der Android-Attribute, die hier gebraucht werden (android.R.attr)
RES = dict(theme=0x01010000, label=0x01010001, icon=0x01010002, name=0x01010003, excludeFromRecents=0x01010017, exported=0x01010010, authorities=0x01010018,
           initOrder=0x0101001a, launchMode=0x0101001d, screenOrientation=0x0101001e, configChanges=0x0101001f, taskAffinity=0x01010012,
           versionCode=0x0101021b, versionName=0x0101021c, targetActivity=0x01010202, roundIcon=0x0101052c, resizeableActivity=0x010104f6, process=0x01010011,
           allowBackup=0x01010280, enabled=0x0101000e, scheme=0x01010027, host=0x01010028)


def a(name, val, typ=None):
    """Android-Attribut: Text, Wahrheitswert oder Zahl. Für Verweise typ=T_REF, für Schalter typ=T_HEX."""
    if typ is None:
        typ = T_BOOL if isinstance(val, bool) else T_STR if isinstance(val, str) else T_INT
    if typ == T_BOOL:
        val = NONE if val else 0
    return Attr(ANDROID, name, typ, val, RES[name], val if typ == T_STR else None)
