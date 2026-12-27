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

abstract class MainPart2 extends MainPart1 {

    void drawInvite() {
        Invite.Session sn = inviteSession;
        if (sn == null || inviteQr == null) return;
        Bitmap bmp = Qr.bitmap(Qr.payload(sn.code), Ui.dp(this, 240));
        if (bmp != null) inviteQr.setImageBitmap(bmp);
        inviteCodeView.setText(Pairing.format(sn.code));
    }

    /** Makes a new invite now and every 2 minutes, answers a phone that joins with it, then makes another one. */
    void startInvites() {
        if (inviteRunning) return;
        inviteRunning = true;
        final int gen = ++inviteGen;
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                Invite.Session sn = null;
                while (gen == inviteGen) {
                    try {
                        if (sn == null || System.currentTimeMillis() > sn.expires) {
                            sn = Invite.create();
                            inviteSession = sn;
                            ui.post(new Runnable() {
                                public void run() {
                                    if (gen == inviteGen) drawInvite();
                                }
                            });
                        }
                        if (Invite.serve(app, prefs, sn)) {
                            sn = null;   // used once: retire it and show a new one
                            ui.post(new Runnable() {
                                public void run() {
                                    if (gen == inviteGen) toast(t(R.string.invite_joined));
                                }
                            });
                            continue;
                        }
                    } catch (Exception e) {
                        sn = null;
                    }
                    // serve() waits on an open connection until the invite expires. If it came back early (no network,
                    // box not ready) pause so we never hammer the server.
                    if (sn != null && System.currentTimeMillis() < sn.expires) {
                        try {
                            Thread.sleep(4000);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
            }
        }).start();
    }

    void stopInvites() {
        inviteRunning = false;
        inviteGen++;
        ui.removeCallbacks(inviteTick);
        final Invite.Session old = inviteSession;
        inviteSession = null;
        if (old != null) {
            new Thread(new Runnable() {
                public void run() {
                    old.cancel();   // closes the open request; network work, so not on the main thread
                }
            }).start();
        }
    }

    /** From Settings on the home box: a fresh code to add another phone. */
    void showInviteScreen() {
        header(t(R.string.invite_title), null, true, false);
        LinearLayout card = Ui.card(this);
        Ui.add(card, body(t(R.string.invite_desc)), 6);
        addInviteViews(card);
        Ui.add(root, card, 16);
    }

    /**
     * The home box starts listening as soon as its pairing code is shown, so a phone can scan the code and link
     * straight away. The button on the code screen then only moves on to the box's main screen.
     */
    void startBoxListening() {
        if (boxPairing || boxEarlyStarting || prefs.loggedIn()) return;
        boxEarlyStarting = true;
        final String code = pairCode;
        new Thread(new Runnable() {
            public void run() {
                String tp = null;
                String kk = "";
                try {
                    tp = Crypto.topicFor(Pairing.USER, code);
                    kk = Crypto.keyFor(Pairing.USER, code);
                } catch (Exception e) {
                    // the "Continue" button will try again the normal way
                }
                final String topic = tp;
                final String key = kk;
                ui.post(new Runnable() {
                    public void run() {
                        boxEarlyStarting = false;
                        if (topic == null || pairStep != 1 || prefs.loggedIn() || !code.equals(pairCode)) return;
                        prefs.saveLogin(Pairing.USER, topic, Prefs.MODE_HOST, "");
                        prefs.setKey(key);
                        prefs.setPairCode(code);
                        boxPairing = true;
                        AppLog.add(((MainActivity) MainPart2.this), "home box is listening, pairing code on screen");
                        HostService.start(((MainActivity) MainPart2.this));
                    }
                });
            }
        }).start();
    }

    /** Back from the code screen after the box already started listening: undo it. */
    void cancelBoxPairing() {
        boxPairing = false;
        stopService(new Intent(this, HostService.class));
        prefs.logout();
        pairCode = "";
        pairStep = 0;
        render();
    }

