/* Nur für die Prüfung auf einem Rechner ohne Grafikchip, nicht Teil der App.
   Der Software-Grafiktreiber von Android 13 kennt das Bildformat BGRA nicht, in dem Windows-Programme ihre Vulkan-Bilder übergeben. Echte
   Grafikchips können es, und SwiftShader kann es seit Mai 2025 auch. Diese Bibliothek sitzt zwischen dem Treiber und libnativewindow und
   meldet ihm solche Bilder als RGBA. Die Farben stimmen trotzdem, weil beide Seiten ihr Vulkan-Bild selbst als BGRA anlegen. */
typedef struct { unsigned width, height, layers, format; unsigned long usage; unsigned stride, rfu0; unsigned long rfu1; } Desc;
void *dlopen(const char *, int);
void *dlsym(void *, const char *);

static void *hole(const char *n) {
    static void *lib;
    if (!lib) lib = dlopen("libnativewindow.so", 2);
    return dlsym(lib, n);
}
void AHardwareBuffer_describe(const void *b, Desc *d) {
    static void (*echt)(const void *, Desc *);
    if (!echt) echt = hole("AHardwareBuffer_describe");
    echt(b, d);
    if (d->format == 5) d->format = 1;
}
int AHardwareBuffer_allocate(const Desc *d, void **b) {
    static int (*echt)(const Desc *, void **);
    Desc e = *d;
    if (!echt) echt = hole("AHardwareBuffer_allocate");
    if (!e.format) e.format = 5;
    return echt(&e, b);
}

/* Auch den Zeilenabstand nennt Android 13 für BGRA nicht. Echte Treiber kennen ihn aus ihrem eigenen Speicher, dieser fragt danach. */
typedef struct { unsigned count; struct { void *data; unsigned pixelStride, rowStride; } planes[4]; } Planes;
int AHardwareBuffer_lockPlanes(void *b, unsigned long usage, int fence, const void *rect, Planes *p) {
    static int (*echt)(void *, unsigned long, int, const void *, Planes *);
    Desc d;
    if (!echt) echt = hole("AHardwareBuffer_lockPlanes");
    int r = echt(b, usage, fence, rect, p);
    AHardwareBuffer_describe(b, &d);
    if (!r && d.format == 1 && !p->planes[0].rowStride) {
        p->planes[0].pixelStride = 4;
        p->planes[0].rowStride = d.stride * 4;
    }
    return r;
}
