package com.wakebox.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Icon;
import android.os.Build;

public class ShortcutHelper {
    private static final String LABEL = "تشغيل الحاسبة";

    private static Bitmap icon(int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFD32F2F);
        c.drawCircle(size / 2f, size / 2f, size / 2f, p);
        p.setColor(0xFFFFFFFF);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(size * 0.09f);
        p.setStrokeCap(Paint.Cap.ROUND);
        RectF r = new RectF(size * 0.27f, size * 0.27f, size * 0.73f, size * 0.73f);
        c.drawArc(r, -60, 300, false, p);
        c.drawLine(size / 2f, size * 0.22f, size / 2f, size * 0.5f, p);
        return b;
    }

    /** Returns false if the launcher does not support adding shortcuts this way. */
    public static boolean pin(Context c) {
        Intent target = new Intent(c, WakeActivity.class);
        target.setAction(Intent.ACTION_MAIN);
        if (Build.VERSION.SDK_INT >= 26) {
            return pinModern(c, target);
        }
        Intent add = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
        add.putExtra(Intent.EXTRA_SHORTCUT_INTENT, target);
        add.putExtra(Intent.EXTRA_SHORTCUT_NAME, LABEL);
        add.putExtra(Intent.EXTRA_SHORTCUT_ICON, icon(192));
        c.sendBroadcast(add);
        return true;
    }

    private static boolean pinModern(Context c, Intent target) {
        ShortcutManager sm = (ShortcutManager) c.getSystemService(Context.SHORTCUT_SERVICE);
        if (sm == null || !sm.isRequestPinShortcutSupported()) return false;
        ShortcutInfo info = new ShortcutInfo.Builder(c, "wake")
                .setShortLabel(LABEL)
                .setIcon(Icon.createWithBitmap(icon(192)))
                .setIntent(target)
                .build();
        return sm.requestPinShortcut(info, null);
    }
}
