package com.wakebox.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

/** Wakes up every few minutes and restarts the listening service if the system (or a "cleaner" app) killed it. */
public class Watchdog {
    private static final long EVERY = 3 * 60 * 1000L;

    private static PendingIntent pi(Context c) {
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, 7, new Intent(c, WatchdogReceiver.class), f);
    }

    public static void schedule(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            am.setRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + EVERY, EVERY, pi(c));
        } catch (Exception e) {
            // ignore
        }
    }

    public static void cancel(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            am.cancel(pi(c));
        } catch (Exception e) {
            // ignore
        }
    }
}
