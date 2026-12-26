package com.thor.fix120hz.control;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.provider.Settings;
import com.thor.fix120hz.MainActivity;
import com.thor.fix120hz.RescreenService;
import com.thor.fix120hz.access.RootScripts;
import com.thor.fix120hz.access.RootShell;
import com.thor.fix120hz.access.ScriptBridge;
import com.thor.fix120hz.access.ScriptFiles;
import com.thor.fix120hz.curve.NativeLib;
import com.thor.fix120hz.curve.Panel;
import java.io.File;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Gets curves onto the panels and keeps them there. Two ways in:
 * su (root mode) or the bridge (non-root). Without either, nothing is sent and the user is told how to start it.
 */
public final class PanelControl {
    /** Bridge start, stop and profile updates run in the order they were asked for. */
    private static final ExecutorService BRIDGE_QUEUE = Executors.newSingleThreadExecutor();

    /**
     * Bottom panel mode. true: 120 Hz, RAM bypass (B9 00). false: 60 Hz, the panel's own mode (B9 11).
     * Each has its own curve.
     */
    public boolean mode120;

    final RootScripts scripts;
    private final MainActivity app;
    private boolean bridgeHintShown = false;
    /** UI thread only. One live update is in flight at a time; newer ones wait here, one per curve. */
    private boolean liveBusy = false, liveFailed = false;
    private final Set<Panel> pendingLive = new LinkedHashSet<>();
    /** The curve Peek is hiding: its panel shows the factory curve for now. Null when Peek is off. */
    private Panel peeked;

    public PanelControl(MainActivity app) {
        this.app = app;
        scripts = new RootScripts(app);
        mode120 = app.prefs.mode120();
    }

    // ------------------------------------------------------------------ what each panel should hold

    /** The Bottom curve of the current mode. */
    public Panel bottomPanel() { return mode120 ? app.bottom : app.bottom60; }

    /** What the panel shows right now: the user's curve, or the factory one during Peek. */
    public int[] shownCurve(Panel p) { return p == peeked ? p.stock : p.curve(); }

    /** Puts a curve on its screen without blanking it. A factory software curve switches the software off. */
    public String curveCommand(Panel p, int[] curve) {
        if (!p.software) return NativeLib.applyCommand(curve, p.top, false);
        StringBuilder b = new StringBuilder("LD_LIBRARY_PATH=/apex/com.android.vndk.v33/lib64:/vendor/lib64 '")
            .append(app.getApplicationInfo().nativeLibraryDir).append("/libthor_color.so' ").append(p.top ? 'T' : 'B');
        boolean factory = p == peeked || p.isStock();
        if (factory && Arrays.equals(curve, p.stock)) return b.append(" off").toString();
        for (int v : p.softwareValues(curve)) b.append(' ').append(v);
        return b.toString();
    }

    /** To go after a panel's command: the software curve of that screen, if it has one or it is being edited. */
    private String withSoftware(boolean top) {
        Panel p = app.software(top);
        // An older bridge would refuse all of it, so there the panel's own curve goes alone.
        if (ScriptBridge.scriptMode && !ScriptBridge.knowsSoftware(app)) return "";
        return p.isStock() && app.panel() != p ? "" : "; " + curveCommand(p, p.curve());
    }

    private String topCommand() { return NativeLib.applyCommand(app.top.curve(), true, false); }

    /** The current mode and its curve. This blanks the Bottom for a moment. */
    private String bottomInitCommand() {
        return mode120 ? NativeLib.applyCommand(app.bottom.curve(), false, true)
            : NativeLib.init60HzCommand(app.bottom60.curve());
    }

    private String profileCommands() { return bottomInitCommand() + "; " + topCommand() + "; "
        + curveCommand(app.softBottom, app.softBottom.curve()) + "; " + curveCommand(app.softTop, app.softTop.curve()); }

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
    public String restoreCommand(boolean top) {
        return NativeLib.applyCommand((top ? app.top : bottomPanel()).curve(), top, false);
    }

    // ------------------------------------------------------------------ apply

    public void setMode120(boolean on) {
        endPeek();
        mode120 = on;
        app.prefs.setMode120(on);
        app.modeChanged();
    }

    /** Sends everything the shown screen should have. For the Bottom this includes the mode switch. */
    public void applyCurrent() { apply(app.panel().top ? app.top : bottomPanel(), true, app.softTop.isStock() ? "Applied the Top curve" : "Applied both Top curves"); }

    /** Call after an edit: sends the current panel's curve if live apply is on. */
    public void liveApply() {
        if (app.prefs.liveApply()) sendShown(app.panel());
    }

    /** Sends what a panel should show now. While one of these is under way, only the newest waits. */
    private void sendShown(Panel p) {
        if (liveBusy) pendingLive.add(p);
        else run(curveCommand(p, shownCurve(p)), null, true);
    }

    /**
     * An explicit apply of one curve. withMode sends its whole screen: the software curve too, and the Bottom's
     * mode. curveMsg is shown once a curve sent without a mode switch has arrived.
     */
    public void apply(Panel p, boolean withMode, String curveMsg) {
        endPeek();
        handOver();
        if (!withMode) {
            run(curveCommand(p, p.curve()), curveMsg, false);
        } else if (p.top) {
            run(topCommand() + withSoftware(true), curveMsg, false);
        } else {
            run(bottomInitCommand() + withSoftware(false), mode120 ? "Bottom: 120 Hz with your curve" : "Bottom: 60 Hz with your 60 Hz curve", false);
        }
    }

    // ------------------------------------------------------------------ peek

