/* Zufallsprogramme im Stil eines Kopierschutzes: viele kleine Codestücke, wild verteilt, mit krummen Sperrbefehlen, Umwegen und verschleierten Sprüngen.
   Das richtige Ergebnis jeder Folge stammt von einem echten PC-Prozessor. Selbst ausgedacht, aus keinem Spiel.
   zufall.exe schreibe <Folgen>                          legt soll.bin an
   zufall.exe pruefe <Folgen> <Sekunden> <Zufall>        vergleicht
   zufall.exe zeige <Folge>                              Zustand nach jedem Stück */
#include <windows.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>

struct zustand { uint64_t r[16], f, platz; uint64_t x[32], mm[8]; unsigned char ctx[0xC00]; };
extern void vm_start(void *, struct zustand *), vm_ende(void);
extern unsigned char vm[];
enum { FELD = 0x15000000, ZELLE = 1024, ZELLEN = FELD / ZELLE, CTX = 0xC00 };
#define STAPEL 0x30000000ull
enum { CF = 1, PF = 4, AF = 16, ZF = 64, SF = 128, OF = 0x800, ALLE = CF | PF | AF | ZF | SF | OF };
enum { RAX, RCX, RDX, RBX, RSP, RBP, RSI, RDI };

typedef struct { unsigned char *p; uint64_t s; int cb, D, ctx; unsigned char *zelle; } G;
struct M { int b, i, s; int64_t d; int kurz32, fest; };                 /* b = -1: d ist eine Adresse, gezählt ab rip. kurz32: Adresse mit 32 Bit. fest: d ist die Adresse selbst */

static uint64_t zz(uint64_t *s) { *s ^= *s >> 12; *s ^= *s << 25; *s ^= *s >> 27; return *s * 0x2545F4914F6CDD1Dull; }
static uint32_t Z(G *g, uint32_t n) { return (uint32_t)((zz(&g->s) >> 32) % n); }
static uint32_t Z32(G *g) { return (uint32_t)(zz(&g->s) >> 32); }
static void b(G *g, int x) { *g->p++ = (unsigned char)x; }
static void w2(G *g, uint32_t x) { memcpy(g->p, &x, 2); g->p += 2; }
static void d4(G *g, uint32_t x) { memcpy(g->p, &x, 4); g->p += 4; }
static void q8(G *g, uint64_t x) { memcpy(g->p, &x, 8); g->p += 8; }
static void imm(G *g, int sz, uint32_t x) { if (sz == 1) b(g, x); else if (sz == 2) w2(g, x); else d4(g, x); }

/* Ein Befehl mit modrm. a8: 1 = reg ist ein Byteregister, 2 = rm ist eins. nach: so viele Bytes folgen noch */
static void ins(G *g, int pre, int sz, int lock, int reg, int rm, const struct M *m, int a8, int nach, int o0, int o1, int o2) {
    if (sz == 2) b(g, 0x66);
    if (m && m->kurz32) b(g, 0x67);
    if (pre) b(g, pre);
    if (lock) b(g, 0xF0);
    int base = m ? (m->b < 0 ? 0 : m->b) : rm, idx = m && m->i >= 0 ? m->i : 0;
    int rex = (sz == 8 ? 8 : 0) | (reg >> 3 & 1) << 2 | (idx >> 3) << 1 | (base >> 3);
    if (rex || ((a8 & 1) && reg >= 4 && reg < 8) || ((a8 & 2) && !m && rm >= 4 && rm < 8)) b(g, 0x40 | rex);
    b(g, o0); if (o1 >= 0) b(g, o1); if (o2 >= 0) b(g, o2);
    reg &= 7;
    if (!m) { b(g, 0xC0 | reg << 3 | (rm & 7)); return; }
    if (m->fest) { b(g, reg << 3 | 4); b(g, 0x25); d4(g, (uint32_t)m->d); return; }
    if (m->b < 0) { b(g, reg << 3 | 5); d4(g, (uint32_t)(m->d - ((int64_t)(uintptr_t)g->p + 4 + nach))); return; }
    int kurz = m->d >= -128 && m->d < 128;
    if (m->i >= 0) { b(g, (kurz ? 0x44 : 0x84) | reg << 3); b(g, m->s << 6 | (m->i & 7) << 3 | (m->b & 7)); }
    else if ((m->b & 7) == 4) { b(g, (kurz ? 0x44 : 0x84) | reg << 3); b(g, 0x24); }
    else b(g, (kurz ? 0x40 : 0x80) | reg << 3 | (m->b & 7));
    if (kurz) b(g, (int)m->d); else d4(g, (uint32_t)m->d);
}
#define I1(g, sz, reg, rm, m, nach, o) ins(g, 0, sz, 0, reg, rm, m, (sz) == 1 ? 3 : 0, nach, o, -1, -1)
#define I2(g, sz, reg, rm, m, nach, o) ins(g, 0, sz, 0, reg, rm, m, (sz) == 1 ? 3 : 0, nach, 0x0F, o, -1)

static int R(G *g) { int r; do r = Z(g, 16); while (r == RSP || r == g->cb); return r; }
static int Rn(G *g, int nicht) { int r; do r = R(g); while (r == nicht); return r; }
static int groesse(G *g) { static const int s[] = {1, 2, 4, 4, 4, 8, 8, 8, 8, 8}; return s[Z(g, 10)]; }
static void push(G *g, int r) { if (r > 7) b(g, 0x41); b(g, 0x50 | (r & 7)); }
static void pop(G *g, int r) { if (r > 7) b(g, 0x41); b(g, 0x58 | (r & 7)); }
static void lea(G *g, int r, struct M m) { ins(g, 0, 8, 0, r, 0, &m, 0, 0, 0x8D, -1, -1); }

static unsigned char *ort(uint32_t i) {                                 /* hier beginnt das Stück mit dieser Nummer */
    uint64_t h = i * 0x9E3779B97F4A7C15ull; h ^= h >> 29;
    return vm + (uint64_t)((i * 1000003ull + 12345) % ZELLEN) * ZELLE + (h & 255);
}

