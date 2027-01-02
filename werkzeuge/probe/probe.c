/* Testspiel nur für die automatische Prüfung, übersetzt mit mingw-w64. Es läuft also wirklich durch den Windows-Teil der App.
   Aufgebaut ist es wie Code Vein: Spielwelt im Format 16:9, Item, Leben und Begleiter links unten, Gaben rechts unten, Minikarte rechts oben, alles
   an den dort gemessenen Stellen. Start öffnet das Menü mit der Karte des Gebiets, View ein Schnellmenü. Liegt aussen.txt neben der EXE, rücken die
   Anzeigen in die Ecken des ganzen Bilds, wie es andere Spiele im hohen Bild machen.
   Gezeichnet wird über Vulkan, denselben Weg, den auch Direct3D-Spiele mit DXVK nehmen, oder mit „-gdi“ über einfache Zeichenbefehle. */
#define VK_NO_PROTOTYPES
#define VK_USE_PLATFORM_WIN32_KHR
#include <windows.h>
#include <d3d11.h>
#include <xinput.h>
#include <vulkan/vulkan.h>
#include <stdio.h>

static FILE *protokoll;
#define SAG(...) (fprintf(protokoll, __VA_ARGS__), fflush(protokoll))

static HWND fenster;
static int B, H, mauswege, mx, my;
static int menue, schnell, item = 3, waffe, benutzt, wahl = -1, umbau, innen, laeuft;
static int oben, welt;                                              /* Lage und Höhe des Bilds im Format 16:9 */

static void aktion(const char *was) {
    SAG("aktion %s\n", was);
    if (!strcmp(was, "menue")) { menue = !menue; schnell = 0; }
    else if (!strcmp(was, "schnell")) { schnell = !schnell; menue = 0; }
    else if (!strcmp(was, "zurueck")) menue = 0;
    else if (!strcmp(was, "weiter")) item = item % 4 + 1;
    else if (!strcmp(was, "davor")) item = (item + 2) % 4 + 1;
    else if (!strcmp(was, "benutzen")) benutzt++;
    else if (!strcmp(was, "waffe")) waffe = !waffe;
}

static LRESULT CALLBACK ereignis(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_KEYDOWN:
        SAG("taste %d\n", (int)w);
        if (w == VK_ESCAPE) aktion(menue ? "zurueck" : "menue");
        if (w == 'L') aktion("schnell");
        if (w == VK_RIGHT) aktion("weiter");
        if (w == VK_LEFT) aktion("davor");
        if (w == VK_DOWN) aktion("benutzen");
        if (w == VK_UP) aktion("waffe");
        break;
    case WM_CHAR: SAG("zeichen %d\n", (int)w); break;
    case WM_LBUTTONDOWN:
        mx = LOWORD(l); my = HIWORD(l);
        SAG("links %d %d\n", mx, my);
        if (menue) {
            int x = mx * 1080 / welt, y = (my - oben) * 1080 / welt;
            if (y >= 170 && y < 222 && x >= 315 && x < 855) { wahl = (x - 315) / 54; SAG("menuepunkt %d\n", wahl); }
            if (x >= 1051 && x < 1816 && y >= 101 && y < 865) SAG("kartenpunkt %d %d\n", (x - 1051) * 100 / 765, (y - 101) * 100 / 764);
        }
        if (schnell) SAG("schnellfeld %d\n", (mx - B / 4) / (B / 16) + 8 * ((my - H / 2) / (B / 16)));
        break;
    case WM_RBUTTONDOWN: SAG("rechts %d %d\n", LOWORD(l), HIWORD(l)); break;
    case WM_MOUSEWHEEL: SAG("rad %d\n", (short)HIWORD(w)); break;
    case WM_MOUSEMOVE: mx = LOWORD(l); my = HIWORD(l); if (mauswege++ < 5) SAG("maus %d %d\n", mx, my); break;
    case WM_DESTROY: if (!umbau) PostQuitMessage(0); return 0;
    }
    return DefWindowProcW(h, m, w, l);
}

/* Controller über XInput, so wie ihn die meisten PC-Spiele abfragen */
static void controller(void) {
    static DWORD (WINAPI *lies)(DWORD, XINPUT_STATE *);
    static int gesucht, da;
    static WORD alt;
    static SHORT stick;
    XINPUT_STATE z = { 0 };
    if (!gesucht++) {
        HMODULE m = LoadLibraryA("xinput1_4.dll");
        if (!m) m = LoadLibraryA("xinput1_3.dll");
        if (m) lies = (void *)GetProcAddress(m, "XInputGetState");
        SAG("xinput %s\n", lies ? "da" : "fehlt");
    }
    if (!lies) return;
    int ok = lies(0, &z) == ERROR_SUCCESS;
    if (ok != da) { da = ok; SAG("controller %s\n", ok ? "verbunden" : "weg"); }
    if (!ok) return;
    WORD neu = z.Gamepad.wButtons & ~alt;
    if (z.Gamepad.wButtons != alt) { alt = z.Gamepad.wButtons; SAG("knoepfe %04x\n", alt); }
    laeuft = abs(z.Gamepad.sThumbLX) > 20000;
    if (abs(z.Gamepad.sThumbLX - stick) > 12000) { stick = z.Gamepad.sThumbLX; SAG("stick %d\n", stick); }
    if (neu & XINPUT_GAMEPAD_START) aktion("menue");
    if (neu & XINPUT_GAMEPAD_BACK) aktion("schnell");
    if (neu & XINPUT_GAMEPAD_B) aktion("zurueck");
    if (neu & XINPUT_GAMEPAD_DPAD_RIGHT) aktion("weiter");
    if (neu & XINPUT_GAMEPAD_DPAD_LEFT) aktion("davor");
    if (neu & XINPUT_GAMEPAD_DPAD_DOWN) aktion("benutzen");
    if (neu & XINPUT_GAMEPAD_DPAD_UP) aktion("waffe");
}

