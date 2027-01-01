package de.port.duo;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Öffnet die Ordnerauswahl von Android, so wie der Rune-Factory-Port, und sieht nach, welches Spiel im gewählten Ordner liegt.
 * Das Ergebnis wartet hier, bis die Oberfläche es mit {@link #take} abholt. Selbst ist diese Aktivität durchsichtig.
 */
public final class Pick extends Activity {
    private static final int FOLDER = 1;
    /** Der zuletzt gewählte Ordner und das Spiel darin, um das es gerade geht. */
    static volatile Folder folder;
    static volatile Folder.Game game;
    private static String result = "";
    private static Runnable then;

    static synchronized String take() { String r = result; result = ""; return r; }
    private static void put(JSONObject o) { synchronized (Pick.class) { result = o.toString(); } Pane.js("abholen()"); }

    /** Öffnet die Auswahl, auf Wunsch gleich in einer App wie GameHub Lite. */
    static void open(String app, String name) {
        Activity a = Second.owner();
        if (a == null) return;
        Second.away(app.isEmpty() ? "Öffne dort den Ordner, in dem die EXE deines Spiels liegt. Tippe dann unten auf „Diesen Ordner verwenden“ und danach auf „Zulassen“.\nSD-Karte und USB-Stick findest du dort links oben unter ☰."
            : "Tippe dort unten auf „Diesen Ordner verwenden“ und danach auf „Zulassen“. Das Spiel sucht die App dann selbst.\nIst dort nicht „" + name + "“ offen? Dann tippe links oben auf ☰ und wähle es aus.");
        a.startActivity(new Intent(a, Pick.class).putExtra("app", app));
    }

    static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
            || c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }
    /** Für alles, was Ordner und Dateien direkt liest oder schreibt: Android fragt einmal um Erlaubnis, dann geht es weiter. */
    static void allow(Runnable r) {
        Activity a = Second.owner();
        if (a == null || allowed(a)) { r.run(); return; }
        then = r;
        Second.away("Android fragt dort, ob die App auf Dateien zugreifen darf. Tippe auf „Zulassen“.");
        a.startActivity(new Intent(a, Pick.class));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b != null) return;
        String app = getIntent().getStringExtra("app");
        if (app == null) { requestPermissions(new String[] { Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE }, 1); return; }
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI, Folder.start(app)), FOLDER); }
        catch (ActivityNotFoundException e) { put(say("Diesem Gerät fehlt die Ordnerauswahl von Android. Lade das Spiel über Steam.")); finish(); }
    }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        finish();
        Runnable go = then;
        then = null;
        if (go != null && allowed(this)) go.run(); else put(say("Ohne diese Erlaubnis geht das nicht."));
    }

    @Override protected void onActivityResult(int code, int ok, Intent d) {
        finish();
        final Uri u = ok == RESULT_OK && d != null ? d.getData() : null;
        if (u == null) return;                                      // abgebrochen
        final Context c = getApplicationContext();
        forget(c);
        try {                                                       // sonst endet der Zugriff, sobald diese Aktivität zu ist
            c.getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Engine.prefs(c).edit().putString("ordner", u.toString()).apply();
        } catch (RuntimeException e) { Log.w(Second.TAG, "Zugriff merken", e); }
        put(note("busy", "1"));
        later(new Work() { @Override public JSONObject run() throws Exception {
            folder = new Folder(c, u);
            if (folder.games.size() == 1) return one(0);
            JSONArray a = new JSONArray();
            for (Folder.Game g : folder.games) a.put(new JSONObject().put("n", g.name).put("gid", g.steam));
            return new JSONObject().put("spiele", a);
        } });
    }

    /** Gibt den Zugriff auf den zuletzt gewählten Ordner zurück. Die App braucht ihn nur, bis das Spiel übernommen ist. */
    static void forget(Context c) {
        String u = Engine.prefs(c).getString("ordner", "");
        if (u.isEmpty()) return;
        Engine.prefs(c).edit().remove("ordner").apply();
        try { c.getContentResolver().releasePersistableUriPermission(Uri.parse(u), Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (RuntimeException e) { Log.w(Second.TAG, "Zugriff zurückgeben", e); }
    }

    /** Eins von mehreren gefundenen Spielen ansehen. */
    static void choose(final int i) { later(new Work() { @Override public JSONObject run() throws Exception { return one(i); } }); }
    private static JSONObject one(int i) throws Exception { Folder.Game g = folder.games.get(i); JSONObject o = folder.look(g); game = g; return o; }

    private interface Work { JSONObject run() throws Exception; }
    /** Bei vielen Dateien oder einem USB-Stick kann das Nachsehen dauern, deshalb läuft es nebenher. */
    private static void later(final Work w) {
        new Thread(new Runnable() { @Override public void run() {
            JSONObject o;
            try { o = w.run(); }
            catch (Engine.Say e) { o = say(e.getMessage()); }
            catch (Throwable e) { Log.w(Second.TAG, "Ordner ansehen", e); o = say("Dieser Ordner ließ sich nicht lesen: " + e.getMessage()); }
            put(o);
        } }, "duo-ansehen").start();
    }
    private static JSONObject say(String s) { return note("say", s); }
    private static JSONObject note(String k, String v) { try { return new JSONObject().put(k, v); } catch (JSONException e) { return new JSONObject(); } }
}
