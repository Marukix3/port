package de.port.duo;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Der untere Bildschirm, während ein Spiel läuft: Items, Menü und Karte aus dem echten Spielbild, dazu eine schlichte Leiste zum Umschalten.
 * Tippen und Wischen auf den Items drückt die passende Controller-Taste, in Menüs bewegt es die Maus des Spiels.
 */
@SuppressLint("ViewConstructor")
final class Below extends View {
    /** ITEMS: Anzeigen vergrößert, MENU: Menü des Spiels, MAP: Minikarte groß, MORE: die Seite „Mehr“, EDIT: Ausschnitte verschieben,
     *  QUICK: Item-Schnellmenü des Spiels, WORLD: eigene Kartenseite des Spiels */
    static final int ITEMS = 0, MENU = 1, MAP = 2, MORE = 3, EDIT = 4, QUICK = 5, WORLD = 6;
    private static final String[] TABS = { "Items", "Menü", "Karte", "Mehr" };

    // Die Ausschnitte. Jedes Spiel bekommt die drei Ecken rechts unten, rechts oben und links unten. Bei Code Vein stehen dort Gaben mit Ichor, die
    // Minikarte und das Item. Leben und Begleiter bekommen dort eigene Ausschnitte.
    private static final int SIDE = 0, MINI = 1, HAND = 2;
    private static final String[] NAMES = { "seite", "karte", "items", "leben", "begleiter" }, LABELS = { "Gaben", "Karte", "Item", "Leben", "Begleiter" };
    private static final int[] WHERE = { Hud.BR, Hud.TR, Hud.BL };
    /** Übliche Größe der Ecken in einem Bild mit 1080 Zeilen. */
    private static final float[][] SIZE = { { 480, 290 }, { 310, 310 }, { 640, 300 } };
    /** Ihr Platz auf dem unteren Bildschirm, als Anteile der Fläche über der Leiste. */
    private static final RectF[] PLACE = { new RectF(.02f, .03f, .60f, .48f), new RectF(.63f, .03f, .98f, .48f), new RectF(.11f, .51f, .89f, .98f) };
    /** Code Vein hält seine Anzeigen im 16:9-Bild immer an denselben Stellen. Gemessen in Bildern mit 1920 x 1080: links, oben, rechts, unten. */
    private static final int[][] VEIN = { { 1355, 742, 1815, 1026 }, { 1588, 41, 1877, 332 }, { 130, 724, 286, 880 }, { 114, 886, 574, 1046 }, { 90, 552, 330, 664 } };
    private static final RectF[] VEIN_PLACE = { new RectF(.02f, .03f, .60f, .46f), new RectF(.63f, .03f, .98f, .46f), new RectF(.065f, .51f, .415f, .957f), new RectF(.475f, .51f, .98f, .735f),
        new RectF(.475f, .775f, .781f, .957f) };
    /** Die Karte des Gebiets im geöffneten Menü von Code Vein. */
    private static final int[] VEIN_AREA = { 1046, 46, 1822, 914 };

    int mode = ITEMS;
    /** Was die App im Spiel gerade geöffnet hat und vermutlich noch offen ist: menü, schnell, karte oder null. */
    private String opened;
    private RectF[] own;                                            // vom Benutzer gesetzte Ausschnitte
    private Hud hud = new Hud();
    private String game = "";
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private int pressed = -1, beats, steps;
    private long flash, walked;
    private volatile boolean inner;                                 // die Ränder sind leer, das Menü liegt in der Mitte
    private Lens menu = new Lens(), map = new Lens();               // mit zwei Fingern vergrößert
    private View still;

    Below(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        setBackgroundColor(0xff000000);
    }

    // ---- Ausschnitte