/* Ein Platz im Zustand, mal geradeheraus, mal auf Umwegen */
static struct M platz(G *g, int nicht) {
    struct M m = {g->cb, -1, 0, Z(g, CTX - 16 - 0x3C0)}; int t, k = Z(g, 20); int32_t c; m.kurz32 = Z(g, 24) == 0;
    if (k == 7) { m = (struct M){-1, -1, 0, g->ctx + m.d, 0, 1}; return m; }   /* feste Adresse */
    if (k < 8) return m;
    m.kurz32 = 0;
    t = Rn(g, nicht);
    if (k < 14) {                                                       /* lea t,[cb+x]; add t,c; [t-c] */
        lea(g, t, m); c = (int32_t)Z32(g); if (c == INT32_MIN) c = 1;
        int sub = Z(g, 2); I1(g, 8, sub ? 5 : 0, t, 0, 4, 0x81); d4(g, c); g->D = ALLE;
        return (struct M){t, -1, 0, sub ? c : -(int64_t)c};
    }
    if (k < 17) {                                                       /* ohne Fahnen: lea t,[cb+x]; lea t,[t+c] */
        lea(g, t, m); c = (int32_t)Z32(g); if (c == INT32_MIN) c = 1;
        lea(g, t, (struct M){t, -1, 0, c}); return (struct M){t, -1, 0, -(int64_t)c};
    }
    if (t == RSP) return m;
    I1(g, 4, 4, t, 0, 4, 0x81); d4(g, 0x78); g->D = ALLE & ~AF;          /* and t,78h; [cb+t*s+x] */
    m.i = t; m.s = Z(g, 4); return m;
}
static int brauche(int cc) { static const int n[] = {OF, CF, ZF, CF | ZF, SF, PF, SF | OF, ZF | SF | OF}; return n[cc >> 1]; }
static int bedingung(G *g) {
    for (int k = 0; k < 20; k++) { int cc = Z(g, 16); if (!(brauche(cc) & ~g->D)) return cc; }
    int r = R(g); I1(g, 8, r, r, 0, 0, 0x85); g->D = ALLE & ~AF; return 4 + Z(g, 2);
}
static void mitcf(G *g) { if (!(g->D & CF)) { b(g, Z(g, 2) ? 0xF8 : 0xF9); g->D |= CF; } }