static void einstellungen(void) {
    char pfad[MAX_PATH], zeile[300];
    FILE *f;
    snprintf(pfad, sizeof pfad, "%s\\CodeVein\\Saved\\Config\\WindowsNoEditor\\Engine.ini", getenv("LOCALAPPDATA"));
    SAG("ini %s\n", pfad);
    if (!(f = fopen(pfad, "r"))) { SAG("ini fehlt\n"); return; }
    while (fgets(zeile, sizeof zeile, f)) SAG("ini| %s", zeile);
    fclose(f);
    snprintf(pfad, sizeof pfad, "%s\\CodeVein\\Saved\\SaveGames", getenv("LOCALAPPDATA"));
    CreateDirectoryA(pfad, NULL);
    strcat(pfad, "\\Spielstand.sav");
    if ((f = fopen(pfad, "r"))) { if (fgets(zeile, sizeof zeile, f)) SAG("spielstand %s\n", zeile); fclose(f); }
    if ((f = fopen(pfad, "w"))) { fprintf(f, "Lauf %lu", GetTickCount()); fclose(f); }
}

/* ---- Bild aus lauter Rechtecken */
typedef struct { int x, y, b, h; COLORREF f; } Feld;
static Feld feld[6000];
static int felder;
static void R(int x, int y, int b, int h, COLORREF f) {
    if (x < 0) { b += x; x = 0; }
    if (y < 0) { h += y; y = 0; }
    if (x + b > B) b = B - x;
    if (y + h > H) h = H - y;
    if (b > 0 && h > 0 && felder < 6000) feld[felder++] = (Feld){ x, y, b, h, f };
}
static const char *SCHRIFT = "ABCDEFGHIKLMNOPRSTUVW0123456789Y";
static const unsigned char GLYPHE[][7] = {
    {14,17,17,31,17,17,17},{30,17,17,30,17,17,30},{14,17,16,16,16,17,14},{30,17,17,17,17,17,30},{31,16,16,30,16,16,31},{31,16,16,30,16,16,16},{14,17,16,23,17,17,14},
    {17,17,17,31,17,17,17},{14,4,4,4,4,4,14},{17,18,20,24,20,18,17},{16,16,16,16,16,16,31},{17,27,21,21,17,17,17},{17,25,21,19,17,17,17},{14,17,17,17,17,17,14},
    {30,17,17,30,16,16,16},{30,17,17,30,20,18,17},{15,16,16,14,1,1,30},{31,4,4,4,4,4,4},{17,17,17,17,17,17,14},{17,17,17,17,17,10,4},{17,17,17,21,21,27,17},
    {14,17,19,21,25,17,14},{4,12,4,4,4,4,14},{14,17,1,6,8,16,31},{30,1,1,14,1,1,30},{2,6,10,18,31,2,2},{31,16,30,1,1,17,14},{14,16,16,30,17,17,14},{31,1,2,4,8,8,8},{14,17,17,14,17,17,14},{14,17,17,15,1,1,14},{17,17,10,4,4,4,4} };
static void T(int x, int y, int g, const char *s, COLORREF f) {
    for (; *s; s++, x += 6 * g) {
        const char *p = strchr(SCHRIFT, *s);
        if (p) for (int z = 0; z < 7; z++) for (int k = 0; k < 5; k++) if (GLYPHE[p - SCHRIFT][z] >> (4 - k) & 1) R(x + k * g, y + z * g, g, g, f);
    }
}

static const COLORREF GEGENSTAND[] = { RGB(214, 60, 60), RGB(70, 170, 90), RGB(80, 130, 230), RGB(230, 180, 60) };
static const COLORREF GRUEN = RGB(24, 110, 120), ROT = RGB(200, 34, 52), LILA = RGB(170, 60, 200), WEG = RGB(90, 110, 124), GELB = RGB(255, 210, 70), WEISS = RGB(235, 235, 235);

/* Anzeigen wie bei Code Vein. Alle Maße gelten für ein Bild mit 1920 x 1080. */
#define L(v) ((int)((v) * welt / 1080.0 + .5))
#define V(x, y, b, h, f) R(L(x), oben + L(y), L(b), L(h), f)
#define VT(x, y, g, t, f) T(L(x), oben + L(y), L(g) > 0 ? L(g) : 1, t, f)
static void leben(int n) {
    V(129, 900, 430, 15, RGB(60, 60, 60)); V(129, 900, 300 + (n / 2) % 120, 15, WEISS);
    V(127, 923, 434, 45, RGB(60, 16, 22)); V(127, 923, 340 + (n / 10) % 90, 45, ROT); VT(400, 930, 4, "1657", WEISS);
    V(129, 1000, 26, 26, RGB(150, 150, 150)); VT(170, 1000, 4, "3297", WEISS);
}
static void anzeigen(int n) {
    char s[8];
    V(100, 566, 76, 86, RGB(190, 190, 184)); VT(190, 590, 3, "YAKUMO", WEISS); V(180, 638, 138, 12, ROT);
    V(143, 782, 8, 26, WEISS); V(173, 760, 70, 70, GEGENSTAND[item - 1]); V(265, 782, 8, 26, WEISS);
    snprintf(s, sizeof s, "%d", 5 + benutzt % 4); VT(198, 836, 4, s, WEISS);
    leben(n);
    VT(1380, 940, 6, "29 30", WEISS);
    for (int i = 0; i < 8; i++) { static const int X[] = { 60, 110, 10, 60 }, Y[] = { 0, 50, 50, 100 }; V(i < 4 ? 1573 + X[i] : 1660 + X[i - 4], i < 4 ? 872 + Y[i] : 754 + Y[i - 4], 42, 42, i == 1 ? WEISS : LILA); }
    V(1600, 53, 265, 267, RGB(26, 32, 40)); V(1660, 110, 110, 30, WEG); V(1740, 120, 30, 130, WEG); V(1746 + (n / 8) % 12, 180, 20, 20, GELB);
}
/* Andere Spiele: in den Ecken des ganzen Bilds, Größe nach der kürzeren Seite wie bei Unreal üblich */
static void anzeigen_aussen(int n) {
    char s[40];
    double g = (B < H ? B : H) / 1080.0;
#define G(v) ((int)((v) * g))
    R(G(48), H - G(276), G(132), G(132), RGB(54, 50, 62));
    R(G(64), H - G(260), G(100), G(100), GEGENSTAND[item - 1]);
    snprintf(s, sizeof s, "ITEM %d", item); T(G(200), H - G(240), G(5), s, WEISS);
    R(G(48), H - G(120), G(360), G(14), RGB(60, 60, 60)); R(G(48), H - G(120), G(200 + (n / 2) % 150), G(14), WEISS);
    R(G(48), H - G(96), G(480), G(24), RGB(60, 16, 22)); R(G(48), H - G(96), G(360 + (n / 10) % 110), G(24), ROT);
    T(G(48), H - G(60), G(4), "LEBEN", WEISS);
    for (int i = 0; i < 4; i++) { static const int X[] = { 226, 262, 190, 226 }, Y[] = { 156, 120, 120, 84 }; R(B - G(X[i] + 16), H - G(Y[i] + 16), G(32), G(32), LILA); }
    T(B - G(430), H - G(124), G(5), "16 16", WEISS);
    R(B - G(290), G(24), G(260), G(250), RGB(26, 32, 40)); R(B - G(230), G(80), G(110), G(30), WEG); R(B - G(150), G(90), G(30), G(130), WEG);
    R(B - G(140) + G((n / 8) % 12), G(150), G(18), G(18), GELB);
}

