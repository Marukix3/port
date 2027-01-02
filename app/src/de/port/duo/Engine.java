package de.port.duo;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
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
import com.winlator.core.KeyValueSet;
import com.winlator.core.envvars.EnvVars;
import com.winlator.inputcontrols.ExternalController;
import com.winlator.widget.XServerRendererView;
import com.winlator.xenvironment.XEnvironment;
import com.winlator.xserver.Pointer;
import com.winlator.xserver.XKeycode;
import com.winlator.xserver.XServer;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.coroutines.intrinsics.IntrinsicsKt;
import org.json.JSONArray;
import org.json.JSONObject;

/** Alles, was mit der eingebauten Windows-Laufzeit (GameNative, GPL-3.0) zu tun hat. Nur diese Klasse und Unreal kennen sie. */
final class Engine {
    static final ExecutorService work = Executors.newSingleThreadExecutor(), input = Executors.newSingleThreadExecutor();
    /** Das Spiel, das gerade vorbereitet oder gestartet wird, sonst null. */
    static volatile JSONObject starting;
    /** Das zuletzt gestartete Spiel mit seinen Einstellungen. */
    static volatile JSONObject game;
    static Context app;

    private Engine() {}

    /** Meldung, die so im Menü stehen darf. */
    static final class Say extends Exception { Say(String s) { super(s); } }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("duo", 0); }

    private static boolean ready;
    /** Beim Öffnen der App. Einmalig: Werbung und Vorschläge der Laufzeit aus, Steam-Ordner als Steam-Spiele erkennen, ihr eigenes Zweitbild aus. */
    static void first(Context c) {
        if (ready) return;
        ready = true;
        app = c.getApplicationContext();
        Pick.forget(app);
        work.execute(new Runnable() { @Override public void run() {
            try {
                if (prefs(app).getInt("setup", 0) < 1) {
                    PrefManager m = PrefManager.INSTANCE;
                    m.setImportCustomGameAsSteamGame(true);
                    m.setExternalDisplayInputMode("off");
                    m.setExternalDisplaySwap(false);
                    m.setBootScreenRecommendationsEnabled(false);
                    m.setShowRecommendations(false);
                    prefs(app).edit().putInt("setup", 1).apply();
                }
                Folder.tidy(home());
            } catch (Throwable e) { Log.w(Second.TAG, "Voreinstellungen", e); }
        } });
    }

    // ---- Zustand

    private static XEnvironment env() { return PluviaApp.Companion.getXEnvironment$app_legacyRelease(); }
    static XServer server() {
        XServerRendererView v = PluviaApp.Companion.getXServerView$app_legacyRelease();
        return v == null ? null : v.getxServer();
    }
    static boolean running() { return server() != null || env() != null; }
    static boolean booting() { return PluviaApp.Companion.isBootingSplashShowing() || running(); }

    /** leer, anmelden (der QR-Code für Steam ist zu sehen), start, boot, laden (das Spiel läuft, zeigt aber noch kein Bild), spiel, pause oder
     *  laufzeit (deren eigene Oberfläche ist offen) */
    static String phase() {
        if (Login.open()) return "anmelden";
        if (Start.between()) return "start";
        if (running()) {
            if (PluviaApp.Companion.isBootingSplashShowing()) return "boot";
            return PluviaApp.Companion.isOverlayPaused() ? "pause" : Start.waiting() ? "laden" : "spiel";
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
        if (Start.waiting()) o.put("start", Start.info());
        if (login) o.put("login", true);
        if (Login.open()) o.put("qr", Login.info());
        if (running() && Start.single()) o.put("einzeln", true);
        if (!"spiel".equals(p) && !"laden".equals(p)) return;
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
        if (starting != null || env() != null || Login.open()) return;
        // konto 2: Die Anmeldung ist gewünscht, auch wenn das Spiel ohne sie starten könnte
        if (g.optInt("konto") == 2 || !account() && ("steam".equals(g.optString("t")) || vein(g) && g.optInt("drm") > 0)) { Login.begin(g); return; }
        starting = game = g;
        Start.begin(g);
        Crash.step(app, "spiel");
        work.execute(new Runnable() { @Override public void run() {
            String id = null, why = null;
            try { id = prepare(g); }
            catch (Say e) { why = e.getMessage(); }
            catch (Throwable e) { Log.w(Second.TAG, "vorbereiten", e); why = "Das Spiel ließ sich nicht vorbereiten: " + e; }
            final String app = id, say = why;
            Second.ui.post(new Runnable() { @Override public void run() {
                Activity a = Second.owner();
                if (app == null || a == null || !Start.waiting()) {
                    starting = null;
                    Start.stop(say == null ? "abgebrochen" : say);
                    Crash.step(Engine.app, "");
                    if (say != null) Pane.js("toast(" + JSONObject.quote(say) + ")");
                    return;
                }
                Start.say("Der Windows-Teil wird vorbereitet.");
                launch(a, app);
            } });
        } });
    }

    static final int VEIN = 678960;
    /** Die Anmeldung bei Steam ist offen. Sobald sie geklappt hat und Steam das Spiel kennt, geht es zurück zur Startseite. */
    static volatile boolean login, known;
    static void login(Activity from, int gid) { login = true; known = gid == 0; wanted = gid; library(from); }
    private static volatile int wanted;
    /** Schaut im Hintergrund nach, ob das Spiel schon in der Liste des Kontos steht. */
    static void know() {
        work.execute(new Runnable() { @Override public void run() {
            try { if (SteamService.Companion.getPkgInfoOf(wanted) != null) known = true; } catch (Throwable e) { Log.w(Second.TAG, "Spieleliste", e); }
        } });
    }

    /**
     * Startet den Steam-Dienst der Laufzeit, falls er nicht läuft. Sonst käme er erst mit ihrer eigenen Oberfläche, und die beendet ihn auch wieder, also
     * nach jedem Spiel. Sein Objekt bleibt dann stehen, daran allein sieht man es nicht. Endet er gerade erst, hilft nur, es gleich noch einmal zu versuchen.
     */
    static boolean steam() {
        boolean runs = SteamService.Companion.getInstance$app_legacyRelease() != null && SteamService.Companion.isRunning();
        if (!runs) app.startForegroundService(new Intent(app, SteamService.class));
        return runs;
    }

    /**
     * Steam erkennt das Spiel am Namen seines Ordners. Heißt der anders, zeigt ein Verweis mit dem richtigen Namen dorthin. Am Ordner selbst ändert
     * sich nichts.
     */
    private static String named(String path) throws Exception {
        if (new File(path).getName().equalsIgnoreCase(Folder.VEIN_DIR)) return path;
        File link = new File(app.getFilesDir(), "duo_ordner/" + Folder.VEIN_DIR);
        link.getParentFile().mkdirs();
        try {
            if (Os.readlink(link.getPath()).equals(path)) return link.getPath();
            link.delete();
        } catch (ErrnoException e) { Log.i(Second.TAG, "noch kein Verweis"); }
        Os.symlink(path, link.getPath());
        return link.getPath();
    }

    /** Die Laufzeit merkt sich, wo ein Steam-Spiel liegt. Liegt es inzwischen woanders, vergisst sie den alten Ort. */
    private static void moved(String path) throws InterruptedException {
        AppInfo a = SteamService.Companion.getInstalledApp(VEIN);
        SteamService s = SteamService.Companion.getInstance$app_legacyRelease();
        if (a == null || s == null || a.getCustomInstallPath().isEmpty() || a.getCustomInstallPath().equals(path)) return;
        final CountDownLatch done = new CountDownLatch(1);
        Object r = s.getAppInfoDao().deleteApp(VEIN, new Continuation() {
            @Override public CoroutineContext getContext() { return EmptyCoroutineContext.INSTANCE; }
            @Override public void resumeWith(Object o) { done.countDown(); }
        });
        if (r == IntrinsicsKt.getCOROUTINE_SUSPENDED()) done.await(5, TimeUnit.SECONDS);
    }

    /** Das Spiel, das auch ohne erkanntes Steam-Konto starten soll. */
    private static String anyway = "";
    /**
     * Gehört der Spielordner zu einem Steam-Spiel des angemeldeten Kontos? Die Laufzeit erkennt das am Ordnernamen, aber nur, solange ihr Steam-Dienst
     * läuft. Der startet sonst erst mit ihrer eigenen Oberfläche. Gleich nach dem Anmelden lädt Steam die Spieleliste noch, das kann dauern.
     */
    private static boolean owned(String path, int seconds) {
        for (int i = 0; i < seconds * 4 && Start.waiting(); i++) {
            steam();
            if (i == 8) Start.say("Steam lädt deine Spieleliste.");
            List<SteamApp> l = SteamService.Companion.findSteamAppWithInstallDir(new File(path).getName());
            if (l != null && l.size() == 1 && SteamService.Companion.isAppLicensed(l.get(0).getPackageId())) return true;
            SystemClock.sleep(250);
        }
        return false;
    }

    private static boolean measured;
    /**
     * Die Laufzeit richtet sich sonst erst ein, wenn ihre eigene Oberfläche aufgeht, und die sieht man hier nicht mehr. Ohne ihren Dienst lädt sie nichts
     * herunter, und ohne die Vorgaben für dieses Gerät legt sie das Spiel mit dem falschen Windows-Teil an.
     */
    private static void base() throws Say {
        boolean runs = steam();
        if (!measured) { ContainerUtils.INSTANCE.setContainerDefaults(app); measured = true; }
        for (int i = 0; i < 80 && !runs; i++) { SystemClock.sleep(250); runs = steam(); }
        if (!runs) throw new Say("Der Windows-Teil ist noch nicht bereit. Tippe noch einmal auf „Starten“.");
    }

    private static String prepare(JSONObject g) throws Exception {
        String id, me = g.optString("id");
        base();
        if ("exe".equals(g.optString("t"))) {
            String path = g.getString("path");
            if (!new File(path).isDirectory()) throw new Say("Der Spielordner ist nicht mehr da. Wähle ihn neu aus.");
            if (vein(g)) path = named(path);
            if (vein(g) && g.optInt("drm") > 0) {                   // Ohne Steam-Konto kann Code Vein nicht starten, dafür sorgt sein Kopierschutz
                if (!account()) throw new Say("Melde dich zuerst bei Steam an.");
                if (!owned(path, 180)) throw new Say(signedIn() ? "In diesem Steam-Konto fehlt Code Vein. Hast du noch ein anderes? Dann tippe auf „Optionen“, „Steam abmelden“ und starte noch einmal."
                    : "Steam ist gerade nicht erreichbar. Prüfe die Internetverbindung und tippe noch einmal auf „Starten“.");
                moved(path);
            } else if (g.optInt("gid") > 0 && g.optInt("konto") > 0 && !me.equals(anyway) && !owned(path, 25)) {
                anyway = me;
                throw new Say("Steam kennt dieses Spiel noch nicht. Öffne kurz die Steam-Bibliothek, bis du es dort siehst. Oder tippe noch einmal auf „Starten“, um es ohne Steam zu versuchen.");
            }
            id = register(path).getAppId();
        } else {
            id = "STEAM_" + g.getInt("gid");
            if (!account()) throw new Say("Melde dich zuerst bei Steam an.");
        }
        prefs(app).edit().putString("kennung_" + me, id).apply();
        Container c = ContainerUtils.INSTANCE.getOrCreateContainer(app, id);
        Ntdll.prepare(c, vein(g));
        String exe = g.optString("exe");
        if (id.startsWith("CUSTOM") && !exe.isEmpty() && new File(g.getString("path"), exe).isFile()) c.setExecutablePath(exe);
        int[] size = size(g);
        c.setScreenSize(size[0] + "x" + size[1]);
        graphics(c, Start.way(), vein(g));
        if (vein(g)) {                                              // Mit dem echten Steam kommt sein Kopierschutz viel weiter. Die Laufzeit bringt es ohne Oberfläche mit
            boolean online = id.startsWith("STEAM") && g.optInt("online") == 1;
            c.setLaunchRealSteam(online);
            if (online) { c.setSteamType("headless"); c.setLaunchBionicSteam(false); c.setSteamOfflineMode(false); }
        }
        c.setDisplayRenderer("vulkan");
        if (g.has("cap")) {
            int cap = g.optInt("cap");
            c.putExtra("fpsLimiterEnabled", cap > 0);
            c.putExtra("fpsLimiterTarget", cap > 0 ? cap : 60);
        }
        c.setSuspendPolicy("auto");          // beim Zuklappen anhalten, danach von selbst weiter
        c.setExternalDisplayMode("off");
        c.setExternalDisplaySwap(false);
        EnvVars e = new EnvVars(c.getEnvVars());                    // Meldungen der Grafikübersetzung, nur beim Start, für den Bericht
        if (e.get("DXVK_LOG_LEVEL").isEmpty()) { e.put("DXVK_LOG_LEVEL", "info"); e.put("DXVK_LOG_PATH", "none"); }
        if (vein(g)) {
            e.put("FEX_HIDEHYBRID", "1");
            e.put("FEX_VALIDATEDCODE", "1");                        // Sein Kopierschutz mischt Code und Daten. Dort prüft sich der Code selbst, siehe fex/README.md
            e.put("FEX_STRICTINPROCESSSPLITLOCKS", "1");            // Sperren, die krumm im Speicher liegen, gehen sonst manchmal verloren
            e.put("FEX_X87REDUCEDPRECISION", "0");                  // Sein Kopierschutz könnte mit allen 80 Bit rechnen. Das Spiel selbst benutzt diese Befehle kaum
            boolean exact = Start.way() != Start.PLAIN;             // ab dem zweiten Versuch so genau wie möglich, das kostet etwas Tempo
            if (exact) { e.put("FEX_VECTORTSOENABLED", "1"); e.put("FEX_MULTIBLOCK", "0"); }
            else for (String k : new String[] { "FEX_VECTORTSOENABLED", "FEX_MULTIBLOCK" }) e.remove(k);
        }
        boolean worked = Start.worked();
        e.put("FEX_PORTSTATS", worked ? "0" : "1");                 // bis das Spiel einmal lief, misst die Übersetzung mit, womit es beschäftigt ist
        if (vein(g) && !worked) {                                   // und der Windows-Teil schreibt mit, woran ein Absturz lag
            e.put("WINEDEBUG", "+timestamp,+pid,+tid,+loaddll,+threadname");
            e.put("FEX_PORTTRACE", "16384");                        // und womit das Spiel zuletzt beschäftigt war, siehe Ende.traces
        } else for (String k : new String[] { "WINEDEBUG", "FEX_PORTTRACE" }) e.remove(k);
        e.remove("FEX_SILENTLOG");                                  // die Übersetzung selbst schreibt sonst bei jedem krummen Zugriff zwei Zeilen, das bremst
        int video = video(g);
        String dxvk = e.get("DXVK_CONFIG").replaceAll("\\s*dxgi\\.max(Device|Shared)Memory\\s*=\\s*\\d+\\s*(;|$)", "").replaceAll(";\\s*$", "");
        e.put("DXVK_CONFIG", (dxvk.isEmpty() ? "" : dxvk + "; ") + "dxgi.maxDeviceMemory = " + video + "; dxgi.maxSharedMemory = " + video);
        c.setEnvVars(e.toString());
        c.saveData();
        Unreal.tune(c, g);
        return id;
    }

    /**
     * Stellt Treiber, Direct3D und Bildausgabe für diesen Startversuch ein. Beim ersten gilt, was die Laufzeit vorgesehen hat. Sie fragt dafür ihre Liste
     * ab, womit das Spiel bei anderen lief.
     */
    private static void graphics(Container c, int way, boolean vein) throws IOException {
        KeyValueSet dx = new KeyValueSet(c.getDXWrapperConfig()), gpu = new KeyValueSet(c.getGraphicsDriverConfig());
        if (c.getExtra("port_dxvk").isEmpty()) { c.putExtra("port_dxvk", dx.get("version")); c.putExtra("port_treiber", gpu.get("version")); c.putExtra("port_fex", c.getFEXCorePreset()); }
        String dxvk = c.getExtra("port_dxvk"), driver = c.getExtra("port_treiber");
        boolean old = way == Start.OLDER;
        if (!dxvk.isEmpty()) dx.put("version", old ? "2.4.1-gplasync" : dxvk);
        if (!driver.isEmpty()) gpu.put("version", old && driver.toLowerCase(Locale.ROOT).contains("turnip") ? "turnip26.0.0_R8" : driver);
        c.setDXWrapperConfig(dx.toString());
        c.setGraphicsDriverConfig(gpu.toString());
        c.setDisplayServer(way == Start.SINGLE ? "gamescope" : "x11");   // nur x11 liefert die zweite Bildausgabe für unten
        if (vein || c.getFEXCoreVersion().matches("2611-(gn|port)-.*")) c.setFEXCoreVersion(Fex.install(app));
        if (!vein) return;
        // Andere Spieler schalten das Nachladen der Texturen ab. Dann liegen alle gleichzeitig im Speicher, und der reicht hier nicht für beides
        c.setExecArgs(c.getExecArgs().replaceAll("(?i)\\s*-notexturestreaming\\b", "").trim());
        if (!c.getDXWrapper().matches("dxvk|vkd3d")) c.setDXWrapper("dxvk");   // beide bringen Direct3D 11 über DXVK mit
        // Die Laufzeit würde vor dem ersten Start versuchen, einen Steam-Schutz aus der EXE zu entfernen. Am Spiel ändert diese App nichts
        c.setNeedsUnpacking(false);
        // Beim ersten Versuch gilt die Einstellung der Übersetzung, mit der das Spiel bei anderen lief, sonst die ausgewogene. Die Laufzeit hat auch eine
        // für Spiele mit Denuvo. Die prüft jeden Befehl einzeln, damit dauert der Start ein Vielfaches
        String fex = c.getExtra("port_fex");
        c.setFEXCorePreset(way == Start.PLAIN && "known".equals(c.getConfigSource()) && !fex.isEmpty() && !fex.equals("DENUVO") ? fex : "INTERMEDIATE");
    }

    /**
     * So viel Grafikspeicher in MB meldet die App dem Spiel. Auf einem Handheld ist das derselbe Speicher, in dem auch alles andere liegt. Ohne Grenze hält
     * ein Spiel fast den ganzen Arbeitsspeicher für Grafikspeicher und füllt ihn mit Texturen. War der Speicher schon einmal voll, wird es weniger.
     */
    static int video(JSONObject g) {
        long ram = Pump.memory("MemTotal");
        return (ram > 13000 ? 4096 : ram > 9500 ? 3072 : 2048) >> Math.max(0, Math.min(2, g.optInt("mem")));
    }

    /** Bildgröße für das Spiel. Im geteilten Modus bekommt es mehr Höhe: Oben ist nur die Mitte zu sehen, die Anzeigen am Rand wandern nach unten. */
    static int[] size(JSONObject g) {
        int w = Math.max(640, Math.min(3840, g.optInt("breit", 1280))), h = w * 9 / 16;
        int more = g.optInt("hoch", 3);                             // 0 aus, 1 halbe Bildhöhe mehr, 2 doppelte Höhe, 3 von selbst
        if (more == 3) {                                            // was die App beim letzten Mal gesehen hat: Leere Ränder lohnen nicht, zu kleine werden größer
            int seen = margins(g.optString("id"));
            more = seen < 0 ? 0 : seen == 2 ? 2 : 1;
        }
        return new int[] { w, more == 0 ? h : more == 1 ? h * 3 / 2 : h * 2 };
    }

    /** Was über die Ränder eines Spiels bekannt ist, siehe Hud.verdict. */
    static int margins(String id) { return prefs(app).getInt("raender_" + id, 0); }
    static void margins(String id, int verdict) { prefs(app).edit().putInt("raender_" + id, verdict).apply(); }

    private static void launch(Activity from, String id) {
        int cut = id.lastIndexOf('_');
        from.startActivity(new Intent(from, MainActivity.class).setAction("app.gamenative.LAUNCH_GAME")
            .putExtra("app_id", Integer.parseInt(id.substring(cut + 1))).putExtra("game_source", id.substring(0, cut)));
    }

    /** Läuft gerade Code Vein? Dort öffnet die View-Taste das Schnellmenü, und die Karte des Gebiets steckt im Menü. */
    static boolean vein() { return vein(game); }
    private static boolean vein(JSONObject g) { return g != null && g.optInt("gid") == VEIN; }

    /** Öffnet die Oberfläche der Laufzeit, zum Anmelden bei Steam oder Herunterladen. */
    static void library(Activity from) { from.startActivity(new Intent(from, MainActivity.class).setAction(Intent.ACTION_MAIN)); }

    static Container container(JSONObject g) throws Exception {
        String id = prefs(app).getString("kennung_" + g.optString("id"), "");       // wie beim letzten Start
        if (id.isEmpty()) id = "exe".equals(g.optString("t")) ? register(g.getString("path")).getAppId() : "STEAM_" + g.getInt("gid");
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
    /** Tippt eine Spielfunktion an. Mit Controller über dessen Tasten, damit das Spiel nicht auf Tastatursymbole umschaltet, sonst über die Tastatur. */
    static void press(String what) {
        final int code;
        final String key;
        switch (what) {                                             // Belegung von Code Vein: Steuerkreuz runter benutzt, links und rechts wechselt
            case "benutzen": code = KeyEvent.KEYCODE_DPAD_DOWN; key = "DOWN"; break;
            case "weiter": code = KeyEvent.KEYCODE_DPAD_RIGHT; key = "RIGHT"; break;
            case "zurück": code = KeyEvent.KEYCODE_DPAD_LEFT; key = "LEFT"; break;
            case "waffe": code = KeyEvent.KEYCODE_DPAD_UP; key = "UP"; break;
            case "menü": code = KeyEvent.KEYCODE_BUTTON_START; key = "ESC"; break;
            case "karte": code = KeyEvent.KEYCODE_BUTTON_SELECT; key = "M"; break;
            case "schnell": code = KeyEvent.KEYCODE_BUTTON_SELECT; key = "L"; break;    // Code Vein: Item-Schnellmenü
            default: code = KeyEvent.KEYCODE_BUTTON_B; key = "ESC"; break;
        }
        final Activity a = Second.main();
        final int pad = pad();
        if (pad < 0 || a == null) {
            key(key, true);
            Second.ui.postDelayed(new Runnable() { @Override public void run() { key(key, false); } }, HOLD);
            return;
        }
        final long t = SystemClock.uptimeMillis();
        a.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, 0, pad, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_GAMEPAD));
        Second.ui.postDelayed(new Runnable() { @Override public void run() {
            a.dispatchKeyEvent(new KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, 0, pad, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_GAMEPAD));
        } }, HOLD);
    }
    /** So lange bleibt eine Taste unten. Ein Spiel mit 30 Bildern je Sekunde schaut nur alle 33 ms nach. */
    private static final int HOLD = 110;
    /** Der angeschlossene oder eingebaute Controller oder -1. */
    static int pad() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && ExternalController.isGameController(d)) return id;
        }
        return -1;
    }

    /** Setzt die Maus des Spiels auf eine Stelle. */
    static void point(final int px, final int py) {
        input.execute(new Runnable() { @Override public void run() { XServer x = server(); if (x != null) x.injectPointerMove(px, py); } });
    }
    static void tap(final boolean right) {
        click(right, true);
        Second.ui.postDelayed(new Runnable() { @Override public void run() { click(right, false); } }, HOLD);
    }
    static void wheel(final boolean up) {
        input.execute(new Runnable() { @Override public void run() {
            XServer x = server();
            if (x == null) return;
            Pointer.Button b = up ? Pointer.Button.BUTTON_SCROLL_UP : Pointer.Button.BUTTON_SCROLL_DOWN;
            x.injectPointerButtonPress(b);
            x.injectPointerButtonRelease(b);
        } });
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
