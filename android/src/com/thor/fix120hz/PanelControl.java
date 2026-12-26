package com.thor.fix120hz;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.provider.Settings;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Gets curves onto the panels and keeps them there. Two ways in:
 * su (root mode) or the bridge (non-root). Without either, nothing is sent and the user is told how to start it.
 */
final class PanelControl {
    /** Bridge start, stop and profile updates run in the order they were asked for. */
    private static final ExecutorService BRIDGE_QUEUE = Executors.newSingleThreadExecutor();

    /**
     * Bottom panel mode. true: 120 Hz, RAM bypass (B9 00). false: 60 Hz, the panel's own mode (B9 11).
     * Each has its own curve.
     */
    boolean mode120;

    final RootScripts scripts;
    private final MainActivity app;
    private boolean bridgeHintShown = false;
    /** UI thread only. One live update is in flight at a time; newer ones wait here, one per panel. */
    private boolean liveBusy = false, liveFailed = false;
    private boolean pendingLiveTop = false, pendingLiveBottom = false;
    /** The curve Peek is hiding: its panel shows the factory curve for now. Null when Peek is off. */
    private Panel peeked;

    PanelControl(MainActivity app) {
        this.app = app;
        scripts = new RootScripts(app);
        mode120 = app.prefs.mode120();
    }

    // ------------------------------------------------------------------ what each panel should hold

    /** The Bottom curve of the current mode. */
    Panel bottomPanel() { return mode120 ? app.bottom : app.bottom60; }

    /** What the panel shows right now: the user's curve, or the factory one during Peek. */
    int[] shownCurve(Panel p) { return p == peeked ? p.stock : p.curve(); }

    private String topCommand() { return NativeLib.applyCommand(app.top.curve(), true, false); }

    /** The current mode and its curve. This blanks the Bottom for a moment. */
    private String bottomInitCommand() {
        return mode120 ? NativeLib.applyCommand(app.bottom.curve(), false, true)
            : NativeLib.init60HzCommand(app.bottom60.curve());
    }

    private String profileCommands() { return bottomInitCommand() + "; " + topCommand(); }

    /**
     * What the Bottom gets while its display runs at 60 Hz: the 60 Hz curve. The 120 Hz curve is
     * darkened to offset RAM bypass and would show at about half brightness there. The RAM mode stays
     * the one the user picked.
     */
    private String curve60Command() {
        int[] curve = app.bottom60.curve();
        return mode120 ? NativeLib.applyCommand(curve, false, true) : NativeLib.init60HzCommand(curve);
    }

    /** Puts a panel back on the user's curve without blanking the screen. */
    String restoreCommand(boolean top) {
        return NativeLib.applyCommand((top ? app.top : bottomPanel()).curve(), top, false);
    }

    // ------------------------------------------------------------------ apply

    void setMode120(boolean on) {
        endPeek();
        mode120 = on;
        app.prefs.setMode120(on);
        app.modeChanged();
    }

    /** Sends the current panel and mode. For the Bottom this includes the mode switch. */
    void applyCurrent() { apply(app.panel().top, true); }

    /** Call after an edit: sends the current panel's curve if live apply is on. */
    void liveApply() {
        if (app.prefs.liveApply()) sendShown(app.panel().top);
    }

    /** Sends what a panel should show now. While one of these is under way, only the newest waits. */
    private void sendShown(boolean top) {
        if (liveBusy) {
            if (top) pendingLiveTop = true; else pendingLiveBottom = true;
            return;
        }
        int[] curve = shownCurve(top ? app.top : bottomPanel());
        run(NativeLib.applyCommand(curve, top, false), null, true);
    }

    /** An explicit apply. withMode also switches the Bottom to the current mode. */
    void apply(boolean top, boolean withMode) { apply(top, withMode, "Applied the " + (top ? "Top" : "Bottom") + " curve"); }

    /** curveMsg is shown once a curve sent without a mode switch has arrived. */
    void apply(boolean top, boolean withMode, String curveMsg) {
        endPeek();
        handOver();
        if (top) {
            run(topCommand(), curveMsg, false);
        } else if (!withMode) {
            run(restoreCommand(false), curveMsg, false);
        } else {
            run(bottomInitCommand(), mode120 ? "Bottom: 120 Hz with your curve" : "Bottom: 60 Hz with your 60 Hz curve", false);
        }
    }

    // ------------------------------------------------------------------ peek

    boolean peeking() { return peeked != null; }

    /** Shows the factory curve on the current panel until it is tapped again or something is edited. */
    void togglePeek() {
        if (peeked != null) {
            endPeek();
            app.status("Your curve is back.");
            return;
        }
        if (!canWriteNow("Peek")) return;
        peeked = app.panel();
        sendShown(peeked.top);
        app.peekChanged();
    }

