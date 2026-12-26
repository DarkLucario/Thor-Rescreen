package com.thor.fix120hz;

import android.app.Activity;
import android.app.Dialog;
import android.app.Presentation;
import android.os.Bundle;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Gray calibration by eye. For a few gray levels it shows a 3x3 grid of grays, each tinted a little
 * differently (left to right: more magenta to more green; top to bottom: warmer to cooler). You tap
 * the one that looks most neutral. The panel's curve is then corrected around that gray so the
 * picked tint is cancelled, and the grid is shown again. Picking the middle patch means "this level
 * is neutral": the steps get finer, then it moves on to the next level.
 *
 * It works on the panel's own values (dark to bright, R, G, B back to back). On the Top a lower value is brighter.
 */
final class GrayCal {
    interface Host {
        /** The panel's curve in register order (dark to bright). */
        int[] curve();
        /** The gray each curve point controls. */
        int[] grays();
        int maxValue();
        /** Sends a curve to the panel and waits; null on success, else the error. */
        String send(int[] curve);
        /** Called once at the end with the curve to keep (the original one if cancelled). */
        void finish(int[] curve);
        void status(String msg);
    }

    private static final int[] LEVELS = {24, 64, 128, 200};
    private static final String[] LEVEL_NAMES = {"Near black", "Dark gray", "Mid gray", "Light gray"};
    /** Patch tint per round, as a fraction of the gray: coarse, then finer. */
    private static final double[] STEPS = {0.08, 0.035, 0.015};
    private static final int MAX_PICKS_PER_LEVEL = 10;
    /** Each pick corrects this share of the picked tint, so it closes in without overshooting. */
    private static final double DAMPING = 0.7;

    private final Activity act;
    private final Host host;
    private final boolean top;
    private final int[] original;
    private int[] cur;
    private final int taps;

    private int level = 0, step = 0, picks = 0;
    private boolean finished = false;
    private boolean showingBefore = false;
    private volatile boolean busy = false;
    private boolean closed = false;

    private Dialog dialog;
    private Presentation presentation;
    private TextView title, hint;
    private Button compareBtn;
    private final List<View> patches = new ArrayList<>();

    GrayCal(Activity act, Host host, boolean top) {
        this.act = act;
        this.host = host;
        this.top = top;
        this.original = host.curve();
        this.cur = original.clone();
        this.taps = original.length / 3;
    }

    void start() {
        dialog = new Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);
        root.setPadding(20, 14, 20, 14);

        title = new TextView(act);
        title.setTextSize(18f);
        title.setTextColor(0xFFE8E8F4);
        root.addView(title);
        hint = new TextView(act);
        hint.setTextSize(13f);
        hint.setTextColor(0xFF9A9AB8);
        hint.setPadding(0, 4, 0, 10);
        root.addView(hint);

