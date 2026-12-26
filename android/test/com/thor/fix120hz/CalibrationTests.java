package com.thor.fix120hz;

import static com.thor.fix120hz.AppTests.allPanels;
import static com.thor.fix120hz.AppTests.check;
import static com.thor.fix120hz.AppTests.checkValid;

import com.thor.fix120hz.curve.Calibration;
import com.thor.fix120hz.curve.Panel;
import java.util.Random;

/** Gray calibration, with simulated screens and eyes. */
final class CalibrationTests {
    /**
     * Whole calibrations, with an eye that always finds the most neutral patch and a screen that is off by up to
     * 12% per color. Afterwards the screen must look neutral at every calibrated gray.
     */
    static void testFullCalibration() {
        Random r = new Random(11);
        for (int run = 0; run < 60; run++) {
            Panel p = allPanels()[run % 5];
            p.setCurve(p.stock.clone());
            double[] off = {1 - r.nextDouble() * 0.12, 1 - r.nextDouble() * 0.12, 1 - r.nextDouble() * 0.12};
            Calibration steps = new Calibration(p);
            java.util.List<Integer> grays = new java.util.ArrayList<>();
            int picks = 0;
            while (!steps.finished()) {
                if (!grays.contains(steps.gray())) grays.add(steps.gray());
                int best = 4;
                for (int i = 0; i < Calibration.PATCHES; i++) {
                    if (tint(seen(p, steps.curve(), off, steps.patch(i))) < tint(seen(p, steps.curve(), off, steps.patch(best))) - 1e-9) best = i;
                }
                check(steps.pick(best), p.title() + " never settled at gray " + steps.gray());
                check(++picks < 100, "the calibration does not end");
            }
            int[] was = p.stock, now = steps.curve();
            for (int gray : grays) {
                int[] plain = {gray, gray, gray};
                double before = tint(seen(p, was, off, plain)), after = tint(seen(p, now, off, plain));
                // The finest patches are one or two gray steps apart, so that is as close as it can get.
                check(after < Math.max(0.03, 2.2 / gray), p.title() + " gray " + gray + " is still off by " + after + " (was " + before + ")");
            }
            for (int i = 0; i < now.length; i++) check(!p.software || now[i] <= p.stock[i], "calibration went above factory");
            p.setCurve(now);
            checkValid(p);
        }
    }

    /** How a patch looks, in gray steps per color, on a screen with this curve that shows each color off by a factor. */
    private static double[] seen(Panel p, int[] curve, double[] off, int[] patch) {
        double[] out = new double[3];
        for (int c = 0; c < 3; c++) {
            int k = 1;
            while (k < p.points - 1 && p.grays[k] < patch[c]) k++;
            double f = (patch[c] - p.grays[k - 1]) / (double) (p.grays[k] - p.grays[k - 1]), share = 0;
            for (int e = 0; e < 2; e++) {
                int i = c * p.points + k - 1 + e;
                double v = p.stock[i] == 0 ? 1 : p.inverted ? p.stock[i] / Math.max(1.0, curve[i]) : curve[i] / (double) p.stock[i];
                share += v * (e == 0 ? 1 - f : f);
            }
            out[c] = patch[c] * (p.software ? share : Math.pow(share, 1 / 2.2)) * off[c];
        }
        return out;
    }

    private static double tint(double[] rgb) {
        double high = Math.max(rgb[0], Math.max(rgb[1], rgb[2])), low = Math.min(rgb[0], Math.min(rgb[1], rgb[2]));
        return (high - low) / high;
    }
}
