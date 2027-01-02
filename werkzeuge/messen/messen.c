/* Misst im Windows-Teil der App, wie richtig und wie schnell die Dinge gehen, die geschützte Spiele beim Start sehr oft tun. */
#include <windows.h>
#include <winternl.h>
#include <stdio.h>
#include <stdint.h>
#include <intrin.h>

struct auftrag { uint64_t num, schief, arg[14], ret, stapel[6], rcx, r11, rspdiff; };
extern uint64_t direkt(struct auftrag *), schnell(struct auftrag *);
extern unsigned char platzhalter[], luecke[], daneben[], daten[], gross[];
static FILE *aus;
#define SAG(...) (fprintf(aus, __VA_ARGS__), fflush(aus))
static double takt;
static double jetzt(void) { LARGE_INTEGER t; QueryPerformanceCounter(&t); return t.QuadPart / takt; }

static uint32_t nummer(const char *n) {
    unsigned char *p = (void *)GetProcAddress(GetModuleHandleA("ntdll"), n);
    if (!p || p[0] != 0x4c || p[1] != 0x8b || p[2] != 0xd1 || p[3] != 0xb8) { SAG("nummer %s unbekannt: %02x %02x %02x %02x\n", n, p ? p[0] : 0, p ? p[1] : 0, p ? p[2] : 0, p ? p[3] : 0); return ~0u; }
    return *(uint32_t *)(p + 4);
}
/* Jede Messung läuft etwa so lange und meldet Nanosekunden je Vorgang */
#define MESSE(name, sek, was) do { double t0 = jetzt(), t; uint64_t n = 0, stufe = 1; do { for (uint64_t k = 0; k < stufe; k++) { was; } n += stufe; if (stufe < 1000000) stufe *= 2; t = jetzt() - t0; } while (t < (sek)); \
    SAG("zeit %-34s %12.1f ns  (%llu mal)\n", name, t * 1e9 / n, (unsigned long long)n); } while (0)

static int melden; static volatile LONG gefangen; static EXCEPTION_RECORD letzte; static void *freigeben;
static LONG WINAPI fang(EXCEPTION_POINTERS *e) {
    if (melden > 0) { melden--; EXCEPTION_RECORD *a = e->ExceptionRecord; SAG("ausnahme %lx bei %p, Art %llx an %llx, rip %llx rsp %llx\n", a->ExceptionCode, a->ExceptionAddress, (unsigned long long)a->ExceptionInformation[0], (unsigned long long)a->ExceptionInformation[1], (unsigned long long)e->ContextRecord->Rip, (unsigned long long)e->ContextRecord->Rsp); }
    if (freigeben && (e->ExceptionRecord->ExceptionCode == EXCEPTION_ACCESS_VIOLATION || e->ExceptionRecord->ExceptionCode == EXCEPTION_GUARD_PAGE)) {
        DWORD alt; gefangen++; letzte = *e->ExceptionRecord; VirtualProtect(freigeben, 4096, PAGE_EXECUTE_READWRITE, &alt); return EXCEPTION_CONTINUE_EXECUTION;
    }
    if (e->ExceptionRecord->ExceptionCode == EXCEPTION_BREAKPOINT) { e->ContextRecord->Rip++; return EXCEPTION_CONTINUE_EXECUTION; }
    if (e->ExceptionRecord->ExceptionCode == EXCEPTION_ILLEGAL_INSTRUCTION) { e->ContextRecord->Rip += 2; return EXCEPTION_CONTINUE_EXECUTION; }
    return EXCEPTION_CONTINUE_SEARCH;
}
extern int x87still(uint32_t, double *), x87normal(uint32_t, double *);
extern int gleich1(uint32_t), gleich2(uint32_t), gleich3(void *), gleich4(uint32_t, double *), gleich5(uint32_t, float *), gleich6(uint32_t), gleich7(uint32_t), gleich8(uint32_t), gleich9(uint32_t);
extern unsigned char platz7[], geschuetzt[], rein[], reindaten[];
static DWORD WINAPI faul(void *p) { volatile int x = ((int (*)(void))daneben)(); (void)x; WaitForSingleObject(p, INFINITE); return 0; }

typedef NTSTATUS (NTAPI *pipe_t)(HANDLE *, ULONG, OBJECT_ATTRIBUTES *, IO_STATUS_BLOCK *, ULONG, ULONG, ULONG, ULONG, ULONG, ULONG, ULONG, ULONG, ULONG, LARGE_INTEGER *);
static HANDLE lesen, schreiben;

static int rohr(uint64_t schief, int i) {
    wchar_t name[64]; UNICODE_STRING u; OBJECT_ATTRIBUTES oa; IO_STATUS_BLOCK io = {0}; LARGE_INTEGER frist; frist.QuadPart = -500000;
    swprintf(name, 64, L"\\??\\pipe\\mess%d_%d", (int)GetCurrentProcessId(), i);
    RtlInitUnicodeString(&u, name); InitializeObjectAttributes(&oa, &u, OBJ_CASE_INSENSITIVE, 0, 0);
    struct auftrag a = {nummer("NtCreateNamedPipeFile"), schief, {(uint64_t)&lesen, GENERIC_READ | GENERIC_WRITE | SYNCHRONIZE, (uint64_t)&oa, (uint64_t)&io, FILE_SHARE_READ | FILE_SHARE_WRITE, 2 /* FILE_CREATE */, 0x20, 0, 0, 0, 1, 65536, 65536, (uint64_t)&frist}};
    lesen = schreiben = 0;
    direkt(&a);
    SAG("richtig rohr anlegen    schief %llu  status %08x  griff %p\n", (unsigned long long)schief, (unsigned)a.ret, lesen);
    struct auftrag b = {nummer("NtOpenFile"), schief, {(uint64_t)&schreiben, GENERIC_READ | GENERIC_WRITE | SYNCHRONIZE, (uint64_t)&oa, (uint64_t)&io, FILE_SHARE_READ | FILE_SHARE_WRITE, 0x20}};
    direkt(&b);
    SAG("richtig rohr oeffnen    schief %llu  status %08x  griff %p\n", (unsigned long long)schief, (unsigned)b.ret, schreiben);
    return lesen && schreiben && !a.ret && !b.ret;
}

static DWORD schutz(void *p) { MEMORY_BASIC_INFORMATION m = {0}; VirtualQuery(p, &m, sizeof m); return m.Protect; }

/* Ein Thread wartet lange in einem Lesen, dessen Ziel auf einer Codeseite liegt. Alle anderen müssen währenddessen weiterlaufen können */
static unsigned char *warteziel;
static DWORD WINAPI warter(void *p) {
    IO_STATUS_BLOCK io = {0}; struct auftrag r = {nummer("NtReadFile"), 8, {(uint64_t)lesen, 0, 0, 0, (uint64_t)&io, (uint64_t)warteziel, 4, 0, 0}};
    direkt(&r); *(uint64_t *)p = r.ret; return 0;
}
static DWORD WINAPI kurz(void *p) { return ((int (*)(void))p)(); }

