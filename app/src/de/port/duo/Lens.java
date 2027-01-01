package de.port.duo;

/** Vergrößern und Schieben mit zwei Fingern. Die Klasse rechnet nur und braucht kein Android, so lässt sie sich einzeln prüfen. */
final class Lens {
    private static final float MOST = 4;
    private float zoom = 1, midX = .5f, midY = .5f;                 // Mitte des sichtbaren Teils als Anteil des Bilds
    /** Der sichtbare Teil im Bild und sein Platz in der Fläche, jeweils links, oben, Breite und Höhe. */
    float sx, sy, sw, sh, dx, dy, dw, dh;

    boolean on() { return zoom > 1.02f; }

    /** Legt ein Bild der Größe w mal h in eine Fläche der Größe aw mal ah. Vergrößert nutzt es auch die Ränder der Fläche. */
    void fit(float w, float h, float aw, float ah) {
        float z = Math.min(aw / w, ah / h) * zoom;
        sw = Math.min(w, aw / z);
        sh = Math.min(h, ah / z);
        midX = within(midX, sw / w / 2);
        midY = within(midY, sh / h / 2);
        sx = midX * w - sw / 2;
        sy = midY * h - sh / 2;
        dw = sw * z;
        dh = sh * z;
        dx = (aw - dw) / 2;
        dy = (ah - dh) / 2;
    }
    private static float within(float v, float half) { return Math.max(half, Math.min(1 - half, v)); }

    private float zoom0, px, py;
    /** Zwei Finger liegen auf, ihre Mitte bei x, y. Die Stelle im Bild darunter merkt sich die Linse. */
    void begin(float w, float h, float aw, float ah, float x, float y) {
        fit(w, h, aw, ah);
        zoom0 = zoom;
        px = sx + (x - dx) * sw / dw;
        py = sy + (y - dy) * sh / dh;
    }
    /** Seitdem gingen sie um den Faktor f auseinander, und ihre Mitte liegt jetzt bei x, y. Die gemerkte Stelle folgt ihnen, soweit das Bild reicht. */
    void move(float w, float h, float aw, float ah, float f, float x, float y) {
        zoom = Math.max(1, Math.min(MOST, zoom0 * f));
        fit(w, h, aw, ah);
        midX = (px - (x - dx) * sw / dw + sw / 2) / w;
        midY = (py - (y - dy) * sh / dh + sh / 2) / h;
        fit(w, h, aw, ah);
    }

    /** Die Stelle im Bild unter einem Punkt der Fläche, als Anteil von Breite und Höhe, oder null neben dem Bild. */
    float[] at(float w, float h, float x, float y) {
        float fx = (x - dx) / dw, fy = (y - dy) / dh;
        return fx < 0 || fx > 1 || fy < 0 || fy > 1 ? null : new float[] { (sx + fx * sw) / w, (sy + fy * sh) / h };
    }
}
