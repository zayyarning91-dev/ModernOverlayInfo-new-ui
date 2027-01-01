package com.modern.overlayinfo.newui;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/** Read-only provider for sharing the debug log .md file
 *  (v1.1.25-beta). Serves ONLY files inside
 *  getCacheDir()/debug_share/ -- canonical path is validated
 *  and any name with separators / ".." is rejected, so a
 *  crafted URI can never escape the share cache. Exported
 *  =false in the manifest; access is per-URI grant only. */
public final class ShareProvider extends ContentProvider {
    static final String DIR = "debug_share";

    @Override public boolean onCreate() { return true; }

    /** Resolve a bare file name inside debug_share/, or null
     *  when the name is empty, contains a separator or "..",
     *  or the canonical path escapes the directory. Pure
     *  apart from canonicalization. */
    static File resolveShareFile(File cacheDir, String name) {
        if (cacheDir == null || name == null) return null;
        String n = name.trim();
        if (n.isEmpty() || n.contains("/") || n.contains("\\")
                || n.contains(".."))
            return null;
        try {
            File dir = new File(cacheDir, DIR);
            File f = new File(dir, n);
            String dirPath = dir.getCanonicalPath();
            String filePath = f.getCanonicalPath();
            if (!filePath.startsWith(dirPath + File.separator))
                return null;
            return f;
        } catch (Exception e) { return null; }
    }

    private File fileFor(Uri uri) {
        if (getContext() == null) return null;
        return resolveShareFile(getContext().getCacheDir(),
                uri.getLastPathSegment());
    }

    @Override public ParcelFileDescriptor openFile(Uri uri,
            String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        if (f == null || !f.isFile())
            throw new FileNotFoundException(String.valueOf(uri));
        return ParcelFileDescriptor.open(f,
                ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        return "text/markdown";
    }

    @Override public Cursor query(Uri uri, String[] projection,
            String selection, String[] selectionArgs,
            String sortOrder) {
        File f = fileFor(uri);
        MatrixCursor c = new MatrixCursor(new String[]{
                OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        if (f != null && f.isFile())
            c.addRow(new Object[]{f.getName(), f.length()});
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read-only");
    }
    @Override public int delete(Uri uri, String selection,
            String[] selectionArgs) {
        throw new UnsupportedOperationException("read-only");
    }
    @Override public int update(Uri uri, ContentValues values,
            String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read-only");
    }
}
