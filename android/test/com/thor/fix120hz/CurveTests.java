package com.thor.fix120hz;

import static com.thor.fix120hz.AppTests.allPanels;
import static com.thor.fix120hz.AppTests.check;
import static com.thor.fix120hz.AppTests.checkValid;
import static com.thor.fix120hz.AppTests.panels;
import static com.thor.fix120hz.AppTests.prefs;
import static com.thor.fix120hz.AppTests.readyMade;
import static com.thor.fix120hz.AppTests.slide;
import static com.thor.fix120hz.AppTests.state;

import com.thor.fix120hz.curve.NativeLib;
import com.thor.fix120hz.curve.Panel;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** The curves and their sliders: Panel. */
final class CurveTests {
    static void testFactoryIsWhereTheTickIs() {
        for (Panel p : allPanels()) {
            check(p.factory == (p.software ? 100 : 75), "wrong factory level");
            p.setCurve(p.stock.clone());
            for (int s = 0; s < Panel.SLIDERS; s++) {
                if (!p.hasSlider(s)) continue;
                int tick = p.factoryValue(s);
                check(p.sliders()[s] == tick && p.stockSliders()[s] == tick, "slider " + s + " is not on its tick at factory");
                slide(p, s, tick);
                check(Arrays.equals(p.curve(), p.stock), "slider " + s + " on its tick changed the factory curve");
            }
            for (int i = 0; i < p.stock.length; i++) check(p.level(i, p.stock[i]) == p.factory, "factory is not level " + p.factory);
        }
    }

    /** From the factory curve the sliders do what they always did, the same as the desktop tuner's. */
    static void testSlidersMatchTheLibrary() {
        int[] want = {75, 44, 48, 51, 51, 29, 40, 50, 51, 36, 44, 51, 52};
        double[] factors = new double[13];
        for (int s = 0; s < 13; s++) factors[s] = want[s] / 75.0;
        Panel p = Panel.bottom120();
        check(Arrays.equals(p.curve(), NativeLib.sliderCurves(false, factors)), "the curves differ");
        int[] now = p.sliders();
        for (int s = 1; s < 13; s++) check(now[s] == want[s], "slider " + s + " shows " + now[s] + ", not " + want[s]);
    }

    /** The bug this replaced: dragging the line left the sliders where they were. */
    static void testDraggingTheLineMovesItsSlider() {
        for (Panel p : panels()) {
            p.setCurve(p.stock.clone());
            for (int c = 0; c < 3; c++) {
                for (int k = 0; k < p.bands; k++) {
                    int point = p.sliderPoints[k], i = c * p.points + point, s = 1 + 4 * c + k;
                    p.setCurve(p.stock.clone());
                    // The Top's darkest points are a few register steps from the brightest it can go.
                    p.movePoint(c, point, !p.top ? 60 : k == 0 ? 150 : 90, false);
                    int now = p.sliders()[s];
                    check(now != 75 && now == Math.round(Math.min(100, p.level(i, p.curve()[i]))),
                        p.title() + " slider " + s + " shows " + now + ", the point " + p.level(i, p.curve()[i]));
                    check(p.sliders()[Panel.ALL] != 75 || Math.abs(now - 75) < 7, "All ignored the line");
                }
            }
        }
    }

    /** A slider ends up where it is put, and the other sliders of its color stay put. */
    static void testEachSliderSetsItsOwnPart() {
        for (Panel p : panels()) {
            for (int s = 1; s <= 12; s++) {
                for (int value : p.top ? new int[]{77, 80} : new int[]{68, 72, 78}) {
                    p.setCurve(p.stock.clone());
                    slide(p, s, value);
                    int[] now = p.sliders();
                    for (int o = 1; o <= 12; o++) {
                        check(now[o] == (o == s ? value : 75), p.title() + ": slider " + s + " to " + value + " put " + o + " at " + now[o]);
                    }
                    for (int i = 0; i < p.stock.length; i++) {
                        check(i / p.points == (s - 1) / 4 || p.curve()[i] == p.stock[i], "another color moved");
                    }
                }
            }
            for (int value : new int[]{80, 90}) {
                p.setCurve(p.stock.clone());
                slide(p, Panel.ALL, value);
                check(p.sliders()[Panel.ALL] == value && p.sliders()[Panel.CONTRAST] == 75, "All to " + value);
            }
            p.setCurve(p.stock.clone());
            slide(p, Panel.CONTRAST, 80);
            check(p.sliders()[Panel.CONTRAST] == 80 && p.sliders()[2] == 75, "Contrast");
        }
    }

