package de.port.duo;

import android.content.Context;
import android.util.Log;
import com.winlator.core.TarCompressorUtils;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Die mitgelieferte Prozessor-Übersetzung: FEX mit denselben Änderungen wie in GameNative und dazu ein paar eigenen. Ohne die bleiben Spiele wie Code Vein
 * beim Start hängen, weil Windows ihnen dort nicht erlaubt, ihren eigenen, schon gelaufenen Code zu reparieren. Quelltext und Erklärung: Ordner fex/.
 */
final class Fex {
    private static final String NAME = "2611-port", FILES = "duo/fex.tzst";

    private Fex() {}

    /** Legt sie dort ab, wo die Laufzeit ihre Bausteine sucht, und liefert den Namen, unter dem sie zu finden ist. */
    static String install(Context c) throws IOException {
        int code = Start.version();                                 // jede Fassung der App bringt ihre eigene mit
        File all = new File(c.getFilesDir(), "contents/FEXCore"), dir = new File(all, NAME + "-" + code), tmp = new File(c.getFilesDir(), "duo_fex");
        if (new File(dir, "profile.json").isFile()) return dir.getName();
        Folder.remove(tmp);
        if (!all.isDirectory() && !all.mkdirs() || !tmp.mkdirs()) throw new IOException("Kein Platz für die Übersetzung");
        boolean ok = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, c, FILES, tmp);
        String[] names = { "system32/libarm64ecfex.dll", "system32/libwow64fex.dll" };
        StringBuilder list = new StringBuilder();
        for (String n : names) {
            ok &= new File(tmp, n).length() > 1000000;
            list.append(list.length() > 0 ? "," : "").append("{\"source\":\"").append(n).append("\",\"target\":\"${").append(n.replace("/", "}/")).append("\"}");
        }
        if (!ok) throw new IOException("Die Übersetzung ließ sich nicht entpacken");
        try (FileOutputStream o = new FileOutputStream(new File(tmp, "profile.json"))) {
            o.write(("{\"type\":\"FEXCore\",\"versionName\":\"" + NAME + "\",\"versionCode\":" + code + ",\"description\":\"Code Vein Port\",\"files\":[" + list + "]}").getBytes("UTF-8"));
        }
        File[] old = all.listFiles();
        if (old != null) for (File f : old) if (f.getName().startsWith(NAME + "-")) Folder.remove(f);
        if (!tmp.renameTo(dir)) throw new IOException("Die Übersetzung ließ sich nicht ablegen");
        Log.i(Second.TAG, "Übersetzung " + dir.getName() + " abgelegt");
        return dir.getName();
    }
}
