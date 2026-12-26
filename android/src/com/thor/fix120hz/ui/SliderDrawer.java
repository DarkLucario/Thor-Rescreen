package com.thor.fix120hz.ui;

import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.thor.fix120hz.MainActivity;
import com.thor.fix120hz.curve.Panel;

/**
 * The sliders under the curve. All, Contrast and the color ones are handles on it: Panel says where they stand
 * and what they move. Software has the picture controls instead of All and Contrast, and the Top's panel has no White.
 */
public final class SliderDrawer {
    /** The first two have their sliders' names on top and their own at the bottom; the color ones the reverse. */
    private static final String[] GROUPS = {"Master", "Picture", "Low", "Mid", "High", "White"};
    private static final int[] WEIGHTS = {3, 6, 3, 3, 3, 3};
    private static final int[][] GROUP_SLIDERS = {{Panel.ALL, Panel.CONTRAST}, {14, 15, 16, 17, 18}, {1, 5, 9}, {2, 6, 10}, {3, 7, 11}, {4, 8, 12}};
    private static final String[][] NAMES = {{"All", "Contrast"}, {"Bright", "Contrast", "Color", "Hue", "Sharp"}};
    private static final String[] COLORS = {"R", "G", "B"};

    public final LinearLayout view;
    private final MainActivity app;
    private final VSlider[] bars = new VSlider[Panel.SLIDERS];
    private final TextView[] values = new TextView[Panel.SLIDERS];
    /** The slider being dragged or held on the D-pad, or -1. The whole move is one Undo step. */
    private int moving = -1;

    public SliderDrawer(MainActivity app) {
        this.app = app;
        view = Widgets.row(app);
        view.setPadding(8, 0, 8, 8);
        for (int g = 0; g < GROUPS.length; g++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, WEIGHTS[g]);
            lp.setMargins(4, 0, 4, 0);
            view.addView(buildGroup(g), lp);
        }
    }

    private void onValue(int slider, int value) {
        Panel p = app.panel();
        if (moving != slider) {
            p.pushUndo();
            p.grabSlider(slider);
        }
        moving = slider;
        values[slider].setText(String.valueOf(value));
        p.moveSlider(slider, value);
        app.curveMoved();
    }

    /** The panel, or its whole curve, changed: ends any slider move and shows where they stand now. */
    public void sync() {
        moving = -1;
        refresh();
    }

    /** Shows where the sliders stand on the shown curve. One being moved stays under the finger. */
    public void refresh() {
        boolean peeking = app.control.peeking();
        Panel p = app.panel();
        int[] now = peeking ? p.stockSliders() : p.sliders();
        for (int g = 0; g < GROUPS.length; g++) {
            view.getChildAt(g).setVisibility(p.hasSlider(GROUP_SLIDERS[g][0]) ? View.VISIBLE : View.GONE);
        }
        for (int i = 0; i < bars.length; i++) {
            bars[i].setLocked(peeking);
            if (i == moving) continue;
            bars[i].setFactory(p.factoryValue(i));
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

        boolean namesOnTop = g < NAMES.length;
        String[] names = namesOnTop ? NAMES[g] : COLORS;
        if (!namesOnTop) addTopLabel(group, GROUPS[g], 13);
        int nameSize = names.length > 3 ? 11 : 13; // five names side by side need smaller letters
        LinearLayout columns = Widgets.row(app);
        for (int c = 0; c < names.length; c++) {
            int accent = namesOnTop ? 0xFFDDDDEE : Widgets.COLOR_TINTS[c];
            columns.addView(buildSlider(GROUP_SLIDERS[g][c], names[c], accent, namesOnTop, nameSize),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        group.addView(columns);
        if (namesOnTop) addBottomLabel(group, GROUPS[g]);
        return group;
    }

    private LinearLayout buildSlider(int slider, String name, int accent, boolean nameOnTop, int nameSize) {
        LinearLayout column = Widgets.column(app);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        if (nameOnTop) addTopLabel(column, name, nameSize);

        TextView value = new TextView(app);
        value.setGravity(Gravity.CENTER);
        value.setTextColor(0xFFFFFFFF);
        value.setTextSize(12f);
        values[slider] = value;
        column.addView(value);

        VSlider bar = new VSlider(app);
        bar.setAccent(accent);
        bar.setStepSize(app::stepSize);
        bar.setOnExitDown(() -> app.editor.view.requestFocus());
        bar.setListener(new VSlider.Listener() {
            @Override public void onValue(VSlider s, int v, boolean fromUser) {
                if (fromUser) SliderDrawer.this.onValue(slider, v);
            }
            @Override public void onRelease(VSlider s) {
                sync();
                app.savePanels(); // the curve itself was sent while it moved
            }
            @Override public void onLocked() { app.control.endPeek(); }
        });
        bars[slider] = bar;
        column.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 210));

        if (!nameOnTop) addBottomLabel(column, name);
        return column;
    }

    private void addTopLabel(LinearLayout parent, String text, int size) { addLabel(parent, text, size, 0xFFCCCCDD); }
    private void addBottomLabel(LinearLayout parent, String text) { addLabel(parent, text, 12, 0xFFAAAACC); }

    /** One line of text, made smaller if it doesn't fit. Always the same height, so all sliders line up. */
    private void addLabel(LinearLayout parent, String text, int size, int color) {
        TextView label = new TextView(app);
        label.setText(text);
        label.setMaxLines(1);
        label.setAutoSizeTextTypeUniformWithConfiguration(6, size, 1, TypedValue.COMPLEX_UNIT_SP);
        label.setTextColor(color);
        label.setGravity(Gravity.CENTER);
        parent.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(app, 18)));
    }
}
