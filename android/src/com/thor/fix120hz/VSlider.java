package com.thor.fix120hz;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * Vertical 1..100 slider (top = 100). Touch drags the value; on a controller, Up/Down change it
 * by 1, Left/Right move to the next slider, and A/Enter jumps down past the slider row.
 */
public class VSlider extends View {
    public interface Listener {
        void onValue(VSlider s, int value, boolean fromUser);
        void onRelease(VSlider s);
    }

    private int min = 1, max = 100, value = 75;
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

    public VSlider(Context ctx) {
        super(ctx);
        setFocusable(true);
        setClickable(true);
        track.setColor(0xFF33333F);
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

    public int getValue() { return value; }

    public void setValue(int v) { setValueInternal(v, false); }

    private void setValueInternal(int v, boolean fromUser) {
        v = Math.max(min, Math.min(max, v));
        if (v == value) return;
        value = v;
        invalidate();
        if (listener != null) listener.onValue(this, v, fromUser);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.35f);
        invalidate();
    }

    private float yFor(int v) {
        float h = getHeight();
        float frac = (v - min) / (float) (max - min);
        return h - PAD - frac * (h - 2f * PAD);
    }

    private int valueAt(float y) {
        float h = getHeight();
        float frac = (h - PAD - y) / Math.max(1f, h - 2f * PAD);
        return Math.round(min + frac * (max - min));
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f;
        float tw = 10f;
        float top = PAD, bot = getHeight() - PAD;
        r.set(cx - tw / 2, top, cx + tw / 2, bot);
        c.drawRoundRect(r, tw / 2, tw / 2, track);
        // Stock (75) tick, so the neutral point is easy to find.
        float y75 = yFor(75);
        c.drawLine(cx - 22f, y75, cx + 22f, y75, mark);
        float y = yFor(value);
        fill.setColor(accent);
        r.set(cx - tw / 2, y, cx + tw / 2, bot);
        c.drawRoundRect(r, tw / 2, tw / 2, fill);
        c.drawCircle(cx, y, 17f, thumb);
        if (isFocused()) c.drawCircle(cx, y, 25f, ring);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Only a touch on the knob grabs the slider; anywhere else the swipe scrolls the
                // page, so scrolling past the sliders can't change them by accident.
                if (Math.abs(e.getY() - yFor(value)) > GRAB_RADIUS) return false;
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
                setPressed(false);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (listener != null) listener.onRelease(this);
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (!isEnabled()) break;
                setValueInternal(value + 1, true);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (!isEnabled()) break;
                setValueInternal(value - 1, true);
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
                && isEnabled() && listener != null) {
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