    /** Stellt sich auf ein Spiel ein. Ohne eigene Ausschnitte gelten die Ecken, in denen es seine Anzeigen hat. */
    void use(JSONObject g) {
        game = g == null ? "" : g.optString("id");
        mode = ITEMS;
        opened = null;
        own = null;
        hud = new Hud();
        menu = new Lens();
        map = new Lens();
        try {
            JSONObject s = new JSONObject(Engine.prefs(getContext()).getString("ausschnitte_" + game, "{}"));
            if (s.length() > 0) {
                RectF[] o = new RectF[s.length() < NAMES.length ? 3 : NAMES.length];
                for (int i = 0; i < o.length; i++) { JSONArray a = s.getJSONArray(NAMES[i]); o[i] = new RectF((float) a.getDouble(0), (float) a.getDouble(1), (float) a.getDouble(2), (float) a.getDouble(3)); }
                own = o;
            }
        } catch (JSONException e) { Log.w(Second.TAG, "Ausschnitte", e); }
    }
    private void store() {
        if (own == null) return;
        try {
            JSONObject s = new JSONObject();
            for (int i = 0; i < own.length; i++) s.put(NAMES[i], new JSONArray().put(own[i].left).put(own[i].top).put(own[i].right).put(own[i].bottom));
            Engine.prefs(getContext()).edit().putString("ausschnitte_" + game, s.toString()).apply();
        } catch (JSONException e) { Log.w(Second.TAG, "Ausschnitte", e); }
    }

    /** Sitzen die Anzeigen dort, wo sie bei Code Vein gemessen wurden? */
    private boolean exact() { return hud.inside && Engine.vein(); }
    private int count() { return own != null ? own.length : exact() ? VEIN.length : WHERE.length; }
    /** Ein Feld aus einem Bild mit 1920 x 1080 als Anteile des Spielbereichs. */
    private static RectF field(int[] p, RectF g) {
        RectF q = Split.scene(g);
        return new RectF((q.left + p[0] / 1920f * q.width() - g.left) / g.width(), (q.top + p[1] / 1080f * q.height() - g.top) / g.height(),
            (q.left + p[2] / 1920f * q.width() - g.left) / g.width(), (q.top + p[3] / 1080f * q.height() - g.top) / g.height());
    }

    /** Ausschnitt i als Anteile des Spielbereichs. */
    private RectF crop(int i, RectF g) {
        if (own != null) return own[i];
        if (exact()) return field(VEIN[i], g);
        RectF q = hud.inside ? Split.scene(g) : g, r;
        float s = Math.min(q.width(), q.height()) / 1080, w = Math.min(.6f, SIZE[i][0] * s / q.width()), h = Math.min(.6f, SIZE[i][1] * s / q.height());
        r = i == MINI ? new RectF(1 - w, 0, 1, h) : i == HAND ? new RectF(0, 1 - h, w, 1) : new RectF(1 - w, 1 - h, 1, 1);
        RectF f = hud.inside ? null : hud.fixed[WHERE[i]];
        if (f != null) {
            // Reicht eine Anzeige bis an die Spielwelt heran, geht sie dort wahrscheinlich weiter. Dann gilt zur Mitte hin mindestens die übliche Größe.
            boolean far = hud.reach(WHERE[i], Hud.margin(g) / g.height());
            r = !far ? f : i == MINI ? new RectF(Math.min(f.left, r.left), f.top, f.right, Math.max(f.bottom, r.bottom))
                : i == HAND ? new RectF(f.left, Math.min(f.top, r.top), Math.max(f.right, r.right), f.bottom)
                : new RectF(Math.min(f.left, r.left), Math.min(f.top, r.top), f.right, f.bottom);
        }
        return new RectF((q.left + r.left * q.width() - g.left) / g.width(), (q.top + r.top * q.height() - g.top) / g.height(),
            (q.left + r.right * q.width() - g.left) / g.width(), (q.top + r.bottom * q.height() - g.top) / g.height());
    }

