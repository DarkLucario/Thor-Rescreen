package com.thor.fix120hz.control;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import com.thor.fix120hz.MainActivity;
import com.thor.fix120hz.access.RootScripts;
import com.thor.fix120hz.access.ScriptBridge;
import com.thor.fix120hz.access.ScriptFiles;
import com.thor.fix120hz.curve.NativeLib;
import com.thor.fix120hz.curve.Panel;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DateFormat;
import java.util.Date;

/**
 * The Profiles menu: five for each curve (Top, Bottom at 120 Hz, Bottom at 60 Hz, and the two software curves).
 * Each is one script, a single row, so Run script as Root can run it, and it also works without the app. The
 * software ones are plain numbers in the app folder: a script would be too long for AYN's runner.
 *
 * The script is written twice: to Download/ThorRescreen for the user, and to the app folder, where the
 * app can always read it (Android hides files of an earlier install in Download).
 */
public final class ProfileFiles {
    static final int COUNT = 5;
    private static final int REQUEST_LOAD = 202;
    private static final int MAX_PROFILE_BYTES = 1_000_000;

    private final MainActivity app;

    public ProfileFiles(MainActivity app) { this.app = app; }

    private File own(Panel p, int n) {
        return new File(new File(ScriptFiles.appFilesDir(app), "profiles"), RootScripts.profileName(p, n));
    }

    // ------------------------------------------------------------------ the menu

    /** The Profiles button: the five of the curve being edited. */
    public void show() {
        final Panel p = app.panel();
        DateFormat when = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        String[] labels = new String[COUNT];
        for (int n = 1; n <= COUNT; n++) {
            File f = own(p, n);
            labels[n - 1] = "Profile " + n + (f.exists() ? "  (saved " + when.format(new Date(f.lastModified())) + ")" : "  (empty)");
        }
        final int[] picked = {0};
        new AlertDialog.Builder(app)
            .setTitle(p.title() + " profiles")
            .setSingleChoiceItems(labels, 0, (d, which) -> picked[0] = which)
            .setPositiveButton("Load", (d, w) -> load(p, picked[0] + 1))
            .setNegativeButton("Save", (d, w) -> save(p, picked[0] + 1))
            .setNeutralButton("Other file", (d, w) -> pickFile())
            .show();
    }

    private void save(Panel p, int n) {
        if (!own(p, n).exists()) { write(p, n); return; }
        new AlertDialog.Builder(app)
            .setTitle("Replace " + p.title() + " profile " + n + "?")
            .setMessage("The curve saved there is replaced by the current one.")
            .setPositiveButton("Replace", (d, w) -> write(p, n))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void write(Panel p, int n) {
        File own = own(p, n);
        try {
            own.getParentFile().mkdirs();
            if (p.software) {
                Files.write(own.toPath(), RootScripts.softwareProfile(p).getBytes(StandardCharsets.UTF_8));
                app.status("Saved " + p.title() + " profile " + n + ".");
                return;
            }
            Files.write(own.toPath(), RootScripts.profile(p, own.getName()).getBytes(StandardCharsets.UTF_8));
            File shared = ScriptFiles.writeScript(app, null, own.getName(), name -> RootScripts.profile(p, name));
            app.status("Saved " + p.title() + " profile " + n + ". Its script is " + shared.getName() + " in Download/ThorRescreen.");
        } catch (Exception e) {
            app.status("Save failed: " + e.getMessage());
        }
    }

    private void load(Panel p, int n) {
        String label = p.title() + " profile " + n;
        if (!own(p, n).exists()) {
            app.status(label + " is empty. Save puts the current curve there.");
            return;
        }
        try {
            use(label, new String(Files.readAllBytes(own(p, n).toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            app.status("Load failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ other files

    /** A script from somewhere else: shared by someone, a ready-made one, or saved by an earlier version. */
    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        String last = app.prefs.lastDocument();
        if (last != null) i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(last));
        try {
            app.startActivityForResult(i, REQUEST_LOAD);
        } catch (Exception e) {
            app.status("This Thor has no file picker.");
        }
    }

    /** The picker's answer, passed on by MainActivity. */
    public void onActivityResult(int request, int result, Intent data) {
        if (request != REQUEST_LOAD) return;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) {
            app.status("Load cancelled");
            return;
        }
        final Uri uri = data.getData();
        app.prefs.setLastDocument(uri.toString());
        new Thread(() -> {
            String name = displayName(uri);
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                String text = readAll(in);
                app.runOnUiThread(() -> use(name, text));
            } catch (Exception e) {
                app.runOnUiThread(() -> app.status("Load failed: " + e.getMessage()));
            }
        }).start();
    }

    /**
     * Puts the curves in a script on their panels and applies them at once, whether or not live apply is
     * ticked. Undo brings back what was there. A Bottom curve belongs to the mode it switches to; one that
     * switches nothing, to the current one.
     */
    private void use(String label, String script) {
        for (Panel p : new Panel[]{app.softTop, app.softBottom}) {
            int[] values = RootScripts.parseSoftwareProfile(script, p);
            if (values == null) continue;
            app.control.endPeek();
            p.pushUndo();
            p.setSoftwareValues(values);
            if (app.panel() == p) app.showPanel(); else app.showSoftware(p.top);
            app.control.apply(p, false, "Loaded " + label);
            return;
        }
        int[] bottom = NativeLib.parseScript(script, false), top = NativeLib.parseScript(script, true);
        boolean hasBottom = bottom.length > 0, hasTop = top.length > 0;
        if (!hasBottom && !hasTop) {
            app.status("Load failed: no curve in " + label);
            return;
        }
        app.control.endPeek();
        int hz = NativeLib.scriptHz(script);
        boolean switchMode = hasBottom && hz != 0 && app.control.mode120 != (hz == 120);
        if (switchMode) app.control.setMode120(hz == 120);
        if (hasBottom) replace(app.control.bottomPanel(), bottom);
        if (hasTop) replace(app.top, top);
        if (app.panel().software) app.showLayer(false);
        if (app.panel().top ? !hasTop : !hasBottom) app.switchPanel(hasTop); // show what was loaded
        else app.showPanel();
        if (ScriptBridge.scriptMode && !ScriptBridge.isAlive(app)) {
            app.control.handOver();
            app.control.askForBridge("Loaded " + label + ", but not on the screen yet");
            return;
        }
        if (hasTop) app.control.apply(app.top, false, "Loaded " + label);
        if (hasBottom) app.control.apply(app.control.bottomPanel(), switchMode, "Loaded " + label);
    }

    private static void replace(Panel p, int[] curve) {
        p.pushUndo();
        p.setCurve(curve);
    }

    // ------------------------------------------------------------------ helpers

    private String displayName(Uri uri) {
        try (Cursor c = app.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) {}
        return uri.getLastPathSegment();
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) throw new IOException("could not open file");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0 && out.size() < MAX_PROFILE_BYTES) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
