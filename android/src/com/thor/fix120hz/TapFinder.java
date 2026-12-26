package com.thor.fix120hz;

import android.app.Activity;
import android.app.Dialog;
import android.app.Presentation;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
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
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Tap finder: maps each gamma curve point to the grays it controls.
 *
 * A grid of numbered gray patches is shown on the panel under test. One curve point at a time is
 * tinted red (red pushed up, green and blue pulled down at that point only, the rest stock), the
 * tint is flashed twice, and the user marks the patches that changed. Red, green and blue share
 * the same points, so one color is enough. The result is written to tapmap_<panel>.txt in the
 * app's files folder and is what the slider remap is built from.
 */
final class TapFinder {

    interface Host {
        /** Exact-curve command for the panel: 102 taps (R,G,B x34) or 60 registers (R,G,B x20). */
        String exactCmd(int[] taps, boolean top);
        /** Puts the panel back on the user's own profile. */
        String restoreCmd(boolean top);
        /** Sends a command to the panels and waits; null on success, else the error. */
        String send(String cmd);
        void status(String msg);
    }

    /** Patch grays: denser near black, where the curve points crowd and steps are easiest to miss. */
    static final int[] LEVELS = {
        0, 1, 2, 3, 4, 6, 8, 10, 12, 16, 20, 24, 28, 32, 40, 48,
        56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 208, 224, 232, 240, 248, 255
    };

    private final Activity act;
    private final Host host;
    private final boolean top;
    /** Stock curve: Bottom 102 taps; Top 60 registers in register order (lower = brighter). */
    private final int[] stock;
    private final int points;
    private final int[] testOrder;

    private Dialog dialog;
    private Presentation presentation;
    private final List<Button> patchBtns = new ArrayList<>();
    private final List<View> bottomPatches = new ArrayList<>();
    private TextView title;
    private TextView hint;
    private Button strongBtn;
    private boolean strong = false;
    private int step = 0;
    private final List<TreeSet<Integer>> marks = new ArrayList<>();
    private final TreeSet<Integer> current = new TreeSet<>();
    /** The point under test; the flash loop reads it each cycle. */
    private volatile int livePoint;
    private volatile boolean liveStrong = false;
    private volatile boolean paused = false;
    private volatile boolean closed = false;
    private Thread loop;
    private Button pauseBtn;

    /** @param stockCurves the factory curves in register order (NativeLib.stockCurves) */
    TapFinder(Activity act, Host host, boolean top, int[] stockCurves) {
        this.act = act;
        this.host = host;
        this.top = top;
        stock = stockCurves.clone();
        if (top) {
            points = 20;
            testOrder = new int[20];
            for (int k = 0; k < 20; k++) testOrder[k] = k;
        } else {
            points = 34;
            // Point 0 is black (always 0). Every second point, plus the last, keeps the test short.
            List<Integer> order = new ArrayList<>();
            for (int i = 1; i < 34; i += 2) order.add(i);
            if (order.get(order.size() - 1) != 33) order.add(33);
            testOrder = new int[order.size()];
            for (int i = 0; i < testOrder.length; i++) testOrder[i] = order.get(i);
        }
        for (int i = 0; i < testOrder.length; i++) marks.add(new TreeSet<>());
    }

    // ------------------------------------------------------------------ curves

    /** The stock curve with red tinted at one point. */
    private int[] tinted(int p, boolean strong) {
        int[] t = stock.clone();
        if (top) {
            // Register order: lower = brighter. Red brighter, green and blue darker.
            int r = p, g = 20 + p, b = 40 + p;
            if (strong) {
                t[r] = Math.max(0, t[r] - 160);
                t[g] = Math.min(2047, t[g] + 160);
                t[b] = Math.min(2047, t[b] + 160);
            } else {
                // Stay between the neighbors so the curve keeps its order.
                t[r] = p > 0 ? t[r - 1] : 0;
                t[g] = p < 19 ? t[g + 1] : Math.min(2047, t[g] + 160);
                t[b] = p < 19 ? t[b + 1] : Math.min(2047, t[b] + 160);
            }
        } else {
            int r = p, g = 34 + p, b = 68 + p;
            if (strong) {
                t[r] = Math.min(1023, t[r] + 150);
                t[g] = Math.max(0, t[g] - 150);
                t[b] = Math.max(0, t[b] - 150);
            } else {
                t[r] = p < 33 ? t[r + 1] : Math.min(1023, t[r] + 120);
                t[g] = t[g - 1];
                t[b] = t[b - 1];
            }
        }
        return t;
    }

