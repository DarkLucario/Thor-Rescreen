package com.thor.fix120hz.ui;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.view.Display;

/** Finds the bottom screen (CH13726A, 1080x1240) among Android's displays. */
final class Displays {
    private Displays() {}

    /** The bottom screen, or null. */
    static Display bottom(Context ctx) {
        DisplayManager dm = ctx.getSystemService(DisplayManager.class);
        if (dm == null) return null;
        for (Display d : dm.getDisplays()) {
            Display.Mode m = d.getMode();
            if (m == null) continue;
            int w = m.getPhysicalWidth(), h = m.getPhysicalHeight();
            if ((w == 1080 && h == 1240) || (w == 1240 && h == 1080)) return d;
        }
        return null;
    }
}