static int frei(G *g, int menge) { return !(menge >> g->cb & 1); }        /* liegt die Basis in keinem dieser Register? */
/* Seltenere Befehle */
static void befehl2(G *g) {
    int sz = groesse(g), r = R(g), r2 = R(g), v = sz == 1 ? 0 : 1, k = Z(g, 32), op, x; struct M m, s0 = {RSP, -1, 0, 0};
    if (k > 29) {                                                       /* die alten 64-Bit-Register */
        op = Z(g, 5); x = Z(g, 8); int y = Z(g, 8); static const int o[] = {0xEF, 0xD4, 0xEB, 0xFD};
        if (op < 2) ins(g, 0, 8, 0, x, r, 0, 0, 0, 0x0F, op ? 0x6E : 0x7E, -1); else if (op < 4) { m = platz(g, -1); ins(g, 0, 4, 0, x, 0, &m, 0, 0, 0x0F, op == 2 ? 0x6F : 0x7F, -1); } else ins(g, 0, 4, 0, x, y, 0, 0, 0, 0x0F, o[Z(g, 4)], -1);
        return;
    }
    if (k < 4) {                                                        /* ah, ch, dh, bh */
        int a = Z(g, 4), c = Z(g, 4); if (!frei(g, 1 << a) || !frei(g, 1 << c)) return; a |= Z(g, 2) << 2; c |= 4; op = Z(g, 10);
        if (op < 8) { if (op == 2 || op == 3) mitcf(g); b(g, op * 8 + (Z(g, 2) ? 2 : 0)); b(g, 0xC0 | c << 3 | a); g->D = ALLE; }
        else if (op == 8) { b(g, Z(g, 2) ? 0x86 : 0x88); b(g, 0xC0 | c << 3 | a); } else { b(g, 0x0F); b(g, Z(g, 2) ? 0xB6 : 0xBE); b(g, 0xC0 | (a & 3) << 3 | c); }
    } else if (k == 4) {                                                /* 16 Bit über den Stapel */
        b(g, 0x66); push(g, r); b(g, 0x66); pop(g, r2);
        b(g, 0x66); b(g, 0x9C); b(g, 0x66); pop(g, r); I1(g, 8, 4, r, 0, 4, 0x81); d4(g, 0xFFFF0000u | g->D); g->D = ALLE & ~AF; s0.d = -2; I1(g, 2, r, 0, &s0, 0, 0x89);
    } else if (k < 7) {                                                 /* mul, imul, div mit einem Operanden */
        if (!frei(g, 1 << RAX | 1 << RDX)) return;
        int mem = Z(g, 3) == 0, d = Z(g, 3) == 0; do x = R(g); while (x == RAX || x == RDX);
        if (d) { if (sz == 1) { b(g, 0x0F); b(g, 0xB6); b(g, 0xC0); I1(g, 1, 1, x, 0, 1, 0x80); b(g, 1); I1(g, 1, 6, x, 0, 0, 0xF6); } else { b(g, 0x31); b(g, 0xD2); if (sz == 2) sz = 4; I1(g, sz, 1, x, 0, 1, 0x83); b(g, 1); I1(g, sz, 6, x, 0, 0, 0xF7); } g->D = 0; }
        else { if (mem) m = platz(g, -1); I1(g, sz, 4 + Z(g, 2), x, mem ? &m : 0, 0, 0xF6 + v); g->D = CF | OF; }
    } else if (k < 9) {                                                 /* Bits weit weg vom Anfang */
        sz = sz < 2 ? 8 : sz; m = platz(g, -1); do x = R(g); while (x == m.b || x == m.i); I1(g, 4, 4, x, 0, 4, 0x81); d4(g, 0x3FF); op = Z(g, 4);
        ins(g, 0, sz, op && Z(g, 2), x, 0, &m, 0, 0, 0x0F, 0xA3 + op * 8, -1); g->D = CF | ZF;
    } else if (k < 12) {                                                /* alles um cl */
        op = 2 + Z(g, 6); if (op == 6) op = 4; if (op < 4) mitcf(g); int mem = Z(g, 4) == 0; if (mem) { m = platz(g, -1); if (op < 4) mitcf(g); }
        I1(g, sz, op, r, mem ? &m : 0, 0, 0xD2 + v); if (op < 4) g->D = (g->D | CF) & ~OF; else { g->D &= CF | PF | ZF | SF; if (sz < 4 && op < 6) g->D &= ~CF; }
        if (Z(g, 4) == 0) { sz = sz < 4 ? 8 : sz; I2(g, sz, r2, r, 0, 0, Z(g, 2) ? 0xA5 : 0xAD); g->D &= CF | PF | ZF | SF; }
    } else if (k < 14) {                                                /* Zeichenketten */
        if (!frei(g, 1 << RSI | 1 << RDI | 1 << RCX | 1 << RAX)) return;
        lea(g, RSI, (struct M){g->cb, -1, 0, Z(g, CTX - 800)}); lea(g, RDI, (struct M){g->cb, -1, 0, Z(g, CTX - 800)}); I1(g, 4, 0, RCX, 0, 4, 0xC7); int q = Z(g, 2) * 7 + 1, n = Z(g, q == 8 ? 12 : 90); d4(g, n);
        op = Z(g, 6); static const int o[] = {0xA4, 0xAA, 0xA4, 0xA6, 0xAE, 0xAC}; if (n == 0 && (op == 3 || op == 4)) op = 0;
        b(g, op == 3 || op == 4 ? (Z(g, 2) ? 0xF3 : 0xF2) : 0xF3); if (q == 8) b(g, 0x48); b(g, o[op] + (q == 8)); if (op == 3 || op == 4) g->D = ALLE;
    } else if (k == 14) { if (g->cb == RBX) b(g, 0xD7); else if (g->cb != RBP) { push(g, RBP); b(g, 0x48); b(g, 0x89); b(g, 0xE5); push(g, r); push(g, r2); b(g, 0xC9); }
    } else if (k < 17) {                                                /* Bits zählen, Bytes drehen */
        op = Z(g, 5); sz = sz < 4 ? 4 : sz; int mem = Z(g, 2) || op > 2; if (mem) m = platz(g, -1);
        if (op < 3) { static const int o[] = {0xB8, 0xBD, 0xBC}; if (op) { I1(g, 8, 1, r2, 0, 1, 0x83); b(g, 1); } if (mem) m = platz(g, -1); ins(g, 0xF3, sz, 0, r, r2, mem ? &m : 0, 0, 0, 0x0F, o[op], -1); g->D = op ? CF | ZF : ALLE; }
        else ins(g, 0, sz, 0, r, 0, &m, 0, 0, 0x0F, 0x38, 0xF0 + (op - 3));
    } else if (k < 19) {                                                /* doppelt breites Vergleichen */
        if (!frei(g, 1 << RAX | 1 << RDX | 1 << RBX | 1 << RCX)) return; do x = R(g); while (x <= RBX);
        m = (struct M){g->cb, -1, 0, Z(g, CTX - 32)}; lea(g, x, m); int q = Z(g, 2); if (q) { I1(g, 8, 4, x, 0, 1, 0x83); b(g, 0xF0); g->D = ALLE & ~AF; }
        m = (struct M){x, -1, 0, 0}; if (Z(g, 2)) { I1(g, q ? 8 : 4, RAX, 0, &m, 0, 0x8B); m.d = q ? 8 : 4; I1(g, q ? 8 : 4, RDX, 0, &m, 0, 0x8B); m.d = 0; }
        ins(g, 0, q ? 8 : 4, 1, 1, 0, &m, 0, 0, 0x0F, 0xC7, -1); g->D |= ZF; g->D &= ~0;
    } else if (k < 22) {                                                /* Stapel und Speicher gemischt */
        op = Z(g, 6); m = platz(g, -1); if (m.b == RSP) return;
        if (op == 0) { I1(g, 4, 6, 0, &m, 0, 0xFF); pop(g, r); } else if (op == 1) { push(g, r); I1(g, 4, 0, 0, &m, 0, 0x8F); }
        else if (op == 2) { push(g, r); push(g, r2); I1(g, 4, 0, 0, &s0, 0, 0x8F); pop(g, r); } else if (op == 3) { b(g, 0x54); b(g, 0x5C); }
        else if (op == 4) { push(g, r); I1(g, 4, 6, 0, &s0, 0, 0xFF); pop(g, r2); pop(g, Rn(g, r2)); }
        else { int n = 1 + Z(g, 6); s0.d = -8 * n; lea(g, RSP, s0); s0.d = 8 * Z(g, n); I1(g, 8, r, 0, &s0, 0, 0x33); g->D = ALLE & ~AF; s0.d = 8 * n; lea(g, RSP, s0); }   /* liest, was noch unter dem Stapel liegt */
    } else if (k == 22) { if (r != RAX && g->cb != RAX) { if (sz == 1) sz = 8; if (sz == 2) b(g, 0x66); b(g, 0x40 | (sz == 8) << 3 | r >> 3); b(g, 0x90 | (r & 7)); }      /* xchg rax kurz */
    } else if (k == 23) { if (g->cb != RAX) { int w = Z(g, 2); if (sz == 2) b(g, 0x66); if (sz == 8) b(g, 0x48); b(g, 0xA0 + w * 2 + v); q8(g, g->ctx + Z(g, CTX - 16)); }        /* rax und 64-Bit-Adresse */
    } else if (k < 27) {                                                /* Daten gleich neben dem Code */
        m = (struct M){-1, -1, 0, (int64_t)(uintptr_t)g->zelle + 1000 + Z(g, 8)}; I1(g, 8, r, 0, &m, 0, 0x89); x = Z(g, 4);
        if (x == 0) I1(g, sz, r2, 0, &m, 0, 0x86 + v); else if (x == 1) { ins(g, 0, 8, 1, r2, 0, &m, 0, 0, 0x0F, 0xC1, -1); g->D = ALLE; } else if (x == 2) { I1(g, 8, 6, 0, &m, 4, 0x81); d4(g, Z32(g)); g->D = ALLE & ~AF; }
        I1(g, 8, R(g), 0, &m, 0, 0x8B);
    } else {                                                            /* Gleitkomma und Vergleiche */
        int a = Z(g, 16), c = Z(g, 16); op = Z(g, 6); static const int o[] = {0x58, 0x59, 0x5C};
        ins(g, 0xF2, 8, 0, a, r, 0, 0, 0, 0x0F, 0x2A, -1); ins(g, 0xF2, 8, 0, c, r2, 0, 0, 0, 0x0F, 0x2A, -1);
        if (op < 3) ins(g, 0xF2, 4, 0, a, c, 0, 0, 0, 0x0F, o[op], -1); else if (op == 3) { ins(g, 0x66, 4, 0, a, c, 0, 0, 0, 0x0F, 0x2F, -1); g->D = ALLE; }
        else if (op == 4) ins(g, 0xF2, 8, 0, r, a, 0, 0, 0, 0x0F, 0x2C, -1); else ins(g, 0x66, 4, 0, r, a, 0, 0, 0, 0x0F, 0xD7, -1);
    }
}
static void befehl1(G *g) {
    int sz = groesse(g), r = R(g), r2 = R(g), v = sz == 1 ? 0 : 1, k = Z(g, 100), op; struct M m;
    if (k < 16) {                                                       /* Tauschen, der häufigste Befehl */
        int art = Z(g, 4); m = platz(g, -1);
        if (art < 2) I1(g, sz, r, 0, &m, 0, 0x86 + v);
        else if (art == 2 && m.b != r && m.i != r) {                    /* Wert über ein geliehenes Register ablegen */
            I1(g, sz, r, 0, &m, 0, 0x86 + v); I1(g, sz == 1 ? 1 : 8, r2, r, 0, 0, 0x88 + v); I1(g, sz, r, 0, &m, 0, 0x86 + v);
        } else { I1(g, sz, r, 0, &m, 0, 0x86 + v); I1(g, sz, r2, r, 0, 0, 0x86 + v); }
    } else if (k < 26) {                                                /* Rechnen mit Registern */
        op = Z(g, 8); if (op == 2 || op == 3) mitcf(g);
        if (Z(g, 2)) I1(g, sz, r, r2, 0, 0, op * 8 + (Z(g, 2) ? 2 : 0) + v);
        else { int kurz = sz > 1 && Z(g, 2); I1(g, sz, op, r, 0, 0, sz == 1 ? 0x80 : kurz ? 0x83 : 0x81); if (kurz) b(g, Z32(g)); else imm(g, sz, Z32(g)); }
        g->D = ALLE;
    } else if (k < 38) {                                                /* Rechnen mit Speicher */
        op = Z(g, 8); m = platz(g, -1); if (op == 2 || op == 3) mitcf(g); int wie = Z(g, 5);
        if (wie == 0) I1(g, sz, r, 0, &m, 0, op * 8 + 2 + v);
        else if (wie < 3 || op == 7) I1(g, sz, r, 0, &m, 0, op * 8 + v);
        else if (wie == 3) ins(g, 0, sz, 1, r, 0, &m, sz == 1 ? 3 : 0, 0, op * 8 + v, -1, -1);
        else { ins(g, 0, sz, Z(g, 2), op, 0, &m, 0, sz == 8 ? 4 : sz, sz == 1 ? 0x80 : 0x81, -1, -1); imm(g, sz, Z32(g)); }
        g->D = ALLE;
    } else if (k < 50) {                                                /* Bewegen */
        int wie = Z(g, 7);
        if (wie == 0) I1(g, sz, r, r2, 0, 0, 0x88 + v);
        else if (wie < 3) { m = platz(g, -1); I1(g, sz, r, 0, &m, 0, 0x8A + v); }
        else if (wie < 5) { m = platz(g, -1); I1(g, sz, r, 0, &m, 0, 0x88 + v); }
        else if (wie == 5) { if (Z(g, 2)) { b(g, 0x48 | r >> 3); b(g, 0xB8 | (r & 7)); q8(g, zz(&g->s)); } else { I1(g, 8, 0, r, 0, 4, 0xC7); d4(g, Z32(g)); } }
        else { m = platz(g, -1); I1(g, sz, 0, 0, &m, sz == 8 ? 4 : sz, 0xC6 + v); imm(g, sz, Z32(g)); }
    } else if (k < 53) {                                                /* xadd, cmpxchg */
        m = platz(g, -1);
        if (Z(g, 2)) { ins(g, 0, sz, Z(g, 3) > 0, r, 0, &m, sz == 1 ? 3 : 0, 0, 0x0F, 0xC0 + v, -1); g->D = ALLE; }
        else {
            if (g->cb != RAX && Z(g, 2)) I1(g, sz, RAX, 0, &m, 0, 0x8A + v);      /* öfter mal mit Erfolg */
            if (g->cb != RAX && m.b != RAX && m.i != RAX) { ins(g, 0, sz, Z(g, 3) > 0, r, 0, &m, sz == 1 ? 3 : 0, 0, 0x0F, 0xB0 + v, -1); g->D = ALLE; }
        }
    } else if (k < 62) {                                                /* Schieben und Drehen */
        op = Z(g, 8); if (op == 6) op = 4; int bits = sz * 8, n = 1 + Z(g, sz == 8 ? 63 : bits - 1 > 31 ? 31 : bits - 1), eins = Z(g, 3) == 0; if (eins) n = 1;
        if (op == 2 || op == 3) { mitcf(g); if (sz < 4) n = 1 + Z(g, bits - 1); }
        int mem = Z(g, 4) == 0; if (mem) { m = platz(g, -1); if (op == 2 || op == 3) mitcf(g); }
        I1(g, sz, op, r, mem ? &m : 0, eins ? 0 : 1, (eins ? 0xD0 : 0xC0) + v); if (!eins) b(g, n);
        if (op < 2) g->D = n == 1 ? g->D | CF | OF : (g->D | CF) & ~OF;
        else if (op < 4) g->D = n == 1 ? g->D | CF | OF : (g->D | CF) & ~OF;
        else g->D = n == 1 ? ALLE & ~AF : ALLE & ~AF & ~OF;
    } else if (k < 64) {                                                /* Drehen um cl */
        op = Z(g, 2); I1(g, sz, op, r, 0, 0, 0xD2 + v); g->D &= ~(CF | OF);
    } else if (k < 66) {                                                /* shld, shrd */
        sz = sz < 4 ? 4 : sz; int n = 1 + Z(g, sz * 8 - 1); I2(g, sz, r2, r, 0, 1, Z(g, 2) ? 0xA4 : 0xAC); b(g, n); g->D = n == 1 ? ALLE & ~AF : ALLE & ~AF & ~OF;
    } else if (k < 72) {                                                /* not neg inc dec */
        op = Z(g, 4); int mem = Z(g, 3) == 0, l = 0; if (mem) { m = platz(g, -1); l = Z(g, 2); }
        if (op < 2) ins(g, 0, sz, l, 2 + op, r, mem ? &m : 0, 2, 0, 0xF6 + v, -1, -1); else ins(g, 0, sz, l, op - 2, r, mem ? &m : 0, 2, 0, 0xFE + v, -1, -1);
        if (op == 1) g->D = ALLE; else if (op > 1) g->D |= ALLE & ~CF;
    } else if (k < 75) {                                                /* einzelne Bits */
        sz = sz < 2 ? 4 : sz; op = 4 + Z(g, 4); int mem = Z(g, 3) == 0;
        if (mem) { m = platz(g, -1); ins(g, 0, sz, op > 4 && Z(g, 2), op, 0, &m, 0, 1, 0x0F, 0xBA, -1); b(g, Z(g, sz * 8)); }
        else if (Z(g, 2)) { I2(g, sz, op, r, 0, 1, 0xBA); b(g, Z(g, sz * 8)); }
        else I2(g, sz, r2, r, 0, 0, 0x83 + op * 8);
        g->D = (g->D | CF) & (CF | ZF);
    } else if (k < 79) {                                                /* movzx, movsx, movsxd */
        int s = sz < 4 ? 4 : sz, mem = Z(g, 2), wie = Z(g, 5); if (mem) m = platz(g, -1);
        if (wie == 4) ins(g, 0, 8, 0, r, r2, mem ? &m : 0, 0, 0, 0x63, -1, -1);
        else { static const int o[] = {0xB6, 0xB7, 0xBE, 0xBF}; ins(g, 0, s, 0, r, r2, mem ? &m : 0, wie & 1 ? 0 : 2, 0, 0x0F, o[wie], -1); }
    } else if (k < 83) {                                                /* setcc, cmov */
        int mem = Z(g, 3) == 0; if (mem) m = platz(g, -1); int cc = bedingung(g);
        if (Z(g, 2)) ins(g, 0, 1, 0, 0, r, mem ? &m : 0, 2, 0, 0x0F, 0x90 + cc, -1); else I2(g, sz < 2 ? 8 : sz, r, r2, mem ? &m : 0, 0, 0x40 + cc);
    } else if (k < 84) { b(g, 0x48 | r >> 3); b(g, 0x0F); b(g, 0xC8 | (r & 7));      /* bswap */
    } else if (k < 86) {                                                /* imul, mul */
        sz = sz < 2 ? 4 : sz;
        if (Z(g, 2)) I2(g, sz, r, r2, 0, 0, 0xAF); else { I1(g, sz, r, r2, 0, sz == 2 ? 2 : 4, 0x69); imm(g, sz, Z32(g)); }
        g->D = CF | OF;
    } else if (k < 88) {                                                /* lea mit allem */
        m = (struct M){R(g), Rn(g, -1), Z(g, 4), (int32_t)Z32(g)}; ins(g, 0, sz < 4 ? 8 : sz, 0, r, 0, &m, 0, 0, 0x8D, -1, -1);
    } else if (k < 91) {                                                /* Fahnen retten, rechnen, zurückholen */
        struct M u = {RSP, -1, 0, -8}; b(g, 0x9C); pop(g, r); I1(g, 8, 4, r, 0, 4, 0x81); d4(g, g->D); g->D = ALLE & ~AF; I1(g, 8, r, 0, &u, 0, 0x89);
        if (Z(g, 2)) { I1(g, 8, 4, r2, 0, 4, 0x81); d4(g, ALLE); push(g, r2); b(g, 0x9D); g->D = ALLE; }
    } else if (k < 92) {                                                /* lahf, sahf */
        if (g->cb != RAX) { if (Z(g, 2)) { b(g, 0x9F); I1(g, 4, 4, RAX, 0, 4, 0x81); d4(g, 0xFFFF0000u | (g->D & 0xD5) << 8 | 0xFF); g->D = ALLE & ~AF; } else { b(g, 0x9E); g->D |= CF | PF | AF | ZF | SF; } }
    } else if (k < 93) { int w = Z(g, 3); if (w == 2) mitcf(g); b(g, w == 0 ? 0xF8 : w == 1 ? 0xF9 : 0xF5); g->D |= CF;
    } else if (k < 94) {                                                /* cwde, cdqe, cqo */
        if (g->cb != RAX && g->cb != RDX) { int w = Z(g, 3); b(g, sz == 2 ? 0x66 : sz == 8 ? 0x48 : 0x90); b(g, w ? 0x98 : 0x99); }
    } else if (k < 96) {                                                /* über den Stapel */
        int w = Z(g, 4);
        if (w == 0) { push(g, r); pop(g, r2); }
        else if (w == 1) { push(g, r); m = (struct M){RSP, -1, 0, 0}; I1(g, 8, r2, 0, &m, 0, 0x87); pop(g, Rn(g, r2)); }
        else if (w == 2) { b(g, 0x68); d4(g, Z32(g)); pop(g, r); }
        else { push(g, r); m = (struct M){RSP, -1, 0, 0}; I1(g, 8, 6, 0, &m, 4, 0x81); d4(g, Z32(g)); g->D = ALLE & ~AF; I1(g, 8, r2, 0, &m, 0, 0x8B); lea(g, RSP, (struct M){RSP, -1, 0, 8}); }
    } else if (k < 97) {                                                /* bsf, bsr */
        sz = sz < 4 ? 4 : sz; I1(g, 8, 1, r2, 0, 1, 0x83); b(g, 1); I2(g, sz, r, r2, 0, 0, Z(g, 2) ? 0xBC : 0xBD); g->D = ZF;
    } else if (k < 99) {                                                /* große Register */
        int x = Z(g, 16), y = Z(g, 16), w = Z(g, 6);
        if (w == 0) ins(g, 0x66, 8, 0, x, r, 0, 0, 0, 0x0F, 0x6E, -1); else if (w == 1) ins(g, 0x66, 8, 0, x, r, 0, 0, 0, 0x0F, 0x7E, -1);
        else if (w == 2) { m = platz(g, -1); ins(g, 0xF3, 4, 0, x, 0, &m, 0, 0, 0x0F, 0x6F, -1); } else if (w == 3) { m = platz(g, -1); ins(g, 0xF3, 4, 0, x, 0, &m, 0, 0, 0x0F, 0x7F, -1); }
        else if (w == 4) { static const int o[] = {0xEF, 0xD4, 0xDB, 0xEB, 0xFE, 0x6C}; ins(g, 0x66, 4, 0, x, y, 0, 0, 0, 0x0F, o[Z(g, 6)], -1); }
        else { ins(g, 0x66, 4, 0, x, y, 0, 0, 1, 0x0F, 0x70, -1); b(g, Z32(g)); }
    } else {                                                            /* Division, immer erlaubt */
        if (g->cb != RAX && g->cb != RDX) { int t; do t = R(g); while (t == RAX || t == RDX); b(g, 0x31); b(g, 0xD2); I1(g, 4, 1, t, 0, 1, 0x83); b(g, 1); I1(g, 4, 6, t, 0, 0, 0xF7); g->D = 0; }
    }
}
static void befehl(G *g) {
    int nur = Z(g, 16) == 0, D0 = 0; unsigned char *ab = 0;
    if (nur) { int cc = bedingung(g); b(g, 0x70 + cc); ab = g->p; b(g, 0); D0 = g->D; }                     /* mal ausgeführt, mal nicht */
    if (Z(g, 100) < 30) befehl2(g); else befehl1(g);
    if (nur) { if (g->p - ab - 1 > 127) { fprintf(stderr, "Sprung zu weit\n"); exit(9); } *ab = (unsigned char)(g->p - ab - 1); g->D &= D0; }
}
/* Sprung über Müll, der immer stattfindet */
static void muell(G *g) {
    if (Z(g, 2)) { I1(g, 8, RSP, RSP, 0, 0, 0x85); g->D = ALLE & ~AF; b(g, 0x75); } else b(g, 0xEB);
    int n = 1 + Z(g, 12); b(g, n); if (Z(g, 2) && n) { b(g, 0xC3); n--; } while (n-- > 0) b(g, Z32(g));
}
static void sprung(G *g, unsigned char *ziel, int *ablegen) {
    int art = Z(g, 15), r = R(g); struct M T = {-1, -1, 0, (int64_t)(uintptr_t)ziel}, s = {RSP, -1, 0, 0}; *ablegen = 0;
    if (art < 4) { push(g, r); lea(g, r, T); I1(g, 8, r, 0, &s, 0, 0x87); b(g, 0xC3); }
    else if (art == 4) { int32_t c = (int32_t)(Z32(g) >> 2); push(g, r); push(g, r); T.d -= c; lea(g, r, T); lea(g, r, (struct M){r, -1, 0, c}); s.d = 8; I1(g, 8, r, 0, &s, 0, 0x89); pop(g, r); b(g, 0xC3); }
    else if (art < 7) { int cc = bedingung(g); b(g, 0x0F); b(g, 0x80 + cc); d4(g, (uint32_t)(ziel - (g->p + 4))); if (Z(g, 2)) b(g, 0xE9), d4(g, (uint32_t)(ziel - (g->p + 4))); else { push(g, r); lea(g, r, T); I1(g, 8, r, 0, &s, 0, 0x87); b(g, 0xC3); } }
    else if (art == 7) { b(g, 0xE8); d4(g, (uint32_t)(ziel - (g->p + 4))); *ablegen = 1; }
    else if (art == 8) { push(g, r); b(g, 0x48 | r >> 3); b(g, 0xB8 | (r & 7)); q8(g, (uint64_t)(uintptr_t)ziel); I1(g, 8, r, 0, &s, 0, 0x87); b(g, 0xC3); }
    else if (art == 12) { push(g, r); push(g, r); push(g, r); lea(g, r, T); I1(g, 8, r, 0, &s, 0, 0x87); b(g, 0xC2); w2(g, 16); }
    else if (art == 13) { struct M c = {g->cb, -1, 0, Z(g, CTX - 16)}; push(g, r); lea(g, r, T); I1(g, 8, r, 0, &c, 0, 0x89); pop(g, r); I1(g, 4, 4, 0, &c, 0, 0xFF); }
    else if (art == 14) { struct M c = {g->cb, -1, 0, Z(g, CTX - 16)}; push(g, r); lea(g, r, T); I1(g, 8, r, 0, &c, 0, 0x87); pop(g, r); I1(g, 4, 2, 0, &c, 0, 0xFF); *ablegen = 1; }
    else if (art == 9) { lea(g, r, T); if (r > 7) b(g, 0x41); b(g, 0xFF); b(g, 0xE0 | (r & 7)); }
    else { b(g, 0xE9); d4(g, (uint32_t)(ziel - (g->p + 4))); }
    for (int i = 0; i < 12; i++) g->p[i] = (unsigned char)Z32(g);
}

