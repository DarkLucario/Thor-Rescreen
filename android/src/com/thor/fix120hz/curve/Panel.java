package com.thor.fix120hz.curve;

import android.content.SharedPreferences;
import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * One curve and its undo history: the Top, the Bottom at 120 Hz, the Bottom at 60 Hz, or the software curve
 * of either screen. No Android UI and no panel access, just the numbers.
 *
 * The curve is the only setting. The sliders are handles on it: each shows the level of the line at one
 * point and moves that part of the line, so dragging the line moves the sliders too.
 *
 * Arrays hold red, green, blue back to back, each from black to white, in register values. Those rise
 * from black to white on both panels, but on the Top a LOWER value is brighter. "Levels" hide that, and
 * the panels' limits: 0 is the darkest and 100 the brightest a gray can be set to, at every point of
 * every curve. The sliders and the graph both use them.
 */
public final class Panel {
    /** Sliders in order: 0 all; 1-4 red low, mid, high, white; 5-8 green; 9-12 blue; 13 contrast. */
    public static final int ALL = 0, CONTRAST = 13;
    /** After those, on software only, the display chip's picture controls: brightness, contrast, color, hue, sharpness. */
    public static final int PICTURE = 14, SLIDERS = 19;
    private static final int[] PICTURE_FACTORY = {50, 50, 50, 50, 50};

    private static final int MAX_UNDO = 100;
    private static final int CONTRAST_FACTORY = 75;

    public final boolean top;
    /** The Bottom's curve for 60 Hz. It has its own history and starts from the factory curve. */
    public final boolean hz60;
    /**
     * The display chip's own curve for this screen, applied before the picture reaches the panel. It has the
     * Bottom's points and range on both screens. It can only take light away, so factory is its 100.
     */
    public final boolean software;
    /** A lower register value is brighter: the Top's panel curve. */
    public final boolean inverted;
    /** Points per color. */
    public final int points;
    /** Highest register value. */
    public final int max;
    public final int[] stock;
    /** The gray (0-255) each point controls. */
    public final int[] grays;
    /** The factory curve's level: 75 on a panel, 100 in software. */
    public final int factory;
    /** Each point's brightness at level 0 and level 100, where factory is 75 or 100. The same for all three colors. */
    private final double[] darkest, brightest;

    /** How far each point follows the Low, Mid, High and White sliders: four rows, one weight per point. */
    private final double[] weights;
    /** The point each of those sliders sits on. */
    public final int[] sliderPoints = new int[4];
    /**
     * How many of Low, Mid, High and White this panel has. The Top has no White: its points 18 and 19 changed
     * nothing visible in the tap test (docs/tapmaps), and can't go darker than factory anyway.
     */
    public final int bands;
    /** What Contrast does to Low, Mid, High and White, as powers of its factor. On the Top White follows High. */
    private final double[] contrastPower;

    /** How far Contrast goes for a factor of 2, above and below factory. At 0 Mid is nearly as bright as White. */
    private final double contrastUp = 50, contrastDown;

    private int[] curve;
    /** The picture controls, 0-100. Replaced, never changed in place. */
    private int[] picture = PICTURE_FACTORY;
    /** The curve before rounding to whole register values, so a slider keeps the exact number it was set to. */
    private double[] fine;
    /** The curve when the current slider move began, the slider, and the curve it left. */
    private double[] grabbed, moved;
    private int grabbedSlider = -1;
    private final ArrayDeque<State> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();

    public static Panel top() { return new Panel(true, false, false); }
    public static Panel bottom120() { return new Panel(false, false, false); }
    public static Panel bottom60() { return new Panel(false, true, false); }
    public static Panel software(boolean top) { return new Panel(top, false, true); }