    /** One slider step always shows, even where a panel step is coarse. */
    static void testSlidersStepByOne() {
        for (Panel p : panels()) {
            for (int s = 0; s < Panel.PICTURE; s++) {
                for (int step : new int[]{1, -1}) {
                    p.setCurve(p.stock.clone());
                    if (!p.hasSlider(s)) continue;
                    for (int n = 1; n <= 4; n++) {
                        slide(p, s, 75 + step * n);
                        check(p.sliders()[s] == 75 + step * n, p.title() + " slider " + s + " stuck at " + p.sliders()[s]);
                    }
                }
            }
        }
    }

    /** Every slider of every curve goes all the way from 0 to 100, from the factory curve and from an edited one. */
    static void testEverySliderReaches0To100() {
        for (Panel p : allPanels()) {
            for (boolean edited : new boolean[]{false, true}) {
                for (int s = 0; s < Panel.SLIDERS; s++) {
                    if (!p.hasSlider(s)) continue;
                    p.setCurve(p.stock.clone());
                    if (edited) {
                        slide(p, 2, 60);
                        slide(p, 7, 65);
                        slide(p, 9, 72);
                        p.movePoint(0, p.sliderPoints[2] - 1, 70, false);
                    }
                    int[] before = p.curve().clone();
                    int start = p.sliders()[s];
                    for (int value = 0; value <= 100; value++) {
                        slide(p, s, value);
                        check(p.sliders()[s] == value, p.title() + " slider " + s + " to " + value + " shows " + p.sliders()[s]);
                        checkValid(p);
                    }
                    slide(p, s, start);
                    check(edited || Arrays.equals(p.curve(), before), p.title() + " slider " + s + " did not come back");
                }
            }
        }
        check(!Panel.top().hasSlider(4) && Panel.bottom120().hasSlider(4), "only the Top's panel has no White");
    }

    /** At 0 a gray is as dark as the panel can make it, at 100 as bright as it goes without a tint. */
    static void testTheEndsAreThePanelsEnds() {
        for (Panel p : allPanels()) {
            for (int point = 1; point < p.points; point++) {
                double most = p.software ? 1 : 4 / 3.0;
                for (int c = 0; c < 3 && !p.inverted; c++) most = Math.min(most, p.max / (double) p.stock[c * p.points + point]);
                for (int c = 0; c < 3; c++) {
                    int i = c * p.points + point, dark = p.value(i, 0), bright = p.value(i, 100);
                    check(dark == (p.inverted ? p.max : 0), p.title() + " point " + point + " at 0 is " + dark);
                    if (p.inverted) most = Math.max(4 / 3.0, p.stock[i] / (p.stock[i] - 1.0));
                    double share = p.inverted ? p.stock[i] / (double) bright : bright / (double) p.stock[i];
                    check(Math.abs(share - most) * bright < 1, p.title() + " point " + point + " at 100 is " + share + ", not " + most);
                }
            }
        }
    }

    /** All keeps the color balance while there is room: the 120 Hz fix must not turn green again. */
    static void testAllKeepsTheTint() {
        Panel p = Panel.bottom120();
        int[] was = p.sliders();
        slide(p, Panel.ALL, was[Panel.ALL] + 15);
        int[] now = p.sliders();
        double grew = (was[0] + 15.0) / was[0];
        for (int s = 1; s <= 12; s++) check(Math.abs(now[s] - was[s] * grew) < 1.5, "slider " + s + " went from " + was[s] + " to " + now[s]);
    }

    /** All and Contrast can be brought back from complete black. */
    static void testAllComesBackFromBlack() {
        for (Panel p : panels()) {
            p.setCurve(p.stock.clone());
            slide(p, Panel.ALL, 0);
            p.setCurve(p.curve().clone()); // as after a restart
            slide(p, Panel.ALL, 60);
            check(p.sliders()[Panel.ALL] == 60, p.title() + " stays at " + p.sliders()[Panel.ALL]);
            checkValid(p);
        }
    }

