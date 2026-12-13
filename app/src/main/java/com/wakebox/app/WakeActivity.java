package com.wakebox.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/** Invisible activity: opened by the home-screen shortcut or widget, sends the wake command, closes. */
public class WakeActivity extends Activity {

    private static void toast(final Context app, final String text) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            public void run() {
                Toast.makeText(app, text, Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final Context app = getApplicationContext();
        final Prefs p = new Prefs(app);

        if (!p.loggedIn() || !Prefs.MODE_CONTROLLER.equals(p.mode()) || p.mac().length() == 0) {
            toast(app, "افتح التطبيق أولاً وسجّل الدخول على الجوال");
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }

        toast(app, "جاري إرسال أمر التشغيل...");
        new Thread(new Runnable() {
            public void run() {
                boolean ok = Net.sendWake(app, p);
                toast(app, ok ? "تم إرسال أمر التشغيل ✓" : "فشل الإرسال، تأكد من الإنترنت");
            }
        }).start();
        finish();
    }
}
