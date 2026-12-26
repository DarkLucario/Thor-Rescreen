package com.thor.fix120hz.control;

import android.content.Context;
import android.content.SharedPreferences;
import com.thor.fix120hz.curve.Panel;

/**
 * Everything the app remembers. The file name and the keys must not change: an update would lose the
 * user's curves and settings.
 */
public final class Prefs {
    /** Named after the activity because the first versions used Activity.getPreferences(). */
    private static final String FILE = "MainActivity";

    private static final String MODE_120 = "mode_120";
    private static final String LIVE_APPLY = "live_apply";
    private static final String KEEP_ALIVE = "bg_service";
    private static final String REAPPLY_ON_WAKE = "reapply_wake";
    private static final String APPLY_AT_BOOT = "apply_at_boot";
    private static final String SCRIPT_MODE = "script_mode";
    private static final String WAKE_BOTTOM = "wake_bottom_cmd";
    private static final String WAKE_TOP = "wake_top_cmd";
    private static final String CURVE_60 = "curve_60_cmd";
    private static final String LAST_DOCUMENT = "last_doc_uri";

    private final SharedPreferences p;

    public Prefs(Context ctx) {
        p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ curves (see Panel)

    public void loadPanels(Panel... panels) {
        for (Panel panel : panels) panel.load(p);
    }

    public void savePanels(Panel... panels) {
        SharedPreferences.Editor e = p.edit();
        for (Panel panel : panels) panel.save(e);
        e.apply();
    }

    // ------------------------------------------------------------------ options

    boolean mode120() { return p.getBoolean(MODE_120, true); }
    void setMode120(boolean on) { put(MODE_120, on); }

    public boolean liveApply() { return p.getBoolean(LIVE_APPLY, true); }
    public void setLiveApply(boolean on) { put(LIVE_APPLY, on); }

    public boolean keepAlive() { return p.getBoolean(KEEP_ALIVE, true); }
    public void setKeepAlive(boolean on) { put(KEEP_ALIVE, on); }

    public boolean reapplyOnWake() { return p.getBoolean(REAPPLY_ON_WAKE, true); }
    public void setReapplyOnWake(boolean on) { put(REAPPLY_ON_WAKE, on); }

    /** Root mode only (see BootReceiver). */
    public boolean applyAtBoot() { return p.getBoolean(APPLY_AT_BOOT, true); }
    public void setApplyAtBoot(boolean on) { put(APPLY_AT_BOOT, on); }

    /** False until the first launch has checked for root or the user has picked a mode. */
    public boolean scriptModeChosen() { return p.contains(SCRIPT_MODE); }
    public boolean scriptMode(boolean fallback) { return p.getBoolean(SCRIPT_MODE, fallback); }
    public void setScriptMode(boolean on) { put(SCRIPT_MODE, on); }

    // ------------------------------------------------------------------ wake commands

    /** RescreenService reads these when Android restarts it without the app. */
    void setWakeCommands(String bottom, String top, String curve60) {
        p.edit().putString(WAKE_BOTTOM, bottom).putString(WAKE_TOP, top).putString(CURVE_60, curve60).apply();
    }
    public String wakeBottomCommand() { return p.getString(WAKE_BOTTOM, ""); }
    public String wakeTopCommand() { return p.getString(WAKE_TOP, ""); }
    /** What the Bottom gets while its display runs at 60 Hz. Empty until this version has been opened once. */
    public String curve60Command() { return p.getString(CURVE_60, ""); }

    // ------------------------------------------------------------------ files

    String lastDocument() { return p.getString(LAST_DOCUMENT, null); }
    void setLastDocument(String uri) { p.edit().putString(LAST_DOCUMENT, uri).apply(); }

    private void put(String key, boolean value) { p.edit().putBoolean(key, value).apply(); }
}
