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

abstract class MainPart6 extends MainPart5 {

    boolean validEmail(String e) {
        int at = e.indexOf('@');
        return e.length() > 4 && at > 0 && e.indexOf('.', at) > at + 1 && e.indexOf(' ') < 0;
    }

    /** Puts a real email on an account made without one, so the password can be reset later. */
    void askLinkEmail() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText em = Ui.input(this, t(R.string.hint_email), false);
        em.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        final EditText pw = Ui.input(this, t(R.string.hint_password), true);
        Ui.add(box, em, 8);
        Ui.add(box, pw, 10);
        new Dlg(this)
                .setTitle(t(R.string.acct_btn_link_email))
                .setView(box)
                .setNegativeButton(t(R.string.pair_back), null)
                .setPositiveButton(t(R.string.acct_btn_save), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        final String mail = em.getText().toString().trim();
                        final String pass = pw.getText().toString();
                        if (!validEmail(mail) || Fb.isNoMail(mail)) {
                            toast(t(R.string.acct_err_email));
                            return;
                        }
                        final Context app = getApplicationContext();
                        toast(t(R.string.saving));
                        new Thread(new Runnable() {
                            public void run() {
                                String err = null;
                                Fb.Res s = Fb.signIn(app, prefs, prefs.fbEmail(), pass);   // proves the password, gives a fresh token
                                if (!s.ok) err = s.error;
                                else {
                                    String user = prefs.fbUser();
                                    Fb.Res l = Fb.linkEmail(app, prefs, mail);
                                    if (!l.ok) err = l.error;
                                    else if (user.length() > 0) Fb.refreshUsername(app, prefs, user, pass, mail);
                                }
                                final String e0 = err;
                                ui.post(new Runnable() {
                                    public void run() {
                                        toast(e0 == null ? t(R.string.acct_email_linked) : acctError(e0));
                                        render();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .show();
    }

    /** For an account made before usernames existed: pick one (the password is needed to protect the stored email). */
    void askSetUsername() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText un = Ui.input(this, t(R.string.hint_user_acct), false);
        un.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        final EditText pw = Ui.input(this, t(R.string.hint_password), true);
        Ui.add(box, un, 8);
        Ui.add(box, pw, 10);
        new Dlg(this)
                .setTitle(t(R.string.acct_btn_user))
                .setView(box)
                .setNegativeButton(t(R.string.pair_back), null)
                .setPositiveButton(t(R.string.acct_btn_save), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        final String name = un.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                        final String pass = pw.getText().toString();
                        if (!validUser(name)) {
                            toast(t(R.string.acct_err_user));
                            return;
                        }
                        final Context app = getApplicationContext();
                        toast(t(R.string.saving));
                        new Thread(new Runnable() {
                            public void run() {
                                String err = null;
                                Fb.Res s = Fb.signIn(app, prefs, prefs.fbEmail(), pass);   // proves the password is right
                                if (!s.ok) err = s.error;
                                else {
                                    int free = Fb.usernameFree(app, name);
                                    if (free == 0) err = "USERNAME_TAKEN";
                                    else if (free < 0) err = "NETWORK";
                                    else {
                                        Fb.Res c = Fb.claimUsername(app, prefs, name, pass, prefs.fbEmail());
                                        if (!c.ok) err = c.error;
                                    }
                                }
                                final String e0 = err;
                                ui.post(new Runnable() {
                                    public void run() {
                                        toast(e0 == null ? t(R.string.acct_user_set) : acctError(e0));
                                        render();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .show();
    }

    boolean validUser(String u) {
        return u.matches("[a-z0-9][a-z0-9_.]{2,19}");
    }

    String acctError(String e) {
        if ("BAD_NICK".equals(e)) return t(R.string.prof_err_nick);
        if ("BAD_PHONE".equals(e)) return t(R.string.prof_err_phone);
        if ("BAD_USER".equals(e)) return t(R.string.acct_err_user);
        if ("NEED_PW".equals(e)) return t(R.string.prof_err_need_pw);
        if ("WEAK_NEW".equals(e)) return t(R.string.acct_err_pass_new);
        if ("MISMATCH".equals(e)) return t(R.string.pair_mismatch);
        if ("OTHER_ACCOUNT".equals(e)) return t(R.string.prof_err_other_account);
        if ("NEED_CONFIRMATION".equals(e)) return t(R.string.g_err_confirm);
        if ("FEDERATED_USER_ID_ALREADY_LINKED".equals(e)) return t(R.string.g_err_linked_other);
        if ("NOT_READY".equals(e)) return t(R.string.g_not_ready);
        if ("access_denied".equals(e)) return t(R.string.g_err_denied);
        if ("expired_token".equals(e)) return t(R.string.g_err_expired);
        if ("CREDENTIAL_TOO_OLD_LOGIN_AGAIN".equals(e)) return t(R.string.del_fail_login);
        if ("invalid_client".equals(e) || "invalid_request".equals(e) || "invalid_grant".equals(e) || "INVALID_IDP_RESPONSE".equals(e)
                || "invalid_scope".equals(e) || "ERROR".equals(e)) return t(R.string.g_err_other, e);
        if ("EMAIL_EXISTS".equals(e)) return t(R.string.acct_err_exists);
        if ("USERNAME_TAKEN".equals(e)) return t(R.string.acct_err_user_taken);
        if ("BAD_LOGIN".equals(e)) return t(R.string.acct_err_wrong);
        if ("INVALID_LOGIN_CREDENTIALS".equals(e) || "EMAIL_NOT_FOUND".equals(e) || "INVALID_PASSWORD".equals(e))
            return t(R.string.acct_err_wrong);
        if ("WEAK_PASSWORD".equals(e)) return t(R.string.acct_err_pass);
        if ("INVALID_EMAIL".equals(e)) return t(R.string.acct_err_email);
        if ("TOO_MANY_ATTEMPTS_TRY_LATER".equals(e)) return t(R.string.acct_err_many);
        if ("NETWORK".equals(e)) return t(R.string.acct_err_net);
        return t(R.string.acct_err_other, e);
    }

    /** Log in / create account. inApp = this phone is already linked (opened from Settings). */
    void accountCard(final boolean inApp) {
        final boolean create = acctCreate;
        LinearLayout card = Ui.card(this);
        card.addView(Ui.tv(this, t(create ? R.string.acct_create_title : R.string.acct_login_title), 18, Ui.text, true));
        Ui.add(card, Ui.segmented(this, new String[]{t(R.string.acct_tab_login), t(R.string.acct_tab_create)},
                create ? 1 : 0, new Ui.Pick() {
                    public void on(int i) {
                        boolean want = i == 1;
                        if (want != acctCreate) {
                            acctCreate = want;
                            render();
                        }
                    }
                }), 12);
        Ui.add(card, body(t(create ? R.string.acct_intro_create : R.string.acct_intro_login)), 10);
        if (create) Ui.add(card, body(t(R.string.acct_no_email_note)), 6);

        final EditText email = Ui.input(this, t(create ? R.string.hint_email_opt : R.string.hint_login), false);
        email.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        Ui.add(card, email, 14);
        final EditText uname = Ui.input(this, t(R.string.hint_user_acct), false);
        uname.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (create) Ui.add(card, uname, 10);
        final EditText pass = Ui.input(this, t(R.string.hint_password), true);
        final EditText confirm = Ui.input(this, t(R.string.pair_confirm), true);
        Ui.add(card, create ? passRow(pass, confirm) : passRow(pass), 10);
        if (create) Ui.add(card, confirm, 10);

        final android.widget.CheckBox remember = new android.widget.CheckBox(this);
        remember.setText(t(R.string.remember_login));
        remember.setTextColor(Ui.text2);
        remember.setTextSize(14);
        if (Build.VERSION.SDK_INT >= 21) remember.setButtonTintList(ColorStateList.valueOf(Ui.accent));
        Ui.add(card, remember, 6);
        if (Remember.has(this)) {
            remember.setChecked(true);
            if (!create) {
                email.setText(Remember.ident(this));
                pass.setText(Remember.password(this));
            }
        }

        keepTyped(loginEmail, email);
        keepTyped(loginUser, uname);
        keepTyped(loginPass, pass);
        keepTyped(loginConfirm, confirm);
        loginEmail = email;
        loginUser = uname;
        loginPass = pass;
        loginConfirm = confirm;

        final Button go = Ui.button(this, t(create ? R.string.acct_btn_create : R.string.acct_btn_login), 0);
        Ui.add(card, go, 18);
        Button gbtn = Ui.button(this, t(R.string.g_btn), 1);
        gbtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                googleLogin(inApp, go);
            }
        });
        Ui.add(card, gbtn, 10);
        if (!create) {
            Button forgot = Ui.button(this, t(R.string.acct_forgot), 1);
            forgot.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    sendReset(email.getText().toString().trim());
                }
            });
            Ui.add(card, forgot, 8);
        }
        Button back = Ui.button(this, t(R.string.pair_back), 1);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (inApp) screen = SCREEN_SETTINGS;
                else pairStep = 0;
                render();
            }
        });
        Ui.add(card, back, 8);
        Ui.add(root, card, 18);

        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String em = email.getText().toString().trim();
                String pw = pass.getText().toString();
                String un = uname.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                if (create) {
                    if (!validUser(un)) {
                        toast(t(R.string.acct_err_user));
                        return;
                    }
                    if (em.length() == 0) em = un + Fb.NO_MAIL;   // no email: a stand-in address, nothing is ever sent to it
                    else if (!validEmail(em)) {
                        toast(t(R.string.acct_err_email));
                        return;
                    }
                } else if (em.indexOf('@') >= 0) {
                    if (!validEmail(em)) {
                        toast(t(R.string.acct_err_email));
                        return;
                    }
                } else {
                    em = em.toLowerCase(java.util.Locale.ROOT);
                    if (!validUser(em)) {
                        toast(t(R.string.acct_err_ident));
                        return;
                    }
                }
                if (pw.length() < 6) {
                    toast(t(R.string.acct_err_pass));
                    return;
                }
                if (create && pw.length() < 8) {
                    toast(t(R.string.acct_err_pass_new));
                    return;
                }
                if (create && !pw.equals(confirm.getText().toString())) {
                    toast(t(R.string.pair_mismatch));
                    return;
                }
                submitAccount(em, un, pw, create, inApp, go, remember.isChecked());
            }
        });
    }