    // ------------------------------------------------------------------ UI

    void start() {
        dialog = new Dialog(act, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        dialog.setCancelable(false);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(20, 12, 20, 12);
        root.setBackgroundColor(0xFF000000);

        title = new TextView(act);
        title.setTextSize(18f);
        title.setTextColor(0xFFFFFFFF);
        root.addView(title);
        hint = new TextView(act);
        hint.setTextSize(13f);
        hint.setTextColor(0xFFAAAACC);
        hint.setPadding(0, 2, 0, 8);
        root.addView(hint);

        // Top: these buttons are the test patches. Bottom: they pick the patch numbers shown below.
        GridLayout grid = new GridLayout(act);
        int cols = 16;
        grid.setColumnCount(cols);
        for (int i = 0; i < LEVELS.length; i++) {
            final int idx = i;
            Button b = new Button(act);
            b.setText(String.valueOf(i + 1));
            b.setTextSize(12f);
            b.setAllCaps(false);
            b.setPadding(0, 0, 0, 0);
            b.setOnClickListener(v -> toggle(idx));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(i / cols, 1f), GridLayout.spec(i % cols, 1f));
            lp.width = 0;
            lp.height = top ? 250 : 120;
            lp.setMargins(3, 3, 3, 3);
            grid.addView(b, lp);
            patchBtns.add(b);
            paintPatch(b, i, false);
        }
        root.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 10, 0, 0);
        pauseBtn = addBtn(row, "", () -> { paused = !paused; updateTexts(); });
        addBtn(row, "Next point", () -> advance(false));
        addBtn(row, "Nothing changed", () -> advance(true));
        addBtn(row, "Back", this::back);
        strongBtn = addBtn(row, "", () -> { strong = !strong; liveStrong = strong; updateTexts(); });
        addBtn(row, "Stop", () -> finish(false));
        root.addView(row);

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dialog.show();

