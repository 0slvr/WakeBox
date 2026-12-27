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

abstract class MainPart1 extends MainBase {       // the screen the person was on before this one

    /** Where "Back" goes: one step up, not always the home screen. */
    void goBack() {
        if (screen == SCREEN_SETTINGS && settingsPage != SP_HUB) {
            settingsPage = SP_HUB;   // from a sub-page back to the Settings menu
        } else {
            screen = backTarget();
        }
        render();
    }

    int backTarget() {
        if (screen == SCREEN_BOXES) return cameFrom == SCREEN_SETTINGS ? SCREEN_SETTINGS : SCREEN_HOME;
        if (screen == SCREEN_SCHEDULE || screen == SCREEN_TEST || screen == SCREEN_LOG || screen == SCREEN_ACCOUNT || screen == SCREEN_PROFILE) {
            return SCREEN_SETTINGS;   // these pages are opened from Settings
        }
        if ((screen == SCREEN_INVITE || screen == SCREEN_GUIDE)
                && (cameFrom == SCREEN_SETTINGS || cameFrom == SCREEN_TEST)) {
            return cameFrom;
        }
        return SCREEN_HOME;
    }

    // ---------------- computers: on / off status and network scan ----------------

    void applyPcStatus(TextView v, Integer s) {
        if (s == null) {
            v.setTextColor(Ui.text2);
            v.setText(pcUpBusy ? "\u2026" : "");
            return;
        }
        boolean on = s.intValue() == 1;
        v.setTextColor(on ? Ui.ok : Ui.text2);
        v.setText("\u25CF " + t(on ? R.string.pc_online : R.string.pc_offline));
    }

    void updatePcDots() {
        refreshHero();
        for (java.util.Map.Entry<String, TextView> e : pcDots.entrySet()) {
            applyPcStatus(e.getValue(), pcUp.get(e.getKey()));
        }
    }

    /**
     * Finds out which computers are on. At home the phone checks them itself; away, it asks the home box.
     * Skipped if it ran in the last minute (unless forced), so the message quota is not wasted.
     */
    void refreshPcStatus(boolean force) {
        if (!(isControllerHome() || screen == SCREEN_BOXES) || pcUpBusy || sending) return;
        if (!force && pcUpAt > 0 && System.currentTimeMillis() - pcUpAt < 60000) return;
        if (prefs.pcs().isEmpty()) return;
        pcUpBusy = true;
        if (screen == SCREEN_HOME) updatePcDots();
        final Context app = getApplicationContext();
        final int wake = wakeGen;   // a check that started before a new wake says nothing about it
        new Thread(new Runnable() {
            public void run() {
                final java.util.HashMap<String, Integer> res = new java.util.HashMap<String, Integer>();
                boolean learned = false;
                try {
                    learned = Discover.learnIps(app, prefs);
                    List<Pc> cur = prefs.pcs();
                    ArrayList<Pc> far = new ArrayList<Pc>();
                    for (int i = 0; i < cur.size(); i++) {
                        Pc x = cur.get(i);
                        if (NetTest.isIp(x.ip) && Discover.sameLan(x.ip)) {
                            res.put(x.mac, Integer.valueOf(Discover.aliveFast(x.ip) ? 1 : 2));
                        } else {
                            far.add(x);
                        }
                    }
                    if (!far.isEmpty() && !prefs.guest()) {
                        java.util.Map<String, Integer> r = Waker.pcStatus(app, prefs, far);
                        if (r != null) res.putAll(r);
                    }
                    if (learned && !prefs.guest()) Waker.linkPcs(app, prefs, Pc.encode(prefs.pcs()));
                } catch (Exception e) {
                    // show what we have
                }
                final boolean changed = learned;
                ui.post(new Runnable() {
                    public void run() {
                        pcUpBusy = false;
                        pcUpAt = System.currentTimeMillis();
                        pcUp.clear();
                        pcUp.putAll(res);
                        // the computer went off: drop the old "it is on" message from the last wake
                        Integer sel = res.get(prefs.mac());
                        // covers every "it is on" message (woken or already on) and the green button
                        if (sel != null && sel == 2 && !sending && linkPc == 2 && wake == wakeGen) {
                            resetResult();
                        }
                        if (screen == SCREEN_BOXES || (changed && pcEdit == -1 && isControllerHome())) render();
                        else updatePcDots();   // also repaints the button and message
                    }
                });
            }
        }).start();
    }