static void bild(int n) {
    felder = 0;
    int w = B, h = B * 9 / 16, o = (H - h) / 2;
    if (o < 0) { o = 0; h = H; }
    oben = o; welt = h;
    /* Spielwelt in der Mitte: Himmel, Ruinen, Boden, eine Figur */
    for (int i = 0; i < 12; i++) R(0, o + i * h / 16, w, h / 16 + 1, RGB(40 + 14 * i, 26 + 9 * i, 30 + 3 * i));
    for (int i = 0; i < 9; i++) { int t = h / 5 + (i * 7919) % (h / 3); R(i * w / 8 - (n / 3) % (w / 8), o + h * 3 / 4 - t, w / 14, t, RGB(38, 26, 24)); }
    R(0, o + h * 3 / 4, w, h - h * 3 / 4, RGB(58, 40, 32));
    int fx = w / 2 + (int)(w / 9.0 * ((n % 240) < 120 ? (n % 240) / 60.0 - 1 : 3 - (n % 240) / 60.0));
    R(fx - 14, o + h * 3 / 4 - 70, 28, 80, RGB(16, 16, 20));
    R(fx - 11, o + h * 3 / 4 - 92, 22, 24, RGB(214, 178, 150));
    R(fx + 14, o + h * 3 / 4 - 50, 60, 6, RGB(190, 30, 50));
    if (menue) {                                                     /* Menü über der laufenden Spielwelt: links Symbole und Ausrüstung, rechts die Karte des Gebiets */
        V(239, 89, 684, 63, RGB(10, 10, 12)); VT(260, 104, 4, "BLUTCODE", WEISS);
        for (int i = 0; i < 10; i++) { V(315 + 54 * i, 170, 46, 52, i == wahl ? RGB(150, 24, 44) : GRUEN); V(330 + 54 * i, 186, 16, 20, WEISS); }
        for (int i = 0; i < 12; i++) V(280 + i % 4 * 150, 270 + i / 4 * 150, 120, 120, RGB(34, 34, 38));
        leben(n);
        V(1051, 101, 765, 764, RGB(20, 20, 24)); VT(1500, 58, 4, "KATHEDRALE 68", WEISS);
        for (int i = 0; i < 14; i++) V(1090 + (i * 5231) % 600, 140 + (i * 3571) % 620, 90, 50, RGB(200, 130, 30));
        R(mx - 5, my - 5, 11, 11, GELB);
        return;
    }
    if (schnell) for (int i = 0; i < 16; i++) R(B / 4 + i % 8 * B / 16, H / 2 + i / 8 * B / 16, B / 16 - 6, B / 16 - 6, RGB(210, 120, 170));
    if (innen) anzeigen(n); else anzeigen_aussen(n);
}

/* ---- Geschützte Spiele reparieren beim Start ihren eigenen Code. Die fehlenden Bytes kommen durch ein Rohr direkt auf Seiten, die schon gelaufen sind.
   Im Windows-Teil von GameNative scheitert das, deshalb bringt die App eine geänderte Übersetzung mit, siehe fex/. */