static int stuecke(uint32_t f) { uint64_t s = (f + 1) * 0x9E3779B97F4A7C15ull; zz(&s); return 8 + (int)((zz(&s) >> 32) % 16); }
enum { BLAETTER = 12 };                                                 /* so viel Platz bleibt je Folge für Aufrufe */
static int schief(uint32_t f) { return f % 5 == 0 ? 0 : (int)((f * 0x9E3779B97F4A7C15ull) >> 60); }
/* Baut die Folge f ab Stück i, höchstens n Stücke. Liefert die am Ende gültigen Fahnen */
static int baue(uint32_t f, uint32_t i, int n, int cb) {
    G g = {.s = (f + 77) * 0xD1342543DE82EF95ull | 1, .cb = cb, .D = ALLE, .ctx = (int)(STAPEL + 0x30000) + schief(f)}; int ab = 0, alle = stuecke(f); uint32_t naechst = i + alle;
    for (int k = 0; k < 4; k++) zz(&g.s);
    for (int k = 0; k < n; k++) {
        g.p = ort(i + k); unsigned char *anfang = g.p; g.zelle = vm + (g.p - vm) / ZELLE * ZELLE;
        if (ab) lea(&g, RSP, (struct M){RSP, -1, 0, 8});
        int m = 5 + Z(&g, 22);
        for (int j = 0; j < m && g.p - anfang < 520; j++) { befehl(&g); if (Z(&g, 24) == 0) muell(&g); }
        if (Z(&g, 5) == 0 && naechst < i + alle + BLAETTER) {                                            /* ein richtiger Aufruf mit Rückkehr */
            unsigned char *blatt = ort(naechst++); b(&g, 0xE8); d4(&g, (uint32_t)(blatt - (g.p + 4))); unsigned char *zurueck = g.p;
            g.p = blatt; g.zelle = vm + (blatt - vm) / ZELLE * ZELLE; for (int j = 0, a = 2 + Z(&g, 6); j < a; j++) befehl(&g); b(&g, 0xC3); g.p = zurueck; g.zelle = vm + (zurueck - vm) / ZELLE * ZELLE; befehl(&g);
        }
        if (Z(&g, 6) == 0) { int neu = R(&g); I1(&g, 8, g.cb, neu, 0, 0, 0x89); g.cb = neu; }
        if (k == n - 1) { b(&g, 0xE9); d4(&g, (uint32_t)((unsigned char *)vm_ende - (g.p + 4))); if (k != alle - 1) return g.D; }
        else sprung(&g, ort(i + k + 1), &ab);
        if (g.p - anfang > 740) { fprintf(stderr, "zu lang\n"); exit(9); }
    }
    return g.D;
}
static uint32_t *beginn; static uint16_t *fahnen;
static int cbvon(uint32_t f) { static const int c[] = {8, 3, 7, 9, 12, 15, 8, 8}; return c[(f * 2654435761u) >> 29]; }

