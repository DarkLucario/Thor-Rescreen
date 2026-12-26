package com.thor.fix120hz;

import android.content.SharedPreferences;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * One curve and its undo history: the Top, the Bottom at 120 Hz, or the Bottom at 60 Hz. No Android UI
 * and no panel access, just the numbers.
 *
 * The curve is the only setting. The sliders are handles on it: each shows the level of the line at one
 * point and moves that part of the line, so dragging the line moves the sliders too.
 *
 * Arrays hold red, green, blue back to back, each from black to white, in register values. Those rise
 * from black to white on both panels, but on the Top a LOWER value is brighter. "Levels" hide that:
 * 75 = factory and up = brighter on both, the same scale as the sliders.
 */
final class Panel {
    /** The factory curve's level, and every slider's value there. */
    static final int NEUTRAL = 75;
    /** Sliders in order: 0 all; 1-4 red low, mid, high, white; 5-8 green; 9-12 blue; 13 contrast. */
    static final int ALL = 0, CONTRAST = 13, SLIDERS = 14;
    static final String KEY_SLIDER_SCALE = "slider_scale";

    /** The 120 Hz fix as slider values 0-12: the Bottom's starting point, which removes the green tint of RAM bypass mode. */
    private static final int[] BOTTOM_FIX = {
        75,
        44, 48, 51, 51,
        29, 40, 50, 51,
        36, 44, 51, 52
    };
    private static final int MAX_UNDO = 100;

    final boolean top;
    /** The Bottom's curve for 60 Hz. It has its own history and starts from the factory curve. */
    final boolean hz60;
    /** Points per color. */
    final int points;
    /** Highest register value. */
    final int max;
    final int[] stock;
    /** The gray (0-255) each point controls. */
    final int[] grays;
    /** The level range the panel can reach at each point, for whichever color reaches furthest. */
    final float[] lowest, highest;

    /** How far each point follows the Low, Mid, High and White sliders: four rows, one weight per point. */
    private final double[] weights;
    /** The point each of those sliders sits on. */
    final int[] sliderPoints = new int[4];

    private int[] curve;
    /** The curve before rounding to whole register values, so a slider keeps the exact number it was set to. */
    private double[] fine;
    /** The curve when the current slider move began. */
    private double[] grabbed;
    private final ArrayDeque<State> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();

    static Panel top() { return new Panel(true, false); }
    static Panel bottom120() { return new Panel(false, false); }
    static Panel bottom60() { return new Panel(false, true); }

    private Panel(boolean top, boolean hz60) {
        this.top = top;
        this.hz60 = hz60;
        points = top ? 20 : 34;
        max = top ? 2047 : 1023;
        stock = NativeLib.stockCurves(top);
        grays = NativeLib.pointGrays(top);
        lowest = new float[points];
        highest = new float[points];
        Arrays.fill(top ? highest : lowest, top ? Float.MAX_VALUE : 0f);
        for (int i = 0; i < points; i++) {
            double red = level(i, max), green = level(points + i, max), blue = level(2 * points + i, max);
            if (top) lowest[i] = (float) Math.min(red, Math.min(green, blue));
            else highest[i] = (float) Math.max(red, Math.max(green, blue));
        }
        weights = NativeLib.sliderWeights(top);
        for (int s = 0; s < 4; s++) while (weights[s * points + sliderPoints[s]] < 1) sliderPoints[s]++;
        setDefault();
    }

    /** What a new install starts from: the 120 Hz fix, or factory for the other curves. */
    private void setDefault() {
        setCurve(stock.clone());
        if (top || hz60) return;
        for (int s = 1; s < BOTTOM_FIX.length; s++) {
            grabSlider();
            moveSlider(s, BOTTOM_FIX[s]);
        }
    }

    /** For messages. */
    String title() { return top ? "Top" : hz60 ? "Bottom 60 Hz" : "Bottom 120 Hz"; }

    /** What the panel gets. Don't change the array; use setCurve. */
    int[] curve() { return curve; }

    /** Replaces the curve. */
    void setCurve(int[] newCurve) {
        curve = newCurve;
        fine = toDoubles(newCurve);
    }

    // ------------------------------------------------------------------ sliders

    /** Where every slider stands for the current curve. */
    int[] sliders() { return sliders(fine); }

    /** Where every slider stands for the factory curve. */
    int[] stockSliders() { return sliders(toDoubles(stock)); }

    private int[] sliders(double[] values) {
        int[] out = new int[SLIDERS];
        for (int s = 0; s < SLIDERS; s++) out[s] = (int) Math.round(slider(s, values));
        return out;
    }

    /**
     * One slider, 1-100, unrounded. A color slider is the level of its line at its point. All is the average
     * of those twelve. Contrast compares White with Mid: 50 up is twice the factory ratio, 50 down half.
     */
    private double slider(int slider, double[] values) {
        double level;
        if (slider == CONTRAST) level = NEUTRAL + 50 * Math.log(average(3, values) / average(1, values)) / Math.log(2);
        else if (slider != ALL) level = sliderLevel((slider - 1) / 4, (slider - 1) % 4, values);
        else level = (average(0, values) + average(1, values) + average(2, values) + average(3, values)) / 4;
        return Math.max(1, Math.min(100, level));
    }

