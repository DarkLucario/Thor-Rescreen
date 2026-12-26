package com.thor.fix120hz;

import android.content.SharedPreferences;
import com.thor.fix120hz.curve.Panel;
import java.io.File;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Map;

/**
 * Runs the tests for the parts of the app that need no Android device. tools/test.ps1 does it on the PC, against
 * the Rust library. Every method named test... in the classes below is a test.
 */
final class AppTests {
    private static final Class<?>[] TESTS = {CurveTests.class, SoftwareTests.class, CalibrationTests.class, ScriptTests.class};

    public static void main(String[] args) throws Exception {
        int failed = 0, passed = 0;
        for (Class<?> tests : TESTS) {
            for (Method m : tests.getDeclaredMethods()) {
                if (!m.getName().startsWith("test")) continue;
                try {
                    m.invoke(null);
                    passed++;
                } catch (InvocationTargetException e) {
                    failed++;
                    System.out.println("FAILED " + tests.getSimpleName() + "." + m.getName());
                    e.getCause().printStackTrace(System.out);
                }
            }
        }
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------ helpers for all of them

    static Panel[] panels() { return new Panel[]{Panel.bottom120(), Panel.bottom60(), Panel.top()}; }

    static Panel[] allPanels() {
        return new Panel[]{Panel.bottom120(), Panel.bottom60(), Panel.top(), Panel.software(true), Panel.software(false)};
    }

    static void slide(Panel p, int slider, int value) {
        p.grabSlider(slider);
        p.moveSlider(slider, value);
    }

    static String state(Panel p) {
        return Arrays.toString(p.curve()) + Arrays.toString(p.sliders());
    }

    static void checkValid(Panel p) {
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < p.points; i++) {
                int v = p.curve()[c * p.points + i];
                check(v >= 0 && v <= p.max, "out of range: " + v);
                if (i > 1) check(v >= p.curve()[c * p.points + i - 1], "the curve falls at point " + i);
            }
        }
    }

    /** SharedPreferences kept in a map. */
    static SharedPreferences prefs(Map<String, Object> map) {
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

    static void check(boolean ok, String problem) {
        if (!ok) throw new AssertionError(problem);
    }

    static Panel[] softwarePanels() { return new Panel[]{Panel.software(true), Panel.software(false)}; }

    static String readyMade(String name) throws Exception {
        return new String(Files.readAllBytes(new File("device-scripts", name).toPath()), StandardCharsets.UTF_8);
    }
}