static void fuelle(struct zustand *z, uint32_t f) {
    uint64_t s = (f + 5) * 0xA24BAED4963EE407ull | 1; for (int k = 0; k < 4; k++) zz(&s);
    memset(z, 0, sizeof *z);
    for (int k = 0; k < 16; k++) z->r[k] = zz(&s);
    for (int k = 0; k < 32; k++) z->x[k] = zz(&s);
    for (int k = 0; k < 8; k++) z->mm[k] = zz(&s);
    z->f = (zz(&s) & ALLE) | 0x202;
    z->r[cbvon(f)] = STAPEL + 0x30000 + schief(f); z->r[RSP] = STAPEL + 0x20000 - (f % 4 == 1 ? (zz(&s) >> 61) : 0);
    memset((void *)(STAPEL + 0x20000 - 2048), 0xA5, 2048);
    uint64_t *c = (uint64_t *)(STAPEL + 0x30000); for (int k = 0; k < (CTX + 64) / 8; k++) c[k] = zz(&s);
}
static void laufen(struct zustand *z, uint32_t f, void *ein, int fa) {
    fuelle(z, f); vm_start(ein, z); z->f &= fa; memcpy(z->ctx, (void *)(STAPEL + 0x30000), sizeof z->ctx);
}
static uint64_t summe(const struct zustand *z) { const uint64_t *p = (const void *)z; uint64_t h = 0xcbf29ce484222325ull; for (size_t i = 0; i < sizeof *z / 8; i++) { h ^= p[i]; h *= 0x9E3779B97F4A7C15ull; h ^= h >> 32; } return h; }