    /** Puts the user's curve back. Everything that edits, applies or leaves calls this first. */
    void endPeek() {
        if (peeked == null) return;
        boolean top = peeked.top;
        peeked = null;
        sendShown(top);
        app.peekChanged();
    }

    // ------------------------------------------------------------------ sending

    /** Single entry point for every panel write. */
    private void run(String command, String okMsg, boolean live) {
        if (!ScriptBridge.scriptMode) {
            send(command, okMsg, live);
        } else if (ScriptBridge.toBridgeLines(command) != null && ScriptBridge.isAlive(app)) {
            send(command, okMsg + " (via bridge)", live);
        } else if (live) {
            app.status("Preview only: the bridge is not running. Tap Bridge, or run " + ScriptBridge.SCRIPT + " for live apply.");
        } else {
            askForBridge("Kept, but not on the screen yet");
        }
    }

    /**
     * Queues a panel command. Every explicit action runs, in order. Only live drags are merged: while
     * one is in flight, sendShown keeps just the newest curve of each panel.
     */
    private void send(String command, String okMsg, boolean live) {
        if (live) liveBusy = true;
        if (!live) app.status("Running...");
        RootShell.execAsync(command, err -> app.runOnUiThread(() -> {
            if (err != null) app.status("Error: " + err);
            else if (!live) app.status(okMsg);
            else if (liveFailed) app.status("Live apply works again.");
            if (!live) return;
            liveBusy = false;
            liveFailed = err != null;
            boolean top = pendingLiveTop, bottom = pendingLiveBottom;
            pendingLiveTop = pendingLiveBottom = false;
            // The first one sent makes the second wait its turn.
            if (top) sendShown(true);
            if (bottom) sendShown(false);
        }));
    }

    /** False, with a message, when a tool that writes to the panel continuously can't work. */
    boolean canWriteNow(String tool) {
        if (!ScriptBridge.scriptMode || ScriptBridge.isAlive(app)) return true;
        app.status(tool + " needs live access: run " + ScriptBridge.SCRIPT + " from " + ScriptBridge.RUN_HINT + " first.");
        return false;
    }

    // ------------------------------------------------------------------ wake, bridge and service

    /**
     * Hands the current curves to everything that re-applies them later: the service (wake, boot) and
     * the bridge. Live drags don't, so it is also called on leaving the app.
     */
    void handOver() {
        saveWakeCommands();
        updateBridge();
    }

    /** Hands RescreenService what to send when the screens wake. */
    void saveWakeCommands() {
        String bottom = bottomInitCommand(), top = topCommand();
        RescreenService.setWakeState(app.prefs.reapplyOnWake(), bottom, top);
        app.prefs.setWakeCommands(bottom, top, curve60Command());
    }

    /** Gives the bridge the current profile. In root mode this also starts one if none is running. */
    void updateBridge() {
        syncBridge(app, profileCommands(), curve60Command(), app.prefs.reapplyOnWake(), !ScriptBridge.scriptMode && app.prefs.keepAlive());
    }

    /**
     * Saves the curves for the bridge, and gives them to a running one, so it re-applies them by itself
     * on wake and when the refresh rate changes. If none runs, startWithSu starts it. Works in the background.
     */
    static void syncBridge(Context context, String profile, String curve60, boolean watch, boolean startWithSu) {
        final Context ctx = context.getApplicationContext();
        BRIDGE_QUEUE.execute(() -> {
            String lines = ScriptBridge.toBridgeLines(profile), lines60 = ScriptBridge.toBridgeLines(curve60);
            if (lines == null || lines60 == null) return;
            String saved = "PROFILE\n" + lines + lines60.replaceAll("(?m)^B ", "60 ") + "WATCH " + (watch ? 1 : 0) + "\n";
            ScriptBridge.save(ctx, saved);
            boolean running = ScriptBridge.isAlive(ctx) || ScriptBridge.awaitHeartbeat(ctx, 1500);
            if (running && !(startWithSu && ScriptBridge.isOld(ctx))) { // root mode replaces an old one below
                // The first bridges don't know the 60 Hz lines and would refuse the profile with them.
                ScriptBridge.send(ctx, ScriptBridge.isOld(ctx) ? saved.replaceAll("(?m)^60 .*\n", "") : saved, 4000);
                return;
            }
            if (!startWithSu) return;
            try {
                String path = ScriptFiles.writeBody(ctx, "ThorRescreen_Bridge_Root.sh",
                    new RootScripts(ctx).startThroughSu());
                RootShell.exec("sh '" + path + "' </dev/null >/dev/null 2>&1; true");
            } catch (Exception ignored) {}
        });
    }

    /** Whether games are kept from lowering the refresh rate. Read from Android, which stores it. */
    boolean keeps120() {
        return Build.VERSION.SDK_INT >= 31 && app.getSystemService(DisplayManager.class)
            .getMatchContentFrameRateUserPreference() == DisplayManager.MATCH_CONTENT_FRAMERATE_NEVER;
    }

