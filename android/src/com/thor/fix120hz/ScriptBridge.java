package com.thor.fix120hz;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Environment;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Non-root execution path for devices without su.
 *
 * AYN firmware ships "Settings > Thor settings > Run script as Root", which runs a
 * user-picked .sh file as root, ONE LINE AT A TIME: every line is a separate root command, so
 * variables, if blocks, functions and here-docs do not survive. Each script is therefore written
 * as a one-line launcher that runs the real script from the app folder in a single shell. Every privileged action in the app can therefore be
 * expressed as a script the user runs from there. Two ways are offered:
 *
 *  1. Standalone scripts: each action writes Download/ThorRescreen/ThorRescreen_*.sh.
 *     The user runs that file from the system option. Always works.
 *
 *  2. Bridge: ThorRescreen_Start.sh (run once per boot) applies the saved profile and starts
 *     a small root daemon. The daemon only accepts DATA from the app (DSI packets made of
 *     hex bytes, a dim level, undim, stop) through a queue folder inside the app's private
 *     Android/data directory, so live apply, wake re-apply and Dim Mode work without root
 *     and without the daemon ever executing app-supplied shell code.
 */
public final class ScriptBridge {
    private ScriptBridge() {}

    public static final String BOTTOM_TX = "/sys/kernel/debug/dri/0/DSI-2/tx_cmd";
    public static final String TOP_TX = "/sys/kernel/debug/dri/0/DSI-1/tx_cmd";
    public static final String RUN_HINT = "Settings > Thor settings > Run script as Root";

    public static volatile boolean scriptMode = false;
    private static volatile Context appCtx;

    private static final Pattern ECHO_PKT = Pattern.compile(
        "^echo\\s+['\"]((?:0x[0-9a-fA-F]{2}\\s*)+)['\"]\\s*>\\s*(\\S+)$");

    public static void init(Context ctx) {
        if (ctx != null && appCtx == null) appCtx = ctx.getApplicationContext();
    }

    // ---------------------------------------------------------------- locations

