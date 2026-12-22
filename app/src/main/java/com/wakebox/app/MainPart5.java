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

abstract class MainPart5 extends MainPart4 {

    /** Simple mode: replaces the technical result text with one short, plain sentence. */
    void simplify(Waker.Outcome o) {
        int title;
        int msg = 0;
        if (o.reason == Waker.R_OK) {
            if (o.stepPc == 2) {
                title = o.title.equals(t(R.string.title_pc_already)) ? R.string.s_pc_already : R.string.s_pc_on;
            } else {
                title = R.string.s_sent;
                msg = R.string.s_sent_msg;
            }
        } else if (o.reason == Waker.R_PC_DOWN) {
            title = R.string.s_pc_down;
            msg = R.string.s_pc_down_msg;
        } else if (o.reason == Waker.R_LINK_LOST || o.reason == Waker.R_BOX_LOST) {
            title = R.string.s_power_title;
            msg = R.string.s_power_msg;
        } else if (o.reason == Waker.R_BOX_NO_REPLY) {
            title = R.string.s_box_off;
            msg = R.string.s_box_hint;
        } else if (o.reason == Waker.R_PHONE_NET) {
            title = R.string.s_no_net_title;
            msg = R.string.s_net_hint;
        } else if (o.reason == Waker.R_SERVER) {
            title = R.string.s_try_later;
            msg = R.string.s_try_later_msg;
        } else if (o.reason == Waker.R_TIME) {
            title = R.string.s_time_title;
            msg = R.string.s_time_msg;
        } else {
            title = R.string.s_setup_title;
            msg = R.string.s_setup_hint;
        }
        lastTitle = t(title);
        lastResult = msg == 0 ? "" : t(msg);
    }

    /** Stops and starts the listening service again (the home box, after the backup server changed). */
    void restartHostService() {
        stopService(new Intent(this, HostService.class));
        ui.postDelayed(new Runnable() {
            public void run() {
                HostService.start(((MainActivity) MainPart5.this));
            }
        }, 1200);
    }

    /** Asks the home box to answer through the backup server only. */
    void testBackup() {
        final String bk = prefs.backupServer();
        if (bk.length() == 0) return;
        final Context app = getApplicationContext();
        if (bakOut != null) {
            bakOut.setTextColor(Ui.text2);
            bakOut.setText(t(R.string.bak_test_running));
        }
        new Thread(new Runnable() {
            public void run() {
                final int r = Waker.pingVia(app, prefs, bk);
                ui.post(new Runnable() {
                    public void run() {
                        if (bakOut == null) return;
                        boolean good = r == Waker.PING_ONLINE || r == Waker.PING_DENIED;
                        bakOut.setTextColor(good ? Ui.ok : Ui.danger);
                        bakOut.setText(good ? t(R.string.bak_test_ok)
                                : (r == Waker.PING_OFFLINE ? t(R.string.bak_test_nobox) : t(R.string.bak_test_nonet)));
                    }
                });
            }
        }).start();
    }

    /** Clears the last wake result (used when another computer is picked or the list changes). */
    void resetResult() {
        lastResult = "";
        lastTitle = "";
        for (int i = 0; i < 4; i++) { stepState[i] = 0; stepNote[i] = ""; }
        linkPc = 0;
        linkBox = (boxState == Waker.PING_ONLINE || boxState == Waker.PING_DENIED) ? 2
                : ((boxState == Waker.PING_OFFLINE || boxState == Waker.PING_NO_NET) ? 3 : 0);
    }