static void weiter(void) {
    unsigned char *v = VirtualAlloc(0, 8192, MEM_COMMIT | MEM_RESERVE, PAGE_EXECUTE_READWRITE);
    memcpy(v, "\xb8\xef\xbe\xad\xde\xc3", 6);
    int (*vf)(void) = (void *)v; int vorher = vf(); uint32_t wert = 0x55000001; IO_STATUS_BLOCK io = {0}; SIZE_T n = 0;
    SAG("richtig seitenschutz    im Programm %lx (noch nie gelaufen %lx)  im eigenen Speicher %lx\n", schutz(daneben), schutz(gross + 3000 * 1024), schutz(v));
    if (rohr(8, 50)) {
        struct auftrag w = {nummer("NtWriteFile"), 8, {(uint64_t)schreiben, 0, 0, 0, (uint64_t)&io, (uint64_t)&wert, 4, 0, 0}}, r = {nummer("NtReadFile"), 8, {(uint64_t)lesen, 0, 0, 0, (uint64_t)&io, (uint64_t)(v + 1), 4, 0, 0}};
        direkt(&w); direkt(&r);
        SAG("richtig rohr in eigenen Speicher   lesen %08x  vorher %x  nachher %x  %s\n", (unsigned)r.ret, vorher, vf(), vf() == (int)wert ? "gut" : "FALSCH");
        /* langes Warten */
        warteziel = luecke; uint64_t erg = 1; ((int (*)(void))platzhalter)();
        HANDLE t = CreateThread(0, 0, warter, &erg, 0, 0); Sleep(200);
        int a = ((int (*)(void))platzhalter)(); DWORD c = 0; HANDLE k = CreateThread(0, 0, kurz, daneben, 0, 0); DWORD ok = WaitForSingleObject(k, 3000); GetExitCodeThread(k, &c);
        ((int (*)(void))platzhalter)();
        wert = 0x66000001; direkt(&w); WaitForSingleObject(t, 3000);
        SAG("richtig langes Lesen    status %08x  waehrenddessen %x, neuer Thread %s  nachher %x  %s\n", (unsigned)erg, a, ok == 0 && c == 7 ? "laeuft" : "HAENGT", ((int (*)(void))platzhalter)(), ((int (*)(void))platzhalter)() == (int)wert ? "gut" : "FALSCH");
        CloseHandle(lesen); CloseHandle(schreiben);
    }
    ((int (*)(void))platzhalter)(); wert = 0x55000002;
    struct auftrag l = {nummer("NtReadVirtualMemory"), 8, {(uint64_t)-1, (uint64_t)&wert, (uint64_t)luecke, 4, (uint64_t)&n}}; direkt(&l);
    SAG("richtig NtReadVirtualMemory in Code   %08x  nachher %x  %s\n", (unsigned)l.ret, ((int (*)(void))platzhalter)(), ((int (*)(void))platzhalter)() == (int)wert ? "gut" : "FALSCH");
    wert = 0x55000003;
    struct auftrag x = {nummer("NtWriteVirtualMemory"), 8, {(uint64_t)-1, (uint64_t)luecke, (uint64_t)&wert, 4, (uint64_t)&n}}; direkt(&x);
    SAG("richtig NtWriteVirtualMemory in Code  %08x  nachher %x  %s\n", (unsigned)x.ret, ((int (*)(void))platzhalter)(), ((int (*)(void))platzhalter)() == (int)wert ? "gut" : "FALSCH");
    wert = 0x55000004; *(volatile uint32_t *)luecke = wert;
    SAG("richtig selbst in Code schreiben      nachher %x  %s\n", ((int (*)(void))platzhalter)(), ((int (*)(void))platzhalter)() == (int)wert ? "gut" : "FALSCH");
    SAG("richtig seitenschutz    nach dem Ändern im Programm %lx\n", schutz(platzhalter));
}

static volatile LONG stopp, ruecksprung, verkehrt; static volatile int zuletzt;
static DWORD WINAPI zusehen(void *p) { int alt = 0; while (!stopp) { int x = ((int (*)(void))platzhalter)(); if (x < alt) ruecksprung++; alt = x; zuletzt = x; } return 0; }