__asm__(".section .schutz,\"wx\"\n.balign 4096\n.globl luecken\nluecken: .zero 262144\n.text\n");
extern unsigned char luecken[];
static void reparieren(void) {
    HANDLE lesen, schreiben;
    int falsch = 0, vorher = 0, selbst = 0;
    DWORD n, t = GetTickCount();
    if (!CreatePipe(&lesen, &schreiben, NULL, 0)) { SAG("rohr %lu\n", GetLastError()); return; }
    for (int i = 0; i < 64; i++) { unsigned char *c = luecken + i * 4096; c[0] = 0xb8; *(int *)(c + 1) = -1; c[5] = 0xc3; vorher += ((int (*)(void))c)() == -1; }
    for (int i = 0; i < 2000; i++) {                                 /* mov eax, i ; ret – nur das i fehlt */
        unsigned char *c = luecken + i % 64 * 4096;
        if (!WriteFile(schreiben, &i, 4, &n, NULL) || !ReadFile(lesen, c + 1, 4, &n, NULL)) { falsch++; SAG("lesen in Code %lu\n", GetLastError()); break; }
        falsch += ((int (*)(void))c)() != i;
    }
    for (int i = 0; i < 64; i++) { unsigned char *c = luecken + i * 4096; *(volatile int *)(c + 1) = i * 3; selbst += ((int (*)(void))c)() == i * 3; }
    SAG("reparieren vorher %d falsch %d selbst %d in %lu ms\n", vorher, falsch, selbst, GetTickCount() - t);
    CloseHandle(lesen); CloseHandle(schreiben);
    /* Daten auf derselben Seite wie Code: Windows legt dort etwas ab, und das Programm schreibt dauernd daneben */
    HMODULE nt = GetModuleHandleA("ntdll");
    LONG (WINAPI *uhr)(void *) = (void *)GetProcAddress(nt, "NtQuerySystemTime"), (WINAPI *prozess)(HANDLE, int, void *, ULONG, void *) = (void *)GetProcAddress(nt, "NtQueryInformationProcess");
    long a = uhr(luecken + 2048), b = prozess((HANDLE)-1, 0, luecken + 2048, 48, NULL);
    t = GetTickCount();
    for (int i = 0; i < 200000; i++) { *(volatile int *)(luecken + 2048) = i; selbst += ((int (*)(void))luecken)(); }
    SAG("neben Code: Uhrzeit %08lx Prozess %08lx, 200000 mal geschrieben in %lu ms\n", a, b, GetTickCount() - t);
}

/* ---- Fehler, wie sie in geschütztem Code vorkommen. Auf dem PC behandelt Windows sie oder beendet das Programm mit einer Nummer. Im Windows-Teil von
   GameNative verschwindet der Thread dabei spurlos, deshalb bringt die App eine korrigierte ntdll.dll mit, siehe wine/. Jeder Fall läuft in einem
   eigenen Programm, dieses hier noch einmal mit „-fehler N“. */
__asm__(".section .schutz,\"wx\"\n"
    /* Code ohne Angaben zum Stapel, oben auf dem Stapel liegt Unsinn: So sieht verschleierter Code für Windows aus */
    ".globl unsinn\nunsinn: subq $0x48,%rsp\nmovabsq $0x1122334455667788,%rax\n"
    "movq %rax,(%rsp)\nmovq %rax,8(%rsp)\nmovq %rax,16(%rsp)\nmovq %rax,24(%rsp)\nmovq %rax,32(%rsp)\nmovq %rax,40(%rsp)\nmovq %rax,48(%rsp)\nmovq %rax,56(%rsp)\nmovq %rax,64(%rsp)\nud2\n"
    /* dasselbe ganz am Ende des Stapels: Dort führt kein Weg mehr zurück */
    ".globl amrand\namrand: movq %gs:8,%rax\nleaq -32(%rax),%rsp\nmovabsq $0x1122334455667788,%rax\nmovq %rax,(%rsp)\nmovq %rax,8(%rsp)\nmovq %rax,16(%rsp)\nmovq %rax,24(%rsp)\nud2\n"
    /* ein eigener Systemaufruf: rcx Ergebnisse, edx Nummer, r8 und r9 die ersten beiden Werte. Alles auf dem Stapel muss bleiben, wie es ist */
    ".globl direkt\ndirekt: pushq %rbx\nmovq %rcx,%rbx\nsubq $0x40,%rsp\nmovabsq $0x5152535455565758,%rax\n"
    "movq %rax,(%rsp)\nmovq %rax,8(%rsp)\nmovq %rax,16(%rsp)\nmovq %rax,24(%rsp)\nmovq %rax,32(%rsp)\nmovq %rax,40(%rsp)\nmovq %rax,48(%rsp)\nmovq %rax,56(%rsp)\n"
    "movl %edx,%eax\nmovq %r8,%r10\nmovq %r9,%rdx\nsyscall\n"
    "danach: movq %rax,(%rbx)\nleaq danach(%rip),%rax\nsubq %rcx,%rax\nmovq %rax,8(%rbx)\n"
    "movq (%rsp),%rax\nmovq %rax,16(%rbx)\nmovq 8(%rsp),%rax\nmovq %rax,24(%rbx)\nmovq 16(%rsp),%rax\nmovq %rax,32(%rbx)\nmovq 24(%rsp),%rax\nmovq %rax,40(%rbx)\nmovq 32(%rsp),%rax\nmovq %rax,48(%rbx)\n"
    "addq $0x40,%rsp\npopq %rbx\nret\n.text\n");
extern void unsinn(void), amrand(void), direkt(long long *, int, void *, void *);
static LONG WINAPI auffangen(EXCEPTION_POINTERS *e) { ExitProcess(e->ExceptionRecord->ExceptionCode == 0xc0000005 ? 77 : e->ExceptionRecord->ExceptionCode == 0xc000001d ? 78 : 79); return 0; }
static int fehler(int n) {
    if (n != 2) SetUnhandledExceptionFilter(auffangen);
    SetErrorMode(SEM_NOGPFAULTERRORBOX);
    if (n == 0) ((void (*)(void))0x555500001000)();                  /* ein Sprung an eine Adresse, die es auf dem Handheld nicht geben kann */
    if (n == 1) unsinn();
    if (n == 2) amrand();
    if (n == 3) {
        long long r[7] = { 0 }, zeit = 0;
        unsigned char *c = (unsigned char *)(void *)GetProcAddress(GetModuleHandleA("ntdll"), "NtQuerySystemTime");
        int nr = -1;
        for (int i = 0; i < 24 && nr < 0; i++) if (c[i] == 0xb8) nr = *(int *)(c + i + 1);
        if (nr < 0) return 90;
        direkt(r, nr, &zeit, NULL);
        if (r[0] || !zeit) return 91;
        if (r[1]) return 92;
        for (int i = 2; i < 7; i++) if (r[i] != 0x5152535455565758) return 92 + i;
        return 80;
    }
    return 1;
}
static void fehler_alle(const char *exe) {
    static const unsigned long soll[] = { 77, 78, 0xc000001d, 80 };
    int gut = 0;
    for (int n = 0; n < 4; n++) {
        char z[MAX_PATH + 20];
        STARTUPINFOA si = { .cb = sizeof si };
        PROCESS_INFORMATION pi;
        DWORD code = 0, t = GetTickCount();
        sprintf(z, "\"%s\" -fehler %d", exe, n);
        if (!CreateProcessA(exe, z, NULL, NULL, FALSE, 0, NULL, NULL, &si, &pi)) { SAG("fehler %d startet nicht %lu\n", n, GetLastError()); continue; }
        int steht = WaitForSingleObject(pi.hProcess, 20000) != 0;
        if (steht) TerminateProcess(pi.hProcess, 1);
        GetExitCodeProcess(pi.hProcess, &code);
        SAG("fehler %d ende %08lx%s nach %lu ms\n", n, code, steht ? " (stand)" : "", GetTickCount() - t);
        gut += !steht && code == soll[n];
        CloseHandle(pi.hProcess); CloseHandle(pi.hThread);
    }
    SAG("fehler behandelt %d von 4\n", gut);
}

