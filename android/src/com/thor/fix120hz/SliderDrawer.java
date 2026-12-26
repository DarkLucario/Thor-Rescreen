package com.thor.fix120hz;

import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The 14 sliders under the curve. They are handles on it: Panel says where they stand and what they move. */
final class SliderDrawer {
    private static final String[] GROUPS = {"Master", "Low", "Mid", "High", "White"};
    private static final int[][] GROUP_SLIDERS = {{Panel.ALL, Panel.CONTRAST}, {1, 5, 9}, {2, 6, 10}, {3, 7, 11}, {4, 8, 12}};

    final LinearLayout view;
    private final MainActivity app;
    private final VSlider[] bars = new VSlider[Panel.SLIDERS];
    private final TextView[] values = new TextView[Panel.SLIDERS];
    /** The slider being dragged or held on the D-pad, or -1. The whole move is one Undo step. */
    private int moving = -1;

    SliderDrawer(MainActivity app) {
        this.app = app;
        view = Widgets.row(app);
        view.setPadding(8, 0, 8, 8);
        for (int g = 0; g < GROUPS.length; g++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(4, 0, 4, 0);
            view.addView(buildGroup(g), lp);
        }
    }

    private void onValue(int slider, int value) {
        Panel p = app.panel();
        if (moving != slider) {
            p.pushUndo();
            p.grabSlider();
        }
        moving = slider;
        values[slider].setText(String.valueOf(value));
        p.moveSlider(slider, value);
        app.curveMoved();
    }

    /** The panel, or its whole curve, changed: ends any slider move and shows where they stand now. */
    void sync() {
        moving = -1;
        refresh();
    }

    /** Shows where the sliders stand on the shown curve. One being moved stays under the finger. */
    void refresh() {
        boolean peeking = app.control.peeking();
        int[] now = peeking ? app.panel().stockSliders() : app.panel().sliders();
        for (int i = 0; i < bars.length; i++) {
            bars[i].setLocked(peeking);
            if (i == moving) continue;
            bars[i].setValue(now[i]);
            values[i].setText(String.valueOf(now[i]));
        }
    }

    // ------------------------------------------------------------------ view

    private LinearLayout buildGroup(int g) {
        LinearLayout group = Widgets.column(app);
        group.setPadding(6, 4, 6, 4);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2A2A2A);
        bg.setCornerRadius(12f);
        group.setBackground(bg);

        TextView title = new TextView(app);
        title.setText(GROUPS[g]);
        title.setTextSize(13f);
        title.setTextColor(0xFFCCCCDD);
        title.setGravity(Gravity.CENTER);
        group.addView(title);

        String[] names = g == 0 ? new String[]{"All", "Contrast"} : new String[]{"R", "G", "B"};
        LinearLayout columns = Widgets.row(app);
        for (int c = 0; c < names.length; c++) {
            int accent = g == 0 ? 0xFFDDDDEE : Widgets.COLOR_TINTS[c];
            columns.addView(buildSlider(GROUP_SLIDERS[g][c], names[c], accent),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        group.addView(columns);
        return group;
    }

    private LinearLayout buildSlider(int slider, String name, int accent) {
        LinearLayout column = Widgets.column(app);
        column.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView value = new TextView(app);
        value.setGravity(Gravity.CENTER);
        value.setTextColor(0xFFFFFFFF);
        value.setTextSize(12f);
        values[slider] = value;
        column.addView(value);

        VSlider bar = new VSlider(app);
        bar.setAccent(accent);
        bar.setOnExitDown(() -> app.editor.view.requestFocus());
        bar.setListener(new VSlider.Listener() {
            @Override public void onValue(VSlider s, int v, boolean fromUser) {
                if (fromUser) SliderDrawer.this.onValue(slider, v);
            }
            @Override public void onRelease(VSlider s) {
                sync(); // the panel may not have been able to go all the way
                app.savePanels(); // the curve itself was sent while it moved
            }
            @Override public void onLocked() { app.control.endPeek(); }
        });
        bars[slider] = bar;
        column.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 210));

        TextView label = new TextView(app);
        label.setText(name);
        label.setMaxLines(1);
        label.setAutoSizeTextTypeUniformWithConfiguration(6, 12, 1, TypedValue.COMPLEX_UNIT_SP);
        label.setTextColor(0xFFAAAACC);
        label.setGravity(Gravity.CENTER);
        column.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(app, 17)));
        return column;
    }
}
