package com.thor.fix120hz.access;

import android.content.Context;
import com.thor.fix120hz.curve.NativeLib;
import com.thor.fix120hz.curve.Panel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the shell scripts that run as root, from the templates in assets/scripts.
 *
 * Template rules:
 *   ## text         a note for developers, left out of the script
 *   ##if NAME       the lines up to ##end are kept only if NAME has a value (no nesting)
 *   @NAME@          replaced by the value; alone on a line, by a block of lines
 */
public final class RootScripts {
    private static final Pattern PLACEHOLDER = Pattern.compile("@([A-Z0-9_]+)@");

    /** Opens a template by path below assets/. */
    public interface Assets { InputStream open(String path) throws IOException; }

    private final String appDir;
    private final Assets assets;

    public RootScripts(Context ctx) { this(ScriptFiles.rootAppDir(ctx), ctx.getAssets()::open); }

    /** @param appDir the app's shared folder as root sees it */
    public RootScripts(String appDir, Assets assets) {
        this.appDir = appDir;
        this.assets = assets;
    }

    // ------------------------------------------------------------------ the bridge

    /** The one script the user runs: applies the saved curves and (re)starts the bridge. Always the same text. */
    public String start() {
        Map<String, String> v = new HashMap<>();
        v.put("RUN_HINT", ScriptBridge.RUN_HINT);
        v.put("BODY", startBody(true));
        v.put("RETURN_TO_APP", render("return_to_app.sh", new HashMap<>()));
        return render("wrapper.sh", v);
    }

    /**
     * The same for root mode, which runs it in the background through su: the panels aren't touched
     * now, and there is no Thor settings screen to close.
     */
    public String startThroughSu() {
        return "#!/system/bin/sh\n# Thor Rescreen - start bridge (root mode)\n" + startBody(false);
    }

    private String startBody(boolean applyNow) {
        Map<String, String> daemon = new HashMap<>();
        daemon.put("DTBO_BACKUP", dtboBackup());
        daemon.put("DTBO_STOCK", dtboFlash(true));
        daemon.put("DTBO_PATCHED", dtboFlash(false));
        daemon.put("KEEP_120_ON", keep120(true));
        daemon.put("KEEP_120_OFF", keep120(false));
        daemon.put("PIXEL_REFRESH", pixelRefresh());
        Map<String, String> v = appDirVars();
        v.put("APPLY_NOW", applyNow ? "1" : "");
        v.put("BRIDGE_DAEMON", render("bridge_daemon.sh", daemon));
        return render("start_bridge.sh", v);
    }

    // ------------------------------------------------------------------ profiles

    /**
     * The hard rule for every script the user runs from Thor settings: one row, under 1024 characters, and
     * the part that runs (up to the comment, if any) within the first 255. AYN's service checks no lengths:
     * it keeps 255 characters of a row, and a long enough one crashes it.
     */
    public static void checkForAyn(String script) {
        int comment = script.indexOf(" #");
        if (script.trim().isEmpty() || script.indexOf('\n') != script.length() - 1 || script.startsWith("#")) {
            throw new IllegalArgumentException("not a single row");
        }
        if (script.length() > 1024) throw new IllegalArgumentException("the row is too long"); // with its line end
        if ((comment < 0 ? script.length() - 1 : comment + 2) > 255) throw new IllegalArgumentException("the command is too long");
    }

    public static String profileName(Panel p, int n) {
        return "ThorRescreen_" + (p.software ? (p.top ? "TopSoftware" : "BottomSoftware") : p.top ? "Top" : p.hz60 ? "60Hz" : "120Hz") + "_Profile" + n + (p.software ? ".txt" : ".sh");
    }

    private static final String SOFTWARE_HEAD = "Thor Rescreen software curve ";

    /** A software profile: numbers for the app to load. It is too long for a script that AYN's runner takes. */
    public static String softwareProfile(Panel p) {
        StringBuilder b = new StringBuilder(SOFTWARE_HEAD).append(p.top ? "Top\n" : "Bottom\n");
        for (int v : p.softwareValues(p.curve())) b.append(v).append(' ');
        b.setCharAt(b.length() - 1, '\n');
        return b.toString();
    }

