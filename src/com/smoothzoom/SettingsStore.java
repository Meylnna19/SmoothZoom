package com.smoothzoom;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/**
 * SmoothZoom settings — shared between the settings UI (SettingsActivity,
 * runs in the module's own process) and the hook (runs inside the camera
 * app's process, a DIFFERENT process + UID).
 *
 * Cross-process transport: an exported ContentProvider
 * (SettingsProvider, authority com.smoothzoom.settings). The provider runs
 * in the module app's process, so it can read the module's private
 * SharedPreferences directly and serve them to the camera process as a
 * one-row cursor. The hook queries the provider (cached, re-queried when
 * stale) and never touches SharedPreferences itself — it cannot, the
 * camera process has no access to another app's private prefs, and
 * MODE_WORLD_READABLE is long dead. No storage permission is needed on
 * either side.
 *
 * Settings:
 *  - durationMs : glide duration in ms (100..1000, default 300)
 *  - x1,y1,x2,y2: cubic-bezier control points for the glide easing
 *                 (default "Lembut" 0.25, 0.1, 0.25, 1.0)
 *  - preset     : which preset the curve came from ("linear", "ease-in",
 *                 "ease-out", "ease-in-out", "gentle", "custom")
 *  - eisEnabled : EIS for 1080p 60fps video (default ON; v1.6)
 *  - shootSteady60 : force ShootSteady (super EIS) to allow 60fps
 *                 (default OFF, experimental; v1.12)
 *  - language   : settings UI + hook toast language, "id" (default) or
 *                 "en" (v1.8)
 */
public final class SettingsStore {

    private SettingsStore() {
    }

    public static final String PREFS_NAME = "smoothzoom";
    public static final String KEY_DURATION = "duration_ms";
    public static final String KEY_X1 = "bezier_x1";
    public static final String KEY_Y1 = "bezier_y1";
    public static final String KEY_X2 = "bezier_x2";
    public static final String KEY_Y2 = "bezier_y2";
    public static final String KEY_PRESET = "preset";
    public static final String KEY_EIS = "eis_1080p60";
    /** ShootSteady 60fps (v1.12, experimental): off by default. */
    public static final String KEY_SHOOTSTEADY60 = "shootsteady60";
    public static final String KEY_LANGUAGE = "language";
    /** Custom Leica watermark (v1.10): toggle + free-text device name. */
    public static final String KEY_WATERMARK_CUSTOM = "watermark_custom";
    public static final String KEY_WATERMARK_NAME = "watermark_name";
    /**
     * Monotonic save stamp (v1.9): bumped on every save. The provider
     * serves it and the hook logs it, so SmoothZoom.log proves whether a
     * settings change actually reached the camera process (and when).
     */
    public static final String KEY_VERSION = "settings_version";

    public static final String AUTHORITY = "com.smoothzoom.settings";
    public static final Uri CONTENT_URI =
            Uri.parse("content://" + AUTHORITY + "/settings");

    /**
     * v1.11 FILE TRANSPORT (replaces the ContentProvider as the primary
     * path). The provider NEVER worked on-device: every version since
     * v1.5 logs "Failed to find provider com.smoothzoom.settings for
     * user 0" from the camera process (the declaration is correct — the
     * ROM simply cannot resolve a cross-app provider from the system
     * camera app). So the settings app ALSO writes the full settings as
     * JSON to shared external storage, and the hook reads that file
     * directly — no provider resolution involved, so the "Failed to find
     * provider" error cannot occur. The provider is kept as a fallback
     * only (the hook tries it if no settings file exists).
     *
     * Two copies are written on every save:
     *  1. Public: /sdcard/SmoothZoom/settings.json — readable by the
     *     camera (system app with storage access). Needs
     *     MANAGE_EXTERNAL_STORAGE (all-files access) on Android 11+;
     *     the settings UI prompts for it when the write fails.
     *  2. App-external: /sdcard/Android/data/com.smoothzoom/files/
     *     settings.json — always writable by this app, no permission
     *     needed; the hook tries it as a second candidate.
     * Both carry the same content (same version stamp). The hook takes
     * whichever copy is newer.
     */
    public static final String SETTINGS_DIR_NAME = "SmoothZoom";
    public static final String SETTINGS_FILE_NAME = "settings.json";