    /** Shared folder the "Run Script as Root" file picker can browse. */
    public static File scriptsDir(Context ctx) {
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

    public static File bridgeDir(Context ctx) {
        File d = new File(appFilesDir(ctx), "bridge");
        d.mkdirs();
        return d;
    }

    /** The same app folder as root sees it, bypassing FUSE (/data/media/<user>/...). */
    public static String rootAppDir(Context ctx) {
        String p = appFilesDir(ctx).getAbsolutePath();
        Matcher m = Pattern.compile("^/storage/emulated/(\\d+)/(.*)$").matcher(p);
        if (m.matches()) return "/data/media/" + m.group(1) + "/" + m.group(2);
        m = Pattern.compile("^/sdcard/(.*)$").matcher(p);
        if (m.matches()) return "/data/media/0/" + m.group(1);
        return p;
    }

    // ---------------------------------------------------------------- bridge

    public static boolean isBridgeAlive(Context ctx) {
        File alive = new File(bridgeDir(ctx), "alive");
        if (!alive.exists()) return false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(alive), StandardCharsets.UTF_8))) {
            String l = r.readLine();
            if (l == null) return false;
            long t = Long.parseLong(l.trim());
            long now = System.currentTimeMillis() / 1000L;
            return Math.abs(now - t) <= 15;
        } catch (Exception e) {
            // Unreadable heartbeat: fall back to mtime
            return Math.abs(System.currentTimeMillis() - alive.lastModified()) <= 15000L;
        }
    }

    /** True when a bridge was started and has not been stopped (its heartbeat may be stale). */
    public static boolean bridgeStarted(Context ctx) {
        return new File(bridgeDir(ctx), "pid").exists();
    }

    /**
     * The daemon is frozen while the Thor sleeps, so right after wake its heartbeat can be
     * minutes old. If it was started, give it a moment to beat again instead of failing.
     */
    public static boolean awaitHeartbeat(Context ctx, long timeoutMs) {
        if (!bridgeStarted(ctx)) return false;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try { Thread.sleep(150); } catch (InterruptedException ie) { return false; }
            if (isBridgeAlive(ctx)) return true;
        }
        return false;
    }

    /**
     * Converts a root shell command built by the app ("echo '0x..' > tx_cmd; ...") into bridge
     * data lines. Returns null when any part is not a plain DSI packet write.
     */
    public static String toBridgeLines(String cmd) {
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
    public static String sendSync(Context ctx, String lines, long timeoutMs) {
        if (ctx == null) ctx = appCtx;
        if (ctx == null) return "Bridge: no context";
        if (lines == null || lines.isEmpty()) return "Bridge: nothing to send";
        if (!isBridgeAlive(ctx) && !awaitHeartbeat(ctx, 3000)) {
            return "Bridge not running. Run ThorRescreen_Start.sh from " + RUN_HINT + ".";
        }
        File dir = bridgeDir(ctx);
        String id = String.format("%020d", System.nanoTime() & Long.MAX_VALUE);
        File tmp = new File(dir, "queue-" + id + ".tmp");
        File q = new File(dir, "queue-" + id + ".txt");
        File err = new File(dir, "queue-" + id + ".err");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(lines.endsWith("\n") ? lines.getBytes(StandardCharsets.UTF_8)
                                           : (lines + "\n").getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        } catch (Exception e) {
            return "Bridge write failed: " + e.getMessage();
        }
        if (!tmp.renameTo(q)) {
            tmp.delete();
            return "Bridge queue rename failed";
        }
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (q.exists()) {
            if (System.currentTimeMillis() > deadline) {
                q.delete();
                return "Bridge did not respond (run ThorRescreen_Start.sh again)";
            }
            try { Thread.sleep(40); } catch (InterruptedException ie) { break; }
        }
        if (err.exists()) {
            err.delete();
            return "Bridge: panel write failed (is debugfs available?)";
        }
        return null;
    }

    public static String sendSync(String lines) {
        return sendSync(appCtx, lines, 4000);
    }

    // ---------------------------------------------------------------- script files

    /**
     * Writes a script into the shared ThorRescreen folder. If an older file is owned by a previous
     * install (scoped storage refuses the overwrite), a numbered name is used instead.
     */
    public static File writeScript(Context ctx, File dir, String name, String body) throws Exception {
        if (dir == null) dir = scriptsDir(ctx);
        dir.mkdirs();
        String base = name.endsWith(".sh") ? name.substring(0, name.length() - 3) : name;
        Exception last = null;
        for (int i = 0; i < 20; i++) {
            File f = new File(dir, i == 0 ? base + ".sh" : base + "_" + (i + 1) + ".sh");
            try (FileOutputStream fos = new FileOutputStream(f, false)) {
                fos.write(body.getBytes(StandardCharsets.UTF_8));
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
     * Writes body to the app folder and a one-line launcher for it to the shared ThorRescreen
     * folder. Returns the launcher, which is the file the user runs.
     */
    public static File writeLauncher(Context ctx, String name, String body) throws Exception {
        File dir = new File(appFilesDir(ctx), "scripts");
        dir.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(new File(dir, name), false)) {
            fos.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return writeScript(ctx, null, name, "sh '" + rootAppDir(ctx) + "/scripts/" + name + "'\n");
    }

    static final String APP_PKG = "com.thor.fix120hz";

    /** AYN's Thor settings app, which hosts Run script as Root. */
    public static final String THOR_SETTINGS_PKG = "com.odin.settings";

    public static String wrap(String title, String body) {
        // The body runs in a subshell so an early "exit" still reaches the hand-back below.
        // AYN's runner (pservice) reads one line of output, then closes the pipe and waits. Without
        // the trap, the next echo kills the script with SIGPIPE before it gets to the hand-back.
        return "#!/system/bin/sh\n"
            + "# Thor Rescreen - " + title + "\n"
            + "# Run from: " + RUN_HINT + "\n"
            + "trap '' PIPE\n"
            + "(\n"
            + body + (body.endsWith("\n") ? "" : "\n")
            + ")\n"
            + "RC=$?\n"
            + handBack()
            + "exit $RC\n";
    }

    /**
     * Closes Thor settings once the script has finished and returns to this app.
     *
     * If Thor settings is left open in the background, its screen can get stuck switching between
     * resumed and paused (100+ times a second) while the Thor sleeps. Android logs every switch in
     * usage stats; within hours the daily file grows so large that system_server runs out of
     * memory at the daily rollover and restarts in a loop. Closing its screen prevents that. The app
     * is persistent, so force-stop leaves the screen open; removing its task (what a swipe in recent
     * apps does) closes it.
     *
     * The closer runs detached and leaves the runner's cgroup first, like the bridge, and the script
     * waits a second to let it get clear. Each step's result goes to HANDBACK_LOG.
     */
    static String handBack() {
        return ""
            + "# Close Thor settings (left open, it can flood usage stats and crash Android).\n"
            + "echo \"Thor Rescreen: closing Thor settings and returning to the app\"\n"
            + "cat > " + HANDBACK_SCRIPT + " <<'THOR_HANDBACK_EOF'\n"
            + handBackBody()
            + "THOR_HANDBACK_EOF\n"
            + "chmod 700 " + HANDBACK_SCRIPT + "\n"
            + "if command -v setsid >/dev/null 2>&1; then\n"
            + "  setsid sh " + HANDBACK_SCRIPT + " </dev/null >/dev/null 2>&1 &\n"
            + "else\n"
            + "  nohup sh " + HANDBACK_SCRIPT + " </dev/null >/dev/null 2>&1 &\n"
            + "fi\n"
            + "sleep 1\n";
    }

    public static final String HANDBACK_SCRIPT = "/data/local/tmp/thor_handback.sh";
    public static final String HANDBACK_LOG = "/data/local/tmp/thor_handback.log";

    static String handBackBody() {
        return ""
            + "#!/system/bin/sh\n"
            + "# Thor Rescreen: return to the app, then close Thor settings.\n"
            + "L=" + HANDBACK_LOG + "\n"
            + "echo \"$(date) pid=$$ $(id)\" > \"$L\"; chmod 644 \"$L\"\n"
            + "note() { echo \"$(date +%T) $*\" >> \"$L\"; }\n"
            + "# Output is captured, not redirected to the log: system_server may refuse a file it cannot open.\n"
            + "run() { out=$(\"$@\" 2>&1 </dev/null); rc=$?; note \"rc=$rc $* : $out\"; }\n"
            + "tasks() { dumpsys activity activities 2>/dev/null | grep \"Hist .*" + THOR_SETTINGS_PKG + "/\""
            + " | sed -n 's/.* t\\([0-9][0-9]*\\).*/\\1/p' | sort -u; }\n"
            + "note \"context $(cat /proc/self/attr/current 2>/dev/null | tr -d '\\000')\"\n"
            + "echo $$ 2>/dev/null > /sys/fs/cgroup/cgroup.procs; note \"cgroup rc=$?\"\n"
            + "echo $$ 2>/dev/null > /acct/cgroup.procs; note \"acct rc=$?\"\n"
            + "sleep 2\n"
            + "note \"open tasks before: $(tasks | tr '\\n' ' ')\"\n"
            + "run am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n " + APP_PKG + "/.MainActivity\n"
            + "sleep 1\n"
            + "for try in 1 2 3; do\n"
            + "  for t in $(tasks); do run am stack remove \"$t\"; done\n"
            + "  sleep 1\n"
            + "  left=$(tasks | tr '\\n' ' '); note \"open tasks after: $left\"\n"
            + "  [ -z \"$left\" ] && break\n"
            + "done\n"
            + "note done\n";
    }

    /** A root command string from the app as a standalone script. */
    public static String scriptFromCmd(String title, String cmd) {
        String body = cmd.replace("; ", "\n") + "\n"
            + "echo \"Thor Rescreen: " + title.replace("\"", "") + " done\"\n";
        return wrap(title, body);
    }

    // ---------------------------------------------------------------- shared shell snippets

    /** Dim Mode in shell. State is kept root-side so Dim On / Dim Off scripts can be run separately. */
    static String dimFunctions() {
        return ""
            + "P0=/sys/class/backlight/panel0-backlight/brightness\n"
            + "P1=/sys/class/backlight/panel1-backlight/brightness\n"
            + "DIMSTATE=/data/local/tmp/thor_rescreen_dim.state\n"
            + "num_or() { case \"$1\" in ''|*[!0-9]*) echo \"$2\" ;; *) echo \"$1\" ;; esac; }\n"
            + "dim_on() {\n"
            + "  L=$1\n"
            + "  if [ ! -f \"$DIMSTATE\" ]; then\n"
            + "    SB=$(num_or \"$(settings get system screen_brightness 2>/dev/null)\" 151)\n"
            + "    SM=$(num_or \"$(settings get system screen_brightness_mode 2>/dev/null)\" 0)\n"
            + "    B0=$(num_or \"$(cat $P0 2>/dev/null)\" 2417)\n"
            + "    B1=$(num_or \"$(cat $P1 2>/dev/null)\" 1502)\n"
            + "    echo \"$SB $SM $B0 $B1\" > \"$DIMSTATE\"\n"
            + "  fi\n"
            + "  read SB SM B0 B1 < \"$DIMSTATE\"\n"
            + "  D0=$(( (B0 * L + 50) / 100 )); [ $D0 -lt 16 ] && D0=16\n"
            + "  D1=$(( (B1 * L + 50) / 100 )); [ $D1 -lt 16 ] && D1=16\n"
            + "  DS=$(( (SB * L + 50) / 100 )); [ $DS -lt 1 ] && DS=1\n"
            + "  settings put system screen_brightness_mode 0\n"
            + "  settings put system screen_brightness $DS\n"
            + "  echo $D0 > $P0 2>/dev/null\n"
            + "  echo $D1 > $P1 2>/dev/null\n"
            + "}\n"
            + "dim_off() {\n"
            + "  [ -f \"$DIMSTATE\" ] || return 0\n"
            + "  read SB SM B0 B1 < \"$DIMSTATE\"\n"
            + "  settings put system screen_brightness_mode $SM\n"
            + "  settings put system screen_brightness $SB\n"
            + "  echo $B0 > $P0 2>/dev/null\n"
            + "  echo $B1 > $P1 2>/dev/null\n"
            + "  rm -f \"$DIMSTATE\"\n"
            + "}\n";
    }

    public static String dimOnScript(int level) {
        int l = Math.max(1, Math.min(100, level));
        return wrap("Dim Mode ON (" + l + "%)", dimFunctions()
            + "dim_on " + l + "\n"
            + "echo \"Thor Rescreen: Dim Mode ON (" + l + "% of saved brightness)\"\n");
    }

    public static String dimOffScript() {
        return wrap("Dim Mode OFF", dimFunctions()
            + "dim_off\n"
            + "echo \"Thor Rescreen: Dim Mode OFF (brightness restored)\"\n");
    }

    private static String appDirGuard(Context ctx) {
        return "APPDIR='" + rootAppDir(ctx) + "'\n"
            + "if [ ! -d \"$APPDIR\" ]; then\n"
            + "  echo \"Thor Rescreen folder not found: $APPDIR\"\n"
            + "  echo \"Open Thor Rescreen once, then run this script again.\"\n"
            + "  exit 1\n"
            + "fi\n"
            + "OWNER=$(stat -c %u:%g \"$APPDIR\")\n";
    }

    // ---------------------------------------------------------------- bridge scripts

    /** Root-side copies of the profile the bridge re-applies by itself. */
    public static final String WAKE_PROFILE = "/data/local/tmp/thor_rescreen_profile.txt";
    public static final String STOCK60_PROFILE = "/data/local/tmp/thor_rescreen_stock60.txt";
    public static final String WATCH_FLAG = "/data/local/tmp/thor_rescreen_watch";
    /** Bottom display's current refresh rate ("60" or "120"), reported by the app. */
    public static final String HZ_FLAG = "/data/local/tmp/thor_rescreen_hz";
    /**
     * AYN driver flag for the bottom panel: 1 sends B9 00 (RAM bypass), 0 sends B9 11 (RAM on).
     * The driver re-sends it on every panel power-up and whenever the refresh setting changes.
     */
    public static final String BYPASS_RAM = "/sys/class/bypass_ram_class/bypass_ram_device/bypass_ram";
    public static final String BOTTOM_DPMS = "/sys/class/drm/card0-DSI-2/dpms";

    static String daemonBody() {
        return ""
            + "#!/system/bin/sh\n"
            + "# Thor Rescreen root bridge. Accepts data only: DSI packets, dim level, undim, stop.\n"
            + "# It also re-applies the saved profile when the screens wake and when the firmware\n"
            + "# switches the bottom panel between RAM bypass (120 Hz) and RAM mode (60 Hz).\n"
            + "D=\"$1\"\n"
            + "[ -d \"$D\" ] || exit 1\n"
            + "B_TX=" + BOTTOM_TX + "\n"
            + "T_TX=" + TOP_TX + "\n"
            + "PROF=" + WAKE_PROFILE + "\n"
            + "STOCK60=" + STOCK60_PROFILE + "\n"
            + "WATCH=" + WATCH_FLAG + "\n"
            + "BRAM=" + BYPASS_RAM + "\n"
            + "HZF=" + HZ_FLAG + "\n"
            + "DPMS=" + BOTTOM_DPMS + "\n"
            + dimFunctions()
            + "# send_file FILE B|T|all: writes validated packet lines from FILE to the panels.\n"
            + "send_file() {\n"
            + "  [ -f \"$1\" ] || return 0\n"
            + "  while read -r op rest; do\n"
            + "    [ \"$2\" = all ] || [ \"$2\" = \"$op\" ] || continue\n"
            + "    case \"$rest\" in ''|*[!0-9a-fA-Fx\\ ]*) continue ;; esac\n"
            + "    if [ \"$op\" = B ]; then echo \"$rest\" > \"$B_TX\" 2>/dev/null\n"
            + "    elif [ \"$op\" = T ]; then echo \"$rest\" > \"$T_TX\" 2>/dev/null; fi\n"
            + "  done < \"$1\"\n"
            + "}\n"
            + "# The 120 Hz curve is darkened to offset RAM bypass at 120 Hz. When the bottom display\n"
            + "# runs at 60 Hz it shows at about half brightness, so the stock curve is loaded there.\n"
            + "apply_bottom() {\n"
            + "  if [ \"$(cat \"$HZF\" 2>/dev/null)\" = 60 ] && [ -f \"$STOCK60\" ]; then send_file \"$STOCK60\" B\n"
            + "  else send_file \"$PROF\" B; fi\n"
            + "}\n"
            + "echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null\n"
            + "echo $$ > /acct/cgroup.procs 2>/dev/null\n"
            + "OWN=$(stat -c %u:%g \"$D\")\n"
            + "echo $$ > \"$D/pid\"; chown $OWN \"$D/pid\" 2>/dev/null\n"
            + "n=100\n"
            + "LAST_DS=$(cat \"$DPMS\" 2>/dev/null)\n"
            + "LAST_BM=$(cat \"$BRAM\" 2>/dev/null)\n"
            + "while :; do\n"
            + "  [ -d \"$D\" ] || exit 0\n"
            + "  DS=$(cat \"$DPMS\" 2>/dev/null)\n"
            + "  BM=$(cat \"$BRAM\" 2>/dev/null)\n"
            + "  if [ \"$DS\" != \"$LAST_DS\" ] || [ \"$BM\" != \"$LAST_BM\" ]; then\n"
            + "    if [ \"$DS\" = On ] && [ \"$LAST_DS\" != On ]; then\n"
            + "      # Screens woke: the kernel re-ran the stock panel init, which drops our curves.\n"
            + "      if [ \"$(cat \"$WATCH\" 2>/dev/null)\" != 0 ]; then\n"
            + "        sleep 0.5\n"
            + "        apply_bottom\n"
            + "        send_file \"$PROF\" T\n"
            + "      fi\n"
            + "    elif [ \"$DS\" != Off ] && [ \"$BM\" != \"$LAST_BM\" ]; then\n"
            + "      # The refresh setting changed: the driver just re-sent its own B9 mode.\n"
            + "      sleep 0.2\n"
            + "      apply_bottom\n"
            + "    fi\n"
            + "    LAST_DS=$DS; LAST_BM=$BM\n"
            + "  fi\n"
            + "  for f in \"$D\"/queue-*.txt; do\n"
            + "    [ -f \"$f\" ] || continue\n"
            + "    stop=0; err=0; store=0\n"
            + "    while read -r op rest; do\n"
            + "      case \"$op\" in\n"
            + "        PROFILE)\n"
            + "          # Following B/T lines replace the saved profile instead of being sent now.\n"
            + "          store=1; : > \"$PROF.tmp\" ;;\n"
            + "        B|T)\n"
            + "          case \"$rest\" in ''|*[!0-9a-fA-Fx\\ ]*) err=1; continue ;; esac\n"
            + "          if [ $store = 1 ]; then echo \"$op $rest\" >> \"$PROF.tmp\"\n"
            + "          elif [ \"$op\" = B ]; then echo \"$rest\" > \"$B_TX\" 2>/dev/null || err=1\n"
            + "          else echo \"$rest\" > \"$T_TX\" 2>/dev/null || err=1; fi ;;\n"
            + "        WATCH)\n"
            + "          case \"$rest\" in 0|1) echo \"$rest\" > \"$WATCH\" ;; *) err=1 ;; esac ;;\n"
            + "        HZ)\n"
            + "          case \"$rest\" in\n"
            + "            60|120) if [ \"$(cat \"$HZF\" 2>/dev/null)\" != \"$rest\" ]; then\n"
            + "                echo \"$rest\" > \"$HZF\"; [ \"$(cat \"$DPMS\" 2>/dev/null)\" = Off ] || apply_bottom; fi ;;\n"
            + "            *) err=1 ;;\n"
            + "          esac ;;\n"
            + "        DIM)\n"
            + "          case \"$rest\" in ''|*[!0-9]*) err=1; continue ;; esac\n"
            + "          if [ \"$rest\" -ge 1 ] && [ \"$rest\" -le 100 ]; then dim_on \"$rest\"; else err=1; fi ;;\n"
            + "        UNDIM) dim_off ;;\n"
            + "        STOP) stop=1 ;;\n"
            + "        *) err=1 ;;\n"
            + "      esac\n"
            + "    done < \"$f\"\n"
            + "    if [ $store = 1 ]; then\n"
            + "      if [ $err = 0 ]; then mv -f \"$PROF.tmp\" \"$PROF\"; else rm -f \"$PROF.tmp\"; fi\n"
            + "    fi\n"
            + "    if [ $err = 1 ]; then e=\"${f%.txt}.err\"; echo fail > \"$e\"; chown $OWN \"$e\" 2>/dev/null; chmod 666 \"$e\"; fi\n"
            + "    rm -f \"$f\"\n"
            + "    if [ $stop = 1 ]; then rm -f \"$D/alive\" \"$D/pid\"; exit 0; fi\n"
            + "  done\n"
            + "  n=$((n + 1))\n"
            + "  if [ $n -ge 10 ]; then\n"
            + "    n=0\n"
            + "    # Rename into place: the app must never read a half-written heartbeat.\n"
            + "    date +%s > \"$D/alive.tmp\"; chown $OWN \"$D/alive.tmp\" 2>/dev/null; chmod 664 \"$D/alive.tmp\"\n"
            + "    mv -f \"$D/alive.tmp\" \"$D/alive\"\n"
            + "  fi\n"
            + "  sleep 0.2\n"
            + "done\n";
    }

    private static String killOldDaemon() {
        return ""
            + "if [ -f \"$BR/pid\" ]; then\n"
            + "  OLD=$(cat \"$BR/pid\")\n"
            + "  if [ -n \"$OLD\" ] && tr '\\0' ' ' < /proc/$OLD/cmdline 2>/dev/null | grep -q thor_rescreen_bridge; then\n"
            + "    kill $OLD 2>/dev/null\n"
            + "  fi\n"
            + "  rm -f \"$BR/pid\" \"$BR/alive\"\n"
            + "fi\n";
    }

    /**
     * Start script: applies the given profile commands (may be empty), then (re)starts the bridge.
     * The daemon is written to /data/local/tmp by root, so the app can never change what runs as root.
     */
    public static String startScript(Context ctx, String profileCmds) {
        return startScript(ctx, profileCmds, null, true, true);
    }

    /**
     * @param profileCmds  120 Hz profile (Bottom init + Top), applied now and saved for wake re-apply
     * @param stock60Cmds  Bottom RAM bypass + stock curve, loaded while the bottom display runs at 60 Hz
     * @param applyNow     false to only save the profile: root mode starts the bridge in the background
     *                     through su, so the script is written without the Thor settings hand-back
     * @param watchWake    initial state of wake re-apply
     */
    public static String startScript(Context ctx, String profileCmds, String stock60Cmds,
                                     boolean applyNow, boolean watchWake) {
        StringBuilder b = new StringBuilder();
        b.append(appDirGuard(ctx));
        b.append("BR=\"$APPDIR/bridge\"\n");
        b.append("mkdir -p \"$BR\"; chown $OWNER \"$BR\" 2>/dev/null\n");
        String profLines = toBridgeLines(profileCmds);
        if (profLines != null) {
            b.append("cat > ").append(WAKE_PROFILE).append(" <<'THOR_PROFILE_EOF'\n");
            b.append(profLines).append("THOR_PROFILE_EOF\n");
        }
        String stockLines = toBridgeLines(stock60Cmds);
        if (stockLines != null) {
            b.append("cat > ").append(STOCK60_PROFILE).append(" <<'THOR_STOCK60_EOF'\n");
            b.append(stockLines).append("THOR_STOCK60_EOF\n");
        }
        b.append("echo ").append(watchWake ? 1 : 0).append(" > ").append(WATCH_FLAG).append('\n');
        b.append("echo 120 > ").append(HZ_FLAG).append('\n');
        if (applyNow && profileCmds != null && !profileCmds.trim().isEmpty()) {
            b.append("# Saved profile (as of when this script was written)\n");
            b.append(profileCmds.replace("; ", "\n")).append('\n');
            b.append("echo \"Thor Rescreen: profile applied\"\n");
        }
        b.append(killOldDaemon());
        b.append("DAEMON=/data/local/tmp/thor_rescreen_bridge.sh\n");
        b.append("cat > \"$DAEMON\" <<'THOR_BRIDGE_EOF'\n");
        b.append(daemonBody());
        b.append("THOR_BRIDGE_EOF\n");
        b.append("chmod 700 \"$DAEMON\"\n");
        b.append("if command -v setsid >/dev/null 2>&1; then\n");
        b.append("  setsid sh \"$DAEMON\" \"$BR\" </dev/null >/dev/null 2>&1 &\n");
        b.append("else\n");
        b.append("  nohup sh \"$DAEMON\" \"$BR\" </dev/null >/dev/null 2>&1 &\n");
        b.append("fi\n");
        b.append("sleep 1\n");
        b.append("if [ -f \"$BR/alive\" ]; then echo \"Thor Rescreen: bridge running. Return to the app.\";\n");
        b.append("else echo \"Thor Rescreen: bridge did not start\"; exit 1; fi\n");
        if (!applyNow) {
            // Root mode starts the bridge in the background through su: no Thor settings to close,
            // and returning to the app would pull the user back into it.
            return "#!/system/bin/sh\n# Thor Rescreen - start bridge (root mode)\n" + b;
        }
        return wrap("Start (apply profile + start bridge)", b.toString());
    }

    public static String stopScript(Context ctx) {
        return wrap("Stop bridge", appDirGuard(ctx)
            + "BR=\"$APPDIR/bridge\"\n"
            + killOldDaemon()
            + "echo \"Thor Rescreen: bridge stopped\"\n");
    }

    // ---------------------------------------------------------------- DTBO scripts

    public static String dtboBackupScript(Context ctx) {
        return wrap("Back up active DTBO", appDirGuard(ctx)
            + "SLOT=$(getprop ro.boot.slot_suffix)\n"
            + "PART=/dev/block/bootdevice/by-name/dtbo$SLOT\n"
            + "[ -e \"$PART\" ] || { echo \"Partition not found: $PART\"; exit 1; }\n"
            + "dd if=\"$PART\" of=\"$APPDIR/dtbo_stock.img\" || { echo \"dd failed\"; exit 1; }\n"
            + "echo \"$SLOT\" > \"$APPDIR/dtbo_slot.txt\"\n"
            + "chown $OWNER \"$APPDIR/dtbo_stock.img\" \"$APPDIR/dtbo_slot.txt\"\n"
            + "chmod 660 \"$APPDIR/dtbo_stock.img\" \"$APPDIR/dtbo_slot.txt\"\n"
            + "echo \"Thor Rescreen: backed up dtbo$SLOT ($(stat -c %s \"$APPDIR/dtbo_stock.img\") bytes)\"\n"
            + "echo \"Go back to Thor Rescreen and tap Bake DTBO again.\"\n");
    }

    /** Flashes dtbo_stock.img or dtbo_patched.img from the app folder, with the same checks as root mode. */
    public static String dtboFlashScript(Context ctx, boolean stock) {
        String img = stock ? "dtbo_stock.img" : "dtbo_patched.img";
        return wrap(stock ? "Reflash STOCK DTBO" : "Flash PATCHED DTBO", appDirGuard(ctx)
            + "IMG=\"$APPDIR/" + img + "\"\n"
            + "SLOT=$(getprop ro.boot.slot_suffix)\n"
            + "PART=/dev/block/bootdevice/by-name/dtbo$SLOT\n"
            + "[ -f \"$IMG\" ] || { echo \"Missing $IMG\"; exit 1; }\n"
            + "[ -e \"$PART\" ] || { echo \"Partition not found: $PART\"; exit 1; }\n"
            + "MAGIC=$(head -c 4 \"$IMG\" | od -An -tx1 | tr -d ' \\n')\n"
            + "[ \"$MAGIC\" = \"d7b7ab1e\" ] || { echo \"Not a DTBO image (magic $MAGIC). Aborted.\"; exit 1; }\n"
            + "BSLOT=$(cat \"$APPDIR/dtbo_slot.txt\" 2>/dev/null)\n"
            + "[ \"$BSLOT\" = \"$SLOT\" ] || { echo \"Backup was taken from slot '$BSLOT' but active slot is '$SLOT'. Re-run Bake DTBO. Aborted.\"; exit 1; }\n"
            + "ISZ=$(stat -c %s \"$IMG\")\n"
            + "PSZ=$(blockdev --getsize64 \"$PART\" 2>/dev/null)\n"
            + "case \"$PSZ\" in ''|*[!0-9]*) echo \"Could not read partition size. Aborted.\"; exit 1 ;; esac\n"
            + "[ \"$ISZ\" -le \"$PSZ\" ] || { echo \"Image ($ISZ) larger than partition ($PSZ). Aborted.\"; exit 1; }\n"
            + "dd if=\"$IMG\" of=\"$PART\" && sync || { echo \"dd failed\"; exit 1; }\n"
            + "echo \"Thor Rescreen: flashed " + img + " to dtbo$SLOT. Reboot to apply.\"\n");
    }
}
