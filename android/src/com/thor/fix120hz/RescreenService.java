package com.thor.fix120hz;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import com.thor.fix120hz.access.RootShell;
import com.thor.fix120hz.access.ScriptBridge;
import com.thor.fix120hz.control.PanelControl;
import com.thor.fix120hz.control.Prefs;
import com.thor.fix120hz.curve.NativeLib;

/**
 * "Keep alive in background": re-applies the curves when the screens wake, if no bridge does it.
 * A bridge watches the screens and their refresh rate by itself.
 */
public class RescreenService extends Service {
    public static final String ACTION_STOP = "com.thor.fix120hz.ACTION_STOP";
    /** From BootReceiver: also apply the saved curves now. */
    static final String ACTION_BOOT = "com.thor.fix120hz.ACTION_BOOT";
    private static final String CHANNEL_ID = "thor_rescreen_bg";
    private static final int NOTIF_ID = 1201;

    private static volatile String wakeBottomCmd = "";
    private static volatile String wakeTopCmd = "";
    private static volatile boolean reapplyOnWake = false;

    private BroadcastReceiver screenReceiver;

    public static void setWakeState(boolean enabled, String bottomCmd, String topCmd) {
        reapplyOnWake = enabled;
        if (bottomCmd != null) wakeBottomCmd = bottomCmd;
        if (topCmd != null) wakeTopCmd = topCmd;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ScriptBridge.init(this);
        // Android may have restarted only the service, without the app: load what it needs.
        Prefs prefs = new Prefs(this);
        ScriptBridge.scriptMode = prefs.scriptMode(ScriptBridge.scriptMode);
        if (wakeBottomCmd.isEmpty() && wakeTopCmd.isEmpty()) {
            setWakeState(prefs.reapplyOnWake(), prefs.wakeBottomCommand(), prefs.wakeTopCommand());
        }
        createChannel();
        Notification notif = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!reapplyOnWake) return;
                if (!Intent.ACTION_SCREEN_ON.equals(intent.getAction())) return;
                final Context app = context.getApplicationContext();
                // SCREEN_ON can arrive before the kernel finishes the panel's power-on commands,
                // which would overwrite ours: wait, then apply.
                RootShell.post(() -> {
                    // A running bridge watches the panels itself and re-applies on wake (and after
                    // refresh-rate switches), so don't send everything twice. It is frozen during
                    // sleep, so wait for a fresh heartbeat instead of trusting its pid file.
                    if (ScriptBridge.isAlive(app) || ScriptBridge.awaitHeartbeat(app, 3000)) return;
                    if (ScriptBridge.scriptMode) return; // no other way in without the bridge
                    try { Thread.sleep(700); } catch (InterruptedException ignored) {}
                    String b = wakeBottomCmd;
                    String t = wakeTopCmd;
                    if (b != null && !b.isEmpty()) RootShell.exec(b);
                    if (t != null && !t.isEmpty()) RootShell.exec(t);
                });
            }
        };
        registerReceiver(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            if (!ScriptBridge.scriptMode) PanelControl.stopRootBridge(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_BOOT.equals(intent.getAction())) applyAfterBoot();
        return START_STICKY;
    }

    /** Root mode: sends the last curves, then starts the bridge that keeps them there. */
    private void applyAfterBoot() {
        final String bottom = wakeBottomCmd, top = wakeTopCmd;
        if (bottom.isEmpty() || top.isEmpty()) return; // the app has never been opened
        String saved = new Prefs(this).curve60Command();
        // Right after an update the 60 Hz curve has never been saved: use the factory one.
        final String curve60 = saved.isEmpty() ? NativeLib.applyCommand(NativeLib.stockCurves(false), false, true) : saved;
        RootShell.execAsync(bottom, null);
        RootShell.execAsync(top, err ->
            PanelControl.syncBridge(this, bottom + "; " + top, curve60, reapplyOnWake, true));
    }

    @Override
    public void onDestroy() {
        if (screenReceiver != null) {
            try { unregisterReceiver(screenReceiver); } catch (Exception ignored) {}
            screenReceiver = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
            CHANNEL_ID, "Thor Rescreen Background", NotificationManager.IMPORTANCE_MIN
        );
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        Intent stopIntent = new Intent(this, RescreenService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
        return new Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Thor Rescreen Active")
            .setContentText(ScriptBridge.scriptMode
                ? "Non-root mode: using the bridge"
                : "Persistent root DSI session ready")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(openPi)
            .addAction(new Notification.Action.Builder(null, "Stop", stopPi).build())
            .setOngoing(true)
            .build();
    }
}