/* ---- Ein Spiel, das beim Laden halb stirbt, wie Code Vein am 2.1.2027: Das kleine Startprogramm wartet, das eigentliche zeigt sein Startbild, dann ist
   sein Hauptthread weg. Das Startbild bleibt stehen, weil es einem anderen Thread gehört. */
static DWORD WINAPI startbild(void *x) {
    (void)x;
    WNDCLASSW k = { .lpfnWndProc = DefWindowProcW, .hInstance = GetModuleHandleW(NULL), .lpszClassName = L"Startbild", .hbrBackground = GetStockObject(LTGRAY_BRUSH) };
    RegisterClassW(&k);
    CreateWindowExW(WS_EX_TOOLWINDOW, L"Startbild", L"Startbild", WS_POPUP | WS_VISIBLE, (B - 493) / 2, (H - 489) / 2, 493, 489, NULL, NULL, k.hInstance, NULL);
    for (MSG m; GetMessageW(&m, NULL, 0, 0) > 0; ) DispatchMessageW(&m);
    return 0;
}
/* Ein verbotener Zugriff, den das Programm selbst auffängt. Was davor geschah, soll danach im Bericht liegen */
static LONG WINAPI hinweg(EXCEPTION_POINTERS *e) {
    if (e->ExceptionRecord->ExceptionCode != EXCEPTION_ACCESS_VIOLATION || e->ExceptionRecord->ExceptionInformation[1] != 0x1234) return EXCEPTION_CONTINUE_SEARCH;
    e->ContextRecord->Rip += 8;
    return EXCEPTION_CONTINUE_EXECUTION;
}
static void halbtot(const char *exe) {
    static char ziel[MAX_PATH], z[MAX_PATH + 20];
    STARTUPINFOA si = { .cb = sizeof si };
    PROCESS_INFORMATION pi;
    strcpy(ziel, exe);
    strcpy(strrchr(ziel, '\\') + 1, "CodeVein-Win64-Shipping.exe");
    if (!CopyFileA(exe, ziel, FALSE)) { SAG("kopie %lu\n", GetLastError()); return; }
    sprintf(z, "\"%s\" -halbtot", ziel);
    if (!CreateProcessA(ziel, z, NULL, NULL, FALSE, 0, NULL, NULL, &si, &pi)) { SAG("halbtot startet nicht %lu\n", GetLastError()); return; }
    SAG("halbtot laeuft\n");
    WaitForSingleObject(pi.hProcess, INFINITE);
}

/* ---- Nachgebaute Unreal-Daten im Speicher, damit die Prüfung auch das Auslesen für den Bericht abdeckt. Aufbau wie bei Unreal 4.18. */
typedef struct Obj { void *vt; int flags, index; struct Obj *cls; int name, nummer; struct Obj *outer; } Obj;
typedef struct { Obj o; void *next, *super, *kinder; int size, align; char rest[0x60]; } Klasse;
typedef struct { Obj o; void *next; int dim, elem; long long flags; int rep, stelle; char rest[0x28]; void *typ; char ende[0x40]; } Wert;
typedef struct { Obj *o; int flags, cluster, serial, leer; } Eintrag;
typedef struct { int index, leer; void *next; char text[200]; } Name;
static struct { int a, b, c, d; Eintrag *liste; int max, zahl; } objekte;
static Name ***namen;
static int nenne(const char *t) {
    static int n;
    Name *e = calloc(1, sizeof *e);
    e->index = n << 1;
    strcpy(e->text, t);
    namen[0][n] = e;
    return n++;
}
static void *neu(size_t gr, const char *name, void *cls, void *outer) {
    Obj *o = calloc(1, gr);
    o->vt = &objekte; o->index = objekte.zahl; o->cls = cls ? cls : o; o->name = nenne(name); o->outer = outer;
    objekte.liste[objekte.zahl++].o = o;
    return o;
}
static void *wert(const char *name, void *cls, Klasse *in, int stelle, int elem, void *typ) {
    Wert *e = neu(sizeof *e, name, cls, in), **q = (Wert **)&in->kinder;
    while (*q) q = (Wert **)&(*q)->next;
    *q = e;
    e->dim = 1; e->elem = elem; e->stelle = stelle; e->typ = typ;
    return e;
}
static void unreal(void) {
    namen = calloc(128, sizeof *namen);
    namen[0] = calloc(16384, sizeof **namen);
    objekte.max = 20000;
    objekte.liste = calloc(objekte.max, sizeof(Eintrag));
    nenne("None"); nenne("ByteProperty");
#define K(n, ober, in) neu(sizeof(Klasse), n, klasse, in); 
    Klasse *klasse = neu(sizeof(Klasse), "Class", NULL, NULL), *paket = K("Package", 0, 0) Obj *kern = neu(sizeof(Obj), "/Script/CoreUObject", paket, NULL);
    Obj *motor = neu(sizeof(Obj), "/Script/Engine", paket, NULL), *spiel = neu(sizeof(Obj), "/Script/CodeVein", paket, NULL);
    Klasse *object = K("Object", 0, kern) Klasse *field = K("Field", 0, kern) Klasse *ss = K("ScriptStruct", 0, kern) Klasse *fp = K("FloatProperty", 0, kern)
    Klasse *sp = K("StructProperty", 0, kern) Klasse *ip = K("IntProperty", 0, kern) Klasse *szene = K("SceneComponent", 0, motor) Klasse *widget = K("Widget", 0, motor)
    Klasse *fach = K("CVItemSlot", 0, spiel)
    Klasse *vektor = neu(sizeof(Klasse), "Vector", ss, kern);
    field->super = object; fach->super = widget; fach->size = 0x240; vektor->size = 12;
    wert("X", fp, vektor, 0, 4, NULL); wert("Y", fp, vektor, 4, 4, NULL); wert("Z", fp, vektor, 8, 4, NULL);
    wert("RelativeLocation", sp, szene, 0x160, 12, vektor);
    wert("ItemCount", ip, fach, 0x218, 4, NULL);
    Obj *hud = neu(sizeof(Obj), "WB_HUD", widget, NULL);
    neu(sizeof(Obj), "ItemSlot_0", fach, hud);
    while (objekte.zahl < 1500) neu(sizeof(Obj), "Fuellung", object, motor);
}