    /** Läuft alle halbe Sekunde: sucht die Anzeigen und prüft, ob ein Menü nur die Mitte benutzt. Gerechnet wird im Hintergrund. */
    void look() {
        final Split s = Split.now;
        if (s == null || mode == MORE) return;
        final Bitmap hw = s.picture();
        if (hw == null) return;
        final boolean search = mode == ITEMS || mode == MAP, walking = SystemClock.uptimeMillis() - walked < 3000;
        if (Hud.margin(s.inPicture(s.game())) < 40) { inner = false; return; }   // im Format 16:9 gibt es keine Ränder zu untersuchen
        if (mode == EDIT || search && (own != null || beats++ % (hud.verdict == 0 ? 1 : 6) != 0)) return;
        final Hud h = hud;
        final String id = game;
        Engine.input.execute(new Runnable() { @Override public void run() {
            Bitmap b = hw.copy(Bitmap.Config.ARGB_8888, false);
            if (b == null) return;
            RectF g = s.inPicture(s.game());
            if (!g.intersect(0, 0, b.getWidth(), b.getHeight())) return;
            if (search) {
                int old = h.verdict;
                h.see(b, g, walking);
                if (walking && ++steps % 6 == 0 || h.verdict != old) Log.i(Second.TAG, "Ränder " + g + ", " + h.state());
                if (h.verdict != old && !(h.verdict == 1 && Engine.margins(id) == 2)) Engine.margins(id, h.verdict);   // war mehr Höhe nötig, bleibt es dabei
            } else inner = Hud.empty(b, g);
            b.recycle();
            postInvalidate();
        } });
    }

    // ---- Zeichnen

    private float bar() { return Math.max(52 * d, getHeight() * .1f); }
    private RectF area() { return new RectF(0, 0, getWidth(), getHeight() - bar()); }
    private RectF place(int i) {
        RectF a = area(), p = (count() == VEIN.length ? VEIN_PLACE : PLACE)[i];
        return new RectF(p.left * a.width(), p.top * a.height(), p.right * a.width(), p.bottom * a.height());
    }
    private static RectF fit(RectF src, RectF box) {
        float k = Math.min(box.width() / src.width(), box.height() / src.height()), w = src.width() * k / 2, h = src.height() * k / 2;
        return new RectF(box.centerX() - w, box.centerY() - h, box.centerX() + w, box.centerY() + h);
    }
    private static RectF part(RectF g, RectF f) {
        return new RectF(g.left + f.left * g.width(), g.top + f.top * g.height(), g.left + f.right * g.width(), g.top + f.bottom * g.height());
    }
    /** Zeigt der untere Bildschirm das Spielbild als Ganzes? Dann bewegt eine Berührung die Maus. */
    private boolean whole() { return mode == MENU || mode == QUICK || mode == WORLD; }
    /** Der Teil des Spiels, der dann zu sehen ist. Von der Karte bei Code Vein nur das Kartenfeld, nicht das ganze Menü. */
    private RectF view(RectF g) { return mode == WORLD && exact() ? part(g, field(VEIN_AREA, g)) : inner && mode != EDIT ? Split.scene(g) : g; }
    private Lens lens() { return mode == WORLD ? map : menu; }

