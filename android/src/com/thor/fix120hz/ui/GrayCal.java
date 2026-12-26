package com.thor.fix120hz.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.thor.fix120hz.access.RootShell;
import com.thor.fix120hz.curve.Calibration;
import com.thor.fix120hz.curve.Panel;
import java.util.ArrayList;
import java.util.List;

/** The gray calibration screen: 9 patches to tap on the screen being calibrated. The steps are in Calibration. */
final class GrayCal {
    interface Host {
        /** Sends a curve to the panel and waits; null on success, else the error. */
        String send(int[] curve);
        /** Called once at the end with the curve to keep (the original one if cancelled). */
        void finish(int[] curve);
        void status(String msg);
    }

    private final Activity act;
    private final Host host;
    private final boolean top;
    private final int[] original;
    private final Calibration steps;
    private boolean showingBefore = false;
    private volatile boolean busy = false;
    private boolean closed = false;

    private final PatchScreen screen;
    private Button compareBtn;
    private final List<View> patches = new ArrayList<>();

    GrayCal(Activity act, Panel panel, Host host) {
        this.act = act;
        this.host = host;
        top = panel.top;
        screen = new PatchScreen(act);
        original = panel.curve();
        steps = new Calibration(panel);
    }

    void start() {
        View middle;
        if (top) {
            middle = makeGrid(act);
        } else {
            TextView where = new TextView(act);
            where.setText("The patches are on the bottom screen. Tap the one that looks most neutral there.");
            where.setTextSize(16f);
            where.setTextColor(0xFFCCCCDD);
            where.setGravity(Gravity.CENTER);
            middle = where;
        }
        screen.page.addView(middle, Widgets.fillHeight());

        LinearLayout row = Widgets.row(act);
        PatchScreen.addButton(row, "Previous level", () -> { steps.previous(); refresh(); });
        PatchScreen.addButton(row, "Skip level", () -> { steps.next(); refresh(); });
        compareBtn = PatchScreen.addButton(row, "Show before", this::toggleCompare);
        PatchScreen.addButton(row, "Cancel", () -> close(false));
        PatchScreen.addButton(row, "Done", () -> close(true));
        screen.page.addView(row);

        refresh();
        screen.show();
        if (!top) screen.showOnBottom(this::makeGrid);
        // Start from the user's curve on the panel, in case live apply was off.
        send(steps.curve());
    }

    private View makeGrid(Context ctx) {
        GridLayout grid = new GridLayout(ctx);
        grid.setColumnCount(3);
        grid.setBackgroundColor(0xFF000000);
        for (int i = 0; i < Calibration.PATCHES; i++) {
            final int index = i;
            View v = new View(ctx);
            v.setOnClickListener(x -> pick(index));
            grid.addView(v, PatchScreen.cell(i, 3, 5));
            patches.add(v);
        }
        paint();
        return grid;
    }

    private void refresh() {
        screen.title.setText(steps.title());
        screen.hint.setText(steps.finished()
            ? "Use Show before / Show after to compare, then Done to keep it or Cancel to go back."
            : "Tap the patch that looks most neutral gray, with no tint. "
                + "If the middle one looks best, tap it and the differences get smaller.");
        paint();
    }

    private void paint() {
        for (int i = 0; i < patches.size(); i++) {
            int[] rgb = steps.patch(i);
            patches.get(i).setBackgroundColor(Color.rgb(rgb[0], rgb[1], rgb[2]));
        }
    }

    private void pick(int index) {
        if (busy || steps.finished()) return;
        if (showingBefore) toggleCompare();
        int[] before = steps.curve();
        boolean settled = steps.pick(index);
        refresh();
        if (!settled) screen.hint.setText("That level kept moving, so it is moving on. You can come back with Previous level.");
        if (steps.curve() != before) send(steps.curve());
    }

    private void toggleCompare() {
        showingBefore = !showingBefore;
        compareBtn.setText(showingBefore ? "Show after" : "Show before");
        send(showingBefore ? original : steps.curve());
        host.status(showingBefore ? "Showing your curve from before calibration." : "Showing the calibrated curve.");
    }

    private void send(final int[] curve) {
        busy = true;
        final int[] copy = curve.clone();
        RootShell.post(() -> { // in order, so an earlier curve can't arrive after a later one
            String err = host.send(copy);
            act.runOnUiThread(() -> {
                busy = false;
                if (err != null) screen.hint.setText("Panel write failed: " + err);
            });
        });
    }

    /** Ends calibration because the app is leaving the screen, keeping the picks so far. */
    void abort() { close(true); }

    private void close(boolean keep) {
        if (closed) return;
        closed = true;
        final int[] result = keep ? steps.curve() : original;
        screen.close();
        host.finish(result);
        RootShell.post(() -> host.send(result));
        host.status(keep
            ? "Gray calibration kept. Undo brings back the curve from before it."
            : "Gray calibration cancelled; your curve is back.");
    }
}
