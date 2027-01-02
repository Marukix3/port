package de.port.duo;

import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.hardware.HardwareBuffer;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import app.gamenative.PluviaApp;
import com.winlator.renderer.VulkanRenderer;
import com.winlator.widget.FrameRating;
import com.winlator.widget.XServerRendererView;
import com.winlator.xserver.Drawable;
import com.winlator.xserver.ScreenInfo;
import com.winlator.xserver.Window;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;

/**
 * Teilt das laufende Spiel auf beide Bildschirme auf. Das Spiel rendert ein höheres Bild, als oben hineinpasst. Oben ist nur die Mitte zu sehen,
 * die Anzeigen am Rand erscheinen unten. Dafür schreibt eine zweite Ausgabe der Laufzeit jedes Spielbild in einen ImageReader, und der untere
 * Bildschirm zeichnet Ausschnitte daraus. Alles bleibt auf dem Grafikchip, und nichts davon ist nachgemalt.
 */
final class Split implements ImageReader.OnImageAvailableListener {
    private static final int TICK = 33;                             // unten reichen 30 Bilder je Sekunde
    private static Field handle, lock;
    private static Method transform, destroy;
    static {
        try {
            (handle = VulkanRenderer.class.getDeclaredField("nativeHandle")).setAccessible(true);
            (lock = VulkanRenderer.class.getDeclaredField("lock")).setAccessible(true);
            (transform = VulkanRenderer.class.getDeclaredMethod("nativeSetTransform", long.class, float.class, float.class, float.class, float.class)).setAccessible(true);
            (destroy = VulkanRenderer.class.getDeclaredMethod("nativeDestroy", long.class)).setAccessible(true);
        } catch (ReflectiveOperationException e) { Log.w(Second.TAG, "Bildausgabe hat sich geändert", e); transform = null; }
    }

    /** Gibt jedes Spielbild an beide Ausgaben weiter. Für den Rest der Laufzeit verhält es sich wie die obere. */
    private static final class Tap extends VulkanRenderer {
        final VulkanRenderer top;
        volatile boolean awake = true;
        private long last;
        Tap(VulkanRenderer top, XServer x) { super(top.xServerView, x); this.top = top; }
        private boolean due() {
            long now = SystemClock.uptimeMillis();
            if (!awake || now - last < TICK - 4) return false;
            last = now;
            return true;
        }
        @Override public void onUpdateWindowContentDirect(Window w, Drawable p, short x, short y) {
            top.onUpdateWindowContentDirect(w, p, x, y);
            if (due()) super.onUpdateWindowContentDirect(w, p, x, y);
        }
        @Override public void onUpdateWindowContent(Window w) { if (due()) super.onUpdateWindowContent(w); }
        @Override public XServerRendererView getRendererView() { return top.getRendererView(); }
        @Override public boolean isFullscreen() { return top.isFullscreen(); }
        @Override public void setCursorVisible(boolean v) { top.setCursorVisible(v); }
        @Override public void setFrameRating(FrameRating r) { top.setFrameRating(r); }
        @Override public void setOnFrameRenderedListener(Runnable r) { top.setOnFrameRenderedListener(r); }
        @Override public void setForceFullscreenWMClass(String s) { top.setForceFullscreenWMClass(s); }
        @Override public void setUnviewableWMClasses(String... s) { top.setUnviewableWMClasses(s); super.setUnviewableWMClasses(s); }
    }

    /** Die Aufteilung des Spiels, das gerade läuft, oder null. */
    static Split now;

    private final XServer x;
    private final VulkanRenderer top;
    private final Tap tap;
    private final ImageReader reader;
    private final HandlerThread thread = new HandlerThread("duo-bild");
    private final ArrayDeque<Image> open = new ArrayDeque<>();
    /** Größe des ganzen Spielbilds. */
    final int w, h;
    private volatile Bitmap picture;
    volatile int frames;

