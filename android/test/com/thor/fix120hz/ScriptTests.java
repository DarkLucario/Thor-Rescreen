package com.thor.fix120hz;

import static com.thor.fix120hz.AppTests.check;
import static com.thor.fix120hz.AppTests.panels;

import com.thor.fix120hz.access.RootScripts;
import com.thor.fix120hz.access.ScriptBridge;
import com.thor.fix120hz.curve.NativeLib;
import com.thor.fix120hz.curve.Panel;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;

/** Profiles, what reaches the bridge, and the scripts that run as root. */
final class ScriptTests {
    static void testProfilesRoundTrip() {
        for (Panel p : panels()) {
            p.movePoint(2, 7, 58, false);
            String script = NativeLib.shellScript(p.curve(), p.top, p.hz60, "a.sh");
            check(script.indexOf('\n') == script.length() - 1 && script.startsWith("for p in "), "not a single row");
            check(NativeLib.scriptHz(script) == (p.top ? 0 : p.hz60 ? 60 : 120), "wrong mode in the profile");
            check(Arrays.equals(NativeLib.parseScript(script, p.top), p.curve()), "saved and loaded curves differ");
            check(NativeLib.parseScript(script, !p.top).length == 0, "accepted a profile for the other panel");
        }
    }

    static void testTheBridgeGetsPacketsOnly() {
        for (Panel p : panels()) {
            String lines = ScriptBridge.toBridgeLines(NativeLib.applyCommand(p.curve(), p.top, true));
            check(lines != null && lines.matches("((B|T)( 0x[0-9a-f]{2})+\n)+"), "not plain packets: " + lines);
            check(lines.startsWith(p.top ? "T " : "B "), "wrong panel");
        }
        check(ScriptBridge.toBridgeLines("reboot") == null, "accepted a shell command");
        check(ScriptBridge.toBridgeLines("echo '0x01' > /data/x") == null, "accepted another file");
        check(ScriptBridge.toBridgeLines("echo '0x01$(id)' > " + ScriptBridge.TOP_TX) == null, "accepted shell code");
    }