    private Panel(boolean top, boolean hz60, boolean software) {
        this.top = top;
        this.hz60 = hz60;
        this.software = software;
        inverted = top && !software;
        points = inverted ? 20 : 34;
        bands = inverted ? 3 : 4;
        contrastPower = new double[]{-1, 0, 0.5, inverted ? 0.5 : 1};
        factory = software ? 100 : 75;
        max = inverted ? 2047 : 1023;
        stock = software ? threeTimes(NativeLib.softwareStock()) : NativeLib.stockCurves(inverted);
        grays = NativeLib.pointGrays(inverted);
        darkest = new double[points];
        brightest = new double[points];
        for (int i = 1; i < points; i++) {
            // The panel's highest value is its brightest on the Bottom, its darkest on the Top.
            double red = brightness(i, max), green = brightness(points + i, max), blue = brightness(2 * points + i, max);
            darkest[i] = inverted ? Math.max(red, Math.max(green, blue)) : 0;
            brightest[i] = inverted ? 100 : Math.min(100, Math.min(red, Math.min(green, blue)));
            // The Top's darkest points are so low that the smallest step is more than a third.
            if (inverted) brightest[i] = Math.max(100, brightness(i, stock[i] - 1));
        }
        weights = NativeLib.sliderWeights(inverted);
        for (int s = 0; s < 4; s++) while (weights[s * points + sliderPoints[s]] < 1) sliderPoints[s]++;
        double flat = 0.5;
        for (int c = 0; c < 3 && !inverted; c++) {
            flat = Math.max(flat, 1.12 * stock[c * points + sliderPoints[1]] / stock[c * points + sliderPoints[bands - 1]]);
        }
        contrastDown = CONTRAST_FACTORY / (Math.log(1 / flat) / Math.log(2));
        setDefault();
    }

    /** What a new install starts from: the 120 Hz fix, or factory for the other curves. */
    private void setDefault() {
        setCurve(stock);
        if (top || hz60 || software) return;
        int[] fix = NativeLib.fixSliders();
        for (int s = 1; s < fix.length; s++) {
            grabSlider(s);
            moveSlider(s, fix[s]);
        }
    }

    /** For messages. */
    public String title() { return software ? (top ? "Top software" : "Bottom software") : top ? "Top" : hz60 ? "Bottom 60 Hz" : "Bottom 120 Hz"; }

    /** What the panel gets. Don't change the array; use setCurve. */
    public int[] curve() { return curve; }

    public int[] picture() { return picture; }

    public boolean isStock() { return Arrays.equals(curve, stock) && Arrays.equals(picture, PICTURE_FACTORY); }

    public void reset() {
        setCurve(stock);
        picture = PICTURE_FACTORY;
    }

    /** What the display chip gets for a software curve: 102 numbers, and 5 for the picture controls. */
    public int[] softwareValues(int[] ofCurve) {
        int[] out = Arrays.copyOf(ofCurve, ofCurve.length + picture.length);
        System.arraycopy(picture, 0, out, ofCurve.length, picture.length);
        return out;
    }

    /** From a saved profile. Early ones have no picture controls. */
    public void setSoftwareValues(int[] values) {
        setCurve(Arrays.copyOf(values, 3 * points));
        picture = values.length == 3 * points ? PICTURE_FACTORY : Arrays.copyOfRange(values, 3 * points, values.length);
    }

    /** Replaces the curve. Software can't go above factory, whatever a file says. */
    public void setCurve(int[] newCurve) {
        curve = newCurve.clone();
        for (int i = 0; i < curve.length && software; i++) curve[i] = Math.min(curve[i], stock[i]);
        fine = toDoubles(curve);
    }

    // ------------------------------------------------------------------ sliders

    /** Where every slider stands for the current curve. */
    public int[] sliders() { return sliders(fine, picture); }

    /** Where every slider stands for the factory curve. */
    public int[] stockSliders() { return sliders(toDoubles(stock), PICTURE_FACTORY); }

    private int[] sliders(double[] values, int[] picture) {
        int[] out = new int[SLIDERS];
        System.arraycopy(picture, 0, out, PICTURE, picture.length);
        for (int s = 0; s < PICTURE; s++) out[s] = (int) Math.round(slider(s, values));
        return out;
    }