/* ---- Ausgabe über Vulkan */
#define F(n) static PFN_##n n;
#define ALLE F(vkCreateInstance) F(vkEnumeratePhysicalDevices) F(vkGetPhysicalDeviceProperties) F(vkCreateDevice) F(vkGetDeviceQueue) F(vkCreateWin32SurfaceKHR) \
    F(vkGetPhysicalDeviceSurfaceSupportKHR) F(vkGetPhysicalDeviceSurfaceCapabilitiesKHR) F(vkGetPhysicalDeviceSurfaceFormatsKHR) F(vkCreateSwapchainKHR) F(vkGetSwapchainImagesKHR) \
    F(vkCreateImageView) F(vkCreateRenderPass) F(vkCreateFramebuffer) F(vkCreateCommandPool) F(vkAllocateCommandBuffers) F(vkBeginCommandBuffer) F(vkCmdBeginRenderPass) \
    F(vkCmdClearAttachments) F(vkCmdEndRenderPass) F(vkEndCommandBuffer) F(vkCreateSemaphore) F(vkCreateFence) F(vkAcquireNextImageKHR) F(vkQueueSubmit) F(vkQueuePresentKHR) \
    F(vkWaitForFences) F(vkResetFences) F(vkDestroySwapchainKHR) F(vkQueueWaitIdle)
ALLE
#undef F
static VkDevice dev;
static VkQueue reihe;
static VkSwapchainKHR kette;
static VkRenderPass pass;
static VkFramebuffer rahmen[8];
static VkCommandBuffer befehl;
static VkSemaphore da, fertig[8];
static VkFence zaun;
static VkPhysicalDevice pd;
static VkSurfaceKHR sf;
static VkSurfaceFormatKHR fm[32];
/* 0: auf das nächste Bild wird wie üblich mit einem Semaphor gewartet, 1: ohne. Der Software-Grafikchip des Prüfrechners nimmt das Signal
   der Bildausgabe nicht an. Für die App ist das gleich, die Bilder kommen auf demselben Weg bei ihr an. */
static int art;

static int kette_neu(void) {
    VkSurfaceCapabilitiesKHR ca;
    vkGetPhysicalDeviceSurfaceCapabilitiesKHR(pd, sf, &ca);
    VkSwapchainKHR alt = kette;
    VkSwapchainCreateInfoKHR kc = { .sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR, .surface = sf, .minImageCount = ca.minImageCount > 3 ? ca.minImageCount : 3, .imageFormat = fm[0].format,
        .imageColorSpace = fm[0].colorSpace, .imageExtent = { B, H }, .imageArrayLayers = 1, .imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, .preTransform = ca.currentTransform,
        .compositeAlpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR, .presentMode = VK_PRESENT_MODE_FIFO_KHR, .clipped = 1, .oldSwapchain = alt };
    VkResult r = vkCreateSwapchainKHR(dev, &kc, NULL, &kette);
    if (r) { SAG("swapchain %d\n", r); return 6; }
    if (alt) vkDestroySwapchainKHR(dev, alt, NULL);
    VkImage im[8];
    uint32_t in = 8;
    vkGetSwapchainImagesKHR(dev, kette, &in, im);
    for (uint32_t i = 0; i < in; i++) {
        VkImageView iv;
        VkImageViewCreateInfo vc = { .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, .image = im[i], .viewType = VK_IMAGE_VIEW_TYPE_2D, .format = fm[0].format, .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 } };
        vkCreateImageView(dev, &vc, NULL, &iv);
        VkFramebufferCreateInfo fc = { .sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, .renderPass = pass, .attachmentCount = 1, .pAttachments = &iv, .width = B, .height = H, .layers = 1 };
        vkCreateFramebuffer(dev, &fc, NULL, &rahmen[i]);
    }
    SAG("kette %u Bilder, Art %d\n", in, art);
    return 0;
}

static int vulkan(HINSTANCE ich) {
    HMODULE m = LoadLibraryA("vulkan-1.dll");
    PFN_vkGetInstanceProcAddr hole = m ? (PFN_vkGetInstanceProcAddr)(void *)GetProcAddress(m, "vkGetInstanceProcAddr") : NULL;
    if (!hole) return 1;
    const char *ie[] = { "VK_KHR_surface", "VK_KHR_win32_surface" }, *de[] = { "VK_KHR_swapchain" };
    VkApplicationInfo ai = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_1 };
    VkInstanceCreateInfo ic = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &ai, .enabledExtensionCount = 2, .ppEnabledExtensionNames = ie };
    VkInstance inst;
    vkCreateInstance = (PFN_vkCreateInstance)(void *)hole(NULL, "vkCreateInstance");
    VkResult r = vkCreateInstance(&ic, NULL, &inst);
    if (r) { SAG("vkCreateInstance %d\n", r); return 2; }
