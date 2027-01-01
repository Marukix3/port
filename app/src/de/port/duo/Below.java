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
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Der untere Bildschirm, während ein Spiel läuft: Items, Menü und Karte aus dem echten Spielbild, dazu eine schlichte Leiste zum Umschalten.
 * Tippen und Wischen auf den Items drückt die passende Controller-Taste, im Menü und auf der Karte bewegt es die Maus des Spiels.
 */
@SuppressLint("ViewConstructor")
final class Below extends View {
    static final int ITEMS = 0, MENU = 1, MAP = 2, MORE = 3, EDIT = 4;
    private static final String[] TABS = { "Items", "Menü", "Karte", "Mehr" };
    private static final String[] NAMES = { "leben", "karte", "items" }, LABELS = { "Leben", "Karte", "Items" };
    /** Platz der drei Felder auf dem unteren Bildschirm, als Anteile der Fläche über der Leiste. */
    private static final RectF[] PLACE = { new RectF(.02f, .03f, .60f, .42f), new RectF(.63f, .03f, .98f, .48f), new RectF(.13f, .51f, .87f, .97f) };

    int mode = ITEMS;
    /** Hat die App das Menü oder die Karte des Spiels geöffnet und ist es vermutlich noch offen? */
    private boolean opened;
    private final Map<String, RectF> crops = new LinkedHashMap<>();
    private boolean own;                                            // der Benutzer hat die Ausschnitte selbst gesetzt
    private String game = "";
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private int pressed = -1;
    private long flash;
    private volatile boolean inner;                                 // die Ränder sind leer, das Menü liegt in der Mitte
    private View still;

    Below(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        setBackgroundColor(0xff000000);
    }

    // ---- Ausschnitte