    static void testEachCurveHasItsOwnProfiles() throws Exception {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Panel p : panels()) {
            p.movePoint(1, 9, 58, false);
            String script = RootScripts.profile(p, RootScripts.profileName(p, 5));
            check(script.indexOf('\n') == script.length() - 1, "not a single row");
            check(NativeLib.scriptHz(script) == (p.top ? 0 : p.hz60 ? 60 : 120), "wrong mode");
            check(Arrays.equals(NativeLib.parseScript(script, p.top), p.curve()), "wrong curve");
            check(NativeLib.parseScript(script, !p.top).length == 0, "also changes the other screen");
            checkSyntax(script);
            RootScripts.checkForAyn(script);
            for (int n = 1; n <= 5; n++) names.add(RootScripts.profileName(p, n));
        }
        check(names.size() == 15, "two profiles share a file");
    }

    /** The two panels share register numbers, so one script with both must be read by address. */
    static void testOneScriptCanHoldBothScreens() {
        Panel bottom = Panel.bottom120(), top = Panel.top();
        top.movePoint(0, 6, 80, false);
        String script = NativeLib.applyCommand(bottom.curve(), false, false) + "; " + NativeLib.applyCommand(top.curve(), true, false);
        check(Arrays.equals(NativeLib.parseScript(script, false), bottom.curve()), "wrong Bottom curve");
        check(Arrays.equals(NativeLib.parseScript(script, true), top.curve()), "wrong Top curve");
    }

    /** Profiles saved by version 0.6 and earlier: "echo '0x39 ...' > path", many rows or one. */
    static void testOlderScriptsStillLoad() {
        for (Panel p : panels()) {
            p.movePoint(0, 7, 58, false);
            String one = NativeLib.applyCommand(p.curve(), p.top, false);
            for (String old : new String[]{one, "#!/system/bin/sh\n" + one.replace("; ", "\n") + "\n", one.replace('\'', '"')}) {
                check(Arrays.equals(NativeLib.parseScript(old, p.top), p.curve()), "an older script reads differently");
            }
        }
    }

    /** The hard rule for scripts run from Thor settings, on the ones that come with the release too. */
    static void testScriptsKeepToAynsLimits() throws Exception {
        File[] ready = new File("device-scripts").listFiles((dir, name) -> name.endsWith(".sh"));
        check(ready != null && ready.length >= 4, "ready-made scripts not found");
        for (File f : ready) {
            try {
                RootScripts.checkForAyn(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                throw new AssertionError(f.getName() + ": " + e.getMessage());
            }
        }
        String x = "x".repeat(255), comment = "true #" + "0".repeat(1017); // 255 and 1023 characters
        RootScripts.checkForAyn(x + "\n");
        RootScripts.checkForAyn(comment + "\n");
        for (String bad : new String[]{"", "\n", "no line end", "two\nrows\n", "#!/system/bin/sh\n", x + "x\n", comment + "0\n"}) {
            boolean refused = false;
            try { RootScripts.checkForAyn(bad); } catch (IllegalArgumentException e) { refused = true; }
            check(refused, "accepted " + bad.length() + " characters");
        }
    }

    /**
     * Runs a profile the way AYN's "Run script as Root" does, which passes on only the first 255 characters
     * of the row, and compares what arrives with what the app sends. Download is a temporary folder here.
     */
    static void testProfilesWorkInAynsRunner() throws Exception {
        for (Panel p : panels()) {
            File download = Files.createTempDirectory("download").toFile(), folder = new File(download, "ThorRescreen");
            File sent = new File(download, "sent.txt"), script = new File(folder, RootScripts.profileName(p, 5));
            try {
                String row = RootScripts.profile(p, script.getName());
                Files.createDirectory(folder.toPath());
                Files.write(script.toPath(), row.getBytes(StandardCharsets.UTF_8));
                Files.write(sent.toPath(), new byte[0]);
                String base = download.getPath().replace('\\', '/');
                String command = row.substring(0, 255)
                    .replace("/data/media/0/Download", base)
                    .replace(">" + (p.top ? ScriptBridge.TOP_TX : ScriptBridge.BOTTOM_TX), ">>" + base + "/sent.txt");
                check(command.contains(base + "/sent.txt"), "the script writes somewhere else");
                Process sh;
                try {
                    sh = new ProcessBuilder(System.getProperty("sh", "sh"), "-c", "PATH=/usr/bin:$PATH; " + command)
                        .redirectErrorStream(true).start();
                } catch (java.io.IOException noShell) {
                    return; // checkSyntax says so already
                }
                sh.getInputStream().readAllBytes();
                sh.waitFor();
                String app = p.hz60 ? NativeLib.init60HzCommand(p.curve()) : NativeLib.applyCommand(p.curve(), p.top, true);
                String want = ScriptBridge.toBridgeLines(app).replaceAll("(?m)^[BT] ", "");
                check(new String(Files.readAllBytes(sent.toPath()), StandardCharsets.UTF_8).equals(want), "the script sends something else");
            } finally {
                for (File f : new File[]{script, folder, sent, download}) f.delete();
            }
        }
    }

    static void testScripts() throws Exception {
        RootScripts s = new RootScripts("/data/media/0/test",
            path -> Files.newInputStream(new File("android/assets", path).toPath()));
        String start = s.start(), su = s.startThroughSu(), flash = s.dtboFlash(false);
        for (String script : new String[]{start, su, flash, s.dtboFlash(true), s.dtboBackup()}) {
            check(!script.contains("\r"), "Windows line ends");
            check(!script.contains("\n##"), "a developer note was left in");
            check(!script.matches("(?s).*@[A-Z0-9_]+@.*"), "a placeholder was left in");
            checkSyntax(script);
        }
        check(start.startsWith("#!/system/bin/sh\n") && su.startsWith("#!/system/bin/sh\n"), "no #! line");
        // The daemon is only text to the start script, so its own syntax needs a check of its own.
        String daemon = start.substring(start.indexOf("<<'THOR_BRIDGE_EOF'\n") + 20, start.indexOf("\nTHOR_BRIDGE_EOF\n") + 1);
        checkSyntax(daemon);
        check(daemon.contains("\nVERSION=" + ScriptBridge.VERSION + "\n"), "the bridge's version differs from the app's");
        check(!start.contains("0x39"), "the bridge script holds a curve, so it would change with every edit");
        check(start.contains("echo APPLY") && !su.contains("echo APPLY"), "only the user's script applies at once");
        // Later messages say "Do not reboot": those belong to the read-back after the write.
        check(flash.contains("bootloader is locked") && flash.indexOf("dd if=") > flash.lastIndexOf("Aborted."),
            "a safety check is missing or comes after the DTBO is written");
        check(daemon.contains("rate_1() {\n" + RootScripts.keep120(true) + "\n}") && RootScripts.keep120(true).contains("frame_rate 0 "),
            "Keep 120 Hz on must be Android's 'never'");
        check(daemon.contains("rate_0() {\n" + RootScripts.keep120(false) + "\n}") && RootScripts.keep120(false).contains("frame_rate 1 "),
            "Keep 120 Hz off must be Android's default");
        check(daemon.contains("pixel_refresh() {\n" + RootScripts.pixelRefresh() + "\n}") && daemon.contains("REFRESH) job=pixel_refresh"),
            "Refresh is missing from the bridge");
        check(daemon.contains(flash) && daemon.contains(s.dtboFlash(true)), "the bridge flashes in another way");
    }

    /** The app's command, the bridge's line for it, and the check the bridge makes before using one. */
    static void testSoftwareReachesTheBridgeAsNumbersOnly() throws Exception {
        StringBuilder numbers = new StringBuilder();
        for (int v : Panel.software(true).stock) numbers.append(' ').append(v);
        String helper = "LD_LIBRARY_PATH=/a:/b '/data/app/~~x==/com.thor.fix120hz-y==/lib/arm64/libthor_color.so' ";
        check(("SOFT T" + numbers + "\nSOFT B off\n").equals(ScriptBridge.toBridgeLines(helper + "T" + numbers + "; " + helper + "B off")), "the bridge lines differ");
        for (String bad : new String[]{"X off", "T $(id)", "T 1 a", "T", "T off off", "B 1 | id"}) {
            check(ScriptBridge.toBridgeLines(helper + bad) == null, "accepted " + bad);
        }
        String daemon = new String(Files.readAllBytes(new File("android/assets/scripts/bridge_daemon.sh").toPath()), StandardCharsets.UTF_8).replace("\r", "");
        String soft = daemon.substring(daemon.indexOf("soft_ok() {"), daemon.indexOf("# send_soft"));
        String test = soft + "for x in 'B off' 'T off' 'T 0 40 1023'; do soft_ok \"$x\" || echo \"refused $x\"; done\n"
            + "for x in '' T 'T ' off 'X off' 'T $(id)' 'T 1 a' 'T *' 'B 1;id' 'B -1' 'T off off' 'TB 1'; do soft_ok \"$x\" && echo \"accepted $x\"; done; echo end\n";
        Process sh;
        try {
            sh = new ProcessBuilder(System.getProperty("sh", "sh")).redirectErrorStream(true).start();
        } catch (java.io.IOException noShell) {
            return; // checkSyntax says so already
        }
        try (java.io.OutputStream in = sh.getOutputStream()) { in.write(test.getBytes(StandardCharsets.UTF_8)); }
        String said = new String(sh.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        check(said.equals("end"), "the bridge's check of a software curve: " + said);
    }

    /** Only Flash DTBO in Settings may write the partition: nothing the curve buttons run may lead there. */
    static void testCurveButtonsNeverFlash() throws Exception {
        for (String file : new String[]{"ui/CurveEditor", "ui/SliderDrawer", "control/PanelControl", "control/ProfileFiles"}) {
            String code = new String(Files.readAllBytes(
                new File("android/src/com/thor/fix120hz", file + ".java").toPath()), StandardCharsets.UTF_8);
            check(!code.contains("app.dtbo") && !code.contains("dtboFlash"), file + " reaches the DTBO tools");
        }
    }

    static void testMisspelledPlaceholdersFail() {
        try {
            RootScripts.render("x", "rm @NOPE@", new HashMap<>());
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("an unknown name was accepted");
    }

    /** Uses sh -n where there is an sh (Git for Windows has one). It only parses the script. */
    private static void checkSyntax(String script) throws Exception {
        File f = File.createTempFile("rescreen", ".sh");
        try {
            Files.write(f.toPath(), script.getBytes(StandardCharsets.UTF_8));
            Process p;
            try {
                p = new ProcessBuilder(System.getProperty("sh", "sh"), "-n", f.getPath()).redirectErrorStream(true).start();
            } catch (java.io.IOException noShell) {
                System.out.println("note: no sh found, script syntax not checked");
                return;
            }
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(p.waitFor() == 0, out);
        } finally {
            f.delete();
        }
    }
}
