package com.wakebox.app;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;

import java.util.Arrays;

/** What we know about booting: is there electricity at the box, and how long each PC usually takes. */
class BootWatch {
    /** The home box's charger is its electricity sensor. */
    static boolean plugged(Context c) {
        Intent i = c.getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        boolean on = i == null || i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 1) != 0;
        if (on) sp(c).edit().putLong("powerAt", System.currentTimeMillis()).apply();
        return on;
    }

    /** Powered now or in the last 30 minutes. A box that simply lives on battery is not reported as a power cut. */
    static boolean hadPowerLately(Context c) {
        return plugged(c) || System.currentTimeMillis() - sp(c).getLong("powerAt", 0) < 1800000L;
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("wakebox_boot", Context.MODE_PRIVATE);
    }

    private static int[] times(Context c, String ip) {
        String s = sp(c).getString(ip, "");
        if (s.length() == 0) return new int[0];
        String[] a = s.split(",");
        int[] t = new int[a.length];
        for (int i = 0; i < a.length; i++) t[i] = Integer.parseInt(a[i]);
        return t;
    }

    /** Remembers the last 7 boot times of this PC. */
    static void record(Context c, String ip, int sec) {
        int[] t = times(c, ip);
        StringBuilder sb = new StringBuilder().append(sec);
        for (int i = 0; i < t.length && i < 6; i++) sb.append(',').append(t[i]);
        sp(c).edit().putString(ip, sb.toString()).commit();
    }

    /** Median boot time, or 0 when this PC was never measured. */
    static int usual(Context c, String ip) {
        int[] t = times(c, ip);
        if (t.length == 0) return 0;
        Arrays.sort(t);
        return t[t.length / 2];
    }

    /** How long to wait: learned from the slowest recent boot, generous while nothing is known. */
    static int limit(Context c, String ip) {
        int max = 0;
        for (int v : times(c, ip)) max = Math.max(max, v);
        return max == 0 ? 300 : Math.max(120, Math.min(420, max * 2 + 60));
    }

    static String note(Context c, String ip, long sec) {
        int u = usual(c, ip);
        if (u == 0) return Lang.str(c, R.string.step_pc_wait_t, Long.valueOf(sec));
        return Lang.str(c, sec > u * 3 / 2 + 15 ? R.string.step_pc_slow : R.string.step_pc_usual, Long.valueOf(sec), Integer.valueOf(u));
    }
}
