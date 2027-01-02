package de.port.duo;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.Log;
import android.view.PixelCopy;
import android.view.SurfaceView;
import app.gamenative.PluviaApp;
import app.gamenative.utils.WineProcessSnapshotHelper;
import com.winlator.winhandler.ProcessInfo;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Begleitet jeden Start, bis das Spiel sein erstes Bild zeigt. So lange wäre oben alles schwarz, deshalb bleibt dort das Titelbild stehen, und unten
 * steht, was gerade passiert. Code Vein braucht dafür auch auf dem PC manchmal Minuten. Deshalb wartet die App, solange das Spiel arbeitet. Erst wenn
 * es nichts mehr tut oder sich vorher selbst beendet, probiert sie von selbst die nächste Grafikeinstellung. Die, mit der ein Bild kam, behält sie.
 * Alles läuft auf dem Hauptfaden, nur die Prozessliste liest ein anderer.
 */
final class Start {
    /** Die Grafikeinstellungen in der Reihenfolge, in der sie an die Reihe kommen. */
    static final int PLAIN = 0, OLDER = 1, SINGLE = 2, WAYS = 3;
    private static final String[] NAMES = { "Standard", "ältere Treiber", "ohne geteiltes Bild" };
    private static final int WIDE = 160, HIGH = 90, LIT = 24;

    private static JSONObject game;                                 // der Start, der gerade begleitet wird, sonst null
    private static String id = "", said = "", before = "", things = "", ending;   // ending: Das Spiel ist schon weg, die Laufzeit räumt noch auf
    private static int way, hits;
    private static long up, seen, alive, looked, last, gone, view, active, counted;
    private static long used;                                       // Prozessorzeit des Spiels, in Hundertstelsekunden
    private static boolean again, late, copying, desk;
    private static int fails;                                       // so oft misslang schon das Vorbereiten, meistens ein Download
    private static boolean same;                                    // der nächste Versuch nimmt dieselbe Einstellung
    private static Process ear;
    /** Oben ist schon irgendetwas zu sehen, zum Beispiel ein Startfenster oder eine Meldung. */
    private static boolean any;
    /**
     * Code Vein startet sein eigentliches Programm über ein kleines, das danach nur noch wartet. War das eigentliche schon da (ship ist sein Name) und ist
     * seit dead wieder weg, dann ist das Spiel abgestürzt, auch wenn das kleine noch läuft und sein Startbild stehen bleibt.
     */
    private static String ship;
    private static long dead;

    private Start() {}

    private static long now() { return SystemClock.uptimeMillis(); }
    private static SharedPreferences prefs() { return Engine.prefs(Engine.app); }

    /** Ein Start beginnt, von Hand oder als nächster Versuch. */
    static void begin(JSONObject g) {
        boolean next = again;
        game = g;
        id = g.optString("id");
        SharedPreferences p = prefs();
        if (p.getInt("wegfassung", 0) != version()) {               // eine neue Fassung der App fängt wieder vorn an
            SharedPreferences.Editor e = p.edit().putInt("wegfassung", version());
            for (String k : p.getAll().keySet()) if (k.startsWith("weg_") || k.startsWith("lief_")) e.remove(k);
            e.commit();
        }
        way = Math.max(PLAIN, Math.min(WAYS - 1, p.getInt("weg_" + id, PLAIN)));
        up = seen = alive = looked = last = gone = view = active = counted = used = 0;
        hits = 0;
        again = late = copying = any = desk = false;
        ending = null;
        things = "";
        ship = "";
        dead = 0;
        if (!next) { before = ""; fails = 0; Ende.begin(); }
        same = false;
        say("Das Spiel wird vorbereitet.");
        listen();
        note((next ? "Nächster Versuch" : "Start") + " mit Einstellung " + (way + 1) + ", " + NAMES[way]);
    }
    static int version() {
        try { return Engine.app.getPackageManager().getPackageInfo(Engine.app.getPackageName(), 0).versionCode; } catch (Exception e) { return 1; }
    }

