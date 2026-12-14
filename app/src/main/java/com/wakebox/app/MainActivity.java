package com.wakebox.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int ID_CONTROLLER = 101;
    private static final int ID_HOST = 102;
    private static final int SCREEN_HOME = 0;
    private static final int SCREEN_LOG = 1;
    private static final int SCREEN_TEST = 2;

    private static final String CHECKLIST =
            "إذا لم تشتغل الحاسبة، افحص بالترتيب:\n\n"
            + "1) عنوان MAC: على الحاسبة افتح cmd واكتب ipconfig /all وقارن Physical Address لكرت Ethernet (الكيبل) مع المكتوب في التطبيق.\n\n"
            + "2) في BIOS: فعّل Wake on LAN أو Power On By PCI-E، وعطّل ErP / EuP إن وُجد.\n\n"
            + "3) في Device Manager ← كرت الشبكة ← Advanced: اجعل Wake on Magic Packet = Enabled، وفي Power Management فعّل Allow this device to wake the computer.\n\n"
            + "4) عطّل Fast Startup: Power Options ← Choose what the power buttons do.\n\n"
            + "5) الحاسبة لازم تكون موصولة بكيبل وليس Wi-Fi.\n\n"
            + "6) أطفئها بالكامل وانتظر 20 ثانية ثم أعد الفحص.";

    private Prefs prefs;
    private LinearLayout root;
    private Handler ui;
    private int screen = SCREEN_HOME;
    private boolean fetching = false;
    private String lastResult = "";
    private TextView resultView;
    private TextView testOut;
    private LinearLayout testBtns;
    private Button testStart;

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        prefs = new Prefs(this);
        ui = new Handler(Looper.getMainLooper());
        ScrollView sv = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        root.setPadding(p, p, p, p);
        sv.addView(root);
        setContentView(sv);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.loggedIn() && Prefs.MODE_HOST.equals(prefs.mode())) {
            HostService.start(this);
        }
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

    private void render() {
        root.removeAllViews();
        resultView = null;
        if (!prefs.loggedIn()) showLogin();
        else if (screen == SCREEN_LOG) showLog();
        else if (screen == SCREEN_TEST) showTest();
        else showHome();
    }

    // ---------------- screens ----------------

    private void showLogin() {
        root.addView(title("WakeBox"));
        root.addView(text("شغّل حاسبتك من أي مكان.\nاكتب اسماً ورمزاً من اختيارك. نفس الاسم والرمز تكتبه على الجوال وعلى جهاز الـcbox، فيرتبطان ببعض تلقائياً. اجعل الرمز طويلاً (10 أحرف أو أكثر)."));

        final EditText user = edit("اسم المستخدم", false);
        final EditText pass = edit("الرمز", true);
        root.addView(user);
        root.addView(pass);

        root.addView(text("هذا الجهاز هو:"));
        final RadioGroup g = new RadioGroup(this);
        g.setOrientation(RadioGroup.VERTICAL);
        RadioButton rc = new RadioButton(this);
        rc.setText("جوالي (للتحكم)");
        rc.setId(ID_CONTROLLER);
        RadioButton rh = new RadioButton(this);
        rh.setText("الـcbox (الجهاز الشغّال دائماً في البيت)");
        rh.setId(ID_HOST);
        g.addView(rc);
        g.addView(rh);
        g.check(ID_CONTROLLER);
        root.addView(g);

        final EditText mac = edit("عنوان MAC للحاسبة (اتركه فارغاً إذا سجلته سابقاً بنفس الحساب)", false);
        root.addView(mac);
        g.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            public void onCheckedChanged(RadioGroup r, int id) {
                mac.setVisibility(id == ID_CONTROLLER ? View.VISIBLE : View.GONE);
            }
        });

        final Button go = button("دخول وحفظ");
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final String u = user.getText().toString().trim();
                final String pw = pass.getText().toString();
                final boolean host = g.getCheckedRadioButtonId() == ID_HOST;
                final String macIn = mac.getText().toString().trim();
                final String m = (host || macIn.length() == 0) ? "" : Wol.normalize(macIn);
                if (u.length() == 0 || pw.length() < 6) {
                    toast("اكتب اسماً ورمزاً (6 أحرف على الأقل)");
                    return;
                }
                if (!host && macIn.length() > 0 && m == null) {
                    toast("عنوان MAC غير صحيح");
                    return;
                }
                go.setEnabled(false);
                toast("جاري الحفظ...");
                new Thread(new Runnable() {
                    public void run() {
                        String t = null;
                        try {
                            t = Crypto.topicFor(u, pw);
                        } catch (Exception e) {
                            // handled below
                        }
                        final String topic = t;
                        ui.post(new Runnable() {
                            public void run() {
                                if (topic == null) {
                                    toast("حدث خطأ، حاول مرة ثانية");
                                    go.setEnabled(true);
                                    return;
                                }
                                prefs.saveLogin(u, topic, host ? Prefs.MODE_HOST : Prefs.MODE_CONTROLLER, host ? "" : m);
                                screen = SCREEN_HOME;
                                if (host) {
                                    AppLog.add(MainActivity.this, "تسجيل دخول كجهاز استقبال (cbox)");
                                    askNotificationPermission();
                                    HostService.start(MainActivity.this);
                                    askBattery();
                                    render();
                                } else if (m.length() > 0) {
                                    AppLog.add(MainActivity.this, "تسجيل دخول كجهاز تحكم");
                                    render();
                                    linkMacBackground(m);
                                } else {
                                    AppLog.add(MainActivity.this, "تسجيل دخول كجهاز تحكم بدون MAC، سأجلبه من الحساب");
                                    fetchMacFromHost();
                                }
                            }
                        });
                    }
                }).start();
            }
        });
        root.addView(go);
    }

    private void showHome() {
        root.addView(title("WakeBox"));
        final boolean host = Prefs.MODE_HOST.equals(prefs.mode());
        root.addView(text("الحساب: " + prefs.user() + "\nالوضع: " + (host ? "جهاز الاستقبال (cbox)" : "جهاز التحكم (الجوال)")));

        if (host) {
            root.addView(text("✅ الاستقبال شغّال في الخلفية.\nاترك هذا الجهاز مشغّلاً ومتصلاً بالإنترنت وبنفس شبكة الحاسبة (الأفضل بكيبل)."));
            String m = prefs.mac();
            root.addView(text(m.length() > 0
                    ? "MAC المحفوظ لهذا الحساب: " + m
                    : "لم يُحفظ MAC بعد. يُحفظ تلقائياً عندما تدخله من الجوال."));
            Button b1 = button("السماح بالعمل في الخلفية (مهم)");
            b1.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { askBattery(); }
            });
            root.addView(b1);
            Button b2 = button("إعادة تشغيل الاستقبال");
            b2.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    HostService.start(MainActivity.this);
                    toast("تم");
                }
            });
            root.addView(b2);
        } else {
            Button big = button("شغّل الحاسبة");
            big.setTextSize(26);
            big.setMinimumHeight(dp(130));
            big.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { sendWake(); }
            });
            root.addView(big);

            resultView = text(lastResult);
            root.addView(resultView);

            if (prefs.mac().length() == 0) {
                root.addView(text(fetching
                        ? "⏳ جاري جلب MAC من حسابك..."
                        : "لا يوجد MAC محفوظ. اكتبه مرة واحدة بالأسفل، وسيرتبط بحسابك فلا تحتاج كتابته على أجهزة أخرى."));
            }

            Button tst = button("فحص التشغيل (وأنت على شبكة البيت)");
            tst.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    screen = SCREEN_TEST;
                    render();
                }
            });
            root.addView(tst);

            root.addView(text("لتشغيلها بضغطة واحدة بدون فتح التطبيق: أضف اختصاراً للشاشة الرئيسية، أو أضف ويدجت WakeBox من قائمة الويدجت."));
            Button sc = button("إضافة اختصار للشاشة الرئيسية");
            sc.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    boolean ok = ShortcutHelper.pin(MainActivity.this);
                    toast(ok ? "اتبع رسالة النظام لإضافة الاختصار، وإذا لم يظهر استخدم الويدجت" : "جهازك لا يدعم هذا، استخدم الويدجت");
                }
            });
            root.addView(sc);

            root.addView(text("عنوان MAC للحاسبة:"));
            final EditText mac = edit("AA:BB:CC:DD:EE:FF", false);
            mac.setText(prefs.mac());
            root.addView(mac);
            Button sm = button("حفظ MAC");
            sm.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    String m = Wol.normalize(mac.getText().toString());
                    if (m == null) {
                        toast("عنوان MAC غير صحيح");
                    } else {
                        prefs.setMac(m);
                        linkMacBackground(m);
                    }
                }
            });
            root.addView(sm);
        }

        Button lg = button("السجل (لمعرفة المشكلة)");
        lg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                screen = SCREEN_LOG;
                render();
            }
        });
        root.addView(lg);

        Button out = button("تسجيل الخروج");
        out.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, HostService.class));
                prefs.logout();
                lastResult = "";
                screen = SCREEN_HOME;
                render();
            }
        });
        root.addView(out);
    }

    private void showLog() {
        root.addView(title("السجل"));
        String log = AppLog.readNewestFirst(this);
        TextView t = text(log.length() == 0 ? "السجل فارغ." : log);
        t.setTextSize(13);
        t.setTextIsSelectable(true);
        root.addView(t);

        final String logText = log;
        Button cp = button("نسخ السجل");
        cp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("WakeBox log", logText));
                    toast("تم النسخ");
                } catch (Exception e) {
                    toast("تعذّر النسخ، اضغط مطولاً على النص لنسخه");
                }
            }
        });
        root.addView(cp);

        Button cl = button("مسح السجل");
        cl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AppLog.clear(MainActivity.this);
                render();
            }
        });
        root.addView(cl);

        root.addView(backButton());
    }

    private void showTest() {
        final Context app = getApplicationContext();
        root.addView(title("فحص التشغيل"));
        root.addView(text("هذا الفحص يرسل إشارة التشغيل من جوالك مباشرة داخل الشبكة، بدون الإنترنت وبدون الـcbox، ليتبيّن هل المشكلة في الحاسبة نفسها.\n\n1) كن متصلاً بنفس شبكة الحاسبة (نفس الـWi-Fi).\n2) أطفئ الحاسبة تماماً (Shut down) وانتظر 20 ثانية.\n3) اضغط ابدأ الفحص."));

        final EditText ip = edit("عنوان IP الحاسبة (اختياري) مثل 192.168.31.50", false);
        ip.setText(prefs.pcIp());
        root.addView(ip);

        testStart = button("ابدأ الفحص");
        root.addView(testStart);

        testOut = text("");
        testOut.setTextIsSelectable(true);
        root.addView(testOut);

        testBtns = new LinearLayout(this);
        testBtns.setOrientation(LinearLayout.VERTICAL);
        testBtns.setVisibility(View.GONE);
        Button yes = button("✅ اشتغلت الحاسبة");
        yes.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                testBtns.setVisibility(View.GONE);
                testOut.append("\n✓ إذن عنوان MAC وإعدادات الحاسبة سليمة، والتشغيل المحلي يعمل. إذا كانت المشكلة فقط عند التشغيل من بعيد فهي في وصول الأمر عبر الإنترنت أو الـcbox: افتح «السجل» وانسخه.\n");
                AppLog.add(app, "فحص: المستخدم أكد أن الحاسبة اشتغلت محلياً");
            }
        });
        Button no = button("❌ ما اشتغلت");
        no.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                testBtns.setVisibility(View.GONE);
                testOut.append("\n" + CHECKLIST + "\n");
                AppLog.add(app, "فحص: المستخدم أكد أن الحاسبة لم تشتغل محلياً");
            }
        });
        testBtns.addView(yes);
        testBtns.addView(no);
        root.addView(testBtns);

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
                                AppLog.add(app, "فحص: " + s);
                                ui.post(new Runnable() {
                                    public void run() {
                                        testOut.append(s + "\n");
                                    }
                                });
                            }

                            public void ask() {
                                ui.post(new Runnable() {
                                    public void run() {
                                        testOut.append("\nهل اشتغلت الحاسبة؟\n");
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

        root.addView(backButton());
    }

    // ---------------- actions ----------------

    private Button backButton() {
        Button b = button("رجوع");
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                screen = SCREEN_HOME;
                render();
            }
        });
        return b;
    }

    private void setResult(String s) {
        lastResult = s;
        if (resultView != null) resultView.setText(s);
    }

    private void sendWake() {
        if (prefs.mac().length() == 0) {
            toast("اكتب عنوان MAC أولاً");
            return;
        }
        final Context app = getApplicationContext();
        setResult("⏳ جاري الإرسال وانتظار رد الـcbox...");
        new Thread(new Runnable() {
            public void run() {
                final Waker.Outcome o = Waker.wake(app, prefs);
                ui.post(new Runnable() {
                    public void run() {
                        setResult(o.msg);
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
                            toast("تم جلب MAC من حسابك ✓");
                        } else {
                            toast("لم أجد MAC محفوظاً في حسابك (تأكد أن الـcbox شغّال). اكتبه مرة واحدة.");
                        }
                        if (screen == SCREEN_HOME) render();
                    }
                });
            }
        }).start();
    }

    private void linkMacBackground(final String m) {
        final Context app = getApplicationContext();
        toast("جاري ربط MAC بحسابك...");
        new Thread(new Runnable() {
            public void run() {
                final Waker.Outcome o = Waker.linkMac(app, prefs, m);
                ui.post(new Runnable() {
                    public void run() {
                        toast(o.ok
                                ? "تم الحفظ وربطه بحسابك ✓ لن تحتاج كتابته على أجهزة أخرى."
                                : "حُفظ على هذا الجوال فقط. الـcbox لم يرد، شغّله وأعد الحفظ حتى يُربط بالحساب.");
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

    // ---------------- small UI helpers ----------------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private TextView title(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(30);
        t.setPadding(0, 0, 0, dp(12));
        return t;
    }

    private TextView text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16);
        t.setPadding(0, dp(10), 0, dp(10));
        return t;
    }

    private EditText edit(String hint, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        if (password) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        return e;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        return b;
    }
}
