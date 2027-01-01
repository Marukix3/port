package de.port.duo;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;
import app.gamenative.MainActivity;
import app.gamenative.PluviaApp;
import app.gamenative.PrefManager;
import app.gamenative.data.AppInfo;
import app.gamenative.data.LibraryItem;
import app.gamenative.data.SteamApp;
import app.gamenative.events.Event;
import app.gamenative.powercontrol.PowerManager;
import app.gamenative.powercontrol.metrics.FrameTimeRing;
import app.gamenative.powercontrol.metrics.MetricsSnapshot;
import app.gamenative.service.SteamService;
import app.gamenative.utils.ContainerUtils;
import app.gamenative.utils.CustomGameScanner;
import app.gamenative.utils.SteamUtils;
import com.winlator.container.Container;
import com.winlator.widget.XServerRendererView;
import com.winlator.xenvironment.XEnvironment;
import com.winlator.xserver.Pointer;
import com.winlator.xserver.XKeycode;
import com.winlator.xserver.XServer;
import java.io.File;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** Alles, was mit der eingebauten Windows-Laufzeit (GameNative, GPL-3.0) zu tun hat. Nur diese Klasse und Unreal kennen sie. */
final class Engine {
    static final ExecutorService work = Executors.newSingleThreadExecutor(), input = Executors.newSingleThreadExecutor();
    /** Das Spiel, das gerade vorbereitet oder gestartet wird, sonst null. */
    static volatile JSONObject starting;
    /** Die letzte Kennung, mit der gestartet wurde, zum Beispiel STEAM_678960. */
    static volatile String current = "";
    static Context app;

    private Engine() {}

