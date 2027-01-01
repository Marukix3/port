package de.port.duo;

import android.os.Build;
import android.os.SharedMemory;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileReader;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Kopiert große Dateien, ohne den Arbeitsspeicher damit zu füllen: am Dateipuffer von Android vorbei und mit begrenztem Tempo.
 * Über den Puffer ist ein Spiel mit 35 GB schneller im Arbeitsspeicher, als Android ihn leeren kann. Android hält das für Speichermangel und schließt
 * eine App nach der anderen, zuletzt auch diese. Auf einem AYN Thor mit 16 GB geschah das sieben Sekunden nach dem Start.
 */
final class Pump implements Closeable {
    private static final int DIRECT = 0x10000;                      // O_DIRECT, so heißt der direkte Weg, auf ARM mit 64 Bit
    private static final int BLOCK = 4096, CHUNK = 4 << 20, MB = 1 << 20;
    private static final long FAST = 600, SLOW = 200, TIGHT = 1024; // MB je Sekunde, bei weniger als TIGHT MB freiem Speicher langsam

    /** Erfährt nach jedem Stück, wie viel dazukam, und kann das Kopieren mit einer Meldung beenden. */
    interface Step { void at(int bytes) throws Engine.Say; }

    private final SharedMemory memory;
    private final ByteBuffer buf;                                   // muss für den direkten Weg an einer Seitengrenze liegen
    private long rate = FAST, since = SystemClock.uptimeMillis(), window;

    Pump() throws IOException {
        try {
            memory = Build.VERSION.SDK_INT >= 30 ? SharedMemory.create("kopie", CHUNK) : null;
            buf = memory == null ? ByteBuffer.allocateDirect(CHUNK) : memory.mapReadWrite();
        } catch (ErrnoException e) { throw e.rethrowAsIOException(); }
    }
    @Override public void close() { if (memory != null) { SharedMemory.unmap(buf); memory.close(); } }

    /** Kopiert alles aus in nach to und liefert die Zahl der Bytes. */
    long copy(FileDescriptor in, File to, Step step) throws IOException, Engine.Say {
        long all = 0, loose = 0;
        FileDescriptor out = null;
        try {
            out = Os.open(to.getPath(), OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_TRUNC | OsConstants.O_CLOEXEC, 0600);
            boolean from = direct(in, true), into = direct(out, true);
            while (true) {
                int n, at = 0;
                buf.clear();
                try { n = Os.read(in, buf); }
                catch (ErrnoException e) { if (!from) throw e; from = direct(in, false); continue; }          // dieser Speicher kann es nur über den Puffer
                if (n <= 0) break;
                if (n % BLOCK != 0) into = direct(out, false);      // das letzte Stück einer Datei ist selten glatt
                while (at < n) {
                    buf.limit(n);
                    buf.position(at);
                    try { at += Os.write(out, buf); }
                    catch (ErrnoException e) { if (!into) throw e; into = direct(out, false); }
                }
                all += n;
                if (!into && (loose += n) >= 32 * MB) { Os.fdatasync(out); loose = 0; }                       // nie viel Ungeschriebenes ansammeln
                step.at(n);
                pace(n);
            }
            if (loose > MB) Os.fdatasync(out);
            return all;
        } catch (ErrnoException e) { throw e.rethrowAsIOException(); }
        finally { if (out != null) try { Os.close(out); } catch (ErrnoException e) { Log.w(Second.TAG, "schließen", e); } }
    }

    /** Schaltet den direkten Weg ein oder aus. Liefert, ob er jetzt an ist. */
    private static boolean direct(FileDescriptor f, boolean on) {
        if (Build.VERSION.SDK_INT < 30) return false;
        try {
            int now = Os.fcntlInt(f, OsConstants.F_GETFL, 0);
            Os.fcntlInt(f, OsConstants.F_SETFL, on ? now | DIRECT : now & ~DIRECT);
            return on;
        } catch (ErrnoException e) { return false; }
    }

    private void pace(int n) {
        if ((window += n) < 32 * MB) return;
        long took = SystemClock.uptimeMillis() - since, due = window / MB * 1000 / rate;
        if (took < due) SystemClock.sleep(due - took);
        rate = memory("MemFree") < TIGHT ? SLOW : FAST;
        window = 0;
        since = SystemClock.uptimeMillis();
    }

    /** Eine Angabe aus /proc/meminfo in MB, zum Beispiel MemFree oder MemTotal. */
    static long memory(String what) {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/meminfo"), 2048)) {
            for (String l; (l = r.readLine()) != null; ) if (l.startsWith(what + ":")) return Long.parseLong(l.replaceAll("\\D", "")) / 1024;
        } catch (IOException | NumberFormatException e) { Log.w(Second.TAG, "Speicher", e); }
        return Long.MAX_VALUE;
    }
}