    /** Looks for computers on the Wi-Fi and lets the user pick one to fill in the form. */
    void scanNetwork(final EditText nameIn, final EditText macIn, final EditText ipIn, final Button btn) {
        if (scanning) return;
        if (!Discover.onLan()) {
            toast(t(R.string.scan_no_lan));
            return;
        }
        scanning = true;
        btn.setEnabled(false);
        btn.setText(t(R.string.scan_running));
        new Thread(new Runnable() {
            public void run() {
                final List<Discover.Found> found = Discover.scan();
                ui.post(new Runnable() {
                    public void run() {
                        MainActivity m = current;
                        m.scanning = false;
                        if (m.isFinishing()) return;
                        if (m == btn.getContext()) {
                            btn.setEnabled(true);
                            btn.setText(t(adv() ? R.string.btn_scan : R.string.s_find_pc));
                        } else {
                            m.render();   // the screen was rebuilt while scanning
                        }
                        // the form may have been redrawn during the scan: fill the one on screen
                        m.showFound(found);
                    }
                });
            }
        }).start();
    }

    void showFound(final List<Discover.Found> found) {
        if (found.isEmpty()) {
            toast(t(R.string.scan_none));
            return;
        }
        Sheet sheet = new Sheet(this, t(R.string.scan_title), null);
        for (int i = 0; i < found.size(); i++) {
            final Discover.Found f = found.get(i);
            String nm = f.name.length() > 0 ? f.name : "PC";
            sheet.add(nm, f.ip + (f.mac.length() > 0 ? "  \u00B7  " + f.mac : ""), new Runnable() {
                public void run() {
                    // the fields on screen now (a redraw may have replaced them while this list was open)
                    EditText nameIn = formName, macIn = formMac, ipIn = formIp;
                    if (f.name.length() > 0) nameIn.setText(Pc.cleanName(f.name));
                    ipIn.setText(f.ip);
                    if (f.mac.length() > 0) {
                        macIn.setText(f.mac);
                    } else {
                        macIn.setText("");   // never keep the address of the computer picked before
                        macIn.setVisibility(View.VISIBLE);
                        View label = ((View) macIn.getParent()).findViewWithTag("maclabel");
                        if (label != null) label.setVisibility(View.VISIBLE);
                        toast(t(R.string.scan_no_mac));
                        macIn.requestFocus();
                    }
                }
            });
        }
        sheet.show();
    }

    boolean isControllerHome() {
        return prefs.loggedIn() && Prefs.MODE_CONTROLLER.equals(prefs.mode()) && screen == SCREEN_HOME;
    }

