package com.wakebox.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

/** Hides / shows the app icon in the launcher (used on the home box). The app keeps running either way. */
public class Stealth {
    private static ComponentName alias(Context c) {
        return new ComponentName(c.getPackageName(), "com.wakebox.app.Launcher");
    }

    public static boolean isHidden(Context c) {
        try {
            int st = c.getPackageManager().getComponentEnabledSetting(alias(c));
            return st == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (Exception e) {
            return false;
        }
    }

    public static void setHidden(Context c, boolean hidden) {
        try {
            c.getPackageManager().setComponentEnabledSetting(alias(c),
                    hidden ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception e) {
            // ignore
        }
    }
}
