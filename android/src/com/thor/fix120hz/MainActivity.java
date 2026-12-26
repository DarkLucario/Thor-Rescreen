package com.thor.fix120hz;

import android.Manifest;
import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.thor.fix120hz.access.RootShell;
import com.thor.fix120hz.access.ScriptBridge;
import com.thor.fix120hz.control.DtboTools;
import com.thor.fix120hz.control.PanelControl;
import com.thor.fix120hz.control.Prefs;
import com.thor.fix120hz.control.ProfileFiles;
import com.thor.fix120hz.curve.NativeLib;
import com.thor.fix120hz.curve.Panel;
import com.thor.fix120hz.ui.CurveEditor;
import com.thor.fix120hz.ui.SettingsPage;
import com.thor.fix120hz.ui.SliderDrawer;
import com.thor.fix120hz.ui.TapFinder;
import com.thor.fix120hz.ui.Widgets;
import java.util.Arrays;

/**
 * The app's one screen: a toolbar down each side, the curve between them, the sliders beneath it.
 * It builds the layout and connects the parts, which do the work (see docs/ARCHITECTURE.md).
 *
 * This class must keep its name: launchers, the return_to_app.sh script and the saved settings use it.
 */
public class MainActivity extends Activity {
    private static final String STATE_TOP = "showing_top", STATE_SOFTWARE = "showing_software";

    public Prefs prefs;
    public Panel bottom, bottom60, top;
    /** The display chip's curves, one per screen. They stay the same at 120 Hz and 60 Hz. */
    public Panel softBottom, softTop;
    public PanelControl control;
    public CurveEditor editor;
    SliderDrawer sliders;
    ProfileFiles profiles;
    public DtboTools dtbo;
    public SettingsPage settings;

    private boolean showingTop = false;
    /** The software curve is being edited instead of the panel's own. */
    private boolean showingSoftware = true;
    private boolean showingSettings = false;
    private TapFinder tapFinder;

    private TextView statusText;
    /** Holds the curve and sliders, or the settings page. */
    private LinearLayout body;
    private Button panelButton, modeButton, layerButton, peekButton, scriptButton, settingsButton;

    /** The curve being edited. */
    public Panel panel() { return showingSoftware ? software(showingTop) : showingTop ? top : control.bottomPanel(); }

    public Panel software(boolean ofTop) { return ofTop ? softTop : softBottom; }

    public void status(String msg) { statusText.setText(msg); }

    public void savePanels() { prefs.savePanels(bottom, bottom60, top, softBottom, softTop); }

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
        softBottom = Panel.software(false);
        softTop = Panel.software(true);
        prefs.loadPanels(bottom, bottom60, top, softBottom, softTop);

        control = new PanelControl(this);
        editor = new CurveEditor(this);
        sliders = new SliderDrawer(this);
        profiles = new ProfileFiles(this);
        dtbo = new DtboTools(this);
        settings = new SettingsPage(this); // its buttons need the parts above

        ActionBar bar = getActionBar();
        if (bar != null) bar.hide(); // the space goes to the curve and sliders
        setContentView(buildScreen());
        Widgets.hideSystemBars(getWindow());
        showBody();
        showingSoftware = savedInstanceState == null || savedInstanceState.getBoolean(STATE_SOFTWARE);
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
        out.putBoolean(STATE_SOFTWARE, showingSoftware);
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
        editor.setGrabButton(Widgets.addTool(left, "Nearest", R.drawable.ic_grab, editor::cycleGrab));
        Widgets.addTool(left, "Undo", R.drawable.ic_undo, editor::undo);
        Widgets.addTool(left, "Redo", R.drawable.ic_redo, editor::redo);
        Widgets.addTool(left, "Stock", R.drawable.ic_stock, editor::stock)
            .setTooltipText("Back to the factory curve");
        peekButton = Widgets.addTool(left, "Peek", R.drawable.ic_peek, control::togglePeek);
        peekButton.setTooltipText("Show the factory curve until you tap again");

        LinearLayout right = Widgets.sideBar(this);
        layerButton = Widgets.addTool(right, "", R.drawable.ic_layer, () -> showLayer(!showingSoftware));
        layerButton.setTooltipText("Edit the panel's own curve, or the software curve on top of it");
        Widgets.addTool(right, "Profiles", R.drawable.ic_profiles, profiles::show)
            .setTooltipText("Save and load curves: 5 for each curve");
        Widgets.addTool(right, "Calibrate", R.drawable.ic_calibrate, editor::startCalibration);
        Widgets.addTool(right, "Refresh", R.drawable.ic_refresh, control::pixelRefresh)
            .setTooltipText("AYN's OLED pixel refresh on both screens, 9 seconds. Tap the screen to end it.");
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
    public void curveMoved() {
        editor.refresh();
        sliders.refresh();
        control.liveApply();
    }

    /** After a finished edit to the current curve. */
    public void curveChanged() {
        curveMoved();
        savePanels();
    }

