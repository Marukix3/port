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
 * steht, was gerade passiert. Kommt kein Bild oder beendet sich das Spiel vorher, probiert die App von selbst die nächste Grafikeinstellung.
 * Die, mit der ein Bild kam, behält sie. Alles läuft auf dem Hauptfaden, nur die Prozessliste liest ein anderer.
 */
final class Start {
    /** Die Grafikeinstellungen in der Reihenfolge, in der sie an die Reihe kommen. */
    static final int PLAIN = 0, OLDER = 1, SINGLE = 2, WAYS = 3;
    private static final String[] NAMES = { "Standard", "ältere Treiber", "ohne geteiltes Bild" };
    private static final int WIDE = 160, HIGH = 90, LIT = 24;

    private static JSONObject game;                                 // der Start, der gerade begleitet wird, sonst null
    private static String id = "", said = "", before = "", things = "";
    private static int way, hits;
    private static long up, seen, looked, last, gone, view;
    private static boolean again, late, copying;
    /** Oben ist schon irgendetwas zu sehen, zum Beispiel ein Startfenster oder eine Meldung. */
    private static boolean any;
    private static volatile boolean program;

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
        up = seen = looked = last = gone = view = 0;
        hits = 0;
        again = late = copying = any = program = false;
        things = "";
        if (!next) before = "";
        say("Das Spiel wird vorbereitet.");
        note((next ? "Nächster Versuch" : "Start") + " mit Einstellung " + (way + 1) + ", " + NAMES[way]);
    }
    private static int version() {
        try { return Engine.app.getPackageManager().getPackageInfo(Engine.app.getPackageName(), 0).versionCode; } catch (Exception e) { return 1; }
    }

    static int way() { return way; }
    /** Läuft ein Start, bei dem noch kein Bild da war? */
    static boolean waiting() { return game != null; }
    /** Zwischen zwei Versuchen: Der alte wird beendet, der nächste beginnt gleich. */
    static boolean again() { return game != null && again; }
    static boolean visible() { return game == null || any; }
    /** Das Spiel läuft über eine Ausgabe, die kein zweites Bild für unten hergibt. */
    static boolean single() { return way == SINGLE; }
    static void say(String s) { said = s; }

    /** Der Benutzer hat abgebrochen oder der Start kam nicht zustande. */
    static void stop(String why) {
        if (game == null) return;
        note(why);
        game = null;
        again = false;
    }

    /** Gleich die nächste Einstellung probieren. */
    static void next() { if (game != null && !again) miss("Von Hand zur nächsten Einstellung.", true); }

    /** Läuft alle halbe Sekunde. */
    static void tick(String phase) {
        if (game == null) return;
        long t = now();
        if (last > 0 && (phase.equals("pause") || t - last > 4000)) {   // angehalten oder zugeklappt: Diese Zeit zählt nicht
            long d = t - last;
            if (up > 0) up += d;
            if (seen > 0) seen += d;
            if (view > 0) view += d;
        }
        last = t;
        if (phase.equals("pause")) return;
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
            if (game != null && !late && t - up > limit()) miss("Nach " + span(t - up) + " war noch kein Bild da.", false);
        } else if (up > 0) {
            if (gone == 0) gone = t;
            if (t - gone > 3000) miss("Das Spiel hat sich nach " + span(gone - up) + " selbst beendet, ohne ein Bild zu zeigen.", false);
        }
    }

    /** So lange darf es schwarz bleiben, gerechnet ab dem Start von Windows. Ab dem Start des Spiels sind es fünf Minuten. */
    private static long limit() {
        long most = prefs().getInt("frist", 300) * 1000L;
        return seen > 0 ? seen - up + most : most * 8 / 5;
    }
    private static boolean worked() { return prefs().getInt("lief_" + id, -1) == way; }

    private static void miss(String why, boolean asked) {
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
        if (Engine.running()) { late = true; return; }              // hier hilft nur noch der Mensch: warten, beenden oder einen Bericht schreiben
        boolean all = way == WAYS - 1 && !worked();
        if (all) prefs().edit().remove("weg_" + id).commit();
        game = null;
        Pane.js("gescheitert(" + JSONObject.quote(why + (all ? " Auch die anderen Grafikeinstellungen haben nicht geholfen." : "")) + ")");
    }

    private static void shown() {
        note("erstes Bild nach " + span(now() - up));
        prefs().edit().putInt("weg_" + id, way).putInt("lief_" + id, way).commit();
        game = null;
    }

    // ---- Was ist los?

    private static void look() {
        final boolean[] own = new boolean[1];
        final String exe = game.optString("exe").replaceAll(".*[/\\\\]", "");
        Engine.input.execute(new Runnable() { @Override public void run() {
            final TreeSet<String> names = new TreeSet<>();
            try {
                for (Object o : (List<?>) WineProcessSnapshotHelper.INSTANCE.readFromProc()) {
                    String n = ((ProcessInfo) o).name;
                    names.add(n);
                    boolean helper = WineProcessSnapshotHelper.INSTANCE.isSystemProcessName(n) || n.toLowerCase(Locale.ROOT).matches("(wineboot|cmd|reg|regedit|regsvr32|wineserver|ngen).*");
                    if (n.equalsIgnoreCase(exe) || n.toLowerCase(Locale.ROOT).contains("-shipping") || !helper && n.toLowerCase(Locale.ROOT).endsWith(".exe")) own[0] = true;
                }
            } catch (RuntimeException e) { Log.w(Second.TAG, "Prozesse", e); }
            Second.ui.post(new Runnable() { @Override public void run() { judge(own[0], names); } });
        } });
    }

    private static void judge(boolean own, TreeSet<String> names) {
        if (game == null || again) return;
        String n = game.optString("n");
        if (own && seen == 0) { seen = now(); program = true; note("das Spiel ist gestartet"); }
        final float share = single() ? seen > 0 ? 1 : 0 : Split.share();
        String t = "Programme " + names + ", Fenster " + Split.windows();
        if (!t.equals(things)) { things = t; note(t); }
        if (seen == 0) say("Windows startet.");
        else if (any && share < .5f) say(n + " hat oben ein Fenster geöffnet.");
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
        if (game == null || again) return;
        int[] p = new int[WIDE * HIGH];
        b.getPixels(p, 0, WIDE, 0, 0, WIDE, HIGH);
        int n = 0;
        for (int c : p) if (Math.max(c >> 16 & 255, Math.max(c >> 8 & 255, c & 255)) >= LIT) n++;
        boolean lit = n * 1000 >= 3 * p.length;
        if (lit && !any) note("oben ist etwas zu sehen");
        any = lit;
        if (!lit) view = 0; else if (view == 0) view = now();
        hits = lit && big ? hits + 1 : 0;
        if (hits >= 2 || view > 0 && now() - view > 90000) shown();  // ein Startfenster ist noch kein Spiel, ein kleines Fenster auf Dauer schon
    }

    private static String span(long ms) { long s = ms / 1000; return s < 100 ? s + " Sekunden" : (s + 30) / 60 + " Minuten"; }
    private static String clock(long ms) { long s = Math.max(0, ms / 1000); return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60; }

    /** Eine Zeile für das Titelbild oben. */
    static String line() { return game == null ? "" : up == 0 || again ? said : said.replaceAll("\\.$", "") + " … " + clock(now() - up); }

    /** Der Stand für die Seite unten. */
    static JSONObject info() throws JSONException {
        if (game == null) return null;
        JSONObject o = new JSONObject().put("t", again ? "Die App startet das Spiel mit der nächsten Grafikeinstellung." : said).put("weg", way + 1).put("wege", WAYS).put("vor", before).put("spaet", late);
        if (up > 0 && !again) {
            o.put("zeit", clock(now() - up)).put("s", (now() - up) / 1000);
            if (!late && way + 1 < WAYS && !worked()) o.put("rest", clock(limit() - (now() - up)));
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
    }
}