    /** /sdcard/SmoothZoom/settings.json */
    public static File getPublicSettingsFile() {
        return new File(new File(Environment.getExternalStorageDirectory(),
                SETTINGS_DIR_NAME), SETTINGS_FILE_NAME);
    }

    /** /sdcard/Android/data/com.smoothzoom/files/settings.json */
    public static File getAppExternalSettingsFile(Context ctx) {
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir != null) {
                return new File(dir, SETTINGS_FILE_NAME);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** The same path the hook (camera process) reads without a Context. */
    public static File getAppExternalSettingsFileNoCtx() {
        return new File(new File(new File(
                Environment.getExternalStorageDirectory(), "Android"),
                "data/com.smoothzoom/files"), SETTINGS_FILE_NAME);
    }

    /** Result of writeSettingsFile(): bit 1 = public copy written,
     *  bit 2 = app-external copy written. 0 = both failed. */
    public static final int FILE_WRITE_PUBLIC = 1;
    public static final int FILE_WRITE_APP_EXT = 2;

    /** Serialise the full settings (all fields incl. version) to JSON. */
    public static String toJson(Settings s) {
        StringBuilder b = new StringBuilder(256);
        b.append('{');
        b.append("\"duration_ms\":").append(s.durationMs);
        b.append(",\"x1\":").append(s.x1);
        b.append(",\"y1\":").append(s.y1);
        b.append(",\"x2\":").append(s.x2);
        b.append(",\"y2\":").append(s.y2);
        b.append(",\"preset\":\"").append(jsonEscape(s.preset)).append('"');
        b.append(",\"eis_enabled\":").append(s.eisEnabled ? 1 : 0);
        b.append(",\"shootsteady60\":")
                .append(s.shootSteady60 ? 1 : 0);
        b.append(",\"language\":\"").append(jsonEscape(s.language)).append('"');
        b.append(",\"version\":").append(s.version);
        b.append(",\"watermark_custom\":")
                .append(s.watermarkCustom ? 1 : 0);
        b.append(",\"watermark_name\":\"")
                .append(jsonEscape(s.watermarkName)).append('"');
        b.append('}');
        return b.toString();
    }

    private static String jsonEscape(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                b.append("\\\"");
            } else if (c == '\\') {
                b.append("\\\\");
            } else if (c == '\n') {
                b.append("\\n");
            } else if (c == '\r') {
                b.append("\\r");
            } else if (c == '\t') {
                b.append("\\t");
            } else if (c < 0x20) {
                b.append(String.format("\\u%04x", (int) c));
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    /** Parse the JSON written by toJson(); null on any failure. */
    public static Settings fromJson(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            int ms = (int) jsonLong(json, "duration_ms",
                    DEFAULT_DURATION_MS);
            float x1 = (float) jsonDouble(json, "x1", DEFAULT_CURVE[0]);
            float y1 = (float) jsonDouble(json, "y1", DEFAULT_CURVE[1]);
            float x2 = (float) jsonDouble(json, "x2", DEFAULT_CURVE[2]);
            float y2 = (float) jsonDouble(json, "y2", DEFAULT_CURVE[3]);
            String preset = jsonString(json, "preset", DEFAULT_PRESET);
            boolean eis = jsonLong(json, "eis_enabled",
                    DEFAULT_EIS_ENABLED ? 1 : 0) != 0;
            boolean ss60 = jsonLong(json, "shootsteady60",
                    DEFAULT_SHOOTSTEADY60 ? 1 : 0) != 0;
            String lang = jsonString(json, "language", DEFAULT_LANGUAGE);
            long version = jsonLong(json, "version", 0L);
            boolean wm = jsonLong(json, "watermark_custom",
                    DEFAULT_WATERMARK_CUSTOM ? 1 : 0) != 0;
            String wmName = jsonString(json, "watermark_name",
                    DEFAULT_WATERMARK_NAME);
            return new Settings(ms, x1, y1, x2, y2, preset, eis, lang,
                    version, wm, wmName, ss60);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long jsonLong(String json, String key, long def) {
        int i = json.indexOf('"' + key + '"');
        if (i < 0) {
            return def;
        }
        int c = json.indexOf(':', i + key.length() + 2);
        if (c < 0) {
            return def;
        }
        int e = c + 1;
        while (e < json.length()
                && (json.charAt(e) == ' ' || json.charAt(e) == '\t')) {
            e++;
        }
        int s = e;
        if (e < json.length()
                && (json.charAt(e) == '-' || json.charAt(e) == '+')) {
            e++;
        }
        while (e < json.length() && Character.isDigit(json.charAt(e))) {
            e++;
        }
        if (e == s) {
            return def;
        }
        try {
            return Long.parseLong(json.substring(s, e));
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static double jsonDouble(String json, String key, double def) {
        int i = json.indexOf('"' + key + '"');
        if (i < 0) {
            return def;
        }
        int c = json.indexOf(':', i + key.length() + 2);
        if (c < 0) {
            return def;
        }
        int e = c + 1;
        while (e < json.length()
                && (json.charAt(e) == ' ' || json.charAt(e) == '\t')) {
            e++;
        }
        int s = e;
        if (e < json.length()
                && (json.charAt(e) == '-' || json.charAt(e) == '+')) {
            e++;
        }
        while (e < json.length()
                && (Character.isDigit(json.charAt(e))
                        || json.charAt(e) == '.'
                        || json.charAt(e) == 'e'
                        || json.charAt(e) == 'E'
                        || json.charAt(e) == '-'
                        || json.charAt(e) == '+')) {
            e++;
        }
        if (e == s) {
            return def;
        }
        try {
            return Double.parseDouble(json.substring(s, e));
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static String jsonString(String json, String key, String def) {
        int i = json.indexOf('"' + key + '"');
        if (i < 0) {
            return def;
        }
        int c = json.indexOf(':', i + key.length() + 2);
        if (c < 0) {
            return def;
        }
        int q1 = json.indexOf('"', c + 1);
        if (q1 < 0) {
            return def;
        }
        StringBuilder b = new StringBuilder();
        for (int e = q1 + 1; e < json.length(); e++) {
            char ch = json.charAt(e);
            if (ch == '\\' && e + 1 < json.length()) {
                char n = json.charAt(e + 1);
                if (n == '"') {
                    b.append('"');
                } else if (n == '\\') {
                    b.append('\\');
                } else if (n == 'n') {
                    b.append('\n');
                } else if (n == 'r') {
                    b.append('\r');
                } else if (n == 't') {
                    b.append('\t');
                } else if (n == 'u' && e + 5 < json.length()) {
                    try {
                        b.append((char) Integer.parseInt(
                                json.substring(e + 2, e + 6), 16));
                        e += 4;
                    } catch (Throwable ignored) {
                        b.append(n);
                    }
                } else {
                    b.append(n);
                }
                e++;
            } else if (ch == '"') {
                return b.toString();
            } else {
                b.append(ch);
            }
        }
        return def;
    }

    /**
     * Write the settings JSON to both shared files (atomic-ish: write a
     * temp file then rename, so the camera process never reads a torn
     * half-written file). Returns a bitmask: FILE_WRITE_PUBLIC |
     * FILE_WRITE_APP_EXT. 0 = both failed.
     */
    public static int writeSettingsFile(Context ctx, Settings s) {
        int done = 0;
        String json = toJson(s);
        File pub = getPublicSettingsFile();
        if (writeFileAtomic(pub, json)) {
            done |= FILE_WRITE_PUBLIC;
        }
        File appExt = getAppExternalSettingsFile(ctx);
        if (appExt != null && writeFileAtomic(appExt, json)) {
            done |= FILE_WRITE_APP_EXT;
        }
        return done;
    }

    private static boolean writeFileAtomic(File target, String content) {
        try {
            File dir = target.getParentFile();
            if (dir != null && !dir.exists() && !dir.mkdirs()) {
                return false;
            }
            File tmp = new File(dir, target.getName() + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                OutputStreamWriter w = new OutputStreamWriter(
                        fos, StandardCharsets.UTF_8);
                w.write(content);
                w.flush();
                w.close();
            } finally {
                try {
                    fos.close();
                } catch (Throwable ignored) {
                }
            }
            if (!tmp.renameTo(target)) {
                // rename failed (target exists on some filesystems):
                // overwrite directly as a fallback.
                FileOutputStream fos2 = new FileOutputStream(target);
                try {
                    OutputStreamWriter w2 = new OutputStreamWriter(
                            fos2, StandardCharsets.UTF_8);
                    w2.write(content);
                    w2.flush();
                    w2.close();
                } finally {
                    try {
                        fos2.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static final int DEFAULT_DURATION_MS = 300;
    public static final int MIN_DURATION_MS = 100;
    public static final int MAX_DURATION_MS = 1000;

    public static final String PRESET_LINEAR = "linear";
    public static final String PRESET_EASE_IN = "ease-in";       // Awal Lambat
    public static final String PRESET_EASE_OUT = "ease-out";     // Akhir Lambat
    public static final String PRESET_EASE_IN_OUT = "ease-in-out"; // Halus Ganda
    public static final String PRESET_GENTLE = "gentle";         // Lembut
    public static final String PRESET_CUSTOM = "custom";

    /** Default curve: "Lembut" (gentle ease). */
    public static final float[] DEFAULT_CURVE = {0.25f, 0.1f, 0.25f, 1.0f};
    public static final String DEFAULT_PRESET = PRESET_GENTLE;

    /** EIS for 1080p 60fps video (v1.6): on by default. */
    public static final boolean DEFAULT_EIS_ENABLED = true;

    /** ShootSteady 60fps (v1.12, experimental): OFF by default — the
     *  HAL may not support 60fps in the ShootSteady crop mode. */
    public static final boolean DEFAULT_SHOOTSTEADY60 = false;

    /** UI language (v1.8): "id" (Bahasa Indonesia, default) or "en". */
    public static final String LANG_ID = "id";
    public static final String LANG_EN = "en";
    public static final String DEFAULT_LANGUAGE = LANG_ID;

    /** Custom Leica watermark (v1.10): off by default (stock name). */
    public static final boolean DEFAULT_WATERMARK_CUSTOM = false;
    /** Default custom name (the user's own device). */
    public static final String DEFAULT_WATERMARK_NAME = "Redmi Note 10 Pro";

    public static boolean isEnglish(String language) {
        return LANG_EN.equals(language);
    }

    /** A snapshot of the settings. Immutable once built. */
    public static final class Settings {
        public final int durationMs;
        public final float x1;
        public final float y1;
        public final float x2;
        public final float y2;
        public final String preset;
        public final boolean eisEnabled;
        public final String language;
        /** Save stamp (v1.9): System.currentTimeMillis() at save time. */
        public final long version;
        /** Custom Leica watermark (v1.10). */
        public final boolean watermarkCustom;
        public final String watermarkName;
        /** ShootSteady 60fps (v1.12, experimental). */
        public final boolean shootSteady60;

        public Settings(int durationMs, float x1, float y1,
                        float x2, float y2, String preset) {
            this(durationMs, x1, y1, x2, y2, preset, DEFAULT_EIS_ENABLED);
        }

        public Settings(int durationMs, float x1, float y1,
                        float x2, float y2, String preset,
                        boolean eisEnabled) {
            this(durationMs, x1, y1, x2, y2, preset, eisEnabled,
                    DEFAULT_LANGUAGE);
        }

        public Settings(int durationMs, float x1, float y1,
                        float x2, float y2, String preset,
                        boolean eisEnabled, String language) {
            this(durationMs, x1, y1, x2, y2, preset, eisEnabled,
                    language, 0L);
        }

        public Settings(int durationMs, float x1, float y1,
                        float x2, float y2, String preset,
                        boolean eisEnabled, String language, long version) {
            this(durationMs, x1, y1, x2, y2, preset, eisEnabled,
                    language, version, DEFAULT_WATERMARK_CUSTOM,
                    DEFAULT_WATERMARK_NAME);
        }

        public Settings(int durationMs, float x1, float y1,
                        float x2, float y2, String preset,
                        boolean eisEnabled, String language, long version,
                        boolean watermarkCustom, String watermarkName) {
            this(durationMs, x1, y1, x2, y2, preset, eisEnabled,
                    language, version, watermarkCustom, watermarkName,
                    DEFAULT_SHOOTSTEADY60);
        }

        public Settings(int durationMs, float x1, float y1,
                        float x2, float y2, String preset,
                        boolean eisEnabled, String language, long version,
                        boolean watermarkCustom, String watermarkName,
                        boolean shootSteady60) {
            this.durationMs = clampDuration(durationMs);
            this.x1 = clampX(x1);
            this.y1 = clampY(y1);
            this.x2 = clampX(x2);
            this.y2 = clampY(y2);
            this.preset = preset == null ? PRESET_CUSTOM : preset;
            this.eisEnabled = eisEnabled;
            this.language = language == null ? DEFAULT_LANGUAGE : language;
            this.version = version;
            this.watermarkCustom = watermarkCustom;
            this.watermarkName = watermarkName == null
                    ? DEFAULT_WATERMARK_NAME : watermarkName;
            this.shootSteady60 = shootSteady60;
        }

        public static Settings defaults() {
            return new Settings(DEFAULT_DURATION_MS,
                    DEFAULT_CURVE[0], DEFAULT_CURVE[1],
                    DEFAULT_CURVE[2], DEFAULT_CURVE[3], DEFAULT_PRESET,
                    DEFAULT_EIS_ENABLED, DEFAULT_LANGUAGE, 0L,
                    DEFAULT_WATERMARK_CUSTOM, DEFAULT_WATERMARK_NAME,
                    DEFAULT_SHOOTSTEADY60);
        }
    }

    public static int clampDuration(int ms) {
        if (ms < MIN_DURATION_MS) {
            return MIN_DURATION_MS;
        }
        if (ms > MAX_DURATION_MS) {
            return MAX_DURATION_MS;
        }
        return ms;
    }

    /** PathInterpolator requires x1/x2 in [0, 1]. */
    public static float clampX(float v) {
        if (v < 0f) {
            return 0f;
        }
        if (v > 1f) {
            return 1f;
        }
        return v;
    }

    /** y may overshoot for easing, but keep it sane. */
    public static float clampY(float v) {
        if (v < -1f) {
            return -1f;
        }
        if (v > 2f) {
            return 2f;
        }
        return v;
    }

    /** Standard easing values for a preset name. Returns null if unknown. */
    public static float[] presetCurve(String preset) {
        if (PRESET_LINEAR.equals(preset)) {
            return new float[]{0f, 0f, 1f, 1f};
        }
        if (PRESET_EASE_IN.equals(preset)) {
            return new float[]{0.42f, 0f, 1f, 1f};
        }
        if (PRESET_EASE_OUT.equals(preset)) {
            return new float[]{0f, 0f, 0.58f, 1f};
        }
        if (PRESET_EASE_IN_OUT.equals(preset)) {
            return new float[]{0.42f, 0f, 0.58f, 1f};
        }
        if (PRESET_GENTLE.equals(preset)) {
            return new float[]{0.25f, 0.1f, 0.25f, 1f};
        }
        return null;
    }

    /** Read the settings from the module's private SharedPreferences. */
    public static Settings load(Context ctx) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREFS_NAME, Context.MODE_PRIVATE);
            int ms = sp.getInt(KEY_DURATION, DEFAULT_DURATION_MS);
            float x1 = sp.getFloat(KEY_X1, DEFAULT_CURVE[0]);
            float y1 = sp.getFloat(KEY_Y1, DEFAULT_CURVE[1]);
            float x2 = sp.getFloat(KEY_X2, DEFAULT_CURVE[2]);
            float y2 = sp.getFloat(KEY_Y2, DEFAULT_CURVE[3]);
            String preset = sp.getString(KEY_PRESET, DEFAULT_PRESET);
            boolean eisEnabled = sp.getBoolean(KEY_EIS, DEFAULT_EIS_ENABLED);
            String language = sp.getString(KEY_LANGUAGE, DEFAULT_LANGUAGE);
            long version = sp.getLong(KEY_VERSION, 0L);
            boolean watermarkCustom = sp.getBoolean(
                    KEY_WATERMARK_CUSTOM, DEFAULT_WATERMARK_CUSTOM);
            String watermarkName = sp.getString(
                    KEY_WATERMARK_NAME, DEFAULT_WATERMARK_NAME);
            boolean shootSteady60 = sp.getBoolean(
                    KEY_SHOOTSTEADY60, DEFAULT_SHOOTSTEADY60);
            return new Settings(ms, x1, y1, x2, y2, preset, eisEnabled,
                    language, version, watermarkCustom, watermarkName,
                    shootSteady60);
        } catch (Throwable ignored) {
            return Settings.defaults();
        }
    }

    /**
     * Write the settings to the module's private SharedPreferences.
     *
     * v1.9: uses commit() (synchronous disk write) instead of apply().
     * apply() only updates the in-memory map and queues the disk write;
     * if the settings process is killed (this VM is OOM-prone) before
     * the queued write runs, the change is lost and the provider keeps
     * serving the old values — which is exactly the "settings don't
     * apply" symptom. commit() blocks until the data is on disk, so a
     * provider (re)started afterwards always reads the new values.
     * Every save also bumps the version stamp (for the hook's log) and
     * notifies the provider URI so a ContentObserver in the camera
     * process re-reads immediately.
     */
    public static void save(Context ctx, Settings s) {
        try {
            SharedPreferences sp = ctx.getSharedPreferences(
                    PREFS_NAME, Context.MODE_PRIVATE);
            long version = System.currentTimeMillis();
            sp.edit()
                    .putInt(KEY_DURATION, s.durationMs)
                    .putFloat(KEY_X1, s.x1)
                    .putFloat(KEY_Y1, s.y1)
                    .putFloat(KEY_X2, s.x2)
                    .putFloat(KEY_Y2, s.y2)
                    .putString(KEY_PRESET, s.preset)
                    .putBoolean(KEY_EIS, s.eisEnabled)
                    .putString(KEY_LANGUAGE, s.language)
                    .putLong(KEY_VERSION, version)
                    .putBoolean(KEY_WATERMARK_CUSTOM, s.watermarkCustom)
                    .putString(KEY_WATERMARK_NAME, s.watermarkName)
                    .putBoolean(KEY_SHOOTSTEADY60, s.shootSteady60)
                    .commit();
            try {
                ctx.getContentResolver().notifyChange(CONTENT_URI, null);
            } catch (Throwable ignored) {
            }
            // v1.11: the ContentProvider NEVER worked on-device (the
            // camera process cannot resolve it), so the settings are
            // ALSO written as JSON to shared storage — that is now the
            // primary transport the hook reads. The Settings object
            // passed in has version 0 (the stamp lives in prefs), so
            // rebuild it with the stamp we just saved.
            try {
                Settings stamped = new Settings(s.durationMs, s.x1, s.y1,
                        s.x2, s.y2, s.preset, s.eisEnabled, s.language,
                        version, s.watermarkCustom, s.watermarkName,
                        s.shootSteady60);
                sLastFileWrite = writeSettingsFile(ctx, stamped);
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    /** Result bitmask of the most recent writeSettingsFile() call
     *  (v1.11 — the UI uses it to prompt for all-files access when the
     *  public copy could not be written). */
    private static volatile int sLastFileWrite = 0;

    public static int lastFileWriteResult() {
        return sLastFileWrite;
    }
}