    /** Meldung, die so im Menü stehen darf. */
    static final class Say extends Exception { Say(String s) { super(s); } }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("duo", 0); }

    /** Einmalig: Werbung und Vorschläge der Laufzeit aus, Steam-Ordner als Steam-Spiele erkennen, ihr eigenes Zweitbild aus. */
    static void first(Context c) {
        app = c.getApplicationContext();
        if (prefs(app).getInt("setup", 0) >= 1) return;
        work.execute(new Runnable() { @Override public void run() {
            try {
                PrefManager m = PrefManager.INSTANCE;
                m.setImportCustomGameAsSteamGame(true);
                m.setExternalDisplayInputMode("off");
                m.setExternalDisplaySwap(false);
                m.setBootScreenRecommendationsEnabled(false);
                m.setShowRecommendations(false);
                prefs(app).edit().putInt("setup", 1).apply();
            } catch (Throwable e) { Log.w(Second.TAG, "Voreinstellungen", e); }
        } });
    }

    // ---- Zustand

    private static XEnvironment env() { return PluviaApp.Companion.getXEnvironment$app_legacyRelease(); }
    private static XServer server() {
        XServerRendererView v = PluviaApp.Companion.getXServerView$app_legacyRelease();
        return v == null ? null : v.getxServer();
    }
    static boolean booting() { return PluviaApp.Companion.isBootingSplashShowing() || server() != null || env() != null; }

    /** leer, start, boot, spiel, pause oder laufzeit (deren eigene Oberfläche ist offen) */
    static String phase() {
        if (env() != null || server() != null) {
            if (PluviaApp.Companion.isBootingSplashShowing()) return "boot";
            return PluviaApp.Companion.isOverlayPaused() ? "pause" : "spiel";
        }
        if (PluviaApp.Companion.isBootingSplashShowing()) return "boot";
        if (starting != null) return "start";
        return Second.main() != null ? "laufzeit" : "leer";
    }

    static boolean signedIn() { return SteamService.Companion.isLoggedIn(); }
    static boolean account() { return signedIn() || SteamUtils.INSTANCE.hasStoredCredentials(); }

    private static final long[] ring = new long[4096];
    /** Bilder je Sekunde und das schlechteste Prozent seit dem Zeitpunkt (System.nanoTime). */
    static synchronized float[] frames(long since) {
        FrameTimeRing r = FrameTimeRing.INSTANCE;
        if (!r.isRecording()) { r.start(); return new float[] { 0, 0 }; }
        int n = r.copySince(since, ring);
        if (n < 3 || ring[n - 1] <= ring[0]) return new float[] { 0, 0 };
        float fps = (n - 1) * 1e9f / (ring[n - 1] - ring[0]);
        long[] gap = new long[n - 1];
        for (int i = 1; i < n; i++) gap[i - 1] = ring[i] - ring[i - 1];
        Arrays.sort(gap);
        int worst = Math.max(1, gap.length / 100);
        double sum = 0;
        for (int i = gap.length - worst; i < gap.length; i++) sum += gap[i];
        return new float[] { fps, (float) (worst * 1e9 / sum) };
    }

    static void status(JSONObject o) throws Exception {
        String p = phase();
        o.put("phase", p);
        JSONObject s = starting;
        if (s != null) o.put("startet", s.optString("id"));
        if (!"spiel".equals(p)) return;
        float[] f = frames(System.nanoTime() - 2000000000L);
        o.put("fps", Math.round(f[0] * 10) / 10.0);
        MetricsSnapshot m = PowerManager.INSTANCE.getLatestMetrics();
        if (m == null) return;
        if (m.getCpuUsagePercent() != null) o.put("cpu", Math.round(m.getCpuUsagePercent()));
        if (m.getGpuUsagePercent() != null) o.put("gpu", Math.round(m.getGpuUsagePercent()));
        int hot = Math.max(m.getCpuTempC() == null ? 0 : m.getCpuTempC(), m.getGpuTempC() == null ? 0 : m.getGpuTempC());
        if (hot > 0) o.put("chip", hot);
    }

    // ---- Spiele

    /** Meldet einen Spielordner bei der Laufzeit an. Gehört er zu einem Steam-Spiel des angemeldeten Kontos, erkennt sie das selbst. */
    static LibraryItem register(String path) throws Say {
        PrefManager m = PrefManager.INSTANCE;
        Set<String> s = new LinkedHashSet<>(m.getCustomGameManualFolders());
        if (s.add(path)) {
            m.setCustomGameManualFolders(s);                        // schreibt im Hintergrund
            for (int i = 0; i < 60 && !m.getCustomGameManualFolders().contains(path); i++) SystemClock.sleep(50);
        }
        CustomGameScanner.INSTANCE.invalidateCache();
        LibraryItem it = CustomGameScanner.INSTANCE.createLibraryItemFromFolder(path);
        if (it == null) throw new Say("Der Spielordner ist nicht lesbar. Richte das Spiel neu ein.");
        return it;
    }

    /** Ordner, in den die App Spiele kopiert. Auf dem internen Speicher ist das der eigene App-Ordner, der ist am schnellsten. */
    static File home() { return new File(CustomGameScanner.INSTANCE.getImportRootPath()); }

    static JSONArray steamGames() {
        JSONArray a = new JSONArray();
        try {
            List<?> all = SteamService.Companion.getAllInstalledApps();
            if (all != null) for (Object x : all) {
                AppInfo i = (AppInfo) x;
                if (!i.isDownloaded()) continue;
                SteamApp s = SteamService.Companion.getAppInfoOf(i.getId());
                a.put(new JSONObject().put("gid", i.getId()).put("n", s == null ? "Steam-Spiel " + i.getId() : s.getName()));
            }
        } catch (Throwable e) { Log.w(Second.TAG, "Steam-Spiele", e); }
        return a;
    }

    /** Bereitet das Spiel vor und startet es dort, wo die Aktivität zu sehen ist. */
    static void play(final JSONObject g) {
        if (starting != null || env() != null) return;
        starting = g;
        work.execute(new Runnable() { @Override public void run() {
            String id = null, why = null;
            try { id = prepare(g); }
            catch (Say e) { why = e.getMessage(); }
            catch (Throwable e) { Log.w(Second.TAG, "vorbereiten", e); why = "Das Spiel ließ sich nicht vorbereiten: " + e; }
            final String app = id, say = why;
            Second.ui.post(new Runnable() { @Override public void run() {
                Activity a = Second.owner();
                if (app == null || a == null) { starting = null; if (say != null) Pane.js("toast(" + JSONObject.quote(say) + ")"); return; }
                launch(a, app);
            } });
        } });
    }

    private static String prepare(JSONObject g) throws Exception {
        String id;
        if ("exe".equals(g.optString("t"))) {
            if (!new File(g.getString("path")).isDirectory()) throw new Say("Der Spielordner ist nicht mehr da. Richte das Spiel neu ein.");
            id = register(g.getString("path")).getAppId();
        } else {
            id = "STEAM_" + g.getInt("gid");
            if (!account()) throw new Say("Melde dich zuerst bei Steam an.");
        }
        Container c = ContainerUtils.INSTANCE.getOrCreateContainer(app, id);
        String exe = g.optString("exe");
        if (id.startsWith("CUSTOM") && !exe.isEmpty() && new File(g.getString("path"), exe).isFile()) c.setExecutablePath(exe);
        String res = g.optString("res");
        if (res.matches("\\d+x\\d+")) c.setScreenSize(res);
        if (g.has("cap")) {
            int cap = g.optInt("cap");
            c.putExtra("fpsLimiterEnabled", cap > 0);
            c.putExtra("fpsLimiterTarget", cap > 0 ? cap : 60);
        }
        c.setExternalDisplayMode("off");
        c.setExternalDisplaySwap(false);
        c.saveData();
        Unreal.tune(c, g);
        return id;
    }

    private static void launch(Activity from, String id) {
        int cut = id.lastIndexOf('_');
        current = id;
        from.startActivity(new Intent(from, MainActivity.class).setAction("app.gamenative.LAUNCH_GAME")
            .putExtra("app_id", Integer.parseInt(id.substring(cut + 1))).putExtra("game_source", id.substring(0, cut)));
    }

    /** Öffnet die Oberfläche der Laufzeit, zum Anmelden bei Steam oder Herunterladen. */
    static void library(Activity from) { from.startActivity(new Intent(from, MainActivity.class).setAction(Intent.ACTION_MAIN)); }

    static Container container(JSONObject g) throws Exception {
        String id = "exe".equals(g.optString("t")) ? register(g.getString("path")).getAppId() : "STEAM_" + g.getInt("gid");
        return ContainerUtils.INSTANCE.hasContainer(app, id) ? ContainerUtils.INSTANCE.getContainer(app, id) : null;
    }

    // ---- im Spiel (immer auf dem Hauptfaden)

    static void pause(boolean on) {
        XEnvironment e = env();
        if (e == null || PluviaApp.Companion.isOverlayPaused() == on) return;
        if (on) {
            XServer x = server();
            try { if (x != null) x.inputDeviceManager.onGuestSuspended(); } catch (RuntimeException r) { Log.w(Second.TAG, r); }
            e.onPause();
        } else e.onResume();
        PluviaApp.Companion.setOverlayPaused(on);
    }

    /** Beendet das Spiel so, als hätte es sich selbst geschlossen: Die Laufzeit räumt auf und kehrt zur Startseite zurück. */
    static void quit() {
        if (env() == null) { Activity m = Second.main(); starting = null; if (m != null) m.finish(); return; }
        pause(false);
        try {
            // Die Schnittstelle AndroidEvent selbst fehlt in der fertigen Laufzeit, ihre Ereignisse sind aber da
            PluviaApp.events.emitJava((Event) Class.forName("app.gamenative.events.AndroidEvent$GuestProgramTerminated").getField("INSTANCE").get(null));
        } catch (ReflectiveOperationException e) { Log.w(Second.TAG, "beenden", e); }
    }

    // ---- Tasten und Maus (auf einem eigenen Faden, weil der Fensterserver kurz sperren kann)

    static void key(final String name, final boolean down) {
        input.execute(new Runnable() { @Override public void run() {
            XServer x = server();
            if (x == null) return;
            XKeycode k;
            try { k = XKeycode.valueOf("KEY_" + name); } catch (IllegalArgumentException e) { return; }
            if (down) x.injectKeyPress(k); else x.injectKeyRelease(k);
        } });
    }
    static void letter(final int c) {
        input.execute(new Runnable() { @Override public void run() { XServer x = server(); if (x != null) x.injectCharacter(c); } });
    }
    static void mouse(final int dx, final int dy) {
        input.execute(new Runnable() { @Override public void run() { XServer x = server(); if (x != null) x.injectPointerMoveDelta(dx, dy); } });
    }
    static void click(final boolean right, final boolean down) {
        input.execute(new Runnable() { @Override public void run() {
            XServer x = server();
            if (x == null) return;
            Pointer.Button b = right ? Pointer.Button.BUTTON_RIGHT : Pointer.Button.BUTTON_LEFT;
            if (down) x.injectPointerButtonPress(b); else x.injectPointerButtonRelease(b);
        } });
    }
}
