/* Testspiel nur für die automatische Prüfung, übersetzt mit mingw-w64. Es läuft also wirklich durch den Windows-Teil der App.
   Aufgebaut ist es wie Code Vein: Spielwelt im Format 16:9, Item und Lebensbalken links unten, Gaben rechts unten, Minikarte rechts oben. Start
   öffnet das Menü mit der Karte, View ein Schnellmenü. Liegt innen.txt neben der EXE, bleiben die Anzeigen im mittleren Bild statt in den Rändern.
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
        if (menue && mx < B / 2) { wahl = (my - H / 4) / (H / 12); SAG("menuepunkt %d\n", wahl); }
        if (schnell) SAG("schnellfeld %d\n", (mx - B / 4) / (B / 16) + 8 * ((my - H / 2) / (B / 16)));
        break;
    case WM_RBUTTONDOWN: SAG("rechts %d %d\n", LOWORD(l), HIWORD(l)); break;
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
static const char *SCHRIFT = "ABCDEFGHIKLMNOPRSTUVW0123456789";
static const unsigned char GLYPHE[][7] = {
    {14,17,17,31,17,17,17},{30,17,17,30,17,17,30},{14,17,16,16,16,17,14},{30,17,17,17,17,17,30},{31,16,16,30,16,16,31},{31,16,16,30,16,16,16},{14,17,16,23,17,17,14},
    {17,17,17,31,17,17,17},{14,4,4,4,4,4,14},{17,18,20,24,20,18,17},{16,16,16,16,16,16,31},{17,27,21,21,17,17,17},{17,25,21,19,17,17,17},{14,17,17,17,17,17,14},
    {30,17,17,30,16,16,16},{30,17,17,30,20,18,17},{15,16,16,14,1,1,30},{31,4,4,4,4,4,4},{17,17,17,17,17,17,14},{17,17,17,17,17,10,4},{17,17,17,21,21,27,17},
    {14,17,19,21,25,17,14},{4,12,4,4,4,4,14},{14,17,1,6,8,16,31},{30,1,1,14,1,1,30},{2,6,10,18,31,2,2},{31,16,30,1,1,17,14},{14,16,16,30,17,17,14},{31,1,2,4,8,8,8},{14,17,17,14,17,17,14},{14,17,17,15,1,1,14} };
static void T(int x, int y, int g, const char *s, COLORREF f) {
    for (; *s; s++, x += 6 * g) {
        const char *p = strchr(SCHRIFT, *s);
        if (p) for (int z = 0; z < 7; z++) for (int k = 0; k < 5; k++) if (GLYPHE[p - SCHRIFT][z] >> (4 - k) & 1) R(x + k * g, y + z * g, g, g, f);
    }
}

static void bild(int n) {
    felder = 0;
    int w = B, h = B * 9 / 16, o = (H - h) / 2;
    char s[40];
    if (o < 0) { o = 0; h = H; }
    /* Spielwelt in der Mitte: Himmel, Ruinen, Boden, eine Figur */
    for (int i = 0; i < 12; i++) R(0, o + i * h / 16, w, h / 16 + 1, RGB(40 + 14 * i, 26 + 9 * i, 30 + 3 * i));
    for (int i = 0; i < 9; i++) { int t = h / 5 + (i * 7919) % (h / 3); R(i * w / 8 - (n / 3) % (w / 8), o + h * 3 / 4 - t, w / 14, t, RGB(38, 26, 24)); }
    R(0, o + h * 3 / 4, w, h - h * 3 / 4, RGB(58, 40, 32));
    int fx = w / 2 + (int)(w / 9.0 * ((n % 240) < 120 ? (n % 240) / 60.0 - 1 : 3 - (n % 240) / 60.0));
    R(fx - 14, o + h * 3 / 4 - 70, 28, 80, RGB(16, 16, 20));
    R(fx - 11, o + h * 3 / 4 - 92, 22, 24, RGB(214, 178, 150));
    R(fx + 14, o + h * 3 / 4 - 50, 60, 6, RGB(190, 30, 50));
    if (menue) {                                                     /* Menü über dem ganzen Bild, rechts darin die Karte des Gebiets */
        static const char *P[] = { "INVENTAR", "STATUS", "BLUTCODE", "WAFFEN", "SYSTEM", "TITEL" };
        R(0, o, w, h, RGB(14, 12, 18));
        T(w / 16, H / 4 - H / 12, 7, "MENUE", RGB(240, 240, 240));
        for (int i = 0; i < 6; i++) { R(w / 16, H / 4 + i * H / 12, w / 3, H / 12 - 8, i == wahl ? RGB(150, 24, 44) : RGB(24, 110, 120)); T(w / 16 + 18, H / 4 + i * H / 12 + 16, 5, P[i], RGB(235, 235, 235)); }
        for (int i = 0; i < 14; i++) R(w / 2 + (i * 5231) % (w * 2 / 5), o + h / 8 + (i * 3571) % (h * 2 / 3), w / 12, h / 14, RGB(200, 130, 30));
        R(mx - 5, my - 5, 11, 11, RGB(255, 220, 90));
        return;
    }
    if (schnell) for (int i = 0; i < 16; i++) R(B / 4 + i % 8 * B / 16, H / 2 + i / 8 * B / 16, B / 16 - 6, B / 16 - 6, RGB(210, 120, 170));
    /* Anzeigen in den Ecken, Größe nach der kürzeren Bildseite wie bei Unreal */
    int l = 0, u = innen ? o + h : H, t = innen ? o : 0;
    double g = (innen ? h : B < H ? B : H) / 1080.0;
