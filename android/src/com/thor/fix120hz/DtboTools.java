package com.thor.fix120hz;

import android.app.AlertDialog;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Bake DTBO and Flash DTBO: puts the Bottom's 120 Hz and 60 Hz curves into the device tree so they survive
 * reboots. This is the only part of the app that can stop the Thor from booting.
 *
 * Files in the app folder:
 *   dtbo_dump.img + dtbo_dump_slot.txt   fresh copy of the partition, not checked yet
 *   dtbo_stock.img + dtbo_slot.txt       the backup: always unpatched
 *   dtbo_patched.img                     the last bake
 */
final class DtboTools {
    private static final String STOCK_FLASHED = "Reflashed dtbo_stock.img! Reboot to restore stock.";

    private final MainActivity app;
    private final File dir;
    private final File dump, dumpSlot, stock, stockSlot, patched;

    DtboTools(MainActivity app) {
        this.app = app;
        dir = ScriptFiles.appFilesDir(app);
        dump = new File(dir, "dtbo_dump.img");
        dumpSlot = new File(dir, "dtbo_dump_slot.txt");
        stock = new File(dir, "dtbo_stock.img");
        stockSlot = new File(dir, "dtbo_slot.txt");
        patched = new File(dir, "dtbo_patched.img");
    }

    // ------------------------------------------------------------------ bake

    /** Builds the patched image. Nothing is flashed. */
    void bake() {
        if (noBridge()) return;
        app.status("Copying and baking the DTBO...");
        new Thread(() -> {
            String result;
            try {
                String err = asRoot("backup", app.control.scripts.dtboBackup());
                result = err != null ? "ERR: " + err : bakeFromBackup();
            } catch (Exception e) {
                result = "ERR: " + e.getMessage();
            }
            final String msg = result;
            app.runOnUiThread(() -> {
                app.status(msg);
                if (app.isFinishing() || app.isDestroyed()) return;
                new AlertDialog.Builder(app)
                    .setTitle("Bake DTBO (Not Flashed)")
                    .setMessage(msg + "\n\nStock backup: " + stock.getAbsolutePath())
                    .setPositiveButton("OK", null)
                    .show();
            });
        }).start();
    }

    private String bakeFromBackup() {
        // Drop the previous bake first: after a failure there must be nothing stale left to flash.
        if (patched.exists() && !patched.delete()) return "ERR: could not remove the previous patched image";
        String err = adoptDump();
        if (err != null) return "ERR: " + err;
        return NativeLib.bakeDtbo(stock.getAbsolutePath(), patched.getAbsolutePath(),
            new File(dir, "dtbo_patch_commands.dtsi").getAbsolutePath(), app.bottom.curve(), app.bottom60.curve());
    }

    /**
     * Checks a fresh copy of the partition. An unpatched one becomes the stock backup; a patched one
     * is thrown away and the existing backup is kept. Returns null, or why there is no usable backup.
     */
    private String adoptDump() {
        if (!dump.exists()) {
            String state = state(stock);
            if ("patched".equals(state)) return "the saved backup is itself patched, so it is not a stock DTBO";
            return "stock".equals(state) ? null : "the saved backup could not be read: " + state;
        }
        String state = state(dump);
        String slot = readSlot(dumpSlot);
        if (slot == null) return "the slot of the copied DTBO is unknown; back it up again";
        if ("stock".equals(state)) {
            // No slot file in between, so a half-finished swap can never pass the flash checks.
            if (stockSlot.exists() && !stockSlot.delete()) return "could not replace the old backup";
            if (!dump.renameTo(stock) || !dumpSlot.renameTo(stockSlot)) return "could not save the backup";
            return null;
        }
        dump.delete();
        dumpSlot.delete();
        if (!"patched".equals(state)) return "the active DTBO could not be read: " + state;
        if (!stock.exists() || !"stock".equals(state(stock))) {
            return "the active DTBO is already patched and there is no unpatched backup to bake from";
        }
        String have = readSlot(stockSlot);
        if (have == null) return "the active DTBO is already patched. Use Reflash Stock and reboot, then bake again";
        if (!have.equals(slot)) return "the active DTBO is already patched and the backup is from slot '" + have
            + "', not '" + slot + "'";
        return null;
    }

    // ------------------------------------------------------------------ flash