    private Split(VulkanRenderer top, XServer x) {
        this.top = top;
        this.x = x;
        w = x.screenInfo.width;
        h = x.screenInfo.height;
        thread.start();
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 5, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE);
        reader.setOnImageAvailableListener(this, new Handler(thread.getLooper()));
        tap = new Tap(top, x);
        tap.onSurfaceCreated(reader.getSurface());
        tap.onSurfaceChanged(w, h);
        x.setRenderer(tap);
    }

    /** Läuft regelmäßig auf dem Hauptfaden: schaltet die Aufteilung mit dem Spiel ein und aus und hält den Zuschnitt oben fest. */
    static void check(boolean playing) {
        XServerRendererView v = playing && transform != null && Build.VERSION.SDK_INT >= 29 ? PluviaApp.Companion.getXServerView$app_legacyRelease() : null;
        VulkanRenderer r = v != null && v.getRenderer() instanceof VulkanRenderer ? (VulkanRenderer) v.getRenderer() : null;
        if (now != null && (r == null || now.top != r || now.x != v.getxServer())) { now.close(); now = null; }
        if (now == null && r != null) {
            try { now = new Split(r, v.getxServer()); } catch (RuntimeException e) { Log.w(Second.TAG, "aufteilen", e); }
        }
        if (now != null) now.crop();
    }

    private void close() {
        x.setRenderer(top);
        x.windowManager.removeOnWindowModificationListener(tap);
        try {                                                       // die passende Methode fehlt in der fertigen Laufzeit
            Field f = x.pointer.getClass().getDeclaredField("onPointerMotionListeners");
            f.setAccessible(true);
            ((java.util.List<?>) f.get(x.pointer)).remove(tap);
        } catch (ReflectiveOperationException e) { Log.w(Second.TAG, "Zeiger", e); }
        picture = null;
        final Tap t = tap;
        // Der native Teil wartet beim Abbauen auf die Grafik, das darf den Hauptfaden nicht aufhalten
        new Thread(new Runnable() { @Override public void run() {
            try {
                t.onSurfaceDestroyed();
                synchronized (lock.get(t)) {
                    long n = handle.getLong(t);
                    handle.setLong(t, 0);
                    if (n != 0) destroy.invoke(t, n);
                }
            } catch (ReflectiveOperationException e) { Log.w(Second.TAG, "abbauen", e); }
            synchronized (open) { while (!open.isEmpty()) open.poll().close(); }
            reader.close();
            thread.quitSafely();
        } }, "duo-abbauen").start();
    }

    /** Unten wird gerade nichts aus dem Spiel gezeigt: Dann spart die zweite Ausgabe ihre Arbeit. */
    void awake(boolean on) { tap.awake = on; }

    @Override public void onImageAvailable(ImageReader r) {
        Image i;
        try { i = r.acquireLatestImage(); } catch (IllegalStateException e) { return; }
        if (i == null) return;
        Bitmap b = null;
        try {
            if (Build.VERSION.SDK_INT >= 33) i.getFence().await(java.time.Duration.ofMillis(100));
            HardwareBuffer hb = i.getHardwareBuffer();
            if (hb != null) { b = Bitmap.wrapHardwareBuffer(hb, null); hb.close(); }
        } catch (java.io.IOException | RuntimeException e) { Log.w(Second.TAG, "Spielbild", e); }
        if (b == null) { i.close(); return; }
        synchronized (open) {                                       // die letzten Bilder bleiben offen, bis sie sicher gezeichnet sind
            picture = b;
            open.add(i);
            while (open.size() > 3) open.poll().close();
        }
        frames++;
        Second.redraw();
    }

    /** Das neueste Spielbild. Es gehört dem Grafikchip, zum Auslesen braucht es copy(). */
    Bitmap picture() { return picture; }

    // ---- Wo liegt was? Angaben in Bildpunkten des Spiels

    /** Der Bereich, in den das Spiel zeichnet. Manche Spiele öffnen ein kleineres Fenster, als der Bildschirm groß ist. */
    RectF game() {
        ScreenInfo e = x.getEffectiveScreenInfo();
        RectF best = new RectF(0, 0, e.width, e.height);
        try (XLock l = x.lock(XServer.Lockable.WINDOW_MANAGER)) {
            Window g = largest(x.windowManager.rootWindow, null);
            if (g != null) {
                RectF r = new RectF(g.getRootX(), g.getRootY(), g.getRootX() + g.getContent().width, g.getRootY() + g.getContent().height);
                if (r.intersect(best) && r.width() * r.height() > best.width() * best.height() / 5) return r;
            }
        }
        return best;
    }
    /** Welchen Teil des Bildschirms füllt das größte Fenster des Spiels? Ohne Fenster 0. */
    static float share() {
        XServer x = Engine.server();
        if (x == null) return 0;
        try (XLock l = x.lock(XServer.Lockable.WINDOW_MANAGER)) {
            Window g = largest(x.windowManager.rootWindow, null);
            return g == null ? 0 : (float) g.getContent().width * g.getContent().height / (x.screenInfo.width * x.screenInfo.height);
        }
    }
    /** Die offenen Fenster mit Programm und Größe, für den Bericht. */
    static String windows() {
        XServer x = Engine.server();
        StringBuilder s = new StringBuilder();
        if (x != null) try (XLock l = x.lock(XServer.Lockable.WINDOW_MANAGER)) { list(x.windowManager.rootWindow, s); }
        return s.length() == 0 ? "keine" : s.toString();
    }
    private static void list(Window w, StringBuilder s) {
        for (Object o : w.getChildren()) {
            Window c = (Window) o;
            Drawable d = c.getContent();
            if (c.attributes.isMapped() && d != null && d.width > 60 && s.length() < 400) s.append(s.length() == 0 ? "" : ", ").append(c.getClassName()).append(" \"").append(c.getName()).append("\" ").append(d.width).append("x").append(d.height);
            list(c, s);
        }
    }
    private static Window largest(Window w, Window best) {
        for (Object o : w.getChildren()) {
            Window c = (Window) o;
            if (!c.attributes.isMapped()) continue;
            Drawable d = c.getContent();
            if (d != null && !c.getClassName().toLowerCase(java.util.Locale.ROOT).contains("explorer") && d.width >= 320 && d.height >= 200
                && (best == null || d.width * d.height > best.getContent().width * best.getContent().height)) best = c;
            best = largest(c, best);
        }
        return best;
    }
    /** Der Teil des Spiels, der oben zu sehen ist: bei einem hohen Bild die Mitte im Format 16:9. */
    static RectF scene(RectF game) {
        float t = game.width() * 9 / 16;
        if (game.height() < t * 1.08f) return game;
        float y = game.centerY() - t / 2;
        return new RectF(game.left, y, game.right, y + t);
    }

    private void crop() {
        int sw = top.surfaceWidth, sh = top.surfaceHeight;
        if (sw <= 0 || sh <= 0) return;
        RectF r = scene(game());
        float a = (float) sw / sh, b = r.width() / r.height(), fx = b > a ? 1 : b / a, fy = b > a ? a / b : 1;
        float sx = w / r.width() * fx, sy = h / r.height() * fy;
        try {
            synchronized (lock.get(top)) {
                long n = handle.getLong(top);
                if (n != 0) transform.invoke(top, n, -r.left * sx + w * (1 - fx) / 2, -r.top * sy + h * (1 - fy) / 2, sx, sy);
            }
        } catch (ReflectiveOperationException e) { Log.w(Second.TAG, "zuschneiden", e); transform = null; }
    }

    /** Rechnet einen Bereich des Spiels in Bildpunkte von picture() um. */
    RectF inPicture(RectF r) {
        ScreenInfo e = x.getEffectiveScreenInfo();
        float k = Math.min((float) w / e.width, (float) h / e.height), ox = (w - e.width * k) / 2, oy = (h - e.height * k) / 2;
        return new RectF(ox + r.left * k, oy + r.top * k, ox + r.right * k, oy + r.bottom * k);
    }
}