    /** What a slider shows at factory. */
    public int factoryValue(int slider) { return slider >= PICTURE ? PICTURE_FACTORY[slider - PICTURE] : slider == CONTRAST ? CONTRAST_FACTORY : factory; }

    /** One slider, 0-100, not rounded. */
    private double slider(int slider, double[] values) { return Math.max(0, Math.min(100, position(slider, values))); }

    /**
     * A color slider is the level of its line at its point. All is the average of those. Contrast compares the
     * brightest band with Mid. The Top has no White, so there that is High, which moves half as far.
     */
    private double position(int slider, double[] values) {
        if (slider == CONTRAST) {
            double ratio = average(bands - 1, values) / average(1, values);
            double doubled = Math.log(ratio) / Math.log(2) / contrastPower[bands - 1];
            return CONTRAST_FACTORY + doubled * (doubled < 0 ? contrastDown : contrastUp);
        }
        if (slider != ALL) return sliderLevel((slider - 1) / 4, (slider - 1) % 4, values);
        double sum = 0;
        for (int b = 0; b < bands; b++) sum += average(b, values);
        return sum / bands;
    }

    /** What All and Contrast take a black point for: scaling 0 would leave it at 0. */
    private static final double BLACK = 0.01;

    private double sliderLevel(int color, int which, double[] values) {
        int i = color * points + sliderPoints[which];
        return level(i, values[i]);
    }

    /** Red, green and blue together at one slider's point. */
    private double average(int which, double[] values) {
        double sum = 0;
        for (int c = 0; c < 3; c++) sum += sliderLevel(c, which, values);
        return Math.max(BLACK, sum / 3);
    }

    /**
     * Call when a slider move begins. The whole move is worked out from here, so moving back undoes it. Several
     * moves of one slider in a row, such as D-pad presses, count as one, so they don't add up rounding or pushes.
     */
    public void grabSlider(int slider) {
        if (slider == grabbedSlider && fine == moved) return;
        grabbed = fine;
        grabbedSlider = slider;
    }

    /** False for the Top's points that changed nothing visible in the tap test (docs/tapmaps/tapmap_top.txt). */
    public boolean visible(int point) { return !inverted || point != 15 && point < 18; }

    /** Software has the picture controls instead of All and Contrast. The Top's panel has no White. */
    public boolean hasSlider(int slider) {
        if (slider >= PICTURE) return software;
        return slider == ALL || slider == CONTRAST ? !software : (slider - 1) % 4 < bands;
    }

    /**
     * Moves the grabbed curve so that a slider reaches a value from 0 to 100. Details drawn into the line stay:
     * a color slider lifts or lowers its part of the line, fading out towards the next slider's point. All
     * scales the whole curve. Contrast scales Low by 1/k, High by sqrt(k) and White by k. What would pass 100
     * stops there under All, and under Contrast the whole curve is lowered to fit, which keeps the ratio.
     */
    public void moveSlider(int slider, double value) {
        if (slider >= PICTURE) {
            picture = picture.clone();
            picture[slider - PICTURE] = (int) Math.max(0, Math.min(100, value));
            return;
        }
        double[] v = slid(slider, grabbed, Math.max(0, Math.min(100, value)));
        fine = moved = v;
        curve = new int[v.length];
        for (int i = 0; i < v.length; i++) curve[i] = (int) Math.round(v[i]);
    }

    /** The curve with one slider moved to a value, unrounded. */
    private double[] slid(int slider, double[] start, double value) {
        double[] v = start.clone();
        double from = position(slider, start);
        if (value == from) return v;
        if (slider == ALL) return scaled(start, allScale(start, value));
        if (slider == CONTRAST) return contrasted(start, value);
        int offset = (slider - 1) / 4 * points, band = (slider - 1) % 4;
        for (int point = 1; point < points; point++) {
            double weight = weights[band * points + point];
            if (weight == 0) continue; // out of this slider's reach: leave it exactly as it is
            v[offset + point] = exactValue(offset + point, level(offset + point, v[offset + point]) + weight * (value - from));
        }
        // The slider's own point gets where it was put, pushing others along as a drag on the line does.
        keepRising(v, offset, sliderPoints[band]);
        return v;
    }

