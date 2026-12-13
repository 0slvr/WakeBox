package com.wakebox.app;

import android.app.Activity;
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

    private Prefs prefs;
    private LinearLayout root;
    private Handler ui;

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

    private void render() {
        root.removeAllViews();
        if (prefs.loggedIn()) showHome(); else showLogin();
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

        final EditText mac = edit("عنوان MAC للحاسبة (مثل AA:BB:CC:DD:EE:FF)", false);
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
                final String m = host ? "" : Wol.normalize(mac.getText().toString());
                if (u.length() == 0 || pw.length() < 6) {
                    toast("اكتب اسماً ورمزاً (6 أحرف على الأقل)");
                    return;
                }
                if (!host && m == null) {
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
                                if (host) {
                                    askNotificationPermission();
                                    HostService.start(MainActivity.this);
                                    askBattery();
                                }
                                render();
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
                        toast("تم الحفظ");
                    }
                }
            });
            root.addView(sm);
        }

        Button out = button("تسجيل الخروج");
        out.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, HostService.class));
                prefs.logout();
                render();
            }
        });
        root.addView(out);
    }

    // ---------------- actions ----------------

    private void sendWake() {
        final Context app = getApplicationContext();
        toast("جاري الإرسال...");
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = Net.sendWake(app, prefs);
                ui.post(new Runnable() {
                    public void run() {
                        toast(ok ? "تم إرسال أمر التشغيل ✓" : "فشل الإرسال، تأكد من الإنترنت");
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