    /** Lädt die Ausschnitte für ein Spiel. Ohne eigene gelten die Ecken, in denen Spiele ihre Anzeigen üblicherweise haben. */
    void use(JSONObject g) {
        game = g == null ? "" : g.optString("id");
        mode = ITEMS;
        opened = false;
        own = false;
        boolean tall = g != null && g.optInt("hoch", 1) > 0;
        crops.clear();
        crops.put("leben", tall ? new RectF(0, .83f, .5f, 1) : new RectF(0, .78f, .42f, 1));
        crops.put("karte", tall ? new RectF(.68f, 0, 1, .22f) : new RectF(.76f, 0, 1, .32f));
        crops.put("items", tall ? new RectF(.5f, .83f, 1, 1) : new RectF(.66f, .74f, 1, 1));
        try {
            JSONObject s = new JSONObject(Engine.prefs(getContext()).getString("ausschnitte_" + game, "{}"));
            own = s.optBoolean("eigen");
            for (String n : NAMES) if (s.has(n)) { JSONArray a = s.getJSONArray(n); crops.put(n, new RectF((float) a.getDouble(0), (float) a.getDouble(1), (float) a.getDouble(2), (float) a.getDouble(3))); }
        } catch (JSONException e) { Log.w(Second.TAG, "Ausschnitte", e); }
    }
    private void store() {
        try {
            JSONObject s = new JSONObject().put("eigen", own);
            for (String n : NAMES) { RectF r = crops.get(n); s.put(n, new JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom)); }
            Engine.prefs(getContext()).edit().putString("ausschnitte_" + game, s.toString()).apply();
        } catch (JSONException e) { Log.w(Second.TAG, "Ausschnitte", e); }
    }

    private int looks;
    /** Läuft etwa jede Sekunde im Hintergrund: sucht die Anzeigen und prüft, ob das Menü nur die Mitte benutzt. */
    void look() {
        final Split s = Split.now;
        if (s == null || mode == MORE) return;
        final Bitmap hw = s.picture();
        if (hw == null) return;
        final boolean search = mode == ITEMS && !own && looks < 90;
        if (!search && mode != MENU && mode != MAP) return;
        Engine.input.execute(new Runnable() { @Override public void run() {
            Bitmap b = hw.copy(Bitmap.Config.ARGB_8888, false);
            if (b == null) return;
            RectF g = s.inPicture(s.game());
            if (!g.intersect(0, 0, b.getWidth(), b.getHeight())) return;
            if (search) { looks++; adopt(Hud.find(b, g)); } else inner = Hud.empty(b, g);
            b.recycle();
            postInvalidate();
        } });
    }
    /** Übernimmt gefundene Anzeigen. Felder wachsen nur, damit kurz ausgeblendete Teile nicht verloren gehen. */
    private void adopt(RectF[] f) {
        grow("karte", f[1]);
        grow("leben", f[2]);
        grow("items", f[3]);
    }
    private final Map<String, RectF> found = new LinkedHashMap<>();
    private void grow(String n, RectF r) {
        if (r == null) return;
        RectF q = found.get(n);
        if (q == null) found.put(n, q = new RectF(r)); else q.union(r);
        crops.put(n, new RectF(q));
    }

    // ---- Zeichnen

    private float bar() { return Math.max(52 * d, getHeight() * .1f); }
    private RectF area() { return new RectF(0, 0, getWidth(), getHeight() - bar()); }
    private RectF place(int i) {
        RectF a = area(), p = PLACE[i];
        return new RectF(p.left * a.width(), p.top * a.height(), p.right * a.width(), p.bottom * a.height());
    }
    private static RectF fit(RectF src, RectF box) {
        float k = Math.min(box.width() / src.width(), box.height() / src.height()), w = src.width() * k / 2, h = src.height() * k / 2;
        return new RectF(box.centerX() - w, box.centerY() - h, box.centerX() + w, box.centerY() + h);
    }
    private static RectF part(RectF g, RectF f) {
        return new RectF(g.left + f.left * g.width(), g.top + f.top * g.height(), g.left + f.right * g.width(), g.top + f.bottom * g.height());
    }
    /** Der Teil des Spiels, der im Menü und auf der Karte zu sehen ist. */
    private RectF view(RectF g) { return inner && mode != EDIT ? Split.scene(g) : g; }

    @Override protected void onDraw(Canvas c) {
        Split s = Split.now;
        Bitmap b = s == null ? null : s.picture();
        if (b != null) {
            RectF g = s.game();
            if (mode == ITEMS) {
                for (int i = 0; i < 3; i++) {
                    RectF src = s.inPicture(part(g, crops.get(NAMES[i]))), dst = fit(src, place(i));
                    c.drawBitmap(b, round(src), dst, paint);
                    if (i == 2 && SystemClock.uptimeMillis() - flash < 160) { text.setColor(0x40ffffff); c.drawRect(dst, text); postInvalidateDelayed(170); }
                }
                arrow(c, .065f, -1);
                arrow(c, .935f, 1);
            } else {
                RectF v = view(g), src = s.inPicture(v), dst = fit(src, area());
                c.drawBitmap(b, round(src), dst, paint);
                if (mode == EDIT) edit(c, dst);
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
    private void arrow(Canvas c, float x, int dir) {
        RectF a = area();
        float cx = x * a.width(), cy = .74f * a.height(), r = 11 * d;
        text.setColor(0xffbdbdbd);
        text.setStrokeWidth(3 * d);
        c.drawLine(cx - dir * r / 2, cy - r, cx + dir * r / 2, cy, text);
        c.drawLine(cx + dir * r / 2, cy, cx - dir * r / 2, cy + r, text);
    }
    private String[] tabs() {
        if (mode == EDIT) return new String[] { "Fertig", "Automatisch" };
        return mode == MENU || mode == MAP ? new String[] { TABS[0], TABS[1], TABS[2], TABS[3], "Zurück" } : TABS;
    }
    private void bar(Canvas c) {
        String[] t = tabs();
        float h = bar(), y = getHeight() - h, w = (float) getWidth() / t.length;
        text.setColor(0xff141414);
        c.drawRect(0, y, getWidth(), getHeight(), text);
        for (int i = 0; i < t.length; i++) {
            boolean on = mode != EDIT && i == mode;
            if (i == pressed) { text.setColor(0xff333333); c.drawRect(i * w, y, i * w + w, getHeight(), text); }
            if (on) { text.setColor(0xffffffff); c.drawRect(i * w, y, i * w + w, y + 3 * d, text); }
            label(c, t[i], i * w + w / 2, y + h / 2, on || mode == EDIT ? 0xffffffff : 0xff9a9a9a, 18);
        }
    }

    // ---- Ausschnitte verschieben

    private int grip = -1;
    private boolean corner;
    private static final int[] COLORS = { 0xffff5a5a, 0xff57b6ff, 0xffffd24a };
    private void edit(Canvas c, RectF dst) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < 3; i++) {
            RectF r = part(dst, crops.get(NAMES[i]));
            p.setColor(COLORS[i]);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f * d);
            c.drawRect(r, p);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(r.right, r.bottom, 9 * d, p);
            text.setTextSize(15 * d);
            float w = text.measureText(LABELS[i]) + 14 * d;
            c.drawRect(r.left, r.top, r.left + w, r.top + 24 * d, p);
            label(c, LABELS[i], r.left + w / 2, r.top + 12 * d, 0xff000000, 15);
        }
    }
    private void drag(int action, float x, float y, float dx, float dy) {
        Split s = Split.now;
        if (s == null) return;
        RectF dst = fit(s.inPicture(s.game()), area());
        if (action == MotionEvent.ACTION_DOWN) {
            grip = -1;
            for (int i = 0; i < 3 && grip < 0; i++) { RectF r = part(dst, crops.get(NAMES[i])); if (Math.hypot(r.right - x, r.bottom - y) < 30 * d) { grip = i; corner = true; } }
            for (int i = 2; i >= 0 && grip < 0; i--) if (part(dst, crops.get(NAMES[i])).contains(x, y)) { grip = i; corner = false; }
            return;
        }
        if (grip < 0) return;
        RectF r = crops.get(NAMES[grip]);
        float ax = dx / dst.width(), ay = dy / dst.height();
        if (corner) { r.right = Math.min(1, Math.max(r.left + .05f, r.right + ax)); r.bottom = Math.min(1, Math.max(r.top + .03f, r.bottom + ay)); }
        else r.offset(Math.max(-r.left, Math.min(1 - r.right, ax)), Math.max(-r.top, Math.min(1 - r.bottom, ay)));
        own = true;
        invalidate();
    }

    // ---- Berührungen

    private float downX, downY, lastX, lastY, wheel;
    private boolean moved, held, two;
    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY(), top = getHeight() - bar();
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            downX = lastX = x; downY = lastY = y; moved = held = two = false; wheel = 0;
            pressed = y >= top ? (int) (x * tabs().length / getWidth()) : -1;
            if (pressed < 0 && mode == EDIT) drag(a, x, y, 0, 0);
            if (pressed < 0 && (mode == MENU || mode == MAP)) point(x, y);
            invalidate();
            return true;
        }
        if (a == MotionEvent.ACTION_POINTER_DOWN) two = true;
        if (a == MotionEvent.ACTION_MOVE && pressed < 0) {
            if (Math.hypot(x - downX, y - downY) > 12 * d) moved = true;
            if (mode == EDIT) drag(a, x, y, x - lastX, y - lastY);
            else if (mode == MENU || mode == MAP) {
                if (two) { for (wheel += y - lastY; Math.abs(wheel) > 26 * d; wheel -= Math.signum(wheel) * 26 * d) Engine.wheel(wheel > 0); }
                else if (moved) { if (!held) { held = true; Engine.click(false, true); } point(x, y); }
            }
        }
        lastX = x;
        lastY = y;
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            int tab = pressed;
            pressed = -1;
            if (held) Engine.click(false, false);
            else if (a == MotionEvent.ACTION_UP) {
                if (tab >= 0) { if (y >= top && tab == (int) (x * tabs().length / getWidth())) tab(tab); }
                else if (mode == ITEMS) items(x, y, x - downX);
                else if ((mode == MENU || mode == MAP) && !two) Engine.tap(false);
            }
            invalidate();
        }
        return true;
    }

    private void items(float x, float y, float dx) {
        RectF a = area(), it = place(2);
        flash = SystemClock.uptimeMillis();
        if (y > it.top && Math.abs(dx) > 40 * d) Engine.press(dx < 0 ? "weiter" : "zurück");
        else if (y > it.top && x < it.left) Engine.press("zurück");
        else if (y > it.top && x > it.right) Engine.press("weiter");
        else if (it.contains(x, y)) Engine.press("benutzen");
        else if (x > .62f * a.width() && y < .5f * a.height()) tab(MAP);
        else flash = 0;
        invalidate();
    }

    void tab(int t) {
        if (mode == EDIT) {
            if (t == 1) { own = false; found.clear(); looks = 0; Engine.prefs(getContext()).edit().remove("ausschnitte_" + game).apply(); mode = ITEMS; return; }
            store();
            mode = ITEMS;
            return;
        }
        if (t == 4) { Engine.press("abbrechen"); return; }
        if (t == mode && (t == MENU || t == MAP)) { Engine.press(t == MENU ? "menü" : "karte"); go(ITEMS, false); return; }
        if (t == ITEMS) { if (opened) Engine.press("abbrechen"); go(ITEMS, false); return; }
        if (t == MENU || t == MAP) {
            if (opened) Engine.press("abbrechen");
            final String k = t == MENU ? "menü" : "karte";
            freeze();
            postDelayed(new Runnable() { @Override public void run() { Engine.press(k); } }, opened ? 350 : 60);
            go(t, true);
            return;
        }
        go(t, opened);
    }
    void go(int t, boolean open) {
        mode = t;
        opened = open;
        inner = false;
        if (t != MENU && t != MAP) thaw();
        Second.layout();
        invalidate();
    }

    /** Ein Knopf am Controller: Öffnet der Spieler selbst Menü oder Karte, zieht der untere Bildschirm mit. */
    void pad(String k) {
        thaw();
        if (mode == MORE || mode == EDIT) return;
        if (k.equals("menü")) go(opened && mode == MENU ? ITEMS : MENU, !(opened && mode == MENU));
        else if (k.equals("karte")) go(opened && mode == MAP ? ITEMS : MAP, !(opened && mode == MAP));
        else if (k.equals("abbrechen")) { if (mode == MAP) go(ITEMS, false); else opened = false; }
        else if (k.equals("läuft") && mode == MENU && !opened) go(ITEMS, false);
    }

    private void point(float x, float y) {
        Split s = Split.now;
        if (s == null) return;
        RectF v = view(s.game()), dst = fit(s.inPicture(v), area());
        float fx = (x - dst.left) / dst.width(), fy = (y - dst.top) / dst.height();
        if (fx >= 0 && fx <= 1 && fy >= 0 && fy <= 1) Engine.point(Math.round(v.left + fx * v.width()), Math.round(v.top + fy * v.height()));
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
