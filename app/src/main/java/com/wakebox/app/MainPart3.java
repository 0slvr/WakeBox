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

abstract class MainPart3 extends MainPart2 {

    /** Simple mode: a row of chips to pick the computer, and two quiet links to edit or add one. */
    void buildSimplePcs(final List<Pc> pcList) {
        if (pcList.size() > 1) {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            int selected = prefs.pcSel();
            for (int i = 0; i < pcList.size(); i++) {
                final int at = i;
                TextView chip = Ui.chip(this, pcList.get(i).name, i == selected, new View.OnClickListener() {
                    public void onClick(View v) {
                        if (sending) return;
                        prefs.setPcSel(at);
                        pcEdit = -1;
                        resetResult();
                        render();
                    }
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cp.rightMargin = Ui.dp(this, 8);
                if (Build.VERSION.SDK_INT >= 17) cp.setMarginEnd(Ui.dp(this, 8));
                chips.addView(chip, cp);
            }
            hs.addView(chips);
            Ui.add(root, hs, 24);
        }
        simpleGroup = Ui.group(this);
        Ui.addRow(simpleGroup, Ui.row(this, t(R.string.btn_pc_edit), prefs.pcName(), new View.OnClickListener() {
            public void onClick(View v) {
                pcEdit = prefs.pcSel();
                render();
            }
        }));
        Ui.addRow(simpleGroup, Ui.row(this, t(R.string.btn_pc_add_short), null, new View.OnClickListener() {
            public void onClick(View v) {
                pcEdit = -2;
                render();
            }
        }));
        Ui.add(root, simpleGroup, 24);
    }

    void showHostHome() {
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
        List<Pc> known = Pc.decode(prefs.boxPcs());
        String m = prefs.mac();
        String macLine = known.size() > 1 ? t(R.string.host_pcs, known.size())
                : (known.size() == 1 ? t(R.string.host_mac, known.get(0).mac)
                : (m.length() > 0 ? t(R.string.host_mac, m) : t(R.string.host_mac_none)));
        if (adv()) {
            Ui.add(card, body(macLine), 10);
            Ui.add(card, body(t(R.string.host_sched, Schedule.decode(prefs.boxSched()).size())), 10);
            Ui.add(card, Ui.tv(this, prefs.key().length() > 0 ? t(R.string.sec_on_box) : t(R.string.sec_off_box), 13,
                    prefs.key().length() > 0 ? Ui.ok : Ui.warn, false), 10);
        }
        Ui.add(root, card, 16);

        if (!adv() && Prefs.MODE_HOST.equals(prefs.mode()) && prefs.pairCode().length() == 12) {
            // simple mode: adding a phone is the one thing a home box is for, so it sits right here
            Button addPhone = Ui.button(this, t(R.string.btn_add_phone), 0);
            addPhone.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    screen = SCREEN_INVITE;
                    render();
                }
            });
            Ui.add(root, addPhone, 12);
        }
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
                HostService.start(((MainActivity) MainPart3.this));
                toast(t(R.string.done));
            }
        });
        if (adv()) Ui.add(root, b2, 8);
    }

    /** Android 13+: asks the system to add the wake tile to the Quick Settings panel (the user confirms). */
    @android.annotation.TargetApi(33)
    void addTile() {
        try {
            android.app.StatusBarManager sm = (android.app.StatusBarManager) getSystemService(Context.STATUS_BAR_SERVICE);
            sm.requestAddTileService(new android.content.ComponentName(this, WakeTile.class), t(R.string.widget_label),
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile), getMainExecutor(),
                    new java.util.function.Consumer<Integer>() {
                        public void accept(Integer r) {
                            if (r == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                    || r == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                toast(t(R.string.tile_added));
                            }
                        }
                    });
        } catch (Exception e) {
            toast(t(R.string.tile_hint));
        }
    }

    // ---------------- scheduled wake ----------------

    void openSchedule() {
        schedList = null;
        screen = SCREEN_SCHEDULE;
        loadSchedules();
    }

    /** Asks the home box for its schedules (the box is the one that keeps and runs them). */
    void loadSchedules() {
        schedBusy = true;
        schedSaving = false;
        schedFail = Waker.R_OK;
        render();
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final Waker.SchedList got = Waker.fetchSched(app, prefs);
                final int why = Waker.lastSchedFail;
                ui.post(new Runnable() {
                    public void run() {
                        schedBusy = false;
                        if (got != null) {
                            schedList = Schedule.decode(got.list);
                            schedBoxTime = got.boxTime;
                        } else {
                            schedFail = why == Waker.R_OK ? Waker.R_BOX_NO_REPLY : why;
                        }
                        if (screen == SCREEN_SCHEDULE) render();
                    }
                });
            }
        }).start();
    }

    /** Sends the current list to the home box. If the box does not confirm, the list goes back to how it was. */
    void saveSchedules(final List<Schedule> before) {
        schedBusy = true;
        schedSaving = true;
        render();
        final String enc = Schedule.encode(schedList);
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = Waker.saveSched(app, prefs, enc);
                final int why = Waker.lastSchedFail;
                ui.post(new Runnable() {
                    public void run() {
                        schedBusy = false;
                        schedSaving = false;
                        if (ok) {
                            toast(t(R.string.sched_saved));
                        } else {
                            schedList = before;
                            toast(schedFailText(why, R.string.sched_save_fail));
                        }
                        if (screen == SCREEN_SCHEDULE) render();
                    }
                });
            }
        }).start();
    }

    String schedFailText(int why, int fallback) {
        if (why == Waker.R_AUTH) return t(R.string.res_auth);
        if (why == Waker.R_TIME) return t(R.string.res_time);
        return t(fallback);
    }

    List<Schedule> copyOf(List<Schedule> l) {
        ArrayList<Schedule> out = new ArrayList<Schedule>();
        for (int i = 0; i < l.size(); i++) out.add(l.get(i).copy());
        return out;
    }

    void sortSchedules() {
        java.util.Collections.sort(schedList, new java.util.Comparator<Schedule>() {
            public int compare(Schedule a, Schedule b) {
                return (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute);
            }
        });
    }

    String pcLabel(String mac) {
        List<Pc> l = prefs.pcs();
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).mac.equals(mac)) return l.get(i).name;
        }
        return mac;
    }

    String daysLabel(int days) {
        if ((days & Schedule.ALL_DAYS) == Schedule.ALL_DAYS) return t(R.string.sched_every_day);
        String[] names = getResources().getStringArray(R.array.sched_days_short);
        String sep = Lang.code(this).startsWith("ar") ? "، " : ", ";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7 && i < names.length; i++) {
            if (((days >> i) & 1) == 1) {
                if (sb.length() > 0) sb.append(sep);
                sb.append(names[i]);
            }
        }
        return sb.toString();
    }

    void showSchedule() {
        header(t(R.string.sched_title), null, true, false);
        if (schedList == null) {
            LinearLayout c = Ui.card(this);
            if (schedBusy) {
                c.addView(body(t(R.string.sched_loading)));
            } else {
                c.addView(Ui.tv(this, schedFailText(schedFail, R.string.sched_fail), 14, Ui.warn, false));
                Button retry = Ui.button(this, t(R.string.sched_retry), 0);
                retry.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        loadSchedules();
                    }
                });
                Ui.add(c, retry, 14);
            }
            Ui.add(root, c, 16);
            return;
        }
        if (schedSaving) {
            LinearLayout sv = Ui.card(this);
            sv.addView(Ui.tv(this, t(R.string.sched_saving), 14, Ui.accent, true));
            Ui.add(root, sv, 12);
        }
        if (schedBoxTime.length() > 0) Ui.add(root, body(t(R.string.sched_boxtime, schedBoxTime)), 14);
        if (schedList.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(body(t(R.string.sched_empty)));
            Ui.add(root, empty, 12);
        }
        for (int i = 0; i < schedList.size(); i++) {
            final Schedule s = schedList.get(i);
            LinearLayout card = Ui.card(this);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(Ui.tv(this, s.timeStr(), 28, s.on ? Ui.text : Ui.text2, true));
            col.addView(Ui.tv(this, pcLabel(s.mac) + "  ·  " + daysLabel(s.days), 13, Ui.text2, false));
            col.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    scheduleMenu(s);
                }
            });
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(new Toggle(this, s.on, new Toggle.OnChange() {
                public void on(boolean v) {
                    if (schedBusy) {
                        render();   // a save is still running: put the switch back
                        return;
                    }
                    List<Schedule> before = copyOf(schedList);
                    s.on = v;
                    saveSchedules(before);
                }
            }));
            card.addView(row);
            Ui.add(root, card, i == 0 ? 12 : 10);
        }
        Button add = Ui.button(this, t(R.string.sched_add), 0);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                editSchedule(null);
            }
        });
        Ui.add(root, add, 16);
        Ui.add(root, body(t(R.string.sched_note)), 14);
    }

    /** Tap on a schedule: edit it or delete it. */
    void scheduleMenu(final Schedule s) {
        if (schedBusy) return;
        String[] items = new String[]{t(R.string.sched_edit), t(R.string.sched_delete)};
        new Dlg(this)
                .setTitle(s.timeStr() + "  ·  " + pcLabel(s.mac))
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        if (which == 0) {
                            editSchedule(s);
                        } else if (!schedBusy) {
                            List<Schedule> before = copyOf(schedList);
                            schedList.remove(s);
                            saveSchedules(before);
                        }
                    }
                })
                .show();
    }

    /** New schedule (target == null) or change one: time, then days, then (if there are several) the computer. */
    void editSchedule(final Schedule target) {
        if (schedBusy || schedList == null) return;
        final List<Pc> pcs = prefs.pcs();
        if (pcs.isEmpty()) {
            toast(t(R.string.sched_need_pc));
            return;
        }
        if (target == null && schedList.size() >= Schedule.MAX) {
            toast(t(R.string.sched_limit, Schedule.MAX));
            return;
        }
        final Schedule draft = target != null ? target.copy()
                : new Schedule(pcs.get(prefs.pcSel()).mac, Schedule.ALL_DAYS, 8, 0, true);
        final boolean[] done = new boolean[1];   // some Android versions call onTimeSet twice
        new android.app.TimePickerDialog(Dlg.themed(this), new android.app.TimePickerDialog.OnTimeSetListener() {
            public void onTimeSet(android.widget.TimePicker view, int h, int m) {
                if (done[0]) return;
                done[0] = true;
                draft.hour = h;
                draft.minute = m;
                pickScheduleDays(target, draft, pcs);
            }
        }, draft.hour, draft.minute, true).show();
    }

    void pickScheduleDays(final Schedule target, final Schedule draft, final List<Pc> pcs) {
        final boolean[] on = new boolean[7];
        for (int i = 0; i < 7; i++) on[i] = ((draft.days >> i) & 1) == 1;
        new Dlg(this)
                .setTitle(t(R.string.sched_pick_days))
                .setMultiChoiceItems(getResources().getStringArray(R.array.sched_days), on,
                        new android.content.DialogInterface.OnMultiChoiceClickListener() {
                            public void onClick(android.content.DialogInterface d, int which, boolean checked) {
                                on[which] = checked;
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        int days = 0;
                        for (int i = 0; i < 7; i++) if (on[i]) days |= (1 << i);
                        if (days == 0) {
                            toast(t(R.string.sched_no_days));
                            pickScheduleDays(target, draft, pcs);
                            return;
                        }
                        draft.days = days;
                        if (pcs.size() > 1) {
                            pickSchedulePc(target, draft, pcs);
                        } else {
                            draft.mac = pcs.get(0).mac;
                            commitSchedule(target, draft);
                        }
                    }
                })
                .show();
    }

    void pickSchedulePc(final Schedule target, final Schedule draft, final List<Pc> pcs) {
        String[] names = new String[pcs.size()];
        for (int i = 0; i < names.length; i++) names[i] = pcs.get(i).name;
        new Dlg(this)
                .setTitle(t(R.string.sched_pick_pc))
                .setItems(names, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        draft.mac = pcs.get(which).mac;
                        commitSchedule(target, draft);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    void commitSchedule(Schedule target, Schedule draft) {
        if (schedBusy || schedList == null) return;
        List<Schedule> before = copyOf(schedList);
        int at = target == null ? -1 : schedList.indexOf(target);
        if (at >= 0) schedList.set(at, draft);
        else schedList.add(draft);
        sortSchedules();
        saveSchedules(before);
    }

    // ---------------- settings ----------------

    void showSettings() {
        bakOut = null;
        final int pg = (settingsPage == SP_ADVANCED && !adv()) ? SP_HUB : settingsPage;
        int titleId = pg == SP_ACCOUNT ? R.string.sec_account
                : pg == SP_INTERFACE ? R.string.sec_mode
                : pg == SP_WAKING ? R.string.grp_waking
                : pg == SP_UPDATES ? R.string.sec_updates
                : pg == SP_ADVANCED ? R.string.adv_title : R.string.settings;
        header(t(titleId), null, true, false);
        final boolean host = Prefs.MODE_HOST.equals(prefs.mode());
        final boolean guest = prefs.guest();
        if (pg == SP_HUB) {
            settingsHub(host, guest);
            return;
        }

        if (pg == SP_ACCOUNT) {
        LinearLayout ag = Ui.group(this);
        Ui.addRow(ag, Ui.row(this, guest ? t(R.string.guest_label) : t(R.string.account_line, prefs.user()),
                adv() ? t(host ? R.string.mode_box : R.string.mode_phone) : null, null));
        Ui.addRow(ag, Ui.row(this, t(R.string.ui_backup), t(R.string.ui_backup_sub), new View.OnClickListener() {
            public void onClick(View v) {
                askBackup();
            }
        }));
        if (host && prefs.pairCode().length() == 12) {
            Ui.addRow(ag, Ui.row(this, t(R.string.btn_add_phone), null, new View.OnClickListener() {
                public void onClick(View v) {
                    screen = SCREEN_INVITE;
                    render();
                }
            }));
        }
        if (guest) {
            Ui.addRow(ag, Ui.row(this, t(R.string.guest_link_box), t(R.string.guest_settings_desc), new View.OnClickListener() {
                public void onClick(View v) {
                    resetThisDevice(false);   // back to the start page, where a box or an account can be linked
                }
            }));
        } else if (adv() && !host) {
            Ui.addRow(ag, Ui.row(this, t(R.string.mg_title), null, new View.OnClickListener() {
                public void onClick(View v) {
                    if (sending || fetching) return;
                    screen = SCREEN_BOXES;
                    render();
                }
            }));
            if (prefs.fbSignedIn()) {
                final boolean noMail = Fb.isNoMail(prefs.fbEmail());
                Ui.addRow(ag, Ui.row(this, noMail ? t(R.string.acct_no_email_line) : t(R.string.acct_signed, prefs.fbEmail()), null, null));
                if (prefs.fbUser().length() > 0) {
                    Ui.addRow(ag, Ui.row(this, t(R.string.acct_user_line, prefs.fbUser()), null, null));
                }
                Ui.addRow(ag, Ui.row(this, t(R.string.prof_manage), t(R.string.prof_manage_sub), new View.OnClickListener() {
                    public void onClick(View v) {
                        openProfile();
                    }
                }));
            } else {
                Ui.addRow(ag, Ui.row(this, t(R.string.acct_btn_open), t(R.string.acct_none), new View.OnClickListener() {
                    public void onClick(View v) {
                        acctCreate = false;
                        screen = SCREEN_ACCOUNT;
                        render();
                    }
                }));
            }
        }
        if (!adv() && !host && !guest && prefs.fbSignedIn()) {
            Ui.addRow(ag, Ui.row(this, t(R.string.prof_manage), t(R.string.prof_manage_sub), new View.OnClickListener() {
                public void onClick(View v) {
                    openProfile();
                }
            }));
        }
        Ui.add(root, ag, 8);

        // danger zone: deleting the account lives here, away from the everyday settings
        Ui.add(root, sectionTitle(t(R.string.danger_title)), 40);
        Button del = Ui.button(this, t(R.string.btn_delete_account), 2);
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmDeleteAccount();
            }
        });
        Ui.add(root, del, 12);
        return;
        }

        // ----- interface: simple / advanced, theme, colour, language -----
        if (pg == SP_INTERFACE) {
        LinearLayout md = Ui.card(this);
        Ui.add(md, Ui.tv(this, t(R.string.theme_title), 13, Ui.text2, true), 0);
        final String[] keys = new String[]{"dark", "light", "system"};
        int cur = 0;
        for (int i = 0; i < keys.length; i++) if (keys[i].equals(prefs.theme())) cur = i;
        Ui.add(md, Ui.segmented(this,
                new String[]{t(R.string.theme_dark), t(R.string.theme_light), t(R.string.theme_system)}, cur, new Ui.Pick() {
                    public void on(int i) {
                        prefs.setTheme(keys[i]);
                        recreate();
                    }
                }), 8);
        Ui.add(md, Ui.tv(this, t(R.string.accent_title), 13, Ui.text2, true), 22);
        Ui.add(md, body(t(R.string.accent_per_mode)), 4);
        Ui.add(md, Ui.swatches(this, prefs.accent(), new Ui.Pick() {
            public void on(int i) {
                prefs.setAccent(i);
                recreate();
            }
        }), 4);
        Ui.add(md, Ui.tv(this, t(R.string.lang_title), 13, Ui.text2, true), 22);
        Ui.add(md, Ui.segmented(this, Lang.NAMES, Lang.index(this), new Ui.Pick() {
            public void on(int i) {
                Lang.set(((MainActivity) MainPart3.this), Lang.CODES[i]);
                recreate();
            }
        }), 8);
        Ui.add(root, md, 8);
        return;
        }

        // ----- alerts + waking -----
        if (pg == SP_WAKING) {
        if (!host && !guest) {
            Ui.add(root, sectionTitle(t(R.string.sec_alerts)), 8);
            LinearLayout ng = Ui.group(this);
            View alertSwitch = Ui.switchRow(this, t(R.string.alert_title), t(adv() ? R.string.alert_desc : R.string.s_alert_desc), prefs.monitor(), new Toggle.OnChange() {
                public void on(boolean v) {
                    prefs.setMonitor(v);
                    if (v) {
                        if (Build.VERSION.SDK_INT >= 33) askNotificationPermission();
                        if (Build.VERSION.SDK_INT >= 21) MonitorJob.schedule(((MainActivity) MainPart3.this));
                    } else if (Build.VERSION.SDK_INT >= 21) {
                        MonitorJob.cancel(((MainActivity) MainPart3.this));
                    }
                    toast(t(v ? R.string.alert_enabled : R.string.alert_disabled));
                }
            });
            alertSwitch.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 20), Ui.dp(this, 14));
            Ui.addRow(ng, alertSwitch);
            Ui.add(root, ng, 8);
        }

        // ----- waking -----
        if (!host) {
            Ui.add(root, sectionTitle(t(R.string.sec_wake)), 24);
            LinearLayout wg = Ui.group(this);
            if (!guest) {
                if (adv()) {
                    View directSwitch = Ui.switchRow(this, t(R.string.direct_title), t(R.string.direct_desc), prefs.direct(), new Toggle.OnChange() {
                        public void on(boolean v) {
                            prefs.setDirect(v);
                        }
                    });
                    directSwitch.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 20), Ui.dp(this, 14));
                    Ui.addRow(wg, directSwitch);
                }
                Ui.addRow(wg, Ui.row(this, t(R.string.sched_btn), null, new View.OnClickListener() {
                    public void onClick(View v) {
                        openSchedule();
                    }
                }));
                if (adv() && Build.VERSION.SDK_INT >= 33) {
                    Ui.addRow(wg, Ui.row(this, t(R.string.tile_add), t(R.string.tile_title), new View.OnClickListener() {
                        public void onClick(View v) {
                            addTile();
                        }
                    }));
                } else if (adv() && Build.VERSION.SDK_INT >= 24) {
                    Ui.addRow(wg, Ui.row(this, t(R.string.tile_title), t(R.string.tile_hint), null));
                }
            }
            if (adv()) {
                Ui.addRow(wg, Ui.row(this, t(R.string.btn_test), null, new View.OnClickListener() {
                    public void onClick(View v) {
                        screen = SCREEN_TEST;
                        render();
                    }
                }));
            }
            Ui.addRow(wg, Ui.row(this, t(R.string.btn_shortcut), null, new View.OnClickListener() {
                public void onClick(View v) {
                    boolean ok = ShortcutHelper.pin(((MainActivity) MainPart3.this));
                    toast(ok ? t(R.string.sc_ok) : t(R.string.sc_unsupported));
                }
            }));
            Ui.add(root, wg, 8);
        }
        return;
        }

        if (pg == SP_UPDATES) {
        // about: version only (the github build also has a manual update check)
        LinearLayout up = Ui.group(this);
        LinearLayout upInfo = new LinearLayout(this);
        upInfo.setOrientation(LinearLayout.VERTICAL);
        upInfo.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16));
        upInfo.addView(Ui.tv(this, adv() ? t(R.string.upd_current, AppInfo.installedName(this), AppInfo.installedCode(this)) : t(R.string.version_line, AppInfo.installedName(this)), 16, Ui.text, false));
        Ui.addRow(up, upInfo);
        Updater.addRow(this, up);
        final String projectUrl = getString(R.string.project_url).trim();
        if (projectUrl.startsWith("https://")) {
            Ui.addRow(up, Ui.row(this, t(R.string.link_project), null, new View.OnClickListener() {
                public void onClick(View v) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(projectUrl)));
                    } catch (Exception e) {
                        toast(projectUrl);
                    }
                }
            }));
        }
        Ui.add(root, up, 8);
        return;
        }

        // ----- advanced page -----
        // backup server: used automatically when the main one (ntfy.sh) is down
        final boolean isHost = Prefs.MODE_HOST.equals(prefs.mode());
        LinearLayout bk = Ui.card(this);
        bk.addView(Ui.tv(this, t(R.string.bak_title), 16, Ui.text, true));
        Ui.add(bk, body(t(R.string.bak_desc)), 6);
        final EditText bkIn = Ui.input(this, t(R.string.bak_hint), false);
        bkIn.setText(prefs.backupServer());
        Ui.add(bk, bkIn, 10);
        Button bkSave = Ui.button(this, t(R.string.btn_save), 1);
        bkSave.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String raw = bkIn.getText().toString().trim();
                if (raw.length() == 0) {
                    prefs.setBackupServer("");
                    prefs.setActive("");
                    toast(t(R.string.bak_cleared));
                } else {
                    String clean = Prefs.cleanServer(raw);
                    if (clean == null || clean.equals(prefs.server())) {
                        toast(t(R.string.bak_invalid));
                        return;
                    }
                    prefs.setBackupServer(clean);
                    toast(t(R.string.bak_saved));
                }
                if (isHost) restartHostService();   // the box must start listening on the new server
                render();
            }
        });
        Ui.add(bk, bkSave, 10);
        if (!isHost && prefs.backupServer().length() > 0) {
            Button bkTest = Ui.button(this, t(R.string.btn_bak_test), 1);
            bkTest.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    testBackup();
                }
            });
            Ui.add(bk, bkTest, 8);
            bakOut = Ui.tv(this, "", 13, Ui.text2, false);
            bakOut.setLineSpacing(0, 1.15f);
            Ui.add(bk, bakOut, 8);
            String act = prefs.activeServer().length() > 0 ? prefs.activeServer() : prefs.server();
            Ui.add(bk, Ui.tv(this, t(R.string.bak_active, act), 12, Ui.text2, false), 8);
        }
        // ----- advanced only: log, how it works, backup server -----
        {
            LinearLayout xg = Ui.group(this);
            Ui.addRow(xg, Ui.row(this, t(R.string.btn_log), null, new View.OnClickListener() {
                public void onClick(View v) {
                    screen = SCREEN_LOG;
                    render();
                }
            }));
            Ui.add(root, xg, 8);
            LinearLayout about = Ui.card(this);
            about.addView(Ui.tv(this, t(R.string.about_title), 16, Ui.text, true));
            Ui.add(about, body(t(R.string.about_text)), 8);
            Ui.add(root, about, 12);
            Ui.add(root, bk, 12);
        }

    }

    /** The Settings menu: a short list of pages instead of one long scroll. */
    void settingsHub(boolean host, boolean guest) {
        // Simple / Advanced sits at the top of the menu: one tap from the home screen, never in the way
        LinearLayout modeCard = Ui.card(this);
        Ui.add(modeCard, Ui.segmented(this, new String[]{t(R.string.mode_simple), t(R.string.mode_advanced)}, adv() ? 1 : 0, new Ui.Pick() {
            public void on(int i) {
                prefs.setAdvanced(i == 1);
                recreate();   // repaints the whole app in this mode's own colour
            }
        }), 0);
        Ui.add(modeCard, body(t(adv() ? R.string.mode_desc_adv : R.string.mode_desc_simple)), 10);
        Ui.add(root, modeCard, 4);
        LinearLayout g = Ui.group(this);
        Ui.addRow(g, withIcon(Glyph.USER, hubRow(t(R.string.sec_account), guest ? t(R.string.guest_label) : prefs.user(), SP_ACCOUNT)));
        Ui.addRow(g, withIcon(Glyph.LOOK, hubRow(t(R.string.sec_mode), t(R.string.ui_sub_look), SP_INTERFACE)));
        if (!host) Ui.addRow(g, withIcon(Glyph.BELL, hubRow(t(R.string.grp_waking), t(R.string.ui_sub_wake), SP_WAKING)));
        Ui.addRow(g, withIcon(Glyph.DOWN, hubRow(t(R.string.sec_updates), t(R.string.version_line, AppInfo.installedName(this)), SP_UPDATES)));
        if (adv()) Ui.addRow(g, withIcon(Glyph.LINES, hubRow(t(R.string.adv_title), t(R.string.ui_sub_adv), SP_ADVANCED)));
        Ui.add(root, g, 16);
        TextView out = Ui.link(this, t(R.string.btn_logout), null);
        out.setTextColor(Ui.danger);
        out.setGravity(Gravity.CENTER);
        out.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmLogout();
            }
        });
        Ui.add(root, out, 24);
    }

    /** Password first, then the protected text goes to the share menu. */
    private void askBackup() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        Ui.add(box, body(t(R.string.ui_backup_msg)), 0);
        final android.widget.EditText pw = Ui.input(this, t(R.string.ui_password), true);
        Ui.add(box, pw, 10);
        new Dlg(this).setTitle(t(R.string.ui_backup)).setView(box)
                .setNegativeButton(t(R.string.btn_pc_cancel), null)
                .setPositiveButton(t(R.string.btn_save), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        String secret = pw.getText().toString();
                        if (secret.length() < 8) {
                            toast(t(R.string.ui_password_short));
                            return;
                        }
                        try {
                            android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND);
                            send.setType("text/plain");
                            send.putExtra(android.content.Intent.EXTRA_TEXT, Backup.export(prefs, secret));
                            startActivity(android.content.Intent.createChooser(send, t(R.string.ui_backup)));
                        } catch (Exception e) {
                            toast(t(R.string.ui_backup_failed));
                        }
                    }
                }).show();
    }

    private View withIcon(int type, View view) {
        LinearLayout row = (LinearLayout) view;   // hubRow builds it with Ui.row
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24));
        lp.rightMargin = Ui.dp(this, 16);
        if (Build.VERSION.SDK_INT >= 17) lp.setMarginEnd(Ui.dp(this, 16));
        row.addView(Glyph.view(this, type, Ui.accent, 0, 0), 0, lp);
        return row;
    }
}
