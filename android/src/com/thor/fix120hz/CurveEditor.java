package com.thor.fix120hz;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.widget.Button;
import java.util.Locale;

/** Editing the current panel's curve: dragging on the graph, undo, stock, gray calibration. */
final class CurveEditor implements CurveView.EditListener {
    /** Grab modes: nearest line, one color (0-2), or all three together. */
    private static final int NEAREST = -1, ALL_COLORS = 3;

    final CurveView view;
    private final MainActivity app;
    private Button grabButton;
    private int grab = NEAREST;
    private GrayCal calibration;

    CurveEditor(MainActivity app) {
        this.app = app;
        view = new CurveView(app);
        view.setFocusable(true);
        view.setEditListener(this);
        view.setOnFocusChangeListener((v, focused) -> v.invalidate());
    }

    void setGrabButton(Button b) { grabButton = b; }

    // ------------------------------------------------------------------ graph input

    @Override public void onGrab(int color, int point) {
        app.panel().pushUndo();
        showInfo();
    }

    @Override public void onDrag(int color, int point, float level) {
        app.panel().movePoint(color, point, level, grab == ALL_COLORS);
        app.curveMoved(); // saved on release
    }

    @Override public void onRelease() { app.savePanels(); }

    @Override public void onLocked() { app.control.endPeek(); }

    /** D-pad: left/right picks a point, up/down moves it. */
    @Override public void onKey(int dx, int dy) {
        Panel p = app.panel();
        int color = view.selectedChannel(), point = view.selectedTap();
        if (color < 0) color = oneColor() ? grab : 1;
        if (point <= 0) point = p.points / 2;
        if (dx != 0) {
            view.setSelection(color, Math.max(1, Math.min(p.points - 1, point + dx)));
            showInfo();
            return;
        }
        view.setSelection(color, point);
        p.pushUndo();
        // The graph hands over floats, so the keys do too: both then land on the same values.
        p.movePoint(color, point, (float) p.nextLevel(color, point, dy), grab == ALL_COLORS);
        app.curveChanged();
    }

    private boolean oneColor() { return grab >= 0 && grab <= 2; }

    void cycleGrab() {
        grab = grab == ALL_COLORS ? NEAREST : grab + 1;
        grabButton.setText(grab == NEAREST ? "Nearest" : grab == ALL_COLORS ? "All colors" : Widgets.COLOR_NAMES[grab]);
        int tint = oneColor() ? Widgets.COLOR_TINTS[grab] : 0xFFFFFFFF;
        grabButton.setTextColor(tint);
        grabButton.setCompoundDrawableTintList(ColorStateList.valueOf(tint));
        int point = view.selectedTap();
        if (oneColor() && point > 0) view.setSelection(grab, point);
        else if (view.selectedChannel() < 0 && point > 0) view.setSelection(1, point);
        sync();
    }

    // ------------------------------------------------------------------ graph output

    /** Call after the panel or the mode changed. */
    void sync() {
        view.setEditable(!app.control.peeking());
        view.setGrabChannel(oneColor() ? grab : -1);
        if (view.selectedTap() >= app.panel().points) view.setSelection(-1, -1);
        refresh();
    }

    /** Call after the curve changed. */
    void refresh() {
        Panel p = app.panel();
        view.setCurves(p.levels(app.control.shownCurve(p)), p.grays, app.bottom.grays, p.lowest, p.highest, p.sliderPoints);
        showInfo();
    }

    private void showInfo() {
        if (app.control.peeking()) {
            view.setInfo("Peek: factory curve. Tap Peek again, or touch here, for yours.");
            return;
        }
        int color = view.selectedChannel(), point = view.selectedTap();
        if (color < 0 || point <= 0) {
            view.setInfo("Grab a red, green or blue line anywhere and drag it up or down.");
            return;
        }
        Panel p = app.panel();
        int i = color * p.points + point;
        double level = p.level(i, p.curve()[i]);
        // The Bottom runs out of range going brighter, the Top going darker.
        String limit = p.curve()[i] < p.max ? ""
            : p.top ? "   the panel can't go darker here" : "   the panel can't go brighter here";
        view.setInfo(String.format(Locale.US, "%s   gray ~%d   level %.0f  (75 = factory, %+.1f%%)%s",
            grab == ALL_COLORS ? "All" : Widgets.COLOR_NAMES[color], p.grays[point], level, (level / 75 - 1) * 100, limit));
    }

    // ------------------------------------------------------------------ toolbar actions

    void undo() { app.control.endPeek(); if (app.panel().undo()) stepped("Undone"); else app.status("Nothing to undo."); }
    void redo() { app.control.endPeek(); if (app.panel().redo()) stepped("Redone"); else app.status("Nothing to redo."); }

    private void stepped(String done) {
        app.status(done + ": " + app.panel().title() + ".");
        app.showPanel();
        app.control.liveApply();
    }

    /** The factory curve. On the Bottom it also offers to put the original DTBO back. */
    void stock() {
        final Panel p = app.panel();
        app.control.endPeek();
        p.pushUndo();
        p.setCurve(p.stock.clone());
        app.showPanel();
        app.control.apply(p.top, false, p.title() + ": factory curve. Undo brings your curve back."
            + (p.top || p.hz60 ? "" : " (Factory looks green at 120 Hz.)"));
        if (!p.top) app.dtbo.offerStock();
    }

    // ------------------------------------------------------------------ gray calibration

    /** Guided by-eye fix: pick the most neutral gray patch at a few levels; each pick corrects the curve. */
    void startCalibration() {
        if (!app.control.canWriteNow("Gray calibration")) return;
        app.control.endPeek();
        final Panel p = app.panel();
        p.pushUndo();
        calibration = new GrayCal(app, new GrayCal.Host() {
            @Override public int[] curve() { return p.curve().clone(); }
            @Override public int[] grays() { return p.grays; }
            @Override public int maxValue() { return p.max; }
            @Override public String send(int[] curve) {
                return RootShell.exec(NativeLib.applyCommand(curve, p.top, false));
            }
            @Override public void finish(int[] curve) {
                p.setCurve(curve);
                app.showPanel(); // saves too
                app.control.handOver();
            }
            @Override public void status(String msg) { app.status(msg); }
        }, p.top);
        calibration.start();
    }

    /** Ends a running calibration and puts the user's curve back. */
    void abortCalibration() {
        if (calibration != null) calibration.abort();
        calibration = null;
    }
}
