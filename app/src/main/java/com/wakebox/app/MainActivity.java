package com.wakebox.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.text.format.DateUtils;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends MainPart6 {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));
    }

    @Override
    protected void onCreate(Bundle s) {
        prefs = new Prefs(this);
        Ui.init(this);
        setTheme(Ui.dark ? R.style.AppDark : R.style.AppLight);
        super.onCreate(s);
        ui = new Handler(Looper.getMainLooper());
        if (s != null) screen = s.getInt("screen", SCREEN_HOME);
        if (s != null && Boxes.adding(prefs)) pairStep = s.getInt("pairstep", 0);   // keep "add a box" open across a rotation

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(Ui.bg);
        root = new LinearLayout(this);
        MainActivity old = current;
        current = (MainActivity) this;
        if (old != null && (s != null || old.sending)) adopt(old);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        root.setPadding(p, p, p, p);
        sv.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);
        if (Build.VERSION.SDK_INT >= 18) Focus.install(this);
        // tablets and TVs: keep a readable column in the middle instead of stretching across the screen
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(final View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                final int base = Ui.dp(v.getContext(), 16);
                final int side = Math.max(base, (r - l - Ui.dp(v.getContext(), 560)) / 2);
                if (side != v.getPaddingLeft()) v.post(new Runnable() {
                    public void run() { v.setPadding(side, base, side, base); }
                });
            }
        });
        Ui.insets(sv, true, true);
        applyBars();
        render();
        if (s != null) {
            // stay where the user was, e.g. after changing the mode in settings
            final ScrollView view = sv;
            final int y = s.getInt("scroll", 0);
            view.post(new Runnable() {
                public void run() { view.scrollTo(0, y); }
            });
        }
        syncFromAccount();
        if (s == null) Updater.check(this, false);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("screen", screen);
        out.putInt("pairstep", pairStep);
        out.putInt("scroll", ((ScrollView) root.getParent()).getScrollY());
    }

    @Override
    protected void onResume() {
        super.onResume();
        Updater.resume(this);
        if (!firstResume) Updater.check(this, false);   // also when coming back to an app left open
        firstResume = false;
        if (inviteShown) startInvites();
        if (prefs.loggedIn() && Prefs.MODE_HOST.equals(prefs.mode())) {
            HostService.start(this);
            if (!batteryAsked) {
                batteryAsked = true;
                askBattery();
            }
        }
        if (prefs.loggedIn() && Prefs.MODE_CONTROLLER.equals(prefs.mode()) && prefs.monitor()) {
            if (Build.VERSION.SDK_INT >= 33 && !prefs.notifAsked()) {
                prefs.setNotifAsked();
                askNotificationPermission();
            }
            if (Build.VERSION.SDK_INT >= 21) MonitorJob.schedule(this);
        }
        if (isControllerHome()) {
            checkBox(false);
            ui.removeCallbacks(autoCheck);
            ui.postDelayed(autoCheck, AUTO_MS);
            refreshPcStatus(true);   // the computer may have changed while the app was in the background
            ui.removeCallbacks(lanCheck);
            ui.postDelayed(lanCheck, 20000L);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(autoCheck);
        ui.removeCallbacks(lanCheck);
        stopInvites();
        prefs.snapshot();   // keep the private safety copy of the account up to date
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SCAN && res == RESULT_OK && data != null) {
            String c = Pairing.extract(data.getStringExtra(ScanActivity.EXTRA_TEXT));
            if (c != null) {
                scannedCode = c;
                pairStep = 2;
                render();
                toast(t(R.string.scan_ok));
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (drawer != null) {
            closeDrawer();
            return;
        }
        if (boxPairing) {
            cancelBoxPairing();
        } else if (!prefs.loggedIn() && pairStep != 0) {
            pairStep = 0;
            render();
        } else if (prefs.loggedIn() && screen != SCREEN_HOME) {
            goBack();
        } else if (prefs.loggedIn() && pcEdit != -1) {
            pcEdit = -1;   // close the computer form, not the app
            render();
        } else {
            super.onBackPressed();
        }
    }
}