    void setKeep120(boolean on) {
        if (ScriptBridge.scriptMode && !ScriptBridge.wasStarted(app)) {
            app.settings.refreshKeep120();
            askForBridge("Keep 120 Hz in games");
            return;
        }
        app.status("Running...");
        RootShell.post(() -> {
            String err = ScriptBridge.scriptMode ? ScriptBridge.keep120(app, on) : RootShell.exec(RootScripts.keep120(on));
            app.runOnUiThread(() -> {
                app.settings.refreshKeep120(); // shows what Android has now, whatever happened
                app.status(err != null ? "Error: " + err
                    : keeps120() != on ? "Error: Android did not take the setting"
                    : on ? "Games can no longer lower the screens to 60 Hz." : "Games can lower the screens to 60 Hz again.");
            });
        });
    }

    /** Starts or stops the background service, and in root mode the bridge with it. */
    void setKeepAlive(boolean on) {
        Intent service = new Intent(app, RescreenService.class);
        if (on) {
            if (Build.VERSION.SDK_INT >= 33 &&
                app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                app.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 100);
            }
            app.startForegroundService(service);
            updateBridge();
            return;
        }
        app.stopService(service);
        if (ScriptBridge.scriptMode) return; // the user started that bridge; Stop Bridge ends it
        stopRootBridge(app);
    }

    /** Root mode: stops the bridge the app started itself. */
    static void stopRootBridge(Context context) {
        final Context ctx = context.getApplicationContext();
        BRIDGE_QUEUE.execute(() -> {
            if (ScriptBridge.isAlive(ctx)) ScriptBridge.send(ctx, "STOP\n", 4000);
        });
    }

    void stopBridge() {
        if (!ScriptBridge.isAlive(app)) {
            app.status("The bridge is not running, or not responding. Running " + ScriptBridge.SCRIPT + " replaces it; a restart ends it.");
            return;
        }
        new Thread(() -> {
            String err = ScriptBridge.send(app, "STOP\n", 4000);
            app.runOnUiThread(() -> {
                app.status(err == null ? "Bridge stopped" : "Error: " + err);
                app.settings.refreshBridgeStatus();
            });
        }).start();
    }

    // ------------------------------------------------------------------ the bridge script

    /**
     * Keeps the bridge script in the Download folder. Its text depends on the app version only: the curves
     * are in ScriptBridge.save's file.
     */
    void writeBridgeScript() {
        if (!ScriptBridge.scriptMode) return;
        final Context ctx = app.getApplicationContext();
        final String script = scripts.start();
        BRIDGE_QUEUE.execute(() -> {
            try { ScriptFiles.writeLauncher(ctx, ScriptBridge.SCRIPT, script); } catch (Exception ignored) {}
        });
    }

    /** The Bridge button. */
    void showBridgeHelp() {
        File f;
        try {
            f = ScriptFiles.writeLauncher(app, ScriptBridge.SCRIPT, scripts.start());
        } catch (Exception e) {
            app.status("Could not write " + ScriptBridge.SCRIPT + ": " + e.getMessage());
            return;
        }
        boolean running = ScriptBridge.isAlive(app);
        app.status(!running ? "The bridge is not running."
            : ScriptBridge.isOld(app) ? "The bridge is from an older version: run the script once more." : "The bridge is running.");
        new AlertDialog.Builder(app)
            .setTitle(running ? "Bridge: running" : "Bridge: not running")
            .setMessage("The bridge puts your curves on both screens, keeps them there after sleep, and lets this app "
                + "change them live without root. Run its script once after every restart of the Thor:\n\n"
                + f.getAbsolutePath() + "\n\nfrom " + ScriptBridge.RUN_HINT + "."
                + "\n\nA few seconds after it finishes, it should bring you back here and close Thor settings. "
                + "If Thor settings is still open, swipe it away from recent apps before the Thor sleeps: "
                + "left open, it can flood Android's usage history until the system keeps restarting.")
            .setPositiveButton("OK", null)
            .setNeutralButton("Open Settings", (d, w) -> openSystemSettings())
            .show();
    }

    /** Something needs the bridge and it isn't running. Explains it in full once per launch. */
    void askForBridge(String what) {
        if (!bridgeHintShown) showBridgeHelp();
        bridgeHintShown = true;
        app.status(what + ": the bridge is not running. Run " + ScriptBridge.SCRIPT + " from " + ScriptBridge.RUN_HINT + ".");
    }

    private void openSystemSettings() {
        try {
            app.startActivity(new Intent(Settings.ACTION_SETTINGS));
        } catch (Exception e) {
            app.status("Could not open Settings: " + e.getMessage());
        }
    }
}