#define G(v) ((int)((v) * g))
    static const COLORREF I[] = { RGB(214, 60, 60), RGB(70, 170, 90), RGB(80, 130, 230), RGB(230, 180, 60) };
    R(l + G(48), u - G(276), G(132), G(132), RGB(54, 50, 62));
    R(l + G(64), u - G(260), G(100), G(100), I[item - 1]);
    snprintf(s, sizeof s, "ITEM %d", item); T(l + G(200), u - G(240), G(5), s, RGB(230, 230, 230));
    snprintf(s, sizeof s, "BENUTZT %d", benutzt); T(l + G(200), u - G(190), G(4), s, RGB(180, 180, 180));
    R(l + G(48), u - G(120), G(360), G(14), RGB(60, 60, 60)); R(l + G(48), u - G(120), G(200 + (n / 2) % 150), G(14), RGB(240, 240, 240));
    R(l + G(48), u - G(96), G(480), G(24), RGB(60, 16, 22)); R(l + G(48), u - G(96), G(360 + (n / 10) % 110), G(24), RGB(200, 34, 52));
    T(l + G(48), u - G(60), G(4), "LEBEN", RGB(220, 220, 220));
    for (int i = 0; i < 4; i++) { static const int X[] = { 226, 262, 190, 226 }, Y[] = { 156, 120, 120, 84 }; R(w - G(X[i] + 16), u - G(Y[i] + 16), G(32), G(32), RGB(170, 60, 200)); }
    T(w - G(430), u - G(124), G(5), "16 16", RGB(235, 235, 235));
    R(w - G(290), t + G(24), G(260), G(250), RGB(26, 32, 40)); R(w - G(230), t + G(80), G(110), G(30), RGB(90, 110, 124)); R(w - G(150), t + G(90), G(30), G(130), RGB(90, 110, 124));
    R(w - G(140) + G((n / 8) % 12), t + G(150), G(18), G(18), RGB(255, 210, 70));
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
    strcpy(strrchr(exe, '\\') + 1, "protokoll.txt");
    protokoll = fopen(exe, "a");
    if (!protokoll) return 1;
    B = GetSystemMetrics(SM_CXSCREEN);
    H = GetSystemMetrics(SM_CYSCREEN);
    SAG("start %dx%d\n", B, H);
    strcpy(strrchr(exe, '\\') + 1, "innen.txt");
    innen = GetFileAttributesA(exe) != INVALID_FILE_ATTRIBUTES;
    SAG("anzeigen %s\n", innen ? "innen" : "aussen");
    einstellungen();
    unreal();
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
