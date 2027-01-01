package de.port.duo;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.MutableContextWrapper;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import com.winlator.container.Container;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** Eine Seite der Oberfläche (assets/duo): oben die Startseite, unten das Menü, oder beides zusammen, wenn es nur einen Bildschirm gibt. */
final class Pane {
    private static final List<Pane> all = new ArrayList<>();
    private static final String HOST = "intern.port";
    final WebView web;
    private final MutableContextWrapper context;

    @SuppressLint("SetJavaScriptEnabled")
    Pane(Context c, String role) {
        context = new MutableContextWrapper(c);
        web = new WebView(context);
        web.setBackgroundColor(0xff000000);
        web.setHapticFeedbackEnabled(false);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setTextZoom(100);
        s.setAllowFileAccess(true);
        web.addJavascriptInterface(new Bridge(c.getApplicationContext()), "Native");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) { Log.w(Second.TAG, "Seite: " + m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")"); return true; }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return serve(v.getContext().getApplicationContext(), r.getUrl()); }
        });
        web.loadUrl("file:///android_asset/duo/index.html#" + role);
        all.add(this);
    }

    void attach(Context c) { context.setBaseContext(c); detach(); }
    void detach() { if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web); }
    void visible(boolean on) { if (on) { web.onResume(); run("shown()"); } else { run("gone()"); web.onPause(); } }
    void destroy() { detach(); all.remove(this); web.destroy(); }
    void run(String code) { web.evaluateJavascript("window.ready&&" + code, null); }

    /** Ruft etwas in allen offenen Seiten auf. */
    static void js(final String code) {
        Second.ui.post(new Runnable() { @Override public void run() { for (Pane p : new ArrayList<>(all)) p.run(code); } });
    }

    /** Bilder für die Oberfläche. Die Seite selbst kommt nie ins Internet. */
    private static WebResourceResponse serve(Context c, Uri u) {
        if ("file".equals(u.getScheme()) && u.getPath().startsWith("/android_asset/duo/") || "data".equals(u.getScheme())) return null;
        try {
            if (HOST.equals(u.getHost())) {
                List<String> p = u.getPathSegments();                 // art/678960/hero
                if (p.size() == 3 && "art".equals(p.get(0)) && p.get(1).matches("\\d+") && p.get(2).matches("hero|logo")) {
                    File f = Art.file(c, Integer.parseInt(p.get(1)), p.get(2));
                    if (f.isFile()) return new WebResourceResponse("image/*", null, new FileInputStream(f));
                }
            }
        } catch (Exception e) { Log.w(Second.TAG, "Bild", e); }
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }

    /** Die Funktionen, die die Seite aufrufen kann. Alles Langsame läuft auf einem eigenen Faden und meldet sich danach. */
    static final class Bridge {
        private final Context c;
        private long measure;
        Bridge(Context c) { this.c = c; }

        private static void ui(Runnable r) { Second.ui.post(r); }
        private static void say(Throwable e) {
            if (!(e instanceof Engine.Say)) Log.w(Second.TAG, e);
            js("toast(" + JSONObject.quote(e instanceof Engine.Say ? e.getMessage() : "Das hat nicht geklappt: " + e) + ")");
        }

        // Zustand
        @JavascriptInterface public String load() { return Engine.prefs(c).getString("state", ""); }
        @JavascriptInterface public void save(String json) { Engine.prefs(c).edit().putString("state", json).apply(); }
        /** Sagt der anderen Seite, dass sich etwas geändert hat. */
        @JavascriptInterface public void sync(String who) { js("sync(" + JSONObject.quote(who) + ")"); }

        @JavascriptInterface public String status() {
            JSONObject o = new JSONObject();
            try {
                Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b != null) o.put("bat", b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)))
                    .put("laedt", b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0);
                ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
                ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
                o.put("ram", Math.round(m.availMem / 107374182.4) / 10.0).put("zwei", Second.shown()).put("still", Engine.prefs(c).getBoolean("standbild", true));
                Engine.status(o);
                Split s = Split.now;
                Below u = Second.below();
                if (s != null && u != null) o.put("unten", u.mode).put("bilder", s.frames);
            } catch (Throwable e) { Log.w(Second.TAG, "Zustand", e); }
            return o.toString();
        }
        @JavascriptInterface public String steam() {
            try { return new JSONObject().put("konto", Engine.account()).put("an", Engine.signedIn()).put("spiele", Engine.steamGames()).toString(); }
            catch (Throwable e) { Log.w(Second.TAG, "Steam", e); return "{}"; }
        }

        // Zugriff auf Dateien
        @JavascriptInterface public boolean canRead() {
            return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
                : c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        }
        @JavascriptInterface public void askRead() {
            ui(new Runnable() { @Override public void run() {
                Activity a = Second.owner();
                if (a == null) return;
                if (Build.VERSION.SDK_INT >= 30) Second.away("Dort ist die Einstellung von Android offen. Schalte den Zugriff auf alle Dateien ein und geh dann zurück.");
                if (Build.VERSION.SDK_INT < 30) { a.requestPermissions(new String[] { android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE }, 1); return; }
                try { a.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + c.getPackageName()))); }
                catch (RuntimeException e) { a.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
            } });
        }
        @JavascriptInterface public String list(String path) { try { return Files.list(c, path).toString(); } catch (Exception e) { return "{}"; } }
        @JavascriptInterface public boolean allowed(String path) { return Files.game(c, new File(path)); }

        /** Größe, freier Platz, Unreal-Projekt und ob das Spiel Steam braucht. */
        @JavascriptInterface public void look(final String path) {
            new Thread(new Runnable() { @Override public void run() {
                try {
                    File f = new File(path);
                    js("looked(" + new JSONObject().put("path", path).put("size", Files.size(f)).put("free", Engine.home().getUsableSpace())
                        .put("proj", Unreal.project(f)).put("drm", Files.steam(f, 7)) + ")");
                } catch (Throwable e) { say(e); }
            } }, "duo-ansehen").start();
        }

        /** Öffnet Androids Dateiauswahl für eine EXE oder einen ganzen Ordner. Das Ergebnis holt sich die Seite mit picked ab. */
        @JavascriptInterface public void pick(final boolean folder) {
            ui(new Runnable() { @Override public void run() {
                Activity a = Second.owner();
                if (a == null) return;
                Second.away(Pick.hint(folder));
                a.startActivity(new Intent(a, Pick.class).putExtra("ordner", folder));
            } });
        }
        /** Schließt, was die App oben von Android geöffnet hat. */
        @JavascriptInterface public void front() { ui(new Runnable() { @Override public void run() { Second.front(); } }); }
        /** Warum die App beim letzten Mal unerwartet endete. Jeden Grund nennt sie nur einmal. */
        @JavascriptInterface public String crash() { try { return Crash.last(c); } catch (RuntimeException e) { Log.w(Second.TAG, "Absturz", e); return ""; } }
        @JavascriptInterface public String picked() { return Pick.take(); }
        /** Was unter einem eingetippten Pfad liegt: dir, exe oder nichts. */
        @JavascriptInterface public String find(String path) {
            File f = new File(path);
            String k = !Files.known(c, f) ? "" : f.isDirectory() ? "dir" : Files.exe(f) ? "exe" : "";
            return k.isEmpty() ? "{}" : "{\"" + k + "\":" + JSONObject.quote(f.getPath()) + "}";
        }

        /** Meldet den Ordner an, auf Wunsch nach dem Kopieren in die App. */
        @JavascriptInterface public void add(String path, boolean copy) { add(path, null, copy); }
        /** Ein Ordner aus Androids Dateiauswahl, zu dem es keinen lesbaren Pfad gibt. Der lässt sich nur kopieren. */
        @JavascriptInterface public void addTree(String uri) { add(null, Uri.parse(uri), true); }
        private void add(final String path, final Uri tree, final boolean copy) {
            new Thread(new Runnable() { @Override public void run() {
                try {
                    File dir = path == null ? null : new File(path);
                    if (dir != null && (!Files.game(c, dir) || !dir.isDirectory())) throw new Engine.Say("Dieser Ordner geht nicht. Leg das Spiel in einen eigenen Ordner.");
                    if (copy) dir = Files.copyIn(dir, tree == null ? null : new Files.Tree(c, tree), Engine.home(), new Files.Progress() {
                        @Override public void at(long done, long total, String file) { js("copying(" + done + "," + total + "," + JSONObject.quote(file) + ")"); }
                    });
                    String id = Engine.register(dir.getPath()).getAppId();
                    js("added(" + new JSONObject().put("path", dir.getPath()).put("app", id).put("proj", Unreal.project(dir)) + ")");
                } catch (Throwable e) { say(e); js("added(null)"); }
                if (tree != null) try { c.getContentResolver().releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (RuntimeException e) { Log.w(Second.TAG, "Zugriff zurückgeben", e); }
            } }, "duo-hinzufügen").start();
        }
        @JavascriptInterface public void stopCopy() { Files.stop = true; }

        // Starten und steuern
        @JavascriptInterface public void play(final String game) {
            ui(new Runnable() { @Override public void run() { try { Engine.play(new JSONObject(game)); } catch (Exception e) { say(e); } } });
        }
        @JavascriptInterface public void library() { ui(new Runnable() { @Override public void run() { Activity a = Second.owner(); if (a != null) Engine.library(a); } }); }
        @JavascriptInterface public void quit() { ui(new Runnable() { @Override public void run() { try { Engine.quit(); } catch (Throwable e) { say(e); } } }); }
        @JavascriptInterface public void pause(final boolean on) { ui(new Runnable() { @Override public void run() { try { Engine.pause(on); } catch (Throwable e) { say(e); } } }); }
        @JavascriptInterface public void swap() { ui(new Runnable() { @Override public void run() { Activity a = Second.owner(); if (a instanceof HomeActivity) ((HomeActivity) a).swap(); } }); }

        @JavascriptInterface public void key(String name, boolean down) { Engine.key(name, down); }
        @JavascriptInterface public void letter(String s) { for (int i = 0; i < s.length(); i += Character.charCount(s.codePointAt(i))) Engine.letter(s.codePointAt(i)); }
        @JavascriptInterface public void mouse(int dx, int dy) { Engine.mouse(dx, dy); }
        @JavascriptInterface public void click(boolean right, boolean down) { Engine.click(right, down); }

        /** Erster Aufruf startet die Messung, der zweite liefert Durchschnitt und schlechtestes Prozent. */
        @JavascriptInterface public void measureStart() { measure = System.nanoTime(); }
        @JavascriptInterface public String measureEnd() {
            float[] f = Engine.frames(measure);
            return "{\"fps\":" + Math.round(f[0] * 10) / 10.0 + ",\"low\":" + Math.round(f[1] * 10) / 10.0 + "}";
        }

        @JavascriptInterface public void art(final int id) {
            new Thread(new Runnable() { @Override public void run() { js("artReady(" + id + "," + Art.get(c, id) + ")"); } }, "duo-bild").start();
        }

        // Der untere Bildschirm im Spiel
        @JavascriptInterface public void split(final int tab) {
            ui(new Runnable() { @Override public void run() { Below b = Second.below(); if (b != null) { if (tab == Below.EDIT) b.go(tab, null); else if (tab == Below.QUICK) b.quick(); else b.tab(tab); } } });
        }
        @JavascriptInterface public void press(final String what) { ui(new Runnable() { @Override public void run() { Engine.press(what); } }); }
        @JavascriptInterface public void still(boolean on) { Engine.prefs(c).edit().putBoolean("standbild", on).apply(); }

        /** Schreibt den Bericht. Das Auslesen des Spiels dauert ein paar Sekunden. */
        @JavascriptInterface public void report() {
            new Thread(new Runnable() { @Override public void run() {
                try { js("reported(" + JSONObject.quote(Report.write(c).getName()) + ")"); } catch (Throwable e) { say(e); js("reported('')"); }
            } }, "duo-bericht").start();
        }

        // Spielstände
        private File saves(JSONObject g) throws Exception {
            Container k = Engine.container(g);
            if (k == null) throw new Engine.Say("Starte das Spiel zuerst einmal.");
            return Unreal.saves(k, g.getString("proj"));
        }
        @JavascriptInterface public String backups(String game) { try { return Files.backupList(new JSONObject(game).getString("proj")).toString(); } catch (Exception e) { return "[]"; } }
        @JavascriptInterface public void backup(final String game) {
            Engine.work.execute(new Runnable() { @Override public void run() {
                try { JSONObject g = new JSONObject(game); File f = Files.backup(saves(g), g.getString("proj"), ""); js("backedUp(" + JSONObject.quote(f.getName()) + ")"); }
                catch (Throwable e) { say(e); }
            } });
        }
        @JavascriptInterface public void restore(final String game, final String name) {
            Engine.work.execute(new Runnable() { @Override public void run() {
                try { JSONObject g = new JSONObject(game); Files.restore(saves(g), g.getString("proj"), name); js("restored()"); }
                catch (Throwable e) { say(e); }
            } });
        }
    }
}
