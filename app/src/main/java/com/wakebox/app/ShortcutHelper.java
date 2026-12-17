package com.wakebox.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.os.Build;

public class ShortcutHelper {

    private static Bitmap icon(Context c) {
        Bitmap b = BitmapFactory.decodeResource(c.getResources(), R.drawable.logo);
        if (b == null) return null;
        return Bitmap.createScaledBitmap(b, 192, 192, true);
    }

    /** Returns false if the launcher does not support adding shortcuts this way. */
    public static boolean pin(Context c) {
        Intent target = new Intent(c, WakeActivity.class);
        target.setAction(Intent.ACTION_MAIN);
        target.putExtra("tok", new Prefs(c).wakeToken());
        String label = Lang.str(c, R.string.sc_label);
        if (Build.VERSION.SDK_INT >= 26) {
            return pinModern(c, target, label);
        }
        return false;   // Android 5-7: the old launcher broadcast needs an exported activity, which we do not allow
    }

    private static boolean pinModern(Context c, Intent target, String label) {
        ShortcutManager sm = (ShortcutManager) c.getSystemService(Context.SHORTCUT_SERVICE);
        if (sm == null || !sm.isRequestPinShortcutSupported()) return false;
        Bitmap b = icon(c);
        ShortcutInfo.Builder sb = new ShortcutInfo.Builder(c, "wake")
                .setShortLabel(label)
                .setIntent(target);
        if (b != null) sb.setIcon(Icon.createWithBitmap(b));
        return sm.requestPinShortcut(sb.build(), null);
    }
}