static FILE *aus;
#define SAG(...) (fprintf(aus, __VA_ARGS__), fflush(aus))
static double jetzt(void) { LARGE_INTEGER t, f; QueryPerformanceCounter(&t); QueryPerformanceFrequency(&f); return (double)t.QuadPart / f.QuadPart; }
static void unterschied(const struct zustand *a, const struct zustand *b_) {
    static const char *n[] = {"rax", "rcx", "rdx", "rbx", "rsp", "rbp", "rsi", "rdi", "r8", "r9", "r10", "r11", "r12", "r13", "r14", "r15", "fahnen", "platz"}; int k = 0;
    const uint64_t *u = (const uint64_t *)a, *v = (const uint64_t *)b_; for (int i = 0; i < 18; i++) if (u[i] != v[i] && k++ < 24) SAG("    %s %llx statt %llx\n", n[i], (unsigned long long)u[i], (unsigned long long)v[i]);
    for (int i = 0; i < 32; i++) if (a->x[i] != b_->x[i] && k++ < 24) SAG("    xmm%d.%d %llx statt %llx\n", i / 2, i & 1, (unsigned long long)a->x[i], (unsigned long long)b_->x[i]);
    for (int i = 0; i < 8; i++) if (a->mm[i] != b_->mm[i] && k++ < 24) SAG("    mm%d %llx statt %llx\n", i, (unsigned long long)a->mm[i], (unsigned long long)b_->mm[i]);
    for (int i = 0; i < CTX; i++) if (a->ctx[i] != b_->ctx[i]) { int e = i; while (e < CTX && e < i + 16 && a->ctx[e] != b_->ctx[e]) e++; if (k++ < 24) { SAG("    Platz %x:", i); for (int q = i; q < e; q++) SAG(" %02x", a->ctx[q]); SAG(" statt"); for (int q = i; q < e; q++) SAG(" %02x", b_->ctx[q]); SAG("\n"); } i = e; }
}
/* Ein anderer Thread hält das Programm dauernd an, sieht hinein und lässt es weiterlaufen. Davon darf es nichts merken */
static volatile LONG angehalten, genug; static int stoerart;
static DWORD WINAPI stoeren(void *p) {
    static _Alignas(16) CONTEXT c; uint64_t s = 12345;
    while (!genug) {
        SuspendThread(p); c.ContextFlags = CONTEXT_FULL; if (GetThreadContext(p, &c) && stoerart == 2) SetThreadContext(p, &c);
        ResumeThread(p); angehalten++; for (volatile int i = (int)(zz(&s) >> 50); i > 0; i--) { } if (!(angehalten & 15)) Sleep(1);
    }
    return 0;
}
/* Der Thread hat selbst etwas bestellt, und es kommt an, während er rechnet: Wine unterbricht ihn dafür mit einem Signal */
static HANDLE rohr, gegenstelle; static OVERLAPPED bestellt; static char eingang[64];
static DWORD WINAPI liefern(void *p) {
    uint64_t s = 54321; DWORD w;
    while (!genug) { if (!WriteFile(gegenstelle, "abc", 1 + (DWORD)(zz(&s) >> 62) % 3, &w, 0)) Sleep(1); for (volatile int i = (int)(zz(&s) >> 48); i > 0; i--) { } if (!(zz(&s) >> 60)) Sleep(1); }
    return 0;
}
static void bestellen(void) {
    DWORD n;
    if (!rohr) {
        char name[64]; snprintf(name, sizeof name, "\\\\.\\pipe\\zufall%lu", GetCurrentProcessId());
        rohr = CreateNamedPipeA(name, PIPE_ACCESS_DUPLEX | FILE_FLAG_OVERLAPPED, PIPE_TYPE_BYTE, 1, 4096, 4096, 0, 0); gegenstelle = CreateFileA(name, GENERIC_READ | GENERIC_WRITE, 0, 0, OPEN_EXISTING, 0, 0);
        if (rohr == INVALID_HANDLE_VALUE || gegenstelle == INVALID_HANDLE_VALUE) { SAG("kein Rohr: %lu\n", GetLastError()); exit(1); }
        CreateThread(0, 0, liefern, 0, 0, 0);
    } else if (!HasOverlappedIoCompleted(&bestellt)) return;
    else angehalten++;
    memset(&bestellt, 0, sizeof bestellt); ReadFile(rohr, eingang, sizeof eingang, &n, &bestellt);
}
int main(int argc, char **argv) {
    char pfad[MAX_PATH]; GetModuleFileNameA(0, pfad, MAX_PATH); char *ende = strrchr(pfad, '\\') + 1;
    strcpy(ende, argc > 5 ? argv[5] : "zufall.txt"); aus = fopen(pfad, "a"); strcpy(ende, "soll.bin");
    if (argc < 3 || !VirtualAlloc((void *)STAPEL, 0x40000, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE)) { SAG("geht nicht: %lu\n", GetLastError()); return 1; }
    static struct zustand z, y; uint32_t n = atoi(argv[2]);
    if (!strcmp(argv[1], "zeige")) {                                    /* nach jedem Stück der ganze Zustand */
        uint32_t i = 0; for (uint32_t f = 0; f < n; f++) i += stuecke(f) + BLAETTER;
        for (int k = 1; k <= stuecke(n); k++) {
            int fa = baue(n, i, k, cbvon(n)); FlushInstructionCache(GetCurrentProcess(), vm, FELD); laufen(&z, n, ort(i), fa); SAG("folge %u stueck %d fahnen %x", n, k, fa);
            for (int q = 0; q < 17; q++) SAG(" %llx", (unsigned long long)((uint64_t *)&z)[q]); SAG(" |"); for (int q = 0; q < 32; q++) SAG(" %llx", (unsigned long long)z.x[q]); SAG(" |"); for (int q = 0; q < CTX / 8; q++) SAG(" %llx", (unsigned long long)((uint64_t *)z.ctx)[q]); SAG("\n");
        }
        for (int k = 0; k < stuecke(n); k++) { SAG("code %d %p", k, ort(i + k)); for (int q = 0; q < 700; q++) SAG(" %02x", ort(i + k)[q]); SAG("\n"); }
        return 0;
    }
    beginn = calloc(n + 1, 4); fahnen = calloc(n + 1, 2); double t0 = jetzt(); uint32_t i = 0;
    for (uint32_t f = 0; f < n; f++) { beginn[f] = i; if (i + 64 > ZELLEN) { SAG("zu viele Folgen: %u\n", f); return 1; } fahnen[f] = baue(f, i, stuecke(f), cbvon(f)); i += stuecke(f) + BLAETTER; }
    uint64_t *soll = calloc(n + 1, 8);
    if (!strcmp(argv[1], "schreibe")) {
        for (uint32_t f = 0; f < n; f++) { laufen(&z, f, ort(beginn[f]), fahnen[f]); soll[f] = summe(&z); }
        FILE *d = fopen(pfad, "wb"); fwrite(soll, 8, n, d); fclose(d); SAG("%u Folgen, %u Stellen, %.1f s\n", n, i, jetzt() - t0); return 0;
    }
    FILE *d = fopen(pfad, "rb"); if (!d || fread(soll, 8, n, d) != n) { SAG("soll.bin fehlt\n"); return 1; } fclose(d);
    int sek = atoi(argv[3]); uint64_t s = strtoull(argv[4], 0, 0) * 0x9E3779B97F4A7C15ull | 1, laeufe = 0; int immer = 0, selten = 0, gemeldet = 0; double t1 = jetzt(), te = 0;
    SAG("gebaut in %.1f s\n", t1 - t0); HANDLE stoerer = 0;
    if (argc > 6 && atoi(argv[6]) == 3) stoerart = 3;
    else if (argc > 6 && atoi(argv[6])) { stoerart = atoi(argv[6]); HANDLE ich; DuplicateHandle(GetCurrentProcess(), GetCurrentThread(), GetCurrentProcess(), &ich, 0, 0, DUPLICATE_SAME_ACCESS); stoerer = CreateThread(0, 0, stoeren, ich, 0, 0); }
    while (jetzt() - t1 < sek) {
        uint32_t f = laeufe < n ? (uint32_t)laeufe : (uint32_t)((zz(&s) >> 32) % n); if (laeufe == n) te = jetzt() - t1; laeufe++;
        if (stoerart == 3) bestellen();
        laufen(&z, f, ort(beginn[f]), fahnen[f]);
        if (summe(&z) != soll[f]) {
            int wieder = 0; for (int k = 0; k < 3; k++) { laufen(&y, f, ort(beginn[f]), fahnen[f]); wieder += summe(&y) != soll[f]; }
            if (wieder == 3) { if (immer++ < 12) SAG("IMMER FALSCH: Folge %u, Lauf %llu\n", f, (unsigned long long)laeufe); soll[f] = summe(&y); }
            else { selten++; if (gemeldet++ < 12) { SAG("SELTEN FALSCH: Folge %u, Lauf %llu, %.1f s, wieder %d\n", f, (unsigned long long)laeufe, jetzt() - t1, wieder); for (int k = 0; k < 4; k++) { laufen(&y, f, ort(beginn[f]), fahnen[f]); if (summe(&y) == soll[f]) break; } unterschied(&z, &y); } }
        }
    }
    genug = 1; if (stoerer) WaitForSingleObject(stoerer, 5000);
    SAG("zufall %s: %llu Laeufe, erster Durchgang %.1f s, immer falsch %d, selten falsch %d, angehalten %ld\n", argv[4], (unsigned long long)laeufe, te, immer, selten, angehalten);
    if (argc > 7) {                                                     /* zum Schluss ein Absturz, für den Fahrtenschreiber */
        unsigned char *c = ort(ZELLEN - 1); static const unsigned char b_[] = {0x48, 0x31, 0xC0, 0x48, 0x8B, 0x80, 0x34, 0x12, 0, 0}; memcpy(c, b_, sizeof b_); fuelle(&z, 1); vm_start(c, &z);
    }
    return selten ? 3 : immer ? 2 : 0;
}