    void confirmFlash() {
        // Older versions could overwrite the stock backup with a patched image; never offer that as stock.
        String stockState = stock.exists() ? state(stock) : "missing";
        if (!"stock".equals(stockState)) {
            // Without a way back to stock, nothing gets flashed.
            app.status("patched".equals(stockState)
                ? "The saved stock backup is itself patched, so flashing is off. Restore an original DTBO first."
                : "Tap 'Bake DTBO' first before flashing.");
            return;
        }
        boolean hasPatched = patched.exists() && "patched".equals(state(patched));
        AlertDialog.Builder dlg = new AlertDialog.Builder(app)
            .setTitle("WARNING: Flash DTBO?")
            .setMessage(
                "FLASHING A KERNEL/DTBO PARTITION CARRIES RISK:\n"
                + "• A bad or incompatible DTBO can cause a bootloop or blank screen (soft-brick).\n"
                + "• Only proceed if your bootloader is unlocked and you know how to recover via fastboot.\n"
                + "• Copy your backup off-device first so you can run: fastboot flash dtbo_<slot> dtbo_stock.img\n\n"
                + "Patched: " + (hasPatched ? patched.length() + " bytes" : "not baked") + "\n"
                + "Stock backup: " + stock.getAbsolutePath() + "\n\n"
                + "Reboot required after flashing.")
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Reflash Stock", (d, w) ->
                flash(true, STOCK_FLASHED));
        if (hasPatched) {
            dlg.setPositiveButton("I Understand, Flash Now", (d, w) ->
                flash(false, "Flashed dtbo_patched.img! Reboot to apply."));
        }
        dlg.show();
    }

    /** Part of the Stock button: offers to write the original DTBO back, if there is a backup of it. */
    void offerStock() {
        if (!stock.exists()) return; // never baked here, so nothing was flashed from here either
        new Thread(() -> {
            if (!"stock".equals(state(stock))) return;
            app.runOnUiThread(() -> {
                if (app.isFinishing() || app.isDestroyed()) return;
                new AlertDialog.Builder(app)
                    .setTitle("Put the original DTBO back too?")
                    .setMessage("The factory curve is loaded. If you have flashed a patched DTBO, your baked curve comes back "
                        + "at the next boot unless the original image is written back.\n\n"
                        + "This writes " + stock.getName() + " to the DTBO partition, which carries some risk. "
                        + "Not needed if you never flashed one.")
                    .setPositiveButton("Flash original DTBO", (d, w) -> flash(true, STOCK_FLASHED))
                    .setNegativeButton("Curve only", null)
                    .show();
            });
        }).start();
    }

    private void flash(boolean toStock, String okMsg) {
        if (noBridge()) return;
        app.status("Flashing DTBO...");
        new Thread(() -> {
            String err = asRoot(toStock ? "stock" : "patched", app.control.scripts.dtboFlash(toStock));
            app.runOnUiThread(() -> {
                String msg = err == null ? okMsg : "Not flashed correctly: " + err;
                app.status(msg);
                if (app.isFinishing() || app.isDestroyed()) return;
                new AlertDialog.Builder(app).setTitle("Flash DTBO").setMessage(msg).setPositiveButton("OK", null).show();
            });
        }).start();
    }

    // ------------------------------------------------------------------ helpers

    private boolean noBridge() {
        if (!ScriptBridge.scriptMode || ScriptBridge.isAlive(app)) return false;
        app.control.askForBridge("DTBO needs root");
        return true;
    }

    /** Runs a DTBO job; null on success. The bridge has the same scripts built in. Not for the UI thread. */
    private String asRoot(String job, String body) {
        if (ScriptBridge.scriptMode) return ScriptBridge.dtbo(app, job);
        String name = "ThorRescreen_DTBO_" + job + "_Root.sh", path;
        try {
            path = ScriptFiles.writeBody(app, name, "#!/system/bin/sh\n" + body);
        } catch (Exception e) {
            return "Could not write " + name + ": " + e.getMessage();
        }
        return RootShell.exec("sh '" + path + "' </dev/null");
    }

    /** "stock", "patched" or "ERR: ...". */
    private static String state(File image) { return NativeLib.dtboState(image.getAbsolutePath()); }

    /** The slot suffix in a file ("_a"), "" if the file is empty, null if it is missing. */
    private static String readSlot(File f) {
        if (!f.exists()) return null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line = r.readLine();
            return line == null ? "" : line.trim();
        } catch (Exception e) {
            return null;
        }
    }
}