    private double sliderLevel(int color, int which, double[] values) {
        int i = color * points + sliderPoints[which];
        return level(i, values[i]);
    }

    /** Red, green and blue together at one slider's point. */
    private double average(int which, double[] values) {
        double sum = 0;
        for (int c = 0; c < 3; c++) sum += sliderLevel(c, which, values);
        return Math.max(1e-3, sum / 3);
    }

    /** Call when a slider move begins. The whole move is worked out from here, so moving back undoes it. */
    void grabSlider() { grabbed = fine.clone(); }

    /**
     * Moves the grabbed curve so that a slider reaches a value, as far as the panel can. Details drawn into
     * the line stay: a color slider lifts or lowers its part of the line, fading out towards the next
     * slider's point. All scales the whole curve. Contrast scales Low by 1/k, High by sqrt(k) and White by k.
     */
    void moveSlider(int slider, double value) {
        double from = slider(slider, grabbed);
        double k = Math.pow(2, (value - from) / 50);
        double[] scale = {1 / k, 1, Math.sqrt(k), k};
        double[] v = grabbed.clone();
        int color = slider == ALL || slider == CONTRAST ? -1 : (slider - 1) / 4;
        for (int c = 0; c < 3; c++) {
            if (color >= 0 && c != color) continue;
            for (int point = 1; point < points; point++) {
                int i = c * points + point;
                double level = level(i, v[i]);
                if (slider == ALL) {
                    level *= value / from;
                } else if (slider == CONTRAST) {
                    double factor = 0;
                    for (int s = 0; s < 4; s++) factor += weights[s * points + point] * scale[s];
                    level *= factor;
                } else {
                    double weight = weights[(slider - 1) % 4 * points + point];
                    if (weight == 0) continue; // out of this slider's reach: leave it exactly as it is
                    level += weight * (value - from);
                }
                v[i] = exactValue(i, level);
            }
            // A color slider's own point gets where it was put, pushing others along as a drag on the line does.
            if (color >= 0) keepRising(v, c * points, sliderPoints[(slider - 1) % 4]);
            else makeRising(v, c * points + 1, points - 1);
        }
        fine = v;
        curve = new int[v.length];
        for (int i = 0; i < v.length; i++) curve[i] = (int) Math.round(v[i]);
    }

    // ------------------------------------------------------------------ levels

    /** A panel value at array index i as a level: 75 x its brightness share of factory. */
    double level(int i, double value) {
        if (stock[i] <= 0) return 75;
        return top ? 75.0 * stock[i] / Math.max(value, 0.5) : 75.0 * value / stock[i];
    }

    /** A level back to a panel value, held to what the panel can do. */
    int value(int i, double level) { return (int) Math.round(exactValue(i, level)); }

    private double exactValue(int i, double level) {
        double v = top ? stock[i] * 75.0 / Math.max(level, 1e-3) : stock[i] * level / 75.0;
        return Math.max(0, Math.min(max, v));
    }

    float[] levels(int[] values) {
        float[] out = new float[values.length];
        for (int i = 0; i < out.length; i++) out[i] = (float) level(i, values[i]);
        return out;
    }

    // ------------------------------------------------------------------ edits

    /** Moves one point of one color (or all three, by the same ratio) to a level. Black (point 0) never moves. */
    void movePoint(int color, int point, double level, boolean allColors) {
        double[] d = toDoubles(curve);
        int moved = color * points + point;
        double ratio = level / Math.max(1e-3, level(moved, d[moved]));
        for (int c = 0; c < 3; c++) {
            if (c != color && !allColors) continue;
            int i = c * points + point;
            d[i] = value(i, c == color ? level : level(i, d[i]) * ratio);
            keepRising(d, c * points, point);
        }
        double[] f = fine.clone();
        int[] whole = new int[d.length];
        for (int i = 0; i < d.length; i++) {
            whole[i] = (int) d[i]; // these are whole numbers already
            if (whole[i] != curve[i]) f[i] = d[i];
        }
        curve = whole;
        fine = f;
    }

    /** The level one step up or down from a point's current one. */
    double nextLevel(int color, int point, int step) {
        int i = color * points + point;
        int v = curve[i];
        double level = level(i, v) + step;
        // Near black one level can be less than one panel step; always move by at least a step.
        if (value(i, level) == v) level = level(i, Math.max(1, Math.min(max, v + (top ? -step : step))));
        return level;
    }

    /** Keeps a line rising from black: points the moved point passes are pushed along with it. */
    private void keepRising(double[] d, int offset, int moved) {
        for (int i = moved + 1; i < points; i++) d[offset + i] = Math.max(d[offset + i], d[offset + i - 1]);
        for (int i = moved - 1; i >= 1; i--) d[offset + i] = Math.min(d[offset + i], d[offset + i + 1]);
    }

