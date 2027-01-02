package de.port.duo;

import android.app.Activity;
import android.app.Application;
import android.app.Presentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import org.json.JSONObject;

/**
 * Das Menü auf dem zweiten Bildschirm. Es folgt der Aktivität, die gerade auf dem ersten zu sehen ist: erst der Startseite, dann dem Spiel.
 * Tasten und Sticks reicht sein Fenster nach oben weiter. Nach einer Berührung unten liegt der Tastenfokus nämlich hier, und der AYN Thor kann
 * ihn sogar unten festhalten. (Diese Eigenheit des Thor hat das Projekt SilksongAndroid beschrieben.)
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
    private Below below;
    private boolean playing;
    private Cover cover;

    static void install(Application a) {
        it = new Second(a);
        a.registerActivityLifecycleCallbacks(it);
        it.displays.registerDisplayListener(it, ui);
        a.registerReceiver(new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) {
            String why = i.getStringExtra("reason");
            if (it.away && ("homekey".equals(why) || "recentapps".equals(why))) { it.back(); it.close(); }   // jemand ist ganz woanders hingegangen
        } }, new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS));
        ui.post(it.beat);
    }

    /** Oben hat die App selbst ein Fenster von Android geöffnet, zum Beispiel die Dateiauswahl. Dann bleibt der untere Bildschirm stehen und
     *  sagt, was oben zu tun ist. Sonst käme dort zum Vorschein, was vorher offen war, und das sähe wie ein Absturz aus. */
    private boolean away;
    static void away(String hint) {
        if (it == null || it.window == null) return;
        it.away = true;
        Pane.js("fremd(" + JSONObject.quote(hint) + ")");
    }
    private void back() { if (away) { away = false; Pane.js("fremd('')"); } }
    /** Holt die eigene Seite wieder nach vorn und schließt, was darüber liegt. */
    static void front() {
        Activity a = owner();
        if (a != null) a.startActivity(new Intent(a, a.getClass()).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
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
        if (a == main) watch(a);
        back();
        show();
        if (a == main && Engine.starting != null && cover == null) cover = new Cover(a);
    }
    @Override public void onActivityStopped(Activity a) { if (a == owner && !away) close(); }
    @Override public void onActivityDestroyed(Activity a) {
        if (a == main) { main = null; Engine.starting = null; if (cover != null) { cover.close(); } }
        if (a == owner) { close(); owner = null; Login.cancel(); }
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
        for (Display d : it.displays.getDisplays())
            if (d.getDisplayId() != mine && (d.getFlags() & Display.FLAG_PRIVATE) == 0 && !"HiddenDisplay".equals(d.getName())) return d;
        return null;
    }

    private void show() {
        if (window != null || owner == null || owner.isFinishing()) return;
        Display d = other(owner);
        if (d == null) return;
        try {
            Presentation p = new Presentation(owner, d, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            Window w = p.getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
            if (pane == null) pane = new Pane(p.getContext(), "unten");
            pane.attach(p.getContext());
            full(pane.web);
            if (below == null) below = new Below(p.getContext());
            FrameLayout box = new FrameLayout(p.getContext());
            box.addView(pane.web, new FrameLayout.LayoutParams(-1, -1));
            box.addView(below, new FrameLayout.LayoutParams(-1, -1));
            p.setContentView(box);
            p.setCancelable(false);
            w.setCallback(upwards(w.getCallback()));
            p.show();
            window = p;
            pane.visible(true);
            arrange();
        } catch (RuntimeException e) {
            Log.w(TAG, "zweiter Bildschirm nicht verfügbar", e);
            window = null;
        }
    }

    /** Gibt Tasten, Sticks und Trigger an die Aktivität auf dem oberen Bildschirm weiter, als wären sie dort angekommen. */
    private Window.Callback upwards(final Window.Callback here) {
        return (Window.Callback) Proxy.newProxyInstance(Window.Callback.class.getClassLoader(), new Class<?>[] { Window.Callback.class }, new InvocationHandler() {
            @Override public Object invoke(Object me, Method m, Object[] args) throws Throwable {
                String n = m.getName();
                boolean up = n.equals("dispatchKeyEvent") || n.equals("dispatchKeyShortcutEvent")
                    || n.equals("dispatchGenericMotionEvent") && (((MotionEvent) args[0]).getSource() & InputDevice.SOURCE_CLASS_POINTER) == 0;
                Window.Callback top = up && owner != null ? owner.getWindow().getCallback() : null;
                try { return m.invoke(top == null ? here : top, args); } catch (InvocationTargetException e) { throw e.getCause(); }
            }
        });
    }

    private void close() {
        if (window == null) return;
        pane.visible(false);
        pane.detach();
        if (below.getParent() != null) ((ViewGroup) below.getParent()).removeView(below);
        try { window.dismiss(); } catch (RuntimeException e) { Log.w(TAG, "schließen", e); }
        window = null;
    }

    // ---- Während ein Spiel läuft

    /** Alle halbe Sekunde: Läuft ein Spiel? Dann wird das Bild geteilt, und unten stehen seine Items, sein Menü und seine Karte. */
    private final Runnable beat = new Runnable() { @Override public void run() {
        ui.postDelayed(this, 500);
        String p = main == null ? "leer" : Engine.phase();
        Start.tick(p);
        signed(p);
        Login.tick(p);
        boolean load = p.equals("laden"), on = load || p.equals("spiel") || p.equals("pause");
        if (main != null && cover == null && Start.waiting() && !Start.visible() && (load || p.equals("boot"))) cover = new Cover(main);
        Split.check(on && !Start.single());
        if (on != playing) {
            playing = on;
            Crash.step(main == null ? Engine.app : main, on ? "spiel" : "");
            if (below != null) { if (on) below.use(Engine.game); else below.go(Below.ITEMS, null); }
            arrange();
        }
        if (load != loading) { loading = load; arrange(); }
        if (on && below != null) { paused(p.equals("pause")); if (!load) below.look(); }
    } };
    private boolean loading;                                        // das Spiel läuft, hat aber noch kein Bild gezeigt
    /**
     * Nach dem Anmelden bei Steam geht es von selbst zurück zur Startseite. Die Laufzeit trennt Steam, sobald ihre Oberfläche zugeht. Deshalb bleibt sie
     * offen, bis das Spiel in der Liste des Kontos steht, höchstens aber anderthalb Minuten.
     */
    private void signed(String phase) {
        if (!Engine.login) return;
        if (!phase.equals("laufzeit") || !Engine.signedIn()) { calm = 0; if (phase.equals("leer") && main == null && ++away0 > 10) Engine.login = false; return; }
        away0 = 0;
        if (++calm % 4 == 1 && !Engine.known) Engine.know();
        if (calm < 4 || !Engine.known && calm < 180) return;        // auch wenn es schnell geht, soll man sehen, dass es geklappt hat
        calm = 0;
        Engine.login = false;
        Engine.quit();
        Pane.js("toast('Du bist bei Steam angemeldet.')");
    }
    private int calm, away0;
    private boolean paused;
    private void paused(boolean now) { if (now != paused) { paused = now; arrange(); } }
    private void arrange() {
        if (below == null || pane == null) return;
        boolean game = playing && !paused && !loading && !Start.single() && below.mode != Below.MORE;
        below.setVisibility(game ? View.VISIBLE : View.GONE);
        pane.web.setVisibility(game ? View.GONE : View.VISIBLE);
        if (Split.now != null) Split.now.awake(game);
    }
    static void layout() { if (it != null) it.arrange(); }
    static void redraw() { if (it != null && it.below != null) it.below.postInvalidateOnAnimation(); }
    static Below below() { return it == null ? null : it.below; }

    /** Schaut dem Controller zu, ohne etwas zu schlucken. */
    private void watch(Activity a) {
        final Window w = a.getWindow();
        final Window.Callback old = w.getCallback();
        if (old == null || Proxy.isProxyClass(old.getClass())) return;
        w.setCallback((Window.Callback) Proxy.newProxyInstance(Window.Callback.class.getClassLoader(), new Class<?>[] { Window.Callback.class }, new InvocationHandler() {
            private boolean far;                                    // Ein ruhig gehaltener Stick meldet sich nicht mehr, deshalb läuft eine eigene Uhr
            private final Runnable run = new Runnable() { @Override public void run() { if (far && playing && below != null) { below.pad("läuft"); ui.postDelayed(this, 1200); } } };
            @Override public Object invoke(Object me, Method m, Object[] args) throws Throwable {
                if (playing && below != null && args != null && args.length == 1) {
                    if (args[0] instanceof KeyEvent && m.getName().equals("dispatchKeyEvent")) key((KeyEvent) args[0]);
                    else if (args[0] instanceof MotionEvent && m.getName().equals("dispatchGenericMotionEvent")) motion((MotionEvent) args[0]);
                }
                try { return m.invoke(old, args); } catch (InvocationTargetException e) { throw e.getCause(); }
            }
            private void key(KeyEvent e) {
                if (e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0 || !KeyEvent.isGamepadButton(e.getKeyCode())) return;
                int k = e.getKeyCode();
                below.pad(k == KeyEvent.KEYCODE_BUTTON_START ? "menü" : k == KeyEvent.KEYCODE_BUTTON_SELECT ? Engine.vein() ? "schnell" : "karte" : k == KeyEvent.KEYCODE_BUTTON_B ? "abbrechen" : "");
            }
            private void motion(MotionEvent e) {
                boolean now = Math.hypot(e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y)) > .7;
                if (now == far) return;
                far = now;
                ui.removeCallbacks(run);
                if (far) { below.pad(""); ui.postDelayed(run, 1200); }
            }
        }));
    }

    static void full(View v) {
        v.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
}