    /** Pressing the D-pad down and up again is one move there and back, even past a limit or through neighbors. */
    static void testDpadStepsComeBack() {
        for (Panel p : panels()) {
            for (int s = 0; s < Panel.SLIDERS; s++) {
                if (!p.hasSlider(s)) continue;
                for (int step : new int[]{-1, 1, -5, 5}) {
                    p.setCurve(p.stock.clone());
                    int start = p.sliders()[s], at = start;
                    for (int n = 0; n < 60; n++) {
                        p.pushUndo();
                        at = Math.max(0, Math.min(100, at + step));
                        slide(p, s, at);
                        check(p.sliders()[s] == at, p.title() + " slider " + s + " jumped to " + p.sliders()[s] + ", not " + at);
                    }
                    slide(p, s, start);
                    check(Arrays.equals(p.curve(), p.stock), p.title() + " slider " + s + " did not come back");
                }
            }
        }
    }

    /** Low on the Top used to round to no change for several steps in a row. */
    static void testTopLowSliderDoesSomething() {
        Panel p = Panel.top();
        for (int s : new int[]{1, 5, 9}) {
            for (int value = 50; value <= 98; value += 2) {
                slide(p, s, value);
                int[] before = p.curve().clone();
                slide(p, s, value + 2);
                check(!Arrays.equals(before, p.curve()), "Low " + value + " to " + (value + 2) + " sends the same curve");
            }
        }
    }

    static void testSlidersKeepDrawnDetails() {
        for (Panel p : panels()) {
            p.setCurve(p.stock.clone());
            int between = p.sliderPoints[1] - 3;
            p.movePoint(1, between, 79, false);
            int[] drawn = p.curve().clone();
            p.grabSlider(6);
            p.moveSlider(6, 85);
            check(!Arrays.equals(p.curve(), drawn), "the slider did nothing");
            p.moveSlider(6, 60);
            p.moveSlider(6, 75);
            check(Arrays.equals(p.curve(), drawn), "moving a slider and back lost the drawn detail");
        }
    }

    static void testBottomStartsWithThe120HzFix() throws Exception {
        Panel p = Panel.bottom120();
        check(Arrays.equals(p.curve(), NativeLib.parseScript(readyMade("apply_120hz_fix.sh"), false)),
            "the Bottom does not start with the curve in apply_120hz_fix.sh");
        check(!Arrays.equals(p.curve(), p.stock), "the fix is the factory curve");
    }

    static void testThe60HzCurveStartsFactoryAndIsSeparate() throws Exception {
        Panel hz60 = Panel.bottom60(), hz120 = Panel.bottom120();
        check(Arrays.equals(hz60.curve(), hz60.stock), "60 Hz does not start from the factory curve");
        check(Arrays.equals(hz60.curve(), NativeLib.parseScript(readyMade("restore_60hz.sh"), false)), "restore_60hz.sh differs");
        String before = state(hz120);
        slide(hz60, 0, 60);
        Map<String, Object> disk = new HashMap<>();
        hz60.save(prefs(disk).edit());
        hz120.load(prefs(disk));
        check(state(hz120).equals(before), "the 60 Hz curve changed the 120 Hz one");
        Panel again = Panel.bottom60();
        again.load(prefs(disk));
        check(state(again).equals(state(hz60)), "the 60 Hz curve was not kept");
    }

    /** Every point of every color, by touch and by D-pad: only that point's color and direction move. */
    static void testEveryPointMovesTheRightWay() {
        for (Panel p : panels()) {
            for (int c = 0; c < 3; c++) {
                for (int point = 1; point < p.points; point++) {
                    for (int step : new int[]{-1, 1}) {
                        p.setCurve(p.stock.clone());
                        int i = c * p.points + point;
                        int target = p.value(i, p.nextLevel(c, point, step));
                        p.movePoint(c, point, (float) p.nextLevel(c, point, step), false);
                        int v = p.curve()[i];
                        check(v == target, "point " + point + " did not land where asked");
                        boolean brighter = p.top ? v < p.stock[i] : v > p.stock[i];
                        check(v != p.stock[i] && brighter == (step > 0), p.title() + " point " + point + " went the wrong way");
                        for (int k = 0; k < p.stock.length; k++) {
                            check(k / p.points == c || p.curve()[k] == p.stock[k], "another color moved");
                        }
                        checkValid(p);
                    }
                }
            }
        }
    }

    static void testHigherIsBrighterOnBothPanels() {
        for (Panel p : panels()) {
            p.setCurve(p.stock.clone());
            int point = p.points / 2;
            p.movePoint(0, point, 60, false);
            check(p.level(point, p.curve()[point]) < 75, "level 60 is not darker");
            check(p.top == p.curve()[point] > p.stock[point], "wrong direction in register values");
        }
    }

