package com.smoothzoom;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * SmoothZoom settings screen, built to match the reference design:
 * dark rounded floating panel over a dimmed background, header "ALAT"
 * with a circular back arrow, a yellow speed slider, a "KURVA ZOOM"
 * bezier-curve editor with draggable control points, preset pills
 * (Linear / Awal Lambat / Akhir Lambat / Halus Ganda / Lembut / Tes),
 * and a small live preview for the Tes button.
 *
 * v1.8: blue Furina theme (was yellow), a BAHASA / LANGUAGE section
 * (Indonesia default, English option — every label switches live),
 * and a "By sukiAI & iNayy" credit footer (public release).
 *
 * Reachable two ways: from the app drawer (MAIN/LAUNCHER, label
 * "SmoothZoom") and from LSPosed's module settings button
 * (xposedsettings meta-data in the manifest).
 *
 * Everything is built in code (no XML layouts) so the no-Gradle
 * aapt2 build stays simple. Values are persisted via SettingsStore
 * (private SharedPreferences) AND as a JSON file on shared storage
 * (v1.11 — the hook reads the file, because the ContentProvider
 * never resolved from the camera process on this ROM).
 */
public class SettingsActivity extends Activity {

    // v1.8: blue Furina theme (was yellow). Royal blue for accents,
    // ice blue for highlights that must pop on the dark navy card.
    private static final int BLUE = 0xFF3B6FD4;
    private static final int BLUE_LIGHT = 0xFF7FB3E8;
    private static final int PANEL_BG = 0xFF101B2E;
    private static final int CARD_BG = 0xFF16233A;
    private static final int PILL_BG = 0xFF1A2740;
    private static final int PILL_BORDER = 0xFF2E4A7A;
    private static final int GREY_TEXT = 0xFF9E9E9E;
    private static final int TRACK_GREY = 0xFF3A4A66;

    private SettingsStore.Settings settings;

    private TextView title;
    private TextView speedLabel;
    private SeekBar speedSlider;
    private TextView curveHeader;
    private BezierGraphView graphView;
    private TextView demoLabel;
    private TextView demoHint;
    private View demoCircle;
    private ValueAnimator demoAnimator;

    private TextView btnLinear;
    private TextView btnEaseIn;
    private TextView btnEaseOut;
    private TextView btnEaseInOut;
    private TextView btnGentle;
    private TextView btnTest;

    private TextView eisHeader;
    private TextView eisLabel;
    private TextView eisToggle;

    /** v1.12: ShootSteady 60fps (experimental) — toggle + warning note. */
    private TextView ssHeader;
    private TextView ssLabel;
    private TextView ssToggle;
    private TextView ssNote;

    private TextView langHeader;
    private TextView langIdPill;
    private TextView langEnPill;

    /** v1.10: custom Leica watermark — toggle + free-text device name. */
    private TextView wmHeader;
    private TextView wmLabel;
    private TextView wmToggle;
    private EditText wmNameInput;

    /** v1.9: explicit "Terapkan / Apply" button (the user's own
     *  suggestion). It writes ALL current settings (speed, curve,
     *  preset, EIS toggle, language) to storage with a synchronous
     *  commit + notifies the provider, and shows a confirmation toast.
     *  Settings also still apply live without it (ContentObserver +
     *  sync refresh in the hook); the button is the explicit
     *  confirmation the user asked for. */
    private TextView applyButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = SettingsStore.load(this);
        buildUi();
        applySettingsToUi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        persist();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private int dpi(float v) {
        return Math.round(dp(v));
    }

    private GradientDrawable roundedBg(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable roundedBgStroke(int color, float radiusDp,
                                             int strokeColor, int strokeDp) {
        GradientDrawable d = roundedBg(color, radiusDp);
        d.setStroke(dpi(strokeDp), strokeColor);
        return d;
    }

    private void buildUi() {
        // Root: dim scrim, panel centered.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xB3000000);
        root.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        ScrollView scroll = new ScrollView(this);
        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        scrollLp.gravity = Gravity.CENTER;
        scroll.setLayoutParams(scrollLp);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundedBg(PANEL_BG, 28));
        int pad = dpi(20);
        panel.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        int margin = dpi(16);
        panelLp.setMargins(margin, margin, margin, margin);
        panel.setLayoutParams(panelLp);
        scroll.addView(panel);

        // ---- header: back circle + "ALAT" ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.addView(header);

        TextView back = new TextView(this);
        back.setText("\u2039"); // single left-pointing angle quote
        back.setTextColor(Color.WHITE);
        back.setTextSize(26);
        back.setGravity(Gravity.CENTER);
        GradientDrawable backBg = new GradientDrawable();
        backBg.setShape(GradientDrawable.OVAL);
        backBg.setColor(0xFF1A2740);
        back.setBackground(backBg);
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                dpi(44), dpi(44));
        back.setLayoutParams(backLp);
        back.setOnClickListener(v -> finish());
        header.addView(back);