        if (!top) showBottomPatches();
        updateTexts();
        livePoint = testOrder[0];
        startLoop();
    }

    /**
     * Flashes the current point on repeat (tinted, then stock) until the test ends. Every point is
     * tested against the stock curve, so the panel sits on stock between flashes.
     */
    private void startLoop() {
        final String off = host.exactCmd(stock, top);
        loop = new Thread(() -> {
            String err = host.send(off);
            while (!closed && err == null) {
                if (paused) { sleep(100); continue; }
                err = host.send(host.exactCmd(tinted(livePoint, liveStrong), top));
                sleep(700);
                if (err == null) err = host.send(off);
                sleep(500);
            }
            final String fErr = err;
            if (fErr != null && !closed) act.runOnUiThread(() -> hint.setText("Panel write failed: " + fErr));
        });
        loop.start();
    }

    private void showBottomPatches() {
        Display d = Displays.bottom(act);
        if (d == null) {
            hint.setText("Bottom screen not found; patches can't be shown there.");
            return;
        }
        presentation = new Presentation(act, d) {
            @Override
            protected void onCreate(Bundle savedInstanceState) {
                super.onCreate(savedInstanceState);
                GridLayout g = new GridLayout(getContext());
                int cols = 4;
                g.setColumnCount(cols);
                g.setBackgroundColor(0xFF000000);
                for (int i = 0; i < LEVELS.length; i++) {
                    final int idx = i;
                    TextView v = new TextView(getContext());
                    v.setText(String.valueOf(i + 1));
                    v.setTextSize(14f);
                    // Tap the patch itself on the bottom screen to mark it.
                    v.setClickable(true);
                    v.setOnClickListener(x -> toggle(idx));
                    v.setGravity(Gravity.TOP | Gravity.START);
                    v.setPadding(8, 4, 0, 0);
                    GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                        GridLayout.spec(i / cols, 1f), GridLayout.spec(i % cols, 1f));
                    lp.width = 0;
                    lp.height = 0;
                    lp.setMargins(2, 2, 2, 2);
                    g.addView(v, lp);
                    bottomPatches.add(v);
                    paintPatch(v, i, false);
                }
                setContentView(g);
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

    /** A gray patch; a marked one gets a cyan frame so the gray itself is unchanged. */
    private static void paintPatch(View v, int i, boolean marked) {
        int g = LEVELS[i];
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(g, g, g));
        bg.setStroke(marked ? 8 : 0, 0xFF00E5FF);
        v.setBackground(bg);
        if (v instanceof TextView) ((TextView) v).setTextColor(g < 110 ? 0xFF8A8A8A : 0xFF202020);
    }

    private Button addBtn(LinearLayout parent, String label, Runnable r) {
        Button b = new Button(act);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> r.run());
        parent.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    private void toggle(int idx) {
        if (!current.remove(idx)) current.add(idx);
        paintMarks();
    }

    private void paintMarks() {
        for (int i = 0; i < patchBtns.size(); i++) paintPatch(patchBtns.get(i), i, current.contains(i));
        for (int i = 0; i < bottomPatches.size(); i++) paintPatch(bottomPatches.get(i), i, current.contains(i));
    }

    private void updateTexts() {
        int p = testOrder[step];
        title.setText((top ? "Top" : "Bottom") + " tap finder: point " + p + " ("
            + (step + 1) + " of " + testOrder.length + ")");
        hint.setText(paused
            ? "Paused on the stock curve. Tap Resume to keep flashing this point."
            : "This point keeps flashing red/pink. Tap the patches that flash"
                + (top ? "" : " (on the bottom screen, or their numbers here)")
                + ", then Next point. Nothing flashing: Nothing changed. Too faint: turn Strong on.");
        strongBtn.setText(strong ? "Strong: on" : "Strong: off");
        pauseBtn.setText(paused ? "Resume" : "Pause");
    }

    // ------------------------------------------------------------------ test loop

    private void advance(boolean nothing) {
        marks.set(step, nothing ? new TreeSet<>() : new TreeSet<>(current));
        if (step + 1 >= testOrder.length) {
            finish(true);
            return;
        }
        goTo(step + 1);
    }

    private void back() {
        if (step == 0) return;
        marks.set(step, new TreeSet<>(current));
        goTo(step - 1);
    }

    private void goTo(int s) {
        step = s;
        livePoint = testOrder[step];
        paused = false;
        current.clear();
        current.addAll(marks.get(step));
        paintMarks();
        updateTexts();
    }

    /** Ends the test because the app is leaving the screen; the user's curve goes back on. */
    void abort() {
        if (closed) return;
        finish(false);
        // The activity may be gone before finish() gets back to the UI thread.
        if (presentation != null) presentation.dismiss();
        if (dialog != null) dialog.dismiss();
    }

    private void finish(boolean complete) {
        if (closed) return;
        closed = true;
        final String report = report(complete);
        final File out = save(report);
        new Thread(() -> {
            try { if (loop != null) loop.join(3000); } catch (InterruptedException ignored) {}
            String err = host.send(host.restoreCmd(top));
            act.runOnUiThread(() -> {
                if (presentation != null) presentation.dismiss();
                if (dialog != null) dialog.dismiss();
                String where = out != null ? out.getAbsolutePath() : "(could not save the file)";
                host.status((complete ? "Tap finder done. " : "Tap finder stopped. ")
                    + "Results: " + where + (err != null ? (". Restore failed: " + err) : ". Your curve is back on."));
            });
        }).start();
    }

    private String report(boolean complete) {
        StringBuilder b = new StringBuilder();
        b.append("# Thor Rescreen tap map\n");
        b.append("panel ").append(top ? "top ICNA3520 (register order, lower = brighter)" : "bottom CH13726A").append('\n');
        b.append("date ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date())).append('\n');
        b.append("complete ").append(complete).append(" strong ").append(strong).append('\n');
        b.append("points ").append(points).append('\n');
        b.append("# point: patch numbers -> gray levels (0-255)\n");
        for (int i = 0; i < testOrder.length; i++) {
            if (!complete && i > step) break;
            TreeSet<Integer> m = (i == step && !complete) ? current : marks.get(i);
            b.append("point ").append(testOrder[i]).append(": ");
            if (m.isEmpty()) {
                b.append("none");
            } else {
                StringBuilder grays = new StringBuilder();
                boolean first = true;
                for (int idx : m) {
                    b.append(first ? "" : ",").append(idx + 1);
                    grays.append(first ? "" : ",").append(LEVELS[idx]);
                    first = false;
                }
                b.append(" -> ").append(grays);
            }
            b.append('\n');
        }
        return b.toString();
    }

    private File save(String report) {
        File dir = act.getExternalFilesDir(null);
        if (dir == null) dir = act.getFilesDir();
        File f = new File(dir, "tapmap_" + (top ? "top" : "bottom") + ".txt");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(report.getBytes(StandardCharsets.UTF_8));
            return f;
        } catch (Exception e) {
            return null;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
