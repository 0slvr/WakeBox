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
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final Context app = getApplicationContext();
        final Prefs p = new Prefs(app);

        if (!p.loggedIn() || !Prefs.MODE_CONTROLLER.equals(p.mode()) || p.mac().length() == 0) {
            toast(app, Lang.str(app, R.string.toast_open_app));
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }

        if (p.wakeToken().equals(getIntent().getStringExtra("tok"))) {
            send(app, p);
            return;
        }
        // opened by something that is not our widget or shortcut (or an old shortcut): ask first
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage(Lang.str(this, R.string.wake_confirm))
                .setPositiveButton(android.R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        send(app, p);
                    }
                })
                .setNegativeButton(android.R.string.cancel, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        finish();
                    }
                })
                .setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
                    public void onCancel(android.content.DialogInterface d) {
                        finish();
                    }
                })
                .show();
    }

    /** Stays open (invisible, lets touches through) until the signal is sent, so the system does not stop it. */
    private void send(final Context app, final Prefs p) {
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        toast(app, Lang.str(app, R.string.toast_sending));
        new Thread(new Runnable() {
            public void run() {
                Waker.Outcome o = Waker.wakeQuick(app, p);
                toast(app, o.title.length() > 0 ? o.title + "\n" + o.msg : o.msg);
                runOnUiThread(new Runnable() {
                    public void run() {
                        finish();
                    }
                });
            }
        }).start();
    }
}
