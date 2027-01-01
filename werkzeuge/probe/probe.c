/* Winziges Windows-Programm nur für die automatische Prüfung: Öffnet ein Fenster, zeichnet laufend Bilder und schreibt mit,
   was ankommt (Tasten, Maus, Einstellungen). Übersetzt mit mingw-w64, läuft also wirklich durch den Windows-Teil der App. */
#define COBJMACROS
#include <windows.h>
#include <d3d11.h>
#include <stdio.h>

static FILE *protokoll;
static int mauswege;
#define SAG(...) (fprintf(protokoll, __VA_ARGS__), fflush(protokoll))

static LRESULT CALLBACK fenster(HWND h, UINT m, WPARAM w, LPARAM l) {
    switch (m) {
    case WM_KEYDOWN: SAG("taste %d\n", (int)w); break;
    case WM_CHAR: SAG("zeichen %d\n", (int)w); break;
    case WM_LBUTTONDOWN: SAG("links %d %d\n", LOWORD(l), HIWORD(l)); break;
    case WM_RBUTTONDOWN: SAG("rechts %d %d\n", LOWORD(l), HIWORD(l)); break;
    case WM_MOUSEMOVE: if (mauswege++ < 5) SAG("maus %d %d\n", LOWORD(l), HIWORD(l)); break;
    case WM_DESTROY: PostQuitMessage(0); return 0;
    }
    return DefWindowProcW(h, m, w, l);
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

int WINAPI WinMain(HINSTANCE ich, HINSTANCE a, LPSTR b, int c) {
    (void)a; (void)b; (void)c;
    char exe[MAX_PATH];
    GetModuleFileNameA(NULL, exe, MAX_PATH);
    strcpy(strrchr(exe, '\\') + 1, "protokoll.txt");
    protokoll = fopen(exe, "a");
    if (!protokoll) return 1;
    int breit = GetSystemMetrics(SM_CXSCREEN), hoch = GetSystemMetrics(SM_CYSCREEN);
    SAG("start %dx%d\n", breit, hoch);
    einstellungen();
    WNDCLASSW k = { .lpfnWndProc = fenster, .hInstance = ich, .lpszClassName = L"Probe", .hCursor = LoadCursor(NULL, IDC_ARROW) };
    RegisterClassW(&k);
    HWND h = CreateWindowExW(0, L"Probe", L"Probe", WS_POPUP | WS_VISIBLE, 0, 0, breit, hoch, NULL, NULL, ich, NULL);
    SetForegroundWindow(h);

    /* zuerst Direct3D 11 wie ein richtiges Spiel, sonst einfache Zeichenbefehle */
    IDXGISwapChain *kette = NULL;
    ID3D11Device *geraet = NULL;
    ID3D11DeviceContext *ctx = NULL;
    ID3D11RenderTargetView *ziel = NULL;
    HMODULE d3d = strstr(GetCommandLineA(), "-gdi") ? NULL : LoadLibraryA("d3d11.dll");
    PFN_D3D11_CREATE_DEVICE_AND_SWAP_CHAIN mach = d3d ? (PFN_D3D11_CREATE_DEVICE_AND_SWAP_CHAIN)(void *)GetProcAddress(d3d, "D3D11CreateDeviceAndSwapChain") : NULL;
    if (mach) {
        DXGI_SWAP_CHAIN_DESC d = { .BufferDesc = { breit, hoch, { 60, 1 }, DXGI_FORMAT_R8G8B8A8_UNORM }, .SampleDesc = { 1, 0 },
            .BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT, .BufferCount = 2, .OutputWindow = h, .Windowed = TRUE, .SwapEffect = DXGI_SWAP_EFFECT_DISCARD };
        HRESULT r = mach(NULL, D3D_DRIVER_TYPE_HARDWARE, NULL, 0, NULL, 0, D3D11_SDK_VERSION, &d, &kette, &geraet, NULL, &ctx);
        SAG("d3d11 %08lx\n", (unsigned long)r);
        if (SUCCEEDED(r)) {
            ID3D11Texture2D *bild = NULL;
            IDXGISwapChain_GetBuffer(kette, 0, &IID_ID3D11Texture2D, (void **)&bild);
            ID3D11Device_CreateRenderTargetView(geraet, (ID3D11Resource *)bild, NULL, &ziel);
        }
    } else SAG("d3d11 fehlt\n");

    DWORD beginn = GetTickCount(), gesagt = beginn;
    int bilder = 0, seit = 0;
    for (MSG m;;) {
        while (PeekMessageW(&m, NULL, 0, 0, PM_REMOVE)) {
            if (m.message == WM_QUIT) { SAG("ende\n"); return 0; }
            TranslateMessage(&m);
            DispatchMessageW(&m);
        }
        float t = (bilder % 120) / 120.0f;
        if (ziel) {
            float farbe[4] = { 0.1f + 0.5f * t, 0.05f, 0.15f, 1 };
            ID3D11DeviceContext_ClearRenderTargetView(ctx, ziel, farbe);
            HRESULT r = IDXGISwapChain_Present(kette, 0, 0);
            if (FAILED(r)) SAG("present %08lx\n", (unsigned long)r);
        } else {
            HDC dc = GetDC(h);
            RECT alles = { 0, 0, breit, hoch }, kasten = { (LONG)(t * (breit - 200)), hoch / 2 - 60, (LONG)(t * (breit - 200)) + 200, hoch / 2 + 60 };
            HBRUSH q = CreateSolidBrush(RGB(60 + (int)(120 * t), 12, 40)), p = CreateSolidBrush(RGB(127, 231, 220));
            FillRect(dc, &alles, q);
            FillRect(dc, &kasten, p);
            DeleteObject(q);
            DeleteObject(p);
            char s[80];
            int n = snprintf(s, sizeof s, "Windows-Programm, Bild %d", bilder);
            SetBkMode(dc, TRANSPARENT);
            SetTextColor(dc, RGB(255, 255, 255));
            TextOutA(dc, 60, 60, s, n);
            ReleaseDC(h, dc);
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
