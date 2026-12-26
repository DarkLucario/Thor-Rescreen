package com.thor.fix120hz.curve;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Gray calibration without its screen. For a few grays it offers 9 patches, each tinted a little differently
 * (left to right: more magenta to more green; top to bottom: warmer to cooler). Picking the most neutral one
 * corrects the curve around that gray, up to its neighbors in GRAYS, so the picked tint is cancelled. Picking
 * the middle patch means "this is neutral": the steps get finer, then it goes on to the next gray.
 */
public final class Calibration {
    public static final int PATCHES = 9;
    private static final int MIDDLE = 4;
    private static final int[] GRAYS = {24, 64, 128, 200};
    private static final String[] NAMES = {"Near black", "Dark gray", "Mid gray", "Light gray"};
    /** Patch tint per round, as a fraction of the gray: coarse, then finer. */
    private static final double[] STEPS = {0.08, 0.035, 0.015};
    private static final int MAX_PICKS_PER_LEVEL = 10;
    /** Each pick corrects this share of the picked tint, so it closes in without overshooting. */
    private static final double STRENGTH = 0.7;

    private final Panel panel;
    private int[] curve;
    private int level = 0, round = 0, picks = 0;
    /** Every curve of this round. Where the panel's steps are coarse, picks can go back and forth between two. */
    private final List<int[]> tried = new ArrayList<>();

    public Calibration(Panel panel) {
        this.panel = panel;
        curve = panel.curve();
    }

    /** The corrected curve. Every pick makes a new array. */
    public int[] curve() { return curve; }

    public boolean finished() { return level == GRAYS.length; }

    public int gray() { return finished() ? 128 : GRAYS[level]; }

    public String title() {
        return finished() ? "All levels done" : "Level " + (level + 1) + " of " + GRAYS.length + ": " + NAMES[level]
            + " (gray " + gray() + ")   round " + (round + 1) + " of " + STEPS.length;
    }

    /** A patch's red, green and blue, 0-255. When finished all are plain gray. */
    public int[] patch(int index) {
        int[] rgb = finished() ? new int[3] : tint(index);
        for (int c = 0; c < 3; c++) rgb[c] = Math.max(0, Math.min(255, gray() + rgb[c]));
        return rgb;
    }

    private int[] tint(int index) {
        int step = Math.max(1, (int) Math.round(gray() * STEPS[round]));
        int green = (index % 3 - 1) * step, blue = (index / 3 - 1) * step;
        return new int[]{-blue, green, blue};
    }

    /** False if the pick moved on to the next level only because this one never settled. */
    public boolean pick(int index) {
        if (finished()) return true;
        if (index == MIDDLE) {
            finer();
            return true;
        }
        int below = level == 0 ? Integer.MIN_VALUE / 2 : GRAYS[level - 1];
        int above = level == GRAYS.length - 1 ? Integer.MAX_VALUE / 2 : GRAYS[level + 1];
        tried.add(curve);
        curve = panel.tinted(curve, below, gray(), above, tint(index), STRENGTH);
        for (int[] old : tried) {
            if (!Arrays.equals(old, curve)) continue;
            finer(); // as neutral as this panel gets at these steps
            return true;
        }
        if (++picks < MAX_PICKS_PER_LEVEL) return true;
        next();
        return false;
    }

    private void finer() {
        picks = 0;
        tried.clear();
        if (++round == STEPS.length) next();
    }

    public void next() { goTo(Math.min(GRAYS.length, level + 1)); }

    public void previous() { goTo(Math.max(0, level - 1)); }

    private void goTo(int newLevel) {
        level = newLevel;
        round = picks = 0;
        tried.clear();
    }
}
