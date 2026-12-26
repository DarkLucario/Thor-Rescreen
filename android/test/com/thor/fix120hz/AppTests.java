package com.thor.fix120hz;

import android.content.SharedPreferences;
import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * Tests for the parts of the app that need no Android device: the curve model and the root scripts.
 * tools/test.ps1 runs them on the PC against the Rust library. Every method named test... is a test.
 */
final class AppTests {
    public static void main(String[] args) throws Exception {
        int failed = 0, passed = 0;
        for (Method m : AppTests.class.getDeclaredMethods()) {
            if (!m.getName().startsWith("test")) continue;
            try {
                m.invoke(null);
                passed++;
            } catch (java.lang.reflect.InvocationTargetException e) {
                failed++;
                System.out.println("FAILED " + m.getName());
                e.getCause().printStackTrace(System.out);
            }
        }
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------ curves

    static void test75IsFactoryOnEverySlider() {
        for (Panel p : panels()) {
            p.setCurve(p.stock.clone());
            for (int s = 0; s < Panel.SLIDERS; s++) {
                check(p.sliders()[s] == 75 && p.stockSliders()[s] == 75, "slider " + s + " is not 75 at factory");
                slide(p, s, 75);
                check(Arrays.equals(p.curve(), p.stock), "slider " + s + " at 75 changed the factory curve");
            }
            for (int i = 0; i < p.stock.length; i++) check(p.level(i, p.stock[i]) == 75, "factory is not level 75");
        }
    }

    /** From the factory curve the sliders do what they always did, the same as the desktop tuner's. */
    static void testSlidersMatchTheLibrary() {
        int[] want = {75, 44, 48, 51, 51, 29, 40, 50, 51, 36, 44, 51, 52};
        double[] factors = new double[13];
        for (int s = 0; s < 13; s++) factors[s] = want[s] / 75.0;
        Panel p = Panel.bottom120();
        check(Arrays.equals(p.curve(), NativeLib.sliderCurves(false, factors)), "the curves differ");
        int[] now = p.sliders();
        for (int s = 1; s < 13; s++) check(now[s] == want[s], "slider " + s + " shows " + now[s] + ", not " + want[s]);
    }

    /** The bug this replaced: dragging the line left the sliders where they were. */
    static void testDraggingTheLineMovesItsSlider() {
        for (Panel p : panels()) {
            p.setCurve(p.stock.clone());
            for (int c = 0; c < 3; c++) {
                for (int k = 0; k < 4; k++) {
                    int point = p.sliderPoints[k], i = c * p.points + point, s = 1 + 4 * c + k;
                    p.setCurve(p.stock.clone());
                    // The Top's darkest points are a few register steps from the brightest it can go.
                    p.movePoint(c, point, !p.top ? 60 : k == 0 ? 150 : 90, false);
                    int now = p.sliders()[s];
                    check(now != 75 && now == Math.round(Math.min(100, p.level(i, p.curve()[i]))),
                        p.title() + " slider " + s + " shows " + now);
                    check(p.sliders()[Panel.ALL] != 75 || Math.abs(now - 75) < 7, "All ignored the line");
                }
            }
        }
    }

    /** A slider ends up where it is put, and the other sliders of its color stay put. */
    static void testEachSliderSetsItsOwnPart() {
        for (Panel p : panels()) {
            for (int s = 1; s <= 12; s++) {
                for (int value : p.top ? new int[]{77, 80} : new int[]{68, 72, 78}) {
                    p.setCurve(p.stock.clone());
                    slide(p, s, value);
                    int[] now = p.sliders();
                    for (int o = 1; o <= 12; o++) {
                        check(now[o] == (o == s ? value : 75), p.title() + ": slider " + s + " to " + value + " put " + o + " at " + now[o]);
                    }
                    for (int i = 0; i < p.stock.length; i++) {
                        check(i / p.points == (s - 1) / 4 || p.curve()[i] == p.stock[i], "another color moved");
                    }
                }
            }
            for (int value : new int[]{80, 90}) {
                p.setCurve(p.stock.clone());
                slide(p, Panel.ALL, value);
                check(p.sliders()[Panel.ALL] == value && p.sliders()[Panel.CONTRAST] == 75, "All to " + value);
            }
            p.setCurve(p.stock.clone());
            slide(p, Panel.CONTRAST, 80);
            check(p.sliders()[Panel.CONTRAST] == 80 && p.sliders()[2] == 75, "Contrast");
        }
    }

    /** One slider step always shows, even where a panel step is coarse. */
    static void testSlidersStepByOne() {
        for (Panel p : panels()) {
            for (int s = 0; s < Panel.SLIDERS; s++) {
                for (int step : new int[]{1, -1}) {
                    p.setCurve(p.stock.clone());
                    // The Top's White can hardly go darker, which also holds All and Contrast back.
                    if (p.top && step < 0 && (s == 0 || s == 13 || s % 4 == 0 || s % 4 == 3)) continue;
                    for (int n = 1; n <= 4; n++) {
                        slide(p, s, 75 + step * n);
                        check(p.sliders()[s] == 75 + step * n, p.title() + " slider " + s + " stuck at " + p.sliders()[s]);
                    }
                }
            }
        }
    }

    static void testSlidersKeepDrawnDetails() {
        for (Panel p : panels()) {
            p.setCurve(p.stock.clone());
            int between = p.sliderPoints[1] - 3;
            p.movePoint(1, between, 79, false);
            int[] drawn = p.curve().clone();
            p.grabSlider();
            p.moveSlider(6, 85);
            check(!Arrays.equals(p.curve(), drawn), "the slider did nothing");
            p.moveSlider(6, 60);
            p.moveSlider(6, 75);
            check(Arrays.equals(p.curve(), drawn), "moving a slider and back lost the drawn detail");
        }
    }

    static void testBottomStartsWithThe120HzFix() throws Exception {
        Panel p = Panel.bottom120();
        check(Arrays.equals(p.curve(), NativeLib.parseScript(readyMade("apply_120hz_fix.sh"), false)),
            "the Bottom does not start with the curve in apply_120hz_fix.sh");
        check(!Arrays.equals(p.curve(), p.stock), "the fix is the factory curve");
    }

    static void testThe60HzCurveStartsFactoryAndIsSeparate() throws Exception {
        Panel hz60 = Panel.bottom60(), hz120 = Panel.bottom120();
        check(Arrays.equals(hz60.curve(), hz60.stock), "60 Hz does not start from the factory curve");
        check(Arrays.equals(hz60.curve(), NativeLib.parseScript(readyMade("restore_60hz.sh"), false)), "restore_60hz.sh differs");
        String before = state(hz120);
        slide(hz60, 0, 60);
        Map<String, Object> disk = new HashMap<>();
        hz60.save(prefs(disk).edit());
        hz120.load(prefs(disk));
        check(state(hz120).equals(before), "the 60 Hz curve changed the 120 Hz one");
        Panel again = Panel.bottom60();
        again.load(prefs(disk));
        check(state(again).equals(state(hz60)), "the 60 Hz curve was not kept");
    }

    /** The level range drawn on the graph is what each point can really reach. */
    static void testReachablePartOfTheGraph() {
        for (Panel p : panels()) {
            for (int i = 1; i < p.points; i++) {
                double far = p.top ? p.lowest[i] : p.highest[i];
                boolean reached = false;
                for (int c = 0; c < 3; c++) {
                    double limit = p.level(c * p.points + i, p.max);
                    check(p.top ? limit >= far - 0.01 : limit <= far + 0.01, "point " + i + " goes past the shading");
                    reached |= Math.abs(limit - far) < 0.01;
                }
                check(reached, "no color reaches the shading at point " + i);
            }
        }
    }

    /** Every point of every color, by touch and by D-pad: only that point's color and direction move. */
    static void testEveryPointMovesTheRightWay() {
        for (Panel p : panels()) {
            for (int c = 0; c < 3; c++) {
                for (int point = 1; point < p.points; point++) {
                    for (int step : new int[]{-1, 1}) {
                        p.setCurve(p.stock.clone());
                        int i = c * p.points + point;
                        int target = p.value(i, p.nextLevel(c, point, step));
                        p.movePoint(c, point, (float) p.nextLevel(c, point, step), false);
                        int v = p.curve()[i];
                        check(v == target, "point " + point + " did not land where asked");
                        boolean brighter = p.top ? v < p.stock[i] : v > p.stock[i];
                        check(v != p.stock[i] && brighter == (step > 0), p.title() + " point " + point + " went the wrong way");
                        for (int k = 0; k < p.stock.length; k++) {
                            check(k / p.points == c || p.curve()[k] == p.stock[k], "another color moved");
                        }
                        checkValid(p);
                    }
                }
            }
        }
    }

    static void testHigherIsBrighterOnBothPanels() {
        for (Panel p : panels()) {
            p.setCurve(p.stock.clone());
            int point = p.points / 2;
            p.movePoint(0, point, 60, false);
            check(p.level(point, p.curve()[point]) < 75, "level 60 is not darker");
            check(p.top == p.curve()[point] > p.stock[point], "wrong direction in register values");
        }
    }

    static void testUndoBringsBackSliders() {
        for (Panel p : panels()) {
            p.pushUndo();
            p.movePoint(0, 5, 60, false);
            String edited = state(p);
            p.pushUndo();
            slide(p, 2, 50);
            String moved = state(p);
            p.pushUndo();
            p.setCurve(p.stock.clone());
            check(p.undo() && state(p).equals(moved), "Undo after Stock");
            check(p.undo() && state(p).equals(edited), "Undo after a slider");
            check(p.redo() && state(p).equals(moved), "Redo");
        }
    }

    /** Version 0.6 and earlier saved sliders apart from the curve. What the panel showed must not change. */
    static void testCurvesOfOlderVersionsStayTheSame() {
        for (Panel p : panels()) {
            p.movePoint(1, 8, 58, false);
            StringBuilder curve = new StringBuilder(), drawn = new StringBuilder();
            for (int v : p.curve()) {
                curve.append(curve.length() == 0 ? "" : ",").append(v);
                drawn.append(drawn.length() == 0 ? "" : ",").append(v * 1.25);
            }
            Map<String, Object> disk = new HashMap<>();
            String side = p.top ? "_top" : p.hz60 ? "_bottom60" : "_bottom";
            disk.put("vals" + side, "60,75,75,75,75,75,75,75,75,75,75,75,75");
            disk.put("exact" + side, curve.toString());
            disk.put("drawn" + side, drawn.toString());
            disk.put("contrast" + side, 80);
            Panel updated = p.top ? Panel.top() : p.hz60 ? Panel.bottom60() : Panel.bottom120();
            updated.load(prefs(disk));
            check(Arrays.equals(updated.curve(), p.curve()), "the update changed the curve");
        }
    }

    static void testUndoSkipsGrabsThatMovedNothing() {
        Panel p = Panel.bottom120();
        String start = state(p);
        p.pushUndo();
        p.movePoint(0, 5, 60, false);
        p.pushUndo();
        p.pushUndo();
        check(p.undo() && state(p).equals(start), "the first Undo did nothing visible");
        check(!p.undo(), "nothing should be left to undo");
    }

    /** Random use: the curve always stays valid, survives a restart, and Undo and Redo retrace every step. */
    static void testRandomUse() {
        Random r = new Random(5);
        for (int run = 0; run < 60; run++) {
            Panel p = panels()[run % 3];
            String[] states = new String[41];
            states[0] = state(p);
            int steps = 0;
            for (int k = 0; k < 40; k++) {
                p.pushUndo();
                int point = 1 + r.nextInt(p.points - 1);
                switch (r.nextInt(5)) {
                    case 0: case 1: p.movePoint(r.nextInt(3), point, r.nextFloat() * 160, r.nextBoolean()); break;
                    case 2: slide(p, r.nextInt(Panel.SLIDERS), 1 + r.nextInt(100)); break;
                    case 3: slide(p, r.nextInt(Panel.SLIDERS), 70 + r.nextInt(10)); break;
                    default: if (r.nextInt(4) == 0) p.setCurve(p.stock.clone());
                }
                checkValid(p);
                if (!state(p).equals(states[steps])) states[++steps] = state(p);
            }
            Map<String, Object> disk = new HashMap<>();
            p.save(prefs(disk).edit());
            Panel restarted = panels()[run % 3];
            restarted.load(prefs(disk));
            check(state(restarted).equals(state(p)), "a restart changed the curve");
            for (int k = steps - 1; k >= 0; k--) check(p.undo() && state(p).equals(states[k]), "Undo step " + k);
            check(!p.undo(), "too many Undo steps");
            for (int k = 1; k <= steps; k++) check(p.redo() && state(p).equals(states[k]), "Redo step " + k);
        }
    }

    static void testDamagedSettingsFallBackToDefaults() {
        for (Panel p : panels()) {
            String fresh = Arrays.toString(p.curve());
            Map<String, Object> disk = new HashMap<>();
            String side = p.top ? "_top" : p.hz60 ? "_bottom60" : "_bottom";
            disk.put("vals" + side, "junk");
            disk.put("exact" + side, "1,2,3");
            disk.put("fine" + side, "NaN");
            p.load(prefs(disk));
            checkValid(p);
            check(Arrays.toString(p.curve()).equals(fresh), "not the default curve");
        }
    }

    // ------------------------------------------------------------------ profiles, packets and scripts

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
        check(daemon.contains(flash) && daemon.contains(s.dtboFlash(true)), "the bridge flashes in another way");
    }