#define F(n) if (!n) n = (PFN_##n)(void *)hole(inst, #n);
    ALLE
#undef F
    uint32_t n = 1;
    r = vkEnumeratePhysicalDevices(inst, &n, &pd);
    if (r < 0 || !n) { SAG("kein Geraet %d\n", r); return 3; }
    VkPhysicalDeviceProperties pp;
    vkGetPhysicalDeviceProperties(pd, &pp);
    SAG("vulkan %s\n", pp.deviceName);
    VkWin32SurfaceCreateInfoKHR sc = { .sType = VK_STRUCTURE_TYPE_WIN32_SURFACE_CREATE_INFO_KHR, .hinstance = ich, .hwnd = fenster };
    if ((r = vkCreateWin32SurfaceKHR(inst, &sc, NULL, &sf))) { SAG("surface %d\n", r); return 4; }
    VkBool32 geht = 0;
    vkGetPhysicalDeviceSurfaceSupportKHR(pd, 0, sf, &geht);
    float pr = 1;
    VkDeviceQueueCreateInfo qc = { .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &pr };
    VkDeviceCreateInfo dc = { .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1, .pQueueCreateInfos = &qc, .enabledExtensionCount = 1, .ppEnabledExtensionNames = de };
    if ((r = vkCreateDevice(pd, &dc, NULL, &dev))) { SAG("device %d\n", r); return 5; }
    vkGetDeviceQueue(dev, 0, 0, &reihe);
    VkSurfaceCapabilitiesKHR ca;
    vkGetPhysicalDeviceSurfaceCapabilitiesKHR(pd, sf, &ca);
    uint32_t fn = 32;
    vkGetPhysicalDeviceSurfaceFormatsKHR(pd, sf, &fn, fm);
    SAG("surface %ux%u, %u Formate, erstes %d, support %u\n", ca.currentExtent.width, ca.currentExtent.height, fn, fn ? fm[0].format : 0, geht);
    VkAttachmentDescription at = { .format = fm[0].format, .samples = 1, .loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR, .storeOp = VK_ATTACHMENT_STORE_OP_STORE,
        .stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE, .stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE, .finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR };
    VkAttachmentReference ar = { 0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL };
    VkSubpassDescription sd = { .pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS, .colorAttachmentCount = 1, .pColorAttachments = &ar };
    VkSubpassDependency dp = { VK_SUBPASS_EXTERNAL, 0, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, 0, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 0 };
    VkRenderPassCreateInfo rc = { .sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, .attachmentCount = 1, .pAttachments = &at, .subpassCount = 1, .pSubpasses = &sd, .dependencyCount = 1, .pDependencies = &dp };
    vkCreateRenderPass(dev, &rc, NULL, &pass);
    VkSemaphoreCreateInfo se = { .sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO };
    for (int i = 0; i < 8; i++) vkCreateSemaphore(dev, &se, NULL, &fertig[i]);
    vkCreateSemaphore(dev, &se, NULL, &da);
    VkFenceCreateInfo fe = { .sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO, .flags = VK_FENCE_CREATE_SIGNALED_BIT };
    vkCreateFence(dev, &fe, NULL, &zaun);
    VkCommandPoolCreateInfo pc = { .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT };
    VkCommandPool pool;
    vkCreateCommandPool(dev, &pc, NULL, &pool);
    VkCommandBufferAllocateInfo ba = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = pool, .commandBufferCount = 1 };
    return vkAllocateCommandBuffers(dev, &ba, &befehl) ? 7 : kette_neu();
}

static VkResult zeige(void) {
    vkWaitForFences(dev, 1, &zaun, 1, UINT64_MAX);
    uint32_t i;
    VkResult r = vkAcquireNextImageKHR(dev, kette, 2000000000, art ? VK_NULL_HANDLE : da, VK_NULL_HANDLE, &i);
    if (r < 0) { SAG("bild holen %d\n", r); return r; }
    if (r == VK_TIMEOUT || r == VK_NOT_READY) return r;
    vkResetFences(dev, 1, &zaun);
    VkCommandBufferBeginInfo bi = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO };
    vkBeginCommandBuffer(befehl, &bi);
    VkClearValue schwarz = { 0 };
    VkRenderPassBeginInfo rb = { .sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, .renderPass = pass, .framebuffer = rahmen[i], .renderArea = { { 0, 0 }, { B, H } }, .clearValueCount = 1, .pClearValues = &schwarz };
    vkCmdBeginRenderPass(befehl, &rb, VK_SUBPASS_CONTENTS_INLINE);
    for (int k = 0; k < felder; k++) {
        Feld *f = &feld[k];
        VkClearAttachment c = { VK_IMAGE_ASPECT_COLOR_BIT, 0, { .color = { .float32 = { GetRValue(f->f) / 255.f, GetGValue(f->f) / 255.f, GetBValue(f->f) / 255.f, 1 } } } };
        VkClearRect q = { { { f->x, f->y }, { f->b, f->h } }, 0, 1 };
        vkCmdClearAttachments(befehl, 1, &c, 1, &q);
    }
    vkCmdEndRenderPass(befehl);
    vkEndCommandBuffer(befehl);
    VkPipelineStageFlags st = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    VkSubmitInfo si = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .waitSemaphoreCount = !art, .pWaitSemaphores = &da, .pWaitDstStageMask = &st, .commandBufferCount = 1, .pCommandBuffers = &befehl,
        .signalSemaphoreCount = !art, .pSignalSemaphores = &fertig[i] };
    vkQueueSubmit(reihe, 1, &si, zaun);
    if (art) vkQueueWaitIdle(reihe);
    VkPresentInfoKHR pi = { .sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR, .waitSemaphoreCount = !art, .pWaitSemaphores = &fertig[i], .swapchainCount = 1, .pSwapchains = &kette, .pImageIndices = &i };
    return vkQueuePresentKHR(reihe, &pi);
}

