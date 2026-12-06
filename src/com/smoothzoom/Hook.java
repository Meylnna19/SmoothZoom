package com.smoothzoom;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.app.Application;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.Toast;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * SmoothZoom — smooth animated 0.6x <-> 1x zoom-pill transitions in the stock
 * Mi Camera app (com.android.camera 6.0.001240.1), Photo mode (163) and
 * Video mode (162, pills only while NOT recording — the app itself blocks
 * pill taps during recording via isInteractive(), and the lens-switch
 * restart mid-recording would break the recording, so recording behaviour
 * is left completely stock).
 *
 * v1.6 adds EIS for 1080p 60fps video (see "EIS hooks" below): the stock
 * app gates EIS off at 1080p60 on this HyperOS 3 port because the HAL's
 * EIS_QUALITY_SUPPORTED list lacks the (1080p, 60) pair, even though the
 * hardware can do it (GCam and AOSP ROMs have EIS on at 1080p60). The EIS
 * part can be toggled off in the settings (default ON) without affecting
 * the zoom glide.
 *
 * v1.7 blocks the ultrawide switch at 1080p 60fps video (see "UW block"
 * below): the ultrawide (Sony IMX355) maxes out at 1080p30 even in GCam,
 * so at 1080p60 there is no 0.6x at all — a tap/drag to <1.0x would try to
 * switch to a lens that cannot record 60fps. The EIS 1080p60 hooks (v1.6)
 * are NOT touched by v1.7 — EIS stays ON.
 *
 * v1.9:
 *  - Settings that don't apply (curve + EIS toggle): the transport is
 *    made bulletproof — save() now uses commit() (synchronous disk
 *    write, so a killed settings process can't lose the change), every
 *    save bumps a version stamp (logged, so SmoothZoom.log proves
 *    whether a change reached the camera process), the hook registers
 *    a ContentObserver on the settings URI so a save re-reads
 *    IMMEDIATELY (push, not poll), and the refresh is synchronous on
 *    every read when the provider is known-warm (no 2 s staleness
 *    window). Plus the explicit "Terapkan / Apply" button the user
 *    asked for. As a safety net for the EIS toggle, VideoModule.
 *    getModuleDeviceParam() is also hooked: the recording session
 *    reads its EIS flag from there, so the toggle is forced onto the
 *    value the session actually uses (1080p60, wide lens only).
 *  - Video 1080p30 lens switch still broken in v1.8: the stock-path
 *    fix didn't take effect. Two more gates are now bypassed (only
 *    when NOT recording): VideoModule.isCameraSwitchingDuringZooming-
 *    Allowed() is forced true for Video mode, and VideoModule$k.N5's
 *    extra gate is bypassed by invoking the superclass z9.i.N5
 *    directly for boundary-crossing targets. The Video boundary check
 *    in Zh/gi no longer trusts f3203w for the to-UW direction — any
 *    target < 1.0x in Video mode is a lens switch, passed to stock.
 *  - Recording pills (new): the pill buttons stay VISIBLE during
 *    recording (bd()/hideZoomButton is skipped while recording in
 *    Video mode) and pill taps WORK during recording for DIGITAL zoom
 *    (isInteractive() is forced true for Video mode while recording).
 *    The dial keeps working as before. Lens SWITCHING during
 *    recording stays BLOCKED (gi/fi/Zh/b0 block any boundary-crossing
 *    target while recording — a module restart mid-recording would
 *    break the recording).
 *
 * v1.12 (EXPERIMENTAL — ShootSteady 60fps): ShootSteady is "super_eis"
 *    internally (com.android.camera.data.data.f0.P(mode) is true when it
 *    is on). Enabling it ALWAYS drops the video to 30fps: c1.v0.p()
 *    (the video-profile builder) hard-codes the ShootSteady profile's
 *    fps range to 30-30 (f905e=30 min, f904d=30 max on the c1.s2$a
 *    QualityLimit). This is an APP gate, not hardware — the same kind
 *    of gate v1.6 bypassed for EIS 1080p60. The new hook (hookV0P,
 *    after-hook on c1.v0.p) widens ONLY the max fps to 60 when the
 *    toggle is on AND f0.P(mode) confirms ShootSteady is on for this
 *    mode AND the profile was actually pinned to 30 — the range
 *    becomes 30-60 and the user's selected 60fps is permitted. Min
 *    fps stays 30 (never pinned 60-60). Whether the HAL accepts 60fps
 *    in the ShootSteady crop mode (quality 1792/1536) is UNTESTED —
 *    it may work, fall back to 30, or fail; the toggle defaults OFF
 *    and the hook fails soft (never crashes the camera). Field-name
 *    robustness (v1.10/v1.11 lesson): if the decompiled field names
 *    f904d/f905e do not exist on-device, the hook falls back to
 *    scanning the QualityLimit's declared int fields and widening the
 *    first 30-valued one (declaration order puts max fps before min
 *    fps), gated on the super-EIS size shape (1536/1792).
 *
 * v1.11 (from the on-device SmoothZoom.log — the ground truth):
 *  - Settings NEVER reached the camera: the log shows "Failed to find
 *    provider com.smoothzoom.settings for user 0" 631x — the
 *    ContentProvider NEVER worked on this ROM even though it is
 *    correctly declared. The transport is REPLACED: the settings app
 *    writes the full settings as JSON to /sdcard/SmoothZoom/
 *    settings.json (public, needs MANAGE_EXTERNAL_STORAGE) and to its
 *    own external files dir; the hook reads the file directly (mtime
 *    check + re-parse on change) and logs "settings applied: …
 *    version=…". The provider is kept only as a fallback, and once it
 *    proves dead (SecurityException) it is never retried in that
 *    process — the old code retried the observer registration on
 *    every tap and spammed the log.
 *  - The Zh hook was broken (no glide): "NoSuchFieldException:
 *    f3203w" 2644x, "f3199r0" 203x. The decompiled APK HAS those
 *    fields, but the ROM's camera build renamed them (R8 sequential
 *    names shift between builds). The module now TRACKS the current
 *    ratio + last action itself from fi/gi/Zh/Wh/b0 arguments and the
 *    animator's per-frame values, and only consults the fields as a
 *    first attempt. New hook: Wh(int, int) (pill onClick — its 2nd
 *    arg IS the action) records the action.
 *  - v1.10's findSpecial + ba/z.q never ran: ZERO log lines, not even
 *    a failure — because setup-time slog() was silently DROPPED
 *    (appContext() is null at inject time, so flog() returned early).
 *    Early log lines are now BUFFERED and flushed once the file is
 *    ready, so the next log proves which hooks installed. findSpecial
 *    now uses MethodHandles.privateLookupIn(k) (lookup class IS k, so
 *    the special-caller check passes) with a plain-lookup fallback.
 *    ba/z.q logs its first firing. The toast is now MAIN-PROCESS-ONLY
 *    (process name == com.android.camera via Application.
 *    getProcessName(), /proc/self/cmdline fallback): the camera runs
 *    in several processes and each showed its own "SmoothZoom loaded"
 *    toast (v1.10 spam). The file log is NOT gated — it is written in
 *    every process.
 *
 * v1.8 background (kept): in VIDEO mode at 1080p 30fps the 1x<->0.6x
 * lens switch stopped working. Root cause: the Zh() safety net
 * suppressed the stock Zh() call for a pill tap and replaced it with
 * a custom glide through u1.C1() per frame. In Photo mode that glide
 * still triggers the lens-switch restart, but in Video mode the
 * per-frame C1 values never trigger VideoModule's switch path — so
 * the switch never happened. Fix: in Video mode, a pill tap (Zh) or
 * glide (fi) whose target CROSSES the 1.0x boundary is a lens switch,
 * not a glide — let the stock call run exactly as stock (Zh passes
 * through; fi cancels W and applies the final ratio directly via
 * u1.C1, the stock Zh equivalent). Same-side targets (digital zoom)
 * still glide.
 *
 * UW block (v1.7, in fi/gi/Zh + ZoomManager.b0):
 *  - fi(float from, float to) / gi(float target, int action): before-hook
 *    blocks the glide to a target < 1.0x when Video (162) + 1080p + 60fps.
 *  - Zh(float, int): same block, for direct pill taps AND per-frame glide
 *    frames (safety net if a glide somehow started).
 *  - b0(float, int) (ZoomManager.onZoomingActionUpdate): the dial drag
 *    streams values through here, bypassing the fragment — block any value
 *    < 1.0x at 1080p60 video (no toast, a drag would spam it).
 *  Blocked taps show a short toast ("Ultrawide mentok 1080p 30fps",
 *  rate-limited to one per 2 s). The manual lens menu (u1.eg) is NOT
 *  covered — it selects a lens by name, not by ratio (obscure path).
 *  Quality/fps come from the app's own settings layer:
 *  n.s(cameraId, 162) (quality; 6 = 1080p) and d0.i(cameraId) (fps;
 *  0 = 30). Cached for 2 s; any read failure -> don't block (fail-soft).
 *  The stock app does NOT filter the 0.6x pill out at 1080p60: the pill
 *  list comes from a static per-mode array (f0.l() -> g1.i1.f5438e) and
 *  Wh() has no quality/fps check, so the hook is the fix, not a net.
 *
 * Why the pill jumps (from decompiling the APK):
 *  - gi(float, int) builds a ValueAnimator whose duration is the mapped spline
 *    delta in ms (tens of ms) -> imperceptible, looks instant.
 *  - fi(float, float) uses animator W, but its update listener (y4.p) applies
 *    the FINAL ratio on the first frame whenever duration != 0 -> instant jump.
 *  - The lens switch itself is a module restart (ResetType 128 + blur), so a
 *    small cut exactly at the 1.0x boundary remains. Truly seamless switching
 *    needs HAL SAT, which this ROM does not expose.
 *
 * Hooks (all in FragmentDualCameraAdjust):
 *  1. gi()  -> after-hook sets animator Y duration + interpolator from the
 *     user's settings. The stock per-frame listener (y4.d) interpolates.
 *  2. fi()  -> after-hook configures animator W (duration + interpolating
 *     update listener) via configureW(). The stock AnimatorListener
 *     (y4.q: Vh/C4/f3203w bookkeeping) is left attached.
 *  3. provideAnimateElement() -> after-hook re-applies configureW(). The app
 *     re-runs this whenever a preview frame becomes available (right after
 *     the app opens) and on every module (re)setup; each run resets W to
 *     the stock listener + 150/0/100 ms duration, which undid our fi fix
 *     on the FIRST tap after opening. Re-applying here is the first-tap
 *     fix; the fi after-hook stays as a fallback.
 *  4. Zh()  -> safety net for the direct-instant path. Only intercepts
 *     pill-tap callers (Wh/Xh); per-frame calls pass through untouched.
 *     Drives its own glide calling v7.u1.a().C1() per frame.
 *
 * Duration + easing curve come from the user's settings (SettingsActivity),
 * read cross-process from the shared settings JSON file
 * (/sdcard/SmoothZoom/settings.json; the ContentProvider transport is
 * kept only as a fallback — it never resolved on this ROM).
 * Cached, refreshed in the background when stale; defaults are 300 ms and
 * the "Lembut" curve (0.25, 0.1, 0.25, 1.0) if the provider is unreachable.
 *
 * EIS hooks (v1.6, in ba.d — VideoModule.isEisOn's own gate):
 *  - G0(int quality, int fps, ba.c caps) ("isCurrentQualitySupportEis"):
 *    returns true ONLY for (quality=6 [CamcorderProfile.QUALITY_1080P],
 *    fps=60). At 60fps isEisOn returns true iff G0(quality, 60) or the
 *    fallback s0() || p0(quality). Every other (quality, fps) passes
 *    through to the original vendor-list check, so 4K/8K/120fps/HDR/
 *    slow-mo behaviour is untouched.
 *  - p0(int quality, ba.c caps) ("is1080p60FpsEISSupported", the fallback):
 *    returns true ONLY for quality=6. Covers the fallback path.
 *  If the port's HAL ignores the app's EIS request at 1080p60 anyway, the
 *  video simply records unstabilized (harmless) — that would mean the
 *  vendor list itself needs fixing, out of app-level scope.
 *
 * Known limit, honest: 1x -> 0.6x cannot glide smoothly at app level. The
 * wide lens cannot display below 1.0x, so reaching 0.6x requires the
 * module restart (hard cut); the restart's blur is already on
 * (mg.a.d sets it for modes != 204). 5x -> 0.6x and 0.6x -> 1x look smooth
 * because most of their glide happens on one lens before the cut.
 *
 * Everything is fail-soft: any missing hook point is logged and skipped,
 * the camera app is never crashed by this module.
 */
public class Hook extends XposedModule {

    private static final String TAG = "SmoothZoom";
    private static final String CAMERA_PKG = "com.android.camera";
    private static final String FRAG_CLASS =
            "com.android.camera.fragment.dual.FragmentDualCameraAdjust";
    private static final String U1_CLASS = "v7.u1";

    private static final int MODE_PHOTO = 163; // Camera2Module
    private static final int MODE_VIDEO = 162; // VideoModule

    /** CamcorderProfile.QUALITY_1080P (v1.6 EIS hooks). */
    private static final int QUALITY_1080P = 6;
    private static final int FPS_30 = 30;
    private static final int FPS_60 = 60;
    /** ShootSteady 60fps (v1.12): video-profile builder + QualityLimit
     *  + super-EIS state check. */
    private static final String V0_CLASS = "c1.v0";
    private static final String S2A_CLASS = "c1.s2$a";
    private static final String F0_CLASS = "com.android.camera.data.data.f0";
    private static final String D_CLASS = "ba.d";
    private static final String C_CLASS = "ba.c";
    /** Capture-request builder (v1.10 EIS timing): ba.z.q() applies the
     *  stabilization mode from ba.w.I0 when a capture request is built. */
    private static final String Z_CLASS = "ba.z";
    private static final String W_CLASS = "ba.w";
    /** Device-info config (v1.10 custom watermark): ic.b.x() returns
     *  u()[1], the device/product name rendered in the Leica watermark. */
    private static final String IC_B_CLASS = "ic.b";
    /** VideoModule + its ZoomManager subclass (v1.9 lens-switch gates). */
    private static final String VIDEO_MODULE_CLASS =
            "com.android.camera.module.VideoModule";
    private static final String VIDEO_MODULE_K_CLASS =
            "com.android.camera.module.VideoModule$k";

    /** Currently running custom glide from the Zh() safety net, if any. */
    private static ValueAnimator sGlide;

    /** The module instance for this process (framework log needs an instance). */
    private static Hook sInstance;

    /** Public no-arg constructor: the framework instantiates the entry class
     *  with it and attaches the XposedInterface itself. */
    public Hook() {
        super();
        sInstance = this;
    }

    // ---- toast: exactly once per camera process (v1.5: was shown twice,
    // immediate + 3s-delayed retry, which read as spam) ----
    private static volatile boolean sToastShown = false;

    /** v1.10: only set the "shown" guard when the toast was ACTUALLY
     *  posted. Before v1.10 the guard was set first and toast() could
     *  silently no-op (appContext() null at inject time), so the
     *  immediate attempt consumed the guard and the 3 s retry was
     *  blocked — no toast ever appeared. */
    private static void toastOnce(final String text) {
        if (sToastShown) {
            return;
        }
        if (toast(text)) {
            sToastShown = true;
        }
    }

    /** Framework log + file mirror. Static so hook callbacks (incl. the
     *  static glide listener) can use it. */
    private static void slog(String msg) {
        try {
            Hook h = sInstance;
            if (h != null) {
                h.log(Log.INFO, TAG, msg);
            }
        } catch (Throwable ignored) {
        }
        flog(msg);
    }

    /** Mirror every log line to files the user can read without logcat:
     *  <camera external files>/SmoothZoom.log and <camera internal files>/SmoothZoom.log
     *
     *  v1.11: lines logged BEFORE the Application exists (all of
     *  onPackageLoaded — hook install success/failure, findSpecial
     *  resolution, "ba.z.q hooked") used to be silently DROPPED because
     *  flog() returned early when appContext() was null. That is why
     *  v1.10's log had zero "findSpecial"/"ba.z.q hooked" lines even
     *  though the module loaded: the setup diagnostics never reached
     *  the file. Now early lines are BUFFERED in memory (capped) and
     *  flushed to the file the moment the paths are initialised, so
     *  the next log proves exactly which hooks installed. */
    private static String sLogFileExt;
    private static String sLogFileInt;
    private static final List<String> sEarlyLog = new ArrayList<>();
    private static final int EARLY_LOG_MAX = 400;

    private static void flog(String msg) {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date());
        String line = ts + " " + msg;
        try {
            if (sLogFileExt == null && sLogFileInt == null) {
                Context app = appContext();
                if (app == null) {
                    synchronized (sEarlyLog) {
                        if (sEarlyLog.size() < EARLY_LOG_MAX) {
                            sEarlyLog.add(line);
                        }
                    }
                    return; // buffered; flushed once the file is ready
                }
                java.io.File ext = app.getExternalFilesDir(null);
                if (ext != null) {
                    sLogFileExt = new java.io.File(ext, "SmoothZoom.log").getAbsolutePath();
                }
                java.io.File in = app.getFilesDir();
                if (in != null) {
                    sLogFileInt = new java.io.File(in, "SmoothZoom.log").getAbsolutePath();
                }
                if (sLogFileExt == null && sLogFileInt == null) {
                    synchronized (sEarlyLog) {
                        if (sEarlyLog.size() < EARLY_LOG_MAX) {
                            sEarlyLog.add(line);
                        }
                    }
                    return;
                }
                // Flush everything buffered during early process start.
                synchronized (sEarlyLog) {
                    for (String l : sEarlyLog) {
                        writeLogLine(l);
                    }
                    sEarlyLog.clear();
                }
            }
            writeLogLine(line);
        } catch (Throwable ignored) {
        }
    }

    /** Append one already-formatted line to both log files. */
    private static void writeLogLine(String line) {
        try {
            if (sLogFileExt != null) {
                BufferedWriter w = new BufferedWriter(new FileWriter(sLogFileExt, true));
                w.write(line);
                w.newLine();
                w.close();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (sLogFileInt != null) {
                BufferedWriter w = new BufferedWriter(new FileWriter(sLogFileInt, true));
                w.write(line);
                w.newLine();
                w.close();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Current process name (cached). The camera app runs in MULTIPLE
     *  processes, so a per-process static guard cannot stop the toast
     *  from appearing once per process (v1.4 "shows twice", v1.10
     *  spam). Only the MAIN process (name == "com.android.camera")
     *  may show a toast. The file log is NOT gated — it is written in
     *  every process. */
    private static volatile String sProcessName;
    private static volatile Boolean sIsMainProcess;

    private static String processName() {
        String cached = sProcessName;
        if (cached != null) {
            return cached;
        }
        String name = null;
        try {
            name = Application.getProcessName();
        } catch (Throwable ignored) {
        }
        if (name == null || name.isEmpty()) {
            // Fallback for API < 28: /proc/self/cmdline.
            try {
                FileInputStream fis = new FileInputStream("/proc/self/cmdline");
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[256];
                int n;
                while ((n = fis.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                fis.close();
                String raw = new String(bos.toByteArray(), "UTF-8");
                int nul = raw.indexOf('\0');
                name = nul >= 0 ? raw.substring(0, nul) : raw;
                name = name.trim();
            } catch (Throwable ignored) {
            }
        }
        if (name == null) {
            name = "";
        }
        sProcessName = name;
        return name;
    }

    /** True only in the camera's main process. If the name cannot be
     *  determined at all, default to true so the load indicator is
     *  not lost on an exotic ROM (the spam case needs a KNOWN
     *  non-main process name). */
    private static boolean isMainProcess() {
        Boolean cached = sIsMainProcess;
        if (cached != null) {
            return cached.booleanValue();
        }
        String name = processName();
        boolean main = name.isEmpty() || CAMERA_PKG.equals(name);
        sIsMainProcess = main;
        return main;
    }

    /** Visible proof the module runs inside the camera app. Returns
     *  true only when the toast was actually posted to the main-thread
     *  Handler (v1.10 — toastOnce() relies on this so a failed early
     *  attempt does not consume the once-per-process guard).
     *  v1.11: no toast outside the main process (the camera runs in
     *  several processes; each used to show its own toast). */
    private static boolean toast(final String text) {
        try {
            if (!isMainProcess()) {
                return false;
            }
            Context app = appContext();
            if (app == null) {
                return false;
            }
            final Context ctx = app;
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(ctx, text, Toast.LENGTH_LONG).show();
                }
            });
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** The camera app's Application context (may be null very early). */
    private static volatile Context sAppContext;

    private static Context appContext() {
        Context cached = sAppContext;
        if (cached != null) {
            return cached;
        }
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                sAppContext = (Context) app;
                return sAppContext;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ---- settings (v1.11: cross-process via the shared settings JSON
    // file; the ContentProvider is only a fallback — it never resolved
    // on this ROM) ----
    // Cached copy; refreshed in the background when stale so a pill tap
    // never blocks on a binder call. Defaults = 300 ms + Lembut curve.
    private static volatile int sDurationMs = SettingsStore.DEFAULT_DURATION_MS;
    private static volatile float sX1 = SettingsStore.DEFAULT_CURVE[0];
    private static volatile float sY1 = SettingsStore.DEFAULT_CURVE[1];
    private static volatile float sX2 = SettingsStore.DEFAULT_CURVE[2];
    private static volatile float sY2 = SettingsStore.DEFAULT_CURVE[3];
    private static volatile boolean sEisEnabled =
            SettingsStore.DEFAULT_EIS_ENABLED;
    /** ShootSteady 60fps toggle (v1.12, experimental): default OFF. */
    private static volatile boolean sShootSteady60 =
            SettingsStore.DEFAULT_SHOOTSTEADY60;
    /** UI language for hook toasts (v1.8): "id" (default) or "en". */
    private static volatile String sLanguage = SettingsStore.DEFAULT_LANGUAGE;
    /** Custom Leica watermark (v1.10): toggle + free-text device name. */
    private static volatile boolean sWatermarkCustom =
            SettingsStore.DEFAULT_WATERMARK_CUSTOM;
    private static volatile String sWatermarkName =
            SettingsStore.DEFAULT_WATERMARK_NAME;
    private static volatile long sSettingsAt = 0;
    private static volatile boolean sRefreshing = false;
    private static final long SETTINGS_STALE_MS = 2000;
    /** Last settings version stamp seen (v1.9 — from the provider's
     *  "version" column). Logged on every change so SmoothZoom.log
     *  proves whether a save reached the camera process. */
    private static volatile long sSettingsVersion = -1;
    /** True once a ContentObserver is registered on the settings URI
     *  (v1.9 — push-based instant refresh, so a save re-reads
     *  immediately instead of waiting for the next glide). */
    private static volatile boolean sSettingsObserverRegistered = false;
    /** v1.11: the ContentProvider NEVER resolved on this ROM
     *  ("Failed to find provider com.smoothzoom.settings for user 0",
     *  631x in the log). Once a SecurityException proves it dead in
     *  this process, never retry the provider path again — the file
     *  transport (below) is primary, and retrying only spams the log. */
    private static volatile boolean sProviderDead = false;
    private static volatile boolean sProviderDeadLogged = false;
    /** v1.11: last-modified of the settings file we applied, so a
     *  re-read only re-parses when the file actually changed. */
    private static volatile long sSettingsFileMtime = -1;
    /** v1.11: last time a "settings file missing" line was logged
     *  (rate-limited so a missing file does not spam every tap). */
    private static volatile long sSettingsFileMissingLoggedAt = 0;
    private static final long SETTINGS_FILE_MISSING_LOG_MS = 30000;
    /** Cached FragmentDualCameraAdjust.Sh() method (isRecording) — v1.9. */
    private static volatile Method sShMethod = null;
    /** Last ratio seen through ZoomManager.b0 (v1.9 — dial boundary
     *  check during recording). */
    private static volatile float sLastB0Ratio = 1.0f;
    /** Last time the "can't switch lens while recording" toast fired
     *  (v1.9 — rate-limited like the UW toast). */
    private static volatile long sLastRecToastAt = 0;

    private static boolean isEnglish() {
        maybeRefreshSettings();
        return SettingsStore.LANG_EN.equals(sLanguage);
    }

    /** v1.11 FILE TRANSPORT (primary). Read the settings JSON the
     *  settings app writes to shared storage — no provider resolution
     *  involved, so the "Failed to find provider" error cannot occur.
     *  Tries the public copy (/sdcard/SmoothZoom/settings.json) then
     *  the app-external copy, and takes whichever is NEWER (both carry
     *  the same version stamp when the save wrote both). Returns null
     *  when neither file exists or parses. A missing file is logged
     *  at most once per 30 s so a first-run camera (no settings saved
     *  yet) does not spam the log on every tap. */
    private static SettingsStore.Settings readSettingsFile() {
        File pub = SettingsStore.getPublicSettingsFile();
        File appExt = SettingsStore.getAppExternalSettingsFileNoCtx();
        SettingsStore.Settings best = null;
        long bestMtime = -1;
        String bestPath = null;
        File[] candidates = new File[]{pub, appExt};
        for (File f : candidates) {
            try {
                if (f == null || !f.exists()) {
                    continue;
                }
                long mt = f.lastModified();
                if (mt <= sSettingsFileMtime) {
                    continue; // already applied; cache is current
                }
                String json = readFileUtf8(f);
                if (json == null) {
                    continue;
                }
                SettingsStore.Settings s = SettingsStore.fromJson(json);
                if (s != null && mt > bestMtime) {
                    best = s;
                    bestMtime = mt;
                    bestPath = f.getAbsolutePath();
                }
            } catch (Throwable ignored) {
            }
        }
        if (best != null) {
            sSettingsFileMtime = bestMtime;
            return best;
        }
        long now = System.currentTimeMillis();
        if (now - sSettingsFileMissingLoggedAt > SETTINGS_FILE_MISSING_LOG_MS) {
            sSettingsFileMissingLoggedAt = now;
            slog("settings file not found (open the SmoothZoom app once "
                    + "and tap Terapkan so it writes "
                    + pub.getAbsolutePath() + ")");
        }
        return null;
    }

    private static String readFileUtf8(File f) {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** File-first settings load: the JSON file if present, else the
     *  provider (kept only as a fallback for a ROM where it works).
     *  Applies + logs "settings applied: … version=…" on change. */
    private static SettingsStore.Settings loadSettings() {
        SettingsStore.Settings s = readSettingsFile();
        if (s != null) {
            return s;
        }
        if (sProviderDead) {
            return null;
        }
        try {
            Context ctx = appContext();
            if (ctx != null) {
                return querySettings(ctx);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Synchronous provider query; null on any failure (caller keeps cache). */
    private static SettingsStore.Settings querySettings(Context ctx) {
        if (ctx == null) {
            return null;
        }
        Cursor c = null;
        try {
            ContentResolver cr = ctx.getContentResolver();
            c = cr.query(SettingsStore.CONTENT_URI, null, null, null, null);
            if (c == null || !c.moveToFirst()) {
                return null;
            }
            int ms = c.getInt(c.getColumnIndex("duration_ms"));
            float x1 = c.getFloat(c.getColumnIndex("x1"));
            float y1 = c.getFloat(c.getColumnIndex("y1"));
            float x2 = c.getFloat(c.getColumnIndex("x2"));
            float y2 = c.getFloat(c.getColumnIndex("y2"));
            String preset = c.getString(c.getColumnIndex("preset"));
            boolean eisEnabled = true;
            try {
                int eisCol = c.getColumnIndex("eis_enabled");
                if (eisCol >= 0) {
                    eisEnabled = c.getInt(eisCol) != 0;
                }
            } catch (Throwable ignored) {
            }
            String language = SettingsStore.DEFAULT_LANGUAGE;
            try {
                int langCol = c.getColumnIndex("language");
                if (langCol >= 0) {
                    String v = c.getString(langCol);
                    if (v != null) {
                        language = v;
                    }
                }
            } catch (Throwable ignored) {
            }
            // v1.9: save stamp — lets the hook log whether a change
            // actually reached the camera process (diagnosability).
            long version = 0L;
            try {
                int verCol = c.getColumnIndex("version");
                if (verCol >= 0) {
                    version = c.getLong(verCol);
                }
            } catch (Throwable ignored) {
            }
            // v1.10: custom Leica watermark (toggle + free-text name).
            boolean watermarkCustom = SettingsStore.DEFAULT_WATERMARK_CUSTOM;
            String watermarkName = SettingsStore.DEFAULT_WATERMARK_NAME;
            try {
                int wmCol = c.getColumnIndex("watermark_custom");
                if (wmCol >= 0) {
                    watermarkCustom = c.getInt(wmCol) != 0;
                }
            } catch (Throwable ignored) {
            }
            try {
                int wmNameCol = c.getColumnIndex("watermark_name");
                if (wmNameCol >= 0) {
                    String v = c.getString(wmNameCol);
                    if (v != null) {
                        watermarkName = v;
                    }
                }
            } catch (Throwable ignored) {
            }
            return new SettingsStore.Settings(ms, x1, y1, x2, y2, preset,
                    eisEnabled, language, version,
                    watermarkCustom, watermarkName);
        } catch (Throwable t) {
            // v1.11: on this ROM the provider can never be resolved
            // ("Failed to find provider com.smoothzoom.settings").
            // Remember it once per process instead of paying a binder
            // call + a log line on every tap; the file transport is
            // primary anyway.
            if (t instanceof SecurityException
                    || (t.toString() != null
                            && t.toString().contains("Failed to find provider"))) {
                sProviderDead = true;
                if (!sProviderDeadLogged) {
                    sProviderDeadLogged = true;
                    slog("settings provider unreachable on this ROM "
                            + "(Failed to find provider) — using the "
                            + "settings file instead");
                }
            }
            return null;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void applySettings(SettingsStore.Settings s) {
        if (s == null) {
            return;
        }
        boolean changed = s.version != sSettingsVersion
                || s.durationMs != sDurationMs || s.eisEnabled != sEisEnabled
                || s.shootSteady60 != sShootSteady60
                || s.x1 != sX1 || s.y1 != sY1 || s.x2 != sX2 || s.y2 != sY2
                || !s.language.equals(sLanguage)
                || s.watermarkCustom != sWatermarkCustom
                || !s.watermarkName.equals(sWatermarkName);
        sDurationMs = s.durationMs;
        sX1 = s.x1;
        sY1 = s.y1;
        sX2 = s.x2;
        sY2 = s.y2;
        sEisEnabled = s.eisEnabled;
        sShootSteady60 = s.shootSteady60;
        sLanguage = s.language;
        sWatermarkCustom = s.watermarkCustom;
        sWatermarkName = s.watermarkName;
        sSettingsVersion = s.version;
        sSettingsAt = System.currentTimeMillis();
        // v1.9: log every real change (with the version stamp) so the
        // user can prove from SmoothZoom.log that a save reached the
        // camera process — and so a missing line proves it didn't.
        if (changed) {
            slog("settings applied: " + s.durationMs + "ms ("
                    + s.x1 + "," + s.y1 + "," + s.x2 + "," + s.y2
                    + ") preset=" + s.preset + " eis=" + s.eisEnabled
                    + " ss60=" + s.shootSteady60
                    + " lang=" + s.language + " version=" + s.version
                    + " watermark=" + s.watermarkCustom + " name="
                    + s.watermarkName);
        }
    }

    /** Custom watermark device name from the settings, or null to use
     *  the stock name (v1.10). Only non-empty when the custom-watermark
     *  toggle is on and a name was typed. */
    private static String getWatermarkName() {
        maybeRefreshSettings();
        if (!sWatermarkCustom) {
            return null;
        }
        String name = sWatermarkName == null ? "" : sWatermarkName.trim();
        return name.isEmpty() ? null : name;
    }

    /** Push-based settings refresh (v1.9). Registers a ContentObserver
     *  on the settings URI so a save in the settings UI re-reads
     *  IMMEDIATELY instead of waiting for the next glide's staleness
     *  check. The settings Activity already calls notifyChange() on
     *  every save — before v1.9 nobody was listening. Idempotent; safe
     *  to call on every pill tap (returns immediately once registered
     *  or while the Application context is still null). */
    private static void registerSettingsObserver() {
        if (sSettingsObserverRegistered || sProviderDead) {
            return;
        }
        try {
            Context ctx = appContext();
            if (ctx == null) {
                return;
            }
            sSettingsObserverRegistered = true;
            ctx.getContentResolver().registerContentObserver(
                    SettingsStore.CONTENT_URI, false,
                    new ContentObserver(new Handler(Looper.getMainLooper())) {
                        @Override
                        public void onChange(boolean selfChange) {
                            try {
                                Context c2 = appContext();
                                if (c2 != null) {
                                    SettingsStore.Settings s = querySettings(c2);
                                    if (s != null) {
                                        applySettings(s);
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            slog("settings observer registered");
        } catch (Throwable t) {
            // v1.11: registering an observer on an unresolvable
            // provider throws SecurityException on this ROM — and the
            // old code retried it on EVERY tap (631x in the log).
            // Mark the provider dead once and never retry; the file
            // transport polls on every settings read instead.
            sSettingsObserverRegistered = true; // do not retry
            if (t instanceof SecurityException
                    || (t.toString() != null
                            && t.toString().contains("Failed to find provider"))) {
                sProviderDead = true;
                if (!sProviderDeadLogged) {
                    sProviderDeadLogged = true;
                    slog("settings observer failed: provider unreachable "
                            + "on this ROM — using the settings file instead");
                }
            } else {
                slog("settings observer failed: " + t);
            }
        }
    }

    /** Background refresh; never blocks a tap. Retries until the Application
     *  context exists (it is null very early in process start).
     *  v1.11: file-first (loadSettings) — the provider is only a fallback
     *  and is dead on this ROM. */
    private static void refreshSettingsAsync() {
        if (sRefreshing) {
            return;
        }
        sRefreshing = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    for (int i = 0; i < 20; i++) {
                        SettingsStore.Settings s = loadSettings();
                        if (s != null) {
                            applySettings(s);
                            slog("settings loaded: " + s.durationMs
                                    + "ms (" + s.x1 + "," + s.y1 + ","
                                    + s.x2 + "," + s.y2 + ") preset="
                                    + s.preset);
                            return;
                        }
                        try {
                            Thread.sleep(500);
                        } catch (InterruptedException ignored) {
                            return;
                        }
                    }
                    slog("settings load: no settings file and provider "
                            + "unreachable, using defaults");
                } finally {
                    sRefreshing = false;
                }
            }
        }, "SmoothZoom-settings").start();
    }

    /** Kick off a refresh when the cache is stale. v1.8: if the provider
     *  is known-warm (we have loaded settings before in this process),
     *  refresh SYNCHRONOUSLY so a curve/speed change takes effect on the
     *  very next tap instead of one tap later. v1.9: the 2 s staleness
     *  gate is DROPPED for the warm path — the query is a local binder
     *  call to an already-running provider process (fast), and the gate
     *  was the second half of the "settings don't apply" bug: a change
     *  made within 2 s of the last load was silently ignored on the
     *  next tap. (The ContentObserver above makes this mostly a
     *  fallback; the sync query is the belt to its braces.) If the
     *  query fails we fall back to the async refresh as before. */
    private static void maybeRefreshSettings() {
        registerSettingsObserver();
        // v1.11: the settings FILE is read on every call when the
        // cache is stale (a plain file read — cheap, no binder call),
        // so a save in the settings app takes effect on the very next
        // tap. The provider is only a fallback inside loadSettings().
        try {
            SettingsStore.Settings s = loadSettings();
            if (s != null) {
                applySettings(s);
                return;
            }
        } catch (Throwable ignored) {
        }
        if (System.currentTimeMillis() - sSettingsAt > SETTINGS_STALE_MS) {
            refreshSettingsAsync();
        }
    }

    private static int getDurationMs() {
        maybeRefreshSettings();
        return sDurationMs;
    }

    /** EIS 1080p60 toggle from the settings (default ON). */
    private static boolean isEisEnabled() {
        maybeRefreshSettings();
        return sEisEnabled;
    }

    /** ShootSteady 60fps toggle from the settings (v1.12, default OFF). */
    private static boolean isShootSteady60Enabled() {
        maybeRefreshSettings();
        return sShootSteady60;
    }

    /** The glide easing from the settings; Linear on any failure. */
    private static TimeInterpolator getInterpolator() {
        maybeRefreshSettings();
        try {
            return new PathInterpolator(
                    SettingsStore.clampX(sX1), SettingsStore.clampY(sY1),
                    SettingsStore.clampX(sX2), SettingsStore.clampY(sY2));
        } catch (Throwable ignored) {
            return new LinearInterpolator();
        }
    }

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        slog("onModuleLoaded: proc=" + param.getProcessName()
                + " systemServer=" + param.isSystemServer());
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        // Log BEFORE the package check — reveals every package we load into.
        slog("onPackageLoaded: pkg=" + param.getPackageName()
                + " first=" + param.isFirstPackage());
        if (!CAMERA_PKG.equals(param.getPackageName())) {
            return;
        }
        final ClassLoader cl = param.getDefaultClassLoader();
        slog("loaded in " + param.getPackageName() + ", installing hooks");
        // v1.11: log the process name — the toast is main-process-only,
        // and this line proves which process this log belongs to.
        slog("process: " + processName()
                + " (main=" + isMainProcess() + ")");
        try {
            hookGi(cl);
        } catch (Throwable t) {
            slog("gi hook failed: " + t);
        }
        try {
            hookFi(cl);
        } catch (Throwable t) {
            slog("fi hook failed: " + t);
        }
        try {
            hookProvideAnimateElement(cl);
        } catch (Throwable t) {
            slog("provideAnimateElement hook failed: " + t);
        }
        try {
            hookZh(cl);
        } catch (Throwable t) {
            slog("Zh hook failed: " + t);
        }
        try {
            hookWh(cl);
        } catch (Throwable t) {
            slog("Wh hook failed: " + t);
        }
        try {
            hookB0(cl);
        } catch (Throwable t) {
            slog("b0 hook failed: " + t);
        }
        try {
            hookG0(cl);
        } catch (Throwable t) {
            slog("G0 hook failed: " + t);
        }
        try {
            hookP0(cl);
        } catch (Throwable t) {
            slog("p0 hook failed: " + t);
        }
        // v1.12: ShootSteady 60fps (experimental).
        try {
            hookV0P(cl);
        } catch (Throwable t) {
            slog("v0.p hook failed: " + t);
        }
        // v1.9: Video 1080p30 lens-switch gates.
        try {
            hookIsCameraSwitchingDuringZoomingAllowed(cl);
        } catch (Throwable t) {
            slog("isCameraSwitchingDuringZoomingAllowed hook failed: " + t);
        }
        try {
            hookVideoN5(cl);
        } catch (Throwable t) {
            slog("VideoModule$k.N5 hook failed: " + t);
        }
        // v1.9: EIS toggle safety net.
        try {
            hookGetModuleDeviceParam(cl);
        } catch (Throwable t) {
            slog("getModuleDeviceParam hook failed: " + t);
        }
        // v1.10: EIS toggle timing (ba.z.q forces I0 off at request
        // build time) + custom Leica watermark device name (ic.b.x).
        try {
            hookCaptureRequestEis(cl);
        } catch (Throwable t) {
            slog("ba.z.q hook failed: " + t);
        }
        try {
            hookWatermarkName(cl);
        } catch (Throwable t) {
            slog("ic.b.x hook failed: " + t);
        }
        // v1.9: recording pills (visible + tappable during recording).
        try {
            hookIsInteractive(cl);
        } catch (Throwable t) {
            slog("isInteractive hook failed: " + t);
        }
        try {
            hookBd(cl);
        } catch (Throwable t) {
            slog("bd hook failed: " + t);
        }
        // v1.11: setup summary — with the buffered file logger above,
        // the "X hooked" / "X hook failed" lines now actually land in
        // SmoothZoom.log, so the next log proves which hooks installed.
        slog("hooks installed, showing toast");
        toastOnce("SmoothZoom loaded");
        // currentApplication() is usually still null this early in process
        // start, so the immediate toast/file-log above may silently no-op.
        // Retry 3 s later, when the Application definitely exists — but
        // still only once per process (toastOnce guard).
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                slog("delayed check: hooks installed, app running");
                toastOnce("SmoothZoom loaded");
            }
        }, 3000);
        // Warm the settings cache (and the provider process) in the
        // background so pill taps never block on a binder call.
        refreshSettingsAsync();
    }

    // ---- plain-reflection replacements for XposedHelpers ----

    private static Field findField(Class<?> cls, String name) throws NoSuchFieldException {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object getObjectField(Object obj, String name) throws Throwable {
        return findField(obj.getClass(), name).get(obj);
    }

    private static int getIntField(Object obj, String name) throws Throwable {
        return findField(obj.getClass(), name).getInt(obj);
    }

    private static float getFloatField(Object obj, String name) throws Throwable {
        return findField(obj.getClass(), name).getFloat(obj);
    }

    // Cached reflection for the per-frame listener path (hot).
    private static volatile Field sActionField;
    private static volatile Method sZhMethod;

    /**
     * v1.11: the on-device camera build does NOT have the obfuscated
     * fields f3203w (current zoom ratio) and f3199r0 (last action) —
     * the decompiled APK has them, but the ROM's camera build renamed
     * them (R8 sequential names shift between builds; the short method
     * names gi/fi/Zh happened to stay the same, which is why the hooks
     * install but the field reads throw NoSuchFieldException 2644x).
     * So the module TRACKS both values itself from the method
     * arguments it already sees (fi/gi/Zh/Wh/b0 + the animator's
     * per-frame values) and only consults the fields as a first
     * attempt (in case the camera app is ever updated to the
     * decompiled build). Once a field is proven missing on this
     * build, it is never looked up again.
     */
    private static volatile float sCurrentRatio = 1.0f;
    private static volatile int sLastAction = 0;
    private static volatile boolean sRatioFieldMissing = false;
    private static volatile boolean sActionFieldMissing = false;
    private static volatile boolean sRatioFieldMissingLogged = false;
    private static volatile boolean sActionFieldMissingLogged = false;

    private static void noteRatio(float ratio) {
        if (ratio > 0f) {
            sCurrentRatio = ratio;
        }
    }

    private static void noteAction(int action) {
        sLastAction = action;
    }

    /** Current zoom ratio: the f3203w field when it exists on this
     *  build, otherwise the value tracked from fi/gi/Zh/b0 calls. */
    private static float getCurrentRatio(Object frag) {
        if (!sRatioFieldMissing) {
            try {
                return getFloatField(frag, "f3203w");
            } catch (NoSuchFieldException e) {
                sRatioFieldMissing = true;
                if (!sRatioFieldMissingLogged) {
                    sRatioFieldMissingLogged = true;
                    slog("f3203w missing on this camera build — "
                            + "tracking zoom ratio from calls");
                }
            } catch (Throwable ignored) {
            }
        }
        return sCurrentRatio;
    }

    private static int getAction(Object frag) {
        if (!sActionFieldMissing) {
            try {
                Field f = sActionField;
                if (f == null) {
                    f = findField(frag.getClass(), "f3199r0");
                    sActionField = f;
                }
                return f.getInt(frag);
            } catch (NoSuchFieldException e) {
                sActionFieldMissing = true;
                if (!sActionFieldMissingLogged) {
                    sActionFieldMissingLogged = true;
                    slog("f3199r0 missing on this camera build — "
                            + "tracking action from calls");
                }
            } catch (Throwable ignored) {
            }
        }
        return sLastAction;
    }

    private static Method zhMethod(Object frag) throws Throwable {
        Method m = sZhMethod;
        if (m == null) {
            m = frag.getClass().getMethod("Zh", float.class, int.class);
            sZhMethod = m;
        }
        return m;
    }

    /** Photo (163) and Video (162). v1.9: pill taps during recording
     *  are handled by dedicated hooks (isInteractive forced true for
     *  digital zoom; gi/fi/Zh/b0 block lens switching while recording),
     *  so this stays a plain mode check. */
    private static boolean isTargetMode(Object frag) {
        try {
            int mode = getIntField(frag, "mCurrentMode");
            return mode == MODE_PHOTO || mode == MODE_VIDEO;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- v1.7: block the ultrawide switch at 1080p60 video ----
    private static final String N_CLASS = "com.android.camera.data.data.n";
    private static final String D0_CLASS =
            "com.android.camera.module.video.d0";
    private static final String ZOOM_MGR_CLASS = "z9.i";

    private static volatile Method sQualityMethod; // n.s(int, int)
    private static volatile Method sFpsMethod;     // d0.i(int)

    /** Current video quality (6 = 1080p) and fps (0 = 30, 60, 120).
     *  v1.8: read FRESH on every check — no time-based cache. The old
     *  2 s cache could transiently misfire right after the user switched
     *  from 60fps to 30fps (stale "60" still cached -> the UW block fired
     *  at 30fps). The read is only done for sub-1.0x targets and is just
     *  two cached reflective invocations + in-memory pref reads, so the
     *  cost is negligible. Any failure leaves the previous values (or -1
     *  = unknown -> don't block). */
    private static volatile int sCachedQuality = -1;
    private static volatile int sCachedFps = -1;

    private static void refreshQualityFps(ClassLoader cl) {
        try {
            Method qm = sQualityMethod;
            if (qm == null) {
                Class<?> nClass = Class.forName(N_CLASS, true, cl);
                qm = nClass.getDeclaredMethod("s", int.class, int.class);
                qm.setAccessible(true);
                sQualityMethod = qm;
            }
            Method fm = sFpsMethod;
            if (fm == null) {
                Class<?> d0Class = Class.forName(D0_CLASS, true, cl);
                fm = d0Class.getDeclaredMethod("i", int.class);
                fm.setAccessible(true);
                sFpsMethod = fm;
            }
            Object q = qm.invoke(null, 0, MODE_VIDEO);
            Object f = fm.invoke(null, 0);
            if (q instanceof Integer) {
                sCachedQuality = ((Integer) q).intValue();
            }
            if (f instanceof Integer) {
                sCachedFps = ((Integer) f).intValue();
            }
        } catch (Throwable t) {
            slog("quality/fps read failed: " + t);
        }
    }

    /** True when the video is 1080p 60fps — the only config where the
     *  ultrawide switch is blocked. */
    private static boolean isVideo1080p60(ClassLoader cl) {
        refreshQualityFps(cl);
        return sCachedQuality == QUALITY_1080P && sCachedFps == FPS_60;
    }

    /** Video mode (162) only — Photo (163) and everything else untouched. */
    private static boolean isVideoMode(Object frag) {
        try {
            return getIntField(frag, "mCurrentMode") == MODE_VIDEO;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** True when a zoom target crosses the 1.0x lens boundary (a lens
     *  switch, not a digital glide). v1.8: in Video mode such a tap must
     *  run the stock path, not our glide. */
    private static boolean crossesBoundary(float from, float to) {
        return (from >= 1.0f && to < 1.0f) || (from < 1.0f && to >= 1.0f);
    }

    // ---- v1.9: recording detection + lens-switch block during recording ----
    // A lens switch mid-recording would restart the module and break the
    // recording, so it stays BLOCKED even though pill taps and the dial
    // now work for digital zoom during recording. The stock N5 gate
    // (isCameraSwitchingDuringZoomingAllowed false while recording) is
    // the backstop; these checks are the explicit front door.

    /** True when the fragment's module is currently recording.
     *  Uses the fragment's own Sh() (baseModule.isRecording()). */
    private static boolean isRecordingFrag(Object frag) {
        try {
            Method sh = sShMethod;
            if (sh == null) {
                sh = frag.getClass().getMethod("Sh");
                sShMethod = sh;
            }
            Object r = sh.invoke(frag);
            return r instanceof Boolean && ((Boolean) r).booleanValue();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Recording state of a camera module (VideoModule etc.), or null if
     *  it cannot be determined. Reads mRecordRuntimeInfo (a
     *  com.android.camera.module.video.t): f/a are true while recording. */
    private static Boolean isRecordingModule(Object module) {
        try {
            Object rri = getObjectField(module, "mRecordRuntimeInfo");
            if (rri == null) {
                return null;
            }
            boolean f = findField(rri.getClass(), "f").getBoolean(rri);
            boolean a = findField(rri.getClass(), "a").getBoolean(rri);
            return Boolean.valueOf(f || a);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Recording state of a ZoomManager (z9.i): its `c` field is a
     *  WeakReference to the module. Null = cannot be determined. */
    private static Boolean isRecordingZoomMgr(Object zoomMgr) {
        try {
            Object ref = getObjectField(zoomMgr, "c");
            if (ref == null) {
                return null;
            }
            Method get = ref.getClass().getMethod("get");
            Object module = get.invoke(ref);
            if (module == null) {
                return null;
            }
            return isRecordingModule(module);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** True when a zoom target would switch lenses DURING RECORDING.
     *  A target below 1.0x is ALWAYS a switch to the UW (the wide lens
     *  cannot display below 1.0x), so it is blocked even if f3203w is
     *  stale; the other direction uses crossesBoundary(). */
    private static boolean isRecLensSwitch(Object frag, float target) {
        if (!isRecordingFrag(frag)) {
            return false;
        }
        if (target < 1.0f) {
            return true;
        }
        try {
            float from = getCurrentRatio(frag);
            return crossesBoundary(from, target);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Rate-limited toast for a lens switch blocked during recording. */
    private static void toastRecBlocked() {
        long now = System.currentTimeMillis();
        if (now - sLastRecToastAt < UW_TOAST_MIN_MS) {
            return;
        }
        sLastRecToastAt = now;
        toast(isEnglish() ? "Can't switch lens while recording"
                : "Tidak bisa pindah lensa saat merekam");
    }

    /** Stop animator W if it is running (v1.8: used when a Video lens
     *  switch bypasses the glide and applies the final ratio directly). */
    private static void cancelW(Object frag) {
        try {
            ValueAnimator w = (ValueAnimator) getObjectField(frag, "W");
            if (w != null && w.isRunning()) {
                w.cancel();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Rate-limited toast for the blocked UW switch (min 2 s apart, so a
     *  drag or repeated taps never spam). Follows the selected language
     *  (v1.8): Indonesian default, English when chosen in settings. */
    private static volatile long sLastUwToastAt = 0;
    private static final long UW_TOAST_MIN_MS = 2000;

    private static void toastUwBlocked() {
        long now = System.currentTimeMillis();
        if (now - sLastUwToastAt < UW_TOAST_MIN_MS) {
            return;
        }
        sLastUwToastAt = now;
        toast(isEnglish() ? "Ultrawide maxes out at 1080p 30fps"
                : "Ultrawide mentok 1080p 30fps");
    }

    /** The full UW-block condition for a pill/glide target on the fragment:
     *  Video mode + 1080p + 60fps + target below 1.0x. */
    private static boolean shouldBlockUw(Object frag, float target,
                                         ClassLoader cl) {
        if (target >= 1.0f) {
            return false;
        }
        if (!isVideoMode(frag)) {
            return false;
        }
        return isVideo1080p60(cl);
    }

    /** Same condition, for the ZoomManager (b0) where the mode is the
     *  public final `d` field (module index). */
    private static boolean shouldBlockUwZoomMgr(Object zoomMgr, float target,
                                                ClassLoader cl) {
        if (target >= 1.0f) {
            return false;
        }
        try {
            if (getIntField(zoomMgr, "d") != MODE_VIDEO) {
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }
        return isVideo1080p60(cl);
    }

    private static void cancelGlide() {
        try {
            if (sGlide != null && sGlide.isRunning()) {
                sGlide.cancel();
            }
        } catch (Throwable ignored) {
        }
        sGlide = null;
    }

    /**
     * Configure animator W (the fi() animator) with the user's duration and
     * an interpolating update listener that applies the animated ratio per
     * frame through the fragment's own Zh(float, int). The stock
     * AnimatorListener (y4.q: Vh/C4/f3203w bookkeeping) is left attached.
     *
     * The listener reads the action (f3199r0) fresh on every frame instead
     * of capturing it, because provideAnimateElement can configure W long
     * before a tap, when the field still holds a stale value.
     *
     * If W is mid-flight, only the listener is swapped (the duration is
     * left alone so the in-flight fraction does not jump); otherwise the
     * duration is set too. Idempotent and safe to call repeatedly.
     */
    private static void configureW(final Object frag) {
        try {
            final ValueAnimator w = (ValueAnimator) getObjectField(frag, "W");
            if (w == null) {
                return;
            }
            final Method zh = zhMethod(frag);
            boolean running = false;
            try {
                running = w.isRunning();
            } catch (Throwable ignored) {
            }
            if (!running) {
                w.setDuration(getDurationMs());
            }
            w.setInterpolator(getInterpolator());
            w.removeAllUpdateListeners();
            w.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    try {
                        float v = ((Float) animation.getAnimatedValue())
                                .floatValue();
                        noteRatio(v);
                        zh.invoke(frag, v, getAction(frag));
                    } catch (Throwable t) {
                        slog("fi listener failed: " + t);
                    }
                }
            });
            if (!running) {
                slog("W configured: duration " + getDurationMs()
                        + "ms, interpolating listener curve=("
                        + sX1 + "," + sY1 + "," + sX2 + "," + sY2 + ")");
            }
        } catch (Throwable t) {
            slog("configureW failed: " + t);
        }
    }

    /** Path 1: SAT ROMs. gi() animates via animator Y; stretch it to the
     *  user's duration + curve. The stock per-frame listener (y4.d)
     *  already interpolates correctly. */
    private void hookGi(final ClassLoader cl) throws Throwable {
        Class<?> fragClass = Class.forName(FRAG_CLASS, true, cl);
        final Method gi = fragClass.getDeclaredMethod("gi", float.class, int.class);
        hook(gi).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    // v1.9: no lens switch during recording (would break
                    // the recording). Digital zoom during recording is
                    // allowed and glides below.
                    try {
                        Object frag = chain.getThisObject();
                        float target = ((Float) chain.getArg(0)).floatValue();
                        noteAction(((Integer) chain.getArg(1)).intValue());
                        if (isRecLensSwitch(frag, target)) {
                            slog("gi: lens switch blocked during recording (target " + target + ")");
                            toastRecBlocked();
                            return null; // void method; skip the original
                        }
                    } catch (Throwable t) {
                        slog("gi recording check failed: " + t);
                    }
                    // v1.7: block a glide to the ultrawide at 1080p60 video.
                    try {
                        Object frag = chain.getThisObject();
                        float target = ((Float) chain.getArg(0)).floatValue();
                        if (shouldBlockUw(frag, target, cl)) {
                            slog("gi: UW switch blocked at 1080p60 (target " + target + ")");
                            toastUwBlocked();
                            return null; // void method; skip the original
                        }
                    } catch (Throwable t) {
                        slog("gi UW check failed: " + t);
                    }
                    // after-hook: run the original first, then stretch its animator.
                    Object result = chain.proceed();
                    try {
                        Object frag = chain.getThisObject();
                        if (!isTargetMode(frag)) {
                            return result;
                        }
                        // v1.8: a Video lens switch (target crosses 1.0x)
                        // must run stock — do not stretch Y, or the
                        // per-frame values never trigger the switch.
                        // v1.9: a target below 1.0x in Video mode is
                        // ALWAYS a lens switch (the wide lens cannot
                        // display below 1.0x), so leave Y stock even if
                        // f3203w is stale.
                        if (isVideoMode(frag)) {
                            float target = ((Float) chain.getArg(0)).floatValue();
                            if (target < 1.0f) {
                                noteRatio(target);
                                slog("gi: Video lens switch to UW, leaving Y stock");
                                return result;
                            }
                            float from = getCurrentRatio(frag);
                            if (crossesBoundary(from, target)) {
                                noteRatio(target);
                                slog("gi: Video lens switch, leaving Y stock");
                                return result;
                            }
                        }
                        noteRatio(((Float) chain.getArg(0)).floatValue());
                        cancelGlide();
                        ValueAnimator y = (ValueAnimator) getObjectField(frag, "Y");
                        if (y == null) {
                            return result;
                        }
                        y.setDuration(getDurationMs());
                        y.setInterpolator(getInterpolator());
                        slog("gi: pill zoom duration -> " + getDurationMs() + "ms"
                                + " curve=(" + sX1 + "," + sY1 + ","
                                + sX2 + "," + sY2 + ")");
                    } catch (Throwable t) {
                        slog("gi after failed: " + t);
                    }
                    return result;
                });
        slog("gi hooked");
    }

    /**
     * Path 2: non-SAT ROMs (most likely here). fi() animates via animator W,
     * but the stock update listener applies the final ratio on frame 1.
     * After-hook: configure W (duration + interpolating listener).
     */
    private void hookFi(final ClassLoader cl) throws Throwable {
        Class<?> fragClass = Class.forName(FRAG_CLASS, true, cl);
        final Method fi = fragClass.getDeclaredMethod("fi", float.class, float.class);
        hook(fi).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    // v1.9: no lens switch during recording (would break
                    // the recording). Digital zoom during recording is
                    // allowed and glides below.
                    try {
                        Object frag = chain.getThisObject();
                        float target = ((Float) chain.getArg(1)).floatValue();
                        noteRatio(((Float) chain.getArg(0)).floatValue());
                        if (isRecLensSwitch(frag, target)) {
                            slog("fi: lens switch blocked during recording (target " + target + ")");
                            toastRecBlocked();
                            return null; // void method; skip the original
                        }
                    } catch (Throwable t) {
                        slog("fi recording check failed: " + t);
                    }
                    // v1.7: block a glide to the ultrawide at 1080p60 video.
                    try {
                        Object frag = chain.getThisObject();
                        float target = ((Float) chain.getArg(1)).floatValue();
                        if (shouldBlockUw(frag, target, cl)) {
                            slog("fi: UW switch blocked at 1080p60 (target " + target + ")");
                            toastUwBlocked();
                            return null; // void method; skip the original
                        }
                    } catch (Throwable t) {
                        slog("fi UW check failed: " + t);
                    }
                    // after-hook: run the original first, then fix up its animator.
                    Object result = chain.proceed();
                    try {
                        Object frag = chain.getThisObject();
                        if (!isTargetMode(frag)) {
                            return result;
                        }
                        float from = ((Float) chain.getArg(0)).floatValue();
                        float to = ((Float) chain.getArg(1)).floatValue();
                        // v1.8: a Video lens switch (target crosses 1.0x)
                        // must run stock — the glide's per-frame C1 values
                        // never trigger VideoModule's switch path. Cancel
                        // W (our listener must not drive values) and apply
                        // the final ratio directly, exactly what the stock
                        // Zh() does (a single u1.C1 call with the final
                        // value). Same-side targets still glide below.
                        if (isVideoMode(frag) && crossesBoundary(from, to)) {
                            cancelW(frag);
                            cancelGlide();
                            callU1C1(cl, to, getAction(frag));
                            noteRatio(to);
                            try {
                                findField(frag.getClass(), "f3203w")
                                        .setFloat(frag, to);
                            } catch (Throwable ignored) {
                            }
                            slog("fi: Video lens switch " + from + " -> " + to
                                    + ", applied directly (no glide)");
                            return result;
                        }
                        noteRatio(to);
                        cancelGlide();
                        configureW(frag);
                        slog("fi: pill zoom configured");
                    } catch (Throwable t) {
                        slog("fi after failed: " + t);
                    }
                    return result;
                });
        slog("fi hooked");
    }

    /**
     * First-tap fix (v1.5). provideAnimateElement() is where the app
     * (re)creates W's setup: it sets W's duration to 150/0/100 ms and
     * re-attaches the stock update listener y4.p. It runs at fragment
     * setup AND every time a preview frame becomes available — i.e. right
     * after the app opens, after our fi after-hook already ran — which is
     * why the FIRST pill tap after opening jumped instantly while later
     * taps glided. Re-applying configureW() here (after-hook, so our
     * config wins) keeps W correct from the very first tap on.
     */
    private void hookProvideAnimateElement(final ClassLoader cl) throws Throwable {
        Class<?> fragClass = Class.forName(FRAG_CLASS, true, cl);
        final Method pae = fragClass.getDeclaredMethod(
                "provideAnimateElement", int.class, List.class, int.class);
        hook(pae).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed();
                    try {
                        Object frag = chain.getThisObject();
                        if (!isTargetMode(frag)) {
                            return result;
                        }
                        configureW(frag);
                    } catch (Throwable t) {
                        slog("provideAnimateElement after failed: " + t);
                    }
                    return result;
                });
        slog("provideAnimateElement hooked");
    }

    /**
     * v1.11: Wh(int ratioIndex, int action) is the pill onClick entry
     * (decompile: `this.f3199r0 = i8` — Wh's SECOND arg IS the action).
     * Observation-only hook: record the action so the tracked
     * sLastAction stays correct for the W listener's per-frame Zh
     * calls when the f3199r0 field does not exist on this camera
     * build. No behaviour change — the original always runs.
     */
    private void hookWh(final ClassLoader cl) throws Throwable {
        Class<?> fragClass = Class.forName(FRAG_CLASS, true, cl);
        final Method wh = fragClass.getDeclaredMethod(
                "Wh", int.class, int.class);
        hook(wh).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        noteAction(((Integer) chain.getArg(1)).intValue());
                    } catch (Throwable ignored) {
                    }
                    return chain.proceed();
                });
        slog("Wh hooked");
    }

    /**
     * Path 3 (safety net): the direct-instant Zh() call from a pill tap.
     * Only intercepts when the caller is the pill-tap entry (Wh/Xh);
     * per-frame calls from y4.d / y4.p pass through untouched.
     */
    private void hookZh(final ClassLoader cl) throws Throwable {
        Class<?> fragClass = Class.forName(FRAG_CLASS, true, cl);
        final Method zh = fragClass.getDeclaredMethod("Zh", float.class, int.class);
        hook(zh).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        Object frag = chain.getThisObject();
                        // v1.11: record the action + target on EVERY Zh
                        // call (pill taps AND per-frame calls) so the
                        // tracked action/ratio stay fresh even when the
                        // f3199r0/f3203w fields do not exist on this
                        // camera build.
                        noteAction(((Integer) chain.getArg(1)).intValue());
                        if (!isTargetMode(frag)) {
                            return chain.proceed();
                        }
                        float target = ((Float) chain.getArg(0)).floatValue();
                        // v1.9: no lens switch during recording (would
                        // break the recording). Digital zoom during
                        // recording is allowed and glides below.
                        if (isRecLensSwitch(frag, target)) {
                            slog("Zh: lens switch blocked during recording (target " + target + ")");
                            toastRecBlocked();
                            return null;
                        }
                        // v1.7: block any UW target at 1080p60 video — direct
                        // pill taps and per-frame glide frames alike.
                        if (shouldBlockUw(frag, target, cl)) {
                            slog("Zh: UW switch blocked at 1080p60 (target " + target + ")");
                            toastUwBlocked();
                            return null;
                        }
                        // v1.8: a Video lens switch (target crosses 1.0x)
                        // must run stock — our custom glide's per-frame
                        // C1 values never trigger VideoModule's switch
                        // path, so the switch never happened at 1080p30.
                        // Let the stock Zh() run untouched; same-side
                        // targets (digital zoom) still glide below.
                        // v1.9: a target below 1.0x in Video mode is
                        // ALWAYS a lens switch (the wide lens cannot
                        // display below 1.0x) — pass it to stock even
                        // if f3203w is stale.
                        if (isVideoMode(frag)) {
                            if (target < 1.0f) {
                                noteRatio(target);
                                slog("Zh: Video lens switch to UW, passing through to stock");
                                return chain.proceed();
                            }
                            try {
                                float from = getCurrentRatio(frag);
                                if (crossesBoundary(from, target)) {
                                    noteRatio(target);
                                    slog("Zh: Video lens switch " + from
                                            + " -> " + target
                                            + ", passing through to stock");
                                    return chain.proceed();
                                }
                            } catch (Throwable t) {
                                slog("Zh Video switch check failed: " + t);
                            }
                        }
                        if (!calledFromPillTap()) {
                            noteRatio(target);
                            return chain.proceed();
                        }
                        int action = ((Integer) chain.getArg(1)).intValue();
                        float from = getCurrentRatio(frag);
                        if (from == target) {
                            return chain.proceed();
                        }
                        startGlide(cl, from, target, action);
                        // suppress the instant jump: return without proceed()
                        // (void method -> null result)
                        slog("Zh: direct pill tap, gliding " + from + " -> " + target);
                        return null;
                    } catch (Throwable t) {
                        slog("Zh hook failed: " + t);
                        return chain.proceed();
                    }
                });
        slog("Zh hooked");
    }

    /** True only when a pill-tap entry (Wh/Xh) is on the stack, and no y4.* listener. */
    private static boolean calledFromPillTap() {
        boolean pillTap = false;
        StackTraceElement[] st = Thread.currentThread().getStackTrace();
        for (StackTraceElement e : st) {
            String cls = e.getClassName();
            if (cls == null) {
                continue;
            }
            if (cls.startsWith("y4.")) {
                return false; // per-frame listener -> let it through
            }
            if (FRAG_CLASS.equals(cls)) {
                String m = e.getMethodName();
                if ("Wh".equals(m) || "Xh".equals(m)) {
                    pillTap = true;
                }
            }
        }
        return pillTap;
    }

    private static void startGlide(final ClassLoader cl, float from, float to,
                                   final int action) {
        cancelGlide();
        ValueAnimator anim = ValueAnimator.ofFloat(from, to);
        anim.setDuration(getDurationMs());
        anim.setInterpolator(getInterpolator());
        // v1.8: log the curve actually used, so SmoothZoom.log proves the
        // chosen curve is applied (and not silently the default).
        slog("glide: " + from + " -> " + to + " in " + getDurationMs()
                + "ms curve=(" + sX1 + "," + sY1 + "," + sX2 + "," + sY2 + ")");
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                try {
                    float v = ((Float) animation.getAnimatedValue()).floatValue();
                    noteRatio(v);
                    callU1C1(cl, v, action);
                } catch (Throwable t) {
                    slog("glide failed: " + t);
                }
            }
        });
        sGlide = anim;
        anim.start();
    }

    /** Zh() itself, minus the fragment wrapper: u1.a().C1(ratio, action). */
    private static void callU1C1(ClassLoader cl, float ratio, int action) throws Throwable {
        Class<?> u1Class = Class.forName(U1_CLASS, true, cl);
        if (u1Class == null) {
            return;
        }
        Method a = u1Class.getDeclaredMethod("a");
        a.setAccessible(true);
        Object u1 = a.invoke(null);
        if (u1 == null) {
            return;
        }
        Method c1 = u1Class.getDeclaredMethod("C1", float.class, int.class);
        c1.setAccessible(true);
        c1.invoke(u1, ratio, action);
    }

    /**
     * v1.7 safety net for the dial drag (and any other C1 path): the dial
     * streams zoom values through ZoomManager.b0() (onZoomingActionUpdate),
     * bypassing the fragment's fi/gi/Zh. Block any value below 1.0x at
     * 1080p60 video so a drag cannot switch to the ultrawide either.
     * No toast here (a drag would spam it) — the log records the block.
     * Returning false = "no change", which is what b0 returns when the
     * value is unchanged, so callers handle it normally.
     */
    private void hookB0(final ClassLoader cl) throws Throwable {
        Class<?> zmClass = Class.forName(ZOOM_MGR_CLASS, true, cl);
        final Method b0 = zmClass.getDeclaredMethod(
                "b0", float.class, int.class);
        hook(b0).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        float newValue = ((Float) chain.getArg(0)).floatValue();
                        Object zm = chain.getThisObject();
                        // v1.9: no lens switch during recording — the dial
                        // must not drag across the 1.0x boundary while
                        // recording (a module restart mid-recording would
                        // break it). Digital zoom on the same lens is
                        // untouched. The stock N5 gate is the backstop.
                        try {
                            Boolean rec = isRecordingZoomMgr(zm);
                            if (rec != null && rec.booleanValue()
                                    && (newValue < 1.0f
                                            || crossesBoundary(sLastB0Ratio, newValue))) {
                                slog("b0: lens switch blocked during recording (value " + newValue + ")");
                                return Boolean.FALSE;
                            }
                        } catch (Throwable t) {
                            slog("b0 recording check failed: " + t);
                        }
                        if (newValue < 1.0f) {
                            if (shouldBlockUwZoomMgr(zm, newValue, cl)) {
                                slog("b0: UW drag blocked at 1080p60 (value " + newValue + ")");
                                return Boolean.FALSE;
                            }
                        }
                        Object result = chain.proceed();
                        // Track the last accepted ratio for the boundary
                        // check above (only updated when the value went
                        // through, so a blocked drag can't corrupt it).
                        try {
                            if (result instanceof Boolean
                                    && ((Boolean) result).booleanValue()) {
                                sLastB0Ratio = newValue;
                                noteRatio(newValue);
                            }
                        } catch (Throwable ignored) {
                        }
                        return result;
                    } catch (Throwable t) {
                        slog("b0 hook failed: " + t);
                        return chain.proceed();
                    }
                });
        slog("b0 hooked");
    }

    // ---- EIS 1080p60 (v1.6) ----
    // The gate is per-camera: ba.d.G0(quality, fps, caps) checks the
    // (quality, fps) pair against THAT camera's EIS_QUALITY_SUPPORTED
    // list (caps is ba.c for the current lens). EIS at 1080p60 is forced
    // for the WIDE lens only — the ultrawide (Sony IMX355) maxes out at
    // 1080p30 even in GCam, so it cannot record 60fps at all and must
    // never have EIS forced on it. The ultrawide camera id is resolved
    // once via f7.f.R().y() ("getUltraWideCameraId"); ba.c.d holds the
    // camera id of the caps object.

    /** Cached ultrawide camera id; null = not resolved yet, <0 = unknown. */
    private static volatile Integer sUltrawideCameraId;

    private static int resolveUltrawideCameraId(ClassLoader cl) {
        Integer cached = sUltrawideCameraId;
        if (cached != null) {
            return cached.intValue();
        }
        int uw = -1;
        try {
            Class<?> fClass = Class.forName("f7.f", true, cl);
            Method rMethod = fClass.getDeclaredMethod("R");
            rMethod.setAccessible(true);
            Object manager = rMethod.invoke(null);
            if (manager != null) {
                Method yMethod = manager.getClass().getMethod("y");
                yMethod.setAccessible(true);
                Object id = yMethod.invoke(manager);
                if (id instanceof Integer) {
                    uw = ((Integer) id).intValue();
                }
            }
        } catch (Throwable t) {
            slog("ultrawide id resolve failed: " + t);
        }
        sUltrawideCameraId = uw;
        slog("ultrawide camera id = " + uw);
        return uw;
    }

    /** Camera id of a ba.c capabilities object (field `d`); -1 if unreadable. */
    private static int getCameraId(Object caps) {
        try {
            return getIntField(caps, "d");
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /**
     * True if this camera id is the ultrawide. When the ultrawide id
     * could not be resolved, only camera 0 (the back/wide camera) is
     * treated as "not ultrawide" — every other id is conservatively
     * treated as ultrawide so EIS is never forced on an unknown lens.
     */
    private static boolean isUltrawideCamera(int cameraId, ClassLoader cl) {
        int uw = resolveUltrawideCameraId(cl);
        if (uw >= 0) {
            return cameraId == uw;
        }
        return cameraId != 0;
    }

    /**
     * Primary EIS hook: ba.d.G0(int quality, int fps, ba.c caps)
     * ("isCurrentQualitySupportEis"). Returns true ONLY for
     * (1080p, 60fps) on a non-ultrawide camera, and only when the EIS
     * toggle is on. Everything else passes through to the original
     * vendor-list check, so 4K/8K/120fps/HDR/slow-mo and the 1080p30
     * lens-switch path (0.6x<->1x) are completely untouched.
     */
    private void hookG0(final ClassLoader cl) throws Throwable {
        Class<?> cClass = Class.forName(C_CLASS, true, cl);
        Class<?> dClass = Class.forName(D_CLASS, true, cl);
        final Method g0 = dClass.getDeclaredMethod(
                "G0", int.class, int.class, cClass);
        hook(g0).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        int quality = ((Integer) chain.getArg(0)).intValue();
                        int fps = ((Integer) chain.getArg(1)).intValue();
                        Object caps = chain.getArg(2);
                        if (quality == QUALITY_1080P && fps == FPS_60
                                && caps != null && isEisEnabled()
                                && !isUltrawideCamera(getCameraId(caps), cl)) {
                            slog("G0: 1080p60 cam " + getCameraId(caps)
                                    + " -> true (EIS enabled)");
                            return Boolean.TRUE;
                        }
                    } catch (Throwable t) {
                        slog("G0 intercept failed: " + t);
                    }
                    return chain.proceed();
                });
        slog("G0 hooked");
    }

    /**
     * Secondary EIS hook: ba.d.p0(int quality, ba.c caps)
     * ("is1080p60FpsEISSupported", the fallback in isEisOn's 60fps path).
     * Returns true ONLY for quality=1080p on a non-ultrawide camera with
     * the EIS toggle on. p0 is only ever evaluated on the 60fps path, so
     * the 1080p30 path is untouched.
     */
    private void hookP0(final ClassLoader cl) throws Throwable {
        Class<?> cClass = Class.forName(C_CLASS, true, cl);
        Class<?> dClass = Class.forName(D_CLASS, true, cl);
        final Method p0 = dClass.getDeclaredMethod(
                "p0", int.class, cClass);
        hook(p0).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        int quality = ((Integer) chain.getArg(0)).intValue();
                        Object caps = chain.getArg(1);
                        if (quality == QUALITY_1080P && caps != null
                                && isEisEnabled()
                                && !isUltrawideCamera(getCameraId(caps), cl)) {
                            slog("p0: 1080p cam " + getCameraId(caps)
                                    + " -> true (EIS60 fallback)");
                            return Boolean.TRUE;
                        }
                    } catch (Throwable t) {
                        slog("p0 intercept failed: " + t);
                    }
                    return chain.proceed();
                });
        slog("p0 hooked");
    }

    // ---- v1.12: ShootSteady 60fps (EXPERIMENTAL) ----
    // ShootSteady is "super_eis" internally. Enabling it always drops
    // the video to 30fps because c1.v0.p() (the video-profile builder)
    // hard-codes the ShootSteady profile's fps range to 30-30 on the
    // c1.s2$a QualityLimit (f905e=30 min fps, f904d=30 max fps — the
    // toString reads "fps: (f905e - f904d)" and a(int) requires the
    // fps to be within [f905e, f904d]). This after-hook widens ONLY
    // the max fps to 60, so the range becomes 30-60 and a user-selected
    // 60fps is permitted. Min fps stays 30 — never pinned 60-60.
    //
    // Gates (all must pass, otherwise the profile is untouched):
    //  1. the ShootSteady-60fps toggle is ON in the settings;
    //  2. f0.P(mode) confirms ShootSteady is actually on for this mode
    //     (preferred) — or, if that reflective call fails, the profile
    //     has the super-EIS field shape (min 30, max 30, sizes
    //     1536/1792 — the f0.J branch also pins 30-30 but with size
    //     1280, so it is NOT widened by the fallback);
    //  3. the profile's max fps is currently 30 (i.e. it was pinned).
    //
    // Whether the HAL accepts 60fps in the ShootSteady crop mode is
    // UNTESTED: it may record fine at 60, silently fall back to 30,
    // or fail. Everything here is fail-soft — any reflection miss or
    // error is logged and the stock profile is used untouched.

    private void hookV0P(final ClassLoader cl) throws Throwable {
        Class<?> v0Class = Class.forName(V0_CLASS, true, cl);
        Class<?> s2aClass = Class.forName(S2A_CLASS, true, cl);
        Class<?> cClass = Class.forName(C_CLASS, true, cl);
        final Method p = v0Class.getDeclaredMethod("p", s2aClass,
                ArrayList.class, int.class, cClass, int.class);
        hook(p).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed(); // void method
                    try {
                        if (!isShootSteady60Enabled()) {
                            return result;
                        }
                        Object limit = chain.getArg(0);
                        if (limit == null) {
                            return result;
                        }
                        int mode = ((Integer) chain.getArg(4)).intValue();
                        widenShootSteadyFps(limit, mode, cl);
                    } catch (Throwable t) {
                        slog("v0.p ShootSteady60 failed: " + t);
                    }
                    return result;
                });
        slog("v0.p hooked (ShootSteady 60fps)");
    }

    /** f0.P(mode): true when ShootSteady (super EIS) is on for this
     *  mode. Returns null when the reflective call fails (caller falls
     *  back to the field-shape check). */
    private static Boolean isShootSteadyOn(int mode, ClassLoader cl) {
        try {
            Class<?> f0Class = Class.forName(F0_CLASS, true, cl);
            Method pMethod = f0Class.getDeclaredMethod("P", int.class);
            pMethod.setAccessible(true);
            Object r = pMethod.invoke(null, Integer.valueOf(mode));
            if (r instanceof Boolean) {
                return (Boolean) r;
            }
        } catch (Throwable t) {
            slog("ShootSteady60: f0.P(" + mode + ") call failed (" + t
                    + "), using field-shape fallback");
        }
        return null;
    }

    /** Widen a ShootSteady-pinned profile's max fps 30 -> 60 (min fps
     *  stays 30). No-op unless the gates in hookV0P's comment pass. */
    private static void widenShootSteadyFps(Object limit, int mode,
                                            ClassLoader cl) {
        Boolean ssOn = isShootSteadyOn(mode, cl);
        try {
            int maxFps = getIntField(limit, "f904d");
            int minFps = getIntField(limit, "f905e");
            if (maxFps != FPS_30) {
                return; // not pinned to 30 — nothing to widen
            }
            boolean isSs;
            if (ssOn != null) {
                isSs = ssOn.booleanValue();
            } else {
                // f0.P unavailable: super-EIS branch shape only
                // (sizes 1536/1792; the f0.J branch uses 1280).
                int maxSize = getIntField(limit, "f902b");
                int minSize = getIntField(limit, "f903c");
                isSs = minFps == FPS_30 && minSize == 1536
                        && (maxSize == 1536 || maxSize == 1792);
            }
            if (!isSs) {
                return;
            }
            findField(limit.getClass(), "f904d").setInt(limit, FPS_60);
            slog("ShootSteady60: widened fps " + minFps + "-" + maxFps
                    + " -> " + minFps + "-" + FPS_60
                    + " (mode " + mode + ", f0.P="
                    + (ssOn == null ? "?" : ssOn) + ")");
        } catch (NoSuchFieldException e) {
            // v1.10/v1.11 lesson: the on-device build may have renamed
            // the fields (R8 names shift between builds). Fall back to
            // scanning the declared int fields (see below).
            slog("ShootSteady60: field " + e.getMessage()
                    + " missing on-device, trying field scan");
            widenByFieldScan(limit, ssOn);
        } catch (Throwable t) {
            slog("ShootSteady60 widen failed: " + t);
        }
    }

    /** Field-name fallback for widenShootSteadyFps(): the QualityLimit
     *  has exactly four int fields (max size, min size, max fps, min
     *  fps). In the ShootSteady branch the sizes are 1536/1792 and
     *  BOTH fps fields are 30, so the only 30-valued int fields are
     *  the fps pair. Widen the FIRST 30-valued one — declaration
     *  order in the dex is max size, min size, max fps, min fps, so
     *  the first 30 is the max fps (f904d). Requires exactly two
     *  30-valued int fields and (when f0.P is unavailable) the
     *  super-EIS size shape; otherwise the profile is left untouched.
     *  The field name written to the log is the on-device (renamed)
     *  one, so the next log proves which field was widened. */
    private static void widenByFieldScan(Object limit, Boolean ssOn) {
        try {
            Field[] fields = limit.getClass().getDeclaredFields();
            int count30 = 0;
            boolean hasSsSize = false;
            Field first30 = null;
            for (Field f : fields) {
                if (f.getType() != int.class) {
                    continue;
                }
                f.setAccessible(true);
                int v = f.getInt(limit);
                if (v == 1536 || v == 1792) {
                    hasSsSize = true;
                }
                if (v == FPS_30) {
                    count30++;
                    if (first30 == null) {
                        first30 = f;
                    }
                }
            }
            if (ssOn != null && !ssOn.booleanValue()) {
                return; // ShootSteady is off — not our profile
            }
            if (ssOn == null && !hasSsSize) {
                return; // fallback needs the super-EIS size shape
            }
            if (count30 != 2 || first30 == null) {
                slog("ShootSteady60 scan: unexpected shape (30s="
                        + count30 + ", ssSize=" + hasSsSize
                        + "), not widening");
                return;
            }
            first30.setInt(limit, FPS_60);
            slog("ShootSteady60 scan: widened field "
                    + first30.getName() + " 30 -> 60");
        } catch (Throwable t) {
            slog("ShootSteady60 scan failed: " + t);
        }
    }

    // ---- v1.9: Video 1080p30 lens-switch gates + recording pills + EIS safety net ----

    /**
     * Bug 1 root cause (v1.9). The v1.8 fix passed a boundary-crossing
     * Zh() through to stock — but the stock path itself blocks the
     * switch: z9.i.N5 calls o0.isCameraSwitchingDuringZoomingAllowed()
     * and returns false (no switch) when it is false, and
     * VideoModule.isBackCameraSwitchingAllowedDuringZooming() can
     * return false in Video mode even when NOT recording (its
     * conditions — t1.d.q(), !ic.b.C(), j.r0(162), n.Y(162, caps),
     * aVarS.a == f7.f.R().j(), the final z0.a.h().O() || !ba.d.s2()
     * — have nothing to do with recording). So the switch never
     * happened at 1080p30. Fix: force this method true for Video mode
     * (162) when we KNOW it is not recording. While recording, or
     * when the recording state cannot be determined, pass through to
     * stock (fail-soft — the recording gate stays intact).
     */
    private void hookIsCameraSwitchingDuringZoomingAllowed(
            final ClassLoader cl) throws Throwable {
        Class<?> vmClass = Class.forName(VIDEO_MODULE_CLASS, true, cl);
        final Method m = vmClass.getDeclaredMethod(
                "isCameraSwitchingDuringZoomingAllowed");
        hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        Object module = chain.getThisObject();
                        int mode = getIntField(module, "mModuleIndex");
                        if (mode == MODE_VIDEO) {
                            Boolean rec = isRecordingModule(module);
                            if (rec != null && !rec.booleanValue()) {
                                slog("isCameraSwitchingDuringZoomingAllowed: forced true (Video, not recording)");
                                return Boolean.TRUE;
                            }
                        }
                    } catch (Throwable t) {
                        slog("isCameraSwitchingDuringZoomingAllowed hook failed: " + t);
                    }
                    return chain.proceed();
                });
        slog("isCameraSwitchingDuringZoomingAllowed hooked");
    }

    /**
     * Bug 1, second gate (v1.9, FIXED in v1.10). VideoModule's ZoomManager
     * `k` overrides N5 with an extra gate that can return false (block
     * the switch) before ever calling super.N5 — even when not recording.
     * For a boundary-crossing target in Video mode when NOT recording,
     * invoke the superclass z9.i.N5 directly, bypassing the override.
     *
     * v1.10 CRASH FIX: v1.9 did this with
     * `superN5.invoke(k, f, f2, action)` where superN5 was the Method
     * for z9.i.N5 and k is a VideoModule$k instance. Method.invoke()
     * uses VIRTUAL dispatch, so that call re-entered the OVERRIDDEN
     * k.N5 — which is hooked — so the hook ran again and called
     * superN5.invoke() again: infinite recursion -> StackOverflowError
     * -> the camera crashed on the first 0.6x tap in Video mode.
     * v1.10 resolves the superclass implementation ONCE at setup with
     * MethodHandles.findSpecial (invokespecial — no virtual dispatch,
     * so it CANNOT recurse: it goes straight to z9.i.N5, which never
     * calls k.N5). If findSpecial is unavailable in this classloader,
     * the bypass is skipped and the hook falls through to stock
     * (no crash, just no switch fix). While recording, or when the
     * state is unknown, pass through. Caveat: this skips k.N5's AE/AF
     * unlock prologue (unlockAEAF / restore-continuous-focus on
     * pill-tap actions). The lens switch itself is a module restart,
     * which re-initializes AE/AF, so the practical effect is nil —
     * but it is a deliberate, logged skip.
     */
    private void hookVideoN5(final ClassLoader cl) throws Throwable {
        Class<?> kClass = Class.forName(VIDEO_MODULE_K_CLASS, true, cl);
        final Method n5 = kClass.getDeclaredMethod(
                "N5", float.class, float.class, int.class);
        Class<?> zmClass = Class.forName(ZOOM_MGR_CLASS, true, cl);
        // Resolve the superclass implementation ONCE (invokespecial).
        // findSpecial(refc=z9.i, name=N5, type, specialCaller=k) binds
        // the z9.i implementation directly; invoking the handle on a
        // VideoModule$k instance does NOT dispatch virtually, so the
        // hooked k.N5 override is never re-entered.
        // v1.11: v1.10's plain MethodHandles.lookup().findSpecial()
        // never logged a result — the lookup class (com.smoothzoom.Hook)
        // is not k, so the JVM refuses the special-caller access check
        // (IllegalAccessException, swallowed by the setup-time log
        // drop). Use privateLookupIn(k) so the lookup class IS k, which
        // satisfies the special-caller rule; fall back to the plain
        // lookup if that is unavailable. k is a public nested class,
        // so privateLookupIn can access it. If both fail, the bypass
        // is skipped (fail-soft: the fi direct path still switches).
        MethodHandle superN5Handle = null;
        try {
            MethodHandles.Lookup kLookup =
                    MethodHandles.privateLookupIn(kClass,
                            MethodHandles.lookup());
            superN5Handle = kLookup.findSpecial(zmClass,
                    "N5",
                    MethodType.methodType(boolean.class, float.class,
                            float.class, int.class),
                    kClass);
            slog("VideoModule$k.N5 findSpecial resolved via "
                    + "privateLookupIn (invokespecial)");
        } catch (Throwable t1) {
            try {
                superN5Handle = MethodHandles.lookup().findSpecial(zmClass,
                        "N5",
                        MethodType.methodType(boolean.class, float.class,
                                float.class, int.class),
                        kClass);
                slog("VideoModule$k.N5 findSpecial resolved via plain "
                        + "lookup (invokespecial)");
            } catch (Throwable t2) {
                slog("VideoModule$k.N5 findSpecial failed (no bypass, "
                        + "stock k.N5 will run): " + t1 + " / " + t2);
            }
        }
        final MethodHandle superN5 = superN5Handle;
        hook(n5).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        float f = ((Float) chain.getArg(0)).floatValue();
                        float f2 = ((Float) chain.getArg(1)).floatValue();
                        int action = ((Integer) chain.getArg(2)).intValue();
                        if (crossesBoundary(f, f2) && superN5 != null) {
                            Object k = chain.getThisObject();
                            Object module = null;
                            try {
                                module = getObjectField(k, "this$0");
                            } catch (Throwable ignored) {
                            }
                            if (module == null) {
                                try {
                                    Object ref = getObjectField(k, "c");
                                    if (ref != null) {
                                        Method get = ref.getClass()
                                                .getMethod("get");
                                        module = get.invoke(ref);
                                    }
                                } catch (Throwable ignored) {
                                }
                            }
                            if (module != null) {
                                try {
                                    int mode = getIntField(module,
                                            "mModuleIndex");
                                    Boolean rec = isRecordingModule(module);
                                    if (mode == MODE_VIDEO && rec != null
                                            && !rec.booleanValue()) {
                                        slog("VideoModule$k.N5: bypassing k gate via findSpecial z9.i.N5 (" + f + " -> " + f2 + ")");
                                        try {
                                            return (Boolean) superN5.invoke(
                                                    k, f, f2, action);
                                        } catch (Throwable t) {
                                            slog("VideoModule$k.N5 findSpecial invoke failed: " + t);
                                        }
                                    }
                                } catch (Throwable t) {
                                    slog("VideoModule$k.N5 bypass failed: " + t);
                                }
                            }
                        }
                    } catch (Throwable t) {
                        slog("VideoModule$k.N5 hook failed: " + t);
                    }
                    return chain.proceed();
                });
        slog("VideoModule$k.N5 hooked");
    }

    /**
     * EIS toggle safety net (v1.9, bug 3). VideoModule.
     * getModuleDeviceParam() evaluates isEisOn() once and caches it in
     * the returned b3.v's `e` field — the value the recording session
     * actually uses. If the toggle changed after that evaluation, G0/p0
     * (which respect the toggle on every fresh isEisOn call) are not
     * enough. After-hook: for 1080p60 on the wide lens, force `e` to
     * the toggle value. The camera id is b3.u.c (actualCameraId).
     */
    private void hookGetModuleDeviceParam(final ClassLoader cl)
            throws Throwable {
        Class<?> vmClass = Class.forName(VIDEO_MODULE_CLASS, true, cl);
        final Method m = vmClass.getDeclaredMethod("getModuleDeviceParam");
        hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed();
                    try {
                        if (result != null && isVideo1080p60(cl)) {
                            int cameraId = getIntField(result, "c");
                            if (!isUltrawideCamera(cameraId, cl)) {
                                boolean eis = isEisEnabled();
                                findField(result.getClass(), "e")
                                        .setBoolean(result, eis);
                                slog("getModuleDeviceParam: EIS forced to "
                                        + eis + " (1080p60 cam " + cameraId + ")");
                            }
                        }
                    } catch (Throwable t) {
                        slog("getModuleDeviceParam hook failed: " + t);
                    }
                    return result;
                });
        slog("getModuleDeviceParam hooked");
    }

    /**
     * EIS toggle timing fix (v1.10). The EIS decision is cached in
     * b3.v.e at module setup (getModuleDeviceParam), so toggling EIS
     * while the camera is already open in Video mode did not take
     * effect until the module was re-entered — the user saw "toggle
     * OFF but EIS still on". ba.z.q() applies the stabilization mode
     * (CONTROL_VIDEO_STABILIZATION_MODE) from ba.w.I0 every time a
     * capture request is built — including when a recording starts —
     * so this is the last word on EIS. Before-hook: when the video is
     * 1080p60 on the wide lens and the EIS toggle is OFF, force I0 to
     * false so the recording is unstabilized. This ONLY ever disables
     * EIS, never enables it (the G0/p0 hooks + getModuleDeviceParam
     * safety net handle the ON direction), so in Photo mode — where
     * I0 is already false — it is a no-op and cannot accidentally
     * enable EIS. Fail-soft: any failure leaves the request untouched.
     */
    private void hookCaptureRequestEis(final ClassLoader cl)
            throws Throwable {
        Class<?> cClass = Class.forName(C_CLASS, true, cl);
        Class<?> wClass = Class.forName(W_CLASS, true, cl);
        Class<?> zClass = Class.forName(Z_CLASS, true, cl);
        Class<?> builderClass = Class.forName(
                "android.hardware.camera2.CaptureRequest$Builder", true, cl);
        final Method q = zClass.getDeclaredMethod("q", builderClass,
                cClass, wClass);
        final boolean[] firstFired = new boolean[]{false};
        hook(q).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        Object caps = chain.getArg(1);
                        Object wVar = chain.getArg(2);
                        // v1.11: log the FIRST q() call so the log proves
                        // the hook fires (v1.10 had no evidence at all —
                        // the forced-OFF branch only runs when the toggle
                        // is OFF, and the toggle never arrived because
                        // the provider was dead).
                        if (!firstFired[0]) {
                            firstFired[0] = true;
                            boolean i0v = false;
                            try {
                                if (wVar != null) {
                                    i0v = findField(wVar.getClass(), "I0")
                                            .getBoolean(wVar);
                                }
                            } catch (Throwable ignored) {
                            }
                            slog("ba.z.q firing: 1080p60="
                                    + isVideo1080p60(cl) + " uw="
                                    + (caps != null
                                            && isUltrawideCamera(
                                                    getCameraId(caps), cl))
                                    + " eisToggle=" + isEisEnabled()
                                    + " I0=" + i0v);
                        }
                        if (caps != null && wVar != null
                                && isVideo1080p60(cl)
                                && !isUltrawideCamera(getCameraId(caps), cl)
                                && !isEisEnabled()) {
                            Field i0 = findField(wVar.getClass(), "I0");
                            if (i0.getBoolean(wVar)) {
                                i0.setBoolean(wVar, false);
                                slog("ba.z.q: EIS forced OFF (1080p60 cam "
                                        + getCameraId(caps) + ", toggle off)");
                            }
                        }
                    } catch (Throwable t) {
                        slog("ba.z.q hook failed: " + t);
                    }
                    return chain.proceed();
                });
        slog("ba.z.q hooked");
    }

    /**
     * Custom Leica watermark device name (v1.10). The watermark text
     * rendered on saved photos comes from ic.b.x() (= u()[1], the
     * device/product name) via s9.c.b — the WestCoastDeviceWaterMark
     * renderer draws " [name]  | " next to the Leica logo. x() is
     * only called for the watermark (the two s9.c constructions in
     * l8/a and pg/j), so overriding it is targeted. When the
     * custom-watermark toggle is on and a name was typed in the
     * settings, return exactly what the user typed; otherwise pass
     * through to stock. Only applies when the camera's own watermark
     * is enabled — if the watermark is off, no watermark is drawn
     * at all (stock behaviour, untouched).
     */
    private void hookWatermarkName(final ClassLoader cl) throws Throwable {
        Class<?> icbClass = Class.forName(IC_B_CLASS, true, cl);
        final Method x = icbClass.getDeclaredMethod("x");
        hook(x).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        String custom = getWatermarkName();
                        if (custom != null) {
                            slog("ic.b.x: custom watermark name \""
                                    + custom + "\"");
                            return custom;
                        }
                    } catch (Throwable t) {
                        slog("ic.b.x hook failed: " + t);
                    }
                    return chain.proceed();
                });
        slog("ic.b.x hooked");
    }

    /**
     * Recording pills, part 1 (v1.9). FragmentDualCameraAdjust.
     * isInteractive() returns false while recording (r2.isRecording()),
     * which blocks pill taps in Wh(). After-hook: when the stock result
     * is false AND we are in Video mode AND recording, return true so
     * pill taps reach Wh() for DIGITAL zoom during recording. Lens
     * switching during recording is still blocked separately (the
     * gi/fi/Zh/b0 recording checks) and by the stock N5 gate, so this
     * cannot trigger a module restart mid-recording.
     */
    private void hookIsInteractive(final ClassLoader cl) throws Throwable {
        Class<?> fragClass = Class.forName(FRAG_CLASS, true, cl);
        final Method m = fragClass.getDeclaredMethod("isInteractive");
        hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed();
                    try {
                        if (result instanceof Boolean
                                && !((Boolean) result).booleanValue()) {
                            Object frag = chain.getThisObject();
                            if (isVideoMode(frag) && isRecordingFrag(frag)) {
                                slog("isInteractive: forced true (Video, recording — pills work for digital zoom)");
                                return Boolean.TRUE;
                            }
                        }
                    } catch (Throwable t) {
                        slog("isInteractive hook failed: " + t);
                    }
                    return result;
                });
        slog("isInteractive hooked");
    }

    /**
     * Recording pills, part 2 (v1.9). FragmentDualCameraAdjust.bd()
     * (hideZoomButton) is called by the recording-start path (b7/q) to
     * hide the pill bar when recording starts. Skip the hide while
     * recording in Video mode so the pills stay VISIBLE during
     * recording. After recording stops, the normal K6()/bd() flow
     * resumes (this hook only skips when Sh() is true).
     */
    private void hookBd(final ClassLoader cl) throws Throwable {
        Class<?> fragClass = Class.forName(FRAG_CLASS, true, cl);
        final Method m = fragClass.getDeclaredMethod("bd");
        hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        Object frag = chain.getThisObject();
                        if (isVideoMode(frag) && isRecordingFrag(frag)) {
                            slog("bd: skipped during recording (pills stay visible)");
                            return null; // void method; skip the hide
                        }
                    } catch (Throwable t) {
                        slog("bd hook failed: " + t);
                    }
                    return chain.proceed();
                });
        slog("bd hooked");
    }
}
