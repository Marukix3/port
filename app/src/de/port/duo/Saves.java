package de.port.duo;

import android.os.Environment;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;

/** Spielstände als ZIP in Dokumente sichern und zurückholen. */
final class Saves {
    private Saves() {}

    static File backups() { return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Port-Spielstände"); }

    static File backup(File saves, String game, String tag) throws Exception {
        if (!saves.isDirectory() || Folder.size(saves) == 0) throw new Engine.Say("Es gibt noch keinen Spielstand.");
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
        if (saves.isDirectory() && Folder.size(saves) > 0) backup(saves, game, " davor");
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
