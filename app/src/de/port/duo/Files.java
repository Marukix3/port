package de.port.duo;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.system.Os;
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

    /** Leerer Pfad: die Speicherorte. Sonst Unterordner und EXE-Dateien, dazu die Zahl der übrigen Dateien und das erste Archiv. */
    static JSONObject list(Context c, String path) throws Exception {
        JSONArray dirs = new JSONArray(), files = new JSONArray();
        int more = 0;
        String zip = "";
        if (path.isEmpty()) for (File r : roots(c)) dirs.put(r.getPath());
        else if (known(c, new File(path))) {
            File[] l = new File(path).listFiles();
            List<File> all = l == null ? new ArrayList<File>() : new ArrayList<>(Arrays.asList(l));
            Collections.sort(all, new Comparator<File>() { @Override public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); } });
            for (File f : all) {
                if (f.isDirectory()) { if (!f.isHidden()) dirs.put(f.getPath()); }
                else if (exe(f)) files.put(f.getPath());
                else {
                    more++;
                    if (zip.isEmpty() && f.getName().toLowerCase(Locale.ROOT).matches(".*\\.(zip|7z|rar|iso)")) zip = f.getName();
                }
            }
        }
        return new JSONObject().put("dirs", dirs).put("files", files).put("more", more).put("zip", zip);
    }

    // ---- Androids Dateiauswahl

    /** Androids eigener Anbieter für internen Speicher, SD-Karten und USB-Sticks. */
    static final String STORAGE = "com.android.externalstorage.documents";

    /** Der normale Dateipfad zu etwas aus Androids Dateiauswahl, oder null, wenn es keinen gibt oder die App ihn nicht lesen darf. */
    static File path(Context c, Uri u, boolean folder) {
        File f = null;
        try {
            String id = folder ? DocumentsContract.getTreeDocumentId(u) : DocumentsContract.isDocumentUri(c, u) ? DocumentsContract.getDocumentId(u) : "";
            int k = id.indexOf(':');
            if ("file".equals(u.getScheme())) f = new File(u.getPath());
            else if (STORAGE.equals(u.getAuthority()) && k > 0) {
                String where = id.substring(0, k), rest = id.substring(k + 1);
                File root = where.equals("primary") ? Environment.getExternalStorageDirectory()
                    : where.equals("home") ? Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS) : new File("/storage", where);
                f = rest.isEmpty() ? root : new File(root, rest);
            } else if (id.startsWith("raw:")) f = new File(id.substring(4));
            else if (!folder) {                                     // andere Anbieter: nachsehen, welche Datei sie wirklich öffnen
                try (ParcelFileDescriptor d = c.getContentResolver().openFileDescriptor(u, "r")) {
                    f = new File(Os.readlink("/proc/self/fd/" + d.getFd()).replaceFirst("^/mnt/user/\\d+/", "/storage/")
                        .replaceFirst("^/data/media/(\\d+)/", "/storage/emulated/$1/").replaceFirst("^/mnt/media_rw/", "/storage/"));
                }
            }
        } catch (Exception e) { Log.w(Second.TAG, "kein Dateipfad: " + e); }
        return f != null && (f.isDirectory() ? f.listFiles() != null : f.isFile() && f.canRead()) ? f : null;
    }

    static String name(Context c, Uri u) {
        try (Cursor k = c.getContentResolver().query(u, new String[] { Document.COLUMN_DISPLAY_NAME }, null, null, null)) {
            if (k != null && k.moveToFirst() && k.getString(0) != null) return k.getString(0);
        } catch (RuntimeException e) { Log.w(Second.TAG, "Name", e); }
        return String.valueOf(u.getLastPathSegment());
    }

    /** Die Startdateien eines Ordners als Pfade ab diesem Ordner, die vordersten zuerst. */
    static JSONArray starters(File dir) {
        List<String> l = new ArrayList<>();
        gather(dir, "", 6, l);
        return starters(l);
    }
    private static void gather(File dir, String at, int depth, List<String> to) {
        File[] l = dir.listFiles();
        if (l != null) for (File f : l) { if (f.isFile()) to.add(at + f.getName()); else if (depth > 0) gather(f, at + f.getName() + "/", depth - 1, to); }
    }
    static JSONArray starters(List<String> paths) {
        List<String> good = new ArrayList<>(), help = new ArrayList<>();
        for (String p : paths) {
            String n = p.substring(p.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            if (!n.endsWith(".exe")) continue;
            // Hilfsprogramme zum Einrichten und Melden von Abstürzen startet niemand freiwillig
            if (n.matches("(unins|vc_?redist|dxsetup|dxwebsetup|dotnet|ndp\\d|ue4prereq|ueprereq|crashreport|unitycrash|notification_helper|easyanticheat).*")) help.add(p); else good.add(p);
        }
        if (good.isEmpty()) good = help;
        Collections.sort(good, new Comparator<String>() { @Override public int compare(String a, String b) {
            int d = a.split("/").length - b.split("/").length;
            return d != 0 ? d : a.compareToIgnoreCase(b);
        } });
        return new JSONArray(good);
    }

    /** Ein Ordner aus Androids Dateiauswahl, an den die App nicht über einen Pfad herankommt, zum Beispiel auf einem USB-Stick. */
    static final class Tree {
        private final ContentResolver r;
        private final Uri uri;
        final String name;
        /** Dateien und Ordner als Pfade ab diesem Ordner. */
        final List<String> paths = new ArrayList<>(), folders = new ArrayList<>();
        private final List<String> ids = new ArrayList<>();
        long size;
        private boolean sized = true;

        Tree(Context c, Uri u) throws IOException {
            r = c.getContentResolver();
            uri = u;
            String id = DocumentsContract.getTreeDocumentId(u);
            name = clean(Files.name(c, DocumentsContract.buildDocumentUriUsingTree(u, id)));
            walk(id, "", 0);
        }
        /** Der Name kommt von einer anderen App und darf nicht aus dem Zielordner hinausführen. */
        private static String clean(String n) { n = n == null ? "" : n.replace('/', '_'); return n.isEmpty() || n.equals(".") || n.equals("..") ? "_" : n; }
        private void walk(String id, String at, int depth) throws IOException {
            if (depth > 30 || paths.size() > 200000) throw new IOException("zu viele Dateien");
            List<String> in = new ArrayList<>(), to = new ArrayList<>();
            try (Cursor k = r.query(DocumentsContract.buildChildDocumentsUriUsingTree(uri, id),
                    new String[] { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE }, null, null, null)) {
                if (k == null) throw new IOException("nicht lesbar: " + at);
                while (k.moveToNext()) {
                    String p = at + clean(k.getString(1));
                    if (Document.MIME_TYPE_DIR.equals(k.getString(2))) { in.add(k.getString(0)); to.add(p + "/"); continue; }
                    ids.add(k.getString(0));
                    paths.add(p);
                    if (k.isNull(3)) sized = false; else size += k.getLong(3);
                }
            }
            folders.addAll(to);
            for (int i = 0; i < in.size(); i++) walk(in.get(i), to.get(i), depth + 1);
        }
        boolean steam() {
            for (String p : paths) if (p.toLowerCase(Locale.ROOT).matches("(.*/)?steam_api(64)?\\.dll")) return true;
            return false;
        }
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

    /** Kopiert einen Spielordner in die App, entweder src oder tree. Erst wenn alles da ist, bekommt der Ordner seinen richtigen Namen. */
    static File copyIn(File src, Tree tree, File home, Progress p) throws Engine.Say {
        long total = src != null ? size(src) : tree.size, free = home.getUsableSpace();
        if (free < total + (1L << 30)) throw new Engine.Say("Zu wenig Platz: Gebraucht werden " + gb(total + (1L << 30)) + ", frei sind " + gb(free) + ".");
        String name = src != null ? src.getName() : tree.name;
        File dst = new File(home, name);
        for (int i = 2; dst.exists(); i++) dst = new File(home, name + " " + i);
        File part = new File(home, ".kopie-" + dst.getName());
        remove(part);
        stop = false;
        long[] n = { 0, 0 };
        try {
            if (src != null) tree(src, part, n, total, p); else tree(tree, part, n, p);
            if (size(part) != (src != null || tree.sized ? total : n[0])) throw new IOException("Größe stimmt nicht");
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
            if (f.isDirectory()) tree(f, t, n, total, p);
            else copy(new FileInputStream(f), t, buf, n, total, p);
        }
    }
    private static void tree(Tree a, File b, long[] n, Progress p) throws IOException {
        if (!b.isDirectory() && !b.mkdirs()) throw new IOException("Ordner " + b.getName());
        for (String d : a.folders) { File f = new File(b, d); if (!f.isDirectory() && !f.mkdirs()) throw new IOException("Ordner " + d); }
        byte[] buf = new byte[1 << 20];
        for (int i = 0; i < a.paths.size(); i++) {
            InputStream in;
            try { in = a.r.openInputStream(DocumentsContract.buildDocumentUriUsingTree(a.uri, a.ids.get(i))); } catch (RuntimeException e) { throw new IOException(a.paths.get(i) + ": " + e.getMessage()); }
            if (in == null) throw new IOException("nicht lesbar: " + a.paths.get(i));
            copy(in, new File(b, a.paths.get(i)), buf, n, a.size, p);
        }
    }
    private static void copy(InputStream from, File to, byte[] buf, long[] n, long total, Progress p) throws IOException {
        try (InputStream in = from; OutputStream out = new FileOutputStream(to)) {
            for (int k; (k = in.read(buf)) > 0; ) {
                if (stop) throw new IOException("Abbruch");
                out.write(buf, 0, k);
                n[0] += k;
                long now = SystemClock.uptimeMillis();
                if (now - n[1] > 400) { n[1] = now; p.at(n[0], total, to.getName()); }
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
