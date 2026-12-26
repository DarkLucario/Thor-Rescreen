package com.thor.fix120hz.ui;

import android.content.res.ColorStateList;
import android.widget.Button;
import com.thor.fix120hz.MainActivity;
import com.thor.fix120hz.access.RootShell;
import com.thor.fix120hz.curve.Panel;
import java.util.Arrays;
import java.util.Locale;

/** Editing the current panel's curve: dragging on the graph, undo, stock, gray calibration. */
public final class CurveEditor implements CurveView.EditListener {
    /** Grab modes: nearest line, one color (0-2), or all three together. */
    private static final int NEAREST = -1, ALL_COLORS = 3;

    public final CurveView view;
    private final MainActivity app;
    private Button grabButton;
    private int grab = NEAREST;
    private GrayCal calibration;

    public CurveEditor(MainActivity app) {
        this.app = app;
        view = new CurveView(app);
        view.setFocusable(true);
        view.setEditListener(this);
    }

    public void setGrabButton(Button b) { grabButton = b; }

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

    /** D-pad: left/right (also LB/RB) picks a point, up/down moves it, further while Y is held. */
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
        p.movePoint(color, point, (float) p.nextLevel(color, point, dy * app.stepSize()), grab == ALL_COLORS);
        app.curveChanged();
    }

    private boolean oneColor() { return grab >= 0 && grab <= 2; }

    /** LB/RB: the point before or after, from anywhere on the main screen. */
    public void stepPoint(int dx) {
        view.requestFocusFromTouch();
        if (app.control.peeking()) onLocked(); else onKey(dx, 0);
    }

    /** X: the next color curve: red, green, blue, all three. */
    public void nextColor() {
        int now = grab == NEAREST ? view.selectedChannel() : grab;
        if (view.selectedTap() <= 0) view.setSelection(0, app.panel().points / 2);
        setGrab(now < 0 || now == ALL_COLORS ? 0 : now + 1);
    }

    public void cycleGrab() { setGrab(grab == ALL_COLORS ? NEAREST : grab + 1); }

    private void setGrab(int mode) {
        grab = mode;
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
    public void sync() {
        view.setEditable(!app.control.peeking());
        view.setGrabChannel(oneColor() ? grab : -1);
        if (view.selectedTap() >= app.panel().points) view.setSelection(-1, -1);
        refresh();
    }

    /** Call after the curve changed. */
    public void refresh() {
        Panel p = app.panel();
        view.setCurves(p.levels(app.control.shownCurve(p)), p.grays, app.bottom.grays, p.factory,
            Arrays.copyOf(p.sliderPoints, p.bands));
        showInfo();
    }

    private void showInfo() {
        if (app.control.peeking()) {
            view.setInfo("Peek: factory curve. Tap Peek again, or touch here, for yours.");
            return;
        }
        int color = view.selectedChannel(), point = view.selectedTap();
        if (color < 0 || point <= 0) {
            view.setInfo("");
            return;
        }
        Panel p = app.panel();
        int i = color * p.points + point;
        view.setInfo(String.format(Locale.US, "%s   gray ~%d   level %.0f  (factory %d)%s",
            grab == ALL_COLORS ? "All" : Widgets.COLOR_NAMES[color], p.grays[point], p.level(i, p.curve()[i]), p.factory,
            p.visible(point) ? "" : "   changed nothing visible in the tap test"));
    }

    // ------------------------------------------------------------------ toolbar actions

    public void undo() { app.control.endPeek(); if (app.panel().undo()) stepped("Undone"); else app.status("Nothing to undo."); }
    public void redo() { app.control.endPeek(); if (app.panel().redo()) stepped("Redone"); else app.status("Nothing to redo."); }

    private void stepped(String done) {
        app.status(done + ": " + app.panel().title() + ".");
        app.showPanel();
        app.control.liveApply();
    }

    /** The factory curve, and nothing else: only Flash DTBO in Settings writes the DTBO. */
    public void stock() {
        final Panel p = app.panel();
        app.control.endPeek();
        p.pushUndo();
        p.reset();
        app.showPanel();
        app.control.apply(p, false, p.title() + ": factory curve. Undo brings your curve back."
            + (p.top || p.hz60 || p.software ? "" : " (Factory looks green at 120 Hz.)"));
    }

    // ------------------------------------------------------------------ gray calibration

    /** Guided by-eye fix: pick the most neutral gray patch at a few levels; each pick corrects the curve. */
    public void startCalibration() {
        if (!app.control.canWriteNow("Gray calibration")) return;
        app.control.endPeek();
        final Panel p = app.panel();
        p.pushUndo();
        calibration = new GrayCal(app, p, new GrayCal.Host() {
            @Override public String send(int[] curve) {
                return RootShell.exec(app.control.curveCommand(p, curve));
            }
            @Override public void finish(int[] curve) {
                p.setCurve(curve);
                app.showPanel(); // saves too
                app.control.handOver();
            }
            @Override public void status(String msg) { app.status(msg); }
        });
        calibration.start();
    }

    /** Ends a running calibration and puts the user's curve back. */
    public void abortCalibration() {
        if (calibration != null) calibration.abort();
        calibration = null;
    }
}