    static int way() { return way; }
    /** Läuft ein Start, bei dem noch kein Bild da war? */
    static boolean waiting() { return game != null; }
    /** Der Versuch ist vorbei und wird beendet. Danach folgt der nächste oder die Meldung, dass keiner geholfen hat. */
    static boolean between() { return game != null && (again || ending != null); }
    static boolean visible() { return game == null || any; }
    /** Das Spiel läuft über eine Ausgabe, die kein zweites Bild für unten hergibt. */
    static boolean single() { return way == SINGLE; }
    static void say(String s) { said = s; }

    /** Der Benutzer hat abgebrochen oder der Start kam nicht zustande. */
    static void stop(String why) {
        if (game == null) return;
        note(why);
        end();
        again = false;
        ending = null;
    }

    /** Gleich die nächste Einstellung probieren. */
    static void next() { if (game != null && !between()) miss("Von Hand zur nächsten Einstellung.", true, false); }

    /** Läuft alle halbe Sekunde. */
    static void tick(String phase) {
        if (game == null) return;
        long t = now();
        if (last > 0 && (phase.equals("pause") || t - last > 4000)) {   // angehalten oder zugeklappt: Diese Zeit zählt nicht
            long d = t - last;
            if (up > 0) up += d;
            if (seen > 0) seen += d;
            if (view > 0) view += d;
            if (active > 0) active += d;
            if (alive > 0) alive += d;
        }
        last = t;
        if (phase.equals("pause")) return;
        if (seen == 0) Ntdll.retry();
        if (ending != null) {
            if ((Engine.running() || !(Second.owner() instanceof HomeActivity)) && t - gone < 15000) return;
            String s = ending;
            end();
            ending = null;
            Pane.js("gescheitert(" + JSONObject.quote(s) + ")");
            return;
        }
        if (again) {                                                // erst wenn die Laufzeit aufgeräumt hat und die Startseite wieder da ist
            if (Engine.running()) { gone = t; return; }
            if (!(Second.owner() instanceof HomeActivity)) { if (Second.main() != null && t - gone > 5000) { gone = t; Engine.quit(); } return; }
            if (t - gone > 2500) Engine.play(game);
            return;
        }
        if (phase.equals("boot") || phase.equals("laden")) {
            gone = 0;
            if (up == 0) { up = t; say("Windows startet."); note("Windows startet"); }
            if (t - looked >= 1500) { looked = t; look(); }
            if (game == null || between()) return;
            if (alive > 0 && t - alive > 45000) miss(seen > 0 ? "Das Spiel hat sich nach " + span(alive - up) + " selbst beendet, ohne ein Bild zu zeigen." : "Das Spiel hat sich gleich nach dem Start wieder beendet.", false, true);
            else if (!late && left() < 0) miss("Nach " + span(t - up) + " war noch kein Bild da.", false, false);
        } else if (up > 0) {
            if (gone == 0) gone = t;
            if (t - gone > 3000) miss("Das Spiel hat sich nach " + span(gone - up) + " selbst beendet, ohne ein Bild zu zeigen.", false, true);
        }
    }

    /** Tut das Spiel seit zwei Minuten nichts mehr? */
    private static boolean idle() { return seen > 0 && now() - active > 120000; }
    /** So lange wartet die App noch auf ein Bild. Arbeitet das Spiel, darf es lange dauern, Code Vein besonders lange. Der Merkwert ist für die Prüfung. */
    private static long left() {
        long t = now(), test = prefs().getInt("frist", 0) * 1000L;
        if (seen == 0) return up + 480000 - t;
        long most = seen + (test > 0 ? test : game.optInt("gid") == Engine.VEIN ? 2400000 : 900000) - t;
        return idle() ? Math.min(most, seen + 300000 - t) : most;
    }
    static boolean worked() { return prefs().getInt("lief_" + id, -1) == way; }

