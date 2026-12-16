package com.thor.fix120hz;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    static {
        System.loadLibrary("thor_120hz");
    }

    private static final String PREF_SAVE_DIR = "save_dir";
    private static final String DEFAULT_SAVE_DIR = "/data/local/tmp";

    private static final String PREF_SCRIPT_SAVE_DIR = "script_save_dir";
    private static final String PREF_SCRIPT_MODE = "script_mode";

    private String getSaveDir() {
        if (ScriptBridge.scriptMode) {
            return getPreferences(MODE_PRIVATE).getString(
                PREF_SCRIPT_SAVE_DIR, ScriptBridge.scriptsDir(this).getAbsolutePath());
        }
        return getPreferences(MODE_PRIVATE).getString(PREF_SAVE_DIR, DEFAULT_SAVE_DIR);
    }

    private void setSaveDir(String dir) {
        getPreferences(MODE_PRIVATE).edit()
            .putString(ScriptBridge.scriptMode ? PREF_SCRIPT_SAVE_DIR : PREF_SAVE_DIR, dir).apply();
    }

    private native int[] nativeStockCurves();
    private native int[] nativeComputeCurves(
        double master,
        double rLow, double rMid, double rHigh, double rWhite,
        double gLow, double gMid, double gHigh, double gWhite,
        double bLow, double bMid, double bHigh, double bWhite
    );
    private native String nativeBuildApplyCmd(
        double master,
        double rLow, double rMid, double rHigh, double rWhite,
        double gLow, double gMid, double gHigh, double gWhite,
        double bLow, double bMid, double bHigh, double bWhite,
        boolean withInit
    );
    private native String nativeBuildRestore60Cmd();
    private native String nativeBuildShScript(
        double master,
        double rLow, double rMid, double rHigh, double rWhite,
        double gLow, double gMid, double gHigh, double gWhite,
        double bLow, double bMid, double bHigh, double bWhite
    );
    private native double[] nativeParseShCurves(String contents);
    private native int[] nativeParseShCurvesExact(String contents);
    private native String nativeBuildExactApplyCmd(int[] taps, boolean top, boolean withInit);
    private native String nativeBuildExactShScript(int[] taps, boolean top);
    private native String nativeBakeDtbo(
        String inImg, String outImg, String dtsiOut,
        double master,
        double rLow, double rMid, double rHigh, double rWhite,
        double gLow, double gMid, double gHigh, double gWhite,
        double bLow, double bMid, double bHigh, double bWhite
    );
    private native String nativeBakeDtboExact(String inImg, String outImg, String dtsiOut, int[] taps);

    private native int[] nativeTopStockCurves();
    private native int[] nativeTopComputeCurves(
        double master,
        double rLow, double rMid, double rHigh, double rWhite,
        double gLow, double gMid, double gHigh, double gWhite,
        double bLow, double bMid, double bHigh, double bWhite
    );
    private native String nativeTopBuildApplyCmd(
        double master,
        double rLow, double rMid, double rHigh, double rWhite,
        double gLow, double gMid, double gHigh, double gWhite,
        double bLow, double bMid, double bHigh, double bWhite
    );
    private native String nativeTopBuildShScript(
        double master,
        double rLow, double rMid, double rHigh, double rWhite,
        double gLow, double gMid, double gHigh, double gWhite,
        double bLow, double bMid, double bHigh, double bWhite
    );
    private native double[] nativeTopParseShCurves(String contents);
    private native int[] nativeTopParseShCurvesExact(String contents);

    /** Bottom 120 Hz fix defaults (Reset Sliders on the Bottom tab). */
    private static final int[] BOTTOM_DEFAULTS = new int[]{
        75,
        44, 48, 51, 51,
        29, 40, 50, 51,
        36, 44, 51, 52
    };

    private final int[] valsBottom = new int[]{
        75, // master (75 = 1.000 stock)
        44, 48, 51, 51, // R low (1), mid (9), high (19), white (33)
        29, 40, 50, 51, // G low (1), mid (9), high (19), white (33)
        36, 44, 51, 52  // B low (1), mid (9), high (19), white (33)
    };
    private final int[] valsTop = new int[]{
        75,
        75, 75, 75, 75,
        75, 75, 75, 75,
        75, 75, 75, 75
    };

    private boolean isTopTab = false;
    private Button panelBtn;
    private Button hzBtn;
    private Button settingsBtn;
    private Button startBtn;
    private ScrollView scroll;
    private LinearLayout sliderPage;
    private LinearLayout settingsPage;
    private boolean showingSettings = false;
    private Button dtboBtn;
    /** bars/valLabels 0..12 are the tap controls; 13 is Contrast. */
    private static final int IDX_CONTRAST = 13;
    private final VSlider[] bars = new VSlider[14];
    private final TextView[] valLabels = new TextView[14];
    /** 75 = neutral. Stretches each panel's curve around its Mid anchor. */
    private int contrastBottom = 75;
    private int contrastTop = 75;
    /**
     * Bottom panel mode. true: 120 Hz RAM bypass with the tuned curve (sliders live).
     * false: 60 Hz stock (B9 11 + stock curve, sliders ignored).
     */
    private boolean mode120 = true;
    private CurveView curveView;
    private CheckBox autoBox;
    private CheckBox bgBox;
    private CheckBox wakeBox;
    private TextView statusText;
    private CheckBox scriptBox;
    private LinearLayout scriptRow;
    private TextView bridgeStatus;
    private final Set<String> shownScriptHints = new HashSet<>();
    private int[] stockCurves;
    private int[] topStockCurves;
    private int[] exactBottomCurves;
    private int[] exactTopCurves;
    private volatile boolean busy = false;
    private volatile boolean pendingLive = false;

    private int[] activeVals() {
        return isTopTab ? valsTop : valsBottom;
    }

    // ------------------------------------------------------------------ remembered curves

    /** Remembers both panels' sliders and any loaded exact curves. Call after every change. */
    private void saveCurves() {
        getPreferences(MODE_PRIVATE).edit()
            .putString("vals_bottom", joinInts(valsBottom))
            .putString("vals_top", joinInts(valsTop))
            .putString("exact_bottom", joinInts(exactBottomCurves))
            .putString("exact_top", joinInts(exactTopCurves))
            .putInt("contrast_bottom", contrastBottom)
            .putInt("contrast_top", contrastTop)
            .apply();
    }

    /** Restores the app's values only; nothing is sent to the panels. Bad data leaves the defaults. */
    private void restoreCurves() {
        SharedPreferences p = getPreferences(MODE_PRIVATE);
        int[] bottom = splitInts(p.getString("vals_bottom", null), 13, 1, 100);
        int[] top = splitInts(p.getString("vals_top", null), 13, 1, 100);
        if (bottom != null) System.arraycopy(bottom, 0, valsBottom, 0, 13);
        if (top != null) System.arraycopy(top, 0, valsTop, 0, 13);
        exactBottomCurves = splitInts(p.getString("exact_bottom", null), 102, 0, 1023);
        exactTopCurves = splitInts(p.getString("exact_top", null), 60, 0, 2047);
        contrastBottom = Math.max(1, Math.min(100, p.getInt("contrast_bottom", 75)));
        contrastTop = Math.max(1, Math.min(100, p.getInt("contrast_top", 75)));
        mode120 = p.getBoolean("mode_120", true);
    }

    private static String joinInts(int[] v) {
        if (v == null) return null; // putString(key, null) removes the key
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length; i++) b.append(i == 0 ? "" : ",").append(v[i]);
        return b.toString();
    }

    /** Null unless text holds exactly count numbers, all within min..max. */
    private static int[] splitInts(String text, int count, int min, int max) {
        if (text == null) return null;
        String[] parts = text.split(",");
        if (parts.length != count) return null;
        int[] out = new int[count];
        try {
            for (int i = 0; i < count; i++) {
                out[i] = Integer.parseInt(parts[i]);
                if (out[i] < min || out[i] > max) return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    /**
     * Slider value as a curve factor (75 = 1.000), with the panel's Contrast folded in.
     * Contrast k = 2^((c - 75) / 50) pivots on Mid: Low / k, High * sqrt(k), White * k. Master and
     * Mid are unchanged, and tap 0 stays at 0, so black stays black.
     */
    private double s(int[] v, int idx) {
        double f = v[idx] / 75.0;
        int con = (v == valsTop) ? contrastTop : contrastBottom;
        if (con == 75 || idx == 0) return f;
        double k = Math.pow(2.0, (con - 75) / 50.0);
        switch (idx) {
            case 1: case 5: case 9: return f / k;
            case 3: case 7: case 11: return f * Math.sqrt(k);
            case 4: case 8: case 12: return f * k;
            default: return f;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScriptBridge.init(this);
        ScriptBridge.scriptMode = getPreferences(MODE_PRIVATE).getBoolean(PREF_SCRIPT_MODE, false);
        stockCurves = nativeStockCurves();
        topStockCurves = nativeTopStockCurves();
        restoreCurves();

        // No title bar: the screen space goes to the curve and sliders.
        ActionBar ab = getActionBar();
        if (ab != null) ab.hide();

        // Pinned header: panel and Hz toggles, Settings, Start Script and status on the left, the curve on the right.
        // Only the controls below it scroll, so the curve stays in view while you adjust.
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(28, 20, 28, 12);
        header.setBackgroundColor(0xFF101014);

        LinearLayout headLeft = new LinearLayout(this);
        headLeft.setOrientation(LinearLayout.VERTICAL);
        header.addView(headLeft, new LinearLayout.LayoutParams(640, ViewGroup.LayoutParams.MATCH_PARENT));

        // Each button shows the current state and toggles it.
        LinearLayout headRow1 = new LinearLayout(this);
        headRow1.setOrientation(LinearLayout.HORIZONTAL);
        panelBtn = addBtn(headRow1, "", () -> switchTab(!isTopTab));
        hzBtn = addBtn(headRow1, "", this::onHzButton);
        hzBtn.setOnLongClickListener(v -> { reapplyCurrent(); return true; });
        headLeft.addView(headRow1);

        LinearLayout headRow2 = new LinearLayout(this);
        headRow2.setOrientation(LinearLayout.HORIZONTAL);
        settingsBtn = addBtn(headRow2, "Settings", this::toggleSettings);
        startBtn = addBtn(headRow2, "Make Start Script", this::makeStartScript);
        headLeft.addView(headRow2);

        statusText = new TextView(this);
        statusText.setText("Ready.");
        statusText.setTextSize(13f);
        statusText.setTextColor(0xFFCCCCDD);
        statusText.setMaxLines(3);
        statusText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusText.setPadding(6, 10, 6, 0);
        headLeft.addView(statusText);

        curveView = new CurveView(this);
        curveView.setFocusable(false);
        LinearLayout.LayoutParams cvLp = new LinearLayout.LayoutParams(0, 380, 1f);
        cvLp.leftMargin = 20;
        header.addView(curveView, cvLp);

        screen.addView(header, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View headDiv = new View(this);
        headDiv.setBackgroundColor(0xFF333340);
        screen.addView(headDiv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 2));

        scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 16, 28, 28);
        scroll.addView(root);
        screen.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Tap sliders, stood up like an equalizer: one column per control, grouped by color.
        String[] groupTitles = new String[]{"Master", "White", "Red", "Green", "Blue"};
        int[] groupColors = new int[]{0xFFCCCCDD, 0xFFEEEEEE, 0xFFFF6666, 0xFF66DD66, 0xFF66A6FF};
        int[][] groupIdx = new int[][]{
            new int[]{0, IDX_CONTRAST},
            new int[]{4, 8, 12},
            new int[]{1, 2, 3},
            new int[]{5, 6, 7},
            new int[]{9, 10, 11}
        };
        String[][] colNames = new String[][]{
            new String[]{"Bright", "Contrast"},
            new String[]{"Red", "Green", "Blue"},
            new String[]{"Low", "Mid", "High"},
            new String[]{"Low", "Mid", "High"},
            new String[]{"Low", "Mid", "High"}
        };
        int[] whiteCols = new int[]{0xFFFF5555, 0xFF55DD55, 0xFF5599FF};

        LinearLayout sliderPanel = new LinearLayout(this);
        sliderPanel.setOrientation(LinearLayout.HORIZONTAL);
        for (int g = 0; g < groupTitles.length; g++) {
            LinearLayout group = new LinearLayout(this);
            group.setOrientation(LinearLayout.VERTICAL);
            group.setPadding(6, 4, 6, 4);
            GradientDrawable gbg = new GradientDrawable();
            gbg.setColor(0xFF17171D);
            gbg.setCornerRadius(12f);
            group.setBackground(gbg);

            TextView gh = new TextView(this);
            gh.setText(groupTitles[g]);
            gh.setTextSize(14f);
            gh.setTextColor(groupColors[g]);
            gh.setGravity(Gravity.CENTER);
            group.addView(gh);

            LinearLayout cols = new LinearLayout(this);
            cols.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < groupIdx[g].length; c++) {
                final int idx = groupIdx[g][c];
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);

                TextView vLbl = new TextView(this);
                vLbl.setGravity(Gravity.CENTER);
                vLbl.setTextColor(0xFFFFFFFF);
                valLabels[idx] = vLbl;
                col.addView(vLbl, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                VSlider sb = new VSlider(this);
                sb.setAccent(g == 1 ? whiteCols[c] : groupColors[g]);
                sb.setOnExitDown(() -> hzBtn.requestFocus());
                bars[idx] = sb;
                col.addView(sb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300));

                TextView nLbl = new TextView(this);
                nLbl.setText(colNames[g][c]);
                nLbl.setTextSize(13f);
                nLbl.setTextColor(0xFFAAAACC);
                nLbl.setGravity(Gravity.CENTER);
                col.addView(nLbl, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                sb.setListener(new VSlider.Listener() {
                    @Override
                    public void onValue(VSlider s, int value, boolean fromUser) {
                        if (!fromUser) return;
                        if (isTopTab) exactTopCurves = null; else exactBottomCurves = null;
                        if (idx == IDX_CONTRAST) {
                            if (isTopTab) contrastTop = value; else contrastBottom = value;
                        } else {
                            activeVals()[idx] = value;
                        }
                        valLabels[idx].setText(String.valueOf(value));
                        refreshPlot();
                        saveCurves();
                        if (autoBox.isChecked()) requestLiveApply();
                    }
                    @Override
                    public void onRelease(VSlider s) {
                        if (autoBox.isChecked()) requestLiveApply();
                    }
                });
                cols.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            group.addView(cols);
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, groupIdx[g].length);
            gLp.setMargins(4, 0, 4, 0);
            sliderPanel.addView(group, gLp);
        }
        root.addView(sliderPanel);

        TextView sliderHint = new TextView(this);
        sliderHint.setText("75 = stock. Contrast darkens the lows and lifts the highs (black stays black). "
            + "Hold the Hz button to re-send the current mode. "
            + "Controller: Up/Down adjusts, Left/Right picks a slider, A or Y jumps to the header buttons, L1/R1 switch panel.");
        sliderHint.setTextSize(12f);
        sliderHint.setTextColor(0xFF8888AA);
        sliderHint.setPadding(4, 8, 4, 0);
        root.addView(sliderHint);

        // Everything else lives on the Settings page, which takes the sliders' place.
        sliderPage = root;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 16, 28, 28);
        settingsPage = root;

        autoBox = new CheckBox(this);
        autoBox.setText("Live apply while dragging");
        autoBox.setChecked(getPreferences(MODE_PRIVATE).getBoolean("live_apply", true));
        autoBox.setOnCheckedChangeListener((b, checked) ->
            getPreferences(MODE_PRIVATE).edit().putBoolean("live_apply", checked).apply());
        autoBox.setFocusable(true);
        autoBox.setOnFocusChangeListener((v, hasFocus) ->
            autoBox.setBackgroundColor(hasFocus ? 0xFF28324A : 0x00000000));
        root.addView(autoBox);

        bgBox = new CheckBox(this);
        bgBox.setText("Keep alive in background");
        bgBox.setChecked(getPreferences(MODE_PRIVATE).getBoolean("bg_service", true));
        bgBox.setFocusable(true);
        bgBox.setOnFocusChangeListener((v, hasFocus) ->
            bgBox.setBackgroundColor(hasFocus ? 0xFF28324A : 0x00000000));
        bgBox.setOnCheckedChangeListener((b, checked) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("bg_service", checked).apply();
            updateBgService(checked);
        });
        root.addView(bgBox);

        wakeBox = new CheckBox(this);
        wakeBox.setText("Auto re-apply on screen wake");
        wakeBox.setChecked(getPreferences(MODE_PRIVATE).getBoolean("reapply_wake", true));
        wakeBox.setFocusable(true);
        wakeBox.setOnFocusChangeListener((v, hasFocus) ->
            wakeBox.setBackgroundColor(hasFocus ? 0xFF28324A : 0x00000000));
        wakeBox.setOnCheckedChangeListener((b, checked) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("reapply_wake", checked).apply();
            syncWakeCommands();
            pushBridgeProfile();
        });
        root.addView(wakeBox);

        addDivider(root);

        LinearLayout fileRow = new LinearLayout(this);
        fileRow.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(fileRow, "Load Saved", this::loadSaved);
        addBtn(fileRow, "Save .sh", this::saveSh);
        addBtn(fileRow, "Reset Sliders", this::resetSliders);
        dtboBtn = addBtn(fileRow, "DTBO...", this::dtboMenu);
        root.addView(fileRow);

        addDivider(root);

        scriptBox = new CheckBox(this);
        scriptBox.setText("Non-root mode (use Run Script as Root)");
        scriptBox.setChecked(ScriptBridge.scriptMode);
        scriptBox.setFocusable(true);
        scriptBox.setOnFocusChangeListener((v, hasFocus) ->
            scriptBox.setBackgroundColor(hasFocus ? 0xFF28324A : 0x00000000));
        scriptBox.setOnCheckedChangeListener((b, checked) -> setScriptMode(checked, true));
        root.addView(scriptBox);

        scriptRow = new LinearLayout(this);
        scriptRow.setOrientation(LinearLayout.VERTICAL);
        bridgeStatus = new TextView(this);
        bridgeStatus.setTextSize(13f);
        bridgeStatus.setTextColor(0xFFAAAACC);
        bridgeStatus.setPadding(0, 4, 0, 6);
        bridgeStatus.setOnClickListener(v -> refreshBridgeStatus()); // tap to re-check
        scriptRow.addView(bridgeStatus);
        LinearLayout scriptBtns = new LinearLayout(this);
        scriptBtns.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(scriptBtns, "Stop Bridge", this::stopBridge);
        scriptRow.addView(scriptBtns);
        root.addView(scriptRow);

        setContentView(screen);
        updateModeUi();
        switchTab(false);
        bars[0].requestFocus();
        updateScriptUi();
        syncWakeCommands();
        if (bgBox.isChecked()) updateBgService(true);
        else pushBridgeProfile();
        if (!getPreferences(MODE_PRIVATE).contains(PREF_SCRIPT_MODE)) detectRootAndPickMode();
        else if (!ScriptBridge.scriptMode) switchModeIfSuIsGone();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Live drags don't update the bridge's saved profile; hand it the latest one on leaving.
        pushBridgeProfile();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ScriptBridge.scriptMode && bridgeStatus != null) refreshBridgeStatus();
    }

    // ------------------------------------------------------------------ execution mode

    /** First launch only: rooted devices keep su, everything else switches to Run Script as Root. */
    private void detectRootAndPickMode() {
        new Thread(() -> {
            boolean rooted = false;
            try {
                Process p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
                StringBuilder out = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String l;
                    while ((l = r.readLine()) != null) out.append(l);
                }
                if (p.waitFor(15, TimeUnit.SECONDS)) rooted = p.exitValue() == 0 && out.toString().contains("uid=0");
                else p.destroy();
            } catch (Exception ignored) {}
            final boolean fRooted = rooted;
            runOnUiThread(() -> {
                if (getPreferences(MODE_PRIVATE).contains(PREF_SCRIPT_MODE)) return;
                scriptBox.setChecked(!fRooted); // fires setScriptMode when it changes
                setScriptMode(!fRooted, false);
                statusText.setText(fRooted
                    ? "Root detected: using su."
                    : "No root detected: non-root mode on. Actions write scripts for " + ScriptBridge.RUN_HINT + ".");
            });
        }).start();
    }

    /** Root mode was saved earlier, but the device has been unrooted since: su no longer exists. */
    private void switchModeIfSuIsGone() {
        String path = System.getenv("PATH");
        if (path == null) return;
        for (String d : path.split(":")) {
            if (new File(d, "su").exists()) return;
        }
        // PATH lookups can be hidden from apps, so confirm by trying to start it.
        new Thread(() -> {
            try {
                Process p = new ProcessBuilder("su", "-v").redirectErrorStream(true).start();
                p.destroy();
            } catch (java.io.IOException noSu) {
                runOnUiThread(() -> {
                    if (ScriptBridge.scriptMode || isFinishing()) return;
                    scriptBox.setChecked(true); // fires setScriptMode
                    statusText.setText("Root is gone: non-root mode on. Actions write scripts for "
                        + ScriptBridge.RUN_HINT + ".");
                });
            }
        }).start();
    }

    private void setScriptMode(boolean on, boolean fromUser) {
        boolean changed = ScriptBridge.scriptMode != on;
        ScriptBridge.scriptMode = on;
        getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_SCRIPT_MODE, on).apply();
        if (on && Build.VERSION.SDK_INT == 29 &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 101);
        }
        updateScriptUi();
        if (changed && fromUser) {
            statusText.setText(on
                ? "Non-root mode: actions write scripts to " + ScriptBridge.scriptsDir(this).getAbsolutePath()
                    + ". Run them from " + ScriptBridge.RUN_HINT + "."
                : "Root mode: actions use su.");
        }
        if (changed && bgBox != null && bgBox.isChecked()) {
            // Restart so the notification shows the right mode.
            updateBgService(false);
            updateBgService(true);
        }
    }

    private void updateScriptUi() {
        if (scriptRow == null) return;
        scriptRow.setVisibility(ScriptBridge.scriptMode ? View.VISIBLE : View.GONE);
        // The start script only matters without root; with root the app starts the bridge itself.
        if (startBtn != null) startBtn.setVisibility(ScriptBridge.scriptMode ? View.VISIBLE : View.GONE);
        if (ScriptBridge.scriptMode) refreshBridgeStatus();
    }

    private void refreshBridgeStatus() {
        if (bridgeStatus == null) return;
        boolean alive = ScriptBridge.isBridgeAlive(this);
        bridgeStatus.setText(alive
            ? "Bridge: RUNNING. Live apply, wake re-apply and 60 Hz switch handling work without root. (Tap to re-check.)"
            : "Bridge: not running. Each button writes a script to " + ScriptBridge.scriptsDir(this).getAbsolutePath()
                + ". Scripts apply once and are lost when the screen sleeps. To re-apply on wake and live control, "
                + "tap Make Start Script and run ThorRescreen_Start.sh (once per boot). (Tap to re-check.)");
    }

    private void openSystemSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (Exception e) {
            statusText.setText("Could not open Settings: " + e.getMessage());
        }
    }

    /** Writes a script for Run Script as Root and tells the user where it is. */
    private void writeScriptAndTell(String fileName, String body, String what, boolean quiet) {
        File f;
        try {
            f = ScriptBridge.writeLauncher(this, fileName, body);
        } catch (Exception e) {
            statusText.setText("Could not write " + fileName + ": " + e.getMessage());
            return;
        }
        String msg = what + "\n\nRun this file:\n" + f.getAbsolutePath()
            + "\n\nfrom " + ScriptBridge.RUN_HINT + "."
            + "\n\nA few seconds after it finishes, the script should bring you back here and close Thor settings. "
            + "If Thor settings is still open, swipe it away from recent apps before the Thor sleeps: "
            + "left open, it can flood Android's usage history until the system keeps restarting.";
        statusText.setText("Script ready: " + f.getName() + " (run it from " + ScriptBridge.RUN_HINT + ")");
        if (quiet || shownScriptHints.contains(f.getName())) return;
        shownScriptHints.add(f.getName());
        new AlertDialog.Builder(this)
            .setTitle("Run Script as Root")
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .setNeutralButton("Open Settings", (d, w) -> openSystemSettings())
            .show();
    }

    /** What the bottom panel should hold: the 120 Hz profile, or stock 60 Hz in 60 Hz mode. */
    private String bottomInitCmd() {
        if (!mode120) return nativeBuildRestore60Cmd();
        if (exactBottomCurves != null) return nativeBuildExactApplyCmd(exactBottomCurves, false, true);
        return nativeBuildApplyCmd(
            s(valsBottom, 0),
            s(valsBottom, 1), s(valsBottom, 2), s(valsBottom, 3), s(valsBottom, 4),
            s(valsBottom, 5), s(valsBottom, 6), s(valsBottom, 7), s(valsBottom, 8),
            s(valsBottom, 9), s(valsBottom, 10), s(valsBottom, 11), s(valsBottom, 12),
            true
        );
    }

    private String topApplyCmd() {
        if (exactTopCurves != null) return nativeBuildExactApplyCmd(exactTopCurves, true, false);
        return nativeTopBuildApplyCmd(
            s(valsTop, 0),
            s(valsTop, 1), s(valsTop, 2), s(valsTop, 3), s(valsTop, 4),
            s(valsTop, 5), s(valsTop, 6), s(valsTop, 7), s(valsTop, 8),
            s(valsTop, 9), s(valsTop, 10), s(valsTop, 11), s(valsTop, 12)
        );
    }

    private String startScriptBody() {
        return ScriptBridge.startScript(this, bottomInitCmd() + "; " + topApplyCmd(),
            bottomStock60Cmd(), true, wakeBox == null || wakeBox.isChecked());
    }

    /**
     * What the bottom panel gets while its display runs at 60 Hz: RAM bypass (as Rescreen keeps it)
     * with the stock curve, which is the panel's own 60 Hz calibration. The tuned curve is darkened
     * to offset 120 Hz and would show at about half brightness there.
     */
    private String bottomStock60Cmd() {
        return nativeBuildApplyCmd(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, true);
    }

    /**
     * Gives a running bridge the current profile, so it re-applies it by itself on wake and after a
     * firmware refresh-rate switch. Root mode without a bridge starts one in the background.
     */
    private void pushBridgeProfile() {
        final boolean watch = wakeBox == null || wakeBox.isChecked();
        final String profile = bottomInitCmd() + "; " + topApplyCmd();
        final String stock60 = bottomStock60Cmd();
        final boolean rootMode = !ScriptBridge.scriptMode;
        final boolean wantRootBridge = rootMode && bgBox != null && bgBox.isChecked();
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            if (ScriptBridge.isBridgeAlive(app) || ScriptBridge.awaitHeartbeat(app, 1500)) {
                String lines = ScriptBridge.toBridgeLines(profile);
                if (lines != null) {
                    ScriptBridge.sendSync(app, "PROFILE\n" + lines + "WATCH " + (watch ? 1 : 0) + "\n"
                        + "HZ " + RescreenService.bottomHz(app) + "\n", 4000);
                }
                return;
            }
            if (!wantRootBridge) return;
            // Root mode: run the same bridge through su, without re-applying the panels now.
            try {
                File dir = new File(ScriptBridge.appFilesDir(app), "scripts");
                dir.mkdirs();
                File f = new File(dir, "ThorRescreen_Bridge_Root.sh");
                try (FileOutputStream fos = new FileOutputStream(f, false)) {
                    fos.write(ScriptBridge.startScript(app, profile, stock60, false, watch)
                        .getBytes(StandardCharsets.UTF_8));
                }
                RescreenService.execRootSync("sh '" + ScriptBridge.rootAppDir(app)
                    + "/scripts/ThorRescreen_Bridge_Root.sh' >/dev/null 2>&1; true");
            } catch (Exception ignored) {}
        }).start();
    }

    private void stopRootBridge() {
        if (ScriptBridge.scriptMode) return;
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            if (ScriptBridge.isBridgeAlive(app)) ScriptBridge.sendSync(app, "STOP\n", 4000);
        }).start();
    }

    private void makeStartScript() {
        writeScriptAndTell("ThorRescreen_Start.sh", startScriptBody(),
            "Start script written. It applies both panels' current profiles (Bottom with 120 Hz init) "
            + "and starts the bridge so this app can control the panels live without root.\n\n"
            + "Run it once after every boot, then come back here and tap Check Bridge.", false);
    }

    private void stopBridge() {
        if (ScriptBridge.isBridgeAlive(this)) {
            new Thread(() -> {
                String err = ScriptBridge.sendSync(this, "STOP\n", 4000);
                runOnUiThread(() -> {
                    statusText.setText(err == null ? "Bridge stopped" : ("Error: " + err));
                    refreshBridgeStatus();
                });
            }).start();
        } else {
            writeScriptAndTell("ThorRescreen_Stop.sh", ScriptBridge.stopScript(this),
                "Bridge is not responding. This script stops any leftover bridge process.", false);
        }
    }

    /**
     * Single entry point for every privileged action.
     * Root mode: su. Non-root: the bridge when it is running and the action is a panel write,
     * otherwise a script for Run Script as Root (never written for live slider drags).
     */
    private void runPrivileged(String cmd, String scriptName, String title, String okMsg, boolean live) {
        if (!ScriptBridge.scriptMode) {
            runSu(cmd, okMsg);
            return;
        }
        if (ScriptBridge.toBridgeLines(cmd) != null && ScriptBridge.isBridgeAlive(this)) {
            runSu(cmd, okMsg + " (via bridge)");
            return;
        }
        if (live) {
            statusText.setText("Preview only (non-root). Tap a button to write a script, or run ThorRescreen_Start.sh for live apply.");
            return;
        }
        writeScriptAndTell(scriptName, ScriptBridge.scriptFromCmd(title, cmd), title + " script written.", false);
    }

    private void sendBridgeAsync(String lines, String okMsg) {
        new Thread(() -> {
            String err = ScriptBridge.sendSync(this, lines, 4000);
            runOnUiThread(() -> statusText.setText(err == null ? okMsg : ("Error: " + err)));
        }).start();
    }

    private void updateBgService(boolean enable) {
        Intent svc = new Intent(this, RescreenService.class);
        if (enable) {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 100);
            }
            startForegroundService(svc);
            pushBridgeProfile();
        } else {
            stopService(svc);
            stopRootBridge();
        }
    }

    private void syncWakeCommands() {
        boolean on = wakeBox != null && wakeBox.isChecked();
        String bottom = bottomInitCmd();
        String top = topApplyCmd();
        RescreenService.setWakeState(on, bottom, top);
        // The service reloads these if Android restarts it without the app.
        getPreferences(MODE_PRIVATE).edit()
            .putString("wake_bottom_cmd", bottom).putString("wake_top_cmd", top).apply();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L1) {
                if (isTopTab) switchTab(false);
                return true;
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_R1) {
                if (!isTopTab) switchTab(true);
                return true;
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_Y) {
                // Up/Down belong to the sliders, so Y is the way back to the pinned header.
                hzBtn.requestFocus();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private StateListDrawable makeButtonBg() {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(0xFF36496E);
        focused.setCornerRadius(10f);
        focused.setStroke(4, 0xFF77BBFF);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(0xFF4A628F);
        pressed.setCornerRadius(10f);
        pressed.setStroke(4, 0xFFFFFFFF);

        GradientDrawable activeTab = new GradientDrawable();
        activeTab.setColor(0xFF2B4C7E);
        activeTab.setCornerRadius(10f);
        activeTab.setStroke(2, 0xFF5599FF);

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(0xFF24242E);
        normal.setCornerRadius(10f);
        normal.setStroke(2, 0xFF3A3A48);

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, pressed);
        sld.addState(new int[]{android.R.attr.state_focused}, focused);
        sld.addState(new int[]{android.R.attr.state_selected}, activeTab);
        sld.addState(new int[]{-android.R.attr.state_enabled}, activeTab);
        sld.addState(new int[]{}, normal);
        return sld;
    }

    private void addDivider(LinearLayout parent) {
        View div = new View(this);
        div.setBackgroundColor(0xFF333340);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 2
        );
        divLp.topMargin = 14;
        divLp.bottomMargin = 10;
        parent.addView(div, divLp);
    }

    private Button addBtn(LinearLayout parent, String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setFocusable(true);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(makeButtonBg());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(4, 4, 4, 4);
        parent.addView(b, lp);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void switchTab(boolean top) {
        isTopTab = top;
        dtboBtn.setVisibility(top ? View.GONE : View.VISIBLE);
        updateModeUi();
        syncSliders();
        statusText.setText(top
            ? "Top (ICNA3520): 75 = stock. Higher = brighter, lower = darker."
            : (mode120
                ? "Bottom (CH13726A): 120 Hz mode. Sliders adjust the 120 Hz curve."
                : "Bottom (CH13726A): 60 Hz stock mode. Tap the Hz button for 120 Hz to use the sliders."));
    }

    private void refreshPlot() {
        int[] v = activeVals();
        int[] exact = isTopTab ? exactTopCurves : exactBottomCurves;
        if (exact != null) {
            int[] shown = exact;
            if (isTopTab) {
                shown = new int[exact.length];
                for (int ch = 0; ch < 3; ch++) for (int j = 0; j < 20; j++) shown[ch * 20 + j] = 2047 - exact[ch * 20 + (19 - j)];
            }
            curveView.setCurves(isTopTab ? topStockCurves : stockCurves, shown, isTopTab ? 20 : 34, isTopTab ? 2047f : 1023f);
            return;
        }
        if (isTopTab) {
            int[] act = nativeTopComputeCurves(
                s(v, 0),
                s(v, 1), s(v, 2), s(v, 3), s(v, 4),
                s(v, 5), s(v, 6), s(v, 7), s(v, 8),
                s(v, 9), s(v, 10), s(v, 11), s(v, 12)
            );
            curveView.setCurves(topStockCurves, act, 20, 2047f);
        } else {
            int[] act = nativeComputeCurves(
                s(v, 0),
                s(v, 1), s(v, 2), s(v, 3), s(v, 4),
                s(v, 5), s(v, 6), s(v, 7), s(v, 8),
                s(v, 9), s(v, 10), s(v, 11), s(v, 12)
            );
            curveView.setCurves(stockCurves, act, 34, 1023f);
        }
    }

    private void syncSliders() {
        int[] v = activeVals();
        for (int i = 0; i < 13; i++) {
            bars[i].setValue(v[i]);
            valLabels[i].setText(String.valueOf(v[i]));
        }
        int con = isTopTab ? contrastTop : contrastBottom;
        bars[IDX_CONTRAST].setValue(con);
        valLabels[IDX_CONTRAST].setText(String.valueOf(con));
        refreshPlot();
        saveCurves();
    }

    private void requestLiveApply() {
        if (busy) {
            pendingLive = true;
        } else {
            applyCurve(false, true);
        }
    }

    private void runSu(String shellCmd, String okMsg) {
        if (busy) {
            pendingLive = true;
            return;
        }
        busy = true;
        statusText.setText("Running...");
        RescreenService.execRootAsync(shellCmd, fErr -> runOnUiThread(() -> {
            busy = false;
            statusText.setText(fErr == null ? okMsg : ("Error: " + fErr));
            if (pendingLive) {
                pendingLive = false;
                applyCurve(false, true);
            }
        }));
    }

    private void applyCurve(boolean withInit) {
        applyCurve(withInit, false);
    }

    private void applyCurve(boolean withInit, boolean live) {
        int[] v = activeVals();
        syncWakeCommands();
        if (!live) pushBridgeProfile();
        if (ScriptBridge.scriptMode && !live) {
            // Keep the boot-time Start script in step with the last explicitly applied profile.
            try { ScriptBridge.writeLauncher(this, "ThorRescreen_Start.sh", startScriptBody()); } catch (Exception ignored) {}
        }
        String scriptName = isTopTab ? "ThorRescreen_Apply_Top.sh"
            : (withInit ? "ThorRescreen_Init_120Hz.sh" : "ThorRescreen_Apply_Bottom.sh");
        String title = isTopTab ? "Apply Top (ICNA3520) curve"
            : (withInit ? "Init 120Hz (B9 00) + Bottom curve" : "Apply Bottom (F0=52) curve");
        int[] exact = isTopTab ? exactTopCurves : exactBottomCurves;
        if (exact != null) {
            runPrivileged(nativeBuildExactApplyCmd(exact, isTopTab, withInit), scriptName, title,
                isTopTab ? "Applied exact Top profile" : (withInit ? "Initialized 120Hz with exact profile" : "Applied exact profile"), live);
            return;
        }
        if (isTopTab) {
            String cmd = nativeTopBuildApplyCmd(
                s(v, 0),
                s(v, 1), s(v, 2), s(v, 3), s(v, 4),
                s(v, 5), s(v, 6), s(v, 7), s(v, 8),
                s(v, 9), s(v, 10), s(v, 11), s(v, 12)
            );
            runPrivileged(cmd, scriptName, title, "Applied Top (ICNA3520) curve", live);
        } else {
            String cmd = nativeBuildApplyCmd(
                s(v, 0),
                s(v, 1), s(v, 2), s(v, 3), s(v, 4),
                s(v, 5), s(v, 6), s(v, 7), s(v, 8),
                s(v, 9), s(v, 10), s(v, 11), s(v, 12),
                withInit
            );
            runPrivileged(cmd, scriptName, title, withInit ? "Initialized 120Hz (B9 00) + curve" : "Applied F0=52 curve", live);
        }
    }

    private void restore60Hz() {
        // mode120 is already false here, so the wake/bridge profile becomes stock 60 Hz too.
        syncWakeCommands();
        pushBridgeProfile();
        if (ScriptBridge.scriptMode) {
            try { ScriptBridge.writeLauncher(this, "ThorRescreen_Start.sh", startScriptBody()); } catch (Exception ignored) {}
        }
        runPrivileged(nativeBuildRestore60Cmd(), "ThorRescreen_Restore_60Hz.sh",
            "Restore 60Hz (B9 11) + stock curve", "60 Hz stock: B9 11 + stock curve (sliders not used)", false);
    }

    /**
     * The Bottom Hz toggle. Tapping flips 120 Hz / 60 Hz; holding re-sends the current mode.
     * 120 Hz sends the RAM-bypass init with the tuned curve; 60 Hz is the panel's stock mode and curve.
     */
    private void setBottomMode(boolean on120) {
        mode120 = on120;
        getPreferences(MODE_PRIVATE).edit().putBoolean("mode_120", on120).apply();
        updateModeUi();
        if (on120) applyCurve(true);
        else restore60Hz();
    }

    /** Bottom tab: flips 120 Hz / 60 Hz. Top tab: Apply Top (the Top panel has no Hz mode). */
    private void onHzButton() {
        if (isTopTab) applyCurve(false);
        else setBottomMode(!mode120);
    }

    /** Long-press on the Hz button: send the current mode again without switching. */
    private void reapplyCurrent() {
        if (isTopTab) applyCurve(false);
        else setBottomMode(mode120);
    }

    @Override
    public void onBackPressed() {
        if (showingSettings) toggleSettings(); // Back (or B) leaves Settings first
        else super.onBackPressed();
    }

    private void toggleSettings() {
        showingSettings = !showingSettings;
        scroll.removeAllViews();
        scroll.addView(showingSettings ? settingsPage : sliderPage);
        scroll.scrollTo(0, 0);
        settingsBtn.setText(showingSettings ? "Back to Sliders" : "Settings");
    }

    private void updateModeUi() {
        if (hzBtn == null) return;
        panelBtn.setText(isTopTab ? "Panel: Top" : "Panel: Bottom");
        hzBtn.setText(isTopTab ? "Apply Top" : (mode120 ? "Bottom: 120 Hz" : "Bottom: 60 Hz (Stock)"));
        hzBtn.setSelected(!isTopTab && mode120);
        boolean slidersOn = isTopTab || mode120;
        for (VSlider b : bars) if (b != null) b.setEnabled(slidersOn);
    }

    /** Bottom: back to the 120 Hz fix defaults. Top: back to stock (75). Contrast back to 75. */
    private void resetSliders() {
        if (isTopTab) exactTopCurves = null; else exactBottomCurves = null;
        int[] v = activeVals();
        for (int i = 0; i < 13; i++) v[i] = isTopTab ? 75 : BOTTOM_DEFAULTS[i];
        if (isTopTab) contrastTop = 75; else contrastBottom = 75;
        syncSliders();
        String what = isTopTab ? "Top sliders reset to stock (75)" : "Bottom sliders reset to the 120 Hz defaults";
        if (autoBox.isChecked() && (isTopTab || mode120)) applyCurve(false, true);
        statusText.setText(what);
    }

    /** Bake and Flash share one button: both are rare, and Flash needs a bake first. */
    private void dtboMenu() {
        new AlertDialog.Builder(this)
            .setTitle("DTBO (Bottom panel, persistent)")
            .setItems(new String[]{
                "Bake DTBO (build the patched image, nothing is flashed)",
                "Flash DTBO / Reflash Stock..."
            }, (d, which) -> {
                if (which == 0) bakeDtbo(); else confirmFlashDtbo();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void showFolderPicker(final String curDir, final Runnable onChosen) {
        statusText.setText("Listing " + curDir + "...");
        new Thread(() -> {
            List<String> dirs = new ArrayList<>();
            if (!"/".equals(curDir)) {
                dirs.add(".. (Parent)");
            }
            if (ScriptBridge.scriptMode) {
                File[] kids = new File(curDir).listFiles();
                if (kids != null) {
                    List<String> names = new ArrayList<>();
                    for (File k : kids) if (k.isDirectory()) names.add(k.getName());
                    java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
                    dirs.addAll(names);
                }
            } else try {
                Process p = new ProcessBuilder("su", "-c", "ls -1p '" + curDir.replace("'", "'\\''") + "' 2>/dev/null").start();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        line = line.trim();
                        if (line.endsWith("/") && !line.equals("./") && !line.equals("../")) {
                            dirs.add(line.substring(0, line.length() - 1));
                        }
                    }
                }
                p.waitFor();
            } catch (Exception ignored) {}
            final String[] items = dirs.toArray(new String[0]);
            runOnUiThread(() -> {
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                    .setTitle("Folder: " + curDir)
                    .setItems(items, (d, which) -> {
                        String chosen = items[which];
                        if (".. (Parent)".equals(chosen)) {
                            File parent = new File(curDir).getParentFile();
                            showFolderPicker(parent != null ? parent.getAbsolutePath() : "/", onChosen);
                        } else {
                            String next = "/".equals(curDir) ? ("/" + chosen) : (curDir + "/" + chosen);
                            showFolderPicker(next, onChosen);
                        }
                    })
                    .setPositiveButton("Use This Folder", (d, w) -> {
                        setSaveDir(curDir);
                        statusText.setText("Save folder: " + curDir);
                        if (onChosen != null) onChosen.run();
                    })
                    .setNeutralButton("+ New Folder", (d, w) -> promptNewFolder(curDir, onChosen))
                    .setNegativeButton("Cancel", null);
                b.show();
            });
        }).start();
    }

    private void promptNewFolder(final String curDir, final Runnable onChosen) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("ThorRescreen");
        new AlertDialog.Builder(this)
            .setTitle("New Folder in " + curDir)
            .setView(input)
            .setPositiveButton("Create", (d, w) -> {
                String name = input.getText().toString().trim().replace("/", "");
                if (name.isEmpty()) {
                    showFolderPicker(curDir, onChosen);
                    return;
                }
                final String next = "/".equals(curDir) ? ("/" + name) : (curDir + "/" + name);
                new Thread(() -> {
                    if (ScriptBridge.scriptMode) {
                        new File(next).mkdirs();
                    } else try {
                        Process p = new ProcessBuilder("su", "-c", "mkdir -p '" + next.replace("'", "'\\''") + "'").start();
                        p.waitFor();
                    } catch (Exception ignored) {}
                    runOnUiThread(() -> showFolderPicker(next, onChosen));
                }).start();
            })
            .setNegativeButton("Cancel", (d, w) -> showFolderPicker(curDir, onChosen))
            .show();
    }

    private void saveShLegacy() {
        final boolean top = isTopTab;
        final String dir = getSaveDir();
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(top ? "apply_top_curve.sh" : "apply_120hz_fix.sh");

        new AlertDialog.Builder(this)
            .setTitle("Save .sh Profile")
            .setMessage("Folder: " + dir)
            .setView(input)
            .setPositiveButton("Save", (d, w) -> {
                String name = input.getText().toString().trim().replace("/", "");
                if (name.isEmpty()) name = top ? "apply_top_curve.sh" : "apply_120hz_fix.sh";
                if (!name.endsWith(".sh")) name += ".sh";
                String targetPath = ("/".equals(dir) ? "" : dir) + "/" + name;

                int[] v = activeVals();
                int[] exact = top ? exactTopCurves : exactBottomCurves;
                String script = exact != null ? nativeBuildExactShScript(exact, top) : top
                    ? nativeTopBuildShScript(
                        s(v, 0),
                        s(v, 1), s(v, 2), s(v, 3), s(v, 4),
                        s(v, 5), s(v, 6), s(v, 7), s(v, 8),
                        s(v, 9), s(v, 10), s(v, 11), s(v, 12)
                    )
                    : nativeBuildShScript(
                        s(v, 0),
                        s(v, 1), s(v, 2), s(v, 3), s(v, 4),
                        s(v, 5), s(v, 6), s(v, 7), s(v, 8),
                        s(v, 9), s(v, 10), s(v, 11), s(v, 12)
                    );
                if (ScriptBridge.scriptMode) {
                    try {
                        File out = ScriptBridge.writeScript(this, new File(dir), name, script);
                        statusText.setText("Saved " + out.getAbsolutePath()
                            + (top ? "" : " (run it from " + ScriptBridge.RUN_HINT + " to apply)"));
                    } catch (Exception e) {
                        statusText.setText("Save failed: " + e.getMessage());
                    }
                    return;
                }
                File tmp = new File(getCacheDir(), "save_profile.sh");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(script.getBytes(StandardCharsets.UTF_8));
                } catch (Exception e) {
                    statusText.setText("Save failed: " + e.getMessage());
                    return;
                }
                String safeDir = dir.replace("'", "'\\''");
                String safeTarget = targetPath.replace("'", "'\\''");
                // Not runSu: runSu drops the request while a live apply is in flight.
                // The root executor is a queue, so the save always runs.
                statusText.setText("Saving " + targetPath + "...");
                RescreenService.execRootAsync(
                    "mkdir -p '" + safeDir + "' && cp '" + tmp.getAbsolutePath() + "' '" + safeTarget + "' && chmod 755 '" + safeTarget + "'",
                    err -> runOnUiThread(() -> {
                        if (err == null) {
                            scanIntoMediaStore(targetPath);
                            statusText.setText("Saved " + targetPath);
                        } else {
                            statusText.setText("Save failed: " + err);
                        }
                    })
                );
            })
            .setNeutralButton("Change Folder", (d, w) -> showFolderPicker(dir, this::saveShLegacy))
            .setNegativeButton("Cancel", null)
            .show();
    }

    /** Files written by root (or by path) are not always indexed; file managers that use MediaStore won't list them until scanned. */
    private void scanIntoMediaStore(String path) {
        try {
            android.media.MediaScannerConnection.scanFile(
                getApplicationContext(), new String[]{path}, new String[]{"application/x-sh"}, null);
        } catch (Exception ignored) {}
    }

    private void loadSavedLegacy() {
        final String dir = getSaveDir();
        statusText.setText("Scanning " + dir + "...");
        new Thread(() -> {
            List<String> files = new ArrayList<>();
            if (ScriptBridge.scriptMode) {
                File[] kids = new File(dir).listFiles();
                if (kids != null) for (File k : kids) if (k.isFile() && k.getName().endsWith(".sh")) files.add(k.getName());
                java.util.Collections.sort(files, String.CASE_INSENSITIVE_ORDER);
            } else try {
                String safeDir = dir.replace("'", "'\\''");
                Process p = new ProcessBuilder("su", "-c", "ls -1 '" + safeDir + "'/*.sh 2>/dev/null").start();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        line = line.trim();
                        if (!line.isEmpty()) {
                            files.add(new File(line).getName());
                        }
                    }
                }
                p.waitFor();
            } catch (Exception ignored) {}
            final String[] items = files.toArray(new String[0]);
            runOnUiThread(() -> {
                AlertDialog.Builder dlg = new AlertDialog.Builder(this)
                    .setTitle("Load .sh (" + dir + ")")
                    .setNeutralButton("Change Folder", (d, w) -> showFolderPicker(dir, this::loadSavedLegacy))
                    .setNegativeButton("Cancel", null);
                if (items.length == 0) {
                    dlg.setMessage("No .sh files found in " + dir);
                } else {
                    dlg.setItems(items, (d, which) -> {
                        String path = ("/".equals(dir) ? "" : dir) + "/" + items[which];
                        loadShFile(path);
                    });
                }
                dlg.show();
            });
        }).start();
    }

    // ------------------------------------------------------------------ system file picker (SAF)

    private static final int REQ_SAVE_SH = 201;
    private static final int REQ_LOAD_SH = 202;
    private static final String PREF_LAST_DOC_URI = "last_doc_uri";
    private String pendingSaveScript;
    private boolean pendingSaveTop;
    private boolean pendingLoadTop;

    private String buildProfileScript(boolean top) {
        int[] v = top ? valsTop : valsBottom;
        int[] exact = top ? exactTopCurves : exactBottomCurves;
        if (exact != null) return nativeBuildExactShScript(exact, top);
        return top
            ? nativeTopBuildShScript(
                s(v, 0),
                s(v, 1), s(v, 2), s(v, 3), s(v, 4),
                s(v, 5), s(v, 6), s(v, 7), s(v, 8),
                s(v, 9), s(v, 10), s(v, 11), s(v, 12))
            : nativeBuildShScript(
                s(v, 0),
                s(v, 1), s(v, 2), s(v, 3), s(v, 4),
                s(v, 5), s(v, 6), s(v, 7), s(v, 8),
                s(v, 9), s(v, 10), s(v, 11), s(v, 12));
    }

    private void putInitialUri(Intent i) {
        String last = getPreferences(MODE_PRIVATE).getString(PREF_LAST_DOC_URI, null);
        if (last != null && Build.VERSION.SDK_INT >= 26) {
            try { i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, android.net.Uri.parse(last)); } catch (Exception ignored) {}
        }
    }

    /** Save .sh / Save Top .sh: Android's own file manager picks the folder and name. */
    private void saveSh() {
        pendingSaveTop = isTopTab;
        pendingSaveScript = buildProfileScript(pendingSaveTop);
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        // octet-stream so the provider keeps the .sh name instead of appending an extension
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, pendingSaveTop ? "apply_top_curve.sh" : "apply_120hz_fix.sh");
        putInitialUri(i);
        try {
            startActivityForResult(i, REQ_SAVE_SH);
        } catch (Exception e) {
            saveShLegacy(); // no document picker on this build
        }
    }

    /** Load Saved: Android's own file manager picks the .sh file. */
    private void loadSaved() {
        pendingLoadTop = isTopTab;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        putInitialUri(i);
        try {
            startActivityForResult(i, REQ_LOAD_SH);
        } catch (Exception e) {
            loadSavedLegacy();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SAVE_SH && requestCode != REQ_LOAD_SH) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            statusText.setText(requestCode == REQ_SAVE_SH ? "Save cancelled" : "Load cancelled");
            return;
        }
        final android.net.Uri uri = data.getData();
        getPreferences(MODE_PRIVATE).edit().putString(PREF_LAST_DOC_URI, uri.toString()).apply();
        final String label = displayName(uri);
        if (requestCode == REQ_SAVE_SH) {
            final String script = pendingSaveScript;
            final boolean top = pendingSaveTop;
            new Thread(() -> {
                String err = null;
                try (java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                    if (os == null) throw new Exception("could not open file");
                    os.write(script.getBytes(StandardCharsets.UTF_8));
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final String fErr = err;
                runOnUiThread(() -> statusText.setText(fErr != null ? ("Save failed: " + fErr)
                    : ("Saved " + label + (ScriptBridge.scriptMode && !top
                        ? " (run it from " + ScriptBridge.RUN_HINT + " to apply)" : ""))));
            }).start();
        } else {
            final boolean top = pendingLoadTop;
            new Thread(() -> {
                String txt = null, err = null;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Exception("could not open file");
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0 && bos.size() < 1_000_000) bos.write(buf, 0, n);
                    txt = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    err = e.getMessage();
                }
                applyLoadedProfile(txt, err, label, top);
            }).start();
        }
    }

    private String displayName(android.net.Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null) return n;
            }
        } catch (Exception ignored) {}
        return uri.getLastPathSegment();
    }

    /** Parses a loaded profile (any thread) and applies it to the sliders on the UI thread. */
    private void applyLoadedProfile(String txt, String readErr, String label, boolean top) {
        String err = readErr;
        double[] parsed = null;
        int[] exact = null;
        if (err == null) {
            parsed = top ? nativeTopParseShCurves(txt) : nativeParseShCurves(txt);
            exact = top ? nativeTopParseShCurvesExact(txt) : nativeParseShCurvesExact(txt);
            int expected = top ? 60 : 102;
            if (parsed == null || parsed.length != 13 || exact == null || exact.length != expected) {
                err = "Not a " + (top ? "Top" : "Bottom") + " profile: " + label
                    + " (switch to the " + (top ? "Bottom" : "Top") + " tab if it belongs to the other panel)";
            }
        }
        final String fErr = err;
        final double[] fParsed = parsed;
        final int[] fExact = exact;
        runOnUiThread(() -> {
            if (fErr != null) {
                statusText.setText("Load failed: " + fErr);
                return;
            }
            if (top != isTopTab) switchTab(top);
            int[] dst = top ? valsTop : valsBottom;
            if (top) exactTopCurves = fExact; else exactBottomCurves = fExact;
            // A saved profile holds the final curve, so Contrast starts neutral on top of it.
            if (top) contrastTop = 75; else contrastBottom = 75;
            for (int i = 0; i < 13; i++) {
                dst[i] = Math.max(1, Math.min(100, (int) Math.round(fParsed[i] * 75.0)));
            }
            syncSliders();
            applyAfterLoad(label);
        });
    }

    /** Loading a profile applies it at once, whether or not live apply is ticked. */
    private void applyAfterLoad(String label) {
        // A Bottom profile is a 120 Hz curve: loading one switches the toggle to 120 Hz.
        boolean toggleOn = !isTopTab && !mode120;
        if (toggleOn) {
            mode120 = true;
            getPreferences(MODE_PRIVATE).edit().putBoolean("mode_120", true).apply();
            updateModeUi();
        }
        if (ScriptBridge.scriptMode && !ScriptBridge.isBridgeAlive(this)) {
            syncWakeCommands();
            statusText.setText("Loaded " + label + ", not applied: the bridge is not running. "
                + "Tap " + (isTopTab ? "Apply Top" : "120 Hz") + " to write a script, or run ThorRescreen_Start.sh first.");
            return;
        }
        applyCurve(toggleOn);
    }

    private void loadShFile(final String targetPath) {
        final boolean top = isTopTab;
        File tmp = new File(getCacheDir(), top ? "loaded_top.sh" : "loaded_120hz.sh");
        new Thread(() -> {
            String err = null;
            double[] parsed = null;
            int[] exact = null;
            try {
                int readCode;
                if (ScriptBridge.scriptMode) {
                    // Plain file read; files saved by this app are readable without root.
                    try (FileInputStream in = new FileInputStream(targetPath); FileOutputStream fos = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                        readCode = 0;
                    } catch (Exception readErr) {
                        readCode = 1;
                    }
                } else {
                    Process p = new ProcessBuilder("su", "-c", "cat '" + targetPath.replace("'", "'\\''") + "'").start();
                    try (FileOutputStream fos = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = p.getInputStream().read(buf)) > 0) fos.write(buf, 0, n);
                    }
                    readCode = p.waitFor();
                }
                if (readCode != 0) err = "Could not read " + targetPath
                    + (ScriptBridge.scriptMode ? " (non-root mode can only read files this app saved)" : "");
                else {
                    byte[] raw = new byte[(int) tmp.length()];
                    try (FileInputStream fis = new FileInputStream(tmp)) {
                        int off = 0;
                        while (off < raw.length) {
                            int r = fis.read(raw, off, raw.length - off);
                            if (r < 0) break;
                            off += r;
                        }
                    }
                    String txt = new String(raw, StandardCharsets.UTF_8);
                    parsed = top ? nativeTopParseShCurves(txt) : nativeParseShCurves(txt);
                    exact = top ? nativeTopParseShCurvesExact(txt) : nativeParseShCurvesExact(txt);
                    int expected = top ? 60 : 102;
                    if (parsed == null || parsed.length != 13 || exact == null || exact.length != expected) err = "Invalid curve in " + targetPath;
                }
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String fErr = err;
            final double[] fParsed = parsed;
            final int[] fExact = exact;
            runOnUiThread(() -> {
                if (fErr != null) {
                    statusText.setText("Load failed: " + fErr);
                    return;
                }
                int[] dst = top ? valsTop : valsBottom;
                if (top) exactTopCurves = fExact; else exactBottomCurves = fExact;
                for (int i = 0; i < 13; i++) {
                    dst[i] = Math.max(1, Math.min(100, (int) Math.round(fParsed[i] * 75.0)));
                }
                syncSliders();
                applyAfterLoad(targetPath);
            });
        }).start();
    }

    private void bakeDtbo() {
        File dir = getExternalFilesDir(null);
        if (dir == null) dir = getFilesDir();
        final String stockPath = new File(dir, "dtbo_stock.img").getAbsolutePath();
        final String patchedPath = new File(dir, "dtbo_patched.img").getAbsolutePath();
        final String dtsiPath = new File(dir, "dtbo_patch_commands.dtsi").getAbsolutePath();

        final boolean scriptMode = ScriptBridge.scriptMode;
        if (scriptMode && (!isValidDtboMagic(new File(stockPath)) || !new File(dir, "dtbo_slot.txt").exists())) {
            writeScriptAndTell("ThorRescreen_DTBO_Backup.sh", ScriptBridge.dtboBackupScript(this),
                "Step 1 of Bake DTBO (non-root): this script copies the active dtbo partition into the app folder.\n\n"
                + "After it finishes, come back and tap Bake DTBO again to build the patched image.", false);
            return;
        }

        statusText.setText(scriptMode ? "Baking DTBO in Rust from the saved backup..." : "Pulling & baking DTBO in Rust...");
        new Thread(() -> {
            String msg;
            try {
                int code = 0;
                if (!scriptMode) {
                    String cmd = "SLOT=$(getprop ro.boot.slot_suffix); dd if=/dev/block/bootdevice/by-name/dtbo${SLOT} of='" + stockPath + "' && chmod 644 '" + stockPath + "'";
                    Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
                    code = p.waitFor();
                }
                if (code != 0) {
                    msg = "ERR: su dd failed (exit " + code + ")";
                } else {
                    int[] exact = exactBottomCurves;
                    msg = exact != null ? nativeBakeDtboExact(stockPath, patchedPath, dtsiPath, exact) : nativeBakeDtbo(
                        stockPath, patchedPath, dtsiPath,
                        s(valsBottom, 0),
                        s(valsBottom, 1), s(valsBottom, 2), s(valsBottom, 3), s(valsBottom, 4),
                        s(valsBottom, 5), s(valsBottom, 6), s(valsBottom, 7), s(valsBottom, 8),
                        s(valsBottom, 9), s(valsBottom, 10), s(valsBottom, 11), s(valsBottom, 12)
                    );
                }
            } catch (Exception e) {
                msg = "ERR: " + e.getMessage();
            }
            final String fMsg = msg;
            runOnUiThread(() -> {
                statusText.setText(fMsg);
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                    .setTitle("Bake DTBO (Not Flashed)")
                    .setMessage(fMsg + "\n\nBackup: " + stockPath + "\nDTSI: " + dtsiPath
                        + (scriptMode ? "\n\nNon-root: built from the saved backup. If you switched slots or updated firmware, tap Re-dump Stock first." : ""))
                    .setPositiveButton("OK", null);
                if (scriptMode) {
                    b.setNeutralButton("Re-dump Stock", (d, w) -> {
                        new File(stockPath).delete();
                        new File(new File(stockPath).getParentFile(), "dtbo_slot.txt").delete();
                        bakeDtbo();
                    });
                }
                b.show();
            });
        }).start();
    }

    private boolean isValidDtboMagic(File f) {
        if (!f.exists()) return false;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] hdr = new byte[4];
            return fis.read(hdr) == 4 && hdr[0] == (byte) 0xD7 && hdr[1] == (byte) 0xB7 && hdr[2] == (byte) 0xAB && hdr[3] == (byte) 0x1E;
        } catch (Exception e) {
            return false;
        }
    }

    private void confirmFlashDtbo() {
        File dir = getExternalFilesDir(null);
        if (dir == null) dir = getFilesDir();
        final File stockFile = new File(dir, "dtbo_stock.img");
        final File patchedFile = new File(dir, "dtbo_patched.img");
        boolean hasStock = isValidDtboMagic(stockFile);
        boolean hasPatched = isValidDtboMagic(patchedFile);
        if (!hasStock && !hasPatched) {
            statusText.setText("Tap 'Bake DTBO' first before flashing.");
            return;
        }
        AlertDialog.Builder dlg = new AlertDialog.Builder(this)
            .setTitle("WARNING: Flash DTBO?")
            .setMessage(
                "FLASHING A KERNEL/DTBO PARTITION CARRIES RISK:\n"
                + "• A bad or incompatible DTBO can cause a bootloop or blank screen (soft-brick).\n"
                + "• Only proceed if your bootloader is unlocked and you know how to recover via fastboot.\n"
                + "• Copy your backup off-device first so you can run: fastboot flash dtbo_<slot> dtbo_stock.img\n\n"
                + "Patched: " + (hasPatched ? patchedFile.length() + " bytes" : "not baked") + "\n"
                + "Stock backup: " + (hasStock ? stockFile.getAbsolutePath() : "missing") + "\n\n"
                + "Reboot required after flashing."
            )
            .setNegativeButton("Cancel", null);
        if (hasStock) {
            dlg.setNeutralButton("Reflash Stock", (d, w) ->
                flashDtbo(stockFile.getAbsolutePath(), "Reflashed dtbo_stock.img! Reboot to restore stock."));
        }
        if (hasPatched) {
            dlg.setPositiveButton("I Understand, Flash Now", (d, w) ->
                flashDtbo(patchedFile.getAbsolutePath(), "Flashed dtbo_patched.img! Reboot to apply."));
        }
        dlg.show();
    }

    private void flashDtbo(String imgPath, String okMsg) {
        if (ScriptBridge.scriptMode) {
            boolean stock = imgPath.endsWith("dtbo_stock.img");
            writeScriptAndTell(stock ? "ThorRescreen_DTBO_Flash_Stock.sh" : "ThorRescreen_DTBO_Flash_Patched.sh",
                ScriptBridge.dtboFlashScript(this, stock),
                (stock ? "Reflash Stock" : "Flash Patched") + " script written. It checks the DTBO magic, the active slot "
                + "and the partition size before writing, then you reboot.", false);
            return;
        }
        String cmd = "SLOT=$(getprop ro.boot.slot_suffix); dd if='" + imgPath + "' of=/dev/block/bootdevice/by-name/dtbo${SLOT} && sync";
        runSu(cmd, okMsg);
    }
}
