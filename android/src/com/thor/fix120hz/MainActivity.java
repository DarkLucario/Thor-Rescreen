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
import android.widget.SeekBar;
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
    private Button tabBottomBtn;
    private Button tabTopBtn;
    private Button initBtn;
    private LinearLayout row2Layout;
    private LinearLayout row3Layout;
    private SeekBar[] bars = new SeekBar[13];
    private TextView[] valLabels = new TextView[13];
    private CurveView curveView;
    private CheckBox autoBox;
    private CheckBox bgBox;
    private CheckBox wakeBox;
    private CheckBox dimBox;
    private SeekBar dimBar;
    private TextView dimValLabel;
    // Dim level is a percentage of each panel's saved brightness, not an
    // assumed shared 0-255 hardware scale.
    private int dimLevel = 15;
    private String savedSysBrightness = null;
    private String savedSysBrightMode = null;
    private String savedPanel0 = null;
    private String savedPanel1 = null;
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

    private double s(int[] v, int idx) {
        return v[idx] / 75.0;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScriptBridge.init(this);
        ScriptBridge.scriptMode = getPreferences(MODE_PRIVATE).getBoolean(PREF_SCRIPT_MODE, false);
        stockCurves = nativeStockCurves();
        topStockCurves = nativeTopStockCurves();
        restoreCurves();

        ActionBar ab = getActionBar();
        if (ab != null) {
            TextView abTitle = new TextView(this);
            abTitle.setText("Thor Rescreen");
            abTitle.setTextSize(19f);
            abTitle.setTextColor(0xFFFFFFFF);
            abTitle.setGravity(Gravity.CENTER);
            ab.setDisplayShowCustomEnabled(true);
            ab.setDisplayShowTitleEnabled(false);
            ab.setCustomView(abTitle, new ActionBar.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER
            ));
        }

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 28, 28, 28);
        scroll.addView(root);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabBottomBtn = addBtn(tabRow, "Bottom (CH13726A)", () -> switchTab(false));
        tabTopBtn = addBtn(tabRow, "Top (ICNA3520)", () -> switchTab(true));
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        tabLp.bottomMargin = 26;
        root.addView(tabRow, tabLp);

        curveView = new CurveView(this);
        curveView.setFocusable(false);
        LinearLayout.LayoutParams cvLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 300
        );
        cvLp.bottomMargin = 16;
        root.addView(curveView, cvLp);

        String[] names = new String[]{
            "Master Brightness",
            "Red Low", "Red Mid", "Red High", "Red White",
            "Green Low", "Green Mid", "Green High", "Green White",
            "Blue Low", "Blue Mid", "Blue High", "Blue White"
        };
        String[] sectionTitles = new String[]{
            "Master Brightness", "White", "Red", "Green", "Blue"
        };
        int[][] sectionIndices = new int[][]{
            new int[]{0},
            new int[]{4, 8, 12},
            new int[]{1, 2, 3},
            new int[]{5, 6, 7},
            new int[]{9, 10, 11}
        };

        for (int sec = 0; sec < sectionTitles.length; sec++) {
            if (sec > 0) {
                addDivider(root);
            }
            TextView secHdr = new TextView(this);
            secHdr.setText(sectionTitles[sec]);
            secHdr.setTextSize(14f);
            secHdr.setTextColor(0xFFAAAACC);
            secHdr.setPadding(0, 2, 0, 6);
            root.addView(secHdr);

            for (int idx : sectionIndices[sec]) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);

                TextView lbl = new TextView(this);
                lbl.setText(names[idx]);
                lbl.setWidth(360);
                row.addView(lbl);

                TextView vLbl = new TextView(this);
                vLbl.setText(String.valueOf(valsBottom[idx]));
                vLbl.setWidth(110);
                valLabels[idx] = vLbl;
                row.addView(vLbl);

                SeekBar sb = new SeekBar(this);
                sb.setMax(99); // 1..100
                sb.setKeyProgressIncrement(1);
                sb.setFocusable(true);
                sb.setProgress(valsBottom[idx] - 1);
                LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                row.addView(sb, sbLp);
                bars[idx] = sb;

                sb.setOnFocusChangeListener((v, hasFocus) ->
                    row.setBackgroundColor(hasFocus ? 0xFF28324A : 0x00000000));

                sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        if (fromUser) {
                            int[] cur = activeVals();
                            if (isTopTab) exactTopCurves = null; else exactBottomCurves = null;
                            cur[idx] = progress + 1;
                            valLabels[idx].setText(String.valueOf(cur[idx]));
                            refreshPlot();
                            saveCurves();
                            if (autoBox.isChecked()) requestLiveApply();
                        }
                    }
                    @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                    @Override public void onStopTrackingTouch(SeekBar seekBar) {
                        if (autoBox.isChecked()) requestLiveApply();
                    }
                });

                root.addView(row);
            }
        }

        addDivider(root);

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

        dimLevel = getPreferences(MODE_PRIVATE).getInt("dim_level", 15);
        dimBox = new CheckBox(this);
        dimBox.setText("Dim Mode (simulate low brightness)");
        dimBox.setChecked(false);
        dimBox.setFocusable(true);
        dimBox.setOnFocusChangeListener((v, hasFocus) ->
            dimBox.setBackgroundColor(hasFocus ? 0xFF28324A : 0x00000000));
        dimBox.setOnCheckedChangeListener((b, checked) -> toggleDimMode(checked));
        root.addView(dimBox);

        LinearLayout dimRow = new LinearLayout(this);
        dimRow.setOrientation(LinearLayout.HORIZONTAL);
        dimRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView dimLbl = new TextView(this);
        dimLbl.setText("Dim Level");
        dimLbl.setWidth(360);
        dimRow.addView(dimLbl);
        dimValLabel = new TextView(this);
        dimValLabel.setText(String.valueOf(dimLevel));
        dimValLabel.setWidth(110);
        dimRow.addView(dimValLabel);
        dimBar = new SeekBar(this);
        dimBar.setMax(99);
        dimBar.setKeyProgressIncrement(1);
        dimBar.setFocusable(true);
        dimBar.setProgress(Math.max(0, Math.min(99, dimLevel - 1)));
        dimBar.setOnFocusChangeListener((v, hasFocus) ->
            dimRow.setBackgroundColor(hasFocus ? 0xFF28324A : 0x00000000));
        dimBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    dimLevel = progress + 1;
                    dimValLabel.setText(String.valueOf(dimLevel));
                    getPreferences(MODE_PRIVATE).edit().putInt("dim_level", dimLevel).apply();
                    if (dimBox.isChecked()) applyDimBrightness();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                if (dimBox.isChecked()) applyDimBrightness();
            }
        });
        dimRow.addView(dimBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(dimRow);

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
        scriptRow.addView(bridgeStatus);
        LinearLayout scriptBtns = new LinearLayout(this);
        scriptBtns.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(scriptBtns, "Make Start Script", this::makeStartScript);
        addBtn(scriptBtns, "Stop Bridge", this::stopBridge);
        addBtn(scriptBtns, "Check Bridge", this::refreshBridgeStatus);
        addBtn(scriptBtns, "Open Settings", this::openSystemSettings);
        scriptRow.addView(scriptBtns);
        root.addView(scriptRow);

        addDivider(root);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        initBtn = addBtn(row1, "Init 120Hz", () -> applyCurve(true));
        addBtn(row1, "Apply", () -> applyCurve(false));
        addBtn(row1, "Load Saved", this::loadSaved);
        addBtn(row1, "Stock", this::resetStock);
        root.addView(row1);

        row2Layout = new LinearLayout(this);
        row2Layout.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(row2Layout, "Restore 60Hz", this::restore60Hz);
        addBtn(row2Layout, "Save .sh", this::saveSh);
        addBtn(row2Layout, "Bake DTBO", this::bakeDtbo);
        addBtn(row2Layout, "Flash DTBO", this::confirmFlashDtbo);
        root.addView(row2Layout);

        row3Layout = new LinearLayout(this);
        row3Layout.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(row3Layout, "Save Top .sh", this::saveSh);
        root.addView(row3Layout);

        statusText = new TextView(this);
        statusText.setText("Ready (Rust JNI loaded). Tap 'Init 120Hz' after boot/wake.");
        statusText.setPadding(0, 14, 0, 0);
        root.addView(statusText);

        setContentView(scroll);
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
        if (ScriptBridge.scriptMode) refreshBridgeStatus();
    }

    private void refreshBridgeStatus() {
        if (bridgeStatus == null) return;
        boolean alive = ScriptBridge.isBridgeAlive(this);
        bridgeStatus.setText(alive
            ? "Bridge: RUNNING. Live apply, wake re-apply, 60 Hz switch handling and Dim Mode work without root."
            : "Bridge: not running. Each button writes a script to " + ScriptBridge.scriptsDir(this).getAbsolutePath()
                + ". Scripts apply once and are lost when the screen sleeps. To re-apply on wake and live control, "
                + "tap Make Start Script and run ThorRescreen_Start.sh (once per boot).");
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

    private String bottomInitCmd() {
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

    @Override
    protected void onDestroy() {
        if (ScriptBridge.scriptMode) {
            if (isFinishing() && dimBox != null && dimBox.isChecked() && ScriptBridge.isBridgeAlive(this)) {
                new Thread(() -> ScriptBridge.sendSync(getApplicationContext(), "UNDIM\n", 4000)).start();
            }
            super.onDestroy();
            return;
        }
        if (isFinishing() && dimBox != null && dimBox.isChecked() && savedSysBrightness != null) {
            String mode = savedSysBrightMode != null ? savedSysBrightMode : "0";
            StringBuilder restore = new StringBuilder();
            restore.append("settings put system screen_brightness_mode ").append(mode)
                   .append("; settings put system screen_brightness ").append(savedSysBrightness);
            if (savedPanel0 != null) restore.append("; echo ").append(savedPanel0).append(" > /sys/class/backlight/panel0-backlight/brightness");
            if (savedPanel1 != null) restore.append("; echo ").append(savedPanel1).append(" > /sys/class/backlight/panel1-backlight/brightness");
            RescreenService.execRootAsync(restore.toString(), null);
        }
        super.onDestroy();
    }

    private void toggleDimMode(boolean enable) {
        if (ScriptBridge.scriptMode) {
            if (ScriptBridge.isBridgeAlive(this)) {
                sendBridgeAsync(enable ? ("DIM " + dimLevel + "\n") : "UNDIM\n",
                    enable ? ("Dim Mode ON (" + dimLevel + "% of saved brightness, via bridge)")
                           : "Dim Mode OFF (restored both displays, via bridge)");
            } else if (enable) {
                writeScriptAndTell("ThorRescreen_Dim_On.sh", ScriptBridge.dimOnScript(dimLevel),
                    "Dim Mode ON (" + dimLevel + "%) script written. Run ThorRescreen_Dim_Off.sh to undo.", false);
                try { ScriptBridge.writeLauncher(this, "ThorRescreen_Dim_Off.sh", ScriptBridge.dimOffScript()); } catch (Exception ignored) {}
            } else {
                writeScriptAndTell("ThorRescreen_Dim_Off.sh", ScriptBridge.dimOffScript(),
                    "Dim Mode OFF script written. It restores the brightness saved by Dim On.", false);
            }
            return;
        }
        if (enable) {
            if (savedSysBrightness == null) {
                new Thread(() -> {
                    String br = "151", md = "0", p0 = "2417", p1 = "1502";
                    try {
                        Process p = new ProcessBuilder("su", "-c",
                            "settings get system screen_brightness; settings get system screen_brightness_mode; "
                            + "cat /sys/class/backlight/panel0-backlight/brightness 2>/dev/null; "
                            + "cat /sys/class/backlight/panel1-backlight/brightness 2>/dev/null"
                        ).start();
                        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                            String l1 = r.readLine();
                            String l2 = r.readLine();
                            String l3 = r.readLine();
                            String l4 = r.readLine();
                            if (l1 != null && !l1.trim().isEmpty() && !"null".equals(l1.trim())) br = l1.trim();
                            if (l2 != null && !l2.trim().isEmpty() && !"null".equals(l2.trim())) md = l2.trim();
                            if (l3 != null && !l3.trim().isEmpty()) p0 = l3.trim();
                            if (l4 != null && !l4.trim().isEmpty()) p1 = l4.trim();
                        }
                        p.waitFor();
                    } catch (Exception ignored) {}
                    savedSysBrightness = br;
                    savedSysBrightMode = md;
                    savedPanel0 = p0;
                    savedPanel1 = p1;
                    runOnUiThread(this::applyDimBrightness);
                }).start();
            } else {
                applyDimBrightness();
            }
        } else if (savedSysBrightness != null) {
            String br = savedSysBrightness;
            String md = savedSysBrightMode != null ? savedSysBrightMode : "0";
            String p0 = savedPanel0;
            String p1 = savedPanel1;
            savedSysBrightness = null;
            savedSysBrightMode = null;
            savedPanel0 = null;
            savedPanel1 = null;
            StringBuilder restore = new StringBuilder();
            restore.append("settings put system screen_brightness_mode ").append(md)
                   .append("; settings put system screen_brightness ").append(br);
            if (p0 != null) restore.append("; echo ").append(p0).append(" > /sys/class/backlight/panel0-backlight/brightness");
            if (p1 != null) restore.append("; echo ").append(p1).append(" > /sys/class/backlight/panel1-backlight/brightness");
            RescreenService.execRootAsync(
                restore.toString(),
                err -> runOnUiThread(() -> statusText.setText(
                    err == null ? ("Dim Mode OFF (restored both displays)") : ("Error: " + err)
                ))
            );
        }
    }

    private void applyDimBrightness() {
        if (ScriptBridge.scriptMode) {
            if (ScriptBridge.isBridgeAlive(this)) {
                sendBridgeAsync("DIM " + dimLevel + "\n", "Dim Mode ON (" + dimLevel + "% of saved brightness, via bridge)");
            } else {
                writeScriptAndTell("ThorRescreen_Dim_On.sh", ScriptBridge.dimOnScript(dimLevel),
                    "Dim level " + dimLevel + "% saved to script.", true);
            }
            return;
        }
        int saved0 = parseBrightness(savedPanel0, 2417);
        int saved1 = parseBrightness(savedPanel1, 1502);
        int savedSystem = parseBrightness(savedSysBrightness, 151);
        int dim0 = Math.max(16, Math.round(saved0 * (dimLevel / 100.0f)));
        int dim1 = Math.max(16, Math.round(saved1 * (dimLevel / 100.0f)));
        int dimSystem = Math.max(1, Math.round(savedSystem * (dimLevel / 100.0f)));
        String cmd = "settings put system screen_brightness_mode 0; "
            + "settings put system screen_brightness " + dimSystem + "; "
            + "echo " + dim0 + " > /sys/class/backlight/panel0-backlight/brightness 2>/dev/null; "
            + "echo " + dim1 + " > /sys/class/backlight/panel1-backlight/brightness 2>/dev/null";
        RescreenService.execRootAsync(
            cmd,
            err -> runOnUiThread(() -> statusText.setText(
                err == null ? ("Dim Mode ON (" + dimLevel + "% of saved brightness)") : ("Error: " + err)
            ))
        );
    }

    private static int parseBrightness(String value, int fallback) {
        try {
            return Math.max(1, Integer.parseInt(value));
        } catch (Exception ignored) {
            return fallback;
        }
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
        tabBottomBtn.setEnabled(top);
        tabTopBtn.setEnabled(!top);
        initBtn.setVisibility(top ? android.view.View.GONE : android.view.View.VISIBLE);
        row2Layout.setVisibility(top ? android.view.View.GONE : android.view.View.VISIBLE);
        row3Layout.setVisibility(top ? android.view.View.VISIBLE : android.view.View.GONE);
        syncSliders();
        statusText.setText(top
            ? "Top Screen (ICNA3520 / DSI-1): 75 = Stock. Higher = brighter, lower = darker."
            : "Bottom Screen (CH13726A / DSI-2): 75 = Stock. Tap 'Init 120Hz' after boot/wake.");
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
            bars[i].setProgress(Math.max(0, Math.min(99, v[i] - 1)));
            valLabels[i].setText(String.valueOf(v[i]));
        }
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
        runPrivileged(nativeBuildRestore60Cmd(), "ThorRescreen_Restore_60Hz.sh",
            "Restore 60Hz (B9 11) + stock curve", "Restored 60Hz (B9 11) + stock curve", false);
    }

    private void resetStock() {
        if (isTopTab) exactTopCurves = null; else exactBottomCurves = null;
        int[] v = activeVals();
        for (int i = 0; i < 13; i++) v[i] = 75;
        syncSliders();
        if (autoBox.isChecked()) applyCurve(false, true);
        else statusText.setText("Sliders reset to stock (75)");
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
            for (int i = 0; i < 13; i++) {
                dst[i] = Math.max(1, Math.min(100, (int) Math.round(fParsed[i] * 75.0)));
            }
            syncSliders();
            applyAfterLoad(label);
        });
    }

    /** Loading a profile applies it at once, whether or not live apply is ticked. */
    private void applyAfterLoad(String label) {
        if (ScriptBridge.scriptMode && !ScriptBridge.isBridgeAlive(this)) {
            syncWakeCommands();
            statusText.setText("Loaded " + label + ", not applied: the bridge is not running. "
                + "Tap Apply to write a script, or run ThorRescreen_Start.sh first.");
            return;
        }
        applyCurve(false);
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
