package com.wakebox.app;

import android.annotation.TargetApi;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/**
 * Quick Settings tile (Android 7+): one tap in the swipe-down panel wakes the selected computer, from any app.
 * Uses the same Waker.wake() as the widget and the home-screen shortcut. On a locked phone it asks for the
 * unlock first, so nobody can wake your PC from the lock screen.
 */
@TargetApi(24)
public class WakeTile extends TileService {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean busy = false;

    @Override
    public void onStartListening() {
        super.onStartListening();
        if (!busy) showIdle();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (isSecure() && isLocked()) {
            unlockAndRun(new Runnable() {
                public void run() {
                    wakeNow();
                }
            });
        } else {
            wakeNow();
        }
    }

    private void paint(int state, String subtitle) {
        Tile t = getQsTile();
        if (t == null) return;   // the panel is closed: nothing to draw on
        t.setLabel(Lang.str(this, R.string.widget_label));
        t.setIcon(Icon.createWithResource(this, R.drawable.ic_tile));
        t.setState(state);
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(subtitle);
        t.updateTile();
    }

    private void showIdle() {
        Prefs p = new Prefs(getApplicationContext());
        paint(Tile.STATE_INACTIVE, p.pcCount() > 1 ? p.pcName() : null);
    }

    private void wakeNow() {
        if (busy) return;
        final Context app = getApplicationContext();
        final Prefs p = new Prefs(app);
        if (!p.loggedIn() || !Prefs.MODE_CONTROLLER.equals(p.mode()) || p.mac().length() == 0) {
            Toast.makeText(app, Lang.str(app, R.string.toast_open_app), Toast.LENGTH_LONG).show();
            openApp();
            return;
        }
        busy = true;
        paint(Tile.STATE_ACTIVE, Lang.str(app, R.string.tile_sending));
        new Thread(new Runnable() {
            public void run() {
                final Waker.Outcome o = Waker.wakeQuick(app, p);
                ui.post(new Runnable() {
                    public void run() {
                        paint(o.ok ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE,
                                Lang.str(app, o.ok ? R.string.tile_ok : R.string.tile_fail));
                        Toast.makeText(app, o.title.length() > 0 ? o.title + "\n" + o.msg : o.msg, Toast.LENGTH_LONG).show();
                        ui.postDelayed(new Runnable() {
                            public void run() {
                                busy = false;
                                showIdle();
                            }
                        }, 4000);
                    }
                });
            }
        }).start();
    }

    @SuppressWarnings("deprecation")
    private void openApp() {
        Intent in = new Intent(this, MainActivity.class);
        in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, in,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        } else {
            startActivityAndCollapse(in);
        }
    }
}
