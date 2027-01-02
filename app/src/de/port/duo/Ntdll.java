package de.port.duo;

import android.util.Log;
import com.winlator.container.Container;
import com.winlator.contents.ContentsManager;
import com.winlator.core.WineInfo;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Die mitgelieferte ntdll.dll. Sie ist aus denselben Quelltexten gebaut wie die im Windows-Teil und hat dazu die Korrekturen aus dem Ordner wine/: Ohne
 * sie verschwindet ein Spiel nach einem Fehler in seinem geschützten Code einfach, statt ihn zu behandeln. Ersetzt wird nur genau die Fassung, aus der
 * sie entstanden ist, und nur für Code Vein. Startet ein anderes Spiel, kommt das Original zurück.
 */
final class Ntdll {
    private static final String FILE = "duo/ntdll.dll", ORIGINAL = "790a6bd8f3b1d3d8ec84ff6471b9dbe8dfb144983f590209b9bf1110c65ea213";
    private static final String LIB = "lib/wine/aarch64-windows/ntdll.dll", SYSTEM = "drive_c/windows/system32/ntdll.dll";

    private static byte[] own;
    private static String mark = "", state = "";
    private static Container box;
    private static boolean use;
    /** Alles liegt an seinem Platz: die beiden Dateien und wie sie dabei aussahen. */
    private static volatile boolean done;
    private static File one, two;
    private static long oneWas, twoWas;

    private Ntdll() {}

    /** Ein Satz für den Bericht. */
    static String state() { return state.isEmpty() ? "noch nicht geprüft" : state; }

    /** Vor jedem Start. vein: Gestartet wird Code Vein. */
    static void prepare(Container c, boolean vein) { box = c; use = vein; done = false; install(); }
    /**
     * Beim allerersten Start lädt die Laufzeit den Windows-Teil erst herunter und räumt danach im Ordner des Spiels noch einmal auf. Bis das Spiel läuft,
     * schaut die App deshalb immer wieder nach.
     */
    static void retry() {
        if (box == null || done && (!use || stamp(one) == oneWas && stamp(two) == twoWas)) return;
        done = false;
        Engine.input.execute(new Runnable() { @Override public void run() { install(); } });
    }
    private static long stamp(File f) { return f == null ? 0 : f.lastModified() * 31 + f.length(); }

    private static synchronized void install() {
        Container c = box;
        if (done || c == null) return;
        try {
            ContentsManager m = new ContentsManager(Engine.app);
            m.syncContents();
            String path = WineInfo.fromIdentifier(Engine.app, m, c.getWineVersion()).path;
            File lib = path == null || path.isEmpty() ? null : new File(path, LIB), old = new File(Engine.app.getFilesDir(), "duo_ntdll.dll");
            if (lib == null || !lib.isFile()) { state = "Der Windows-Teil fehlt noch"; return; }
            if (own == null) { own = read(Engine.app.getAssets().open(FILE)); mark = hash(own); }
            byte[] now = read(new FileInputStream(lib));
            String have = hash(now);
            if (have.equals(ORIGINAL)) { if (!old.isFile() || old.length() != now.length) put(old, now); }
            // Liegt dort weder das Original noch etwas, das diese App einmal hingelegt hat, dann passt ihre Fassung nicht dazu
            else if (!old.isFile() || !have.equals(mark) && !have.equals(Engine.prefs(Engine.app).getString("ntdll", ""))) {
                state = "unbekannte Fassung " + have.substring(0, 12) + ", bleibt wie sie ist";
                return;
            }
            File mine = new File(c.getRootDir(), ".wine/" + SYSTEM);
            if (!use) {
                byte[] first = old.isFile() ? read(new FileInputStream(old)) : null;
                if (first != null && hash(first).equals(ORIGINAL)) { put(lib, first); base(c, first); }
                state = "Original";
                done = true;
                return;
            }
            if (!have.equals(mark)) {
                Engine.prefs(Engine.app).edit().putString("ntdll", mark).commit();
                put(lib, own);
            }
            if (!new File(c.getRootDir(), ".wine").isDirectory()) { state = "Das Spiel wird noch angelegt"; return; }
            // Auch die Datei, die das Spiel in seinem Windows-Ordner sieht, muss dieselbe sein
            if (!mine.isFile() || !hash(read(new FileInputStream(mine))).equals(mark)) put(mine, own);
            state = "eigene Fassung " + mark.substring(0, 12);
            one = lib; two = mine;
            oneWas = stamp(one); twoWas = stamp(two);
            done = true;
            Log.i(Second.TAG, "ntdll: " + state);
        } catch (IOException | RuntimeException e) { Log.w(Second.TAG, "ntdll", e); state = "misslungen: " + e; }
    }

    /** Auch in der gemeinsamen Vorlage für neue Spiele soll wieder das Original liegen. */
    private static void base(Container c, byte[] first) throws IOException {
        File f = c.getBasePrefix().isEmpty() ? null : new File(c.getBasePrefix(), SYSTEM);
        if (f != null && f.isFile() && !hash(read(new FileInputStream(f))).equals(ORIGINAL)) put(f, first);
    }

    /** Legt eine Datei vollständig ab oder gar nicht. Wer die alte gerade benutzt, behält sie. */
    private static void put(File f, byte[] b) throws IOException {
        if (f.isFile() && f.length() == b.length && hash(read(new FileInputStream(f))).equals(hash(b))) return;
        File dir = f.getParentFile(), tmp = new File(dir, f.getName() + ".neu");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Ordner " + dir);
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b); o.getFD().sync(); }
        if (!tmp.renameTo(f)) { tmp.delete(); throw new IOException("nicht ersetzbar: " + f); }
    }
    private static byte[] read(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(2 << 20);
            byte[] b = new byte[65536];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        }
    }
    private static String hash(byte[] b) {
        try {
            StringBuilder s = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x & 255));
            return s.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