    /** Dieser Versuch hat kein Bild gebracht. asked: Der Benutzer will weiter, over: Das Spiel läuft nicht mehr. */
    private static void miss(String why, boolean asked, boolean over) {
        note(why);
        if (way + 1 < WAYS && (asked || !worked())) {
            before = why;
            way++;
            prefs().edit().putInt("weg_" + id, way).commit();
            again = true;
            gone = now();
            if (Engine.running()) Engine.quit();
            return;
        }
        if (!over && Engine.running()) { if (!late) note("wartet weiter"); late = true; return; }   // hier hilft nur noch der Mensch: warten, beenden oder einen Bericht schreiben
        boolean all = way == WAYS - 1 && !worked();
        if (all) prefs().edit().remove("weg_" + id).commit();
        ending = why + (all ? " Auch die anderen Grafikeinstellungen haben nicht geholfen." : "");
        gone = now();
        if (Engine.running()) Engine.quit();
    }

    private static void shown() {
        note("erstes Bild nach " + span(now() - up));
        prefs().edit().putInt("weg_" + id, way).putInt("lief_" + id, way).commit();
        end();
    }
    private static void end() { game = null; hush(); }

    // ---- Misslingt der Laufzeit ein Download, zeigt sie dafür ein Fenster und tut danach nichts mehr. Der Grund steht nur in ihrem Protokoll.

