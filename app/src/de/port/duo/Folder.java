package de.port.duo;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Ein Ordner aus der Ordnerauswahl von Android: nachsehen, welches Spiel darin liegt, und es in die App kopieren.
 * Gelesen wird nur über Androids Dateifreigabe. So geht es auch mit USB-Sticks und mit Apps wie GameHub Lite, die ihre Dateien dort anbieten.
 */
final class Folder {
    private static final String STORAGE = "com.android.externalstorage.documents";
    /** So heißt die Dateifreigabe in GameHub Lite, und dort liegen die Spiele aus Steam. */
    private static final String SHARE = ".MTDataFilesProvider", STEAM = "/data/files/Steam/steamapps";
    /** Code Vein: Startdatei, Ordnername und Nummer bei Steam. An Name und Nummer erkennt die Laufzeit später das Steam-Spiel. */
    private static final String VEIN = "CodeVein.exe";
    static final String VEIN_DIR = "CODE VEIN";                     // so heißt der Ordner bei Steam
    private static final int VEIN_ID = 678960;

    /** Eine Datei oder ein Ordner. */
    private static final class Item {
        String id, name;
        boolean folder;
        long size, time;
    }

    /** Ein Spielordner. files und folders sind Pfade ab diesem Ordner. */
    static final class Game {
        final String id, name;
        final int steam;
        final List<Item> files = new ArrayList<>();
        final List<String> paths = new ArrayList<>(), folders = new ArrayList<>();
        long size;
        Game(String id, String name, int steam) { this.id = id; this.name = name; this.steam = steam; }
        boolean vein() { for (String p : paths) if (p.equalsIgnoreCase(VEIN)) return true; return false; }
    }

    private final Context c;
    private final Uri tree;
    final List<Game> games = new ArrayList<>();

    /** Apps auf dem Gerät, die ihre Spiele in Androids Ordnerauswahl anbieten: a ist die Kennung, n der Name. */
    static JSONArray apps(Context c) throws JSONException {
        PackageManager m = c.getPackageManager();
        JSONArray a = new JSONArray();
        for (ResolveInfo r : m.queryIntentContentProviders(new Intent(DocumentsContract.PROVIDER_INTERFACE), 0)) {
            String who = r.providerInfo.authority;
            if (who != null && who.endsWith(SHARE)) a.put(new JSONObject().put("a", who).put("n", r.providerInfo.applicationInfo.loadLabel(m).toString()));
        }
        return a;
    }

    /** Wo die Auswahl aufgeht: gleich in dieser App, sonst im internen Speicher. */
    static Uri start(String app) {
        return app.isEmpty() ? DocumentsContract.buildDocumentUri(STORAGE, "primary:") : DocumentsContract.buildRootUri(app, app.substring(0, app.length() - SHARE.length()));
    }

    Folder(Context c, Uri tree) throws IOException, Engine.Say {
        this.c = c;
        this.tree = tree;
        String top = DocumentsContract.getTreeDocumentId(tree), who = tree.getAuthority();
        if (who != null && who.endsWith(SHARE)) {
            String steam = who.substring(0, who.length() - SHARE.length()) + STEAM, all = steam + "/common";
            if (inside(all, top)) { steamGames(all, inside(steam, top) ? numbers(steam) : new HashMap<String, Integer>()); return; }
        }
        // Eine Ebene zu hoch zu tippen ist ein leichter Fehler. Deshalb zählt der Ordner, in dem CodeVein.exe wirklich liegt
        Item here = one(top), at = null;
        List<Item> level = Collections.singletonList(here);
        for (int deep = 0, asked = 0; deep < 4 && at == null && !level.isEmpty(); deep++) {
            List<Item> next = new ArrayList<>();
            for (Item f : level) {
                if (at != null || asked++ > 300) break;
                for (Item i : list(f.id)) if (i.folder) next.add(i); else if (i.name.equalsIgnoreCase(VEIN)) at = f;
            }
            level = next;
        }
        if (at == null) at = here;
        games.add(new Game(at.id, at.name, 0));
    }

    private void steamGames(String all, Map<String, Integer> numbers) throws Engine.Say {
        try {
            for (Item i : list(all)) if (i.folder) games.add(new Game(i.id, i.name, numbers.containsKey(i.name) ? numbers.get(i.name) : i.name.equalsIgnoreCase(VEIN_DIR) ? VEIN_ID : 0));
        } catch (IOException e) { Log.w(Second.TAG, "Spiele", e); }
        if (games.isEmpty()) throw new Engine.Say("In dieser App liegt kein geladenes Steam-Spiel. Ist es auf der SD-Karte? Dann tippe auf „Spielordner wählen“, oben auf ☰, auf die SD-Karte und öffne dort den Ordner GHL.");
        Collections.sort(games, new Comparator<Game>() { @Override public int compare(Game a, Game b) { return a.name.compareToIgnoreCase(b.name); } });
    }
    /** Steam legt neben die Spiele je eine kleine Textdatei mit ihrer Nummer und ihrem Ordnernamen. */
    private Map<String, Integer> numbers(String steam) {
        Map<String, Integer> m = new HashMap<>();
        try {
            for (Item i : list(steam)) {
                if (!i.name.matches("appmanifest_\\d{1,9}\\.acf")) continue;
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                try (InputStream in = open(i)) { byte[] b = new byte[8192]; for (int n; o.size() < 1 << 20 && (n = in.read(b)) > 0; ) o.write(b, 0, n); }
                Matcher d = Pattern.compile("\"installdir\"\\s+\"([^\"]+)\"").matcher(o.toString("UTF-8"));
                if (d.find()) m.put(d.group(1), Integer.parseInt(i.name.replaceAll("\\D", "")));
            }
        } catch (IOException e) { Log.w(Second.TAG, "Nummern", e); }
        return m;
    }
    private static boolean inside(String id, String top) { return id.equals(top) || id.startsWith(top + "/"); }