    public void peekChanged() {
        peekButton.setSelected(control.peeking());
        sliders.sync();
        editor.sync();
    }

    /** The Bottom went to 120 Hz or 60 Hz, which have a curve each. */
    public void modeChanged() {
        updateModeUi();
        showPanel();
    }

    /** After the whole curve or the shown panel changed. */
    public void showPanel() {
        sliders.sync();
        editor.sync();
        savePanels();
    }

    public void switchPanel(boolean toTop) {
        control.endPeek();
        showingTop = toTop;
        settings.showPanel(toTop);
        updateModeUi();
        showPanel();
        status(showingSoftware
            ? (toTop ? "Top" : "Bottom") + " software curve, on top of the panel's own. It can darken or tint any gray, on every refresh rate."
            : toTop
            ? "Top (ICNA3520): drag any color line to reshape it. Dashed line = factory (75)."
            : "Bottom (CH13726A): " + (control.mode120 ? "120" : "60")
                + " Hz curve. Drag any color line to reshape it. Dashed line = factory (75).");
    }

    /** Switches between the panel's own curve and the software curve. */
    public void showLayer(boolean software) {
        control.endPeek();
        showingSoftware = software;
        switchPanel(showingTop);
    }

    public void showSoftware(boolean ofTop) {
        showingSoftware = true;
        switchPanel(ofTop);
    }

    private void updateModeUi() {
        layerButton.setText(showingSoftware ? "Software" : "Panel");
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

    /** Y is held: D-pad steps on the curve and sliders are bigger. */
    private boolean yHeld;
    /** This press of B was used here, so its release is too. */
    private boolean bUsed;
    /** LT and RT as buttons, then as axes. A controller can send one pull both ways. */
    private final boolean[] triggers = new boolean[4];

    /** How far one D-pad press moves a point or a slider. */
    public int stepSize() { return yHeld ? 5 : 1; }

    /**
     * Controller: LT and RT both swap the screens, LB/RB go along the curve's points, X changes the color, holding Y
     * makes bigger steps. B leaves the curve and the sliders for the toolbar, because they use the D-pad themselves.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_Y:
                yHeld = down;
                return true;
            case KeyEvent.KEYCODE_BUTTON_L2:
            case KeyEvent.KEYCODE_BUTTON_R2:
                trigger(event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L2 ? 0 : 1, down);
                return true;
            case KeyEvent.KEYCODE_BUTTON_L1:
            case KeyEvent.KEYCODE_BUTTON_R1:
                if (down && !showingSettings) editor.stepPoint(event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L1 ? -1 : 1);
                return true;
            case KeyEvent.KEYCODE_BUTTON_X:
                if (down && !showingSettings && event.getRepeatCount() == 0) editor.nextColor();
                return true;
            case KeyEvent.KEYCODE_BUTTON_B:
                if (down && (editor.view.hasFocus() || sliders.view.hasFocus())) {
                    bUsed = true;
                    modeButton.requestFocus();
                }
                if (!bUsed) break;
                bUsed = down;
                return true;
            default:
        }
        return super.dispatchKeyEvent(event);
    }

    /** Triggers can also arrive as axes, depending on the controller and its settings. */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
            trigger(2, pulled(e, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE, triggers[2]));
            trigger(3, pulled(e, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, triggers[3]));
        }
        return super.dispatchGenericMotionEvent(e);
    }

    private void trigger(int source, boolean pulled) {
        boolean was = triggers[source % 2] || triggers[source % 2 + 2];
        triggers[source] = pulled;
        if (pulled && !was) switchPanel(!showingTop);
    }

    private static boolean pulled(MotionEvent e, int axis, int otherAxis, boolean was) {
        return Math.max(e.getAxisValue(axis), e.getAxisValue(otherAxis)) > (was ? 0.3f : 0.5f);
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        // The release goes to the other window.
        if (!focused) {
            yHeld = bUsed = false;
            Arrays.fill(triggers, false);
        }
    }

    @Override
    public void onBackPressed() {
        if (showingSettings) toggleSettings(); // Back (or B) leaves Settings first
        else super.onBackPressed();
    }

    /** Maps the current panel's curve points to the grays they control (a developer tool, see TapFinder). */
    public void startTapFinder() {
        if (!control.canWriteNow("Tap Finder")) return;
        if (showingSoftware) showLayer(false); // it maps the panel's own points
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

    public void setScriptMode(boolean on, boolean fromUser) {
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
            final boolean rooted = RootShell.hasRoot();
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

    /** Root mode was saved earlier, but the device has been unrooted since. */
    private void switchModeIfSuIsGone() {
        new Thread(() -> {
            if (!RootShell.suIsMissing()) return;
            runOnUiThread(() -> {
                if (ScriptBridge.scriptMode || isFinishing()) return;
                settings.setScriptModeChecked(true); // calls setScriptMode
                status("Root is gone: non-root mode on. Tap Bridge to start.");
            });
        }).start();
    }
}