/* Code, der sich im Laufen selbst ändert, und Windows-Aufrufe, die ihr Ergebnis neben den Code schreiben */
static void selbst(void) {
#define GUT(name, soll, ist) do { uint32_t so = (uint32_t)(soll), is = (uint32_t)(ist); SAG("selbst %-36s soll %8x  ist %8x  %s\n", name, so, is, so == is ? "gut" : "FALSCH"); } while (0)
    int f = 0;
    for (uint32_t i = 1; i <= 300; i++) f += gleich1(i) != (int)i; GUT("naechster Befehl", 0, f); f = 0;
    for (uint32_t i = 1; i <= 300; i++) f += gleich2(i) != (int)i + 1; GUT("naechster Befehl, mit Uebertrag", 0, f); f = 0;
    for (uint32_t i = 1; i <= 300; i++) { unsigned char b[5] = {0xb8}; memcpy(b + 1, &i, 4); f += gleich3(b) != (int)i; } GUT("rep movsb in den naechsten Befehl", 0, f); f = 0;
    for (uint32_t i = 1; i <= 300; i++) { double d = 0; int e = gleich4(i, &d); if (e != (int)i || d < 4.1415926 || d > 4.1415927) { if (!f++) SAG("selbst x87 zuerst falsch bei %u: %d, %.17g\n", i, e, d); } } GUT("mit Werten im x87", 0, f); f = 0;
    for (uint32_t i = 1; i <= 300; i++) { double d = 0; int e = x87still(i, &d); if (e != (int)i + 7 || d < 4.1415926 || d > 4.1415927) { if (!f++) SAG("selbst x87 still zuerst falsch bei %u: %d, %.17g\n", i, e, d); } } GUT("x87, daneben geschrieben", 0, f); f = 0;
    for (uint32_t i = 1; i <= 300; i++) { double d = 0; int e = x87normal(i, &d); if (e != (int)i + 7 || d < 4.1415926 || d > 4.1415927) { if (!f++) SAG("selbst x87 normal zuerst falsch bei %u: %d, %.17g\n", i, e, d); } } GUT("x87, gewoehnlicher Abschnitt", 0, f); f = 0;
    for (uint32_t i = 1; i <= 300; i++) { float v[4] = {1, 2, 3, i}; f += gleich5(i, v) != (int)i || v[0] != 2 || v[3] != 2.f * i; } GUT("mit Werten in xmm", 0, f); f = 0;
    for (uint32_t i = 1; i <= 100; i++) f += gleich6(i) != (int)(i * (i + 1) / 2); GUT("Schleife aendert sich selbst", 0, f); f = 0;
    for (uint32_t i = 1; i <= 300; i++) f += gleich8(i) != (int)i; GUT("hinter einem Aufruf", 0, f); f = 0;
    for (uint32_t i = 1; i <= 300; i++) f += gleich9(i) != (int)i; GUT("weiter hinten", 0, f); f = 0;
    GUT("am Platzhalter vorbei", 5, gleich7(0));
    if (rohr(8, 60)) {
        unsigned char neu[4] = {0x31, 0xc0, 0xb0, 0x2a}; IO_STATUS_BLOCK io = {0};
        struct auftrag w = {nummer("NtWriteFile"), 8, {(uint64_t)schreiben, 0, 0, 0, (uint64_t)&io, (uint64_t)neu, 4, 0, 0}}, r = {nummer("NtReadFile"), 8, {(uint64_t)lesen, 0, 0, 0, (uint64_t)&io, (uint64_t)platz7, 4, 0, 0}};
        direkt(&w); direkt(&r); GUT("Platzhalter reparieren", 0, r.ret);
        if (!r.ret) { GUT("durch den reparierten Platzhalter", 42, gleich7(1)); GUT("und wieder vorbei", 5, gleich7(0)); }
        CloseHandle(lesen); CloseHandle(schreiben);
    }

    /* Ein Thread ändert, ein anderer führt aus */
    *(volatile uint32_t *)luecke = 1; stopp = 0;
    HANDLE t = CreateThread(0, 0, zusehen, 0, 0, 0);
    for (int i = 2; i <= 20000; i++) { *(volatile uint32_t *)luecke = i; if (i % 100 == 0) Sleep(1); }
    double t0 = jetzt(); while (zuletzt != 20000 && jetzt() - t0 < 3) Sleep(1);
    stopp = 1; WaitForSingleObject(t, 3000);
    GUT("anderer Thread sieht den letzten Stand", 20000, zuletzt); GUT("und nie einen aelteren", 0, ruecksprung);

    /* Aufrufe, deren Ergebnis auf einer Codeseite landet */
    HMODULE nt = GetModuleHandleA("ntdll");
#define NEU (((int (*)(void))daneben)(), memset(daten, 0xcc, 64))
    NTSTATUS (NTAPI *zeit)(void *, void *) = (void *)GetProcAddress(nt, "NtQueryPerformanceCounter"), (NTAPI *uhr)(void *) = (void *)GetProcAddress(nt, "NtQuerySystemTime");
    NTSTATUS (NTAPI *prozess)(HANDLE, int, void *, ULONG, void *) = (void *)GetProcAddress(nt, "NtQueryInformationProcess"), (NTAPI *ereignis)(void *, ULONG, void *, int, int) = (void *)GetProcAddress(nt, "NtCreateEvent");
    NTSTATUS (NTAPI *system)(int, void *, ULONG, void *) = (void *)GetProcAddress(nt, "NtQuerySystemInformation"), (NTAPI *nqvm)(HANDLE, void *, int, void *, SIZE_T, SIZE_T *) = (void *)GetProcAddress(nt, "NtQueryVirtualMemory");
    memset(daten, 0, 64);
    for (int durch = 0; durch < 2; durch++) {                       /* beim zweiten Mal selbst ausgelöst */
        const char *wie = durch ? "selbst ausgeloest" : "ueber ntdll"; char n[64]; NTSTATUS st;
#define RUF(name, ...) do { struct auftrag a = {nummer(name), 8, {__VA_ARGS__}}; direkt(&a); st = (NTSTATUS)a.ret; } while (0)
#define PROBE(name) do { snprintf(n, sizeof n, "%s %s", name, durch ? "direkt" : "ntdll"); GUT(n, 0, st); } while (0)
        (void)wie;
        ((int (*)(void))daneben)(); if (durch) RUF("NtQueryPerformanceCounter", (uint64_t)daten, 0); else st = zeit(daten, 0); PROBE("Zaehler");
        ((int (*)(void))daneben)(); if (durch) RUF("NtQuerySystemTime", (uint64_t)daten); else st = uhr(daten); PROBE("Uhrzeit");
        ((int (*)(void))daneben)(); if (durch) RUF("NtQueryInformationProcess", (uint64_t)-1, 0, (uint64_t)daten, 48, 0); else st = prozess((HANDLE)-1, 0, daten, 48, 0); PROBE("Prozess");
        ((int (*)(void))daneben)(); if (durch) RUF("NtQuerySystemInformation", 0, (uint64_t)daten, 64, 0); else st = system(0, daten, 64, 0); PROBE("System");
        ((int (*)(void))daneben)(); if (durch) RUF("NtCreateEvent", (uint64_t)daten, 0x1f0003, 0, 0, 0); else st = ereignis(daten, 0x1f0003, 0, 0, 0); PROBE("Ereignis"); if (!st) CloseHandle(*(HANDLE *)daten);
        ((int (*)(void))daneben)(); if (durch) RUF("NtQueryVirtualMemory", (uint64_t)-1, (uint64_t)daten, 0, (uint64_t)daten, 48, 0); else st = nqvm((HANDLE)-1, daten, 0, daten, 48, 0); PROBE("Speicher");
    }

    /* Seitenschutz */
    DWORD alt; int x; freigeben = geschuetzt;
    GUT("eigene Seite", 9, ((int (*)(void))geschuetzt)());
    VirtualProtect(geschuetzt, 4096, PAGE_NOACCESS, &alt); gefangen = 0; x = ((int (*)(void))geschuetzt)();
    GUT("gesperrte Seite, Ausnahmen", 1, gefangen); GUT("  danach", 9, x); GUT("  Art", EXCEPTION_ACCESS_VIOLATION, letzte.ExceptionCode); GUT("  Ort", 0, (char *)letzte.ExceptionInformation[1] - (char *)geschuetzt);
    SAG("selbst   Zugriffsart %llx\n", (unsigned long long)letzte.ExceptionInformation[0]);
    VirtualProtect(geschuetzt, 4096, PAGE_READWRITE, &alt); gefangen = 0; x = ((int (*)(void))geschuetzt)();
    GUT("nicht ausfuehrbare Seite, Ausnahmen", 1, gefangen); GUT("  danach", 9, x);
    VirtualProtect(geschuetzt, 4096, PAGE_EXECUTE_READ, &alt); gefangen = 0; ((int (*)(void))geschuetzt)(); geschuetzt[1] = 8;
    SAG("selbst schreibgeschuetzte Seite, Ausnahmen %ld (Windows: 1), danach %d\n", gefangen, ((int (*)(void))geschuetzt)());
    geschuetzt[1] = 9;

    /* Gewöhnlicher Code, der nur zum Ändern kurz beschreibbar ist */
    int (*re)(void) = (void *)rein; uint32_t wert = 0x22000001; IO_STATUS_BLOCK io = {0};
    GUT("gewoehnlicher Abschnitt", 0x11111111, re());
    VirtualProtect(rein, 4096, PAGE_EXECUTE_READWRITE, &alt); GUT("  beschreibbar gemacht", 0x11111111, re());
    GUT("  Uhrzeit daneben", 0, uhr(reindaten)); re();
    if (rohr(8, 61)) {
        struct auftrag w = {nummer("NtWriteFile"), 8, {(uint64_t)schreiben, 0, 0, 0, (uint64_t)&io, (uint64_t)&wert, 4, 0, 0}}, l = {nummer("NtReadFile"), 8, {(uint64_t)lesen, 0, 0, 0, (uint64_t)&io, (uint64_t)(rein + 1), 4, 0, 0}};
        direkt(&w); direkt(&l); GUT("  reparieren", 0, l.ret); GUT("  danach", wert, re()); CloseHandle(lesen); CloseHandle(schreiben);
    }
    *(volatile uint32_t *)(rein + 1) = 0x22000002; GUT("  selbst geaendert", 0x22000002, re());
    VirtualProtect(rein, 4096, alt, &alt); SAG("selbst   wieder geschuetzt, vorher %lx (Windows: 40, Wine: 80)\n", alt); GUT("  laeuft", 0x22000002, re());
    freigeben = rein; gefangen = 0; *(volatile uint32_t *)(rein + 1) = 0x22000003;
    SAG("selbst   Schreiben gemeldet %ld mal (Windows: 1), danach %x\n", gefangen, re());
    VirtualProtect(rein, 4096, PAGE_EXECUTE_READ, &alt);
    freigeben = 0;
}
/* Eine Seite, deren Betreten Windows einmal meldet. Alte Kopierschutze benutzen das */
static void waechter(void) {
    DWORD alt; int x; freigeben = geschuetzt; melden = 12;
    GUT("eigene Seite", 9, ((int (*)(void))geschuetzt)());
    VirtualProtect(geschuetzt, 4096, PAGE_EXECUTE_READWRITE | PAGE_GUARD, &alt); gefangen = 0; x = ((int (*)(void))geschuetzt)();
    GUT("Waechterseite, Ausnahmen", 1, gefangen); GUT("  danach", 9, x);
    VirtualProtect(platz7 - ((uintptr_t)platz7 & 4095), 4096, PAGE_READWRITE | PAGE_GUARD, &alt); freigeben = platz7 - ((uintptr_t)platz7 & 4095); gefangen = 0;
    x = *(volatile int *)freigeben; GUT("lesen von einer Waechterseite, Ausnahmen", 1, gefangen);
    freigeben = 0;
}

