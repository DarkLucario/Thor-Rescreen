package com.thor.fix120hz;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Talks to the bridge: a small root helper that gives the app live panel control without su.
 *
 * AYN firmware can run a .sh file as root (Settings > Thor settings > Run script as Root). Running
 * ThorRescreen_Start.sh there once per boot starts assets/scripts/bridge_daemon.sh. The app then
 * drops queue-*.txt files into its own Android/data/.../files/bridge folder; the daemon reads and
 * deletes them. It accepts data only, one item per line, and never runs shell code from the app:
 *
 *   B|T 0x39 ...     send a packet to the Bottom or Top panel
 *   PROFILE          the B and T lines after this replace the saved profile instead
 *   60 0x39 ...      a line of the Bottom's 60 Hz curve, to keep (since version 2)
 *   WATCH 0|1        re-apply the profile when the screens wake
 *   APPLY            send the saved curves now (since version 3)
 *   DTBO backup|stock|patched   one of the DTBO jobs built into the bridge (since version 3)
 *   KEEP120 0|1      whether games may lower the refresh rate; Android keeps it (since version 4)
 *   STOP             quit
 *
 * saved.txt in the same folder always holds the latest curves, in the same form. The start script hands
 * it to the daemon, so that script never has to change.
 *
 * The daemon writes its pid to "pid", its version to "version", the time to "alive" every couple of seconds, and
 * queue-*.err when a line failed (with the reason, for a DTBO job).
 */
final class ScriptBridge {
    private ScriptBridge() {}

    /** Panel command files. The same paths are in native/src/dsi.rs and bridge_daemon.sh. */
    static final String BOTTOM_TX = "/sys/kernel/debug/dri/0/DSI-2/tx_cmd";
    static final String TOP_TX = "/sys/kernel/debug/dri/0/DSI-1/tx_cmd";
    static final String RUN_HINT = "Settings > Thor settings > Run script as Root";

    /** The bridge this app comes with; the same number is in bridge_daemon.sh. */
    static final int VERSION = 4;
    /** The bridge script, in Download/ThorRescreen. */
    static final String SCRIPT = "ThorRescreen_Start.sh";

    /** Non-root mode: actions use the bridge instead of calling su. */
    static volatile boolean scriptMode = false;
    private static volatile Context appCtx;

    private static final Pattern ECHO_PKT = Pattern.compile(
        "^echo\\s+['\"]((?:0x[0-9a-fA-F]{2}\\s*)+)['\"]\\s*>\\s*(\\S+)$");

    static void init(Context ctx) {
        if (ctx != null && appCtx == null) appCtx = ctx.getApplicationContext();
    }

    private static File dir(Context ctx) {
        File d = new File(ScriptFiles.appFilesDir(ctx), "bridge");
        d.mkdirs();
        return d;
    }