    @Override protected void onDraw(Canvas c) {
        Split s = Split.now;
        Bitmap b = s == null ? null : s.picture();
        if (b != null) {
            RectF g = s.game();
            if (mode == ITEMS) {
                for (int i = 0; i < count(); i++) {
                    RectF src = s.inPicture(part(g, crop(i, g))), dst = fit(src, place(i));
                    c.drawBitmap(b, round(src), dst, paint);
                    soften(c, dst);
                    if (i == HAND && SystemClock.uptimeMillis() - flash < 160) { text.setColor(0x40ffffff); c.drawRect(dst, text); postInvalidateDelayed(170); }
                }
                RectF it = place(HAND);
                arrow(c, it.left / 2, it.centerY(), -1);
                arrow(c, it.right + it.left / 2, it.centerY(), 1);
            } else if (mode == MAP) {
                RectF src = s.inPicture(part(g, crop(MINI, g))), dst = fit(src, area());
                c.drawBitmap(b, round(src), dst, paint);
                soften(c, dst);
            } else if (mode == EDIT) {
                RectF src = s.inPicture(g), dst = fit(src, area());
                c.drawBitmap(b, round(src), dst, paint);
                edit(c, dst, g);
            } else {
                RectF v = s.inPicture(view(g)), a = area();
                Lens l = lens();
                l.fit(v.width(), v.height(), a.width(), a.height());
                c.drawBitmap(b, round(new RectF(v.left + l.sx, v.top + l.sy, v.left + l.sx + l.sw, v.top + l.sy + l.sh)), new RectF(l.dx, l.dy, l.dx + l.dw, l.dy + l.dh), paint);
            }
        } else label(c, "Warte auf das Spielbild …", getWidth() / 2f, getHeight() / 2f, 0xff8a8a8a, 17);
        bar(c);
    }
    private static Rect round(RectF r) { Rect q = new Rect(); r.round(q); return q; }
    private void label(Canvas c, String s, float x, float y, int color, int size) {
        text.setColor(color);
        text.setTextSize(size * d);
        c.drawText(s, x, y - (text.ascent() + text.descent()) / 2, text);
    }
    /** Blendet die Kanten eines Ausschnitts ins Schwarze aus, damit er nicht wie ein herausgeschnittener Kasten aussieht. */
    private void soften(Canvas c, RectF r) {
        float e = Math.min(r.width(), r.height()) * .045f;
        if (fade == null) {
            int[] p = new int[32], q = new int[32];
            for (int i = 0; i < 32; i++) { float t = i / 31f; p[i] = q[31 - i] = Math.round(255 * (1 - t * t * (3 - 2 * t))) << 24; }
            fade = new Bitmap[] { Bitmap.createBitmap(p, 32, 1, Bitmap.Config.ARGB_8888), Bitmap.createBitmap(q, 32, 1, Bitmap.Config.ARGB_8888),
                Bitmap.createBitmap(p, 1, 32, Bitmap.Config.ARGB_8888), Bitmap.createBitmap(q, 1, 32, Bitmap.Config.ARGB_8888) };
        }
        // einen Bildpunkt weiter außen, sonst bleibt durch Rundung manchmal ein heller Strich stehen
        c.drawBitmap(fade[0], null, new RectF(r.left - 1, r.top - 1, r.left + e, r.bottom + 1), paint);
        c.drawBitmap(fade[1], null, new RectF(r.right - e, r.top - 1, r.right + 1, r.bottom + 1), paint);
        c.drawBitmap(fade[2], null, new RectF(r.left - 1, r.top - 1, r.right + 1, r.top + e), paint);
        c.drawBitmap(fade[3], null, new RectF(r.left - 1, r.bottom - e, r.right + 1, r.bottom + 1), paint);
    }
    private Bitmap[] fade;
    private void arrow(Canvas c, float cx, float cy, int dir) {
        float r = 12 * d;
        text.setColor(0xffbdbdbd);
        text.setStrokeWidth(3 * d);
        c.drawLine(cx - dir * r / 2, cy - r, cx + dir * r / 2, cy, text);
        c.drawLine(cx + dir * r / 2, cy, cx - dir * r / 2, cy + r, text);
    }
    /** Das fünfte Feld wechselt mit der Seite und bleibt leer, wenn es nichts zu tun hat. So rutschen die anderen nie. */
    private String[] tabs() {
        if (mode == EDIT) return new String[] { "Fertig", "Automatisch" };
        String more = mode == MENU ? "Zurück" : mode == MAP || mode == WORLD ? "Ganze Karte" : (mode == ITEMS || mode == QUICK) && Engine.vein() ? "Alle Items" : "";
        return new String[] { TABS[0], TABS[1], TABS[2], TABS[3], more };
    }
    private void bar(Canvas c) {
        String[] t = tabs();
        float h = bar(), y = getHeight() - h, w = (float) getWidth() / t.length;
        text.setColor(0xff141414);
        c.drawRect(0, y, getWidth(), getHeight(), text);
        for (int i = 0; i < t.length; i++) {
            boolean on = mode != EDIT && (i == mode || i == 4 && (mode == QUICK || mode == WORLD));
            if (i == pressed && !t[i].isEmpty()) { text.setColor(0xff333333); c.drawRect(i * w, y, i * w + w, getHeight(), text); }
            if (on) { text.setColor(0xffffffff); c.drawRect(i * w, y, i * w + w, y + 3 * d, text); }
            label(c, t[i], i * w + w / 2, y + h / 2, on || mode == EDIT ? 0xffffffff : 0xff9a9a9a, 18);
        }
    }

