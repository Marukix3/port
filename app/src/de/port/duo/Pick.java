package de.port.duo;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.util.Log;
import android.widget.Toast;
import java.io.File;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Öffnet die normale Dateiauswahl von Android und merkt sich das Ergebnis, bis die Oberfläche es mit {@link #take} abholt.
 * Eine angetippte EXE wird zu ihrem Dateipfad. Gibt es keinen, den die App lesen darf, fragt sie nach dem ganzen Ordner.
 */
public final class Pick extends Activity {
    private static final int EXE = 1, FOLDER = 2;
    private static String result = "";
    private static boolean busy;

    static synchronized String take() {
        if (busy) return "{\"busy\":1}";
        String r = result;
        result = "";
        return r;
    }
    private static synchronized void start() { busy = true; result = ""; }
    private static void put(JSONObject o) {
        synchronized (Pick.class) { result = o.toString(); busy = false; }
        Pane.js("abholen()");
    }
    /** Was unten steht, solange die Auswahl oben offen ist. */
    static String hint(boolean folder) {
        return "Dort sind die Dateien von Android offen. Öffne den Ordner deines Spiels" + (folder ? " und tippe dann auf „Diesen Ordner verwenden“." : " und tippe die EXE an, zum Beispiel CodeVein.exe.");
    }
    private static JSONObject say(String s) { try { return new JSONObject().put("say", s); } catch (JSONException e) { return new JSONObject(); } }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b == null) ask(getIntent().getBooleanExtra("ordner", false), null);
    }

    private void ask(boolean folder, Uri at) {
        Intent i = new Intent(folder ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
        if (!folder) i.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, at != null ? at : DocumentsContract.buildDocumentUri(Files.STORAGE, "primary:"));
        i.putExtra("android.content.extra.SHOW_ADVANCED", true);    // zeigt auf älteren Geräten auch den internen Speicher
        try { startActivityForResult(i, folder ? FOLDER : EXE); }
        catch (ActivityNotFoundException e) {
            put(say("Diesem Gerät fehlt die Dateiauswahl von Android. Such das Spiel bitte in der Liste darunter."));
            finish();
        }
    }

    @Override protected void onActivityResult(int code, int ok, Intent d) {
        final Uri u = ok == RESULT_OK && d != null ? d.getData() : null;
        if (u == null) { finish(); return; }                        // abgebrochen
        if (code == EXE) exe(u); else folder(u);
    }

    private void exe(Uri u) {
        File f = Files.path(this, u, false);
        String n = f != null ? f.getName() : Files.name(this, u);
        if (!n.toLowerCase(java.util.Locale.ROOT).endsWith(".exe")) put(say("„" + n + "“ ist keine EXE. Tippe die Startdatei des Spiels an, zum Beispiel CodeVein.exe."));
        else if (f != null && Files.known(this, f)) try { put(new JSONObject().put("exe", f.getPath())); } catch (JSONException e) { Log.w(Second.TAG, e); }
        else {
            Toast.makeText(this, "Von hier darf die App nur ganze Ordner lesen. Wähle jetzt den Spielordner aus.", Toast.LENGTH_LONG).show();
            Second.away(hint(true));
            ask(true, u);
            return;
        }
        finish();
    }

    /** Den Ordner anzusehen kann bei einem USB-Stick dauern, deshalb läuft es nebenher. */
    private void folder(final Uri u) {
        final Context c = getApplicationContext();
        try { c.getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (RuntimeException e) { Log.w(Second.TAG, "Zugriff merken", e); }
        start();
        new Thread(new Runnable() { @Override public void run() {
            try {
                File f = Files.path(c, u, true);
                JSONObject o = new JSONObject();
                if (f != null && Files.known(c, f)) o.put("pfad", f.getPath()).put("exen", Files.starters(f));
                else {
                    Files.Tree t = new Files.Tree(c, u);
                    o.put("baum", u.toString()).put("name", t.name).put("size", t.size).put("free", Engine.home().getUsableSpace()).put("drm", t.steam()).put("exen", Files.starters(t.paths));
                }
                put(o);
            } catch (Throwable e) {
                Log.w(Second.TAG, "Ordner ansehen", e);
                put(say("Dieser Ordner ließ sich nicht lesen: " + e.getMessage()));
            }
        } }, "duo-ansehen").start();
        finish();
    }
}
