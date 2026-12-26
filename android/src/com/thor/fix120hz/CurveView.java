package com.thor.fix120hz;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * The curve editor, the same for both panels: dark grays left, bright grays right, up = brighter.
 * Height is a level on the sliders' scale, so the factory curve is a flat line at 75.
 */
public class CurveView extends View {
    private static final float FACTORY = 75f;
    private int[] sliderPoints;
    private static final String[] SLIDER_NAMES = {"Low", "Mid", "High", "White"};
    private static final int[] GRID_GRAYS = {0, 32, 64, 96, 128, 160, 192, 224, 255};
    private static final float PAD_L = 64f, PAD_R = 30f, PAD_T = 34f, PAD_B = 34f;

    /** Told about edits on the curve. Values are levels. */
    public interface EditListener {
        /** A color line was grabbed at a point (ch 0 red, 1 green, 2 blue). */
        void onGrab(int ch, int tap);
        void onDrag(int ch, int tap, float level);
        void onRelease();
        /** D-pad: dx moves along the curve, dy nudges the selected point (+1 = brighter). */
        void onKey(int dx, int dy);
        /** Touched, or a D-pad key pressed, while editing is off (Peek). */
        void onLocked();
    }

    /** Levels for R, G, B back to back, n points each. */
    private float[] lines = new float[0];
    private int n = 0;
    /** Each point's place across the graph, 0..1. */
    private float[] xs = new float[0];
    private float[] lo = new float[0], hi = new float[0];
    private int[] axisGrays = {0, 255};
    private float maxLevel = 100f;

    private EditListener editListener;
    private boolean editable = false;
    /** -1 = grab whichever line is nearest the finger, 0..2 = only that color. */
    private int grabChannel = -1;
    private int selCh = -1, selTap = -1;
    private boolean dragging = false;
    private int lastTap = -1;
    private float lastX = 0f, lastLevel = 0f;
    private String info = "";

    private final Paint bg = new Paint();
    private final Paint grid = new Paint();
    private final Paint factory = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blocked = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sel = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint infoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public CurveView(Context ctx) {
        super(ctx);
        bg.setColor(0xFF181818);
        grid.setColor(0xFF313131);
        grid.setStrokeWidth(2f);
        factory.setStyle(Paint.Style.STROKE);
        factory.setStrokeWidth(3f);
        factory.setColor(0xFF8A8AA6);
        factory.setPathEffect(new DashPathEffect(new float[]{10f, 8f}, 0f));
        blocked.setColor(0x60000000);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(5f);
        sel.setStyle(Paint.Style.STROKE);
        sel.setStrokeWidth(3f);
        sel.setColor(0xFF66DDFF);
        label.setColor(0xFF9A9AB8);
        label.setTextSize(22f);
        infoPaint.setColor(0xFFE8E8F4);
        infoPaint.setTextSize(28f);
    }

    public void setEditListener(EditListener l) { editListener = l; }
    public void setEditable(boolean on) { editable = on; dragging &= on; invalidate(); }
    public void setGrabChannel(int ch) { grabChannel = ch; invalidate(); }
    public void setSelection(int ch, int tap) { selCh = ch; selTap = tap; invalidate(); }
    public int selectedChannel() { return selCh; }
    public int selectedTap() { return selTap; }
    public void setInfo(String text) { info = text == null ? "" : text; invalidate(); }

    /**
     * @param levels    R, G, B levels back to back, dark to bright
     * @param grays     the gray each point controls
     * @param axisGrays the Bottom panel's point grays, which space the axis for both panels
     * @param lo,hi     levels the panel can reach at each point
     * @param sliderPoints the points the Low, Mid, High and White sliders sit on
     */
    public void setCurves(float[] levels, int[] grays, int[] axisGrays, float[] lo, float[] hi, int[] sliderPoints) {
        this.lines = levels;
        this.n = grays.length;
        this.axisGrays = axisGrays;
        this.lo = lo;
        this.hi = hi;
        this.sliderPoints = sliderPoints;
        xs = new float[n];
        for (int i = 0; i < n; i++) xs[i] = axisPos(grays[i]);
        // Curves above 100 (old hand edits, stacked sliders) stretch the scale, but never mid-drag.
        if (!dragging) {
            float m = 100f;
            for (int c = 0; c < 3; c++) for (int i = 1; i < n; i++) m = Math.max(m, levels[c * n + i]);
            maxLevel = Math.min(300f, (float) Math.ceil(m / 25f) * 25f);
        }
        invalidate();
    }