    // ---- Ausschnitte verschieben

    private int grip = -1;
    private boolean corner;
    private static final int[] COLORS = { 0xffff5a5a, 0xff57b6ff, 0xffffd24a, 0xff6fdc8c, 0xffc79bff };
    private void edit(Canvas c, RectF dst, RectF g) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < count(); i++) {
            RectF r = part(dst, crop(i, g));
            p.setColor(COLORS[i]);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f * d);
            c.drawRect(r, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(r.right, r.bottom, 9 * d, p);
            text.setTextSize(15 * d);
            float w = text.measureText(LABELS[i]) + 14 * d;
            float x = r.right + w < dst.right ? r.right : r.left - w;   // neben dem Feld, sonst verdeckt die Beschriftung die Anzeige
            c.drawRect(x, r.top, x + w, r.top + 24 * d, p);
            label(c, LABELS[i], x + w / 2, r.top + 12 * d, 0xff000000, 15);
        }
    }
    private void drag(int action, float x, float y, float dx, float dy) {
        Split s = Split.now;
        if (s == null) return;
        RectF g = s.game(), dst = fit(s.inPicture(g), area());
        if (action == MotionEvent.ACTION_DOWN) {
            grip = -1;
            for (int i = 0; i < count() && grip < 0; i++) { RectF r = part(dst, crop(i, g)); if (Math.hypot(r.right - x, r.bottom - y) < 26 * d) { grip = i; corner = true; } }
            for (int i = count() - 1; i >= 0 && grip < 0; i--) if (part(dst, crop(i, g)).contains(x, y)) { grip = i; corner = false; }
            return;
        }
        if (grip < 0) return;
        if (own == null) {
            RectF[] o = new RectF[count()];
            for (int i = 0; i < o.length; i++) o[i] = crop(i, g);
            own = o;
        }
        RectF r = own[grip];
        float ax = dx / dst.width(), ay = dy / dst.height();
        if (corner) { r.right = Math.min(1, Math.max(r.left + .05f, r.right + ax)); r.bottom = Math.min(1, Math.max(r.top + .03f, r.bottom + ay)); }
        else r.offset(Math.max(-r.left, Math.min(1 - r.right, ax)), Math.max(-r.top, Math.min(1 - r.bottom, ay)));
        invalidate();
    }

    // ---- Berührungen

    private float downX, downY, lastX, lastY, wheel, spread;
    private boolean moved, held, two, pinch;
    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY(), top = getHeight() - bar();
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            downX = lastX = x; downY = lastY = y; moved = held = two = false; wheel = 0;
            pressed = y >= top ? (int) (x * tabs().length / getWidth()) : -1;
            if (pressed < 0 && mode == EDIT) drag(a, x, y, 0, 0);
            if (pressed < 0 && whole()) point(x, y);
            invalidate();
            return true;
        }
        if (a == MotionEvent.ACTION_POINTER_DOWN) {
            two = true;
            if (held) { held = false; Engine.click(false, false); }
            if (e.getPointerCount() == 2 && pressed < 0 && whole()) fingers(e, true);
        }
        if (a == MotionEvent.ACTION_MOVE && pressed < 0) {
            if (Math.hypot(x - downX, y - downY) > 12 * d) moved = true;
            if (two) { if (e.getPointerCount() == 2 && whole()) fingers(e, false); }
            else if (mode == EDIT) drag(a, x, y, x - lastX, y - lastY);
            else if (whole() && moved) { if (!held) { held = true; Engine.click(false, true); } point(x, y); }
        }
        lastX = x;
        lastY = y;
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            int tab = pressed;
            pressed = -1;
            if (held) Engine.click(false, false);
            else if (a == MotionEvent.ACTION_UP) {
                if (tab >= 0) { if (y >= top && tab == (int) (x * tabs().length / getWidth())) tab(tab); }
                else if (mode == ITEMS) { if (!two) items(x, y, x - downX); }
                else if (whole() && !two) Engine.tap(false);
            }
            invalidate();
        }
        return true;
    }

    /** Zwei Finger im Menü oder auf der Karte: Auseinander vergrößert, danach schieben sie das Bild. Ohne Vergrößerung sind sie das Mausrad. */
    private void fingers(MotionEvent e, boolean begin) {
        Split s = Split.now;
        if (s == null) return;
        float x0 = e.getX(0), y0 = e.getY(0), x1 = e.getX(1), y1 = e.getY(1), x = (x0 + x1) / 2, y = (y0 + y1) / 2, far = Math.max(1, (float) Math.hypot(x1 - x0, y1 - y0));
        RectF v = s.inPicture(view(s.game())), a = area();
        Lens l = lens();
        boolean now = !begin && !pinch && Math.abs(far - spread) > 22 * d;  // erst ein deutlicher Unterschied zählt als Vergrößern, und der geht dann nicht als Sprung ein
        if (begin) { pinch = l.on(); wheel = slip = 0; spread = far; }
        if (now) { pinch = true; slip = Math.signum(far - spread) * 22 * d; }
        if (begin || now) l.begin(v.width(), v.height(), a.width(), a.height(), x, y);
        if (pinch) {
            l.move(v.width(), v.height(), a.width(), a.height(), Math.max(1, far - slip) / spread, x, y);
            invalidate();
        } else if (!begin) for (wheel += y - lastMid; Math.abs(wheel) > 26 * d; wheel -= Math.signum(wheel) * 26 * d) Engine.wheel(wheel > 0);
        lastMid = y;
    }
    private float lastMid, slip;

    private void items(float x, float y, float dx) {
        RectF it = place(HAND);
        float end = it.right + it.left;                             // rechts neben dem Pfeil beginnt etwas anderes
        flash = SystemClock.uptimeMillis();
        if (downY > it.top && Math.abs(dx) > 40 * d) Engine.press(dx < 0 ? "weiter" : "zurück");
        else if (y > it.top && x < it.left) Engine.press("zurück");
        else if (y > it.top && x > it.right && x < end) Engine.press("weiter");
        else if (it.contains(x, y)) Engine.press("benutzen");
        else { flash = 0; if (place(MINI).contains(x, y)) go(MAP, opened); }
        invalidate();
    }

    void tab(int t) {
        if (mode == EDIT) {
            if (t == 1) { own = null; hud = new Hud(); Engine.prefs(getContext()).edit().remove("ausschnitte_" + game).apply(); Engine.margins(game, 0); } else store();
            go(ITEMS, opened);
            return;
        }
        switch (t) {
            case ITEMS: case MAP: leave(); go(t, null); break;
            case MENU:
                if (mode == MENU) { leave(); go(ITEMS, null); }
                else if ("menü".equals(opened)) go(MENU, opened);   // ist schon offen, nur gerade nicht zu sehen
                else open("menü", MENU);
                break;
            case MORE: go(MORE, opened); break;
            default:
                if (mode == MENU) Engine.press("abbrechen");
                else if (mode == QUICK) { leave(); go(ITEMS, null); }
                else if (mode == WORLD) { leave(); go(MAP, null); }
                else if (mode == ITEMS) open("schnell", QUICK);
                else if (mode == MAP) open(Engine.vein() ? "menü" : "karte", WORLD);    // bei Code Vein steckt die Karte des Gebiets im Menü
        }
    }
    /** Das Schnellmenü mit allen Items, aufgerufen von der Seite „Mehr“. */
    void quick() { open("schnell", QUICK); }
    private void open(final String what, int to) {
        int wait = opened == null ? 60 : 380;
        leave();
        if (!what.equals("schnell")) freeze();                      // im Schnellmenü läuft das Spiel weiter
        postDelayed(new Runnable() { @Override public void run() { Engine.press(what); } }, wait);
        go(to, what);
    }
    /** Schließt, was die App im Spiel geöffnet hat. */
    private void leave() {
        if (opened == null) return;
        if (!opened.equals("menü")) { Engine.press(opened); return; }
        Engine.press("abbrechen");
        // Aus einem Untermenü führt ein einzelnes Zurück nur eine Ebene hoch. Solange die Anzeigen in den Rändern fehlen, ist noch ein Menü offen.
        if (!hud.inside) postDelayed(new Runnable() { int n; @Override public void run() {
            final Split s = Split.now;
            final Bitmap hw = s == null ? null : s.picture();
            if (hw == null || opened != null || ++n > 3) return;
            final Runnable again = this;
            Engine.input.execute(new Runnable() { @Override public void run() {
                Bitmap b = hw.copy(Bitmap.Config.ARGB_8888, false);
                if (b == null || !Hud.empty(b, s.inPicture(s.game()))) return;
                post(new Runnable() { @Override public void run() { if (opened == null) { Engine.press("abbrechen"); postDelayed(again, 700); } } });
            } });
        } }, 800);
    }
    void go(int t, String open) {
        mode = t;
        opened = open;
        inner = false;
        if (t != MENU && t != WORLD) thaw();
        Second.layout();
        invalidate();
    }

    /** Ein Knopf am Controller: Öffnet der Spieler selbst ein Menü oder die Karte, zieht der untere Bildschirm mit. */
    void pad(String k) {
        thaw();
        if (k.equals("läuft")) walked = SystemClock.uptimeMillis();
        if (mode == MORE || mode == EDIT) return;
        int to = k.equals("menü") ? MENU : k.equals("karte") ? WORLD : k.equals("schnell") ? QUICK : -1;
        if (to >= 0) { if (k.equals(opened)) go(ITEMS, null); else go(to, k); }
        else if (k.equals("abbrechen")) { if (mode == WORLD) go(ITEMS, null); else opened = null; }
        else if (k.equals("läuft") && whole() && opened == null) go(ITEMS, null);
    }

    private void point(float x, float y) {
        Split s = Split.now;
        if (s == null) return;
        RectF v = view(s.game()), p = s.inPicture(v), a = area();
        Lens l = lens();
        l.fit(p.width(), p.height(), a.width(), a.height());
        float[] f = l.at(p.width(), p.height(), x, y);
        if (f != null) Engine.point(Math.round(v.left + f[0] * v.width()), Math.round(v.top + f[1] * v.height()));
    }

    /** Für den Bericht: woran die App gerade ist. */
    String state() {
        Split s = Split.now;
        StringBuilder t = new StringBuilder("Ansicht " + mode + ", offen " + opened + ", Anzeigen " + (hud.inside ? "im mittleren Bild" : "in den Rändern") + ", Urteil " + hud.verdict
            + (own != null ? ", eigene Ausschnitte" : "") + "\n");
        for (int i = 0; i < 4; i++) t.append("gefunden ").append(i).append(": ").append(hud.fixed[i]).append('\n');
        if (s != null) for (int i = 0; i < count(); i++) t.append(NAMES[i]).append(": ").append(crop(i, s.game())).append('\n');
        return t.toString();
    }

    // ---- Standbild oben: Wird ein Menü unten per Finger geöffnet, bleibt oben die Spielwelt stehen, bis der Controller benutzt wird

    private final Runnable melt = new Runnable() { @Override public void run() { thaw(); } };
    private void freeze() {
        final Split s = Split.now;
        final Activity a = Second.main();
        Bitmap hw = s == null ? null : s.picture();
        if (a == null || hw == null || still != null || !Engine.prefs(getContext()).getBoolean("standbild", true)) return;
        final Bitmap b = hw.copy(Bitmap.Config.ARGB_8888, false);
        if (b == null) return;
        final Rect src = round(s.inPicture(Split.scene(s.game())));
        still = new View(a) {
            @Override protected void onDraw(Canvas c) {
                c.drawColor(0xff000000);
                c.drawBitmap(b, src, fit(new RectF(src), new RectF(0, 0, getWidth(), getHeight())), paint);
            }
        };
        ((ViewGroup) a.getWindow().getDecorView()).addView(still, new ViewGroup.LayoutParams(-1, -1));
        removeCallbacks(melt);
        postDelayed(melt, 45000);
    }
    void thaw() {
        if (still == null) return;
        if (still.getParent() != null) ((ViewGroup) still.getParent()).removeView(still);
        still = null;
    }
}