static void richtig(void) {
    for (uint64_t schief = 0; schief <= 8; schief += 8) {
        MEMORY_BASIC_INFORMATION m = {0}; SIZE_T laenge = 0;
        struct auftrag a = {nummer("NtQueryVirtualMemory"), schief, {(uint64_t)-1, (uint64_t)platzhalter, 0, (uint64_t)&m, sizeof m, (uint64_t)&laenge}};
        direkt(&a);
        int heil = a.stapel[0] == 0x1111111111111111 && a.stapel[1] == 0x2222222222222222 && a.stapel[2] == 0x3333333333333333 && a.stapel[3] == 0x4444444444444444 && a.stapel[4] == 0x5555555555555555;
        SAG("richtig systemaufruf    schief %llu  status %08x  laenge %llu  schutz %lx  stapel %s  rsp %lld  rcx %llx r11 %llx\n", (unsigned long long)schief, (unsigned)a.ret, (unsigned long long)laenge, m.Protect, heil ? "heil" : "VERAENDERT", (long long)a.rspdiff, (unsigned long long)a.rcx, (unsigned long long)a.r11);
        if (!heil) SAG("        stapel %llx %llx %llx %llx %llx\n", (unsigned long long)a.stapel[0], (unsigned long long)a.stapel[1], (unsigned long long)a.stapel[2], (unsigned long long)a.stapel[3], (unsigned long long)a.stapel[4]);
    }
    for (uint64_t schief = 0; schief <= 8; schief += 8) {
        if (!rohr(schief, (int)schief)) continue;
        uint32_t wert = 0x12340000 + (uint32_t)schief, da = 0; IO_STATUS_BLOCK io = {0};
        struct auftrag w = {nummer("NtWriteFile"), schief, {(uint64_t)schreiben, 0, 0, 0, (uint64_t)&io, (uint64_t)&wert, 4, 0, 0}};
        direkt(&w);
        struct auftrag r = {nummer("NtReadFile"), schief, {(uint64_t)lesen, 0, 0, 0, (uint64_t)&io, (uint64_t)&da, 4, 0, 0}};
        if (!w.ret) direkt(&r); else r.ret = ~0ull;
        SAG("richtig vier bytes      schief %llu  schreiben %08x  lesen %08x  wert %x\n", (unsigned long long)schief, (unsigned)w.ret, (unsigned)r.ret, da);
        /* Jetzt wie ein geschütztes Spiel: Die vier Bytes landen mitten im eigenen Code, der vorher schon einmal lief */
        int vorher = ((int (*)(void))platzhalter)();
        wert = 0x77000000 + (uint32_t)schief;
        direkt(&w);
        r.arg[5] = (uint64_t)luecke;
        if (!w.ret) direkt(&r);
        int nachher = ((int (*)(void))platzhalter)();
        SAG("richtig code reparieren schief %llu  lesen %08x  vorher %x  nachher %x  %s\n", (unsigned long long)schief, (unsigned)r.ret, vorher, nachher, nachher == (int)wert ? "gut" : "FALSCH");
        CloseHandle(lesen); CloseHandle(schreiben);
    }
}

/* Viele kleine, einmal benutzte Codestücke: So teuer ist das Übersetzen selbst */
static uint32_t zufall = 12345;
static uint32_t z(void) { zufall ^= zufall << 13; zufall ^= zufall >> 17; zufall ^= zufall << 5; return zufall; }
static unsigned char *stueck(unsigned char *p, int gesprungen) {
    int n = 6 + z() % 12;
    for (int i = 0; i < n; i++) {
        switch (z() % 7) {
        case 0: *p++ = 0x05; *(uint32_t *)p = z(); p += 4; break;                              /* add eax, imm */
        case 1: *p++ = 0x35; *(uint32_t *)p = z(); p += 4; break;                              /* xor eax, imm */
        case 2: *p++ = 0x8b; *p++ = 0x51; *p++ = (z() % 16) * 4; break;                        /* mov edx, [rcx+x] */
        case 3: *p++ = 0x01; *p++ = 0xd0; break;                                               /* add eax, edx */
        case 4: *p++ = 0xc1; *p++ = 0xc0; *p++ = z() % 31 + 1; break;                          /* rol eax, x */
        case 5: *p++ = 0x89; *p++ = 0x41; *p++ = (z() % 16) * 4; break;                        /* mov [rcx+x], eax */
        case 6: *p++ = 0x0f; *p++ = 0xaf; *p++ = 0xc2; break;                                  /* imul eax, edx */
        }
        if (gesprungen && z() % 3 == 0) {                                                      /* verschleiert: Sprung über Müll */
            int m = 1 + z() % 12; *p++ = 0xeb; *p++ = m; for (int k = 0; k < m; k++) *p++ = z();
        }
        if (gesprungen && z() % 5 == 0) { int m = 1 + z() % 8; *p++ = 0x85; *p++ = 0xd2; *p++ = 0x74; *p++ = m; for (int k = 0; k < m; k++) *p++ = 0x90; }   /* test edx,edx ; jz */
    }
    *p++ = 0xc3;
    return p;
}
static int pf0(void) { return ((int (*)(void))platzhalter)(); }
static void uebersetzen(const char *name, int gesprungen, int schutz) {
    int feld[16] = {0}; enum { N = 40000 }; static unsigned char *ort[N + 1];
    unsigned char *m = VirtualAlloc(0, 24 << 20, MEM_COMMIT | MEM_RESERVE, schutz), *p = m;
    for (int i = 0; i < N; i++) { ort[i] = p; p = stueck(p, gesprungen); }
    double t0 = jetzt(); int s = 0;
    for (int i = 0; i < N; i++) s += ((int (*)(int *))ort[i])(feld);
    double t1 = jetzt();
    for (int i = 0; i < N; i++) s += ((int (*)(int *))ort[i])(feld);
    double t2 = jetzt();
    SAG("zeit %-34s %12.1f ns  je Stück, beim zweiten Mal %.1f ns, %.1f MB Code, %.2f s (%x)\n", name, (t1 - t0) * 1e9 / N, (t2 - t1) * 1e9 / N, (p - m) / 1e6, t1 - t0, s);
    VirtualFree(m, 0, MEM_RELEASE);
}

