package de.port.duo;

import android.util.Log;
import app.gamenative.utils.GuestOutputTail;
import com.winlator.container.Container;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import org.json.JSONObject;

/**
 * Hält fest, wie ein Spiel geendet hat, solange die Spuren noch frisch sind: was es zuletzt gemeldet hat, was von ihm noch da ist, und seinen eigenen
 * Absturzbericht. Das kommt in den Bericht, auch wenn die App inzwischen neu gestartet wurde.
 */
final class Ende {
    private static final int KEEP = 3, LINES = 2500;
    private static int next;

    private Ende() {}

    private static File file(int i) { return new File(Engine.app.getFilesDir(), "duo_ende_" + i + ".txt"); }

    /** Ein Start von Hand beginnt, was vorher war, zählt nicht mehr. */
    static void begin() {
        next = 0;
        for (int i = 0; i < KEEP; i++) file(i).delete();
        for (File f : traces()) f.delete();
        for (File f : written()) f.delete();
    }

    /** Was die Übersetzung bei einem verbotenen Zugriff aufschreibt: die letzten Codestücke mit allen Registern, den Stapel und die geladenen Dateien. */
    private static final String TRACE = "duo_spur_";
    private static File[] list(File dir) {
        File[] l = dir == null ? null : dir.listFiles(new java.io.FilenameFilter() { @Override public boolean accept(File d, String n) { return n.startsWith(TRACE) && n.endsWith(".bin"); } });
        return l == null ? new File[0] : l;
    }
    /** Aufgehobene, aus den letzten Versuchen. */
    static File[] traces() { return list(Engine.app.getFilesDir()); }
    /** Solche, die noch in Laufwerk C des Spiels liegen. */
    private static File[] written() {
        try {
            Container c = Engine.game == null ? null : Engine.container(Engine.game);
            return list(c == null ? null : new File(c.getRootDir(), ".wine/drive_c"));
        } catch (Exception e) { return new File[0]; }
    }
    /** Hebt sie auf, damit der nächste Versuch sie nicht überschreibt. */
    static synchronized void keep(String mark) {
        for (File f : written()) {
            File to = new File(Engine.app.getFilesDir(), TRACE + mark + "_" + f.getName().substring(TRACE.length()));
            if (!f.renameTo(to)) Log.w(Second.TAG, "Spur bleibt liegen: " + f);
        }
    }

    /** Das Spiel ist gerade weg. Sammelt im Hintergrund ein, was noch da ist. exe: der Name des Programms, das es war. */
    static void collect(final String exe, final String what, final JSONObject g) {
        final int number = next++;
        final File f = file(number % KEEP);
        new Thread("port-ende") { @Override public void run() {
            try (PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(f), "UTF-8"))) {
                w.println(new Date() + " " + what);
                Trace.remains(exe, w);
                keep("" + (number % KEEP + 1));
                own(g, w);
                w.println("-- Zuletzt gemeldet");
                tail(new StringReaderLines(GuestOutputTail.INSTANCE.snapshot()), w, "(?s)info:    .*|evshim.*|_r_debug.*");
                w.println("-- Android dazu");
                Process p = new ProcessBuilder("logcat", "-d", "-v", "time", "-t", "4000").redirectErrorStream(true).start();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"))) {
                    tail(new ReaderLines(r), w, "(?s).*(type=1400 audit|TrafficStats|InputMethodManager|System\\.out|PowerMetrics|ViewRootImpl|AdrenoVK|FileUtils|ContentsManager).*");
                }
            } catch (Exception e) { Log.w(Second.TAG, "Ende", e); }
        } }.start();
    }

    private interface Lines { String next() throws IOException; }
    private static final class StringReaderLines implements Lines {
        private final String[] l; private int i;
        StringReaderLines(String s) { l = s.split("\n"); }
        @Override public String next() { return i < l.length ? l[i++] : null; }
    }
    private static final class ReaderLines implements Lines {
        private final BufferedReader r;
        ReaderLines(BufferedReader r) { this.r = r; }
        @Override public String next() throws IOException { return r.readLine(); }
    }
    /** Die letzten Zeilen ohne das, was nie weiterhilft. */
    private static void tail(Lines in, PrintWriter w, String without) throws IOException {
        ArrayDeque<String> q = new ArrayDeque<>();
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(without);
        for (String l; (l = in.next()) != null; ) {
            if (p.matcher(l).matches()) continue;
            String t = Report.clean(l);
            if (t == null) continue;
            q.addLast(t.length() > 700 ? t.substring(0, 700) : t);
            if (q.size() > LINES) q.removeFirst();
        }
        for (String l : q) w.println(l);
    }

    /** Spiele mit der Unreal Engine schreiben nach einem Absturz selbst auf, was war. */
    private static void own(JSONObject g, PrintWriter w) {
        try {
            String project = g == null ? "" : g.optString("proj");
            Container c = project.isEmpty() ? null : Engine.container(g);
            if (c == null) return;
            File s = Unreal.saved(c, project);
            w.println("-- Ordner des Spiels");
            List<File> all = new ArrayList<>();
            list(s, all, 0);
            for (File f : all) w.println(f.length() + " " + new Date(f.lastModified()) + " " + f.getPath().substring(s.getPath().length()));
            File[] a = all.toArray(new File[0]);
            Arrays.sort(a, new Comparator<File>() { @Override public int compare(File x, File y) { return Long.compare(y.lastModified(), x.lastModified()); } });
            int n = 0;
            for (File f : a) {
                if (!f.getPath().matches("(?i).*/(Crashes|Logs)/.*\\.(xml|runtime-xml|txt|log|ini)") || n++ >= 3) continue;
                w.println("-- " + f.getName());
                for (String l : text(f, 60000).split("\n")) { String t = Report.clean(l); if (t != null) w.println(t.length() > 2000 ? t.substring(0, 2000) : t); }
            }
        } catch (Exception e) { w.println("nicht lesbar: " + e); }
    }
    private static void list(File d, List<File> all, int deep) {
        File[] l = d.listFiles();
        if (l != null) for (File f : l) { if (f.isDirectory()) { if (deep < 5) list(f, all, deep + 1); } else if (all.size() < 200) all.add(f); }
    }
    /** Das Ende einer Textdatei, auch wenn sie in UTF-16 geschrieben ist. */
    private static String text(File f, int most) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = new FileInputStream(f)) {
            long skip = Math.max(0, f.length() - most) & ~1L;
            while (skip > 0) { long k = in.skip(skip); if (k <= 0) break; skip -= k; }
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        }
        byte[] b = o.toByteArray();
        int zeros = 0;
        for (int i = 1; i < b.length && i < 400; i += 2) if (b[i] == 0) zeros++;
        return new String(b, zeros > 100 ? "UTF-16LE" : "UTF-8");
    }

    static void write(PrintWriter w) {
        for (int i = 0; i < KEEP; i++) {
            if (!file(i).isFile()) continue;
            w.println("\n== Ende des Spiels " + (i + 1));
            try (BufferedReader r = new BufferedReader(new FileReader(file(i)))) { for (String l; (l = r.readLine()) != null; ) w.println(l); }
            catch (IOException e) { w.println("nicht lesbar: " + e); }
        }
    }
}