    /** Half true gray, half point number: grays stay in order but crowded points stay apart. */
    private float axisPos(int gray) {
        int i = 0;
        while (i < axisGrays.length - 2 && axisGrays[i + 1] <= gray) i++;
        float t = (gray - axisGrays[i]) / (float) (axisGrays[i + 1] - axisGrays[i]);
        return 0.5f * gray / 255f + 0.5f * (i + t) / (axisGrays.length - 1);
    }

    private float px(float pos) { return PAD_L + pos * (getWidth() - PAD_L - PAD_R); }
    private float py(float level) {
        return getHeight() - PAD_B - Math.min(maxLevel, level) / maxLevel * (getHeight() - PAD_T - PAD_B);
    }
    private float levelAt(float y) {
        float v = (getHeight() - PAD_B - y) / (getHeight() - PAD_T - PAD_B) * maxLevel;
        return Math.max(1f, Math.min(maxLevel, v));
    }

    /** Nearest point to a touch. Point 0 is black and stays put. */
    private int tapAt(float x) {
        int best = 1;
        for (int i = 2; i < n; i++) if (Math.abs(px(xs[i]) - x) < Math.abs(px(xs[best]) - x)) best = i;
        return best;
    }

    /** The line's height at any x, between points too, so the nearest line is picked where it is drawn. */
    private float lineY(int ch, float x) {
        int o = ch * n;
        if (x <= px(xs[1])) return py(lines[o + 1]);
        for (int i = 2; i < n; i++) {
            float a = px(xs[i - 1]), b = px(xs[i]);
            if (x <= b) {
                float f = (x - a) / (b - a);
                return py(lines[o + i - 1]) * (1 - f) + py(lines[o + i]) * f;
            }
        }
        return py(lines[o + n - 1]);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight(), left = PAD_L, right = w - PAD_R, top = PAD_T, bottom = h - PAD_B;
        c.drawRect(0, 0, w, h, bg);
        for (int lv = 25; lv <= maxLevel; lv += 25) {
            c.drawLine(left, py(lv), right, py(lv), grid);
            c.drawText(String.valueOf(lv), 12f, py(lv) + 8f, label);
        }
        for (int g : GRID_GRAYS) {
            float x = px(axisPos(g));
            c.drawLine(x, top, x, bottom, grid);
            String t = g == 0 ? "gray 0" : String.valueOf(g);
            c.drawText(t, x - label.measureText(t) / 2, h - 8f, label);
        }
        for (int i = 0; i < SLIDER_NAMES.length && lines != null; i++) {
            float x = px(xs[sliderPoints[i]]);
            c.drawText(SLIDER_NAMES[i], Math.min(w - label.measureText(SLIDER_NAMES[i]) - 4f,
                x - label.measureText(SLIDER_NAMES[i]) / 2), 24f, label);
        }
        if (n < 2 || lines.length != n * 3) return;

        c.save();
        c.clipRect(left - 8f, top - 8f, right + 8f, bottom);
        drawBlocked(c, lo, bottom);
        drawBlocked(c, hi, top);
        c.drawLine(left, py(FACTORY), right, py(FACTORY), factory);
        for (int ch = 0; ch < 3; ch++) {
            path.rewind();
            path.moveTo(px(xs[1]), py(lines[ch * n + 1]));
            for (int i = 2; i < n; i++) path.lineTo(px(xs[i]), py(lines[ch * n + i]));
            line.setColor(Widgets.COLOR_TINTS[ch]);
            c.drawPath(path, line);
        }
        c.restore();
        if (editable) drawHandles(c, top, bottom);
        if (!info.isEmpty()) {
            infoPaint.setTextSize(28f);
            float room = right - left - 24f, need = infoPaint.measureText(info);
            if (need > room) infoPaint.setTextSize(28f * room / need);
            c.drawText(info, left + 12f, bottom - 14f, infoPaint);
        }
    }