        if (top) {
            root.addView(makeGrid(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            TextView where = new TextView(act);
            where.setText("The patches are on the bottom screen. Tap the one that looks most neutral there.");
            where.setTextSize(16f);
            where.setTextColor(0xFFCCCCDD);
            where.setGravity(Gravity.CENTER);
            root.addView(where, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(row, "Previous level", this::prevLevel);
        addBtn(row, "Skip level", this::nextLevel);
        compareBtn = addBtn(row, "Show before", this::toggleCompare);
        addBtn(row, "Cancel", () -> close(false));
        addBtn(row, "Done", () -> close(true));
        root.addView(row);

        dialog.setContentView(root);
        dialog.setCancelable(false);
        Window w = dialog.getWindow();
        if (w != null) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dialog.show();
        if (!top) showBottomGrid();
        refresh();
        // Start from the user's curve on the panel, in case live apply was off.
        send(cur);
    }

    private Button addBtn(LinearLayout row, String text, Runnable r) {
        Button b = new Button(act);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> r.run());
        row.addView(b);
        return b;
    }

    private GridLayout makeGrid() {
        GridLayout g = new GridLayout(act);
        g.setColumnCount(3);
        g.setBackgroundColor(0xFF000000);
        for (int i = 0; i < 9; i++) {
            final int idx = i;
            View v = new View(act);
            v.setOnClickListener(x -> pick(idx));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(i / 3, 1f), GridLayout.spec(i % 3, 1f));
            lp.width = 0;
            lp.height = 0;
            lp.setMargins(5, 5, 5, 5);
            g.addView(v, lp);
            patches.add(v);
        }
        return g;
    }

    private void showBottomGrid() {
        Display d = Displays.bottom(act);
        if (d == null) { hint.setText("Bottom screen not found."); return; }
        presentation = new Presentation(act, d) {
            @Override
            protected void onCreate(Bundle savedInstanceState) {
                super.onCreate(savedInstanceState);
                setContentView(makeGrid());
                Window w = getWindow();
                if (w != null) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        };
        try {
            presentation.show();
        } catch (Exception e) {
            presentation = null;
            hint.setText("Could not show patches on the bottom screen: " + e.getMessage());
        }
    }

    /** Tint of patch idx in pixel steps: column = green axis, row = warm/cool axis. */
    private int[] tint(int idx, int px) {
        int col = idx % 3 - 1, row = idx / 3 - 1;
        int dg = col * px;
        int dr = -row * px, db = row * px;
        return new int[]{dr, dg, db};
    }

    private int stepPx() {
        return Math.max(1, (int) Math.round(LEVELS[level] * STEPS[step]));
    }

    private void refresh() {
        if (finished) {
            title.setText("All levels done");
            hint.setText("Use Show before / Show after to compare, then Done to keep it or Cancel to go back.");
            for (View v : patches) v.setBackgroundColor(0xFF000000 | gray(128) * 0x010101);
            return;
        }
        int g = LEVELS[level];
        title.setText("Level " + (level + 1) + " of " + LEVELS.length + ": " + LEVEL_NAMES[level]
            + " (gray " + g + ")   round " + (step + 1) + " of " + STEPS.length);
        hint.setText("Tap the patch that looks most neutral gray, with no tint. "
            + "If the middle one looks best, tap it and the differences get smaller.");
        int px = stepPx();
        for (int i = 0; i < patches.size(); i++) {
            int[] t = tint(i % 9, px);
            int r = gray(g + t[0]), gg = gray(g + t[1]), b = gray(g + t[2]);
            patches.get(i).setBackgroundColor(0xFF000000 | (r << 16) | (gg << 8) | b);
        }
    }

    private static int gray(int v) { return Math.max(0, Math.min(255, v)); }

    private void pick(int idx) {
        if (busy || finished) return;
        if (showingBefore) toggleCompare();
        idx %= 9;
        if (idx == 4) {
            // Neutral here at this step size: go finer, then on to the next level.
            picks = 0;
            if (step < STEPS.length - 1) step++;
            else nextLevel();
            refresh();
            return;
        }
        int g = LEVELS[level];
        int[] t = tint(idx, stepPx());
        cur = corrected(cur, g, t);
        picks++;
        if (picks >= MAX_PICKS_PER_LEVEL) {
            hint.setText("That level kept moving, so it is moving on. You can come back with Previous level.");
            picks = 0;
            nextLevel();
        }
        refresh();
        send(cur);
    }

    /**
     * A patch with pixel tint t looked neutral at gray g, so the panel's channel c needs the
     * brightness it gives at g + t[c]. Each channel's curve is scaled by that ratio around g,
     * fading out with distance in gray, then kept rising from black.
     */
    private int[] corrected(int[] in, int g, int[] t) {
        int[] grays = host.grays();
        int max = host.maxValue();
        int[] out = in.clone();
        double sigma = Math.max(12.0, g * 0.4);
        for (int c = 0; c < 3; c++) {
            if (t[c] == 0) continue;
            double ratio = Math.pow((g + t[c]) / (double) g, 2.2);
            double logR = Math.log(ratio) * DAMPING;
            int o = c * taps;
            for (int i = 1; i < taps && i < grays.length; i++) {
                double u = (grays[i] - g) / sigma;
                double w = Math.exp(-u * u / 2);
                if (w < 0.01) continue;
                out[o + i] = (int) Math.round(Math.max(0, Math.min(max, in[o + i] * Math.exp(top ? -logR * w : logR * w))));
            }
            for (int i = 1; i < taps; i++) out[o + i] = Math.max(out[o + i], out[o + i - 1]);
        }
        return out;
    }

    private void nextLevel() {
        if (finished) return;
        step = 0;
        picks = 0;
        if (level < LEVELS.length - 1) level++;
        else finished = true;
        refresh();
    }

    private void prevLevel() {
        finished = false;
        step = 0;
        picks = 0;
        if (level > 0) level--;
        refresh();
    }

    private void toggleCompare() {
        showingBefore = !showingBefore;
        compareBtn.setText(showingBefore ? "Show after" : "Show before");
        send(showingBefore ? original : cur);
        host.status(showingBefore ? "Showing your curve from before calibration." : "Showing the calibrated curve.");
    }

    private void send(final int[] curve) {
        busy = true;
        final int[] copy = curve.clone();
        RootShell.post(() -> { // in order, so an earlier curve can't arrive after a later one
            String err = host.send(copy);
            act.runOnUiThread(() -> {
                busy = false;
                if (err != null) hint.setText("Panel write failed: " + err);
            });
        });
    }

    /** Ends calibration because the app is leaving the screen, keeping the picks so far. */
    void abort() { close(true); }

    private void close(boolean keep) {
        if (closed) return;
        closed = true;
        final int[] result = keep ? cur : original;
        if (presentation != null) { try { presentation.dismiss(); } catch (Exception ignored) { } }
        if (dialog != null) dialog.dismiss();
        host.finish(result);
        RootShell.post(() -> host.send(result));
        host.status(keep
            ? "Gray calibration kept. Undo brings back the curve from before it."
            : "Gray calibration cancelled; your curve is back.");
    }
}