    private static void listen() {
        hush();
        final Process p;
        try {
            p = new ProcessBuilder("logcat", "-v", "brief", "-T", new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date()), "preLaunchApp:E", "*:S").redirectErrorStream(true).start();
        } catch (IOException e) { Log.w(Second.TAG, "Protokoll", e); return; }
        ear = p;
        new Thread("port-protokoll") { @Override public void run() {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String l; (l = r.readLine()) != null; ) {
                    final String s = l.replaceFirst("^E/preLaunchApp\\(\\s*\\d+\\): (E: )?", "");
                    if (s.equals(l) || s.startsWith("\t") || s.startsWith("Caused by")) continue;
                    Second.ui.post(new Runnable() { @Override public void run() { if (ear == p) failed(s); } });
                }
            } catch (IOException e) { Log.i(Second.TAG, "Protokoll zu Ende"); }
        } }.start();
    }
    private static void hush() { if (ear != null) ear.destroy(); ear = null; }

    /** Das Vorbereiten ist misslungen. Was schon geladen ist, bleibt, deshalb reicht es meistens, noch einmal anzufangen. */
    private static void failed(String why) {
        if (game == null || between() || up > 0) return;
        hush();
        note("Vorbereiten misslungen: " + why);
        gone = now();
        if (++fails < 4) { again = same = true; Engine.quit(); return; }
        ending = "Der Windows-Teil ließ sich nicht herunterladen. Prüfe die Internetverbindung und tippe noch einmal auf „Starten“, dann geht es dort weiter.";
        Engine.quit();
    }

    // ---- Was ist los?

    private static void look() {
        final boolean[] own = new boolean[1], other = new boolean[1], steam = new boolean[1];
        final long[] spent = new long[1];
        final String[] real = { "" };
        final String exe = game.optString("exe").replaceAll(".*[/\\\\]", "");
        Engine.input.execute(new Runnable() { @Override public void run() {
            final TreeSet<String> names = new TreeSet<>();
            try {
                for (Object o : (List<?>) WineProcessSnapshotHelper.INSTANCE.readFromProc()) {
                    String n = ((ProcessInfo) o).name;
                    names.add(n);
                    String l = n.toLowerCase(Locale.ROOT);
                    // Was nicht zu Windows selbst gehört, hält den Start am Leben, auch ein Installationsprogramm. Als Spiel zählt nur seine eigene Datei
                    if (l.matches("steam(host32|host64|service|webhelper)?\\.exe")) { steam[0] = true; continue; }
                    boolean any = l.startsWith("msiexec") || !WineProcessSnapshotHelper.INSTANCE.isSystemProcessName(n) && l.endsWith(".exe");
                    if (any) other[0] = true;
                    if (l.contains("-shipping") && l.endsWith(".exe")) real[0] = n;
                    if (n.equalsIgnoreCase(exe) || l.contains("-shipping") || any && exe.isEmpty() && !l.matches("(wineboot|cmd|reg|ngen|msiexec|steamless|steamclient|vc_?redist|dxsetup|.*setup|.*redist).*")) {
                        own[0] = true;
                        spent[0] += spent(((ProcessInfo) o).pid);
                    }
                }
            } catch (RuntimeException e) { Log.w(Second.TAG, "Prozesse", e); }
            Second.ui.post(new Runnable() { @Override public void run() { judge(own[0], other[0], steam[0], real[0], spent[0], names); } });
        } });
    }
    /** Bisher verbrauchte Prozessorzeit eines Prozesses in Hundertstelsekunden. */
    private static long spent(int pid) {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/" + pid + "/stat"))) {
            String s = r.readLine();
            String[] f = s.substring(s.lastIndexOf(')') + 2).split(" ");
            return Long.parseLong(f[11]) + Long.parseLong(f[12]);
        } catch (IOException | RuntimeException e) { return 0; }
    }

    private static void judge(boolean own, boolean other, boolean steam, String real, long spent, TreeSet<String> names) {
        if (game == null || between()) return;
        String n = game.optString("n");
        long t = now();
        if (!real.isEmpty()) { ship = real; dead = 0; }
        else if (!ship.isEmpty()) {
            if (dead == 0) { dead = t; note("das Spiel ist weg" + (any ? ", sein Startbild steht noch" : "")); Ende.collect(ship, "Versuch " + (way + 1) + ", " + NAMES[way] + ", " + span(t - seen) + " nach dem Start", game); }
            else if (t - dead > 7000) { miss(n + " ist nach " + span(dead - seen) + " beim Laden abgestürzt.", false, true); return; }
        }
        if (own && seen == 0) { seen = active = t; note("das Spiel ist gestartet"); }
        if (seen > 0) Trace.follow();                               // dauert es länger, soll der Bericht sagen können, woran es liegt
        if (seen > 0 && t - seen > 60000) Trace.later();
        desk |= names.contains("explorer.exe");
        // Erst wenn der Desktop da ist, muss auch ein Programm laufen. Das echte Steam läuft nach dem Spiel noch weiter, es zählt nur davor
        if (own || other || names.isEmpty() || seen == 0 && (steam || !desk)) alive = t;
        // mehr als fünf Prozent eines Kerns zählt als Arbeit, auch wenn ein Programm dazukam oder endete
        if (spent < used || (spent - used) * 1000 > 5 * (t - counted)) { if (idle()) note("das Spiel arbeitet wieder"); active = t; }
        else if (idle() && t - active < 122000) note("das Spiel tut nichts mehr");
        used = spent;
        counted = t;
        final float share = single() ? seen > 0 ? 1 : 0 : Split.share();
        String list = "Programme " + names + ", Fenster " + Split.windows();
        if (!list.equals(things)) { things = list; note(list); }
        if (seen == 0) say(steam ? "Steam startet und meldet sich an." : "Windows startet.");
        else if (any && share < .5f) say(splash() ? n + " zeigt schon sein Startbild und lädt weiter." : n + " hat oben ein Fenster geöffnet.");
        else say(share < .5f ? n + " startet, noch ohne Bild." : n + " lädt, das Bild ist noch schwarz.");
        Object v = PluviaApp.Companion.getXServerView$app_legacyRelease();
        if (copying || seen == 0 || !(v instanceof SurfaceView) || ((SurfaceView) v).getWidth() == 0) return;
        final Bitmap b = Bitmap.createBitmap(WIDE, HIGH, Bitmap.Config.ARGB_8888);
        copying = true;
        try {
            PixelCopy.request((SurfaceView) v, b, new PixelCopy.OnPixelCopyFinishedListener() { @Override public void onPixelCopyFinished(int r) {
                copying = false;
                if (r == PixelCopy.SUCCESS) picture(b, share >= .5f);
                b.recycle();
            } }, Second.ui);
        } catch (IllegalArgumentException e) { copying = false; }   // die Fläche gibt es noch nicht
    }

    /** Ist auf dem oberen Bildschirm etwas zu sehen? Der Mauszeiger allein ist zu klein dafür. */
    private static void picture(Bitmap b, boolean big) {
        if (game == null || between()) return;
        int[] p = new int[WIDE * HIGH];
        b.getPixels(p, 0, WIDE, 0, 0, WIDE, HIGH);
        int n = 0;
        for (int c : p) if (Math.max(c >> 16 & 255, Math.max(c >> 8 & 255, c & 255)) >= LIT) n++;
        boolean lit = n * 1000 >= 3 * p.length;
        if (lit && !any) note("oben ist etwas zu sehen");
        any = lit;
        if (!lit) view = 0; else if (view == 0) view = now();
        hits = lit && big ? hits + 1 : 0;
        // Ein Startfenster ist noch kein Spiel, ein kleines Fenster auf Dauer schon. Das Startbild von Code Vein steht aber selbst minutenlang da
        if (hits >= 2 || view > 0 && now() - view > 90000 && !splash()) shown();
    }
    /** Ist oben nur das kleine Startbild eines Unreal-Spiels zu sehen? */
    private static boolean splash() { return !ship.isEmpty() && game != null && !game.optString("proj").isEmpty(); }

    private static String span(long ms) { long s = ms / 1000; return s < 100 ? s + " Sekunden" : (s + 30) / 60 + " Minuten"; }
    private static String clock(long ms) { long s = Math.max(0, ms / 1000); return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60; }

    /** Ein Satz dazu, wie lange es dauern darf. */
    static String hint() {
        return game == null || between() || up == 0 || game.optInt("gid") != Engine.VEIN ? "" : "Code Vein kann beim Starten mehrere Minuten brauchen, auch auf dem PC. Bleib solange in der App, sonst hält es an.";
    }
    /** Eine Zeile für das Titelbild oben. */
    static String line() { return game == null ? "" : up == 0 || between() ? said : said.replaceAll("\\.$", "") + " … " + clock(now() - up); }

    /** Der Stand für die Seite unten. */
    static JSONObject info() throws JSONException {
        if (game == null) return null;
        JSONObject o = new JSONObject().put("t", again ? same ? "Der Download ist abgebrochen. Die App versucht es gleich noch einmal." : "Die App startet das Spiel mit der nächsten Grafikeinstellung." : ending != null ? "Das Spiel wird beendet." : said).put("weg", way + 1).put("wege", WAYS).put("vor", before).put("spaet", late);
        if (up > 0 && !between()) {
            o.put("zeit", clock(now() - up)).put("s", (now() - up) / 1000).put("lang", hint()).put("still", idle());
            if (!late && way + 1 < WAYS && !worked()) { o.put("mehr", true); if (left() < 120000 || idle()) o.put("rest", clock(left())); }
        }
        return o;
    }

    // ---- Was bisher war, für den Bericht

    private static void note(String s) {
        Log.i(Second.TAG, "Start: " + s);
        String old = prefs().getString("startversuche", ""), t = new SimpleDateFormat("dd.MM. HH:mm:ss", Locale.ROOT).format(new Date()) + " " + s;
        String[] l = (old.isEmpty() ? t : old + "\n" + t).split("\n");
        if (l.length > 80) l = Arrays.copyOfRange(l, l.length - 80, l.length);
        prefs().edit().putString("startversuche", android.text.TextUtils.join("\n", l)).apply();
    }
    static void write(PrintWriter w) {
        w.println("\n== Starts");
        for (String l : prefs().getString("startversuche", "").split("\n")) { String t = Report.clean(l); if (t != null) w.println(t); }
        Trace.write(w);
    }
}
