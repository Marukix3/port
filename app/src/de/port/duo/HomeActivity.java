package de.port.duo;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Bundle;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Window;
import android.view.WindowManager;

/** Die Startseite auf dem oberen Bildschirm. Das Menü für unten zeigt {@link Second}. */
public final class HomeActivity extends Activity {
    private Pane pane;
    private int axis;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Engine.first(this);
        int want = Engine.prefs(this).getInt("oben", Display.DEFAULT_DISPLAY), here = getWindowManager().getDefaultDisplay().getDisplayId();
        if (b == null && want != here && !getIntent().getBooleanExtra("fest", false) && move(want)) return;
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        pane = new Pane(this, Second.other(this) == null ? "allein" : "oben");
        setContentView(pane.web);
    }

    /** Startet die Seite auf einem anderen Bildschirm neu. */
    private boolean move(int display) {
        try {
            startActivity(new Intent(this, HomeActivity.class).putExtra("fest", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK),
                ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle());
            finish();
            return true;
        } catch (RuntimeException e) { return false; }
    }
    void swap() {
        Display d = Second.other(this);
        if (d == null) return;
        Engine.prefs(this).edit().putInt("oben", d.getDisplayId()).commit();
        move(d.getDisplayId());
    }

    /** Ein Bildschirm kam dazu oder fiel weg. */
    void screens() { if (pane != null) pane.run("setRole('" + (Second.other(this) == null ? "allein" : "oben") + "')"); }

    @Override protected void onResume() { super.onResume(); if (pane != null) { Second.full(pane.web); pane.visible(true); } }
    @Override protected void onStop() { if (pane != null) pane.visible(false); super.onStop(); }
    @Override protected void onDestroy() { if (pane != null) pane.destroy(); super.onDestroy(); }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f && pane != null) Second.full(pane.web); }
    @Override public void onBackPressed() { Pane.js("back()"); }
    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) { Pane.js("shown()"); }

    // ---- Controller: Kreuz, Stick und A/B
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        String k;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP: k = "hoch"; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: k = "runter"; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: k = "links"; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: k = "rechts"; break;
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_START: k = "ok"; break;
            default: return super.dispatchKeyEvent(e);
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN && (e.getRepeatCount() == 0 || !k.equals("ok"))) Pane.js("pad('" + k + "')");
        return true;
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_MOVE) return super.dispatchGenericMotionEvent(e);
        float x = e.getAxisValue(MotionEvent.AXIS_X) + e.getAxisValue(MotionEvent.AXIS_HAT_X);
        int now = x < -.6f ? -1 : x > .6f ? 1 : 0;
        if (now != axis) { axis = now; if (now != 0) Pane.js("pad('" + (now < 0 ? "links" : "rechts") + "')"); }
        return true;
    }
}
