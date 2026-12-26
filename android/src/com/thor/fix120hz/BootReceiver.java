package com.thor.fix120hz;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.thor.fix120hz.control.Prefs;

/**
 * Root mode: puts the curves back after a reboot, without opening the app. Non-root can't do this,
 * because only the user can run the start script from Thor settings.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        Prefs prefs = new Prefs(context);
        // Until the first launch has checked for root, count as non-root.
        if (prefs.scriptMode(true) || !prefs.applyAtBoot() || !prefs.keepAlive()) return;
        context.startForegroundService(
            new Intent(context, RescreenService.class).setAction(RescreenService.ACTION_BOOT));
    }
}
