package com.wakebox.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

public class WakeWidget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int i = 0; i < ids.length; i++) {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_wake);
            v.setTextViewText(R.id.widget_label, Lang.str(c, R.string.widget_label));
            Intent in = new Intent(c, WakeActivity.class);
            in.setAction("com.wakebox.app.WAKE");
            in.putExtra("tok", new Prefs(c).wakeToken());
            int f = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
            v.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(c, 0, in, f));
            m.updateAppWidget(ids[i], v);
        }
    }
}
