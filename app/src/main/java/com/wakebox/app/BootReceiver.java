package com.wakebox.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Prefs p = new Prefs(context);
        if (p.loggedIn() && Prefs.MODE_HOST.equals(p.mode())) {
            HostService.start(context);
        } else if (p.loggedIn() && p.monitor() && Build.VERSION.SDK_INT >= 21) {
            MonitorJob.schedule(context);
        }
    }
}
