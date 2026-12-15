package com.wakebox.app;

import android.content.Context;

/** "just now", "5 min ago", "3 h ago", "2 d ago" in the app language. */
public class BoxAgo {
    public static String of(Context c, long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s < 45) return Lang.str(c, R.string.ago_now);
        long m = s / 60;
        if (m < 60) return Lang.str(c, R.string.ago_min, (int) Math.max(1, m));
        long h = m / 60;
        if (h < 48) return Lang.str(c, R.string.ago_hour, (int) h);
        return Lang.str(c, R.string.ago_day, (int) (h / 24));
    }
}
