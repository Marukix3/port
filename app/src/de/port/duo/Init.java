package de.port.duo;

import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;

/** Android startet diesen Teil noch vor der eingebauten Laufzeit. Er meldet nur den zweiten Bildschirm an. */
public final class Init extends ContentProvider {
    @Override public boolean onCreate() {
        Second.install((Application) getContext().getApplicationContext());
        return true;
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