    // ---- Androids Dateifreigabe

    private static final String[] COLUMNS = { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED };
    private List<Item> ask(Uri u) throws IOException {
        List<Item> l = new ArrayList<>();
        try (Cursor k = c.getContentResolver().query(u, COLUMNS, null, null, null)) {
            if (k == null) throw new IOException("nicht lesbar");
            int[] at = new int[COLUMNS.length];                     // Nicht jeder Anbieter hält sich an die gewünschte Reihenfolge
            for (int i = 0; i < at.length; i++) at[i] = k.getColumnIndex(COLUMNS[i]);
            while (k.moveToNext()) {
                Item i = new Item();
                i.id = k.getString(at[0]);
                String n = String.valueOf(k.getString(at[1])).replace('/', '_');
                i.name = n.isEmpty() || n.equals(".") || n.equals("..") ? "_" : n;     // kommt von einer anderen App und darf nicht aus dem Zielordner hinausführen
                i.folder = Document.MIME_TYPE_DIR.equals(k.getString(at[2]));
                i.size = at[3] < 0 || k.isNull(at[3]) ? -1 : k.getLong(at[3]);
                i.time = at[4] < 0 || k.isNull(at[4]) ? 0 : k.getLong(at[4]);
                l.add(i);
            }
        } catch (RuntimeException e) { throw new IOException(e.getMessage()); }
        return l;
    }
    private List<Item> list(String id) throws IOException { return ask(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)); }
    private Item one(String id) throws IOException {
        List<Item> l = ask(DocumentsContract.buildDocumentUriUsingTree(tree, id));
        if (l.isEmpty()) throw new IOException("nicht lesbar");
        return l.get(0);
    }
    private Uri uri(Item i) { return DocumentsContract.buildDocumentUriUsingTree(tree, i.id); }
    private InputStream open(Item i) throws IOException {
        try {
            InputStream in = c.getContentResolver().openInputStream(uri(i));
            if (in == null) throw new IOException("nicht lesbar");
            return in;
        } catch (RuntimeException e) { throw new IOException(e.getMessage()); }
    }

    // ---- Ein Spiel ansehen

    /** Liest die Dateiliste des Spiels und beschreibt es für die Oberfläche. */
    JSONObject look(Game g) throws IOException, Engine.Say, JSONException {
        if (g.paths.isEmpty()) walk(g, g.id, "", 0);
        List<String> exe = starters(g.paths);
        if (exe.isEmpty()) throw new Engine.Say("In „" + g.name + "“ liegt keine EXE. Wähle den Ordner, in dem die EXE deines Spiels liegt.");
        if (g.id.matches("(?i).*/binaries(/[^/]*)?")) throw new Engine.Say("Das ist nur ein Teil des Spiels. Wähle den obersten Ordner des Spiels" + (g.name.equalsIgnoreCase("Win64") ? ", drei Ebenen höher." : "."));
        boolean dll = g.vein();                                     // Code Vein hat in jedem Fall den Kopierschutz von Steam
        for (String p : g.paths) if (p.toLowerCase(Locale.ROOT).matches("(.*/)?steam_api(64)?\\.dll")) dll = true;
        File f = path(g);
        return new JSONObject().put("name", g.vein() ? "Code Vein" : g.name).put("ordner", g.name).put("exen", new JSONArray(exe)).put("gid", g.vein() ? VEIN_ID : g.steam).put("drm", dll)
            .put("size", g.size).put("free", Engine.home().getUsableSpace()).put("pfad", f == null ? "" : f.getPath());
    }
    private void walk(Game g, String id, String at, int deep) throws IOException {
        if (deep > 30 || g.paths.size() > 200000) throw new IOException("zu viele Dateien");
        for (Item i : list(id)) {
            if (i.folder) { g.folders.add(at + i.name); walk(g, i.id, at + i.name + "/", deep + 1); continue; }
            g.files.add(i);
            g.paths.add(at + i.name);
            g.size += Math.max(0, i.size);
        }
    }

    /** Die Startdateien, die vordersten zuerst. Hilfsprogramme zum Einrichten und Melden von Abstürzen startet niemand freiwillig. */
    static List<String> starters(List<String> paths) {
        List<String> good = new ArrayList<>(), help = new ArrayList<>();
        for (String p : paths) {
            String n = p.substring(p.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            if (!n.endsWith(".exe")) continue;
            (n.matches("(unins|vc_?redist|dxsetup|dxwebsetup|dotnet|ndp\\d|ue4prereq|ueprereq|crashreport|unitycrash|notification_helper|easyanticheat).*") ? help : good).add(p);
        }
        if (good.isEmpty()) good = help;
        Collections.sort(good, new Comparator<String>() { @Override public int compare(String a, String b) {
            int d = a.split("/").length - b.split("/").length;
            return d != 0 ? d : a.compareToIgnoreCase(b);
        } });
        return good;
    }

    /** Der normale Dateipfad, oder null. Den gibt es nur im internen Speicher und auf SD-Karten. */
    File path(Game g) {
        int k = g.id.indexOf(':');
        if (!STORAGE.equals(tree.getAuthority()) || k < 1) return null;
        String where = g.id.substring(0, k), rest = g.id.substring(k + 1);
        File root = where.equals("primary") ? Environment.getExternalStorageDirectory() : where.equals("home") ? Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS) : null;
        for (File f : c.getExternalFilesDirs(null)) if (f != null && f.getPath().startsWith("/storage/" + where + "/")) root = new File("/storage", where);
        return root == null ? null : rest.isEmpty() ? root : new File(root, rest);
    }

    // ---- In die App kopieren

    interface Progress { void at(long done, long total, String file); }
    static volatile boolean stop;

    /**
     * Kopiert das Spiel in die App. Erst wenn alles da ist, bekommt der Ordner seinen richtigen Namen.
     * Wurde es unterbrochen, geht es beim nächsten Mal dort weiter: Fertige Dateien haben Größe und Datum des Originals.
     */
    File copy(Game g, final Progress p) throws Engine.Say {
        File home = Engine.home(), part = new File(home, ".kopie-" + g.name), dst = new File(home, g.vein() ? VEIN_DIR : g.name);
        for (int i = 2; dst.exists(); i++) dst = new File(new File(home, String.valueOf(i)), dst.getName());
        long need = g.size - size(part) + (1L << 30), free = home.getUsableSpace();
        if (free < need) throw new Engine.Say("Zu wenig Platz: Gebraucht werden " + gb(need) + ", frei sind " + gb(free) + ".");
        stop = false;
        final long all = g.size, n[] = { 0, 0 };
        final String[] name = { "" };
        Pump.Step step = new Pump.Step() { @Override public void at(int bytes) throws Engine.Say {
            if (stop) throw new Engine.Say("Kopieren abgebrochen.");
            n[0] += bytes;
            if (SystemClock.uptimeMillis() - n[1] > 400) { n[1] = SystemClock.uptimeMillis(); p.at(n[0], all, name[0]); }
        } };
        try (Pump pump = new Pump()) {
            for (String d : g.folders) folder(new File(part, d));
            folder(part);
            for (int i = 0; i < g.files.size(); i++) {
                Item f = g.files.get(i);
                File to = new File(part, g.paths.get(i));
                if (f.time > 0 && to.length() == f.size && to.lastModified() / 1000 == f.time / 1000) { n[0] += f.size; continue; }
                name[0] = to.getName();
                try (ParcelFileDescriptor in = c.getContentResolver().openFileDescriptor(uri(f), "r")) {
                    if (in == null) throw new IOException("nicht lesbar: " + name[0]);
                    long got = pump.copy(in.getFileDescriptor(), to, step);
                    if (f.size >= 0 && got != f.size) throw new IOException(name[0] + " ist unvollständig");
                } catch (RuntimeException e) { throw new IOException(e.getMessage()); }
                if (f.time > 0) to.setLastModified(f.time);
            }
            folder(dst.getParentFile());
            if (!part.renameTo(dst)) throw new IOException("umbenennen");
            return dst;
        } catch (IOException e) {
            Log.w(Second.TAG, "kopieren", e);
            throw new Engine.Say("Das Kopieren wurde unterbrochen: " + e.getMessage() + ". Tippe noch einmal auf Kopieren, dann geht es dort weiter.");
        } finally { if (stop) remove(part); }
    }
    private static void folder(File f) throws IOException { if (!f.isDirectory() && !f.mkdirs()) throw new IOException("Ordner " + f.getName()); }

    static long size(File f) {
        File[] l = f.listFiles();
        if (l == null) return f.length();
        long n = 0;
        for (File x : l) n += size(x);
        return n;
    }
    /** Angefangene Kopien, die seit einer Woche niemand fortgesetzt hat, geben ihren Platz wieder frei. */
    static void tidy(File home) {
        File[] l = home.listFiles();
        if (l != null) for (File f : l) if (f.getName().startsWith(".kopie-") && f.lastModified() < System.currentTimeMillis() - 7 * 86400000L) remove(f);
    }
    /** Nur für Ordner, die die App selbst angelegt hat. */
    static void remove(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File x : l) remove(x);
        f.delete();
    }
    static String gb(long n) { return String.format(Locale.GERMANY, "%.1f GB", n / 1073741824.0); }
}
