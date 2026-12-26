package com.thor.fix120hz.curve;


/**
 * The Rust library (native/src/jni.rs). Renaming a method here means renaming it there too.
 *
 * Curves are one int array: red, green, blue back to back, each from black to white, in the panel's
 * own register values. Bottom: 3 x 34 points, higher = brighter. Top: 3 x 20 points, lower = brighter.
 */
public final class NativeLib {
    static { System.loadLibrary("thor_120hz"); }

    private NativeLib() {}

    /** The factory curves. */
    public static native int[] stockCurves(boolean top);

    /** The gray (0-255) each curve point controls, dark to bright. */
    static native int[] pointGrays(boolean top);

    /** One color of the factory software curve, which changes nothing: 34 points at the Bottom's grays, 0-1023. */
    static native int[] softwareStock();

    /** The 120 Hz fix, which the Bottom starts with, as slider values: master, then low, mid, high, white for R, G, B. */
    static native int[] fixSliders();

    /**
     * How far each point follows the Low, Mid, High and White sliders: four rows of one weight per point.
     * A slider's own point has weight 1, the other sliders' points 0.
     */
    static native double[] sliderWeights(boolean top);

    /** The factory curves with 13 slider factors applied: master, then low, mid, high, white for R, G, B. */
    public static native int[] sliderCurves(boolean top, double[] factors);

    /** Shell command that sends curves to a panel. init also switches the Bottom to 120 Hz (blanks it briefly). */
    public static native String applyCommand(int[] curves, boolean top, boolean init);

    /** Shell command that puts the Bottom in its own 60 Hz mode with these curves (blanks it briefly). */
    public static native String init60HzCommand(int[] curves);

    /** Curves as a one-row .sh profile, to be saved as fileName. A Bottom one also switches the mode: 60 Hz if hz60, else 120. */
    public static native String shellScript(int[] curves, boolean top, boolean hz60, String fileName);

    /** Curves from a saved .sh profile; empty if it isn't a profile for that panel. */
    public static native int[] parseScript(String contents, boolean top);

    /** The Bottom mode a saved profile switches to: 120, 60, or 0 if it doesn't say. */
    public static native int scriptHz(String contents);

    /** Bakes the Bottom's 120 Hz and 60 Hz curves into a copy of a DTBO image. Returns "OK: ..." or "ERR: ...". */
    public static native String bakeDtbo(String input, String output, String dtsiOut, int[] curves, int[] curves60);

    /** "stock", "patched" or "ERR: ..." for a DTBO image file. */
    public static native String dtboState(String image);
}
