package de.port.duo;

import android.graphics.Bitmap;
import android.graphics.RectF;

/**
 * Beobachtet, wo das Spiel seine Anzeigen hat. Im hohen Bild gibt es zwei Fälle: Manche Spiele setzen sie in die Ecken des ganzen Bilds, also in
 * die Ränder über und unter der Spielwelt. Andere halten alles im mittleren 16:9-Bild fest, dann bleiben die Ränder schwarz.
 */
final class Hud {
    static final int TL = 0, TR = 1, BL = 2, BR = 3;
    private static final int STEP = 4, LIGHT = 46, CALM = 5, PROOF = 16;

    /** Liegen die Anzeigen im mittleren Bild? Das gilt, bis in den Rändern etwas zu sehen war. */
    volatile boolean inside = true;
    /** Die Felder in den Rändern als Anteile des Spielbereichs, soweit gefunden. */
    final RectF[] fixed = new RectF[4];
    /** 1: in den Rändern stehen Anzeigen, 2: dort stehen welche, die aber in die Spielwelt hineinreichen, -1: die Ränder bleiben auch beim Spielen leer, 0: offen. */
    volatile int verdict;
    private RectF[] last = new RectF[4];
    private int calm, bare;
    private boolean sure;                                           // beim Spielen gesehen, nicht nur in Titel oder Ladebild

    /** Ein Blick auf das Spiel, walking heißt: die Spielfigur läuft gerade, also müssten die Anzeigen zu sehen sein. */
    void see(Bitmap b, RectF game, boolean walking) {
        int m = margin(game);
        if (m < 40) return;
        RectF[] f = find(b, game);
        boolean none = f[0] == null && f[1] == null && f[2] == null && f[3] == null;
        if (none) {
            calm = 0;
            if (walking && !inside && ++bare >= PROOF) inside = true;
            else if (walking && inside && ++bare >= PROOF && verdict == 0) verdict = -1;
            return;
        }
        bare = 0;
        calm = alike(f, last) ? calm + 1 : 1;
        last = f;
        if (calm < CALM || sure && !walking || f[BL] == null && f[BR] == null) return;
        for (int i = 0; i < 4; i++) {
            if (f[i] == null) { if (!sure) fixed[i] = null; continue; }
            RectF r = new RectF(f[i]);
            if (sure && fixed[i] != null && RectF.intersects(fixed[i], r)) r.union(fixed[i]);
            fixed[i] = r;
        }
        sure |= walking;
        inside = false;
        if (!sure) return;
        float edge = (float) m / game.height();
        verdict = reach(BL, edge) || reach(BR, edge) || reach(TL, edge) || reach(TR, edge) ? 2 : 1;
    }
    /** Geht die Anzeige in der Spielwelt weiter? */
    boolean reach(int i, float edge) { RectF r = fixed[i]; return r != null && (i == TL || i == TR ? r.bottom > edge - .02f : r.top < 1 - edge + .02f); }

    private static boolean alike(RectF[] a, RectF[] b) {
        for (int i = 0; i < 4; i++) {
            if (a[i] == null && b[i] == null) continue;
            if (a[i] == null || b[i] == null || Math.abs(a[i].left - b[i].left) > .06f || Math.abs(a[i].right - b[i].right) > .06f
                || Math.abs(a[i].top - b[i].top) > .06f || Math.abs(a[i].bottom - b[i].bottom) > .06f) return false;
        }
        return true;
    }

    /** So viele Bildpunkte hoch ist ein Rand, null bei einem Bild im Format 16:9. */
    static int margin(RectF game) { return Math.max(0, (int) (game.height() - game.width() * 9 / 16) / 2); }
    private static boolean lit(int p) { return Math.max(p >> 16 & 255, Math.max(p >> 8 & 255, p & 255)) >= LIGHT; }

    private static RectF[] find(Bitmap b, RectF game) {
        int x0 = (int) game.left, y0 = (int) game.top, w = (int) game.width(), h = (int) game.height(), m = margin(game);
        RectF[] r = new RectF[4];
        int[] line = new int[w];
        for (int k = 0; k < 2; k++) {
            int from = k == 0 ? y0 : y0 + h - m, n = 0, all = 0;
            RectF[] f = { new RectF(w, h, 0, 0), new RectF(w, h, 0, 0) };
            for (int y = from + 2; y < from + m - 2; y += STEP) {
                b.getPixels(line, 0, w, x0, y, w, 1);
                for (int x = 0; x < w; x += STEP, all++) {
                    if (!lit(line[x])) continue;
                    n++;
                    RectF q = f[x * 2 / w];
                    q.left = Math.min(q.left, x); q.right = Math.max(q.right, x + STEP);
                    q.top = Math.min(q.top, y - y0); q.bottom = Math.max(q.bottom, y - y0 + STEP);
                }
            }
            if (n > all * .5f) return new RectF[4];                  // keine Ränder, sondern Landschaft
            for (int i = 0; i < 2; i++) if (f[i].width() > 24 && f[i].height() > 12) {
                f[i].inset(-8, -8);
                r[k * 2 + i] = new RectF(Math.max(0, f[i].left / w), Math.max(0, f[i].top / h), Math.min(1, f[i].right / w), Math.min(1, f[i].bottom / h));
            }
        }
        return r;
    }

    /** Sind die Ränder gerade ganz leer? Dann liegt alles im mittleren Teil, auch Menüs. */
    static boolean empty(Bitmap b, RectF game) {
        int x0 = (int) game.left, w = (int) game.width(), h = (int) game.height(), m = margin(game), n = 0;
        if (m < 40) return true;
        int[] line = new int[w];
        for (int y = 6; y < m - 6; y += 8) for (int k = 0; k < 2; k++) {
            b.getPixels(line, 0, w, x0, (int) game.top + (k == 0 ? y : h - 1 - y), w, 1);
            for (int x = 0; x < w; x += 8) if (lit(line[x])) n++;
        }
        return n < 12;
    }
}
