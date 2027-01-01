package de.port.duo;

import android.graphics.Bitmap;
import android.graphics.RectF;

/**
 * Findet die Anzeigen von selbst, wenn das Spiel über und unter seinem Bild schwarze Ränder lässt: Alles, was dort leuchtet, gehört zur Anzeige.
 * Ergebnis sind bis zu vier Felder (oben links, oben rechts, unten links, unten rechts) als Anteile des Spielbereichs.
 */
final class Hud {
    private static final int STEP = 4, LIGHT = 46;

    private Hud() {}

    static RectF[] find(Bitmap b, RectF game) {
        int x0 = (int) game.left, y0 = (int) game.top, w = (int) game.width(), h = (int) game.height(), m = (h - w * 9 / 16) / 2;
        RectF[] r = new RectF[4];
        if (m < 40) return r;
        int[] line = new int[w];
        for (int k = 0; k < 2; k++) {
            int from = k == 0 ? y0 : y0 + h - m, lit = 0, all = 0;
            RectF[] f = { new RectF(w, h, 0, 0), new RectF(w, h, 0, 0) };
            for (int y = from + 2; y < from + m - 2; y += STEP) {
                b.getPixels(line, 0, w, x0, y, w, 1);
                for (int x = 0; x < w; x += STEP, all++) {
                    int p = line[x];
                    if (Math.max(p >> 16 & 255, Math.max(p >> 8 & 255, p & 255)) < LIGHT) continue;
                    lit++;
                    RectF q = f[x * 2 / w];
                    q.left = Math.min(q.left, x); q.right = Math.max(q.right, x + STEP);
                    q.top = Math.min(q.top, y - y0); q.bottom = Math.max(q.bottom, y - y0 + STEP);
                }
            }
            if (lit > all * .5f) return new RectF[4];                // keine Ränder, sondern Landschaft
            for (int i = 0; i < 2; i++) if (f[i].width() > 24 && f[i].height() > 12) {
                f[i].inset(-8, -8);
                r[k * 2 + i] = new RectF(Math.max(0, f[i].left / w), Math.max(0, f[i].top / h), Math.min(1, f[i].right / w), Math.min(1, f[i].bottom / h));
            }
        }
        return r;
    }

    /** Sind die Ränder gerade ganz leer? Dann liegt alles im mittleren Teil, auch Menüs. */
    static boolean empty(Bitmap b, RectF game) {
        int x0 = (int) game.left, w = (int) game.width(), h = (int) game.height(), m = (h - w * 9 / 16) / 2;
        if (m < 40) return true;
        int[] line = new int[w];
        int lit = 0;
        for (int y = 6; y < m - 6; y += 8) for (int k = 0; k < 2; k++) {
            b.getPixels(line, 0, w, x0, (int) game.top + (k == 0 ? y : h - 1 - y), w, 1);
            for (int x = 0; x < w; x += 8) if (Math.max(line[x] >> 16 & 255, Math.max(line[x] >> 8 & 255, line[x] & 255)) >= LIGHT) lit++;
        }
        return lit < 12;
    }
}
