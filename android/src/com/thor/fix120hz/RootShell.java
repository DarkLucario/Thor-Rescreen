package com.thor.fix120hz;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One long-lived su session, shared by the app and the service. */
final class RootShell {
    private RootShell() {}

    interface Callback {
        void onDone(String err);
    }

    private static final ExecutorService QUEUE = Executors.newSingleThreadExecutor();
    /** Several threads share the shell; each command must read its own reply before the next starts. */
    private static final Object SHELL_LOCK = new Object();
    private static Process suProc;
    private static BufferedWriter suIn;
    private static BufferedReader suOut;

    /** Runs a task on the background queue that panel commands use, in order. */
    static void post(Runnable task) { QUEUE.execute(task); }

    private static synchronized void ensureShell() throws Exception {
        if (suProc != null) {
            try {
                suProc.exitValue();
                closeShell();
            } catch (IllegalThreadStateException alive) {
                return;
            }
        }
        suProc = new ProcessBuilder("su").redirectErrorStream(true).start();
        suIn = new BufferedWriter(new OutputStreamWriter(suProc.getOutputStream()), 8192);
        suOut = new BufferedReader(new InputStreamReader(suProc.getInputStream()), 4096);
    }

    private static synchronized void closeShell() {
        try { if (suIn != null) suIn.close(); } catch (Exception ignored) {}
        try { if (suOut != null) suOut.close(); } catch (Exception ignored) {}
        try { if (suProc != null) suProc.destroy(); } catch (Exception ignored) {}
        suIn = null;
        suOut = null;
        suProc = null;
    }

    /**
     * Runs a command as root and waits. Null on success, else the error. Not for the UI thread.
     * Without root, plain panel writes go through the bridge and everything else is refused.
     */
    static String exec(String cmd) {
        if (ScriptBridge.scriptMode) {
            // Non-root: hand plain DSI packet writes to the Run-Script-as-Root bridge.
            String lines = ScriptBridge.toBridgeLines(cmd);
            if (lines == null) return "This action needs a script in non-root mode";
            return ScriptBridge.send(lines);
        }
        synchronized (SHELL_LOCK) {
            return execInShell(cmd);
        }
    }

    private static String execInShell(String cmd) {
        final String marker = "__THOR_DONE_" + System.nanoTime() + "__";
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                ensureShell();
                suIn.write(cmd);
                suIn.write("\necho " + marker + ":$?\n");
                suIn.flush();
                StringBuilder out = new StringBuilder();
                String line;
                while ((line = suOut.readLine()) != null) {
                    if (line.startsWith(marker + ":")) {
                        int code = 0;
                        try {
                            code = Integer.parseInt(line.substring(marker.length() + 1).trim());
                        } catch (NumberFormatException ignored) {}
                        if (code == 0) return null;
                        String msg = out.toString().trim();
                        return "su exit " + code + (msg.isEmpty() ? "" : (": " + msg));
                    }
                    out.append(line).append('\n');
                }
                closeShell();
            } catch (Exception e) {
                closeShell();
                if (attempt == 1) return e.getMessage();
            }
        }
        return "Root shell failed";
    }

    /** Like exec, on the background queue. The callback runs there too. */
    static void execAsync(final String cmd, final Callback cb) {
        post(() -> {
            String err = exec(cmd);
            if (cb != null) cb.onDone(err);
        });
    }
}
