package com.smoothzoom;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * Exported ContentProvider that serves the SmoothZoom settings to the hook.
 *
 * The hook runs inside the CAMERA app's process (com.android.camera), so it
 * cannot read the module's private SharedPreferences. This provider runs in
 * the MODULE app's process (com.smoothzoom), reads the prefs directly, and
 * hands them to any caller as a one-row cursor:
 *
 *   content://com.smoothzoom.settings/settings
 *   columns: duration_ms (int), x1, y1, x2, y2 (float), preset (String),
 *   eis_enabled (int 0/1, v1.6), language (String "id"/"en", v1.8),
 *   version (long save stamp, v1.9 — lets the hook log whether a change
 *   actually reached the camera process), watermark_custom (int 0/1,
 *   v1.10), watermark_name (String, v1.10)
 *
 * Exported with no read permission (the data is just a zoom duration and an
 * easing curve — nothing sensitive). Fail-soft: any error returns an empty
 * cursor and the hook falls back to its built-in defaults.
 */
public class SettingsProvider extends ContentProvider {

    private static final String[] COLUMNS = {
            "duration_ms", "x1", "y1", "x2", "y2", "preset", "eis_enabled",
            "language", "version", "watermark_custom", "watermark_name"
    };

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        MatrixCursor cursor = new MatrixCursor(COLUMNS);
        try {
            SettingsStore.Settings s = SettingsStore.load(getContext());
            cursor.addRow(new Object[]{
                    s.durationMs, s.x1, s.y1, s.x2, s.y2, s.preset,
                    s.eisEnabled ? 1 : 0, s.language, s.version,
                    s.watermarkCustom ? 1 : 0, s.watermarkName
            });
        } catch (Throwable ignored) {
            // empty cursor -> caller falls back to defaults
        }
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.item/vnd.com.smoothzoom.settings";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        return 0;
    }
}