    /** Shades from the panel's limit to the edge of the graph. */
    private void drawBlocked(Canvas c, float[] limit, float edge) {
        path.rewind();
        path.moveTo(px(xs[1]), edge);
        for (int i = 1; i < n; i++) path.lineTo(px(xs[i]), py(limit[i]));
        path.lineTo(px(xs[n - 1]), edge);
        path.close();
        c.drawPath(path, blocked);
    }

    private void drawHandles(Canvas c, float top, float bottom) {
        if (selTap > 0 && selTap < n) {
            sel.setAlpha(hasFocus() ? 200 : 90);
            c.drawLine(px(xs[selTap]), top, px(xs[selTap]), bottom, sel);
        }
        for (int ch = 0; ch < 3; ch++) {
            if (grabChannel >= 0 && grabChannel != ch) continue;
            handle.setColor(Widgets.COLOR_TINTS[ch]);
            for (int i = 1; i < n; i++) c.drawCircle(px(xs[i]), py(lines[ch * n + i]), 5f, handle);
        }
        if (selCh >= 0 && selTap > 0 && selTap < n) {
            float x = px(xs[selTap]), y = py(lines[selCh * n + selTap]);
            handle.setColor(Widgets.COLOR_TINTS[selCh]);
            c.drawCircle(x, y, dragging ? 18f : 13f, handle);
            sel.setAlpha(255);
            c.drawCircle(x, y, dragging ? 24f : 19f, sel);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int dx = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        int dy = keyCode == KeyEvent.KEYCODE_DPAD_DOWN ? -1 : keyCode == KeyEvent.KEYCODE_DPAD_UP ? 1 : 0;
        if (editListener == null || (dx == 0 && dy == 0)) return super.onKeyDown(keyCode, event);
        if (editable) editListener.onKey(dx, dy); else editListener.onLocked();
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!editable && editListener != null && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            editListener.onLocked();
            return false; // this touch only ends Peek; the next one grabs a line
        }
        if (!editable || editListener == null || n < 2 || lines.length != n * 3) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float x = e.getX(), y = e.getY();
                int ch = grabChannel;
                if (ch < 0) {
                    // Nearest line to the finger. Where lines overlap, keep the color picked last.
                    float best = Float.MAX_VALUE;
                    for (int c = 0; c < 3; c++) {
                        float d = Math.abs(lineY(c, x) - y);
                        if (c == selCh) d -= 6f;
                        if (d < best) { best = d; ch = c; }
                    }
                }
                selCh = ch;
                selTap = tapAt(x);
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                requestFocus();
                editListener.onGrab(ch, selTap);
                moveTo(selTap, x, levelAt(y));
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!dragging) return false;
                // Like drawing: each point the finger passes takes the finger's height. Points it
                // skipped over between two touch samples get the in-between height.
                for (int i = 0; i <= e.getHistorySize(); i++) {
                    boolean cur = i == e.getHistorySize();
                    float x = cur ? e.getX() : e.getHistoricalX(i);
                    float level = levelAt(cur ? e.getY() : e.getHistoricalY(i));
                    int tap = tapAt(x);
                    int dir = tap >= lastTap ? 1 : -1;
                    for (int t = lastTap + dir; dir > 0 ? t < tap : t > tap; t += dir) {
                        float f = Math.max(0f, Math.min(1f, (px(xs[t]) - lastX) / (x - lastX)));
                        editListener.onDrag(selCh, t, lastLevel + (level - lastLevel) * f);
                    }
                    moveTo(tap, x, level);
                }
                selTap = lastTap;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                dragging = false;
                editListener.onRelease();
                invalidate();
                return true;
        }
        return false;
    }

    private void moveTo(int tap, float x, float level) {
        editListener.onDrag(selCh, tap, level);
        lastTap = tap;
        lastX = x;
        lastLevel = level;
    }
}
