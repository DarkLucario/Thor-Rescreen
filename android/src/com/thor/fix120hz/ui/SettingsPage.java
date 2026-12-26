package com.thor.fix120hz.ui;

import android.os.Build;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.thor.fix120hz.MainActivity;
import com.thor.fix120hz.access.ScriptBridge;
import com.thor.fix120hz.control.Prefs;

/** The options page, which takes the curve's place when it is open. */
public final class SettingsPage {
    public final ScrollView view;
    private final MainActivity app;
    private final Button bakeButton, flashButton;
    private final CheckBox scriptBox, keep120Box;
    /** Shown in root mode only. */
    private final CheckBox bootBox;
    /** Shown in non-root mode only. */
    private final LinearLayout bridgeSection;
    private final TextView bridgeStatus;

    public SettingsPage(MainActivity app) {
        this.app = app;
        final Prefs prefs = app.prefs;
        view = new ScrollView(app);
        LinearLayout page = Widgets.column(app);
        page.setPadding(28, 16, 28, 28);
        view.addView(page);

        Widgets.addCheckBox(page, "Live apply while dragging", prefs.liveApply(), (b, on) -> prefs.setLiveApply(on));
        Widgets.addCheckBox(page, "Keep alive in background", prefs.keepAlive(), (b, on) -> {
            prefs.setKeepAlive(on);
            app.control.setKeepAlive(on);
        });
        Widgets.addCheckBox(page, "Auto re-apply on screen wake", prefs.reapplyOnWake(), (b, on) -> {
            prefs.setReapplyOnWake(on);
            app.control.saveWakeCommands();
            app.control.updateBridge();
        });
        keep120Box = Widgets.addCheckBox(page, "Keep 120 Hz in games (games can't lower the screens to 60 Hz)", app.control.keeps120(),
            (b, on) -> { if (on != app.control.keeps120()) app.control.setKeep120(on); });
        if (Build.VERSION.SDK_INT < 31) keep120Box.setVisibility(View.GONE); // needs Android 12
        bootBox = Widgets.addCheckBox(page, "Apply at boot (needs Keep alive)", prefs.applyAtBoot(),
            (b, on) -> prefs.setApplyAtBoot(on));
        Widgets.addDivider(page);

        LinearLayout tools = Widgets.row(app);
        bakeButton = Widgets.addButton(tools, "Bake DTBO", app.dtbo::bake);
        flashButton = Widgets.addButton(tools, "Flash DTBO", app.dtbo::confirmFlash);
        Widgets.addButton(tools, "Tap Finder (current panel)", app::startTapFinder);
        page.addView(tools);
        Widgets.addDivider(page);

        scriptBox = Widgets.addCheckBox(page, "Non-root mode (use Run Script as Root)", ScriptBridge.scriptMode,
            (b, on) -> app.setScriptMode(on, true));

        bridgeSection = Widgets.column(app);
        bridgeStatus = new TextView(app);
        bridgeStatus.setTextSize(13f);
        bridgeStatus.setTextColor(0xFFAAAACC);
        bridgeStatus.setPadding(0, 4, 0, 6);
        bridgeStatus.setOnClickListener(v -> refreshBridgeStatus());
        bridgeSection.addView(bridgeStatus);
        LinearLayout bridgeButtons = Widgets.row(app);
        Widgets.addButton(bridgeButtons, "Stop Bridge", app.control::stopBridge);
        bridgeSection.addView(bridgeButtons);
        page.addView(bridgeSection);
    }

    /** DTBO only holds the Bottom's curves. */
    public void showPanel(boolean top) {
        bakeButton.setVisibility(top ? View.GONE : View.VISIBLE);
        flashButton.setVisibility(top ? View.GONE : View.VISIBLE);
    }

    /** Shows Android's own setting. Something else may have changed it. */
    public void refreshKeep120() { keep120Box.setChecked(app.control.keeps120()); }

    /** Ticks or unticks non-root mode; a change calls MainActivity.setScriptMode. */
    public void setScriptModeChecked(boolean on) { scriptBox.setChecked(on); }

    public void updateScriptMode() {
        bootBox.setVisibility(ScriptBridge.scriptMode ? View.GONE : View.VISIBLE);
        bridgeSection.setVisibility(ScriptBridge.scriptMode ? View.VISIBLE : View.GONE);
        if (ScriptBridge.scriptMode) refreshBridgeStatus();
    }

    public void refreshBridgeStatus() {
        boolean alive = ScriptBridge.isAlive(app);
        bridgeStatus.setText(alive && ScriptBridge.isOld(app)
            ? "Bridge: RUNNING, but started by an older version. Run " + ScriptBridge.SCRIPT + " once more "
                + "to get the new one. (Tap to re-check.)"
            : alive ? "Bridge: RUNNING. Live apply works, and your curves come back after sleep and when a game changes the refresh rate, even with this app closed. (Tap to re-check.)"
            : "Bridge: not running, so nothing reaches the screens. Tap Bridge for how to start it (once after every restart). (Tap to re-check.)");
    }
}
