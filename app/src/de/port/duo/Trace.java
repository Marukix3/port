package de.port.duo;

import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Misst ein paar Sekunden lang, womit das Spiel und der Windows-Teil gerade beschäftigt sind: Prozessorzeit je Thread, die Zähler der mitgelieferten
 * Prozessor-Übersetzung (siehe PortStats.h dort) und die Stellen im Programm, an denen die beschäftigten Threads stehen. Dauert ein Start zu lange, sagt
 * das, woran es liegt. Es wird nur gelesen.
 */
final class Trace {
    private static final long BASE = 0x450000000L, STEP = 0x10000000L, MARK = 0x3158454654524F50L;   // "PORTFEX1"
    private static final int CALLS = 1024, SLOTS = 256, SLOT = 128, NAMES = 0xb000, ALL = NAMES + CALLS * 8, ROUNDS = 60;

    private static String last = "";
    private static long when;

    private Trace() {}

    /** Die letzte Messung, für den Bericht. */
    static synchronized void write(PrintWriter w) { if (!last.isEmpty()) w.println("\n== Auslastung\n" + last); }

    /** Misst im Hintergrund, höchstens alle zwei Minuten. */
    static void later() {
        long t = SystemClock.uptimeMillis();
        if (when > 0 && t - when < 120000) return;
        when = t;
        new Thread("port-messung") { @Override public void run() { now(); } }.start();
    }
    /** Misst sofort. Das dauert etwa drei Sekunden. */
    static synchronized void now() {
        StringBuilder o = new StringBuilder();
        try { measure(o); } catch (RuntimeException e) { Log.w(Second.TAG, "Messung", e); o.append("abgebrochen: ").append(e).append('\n'); }
        last = o.toString();
    }

    private static final class Task { int pid, tid; String name = ""; long user, kernel, wait, yield; long[] d = new long[4]; char state = '?'; }