    public boolean peeking() { return peeked != null; }

    /** Shows the factory curve on the current panel until it is tapped again or something is edited. */
    public void togglePeek() {
        if (peeked != null) {
            endPeek();
            app.status("Your curve is back.");
            return;
        }
        if (!canWriteNow("Peek")) return;
        peeked = app.panel();
        sendShown(peeked);
        app.peekChanged();
    }

    /** Puts the user's curve back. Everything that edits, applies or leaves calls this first. */
    public void endPeek() {
        if (peeked == null) return;
        Panel p = peeked;
        peeked = null;
        sendShown(p);
        app.peekChanged();
    }

    // ------------------------------------------------------------------ sending

    /** Single entry point for every panel write. */
    private void run(String command, String okMsg, boolean live) {
        if (!ScriptBridge.scriptMode) {
            send(command, okMsg, live);
        } else if (command.contains("libthor_color") && ScriptBridge.isAlive(app) && !ScriptBridge.knowsSoftware(app)) {
            app.status(ScriptBridge.OLD);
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
     * one is in flight, sendShown keeps just the newest of each curve.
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
            Panel[] waiting = pendingLive.toArray(new Panel[0]);
            pendingLive.clear();
            for (Panel p : waiting) sendShown(p); // the first one sent makes the others wait their turn
        }));
    }

    /** False, with a message, when a tool that writes to the panel continuously can't work. */
    public boolean canWriteNow(String tool) {
        if (!ScriptBridge.scriptMode || ScriptBridge.isAlive(app)) return true;
        app.status(tool + " needs live access: run " + ScriptBridge.SCRIPT + " from " + ScriptBridge.RUN_HINT + " first.");
        return false;
    }

    // ------------------------------------------------------------------ wake, bridge and service

    /**
     * Hands the current curves to everything that re-applies them later: the service (wake, boot) and
     * the bridge. Live drags don't, so it is also called on leaving the app.
     */
    public void handOver() {
        saveWakeCommands();
        updateBridge();
    }

    /** Hands RescreenService what to send when the screens wake. */
    public void saveWakeCommands() {
        String bottom = bottomInitCommand() + withSoftware(false), top = topCommand() + withSoftware(true);
        RescreenService.setWakeState(app.prefs.reapplyOnWake(), bottom, top);
        app.prefs.setWakeCommands(bottom, top, curve60Command());
    }

    /** Gives the bridge the current profile. In root mode this also starts one if none is running. */
    public void updateBridge() {
        syncBridge(app, profileCommands(), curve60Command(), app.prefs.reapplyOnWake(), !ScriptBridge.scriptMode && app.prefs.keepAlive());
    }

    /**
     * Saves the curves for the bridge, and gives them to a running one, so it re-applies them by itself
     * on wake and when the refresh rate changes. If none runs, startWithSu starts it. Works in the background.
     */
    public static void syncBridge(Context context, String profile, String curve60, boolean watch, boolean startWithSu) {
        final Context ctx = context.getApplicationContext();
        BRIDGE_QUEUE.execute(() -> {
            String lines = ScriptBridge.toBridgeLines(profile), lines60 = ScriptBridge.toBridgeLines(curve60);
            if (lines == null || lines60 == null) return;
            String saved = "PROFILE\n" + lines + lines60.replaceAll("(?m)^B ", "60 ") + "WATCH " + (watch ? 1 : 0) + "\n";
            ScriptBridge.save(ctx, saved);
            boolean running = ScriptBridge.isAlive(ctx) || ScriptBridge.awaitHeartbeat(ctx, 1500);
            if (running && !(startWithSu && ScriptBridge.isOld(ctx))) { // root mode replaces an old one below
                ScriptBridge.send(ctx, ScriptBridge.forRunning(ctx, saved), 4000);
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
    public boolean keeps120() {
        return Build.VERSION.SDK_INT >= 31 && app.getSystemService(DisplayManager.class)
            .getMatchContentFrameRateUserPreference() == DisplayManager.MATCH_CONTENT_FRAMERATE_NEVER;
    }

    public void setKeep120(boolean on) {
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

    /** Starts AYN's own OLED pixel refresh. It draws over both screens for 9 seconds and ends by itself. */
    public void pixelRefresh() {
        if (!canWriteNow("Pixel refresh")) return;
        app.status("Starting the pixel refresh...");
        RootShell.post(() -> {
            String err = ScriptBridge.scriptMode ? ScriptBridge.pixelRefresh(app) : RootShell.exec(RootScripts.pixelRefresh());
            app.runOnUiThread(() -> app.status(err != null ? "Error: " + err : "Pixel refresh: 9 seconds on both screens. Tap to end it."));
        });
    }

    /** Starts or stops the background service, and in root mode the bridge with it. */
    public void setKeepAlive(boolean on) {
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
    public static void stopRootBridge(Context context) {
        final Context ctx = context.getApplicationContext();
        BRIDGE_QUEUE.execute(() -> {
            if (ScriptBridge.isAlive(ctx)) ScriptBridge.send(ctx, "STOP\n", 4000);
        });
    }

    public void stopBridge() {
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
    public void writeBridgeScript() {
        if (!ScriptBridge.scriptMode) return;
        final Context ctx = app.getApplicationContext();
        final String script = scripts.start();
        BRIDGE_QUEUE.execute(() -> {
            try { ScriptFiles.writeLauncher(ctx, ScriptBridge.SCRIPT, script); } catch (Exception ignored) {}
        });
    }

    /** The Bridge button. */
    public void showBridgeHelp() {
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