/* Dieselbe Rechnung einmal im gewöhnlichen und einmal im beschreibbaren Codeabschnitt: So viel kostet es, dass sich der Code dort selbst prüft */
#define RECHNEN(n, wo) wo __attribute__((noinline)) static uint32_t rechnen##n(uint32_t *f, int k) { uint32_t h = 1; for (int i = 0; i < k; i++) { uint32_t x = f[i & 1023] * 0x9E3779B1u ^ h; \
    if (x & 1) h += x >> 3; else if (x & 2) h ^= x << 5; else h -= x; if (x & 16) f[(x >> 7) & 1023] ^= h; } return h; } \
    wo __attribute__((noinline, noclone, optimize("no-optimize-sibling-calls", "no-inline"))) static uint32_t fib##n(uint32_t k) { return k < 2 ? k : fib##n(k - 1) + fib##n(k - 2); } \
    wo __attribute__((noinline)) static void mal##n(float *a, const float *b, const float *c) { for (int i = 0; i < 64; i++) for (int j = 0; j < 64; j++) { float s = 0; for (int k = 0; k < 64; k++) s += b[i * 64 + k] * c[k * 64 + j]; a[i * 64 + j] = s; } }
RECHNEN(a, )
RECHNEN(b, __attribute__((section(".schutz"))))

/* Sperren, die über eine Grenze von 16 oder 64 Bytes reichen. Auf dem PC gehen sie nie verloren */
static _Alignas(64) char sperrplatz[256];
static DWORD WINAPI zaehlen(void *p) { volatile LONG *z = p; for (int i = 0; i < 50000; i++) InterlockedIncrement(z); return 0; }
static void sperren(void) {
    static const int ort[] = {64, 65, 78, 126}; static const char *name[] = {"gerade", "ungerade", "ueber 16 Bytes", "ueber 64 Bytes"};
    for (int i = 0; i < 4; i++) {
        *(volatile LONG *)(sperrplatz + ort[i]) = 0; double t0 = jetzt(); HANDLE t[4];
        for (int k = 0; k < 4; k++) t[k] = CreateThread(0, 0, zaehlen, sperrplatz + ort[i], 0, 0);
        WaitForMultipleObjects(4, t, 1, 60000); LONG e = *(volatile LONG *)(sperrplatz + ort[i]);
        SAG("sperre %-16s vier Threads zaehlen bis 200000: %ld  %s  (%.2f s)\n", name[i], e, e == 200000 ? "gut" : "FALSCH", jetzt() - t0);
    }
}

/* Verschleierte Schleifen wie im Kopierschutz, im gewöhnlichen und im beschreibbaren Abschnitt, mit geradem und schiefem Stapel */
typedef uint64_t (*schleife_t)(uint64_t *, uint64_t, uint64_t);
extern uint64_t schleife(uint64_t *, uint64_t, uint64_t), schleife_tausch(uint64_t *, uint64_t, uint64_t), schleife_fahnen(uint64_t *, uint64_t, uint64_t);
extern uint64_t schleife_g(uint64_t *, uint64_t, uint64_t), schleife_tausch_g(uint64_t *, uint64_t, uint64_t), schleife_fahnen_g(uint64_t *, uint64_t, uint64_t);
static void schleifen(void) {
    static uint64_t zahlen[1024]; for (int i = 0; i < 1024; i++) zahlen[i] = i * 0x1234567890abcdefull;
    static const struct { const char *n; schleife_t f, g; uint64_t runden[3]; } s[] = {{"Schleife", schleife, schleife_g, {3000000, 3000000, 3000000}}, {"Schleife mit Tausch", schleife_tausch, schleife_tausch_g, {3000000, 100000, 3000000}}, {"Schleife mit pushfq", schleife_fahnen, schleife_fahnen_g, {3000000, 3000000, 3000000}}};
    static const int schief[] = {0, 4, 1};
    for (int i = 0; i < 3; i++) for (int k = 0; k < 3; k++) for (int wo = 0; wo < 2; wo++) {
        uint64_t n = s[i].runden[k == 2 ? 1 : k]; schleife_t f = wo ? s[i].g : s[i].f;
        uint64_t erg = f(zahlen, 1000, schief[k]); double t0 = jetzt(); uint64_t e = f(zahlen, n, schief[k]); double t = jetzt() - t0; char name[80];
        snprintf(name, sizeof name, "%s, Stapel +%d, %s", s[i].n, schief[k], wo ? "geprueft" : "gewoehnlich");
        SAG("zeit %-52s %9.1f ns je Runde  (%llx %llx)\n", name, t * 1e9 / n, (unsigned long long)erg, (unsigned long long)e);
    }
}

