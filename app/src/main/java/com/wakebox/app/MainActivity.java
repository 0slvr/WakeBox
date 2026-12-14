package com.wakebox.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int SCREEN_HOME = 0;
    private static final int SCREEN_LOG = 1;
    private static final int SCREEN_TEST = 2;
    private static final int SCREEN_SETTINGS = 3;

    private Prefs prefs;
    private LinearLayout root;
    private Handler ui;
    private int screen = SCREEN_HOME;

    // home screen state
    private boolean fetching = false;
    private boolean sending = false;
    private String lastResult = "";
    private int linkBox = 0;
    private int linkPc = 0;
    private PowerButton power;
    private ChainView chain;
    private TextView hintView;
    private TextView resultView;
    private TextView titleView;
    private String lastTitle = "";
    // checklist of the last wake attempt: 0 idle, 1 working, 2 ok, 3 failed
    private final int[] stepState = new int[4];
    private final String[] stepNote = new String[]{"", "", "", ""};
    private LinearLayout stepsBox;
    private final TextView[] stepIcon = new TextView[4];
    private final TextView[] stepNoteView = new TextView[4];
    private long boxMs = 0;

    // home box status (controller only)
    private static final int BOX_UNKNOWN = 0;
    private static final int BOX_CHECKING = 1;
    private static final long AUTO_MS = 5 * 60 * 1000L;   // few messages: the free ntfy.sh server allows ~250 per day
    private int boxState = BOX_UNKNOWN;       // or Waker.PING_ONLINE / PING_OFFLINE / PING_NO_NET
    private long boxCheckedAt = 0;
    private TextView boxDot;
    private TextView boxText;
    private TextView boxSub;
    private final Runnable autoCheck = new Runnable() {
        public void run() {
            if (isControllerHome()) checkBox(false);
            ui.postDelayed(this, AUTO_MS);
        }
    };

    // test screen state
    private TextView testOut;
    private LinearLayout testBtns;
    private Button testStart;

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

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(Ui.bg);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        root.setPadding(p, p, p, p);
        sv.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);
        applyBars();
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("screen", screen);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.loggedIn() && Prefs.MODE_HOST.equals(prefs.mode())) {
            HostService.start(this);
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
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(autoCheck);
    }

    private boolean isControllerHome() {
        return prefs.loggedIn() && Prefs.MODE_CONTROLLER.equals(prefs.mode()) && screen == SCREEN_HOME;
    }

    @Override
    public void onBackPressed() {
        if (prefs.loggedIn() && screen != SCREEN_HOME) {
            screen = SCREEN_HOME;
            render();
        } else {
            super.onBackPressed();
        }
    }

    private void applyBars() {
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(Ui.bg);
            getWindow().setNavigationBarColor(Ui.bg);
        }
        if (Build.VERSION.SDK_INT >= 23 && !Ui.dark) {
            View d = getWindow().getDecorView();
            d.setSystemUiVisibility(d.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    private void render() {
        root.removeAllViews();
        power = null;
        chain = null;
        hintView = null;
        resultView = null;
        titleView = null;
        stepsBox = null;
        boxDot = null;
        boxText = null;
        boxSub = null;
        if (!prefs.loggedIn()) showLogin();
        else if (screen == SCREEN_LOG) showLog();
        else if (screen == SCREEN_TEST) showTest();
        else if (screen == SCREEN_SETTINGS) showSettings();
        else showHome();
    }

    // ---------------- shared pieces ----------------

    private String t(int id, Object... a) {
        return a.length == 0 ? getString(id) : getString(id, a);
    }

    private TextView body(String s) {
        TextView v = Ui.tv(this, s, 14, Ui.text2, false);
        v.setLineSpacing(0, 1.15f);
        return v;
    }

    private void header(String title, String subtitle, boolean back, boolean withSettings) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        if (!back) {
            ImageView logo = new ImageView(this);
            logo.setImageResource(R.drawable.logo);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42));
            lp.rightMargin = Ui.dp(this, 12);
            if (Build.VERSION.SDK_INT >= 17) lp.setMarginEnd(Ui.dp(this, 12));
            row.addView(logo, lp);
        }

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.tv(this, title, 22, Ui.text, true));
        if (subtitle != null) titles.addView(Ui.tv(this, subtitle, 13, Ui.text2, false));
        row.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (back) {
            TextView b = Ui.tv(this, t(R.string.btn_back), 15, Ui.accent, true);
            b.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    screen = SCREEN_HOME;
                    render();
                }
            });
            row.addView(b);
        } else if (withSettings) {
            TextView b = Ui.tv(this, t(R.string.settings), 15, Ui.accent, true);
            b.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    screen = SCREEN_SETTINGS;
                    render();
                }
            });
            row.addView(b);
        }
        Ui.add(root, row, 0);
    }

    private LinearLayout row2(View a, View b) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        int m = Ui.dp(this, 4);
        LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        la.setMargins(m, 0, m, 0);
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lb.setMargins(m, 0, m, 0);
        r.addView(a, la);
        r.addView(b, lb);
        return r;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    // ---------------- login ----------------

    private void showLogin() {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        top.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 84), Ui.dp(this, 84)));
        TextView name = Ui.tv(this, t(R.string.app_name), 30, Ui.text, true);
        name.setGravity(Gravity.CENTER);
        Ui.add(top, name, 10);
        TextView tag = Ui.tv(this, t(R.string.tagline), 15, Ui.text2, false);
        tag.setGravity(Gravity.CENTER);
        Ui.add(top, tag, 2);
        Ui.add(root, top, 8);

        LinearLayout card = Ui.card(this);
        card.addView(body(t(R.string.login_intro)));

        final EditText user = Ui.input(this, t(R.string.hint_username), false);
        final EditText pass = Ui.input(this, t(R.string.hint_password), true);
        Ui.add(card, user, 14);
        Ui.add(card, pass, 10);

        Ui.add(card, Ui.tv(this, t(R.string.role_label), 13, Ui.text2, true), 16);
        final int[] role = new int[]{0};
        final TextView roleDesc = body(t(R.string.role_phone_desc));
        final EditText mac = Ui.input(this, t(R.string.hint_mac), false);
        LinearLayout seg = Ui.segmented(this,
                new String[]{t(R.string.role_phone), t(R.string.role_box)}, 0, new Ui.Pick() {
                    public void on(int i) {
                        role[0] = i;
                        roleDesc.setText(i == 0 ? t(R.string.role_phone_desc) : t(R.string.role_box_desc));
                        mac.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
                    }
                });
        Ui.add(card, seg, 6);
        Ui.add(card, roleDesc, 8);
        Ui.add(card, mac, 8);

        final Button go = Ui.button(this, t(R.string.btn_continue), 0);
        Ui.add(card, go, 18);
        Ui.add(root, card, 18);

        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final String u = user.getText().toString().trim();
                final String pw = pass.getText().toString();
                final boolean host = role[0] == 1;
                final String macIn = mac.getText().toString().trim();
                final String m = (host || macIn.length() == 0) ? "" : Wol.normalize(macIn);
                if (u.length() == 0 || pw.length() < 6) {
                    toast(t(R.string.err_credentials));
                    return;
                }
                if (!host && macIn.length() > 0 && m == null) {
                    toast(t(R.string.err_mac_invalid));
                    return;
                }
                go.setEnabled(false);
                toast(t(R.string.saving));
                new Thread(new Runnable() {
                    public void run() {
                        String tp = null;
                        try {
                            tp = Crypto.topicFor(u, pw);
                        } catch (Exception e) {
                            // handled below
                        }
                        final String topic = tp;
                        ui.post(new Runnable() {
                            public void run() {
                                if (topic == null) {
                                    toast(t(R.string.err_generic));
                                    go.setEnabled(true);
                                    return;
                                }
                                prefs.saveLogin(u, topic, host ? Prefs.MODE_HOST : Prefs.MODE_CONTROLLER, host ? "" : m);
                                screen = SCREEN_HOME;
                                if (host) {
                                    AppLog.add(MainActivity.this, "logged in as the home box");
                                    askNotificationPermission();
                                    HostService.start(MainActivity.this);
                                    askBattery();
                                    render();
                                } else if (m.length() > 0) {
                                    AppLog.add(MainActivity.this, "logged in as a controller");
                                    render();
                                    linkMacBackground(m);
                                } else {
                                    AppLog.add(MainActivity.this, "logged in as a controller without a MAC, fetching it from the account");
                                    fetchMacFromHost();
                                }
                            }
                        });
                    }
                }).start();
            }
        });

        Ui.add(root, Ui.segmented(this, Lang.NAMES, Lang.index(this), new Ui.Pick() {
            public void on(int i) {
                Lang.set(MainActivity.this, Lang.CODES[i]);
                recreate();
            }
        }), 18);
    }

    // ---------------- home ----------------

    private int heroColor() {
        if (sending) return Ui.warn;
        if (lastResult.length() == 0) return Ui.accent;
        if (linkBox == 2 && linkPc == 2) return Ui.ok;
        if (linkBox == 3 || linkPc == 3) return Ui.danger;
        return Ui.accent;
    }

    private void refreshHero() {
        if (power != null) {
            power.setStyle(heroColor(), Ui.accentText);
            power.setBusy(sending);
        }
        if (chain != null) chain.setStates(linkBox, linkPc);
        if (hintView != null) {
            String h;
            if (sending) h = stepState[3] == 1 ? t(R.string.hero_waiting_pc) : t(R.string.hero_sending);
            else if (boxState == Waker.PING_OFFLINE) h = t(R.string.hero_hint_offline);
            else if (boxState == Waker.PING_NO_NET) h = t(R.string.hero_hint_nonet);
            else h = t(R.string.hero_hint);
            hintView.setText(h);
        }
        if (titleView != null) {
            titleView.setText(lastTitle);
            titleView.setTextColor(heroColor());
            titleView.setVisibility(lastTitle.length() == 0 ? View.GONE : View.VISIBLE);
        }
        if (resultView != null) {
            resultView.setText(lastResult);
            resultView.setVisibility(lastResult.length() == 0 ? View.GONE : View.VISIBLE);
        }
        if (stepsBox != null) {
            boolean any = false;
            for (int i = 0; i < 4; i++) {
                if (stepState[i] != 0) any = true;
                int st = stepState[i];
                String icon = st == 2 ? "✓" : (st == 3 ? "✗" : (st == 1 ? "…" : "○"));
                int col = st == 2 ? Ui.ok : (st == 3 ? Ui.danger : (st == 1 ? Ui.warn : Ui.text2));
                stepIcon[i].setText(icon);
                stepIcon[i].setTextColor(col);
                stepNoteView[i].setText(stepNote[i]);
                stepNoteView[i].setVisibility(stepNote[i].length() == 0 ? View.GONE : View.VISIBLE);
            }
            stepsBox.setVisibility(any ? View.VISIBLE : View.GONE);
        }
    }

    private LinearLayout stepRow(int i, int labelRes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        stepIcon[i] = Ui.tv(this, "○", 16, Ui.text2, true);
        stepIcon[i].setGravity(Gravity.CENTER);
        row.addView(stepIcon[i], new LinearLayout.LayoutParams(Ui.dp(this, 26), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.tv(this, t(labelRes), 14, Ui.text, false));
        stepNoteView[i] = Ui.tv(this, "", 12, Ui.text2, false);
        col.addView(stepNoteView[i]);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    /** Copies the live state of a wake attempt onto the screen. */
    private void applyOutcome(Waker.Outcome o) {
        linkBox = o.linkBox;
        linkPc = o.linkPc;
        stepState[0] = o.stepNet;
        stepState[1] = o.stepBox;
        stepState[2] = o.stepSend;
        stepState[3] = o.stepPc;
        stepNote[0] = o.noteNet;
        stepNote[1] = o.noteBox;
        stepNote[2] = o.noteSend;
        stepNote[3] = o.notePc;
    }

    private void showHome() {
        final boolean host = Prefs.MODE_HOST.equals(prefs.mode());
        header(t(R.string.app_name),
                t(R.string.account_line, prefs.user()) + "  ·  " + (host ? t(R.string.mode_box) : t(R.string.mode_phone)),
                false, true);
        if (host) showHostHome(); else showControllerHome();
    }

    private void showControllerHome() {
        // home box status: online / offline
        LinearLayout sc = Ui.card(this);
        LinearLayout srow = new LinearLayout(this);
        srow.setOrientation(LinearLayout.HORIZONTAL);
        srow.setGravity(Gravity.CENTER_VERTICAL);
        boxDot = Ui.tv(this, "●", 18, Ui.text2, false);
        srow.addView(boxDot);
        boxText = Ui.tv(this, "", 16, Ui.text, true);
        boxText.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        srow.addView(boxText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView chk = Ui.tv(this, t(R.string.btn_check), 14, Ui.accent, true);
        chk.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        chk.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                checkBox(true);
            }
        });
        srow.addView(chk);
        sc.addView(srow);
        boxSub = Ui.tv(this, "", 12, Ui.text2, false);
        boxSub.setLineSpacing(0, 1.15f);
        Ui.add(sc, boxSub, 6);
        Ui.add(root, sc, 16);

        LinearLayout hero = Ui.card(this);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);

        power = new PowerButton(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.CENTER_HORIZONTAL;
        hero.addView(power, plp);
        power.setContentDescription(t(R.string.hero_hint));
        power.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sendWake();
            }
        });

        hintView = Ui.tv(this, t(R.string.hero_hint), 15, Ui.text2, false);
        hintView.setGravity(Gravity.CENTER);
        Ui.add(hero, hintView, 4);

        chain = new ChainView(this);
        chain.setLabels(t(R.string.chain_phone), t(R.string.chain_box), t(R.string.chain_pc),
                t(R.string.chain_net), t(R.string.chain_lan));
        Ui.add(hero, chain, 12);

        titleView = Ui.tv(this, "", 16, Ui.accent, true);
        titleView.setGravity(Gravity.CENTER);
        Ui.add(hero, titleView, 12);

        stepsBox = new LinearLayout(this);
        stepsBox.setOrientation(LinearLayout.VERTICAL);
        Ui.add(stepsBox, stepRow(0, R.string.step_net), 0);
        Ui.add(stepsBox, stepRow(1, R.string.step_box), 6);
        Ui.add(stepsBox, stepRow(2, R.string.step_send), 6);
        Ui.add(stepsBox, stepRow(3, R.string.step_pc), 6);
        Ui.add(hero, stepsBox, 10);

        resultView = Ui.tv(this, "", 13, Ui.text2, false);
        resultView.setLineSpacing(0, 1.15f);
        Ui.add(hero, resultView, 10);
        Ui.add(root, hero, 16);
        refreshHero();

        // PC address
        LinearLayout mc = Ui.card(this);
        mc.addView(Ui.tv(this, t(R.string.mac_title), 13, Ui.text2, true));
        final EditText mac = Ui.input(this, "AA:BB:CC:DD:EE:FF", false);
        mac.setText(prefs.mac());
        Ui.add(mc, mac, 8);
        final EditText pcIp = Ui.input(this, t(R.string.hint_pc_ip_main), false);
        pcIp.setText(prefs.pcIp());
        Ui.add(mc, pcIp, 8);
        if (prefs.mac().length() == 0) {
            Ui.add(mc, body(fetching ? t(R.string.mac_fetching) : t(R.string.mac_none)), 8);
        }
        Button save = Ui.button(this, t(R.string.btn_save), 0);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String m = Wol.normalize(mac.getText().toString());
                String ipIn = pcIp.getText().toString().trim();
                if (m == null) {
                    toast(t(R.string.err_mac_invalid));
                } else if (ipIn.length() > 0 && !NetTest.isIp(ipIn)) {
                    toast(t(R.string.err_ip_invalid));
                } else {
                    prefs.setMac(m);
                    prefs.setPcIp(ipIn);
                    linkMacBackground(m);
                }
            }
        });
        Ui.add(mc, save, 10);
        Ui.add(root, mc, 12);

        // quick actions
        Button tst = Ui.button(this, t(R.string.btn_test), 1);
        tst.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                screen = SCREEN_TEST;
                render();
            }
        });
        Button btnShortcut = Ui.button(this, t(R.string.btn_shortcut), 1);
        btnShortcut.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean ok = ShortcutHelper.pin(MainActivity.this);
                toast(ok ? t(R.string.sc_ok) : t(R.string.sc_unsupported));
            }
        });
        Ui.add(root, row2(tst, btnShortcut), 12);
        TextView hint = Ui.tv(this, t(R.string.sc_hint), 12, Ui.text2, false);
        hint.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        Ui.add(root, hint, 8);

        refreshBox();
        checkBox(false);
        ui.removeCallbacks(autoCheck);
        ui.postDelayed(autoCheck, AUTO_MS);
    }

    private void showHostHome() {
        LinearLayout card = Ui.card(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView dot = Ui.tv(this, "●", 18, Ui.ok, false);
        head.addView(dot);
        TextView ttl = Ui.tv(this, t(R.string.host_title), 17, Ui.text, true);
        ttl.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        head.addView(ttl);
        card.addView(head);
        Ui.add(card, body(t(R.string.host_desc)), 10);
        String m = prefs.mac();
        Ui.add(card, body(m.length() > 0 ? t(R.string.host_mac, m) : t(R.string.host_mac_none)), 10);
        Ui.add(root, card, 16);

        Button b1 = Ui.button(this, t(R.string.btn_battery), 1);
        b1.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                askBattery();
            }
        });
        Ui.add(root, b1, 12);
        Button b2 = Ui.button(this, t(R.string.btn_restart), 1);
        b2.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                HostService.start(MainActivity.this);
                toast(t(R.string.done));
            }
        });
        Ui.add(root, b2, 8);

        final boolean hiddenNow = Stealth.isHidden(this);
        Button b3 = Ui.button(this, t(hiddenNow ? R.string.btn_show_icon : R.string.btn_hide_icon), 1);
        b3.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Stealth.setHidden(MainActivity.this, !hiddenNow);
                toast(t(hiddenNow ? R.string.icon_shown : R.string.icon_hidden));
                render();
            }
        });
        Ui.add(root, b3, 8);
        Ui.add(root, body(t(R.string.hide_hint)), 8);
    }

    // ---------------- settings ----------------

    private void showSettings() {
        header(t(R.string.settings), null, true, false);

        LinearLayout lang = Ui.card(this);
        lang.addView(Ui.tv(this, t(R.string.lang_title), 13, Ui.text2, true));
        Ui.add(lang, Ui.segmented(this, Lang.NAMES, Lang.index(this), new Ui.Pick() {
            public void on(int i) {
                Lang.set(MainActivity.this, Lang.CODES[i]);
                recreate();
            }
        }), 8);
        Ui.add(root, lang, 16);

        LinearLayout th = Ui.card(this);
        th.addView(Ui.tv(this, t(R.string.theme_title), 13, Ui.text2, true));
        final String[] keys = new String[]{"dark", "light", "system"};
        int cur = 0;
        for (int i = 0; i < keys.length; i++) if (keys[i].equals(prefs.theme())) cur = i;
        Ui.add(th, Ui.segmented(this,
                new String[]{t(R.string.theme_dark), t(R.string.theme_light), t(R.string.theme_system)}, cur, new Ui.Pick() {
                    public void on(int i) {
                        prefs.setTheme(keys[i]);
                        recreate();
                    }
                }), 8);
        Ui.add(root, th, 12);

        if (Prefs.MODE_CONTROLLER.equals(prefs.mode())) {
            LinearLayout al = Ui.card(this);
            al.addView(Ui.tv(this, t(R.string.alert_title), 13, Ui.text2, true));
            Ui.add(al, body(t(R.string.alert_desc)), 6);
            Ui.add(al, Ui.segmented(this, new String[]{t(R.string.alert_on), t(R.string.alert_off)},
                    prefs.monitor() ? 0 : 1, new Ui.Pick() {
                        public void on(int i) {
                            prefs.setMonitor(i == 0);
                            if (i == 0) {
                                if (Build.VERSION.SDK_INT >= 33) askNotificationPermission();
                                if (Build.VERSION.SDK_INT >= 21) MonitorJob.schedule(MainActivity.this);
                            } else if (Build.VERSION.SDK_INT >= 21) {
                                MonitorJob.cancel(MainActivity.this);
                            }
                            toast(t(i == 0 ? R.string.alert_enabled : R.string.alert_disabled));
                        }
                    }), 8);
            Ui.add(root, al, 12);
        }

        LinearLayout about = Ui.card(this);
        about.addView(Ui.tv(this, t(R.string.about_title), 16, Ui.text, true));
        Ui.add(about, body(t(R.string.about_text)), 8);
        Ui.add(root, about, 12);

        LinearLayout acc = Ui.card(this);
        acc.addView(Ui.tv(this, t(R.string.account_title), 13, Ui.text2, true));
        Ui.add(acc, Ui.tv(this, t(R.string.account_line, prefs.user()) + "  ·  "
                + (Prefs.MODE_HOST.equals(prefs.mode()) ? t(R.string.mode_box) : t(R.string.mode_phone)), 15, Ui.text, false), 6);
        Button lg = Ui.button(this, t(R.string.btn_log), 1);
        lg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                screen = SCREEN_LOG;
                render();
            }
        });
        Ui.add(acc, lg, 12);
        Button out = Ui.button(this, t(R.string.btn_logout), 2);
        out.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Watchdog.cancel(MainActivity.this);
                if (Build.VERSION.SDK_INT >= 21) MonitorJob.cancel(MainActivity.this);
                stopService(new Intent(MainActivity.this, HostService.class));
                Stealth.setHidden(MainActivity.this, false);
                prefs.logout();
                lastResult = "";
                lastTitle = "";
                linkBox = 0;
                linkPc = 0;
                for (int i = 0; i < 4; i++) { stepState[i] = 0; stepNote[i] = ""; }
                boxState = BOX_UNKNOWN;
                boxCheckedAt = 0;
                screen = SCREEN_HOME;
                render();
            }
        });
        Ui.add(acc, out, 8);
        Ui.add(root, acc, 12);

        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            // ignore
        }
        TextView vt = Ui.tv(this, t(R.string.version_line, ver), 12, Ui.text2, false);
        vt.setGravity(Gravity.CENTER);
        Ui.add(root, vt, 16);
    }

    // ---------------- log ----------------

    private void showLog() {
        header(t(R.string.log_title), null, true, false);
        final String log = AppLog.readNewestFirst(this);
        LinearLayout card = Ui.card(this);
        TextView lt = Ui.tv(this, log.length() == 0 ? t(R.string.log_empty) : log, 12, Ui.text, false);
        lt.setTypeface(Typeface.MONOSPACE);
        lt.setTextIsSelectable(true);
        card.addView(lt);
        Ui.add(root, card, 16);

        Button cp = Ui.button(this, t(R.string.btn_copy), 0);
        cp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("WakeBox log", log));
                    toast(t(R.string.copied));
                } catch (Exception e) {
                    toast(t(R.string.copy_fail));
                }
            }
        });
        Button cl = Ui.button(this, t(R.string.btn_clear), 1);
        cl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AppLog.clear(MainActivity.this);
                render();
            }
        });
        Ui.add(root, row2(cp, cl), 12);
    }

    // ---------------- test at home ----------------

    private void showTest() {
        final Context app = getApplicationContext();
        header(t(R.string.test_title), null, true, false);

        LinearLayout card = Ui.card(this);
        card.addView(body(t(R.string.test_intro)));
        final EditText ip = Ui.input(this, t(R.string.hint_pc_ip), false);
        ip.setText(prefs.pcIp());
        Ui.add(card, ip, 14);
        testStart = Ui.button(this, t(R.string.btn_start), 0);
        Ui.add(card, testStart, 12);
        Ui.add(root, card, 16);

        LinearLayout outCard = Ui.card(this);
        testOut = Ui.tv(this, "", 14, Ui.text, false);
        testOut.setLineSpacing(0, 1.15f);
        testOut.setTextIsSelectable(true);
        outCard.addView(testOut);

        testBtns = new LinearLayout(this);
        testBtns.setOrientation(LinearLayout.VERTICAL);
        testBtns.setVisibility(View.GONE);
        Button yes = Ui.button(this, t(R.string.btn_yes), 0);
        yes.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                testBtns.setVisibility(View.GONE);
                testOut.append("\n✓ " + t(R.string.t_yes_result) + "\n");
                AppLog.add(app, "test: the user confirmed the PC started locally");
            }
        });
        Button no = Ui.button(this, t(R.string.btn_no), 1);
        no.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                testBtns.setVisibility(View.GONE);
                testOut.append("\n" + t(R.string.t_checklist) + "\n");
                AppLog.add(app, "test: the user confirmed the PC did NOT start locally");
            }
        });
        Ui.add(testBtns, yes, 0);
        Ui.add(testBtns, no, 8);
        Ui.add(outCard, testBtns, 12);
        Ui.add(root, outCard, 12);

        testStart.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                testStart.setEnabled(false);
                testOut.setText("");
                testBtns.setVisibility(View.GONE);
                final String ipIn = ip.getText().toString().trim();
                new Thread(new Runnable() {
                    public void run() {
                        NetTest.run(app, prefs, ipIn, new NetTest.Out() {
                            public void line(final String s) {
                                AppLog.add(app, "test: " + s);
                                ui.post(new Runnable() {
                                    public void run() {
                                        testOut.append(s + "\n");
                                    }
                                });
                            }

                            public void ask() {
                                ui.post(new Runnable() {
                                    public void run() {
                                        testOut.append("\n" + t(R.string.t_ask) + "\n");
                                        testBtns.setVisibility(View.VISIBLE);
                                    }
                                });
                            }
                        });
                        ui.post(new Runnable() {
                            public void run() {
                                testStart.setEnabled(true);
                            }
                        });
                    }
                }).start();
            }
        });
    }

    // ---------------- home box status ----------------

    /** Asks the home box if it is alive. Skips if a check is running, or (unless forced) one finished a few seconds ago. */
    private void checkBox(boolean force) {
        if (!prefs.loggedIn() || !Prefs.MODE_CONTROLLER.equals(prefs.mode())) return;
        if (boxState == BOX_CHECKING) return;
        if (!force && boxCheckedAt > 0 && System.currentTimeMillis() - boxCheckedAt < 15000) return;
        final Context app = getApplicationContext();
        final int before = boxState;
        boxState = BOX_CHECKING;
        if (!sending && lastResult.length() == 0) {
            linkBox = 1;
            linkPc = 0;
        }
        refreshBox();
        new Thread(new Runnable() {
            public void run() {
                final int r = Waker.ping(app, prefs);
                ui.post(new Runnable() {
                    public void run() {
                        boxState = r;
                        boxCheckedAt = System.currentTimeMillis();
                        if (r == Waker.PING_ONLINE) boxMs = Waker.lastPingMs;
                        rememberBox(r);
                        if (r != before) {
                            AppLog.add(app, "home box status: " + (r == Waker.PING_ONLINE ? "online"
                                    : (r == Waker.PING_OFFLINE ? "offline (no answer)" : "unknown (this phone has no internet)")));
                        }
                        if (!sending && lastResult.length() == 0) {
                            linkBox = (r == Waker.PING_ONLINE) ? 2 : 3;
                            linkPc = 0;
                        }
                        refreshBox();
                    }
                });
            }
        }).start();
    }

    /** Lets the background monitor know what the screen just learned, so it doesn't repeat an alert. */
    private void rememberBox(int state) {
        if (state == Waker.PING_ONLINE) prefs.setBoxSeen("up");
        else if (state == Waker.PING_OFFLINE) prefs.setBoxSeen("down");
    }

    private void refreshBox() {
        if (boxText != null && boxDot != null && boxSub != null) {
            int color;
            String text;
            String sub = "";
            if (boxState == BOX_CHECKING) {
                color = Ui.warn;
                text = t(R.string.box_checking);
            } else if (boxState == Waker.PING_ONLINE) {
                color = Ui.ok;
                text = t(R.string.box_online);
                if (boxMs > 0) sub = t(R.string.box_latency, Waker.secs(boxMs));
            } else if (boxState == Waker.PING_OFFLINE) {
                color = Ui.danger;
                text = t(R.string.box_offline);
                sub = t(R.string.box_offline_hint);
            } else if (boxState == Waker.PING_NO_NET) {
                color = Ui.warn;
                text = t(R.string.box_no_net);
                sub = t(R.string.box_no_net_hint);
            } else {
                color = Ui.text2;
                text = t(R.string.box_unknown);
            }
            if (boxCheckedAt > 0 && boxState != BOX_CHECKING && boxState != BOX_UNKNOWN) {
                String when = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(boxCheckedAt));
                String line = t(R.string.box_checked_at, when);
                sub = sub.length() > 0 ? sub + "\n" + line : line;
            }
            boxDot.setTextColor(color);
            boxText.setText(text);
            boxSub.setText(sub);
            boxSub.setVisibility(sub.length() == 0 ? View.GONE : View.VISIBLE);
        }
        refreshHero();
    }

    // ---------------- actions ----------------

    private void sendWake() {
        if (prefs.mac().length() == 0) {
            toast(t(R.string.res_no_mac));
            return;
        }
        if (sending) return;
        final Context app = getApplicationContext();
        sending = true;
        linkBox = 1;
        linkPc = 0;
        lastResult = "";
        lastTitle = "";
        for (int i = 0; i < 4; i++) { stepState[i] = 0; stepNote[i] = ""; }
        refreshHero();
        new Thread(new Runnable() {
            public void run() {
                final Waker.Outcome o = Waker.wake(app, prefs, new Waker.Progress() {
                    public void update(final Waker.Outcome live) {
                        // copy now: the worker thread keeps changing the object
                        final int a = live.linkBox, b = live.linkPc, s0 = live.stepNet, s1 = live.stepBox, s2 = live.stepSend, s3 = live.stepPc;
                        final String n0 = live.noteNet, n1 = live.noteBox, n2 = live.noteSend, n3 = live.notePc;
                        ui.post(new Runnable() {
                            public void run() {
                                if (!sending) return;
                                linkBox = a;
                                linkPc = b;
                                stepState[0] = s0; stepState[1] = s1; stepState[2] = s2; stepState[3] = s3;
                                stepNote[0] = n0; stepNote[1] = n1; stepNote[2] = n2; stepNote[3] = n3;
                                refreshHero();
                            }
                        });
                    }
                });
                ui.post(new Runnable() {
                    public void run() {
                        sending = false;
                        applyOutcome(o);
                        lastTitle = o.title;
                        lastResult = o.msg;
                        // what we just learned about the home box
                        rememberBox(o.stepBox == 2 ? Waker.PING_ONLINE : (o.reason == Waker.R_BOX_NO_REPLY ? Waker.PING_OFFLINE : 0));
                        if (o.stepBox == 2) {
                            boxState = Waker.PING_ONLINE;
                            boxMs = o.ms;
                            boxCheckedAt = System.currentTimeMillis();
                        } else if (o.reason == Waker.R_BOX_NO_REPLY) {
                            boxState = Waker.PING_OFFLINE;
                            boxCheckedAt = System.currentTimeMillis();
                        } else if (o.reason == Waker.R_PHONE_NET) {
                            boxState = Waker.PING_NO_NET;
                            boxCheckedAt = System.currentTimeMillis();
                        }
                        refreshBox();
                    }
                });
            }
        }).start();
    }

    private void fetchMacFromHost() {
        final Context app = getApplicationContext();
        fetching = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                final String m = Waker.fetchMac(app, prefs);
                ui.post(new Runnable() {
                    public void run() {
                        fetching = false;
                        if (m != null) {
                            prefs.setMac(m);
                            toast(t(R.string.mac_fetched));
                        } else {
                            toast(t(R.string.mac_fetch_fail));
                        }
                        if (screen == SCREEN_HOME) render();
                    }
                });
            }
        }).start();
    }

    private void linkMacBackground(final String m) {
        final Context app = getApplicationContext();
        toast(t(R.string.mac_linking));
        new Thread(new Runnable() {
            public void run() {
                final Waker.Outcome o = Waker.linkMac(app, prefs, m);
                ui.post(new Runnable() {
                    public void run() {
                        toast(o.ok ? t(R.string.mac_linked) : t(R.string.mac_local_only));
                    }
                });
            }
        }).start();
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            } catch (Exception e) {
                // ignore
            }
        }
    }

    private void askBattery() {
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
                    Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                }
            } catch (Exception e) {
                // some boxes do not have this screen
            }
        }
    }
}