    private static void measure(StringBuilder o) {
        Map<Integer, String> all = programs();
        int game = -1, score = 0;
        for (Map.Entry<Integer, String> e : all.entrySet()) {
            String n = e.getValue().toLowerCase(Locale.ROOT), want = Engine.game == null ? "" : Engine.game.optString("exe").replaceAll(".*[/\\\\]", "").toLowerCase(Locale.ROOT);
            int s = n.endsWith("-shipping.exe") ? 3 : n.equals(want) ? 2 : 0;
            if (s > score) { score = s; game = e.getKey(); }
        }
        o.append("Spiel ").append(game < 0 ? "läuft nicht" : all.get(game)).append('\n');
        List<Task> a = tasks(all);
        long t0 = SystemClock.elapsedRealtimeNanos();
        FileDescriptor mem = null;
        try {
            if (game > 0) mem = Os.open("/proc/" + game + "/mem", OsConstants.O_RDONLY, 0);
        } catch (ErrnoException e) { o.append("Speicher nicht lesbar: ").append(e.getMessage()).append('\n'); }
        long stats = 0;
        for (int i = 0; i < 8 && mem != null && stats == 0; i++) { ByteBuffer b = get(mem, BASE + i * STEP, 8); if (b != null && b.getLong(0) == MARK) stats = BASE + i * STEP; }
        ByteBuffer before = stats == 0 ? null : get(mem, stats, ALL);
        Map<Integer, Map<Long, Integer>> spots = new HashMap<>();   // Thread, Stelle, wie oft
        Map<Integer, Map<String, Integer>> calls = new HashMap<>(); // Thread, Systemaufruf des Kerns, wie oft
        Map<Long, Integer> sizes = new HashMap<>();
        List<Integer> hot = before == null ? new ArrayList<Integer>() : busy(a, game, 12);
        for (int r = 0; r < ROUNDS; r++) {
            SystemClock.sleep(50);
            if (before == null) continue;
            for (int i = 0; i < SLOTS; i++) {
                int at = 0x3000 + i * SLOT, tid = before.getInt(at + 8);
                if (before.getInt(at + 12) == 0) continue;
                long frame = before.getLong(at);
                ByteBuffer h = get(mem, frame, 8), k = h == null ? null : get(mem, h.getLong(0), 4), e = k == null ? null : get(mem, h.getLong(0) + (k.getInt(0) & 0xffffffffL), 24);
                long rip = e == null ? 0 : e.getLong(8);
                if (rip == 0) continue;
                sizes.put(rip, (int) Math.min(8192, e.getLong(16)));
                add(spots, tid, rip);
            }
            for (int tid : hot) add(calls, tid, syscall(game, tid));
        }
        ByteBuffer after = stats == 0 ? null : get(mem, stats, ALL);
        double s = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9;
        Map<Integer, Task> old = new HashMap<>();
        for (Task x : a) old.put(x.tid, x);
        List<Task> b = tasks(programs());
        Map<Integer, long[]> sum = new LinkedHashMap<>();
        for (Task x : b) {
            Task y = old.get(x.tid);
            if (y == null) y = new Task();
            x.d = new long[] { x.user - y.user, x.kernel - y.kernel, x.wait - y.wait, x.yield - y.yield };
            long[] p = sum.get(x.pid);
            if (p == null) sum.put(x.pid, p = new long[4]);
            for (int i = 0; i < 4; i++) p[i] += x.d[i];
        }
        o.append(String.format(Locale.ROOT, "gemessen %.1f s, Angaben in Prozent eines Kerns: Programm, Kern, Wechsel je Sekunde\n", s));
        for (Map.Entry<Integer, long[]> e : sum.entrySet()) if (e.getValue()[0] + e.getValue()[1] > s) o.append("Prozess ").append(all.get(e.getKey())).append(line(e.getValue(), s)).append('\n');
        Collections.sort(b, new Comparator<Task>() { @Override public int compare(Task x, Task y) { return Long.compare(y.d[0] + y.d[1], x.d[0] + x.d[1]); } });
        Map<Long, String> modules = new HashMap<>();
        int shown = 0, own = 0;
        for (Task x : b) {
            int slot = x.pid == game ? slot(after, x) : -1;
            // Unter einem Prozent lohnt nicht. Steht aber das ganze Spiel, dann zählt, wo seine Threads warten
            if (x.d[0] + x.d[1] > s && shown < 14) shown++; else if (slot < 0 || own >= 5) continue;
            if (slot >= 0) own++;
            o.append("Thread ").append(all.get(x.pid)).append(' ').append(x.name).append(' ').append(x.state).append(line(x.d, s)).append('\n');
            if (x.pid != game) continue;
            if (calls.containsKey(x.tid)) o.append("  im Kern ").append(top(calls.get(x.tid), 5)).append('\n');
            if (slot < 0) continue;
            long f = before.getLong(8);
            if (f > 0 && before.getInt(slot + 8) == after.getInt(slot + 8)) o.append(String.format(Locale.ROOT, "  Übersetzen %.1f %%, Ausnahmen %.1f %%, neue Stücke %.0f/s, Nachschlagen %.0f/s, Code geändert %.0f/s, krumme Zugriffe %.0f/s\n",
                diff(before, after, slot + 24) * 100.0 / f / s, diff(before, after, slot + 32) * 100.0 / f / s, diff(before, after, slot + 88) / s, diff(before, after, slot + 64) / s, diff(before, after, slot + 48) / s, diff(before, after, slot + 40) / s));
            Map<Long, Integer> m = spots.get(after.getInt(slot + 8));
            if (m == null) continue;
            List<Map.Entry<Long, Integer>> l = new ArrayList<>(m.entrySet());
            Collections.sort(l, new Comparator<Map.Entry<Long, Integer>>() { @Override public int compare(Map.Entry<Long, Integer> p, Map.Entry<Long, Integer> q) { return q.getValue() - p.getValue(); } });
            o.append("  ").append(l.size()).append(" Stellen bei ").append(ROUNDS).append(" Blicken\n");
            for (int i = 0; i < l.size() && i < 10; i++) o.append("    ").append(l.get(i).getValue()).append("x ").append(spot(mem, l.get(i).getKey(), sizes.get(l.get(i).getKey()), modules)).append('\n');
        }
        if (after != null) {
            o.append(String.format(Locale.ROOT, "Übersetzung seit dem Start, in Klammern je Sekunde: Code geändert %s, in Code gelesen %s, misslungen %s, offen %s, in Code kopiert %s, Ausnahmen %s, geprüfter Code geändert %s\n",
                both(before, after, 16, s), both(before, after, 24, s), both(before, after, 32, s), both(before, after, 40, s), both(before, after, 48, s), both(before, after, 56, s), both(before, after, 64, s)));
            o.append("Systemaufrufe ").append(counts(mem, before, after, 0x1000, s)).append('\n');
            o.append("davon selbst ausgelöst ").append(counts(mem, before, after, 0x2000, s)).append('\n');
        } else if (mem != null) o.append("Die mitgelieferte Übersetzung läuft nicht.\n");
        if (mem != null) try { Os.close(mem); } catch (ErrnoException e) { Log.w(Second.TAG, e); }
    }

