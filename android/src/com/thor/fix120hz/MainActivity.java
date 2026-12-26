package com.thor.fix120hz;

import android.graphics.drawable.Drawable;
import android.Manifest;
import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * The app's one screen: a toolbar down each side, the curve between them, the sliders beneath it.
 * It builds the layout and connects the parts, which do the work (see docs/ARCHITECTURE.md).
 *
 * This class must keep its name: launchers, the return_to_app.sh script and the saved settings use it.
 */
public class MainActivity extends Activity {
    private static final String STATE_TOP = "showing_top";

    Prefs prefs;
    Panel bottom, bottom60, top;
    PanelControl control;
    CurveEditor editor;
    SliderDrawer sliders;
    ProfileFiles profiles;
    DtboTools dtbo;
    SettingsPage settings;

    private boolean showingTop = false;
    private boolean showingSettings = false;
    private TapFinder tapFinder;

    private TextView statusText;
    /** Holds the curve and sliders, or the settings page. */
    private LinearLayout body;
    private Button panelButton, modeButton, peekButton, scriptButton, settingsButton;

    /** The panel being edited. */
    Panel panel() { return showingTop ? top : control.bottomPanel(); }

    void status(String msg) { statusText.setText(msg); }

    void savePanels() { prefs.savePanels(bottom, bottom60, top); }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScriptBridge.init(this);
        prefs = new Prefs(this);
        ScriptBridge.scriptMode = prefs.scriptMode(false);
        bottom = Panel.bottom120();
        bottom60 = Panel.bottom60();
        top = Panel.top();
        prefs.loadPanels(bottom, bottom60, top);

        control = new PanelControl(this);
        editor = new CurveEditor(this);
        sliders = new SliderDrawer(this);
        profiles = new ProfileFiles(this);
        dtbo = new DtboTools(this);
        settings = new SettingsPage(this); // its buttons need the parts above

        ActionBar bar = getActionBar();
        if (bar != null) bar.hide(); // the space goes to the curve and sliders
        setContentView(buildScreen());
        showBody();
        switchPanel(savedInstanceState != null && savedInstanceState.getBoolean(STATE_TOP));
        editor.view.requestFocus();
        updateScriptModeUi();

