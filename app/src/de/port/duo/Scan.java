package de.port.duo;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Liest aus einem laufenden Unreal-Spiel, wie seine Daten aufgebaut sind: Klassen, Werte und Teile der Oberfläche mit ihren Stellen im Speicher.
 * Das ist die Grundlage, um später Karte und Items direkt aus dem Spiel zu zeigen. Es wird nur gelesen, und nur aus dem Spiel, das die App selbst
 * gestartet hat. Gedacht für Unreal 4 bis Version 4.22, andere Spiele werden höflich übersprungen.
 */
final class Scan {
    private static final int HEAD = 0x28, ITEM = 24, CHUNK = 16384;
    private static final long LOW = 0x10000, HIGH = 0x7fffffffffffL;
    private final FileDescriptor mem;
    private final PrintWriter out;
    private final List<long[]> map = new ArrayList<>();
    private long base, names;
    private int nameAt;
    private final Map<Integer, String> cache = new HashMap<>();
    private long[] ptr, cls, outer;
    private int[] id;
    private int n;
    private final Map<Long, Integer> where = new HashMap<>();

    private Scan(int pid, String program, PrintWriter out) throws Exception {
        this.out = out;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/" + pid + "/maps"))) {
            for (String s; (s = r.readLine()) != null; ) {
                int a = s.indexOf('-'), b = s.indexOf(' ');
                if (s.charAt(b + 1) != 'r') continue;
                long from = Long.parseUnsignedLong(s.substring(0, a), 16), to = Long.parseUnsignedLong(s.substring(a + 1, b), 16);
                if (to > 0) map.add(new long[] { from, to });
                if (base == 0 && s.toLowerCase().endsWith("/" + program.toLowerCase())) base = from;
            }
        }
        mem = Os.open("/proc/" + pid + "/mem", OsConstants.O_RDONLY, 0);
    }

    // ---- Prozess finden

    /** Name des Programms hinter einem Prozess, zum Beispiel CodeVein-Win64-Shipping.exe, oder leer. */
    private static String program(File proc) {
        byte[] b = new byte[1024];
        try (InputStream in = new FileInputStream(new File(proc, "cmdline"))) {
            int k = in.read(b);
            if (k <= 0) return "";
            String s = new String(b, 0, k, "UTF-8").split("\0")[0];
            return s.substring(Math.max(s.lastIndexOf('\\'), s.lastIndexOf('/')) + 1).trim();
        } catch (IOException e) { return ""; }
    }

    /** Schreibt alles über das laufende Spiel. Liefert false, wenn es keines gab, das sich lesen ließ. */
    static boolean write(String exe, PrintWriter out) {
        int best = -1, score = 0;
        String program = "";
        File[] l = new File("/proc").listFiles();
        if (l != null) for (File f : l) {
            if (!f.getName().matches("\\d+")) continue;
            String p = program(f);
            if (!p.toLowerCase().endsWith(".exe")) continue;
            int s = p.endsWith("-Shipping.exe") ? 3 : p.equalsIgnoreCase(exe) ? 2 : 1;
            out.println("Programm " + f.getName() + " " + p);
            if (s > Math.max(1, score)) { score = s; best = Integer.parseInt(f.getName()); program = p; }
        }
        if (best < 0) { out.println("Kein Spiel gefunden."); return false; }
        Scan s = null;
        try {
            s = new Scan(best, program, out);
            return s.run();
        } catch (Exception e) {
            out.println("Auslesen ging nicht: " + e);
            return false;
        } finally {
            if (s != null) try { Os.close(s.mem); } catch (ErrnoException e) { out.println(e); }
        }
    }

    // ---- Lesen

    private byte[] raw(long at, int len) {
        byte[] b = new byte[len];
        if (at < LOW || at > HIGH) return null;
        try {
            int k = 0;
            while (k < len) { int r = Os.pread(mem, b, k, len - k, at + k); if (r <= 0) return null; k += r; }
            return b;
        } catch (ErrnoException | IOException e) { return null; }
    }
    private ByteBuffer get(long at, int len) { byte[] b = raw(at, len); return b == null ? null : ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }
    private long ref(long at) { ByteBuffer b = get(at, 8); return b == null ? 0 : b.getLong(); }
    private static boolean sane(long p) { return p >= LOW && p <= HIGH && (p & 7) == 0; }
    private boolean mapped(long p) {
        int a = 0, b = map.size() - 1;
        while (a <= b) { int m = (a + b) >>> 1; long[] r = map.get(m); if (p < r[0]) b = m - 1; else if (p >= r[1]) a = m + 1; else return true; }
        return false;
    }

    // ---- Ablauf

    private boolean run() throws IOException {
        if (base == 0) for (long[] r : map) if (r[0] <= 0x140000000L && r[1] > 0x140000000L) base = 0x140000000L;
        ByteBuffer h = base == 0 ? null : get(base, 4096);
        if (h == null || h.getShort(0) != 0x5a4d) { out.println("Programm liegt nicht an der üblichen Stelle."); return false; }
        int pe = h.getInt(0x3c), count = h.getShort(pe + 6) & 0xffff, at = pe + 24 + (h.getShort(pe + 20) & 0xffff);
        out.println("Programm bei " + Long.toHexString(base) + ", " + count + " Abschnitte, Zeitstempel " + Integer.toHexString(h.getInt(pe + 8)));
        List<long[]> data = new ArrayList<>();
        for (int i = 0; i < count && at + 40 <= 4096; i++, at += 40) {
            byte[] nm = new byte[8];
            h.position(at); h.get(nm);
            long size = h.getInt(at + 8) & 0xffffffffL, va = h.getInt(at + 12) & 0xffffffffL;
            int flags = h.getInt(at + 36);
            out.println("Abschnitt " + new String(nm, "ISO-8859-1").trim() + " " + Long.toHexString(va) + " " + Long.toHexString(size) + " " + Integer.toHexString(flags));
            if (flags < 0) data.add(new long[] { base + va, size });                            // beschreibbar
        }
        long objects = 0;
        for (long[] d : data) {
            for (long o = 0; o < d[1] && (objects == 0 || names == 0); o += 1 << 20) {
                ByteBuffer b = get(d[0] + o, (int) Math.min((1 << 20) + 32, d[1] - o));
                if (b == null) continue;
                for (int i = 0; i + 32 <= b.limit(); i += 8) {
                    long p = b.getLong(i);
                    if (!sane(p)) continue;
                    if (objects == 0 && array(b, i, p)) { objects = d[0] + o + i; out.println("Objektliste bei " + Long.toHexString(objects - base) + ", " + n + " Einträge"); }
                    else if (names == 0 && mapped(p) && table(p)) { names = p; out.println("Namensliste bei " + Long.toHexString(d[0] + o + i - base) + ", Text ab " + nameAt); }
                }
            }
        }
        if (objects == 0 || names == 0) { out.println("Aufbau nicht erkannt: " + (objects == 0 ? "keine Objektliste" : "keine Namensliste")); return false; }
        load();
        return tell();
    }

    private long items;                                             // bei Unreal 4.20 und neuer in Blöcken, sonst am Stück
    private boolean blocks;
    private boolean array(ByteBuffer b, int i, long p) {
        int max = b.getInt(i + 8), num = b.getInt(i + 12);
        if (num > 1000 && num <= max && max <= 1 << 23 && max >= 10000 && first(p)) { items = p; n = num; return true; }
        max = b.getInt(i + 16); num = b.getInt(i + 20);
        int k = b.getInt(i + 28);
        if (num > 1000 && num <= max && max <= 1 << 23 && k > 0 && k <= 128 && k == (num + 65535) / 65536 && first(ref(p))) { items = p; n = num; blocks = true; return true; }
        return false;
    }
    /** Zeigen die ersten Einträge auf Objekte, die ihre eigene Nummer kennen? */
    private boolean first(long p) {
        ByteBuffer b = sane(p) ? get(p, ITEM * 16) : null;
        int good = 0;
        if (b != null) for (int i = 0; i < 16; i++) {
            long o = b.getLong(i * ITEM);
            if (o == 0) continue;
            ByteBuffer h = sane(o) ? get(o, HEAD) : null;
            if (h == null || h.getInt(12) != i) return false;
            good++;
        }
        return good > 4;
    }
    /** Ist das die Namensliste? Sie beginnt immer mit None und ByteProperty. */
    private boolean table(long p) {
        long block = ref(p), a = sane(block) ? ref(block) : 0, b = a == 0 ? 0 : ref(block + 8);
        byte[] x = sane(a) ? raw(a, 32) : null, y = sane(b) ? raw(b, 40) : null;
        if (x == null || y == null) return false;
        for (int i = 8; i <= 16; i += 4) if (word(x, i).equals("None") && word(y, i).equals("ByteProperty")) { nameAt = i; return true; }
        return false;
    }
    private static String word(byte[] b, int at) {
        int e = at;
        while (e < b.length && b[e] >= 32 && b[e] < 127) e++;
        return e < b.length && b[e] == 0 ? new String(b, at, e - at) : "";
    }
    private String name(int i) {
        String s = cache.get(i);
        if (s != null) return s;
        long block = ref(names + (long) (i / CHUNK) * 8), e = block == 0 ? 0 : ref(block + (long) (i % CHUNK) * 8);
        byte[] b = e == 0 ? null : raw(e, nameAt + 160);
        if (b == null) b = e == 0 ? null : raw(e, nameAt + 32);
        s = b == null ? "" : word(b, nameAt);
        if (s.isEmpty()) s = "#" + i;
        cache.put(i, s);
        return s;
    }

    private void load() {
        ptr = new long[n]; cls = new long[n]; outer = new long[n]; id = new int[n];
        for (int i = 0; i < n; i += 4096) {
            long from = blocks ? ref(items + (long) (i / 65536) * 8) + (long) (i % 65536) * ITEM : items + (long) i * ITEM;
            int k = Math.min(4096, n - i);
            ByteBuffer b = get(from, k * ITEM);
            if (b != null) for (int j = 0; j < k; j++) ptr[i + j] = b.getLong(j * ITEM);
        }
        for (int i = 0; i < n; i++) {
            ByteBuffer b = sane(ptr[i]) ? get(ptr[i], HEAD) : null;
            if (b == null) { ptr[i] = 0; continue; }
            cls[i] = b.getLong(16); id[i] = b.getInt(24); outer[i] = b.getLong(32);
            where.put(ptr[i], i);
        }
    }
    private String nameOf(long p) { Integer i = where.get(p); return i == null ? "" : name(id[i]); }
    private String kind(int i) { return nameOf(cls[i]); }
    private int find(String nm, String kind) { for (int i = 0; i < n; i++) if (ptr[i] != 0 && nm.equals(name(id[i])) && kind.equals(kind(i))) return i; return -1; }
    private String pack(int i) {
        int k = i;
        for (int g = 0; g < 32; g++) { Integer o = where.get(outer[k]); if (o == null) break; k = o; }
        return name(id[k]);
    }

    // ---- Aufbau der Klassen. Die Abstände innerhalb der Verwaltungsdaten sucht die App an Beispielen, die jedes Unreal-Spiel hat.

    private int superAt = -1, childAt = -1, nextAt = -1, offsetAt = -1, innerAt = -1;
    private int seek(long from, long value) { ByteBuffer b = get(from, 0xa0); if (b != null && value != 0) for (int i = HEAD; i < 0xa0; i += 8) if (b.getLong(i) == value) return i; return -1; }
    private int seek(long from, String nm) { ByteBuffer b = get(from, 0xa0); if (b != null) for (int i = HEAD; i < 0xa0; i += 8) if (nameOf(b.getLong(i)).equals(nm)) return i; return -1; }
    private void layout() {
        int object = find("Object", "Class"), field = find("Field", "Class"), vector = find("Vector", "ScriptStruct"), scene = find("SceneComponent", "Class");
        if (object >= 0 && field >= 0) superAt = seek(ptr[field], ptr[object]);
        if (vector < 0) return;
        childAt = seek(ptr[vector], "X");
        if (childAt < 0) return;
        long x = ref(ptr[vector] + childAt);
        nextAt = seek(x, "Y");
        long y = nextAt < 0 ? 0 : ref(x + nextAt), z = y == 0 ? 0 : ref(y + nextAt);
        ByteBuffer a = get(x, 0xa0), b = get(y, 0xa0), c = get(z, 0xa0);
        if (a != null && b != null && c != null) for (int i = HEAD; i < 0x90 && offsetAt < 0; i += 4) if (a.getInt(i) == 0 && b.getInt(i) == 4 && c.getInt(i) == 8) offsetAt = i;
        if (scene >= 0) for (long p = ref(ptr[scene] + childAt); p != 0 && innerAt < 0; p = ref(p + nextAt)) if (nameOf(p).equals("RelativeLocation")) innerAt = seek(p, ptr[vector]);
    }

    private static final Set<String> ENGINE = new HashSet<>(Arrays.asList("Actor", "Pawn", "Character", "Controller", "PlayerController", "PlayerState", "SceneComponent", "World", "Level",
        "GameInstance", "LocalPlayer", "GameViewportClient", "Engine", "GameEngine", "CameraCachePrivateStruct", "PlayerCameraManager", "MinimalViewInfo", "HUD", "GameStateBase", "GameState",
        "UserWidget", "Widget", "WidgetTree", "PanelWidget", "PanelSlot", "CanvasPanelSlot", "TextBlock", "RichTextBlock", "Image", "ProgressBar", "ScaleBox", "WidgetComponent",
        "Texture", "Texture2D", "TextureRenderTarget2D", "MaterialInstanceDynamic", "SlateBrush", "Geometry"));
    private static boolean plain(String p) { return p.startsWith("/Script/") && !p.equals("/Script/CodeVein") && p.matches("/Script/(CoreUObject|Engine|UMG|Slate.*|InputCore|AIModule|Gameplay.*|Movie.*|"
        + "Level.*|Online.*|Navigation.*|Physics.*|Apex.*|Clothing.*|Cable.*|Custom.*|Media.*|Material.*|Mesh.*|Net.*|Packet.*|Property.*|Engine.*|Editor.*|Foliage|Landscape|Json.*|Http.*|"
        + "Audio.*|Animation.*|AnimGraph.*|Anim.*|Image.*|Static.*|Steam.*|Tcp.*|Time.*|Geometry.*|Procedural.*|Procedural|Mobile.*|Facial.*|Asset.*|Android.*|IOS.*|Lin.*|Win.*|Mac.*|VR.*|Head.*|AugmentedReality|Overlay|Ogg.*|Significance.*|Serialization|WidgetCarousel|Ak.*)"); }

    private boolean tell() {
        layout();
        out.println("Abstände: Eltern " + superAt + ", Kinder " + childAt + ", nächstes " + nextAt + ", Stelle " + offsetAt + ", Typ " + innerAt);
        Map<String, Integer> sum = new HashMap<>();
        for (int i = 0; i < n; i++) if (ptr[i] != 0) { String k = kind(i); Integer c = sum.get(k); sum.put(k, c == null ? 1 : c + 1); }
        out.println("\n== Klassen und Werte");
        int lines = 0;
        for (int i = 0; i < n && lines < 120000; i++) {
            if (ptr[i] == 0) continue;
            String k = kind(i), nm = name(id[i]);
            if (!k.equals("ScriptStruct") && !k.equals("Class") && !k.endsWith("GeneratedClass")) continue;
            String p = pack(i);
            if (plain(p) && !ENGINE.contains(nm)) continue;
            out.println((k.equals("ScriptStruct") ? "S " : "K ") + nm + " < " + (superAt < 0 ? "?" : nameOf(ref(ptr[i] + superAt))) + " " + (childAt < 0 ? "?" : size(ptr[i])) + " " + p);
            lines++;
            if (childAt < 0 || nextAt < 0 || offsetAt < 0) continue;
            int guard = 0;
            for (long q = ref(ptr[i] + childAt); q != 0 && guard++ < 2000; q = ref(q + nextAt)) {
                Integer w = where.get(q);
                if (w == null) break;
                String type = kind(w);
                if (!type.endsWith("Property")) continue;
                ByteBuffer b = get(q + offsetAt, 4);
                out.println("  " + (b == null ? "?" : Integer.toHexString(b.getInt(0))) + " " + name(id[w]) + " " + type.substring(0, type.length() - 8) + (innerAt < 0 ? "" : " " + nameOf(ref(q + innerAt))));
                lines++;
            }
        }
        out.println("\n== Teile der Oberfläche");
        Map<Long, Boolean> ui = new HashMap<>();
        lines = 0;
        for (int i = 0; i < n && lines < 40000; i++) {
            if (ptr[i] == 0 || superAt < 0 || !widget(cls[i], ui)) continue;
            StringBuilder s = new StringBuilder("W " + kind(i) + " " + name(id[i]));
            int k = i;
            for (int g = 0; g < 6; g++) { Integer o = where.get(outer[k]); if (o == null) break; k = o; s.append(" in ").append(name(id[k])); }
            out.println(s);
            lines++;
        }
        out.println("\n== Häufigkeit");
        List<String> all = new ArrayList<>();
        for (Map.Entry<String, Integer> e : sum.entrySet()) all.add(String.format("%07d %s", e.getValue(), e.getKey()));
        Collections.sort(all, Collections.reverseOrder());
        for (String s : all.subList(0, Math.min(600, all.size()))) out.println(s);
        return true;
    }
    private String size(long p) { ByteBuffer b = get(p + childAt + 8, 4); return b == null ? "?" : Integer.toHexString(b.getInt(0)); }
    private boolean widget(long c, Map<Long, Boolean> known) {
        Boolean k = known.get(c);
        if (k != null) return k;
        boolean r = false;
        long q = c;
        for (int g = 0; g < 40 && q != 0 && !r; g++) { String s = nameOf(q); r = s.equals("Widget") || s.equals("PanelSlot"); q = ref(q + superAt); }
        known.put(c, r);
        return r;
    }
}