int WINAPI WinMain(HINSTANCE ich, HINSTANCE a, LPSTR b, int c) {
    (void)a; (void)b; (void)c;
    static char exe[MAX_PATH];
    GetModuleFileNameA(NULL, exe, MAX_PATH);
    static char selbst[MAX_PATH];
    strcpy(selbst, exe);
    const char *f = strstr(GetCommandLineA(), "-fehler ");
    if (f) return fehler(atoi(f + 8));
    B = GetSystemMetrics(SM_CXSCREEN);
    H = GetSystemMetrics(SM_CYSCREEN);
    if (strstr(GetCommandLineA(), "-halbtot")) {
        CreateThread(NULL, 0, startbild, NULL, 0, NULL);
        Sleep(13000);
        AddVectoredExceptionHandler(1, hinweg);
        __asm__ volatile(".byte 0x48, 0x8b, 0x04, 0x25, 0x34, 0x12, 0, 0" ::: "rax");
        ExitThread(3);
    }
    strcpy(strrchr(exe, '\\') + 1, "protokoll.txt");
    protokoll = fopen(exe, "a");
    if (!protokoll) return 1;
    SAG("start %dx%d\n", B, H);
    strcpy(strrchr(exe, '\\') + 1, "aussen.txt");
    innen = GetFileAttributesA(exe) == INVALID_FILE_ATTRIBUTES;
    SAG("anzeigen %s\n", innen ? "innen" : "aussen");
    /* Für die Prüfung des Starts: einmal schwarz bleiben oder sich gleich wieder beenden */
    strcpy(strrchr(exe, '\\') + 1, "ende.txt");
    if (DeleteFileA(exe)) { SAG("endet sofort\n"); return 0; }
    strcpy(strrchr(exe, '\\') + 1, "halbtot.txt");
    if (DeleteFileA(exe)) { SAG("stirbt halb\n"); halbtot(selbst); return 0; }
    strcpy(strrchr(exe, '\\') + 1, "schwarz.txt");
    int schwarz = DeleteFileA(exe);
    if (schwarz) SAG("bleibt schwarz\n");
    einstellungen();
    unreal();
    reparieren();
    fehler_alle(selbst);
    WNDCLASSW k = { .lpfnWndProc = ereignis, .hInstance = ich, .lpszClassName = L"Probe", .hCursor = LoadCursor(NULL, IDC_ARROW) };
    RegisterClassW(&k);
    fenster = CreateWindowExW(0, L"Probe", L"Probe", WS_POPUP | WS_VISIBLE, 0, 0, B, H, NULL, NULL, ich, NULL);
    SetForegroundWindow(fenster);

    /* nur zur Auskunft: Kann DXVK hier Direct3D 11? */
    HMODULE d3d = LoadLibraryA("d3d11.dll");
    PFN_D3D11_CREATE_DEVICE mach = d3d ? (PFN_D3D11_CREATE_DEVICE)(void *)GetProcAddress(d3d, "D3D11CreateDevice") : NULL;
    if (mach) SAG("d3d11 %08lx\n", (unsigned long)mach(NULL, D3D_DRIVER_TYPE_HARDWARE, NULL, 0, NULL, 0, D3D11_SDK_VERSION, NULL, NULL, NULL));

    int vk = strstr(GetCommandLineA(), "-gdi") ? 99 : vulkan(ich);
    SAG("ausgabe %s %d\n", vk ? "gdi" : "vulkan", vk);
    HBITMAP puffer = NULL;
    HDC speicher = NULL;
    DWORD gesagt = GetTickCount();
    int bilder = 0, seit = 0;
    for (MSG m;;) {
        while (PeekMessageW(&m, NULL, 0, 0, PM_REMOVE)) {
            if (m.message == WM_QUIT) { SAG("ende\n"); return 0; }
            TranslateMessage(&m);
            DispatchMessageW(&m);
        }
        controller();
        bild(bilder);
        if (schwarz) felder = 0;
        if (!vk) {
            VkResult r = zeige();
            if (r < 0) {
                SAG("present %d, Art %d\n", r, art);
                if (art++ || kette_neu()) {
                    SAG("ausgabe gdi 98\n");
                    vk = 98;
                    umbau = 1;
                    DestroyWindow(fenster);
                    umbau = 0;
                    fenster = CreateWindowExW(0, L"Probe", L"Probe", WS_POPUP | WS_VISIBLE, 0, 0, B, H, NULL, NULL, ich, NULL);
                    SetForegroundWindow(fenster);
                }
            }
        } else {
            HDC dc = GetDC(fenster);
            if (!puffer) { puffer = CreateCompatibleBitmap(dc, B, H); speicher = CreateCompatibleDC(dc); SelectObject(speicher, puffer); }
            RECT alles = { 0, 0, B, H };
            FillRect(speicher, &alles, GetStockObject(BLACK_BRUSH));
            for (int i = 0; i < felder; i++) { RECT q = { feld[i].x, feld[i].y, feld[i].x + feld[i].b, feld[i].y + feld[i].h }; SetBkColor(speicher, feld[i].f); ExtTextOutA(speicher, 0, 0, ETO_OPAQUE, &q, NULL, 0, NULL); }
            BitBlt(dc, 0, 0, B, H, speicher, 0, 0, SRCCOPY);
            ReleaseDC(fenster, dc);
            Sleep(12);
        }
        bilder++;
        seit++;
        DWORD jetzt = GetTickCount();
        if (jetzt - gesagt >= 5000) {
            SAG("bilder %d, %.1f je Sekunde\n", bilder, seit * 1000.0 / (jetzt - gesagt));
            gesagt = jetzt;
            seit = 0;
        }
    }
}