    /** The number in a one-line file from the daemon. */
    private static long readNumber(File f) throws Exception {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            return Long.parseLong(r.readLine().trim());
        }
    }

    /** True when the running bridge was started by an older version of the app. */
    static boolean isOld(Context ctx) {
        try {
            return readNumber(new File(dir(ctx), "version")) < VERSION;
        } catch (Exception e) {
            return true; // the first bridges wrote no version
        }
    }

    static boolean isAlive(Context ctx) {
        File alive = new File(dir(ctx), "alive");
        if (!alive.exists()) return false;
        try {
            return Math.abs(System.currentTimeMillis() / 1000L - readNumber(alive)) <= 15;
        } catch (Exception e) {
            // Unreadable heartbeat: fall back to mtime
            return Math.abs(System.currentTimeMillis() - alive.lastModified()) <= 15000L;
        }
    }

    /**
     * True when a bridge was started since the last boot and has not been stopped (its heartbeat may
     * be stale). A reboot kills the bridge but leaves its pid file behind.
     */
    static boolean wasStarted(Context ctx) {
        File pid = new File(dir(ctx), "pid");
        if (!pid.exists()) return false;
        if (isAlive(ctx)) return true;
        long bootTime = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime();
        return pid.lastModified() >= bootTime;
    }

    /**
     * The daemon is frozen while the Thor sleeps, so right after wake its heartbeat can be
     * minutes old. If it was started, give it a moment to beat again instead of failing.
     */
    static boolean awaitHeartbeat(Context ctx, long timeoutMs) {
        if (!wasStarted(ctx)) return false;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try { Thread.sleep(150); } catch (InterruptedException ie) { return false; }
            if (isAlive(ctx)) return true;
        }
        return false;
    }

    /**
     * Converts a root shell command built by the app ("echo '0x..' > tx_cmd; ...") into bridge
     * data lines. Returns null when any part is not a plain DSI packet write.
     */
    static String toBridgeLines(String cmd) {
        if (cmd == null) return null;
        StringBuilder out = new StringBuilder();
        for (String part : cmd.split(";")) {
            String s = part.trim();
            if (s.isEmpty()) continue;
            Matcher m = ECHO_PKT.matcher(s);
            if (!m.matches()) return null;
            String target = m.group(2);
            String tag;
            if (BOTTOM_TX.equals(target)) tag = "B";
            else if (TOP_TX.equals(target)) tag = "T";
            else return null;
            out.append(tag).append(' ').append(m.group(1).trim().replaceAll("\\s+", " ")).append('\n');
        }
        return out.length() == 0 ? null : out.toString();
    }

    /** Hands data lines to the bridge and waits for the daemon to consume them. */
    static String send(Context ctx, String lines, long timeoutMs) {
        if (ctx == null) ctx = appCtx;
        if (ctx == null) return "Bridge: no context";
        if (lines == null || lines.isEmpty()) return "Bridge: nothing to send";
        if (!isAlive(ctx) && !awaitHeartbeat(ctx, 3000)) {
            return "Bridge not running. Run " + SCRIPT + " from " + RUN_HINT + ".";
        }
        File queue = dir(ctx);
        String id = String.format("%020d", System.nanoTime() & Long.MAX_VALUE);
        File tmp = new File(queue, "queue-" + id + ".tmp");
        File q = new File(queue, "queue-" + id + ".txt");
        File err = new File(queue, "queue-" + id + ".err");
        String failed = writeWhole(tmp, q, lines.endsWith("\n") ? lines : lines + "\n");
        if (failed != null) return failed;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (q.exists()) {
            if (System.currentTimeMillis() > deadline) {
                q.delete();
                return "Bridge did not respond (run " + SCRIPT + " again)";
            }
            try { Thread.sleep(40); } catch (InterruptedException ie) { break; }
        }
        if (err.exists()) {
            String why = readText(err);
            err.delete();
            return why.isEmpty() || why.equals("fail") ? "Bridge: panel write failed (is debugfs available?)" : why;
        }
        return null;
    }

    /** Keeps the curves where the start script finds them. */
    static void save(Context ctx, String lines) {
        writeWhole(new File(dir(ctx), "saved.tmp"), new File(dir(ctx), "saved.txt"), lines);
    }

    /** Runs one of the bridge's DTBO jobs: backup, stock or patched. Null on success. Not for the UI thread. */
    static String dtbo(Context ctx, String job) {
        return sendNew(ctx, "DTBO " + job + "\n", 60000);
    }

    /** Sets whether games may lower the refresh rate. Null on success. Not for the UI thread. */
    static String keep120(Context ctx, boolean on) { return sendNew(ctx, "KEEP120 " + (on ? 1 : 0) + "\n", 10000); }

    /** For words that an older bridge doesn't know. */
    private static String sendNew(Context ctx, String line, long timeoutMs) {
        if (isAlive(ctx) && isOld(ctx)) return "The bridge is from an older version. Run " + SCRIPT + " from " + RUN_HINT + " once more.";
        return send(ctx, line, timeoutMs);
    }

    /** Written to tmp first, so nobody ever reads half a file. Null on success. */
    private static String writeWhole(File tmp, File target, String text) {
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(text.getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        } catch (Exception e) {
            return "Bridge write failed: " + e.getMessage();
        }
        if (tmp.renameTo(target)) return null;
        tmp.delete();
        return "Bridge queue rename failed";
    }

    private static String readText(File f) {
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    static String send(String lines) {
        return send(appCtx, lines, 4000);
    }
}