    /** The curve with each band's levels multiplied by its scale. */
    private double[] scaled(double[] start, double... scale) {
        double[] v = start.clone();
        for (int i = 0; i < v.length; i++) {
            int point = i % points;
            if (point == 0) continue;
            double factor = 0;
            for (int b = 0; b < 4; b++) factor += weights[b * points + point] * scale[scale.length == 1 ? 0 : b];
            v[i] = exactValue(i, Math.max(BLACK, level(i, v[i])) * factor);
        }
        for (int c = 0; c < 3; c++) riseBetweenSliders(v, c * points);
        return v;
    }

    /** The curve with Contrast at a value. Searched for, because colors that run into each other bend the curve. */
    private double[] contrasted(double[] start, double value) {
        double low = -8, high = 8;
        for (int n = 0; n < 40; n++) {
            double middle = (low + high) / 2;
            if (position(CONTRAST, scaled(start, contrastScale(start, Math.pow(2, middle)))) < value) low = middle; else high = middle;
        }
        return scaled(start, contrastScale(start, Math.pow(2, high)));
    }

    /** The factor that brings the average of the color sliders to a value, with none of them above 100. */
    private double allScale(double[] values, double average) {
        double low = 0, high = 100 / BLACK;
        for (int n = 0; n < 60; n++) {
            double k = (low + high) / 2, sum = 0;
            for (int c = 0; c < 3; c++) {
                for (int b = 0; b < bands; b++) sum += Math.min(100, k * Math.max(BLACK, sliderLevel(c, b, values)));
            }
            if (sum / (3 * bands) < average) low = k; else high = k;
        }
        return high;
    }

    /** The factor for each band: contrast k times as strong, and all of it lowered if one would pass 100. */
    private double[] contrastScale(double[] values, double k) {
        double[] scale = new double[4];
        double highest = 100;
        for (int b = 0; b < 4; b++) {
            scale[b] = Math.pow(k, contrastPower[b]);
            for (int c = 0; c < 3 && b < bands; c++) highest = Math.max(highest, scale[b] * sliderLevel(c, b, values));
        }
        for (int b = 0; b < 4; b++) scale[b] *= 100 / highest;
        return scale;
    }

    // ------------------------------------------------------------------ levels

    /** A panel value's share of the factory brightness, where factory is 75 or 100. */
    private double brightness(int i, double value) {
        return inverted ? (double) factory * stock[i] / Math.max(value, 0.5) : (double) factory * value / stock[i];
    }

    /**
     * The value at array index i as a level. From factory it runs evenly down to 0 at the panel's darkest and
     * up to 100 at a third brighter, or at the panel's brightest if that comes first. Curves from older
     * versions can be above 100.
     */
    public double level(int i, double value) {
        if (stock[i] <= 0 || value == stock[i]) return factory;
        double share = brightness(i, value);
        int point = i % points;
        if (share < factory) return Math.max(0, factory * (share - darkest[point]) / (factory - darkest[point]));
        return software ? share : factory + (100 - factory) * (share - factory) / (brightest[point] - factory);
    }

    /** A level back to a panel value. */
    public int value(int i, double level) { return (int) Math.round(exactValue(i, level)); }

    private double exactValue(int i, double level) {
        level = Math.max(0, Math.min(100, level));
        if (stock[i] <= 0 || level == factory) return stock[i];
        int point = i % points;
        double share = level < factory ? darkest[point] + (factory - darkest[point]) * level / factory
            : factory + (brightest[point] - factory) * (level - factory) / (100 - factory);
        double v = inverted ? factory * stock[i] / Math.max(share, 1e-3) : stock[i] * share / factory;
        return Math.max(0, Math.min(max, v));
    }

    public float[] levels(int[] values) {
        float[] out = new float[values.length];
        for (int i = 0; i < out.length; i++) out[i] = (float) level(i, values[i]);
        return out;
    }

    // ------------------------------------------------------------------ edits