    static void testUndoBringsBackSliders() {
        for (Panel p : panels()) {
            p.pushUndo();
            p.movePoint(0, 5, 60, false);
            String edited = state(p);
            p.pushUndo();
            slide(p, 2, 50);
            String moved = state(p);
            p.pushUndo();
            p.setCurve(p.stock.clone());
            check(p.undo() && state(p).equals(moved), "Undo after Stock");
            check(p.undo() && state(p).equals(edited), "Undo after a slider");
            check(p.redo() && state(p).equals(moved), "Redo");
        }
    }

    /** Version 0.6 and earlier saved sliders apart from the curve. What the panel showed must not change. */
    static void testCurvesOfOlderVersionsStayTheSame() {
        for (Panel p : panels()) {
            p.movePoint(1, 8, 58, false);
            StringBuilder curve = new StringBuilder(), drawn = new StringBuilder();
            for (int v : p.curve()) {
                curve.append(curve.length() == 0 ? "" : ",").append(v);
                drawn.append(drawn.length() == 0 ? "" : ",").append(v * 1.25);
            }
            Map<String, Object> disk = new HashMap<>();
            String side = p.top ? "_top" : p.hz60 ? "_bottom60" : "_bottom";
            disk.put("vals" + side, "60,75,75,75,75,75,75,75,75,75,75,75,75");
            disk.put("exact" + side, curve.toString());
            disk.put("drawn" + side, drawn.toString());
            disk.put("contrast" + side, 80);
            Panel updated = p.top ? Panel.top() : p.hz60 ? Panel.bottom60() : Panel.bottom120();
            updated.load(prefs(disk));
            check(Arrays.equals(updated.curve(), p.curve()), "the update changed the curve");
        }
    }

    static void testUndoSkipsGrabsThatMovedNothing() {
        Panel p = Panel.bottom120();
        String start = state(p);
        p.pushUndo();
        p.movePoint(0, 5, 60, false);
        p.pushUndo();
        p.pushUndo();
        check(p.undo() && state(p).equals(start), "the first Undo did nothing visible");
        check(!p.undo(), "nothing should be left to undo");
    }

    /** Random use: the curve always stays valid, survives a restart, and Undo and Redo retrace every step. */
    static void testRandomUse() {
        Random r = new Random(5);
        for (int run = 0; run < 60; run++) {
            Panel p = panels()[run % 3];
            String[] states = new String[41];
            states[0] = state(p);
            int steps = 0;
            for (int k = 0; k < 40; k++) {
                p.pushUndo();
                int point = 1 + r.nextInt(p.points - 1);
                switch (r.nextInt(5)) {
                    case 0: case 1: p.movePoint(r.nextInt(3), point, r.nextFloat() * 160, r.nextBoolean()); break;
                    case 2: slide(p, r.nextInt(Panel.PICTURE), r.nextInt(101)); break;
                    case 3: slide(p, r.nextInt(Panel.PICTURE), 70 + r.nextInt(10)); break;
                    default: if (r.nextInt(4) == 0) p.setCurve(p.stock.clone());
                }
                checkValid(p);
                if (!state(p).equals(states[steps])) states[++steps] = state(p);
            }
            Map<String, Object> disk = new HashMap<>();
            p.save(prefs(disk).edit());
            Panel restarted = panels()[run % 3];
            restarted.load(prefs(disk));
            check(state(restarted).equals(state(p)), "a restart changed the curve");
            for (int k = steps - 1; k >= 0; k--) check(p.undo() && state(p).equals(states[k]), "Undo step " + k);
            check(!p.undo(), "too many Undo steps");
            for (int k = 1; k <= steps; k++) check(p.redo() && state(p).equals(states[k]), "Redo step " + k);
        }
    }

    static void testDamagedSettingsFallBackToDefaults() {
        for (Panel p : panels()) {
            String fresh = Arrays.toString(p.curve());
            Map<String, Object> disk = new HashMap<>();
            String side = p.top ? "_top" : p.hz60 ? "_bottom60" : "_bottom";
            disk.put("vals" + side, "junk");
            disk.put("exact" + side, "1,2,3");
            disk.put("fine" + side, "NaN");
            p.load(prefs(disk));
            checkValid(p);
            check(Arrays.toString(p.curve()).equals(fresh), "not the default curve");
        }
    }
}
