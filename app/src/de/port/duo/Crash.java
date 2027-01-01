package de.port.duo;

import android.app.ActivityManager;
import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** Android merkt sich, warum Prozesse der App endeten. Daraus wird ein Satz für die Startseite und ein Abschnitt im Bericht. */
final class Crash {
    private Crash() {}

    private static List<ApplicationExitInfo> exits(Context c) {
        if (Build.VERSION.SDK_INT < 30) return Collections.emptyList();
        return ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getHistoricalProcessExitReasons(null, 0, 12);
    }

    /** Merkt sich, was die App gerade tut: kopieren, spiel oder nichts Besonderes. Nach einem Absturz ist das der Hinweis, wo es passiert ist. */
    static void step(Context c, String what) { Engine.prefs(c).edit().putString("schritt", what).apply(); }

    /**
     * Der neueste unerwartete Grund seit der letzten Frage: t ist ein Satz, was der Schritt, voll heißt, der Arbeitsspeicher war voll. Ohne Absturz leer.
     * Dass Android eine App im Hintergrund beendet, zählt nicht.
     */
    static String last(Context c) throws JSONException {
        SharedPreferences p = Engine.prefs(c);
        long seen = p.getLong("absturz", 0), newest = seen;
        String s = "", was = p.getString("schritt", "");
        boolean full = false;
        for (ApplicationExitInfo e : exits(c)) {
            if (e.getTimestamp() <= seen) continue;
            newest = Math.max(newest, e.getTimestamp());
            boolean front = e.getImportance() <= RunningAppProcessInfo.IMPORTANCE_VISIBLE;
            if (s.isEmpty() && c.getPackageName().equals(e.getProcessName())) { s = why(e.getReason(), front); full = e.getReason() == ApplicationExitInfo.REASON_LOW_MEMORY; }
        }
        if (newest != seen || !was.isEmpty()) p.edit().putLong("absturz", newest).remove("schritt").apply();
        return s.isEmpty() ? "" : new JSONObject().put("t", s).put("was", was).put("voll", full).toString();
    }
    private static String why(int reason, boolean front) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH: return "ein Fehler in der App selbst.";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "ein Fehler in der Grafik oder im Windows-Teil.";
            case ApplicationExitInfo.REASON_ANR: return "die App hat nicht mehr reagiert.";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return front ? "der Arbeitsspeicher war voll." : "";
            case ApplicationExitInfo.REASON_SIGNALED: return front ? "Android hat die App beendet." : "";
            default: return "";
        }
    }

    static void write(Context c, PrintWriter w) {
        w.println("\n== Frühere Beendigungen");
        for (ApplicationExitInfo e : exits(c)) {
            w.println(new Date(e.getTimestamp()) + " " + e.getProcessName() + ", Grund " + e.getReason() + ", Status " + e.getStatus() + ", Wichtigkeit " + e.getImportance() + ", Speicher " + e.getPss() / 1024 + " MB, " + e.getDescription());
            try (InputStream in = e.getTraceInputStream()) {
                if (in == null) continue;
                if (e.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE) tombstone(read(in, 8 << 20), w);
                else if (e.getReason() == ApplicationExitInfo.REASON_ANR) for (String l : new String(read(in, 200000), "UTF-8").split("\n")) { String t = Report.clean(l); if (t != null) w.println("  " + t); }
            } catch (Exception x) { w.println("  nicht lesbar: " + x); }
        }
    }
    private static byte[] read(InputStream in, int most) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[65536];
        for (int n; o.size() < most && (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toByteArray();
    }

    // ---- Androids Absturzbericht für nativen Code (tombstone.proto). Übernommen werden nur Signal, Meldung und der Weg durch den Code.
    // Speicherauszüge und Protokolle darin bleiben weg, in ihnen kann alles Mögliche stehen.

    /** Ein Feld einer Protobuf-Nachricht: Nummer, Zahl oder Ausschnitt. */
    private static final class Field { int no, from, to; long num; }
    private static List<Field> fields(byte[] b, int from, int to) {
        List<Field> l = new ArrayList<>();
        int[] p = { from };
        while (p[0] < to) {
            long tag = varint(b, p, to);
            Field f = new Field();
            f.no = (int) (tag >>> 3);
            int kind = (int) (tag & 7);
            if (kind == 0) f.num = varint(b, p, to);
            else if (kind == 1) p[0] += 8;
            else if (kind == 5) p[0] += 4;
            else if (kind == 2) { int n = (int) varint(b, p, to); f.from = p[0]; f.to = Math.min(to, p[0] + Math.max(0, n)); p[0] = f.to; }
            else break;
            l.add(f);
        }
        return l;
    }
    private static long varint(byte[] b, int[] p, int to) {
        long r = 0;
        for (int s = 0; p[0] < to && s < 64; s += 7) { byte x = b[p[0]++]; r |= (long) (x & 127) << s; if (x >= 0) break; }
        return r;
    }
    private static String text(byte[] b, Field f) throws IOException { String t = Report.clean(new String(b, f.from, f.to - f.from, "UTF-8")); return t == null ? "…" : t; }

    static void tombstone(byte[] b, PrintWriter w) throws IOException {
        List<Field> all = fields(b, 0, b.length);
        long tid = 0;
        for (Field f : all) {
            if (f.no == 6) tid = f.num;
            if (f.no == 10) for (Field s : fields(b, f.from, f.to)) if (s.no == 2 || s.no == 4) w.println("  Signal " + text(b, s));
            if (f.no == 14) w.println("  Meldung " + text(b, f));
        }
        for (Field f : all) if (f.no == 16) {                       // threads: Nummer -> Faden
            long id = 0;
            Field thread = null;
            for (Field s : fields(b, f.from, f.to)) { if (s.no == 1) id = s.num; else if (s.no == 2) thread = s; }
            if (id != tid || thread == null) continue;
            int n = 0;
            for (Field s : fields(b, thread.from, thread.to)) {
                if (s.no == 2) w.println("  Faden " + text(b, s));
                if (s.no != 4 || n++ > 40) continue;
                long at = 0, off = 0;
                String fn = "", file = "";
                for (Field q : fields(b, s.from, s.to)) { if (q.no == 1) at = q.num; else if (q.no == 4) fn = text(b, q); else if (q.no == 5) off = q.num; else if (q.no == 6) file = text(b, q); }
                w.println("  #" + (n - 1) + " " + Long.toHexString(at) + " " + file.replaceAll(".*/", "") + " " + fn + (fn.isEmpty() ? "" : "+" + off));
            }
        }
    }
}