/* Sperrbefehle, die in eine gesperrte Seite reichen: Die Ausnahme muss beim richtigen Befehl kommen, nichts darf schon geändert sein, und danach geht es weiter */
typedef uint64_t (*kreuz_t)(void *, uint64_t, uint64_t, uint64_t *);
#define K(n) extern uint64_t n(void *, uint64_t, uint64_t, uint64_t *); extern char n##_stelle[];
K(kreuz_tausch) K(kreuz_plus) K(kreuz_wenn) K(kreuz_oder) K(kreuz_tausch4) K(kreuz_tausch2)
static unsigned char *kseite; static int kzahl; static uint64_t krip, krdx, krcx, kcode, kart, kwo, kdavor;
static LONG WINAPI kfang(EXCEPTION_POINTERS *e) {
    DWORD c = e->ExceptionRecord->ExceptionCode, alt; if (!kseite || (c != EXCEPTION_ACCESS_VIOLATION && c != EXCEPTION_GUARD_PAGE)) return EXCEPTION_CONTINUE_SEARCH;
    if (kzahl++ > 4) { SAG("kreuz immer wieder %lx bei %llx\n", c, (unsigned long long)e->ContextRecord->Rip); ExitProcess(5); }
    krip = e->ContextRecord->Rip; krdx = e->ContextRecord->Rdx; krcx = e->ContextRecord->Rcx; kcode = c; kart = e->ExceptionRecord->ExceptionInformation[0]; kwo = e->ExceptionRecord->ExceptionInformation[1];
    memcpy(&kdavor, kseite + 4096 - 8, 8); if (c != EXCEPTION_GUARD_PAGE) VirtualProtect(kseite + 4096, 4096, PAGE_READWRITE, &alt); return EXCEPTION_CONTINUE_EXECUTION;
}
static void kreuz(void) {
    static const struct { const char *n; kreuz_t f; char *stelle; int breit, art; } k[] = {{"xchg 8", kreuz_tausch, kreuz_tausch_stelle, 8, 0}, {"xadd 8", kreuz_plus, kreuz_plus_stelle, 8, 1}, {"cmpxchg 8", kreuz_wenn, kreuz_wenn_stelle, 8, 2}, {"or 8", kreuz_oder, kreuz_oder_stelle, 8, 3}, {"xchg 4", kreuz_tausch4, kreuz_tausch4_stelle, 4, 0}, {"xchg 2", kreuz_tausch2, kreuz_tausch2_stelle, 2, 0}};
    static const struct { const char *n; DWORD p, code; } s[] = {{"frei", PAGE_READWRITE, 0}, {"gesperrt", PAGE_NOACCESS, EXCEPTION_ACCESS_VIOLATION}, {"nur lesen", PAGE_READONLY, EXCEPTION_ACCESS_VIOLATION}, {"Waechter", PAGE_READWRITE | PAGE_GUARD, EXCEPTION_GUARD_PAGE}};
    void *h = AddVectoredExceptionHandler(1, kfang); unsigned char *m = VirtualAlloc(0, 8192, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE); int gut = 0, schlecht = 0; DWORD alt;
    for (int i = 0; i < 6; i++) for (int j = 0; j < 4; j++) for (int ab = 1; ab < k[i].breit; ab++) {
        uint64_t maske = k[i].breit == 8 ? ~0ull : (1ull << k[i].breit * 8) - 1, vorher = 0x1122334455667788ull & maske, wert = 0xA1B2C3D4E5F60718ull, aus_[3] = {0}, jetzt_ = 0, soll; unsigned char *z = m + 4096 - ab;
        VirtualProtect(m + 4096, 4096, PAGE_READWRITE, &alt); memset(m, 0x5a, 8192); memcpy(z, &vorher, k[i].breit); uint64_t davor; memcpy(&davor, m + 4096 - 8, 8);
        kseite = m; kzahl = 0; krip = kcode = 0; VirtualProtect(m + 4096, 4096, s[j].p, &alt);
        uint64_t rax = k[i].f(z, wert, vorher, aus_); kseite = 0; VirtualProtect(m + 4096, 4096, PAGE_READWRITE, &alt); memcpy(&jetzt_, z, k[i].breit);
        soll = k[i].art == 0 ? wert : k[i].art == 1 ? vorher + wert : k[i].art == 2 ? wert : vorher | wert; soll &= maske;
        uint64_t rdx = k[i].art == 2 || k[i].art == 3 ? wert : k[i].breit == 2 ? (wert & ~0xffffull) | vorher : vorher;
        int ok = jetzt_ == soll && aus_[2] == rdx && aus_[1] == 0x1234567812345678ull && rax == vorher && (k[i].art || (aus_[0] & 0x8d5) == ((aus_[0] & 0x8d4) | 1)) && m[4096 - 8 - 1] == 0x5a && m[4096 + 8] == 0x5a;
        if (s[j].code) ok = ok && kzahl == 1 && kcode == s[j].code && krip == (uint64_t)k[i].stelle && krdx == wert && krcx == (uint64_t)z && kdavor == davor && kwo >= (uint64_t)m + 4096 && kwo < (uint64_t)m + 4096 + 8; else ok = ok && !kzahl;
        if (ok) gut++; else { schlecht++; SAG("kreuz FALSCH %s, %s, %d Bytes davor: %d Ausnahmen %llx Art %llx an +%llx, rip %+lld, steht %llx soll %llx, rdx %llx soll %llx, rax %llx, rbx %llx, fahnen %llx, davor %s\n", k[i].n, s[j].n, ab, kzahl, (unsigned long long)kcode, (unsigned long long)kart, (unsigned long long)(kwo - (uint64_t)m),
            (long long)(krip - (uint64_t)k[i].stelle), (unsigned long long)jetzt_, (unsigned long long)soll, (unsigned long long)aus_[2], (unsigned long long)rdx, (unsigned long long)rax, (unsigned long long)aus_[1], (unsigned long long)aus_[0], kdavor == davor ? "gleich" : "ANDERS"); }
    }
    SAG("kreuz %d gut, %d schlecht\n", gut, schlecht); RemoveVectoredExceptionHandler(h);
}

/* Dauerlauf: Geht bei Millionen krummer Zugriffe je einer verloren? Art: 0 ungestört, 1 dauernd neuer Code, 2 Aufrufe ohne Rückkehr, 3 angehalten von außen, 4 Meldungen von Windows mitten hinein */
struct dauer { void *feld; uint64_t runden, alt, neu, gelesen, steht, wo, geschafft; };
extern uint64_t dauer(struct dauer *), dauer_g(struct dauer *), umweg(uint64_t), umweg_g(uint64_t);
static volatile LONG schluss;
static DWORD WINAPI anhalten(void *p) { while (!schluss) { SuspendThread(p); CONTEXT c = {0}; c.ContextFlags = CONTEXT_FULL; GetThreadContext(p, &c); ResumeThread(p); Sleep(1); } return 0; }
static volatile LONG angekommen; static void WINAPI fertig(DWORD e, DWORD n, OVERLAPPED *o) { (void)e; (void)n; (void)o; angekommen++; }
static DWORD WINAPI melde(void *p) { char x = 1; DWORD n; while (!schluss) { WriteFile(p, &x, 1, &n, NULL); Sleep(1); } return 0; }
static void dauerlauf(int art, int geprueft, int sekunden, int nummer) {
    unsigned char *m = VirtualAlloc(0, 65536, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE), *feld = m + 4096 + 16 * (nummer & 3) + 11;
    struct dauer d = {feld, 2000, 0x1122334455667788ull, 0x99aabbccddeeff01ull};
    int feld2[16] = {0}, falsch = 0, s = 0; uint64_t alle = 0, um = 0; enum { N = 20000 }; static unsigned char *stelle[N + 1]; unsigned char *code = 0;
    HANDLE ich, hin = 0, her = 0; DuplicateHandle(GetCurrentProcess(), GetCurrentThread(), GetCurrentProcess(), &ich, 0, 0, DUPLICATE_SAME_ACCESS);
    if (art == 1) code = VirtualAlloc(0, 16 << 20, MEM_COMMIT | MEM_RESERVE, PAGE_EXECUTE_READWRITE);
    if (art == 3) CreateThread(0, 0, anhalten, ich, 0, 0);
    static char puffer[64]; OVERLAPPED o = {0};
    if (art == 4) {
        char name[64]; sprintf(name, "\\\\.\\pipe\\dauer%lu", GetCurrentProcessId());
        her = CreateNamedPipeA(name, PIPE_ACCESS_INBOUND | FILE_FLAG_OVERLAPPED, PIPE_TYPE_BYTE, 1, 65536, 65536, 0, NULL);
        hin = CreateFileA(name, GENERIC_WRITE, 0, NULL, OPEN_EXISTING, 0, NULL);
        CreateThread(0, 0, melde, hin, 0, 0);
        ReadFileEx(her, puffer, 1, &o, fertig);
    }
    double t0 = jetzt(); int stelle_nr = 0;
    while (jetzt() - t0 < sekunden) {
        *(uint64_t *)feld = d.alt; *(uint64_t *)(feld + 32) = d.alt; *(uint64_t *)(feld + 68) = d.alt; *(uint32_t *)(feld + 64) = 0xabcdabcd; *(uint32_t *)(feld + 76) = 0xefefefef;
        uint64_t x = geprueft ? dauer_g(&d) : dauer(&d);
        alle += d.geschafft * 8;
        if (!x && (*(uint32_t *)(feld + 64) != 0xabcdabcd || *(uint32_t *)(feld + 76) != 0xefefefef)) { x = 1; d.wo = 99; }
        if (x && falsch++ < 12) SAG("FALSCH %d Art %d geprueft %d: Schritt %llu, nach %llu Zugriffen, %.1f s: gelesen %llx, im Speicher %llx (alt %llx neu %llx)\n", nummer, art, geprueft, (unsigned long long)d.wo,
            (unsigned long long)alle, jetzt() - t0, (unsigned long long)d.gelesen, (unsigned long long)d.steht, (unsigned long long)d.alt, (unsigned long long)d.neu);
        if (art == 1) {                                             /* immer wieder andere Codestücke, wie beim Entschlüsseln */
            if (stelle_nr == 0) { unsigned char *p = code; for (int i = 0; i < N; i++) { stelle[i] = p; p = stueck(p, 1); } }
            for (int i = 0; i < 200; i++) s += ((int (*)(int *))stelle[stelle_nr++])(feld2);
            if (stelle_nr >= N) stelle_nr = 0;
        }
        if (art == 2) um += geprueft ? umweg_g(3000) : umweg(3000);
        if (art == 4 && angekommen) { }
        if (art == 4) { LONG vorher = angekommen; SleepEx(0, TRUE); if (angekommen != vorher) ReadFileEx(her, puffer, 1, &o, fertig); }
    }
    InterlockedExchange(&schluss, 1);
    SAG("dauer %d Art %d geprueft %d: %llu Zugriffe in %.0f s, %d falsch, %ld Meldungen (%x %llx)\n", nummer, art, geprueft, (unsigned long long)alle, jetzt() - t0, falsch, angekommen, s, (unsigned long long)um);
}

