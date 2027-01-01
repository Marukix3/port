package de.port.duo;

import android.content.Context;
import android.graphics.BitmapFactory;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Lädt Titelbild und Logo eines Spiels von den öffentlichen Servern des Steam-Shops, so wie andere Startprogramme auch.
 * Die Bilder gehören den Herausgebern. Sie liegen nur auf dem Gerät und sind weder in der App noch im Quellcode enthalten.
 */
final class Art {
    private static final String[] HOSTS = { "https://shared.steamstatic.com/store_item_assets/steam/apps/", "https://cdn.cloudflare.steamstatic.com/steam/apps/" };

    private Art() {}

    static File file(Context c, int id, String what) { return new File(c.getFilesDir(), "duo_bild_" + id + "_" + what); }

    /** Liefert 0, 1 (nur Titelbild) oder 2 (Titelbild und Logo). */
    static int get(Context c, int id) {
        if (!have(c, id, "hero", "library_hero.jpg")) return 0;
        return have(c, id, "logo", "logo.png") ? 2 : 1;
    }

    private static boolean have(Context c, int id, String what, String name) {
        File f = file(c, id, what);
        if (f.isFile()) return true;
        for (String h : HOSTS) {
            File part = new File(f.getPath() + ".teil");
            try {
                HttpURLConnection u = (HttpURLConnection) new URL(h + id + "/" + name).openConnection();
                u.setConnectTimeout(8000);
                u.setReadTimeout(15000);
                if (u.getResponseCode() != 200) { u.disconnect(); continue; }
                try (InputStream in = u.getInputStream(); OutputStream o = new FileOutputStream(part)) { byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); }
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(part.getPath(), o);
                if (o.outWidth > 0 && part.renameTo(f)) return true;
            } catch (IOException e) { /* kein Netz: dann bleibt es beim Namen in Schrift */ }
            part.delete();
        }
        return false;
    }
}