    /** Replaces the list on this phone with the one saved on the home box. */
    void fetchPcsFromHost() {
        if (prefs.guest()) return;
        final Context app = getApplicationContext();
        final String forTopic = prefs.topic();
        fetching = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                final String list = Waker.fetchPcs(app, prefs);
                ui.post(new Runnable() {
                    public void run() {
                        fetching = false;
                        if (!forTopic.equals(prefs.topic())) return;
                        List<Pc> got = list == null ? new ArrayList<Pc>() : Pc.decode(list);
                        if (!got.isEmpty()) {
                            prefs.savePcs(got);
                            prefs.setPcSel(0);
                            pcEdit = -1;
                            resetResult();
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

    /** After login with a MAC: join the list that is already saved on the home box instead of replacing it. */
    // ---------------- online account ----------------

    void showAccount() {
        header(t(R.string.acct_sec), null, true, false);
        accountCard(true);
    }

    void openProfile() {
        profInfo = null;
        profTried = false;
        screen = SCREEN_PROFILE;
        render();
    }

    void showProfile() {
        header(t(R.string.prof_title), null, true, false);
        if (!prefs.fbSignedIn()) {
            Ui.add(root, body(t(R.string.acct_none)), 12);
            return;
        }
        final Context app = getApplicationContext();
        if (profInfo == null && !profLoading && !profTried) {
            profLoading = true;
            new Thread(new Runnable() {
                public void run() {
                    final Fb.Info i = Fb.lookup(app, prefs);
                    Fb.Acct a = Fb.pull(app, prefs);   // also refreshes the nickname and the number
                    ui.post(new Runnable() {
                        public void run() {
                            profLoading = false;
                            profTried = true;
                            if (i.ok) profInfo = i;
                            if (screen == SCREEN_PROFILE) render();
                        }
                    });
                }
            }).start();
        }
        final boolean hasPw = profInfo != null ? profInfo.hasPassword : prefs.fbHasPw();
        final boolean hasG = profInfo != null ? profInfo.hasGoogle : prefs.fbHasGoogle();
        final String gMail = profInfo != null ? profInfo.googleEmail : "";
        final boolean noMail = Fb.isNoMail(prefs.fbEmail());
        String none = t(R.string.prof_none);

        Ui.add(root, sectionTitle(t(R.string.prof_sec_id)), 8);
        LinearLayout ig = Ui.group(this);
        Ui.addRow(ig, Ui.row(this, t(R.string.prof_nick), prefs.fbNick().length() > 0 ? prefs.fbNick() : none, new View.OnClickListener() {
            public void onClick(View v) {
                askNick();
            }
        }));
        Ui.addRow(ig, Ui.row(this, t(R.string.prof_user), prefs.fbUser().length() > 0 ? prefs.fbUser() : (hasPw ? none : t(R.string.prof_user_needpw)),
                new View.OnClickListener() {
                    public void onClick(View v) {
                        if (hasPw) askChangeUsername();
                        else toast(t(R.string.prof_user_needpw));
                    }
                }));
        Ui.addRow(ig, Ui.row(this, t(R.string.prof_email), noMail ? t(R.string.acct_no_email_line) : prefs.fbEmail(),
                hasPw ? new View.OnClickListener() {
                    public void onClick(View v) {
                        askChangeEmail();
                    }
                } : null));
        Ui.addRow(ig, Ui.row(this, t(R.string.prof_phone), prefs.fbPhone().length() > 0 ? prefs.fbPhone() : none, new View.OnClickListener() {
            public void onClick(View v) {
                askPhone();
            }
        }));
        Ui.add(root, ig, 4);

        Ui.add(root, sectionTitle(t(R.string.prof_sec_sec)), 24);
        LinearLayout sg = Ui.group(this);
        Ui.addRow(sg, Ui.row(this, t(hasPw ? R.string.prof_pw_change : R.string.prof_pw_set), null, new View.OnClickListener() {
            public void onClick(View v) {
                if (hasPw) askChangePassword();
                else askSetPasswordViaGoogle();
            }
        }));
        if (hasG) {
            Ui.addRow(sg, Ui.row(this, t(hasPw ? R.string.prof_google_unlink : R.string.prof_google),
                    gMail.length() > 0 ? t(R.string.prof_google_linked, gMail) : null, new View.OnClickListener() {
                        public void onClick(View v) {
                            if (hasPw) askUnlinkGoogle();
                            else toast(t(R.string.prof_pw_msg_google));
                        }
                    }));
        } else {
            Ui.addRow(sg, Ui.row(this, t(R.string.prof_google_link), null, new View.OnClickListener() {
                public void onClick(View v) {
                    linkGoogle();
                }
            }));
        }
        Ui.add(root, sg, 4);
    }

    /** A small form in a dialog. The job runs in the background; null from it = success. */
    void formDialog(String title, String msg, String[] hints, boolean[] secret, String[] initial,
                            final String okMsg, final boolean reloadInfo, final Job job) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad / 2, pad, 0);
        if (msg != null) Ui.add(box, body(msg), 8);
        final EditText[] f = new EditText[hints.length];
        for (int i = 0; i < hints.length; i++) {
            f[i] = Ui.input(this, hints[i], secret[i]);
            if (initial != null && initial[i] != null) f[i].setText(initial[i]);
            if (!secret[i]) f[i].setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            Ui.add(box, f[i], 10);
            if (secret[i] && t(R.string.prof_pw_current).equals(hints[i])) Ui.add(box, forgotButton(), 8);
        }
        new Dlg(this)
                .setTitle(title)
                .setView(box)
                .setNegativeButton(t(R.string.pair_back), null)
                .setPositiveButton(t(R.string.acct_btn_save), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        final String[] v = new String[f.length];
                        for (int i = 0; i < f.length; i++) v[i] = f[i].getText().toString();
                        toast(t(R.string.saving));
                        final Context app = getApplicationContext();
                        new Thread(new Runnable() {
                            public void run() {
                                final String err = job.run(app, v);
                                ui.post(new Runnable() {
                                    public void run() {
                                        if (err == null) toast(okMsg);
                                        else if ("VERIFY_SENT".equals(err)) {
                                            new Dlg(((MainActivity) MainPart5.this))
                                                    .setMessage(t(R.string.prof_email_verify))
                                                    .setPositiveButton(android.R.string.ok, null)
                                                    .show();
                                        } else toast(acctError(err));
                                        if (reloadInfo) {
                                            profInfo = null;
                                            profTried = false;
                                        }
                                        if (screen == SCREEN_PROFILE) render();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .show();
    }

    /** "Forgot password?" inside the account dialogs: mails a reset link to the account email. */
    Button forgotButton() {
        Button b = Ui.button(this, t(R.string.acct_forgot), 1);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sendReset(prefs.fbEmail());
            }
        });
        return b;
    }

    void sendReset(final String email) {
        if (!validEmail(email) || Fb.isNoMail(email)) {
            toast(t(R.string.acct_need_email));
            return;
        }
        final Context app = getApplicationContext();
        toast(t(R.string.saving));
        new Thread(new Runnable() {
            public void run() {
                final Fb.Res r = Fb.resetPassword(app, email);
                ui.post(new Runnable() {
                    public void run() {
                        if (!r.ok) {
                            toast(acctError(r.error));
                            return;
                        }
                        new Dlg(((MainActivity) MainPart5.this))
                                .setMessage(t(R.string.acct_reset_sent, email))
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                });
            }
        }).start();
    }

    void askNick() {
        formDialog(t(R.string.prof_nick), t(R.string.prof_nick_msg), new String[]{t(R.string.prof_nick_hint)}, new boolean[]{false},
                new String[]{prefs.fbNick()}, t(R.string.prof_saved), false, new Job() {
                    public String run(Context app, String[] v) {
                        String n = v[0].trim();
                        if (n.length() > 30) return "BAD_NICK";
                        Fb.Res r = Fb.setNickname(app, prefs, n);
                        return r.ok ? null : r.error;
                    }
                });
    }

    void askPhone() {
        final String lang = Lang.code(this).split("-")[0];
        final String saved = prefs.fbPhone();
        final int found = CountryCodes.match(saved);
        final int[] pick = {found < 0 ? 0 : found};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad / 2, pad, 0);
        Ui.add(box, body(t(R.string.prof_phone_msg)), 8);
        final Button country = Ui.button(this, CountryCodes.label(pick[0], lang), 1);
        country.setAllCaps(false);
        Ui.add(box, country, 10);
        final EditText num = Ui.input(this, t(R.string.prof_phone_hint), false);
        num.setInputType(InputType.TYPE_CLASS_PHONE);
        num.setTextDirection(View.TEXT_DIRECTION_LTR);
        if (found >= 0) num.setText(saved.substring(CountryCodes.dial(found).length()));
        Ui.add(box, num, 10);
        country.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickCountry(lang, pick, country);
            }
        });

        new Dlg(this)
                .setTitle(t(R.string.prof_phone))
                .setView(box)
                .setNegativeButton(t(R.string.pair_back), null)
                .setPositiveButton(t(R.string.acct_btn_save), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        String n = num.getText().toString().replaceAll("[\\s\\-()./]", "");
                        if (n.startsWith("00")) n = "+" + n.substring(2);
                        // a local number loses its leading zero (Italy keeps it); a full +number is used as typed
                        if (n.length() > 0 && !n.startsWith("+")) {
                            if (n.startsWith("0") && !"+39".equals(CountryCodes.dial(pick[0]))) n = n.substring(1);
                            n = CountryCodes.dial(pick[0]) + n;
                        }
                        savePhone(n);
                    }
                })
                .show();
    }

    void savePhone(final String n) {
        if (n.length() > 0 && !n.matches("\\+[1-9][0-9]{7,14}")) {
            toast(acctError("BAD_PHONE"));
            return;
        }
        toast(t(R.string.saving));
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final Fb.Res r = Fb.setPhone(app, prefs, n);
                ui.post(new Runnable() {
                    public void run() {
                        toast(r.ok ? t(R.string.prof_saved) : acctError(r.error));
                        if (screen == SCREEN_PROFILE) render();
                    }
                });
            }
        }).start();
    }

    /** Searchable list of countries (by name or dialing code). */
    void pickCountry(final String lang, final int[] pick, final Button target) {
        final String[] labels = new String[CountryCodes.ALL.length];
        for (int i = 0; i < labels.length; i++) labels[i] = CountryCodes.label(i, lang);
        final java.util.List<Integer> shown = new java.util.ArrayList<Integer>();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 16);
        box.setPadding(pad, pad, pad, 0);
        final EditText search = Ui.input(this, t(R.string.prof_country_search), false);
        Ui.add(box, search, 0);
        final android.widget.ListView list = new android.widget.ListView(this);
        final android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<String>(
                Dlg.themed(this), android.R.layout.simple_list_item_1, new java.util.ArrayList<String>());
        list.setAdapter(adapter);
        box.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 320)));
        final Runnable filter = new Runnable() {
            public void run() {
                String q = search.getText().toString().trim().toLowerCase(new java.util.Locale(lang));
                shown.clear();
                adapter.clear();
                for (int i = 0; i < labels.length; i++) {
                    if (labels[i].toLowerCase(new java.util.Locale(lang)).contains(q)) {
                        shown.add(i);
                        adapter.add(labels[i]);
                    }
                }
            }
        };
        filter.run();
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
                filter.run();
            }

            public void afterTextChanged(android.text.Editable e) {
            }
        });
        final android.app.AlertDialog dlg = new Dlg(this)
                .setView(box)
                .setNegativeButton(t(R.string.pair_back), null)
                .show();
        list.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            public void onItemClick(android.widget.AdapterView<?> parent, View v, int position, long id) {
                pick[0] = shown.get(position);
                target.setText(labels[pick[0]]);
                dlg.dismiss();
            }
        });
    }

    void askChangePassword() {
        formDialog(t(R.string.prof_pw_change), t(R.string.prof_pw_msg),
                new String[]{t(R.string.prof_pw_current), t(R.string.prof_pw_new), t(R.string.prof_pw_again)},
                new boolean[]{true, true, true}, null, t(R.string.prof_pw_done), false, new Job() {
                    public String run(Context app, String[] v) {
                        if (v[0].length() == 0) return "NEED_PW";
                        if (v[1].length() < 8) return "WEAK_NEW";
                        if (!v[1].equals(v[2])) return "MISMATCH";
                        Fb.Res s = Fb.reauthPassword(app, prefs, v[0]);   // proves the old password, gives a fresh sign-in
                        if (!s.ok) return s.error;
                        Fb.Res r = Fb.changePassword(app, prefs, v[1]);
                        if (!r.ok) return r.error;
                        afterPasswordChanged(app, v[1]);
                        return null;
                    }
                });
    }

    /** The username login opens the stored email with the password, so it must be sealed again with the new one. */
    void afterPasswordChanged(Context app, String newPw) {
        String user = prefs.fbUser();
        if (user.length() > 0) Fb.refreshUsername(app, prefs, user, newPw, prefs.fbEmail());
        if (Remember.has(app)) Remember.save(app, Remember.ident(app), newPw);
    }

    /** The account signs in with Google only: after a fresh Google sign-in, it can get a password too. */
    void askSetPasswordViaGoogle() {
        reauthGoogleThen(new Runnable() {
            public void run() {
                formDialog(t(R.string.prof_pw_set), t(R.string.prof_pw_msg_google),
                        new String[]{t(R.string.prof_pw_new), t(R.string.prof_pw_again)},
                        new boolean[]{true, true}, null, t(R.string.prof_pw_done), true, new Job() {
                            public String run(Context app, String[] v) {
                                if (v[0].length() < 8) return "WEAK_NEW";
                                if (!v[0].equals(v[1])) return "MISMATCH";
                                Fb.Res r = Fb.changePassword(app, prefs, v[0]);
                                if (!r.ok) return r.error;
                                afterPasswordChanged(app, v[0]);
                                return null;
                            }
                        });
            }
        });
    }

    void askChangeEmail() {
        final String oldMail = prefs.fbEmail();
        formDialog(t(R.string.prof_email_change), t(R.string.prof_email_msg),
                new String[]{t(R.string.prof_email_new), t(R.string.prof_pw_current)},
                new boolean[]{false, true}, null, t(R.string.prof_email_done), false, new Job() {
                    public String run(Context app, String[] v) {
                        String mail = v[0].trim();
                        if (!validEmail(mail) || Fb.isNoMail(mail)) return "INVALID_EMAIL";
                        if (v[1].length() == 0) return "NEED_PW";
                        Fb.Res s = Fb.reauthPassword(app, prefs, v[1]);
                        if (!s.ok) return s.error;
                        Fb.Res r = Fb.changeEmail(app, prefs, mail);
                        if (!r.ok) return r.error;
                        if (r.pending) return "VERIFY_SENT";
                        String user = prefs.fbUser();
                        if (user.length() > 0) Fb.refreshUsername(app, prefs, user, v[1], mail);
                        if (Remember.has(app) && Remember.ident(app).equals(oldMail)) Remember.save(app, mail, v[1]);
                        return null;
                    }
                });
    }

    void askChangeUsername() {
        final String old = prefs.fbUser();
        formDialog(t(old.length() > 0 ? R.string.prof_user_change : R.string.acct_btn_user), t(R.string.prof_user_msg),
                new String[]{t(R.string.prof_user_new), t(R.string.prof_pw_current)},
                new boolean[]{false, true}, null, t(R.string.prof_user_done), false, new Job() {
                    public String run(Context app, String[] v) {
                        String name = v[0].trim().toLowerCase(java.util.Locale.ROOT);
                        if (!validUser(name)) return "BAD_USER";
                        if (v[1].length() == 0) return "NEED_PW";
                        Fb.Res s = Fb.reauthPassword(app, prefs, v[1]);
                        if (!s.ok) return s.error;
                        Fb.Res r = Fb.changeUsername(app, prefs, name, v[1], prefs.fbEmail());
                        if (!r.ok) return r.error;
                        if (Remember.has(app) && old.length() > 0 && Remember.ident(app).equals(old)) Remember.save(app, name, v[1]);
                        return null;
                    }
                });
    }

    void askUnlinkGoogle() {
        formDialog(t(R.string.prof_google_unlink), t(R.string.prof_google_unlink_msg), new String[]{t(R.string.prof_pw_current)},
                new boolean[]{true}, null, t(R.string.prof_google_done_unlink), true, new Job() {
                    public String run(Context app, String[] v) {
                        if (v[0].length() == 0) return "NEED_PW";
                        Fb.Res s = Fb.reauthPassword(app, prefs, v[0]);
                        if (!s.ok) return s.error;
                        Fb.Res r = Fb.unlinkGoogle(app, prefs);
                        return r.ok ? null : r.error;
                    }
                });
    }

    // ---------------- Google ----------------

    /** Adds a Google account to the account that is signed in now. */
    void linkGoogle() {
        askGoogle(new IdTokenCb() {
            public void got(final String idt) {
                toast(t(R.string.saving));
                final Context app = getApplicationContext();
                new Thread(new Runnable() {
                    public void run() {
                        final Fb.Res r = Fb.signInGoogle(app, prefs, idt, true, false);
                        if (r.ok) Fb.lookup(app, prefs);
                        ui.post(new Runnable() {
                            public void run() {
                                toast(r.ok ? t(R.string.prof_google_done_link) : acctError(r.error));
                                profInfo = null;
                                profTried = false;
                                if (screen == SCREEN_PROFILE) render();
                            }
                        });
                    }
                }).start();
            }
        });
    }

    /** Signs in (or creates the account) with Google, then carries on like a normal login. */
    void googleLogin(final boolean inApp, final Button go) {
        askGoogle(new IdTokenCb() {
            public void got(final String idt) {
                go.setEnabled(false);
                toast(t(R.string.saving));
                final Context app = getApplicationContext();
                new Thread(new Runnable() {
                    public void run() {
                        final Fb.Res r = Fb.signInGoogle(app, prefs, idt, false, false);
                        if (!r.ok) {
                            ui.post(new Runnable() {
                                public void run() {
                                    toast(acctError(r.error));
                                    go.setEnabled(true);
                                }
                            });
                            return;
                        }
                        Fb.lookup(app, prefs);
                        final Fb.Acct a = Fb.pull(app, prefs);
                        if (a.ok && a.username.length() > 0) prefs.fbSetUser(a.username);
                        ui.post(new Runnable() {
                            public void run() {
                                onAccountLoaded(a, inApp, go);
                            }
                        });
                    }
                }).start();
            }
        });
    }

    /** A fresh Google sign-in of the account that is signed in now (the server wants one before sensitive changes). */
    void reauthGoogleThen(final Runnable next) {
        askGoogle(new IdTokenCb() {
            public void got(final String idt) {
                final Context app = getApplicationContext();
                new Thread(new Runnable() {
                    public void run() {
                        final Fb.Res r = Fb.signInGoogle(app, prefs, idt, false, true);
                        ui.post(new Runnable() {
                            public void run() {
                                if (r.ok) next.run();
                                else toast(acctError(r.error));
                            }
                        });
                    }
                }).start();
            }
        });
    }

    /**
     * Gets a Google id_token. First choice: the native account picker (needs Play services + the web client id).
     * If that is not possible, or fails for any reason other than the user closing it, the code method is used.
     */
    void askGoogle(final IdTokenCb cb) {
        if (GoogleNative.available(this)) {
            final Context app = getApplicationContext();
            GoogleNative.signIn(this, new GoogleNative.Cb() {
                public void ok(String idToken) {
                    cb.got(idToken);
                }

                public void cancelled() {
                    // the user closed the sheet: nothing to do
                }

                public void failed(String why) {
                    AppLog.add(app, "Google native sign-in failed (" + why + "), using the code method");
                    askGoogleByCode(cb);
                }
            });
            return;
        }
        askGoogleByCode(cb);
    }

    /** Asks Google for a code, shows it, and waits (in the background) until the user has approved it in the browser. */
    void askGoogleByCode(final IdTokenCb cb) {
        if (!Fb.googleReady()) {
            toast(t(R.string.g_not_ready));
            return;
        }
        final Context app = getApplicationContext();
        toast(t(R.string.prof_loading));
        new Thread(new Runnable() {
            public void run() {
                final Fb.DeviceCode dc = Fb.googleStart(app);
                ui.post(new Runnable() {
                    public void run() {
                        if (!dc.ok) toast("NETWORK".equals(dc.error) ? t(R.string.acct_err_net) : acctError(dc.error));
                        else showGoogleDialog(dc, cb);
                    }
                });
            }
        }).start();
    }

    void showGoogleDialog(final Fb.DeviceCode dc, final IdTokenCb cb) {
        final java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Context app = getApplicationContext();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad / 2, pad, 0);
        Ui.add(box, body(t(R.string.g_steps)), 8);
        TextView code = Ui.tv(this, dc.user, 30, Ui.accent, true);
        code.setGravity(Gravity.CENTER);
        Ui.add(box, code, 14);
        Ui.add(box, body(t(R.string.g_waiting)), 14);
        final android.app.AlertDialog dlg = new Dlg(this)
                .setTitle(t(R.string.g_title))
                .setView(box)
                .setNegativeButton(t(R.string.pair_back), null)
                .setPositiveButton(t(R.string.g_open), null)
                .show();
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface d) {
                stop.set(true);
            }
        });
        // the button must not close the dialog: the user comes back from the browser and it is still waiting
        dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("code", dc.user));
                    toast(t(R.string.g_copied));
                } catch (Exception e) {
                    // the code is on the screen anyway
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(dc.url)));
                } catch (Exception e) {
                    // no browser
                }
            }
        });
        new Thread(new Runnable() {
            public void run() {
                long end = System.currentTimeMillis() + dc.expires * 1000L;
                int wait = dc.interval;
                while (!stop.get() && System.currentTimeMillis() < end) {
                    try {
                        Thread.sleep(wait * 1000L);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (stop.get()) return;
                    final Fb.Res r = Fb.googlePoll(app, dc.device);
                    if (r.ok && r.json != null) {
                        final String idt = r.json.optString("id_token", "");
                        ui.post(new Runnable() {
                            public void run() {
                                stop.set(true);
                                dlg.dismiss();
                                if (idt.length() > 0) cb.got(idt);
                                else toast(acctError("ERROR"));
                            }
                        });
                        return;
                    }
                    if ("authorization_pending".equals(r.error) || "NETWORK".equals(r.error)) continue;
                    if ("slow_down".equals(r.error)) {
                        wait += 5;
                        continue;
                    }
                    final String e0 = r.error;
                    ui.post(new Runnable() {
                        public void run() {
                            stop.set(true);
                            dlg.dismiss();
                            toast(acctError(e0));
                        }
                    });
                    return;
                }
                if (!stop.get()) {
                    ui.post(new Runnable() {
                        public void run() {
                            stop.set(true);
                            dlg.dismiss();
                            toast(acctError("expired_token"));
                        }
                    });
                }
            }
        }).start();
    }
}