    private static <K> void add(Map<Integer, Map<K, Integer>> m, int tid, K key) {
        Map<K, Integer> x = m.get(tid);
        if (x == null) m.put(tid, x = new HashMap<>());
        Integer n = x.get(key);
        x.put(key, n == null ? 1 : n + 1);
    }
    private static String line(long[] d, double s) { return String.format(Locale.ROOT, " %.0f + %.0f, %.0f/s freiwillig, %.0f/s gedrängt", d[0] / s, d[1] / s, d[2] / s, d[3] / s); }
    private static long diff(ByteBuffer a, ByteBuffer b, int at) { return b.getLong(at) - a.getLong(at); }
    private static String both(ByteBuffer a, ByteBuffer b, int at, double s) { return b.getLong(at) + " (" + Math.round(diff(a, b, at) / s) + ")"; }
    private static String top(Map<String, Integer> m, int n) {
        List<Map.Entry<String, Integer>> l = new ArrayList<>(m.entrySet());
        Collections.sort(l, new Comparator<Map.Entry<String, Integer>>() { @Override public int compare(Map.Entry<String, Integer> p, Map.Entry<String, Integer> q) { return q.getValue() - p.getValue(); } });
        StringBuilder o = new StringBuilder();
        for (int i = 0; i < l.size() && i < n; i++) o.append(i > 0 ? ", " : "").append(l.get(i).getKey()).append(' ').append(l.get(i).getValue()).append('x');
        return o.toString();
    }
    private static String counts(FileDescriptor mem, ByteBuffer a, ByteBuffer b, int at, double s) {
        Map<String, Integer> m = new HashMap<>();
        for (int i = 0; i < CALLS; i++) {
            int n = b.getInt(at + i * 4), d = n - a.getInt(at + i * 4);
            if (n == 0) continue;
            ByteBuffer x = get(mem, b.getLong(NAMES + i * 8), 40);
            m.put((x == null ? "Nr. " + i : text(x.array())) + " (" + Math.round(d / s) + "/s)", n);
        }
        return m.isEmpty() ? "keine" : top(m, 16);
    }

    // ---- Prozesse und Threads

