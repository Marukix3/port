package de.port.duo;

import android.content.Context;
import android.os.Environment;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Ordner ansehen, ein Spiel in die App kopieren, Spielstände sichern. Löscht nie etwas, das die App nicht selbst angelegt hat. */
final class Files {
    private static final Set<String> SHARED = new HashSet<>(Arrays.asList("android", "download", "downloads", "documents", "dcim", "pictures", "movies",
        "music", "gamenative", "roms", "customgames", "podcasts", "ringtones", "alarms", "notifications", "recordings", "audiobooks"));

    private Files() {}

    /** Interner Speicher und SD-Karten. */
    static List<File> roots(Context c) {
        List<File> r = new ArrayList<>();
        for (File f : c.getExternalFilesDirs(null)) {
            int i = f == null ? -1 : f.getPath().indexOf("/Android/data/");
            if (i > 0) r.add(new File(f.getPath().substring(0, i)));
        }
        return r;
    }

    static boolean inside(File f, File dir) { return f.equals(dir) || f.getPath().startsWith(dir.getPath() + "/"); }
    static boolean known(Context c, File f) {
        if (f.getPath().contains("/..")) return false;
        for (File r : roots(c)) if (inside(f, r)) return true;
        return false;
    }

    static boolean exe(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        return f.isFile() && n.endsWith(".exe") && !n.startsWith("unins");
    }
    private static boolean picture(File f) { return f.isFile() && f.getName().toLowerCase(Locale.ROOT).matches(".*\\.(png|jpe?g|webp)"); }

