package de.port.duo;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Zeigt beim Starten oben das Titelbild und was gerade passiert, statt der Oberfläche der Laufzeit und danach einem schwarzen Bild. Ladefenster der
 * Laufzeit liegen als eigene Fenster darüber und bleiben sichtbar. Das Bild verschwindet, sobald das Spiel etwas zeigt. Passiert vor dem Booten länger
 * nichts, auch: Dann wartet die Laufzeit auf eine Eingabe.
 */
final class Cover implements Runnable {
    private static final int TICK = 250, PATIENCE = 9000;
    private final Activity a;
    private final FrameLayout box;
    private final TextView line, hint;
    private long quiet = SystemClock.uptimeMillis();
    private boolean closed;

    Cover(Activity a) {
        this.a = a;
        box = new FrameLayout(a);
        box.setBackgroundColor(0xff000000);
        ImageView pic = new ImageView(a);
        pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pic.setImageBitmap(picture());
        box.addView(pic, new FrameLayout.LayoutParams(-1, -1));
        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout text = new LinearLayout(a);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(line(Engine.game.optString("n"), 34));
        text.addView(line = line("Wird gestartet …", 18));
        text.addView(hint = line("", 15));
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        l.setMargins((int) (40 * d), 0, (int) (40 * d), (int) (36 * d));
        box.addView(text, l);
        box.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (Engine.booting()) close(); } });
        ((ViewGroup) a.getWindow().getDecorView()).addView(box, new ViewGroup.LayoutParams(-1, -1));
        Second.ui.postDelayed(this, TICK);
    }

    private TextView line(String s, int size) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextColor(0xffffffff);
        t.setTextSize(size);
        t.setShadowLayer(18, 0, 2, 0xff000000);
        return t;
    }

    /** Das Titelbild des Spiels, falls es schon geladen ist. */
    private Bitmap picture() { return BitmapFactory.decodeFile(Art.file(a, Engine.game.optInt("gid"), "hero").getPath()); }

    boolean closed() { return closed; }

    @Override public void run() {
        if (closed) return;
        long now = SystemClock.uptimeMillis();
        boolean boot = Engine.booting();
        if (boot) Engine.starting = null;                           // ab hier sagt die Laufzeit selbst, wie weit sie ist
        if (boot || !a.hasWindowFocus()) quiet = now;               // ein Ladefenster oder eine Frage liegt darüber
        if (a.isFinishing() || now - quiet > PATIENCE || boot && Start.visible()) { close(); return; }
        String s = Start.line();
        if (!s.isEmpty() && !s.contentEquals(line.getText())) line.setText(s);
        if (!Start.hint().contentEquals(hint.getText())) hint.setText(Start.hint());
        box.bringToFront();
        Second.ui.postDelayed(this, TICK);
    }

    void close() {
        if (closed) return;
        closed = true;
        Engine.starting = null;
        box.setVisibility(View.GONE);
        ((ViewGroup) a.getWindow().getDecorView()).removeView(box);
        Second.coverGone();
    }
}