int main(int argc, char **argv) {
    char ort[MAX_PATH]; GetModuleFileNameA(0, ort, MAX_PATH); strcpy(strrchr(ort, '\\') + 1, "messen.txt");
    aus = fopen(ort, "a");
    LARGE_INTEGER f; QueryPerformanceFrequency(&f); takt = (double)f.QuadPart;
    SAG("lauf %s\n", argc > 1 ? argv[1] : "?");
    AddVectoredExceptionHandler(1, fang);
    HMODULE nt = GetModuleHandleA("ntdll");
    const char *nur = argc > 2 ? argv[2] : "";
    if (!strcmp(nur, "dauer")) {                                   /* dauer Sekunden: alle Arten nebeneinander, jede in ihrem eigenen Programm */
        int sek = argc > 3 ? atoi(argv[3]) : 60, von = argc > 4 ? atoi(argv[4]) : 0, bis = argc > 5 ? atoi(argv[5]) : 4, n = 0; char ich[MAX_PATH], zeile[MAX_PATH + 80]; HANDLE h[16]; GetModuleFileNameA(0, ich, MAX_PATH);
        for (int art = von; art <= bis; art++) for (int g = 0; g < 2; g++) {
            STARTUPINFOA si = {.cb = sizeof si}; PROCESS_INFORMATION pi; sprintf(zeile, "\"%s\" %s dauer1 %d %d %d %d", ich, "teil", sek, art, g, n);
            if (CreateProcessA(ich, zeile, 0, 0, 0, 0, 0, 0, &si, &pi)) h[n++] = pi.hProcess; else SAG("startet nicht %lu\n", GetLastError());
        }
        for (int i = 0; i < n; i++) { DWORD c = 0; if (WaitForSingleObject(h[i], (sek + 60) * 1000)) { SAG("Programm %d haengt\n", i); TerminateProcess(h[i], 7); } GetExitCodeProcess(h[i], &c); if (c) SAG("Programm %d endet mit %lx\n", i, c); }
        SAG("ende\n"); return 0;
    }
    if (!strcmp(nur, "dauer1")) { dauerlauf(atoi(argv[4]), atoi(argv[5]), atoi(argv[3]), atoi(argv[6])); return 0; }
    if (!strcmp(nur, "waechter")) { waechter(); SAG("ende\n"); return 0; }
    if (!strcmp(nur, "kreuz")) { kreuz(); SAG("ende\n"); return 0; }
    if (!strcmp(nur, "schleifen")) {
        static _Alignas(4096) char platz[8192]; static uint32_t feld[1024]; static float ma[4096], mb[4096], mc[4096]; uint64_t s = 0;
        MESSE("lock add gerade", .2, __asm__ volatile("lock addl $1, %0" : "+m"(*(int *)(platz + 64))));
        MESSE("lock add schief in 16 Bytes", .2, __asm__ volatile("lock addl $1, %0" : "+m"(*(int *)(platz + 66))));
        MESSE("lock add ueber 16 Bytes", .2, __asm__ volatile("lock addl $1, %0" : "+m"(*(int *)(platz + 78))));
        MESSE("lock add ueber 64 Bytes", .2, __asm__ volatile("lock addl $1, %0" : "+m"(*(int *)(platz + 126))));
        uint64_t tx = 5; MESSE("xchg 8 gerade", .2, __asm__ volatile("xchgq %0, %1" : "+r"(tx), "+m"(*(uint64_t *)(platz + 64)))); MESSE("xchg 8 ueber 16 Bytes", .2, __asm__ volatile("xchgq %0, %1" : "+r"(tx), "+m"(*(uint64_t *)(platz + 75))));
        MESSE("cmpxchg 8 ueber 16 Bytes", .2, __asm__ volatile("lock cmpxchgq %%rcx, %0" : "+m"(*(uint64_t *)(platz + 75)) : : "rax", "cc"));
        schleifen();
        for (int i = 0; i < 1024; i++) feld[i] = i * 77; for (int i = 0; i < 4096; i++) mb[i] = i % 7, mc[i] = i % 5;
        MESSE("rechnen, gewoehnlich", .3, s += rechnena(feld, 1000)); MESSE("rechnen, im geprueften Abschnitt", .3, s += rechnenb(feld, 1000));
        MESSE("fib 15, gewoehnlich", .3, s += fiba(15)); MESSE("fib 15, im geprueften Abschnitt", .3, s += fibb(15));
        MESSE("Matrix, gewoehnlich", .3, mala(ma, mb, mc)); MESSE("Matrix, im geprueften Abschnitt", .3, malb(ma, mb, mc)); s += (uint64_t)ma[77];
        uebersetzen("uebersetzen, gerade", 0, PAGE_EXECUTE_READWRITE); uebersetzen("uebersetzen, verschleiert", 1, PAGE_EXECUTE_READWRITE);
        SAG("ende %llx\n", (unsigned long long)s); return 0;
    }
    richtig();
    weiter();
    selbst();
    sperren();
    if (!strcmp(nur, "richtig")) { SAG("ende\n"); return 0; }

    /* Was der Prozessor von sich erzählt */
    int c[4]; uint64_t s = 0; unsigned au;
    MESSE("cpuid 0", .3, __cpuid(c, 0); s += c[0]);
    MESSE("cpuid 1", .3, __cpuid(c, 1); s += c[0]);
    MESSE("cpuid 80000002", .3, __cpuid(c, 0x80000002); s += c[0]);
    MESSE("rdtsc", .3, s += __rdtsc());
    MESSE("rdtscp", .3, s += __rdtscp(&au));

    /* Systemaufrufe, selbst ausgelöst und über ntdll */
    NTSTATUS (NTAPI *nqvm)(HANDLE, void *, int, void *, SIZE_T, SIZE_T *) = (void *)GetProcAddress(nt, "NtQueryVirtualMemory");
    MEMORY_BASIC_INFORMATION m; SIZE_T l;
    for (uint64_t schief = 0; schief <= 8; schief += 8) {
        struct auftrag a = {nummer("NtQueryVirtualMemory"), schief, {(uint64_t)-1, (uint64_t)platzhalter, 0, (uint64_t)&m, sizeof m, (uint64_t)&l}};
        MESSE(schief ? "systemaufruf direkt, schief 8" : "systemaufruf direkt, schief 0", .5, s += schnell(&a));
    }
    MESSE("systemaufruf ueber ntdll", .5, s += nqvm((HANDLE)-1, platzhalter, 0, &m, sizeof m, &l));

    /* Vier Bytes durch ein Rohr, wie beim Reparieren des Codes */
    if (rohr(8, 100)) {
        uint32_t wert = 1, da = 0; IO_STATUS_BLOCK io;
        NTSTATUS (NTAPI *nw)(HANDLE, HANDLE, void *, void *, IO_STATUS_BLOCK *, void *, ULONG, void *, void *) = (void *)GetProcAddress(nt, "NtWriteFile"), (NTAPI *nr)(HANDLE, HANDLE, void *, void *, IO_STATUS_BLOCK *, void *, ULONG, void *, void *) = (void *)GetProcAddress(nt, "NtReadFile");
        MESSE("rohr 4 Bytes ueber ntdll", 1.5, nw(schreiben, 0, 0, 0, &io, &wert, 4, 0, 0); nr(lesen, 0, 0, 0, &io, &da, 4, 0, 0));
        struct auftrag w = {nummer("NtWriteFile"), 8, {(uint64_t)schreiben, 0, 0, 0, (uint64_t)&io, (uint64_t)&wert, 4, 0, 0}}, r = {nummer("NtReadFile"), 8, {(uint64_t)lesen, 0, 0, 0, (uint64_t)&io, (uint64_t)&da, 4, 0, 0}};
        MESSE("rohr 4 Bytes direkt", 1.5, schnell(&w); schnell(&r));
        struct auftrag pr = r; pr.arg[5] = (uint64_t)luecke; pf0(); direkt(&w); uint64_t geht = direkt(&pr);
        if (geht) { SAG("rohr in laufenden Code geht nicht: %08x\n", (unsigned)geht); goto weg; }
        r.arg[5] = (uint64_t)(gross + 4096);
        MESSE("rohr 4 Bytes direkt in Codeseite", 1.5, schnell(&w); schnell(&r));
        /* wirklich verteilt: jede Lücke liegt auf einer anderen Seite, und der Code dort lief schon */
        for (int i = 0; i < 512; i++) { gross[i * 4096] = 0xb8; *(uint32_t *)(gross + i * 4096 + 1) = i; gross[i * 4096 + 5] = 0xc3; }
        for (int i = 0; i < 512; i++) s += ((int (*)(void))(gross + i * 4096))();
        int k = 0;
        MESSE("rohr in laufenden Code + aufrufen", 2, schnell(&w); r.arg[5] = (uint64_t)(gross + (k & 511) * 4096 + 1); schnell(&r); s += ((int (*)(void))(gross + (k & 511) * 4096))(); k++);
        /* wie beim Start: 20000 Lücken auf 1024 Seiten füllen, nach jeder läuft ein Stück Code */
        for (int i = 0; i < 20000; i++) { unsigned char *z = gross + (i & 1023) * 4096 + 8 * (i >> 10) + 64; z[0] = 0xb8; z[5] = 0xc3; }
        double a0 = jetzt(); int falsch = 0;
        for (int i = 0; i < 20000; i++) {
            unsigned char *z = gross + (i & 1023) * 4096 + 8 * (i >> 10) + 64; wert = i;
            schnell(&w); r.arg[5] = (uint64_t)(z + 1); schnell(&r); falsch += ((int (*)(void))z)() != i;
        }
        SAG("zeit 20000 Lücken reparieren %.2f s, falsch %d\n", jetzt() - a0, falsch);
    weg:
        CloseHandle(lesen); CloseHandle(schreiben);
    }

    /* Code, der sich selbst ändert, und Daten, die neben Code liegen */
    int (*pf)(void) = (void *)platzhalter, (*df)(void) = (void *)daneben;
    MESSE("code aendern + aufrufen", 1, *(volatile uint32_t *)luecke = (uint32_t)k; s += pf());
    MESSE("daten neben code + aufrufen", 1, *(volatile uint32_t *)daten = (uint32_t)k; s += df());
    HANDLE halt = CreateEventA(0, 1, 0, 0);
    for (int i = 0; i < 30; i++) CreateThread(0, 65536, faul, halt, 0, 0);
    Sleep(300);
    MESSE("daten neben code, 30 Threads", 1, *(volatile uint32_t *)daten = (uint32_t)k; s += df());
    MESSE("code aendern, 30 Threads", 1, *(volatile uint32_t *)luecke = (uint32_t)k; s += pf());
    SetEvent(halt);

    DWORD alt; int an = 0;
    MESSE("seitenschutz umstellen", .5, VirtualProtect(gross + 2048 * 1024, 4096, (an ^= 1) ? PAGE_EXECUTE_READ : PAGE_EXECUTE_READWRITE, &alt));
    MESSE("ausnahme int3", .5, __debugbreak());
    MESSE("ausnahme ud2", .5, __asm__ volatile("ud2"));
    static _Alignas(4096) char platz[8192];
    MESSE("lock add gerade", .3, __asm__ volatile("lock addl $1, %0" : "+m"(*(int *)(platz + 64))));
    MESSE("lock add ungerade", .3, __asm__ volatile("lock addl $1, %0" : "+m"(*(int *)(platz + 61))));
    MESSE("lock add ueber 16 Bytes", .3, __asm__ volatile("lock addl $1, %0" : "+m"(*(int *)(platz + 4094))));
    MESSE("lesen ungerade", .3, __asm__ volatile("movl %0, %%eax" : : "m"(*(int *)(platz + 61)) : "eax"));

    static uint32_t feld[1024]; static float ma[4096], mb[4096], mc[4096];
    for (int i = 0; i < 1024; i++) feld[i] = i * 77; for (int i = 0; i < 4096; i++) mb[i] = i % 7, mc[i] = i % 5;
    MESSE("rechnen, gewoehnlich", .4, s += rechnena(feld, 1000)); MESSE("rechnen, im geprueften Abschnitt", .4, s += rechnenb(feld, 1000));
    MESSE("fib 15, gewoehnlich", .4, s += fiba(15)); MESSE("fib 15, im geprueften Abschnitt", .4, s += fibb(15));
    MESSE("Matrix, gewoehnlich", .4, mala(ma, mb, mc)); MESSE("Matrix, im geprueften Abschnitt", .4, malb(ma, mb, mc)); s += (uint64_t)ma[77];

    schleifen();
    uebersetzen("uebersetzen, gerade, RX", 0, PAGE_EXECUTE_READWRITE);
    uebersetzen("uebersetzen, verschleiert, RWX", 1, PAGE_EXECUTE_READWRITE);
    SAG("ende %llx\n", (unsigned long long)s);
    return 0;
}
