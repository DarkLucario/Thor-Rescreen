package com.thor.fix120hz.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import com.thor.fix120hz.R;

/** The app's colors and shared view builders. */
public final class Widgets {
    private Widgets() {}

    public static final int WINDOW = 0xFF202020;
    public static final int BAR = 0xFF313131;
    static final int[] COLOR_TINTS = {0xFFFF5555, 0xFF55DD55, 0xFF5599FF};
    static final String[] COLOR_NAMES = {"Red", "Green", "Blue"};

    /**
     * Hides Android's status bar and swipe-up bar while this window is in front; a swipe from the top or bottom
     * edge shows them for a moment. The layout always fills the screen, so nothing moves when they come back.
     */
    @SuppressWarnings("deprecation") // the replacement needs Android 11; this works on 10 as well
    public static void hideSystemBars(Window window) {
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    public static int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /** Full width, with a share of the height that is left. */
    public static LinearLayout.LayoutParams fillHeight() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
    }

    public static LinearLayout row(Context ctx) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false); // it pushes two-line buttons past the bottom of the row
        return row;
    }

    public static LinearLayout column(Context ctx) {
        LinearLayout column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    static void addDivider(LinearLayout parent) {
        View div = new View(parent.getContext());
        div.setBackgroundColor(0xFF333340);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 2);
        lp.topMargin = 14;
        lp.bottomMargin = 10;
        parent.addView(div, lp);
    }

    static Button addButton(LinearLayout parent, String label, Runnable action) {
        Button b = new Button(parent.getContext());
        b.setText(label);
        b.setAllCaps(false);
        b.setFocusable(true);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(buttonBackground());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lp.setMargins(4, 4, 4, 4);
        parent.addView(b, lp);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    static CheckBox addCheckBox(LinearLayout parent, String label, boolean checked,
                                CompoundButton.OnCheckedChangeListener onChange) {
        CheckBox box = new CheckBox(parent.getContext());
        box.setText(label);
        box.setChecked(checked);
        box.setFocusable(true);
        box.setOnFocusChangeListener((v, focused) -> box.setBackgroundColor(focused ? 0xFF28324A : 0x00000000));
        box.setOnCheckedChangeListener(onChange);
        parent.addView(box);
        return box;
    }

    private static StateListDrawable buttonBackground() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, rounded(0xFF4A628F, 4, 0xFFFFFFFF));
        states.addState(new int[]{android.R.attr.state_focused}, rounded(0xFF36496E, 4, 0xFF77BBFF));
        states.addState(new int[]{android.R.attr.state_selected}, rounded(0xFF2B4C7E, 2, 0xFF5599FF));
        states.addState(new int[]{-android.R.attr.state_enabled}, rounded(0xFF2B4C7E, 2, 0xFF5599FF));
        states.addState(new int[]{}, rounded(0xFF262626, 2, 0xFF414141));
        return states;
    }

    private static GradientDrawable rounded(int fill, int strokeWidth, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(10f);
        d.setStroke(strokeWidth, stroke);
        return d;
    }

    // ------------------------------------------------------------------ side toolbars

    public static LinearLayout sideBar(Context ctx) {
        LinearLayout bar = column(ctx);
        bar.setBackgroundColor(BAR);
        bar.setPadding(dp(ctx, 6), dp(ctx, 3), dp(ctx, 6), dp(ctx, 3));
        return bar;
    }

    /** Equal cells, so the buttons on both sides line up. */
    static LinearLayout.LayoutParams toolCell(Context ctx) {
        LinearLayout.LayoutParams lp = fillHeight();
        lp.setMargins(0, dp(ctx, 3), 0, dp(ctx, 3));
        return lp;
    }

    /** A side bar button: icon over a short caption (icon 0 = text only). */
    public static Button addTool(LinearLayout bar, String label, int icon, Runnable action) {
        Context ctx = bar.getContext();
        Button b = addButton(bar, label, action);
        b.setLayoutParams(toolCell(ctx));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(10f);
        b.setIncludeFontPadding(false);
        b.setStateListAnimator(null);
        b.setPadding(dp(ctx, 1), dp(ctx, 8), dp(ctx, 1), dp(ctx, 6));
        setToolIcon(b, icon);
        return b;
    }

    public static void setToolIcon(Button b, int icon) {
        setToolIcon(b, icon == 0 ? null : b.getContext().getDrawable(icon));
    }

    public static void setToolIcon(Button b, Drawable d) {
        int size = dp(b.getContext(), 24);
        if (d != null) d.setBounds(0, 0, size, size);
        b.setCompoundDrawables(null, d, null, null);
    }

    /** An app icon's symbol without its background, cropped to its edges. Null if the icon has no separate one. */
    public static Drawable iconSymbol(Context ctx, Drawable icon) {
        Drawable symbol = icon instanceof AdaptiveIconDrawable ? ((AdaptiveIconDrawable) icon).getForeground() : null;
        if (symbol == null) return null;
        int size = dp(ctx, 108); // an icon layer; the symbol fills only its middle
        Bitmap layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        symbol.setBounds(0, 0, size, size);
        symbol.draw(new Canvas(layer));
        int half = 0; // from the center to the furthest visible pixel
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (Color.alpha(layer.getPixel(x, y)) < 128) continue;
                half = Math.max(half, Math.max(Math.abs(x - size / 2), Math.abs(y - size / 2)));
            }
        }
        if (half == 0 || half >= size / 2 - 1) return null; // empty, or it fills the layer like a background
        half++;
        return new BitmapDrawable(ctx.getResources(),
            Bitmap.createBitmap(layer, size / 2 - half, size / 2 - half, 2 * half, 2 * half));
    }
}