        TextView title = new TextView(this);
        this.title = title;
        title.setText("ALAT");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setLetterSpacing(0.15f);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleLp);
        header.addView(title);

        // spacer to balance the back button, keeps the title centered
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(dpi(44), dpi(44)));
        header.addView(spacer);

        // ---- speed label ----
        speedLabel = new TextView(this);
        speedLabel.setTextColor(Color.WHITE);
        speedLabel.setTextSize(16);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = dpi(18);
        speedLabel.setLayoutParams(labelLp);
        panel.addView(speedLabel);

        // ---- speed slider ----
        speedSlider = new SeekBar(this);
        speedSlider.setMax(SettingsStore.MAX_DURATION_MS
                - SettingsStore.MIN_DURATION_MS);
        styleSlider(speedSlider);
        LinearLayout.LayoutParams sliderLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpi(40));
        sliderLp.topMargin = dpi(10);
        speedSlider.setLayoutParams(sliderLp);
        speedSlider.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar sb, int progress,
                                                  boolean fromUser) {
                        if (!fromUser) {
                            return;
                        }
                        settings = new SettingsStore.Settings(
                                SettingsStore.MIN_DURATION_MS + progress,
                                settings.x1, settings.y1,
                                settings.x2, settings.y2, settings.preset,
                                settings.eisEnabled, settings.language, 0L,
                                settings.watermarkCustom,
                                settings.watermarkName,
                                settings.shootSteady60);
                        updateSpeedLabel();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar sb) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar sb) {
                        persist();
                    }
                });
        panel.addView(speedSlider);

        // ---- "KURVA ZOOM" ----
        TextView curveHeader = new TextView(this);
        this.curveHeader = curveHeader;
        curveHeader.setText("KURVA ZOOM");
        curveHeader.setTextColor(GREY_TEXT);
        curveHeader.setTextSize(14);
        curveHeader.setTypeface(curveHeader.getTypeface(),
                android.graphics.Typeface.BOLD);
        curveHeader.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        chLp.topMargin = dpi(22);
        curveHeader.setLayoutParams(chLp);
        panel.addView(curveHeader);

        // ---- bezier graph ----
        graphView = new BezierGraphView(this);
        LinearLayout.LayoutParams graphLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpi(216));
        graphLp.topMargin = dpi(10);
        graphView.setLayoutParams(graphLp);
        graphView.setOnCurveChangedListener(
                new BezierGraphView.OnCurveChangedListener() {
                    @Override
                    public void onCurveChanged(float x1, float y1,
                                               float x2, float y2) {
                        settings = new SettingsStore.Settings(
                                settings.durationMs, x1, y1, x2, y2,
                                SettingsStore.PRESET_CUSTOM,
                                settings.eisEnabled, settings.language, 0L,
                                settings.watermarkCustom,
                                settings.watermarkName,
                                settings.shootSteady60);
                        refreshPresetHighlight();
                    }

                    @Override
                    public void onCurveChangeFinished(float x1, float y1,
                                                      float x2, float y2) {
                        persist();
                    }
                });
        panel.addView(graphView);

        // ---- preset pills, two rows ----
        LinearLayout row1 = presetRow();
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dpi(16);
        row1.setLayoutParams(rowLp);
        panel.addView(row1);

        btnLinear = presetButton(L("Linear", "Linear"),
                SettingsStore.PRESET_LINEAR);
        btnEaseIn = presetButton(L("Awal Lambat", "Slow Start"),
                SettingsStore.PRESET_EASE_IN);
        btnEaseOut = presetButton(L("Akhir Lambat", "Slow End"),
                SettingsStore.PRESET_EASE_OUT);
        row1.addView(btnLinear);
        row1.addView(btnEaseIn);
        row1.addView(btnEaseOut);

        LinearLayout row2 = presetRow();
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = dpi(10);
        row2.setLayoutParams(row2Lp);
        panel.addView(row2);

        btnEaseInOut = presetButton(L("Halus Ganda", "Double Smooth"),
                SettingsStore.PRESET_EASE_IN_OUT);
        btnGentle = presetButton(L("Lembut", "Gentle"),
                SettingsStore.PRESET_GENTLE);
        btnTest = presetButton(L("\u25B6 Tes", "\u25B6 Test"), null); // play triangle + Tes/Test
        row2.addView(btnEaseInOut);
        row2.addView(btnGentle);
        row2.addView(btnTest);
        btnTest.setOnClickListener(v -> runDemo());

        // ---- demo strip (Tes preview) ----
        LinearLayout demo = new LinearLayout(this);
        demo.setOrientation(LinearLayout.HORIZONTAL);
        demo.setGravity(Gravity.CENTER_VERTICAL);
        demo.setBackground(roundedBg(CARD_BG, 16));
        int demoPad = dpi(14);
        demo.setPadding(demoPad, demoPad, demoPad, demoPad);
        LinearLayout.LayoutParams demoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        demoLp.topMargin = dpi(14);
        demo.setLayoutParams(demoLp);
        panel.addView(demo);

        demoCircle = new View(this);
        GradientDrawable circleBg = new GradientDrawable();
        circleBg.setShape(GradientDrawable.OVAL);
        circleBg.setColor(BLUE_LIGHT);
        demoCircle.setBackground(circleBg);
        LinearLayout.LayoutParams circleLp = new LinearLayout.LayoutParams(
                dpi(48), dpi(48));
        circleLp.rightMargin = dpi(16);
        demoCircle.setLayoutParams(circleLp);
        demoCircle.setScaleX(0.55f);
        demoCircle.setScaleY(0.55f);
        demo.addView(demoCircle);

        demoLabel = new TextView(this);
        demoLabel.setText("0.6x");
        demoLabel.setTextColor(Color.WHITE);
        demoLabel.setTextSize(18);
        demoLabel.setTypeface(demoLabel.getTypeface(),
                android.graphics.Typeface.BOLD);
        demo.addView(demoLabel);

        TextView demoHint = new TextView(this);
        this.demoHint = demoHint;
        demoHint.setText("pratinjau zoom");
        demoHint.setTextColor(GREY_TEXT);
        demoHint.setTextSize(13);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        hintLp.leftMargin = dpi(8);
        demoHint.setLayoutParams(hintLp);
        demoHint.setGravity(Gravity.END);
        demo.addView(demoHint);

        // ---- EIS 1080p 60fps (v1.6) ----
        TextView eisHeader = new TextView(this);
        this.eisHeader = eisHeader;
        eisHeader.setText("EIS 1080p 60fps");
        eisHeader.setTextColor(GREY_TEXT);
        eisHeader.setTextSize(14);
        eisHeader.setTypeface(eisHeader.getTypeface(),
                android.graphics.Typeface.BOLD);
        eisHeader.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams eisHeaderLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        eisHeaderLp.topMargin = dpi(22);
        eisHeader.setLayoutParams(eisHeaderLp);
        panel.addView(eisHeader);

        LinearLayout eisRow = new LinearLayout(this);
        eisRow.setOrientation(LinearLayout.HORIZONTAL);
        eisRow.setGravity(Gravity.CENTER_VERTICAL);
        eisRow.setBackground(roundedBg(CARD_BG, 16));
        int eisPad = dpi(14);
        eisRow.setPadding(eisPad, eisPad, eisPad, eisPad);
        LinearLayout.LayoutParams eisRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        eisRowLp.topMargin = dpi(10);
        eisRow.setLayoutParams(eisRowLp);
        panel.addView(eisRow);

        TextView eisLabel = new TextView(this);
        this.eisLabel = eisLabel;
        eisLabel.setText("Stabilisasi video 1080p60\n(lensa wide 1x)");
        eisLabel.setTextColor(Color.WHITE);
        eisLabel.setTextSize(15);
        LinearLayout.LayoutParams eisLabelLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        eisLabel.setLayoutParams(eisLabelLp);
        eisRow.addView(eisLabel);

        eisToggle = new TextView(this);
        eisToggle.setTextSize(15);
        eisToggle.setGravity(Gravity.CENTER);
        eisToggle.setPadding(dpi(18), dpi(10), dpi(18), dpi(10));
        eisToggle.setOnClickListener(v -> {
            settings = new SettingsStore.Settings(
                    settings.durationMs, settings.x1, settings.y1,
                    settings.x2, settings.y2, settings.preset,
                    !settings.eisEnabled, settings.language, 0L,
                    settings.watermarkCustom, settings.watermarkName,
                settings.shootSteady60);
            refreshEisToggle();
            persist();
        });
        eisRow.addView(eisToggle);

        // ---- SHOOTSTEADY 60FPS (EKSPERIMENTAL) (v1.12) ----
        // Forces ShootSteady (super EIS) to allow 60fps: the stock app
        // hard-codes the ShootSteady profile's fps range to 30-30
        // (c1.v0.p), so enabling ShootSteady always drops 1080p60 to
        // 1080p30. The hook widens the range to 30-60. EXPERIMENTAL:
        // the HAL may not support 60fps in the ShootSteady crop mode —
        // it can fall back to 30fps, fail, or misbehave. Default OFF.
        TextView ssHeader = new TextView(this);
        this.ssHeader = ssHeader;
        ssHeader.setText("SHOOTSTEADY 60FPS (EKSPERIMENTAL)");
        ssHeader.setTextColor(GREY_TEXT);
        ssHeader.setTextSize(14);
        ssHeader.setTypeface(ssHeader.getTypeface(),
                android.graphics.Typeface.BOLD);
        ssHeader.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams ssHeaderLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ssHeaderLp.topMargin = dpi(22);
        ssHeader.setLayoutParams(ssHeaderLp);
        panel.addView(ssHeader);

        LinearLayout ssRow = new LinearLayout(this);
        ssRow.setOrientation(LinearLayout.HORIZONTAL);
        ssRow.setGravity(Gravity.CENTER_VERTICAL);
        ssRow.setBackground(roundedBg(CARD_BG, 16));
        int ssPad = dpi(14);
        ssRow.setPadding(ssPad, ssPad, ssPad, ssPad);
        LinearLayout.LayoutParams ssRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ssRowLp.topMargin = dpi(10);
        ssRow.setLayoutParams(ssRowLp);
        panel.addView(ssRow);

        TextView ssLabel = new TextView(this);
        this.ssLabel = ssLabel;
        ssLabel.setText("ShootSteady 60fps\n(eksperimental)");
        ssLabel.setTextColor(Color.WHITE);
        ssLabel.setTextSize(15);
        LinearLayout.LayoutParams ssLabelLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ssLabel.setLayoutParams(ssLabelLp);
        ssRow.addView(ssLabel);

        ssToggle = new TextView(this);
        ssToggle.setTextSize(15);
        ssToggle.setGravity(Gravity.CENTER);
        ssToggle.setPadding(dpi(18), dpi(10), dpi(18), dpi(10));
        ssToggle.setOnClickListener(v -> {
            settings = new SettingsStore.Settings(
                    settings.durationMs, settings.x1, settings.y1,
                    settings.x2, settings.y2, settings.preset,
                    settings.eisEnabled, settings.language, 0L,
                    settings.watermarkCustom, settings.watermarkName,
                    !settings.shootSteady60);
            refreshSsToggle();
            persist();
        });
        ssRow.addView(ssToggle);

        TextView ssNote = new TextView(this);
        this.ssNote = ssNote;
        ssNote.setText("Eksperimental: paksa ShootSteady ke 60fps. "
                + "Kalau HAL tidak support, video bisa balik ke 30fps "
                + "atau gagal. Matikan kalau ada masalah.");
        ssNote.setTextColor(GREY_TEXT);
        ssNote.setTextSize(12);
        LinearLayout.LayoutParams ssNoteLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ssNoteLp.topMargin = dpi(8);
        ssNote.setLayoutParams(ssNoteLp);
        panel.addView(ssNote);

        // ---- BAHASA / LANGUAGE (v1.8) ----
        TextView langHeader = new TextView(this);
        this.langHeader = langHeader;
        langHeader.setText("BAHASA");
        langHeader.setTextColor(GREY_TEXT);
        langHeader.setTextSize(14);
        langHeader.setTypeface(langHeader.getTypeface(),
                android.graphics.Typeface.BOLD);
        langHeader.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams langHeaderLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        langHeaderLp.topMargin = dpi(22);
        langHeader.setLayoutParams(langHeaderLp);
        panel.addView(langHeader);

        LinearLayout langRow = presetRow();
        LinearLayout.LayoutParams langRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        langRowLp.topMargin = dpi(10);
        langRow.setLayoutParams(langRowLp);
        panel.addView(langRow);

        langIdPill = langButton("Indonesia", SettingsStore.LANG_ID);
        langEnPill = langButton("English", SettingsStore.LANG_EN);
        langRow.addView(langIdPill);
        langRow.addView(langEnPill);

        // ---- WATERMARK / TANDA AIR (v1.10) ----
        // Custom Leica watermark device name: a toggle + a FREE-TEXT
        // field (the user types any device name). The hook returns the
        // typed name from ic.b.x() when the toggle is on; otherwise the
        // stock device name is used. Only visible when the camera's own
        // watermark is enabled.
        TextView wmHeader = new TextView(this);
        this.wmHeader = wmHeader;
        wmHeader.setText("TANDA AIR");
        wmHeader.setTextColor(GREY_TEXT);
        wmHeader.setTextSize(14);
        wmHeader.setTypeface(wmHeader.getTypeface(),
                android.graphics.Typeface.BOLD);
        wmHeader.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams wmHeaderLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wmHeaderLp.topMargin = dpi(22);
        wmHeader.setLayoutParams(wmHeaderLp);
        panel.addView(wmHeader);

        LinearLayout wmRow = new LinearLayout(this);
        wmRow.setOrientation(LinearLayout.HORIZONTAL);
        wmRow.setGravity(Gravity.CENTER_VERTICAL);
        wmRow.setBackground(roundedBg(CARD_BG, 16));
        int wmPad = dpi(14);
        wmRow.setPadding(wmPad, wmPad, wmPad, wmPad);
        LinearLayout.LayoutParams wmRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wmRowLp.topMargin = dpi(10);
        wmRow.setLayoutParams(wmRowLp);
        panel.addView(wmRow);

        TextView wmLabel = new TextView(this);
        this.wmLabel = wmLabel;
        wmLabel.setText("Watermark kustom");
        wmLabel.setTextColor(Color.WHITE);
        wmLabel.setTextSize(15);
        LinearLayout.LayoutParams wmLabelLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        wmLabel.setLayoutParams(wmLabelLp);
        wmRow.addView(wmLabel);

        wmToggle = new TextView(this);
        wmToggle.setTextSize(15);
        wmToggle.setGravity(Gravity.CENTER);
        wmToggle.setPadding(dpi(18), dpi(10), dpi(18), dpi(10));
        wmToggle.setOnClickListener(v -> {
            settings = new SettingsStore.Settings(
                    settings.durationMs, settings.x1, settings.y1,
                    settings.x2, settings.y2, settings.preset,
                    settings.eisEnabled, settings.language, 0L,
                    !settings.watermarkCustom, settings.watermarkName,
                settings.shootSteady60);
            refreshWmToggle();
            persist();
        });
        wmRow.addView(wmToggle);

        // Free-text device name. Saved when the field loses focus (and
        // on pause / Terapkan); typing only updates the in-memory copy
        // so a commit() is not run on every keystroke.
        EditText wmName = new EditText(this);
        this.wmNameInput = wmName;
        wmName.setTextColor(Color.WHITE);
        wmName.setHintTextColor(GREY_TEXT);
        wmName.setTextSize(15);
        wmName.setSingleLine(true);
        wmName.setBackground(roundedBg(CARD_BG, 16));
        int wmNamePad = dpi(14);
        wmName.setPadding(wmNamePad, wmNamePad, wmNamePad, wmNamePad);
        LinearLayout.LayoutParams wmNameLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wmNameLp.topMargin = dpi(10);
        wmName.setLayoutParams(wmNameLp);
        wmName.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start,
                                         int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start,
                                      int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String typed = s == null ? "" : s.toString();
                if (!typed.equals(settings.watermarkName)) {
                    settings = new SettingsStore.Settings(
                            settings.durationMs, settings.x1, settings.y1,
                            settings.x2, settings.y2, settings.preset,
                            settings.eisEnabled, settings.language, 0L,
                            settings.watermarkCustom, typed,
                            settings.shootSteady60);
                }
            }
        });
        wmName.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                persist();
            }
        });
        panel.addView(wmName);

        // ---- Terapkan / Apply (v1.9) ----
        // Full-width filled blue button: writes everything now and
        // confirms with a toast. (Live updates also work without it.)
        TextView apply = new TextView(this);
        this.applyButton = apply;
        apply.setText("Terapkan");
        apply.setTextColor(Color.WHITE);
        apply.setTextSize(16);
        apply.setTypeface(apply.getTypeface(),
                android.graphics.Typeface.BOLD);
        apply.setGravity(Gravity.CENTER);
        apply.setPadding(dpi(12), dpi(14), dpi(12), dpi(14));
        GradientDrawable applyBg = new GradientDrawable();
        applyBg.setColor(BLUE);
        applyBg.setCornerRadius(dp(24));
        apply.setBackground(applyBg);
        LinearLayout.LayoutParams applyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        applyLp.topMargin = dpi(20);
        apply.setLayoutParams(applyLp);
        apply.setOnClickListener(v -> {
            persist();
            promptFileAccessIfNeeded();
            android.widget.Toast.makeText(this,
                    L("Pengaturan diterapkan", "Settings applied"),
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        panel.addView(apply);

        // ---- credit (v1.8, public release) ----
        // Same in both languages — it is a name, not translated.
        TextView credit = new TextView(this);
        credit.setText("By sukiAI & iNayy");
        credit.setTextColor(BLUE_LIGHT);
        credit.setTextSize(13);
        credit.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams creditLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        creditLp.topMargin = dpi(18);
        credit.setLayoutParams(creditLp);
        panel.addView(credit);

        setContentView(root);
    }

    private LinearLayout presetRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    /** A preset pill; preset==null means the Tes button (not a curve). */
    private TextView presetButton(final String label, final String preset) {
        final TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dpi(6), dpi(12), dpi(6), dpi(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dpi(4);
        lp.rightMargin = dpi(4);
        b.setLayoutParams(lp);
        b.setBackground(roundedBgStroke(PILL_BG, 24, PILL_BORDER, 1));
        if (preset != null) {
            b.setOnClickListener(v -> applyPreset(preset));
        }
        return b;
    }

    private void applyPreset(String preset) {
        float[] c = SettingsStore.presetCurve(preset);
        if (c == null) {
            return;
        }
        settings = new SettingsStore.Settings(
                settings.durationMs, c[0], c[1], c[2], c[3], preset,
                settings.eisEnabled, settings.language, 0L,
                settings.watermarkCustom, settings.watermarkName,
                settings.shootSteady60);
        graphView.setCurve(c[0], c[1], c[2], c[3]);
        refreshPresetHighlight();
        persist();
    }

    // ---- language (v1.8) ----

    private boolean isEnglish() {
        return SettingsStore.isEnglish(settings.language);
    }

    /** Localized string: Indonesian by default, English when chosen. */
    private String L(String id, String en) {
        return isEnglish() ? en : id;
    }

    /** Apply a language immediately: rebuild every label, persist. */
    private void applyLanguage(String lang) {
        if (lang == null || lang.equals(settings.language)) {
            return;
        }
        settings = new SettingsStore.Settings(
                settings.durationMs, settings.x1, settings.y1,
                settings.x2, settings.y2, settings.preset,
                settings.eisEnabled, lang, 0L,
                settings.watermarkCustom, settings.watermarkName,
                settings.shootSteady60);
        refreshLanguage();
        persist();
    }

    /** A language pill; tapping it switches the whole UI at once. */
    private TextView langButton(final String label, final String lang) {
        final TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dpi(6), dpi(12), dpi(6), dpi(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dpi(4);
        lp.rightMargin = dpi(4);
        b.setLayoutParams(lp);
        b.setBackground(roundedBgStroke(PILL_BG, 24, PILL_BORDER, 1));
        b.setOnClickListener(v -> applyLanguage(lang));
        return b;
    }

    /** Rewrite every user-visible string for the current language. */
    private void refreshLanguage() {
        if (title != null) {
            title.setText(L("ALAT", "TOOLS"));
        }
        updateSpeedLabel();
        if (curveHeader != null) {
            curveHeader.setText(L("KURVA ZOOM", "ZOOM CURVE"));
        }
        if (btnLinear != null) {
            btnLinear.setText(L("Linear", "Linear"));
        }
        if (btnEaseIn != null) {
            btnEaseIn.setText(L("Awal Lambat", "Slow Start"));
        }
        if (btnEaseOut != null) {
            btnEaseOut.setText(L("Akhir Lambat", "Slow End"));
        }
        if (btnEaseInOut != null) {
            btnEaseInOut.setText(L("Halus Ganda", "Double Smooth"));
        }
        if (btnGentle != null) {
            btnGentle.setText(L("Lembut", "Gentle"));
        }
        if (btnTest != null) {
            btnTest.setText(L("\u25B6 Tes", "\u25B6 Test"));
        }
        if (demoHint != null) {
            demoHint.setText(L("pratinjau zoom", "zoom preview"));
        }
        if (eisHeader != null) {
            eisHeader.setText("EIS 1080p 60fps");
        }
        if (eisLabel != null) {
            eisLabel.setText(L("Stabilisasi video 1080p60\n(lensa wide 1x)",
                    "Video stabilization 1080p60\n(wide lens 1x)"));
        }
        if (ssHeader != null) {
            ssHeader.setText(L("SHOOTSTEADY 60FPS (EKSPERIMENTAL)",
                    "SHOOTSTEADY 60FPS (EXPERIMENTAL)"));
        }
        if (ssLabel != null) {
            ssLabel.setText(L("ShootSteady 60fps\n(eksperimental)",
                    "ShootSteady 60fps\n(experimental)"));
        }
        if (ssNote != null) {
            ssNote.setText(L("Eksperimental: paksa ShootSteady ke 60fps. "
                            + "Kalau HAL tidak support, video bisa balik ke "
                            + "30fps atau gagal. Matikan kalau ada masalah.",
                    "Experimental: force ShootSteady to 60fps. "
                            + "If the HAL does not support it, video may "
                            + "fall back to 30fps or fail. Turn it off if "
                            + "anything goes wrong."));
        }
        refreshSsToggle();
        if (langHeader != null) {
            langHeader.setText(L("BAHASA", "LANGUAGE"));
        }
        if (wmHeader != null) {
            wmHeader.setText(L("TANDA AIR", "WATERMARK"));
        }
        if (wmLabel != null) {
            wmLabel.setText(L("Watermark kustom", "Custom watermark"));
        }
        if (wmNameInput != null) {
            wmNameInput.setHint(L("Nama perangkat (mis. Redmi Note 10 Pro)",
                    "Device name (e.g. Redmi Note 10 Pro)"));
        }
        refreshWmToggle();
        if (applyButton != null) {
            applyButton.setText(L("Terapkan", "Apply"));
        }
        refreshLanguagePills();
    }

    /** Watermark toggle pill: blue border + "NYALA" when on, grey + "MATI" when off. */
    private void refreshWmToggle() {
        if (wmToggle == null) {
            return;
        }
        if (settings.watermarkCustom) {
            wmToggle.setText(L("NYALA", "ON"));
            wmToggle.setTextColor(Color.WHITE);
            wmToggle.setBackground(roundedBgStroke(PILL_BG, 24, BLUE, 2));
        } else {
            wmToggle.setText(L("MATI", "OFF"));
            wmToggle.setTextColor(GREY_TEXT);
            wmToggle.setBackground(roundedBgStroke(PILL_BG, 24, PILL_BORDER, 1));
        }
        if (wmNameInput != null) {
            wmNameInput.setEnabled(settings.watermarkCustom);
            wmNameInput.setAlpha(settings.watermarkCustom ? 1.0f : 0.5f);
        }
    }

    private void refreshLanguagePills() {
        setPillSelected(langIdPill,
                SettingsStore.LANG_ID.equals(settings.language));
        setPillSelected(langEnPill,
                SettingsStore.LANG_EN.equals(settings.language));
    }

    private void refreshPresetHighlight() {
        setPillSelected(btnLinear,
                SettingsStore.PRESET_LINEAR.equals(settings.preset));
        setPillSelected(btnEaseIn,
                SettingsStore.PRESET_EASE_IN.equals(settings.preset));
        setPillSelected(btnEaseOut,
                SettingsStore.PRESET_EASE_OUT.equals(settings.preset));
        setPillSelected(btnEaseInOut,
                SettingsStore.PRESET_EASE_IN_OUT.equals(settings.preset));
        setPillSelected(btnGentle,
                SettingsStore.PRESET_GENTLE.equals(settings.preset));
    }

    private void setPillSelected(TextView pill, boolean selected) {
        if (pill == null) {
            return;
        }
        if (selected) {
            pill.setBackground(roundedBgStroke(PILL_BG, 24, BLUE, 2));
        } else {
            pill.setBackground(roundedBgStroke(PILL_BG, 24, PILL_BORDER, 1));
        }
    }

    private void applySettingsToUi() {
        speedSlider.setProgress(
                settings.durationMs - SettingsStore.MIN_DURATION_MS);
        refreshLanguage();
        graphView.setCurve(settings.x1, settings.y1,
                settings.x2, settings.y2);
        refreshPresetHighlight();
        refreshEisToggle();
        refreshSsToggle();
        refreshWmToggle();
        if (wmNameInput != null
                && !settings.watermarkName.equals(
                        wmNameInput.getText().toString())) {
            wmNameInput.setText(settings.watermarkName);
        }
    }

    /** EIS toggle pill: blue border + "NYALA" when on, grey + "MATI" when off. */
    private void refreshEisToggle() {
        if (eisToggle == null) {
            return;
        }
        if (settings.eisEnabled) {
            eisToggle.setText(L("NYALA", "ON"));
            eisToggle.setTextColor(Color.WHITE);
            eisToggle.setBackground(roundedBgStroke(PILL_BG, 24, BLUE, 2));
        } else {
            eisToggle.setText(L("MATI", "OFF"));
            eisToggle.setTextColor(GREY_TEXT);
            eisToggle.setBackground(roundedBgStroke(PILL_BG, 24, PILL_BORDER, 1));
        }
    }

    /** ShootSteady 60fps toggle pill (v1.12): same NYALA/MATI style
     *  as the EIS toggle. */
    private void refreshSsToggle() {
        if (ssToggle == null) {
            return;
        }
        if (settings.shootSteady60) {
            ssToggle.setText(L("NYALA", "ON"));
            ssToggle.setTextColor(Color.WHITE);
            ssToggle.setBackground(roundedBgStroke(PILL_BG, 24, BLUE, 2));
        } else {
            ssToggle.setText(L("MATI", "OFF"));
            ssToggle.setTextColor(GREY_TEXT);
            ssToggle.setBackground(roundedBgStroke(PILL_BG, 24, PILL_BORDER, 1));
        }
    }

    private void updateSpeedLabel() {
        int ms = settings.durationMs;
        double mult = ms / (double) SettingsStore.DEFAULT_DURATION_MS;
        String multStr;
        if (mult >= 1.0) {
            multStr = Math.round(mult) + "\u00D7"; // x
        } else {
            multStr = String.format(Locale.US, "%.1f\u00D7", mult);
        }
        speedLabel.setText(L("Kecepatan Zoom Halus: ", "Smooth Zoom Speed: ")
                + ms + " ms / " + multStr);
    }

    private void persist() {
        SettingsStore.save(this, settings);
    }

    /**
     * v1.11: after an explicit Terapkan tap (NOT onPause — that would
     * yank the user to a system page when they just press Back), check
     * whether the shared settings file could be written. The hook
     * reads /sdcard/SmoothZoom/settings.json, which needs all-files
     * access on Android 11+. If the public copy failed, tell the user
     * once and open the system page where they can grant it (the
     * app-external copy is a fallback, but the camera may not be able
     * to read another app's data dir).
     */
    private void promptFileAccessIfNeeded() {
        int written = SettingsStore.lastFileWriteResult();
        if ((written & SettingsStore.FILE_WRITE_PUBLIC) == 0) {
            if (Build.VERSION.SDK_INT >= 30
                    && !Environment.isExternalStorageManager()) {
                Toast.makeText(this,
                        L("Beri izin \"Akses semua file\" agar pengaturan "
                                        + "terbaca kamera",
                                "Grant \"All files access\" so the camera "
                                        + "can read the settings"),
                        Toast.LENGTH_LONG).show();
                try {
                    Intent i = new Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Throwable t1) {
                    try {
                        startActivity(new Intent(
                                Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private TimeInterpolator currentInterpolator() {
        try {
            return new PathInterpolator(
                    SettingsStore.clampX(settings.x1),
                    SettingsStore.clampY(settings.y1),
                    SettingsStore.clampX(settings.x2),
                    SettingsStore.clampY(settings.y2));
        } catch (Throwable ignored) {
            return new LinearInterpolator();
        }
    }

    /** "Tes": preview the zoom with the current speed + curve. */
    private void runDemo() {
        if (demoAnimator != null && demoAnimator.isRunning()) {
            demoAnimator.cancel();
        }
        final View circle = demoCircle;
        final TextView label = demoLabel;
        demoAnimator = ValueAnimator.ofFloat(0.6f, 5.0f);
        demoAnimator.setDuration(settings.durationMs);
        demoAnimator.setInterpolator(currentInterpolator());
        demoAnimator.setRepeatCount(1);
        demoAnimator.setRepeatMode(ValueAnimator.REVERSE);
        demoAnimator.addUpdateListener(animation -> {
            float v = ((Float) animation.getAnimatedValue()).floatValue();
            label.setText(String.format(Locale.US, "%.1fx", v));
            float s = 0.55f + (v - 0.6f) / 4.4f * 0.75f;
            circle.setScaleX(s);
            circle.setScaleY(s);
        });
        demoAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                label.setText("0.6x");
                circle.setScaleX(0.55f);
                circle.setScaleY(0.55f);
            }

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                label.setText("0.6x");
                circle.setScaleX(0.55f);
                circle.setScaleY(0.55f);
            }
        });
        demoAnimator.start();
    }

    /** Blue progress / grey track / big white thumb, like the reference. */
    private void styleSlider(SeekBar bar) {
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(TRACK_GREY);
        trackBg.setCornerRadius(dp(4));
        trackBg.setSize(dpi(100), dpi(8));

        GradientDrawable trackFg = new GradientDrawable();
        trackFg.setColor(BLUE);
        trackFg.setCornerRadius(dp(4));
        trackFg.setSize(dpi(100), dpi(8));

        ClipDrawable clip = new ClipDrawable(
                trackFg, Gravity.LEFT, ClipDrawable.HORIZONTAL);
        Drawable[] layers = {trackBg, clip};
        LayerDrawable progress = new LayerDrawable(layers);
        progress.setId(0, android.R.id.background);
        progress.setId(1, android.R.id.progress);
        bar.setProgressDrawable(progress);

        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(Color.WHITE);
        thumb.setStroke(dpi(1), 0xFFDDDDDD);
        thumb.setSize(dpi(28), dpi(28));
        bar.setThumb(thumb);

        bar.setSplitTrack(false);
    }
}
