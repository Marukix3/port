package de.port.probe;

import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;

/**
 * Nachbau der Dateifreigabe von GameHub Lite, nur für die Prüfung: Die Kennung jeder Datei ist „Paketname/data/Pfad“, und nach dem Weg zu einer Datei
 * kann Android nicht fragen. Genau deshalb lässt sich die Ordnerauswahl dort nur ganz oben öffnen.
 */
public final class Freigabe extends DocumentsProvider {
    private static final String[] ROOT = { Root.COLUMN_ROOT_ID, Root.COLUMN_MIME_TYPES, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID },
        DOC = { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE };
    private String app;
    private File data;

    @Override public void attachInfo(Context c, ProviderInfo i) { super.attachInfo(c, i); app = c.getPackageName(); data = c.getFilesDir().getParentFile(); }
    @Override public boolean onCreate() { return true; }

    /** null steht für die oberste Ebene, in der nur „data“ liegt. */
    private File file(String id) throws FileNotFoundException {
        if (!id.startsWith(app)) throw new FileNotFoundException(id + " not found");
        String s = id.substring(app.length());
        if (s.startsWith("/")) s = s.substring(1);
        if (s.isEmpty()) return null;
        int k = s.indexOf('/');
        File f = new File(data, k < 0 ? "" : s.substring(k + 1));
        if (!(k < 0 ? s : s.substring(0, k)).equalsIgnoreCase("data") || !f.exists()) throw new FileNotFoundException(id + " not found");
        return f;
    }
    private void row(MatrixCursor c, String id, File f) {
        boolean dir = f == null || f.isDirectory();
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_DISPLAY_NAME, f == null ? app : f.equals(data) ? "data" : f.getName()).add(Document.COLUMN_SIZE, f == null ? 0 : f.length())
            .add(Document.COLUMN_MIME_TYPE, dir ? Document.MIME_TYPE_DIR : "application/octet-stream").add(Document.COLUMN_LAST_MODIFIED, f == null ? 0 : f.lastModified()).add(Document.COLUMN_FLAGS, f == null ? 0 : dir ? 0x4c : 0x46);
    }

    @Override public Cursor queryRoots(String[] p) {
        MatrixCursor c = new MatrixCursor(p == null ? ROOT : p);
        c.newRow().add(Root.COLUMN_ROOT_ID, app).add(Root.COLUMN_DOCUMENT_ID, app).add(Root.COLUMN_SUMMARY, app).add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE | Root.FLAG_SUPPORTS_IS_CHILD)
            .add(Root.COLUMN_TITLE, getContext().getApplicationInfo().loadLabel(getContext().getPackageManager()).toString()).add(Root.COLUMN_MIME_TYPES, "*/*").add(Root.COLUMN_ICON, android.R.drawable.sym_def_app_icon);
        return c;
    }
    @Override public Cursor queryDocument(String id, String[] p) throws FileNotFoundException { MatrixCursor c = new MatrixCursor(p == null ? DOC : p); row(c, id, file(id)); return c; }
    @Override public Cursor queryChildDocuments(String id, String[] p, String order) throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(p == null ? DOC : p);
        File f = file(id);
        if (f == null) { row(c, app + "/data", data); return c; }
        File[] l = f.listFiles();
        if (l != null) for (File x : l) row(c, id + "/" + x.getName(), x);
        return c;
    }
    @Override public boolean isChildDocument(String parent, String id) { return id.startsWith(parent); }
    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal s) throws FileNotFoundException { return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode)); }
}
