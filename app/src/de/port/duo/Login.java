package de.port.duo;

import android.app.Activity;
import android.os.SystemClock;
import android.util.Log;
import app.gamenative.PluviaApp;
import app.gamenative.PrefManager;
import app.gamenative.events.EventDispatcher;
import app.gamenative.events.SteamEvent;
import app.gamenative.service.SteamService;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import kotlin.Pair;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.coroutines.intrinsics.IntrinsicsKt;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.internal.Reflection;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Die Anmeldung bei Steam, nur beim ersten Start und auf der eigenen Startseite: Steam liefert einen QR-Code, die Steam-App auf dem Handy bestätigt ihn.
 * Name und Passwort braucht es dafür nicht, und danach startet das Spiel von selbst. Bis auf die Meldungen von Steam läuft alles auf dem Hauptfaden.
 */
final class Login {
    /** Das Spiel, das nach der Anmeldung startet. game: der QR-Code ist zu sehen, later: stattdessen ist die Anmeldung mit Namen und Passwort offen. */
    private static JSONObject game, later;
    private static volatile String code = "";                       // die Punkte des QR-Codes, eine Zeile je Reihe
    private static String text = "", bad = "";
    private static boolean asking, listening, confirmed;
    private static int offline, rest, has, lost;
    private static final String AWAY = "Steam ist gerade nicht erreichbar. Prüfe die Internetverbindung.", FAILED = "Die Anmeldung hat nicht geklappt. Scanne den neuen Code.";

    private Login() {}

    static boolean open() { return game != null; }
    static JSONObject info() throws JSONException { return new JSONObject().put("code", code).put("t", text).put("fehler", bad); }

    static void begin(JSONObject g) {
        game = g;
        later = null;
        code = bad = "";
        text = "Die App verbindet sich mit Steam.";
        confirmed = false;
        offline = rest = has = lost = 0;
    }

    static void cancel() {
        later = null;
        if (game == null) return;
        game = null;
        code = "";
        SteamService.Companion.stopLoginWithQr();
        if (!Engine.account()) SteamService.Companion.stop();
    }

    /** Der andere Weg: die Anmeldeseite der Laufzeit mit Namen und Passwort. Auch danach startet das Spiel. */
    static void password(Activity from, int gid) {
        JSONObject g = game;
        game = null;
        code = "";
        if (g != null) SteamService.Companion.stopLoginWithQr();
        later = g;
        Engine.login(from, gid);
    }

    /** Alle halbe Sekunde. */
    static void tick(String phase) {
        if (later != null && !Engine.login && phase.equals("leer") && Second.owner() instanceof HomeActivity) {
            JSONObject g = later;
            later = null;
            if (Engine.account()) play(g);
        }
        if (game == null) return;
        boolean known = Engine.account();
        if (known) { confirmed = false; lost = 0; has++; }
        if (known || confirmed) {
            code = bad = "";
            text = "Bestätigt. Steam meldet dich an.";
            // Ist Steam danach nicht erreichbar, genügt das gespeicherte Konto
            if (Engine.signedIn() || has > 40) { JSONObject g = game; game = null; play(g); }
            else if (!known && ++lost > 20) { confirmed = false; lost = 0; bad = FAILED; }
            return;
        }
        if (has > 0) { has = 0; bad = FAILED; }
        if (asking) return;
        if (rest > 0) { rest--; return; }
        if (!SteamService.Companion.isConnected()) {
            if (offline % 10 == 0) Engine.steam();
            if (++offline > 30) { bad = AWAY; text = ""; }
            return;
        }
        offline = 0;
        if (bad.equals(AWAY)) bad = "";
        ask();
    }

    private static void play(JSONObject g) {
        try { g.put("konto", 1); } catch (JSONException e) { Log.w(Second.TAG, e); }
        Pane.js("toast('Du bist bei Steam angemeldet.')");
        Engine.play(g);
    }

    /** Holt einen QR-Code und wartet, bis ihn jemand bestätigt. Läuft er ab, holt der nächste Takt einen neuen. */
    private static void ask() {
        listen();
        asking = true;
        if (text.isEmpty() || code.isEmpty()) text = "Der QR-Code kommt gleich.";
        Object r = SteamService.Companion.startLoginWithQr(new Continuation() {
            @Override public CoroutineContext getContext() { return EmptyCoroutineContext.INSTANCE; }
            @Override public void resumeWith(Object o) { Second.ui.post(new Runnable() { @Override public void run() { ended(); } }); }
        });
        if (r != IntrinsicsKt.getCOROUTINE_SUSPENDED()) ended();
    }
    private static void ended() {
        asking = false;
        rest = 4;
        code = "";
    }

    /** Die Laufzeit meldet, was Steam schickt, über eine Liste von Empfängern. */
    private static void listen() {
        if (listening) return;
        listening = true;
        on(SteamEvent.QrChallengeReceived.class, new Function1() { @Override public Object invoke(Object e) {
            show(((SteamEvent.QrChallengeReceived) e).getChallengeUrl());
            return Unit.INSTANCE;
        } });
        on(SteamEvent.QrAuthEnded.class, new Function1() { @Override public Object invoke(Object e) {
            final boolean ok = ((SteamEvent.QrAuthEnded) e).getSuccess();
            if (!ok) Log.i(Second.TAG, "Anmeldung: " + e);
            Second.ui.post(new Runnable() { @Override public void run() { if (ok && game != null) confirmed = true; } });
            return Unit.INSTANCE;
        } });
    }
    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static void on(Class<?> event, Function1 f) {
        Map all = PluviaApp.events.getListeners();
        Object key = Reflection.getOrCreateKotlinClass(event);
        List l = (List) all.get(key);
        if (l == null) all.put(key, l = new ArrayList());
        l.add(new Pair("duo", new EventDispatcher.EventListener(f, false)));
    }

    /** Macht aus der Adresse, die Steam schickt, die Punkte des QR-Codes. */
    private static void show(String url) {
        if (game == null) return;
        try {
            code = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, Collections.singletonMap(EncodeHintType.MARGIN, 0)).toString("1", "0").trim();
        } catch (Exception e) { Log.w(Second.TAG, "QR-Code", e); return; }
        Second.ui.post(new Runnable() { @Override public void run() { text = ""; } });
    }

    /** Meldet das Konto ab, zum Beispiel um ein anderes zu nehmen. Die Laufzeit braucht dafür ihren laufenden Dienst. Nicht auf dem Hauptfaden. */
    static void out() {
        Engine.steam();
        for (int i = 0; i < 60 && !SteamService.Companion.isConnected(); i++) SystemClock.sleep(250);
        if (SteamService.Companion.isConnected()) SteamService.Companion.logOut();
        else PrefManager.INSTANCE.clearSteamSessionPreferences();
        for (int i = 0; i < 40 && Engine.account(); i++) SystemClock.sleep(250);
    }
}
