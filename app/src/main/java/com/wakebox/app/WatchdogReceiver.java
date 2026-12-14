package com.wakebox.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class WatchdogReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Prefs p = new Prefs(context);
        if (p.loggedIn() && Prefs.MODE_HOST.equals(p.mode())) {
            HostService.start(context);   // does nothing harmful if it is already running
        }
    }
}