    private static Map<Integer, String> programs() {
        Map<Integer, String> m = new TreeMap<>();
        File[] l = new File("/proc").listFiles();
        int me = android.os.Process.myPid();
        if (l != null) for (File f : l) {
            if (!f.getName().matches("\\d+")) continue;
            byte[] b = new byte[512];
            try (InputStream in = new FileInputStream(new File(f, "cmdline"))) {
                int k = in.read(b);
                if (k <= 0) continue;
                String s = new String(b, 0, k, "UTF-8").split("\0")[0].trim();
                m.put(Integer.parseInt(f.getName()), Integer.parseInt(f.getName()) == me ? "App" : s.substring(Math.max(s.lastIndexOf('\\'), s.lastIndexOf('/')) + 1));
            } catch (IOException e) { continue; }                    // gehört einer anderen App
        }
        return m;
    }
    private static List<Task> tasks(Map<Integer, String> all) {
        List<Task> r = new ArrayList<>();
        for (int pid : all.keySet()) {
            File[] l = new File("/proc/" + pid + "/task").listFiles();
            if (l != null) for (File f : l) {
                Task t = new Task();
                t.pid = pid;
                try (BufferedReader s = new BufferedReader(new FileReader(new File(f, "stat"))); BufferedReader c = new BufferedReader(new FileReader(new File(f, "status")))) {
                    t.tid = Integer.parseInt(f.getName());
                    String x = s.readLine();
                    t.name = x.substring(x.indexOf('(') + 1, x.lastIndexOf(')'));
                    String[] p = x.substring(x.lastIndexOf(')') + 2).split(" ");
                    t.state = p[0].charAt(0);
                    t.user = Long.parseLong(p[11]);
                    t.kernel = Long.parseLong(p[12]);
                    for (String q; (q = c.readLine()) != null; ) {
                        if (q.startsWith("voluntary")) t.wait = Long.parseLong(q.replaceAll("\\D", ""));
                        if (q.startsWith("nonvoluntary")) t.yield = Long.parseLong(q.replaceAll("\\D", ""));
                    }
                    r.add(t);
                } catch (IOException | RuntimeException e) { continue; }   // der Thread ist gerade zu Ende
            }
        }
        return r;
    }
    /** Die Threads des Spiels, die bisher am meisten gerechnet haben. */
    private static List<Integer> busy(List<Task> a, int pid, int n) {
        List<Task> l = new ArrayList<>();
        for (Task t : a) if (t.pid == pid) l.add(t);
        Collections.sort(l, new Comparator<Task>() { @Override public int compare(Task x, Task y) { return Long.compare(y.user + y.kernel, x.user + x.kernel); } });
        List<Integer> r = new ArrayList<>();
        for (int i = 0; i < l.size() && i < n; i++) r.add(l.get(i).tid);
        return r;
    }
    /** Steht ein Thread im Kern, dann in welchem Aufruf? */
    private static String syscall(int pid, int tid) {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/" + pid + "/task/" + tid + "/syscall"))) {
            String s = r.readLine();
            return s == null ? "?" : s.split(" ")[0];
        } catch (IOException e) { return "?"; }
    }

    // ---- Speicher des Spiels

    private static ByteBuffer get(FileDescriptor mem, long at, int len) {
        if (at < 0x10000 || at > 0x7fffffffffffL) return null;
        byte[] b = new byte[len];
        try {
            int k = 0;
            while (k < len) { int r = Os.pread(mem, b, k, len - k, at + k); if (r <= 0) return null; k += r; }
            return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        } catch (ErrnoException | IOException e) { return null; }
    }
    /** Der Platz eines Threads in den Zählern. Gesucht wird die Nummer, die ihm der Kern gegeben hat, Windows hat eigene. */
    private static int slot(ByteBuffer b, Task t) {
        if (b == null) return -1;
        for (int i = 0; i < SLOTS; i++) {
            int at = 0x3000 + i * SLOT;
            if (b.getInt(at + 12) != 0 && b.getInt(at + 20) == t.tid) return at;
        }
        return -1;
    }
    private static String spot(FileDescriptor mem, long rip, int size, Map<Long, String> modules) {
        String where = Long.toHexString(rip);
        for (long p = rip & ~0xffffL, n = 0; n < 8192 && p > 0; p -= 0x10000, n++) {
            String m = modules.get(p);
            if (m == null) { ByteBuffer h = get(mem, p, 4096); m = h != null && h.getShort(0) == 0x5a4d ? module(mem, p, h) : ""; modules.put(p, m); }
            if (!m.isEmpty()) { where = m + "+" + Long.toHexString(rip - p); break; }
        }
        ByteBuffer c = get(mem, rip, Math.max(16, size));
        StringBuilder o = new StringBuilder(where).append(", ").append(size).append(" Bytes");
        if (c == null) return o.toString();
        int[] n = new int[7];
        for (int i = 0; i + 2 < c.limit(); i++) {
            int x = c.get(i) & 255, y = c.get(i + 1) & 255, z = c.get(i + 2) & 255;
            if (x == 0x0f && y == 0xa2) n[0]++;
            if (x == 0x0f && y == 0x31) n[1]++;
            if (x == 0x0f && y == 0x01 && z == 0xf9) n[2]++;
            if (x == 0x0f && y == 0x05) n[3]++;
            if (x == 0xf3 && y == 0x90) n[4]++;
            if (x == 0xf0) n[5]++;
            if (x == 0x0f && y == 0x01 && z == 0xd0) n[6]++;
        }
        String[] k = { "cpuid", "rdtsc", "rdtscp", "syscall", "pause", "lock", "xgetbv" };
        for (int i = 0; i < k.length; i++) if (n[i] > 0) o.append(' ').append(k[i]).append(' ').append(n[i]);
        o.append(", beginnt mit");
        for (int i = 0; i < 16; i++) o.append(String.format(" %02x", c.get(i)));
        return o.toString();
    }
    private static String module(FileDescriptor mem, long base, ByteBuffer h) {
        int pe = h.getInt(0x3c);
        if (pe <= 0 || pe > 3800 || h.getInt(pe) != 0x4550) return "";
        int ex = h.getInt(pe + 24 + 112);
        ByteBuffer d = ex == 0 ? null : get(mem, base + (ex & 0xffffffffL), 16), n = d == null ? null : get(mem, base + (d.getInt(12) & 0xffffffffL), 40);
        String s = n == null ? "" : text(n.array());
        return s.isEmpty() ? base == 0x140000000L ? "EXE" : "Bild " + Long.toHexString(base) : s;
    }
    private static String text(byte[] b) { int e = 0; while (e < b.length && b[e] >= 32 && b[e] < 127) e++; return new String(b, 0, e); }
}