        control.saveWakeCommands();
        if (prefs.keepAlive()) control.setKeepAlive(true);
        else control.updateBridge();
        if (!prefs.scriptModeChosen()) detectRootAndPickMode();
        else if (!ScriptBridge.scriptMode) switchModeIfSuIsGone();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!ScriptBridge.scriptMode) return;
        settings.refreshBridgeStatus();
        control.updateBridge(); // the user may just have started it
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(STATE_TOP, showingTop);
    }

    @Override
    protected void onPause() {
        super.onPause();
        control.endPeek();
        savePanels();
        control.handOver();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Left the app, moved it to the other screen, or the Thor slept: don't leave a test on the panel.
        if (tapFinder != null) tapFinder.abort();
        tapFinder = null;
        editor.abortCalibration();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        profiles.onActivityResult(request, result, data);
    }

    // ------------------------------------------------------------------ layout

    private View buildScreen() {
        LinearLayout left = Widgets.sideBar(this);
        panelButton = Widgets.addTool(left, "", R.drawable.ic_panel_bottom, () -> switchPanel(!showingTop));
        modeButton = Widgets.addTool(left, "", 0, this::onModeButton);
        modeButton.setOnLongClickListener(v -> { control.applyCurrent(); return true; });
        Widgets.addTool(left, "Undo", R.drawable.ic_undo, editor::undo);
        Widgets.addTool(left, "Redo", R.drawable.ic_redo, editor::redo);
        Widgets.addTool(left, "Stock", R.drawable.ic_stock, editor::stock)
            .setTooltipText("Factory curve, everything at 75, and the original DTBO");
        peekButton = Widgets.addTool(left, "Peek", R.drawable.ic_peek, control::togglePeek);
        peekButton.setTooltipText("Show the factory curve until you tap again");

        LinearLayout right = Widgets.sideBar(this);
        Widgets.addTool(right, "Profiles", R.drawable.ic_profiles, profiles::show)
            .setTooltipText("Save and load curves: 5 for the Top, 5 for the Bottom at 120 Hz, 5 at 60 Hz");
        editor.setGrabButton(Widgets.addTool(right, "Nearest", R.drawable.ic_grab, editor::cycleGrab));
        Widgets.addTool(right, "Calibrate", R.drawable.ic_calibrate, editor::startCalibration);
        right.addView(new View(this), Widgets.toolCell(this)); // so the buttons on both sides line up
        scriptButton = Widgets.addTool(right, "Bridge", R.drawable.ic_script, control::showBridgeHelp);
        scriptButton.setTooltipText("The script that gives this app access without root");
        settingsButton = Widgets.addTool(right, "Settings", R.drawable.ic_settings, this::toggleSettings);
        try {
            // The gear of Android's own Settings icon, as this device draws it.
            Drawable gear = Widgets.iconSymbol(this, getPackageManager().getApplicationIcon("com.android.settings"));
            if (gear != null) Widgets.setToolIcon(settingsButton, gear);
        } catch (PackageManager.NameNotFoundException keepOurs) {}

        int dp8 = Widgets.dp(this, 8);
        statusText = new TextView(this);
        statusText.setText("Ready.");
        statusText.setTextSize(13f);
        statusText.setTextColor(0xFFFFFFFF);
        statusText.setMaxLines(2);
        statusText.setAutoSizeTextTypeUniformWithConfiguration(8, 13, 1, TypedValue.COMPLEX_UNIT_SP);
        statusText.setEllipsize(TextUtils.TruncateAt.END);
        statusText.setGravity(Gravity.CENTER_VERTICAL);
        statusText.setPadding(dp8, 0, dp8, 0);
        statusText.setBackgroundColor(Widgets.BAR);

        body = Widgets.column(this);
        LinearLayout center = Widgets.column(this);
        center.addView(statusText, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(this, 28)));
        center.addView(body, Widgets.fillHeight());

        int barWidth = Widgets.dp(this, 65), full = ViewGroup.LayoutParams.MATCH_PARENT;
        LinearLayout screen = Widgets.row(this);
        screen.setBackgroundColor(Widgets.WINDOW);
        screen.addView(left, new LinearLayout.LayoutParams(barWidth, full));
        screen.addView(center, new LinearLayout.LayoutParams(0, full, 1f));
        screen.addView(right, new LinearLayout.LayoutParams(barWidth, full));
        return screen;
    }

    private void showBody() {
        body.removeAllViews();
        if (showingSettings) {
            body.addView(settings.view, Widgets.fillHeight());
            settings.view.scrollTo(0, 0);
        } else {
            LinearLayout.LayoutParams lp = Widgets.fillHeight();
            lp.setMargins(12, 12, 12, 12);
            body.addView(editor.view, lp);
            body.addView(sliders.view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        settingsButton.setSelected(showingSettings);
    }

    private void toggleSettings() {
        showingSettings = !showingSettings;
        settings.refreshKeep120();
        showBody();
    }

    // ------------------------------------------------------------------ showing the current state

    /** While the current curve is being dragged: redraw, and send it if live apply is on. */
    void curveMoved() {
        editor.refresh();
        sliders.refresh();
        control.liveApply();
    }

    /** After a finished edit to the current curve. */
    void curveChanged() {
        curveMoved();
        savePanels();
    }

    void peekChanged() {
        peekButton.setSelected(control.peeking());
        sliders.sync();
        editor.sync();
    }

    /** The Bottom went to 120 Hz or 60 Hz, which have a curve each. */
    void modeChanged() {
        updateModeUi();
        showPanel();
    }

    /** After the whole curve or the shown panel changed. */
    void showPanel() {
        sliders.sync();
        editor.sync();
        savePanels();
    }

    void switchPanel(boolean toTop) {
        control.endPeek();
        showingTop = toTop;
        settings.showPanel(toTop);
        updateModeUi();
        showPanel();
        status(toTop
            ? "Top (ICNA3520): drag any color line to reshape it. Dashed line = factory (75)."
            : "Bottom (CH13726A): " + (control.mode120 ? "120" : "60")
                + " Hz curve. Drag any color line to reshape it. Dashed line = factory (75).");
    }

    private void updateModeUi() {
        boolean mode120 = control.mode120;
        panelButton.setText(showingTop ? "Top" : "Bottom");
        Widgets.setToolIcon(panelButton, showingTop ? R.drawable.ic_panel_top : R.drawable.ic_panel_bottom);
        // The Top has no Hz mode, so there the button sends the curve.
        Widgets.setToolIcon(modeButton, showingTop ? R.drawable.ic_apply : 0);
        modeButton.setText(showingTop ? "Apply" : mode120 ? "120 Hz" : "60 Hz");
        modeButton.setTextSize(showingTop ? 10f : 14f);
        modeButton.setSelected(!showingTop && mode120);
    }

    // ------------------------------------------------------------------ input

    /** Bottom: flips 120 Hz / 60 Hz. Top: applies the curve. Holding the button re-sends without flipping. */
    private void onModeButton() {
        if (!showingTop) control.setMode120(!control.mode120);
        control.applyCurrent();
    }

    /** Controller: L1/R1 switch panels, X changes the grab mode, Y goes between the curve and the toolbar. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event);
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_L1:
                if (showingTop) switchPanel(false);
                return true;
            case KeyEvent.KEYCODE_BUTTON_R1:
                if (!showingTop) switchPanel(true);
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                if (!editor.view.hasFocus()) break;
                editor.cycleGrab();
                return true;
            case KeyEvent.KEYCODE_BUTTON_Y:
                // The D-pad belongs to the curve while it has focus, so it needs another way out.
                if (editor.view.hasFocus()) modeButton.requestFocus(); else editor.view.requestFocus();
                return true;
            default:
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (showingSettings) toggleSettings(); // Back (or B) leaves Settings first
        else super.onBackPressed();
    }

    /** Maps the current panel's curve points to the grays they control (a developer tool, see TapFinder). */
    void startTapFinder() {
        if (!control.canWriteNow("Tap Finder")) return;
        control.endPeek();
        tapFinder = new TapFinder(this, new TapFinder.Host() {
            @Override public String exactCmd(int[] curve, boolean t) { return NativeLib.applyCommand(curve, t, false); }
            @Override public String restoreCmd(boolean t) { return control.restoreCommand(t); }
            @Override public String send(String cmd) { return RootShell.exec(cmd); }
            @Override public void status(String msg) { MainActivity.this.status(msg); }
        }, showingTop, panel().stock);
        tapFinder.start();
    }

    // ------------------------------------------------------------------ root or non-root mode

    void setScriptMode(boolean on, boolean fromUser) {
        boolean changed = ScriptBridge.scriptMode != on;
        ScriptBridge.scriptMode = on;
        prefs.setScriptMode(on);
        if (on && Build.VERSION.SDK_INT == 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 101);
        }
        updateScriptModeUi();
        if (!changed) return;
        if (fromUser) {
            status(on
                ? "Non-root mode: tap Bridge to see how to start it."
                : "Root mode: actions use su.");
        }
        if (prefs.keepAlive()) {
            // Restart so the notification shows the right mode.
            control.setKeepAlive(false);
            control.setKeepAlive(true);
        }
    }

    private void updateScriptModeUi() {
        // The start script only matters without root; with root the app starts the bridge itself.
        scriptButton.setVisibility(ScriptBridge.scriptMode ? View.VISIBLE : View.INVISIBLE);
        settings.updateScriptMode();
        control.writeBridgeScript();
    }

    /** First launch only: rooted devices keep su, everything else switches to Run Script as Root. */
    private void detectRootAndPickMode() {
        new Thread(() -> {
            final boolean rooted = hasRoot();
            runOnUiThread(() -> {
                if (prefs.scriptModeChosen()) return;
                settings.setScriptModeChecked(!rooted); // calls setScriptMode when it changes
                setScriptMode(!rooted, false);
                status(rooted
                    ? "Root detected: using su."
                    : "No root detected: non-root mode on. Tap Bridge to start.");
            });
        }).start();
    }

    private static boolean hasRoot() {
        try {
            Process p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            // Wait first: reading blocks for as long as a permission prompt is left unanswered.
            if (!p.waitFor(15, TimeUnit.SECONDS)) {
                p.destroy();
                return false;
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = r.readLine();
                return p.exitValue() == 0 && line != null && line.contains("uid=0");
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** Root mode was saved earlier, but the device has been unrooted since: su no longer exists. */
    private void switchModeIfSuIsGone() {
        String path = System.getenv("PATH");
        if (path == null) return;
        for (String dir : path.split(":")) if (new File(dir, "su").exists()) return;
        // PATH lookups can be hidden from apps, so confirm by trying to start it.
        new Thread(() -> {
            try {
                new ProcessBuilder("su", "-v").redirectErrorStream(true).start().destroy();
            } catch (IOException noSu) {
                runOnUiThread(() -> {
                    if (ScriptBridge.scriptMode || isFinishing()) return;
                    settings.setScriptModeChecked(true); // calls setScriptMode
                    status("Root is gone: non-root mode on. Tap Bridge to start.");
                });
            }
        }).start();
    }
}
