package de.port.duo;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Environment;
import android.view.Display;
import android.view.InputDevice;
import app.gamenative.utils.GuestOutputTail;
import com.winlator.container.Container;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.Date;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONObject;

/**
 * Der Bericht für die Weiterentwicklung: Gerät, Einstellungen, ein Stück Protokoll, das aktuelle Spielbild und der Aufbau der Spieldaten.
 * Zeilen, die mit Konten zu tun haben, lässt er weg. Er bleibt auf dem Gerät, bis der Benutzer ihn selbst weitergibt.
 */
final class Report {
    private static final Pattern PRIVATE = Pattern.compile("token|passw|account|log-?in|log-?on|logg(ed|ing) |cookie|credential|persona|friend|family|e-?mail|secret|authoriz|session|steam ?id|nonce|ticket|guard|user ?name|display ?name|qr ", Pattern.CASE_INSENSITIVE);

    private Report() {}

    private static final Pattern HEX = Pattern.compile("path=((?:[0-9A-F]{2}){8,})");

    static String clean(String s) {
        Matcher m = HEX.matcher(s);                                  // Pfade mit Leerzeichen stehen im Protokoll als Zahlen
        if (m.find()) {
            StringBuilder b = new StringBuilder();
            for (int i = m.start(1); i < m.end(1); i += 2) b.append((char) Integer.parseInt(s.substring(i, i + 2), 16));
            s = s.substring(0, m.start(1)) + b + s.substring(m.end(1));
        }
        if (PRIVATE.matcher(s).find()) return null;
        return s.replaceAll("(?i)(userdata|SaveGames)([/\\\\])\\d+", "$1$2…").replaceAll("(?i)(client ?id\\W+)-?\\d+", "$1…").replaceAll("\\[U:1:\\d+\\]", "…").replaceAll("\\b7656\\d{13}\\b", "…").replaceAll("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b", "…").replaceAll("[\\w.+-]+@[\\w-]+\\.[\\w.]+", "…");
    }

    static File write(Context c) throws Exception {
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), zip = new File(dir, "Port-Bericht.zip");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new Engine.Say("Der Ordner Dokumente ist nicht beschreibbar.");
        JSONObject g = Engine.game;
        Split s = Split.now;
        if (Engine.running()) Trace.now();
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip))) {
            PrintWriter w = new PrintWriter(new OutputStreamWriter(z, "UTF-8"));
            z.putNextEntry(new ZipEntry("bericht.txt"));
            device(c, w);
            game(c, g, s, w);
            Start.write(w);
            Ende.write(w);
            Crash.write(c, w);
            log(w);
            w.flush();
            z.closeEntry();
            Ende.keep("jetzt");
            for (File f : Ende.traces()) {
                z.putNextEntry(new ZipEntry(f.getName()));
                try (java.io.InputStream i = new java.io.FileInputStream(f)) { byte[] b = new byte[65536]; for (int n; (n = i.read(b)) > 0; ) z.write(b, 0, n); }
                z.closeEntry();
            }
            Bitmap hw = s == null ? null : s.picture(), b = hw == null ? null : hw.copy(Bitmap.Config.ARGB_8888, false);
            if (b != null) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, 92, o);
                b.recycle();
                z.putNextEntry(new ZipEntry("bild.jpg"));
                z.write(o.toByteArray());
                z.closeEntry();
            }
            if (s != null) {
                z.putNextEntry(new ZipEntry("spiel.txt"));
                Scan.write(g == null ? "" : g.optString("exe").replaceAll(".*[/\\\\]", ""), w);
                w.flush();
                z.closeEntry();
            }
        }
        return zip;
    }

    private static void device(Context c, PrintWriter w) {
        w.println("Code Vein Port " + version(c) + ", " + new Date());
        w.println("Gerät " + Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.DEVICE + ", " + Build.HARDWARE + (Build.VERSION.SDK_INT >= 31 ? ", " + Build.SOC_MODEL : "") + "), Android " + Build.VERSION.RELEASE);
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
        w.println("Speicher " + Folder.gb(m.totalMem) + ", frei " + Folder.gb(m.availMem) + ", App-Speicher frei " + Folder.gb(c.getFilesDir().getUsableSpace()));
        for (Display d : ((DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).getDisplays()) w.println("Bildschirm " + d.getDisplayId() + " " + d.getName() + ", " + d.getMode() + ", Merkmale " + d.getFlags());
        for (int i : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(i);
            if (d != null && !d.isVirtual()) w.println("Eingabe " + i + " " + d.getName() + ", " + Integer.toHexString(d.getVendorId()) + ":" + Integer.toHexString(d.getProductId()) + ", Art " + Integer.toHexString(d.getSources()));
        }
        w.println("Controller der App: " + Engine.pad());
        for (String f : new String[] { "/proc/self/attr/current", "/proc/sys/kernel/yama/ptrace_scope", "/proc/version" }) {   // entscheidet, ob sich das Spiel auslesen lässt
            try (BufferedReader r = new BufferedReader(new java.io.FileReader(f))) { w.println(f + " " + r.readLine()); } catch (Exception e) { w.println(f + " nicht lesbar"); }
        }
    }
    private static String version(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    private static void game(Context c, JSONObject g, Split s, PrintWriter w) {
        w.println("\nZustand " + Engine.phase());
        if (g != null) {
            for (String k : new String[] { "n", "t", "gid", "proj", "drm", "breit", "hoch", "cap", "tune", "scale" }) w.println(k + " = " + g.opt(k));
            w.println("exe = " + g.optString("exe"));
            try {
                Container k = Engine.container(g);
                if (k != null) w.println("Bild " + k.getScreenSize() + ", Treiber " + k.getGraphicsDriver() + " " + k.getGraphicsDriverVersion() + " " + k.getGraphicsDriverConfig() + "\nDirect3D " + k.getDXWrapper() + " " + k.getDXWrapperConfig()
                    + "\nWindows-Teil " + k.getWineVersion() + ", FEX " + k.getFEXCoreVersion() + " " + k.getFEXCorePreset()
                    + ", Einstellungen " + k.getConfigSource() + " " + k.getExtra("configMatchedGpu") + ", Ausgabe " + k.getDisplayServer() + ", Steam " + k.isLaunchRealSteam() + " " + k.isLaunchBionicSteam() + "\nntdll " + Ntdll.state() + "\nUmgebung " + k.getEnvVars());
            } catch (Exception e) { w.println(e); }
        }
        float[] f = Engine.frames(System.nanoTime() - 5000000000L);
        w.println("Bilder je Sekunde " + f[0] + ", schlechtestes Prozent " + f[1]);
        if (s != null) w.println("Aufteilung " + s.w + "x" + s.h + ", Spielbereich " + s.game() + ", Bilder unten " + s.frames);
        Below b = Second.below();
        if (b != null) w.println(b.state());
    }

    private static void log(PrintWriter w) {
        w.println("\n== Ausgabe des Windows-Teils");
        for (String l : GuestOutputTail.INSTANCE.snapshot().split("\n")) { String t = clean(l); if (t != null) w.println(t); }
        w.println("\n== Protokoll");
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-v", "time", "-t", "5000").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"))) {
                for (String l; (l = r.readLine()) != null; ) { String t = clean(l); if (t != null) w.println(t); }
            }
        } catch (Exception e) { w.println("kein Protokoll: " + e); }
    }
}