    void submitAccount(final String ident, final String user, final String pw, final boolean create, final boolean inApp, final Button go, final boolean remember) {
        go.setEnabled(false);
        toast(t(R.string.saving));
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                String found = ident;
                String err = null;
                if (create) {
                    int free = Fb.usernameFree(app, user);
                    if (free == 0) err = "USERNAME_TAKEN";
                    else if (free < 0) err = "NETWORK";
                } else if (ident.indexOf('@') < 0) {
                    Fb.Resolved rs = Fb.resolveUsername(app, ident, pw);
                    if (rs.email.length() == 0) err = rs.error.length() > 0 ? rs.error : "BAD_LOGIN";
                    else found = rs.email;
                }
                if (err != null) {
                    final String e0 = err;
                    ui.post(new Runnable() {
                        public void run() {
                            toast(acctError(e0));
                            go.setEnabled(true);
                        }
                    });
                    return;
                }
                final String em = found;
                final Fb.Res r = create ? Fb.signUp(app, prefs, em, pw) : Fb.signIn(app, prefs, em, pw);
                if (!r.ok) {
                    ui.post(new Runnable() {
                        public void run() {
                            toast(acctError(r.error));
                            go.setEnabled(true);
                        }
                    });
                    return;
                }
                if (remember) Remember.save(app, create && Fb.isNoMail(ident) ? user : ident, pw);
                else Remember.clear(app);
                if (create) {
                    final Fb.Res cr = Fb.claimUsername(app, prefs, user, pw, em);
                    if (inApp) Fb.push(app, prefs);   // a phone that is already linked gives the new account its data
                    ui.post(new Runnable() {
                        public void run() {
                            toast(cr.ok ? t(R.string.acct_created) : t(R.string.acct_user_failed));
                            if (inApp) screen = SCREEN_SETTINGS;
                            else pairStep = 2;   // next: scan the home box's QR code
                            render();
                        }
                    });
                    return;
                }
                final Fb.Acct a = Fb.pull(app, prefs);
                if (a.ok && a.username.length() > 0) {
                    prefs.fbSetUser(a.username);
                    Fb.refreshUsername(app, prefs, a.username, pw, em);
                }
                ui.post(new Runnable() {
                    public void run() {
                        onAccountLoaded(a, inApp, go);
                    }
                });
            }
        }).start();
    }

    /** Signed in: use what the account holds (the box link and the computers), or link a box if it holds none. */
    void onAccountLoaded(Fb.Acct a, boolean inApp, Button go) {
        if (!a.ok) {
            prefs.fbSignOut();
            toast(acctError(a.error));
            go.setEnabled(true);
            return;
        }
        boolean hasBox = a.exists && a.code.length() == 12;
        if (!hasBox) {
            if (inApp) {
                Fb.pushAsync(getApplicationContext(), prefs);
                toast(t(R.string.acct_synced));
                screen = SCREEN_SETTINGS;
            } else {
                toast(t(R.string.acct_nobox));
                pairStep = 2;
            }
            render();
            return;
        }
        prefs.fbSetSynced(a.ts);
        if (inApp && a.code.equals(prefs.boxCode())) {
            applyAccountPcs(a.pcs);
            toast(t(R.string.acct_loaded));
            screen = SCREEN_SETTINGS;
            render();
            return;
        }
        pendingPcs = a.pcs;
        codeFromAccount = true;
        startLogin(Pairing.USER, a.code, false, "", go);
    }

    void applyAccountPcs(String enc) {
        List<Pc> theirs = Pc.decode(enc);
        List<Pc> both = Pc.merge(Pc.decode(prefs.fbBase()), prefs.pcs(), theirs);
        prefs.fbSetBase(Pc.encode(theirs));
        prefs.storePcs(both);
        // something of ours the account does not have yet
        if (!Pc.encode(both).equals(Pc.encode(theirs))) Fb.pushAsync(getApplicationContext(), prefs);
    }

    /** At start: if the account changed on another phone (new box, new computers), take it over. */
    void syncFromAccount() {
        if (prefs.guest() || !prefs.fbSignedIn() || !prefs.loggedIn() || !Prefs.MODE_CONTROLLER.equals(prefs.mode())) return;
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final String forTopic = prefs.topic();
                final Fb.Acct a = Fb.pull(app, prefs);
                if (!a.ok || !Boxes.activeIsMain(prefs)) return;
                if (!a.exists || a.code.length() != 12) {
                    if (prefs.boxCode().length() == 12) Fb.push(app, prefs);   // the account is still empty: fill it
                    return;
                }
                if (a.ts <= prefs.fbSynced()) return;
                String tp = null;
                String kk = "";
                final boolean newBox = !a.code.equals(prefs.boxCode());
                if (newBox) {
                    try {
                        tp = Crypto.topicFor(Pairing.USER, a.code);
                        kk = Crypto.keyFor(Pairing.USER, a.code);
                    } catch (Exception e) {
                        return;
                    }
                }
                final String topic = tp;
                final String key = kk;
                ui.post(new Runnable() {
                    public void run() {
                        if (!forTopic.equals(prefs.topic())) return;
                        if (newBox) {
                            prefs.saveLogin(Pairing.USER, topic, Prefs.MODE_CONTROLLER, prefs.mac());
                            prefs.setKey(key);
                            prefs.setBoxCode(a.code);
                        }
                        applyAccountPcs(a.pcs);
                        prefs.fbSetSynced(a.ts);
                        if (screen == SCREEN_HOME) render();
                    }
                });
            }
        }).start();
    }

    void loginSync(final String m) {
        final Context app = getApplicationContext();
        final String forTopic = prefs.topic();
        new Thread(new Runnable() {
            public void run() {
                String remote = Waker.fetchPcs(app, prefs);   // null if the box did not answer
                final List<Pc> list = remote == null ? new ArrayList<Pc>() : Pc.decode(remote);
                int at = -1;
                for (int i = 0; i < list.size(); i++) if (list.get(i).mac.equals(m)) at = i;
                boolean added = false;
                if (at < 0 && list.size() < Pc.MAX) {
                    list.add(new Pc("PC", m, ""));
                    at = list.size() - 1;
                    added = true;
                }
                final int sel = Math.max(0, at);
                final boolean push = added && remote != null;
                final boolean unknown = remote == null;
                ui.post(new Runnable() {
                    public void run() {
                        if (!forTopic.equals(prefs.topic())) return;
                        if (unknown) Fb.quiet = true;   // an unreadable list must not replace the saved one
                        try {
                            prefs.savePcs(list);
                        } finally {
                            Fb.quiet = false;
                        }
                        prefs.setPcSel(sel);
                        if (push) pushPcs();
                        if (screen == SCREEN_HOME) render();
                    }
                });
            }
        }).start();
    }

    /** Saves the current list on the home box so the other phones of the account can load it. */
    void pushPcs() {
        if (prefs.guest()) return;   // no home box to tell
        final Context app = getApplicationContext();
        final String payload = Pc.encode(prefs.pcs());
        toast(t(R.string.mac_linking));
        new Thread(new Runnable() {
            public void run() {
                final Waker.Outcome o = Waker.linkPcs(app, prefs, payload);
                ui.post(new Runnable() {
                    public void run() {
                        toast(o.ok ? t(R.string.mac_linked)
                                : (o.reason == Waker.R_AUTH ? t(R.string.mac_auth_fail) : t(R.string.mac_local_only)));
                    }
                });
            }
        }).start();
    }

    /** A newer version appeared or was put off: redraw the screens that mention it. */
    void updateChanged() {
        if (!sending && pcEdit == -1 && (screen == SCREEN_HOME || screen == SCREEN_SETTINGS)) render();
    }

    void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            } catch (Exception e) {
                // ignore
            }
        }
    }

    void askBattery() {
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

    /** Carries text the user typed from the previous drawing of a field to the new one. */
    private void keepTyped(EditText from, EditText to) {
        if (from != null && from.length() > 0) to.setText(from.getText().toString());
    }
}
