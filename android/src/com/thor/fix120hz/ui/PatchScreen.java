package com.thor.fix120hz.ui;

import android.app.Activity;
import android.app.Dialog;
import android.app.Presentation;
import android.content.Context;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.thor.fix120hz.R;
import java.util.function.Function;

/**
 * What GrayCal and TapFinder share: a full-screen page on the Top with a title, a hint and buttons, and gray
 * patches on the Bottom when that is the one being tested. Both screens stay on while it is open.
 */
final class PatchScreen {
    /** The page. Add the rest below the title and hint, then call show. */
    final LinearLayout page;
    final TextView title, hint;
    private final Activity act;
    private final Dialog dialog;
    private Presentation bottom;

    PatchScreen(Activity act) {
        this.act = act;
        page = Widgets.column(act);
        page.setPadding(20, 12, 20, 12);
        page.setBackgroundColor(0xFF000000);
        title = addText(18f, 0xFFFFFFFF);
        hint = addText(13f, 0xFFAAAACC);
        hint.setPadding(0, 2, 0, 8);
        dialog = new Dialog(act, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        dialog.setCancelable(false);
    }

    private TextView addText(float size, int color) {
        TextView text = new TextView(act);
        text.setTextSize(size);
        text.setTextColor(color);
        page.addView(text);
        return text;
    }

    void show() {
        dialog.setContentView(page);
        keepOn(dialog);
        dialog.show();
    }

    /** Fills the bottom screen with a view. If that fails, the hint says why. */
    void showOnBottom(Function<Context, View> view) {
        Display display = Displays.bottom(act);
        if (display == null) {
            hint.setText("Bottom screen not found; patches can't be shown there.");
            return;
        }
        bottom = new Presentation(act, display);
        bottom.setContentView(view.apply(bottom.getContext()));
        keepOn(bottom);
        try {
            bottom.show();
        } catch (Exception e) {
            bottom = null;
            hint.setText("Could not show patches on the bottom screen: " + e.getMessage());
        }
    }

    void close() {
        if (bottom != null) bottom.dismiss();
        dialog.dismiss();
    }

    private static void keepOn(Dialog d) {
        Window w = d.getWindow();
        if (w == null) return;
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Widgets.hideSystemBars(w);
    }

    /** Buttons share the width of their row. */
    static Button addButton(LinearLayout row, String label, Runnable action) {
        Button b = new Button(row.getContext());
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    /** The place of patch i in a grid: an equal share of the width and, unless set, of the height. */
    static GridLayout.LayoutParams cell(int i, int columns, int margin) {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
            GridLayout.spec(i / columns, 1f), GridLayout.spec(i % columns, 1f));
        lp.width = 0;
        lp.height = 0;
        lp.setMargins(margin, margin, margin, margin);
        return lp;
    }
}