    /** The numbers in a software profile for this screen, for Panel.setSoftwareValues, or null. */
    public static int[] parseSoftwareProfile(String text, Panel p) {
        String[] rows = text.replace("\r", "").split("\n");
        if (rows.length != 2 || !rows[0].equals(SOFTWARE_HEAD + (p.top ? "Top" : "Bottom"))) return null;
        String[] parts = rows[1].trim().split(" +");
        int curve = 3 * p.points;
        if (parts.length != curve && parts.length != curve + Panel.SLIDERS - Panel.PICTURE) return null;
        int[] out = new int[parts.length];
        for (int i = 0; i < out.length; i++) {
            if (!parts[i].matches("\\d{1,4}")) return null;
            out[i] = Integer.parseInt(parts[i]);
            if (out[i] > (i < curve ? p.max : 100) || i < curve && i % p.points != 0 && out[i] < out[i - 1]) return null;
        }
        return out;
    }

    /** One row, to be saved as fileName: the panel's curve (for the Bottom with its mode) and the way back to the app. */
    public static String profile(Panel p, String fileName) {
        return NativeLib.shellScript(p.curve(), p.top, p.hz60, fileName);
    }

    // ------------------------------------------------------------------ DTBO: in the bridge, or through su

    public String dtboBackup() { return render("dtbo_backup.sh", appDirVars()); }

    public String dtboFlash(boolean stock) {
        Map<String, String> v = appDirVars();
        v.put("IMAGE", stock ? "dtbo_stock.img" : "dtbo_patched.img");
        v.put("PATCHED", stock ? "" : "1");
        return render("dtbo_flash.sh", v);
    }

    private Map<String, String> appDirVars() {
        Map<String, String> v = new HashMap<>();
        v.put("APP_DIR", appDir);
        v.put("FIND_APP_DIR", render("find_app_dir.sh", v));
        v.put("STOP_OLD_BRIDGE", render("stop_old_bridge.sh", v));
        return v;
    }

    // ------------------------------------------------------------------ refresh rate: in the bridge, or through su

    /**
     * Android's "match content frame rate": 0 never, 1 (its default) lets a game's own request change the
     * refresh rate. The first command makes it last through a restart. The second makes it count now, even
     * if the stored value was already the same.
     */
    public static String keep120(boolean on) {
        int v = on ? 0 : 1;
        return "settings put secure match_content_frame_rate " + v + " && cmd display set-match-content-frame-rate-pref " + v;
    }

    /**
     * Starts the Pixel refresher of AYN's OLED screen protection now, instead of after its timeout. 2048 is the
     * call AYN's own settings service (com.odin.settings, ExternalControlManager) takes for it.
     */
    public static String pixelRefresh() {
        return "service call SettingsController 2048 2>&1 | grep -q 'Parcel(00000000' || { echo 'AYN pixel refresh did not start' >&2; false; }";
    }

    // ------------------------------------------------------------------ templates

    private String render(String asset, Map<String, String> vars) { return render(asset, read(asset), vars); }

    /** Goes through the template once, so text that was filled in is never treated as a placeholder. */
    public static String render(String name, String template, Map<String, String> vars) {
        StringBuilder out = new StringBuilder();
        boolean keep = true;
        for (String line : template.replace("\r", "").split("\n")) {
            if (line.startsWith("##")) {
                if (line.startsWith("##if ")) keep = !value(name, vars, line.substring(5).trim()).isEmpty();
                else if (line.equals("##end")) keep = true;
                continue;
            }
            if (!keep) continue;
            Matcher m = PLACEHOLDER.matcher(line);
            if (m.matches()) {
                String block = value(name, vars, m.group(1));
                out.append(block);
                if (!block.isEmpty() && !block.endsWith("\n")) out.append('\n');
                continue;
            }
            int from = 0;
            m.reset();
            while (m.find()) {
                out.append(line, from, m.start()).append(value(name, vars, m.group(1)));
                from = m.end();
            }
            out.append(line, from, line.length()).append('\n');
        }
        return out.toString();
    }

    /** A misspelled name must fail loudly: these scripts run as root. */
    private static String value(String template, Map<String, String> vars, String name) {
        if (!vars.containsKey(name)) throw new IllegalStateException(template + " uses unknown @" + name + "@");
        String v = vars.get(name);
        return v == null ? "" : v;
    }

    private String read(String asset) {
        try (InputStream in = assets.open("scripts/" + asset)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Missing script template " + asset, e);
        }
    }
}
