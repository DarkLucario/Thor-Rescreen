package com.thor.fix120hz.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import java.util.function.IntSupplier;

/**
 * Vertical 0..100 slider (top = 100). Touch drags the value; on a
 * controller, Up/Down change it, Left/Right move to the next slider, and A/Enter jumps to the curve.
 */
public class VSlider extends View {
    public interface Listener {
        void onValue(VSlider s, int value, boolean fromUser);
        void onRelease(VSlider s);
        /** Touched, or a D-pad key pressed, while locked. */
        void onLocked();
    }

    private static final int MAX = 100;
    /** factory is where the tick is. */
    private int value = 75, factory = 75;
    private IntSupplier stepSize = () -> 1;
    private int accent = 0xFF77BBFF;
    private Listener listener;
    private Runnable onExitDown;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private static final float PAD = 22f;
    /** How far (px) from the knob's centre a touch still grabs it. */
    private static final float GRAB_RADIUS = 48f;
    private float grabOffset;
    private boolean locked, held;

    public VSlider(Context ctx) {
        super(ctx);
        setFocusable(true);
        setClickable(true);
        track.setColor(0xFF55556A);
        thumb.setColor(0xFFFFFFFF);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(5f);
        ring.setColor(0xFF77BBFF);
        mark.setColor(0xFF666677);
        mark.setStrokeWidth(3f);
    }

    public void setListener(Listener l) { listener = l; }

    /** Called when A/Enter is pressed on the slider: move focus to the controls below. */
    public void setOnExitDown(Runnable r) { onExitDown = r; }

    public void setAccent(int color) { accent = color; invalidate(); }

    /** How far one D-pad press goes. */
    public void setStepSize(IntSupplier s) { stepSize = s; }

    public void setFactory(int value) {
        if (value != factory) invalidate();
        factory = value;
    }

    public void setValue(int v) { setValueInternal(v, false); }

    private void setValueInternal(int v, boolean fromUser) {
        v = Math.max(0, Math.min(MAX, v));
        if (v == value) return;
        value = v;
        invalidate();
        if (listener != null) listener.onValue(this, v, fromUser);
    }

    /** A locked slider can't be moved; trying to calls onLocked. */
    public void setLocked(boolean on) { locked = on; }

    private float yFor(int v) {
        float h = getHeight();
        float frac = v / (float) MAX;
        return h - PAD - frac * (h - 2f * PAD);
    }

    private int valueAt(float y) {
        float h = getHeight();
        float frac = (h - PAD - y) / Math.max(1f, h - 2f * PAD);
        return Math.round(frac * MAX);
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f;
        float tw = 10f;
        float top = PAD, bot = getHeight() - PAD;
        r.set(cx - tw / 2, top, cx + tw / 2, bot);
        c.drawRoundRect(r, tw / 2, tw / 2, track);
        float tick = yFor(factory);
        c.drawLine(cx - 22f, tick, cx + 22f, tick, mark);
        float y = yFor(value);
        fill.setColor(accent);
        r.set(cx - tw / 2, y, cx + tw / 2, bot);
        c.drawRoundRect(r, tw / 2, tw / 2, fill);
        c.drawCircle(cx, y, 17f, thumb);
        if (isFocused()) c.drawCircle(cx, y, 25f, ring);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!held && e.getActionMasked() != MotionEvent.ACTION_DOWN) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Only a touch on the knob grabs the slider; anywhere else the swipe scrolls the
                // page, so scrolling past the sliders can't change them by accident.
                if (Math.abs(e.getY() - yFor(value)) > GRAB_RADIUS) return false;
                if (locked) {
                    listener.onLocked();
                    return false; // this touch only unlocks; the next one moves the slider
                }
                held = true;
                // Keep the ScrollView from stealing the drag once the knob is held.
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                setPressed(true);
                grabOffset = yFor(value) - e.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                setValueInternal(valueAt(e.getY() + grabOffset), true);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                held = false;
                setPressed(false);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (listener != null) listener.onRelease(this);
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void step(int by) {
        if (locked) listener.onLocked(); else setValueInternal(value + by * stepSize.getAsInt(), true);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                step(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                step(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                if (onExitDown != null) { onExitDown.run(); return true; }
                break;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if ((keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)
                && listener != null) {
            listener.onRelease(this);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_BUTTON_A) {
            return onExitDown != null || super.onKeyUp(keyCode, event);
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    protected void onFocusChanged(boolean gained, int direction, android.graphics.Rect prev) {
        super.onFocusChanged(gained, direction, prev);
        invalidate();
    }
}