    /** Leerer Pfad: die Speicherorte. Sonst Unterordner und passende Dateien (EXE oder Bilder). */
    static JSONObject list(Context c, String path, boolean pictures) throws Exception {
        JSONArray dirs = new JSONArray(), files = new JSONArray();
        if (path.isEmpty()) for (File r : roots(c)) dirs.put(r.getPath());
        else if (known(c, new File(path))) {
            File[] l = new File(path).listFiles();
            List<File> all = l == null ? new ArrayList<File>() : new ArrayList<>(Arrays.asList(l));
            Collections.sort(all, new Comparator<File>() { @Override public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); } });
            if (pictures) Collections.sort(all, new Comparator<File>() { @Override public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); } });
            for (File f : all) {
                if (f.isDirectory()) { if (!f.isHidden()) dirs.put(f.getPath()); }
                else if (pictures ? picture(f) : exe(f)) files.put(f.getPath());
            }
        }
        return new JSONObject().put("dirs", dirs).put("files", files);
    }

    /** Ein Sammelordner wie Download darf nicht als Spielordner gelten. */
    static boolean game(Context c, File dir) {
        for (File r : roots(c)) {
            if (dir.equals(r)) return false;
            if (r.equals(dir.getParentFile()) && SHARED.contains(dir.getName().toLowerCase(Locale.ROOT))) return false;
            if (inside(dir, new File(r, "Android"))) return false;
        }
        return known(c, dir);
    }

    static long size(File f) {
        File[] l = f.listFiles();
        if (l == null) return f.length();
        long n = 0;
        for (File x : l) n += size(x);
        return n;
    }

    /** Steckt irgendwo im Ordner die Steam-Schnittstelle? Dann braucht das Spiel meist ein angemeldetes Steam-Konto. */
    static boolean steam(File dir, int depth) {
        File[] l = dir.listFiles();
        if (l != null) for (File f : l) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() ? n.equals("steam_api64.dll") || n.equals("steam_api.dll") : depth > 0 && steam(f, depth - 1)) return true;
        }
        return false;
    }

    interface Progress { void at(long done, long total, String file); }
    static volatile boolean stop;

    /** Kopiert einen Spielordner in die App. Erst wenn alles da ist, bekommt der Ordner seinen richtigen Namen. */
    static File copyIn(File src, File home, Progress p) throws Engine.Say {
        long total = size(src), free = home.getUsableSpace();
        if (free < total + (1L << 30)) throw new Engine.Say("Zu wenig Platz: Gebraucht werden " + gb(total + (1L << 30)) + ", frei sind " + gb(free) + ".");
        File dst = new File(home, src.getName());
        for (int i = 2; dst.exists(); i++) dst = new File(home, src.getName() + " " + i);
        File part = new File(home, ".kopie-" + dst.getName());
        remove(part);
        stop = false;
        long[] n = { 0, 0 };
        try {
            tree(src, part, n, total, p);
            if (size(part) != total) throw new IOException("Größe stimmt nicht");
            if (!part.renameTo(dst)) throw new IOException("umbenennen");
            return dst;
        } catch (IOException e) {
            remove(part);
            if (stop) throw new Engine.Say("Kopieren abgebrochen.");
            Log.w(Second.TAG, "kopieren", e);
            throw new Engine.Say("Das Kopieren hat nicht geklappt: " + e.getMessage());
        }
    }
    private static void tree(File a, File b, long[] n, long total, Progress p) throws IOException {
        if (!b.isDirectory() && !b.mkdirs()) throw new IOException("Ordner " + b.getName());
        File[] l = a.listFiles();
        if (l == null) throw new IOException("nicht lesbar: " + a.getName());
        byte[] buf = new byte[1 << 20];
        for (File f : l) {
            File t = new File(b, f.getName());
            if (f.isDirectory()) { tree(f, t, n, total, p); continue; }
            try (InputStream in = new FileInputStream(f); OutputStream out = new FileOutputStream(t)) {
                for (int k; (k = in.read(buf)) > 0; ) {
                    if (stop) throw new IOException("Abbruch");
                    out.write(buf, 0, k);
                    n[0] += k;
                    long now = SystemClock.uptimeMillis();
                    if (now - n[1] > 400) { n[1] = now; p.at(n[0], total, f.getName()); }
                }
            }
        }
    }
    /** Nur für Ordner, die die App selbst angelegt hat. */
    static void remove(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File x : l) remove(x);
        f.delete();
    }

    static String gb(long n) { return String.format(Locale.GERMANY, "%.1f GB", n / 1073741824.0); }

    // ---- Spielstände

    static File backups() { return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Port-Spielstände"); }

    static File backup(File saves, String game, String tag) throws Exception {
        if (!saves.isDirectory() || size(saves) == 0) throw new Engine.Say("Es gibt noch keinen Spielstand.");
        File dir = new File(backups(), game);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Engine.Say("Der Ordner Dokumente ist nicht beschreibbar.");
        File zip = new File(dir, new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.GERMANY).format(new Date()) + tag + ".zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip))) { pack(saves, "", z); }
        return zip;
    }
    private static void pack(File f, String name, ZipOutputStream z) throws IOException {
        File[] l = f.listFiles();
        if (l != null) { for (File x : l) pack(x, name.isEmpty() ? x.getName() : name + "/" + x.getName(), z); return; }
        z.putNextEntry(new ZipEntry(name));
        pump(new FileInputStream(f), z);
        z.closeEntry();
    }
    private static void pump(InputStream in, OutputStream o) throws IOException {
        try { byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); } finally { in.close(); }
    }

    static JSONArray backupList(String game) {
        File[] l = new File(backups(), game).listFiles();
        JSONArray a = new JSONArray();
        if (l == null) return a;
        Arrays.sort(l, Collections.reverseOrder());
        for (File f : l) if (f.getName().endsWith(".zip")) a.put(f.getName().replace(".zip", ""));
        return a;
    }

    /** Sichert zuerst den jetzigen Stand und holt dann den gewählten zurück. */
    static void restore(File saves, String game, String name) throws Exception {
        File zip = new File(new File(backups(), game), name + ".zip");
        if (name.contains("/") || !zip.isFile()) throw new Engine.Say("Diese Sicherung gibt es nicht mehr.");
        if (saves.isDirectory() && size(saves) > 0) backup(saves, game, " davor");
        try (ZipInputStream z = new ZipInputStream(new FileInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                File f = new File(saves, e.getName());
                if (e.isDirectory() || !f.getCanonicalPath().startsWith(saves.getCanonicalPath() + "/")) continue;
                if (!f.getParentFile().isDirectory() && !f.getParentFile().mkdirs()) throw new IOException("Ordner");
                try (OutputStream o = new FileOutputStream(f)) { byte[] b = new byte[65536]; for (int n; (n = z.read(b)) > 0; ) o.write(b, 0, n); }
            }
        }
    }
}
