package com.thor.fix120hz.access;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Environment;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Where scripts and DTBO images live, and how scripts are written there. RootScripts has their text. */
public final class ScriptFiles {
    private ScriptFiles() {}

    /** Shared folder the "Run Script as Root" file picker can browse. */
    static File scriptsDir(Context ctx) {
        File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File dir = new File(dl, "ThorRescreen");
        if (dir.isDirectory() || dir.mkdirs()) return dir;
        File fallback = new File(appFilesDir(ctx), "scripts");
        fallback.mkdirs();
        return fallback;
    }

    public static File appFilesDir(Context ctx) {
        File d = ctx.getExternalFilesDir(null);
        if (d == null) d = ctx.getFilesDir();
        d.mkdirs();
        return d;
    }

    /** The same app folder as root sees it, bypassing FUSE (/data/media/<user>/...). */
    static String rootAppDir(Context ctx) {
        String p = appFilesDir(ctx).getAbsolutePath();
        Matcher m = Pattern.compile("^/storage/emulated/(\\d+)/(.*)$").matcher(p);
        if (m.matches()) return "/data/media/" + m.group(1) + "/" + m.group(2);
        m = Pattern.compile("^/sdcard/(.*)$").matcher(p);
        if (m.matches()) return "/data/media/0/" + m.group(1);
        return p;
    }

    /**
     * Writes a script into the shared ThorRescreen folder. If an older file is owned by a previous
     * install (scoped storage refuses the overwrite), a numbered name is used instead. body gets the name.
     */
    public static File writeScript(Context ctx, File dir, String name, Function<String, String> body) throws Exception {
        if (dir == null) dir = scriptsDir(ctx);
        dir.mkdirs();
        String base = name.endsWith(".sh") ? name.substring(0, name.length() - 3) : name;
        Exception last = null;
        for (int i = 0; i < 20; i++) {
            File f = new File(dir, i == 0 ? base + ".sh" : base + "_" + (i + 1) + ".sh");
            String script = body.apply(f.getName());
            RootScripts.checkForAyn(script);
            try (FileOutputStream fos = new FileOutputStream(f, false)) {
                fos.write(script.getBytes(StandardCharsets.UTF_8));
                f.setReadable(true, false);
                indexFile(ctx, f);
                return f;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("Could not write " + name);
    }

    /** The system picker's Downloads view only lists files that are in MediaStore. */
    private static void indexFile(Context ctx, File f) {
        try {
            MediaScannerConnection.scanFile(
                ctx.getApplicationContext(), new String[]{f.getAbsolutePath()}, null, null);
        } catch (Exception ignored) {}
    }

    /**
     * Writes body to the app folder and a one-line launcher for it to the shared ThorRescreen folder
     * (AYN's option runs only one row of a file). Returns the launcher, which the user runs.
     */
    public static File writeLauncher(Context ctx, String name, String body) throws Exception {
        String launcher = "sh '" + writeBody(ctx, name, body) + "'\n";
        return writeScript(ctx, null, name, n -> launcher);
    }

    /** Writes a script to the app folder only. Returns its path as root sees it. */
    public static String writeBody(Context ctx, String name, String body) throws Exception {
        File dir = new File(appFilesDir(ctx), "scripts");
        dir.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(new File(dir, name), false)) {
            fos.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return rootAppDir(ctx) + "/scripts/" + name;
    }
}