    void applyBars() {
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(Ui.bg);
            getWindow().setNavigationBarColor(Ui.bgEnd());
        }
        if (Build.VERSION.SDK_INT >= 23 && !Ui.dark) {
            View d = getWindow().getDecorView();
            d.setSystemUiVisibility(d.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    void render() {
        // a late result can arrive for a screen that was rebuilt: redraw the one the user sees
        if (current != null && current != this) {
            current.render();
            return;
        }
        Focus.keep(root);
        if (screen != lastRendered) {
            cameFrom = lastRendered;
            lastRendered = screen;
        }
        if (pairStep == 0 && Boxes.adding(prefs)) {
            if (prefs.loggedIn()) {
                Boxes.finishAdd(prefs);
                ui.post(new Runnable() {
                    public void run() {
                        BoxPicker.edit(((MainActivity) MainPart1.this), prefs, boxHost, Boxes.currentId(prefs));
                        toast(t(R.string.box_local_only));
                    }
                });
            } else {
                Boxes.restore(prefs);
            }
        }
        root.removeAllViews();
        inviteShown = false;
        inviteQr = null;
        inviteCodeView = null;
        inviteCount = null;
        power = null;
        chain = null;
        hintView = null;
        resultView = null;
        titleView = null;
        stepsBox = null;
        detailBox = null;
        guideLink = null;
        pcDots.clear();
        boxDot = null;
        boxText = null;
        boxSub = null;
        headSub = null;
        retryLink = null;
        stopLink = null;
        boxCard = null;
        if (!prefs.loggedIn() || boxPairing) showLogin();
        else if (screen == SCREEN_LOG) showLog();
        else if (screen == SCREEN_TEST) showTest();
        else if (screen == SCREEN_GUIDE) showGuide();
        else if (screen == SCREEN_SETTINGS) showSettings();
        else if (screen == SCREEN_ACCOUNT) showAccount();
        else if (screen == SCREEN_PROFILE) showProfile();
        else if (screen == SCREEN_INVITE) showInviteScreen();
        else if (screen == SCREEN_SCHEDULE) showSchedule();
        else if (screen == SCREEN_BOXES) {
            header(t(R.string.mg_title), null, true, false);
            BoxManage.build(this, root, prefs, boxHost, pcUp);
            refreshPcStatus(false);
        }
        else showHome();
        if (!inviteShown) stopInvites();
    }

    // ---------------- shared pieces ----------------

    String t(int id, Object... a) {
        return a.length == 0 ? getString(id) : getString(id, a);
    }

    TextView body(String s) {
        TextView v = Ui.tv(this, s, 14, Ui.text2, false);
        v.setLineSpacing(0, 1.15f);
        return v;
    }

    void header(String title, String subtitle, boolean back, boolean withSettings) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        if (back) {
            ImageView b = Glyph.view(this, Ui.rtl(this) ? Glyph.RIGHT : Glyph.LEFT, Ui.accent, 0, 44);
            int pad = Ui.dp(this, 13);
            b.setPadding(pad, pad, pad, pad);
            b.setContentDescription(t(R.string.btn_back));
            Ui.setBg(b, Ui.rounded(this, Ui.card2, 6, 0, 0));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    goBack();
                }
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44));
            bp.rightMargin = Ui.dp(this, 14);
            if (Build.VERSION.SDK_INT >= 17) bp.setMarginEnd(Ui.dp(this, 14));
            row.addView(b, bp);
        } else {
            ImageView logo = new ImageView(this);
            logo.setImageResource(R.drawable.logo);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46));
            lp.rightMargin = Ui.dp(this, 14);
            if (Build.VERSION.SDK_INT >= 17) lp.setMarginEnd(Ui.dp(this, 14));
            row.addView(logo, lp);
        }

        if (back) row.setPadding(0, 0, 0, Ui.dp(this, 8));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.tv(this, title, 24, Ui.text, true));
        if (subtitle != null) {
            TextView st = Ui.tv(this, subtitle, 14, Ui.text2, false);
            if (!back) headSub = st;
            titles.addView(st);
        }
        row.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!back && withSettings) {
            TextView b = Ui.tv(this, "\u2630", 22, Ui.accent, true);
            b.setGravity(Gravity.CENTER);
            b.setContentDescription(t(R.string.settings));
            Ui.setBg(b, Ui.rounded(this, Ui.card2, 6, 0, 0));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    settingsPage = SP_HUB;
                    screen = SCREEN_SETTINGS;
                    render();
                }
            });
            row.addView(b, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        }
        Ui.add(root, row, 0);
    }

    LinearLayout row2(View a, View b) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(new View(this), Ui.dp(this, 8), 1);   // the gap stays in the middle in Arabic too
        r.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    /** Small heading that groups the cards of a long screen. */
    TextView sectionTitle(String s) {
        TextView v = Ui.tv(this, s.toUpperCase(java.util.Locale.getDefault()), 12, Ui.text2, true);
        if (Build.VERSION.SDK_INT >= 21) v.setLetterSpacing(0.08f);
        v.setTag("section");
        return v;
    }

    /** The settings menu as a side panel over the current screen. */
    void openDrawer() {
        if (drawer != null) return;
        boolean rtl = Build.VERSION.SDK_INT >= 17
                && getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        drawer = new android.widget.FrameLayout(this);
        drawer.setBackgroundColor(0x99000000);
        drawer.setTag(Focus.SKIP);
        if (Build.VERSION.SDK_INT >= 26) drawer.setFocusable(View.NOT_FOCUSABLE);
        drawer.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                closeDrawer();
            }
        });

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        list.setPadding(pad, Ui.dp(this, 40), pad, pad);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        head.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        TextView title = Ui.tv(this, t(R.string.settings), 20, Ui.text, true);
        title.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        head.addView(title);
        list.addView(head);

        LinearLayout menu = Ui.card(this);
        for (int id : new int[]{R.string.sec_account, R.string.grp_prefs, R.string.grp_app}) {
            addMenuRow(menu, id, id);
        }
        Ui.add(list, menu, 20);
        Button out = Ui.button(this, t(R.string.btn_logout), 1);
        out.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                closeDrawer();
                confirmLogout();
            }
        });
        Ui.add(list, out, 16);

        android.widget.ScrollView panel = new android.widget.ScrollView(this);
        panel.setBackgroundColor(Ui.bg);
        panel.setFillViewport(true);
        panel.setClickable(true);   // taps inside must not close the panel
        panel.addView(list);
        int width = Math.min((int) (getResources().getDisplayMetrics().widthPixels * 0.8f), Ui.dp(this, 320));
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.gravity = rtl ? Gravity.LEFT : Gravity.RIGHT;   // same side as the menu button
        drawer.addView(panel, lp);
        addContentView(drawer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panel.setTranslationX(rtl ? -width : width);
        panel.animate().translationX(0).setDuration(200);
        // keyboard and remote stay inside the menu while it is open
        ViewGroup page = (ViewGroup) root.getParent();
        page.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        page.setFocusable(false);
        panel.post(new Runnable() {
            public void run() {
                if (drawer != null && !drawer.isInTouchMode()) drawer.requestFocus();
            }
        });
    }

    void closeDrawer() {
        if (drawer == null) return;
        ((ViewGroup) drawer.getParent()).removeView(drawer);
        drawer = null;
        ViewGroup page = (ViewGroup) root.getParent();
        page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        page.setFocusable(true);
    }

    /** Shows only the sections of the group picked in the side panel. */
    void foldSections() {
        if (settingsPick <= 0) settingsPick = R.string.sec_account;
        int[] ids = settingsPick == R.string.grp_prefs
                ? new int[]{R.string.sec_mode, R.string.sec_alerts, R.string.sec_wake, R.string.sec_appearance}
                : settingsPick == R.string.grp_app ? new int[]{R.string.sec_updates}
                : new int[]{R.string.sec_account};
        boolean app = settingsPick == R.string.grp_app;
        for (int i = 1; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if ("section".equals(child.getTag()) && i + 1 < root.getChildCount()) {
                final String name = ((TextView) child).getText().toString();
                boolean mine = false;
                for (int id : ids) mine |= name.equals(t(id).toUpperCase(java.util.Locale.getDefault()));
                child.setVisibility(mine && ids.length > 1 ? View.VISIBLE : View.GONE);
                root.getChildAt(++i).setVisibility(mine ? View.VISIBLE : View.GONE);
            } else if (!app || "logout".equals(child.getTag())) {
                child.setVisibility(View.GONE);
            }
        }
    }

    void addMenuRow(LinearLayout menu, int label, final int page) {
        if (menu.getChildCount() > 0) {
            View line = new View(this);
            line.setBackgroundColor(Ui.stroke);
            menu.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        }
        TextView item = Ui.tv(this, t(label), 16, Ui.text, false);
        item.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        item.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                settingsPick = page;
                screen = SCREEN_SETTINGS;
                closeDrawer();
                render();
            }
        });
        menu.addView(item);
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    // ---------------- login ----------------

    private void askRestore() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        final EditText text = Ui.input(this, t(R.string.ui_paste), false);
        final EditText pw = Ui.input(this, t(R.string.ui_password), true);
        Ui.add(box, body(t(R.string.ui_restore_warn)), 0);
        Ui.add(box, text, 10);
        Ui.add(box, pw, 8);
        new Dlg(this).setTitle(t(R.string.ui_restore)).setView(box)
                .setNegativeButton(t(R.string.btn_pc_cancel), null)
                .setPositiveButton(android.R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        if (!Backup.restore(prefs, text.getText().toString(), pw.getText().toString())) {
                            toast(t(R.string.ui_restore_failed));
                            return;
                        }
                        pairStep = 0;
                        screen = SCREEN_HOME;
                        render();
                    }
                }).show();
    }

    void showLogin() {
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

        if (pairStep == 1) pairBoxCard();
        else if (pairStep == 2) pairPhoneCard();
        else if (pairStep == 4) accountCard(false);
        else pairChooseCard();

        if (pairStep == 0) {
            TextView ll = Ui.tv(this, t(R.string.lang_title), 13, Ui.text2, true);
            ll.setGravity(Gravity.CENTER);
            Ui.add(root, ll, 22);
        }
        Ui.add(root, Ui.segmented(this, Lang.NAMES, Lang.index(this), new Ui.Pick() {
            public void on(int i) {
                Lang.set(((MainActivity) MainPart1.this), Lang.CODES[i]);
                recreate();
            }
        }), pairStep == 0 ? 6 : 18);
        if (pairStep == 0) {
            // choose Simple or Advanced before anything else: it changes how the whole app looks
            TextView ml = Ui.tv(this, t(R.string.sec_mode), 13, Ui.text2, true);
            ml.setGravity(Gravity.CENTER);
            Ui.add(root, ml, 16);
            Ui.add(root, Ui.segmented(this, new String[]{t(R.string.mode_simple), t(R.string.mode_advanced)}, adv() ? 1 : 0, new Ui.Pick() {
                public void on(int i) {
                    prefs.setAdvanced(i == 1);
                    loginMore = false;
                    render();
                }
            }), 6);
        }
    }


    void startLogin(final String u, final String pw, final boolean host, final String m, final Button go) {
        go.setEnabled(false);
        toast(t(R.string.saving));
        final boolean trusted = codeFromAccount;
        codeFromAccount = false;
        new Thread(new Runnable() {
            public void run() {
                String tp = null;
                String kk = "";
                try {
                    tp = Crypto.topicFor(u, pw);
                    kk = Crypto.keyFor(u, pw);
                } catch (Exception e) {
                    // handled below
                }
                final String topic = tp;
                final String keyF = kk;
                ui.post(new Runnable() {
                    public void run() {
                        if (topic == null) {
                            toast(t(R.string.err_generic));
                            go.setEnabled(true);
                            return;
                        }
                        prefs.saveLogin(u, topic, host ? Prefs.MODE_HOST : Prefs.MODE_CONTROLLER, host ? "" : m);
                        prefs.setKey(keyF);
                        if (!host && Pairing.USER.equals(u)) prefs.setBoxCode(pw);
                        if (host) {
                            if (Pairing.USER.equals(u)) prefs.setPairCode(pw);
                            finishLogin(true, m);
                            return;
                        }
                        // The account already holds this box: log in even while the box is off.
                        if (trusted) {
                            finishLogin(false, m);
                            return;
                        }
                        // A typed or scanned code is only linked once the home box answers with it.
                        toast(t(R.string.pair_checking));
                        final Context app = getApplicationContext();
                        new Thread(new Runnable() {
                            public void run() {
                                final int r = Waker.ping(app, prefs);
                                ui.post(new Runnable() {
                                    public void run() {
                                        if (r == Waker.PING_ONLINE) {
                                            toast(t(R.string.pair_ok));
                                            finishLogin(false, m);
                                            return;
                                        }
                                        prefs.logout();
                                        go.setEnabled(true);
                                        if (r == Waker.PING_NO_NET) toast(t(Waker.serverRefused ? R.string.title_server : R.string.pair_nonet) + "\n" + Waker.lastFail);
                                        else if (r == Waker.PING_DENIED) toast(t(R.string.pair_denied));
                                        else askLinkAnyway(u, pw, m, go);
                                    }
                                });
                            }
                        }).start();
                    }
                });
            }
        }).start();
    }

    void finishLogin(boolean host, String m) {
        loginEmail = loginUser = loginPass = loginConfirm = null;   // done with what was typed
        boolean fromAccount = false;
        if (!host && pendingPcs != null) {
            fromAccount = !Pc.decode(pendingPcs).isEmpty();
            if (fromAccount) {
                applyAccountPcs(pendingPcs);
                prefs.setPcSel(0);
            }
        }
        pendingPcs = null;
        pairStep = 0;
        pairCode = "";
        screen = SCREEN_HOME;
        if (host) {
            AppLog.add(this, "logged in as the home box");
            askNotificationPermission();
            HostService.start(this);
            askBattery();
            render();
        } else if (fromAccount) {
            AppLog.add(this, "logged in with the online account");
            render();
        } else if (m.length() > 0) {
            AppLog.add(this, "logged in as a controller");
            render();
            loginSync(m);
        } else {
            AppLog.add(this, "logged in as a controller without a MAC, fetching it from the account");
            fetchPcsFromHost();
        }
        // an empty list must not erase the computers saved in the account
        if (!host && prefs.fbSignedIn() && !prefs.pcs().isEmpty()) Fb.pushAsync(getApplicationContext(), prefs);
    }

    /** The home box gave no answer: wrong code, or the box is off. Let the user retry, or link anyway on purpose. */
    void askLinkAnyway(final String u, final String pw, final String m, final Button go) {
        new Dlg(this)
                .setTitle(t(R.string.pair_fail_title))
                .setMessage(t(R.string.pair_nobox))
                .setPositiveButton(t(R.string.pair_fail_retry), null)
                .setNegativeButton(t(R.string.pair_fail_anyway), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        try {
                            prefs.saveLogin(u, Crypto.topicFor(u, pw), Prefs.MODE_CONTROLLER, m);
                            prefs.setKey(Crypto.keyFor(u, pw));
                            if (Pairing.USER.equals(u)) prefs.setBoxCode(pw);
                        } catch (Exception e) {
                            toast(t(R.string.err_generic));
                            return;
                        }
                        finishLogin(false, m);
                        verifyPairing();
                    }
                })
                .show();
    }

    /** A password field with a show / hide button. Extra fields (e.g. the confirm box) follow the same button. */
    LinearLayout passRow(final EditText pass, final EditText... also) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        final Button eye = Ui.button(this, t(R.string.pw_show), 1);
        eye.setMinWidth(Ui.dp(this, 76));
        eye.setMinimumWidth(Ui.dp(this, 76));
        final boolean[] shown = new boolean[]{false};
        eye.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                shown[0] = !shown[0];
                pass.setInputType(InputType.TYPE_CLASS_TEXT | (shown[0]
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                pass.setSelection(pass.getText().length());
                if (also != null) {
                    for (int i = 0; i < also.length; i++) {
                        also[i].setInputType(pass.getInputType());
                        also[i].setSelection(also[i].getText().length());
                    }
                }
                eye.setText(shown[0] ? t(R.string.pw_hide) : t(R.string.pw_show));
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        r.addView(pass, lp);
        LinearLayout.LayoutParams le = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        le.leftMargin = Ui.dp(this, 8);
        le.rightMargin = Ui.dp(this, 8);
        r.addView(eye, le);
        return r;
    }

    /** Step 0: is this the home box or the phone? */
    void pairChooseCard() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.tv(this, t(R.string.pair_title), 18, Ui.text, true));
        Ui.add(card, body(t(R.string.pair_intro)), 8);

        Button box = Ui.button(this, t(adv() ? R.string.pair_btn_box : R.string.s_pair_box), 1);
        box.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pairStep = 1;
                render();
            }
        });

        Button phone = Ui.button(this, t(adv() ? R.string.pair_btn_phone : R.string.s_pair_phone), 0);
        phone.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pairStep = 2;
                render();
            }
        });
        Ui.add(card, phone, 18);
        Ui.add(card, box, 12);

        if (!loginMore) {
            // only the two basic choices; account, guest start and restore are one tap further
            TextView more = Ui.link(this, t(R.string.btn_more_options), new View.OnClickListener() {
                public void onClick(View v) {
                    loginMore = true;
                    render();
                }
            });
            more.setGravity(Gravity.CENTER);
            Ui.add(card, more, 14);
            Ui.add(root, card, 18);
            return;
        }
        TextView or = Ui.tv(this, t(R.string.pair_or), 13, Ui.text2, false);
        or.setGravity(Gravity.CENTER);
        Ui.add(card, or, 14);


        Button acct = Ui.button(this, t(R.string.acct_btn_choose), 1);
        acct.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                acctCreate = false;
                pendingPcs = null;
                pairStep = 4;
                render();
            }
        });
        Ui.add(card, acct, 12);

        TextView guest = Ui.tv(this, t(R.string.pair_btn_guest), 14, Ui.accent, true);
        guest.setGravity(Gravity.CENTER);
        guest.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        guest.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                prefs.startGuest();
                AppLog.add(((MainActivity) MainPart1.this), "started guest mode (no account, no home box)");
                pairStep = 0;
                screen = SCREEN_HOME;
                render();
            }
        });
        Ui.add(card, guest, 6);

        TextView restore = Ui.link(this, t(R.string.ui_restore), new View.OnClickListener() {
            public void onClick(View v) {
                askRestore();
            }
        });
        restore.setGravity(Gravity.CENTER);
        Ui.add(card, restore, 6);

        Ui.add(root, card, 18);
    }

    /** Step 1 (home box): shows a freshly generated code. */
    /** QR code + code + countdown + copy button for a throw-away pairing code. The code is replaced every 2 minutes. */
    void addInviteViews(LinearLayout card) {
        inviteShown = true;
        int qrSize = Ui.dp(this, 240);
        inviteQr = new ImageView(this);
        LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(qrSize, qrSize);
        qp.gravity = Gravity.CENTER_HORIZONTAL;
        qp.topMargin = Ui.dp(this, 16);
        card.addView(inviteQr, qp);
        inviteCodeView = Ui.tv(this, "····-····-····", 28, Ui.accent, true);
        inviteCodeView.setGravity(Gravity.CENTER);
        inviteCodeView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        Ui.add(card, inviteCodeView, 14);
        inviteCount = Ui.tv(this, "", 13, Ui.text2, false);
        inviteCount.setGravity(Gravity.CENTER);
        Ui.add(card, inviteCount, 6);
        Button copy = Ui.button(this, t(R.string.pair_copy), 1);
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Invite.Session sn = inviteSession;
                if (sn == null) return;
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("WakeBox", Pairing.format(sn.code)));
                    toast(t(R.string.pair_copied));
                } catch (Exception e) {
                    // ignore
                }
            }
        });
        Ui.add(card, copy, 14);
        Ui.add(card, body(t(R.string.invite_note)), 10);
        drawInvite();
        ui.removeCallbacks(inviteTick);
        ui.post(inviteTick);
        if (!inviteRunning) startInvites();
    }
}