    void pairBoxCard() {
        if (pairCode.length() == 0) pairCode = Pairing.newCode();   // the box's permanent secret: never shown
        startBoxListening();
        LinearLayout card = Ui.card(this);
        card.addView(Ui.tv(this, t(R.string.pair_box_title), 18, Ui.text, true));
        Ui.add(card, body(t(R.string.pair_box_desc)), 10);
        addInviteViews(card);

        final Button go = Ui.button(this, t(R.string.pair_box_go), 0);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (boxPairing) {
                    boxPairing = false;
                    finishLogin(true, "");
                } else {
                    startLogin(Pairing.USER, pairCode, true, "", go);
                }
            }
        });
        Ui.add(card, go, 16);
        Button back = Ui.button(this, t(R.string.pair_back), 1);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (boxPairing) {
                    cancelBoxPairing();
                } else {
                    pairStep = 0;
                    render();
                }
            }
        });
        Ui.add(card, back, 8);
        Ui.add(root, card, 18);
    }

    /** Copy button for a pairing code. */
    Button copyButton(final String shown) {
        Button copy = Ui.button(this, t(R.string.pair_copy), 1);
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("WakeBox", shown));
                    toast(t(R.string.pair_copied));
                } catch (Exception e) {
                    // ignore
                }
            }
        });
        return copy;
    }

    /** Copy + share buttons for a pairing code (used on the home box's own screen). */
    LinearLayout codeButtons(final String shown) {
        Button copy = copyButton(shown);
        Button share = Ui.button(this, t(R.string.pair_share), 1);
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, t(R.string.pair_share_text, shown));
                startActivity(Intent.createChooser(i, t(R.string.pair_share)));
            }
        });
        return row2(copy, share);
    }

    /** Step 2 (phone): type or paste the code shown on the home box. */
    void pairPhoneCard() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.tv(this, t(R.string.pair_phone_title), 18, Ui.text, true));
        Ui.add(card, body(t(R.string.pair_phone_desc)), 10);

        Button scan = Ui.button(this, t(R.string.pair_scan), 0);
        scan.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivityForResult(new Intent(((MainActivity) MainPart2.this), ScanActivity.class), REQ_SCAN);
            }
        });
        Ui.add(card, scan, 14);

        final EditText code = Ui.input(this, t(R.string.pair_hint_code), false);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        code.setTypeface(Typeface.MONOSPACE);
        Ui.add(card, code, 14);
        if (scannedCode != null) {
            code.setText(Pairing.format(scannedCode));
            scannedCode = null;
        }

        final Button go = Ui.button(this, t(R.string.pair_phone_go), 0);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final String c = Pairing.extract(code.getText().toString());
                if (c == null) {
                    toast(t(R.string.err_pair_code));
                    return;
                }
                go.setEnabled(false);
                toast(t(R.string.pair_checking));
                final Context app = getApplicationContext();
                new Thread(new Runnable() {
                    public void run() {
                        final String[] why = new String[1];
                        final String perm = Invite.join(app, prefs, c, why);
                        ui.post(new Runnable() {
                            public void run() {
                                if (perm != null) {
                                    startLogin(Pairing.USER, perm, false, "", go);   // the box handed over its permanent code
                                } else if (Invite.WHY_NONET.equals(why[0])) {
                                    go.setEnabled(true);
                                    toast(t(R.string.pair_nonet));
                                } else {
                                    // an older box shows its permanent code: link the old way
                                    startLogin(Pairing.USER, c, false, "", go);
                                }
                            }
                        });
                    }
                }).start();
            }
        });
        Ui.add(card, go, 16);
        Button back = Ui.button(this, t(R.string.pair_back), 1);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pairStep = 0;
                render();
            }
        });
        Ui.add(card, back, 8);
        Ui.add(root, card, 18);
    }

    /** After a phone is linked: check right away that the home box answers, and say so clearly. */
    void verifyPairing() {
        final Context app = getApplicationContext();
        toast(t(R.string.pair_checking));
        new Thread(new Runnable() {
            public void run() {
                final int r = Waker.ping(app, prefs);
                ui.post(new Runnable() {
                    public void run() {
                        if (r == Waker.PING_ONLINE) toast(t(R.string.pair_ok));
                        else if (r == Waker.PING_DENIED) toast(t(R.string.pair_denied));
                        else if (r == Waker.PING_NO_NET) toast(t(Waker.serverRefused ? R.string.title_server : R.string.pair_nonet) + "\n" + Waker.lastFail);
                        else toast(t(R.string.pair_nobox));
                    }
                });
            }
        }).start();
    }

    // ---------------- home ----------------

    int heroColor() {
        if (sending) return Ui.warn;
        if (lastResult.length() == 0) return Ui.accent;
        if (linkBox == 2 && linkPc == 2) return Ui.ok;
        if (linkBox == 3 || linkPc == 3) return Ui.danger;
        return Ui.accent;
    }

    /** True in Advanced mode: every technical detail is shown. Simple mode hides them. */
    boolean adv() {
        return prefs.advanced();
    }

    void refreshHero() {
        if (power != null) {
            boolean off = canShutDown() != null;
            power.setStyle(off ? Ui.danger : heroColor(), off ? 0xFFFFFFFF : Ui.accentText);
            power.setContentDescription(t(off ? R.string.btn_shutdown : R.string.hero_hint));
            power.setBusy(sending);
        }
        if (chain != null) {
            chain.setStates(linkBox, linkPc);
            chain.setVisibility(!adv() || (!sending && linkBox == 2 && linkPc == 2) ? View.GONE : View.VISIBLE);
        }
        if (hintView != null) {
            String h;
            if (sending) h = stepState[3] == 1 ? t(R.string.hero_waiting_pc) : t(R.string.hero_sending);
            else if (boxState == Waker.PING_OFFLINE) h = t(R.string.hero_hint_offline);
            else if (boxState == Waker.PING_NO_NET) h = t(Waker.serverRefused ? R.string.title_server : R.string.hero_hint_nonet);
            else if (pcUp.get(prefs.mac()) != null && pcUp.get(prefs.mac()) == 1) h = t(canShutDown() != null ? R.string.hero_off_hint : R.string.hero_pc_on);
            else if (adv() && prefs.pcCount() > 1) h = t(R.string.hero_hint_pc, prefs.pcName());
            else h = t(R.string.hero_hint);
            hintView.setText(h);
        }
        if (titleView != null) {
            titleView.setText(lastTitle);
            titleView.setTextColor(heroColor());
            titleView.setVisibility(lastTitle.length() == 0 ? View.GONE : View.VISIBLE);
        }
        boolean allOk = linkBox == 2 && linkPc == 2;
        if (resultView != null) {
            resultView.setText(lastResult);
            resultView.setVisibility(lastResult.length() == 0 || allOk ? View.GONE : View.VISIBLE);
        }
        if (stepsBox != null) {
            boolean any = false;
            for (int i = 0; i < 4; i++) {
                if (stepState[i] != 0) any = true;
                int st = stepState[i];
                int icon = st == 2 ? Icons.CHECK : (st == 3 ? Icons.CROSS : (st == 1 ? Icons.BUSY : Icons.EMPTY));
                int col = st == 2 ? Ui.ok : (st == 3 ? Ui.danger : (st == 1 ? Ui.warn : Ui.text2));
                Icons.set(stepIcon[i], icon, col);
                stepNoteView[i].setText(stepNote[i]);
                stepNoteView[i].setVisibility(stepNote[i].length() == 0 ? View.GONE : View.VISIBLE);
            }
            stepsBox.setVisibility(adv() && any && (sending || !allOk) ? View.VISIBLE : View.GONE);
        }
        if (detailBox != null) {
            boolean show = sending || lastResult.length() > 0 || lastTitle.length() > 0;
            for (int i = 0; i < 4; i++) if (stepState[i] != 0) show = true;
            // simple mode: the card appears only for a result, or while waiting for the PC (it holds "Stop waiting")
            if (!adv()) show = (sending && stepState[3] == 1) || lastResult.length() > 0 || lastTitle.length() > 0;
            detailBox.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (stopLink != null) stopLink.setVisibility(sending && stepState[3] == 1 ? View.VISIBLE : View.GONE);
        if (retryLink != null) retryLink.setVisibility(!sending && (linkPc == 3 || linkBox == 3) ? View.VISIBLE : View.GONE);
        if (guideLink != null) guideLink.setVisibility(!sending && linkPc == 3 ? View.VISIBLE : View.GONE);
    }

    LinearLayout stepRow(int i, int labelRes) {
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
    void applyOutcome(Waker.Outcome o) {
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

    void showHome() {
        final boolean host = Prefs.MODE_HOST.equals(prefs.mode());
        header(t(R.string.app_name),
                adv() ? (prefs.guest() ? t(R.string.guest_label) : t(R.string.account_line, prefs.user())) + "  ·  " + (host ? t(R.string.mode_box) : t(R.string.mode_phone))
                        : (host || prefs.guest() ? null : ""),   // simple mode: no technical line (the box status still uses this slot)
                false, true);
        View update = Updater.banner(this);
        if (update != null && pcEdit == -1) Ui.add(root, update, 16);
        if (host) showHostHome(); else showControllerHome();
    }

    /** Forget everything on screen that belonged to the previous box. */
    void resetBoxView() {
        boxState = BOX_UNKNOWN;
        boxCheckedAt = 0;
        pcUp.clear();
        pcUpAt = 0;
        pcEdit = -1;
        resetResult();
    }   // simple home: the card holding Edit / Add / Setup guide

    void showControllerHome() {
        simpleGroup = null;
        final boolean guest = prefs.guest();
        if (adv() && !guest && prefs.key().length() == 0) {
            LinearLayout w = Ui.card(this);
            w.addView(Ui.tv(this, t(R.string.sec_off_phone), 13, Ui.warn, false));
            Ui.add(root, w, 16);
        }
        // home box status: online / offline (guest mode has no home box: a short note instead)
        if (guest) {
            LinearLayout gc = Ui.card(this);
            gc.addView(Ui.tv(this, t(R.string.guest_box_title), 16, Ui.text, true));
            Ui.add(gc, body(t(R.string.guest_box_desc)), 6);
            Ui.add(root, gc, 16);
        }
        twinLink = null;
        if (!guest) {
            Boxes.ensure(prefs);
            List<Boxes.Box> boxes = Boxes.list(prefs);
            String id = Boxes.currentId(prefs);
            String where = BoxPicker.label(this, boxes, id);
            for (Boxes.Box b : boxes) if (b.id.equals(id) && b.home.length() > 0) where = b.home + " · " + where;
            LinearLayout bg = Ui.group(this);
            Ui.addRow(bg, Ui.row(this, where, t(R.string.box_switch_hint), new View.OnClickListener() {
                public void onClick(View v) {
                    if (sending || fetching) return;
                    screen = SCREEN_BOXES;
                    render();
                }
            }));
            Ui.add(root, bg, 16);
            final Boxes.Box twin = Boxes.twin(prefs);
            if (twin != null) {
                twinLink = Ui.link(this, getString(R.string.box_try_twin, BoxPicker.label(this, boxes, twin.id)),
                        new View.OnClickListener() {
                            public void onClick(View v) {
                                if (sending || fetching) return;
                                boxHost.pick(twin.id, prefs.mac());
                            }
                        });
                twinLink.setVisibility(View.GONE);
                Ui.add(root, twinLink, 4);
            }
        }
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
                refreshPcStatus(true);
            }
        });
        if (adv()) srow.addView(chk);
        sc.addView(srow);
        boxSub = Ui.tv(this, "", 12, Ui.text2, false);
        boxSub.setLineSpacing(0, 1.15f);
        Ui.add(sc, boxSub, 6);
        if (!guest) {
            boxCard = sc;
            Ui.add(root, sc, 16);
        }

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(0, Ui.dp(this, 10), 0, 0);
        detailBox = Ui.card(this);
        detailBox.setGravity(Gravity.CENTER_HORIZONTAL);

        power = new PowerButton(this);
        power.setSizeDp(adv() ? 190 : 240);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.CENTER_HORIZONTAL;
        hero.addView(power, plp);
        power.setContentDescription(t(R.string.hero_hint));
        power.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                // one button: shuts down a computer that is on, wakes it otherwise
                final Pc offPc = canShutDown();
                if (offPc == null) {
                    sendWake();
                    return;
                }
                new Dlg(MainPart2.this)
                        .setMessage(getString(R.string.shutdown_ask, offPc.name))
                        .setNegativeButton(t(android.R.string.cancel), null)
                        .setPositiveButton(t(R.string.btn_shutdown), new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) {
                                PowerOff.send(getApplicationContext(), offPc.ip, offPc.mac, prefs.key());
                            }
                        }).show();
            }
        });

        if (!adv() && !prefs.pcs().isEmpty()) {
            TextView heroName = Ui.tv(this, prefs.pcName(), 24, Ui.text, true);
            heroName.setGravity(Gravity.CENTER);
            Ui.add(hero, heroName, 16);
            TextView heroState = Ui.tv(this, "", 14, Ui.text2, true);
            heroState.setGravity(Gravity.CENTER);
            pcDots.put(prefs.mac(), heroState);
            applyPcStatus(heroState, pcUp.get(prefs.mac()));
            Ui.add(hero, heroState, 2);
        }
        hintView = Ui.tv(this, t(R.string.hero_hint), 15, Ui.text2, false);
        hintView.setGravity(Gravity.CENTER);
        Ui.add(hero, hintView, 4);

        chain = new ChainView(this);
        chain.setLabels(t(R.string.chain_phone), t(R.string.chain_box), t(R.string.chain_pc),
                t(R.string.chain_net), t(R.string.chain_lan));
        if (!guest) Ui.add(detailBox, chain, 0);

        titleView = Ui.tv(this, "", 16, Ui.accent, true);
        titleView.setGravity(Gravity.CENTER);
        Ui.add(detailBox, titleView, 6);

        stepsBox = new LinearLayout(this);
        stepsBox.setOrientation(LinearLayout.VERTICAL);
        Ui.add(stepsBox, stepRow(0, R.string.step_net), 0);
        Ui.add(stepsBox, stepRow(1, R.string.step_box), 6);
        Ui.add(stepsBox, stepRow(2, R.string.step_send), 6);
        Ui.add(stepsBox, stepRow(3, R.string.step_pc), 6);
        Ui.add(detailBox, stepsBox, 10);

        resultView = Ui.tv(this, "", 13, Ui.text2, false);
        resultView.setLineSpacing(0, 1.15f);
        Ui.add(detailBox, resultView, 10);
        guideLink = Ui.link(this, t(R.string.btn_guide_fail), new View.OnClickListener() {
            public void onClick(View v) {
                openGuide();
            }
        });
        guideLink.setGravity(Gravity.CENTER);
        Ui.add(detailBox, guideLink, 6);
        retryLink = Ui.link(this, t(R.string.btn_retry), new View.OnClickListener() {
            public void onClick(View v) {
                sendWake();
            }
        });
        retryLink.setGravity(Gravity.CENTER);
        Ui.add(detailBox, retryLink, 6);
        stopLink = Ui.link(this, t(R.string.btn_stop_wait), new View.OnClickListener() {
            public void onClick(View v) {
                wakeGen++;
                Waker.cancel();
                sending = false;
                linkPc = 0;
                lastTitle = "";
                lastResult = "";
                for (int i = 0; i < 4; i++) { stepState[i] = 0; stepNote[i] = ""; }
                refreshHero();
            }
        });
        stopLink.setGravity(Gravity.CENTER);
        Ui.add(detailBox, stopLink, 6);
        Ui.add(root, hero, 12);
        Ui.add(root, detailBox, 12);
        refreshHero();

        // computers
        final List<Pc> pcList = prefs.pcs();
        if (!adv() && pcEdit == -1 && !pcList.isEmpty()) {
            formKey = null;
            buildSimplePcs(pcList);
        } else {
        final LinearLayout pcHead = new LinearLayout(this);
        pcHead.setOrientation(LinearLayout.HORIZONTAL);
        pcHead.setGravity(Gravity.CENTER_VERTICAL);
        pcHead.addView(sectionTitle(t(R.string.pcs_title)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Ui.add(root, pcHead, 22);
        LinearLayout mc = Ui.card(this);
        int selIdx = prefs.pcSel();
        for (int i = 0; pcEdit == -1 && i < pcList.size(); i++) {
            final int idx = i;
            Pc pcx = pcList.get(i);
            boolean on = i == selIdx;
            LinearLayout prow = new LinearLayout(this);
            prow.setOrientation(LinearLayout.HORIZONTAL);
            prow.setGravity(Gravity.CENTER_VERTICAL);
            prow.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            TextView radio = Ui.tv(this, "", 18, Ui.text2, false);
            Icons.set(radio, on ? Icons.SELECTED : Icons.EMPTY, on ? Ui.accent : Ui.text2);
            prow.addView(radio,
                    new LinearLayout.LayoutParams(Ui.dp(this, 30), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout pcol = new LinearLayout(this);
            pcol.setOrientation(LinearLayout.VERTICAL);
            pcol.addView(Ui.tv(this, pcx.name, 16, on ? Ui.accent : Ui.text, true));
            prow.addView(pcol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView pst = Ui.tv(this, "", 12, Ui.text2, true);
            pcDots.put(pcx.mac, pst);
            applyPcStatus(pst, pcUp.get(pcx.mac));
            prow.addView(pst);
            prow.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (sending) return;
                    prefs.setPcSel(idx);
                    pcEdit = -1;
                    resetResult();
                    render();
                }
            });
            Ui.add(mc, prow, 0);
        }
        if (pcList.isEmpty()) {
            Ui.add(mc, body(fetching ? t(R.string.mac_fetching) : t(adv() ? R.string.mac_none : R.string.s_no_pc)), 8);
        }
        if (pcEdit != -1 || pcList.isEmpty()) {
            final boolean isNew = pcEdit < 0 || pcEdit >= pcList.size();
            final int editAt = pcEdit;
            Pc cur = isNew ? null : pcList.get(editAt);
            final EditText nameIn = Ui.input(this, t(R.string.hint_pc_name), false);
            nameIn.setText(cur == null ? "" : cur.name);
            final EditText mac = Ui.input(this, "AA:BB:CC:DD:EE:FF", false);
            mac.setText(cur == null ? "" : cur.mac);
            final EditText pcIp = Ui.input(this, t(R.string.hint_pc_ip_main), false);
            pcIp.setText(cur == null ? "" : cur.ip);
            if (Build.VERSION.SDK_INT >= 17) {
                mac.setTextDirection(View.TEXT_DIRECTION_LTR);
                pcIp.setTextDirection(View.TEXT_DIRECTION_LTR);
            }
            // the screen redraws when statuses arrive: carry the unsaved text over
            String key = prefs.topic() + "|" + pcEdit;
            if (key.equals(formKey)) {
                nameIn.setText(formName.getText().toString());
                mac.setText(formMac.getText().toString());
                pcIp.setText(formIp.getText().toString());
            }
            formKey = key;
            formName = nameIn;
            formMac = mac;
            formIp = pcIp;
            Button scan = Ui.button(this, t(adv() ? R.string.btn_scan : R.string.s_find_pc), 1);
            scan.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    scanNetwork(nameIn, mac, pcIp, (Button) v);
                }
            });
            Ui.add(mc, Ui.tv(this, t(isNew ? R.string.btn_pc_add : R.string.ui_edit_pc), 20, Ui.text, true), 0);
            Ui.add(mc, scan, 12);
            Ui.add(mc, body(t(R.string.ui_name)), 12);
            Ui.add(mc, nameIn, 4);
            final TextView macLabel = body("MAC");
            macLabel.setTag("maclabel");
            Ui.add(mc, macLabel, 10);
            Ui.add(mc, mac, 4);
            if (adv()) {
                Ui.add(mc, body("IP"), 10);
                Ui.add(mc, pcIp, 4);
            } else {
                // simple mode: the app finds the address by itself; typing it is one tap away
                mac.setVisibility(View.GONE);
                macLabel.setVisibility(View.GONE);
                final TextView manual = Ui.link(this, t(R.string.s_manual_mac), null);
                manual.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        mac.setVisibility(View.VISIBLE);
                        macLabel.setVisibility(View.VISIBLE);
                        v.setVisibility(View.GONE);
                    }
                });
                Ui.add(mc, manual, 4);
            }
            Button save = Ui.button(this, t(R.string.btn_save), 0);
            save.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    String m = Wol.normalize(mac.getText().toString());
                    String ipIn = pcIp.getText().toString().trim();
                    String nm = Pc.cleanName(nameIn.getText().toString());
                    if (m == null) {
                        toast(t(adv() ? R.string.err_mac_invalid : R.string.s_need_scan));
                        return;
                    }
                    if (ipIn.length() > 0 && !NetTest.isIp(ipIn)) {
                        toast(t(R.string.err_ip_invalid));
                        return;
                    }
                    List<Pc> l = prefs.pcs();
                    if (nm.length() == 0) nm = l.isEmpty() || !isNew ? "PC" : "PC " + (l.size() + 1);
                    if (!isNew && editAt < l.size()) {
                        Pc x = l.get(editAt);
                        x.name = nm;
                        x.mac = m;
                        x.ip = ipIn;
                    } else {
                        if (l.size() >= Pc.MAX) {
                            toast(t(R.string.pcs_max));
                            return;
                        }
                        l.add(new Pc(nm, m, ipIn));
                        prefs.setPcSel(l.size() - 1);
                    }
                    prefs.savePcs(l);
                    formKey = null;
                    pcEdit = -1;
                    resetResult();
                    pushPcs();
                    render();
                }
            });
            Ui.add(mc, save, 10);
            if (!guest && adv()) {
                TextView sync = Ui.link(this, t(R.string.btn_pcs_sync_short), new View.OnClickListener() {
                    public void onClick(View v) {
                        fetchPcsFromHost();
                    }
                });
                sync.setGravity(Gravity.CENTER);
                Ui.add(mc, sync, 6);
            }
            if (!pcList.isEmpty()) {
                Button cancel = Ui.button(this, t(R.string.btn_pc_cancel), 1);
                cancel.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        formKey = null;
                        pcEdit = -1;
                        render();
                    }
                });
                if (isNew) {
                    Ui.add(mc, cancel, 8);
                } else {
                    Button del = Ui.button(this, t(R.string.btn_pc_delete), 2);
                    del.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            List<Pc> l = prefs.pcs();
                            if (editAt >= 0 && editAt < l.size()) {
                                l.remove(editAt);
                                prefs.savePcs(l);
                                prefs.setPcSel(0);
                                pcEdit = -1;
                                resetResult();
                                pushPcs();
                                toast(t(R.string.pc_deleted));
                                render();
                            }
                        }
                    });
                    Ui.add(mc, row2(cancel, del), 8);
                }
            }
        } else {
            if (pcList.size() > 1) {
                final TextView all = Ui.link(this, t(R.string.ui_wake_all), null);
                all.setGravity(Gravity.CENTER);
                all.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (sending) return;
                        final int total = pcList.size();
                        new Dlg(MainPart2.this).setTitle(t(R.string.ui_wake_all))
                                .setMessage(t(R.string.ui_wake_all_ask, total))
                                .setNegativeButton(t(R.string.btn_pc_cancel), null)
                                .setPositiveButton(t(R.string.ui_wake_all), new android.content.DialogInterface.OnClickListener() {
                                    public void onClick(android.content.DialogInterface d, int which) {
                                        all.setEnabled(false);
                                        final Context app = getApplicationContext();
                                        new Thread(new Runnable() {
                                            public void run() {
                                                final int n = Waker.wakeAll(app, prefs);
                                                ui.post(new Runnable() {
                                                    public void run() {
                                                        all.setEnabled(true);
                                                        toast(t(R.string.ui_wake_all_done, n, total));
                                                    }
                                                });
                                            }
                                        }).start();
                                    }
                                }).show();
                    }
                });
                Ui.add(mc, all, 4);
            }
            pcHead.addView(Ui.link(this, t(R.string.btn_pc_edit), new View.OnClickListener() {
                public void onClick(View v) {
                    pcEdit = prefs.pcSel();
                    render();
                }
            }));
            pcHead.addView(Ui.link(this, t(R.string.btn_pc_add_short), new View.OnClickListener() {
                public void onClick(View v) {
                    pcEdit = -2;
                    render();
                }
            }));
        }
        Ui.add(root, mc, 8);
        if (pcEdit != -1) {   // only the header and the form: no scrolling past the power button to find it
            for (int i = 1; i < root.indexOfChild(pcHead); i++) root.getChildAt(i).setVisibility(View.GONE);
            boxCard = null;
            headSub = null;
            twinLink = null;
        }
        }

        View.OnClickListener openHelp = new View.OnClickListener() {
            public void onClick(View v) {
                openGuide();
            }
        };
        if (adv()) {
            TextView help = Ui.link(this, t(R.string.btn_guide), openHelp);
            help.setGravity(Gravity.CENTER);
            Ui.add(root, help, 16);
        } else {
            if (simpleGroup == null) {
                simpleGroup = Ui.group(this);
                Ui.add(root, simpleGroup, 24);
            }
            Ui.addRow(simpleGroup, Ui.row(this, t(R.string.btn_guide), null, openHelp));
        }
        refreshPcStatus(false);

        refreshBox();
        if (!guest) {
            checkBox(false);
            ui.removeCallbacks(autoCheck);
            ui.postDelayed(autoCheck, AUTO_MS);
        }
    }

    private Pc canShutDown() {
        Integer up = pcUp.get(prefs.mac());
        return !sending && up != null && up == 1 ? offTarget() : null;
    }

    /** The chosen computer, when it can be shut down from here: same network and linked to a box. */
    private Pc offTarget() {
        if (prefs.key().length() == 0) return null;
        for (Pc p : prefs.pcs()) {
            if (p.mac.equals(prefs.mac())) return NetTest.isIp(p.ip) && Discover.sameLan(p.ip) ? p : null;
        }
        return null;
    }
}