    /** Moves one point of one color (or all three, by the same ratio) to a level. Point 0, black, never moves. */
    public void movePoint(int color, int point, double level, boolean allColors) {
        double[] d = toDoubles(curve);
        int moved = color * points + point;
        double ratio = level / Math.max(BLACK, level(moved, d[moved]));
        for (int c = 0; c < 3; c++) {
            if (c != color && !allColors) continue;
            int i = c * points + point;
            d[i] = value(i, c == color ? level : Math.max(BLACK, level(i, d[i])) * ratio);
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
    public double nextLevel(int color, int point, int step) {
        int i = color * points + point;
        int v = curve[i];
        double level = level(i, v) + step;
        // Near black one level can be less than one panel step; always move by at least a step.
        if (value(i, level) == v) level = level(i, Math.max(0, Math.min(max, v + (inverted ? -1 : 1) * Integer.signum(step))));
        return level;
    }

    /**
     * Gray calibration: a patch of this gray looked neutral with the given tint (red, green, blue, in gray
     * steps), so each color gets strength (0-1) of the change that makes the plain gray look like it. That
     * fades out towards the grays below and above, which have calibrations of their own.
     */
    int[] tinted(int[] from, int below, int gray, int above, int[] tint, double strength) {
        int[] out = from.clone();
        for (int point = 1; point < points; point++) {
            int g = grays[point], end = g < gray ? below : above;
            double w = g == gray ? 1 : Math.max(0, (g - end) / (double) (gray - end));
            if (w == 0) continue;
            double[] v = new double[3];
            double over = 1;
            for (int c = 0; c < 3; c++) {
                int i = c * points + point;
                // Panel values follow the light, software ones the gray.
                double power = (software ? 1 : inverted ? -2.2 : 2.2) * strength * w;
                v[c] = from[i] * Math.pow(Math.max(1, gray + tint[c]) / (double) gray, power);
                over = Math.max(over, v[c] / (software ? stock[i] : max));
            }
            // Where one color is at its limit, the other two move the other way instead.
            for (int c = 0; c < 3; c++) out[c * points + point] = (int) Math.round(Math.max(0, Math.min(max, v[c] / over)));
        }
        for (int i = 0; i < out.length; i++) if (i % points > 1) out[i] = Math.max(out[i], out[i - 1]);
        return out;
    }

    /** Keeps a line rising from black: points the moved point passes are pushed along with it. */
    private void keepRising(double[] d, int offset, int moved) {
        for (int i = moved + 1; i < points; i++) d[offset + i] = Math.max(d[offset + i], d[offset + i - 1]);
        for (int i = moved - 1; i >= 1; i--) d[offset + i] = Math.min(d[offset + i], d[offset + i + 1]);
    }

    /**
     * Keeps a line rising from black without moving the points the sliders sit on: the ones between them give
     * way. Only if the sliders' own points cross do those move too.
     */
    private void riseBetweenSliders(double[] v, int offset) {
        // Contrast can bring Low or High past its neighbors: Mid and the brightest band decide.
        int low = offset + sliderPoints[0], mid = offset + sliderPoints[1], last = offset + sliderPoints[bands - 1];
        if (v[mid] > v[last]) {
            makeRising(v, offset + 1, points - 1);
            return;
        }
        v[low] = Math.min(v[low], v[mid]);
        for (int b = 2; b < bands; b++) v[offset + sliderPoints[b]] = Math.max(v[mid], Math.min(v[last], v[offset + sliderPoints[b]]));
        for (int b = 0; b <= bands; b++) {
            int from = b == 0 ? 0 : sliderPoints[b - 1], to = b == bands ? points : sliderPoints[b];
            double least = b == 0 ? 0 : v[offset + from], most = b == bands ? max : v[offset + to];
            for (int i = from + 1; i < to; i++) v[offset + i] = Math.max(least, Math.min(most, v[offset + i]));
            makeRising(v, offset + from + 1, to - from - 1);
        }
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
        final int[] picture = Panel.this.picture;

        /** Nothing the user can see would change. */
        boolean isCurrent() {
            return Arrays.equals(curve, Panel.this.curve) && Arrays.equals(sliders(fine, picture), sliders());
        }

        void restore() {
            Panel.this.curve = curve;
            Panel.this.fine = fine;
            Panel.this.picture = picture;
        }
    }

    /** Call before a change to the curve. */
    public void pushUndo() {
        undo.push(new State());
        while (undo.size() > MAX_UNDO) undo.removeLast();
        redo.clear();
    }

    /** False when there is nothing to undo. */
    public boolean undo() { return step(undo, redo); }
    public boolean redo() { return step(redo, undo); }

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

    private String key(String name) { return name + (software ? (top ? "_top_software" : "_bottom_software") : top ? "_top" : hz60 ? "_bottom60" : "_bottom"); }

    public void save(SharedPreferences.Editor e) {
        e.putString(key("exact"), join(toDoubles(curve), true)).putString(key("fine"), join(fine, false));
        if (software) e.putString(key("picture"), join(toDoubles(picture), true));
    }

    /** Bad or missing data leaves the defaults. */
    public void load(SharedPreferences p) {
        int[] savedPicture = splitInts(p.getString(key("picture"), null), PICTURE_FACTORY.length, 100);
        picture = savedPicture == null ? PICTURE_FACTORY : savedPicture;
        int[] saved = splitInts(p.getString(key("exact"), null), 3 * points, max);
        if (saved == null) saved = oldSliderCurve(p);
        if (saved == null) {
            setDefault();
            return;
        }
        setCurve(saved);
        // The rounded curve is what the panel got, so it wins if an older version changed only that.
        double[] exact = split(p.getString(key("fine"), null), 3 * points, max);
        if (exact == null) return;
        for (int i = 0; i < exact.length; i++) if (Math.round(exact[i]) != saved[i]) return;
        fine = exact;
    }

    /** The curve of early versions, which saved only slider values. Null if there are none. */
    private int[] oldSliderCurve(SharedPreferences p) {
        int[] s = splitInts(p.getString(key("vals"), null), 13, 100);
        if (s == null) return null;
        double[] f = new double[s.length];
        for (int i = 0; i < f.length; i++) f[i] = Math.max(1, s[i]) / 75.0;
        double k = Math.pow(2, (Math.max(1, Math.min(100, p.getInt(key("contrast"), 75))) - 75) / 50.0);
        for (int low = 1; low < f.length; low += 4) {
            f[low] /= k;
            f[low + 2] *= Math.sqrt(k);
            f[low + 3] *= k;
        }
        return NativeLib.sliderCurves(top, f);
    }

    private static int[] threeTimes(int[] color) {
        int[] out = new int[3 * color.length];
        for (int i = 0; i < out.length; i++) out[i] = color[i % color.length];
        return out;
    }

    private static double[] toDoubles(int[] v) {
        double[] out = new double[v.length];
        for (int i = 0; i < v.length; i++) out[i] = v[i];
        return out;
    }

    /** "1,2,3" */
    private static String join(double[] v, boolean whole) {
        StringBuilder b = new StringBuilder();
        for (double x : v) b.append(b.length() == 0 ? "" : ",").append(whole ? String.valueOf((int) x) : String.valueOf(x));
        return b.toString();
    }

    /** Null unless text holds exactly count numbers, all within 0..max. */
    private static double[] split(String text, int count, double max) {
        if (text == null) return null;
        String[] parts = text.split(",");
        if (parts.length != count) return null;
        double[] out = new double[count];
        try {
            for (int i = 0; i < count; i++) {
                out[i] = Double.parseDouble(parts[i]);
                if (!(out[i] >= 0 && out[i] <= max)) return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    /** The same for whole numbers. */
    private static int[] splitInts(String text, int count, int max) {
        double[] v = split(text, count, max);
        if (v == null) return null;
        int[] out = new int[count];
        for (int i = 0; i < count; i++) if ((out[i] = (int) v[i]) != v[i]) return null;
        return out;
    }
}
