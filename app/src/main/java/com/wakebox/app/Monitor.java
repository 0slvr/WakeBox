package com.wakebox.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Background check of the home box (phone side): tells you when it goes offline and when it is back. */
public class Monitor {

    /** One check. Blocking (up to ~25 s). Called by the background job. */
    public static void check(Context c) {
        Prefs p = new Prefs(c);
        if (!p.loggedIn() || !Prefs.MODE_CONTROLLER.equals(p.mode()) || !p.monitor()) return;

        int r = Waker.ping(c, p);
        if (r == Waker.PING_OFFLINE) r = Waker.ping(c, p);   // ask twice before believing it
        if (r == Waker.PING_DENIED) r = Waker.PING_ONLINE;   // it answered, so it is up (the app screen explains the refusal)
        if (r == Waker.PING_NO_NET) {
            AppLog.add(c, "background check: skipped (this phone has no internet)");
            return;   // nothing can be learned while the phone itself is offline
        }

        if (r == Waker.PING_ONLINE) {
            if (History.box(c, p, true)) {
                AppLog.add(c, "background check: the home box is back online");
                alert(c, 71, Lang.str(c, R.string.notif_box_on_title), Lang.str(c, R.string.notif_box_on_text));
            }
        } else {
            if (History.box(c, p, false)) {
                AppLog.add(c, "background check: the home box is offline");
                alert(c, 70, Lang.str(c, R.string.notif_box_off_title), Lang.str(c, R.string.notif_box_off_text));
            }
        }
    }

    private static void alert(Context c, int id, String title, String text) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel("alerts",
                        Lang.str(c, R.string.notif_channel), NotificationManager.IMPORTANCE_HIGH));
                b = new Notification.Builder(c, "alerts");
            } else {
                b = new Notification.Builder(c);
            }
            int f = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
            b.setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), f));
            nm.notify(id, b.build());
        } catch (Exception e) {
            // notifications may be blocked by the user
        }
    }
}