    static void testMisspelledPlaceholdersFail() {
        try {
            RootScripts.render("x", "rm @NOPE@", new HashMap<>());
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("an unknown name was accepted");
    }

    // ------------------------------------------------------------------ helpers

    private static String readyMade(String name) throws Exception {
        return new String(Files.readAllBytes(new File("device-scripts", name).toPath()), StandardCharsets.UTF_8);
    }

    private static Panel[] panels() { return new Panel[]{Panel.bottom120(), Panel.bottom60(), Panel.top()}; }

    private static void slide(Panel p, int slider, int value) {
        p.grabSlider();
        p.moveSlider(slider, value);
    }

    private static String state(Panel p) {
        return Arrays.toString(p.curve()) + Arrays.toString(p.sliders());
    }

    private static void checkValid(Panel p) {
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < p.points; i++) {
                int v = p.curve()[c * p.points + i];
                check(v >= 0 && v <= p.max, "out of range: " + v);
                if (i > 1) check(v >= p.curve()[c * p.points + i - 1], "the curve falls at point " + i);
            }
        }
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

    /** SharedPreferences kept in a map. */
    private static SharedPreferences prefs(Map<String, Object> map) {
        ClassLoader loader = AppTests.class.getClassLoader();
        InvocationHandler put = (self, m, a) -> {
            if (m.getName().startsWith("put")) map.put((String) a[0], a[1]);
            return m.getReturnType() == SharedPreferences.Editor.class ? self : null;
        };
        Object editor = Proxy.newProxyInstance(loader, new Class<?>[]{SharedPreferences.Editor.class}, put);
        InvocationHandler get = (self, m, a) -> m.getName().equals("edit") ? editor
            : m.getName().equals("contains") ? map.containsKey(a[0]) : map.getOrDefault(a[0], a[1]);
        return (SharedPreferences) Proxy.newProxyInstance(loader, new Class<?>[]{SharedPreferences.class}, get);
    }

    private static void check(boolean ok, String problem) {
        if (!ok) throw new AssertionError(problem);
    }
}
