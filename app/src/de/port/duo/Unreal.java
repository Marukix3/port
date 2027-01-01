package de.port.duo;

import android.util.Log;
import com.winlator.container.Container;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import org.json.JSONObject;

/**
 * Viele große PC-Spiele, auch Code Vein, laufen mit der Unreal Engine. Sie liest beim Start eine eigene Engine.ini aus dem Benutzerordner.
 * Dort trägt die App sparsame Grafikwerte ein und nimmt sie auch wieder heraus. Am Spiel selbst ändert sie nichts.
 */
final class Unreal {
    private static final String START = "; >>> Port: sparsame Grafik", END = "; <<< Port";

    /** Name des Unreal-Projekts in einem Spielordner, zum Beispiel CodeVein, oder leer. */
    static String project(File game) {
        File[] l = game.listFiles();
        if (l != null) for (File f : l)
            if (f.isDirectory() && !"Engine".equalsIgnoreCase(f.getName()) && new File(f, "Content/Paks").isDirectory()) return f.getName();
        return "";
    }

    private static File saved(Container c, String project) {
        File users = new File(c.getRootDir(), ".wine/drive_c/users");
        File[] l = users.listFiles();
        if (l != null) for (File u : l) {                           // ein schon benutzter Ordner hat Vorrang
            File s = new File(u, "AppData/Local/" + project + "/Saved");
            if (s.isDirectory()) return s;
        }
        return new File(users, "xuser/AppData/Local/" + project + "/Saved");
    }

    static File saves(Container c, String project) { return new File(saved(c, project), "SaveGames"); }

    static void tune(Container c, JSONObject g) {
        String project = g.optString("proj");
        if (project.isEmpty() || !project.matches("[\\w .-]+")) return;
        int level = g.optInt("tune"), scale = g.optInt("scale", 100);
        int[] size = Engine.size(g);
        try {
            File config = new File(saved(c, project), "Config");
            String[] names = new File(config, "Windows").isDirectory() ? new String[] { "Windows" } : new String[] { "WindowsNoEditor" };  // Unreal 5 und 4
            for (String n : names) {
                resolution(new File(config, n + "/GameUserSettings.ini"), size[0], size[1]);
                File ini = new File(config, n + "/Engine.ini");
                String old = ini.isFile() ? read(ini) : "", text = strip(old);
                text = text + (text.isEmpty() || text.endsWith("\n") ? "" : "\r\n") + block(level, scale, Engine.video(g) / 2);
                if (text.equals(old)) continue;
                if (!ini.getParentFile().isDirectory() && !ini.getParentFile().mkdirs()) throw new IOException("Ordner " + ini.getParent());
                try (FileOutputStream o = new FileOutputStream(ini)) { o.write(text.getBytes("UTF-8")); }
            }
        } catch (IOException e) { Log.w(Second.TAG, "Engine.ini", e); }
    }

    /** Hat das Spiel schon eine Auflösung gespeichert, wird sie auf die gewünschte gesetzt, randlos im ganzen Bild. Andere Einstellungen bleiben. */
    private static void resolution(File f, int w, int h) throws IOException {
        if (!f.isFile()) return;
        String old = read(f), s = old.replaceAll("(?m)^((?:LastUserConfirmed)?(?:ResolutionSizeX|DesiredScreenWidth))=\\d+", "$1=" + w)
            .replaceAll("(?m)^((?:LastUserConfirmed)?(?:ResolutionSizeY|DesiredScreenHeight))=\\d+", "$1=" + h)
            .replaceAll("(?m)^((?:LastConfirmed|Preferred)?FullscreenMode)=\\d", "$1=1");
        if (!s.equals(old)) try (FileOutputStream o = new FileOutputStream(f)) { o.write(s.getBytes("UTF-8")); }
    }

    static String strip(String s) {
        int a = s.indexOf(START), b = s.indexOf(END);
        if (a < 0 || b < a) return s;
        b += END.length();
        while (b < s.length() && (s.charAt(b) == '\r' || s.charAt(b) == '\n')) b++;
        return s.substring(0, a) + s.substring(b);
    }

    /** Übliche Schalter der Unreal Engine 4, dieselben, die auch ihre Stufe „Niedrig“ benutzt. */
    static String block(int level, int scale, int textures) {
        StringBuilder s = new StringBuilder(START).append("\r\n[SystemSettings]\r\n");
        line(s, "r.Streaming.PoolSize=" + textures);                // MB für Texturen, sonst nimmt sich die Engine 70 % des Grafikspeichers
        if (scale < 100) line(s, "r.ScreenPercentage=" + Math.max(40, scale));
        if (level >= 1) line(s, "r.VolumetricFog=0", "r.MotionBlurQuality=0", "r.DepthOfFieldQuality=0", "r.LensFlareQuality=0", "r.SceneColorFringeQuality=0",
            "r.SSR.Quality=0", "r.LightShaftQuality=0", "r.SSS.HalfRes=1");
        if (level == 1) line(s, "r.BloomQuality=2", "r.Shadow.MaxResolution=1024", "r.Shadow.MaxCSMResolution=1024", "r.Shadow.CSM.MaxCascades=2", "r.MaxAnisotropy=4");
        if (level >= 2) line(s, "r.BloomQuality=1", "r.ShadowQuality=1", "r.Shadow.MaxResolution=512", "r.Shadow.MaxCSMResolution=512", "r.Shadow.CSM.MaxCascades=1",
            "r.Shadow.DistanceScale=0.6", "r.MaxAnisotropy=1", "r.AmbientOcclusionLevels=0", "r.RefractionQuality=0", "r.ParticleLightQuality=0", "r.EmitterSpawnRateScale=0.5",
            "r.DetailMode=0", "r.TranslucencyLightingVolumeDim=24", "r.TranslucencyVolumeBlur=0", "r.SSS.SampleSet=0", "foliage.DensityScale=0.4", "grass.DensityScale=0.4");
        return s.append(END).append("\r\n").toString();
    }
    private static void line(StringBuilder s, String... all) { for (String x : all) s.append(x).append("\r\n"); }

    private static String read(File f) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = new FileInputStream(f)) { byte[] b = new byte[8192]; for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); }
        byte[] b = o.toByteArray();
        // Unreal schreibt selten auch UTF-16; so eine Datei bleibt, wie sie ist
        if (b.length > 1 && ((b[0] & 0xff) == 0xff || (b[0] & 0xff) == 0xfe)) throw new IOException("UTF-16");
        return new String(b, "UTF-8");
    }
}