    /** Closest rising curve, as make_rising in sliders.rs: points that would cross meet at their average. */
    private static void makeRising(double[] v, int offset, int n) {
        double[] mean = new double[n];
        int[] size = new int[n];
        int b = 0;
        for (int i = 0; i < n; i++) {
            mean[b] = v[offset + i];
            size[b++] = 1;
            while (b > 1 && mean[b - 2] > mean[b - 1]) {
                mean[b - 2] = (mean[b - 2] * size[b - 2] + mean[b - 1] * size[b - 1]) / (size[b - 2] + size[b - 1]);
                size[b - 2] += size[b - 1];
                b--;
            }
        }
        for (int j = 0, i = 0; j < b; j++) for (int k = 0; k < size[j]; k++) v[offset + i++] = mean[j];
    }

    // ------------------------------------------------------------------ undo

    /** What Undo brings back. */
    private final class State {
        // Edits replace these arrays and never change them, so there is no need to copy.
        final int[] curve = Panel.this.curve;
        final double[] fine = Panel.this.fine;

        /** Nothing the user can see would change. */
        boolean isCurrent() {
            return Arrays.equals(curve, Panel.this.curve) && Arrays.equals(sliders(fine), sliders());
        }

        void restore() {
            Panel.this.curve = curve;
            Panel.this.fine = fine;
        }
    }

    /** Call before a change to the curve. */
    void pushUndo() {
        undo.push(new State());
        while (undo.size() > MAX_UNDO) undo.removeLast();
        redo.clear();
    }

    /** False when there is nothing to undo. */
    boolean undo() { return step(undo, redo); }
    boolean redo() { return step(redo, undo); }

    private boolean step(ArrayDeque<State> from, ArrayDeque<State> to) {
        while (!from.isEmpty()) {
            State s = from.pop();
            if (s.isCurrent()) continue; // a grab that moved nothing
            to.push(new State());
            s.restore();
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ saved state (through Prefs)

    private String key(String name) { return name + (top ? "_top" : hz60 ? "_bottom60" : "_bottom"); }

    void save(SharedPreferences.Editor e) {
        e.putString(key("exact"), join(curve)).putString(key("fine"), join(fine));
    }

    /** Bad or missing data leaves the defaults. */
    void load(SharedPreferences p) {
        int[] saved = splitInts(p.getString(key("exact"), null), 3 * points, 0, max);
        if (saved == null) saved = oldSliderCurve(p);
        if (saved == null) {
            setDefault();
            return;
        }
        setCurve(saved);
        // The rounded curve is what the panel got, so it wins if an older version changed only that.
        double[] exact = splitDoubles(p.getString(key("fine"), null), 3 * points);
        if (exact == null) return;
        for (int i = 0; i < exact.length; i++) if (Math.round(exact[i]) != saved[i]) return;
        fine = exact;
    }

    /** The curve of early versions, which saved only slider values. Null if there are none. */
    private int[] oldSliderCurve(SharedPreferences p) {
        int[] s = splitInts(p.getString(key("vals"), null), BOTTOM_FIX.length, 1, 100);
        if (s == null) return null;
        // A short-lived test build saved Bottom values relative to the 120 Hz fix.
        boolean fromFix = !top && !hz60 && p.getInt(KEY_SLIDER_SCALE, 1) == 2;
        double[] f = new double[s.length];
        for (int i = 0; i < f.length; i++) f[i] = (fromFix ? s[i] * BOTTOM_FIX[i] / 75.0 : s[i]) / 75.0;
        double k = Math.pow(2, (Math.max(1, Math.min(100, p.getInt(key("contrast"), NEUTRAL))) - NEUTRAL) / 50.0);
        for (int low = 1; low < f.length; low += 4) {
            f[low] /= k;
            f[low + 2] *= Math.sqrt(k);
            f[low + 3] *= k;
        }
        return NativeLib.sliderCurves(top, f);
    }

    private static double[] toDoubles(int[] v) {
        double[] out = new double[v.length];
        for (int i = 0; i < v.length; i++) out[i] = v[i];
        return out;
    }

    private static String join(int[] v) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length; i++) b.append(i == 0 ? "" : ",").append(v[i]);
        return b.toString();
    }

    private static String join(double[] v) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length; i++) b.append(i == 0 ? "" : ",").append(v[i]);
        return b.toString();
    }

    /** Null unless text holds exactly count finite numbers >= 0 (whole numbers from older versions too). */
    private static double[] splitDoubles(String text, int count) {
        if (text == null) return null;
        String[] parts = text.split(",");
        if (parts.length != count) return null;
        double[] out = new double[count];
        try {
            for (int i = 0; i < count; i++) {
                out[i] = Double.parseDouble(parts[i]);
                if (!(out[i] >= 0) || Double.isInfinite(out[i])) return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    /** Null unless text holds exactly count numbers, all within min..max. */
    private static int[] splitInts(String text, int count, int min, int max) {
        if (text == null) return null;
        String[] parts = text.split(",");
        if (parts.length != count) return null;
        int[] out = new int[count];
        try {
            for (int i = 0; i < count; i++) {
                out[i] = Integer.parseInt(parts[i]);
                if (out[i] < min || out[i] > max) return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }
}
