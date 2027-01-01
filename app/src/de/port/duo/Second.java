package de.port.duo;

import android.app.Activity;
import android.app.Application;
import android.app.Presentation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/**
 * Das Menü auf dem zweiten Bildschirm. Es folgt der Aktivität, die gerade auf dem ersten zu sehen ist: erst der Startseite, dann dem Spiel.
 * Sein Fenster nimmt keinen Tastenfokus an, deshalb bleibt der Controller immer beim Spiel. Berührungen kommen trotzdem an.
 * Keine Lambdas in diesem Paket: Der Code wird mit dx übersetzt und in eine fertige APK gelegt.
 */
final class Second implements Application.ActivityLifecycleCallbacks, DisplayManager.DisplayListener {
    static final String TAG = "PortDuo", MAIN = "app.gamenative.MainActivity";
    static final Handler ui = new Handler(Looper.getMainLooper());
    private static Second it;

    private final DisplayManager displays;
    private Activity owner, main;
    private Presentation window;
    private Pane pane;
    private Cover cover;

    static void install(Application a) {
        it = new Second(a);
        a.registerActivityLifecycleCallbacks(it);
        it.displays.registerDisplayListener(it, ui);
    }

    private Second(Context c) { displays = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE); }

    /** Die Aktivität im Vordergrund oder null. */
    static Activity owner() { return it == null ? null : it.owner; }
    /** Ist die Oberfläche der Laufzeit gerade offen? */
    static Activity main() { return it == null ? null : it.main; }
    static boolean shown() { return it != null && it.window != null; }

    private static boolean ours(Activity a) { return a instanceof HomeActivity || MAIN.equals(a.getClass().getName()); }

    @Override public void onActivityCreated(Activity a, Bundle b) { if (MAIN.equals(a.getClass().getName())) main = a; }
    @Override public void onActivityResumed(Activity a) {
        if (!ours(a)) return;
        if (owner != a) { close(); owner = a; }
        show();
        if (a == main && Engine.starting != null && cover == null) cover = new Cover(a);
    }
    @Override public void onActivityStopped(Activity a) { if (a == owner) close(); }
    @Override public void onActivityDestroyed(Activity a) {
        if (a == main) { main = null; Engine.starting = null; if (cover != null) { cover.close(); } }
        if (a == owner) { close(); owner = null; }
        if (cover != null && cover.closed()) cover = null;
    }
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}

    static void coverGone() { if (it != null) it.cover = null; }

    @Override public void onDisplayAdded(int id) { show(); tell(); }
    @Override public void onDisplayRemoved(int id) { if (window != null && window.getDisplay().getDisplayId() == id) close(); tell(); }
    @Override public void onDisplayChanged(int id) {}
    private void tell() { if (owner instanceof HomeActivity) ((HomeActivity) owner).screens(); }

    /** Ein Bildschirm, den Android für Zweitanzeigen anbietet, aber nie der, auf dem die Aktivität selbst läuft. */
    static Display other(Activity a) {
        if (it == null || a == null) return null;
        int mine = a.getWindowManager().getDefaultDisplay().getDisplayId();
        for (Display d : it.displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION))
            if (d.getDisplayId() != mine && !"HiddenDisplay".equals(d.getName())) return d;
        // Läuft die App auf dem unteren Bildschirm, ist der obere der Hauptbildschirm und steht nicht in dieser Liste
        Display top = it.displays.getDisplay(Display.DEFAULT_DISPLAY);
        return mine != Display.DEFAULT_DISPLAY ? top : null;
    }

    private void show() {
        if (window != null || owner == null || owner.isFinishing()) return;
        Display d = other(owner);
        if (d == null) return;
        try {
            Presentation p = new Presentation(owner, d, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            Window w = p.getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
            if (pane == null) pane = new Pane(p.getContext(), "unten");
            pane.attach(p.getContext());
            full(pane.web);
            p.setContentView(pane.web);
            p.setCancelable(false);
            p.show();
            window = p;
            pane.visible(true);
        } catch (RuntimeException e) {
            Log.w(TAG, "zweiter Bildschirm nicht verfügbar", e);
            window = null;
        }
    }

    private void close() {
        if (window == null) return;
        pane.visible(false);
        pane.detach();
        try { window.dismiss(); } catch (RuntimeException e) { Log.w(TAG, "schließen", e); }
        window = null;
    }

    static void full(View v) {
        v.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
}
