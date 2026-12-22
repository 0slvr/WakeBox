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

abstract class MainPart4 extends MainPart3 {

    View hubRow(String title, String sub, final int page) {
        return Ui.row(this, title, sub, new View.OnClickListener() {
            public void onClick(View v) {
                settingsPage = page;
                render();
            }
        });
    }

    /** Last safety step before deleting: the person has to type a word, so a stray tap cannot delete anything. */
    void askTypeToDelete() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad / 2, pad, 0);
        Ui.add(box, body(t(R.string.del_type_msg, t(R.string.del_type_word))), 8);
        final EditText word = Ui.input(this, t(R.string.del_type_word), false);
        Ui.add(box, word, 10);
        new Dlg(this)
                .setTitle(t(R.string.del_type_title))
                .setView(box)
                .setNegativeButton(t(R.string.del_cancel), null)
                .setPositiveButton(t(R.string.del_go), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        if (word.getText().toString().trim().equalsIgnoreCase(t(R.string.del_type_word))) {
                            doDeleteAccount();
                        } else {
                            toast(t(R.string.del_type_mismatch));
                        }
                    }
                })
                .show();
    }

    /** Explains what deleting the account does (it cannot be undone) and asks for confirmation. */
    void confirmDeleteAccount() {
        boolean host = Prefs.MODE_HOST.equals(prefs.mode());
        String msg = t(host ? R.string.del_msg_box : R.string.del_msg_phone);
        if (prefs.fbSignedIn()) msg = msg + "\n\n" + t(R.string.del_msg_online);
        new Dlg(this)
                .setTitle(t(R.string.del_title))
                .setMessage(msg)
                .setNegativeButton(t(R.string.del_cancel), null)
                .setPositiveButton(t(R.string.del_go), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        askTypeToDelete();
                    }
                })
                .show();
    }

    void doDeleteAccount() {
        runDelete(null);
    }

    /**
     * Deletes the account. If relogPass is given, the password is first used to sign in again (a fresh login is
     * what the server asks for before it deletes an account), so the user never has to leave this flow.
     */
    void runDelete(final String relogPass) {
        if (!prefs.fbSignedIn()) {
            wipeThisDevice();
            toast(t(R.string.del_ok));
            return;
        }
        toast(t(R.string.del_working));
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                Fb.Res r;
                if (relogPass != null) {
                    String name = prefs.fbUser();                       // signIn clears it, and delete needs it
                    Fb.Res s = Fb.signIn(app, prefs, prefs.fbEmail(), relogPass);
                    if (name.length() > 0) prefs.fbSetUser(name);
                    r = s.ok ? Fb.deleteAccount(app, prefs) : s;
                } else {
                    r = Fb.deleteAccount(app, prefs);
                }
                final Fb.Res res = r;
                final boolean retried = relogPass != null;
                ui.post(new Runnable() {
                    public void run() {
                        if (res.ok) {
                            wipeThisDevice();
                            toast(t(R.string.del_ok));
                            return;
                        }
                        boolean tooOld = "CREDENTIAL_TOO_OLD_LOGIN_AGAIN".equals(res.error) || "TOKEN_EXPIRED".equals(res.error);
                        if (tooOld && !retried) {
                            if (!prefs.fbHasPw()) {   // signs in with Google only: prove it with Google instead of a password
                                reauthGoogleThen(new Runnable() {
                                    public void run() {
                                        runDelete(null);
                                    }
                                });
                                return;
                            }
                            askPasswordThenDelete();
                            return;
                        }
                        String why;
                        if (tooOld) why = t(R.string.del_fail_login);
                        else if ("NETWORK".equals(res.error)) why = t(R.string.del_fail_net);
                        else if (retried && !tooOld && isLoginError(res.error)) why = acctError(res.error);
                        else why = t(R.string.del_fail_other) + "\n" + res.error;
                        new Dlg(((MainActivity) MainPart4.this))
                                .setTitle(t(R.string.del_fail_title))
                                .setMessage(why)
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                });
            }
        }).start();
    }

    boolean isLoginError(String e) {
        return e != null && (e.contains("PASSWORD") || e.contains("CREDENTIALS") || e.contains("EMAIL") || e.contains("TOO_MANY"));
    }

    /** The server wants a fresh login before deleting: ask for the password here and carry on with the delete. */
    void askPasswordThenDelete() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad / 2, pad, 0);
        Ui.add(box, body(t(R.string.del_relogin_msg, prefs.fbEmail())), 8);
        final EditText pw = Ui.input(this, t(R.string.hint_password), true);
        Ui.add(box, pw, 10);
        new Dlg(this)
                .setTitle(t(R.string.del_relogin_title))
                .setView(box)
                .setNegativeButton(t(R.string.del_cancel), null)
                .setPositiveButton(t(R.string.del_relogin_go), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        String pass = pw.getText().toString();
                        if (pass.length() == 0) {
                            toast(t(R.string.err_credentials));
                            return;
                        }
                        runDelete(pass);
                    }
                })
                .show();
    }

    /** Asks, then logs this device out and goes back to the start page. Nothing is deleted from the server. */
    void confirmLogout() {
        boolean host = Prefs.MODE_HOST.equals(prefs.mode());
        new Dlg(this)
                .setTitle(t(R.string.logout_title))
                .setMessage(t(host ? R.string.logout_msg_box : (prefs.guest() ? R.string.logout_msg_guest : R.string.logout_msg_phone)))
                .setNegativeButton(t(R.string.del_cancel), null)
                .setPositiveButton(t(R.string.logout_go), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        resetThisDevice(false);
                    }
                })
                .show();
    }

    /** Forgets everything on this device (account sign-in, box link, computers, history) and goes back to the start. */
    void wipeThisDevice() {
        resetThisDevice(true);
    }

    /** Signs this device out and shows the start page. clearHistory = also empty the wake log (delete account only). */
    void resetThisDevice(boolean clearHistory) {
        Watchdog.cancel(this);
        if (Build.VERSION.SDK_INT >= 21) MonitorJob.cancel(this);
        stopService(new Intent(this, HostService.class));
        prefs.logout();
        Boxes.clear(prefs);
        prefs.fbSignOut();
        if (clearHistory) {
            History.clear(this);
            Remember.clear(this);   // the account is gone, so its saved login is useless
        }
        pcEdit = -1;
        lastResult = "";
        lastTitle = "";
        linkBox = 0;
        linkPc = 0;
        for (int i = 0; i < 4; i++) { stepState[i] = 0; stepNote[i] = ""; }
        boxState = BOX_UNKNOWN;
        boxCheckedAt = 0;
        pairStep = 0;
        screen = SCREEN_HOME;
        render();
    }

    // ---------------- log ----------------

    void showLog() {
        header(t(R.string.log_title), null, true, false);
        Ui.add(root, Ui.segmented(this, new String[]{t(R.string.log_tab_activity), t(R.string.log_tab_tech)}, logTab,
                new Ui.Pick() {
                    public void on(int i) {
                        logTab = i;
                        render();
                    }
                }), 16);
        if (logTab == 0) showActivity();
        else showTechLog();
    }

    /** The readable list: what was asked, what the home box did, and when. */
    void showActivity() {
        List<History.Entry> list = History.list(this, 100);
        LinearLayout card = Ui.card(this);
        if (list.isEmpty()) {
            card.addView(body(t(R.string.hist_empty)));
        }
        for (int i = 0; i < list.size(); i++) {
            History.Entry e = list.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            int col = e.level == History.OK ? Ui.ok : (e.level == History.WARN ? Ui.warn : Ui.danger);
            TextView ic = Ui.tv(this, "", 18, col, true);
            Icons.set(ic, e.level == History.OK ? Icons.CHECK : (e.level == History.WARN ? Icons.BANG : Icons.CROSS), col);
            ic.setGravity(Gravity.CENTER);
            row.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 28), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout colv = new LinearLayout(this);
            colv.setOrientation(LinearLayout.VERTICAL);
            colv.addView(Ui.tv(this, e.text, 15, Ui.text, true));
            String sub = kindLabel(e.kind) + (e.who.length() > 0 ? "  ·  " + (e.who.equals(Build.MODEL) ? t(R.string.this_phone) : e.who) : "")
                    + "  ·  " + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(e.time));
            colv.addView(Ui.tv(this, sub, 12, Ui.text2, false));
            row.addView(colv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            String day = dayLabel(e.time);
            if (i == 0 || !day.equals(dayLabel(list.get(i - 1).time))) {
                Ui.add(card, Ui.tv(this, day, 13, Ui.accent, true), i == 0 ? 0 : 18);
            }
            Ui.add(card, row, 12);
        }
        Ui.add(root, card, 12);
        if (!list.isEmpty()) {
            Button cl = Ui.button(this, t(R.string.btn_clear_activity), 1);
            cl.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    History.clear(((MainActivity) MainPart4.this));
                    render();
                }
            });
            Ui.add(root, cl, 12);
        }
    }

    String dayLabel(long time) {
        if (DateUtils.isToday(time)) return t(R.string.day_today);
        if (DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS)) return t(R.string.day_yesterday);
        return new SimpleDateFormat("MM-dd", Locale.US).format(new Date(time));
    }

    String kindLabel(String kind) {
        if ("wake".equals(kind)) return t(R.string.hist_k_wake);
        if ("in".equals(kind)) return t(R.string.hist_k_in);
        if ("box".equals(kind)) return t(R.string.hist_k_box);
        if ("pc".equals(kind)) return t(R.string.hist_k_pc);
        if ("sec".equals(kind)) return t(R.string.hist_k_sec);
        if ("sched".equals(kind)) return t(R.string.hist_k_sched);
        return kind;
    }

    String whenStr(long time) {
        String pat = DateUtils.isToday(time) ? "HH:mm" : "MM-dd HH:mm";
        return new SimpleDateFormat(pat, Locale.US).format(new Date(time));
    }

    void showTechLog() {
        final String log = AppLog.readNewestFirst(this);
        LinearLayout card = Ui.card(this);
        TextView lt = Ui.tv(this, log.length() == 0 ? t(R.string.log_empty) : log, 12, Ui.text, false);
        lt.setTypeface(Typeface.MONOSPACE);
        if (Build.VERSION.SDK_INT >= 17) lt.setTextDirection(View.TEXT_DIRECTION_LTR);
        lt.setTextIsSelectable(true);
        card.addView(lt);
        Ui.add(root, card, 12);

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
                AppLog.clear(((MainActivity) MainPart4.this));
                render();
            }
        });
        Ui.add(root, row2(cp, cl), 12);
    }

    void openGuide() {
        guideStep = -1;
        guideList = false;
        screen = SCREEN_GUIDE;
        render();
    }

    void openVideo(String v) {
        try {
            String url = v.startsWith("http") ? v
                    : "https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode(v, "UTF-8");
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast(t(R.string.guide_no_browser));
        }
    }

    /** The setup guide: one step per page, with a picture, short text and a video button. */
    void showGuide() {
        header(t(R.string.guide_title), null, true, false);
        final int n = STEPS.length;
        int done = 0;
        for (int k = 0; k < n; k++) if (prefs.guideDone("f" + k)) done++;
        if (guideStep < 0) {
            guideStep = 0;
            for (int k = 0; k < n; k++) {
                if (!prefs.guideDone("f" + k)) {
                    guideStep = k;
                    break;
                }
            }
        }
        if (guideList) {
            showGuideList(done);
            return;
        }
        final int i = guideStep;

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.tv(this, t(R.string.guide_step, i + 1, n), 13, Ui.text2, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(Ui.link(this, t(R.string.guide_all), new View.OnClickListener() {
            public void onClick(View v) {
                guideList = true;
                render();
            }
        }));
        Ui.add(root, top, 10);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        for (int k = 0; k < n; k++) {
            View seg = new View(this);
            seg.setBackground(Ui.rounded(this, k <= i ? Ui.accent : Ui.stroke, 3, 0, 0));
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, Ui.dp(this, 5), 1f);
            sl.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            bar.addView(seg, sl);
        }
        Ui.add(root, bar, 4);

        Ui.add(root, sectionTitle(t(STEPS[i][0])), 18);
        LinearLayout art = Ui.card(this);
        art.addView(new GuideArt(this, STEPS[i][3]),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.add(root, art, 8);

        Ui.add(root, Ui.tv(this, t(STEPS[i][1]), 21, Ui.text, true), 16);
        TextView d = Ui.tv(this, t(STEPS[i][2]), 15, Ui.text2, false);
        d.setLineSpacing(0, 1.25f);
        Ui.add(root, d, 8);

        final String vid = VIDEOS[i];
        Button video = Ui.button(this, "\u25B6   " + t(R.string.guide_video), 1);
        video.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openVideo(vid);
            }
        });
        Ui.add(root, video, 18);

        Button next = Ui.button(this, t(i < n - 1 ? R.string.guide_done_next : R.string.guide_finish), 0);
        next.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                prefs.setGuideDone("f" + i, true);
                if (i < n - 1) {
                    guideStep = i + 1;
                } else {
                    screen = SCREEN_HOME;
                    toast(t(R.string.guide_finished));
                }
                render();
            }
        });
        if (i > 0) {
            Button back = Ui.button(this, t(R.string.btn_back), 1);
            back.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    guideStep = i - 1;
                    render();
                }
            });
            Ui.add(root, row2(back, next), 10);
        } else {
            Ui.add(root, next, 10);
        }
        if (i < n - 1) {
            TextView skip = Ui.link(this, t(R.string.guide_skip), new View.OnClickListener() {
                public void onClick(View v) {
                    guideStep = i + 1;
                    render();
                }
            });
            skip.setGravity(Gravity.CENTER);
            Ui.add(root, skip, 6);
        }
        TextView prog = Ui.tv(this, t(R.string.guide_progress, done, n), 12, Ui.text2, false);
        prog.setGravity(Gravity.CENTER);
        Ui.add(root, prog, 10);
    }

    /** "All steps": the whole list with what is done; tap one to jump to it. */
    void showGuideList(int done) {
        Ui.add(root, body(t(R.string.guide_progress, done, STEPS.length)), 12);
        int lastSec = -1;
        LinearLayout card = null;
        for (int k = 0; k < STEPS.length; k++) {
            if (STEPS[k][0] != lastSec) {
                if (card != null) Ui.add(root, card, 8);
                lastSec = STEPS[k][0];
                Ui.add(root, sectionTitle(t(lastSec)), 22);
                card = Ui.card(this);
            }
            final int at = k;
            boolean ok = prefs.guideDone("f" + k);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            row.addView(Ui.tv(this, ok ? "\u2713" : "\u25CB", 20, ok ? Ui.accent : Ui.text2, true),
                    new LinearLayout.LayoutParams(Ui.dp(this, 32), ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(Ui.tv(this, t(STEPS[k][1]), 15, ok ? Ui.text2 : Ui.text, true),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    guideStep = at;
                    guideList = false;
                    render();
                }
            });
            Ui.add(card, row, 0);
        }
        if (card != null) Ui.add(root, card, 8);
        Button cont = Ui.button(this, t(R.string.guide_continue), 0);
        cont.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                guideList = false;
                render();
            }
        });
        Ui.add(root, cont, 22);
        TextView reset = Ui.link(this, t(R.string.guide_reset), new View.OnClickListener() {
            public void onClick(View v) {
                prefs.resetGuide();
                guideStep = 0;
                guideList = false;
                render();
            }
        });
        reset.setGravity(Gravity.CENTER);
        Ui.add(root, reset, 8);
    }

    void showTest() {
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
        outCard.setVisibility(View.GONE);
        Ui.add(root, outCard, 12);

        testStart.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                testStart.setEnabled(false);
                ((View) testOut.getParent()).setVisibility(View.VISIBLE);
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
    void checkBox(boolean force) {
        if (prefs.guest()) return;
        if (!prefs.loggedIn() || !Prefs.MODE_CONTROLLER.equals(prefs.mode())) return;
        if (boxState == BOX_CHECKING) return;
        if (!force && boxCheckedAt > 0 && System.currentTimeMillis() - boxCheckedAt < 15000) return;
        final Context app = getApplicationContext();
        final int before = boxState;
        final String forTopic = prefs.topic();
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
                        if (!forTopic.equals(prefs.topic())) return;
                        boxState = r;
                        boxCheckedAt = System.currentTimeMillis();
                        if (r == Waker.PING_ONLINE) boxMs = Waker.lastPingMs;
                        rememberBox(r);
                        if (r != before) {
                            AppLog.add(app, "home box status: " + describeBox(r));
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

    String describeBox(int r) {
        if (r == Waker.PING_ONLINE) return "online";
        if (r == Waker.PING_OFFLINE) return "offline (no answer)";
        if (r == Waker.PING_DENIED) return "online, but it rejected the command (" + Waker.lastDenied + ")";
        return "unknown (this phone has no internet)";
    }

    /** Lets the background monitor know what the screen just learned, so it doesn't repeat an alert. */
    void rememberBox(int state) {
        if (state == Waker.PING_ONLINE || state == Waker.PING_DENIED) History.box(this, prefs, true);
        else if (state == Waker.PING_OFFLINE) History.box(this, prefs, false);
    }

    void refreshBox() {
        if (twinLink != null) twinLink.setVisibility(boxState == Waker.PING_OFFLINE ? View.VISIBLE : View.GONE);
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
                if (prefs.backupServer().length() > 0 && prefs.backupServer().equals(prefs.activeServer())) {
                    sub = (sub.length() > 0 ? sub + "  ·  " : "") + t(R.string.via_backup);
                }
            } else if (boxState == Waker.PING_OFFLINE) {
                color = Ui.danger;
                text = t(R.string.box_offline);
                sub = t(R.string.box_offline_hint);
            } else if (boxState == Waker.PING_DENIED) {
                color = Ui.warn;
                text = t(R.string.box_denied);
                sub = t("time".equals(Waker.lastDenied) ? R.string.box_denied_time : R.string.box_denied_auth);
            } else if (boxState == Waker.PING_NO_NET) {
                color = Ui.warn;
                text = t(Waker.serverRefused ? R.string.title_server : R.string.box_no_net);
                sub = Waker.serverRefused ? Waker.lastFail : t(R.string.box_no_net_hint);
            } else {
                color = Ui.text2;
                text = t(R.string.box_unknown);
            }
            if (adv() && boxCheckedAt > 0 && boxState != BOX_CHECKING && boxState != BOX_UNKNOWN) {
                String when = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(boxCheckedAt));
                String line = t(R.string.box_checked_at, when);
                sub = sub.length() > 0 ? sub + "\n" + line : line;
            }
            if (!adv()) {
                // simple mode: one plain sentence, no technical hints
                if (boxState == Waker.PING_ONLINE) { text = t(R.string.s_ready); sub = ""; }
                else if (boxState == Waker.PING_OFFLINE) { text = t(R.string.s_box_off); sub = t(R.string.s_box_hint); }
                else if (boxState == Waker.PING_DENIED) { text = t(R.string.s_setup_title); sub = t(R.string.s_setup_hint); }
                else if (boxState == Waker.PING_NO_NET && !Waker.serverRefused) { text = t(R.string.s_no_net_title); sub = t(R.string.s_net_hint); }
                else if (boxState == Waker.PING_NO_NET) { text = t(R.string.s_try_later); sub = t(R.string.s_try_later_msg); }
            }
            boxDot.setTextColor(color);
            if (boxCard != null && headSub != null) {
                boolean online = boxState == Waker.PING_ONLINE;
                boxCard.setVisibility(online ? View.GONE : View.VISIBLE);
                headSub.setVisibility(online ? View.VISIBLE : View.GONE);
                if (online) {
                    headSub.setText("● " + text);
                    headSub.setTextColor(Ui.ok);
                    headSub.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            checkBox(true);
                            refreshPcStatus(true);
                        }
                    });
                }
            }
            boxText.setText(text);
            boxSub.setText(sub);
            boxSub.setVisibility(sub.length() == 0 || boxState == Waker.PING_ONLINE ? View.GONE : View.VISIBLE);
        }
        refreshHero();
    }

    // ---------------- actions ----------------

    void sendWake() {
        if (prefs.mac().length() == 0) {
            toast(t(R.string.res_no_mac));
            return;
        }
        if (sending) return;
        final Context app = getApplicationContext();
        sending = true;
        final int gen = ++wakeGen;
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
                                if (!sending || gen != wakeGen) return;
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
                        if (gen != wakeGen) return;
                        sending = false;
                        if (o.stepPc == 2) {
                            pcUp.put(prefs.mac(), Integer.valueOf(1));
                            updatePcDots();
                        }
                        applyOutcome(o);
                        PowerHelp.maybeAsk(((MainActivity) MainPart4.this), o.reason);
                        lastTitle = o.title;
                        lastResult = o.msg;
                        if (!adv()) simplify(o);
                        // what we just learned about the home box
                        if (prefs.guest()) {
                            refreshBox();
                            return;
                        }
                        rememberBox(o.reason == Waker.R_BOX_LOST ? Waker.PING_OFFLINE : (o.stepBox == 2 ? Waker.PING_ONLINE : (o.reason == Waker.R_BOX_NO_REPLY ? Waker.PING_OFFLINE : 0)));
                        if (o.reason == Waker.R_BOX_LOST) {
                            boxState = Waker.PING_OFFLINE;
                            boxCheckedAt = System.currentTimeMillis();
                        } else if (o.stepBox == 2) {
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
}
