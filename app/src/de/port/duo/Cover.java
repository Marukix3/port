package de.port.duo;

import android.app.Activity;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Zeigt beim Starten oben das Startbild statt der Oberfläche der Laufzeit. Deren Ladefenster liegen als eigene Fenster darüber und bleiben
 * sichtbar. Sobald das Spiel bootet, verschwindet das Bild. Passiert länger nichts, auch: Dann wartet die Laufzeit auf eine Eingabe.
 */
final class Cover implements Runnable {
    private static final int TICK = 250, PATIENCE = 9000;
    private final Activity a;
    private final FrameLayout box;
    private long quiet = SystemClock.uptimeMillis();
    private boolean closed;

    Cover(Activity a) {
        this.a = a;
        box = new FrameLayout(a);
        box.setBackgroundColor(0xff0b0207);
        ImageView pic = new ImageView(a);
        pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        try { pic.setImageBitmap(BitmapFactory.decodeStream(a.getAssets().open("duo/hero.jpg"))); } catch (java.io.IOException e) { Log.w(Second.TAG, e); }
        box.addView(pic, new FrameLayout.LayoutParams(-1, -1));
        float d = a.getResources().getDisplayMetrics().density;
        TextView t = new TextView(a);
        t.setText(Engine.starting.optString("n") + "\nwird gestartet …");
        t.setTextColor(0xfff6e9df);
        t.setTextSize(30);
        try { t.setTypeface(Typeface.createFromAsset(a.getAssets(), "duo/titel.ttf")); } catch (RuntimeException e) { Log.w(Second.TAG, e); }
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        l.setMargins((int) (40 * d), 0, 0, (int) (36 * d));
        box.addView(t, l);
        box.setClickable(true);
        ((ViewGroup) a.getWindow().getDecorView()).addView(box, new ViewGroup.LayoutParams(-1, -1));
        Second.ui.postDelayed(this, TICK);
    }

    boolean closed() { return closed; }

    @Override public void run() {
        if (closed) return;
        long now = SystemClock.uptimeMillis();
        if (!a.hasWindowFocus()) quiet = now;                       // ein Ladefenster oder eine Frage liegt darüber
        if (Engine.booting() || a.isFinishing() || now - quiet > PATIENCE) { close(); return; }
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
