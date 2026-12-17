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

public class MainActivity extends Activity {
    private static final int SCREEN_PROFILE = 13;   // manage the online account: password, email, username, nickname, phone, Google
    private static final int SCREEN_ACCOUNT = 9;   // online account: log in / create (from Settings)
    private static final int SCREEN_HOME = 0;
    private static final int SCREEN_LOG = 1;
    private TextView bakOut;   // result line of the backup-server test
    private final java.util.HashMap<String, Integer> pcUp = new java.util.HashMap<String, Integer>();   // MAC -> 1 on, 2 off
    private final java.util.HashMap<String, TextView> pcDots = new java.util.HashMap<String, TextView>();
    private long pcUpAt = 0;
    private boolean pcUpBusy = false;
    private boolean scanning = false;
    private int pcEdit = -1;   // computers card: -1 not editing, -2 adding, >= 0 editing that entry
    private int logTab = 0;   // 0 = activity list, 1 = technical log
    private static final int SCREEN_TEST = 2;
    private static final int SCREEN_GUIDE = 11;   // wake-on-LAN setup guide / checklist
    private static final int SCREEN_SETTINGS = 3;
    private static final int SCREEN_INVITE = 10;   // home box: show a fresh pairing code for a new phone
    private static final int SCREEN_SCHEDULE = 12;   // phone: scheduled wakes kept on the home box

    // scheduled wake screen state
    private List<Schedule> schedList = null;   // null until loaded from the home box
    private String schedBoxTime = "";
    private boolean schedBusy = false;         // loading or saving
    private boolean schedSaving = false;
    private int schedFail = Waker.R_OK;

    private Prefs prefs;
    private LinearLayout root;
    private Handler ui;
    private int screen = SCREEN_HOME;
    private int lastRendered = SCREEN_HOME;   // the screen shown by the previous render()
    private int cameFrom = SCREEN_HOME;       // the screen the person was on before this one

    /** Where "Back" goes: one step up, not always the home screen. */
    private void goBack() {
        if (screen == SCREEN_SETTINGS && settingsPage != SP_HUB) {
            settingsPage = SP_HUB;   // from a sub-page back to the Settings menu
        } else {
            screen = backTarget();
        }
        render();
    }

    private int backTarget() {
        if (screen == SCREEN_SCHEDULE || screen == SCREEN_TEST || screen == SCREEN_LOG || screen == SCREEN_ACCOUNT || screen == SCREEN_PROFILE) {
            return SCREEN_SETTINGS;   // these pages are opened from Settings
        }
        if ((screen == SCREEN_INVITE || screen == SCREEN_GUIDE)
                && (cameFrom == SCREEN_SETTINGS || cameFrom == SCREEN_TEST)) {
            return cameFrom;
        }
        return SCREEN_HOME;
    }

    // home screen state
    private boolean fetching = false;
    private boolean sending = false;
    private String lastResult = "";
    private int linkBox = 0;
    private int linkPc = 0;
    private LinearLayout detailBox;
    private TextView guideLink;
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

    // updates
    private TextView updStatus;
    private ProgressBar updBar;
    private TextView updBtn;
    private boolean autoInstall = false;   // the user pressed "Download and install": install as soon as the file is ready
    private boolean bannerShown = false;

    // home box status (controller only)
    private static final int BOX_UNKNOWN = 0;
    private static final int BOX_CHECKING = 1;
    private static final long AUTO_MS = 5 * 60 * 1000L;   // few messages: the free ntfy.sh server allows ~250 per day
    private int boxState = BOX_UNKNOWN;       // or Waker.PING_ONLINE / PING_OFFLINE / PING_NO_NET
    private long boxCheckedAt = 0;
    private TextView boxDot;
    private TextView boxText;
    private TextView boxSub;
    private TextView headSub, retryLink, stopLink;
    private int wakeGen;
    private View boxCard;
    private static final int SP_HUB = 0, SP_ACCOUNT = 1, SP_INTERFACE = 2, SP_WAKING = 3, SP_UPDATES = 4, SP_ADVANCED = 5;
    private static int settingsPage = SP_HUB;   // which Settings page is open: the menu or one of its sub-pages
    private static int settingsPick = -1;   // page picked in the side menu; 0 = advanced, -1 = none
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
    private static final int REQ_SCAN = 4711;
    private boolean acctCreate = false;      // account screen: false = log in, true = create
    private String pendingPcs = null;        // computer list from the account, applied once the phone is linked
    private String scannedCode = null;   // code read from the home box's QR code, waiting to be put in the field
    private int pairStep = 0;        // login screen: 0 = choose, 1 = home box, 2 = phone, 4 = account
    private String pairCode = "";   // code generated for the home box (12 chars)
    private boolean loginMore = false;   // simple mode: the extra start options (account, guest) are unfolded
    // rotating pairing invite shown on the home box
    private volatile int inviteGen = 0;
    private boolean inviteRunning = false;
    private boolean inviteShown = false;
    private volatile Invite.Session inviteSession;
    private ImageView inviteQr;
    private TextView inviteCodeView;
    private TextView inviteCount;
    private final Runnable inviteTick = new Runnable() {
        public void run() {
            if (inviteCount == null) return;
            Invite.Session sn = inviteSession;
            if (sn != null) {
                long left = Math.max(0, (sn.expires - System.currentTimeMillis()) / 1000);
                inviteCount.setText(t(R.string.invite_expires, (int) (left / 60), (int) (left % 60)));
            }
            ui.postDelayed(this, 1000);
        }
    };
    private boolean boxPairing = false;        // the box already listens while its pairing code is still on screen
    private boolean boxEarlyStarting = false;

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
        syncFromAccount();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("screen", screen);
    }

    private static boolean batteryAsked = false;

    @Override
    protected void onResume() {
        super.onResume();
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
        }
        Updater.setListener(new Updater.Listener() {
            public void changed() {
                onUpdateChanged();
            }
        });
        if (prefs.loggedIn()) {
            Updater.autoCheckIfDue(this);
            onUpdateChanged();   // the installer may have finished or been cancelled while we were away
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(autoCheck);
        stopInvites();
        Updater.setListener(null);
        prefs.snapshot();   // keep the private safety copy of the account up to date
    }

    // ---------------- computers: on / off status and network scan ----------------

    private void applyPcStatus(TextView v, Integer s) {
        if (s == null) {
            v.setTextColor(Ui.text2);
            v.setText(pcUpBusy ? "\u2026" : "");
            return;
        }
        boolean on = s.intValue() == 1;
        v.setTextColor(on ? Ui.ok : Ui.text2);
        v.setText("\u25CF " + t(on ? R.string.pc_online : R.string.pc_offline));
    }

    private void updatePcDots() {
        refreshHero();
        for (java.util.Map.Entry<String, TextView> e : pcDots.entrySet()) {
            applyPcStatus(e.getValue(), pcUp.get(e.getKey()));
        }
    }

    /**
     * Finds out which computers are on. At home the phone checks them itself; away, it asks the home box.
     * Skipped if it ran in the last minute (unless forced), so the message quota is not wasted.
     */
    private void refreshPcStatus(boolean force) {
        if (!isControllerHome() || pcUpBusy || sending) return;
        if (!force && pcUpAt > 0 && System.currentTimeMillis() - pcUpAt < 60000) return;
        if (prefs.pcs().isEmpty()) return;
        pcUpBusy = true;
        updatePcDots();
        final Context app = getApplicationContext();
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
                        if (changed && pcEdit == -1 && isControllerHome()) render();
                        else updatePcDots();
                    }
                });
            }
        }).start();
    }

    /** Looks for computers on the Wi-Fi and lets the user pick one to fill in the form. */
    private void scanNetwork(final EditText nameIn, final EditText macIn, final EditText ipIn, final Button btn) {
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
                        scanning = false;
                        btn.setEnabled(true);
                        btn.setText(t(R.string.btn_scan));
                        showFound(found, nameIn, macIn, ipIn);
                    }
                });
            }
        }).start();
    }

    private void showFound(final List<Discover.Found> found, final EditText nameIn, final EditText macIn, final EditText ipIn) {
        if (found.isEmpty()) {
            toast(t(R.string.scan_none));
            return;
        }
        String[] labels = new String[found.size()];
        for (int i = 0; i < labels.length; i++) {
            Discover.Found f = found.get(i);
            String nm = f.name.length() > 0 ? f.name : "PC";
            labels[i] = nm + "\n" + f.ip + (f.mac.length() > 0 ? "  \u00B7  " + f.mac : "");
        }
        new Dlg(this)
                .setTitle(t(R.string.scan_title))
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        Discover.Found f = found.get(which);
                        if (f.name.length() > 0) nameIn.setText(Pc.cleanName(f.name));
                        ipIn.setText(f.ip);
                        if (f.mac.length() > 0) {
                            macIn.setText(f.mac);
                        } else {
                            toast(t(R.string.scan_no_mac));
                            macIn.requestFocus();
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private boolean isControllerHome() {
        return prefs.loggedIn() && Prefs.MODE_CONTROLLER.equals(prefs.mode()) && screen == SCREEN_HOME;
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
        if (screen != lastRendered) {
            cameFrom = lastRendered;
            lastRendered = screen;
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
        updStatus = null;
        updBar = null;
        updBtn = null;
        if (!prefs.loggedIn() || boxPairing) showLogin();
        else if (screen == SCREEN_LOG) showLog();
        else if (screen == SCREEN_TEST) showTest();
        else if (screen == SCREEN_GUIDE) showGuide();
        else if (screen == SCREEN_SETTINGS) showSettings();
        else if (screen == SCREEN_ACCOUNT) showAccount();
        else if (screen == SCREEN_PROFILE) showProfile();
        else if (screen == SCREEN_INVITE) showInviteScreen();
        else if (screen == SCREEN_SCHEDULE) showSchedule();
        else showHome();
        if (!inviteShown) stopInvites();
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

        if (back) {
            TextView b = Ui.tv(this, Ui.rtl(this) ? "\u203A" : "\u2039", 30, Ui.accent, false);
            b.setGravity(Gravity.CENTER);
            b.setContentDescription(t(R.string.btn_back));
            Ui.setBg(b, Ui.rounded(this, Ui.card2, 22, 0, 0));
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
            Ui.setBg(b, Ui.rounded(this, Ui.card2, 22, 0, 0));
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

    /** Small heading that groups the cards of a long screen. */
    private TextView sectionTitle(String s) {
        TextView v = Ui.tv(this, s.toUpperCase(java.util.Locale.getDefault()), 12, Ui.text2, true);
        if (Build.VERSION.SDK_INT >= 21) v.setLetterSpacing(0.08f);
        v.setTag("section");
        return v;
    }

    private android.widget.FrameLayout drawer;

    /** The settings menu as a side panel over the current screen. */
    private void openDrawer() {
        if (drawer != null) return;
        boolean rtl = Build.VERSION.SDK_INT >= 17
                && getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        drawer = new android.widget.FrameLayout(this);
        drawer.setBackgroundColor(0x99000000);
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
    }

    private void closeDrawer() {
        if (drawer == null) return;
        ((ViewGroup) drawer.getParent()).removeView(drawer);
        drawer = null;
    }

    /** Shows only the sections of the group picked in the side panel. */
    private void foldSections() {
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

    private void addMenuRow(LinearLayout menu, int label, final int page) {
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
                Lang.set(MainActivity.this, Lang.CODES[i]);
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


    private void startLogin(final String u, final String pw, final boolean host, final String m, final Button go) {
        go.setEnabled(false);
        toast(t(R.string.saving));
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
                        // A phone is only linked once the home box answers with these exact credentials.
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

    private void finishLogin(boolean host, String m) {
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
        if (!host && prefs.fbSignedIn()) Fb.pushAsync(getApplicationContext(), prefs);
    }

    /** The home box gave no answer: wrong code, or the box is off. Let the user retry, or link anyway on purpose. */
    private void askLinkAnyway(final String u, final String pw, final String m, final Button go) {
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
    private LinearLayout passRow(final EditText pass, final EditText... also) {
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
    private void pairChooseCard() {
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

        if (!adv() && !loginMore) {
            // simple mode: only the two basic choices; account and guest start are one tap further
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
                AppLog.add(MainActivity.this, "started guest mode (no account, no home box)");
                pairStep = 0;
                screen = SCREEN_HOME;
                render();
            }
        });
        Ui.add(card, guest, 6);

        Ui.add(root, card, 18);
    }

    /** Step 1 (home box): shows a freshly generated code. */
    /** QR code + code + countdown + copy button for a throw-away pairing code. The code is replaced every 2 minutes. */
    private void addInviteViews(LinearLayout card) {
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

    private void drawInvite() {
        Invite.Session sn = inviteSession;
        if (sn == null || inviteQr == null) return;
        Bitmap bmp = Qr.bitmap(Qr.payload(sn.code), Ui.dp(this, 240));
        if (bmp != null) inviteQr.setImageBitmap(bmp);
        inviteCodeView.setText(Pairing.format(sn.code));
    }

    /** Makes a new invite now and every 2 minutes, answers a phone that joins with it, then makes another one. */
    private void startInvites() {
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

    private void stopInvites() {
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
    private void showInviteScreen() {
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
    private void startBoxListening() {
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
                        AppLog.add(MainActivity.this, "home box is listening, pairing code on screen");
                        HostService.start(MainActivity.this);
                    }
                });
            }
        }).start();
    }

    /** Back from the code screen after the box already started listening: undo it. */
    private void cancelBoxPairing() {
        boxPairing = false;
        stopService(new Intent(this, HostService.class));
        prefs.logout();
        pairCode = "";
        pairStep = 0;
        render();
    }

    private void pairBoxCard() {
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
    private Button copyButton(final String shown) {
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
    private LinearLayout codeButtons(final String shown) {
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
    private void pairPhoneCard() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.tv(this, t(R.string.pair_phone_title), 18, Ui.text, true));
        Ui.add(card, body(t(R.string.pair_phone_desc)), 10);

        Button scan = Ui.button(this, t(R.string.pair_scan), 0);
        scan.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivityForResult(new Intent(MainActivity.this, ScanActivity.class), REQ_SCAN);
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
    private void verifyPairing() {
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

    private int heroColor() {
        if (sending) return Ui.warn;
        if (lastResult.length() == 0) return Ui.accent;
        if (linkBox == 2 && linkPc == 2) return Ui.ok;
        if (linkBox == 3 || linkPc == 3) return Ui.danger;
        return Ui.accent;
    }

    /** True in Advanced mode: every technical detail is shown. Simple mode hides them. */
    private boolean adv() {
        return prefs.advanced();
    }

    private void refreshHero() {
        if (power != null) {
            power.setStyle(heroColor(), Ui.accentText);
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
            else if (pcUp.get(prefs.mac()) != null && pcUp.get(prefs.mac()) == 1) h = t(R.string.hero_pc_on);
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
                adv() ? (prefs.guest() ? t(R.string.guest_label) : t(R.string.account_line, prefs.user())) + "  ·  " + (host ? t(R.string.mode_box) : t(R.string.mode_phone))
                        : (host || prefs.guest() ? null : ""),   // simple mode: no technical line (the box status still uses this slot)
                false, true);
        showUpdateBanner();
        if (host) showHostHome(); else showControllerHome();
    }

    // ---------------- updates ----------------

    /** On the home screen: a short note when a newer version is waiting. */
    private void showUpdateBanner() {
        Updater.Info in = Updater.newer(this);
        bannerShown = in != null;
        if (in == null) return;
        LinearLayout b = Ui.card(this);
        b.addView(Ui.tv(this, t(R.string.upd_banner, in.name), 15, Ui.accent, true));
        Button go = Ui.button(this, t(R.string.upd_banner_btn), 1);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                settingsPage = SP_UPDATES;
                screen = SCREEN_SETTINGS;
                render();
            }
        });
        Ui.add(b, go, 10);
        Ui.add(root, b, 12);
    }

    private void onUpdateChanged() {
        if (!prefs.loggedIn()) return;
        if (autoInstall && Updater.state == Updater.ST_READY) {
            autoInstall = false;
            startInstall();
        }
        if (Updater.state == Updater.ST_IDLE && Updater.error != Updater.ERR_NONE) autoInstall = false;
        if (screen == SCREEN_SETTINGS) {
            refreshUpdateViews();
        } else if (screen == SCREEN_HOME && (Updater.newer(this) != null) != bannerShown) {
            render();
        }
    }

    private void startInstall() {
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final int r = Updater.install(app);
                ui.post(new Runnable() {
                    public void run() {
                        if (r == Updater.ERR_PERM) {
                            // Android 8+: the user has to allow this app to install apps, once
                            toast(t(R.string.upd_err_perm));
                            try {
                                Intent pi = Updater.permissionIntent(MainActivity.this);
                                if (pi != null) startActivity(pi);
                            } catch (Exception e) {
                                toast(t(R.string.upd_err_perm_manual));
                            }
                        }
                        refreshUpdateViews();
                    }
                });
            }
        }).start();
    }

    private String updErrorText() {
        switch (Updater.error) {
            case Updater.ERR_NOREPO: return t(R.string.upd_err_norepo);
            case Updater.ERR_NET: return t(R.string.upd_err_net);
            case Updater.ERR_RATE: return t(R.string.upd_err_rate);
            case Updater.ERR_NOREL: return t(R.string.upd_err_norel);
            case Updater.ERR_NOAPK: return t(R.string.upd_err_noapk);
            case Updater.ERR_DOWNLOAD: return t(R.string.upd_err_download);
            case Updater.ERR_CORRUPT: return t(R.string.upd_err_corrupt);
            case Updater.ERR_BADAPK: return t(R.string.upd_err_badapk);
            case Updater.ERR_PKG: return t(R.string.upd_err_pkg);
            case Updater.ERR_OLD: return t(R.string.upd_err_old);
            case Updater.ERR_SIG: return t(R.string.upd_err_sig);
            case Updater.ERR_PERM: return t(R.string.upd_err_perm);
            case Updater.ERR_INSTALL: return t(R.string.upd_err_install, Updater.errorDetail);
            case Updater.ERR_CANCELLED: return t(R.string.upd_cancelled);
            default: return "";
        }
    }

    /** Shows the current state of the updater (it can change while the screen is open, so this redraws in place). */
    private void refreshUpdateViews() {
        if (updStatus == null || updBtn == null) return;
        int st = Updater.state;
        Updater.Info in = Updater.newer(this);
        StringBuilder sb = new StringBuilder();
        String btn;
        boolean enabled = true;
        boolean ready = false;
        if (!Updater.configured(this)) {
            sb.append(t(R.string.upd_err_norepo));
            btn = t(R.string.upd_btn_check);
            enabled = false;
        } else if (st == Updater.ST_CHECKING) {
            sb.append(t(R.string.upd_checking));
            btn = t(R.string.upd_btn_wait);
            enabled = false;
        } else if (st == Updater.ST_DOWNLOADING) {
            sb.append(t(R.string.upd_downloading, Updater.percent));
            btn = t(R.string.upd_btn_wait);
            enabled = false;
        } else if (st == Updater.ST_INSTALLING) {
            sb.append(t(R.string.upd_installing));
            btn = t(R.string.upd_btn_wait);
            enabled = false;
        } else if (st == Updater.ST_READY) {
            if (Updater.error != Updater.ERR_NONE) sb.append(updErrorText()).append("\n\n");
            sb.append(t(R.string.upd_ready));
            btn = t(R.string.upd_btn_install);
        } else {
            if (Updater.error != Updater.ERR_NONE) sb.append(updErrorText()).append("\n\n");
            if (in != null) {
                sb.append(t(R.string.upd_available, in.name));
                if (in.notes.length() > 0) {
                    String n = in.notes.length() > 600 ? in.notes.substring(0, 600) + "…" : in.notes;
                    sb.append("\n\n").append(t(R.string.upd_notes_title)).append("\n").append(n);
                }
                btn = t(R.string.upd_btn_download);
            } else {
                long at = prefs.updCheckedAt();
                if (Updater.upToDate) sb.append(t(R.string.upd_latest));
                else if (at > 0) sb.append(t(R.string.upd_checked_ago, BoxAgo.of(this, System.currentTimeMillis() - at)));
                else sb.append(t(R.string.upd_never));
                btn = t(R.string.upd_btn_check);
            }
        }
        updStatus.setText(sb.toString());
        updBtn.setText(btn);
        updBtn.setEnabled(enabled);
        updBtn.setAlpha(enabled ? 1f : 0.5f);
        if (updBar != null) {
            boolean dl = st == Updater.ST_DOWNLOADING;
            updBar.setVisibility(dl ? View.VISIBLE : View.GONE);
            updBar.setProgress(Updater.percent);
        }
    }

    private void onUpdateButton() {
        int st = Updater.state;
        if (st == Updater.ST_READY) {
            startInstall();
        } else if (st == Updater.ST_IDLE) {
            if (Updater.newer(this) != null) {
                autoInstall = true;           // download, then go straight to the installer
                Updater.startDownload(this);
            } else {
                Updater.startCheck(this);
            }
        }
    }

    private LinearLayout simpleGroup;   // simple home: the card holding Edit / Add / Setup guide

    private void showControllerHome() {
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
                sendWake();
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
        for (int i = 0; i < pcList.size(); i++) {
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
            Button scan = Ui.button(this, t(adv() ? R.string.btn_scan : R.string.s_find_pc), 1);
            scan.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    scanNetwork(nameIn, mac, pcIp, (Button) v);
                }
            });
            Ui.add(mc, scan, 8);
            Ui.add(mc, nameIn, 10);
            Ui.add(mc, mac, 8);
            if (adv()) {
                Ui.add(mc, pcIp, 8);
            } else {
                // simple mode: the app finds the address by itself; typing it is one tap away
                mac.setVisibility(View.GONE);
                final TextView manual = Ui.link(this, t(R.string.s_manual_mac), null);
                manual.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        mac.setVisibility(View.VISIBLE);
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
                    pcEdit = -1;
                    resetResult();
                    pushPcs();
                    render();
                }
            });
            Ui.add(mc, save, 10);
            if (!guest && adv()) {
                Ui.add(mc, Ui.link(this, t(R.string.btn_pcs_sync_short), new View.OnClickListener() {
                    public void onClick(View v) {
                        fetchPcsFromHost();
                    }
                }), 6);
            }
            if (!pcList.isEmpty()) {
                Button cancel = Ui.button(this, t(R.string.btn_pc_cancel), 1);
                cancel.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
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

    /** Simple mode: a row of chips to pick the computer, and two quiet links to edit or add one. */
    private void buildSimplePcs(final List<Pc> pcList) {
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
                HostService.start(MainActivity.this);
                toast(t(R.string.done));
            }
        });
        if (adv()) Ui.add(root, b2, 8);

        final boolean hiddenNow = Stealth.isHidden(this);
        Button b3 = Ui.button(this, t(hiddenNow ? R.string.btn_show_icon : R.string.btn_hide_icon), 1);
        b3.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Stealth.setHidden(MainActivity.this, !hiddenNow);
                toast(t(hiddenNow ? R.string.icon_shown : R.string.icon_hidden));
                render();
            }
        });
        if (adv()) {
            Ui.add(root, b3, 8);
            Ui.add(root, body(t(R.string.hide_hint)), 8);
        }
    }

    /** Android 13+: asks the system to add the wake tile to the Quick Settings panel (the user confirms). */
    @android.annotation.TargetApi(33)
    private void addTile() {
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

    private void openSchedule() {
        schedList = null;
        screen = SCREEN_SCHEDULE;
        loadSchedules();
    }

    /** Asks the home box for its schedules (the box is the one that keeps and runs them). */
    private void loadSchedules() {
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
    private void saveSchedules(final List<Schedule> before) {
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

    private String schedFailText(int why, int fallback) {
        if (why == Waker.R_AUTH) return t(R.string.res_auth);
        if (why == Waker.R_TIME) return t(R.string.res_time);
        return t(fallback);
    }

    private List<Schedule> copyOf(List<Schedule> l) {
        ArrayList<Schedule> out = new ArrayList<Schedule>();
        for (int i = 0; i < l.size(); i++) out.add(l.get(i).copy());
        return out;
    }

    private void sortSchedules() {
        java.util.Collections.sort(schedList, new java.util.Comparator<Schedule>() {
            public int compare(Schedule a, Schedule b) {
                return (a.hour * 60 + a.minute) - (b.hour * 60 + b.minute);
            }
        });
    }

    private String pcLabel(String mac) {
        List<Pc> l = prefs.pcs();
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).mac.equals(mac)) return l.get(i).name;
        }
        return mac;
    }

    private String daysLabel(int days) {
        if ((days & Schedule.ALL_DAYS) == Schedule.ALL_DAYS) return t(R.string.sched_every_day);
        String[] names = getResources().getStringArray(R.array.sched_days_short);
        String sep = "ar".equals(Lang.code(this)) ? "، " : ", ";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7 && i < names.length; i++) {
            if (((days >> i) & 1) == 1) {
                if (sb.length() > 0) sb.append(sep);
                sb.append(names[i]);
            }
        }
        return sb.toString();
    }

    private void showSchedule() {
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
    private void scheduleMenu(final Schedule s) {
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
    private void editSchedule(final Schedule target) {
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

    private void pickScheduleDays(final Schedule target, final Schedule draft, final List<Pc> pcs) {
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

    private void pickSchedulePc(final Schedule target, final Schedule draft, final List<Pc> pcs) {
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

    private void commitSchedule(Schedule target, Schedule draft) {
        if (schedBusy || schedList == null) return;
        List<Schedule> before = copyOf(schedList);
        int at = target == null ? -1 : schedList.indexOf(target);
        if (at >= 0) schedList.set(at, draft);
        else schedList.add(draft);
        sortSchedules();
        saveSchedules(before);
    }

    // ---------------- settings ----------------

    private void showSettings() {
        updStatus = null; updBtn = null; updBar = null; bakOut = null;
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
            Ui.addRow(ag, Ui.row(this, t(R.string.btn_change_box), null, new View.OnClickListener() {
                public void onClick(View v) {
                    new Dlg(MainActivity.this)
                            .setTitle(t(R.string.btn_change_box))
                            .setMessage(t(R.string.change_box_msg))
                            .setNegativeButton(t(R.string.pair_back), null)
                            .setPositiveButton(t(R.string.change_box_go), new android.content.DialogInterface.OnClickListener() {
                                public void onClick(android.content.DialogInterface d, int w) {
                                    prefs.unlinkBox();
                                    boxState = BOX_UNKNOWN;
                                    boxCheckedAt = 0;
                                    linkBox = 0;
                                    for (int i = 0; i < 4; i++) { stepState[i] = 0; stepNote[i] = ""; }
                                    lastResult = "";
                                    lastTitle = "";
                                    pairCode = "";
                                    pairStep = 2;   // straight to "scan the new box's QR code"
                                    screen = SCREEN_HOME;
                                    render();
                                }
                            })
                            .show();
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
                Lang.set(MainActivity.this, Lang.CODES[i]);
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
                        if (Build.VERSION.SDK_INT >= 21) MonitorJob.schedule(MainActivity.this);
                    } else if (Build.VERSION.SDK_INT >= 21) {
                        MonitorJob.cancel(MainActivity.this);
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
                    boolean ok = ShortcutHelper.pin(MainActivity.this);
                    toast(ok ? t(R.string.sc_ok) : t(R.string.sc_unsupported));
                }
            }));
            Ui.add(root, wg, 8);
        }
        return;
        }

        if (pg == SP_UPDATES) {
        // updates: look for a new version and install it over the current one - the account is kept
        LinearLayout up = Ui.group(this);
        LinearLayout upInfo = new LinearLayout(this);
        upInfo.setOrientation(LinearLayout.VERTICAL);
        upInfo.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16));
        upInfo.addView(Ui.tv(this, adv() ? t(R.string.upd_current, Updater.installedName(this), Updater.installedCode(this)) : t(R.string.version_line, Updater.installedName(this)), 16, Ui.text, false));
        updStatus = body("");
        Ui.add(upInfo, updStatus, 4);
        updBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        updBar.setMax(100);
        if (Build.VERSION.SDK_INT >= 21) updBar.setProgressTintList(ColorStateList.valueOf(Ui.accent));
        updBar.setVisibility(View.GONE);
        Ui.add(upInfo, updBar, 10);
        Ui.addRow(up, upInfo);
        updBtn = Ui.tv(this, "", 16, Ui.accent, true);
        updBtn.setGravity(Gravity.CENTER_VERTICAL);
        updBtn.setMinHeight(Ui.dp(this, 64));
        updBtn.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 20), Ui.dp(this, 14));
        Ui.pressable(updBtn);
        updBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                onUpdateButton();
            }
        });
        Ui.addRow(up, updBtn);
        if (Updater.configured(this)) {
            View autoSwitch = Ui.switchRow(this, t(R.string.upd_auto_title), null, prefs.autoUpdate(), new Toggle.OnChange() {
                public void on(boolean v) {
                    prefs.setAutoUpdate(v);
                }
            });
            autoSwitch.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 20), Ui.dp(this, 14));
            Ui.addRow(up, autoSwitch);
        }
        Ui.add(root, up, 8);
        refreshUpdateViews();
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
    private void settingsHub(boolean host, boolean guest) {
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
        Ui.addRow(g, hubRow(t(R.string.sec_account), guest ? t(R.string.guest_label) : t(R.string.account_line, prefs.user()), SP_ACCOUNT));
        Ui.addRow(g, hubRow(t(R.string.sec_mode), null, SP_INTERFACE));
        if (!host) Ui.addRow(g, hubRow(t(R.string.grp_waking), null, SP_WAKING));
        Ui.addRow(g, hubRow(t(R.string.sec_updates), t(R.string.version_line, Updater.installedName(this)), SP_UPDATES));
        if (adv()) Ui.addRow(g, hubRow(t(R.string.adv_title), null, SP_ADVANCED));
        Ui.add(root, g, 16);
        Button out = Ui.button(this, t(R.string.btn_logout), 1);
        out.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmLogout();
            }
        });
        Ui.add(root, out, 24);
    }

    private View hubRow(String title, String sub, final int page) {
        return Ui.row(this, title, sub, new View.OnClickListener() {
            public void onClick(View v) {
                settingsPage = page;
                render();
            }
        });
    }

    /** Last safety step before deleting: the person has to type a word, so a stray tap cannot delete anything. */
    private void askTypeToDelete() {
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
    private void confirmDeleteAccount() {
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

    private void doDeleteAccount() {
        runDelete(null);
    }

    /**
     * Deletes the account. If relogPass is given, the password is first used to sign in again (a fresh login is
     * what the server asks for before it deletes an account), so the user never has to leave this flow.
     */
    private void runDelete(final String relogPass) {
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
                        new Dlg(MainActivity.this)
                                .setTitle(t(R.string.del_fail_title))
                                .setMessage(why)
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private boolean isLoginError(String e) {
        return e != null && (e.contains("PASSWORD") || e.contains("CREDENTIALS") || e.contains("EMAIL") || e.contains("TOO_MANY"));
    }

    /** The server wants a fresh login before deleting: ask for the password here and carry on with the delete. */
    private void askPasswordThenDelete() {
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
    private void confirmLogout() {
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
    private void wipeThisDevice() {
        resetThisDevice(true);
    }

    /** Signs this device out and shows the start page. clearHistory = also empty the wake log (delete account only). */
    private void resetThisDevice(boolean clearHistory) {
        Watchdog.cancel(this);
        if (Build.VERSION.SDK_INT >= 21) MonitorJob.cancel(this);
        stopService(new Intent(this, HostService.class));
        Stealth.setHidden(this, false);
        prefs.logout();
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

    private void showLog() {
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
    private void showActivity() {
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
                    History.clear(MainActivity.this);
                    render();
                }
            });
            Ui.add(root, cl, 12);
        }
    }

    private String dayLabel(long time) {
        if (DateUtils.isToday(time)) return t(R.string.day_today);
        if (DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS)) return t(R.string.day_yesterday);
        return new SimpleDateFormat("MM-dd", Locale.US).format(new Date(time));
    }

    private String kindLabel(String kind) {
        if ("wake".equals(kind)) return t(R.string.hist_k_wake);
        if ("in".equals(kind)) return t(R.string.hist_k_in);
        if ("box".equals(kind)) return t(R.string.hist_k_box);
        if ("pc".equals(kind)) return t(R.string.hist_k_pc);
        if ("sec".equals(kind)) return t(R.string.hist_k_sec);
        if ("sched".equals(kind)) return t(R.string.hist_k_sched);
        return kind;
    }

    private String whenStr(long time) {
        String pat = DateUtils.isToday(time) ? "HH:mm" : "MM-dd HH:mm";
        return new SimpleDateFormat(pat, Locale.US).format(new Date(time));
    }

    private void showTechLog() {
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
                AppLog.clear(MainActivity.this);
                render();
            }
        });
        Ui.add(root, row2(cp, cl), 12);
    }

    // ---------------- test at home ----------------

    /** One row per step: section title, step title, step text, picture. */
    private static final int[][] STEPS = {
        {R.string.g_sec_bios, R.string.g_bios_wol_t, R.string.g_bios_wol_d, GuideArt.BIOS_WOL},
        {R.string.g_sec_bios, R.string.g_bios_erp_t, R.string.g_bios_erp_d, GuideArt.BIOS_ERP},
        {R.string.g_sec_win, R.string.g_win_fast_t, R.string.g_win_fast_d, GuideArt.WIN_FAST},
        {R.string.g_sec_win, R.string.g_win_wake_t, R.string.g_win_wake_d, GuideArt.WIN_WAKE},
        {R.string.g_sec_win, R.string.g_win_magic_t, R.string.g_win_magic_d, GuideArt.WIN_MAGIC},
        {R.string.g_sec_net, R.string.g_net_cable_t, R.string.g_net_cable_d, GuideArt.CABLE},
        {R.string.g_sec_net, R.string.g_net_mac_t, R.string.g_net_mac_d, GuideArt.MAC},
        {R.string.g_sec_net, R.string.g_net_ip_t, R.string.g_net_ip_d, GuideArt.ROUTER},
        {R.string.g_sec_test, R.string.g_test_t, R.string.g_test_d, GuideArt.TEST},
    };

    /**
     * The "Watch a video" button of each step. A plain phrase opens a YouTube search for it;
     * to use your own video, replace the phrase with a full link (https://...).
     */
    private static final String[] VIDEOS = {
        "enable wake on lan in bios",
        "disable ErP EuP bios wake on lan",
        "disable fast startup windows 11",
        "allow this device to wake the computer network adapter",
        "wake on magic packet enabled network adapter advanced",
        "wake on lan ethernet cable not wifi",
        "find mac address ipconfig /all",
        "router DHCP reservation static ip",
        "wake on lan test android",
    };

    private int guideStep = -1;
    private boolean guideList = false;

    private void openGuide() {
        guideStep = -1;
        guideList = false;
        screen = SCREEN_GUIDE;
        render();
    }

    private void openVideo(String v) {
        try {
            String url = v.startsWith("http") ? v
                    : "https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode(v, "UTF-8");
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast(t(R.string.guide_no_browser));
        }
    }

    /** The setup guide: one step per page, with a picture, short text and a video button. */
    private void showGuide() {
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
    private void showGuideList(int done) {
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
    private void checkBox(boolean force) {
        if (prefs.guest()) return;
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

    private String describeBox(int r) {
        if (r == Waker.PING_ONLINE) return "online";
        if (r == Waker.PING_OFFLINE) return "offline (no answer)";
        if (r == Waker.PING_DENIED) return "online, but it rejected the command (" + Waker.lastDenied + ")";
        return "unknown (this phone has no internet)";
    }

    /** Lets the background monitor know what the screen just learned, so it doesn't repeat an alert. */
    private void rememberBox(int state) {
        if (state == Waker.PING_ONLINE || state == Waker.PING_DENIED) History.box(this, prefs, true);
        else if (state == Waker.PING_OFFLINE) History.box(this, prefs, false);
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

    private void sendWake() {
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
                        lastTitle = o.title;
                        lastResult = o.msg;
                        if (!adv()) simplify(o);
                        // what we just learned about the home box
                        if (prefs.guest()) {
                            refreshBox();
                            return;
                        }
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

    /** Simple mode: replaces the technical result text with one short, plain sentence. */
    private void simplify(Waker.Outcome o) {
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
    private void restartHostService() {
        stopService(new Intent(this, HostService.class));
        ui.postDelayed(new Runnable() {
            public void run() {
                HostService.start(MainActivity.this);
            }
        }, 1200);
    }

    /** Asks the home box to answer through the backup server only. */
    private void testBackup() {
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
    private void resetResult() {
        lastResult = "";
        lastTitle = "";
        for (int i = 0; i < 4; i++) { stepState[i] = 0; stepNote[i] = ""; }
        linkPc = 0;
        linkBox = (boxState == Waker.PING_ONLINE || boxState == Waker.PING_DENIED) ? 2
                : ((boxState == Waker.PING_OFFLINE || boxState == Waker.PING_NO_NET) ? 3 : 0);
    }

    /** Replaces the list on this phone with the one saved on the home box. */
    private void fetchPcsFromHost() {
        if (prefs.guest()) return;
        final Context app = getApplicationContext();
        fetching = true;
        render();
        new Thread(new Runnable() {
            public void run() {
                final String list = Waker.fetchPcs(app, prefs);
                ui.post(new Runnable() {
                    public void run() {
                        fetching = false;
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

    private void showAccount() {
        header(t(R.string.acct_sec), null, true, false);
        accountCard(true);
    }

    // ======================================================================================================
    // Manage account: password, email, username, nickname, mobile number, Google
    // ======================================================================================================

    private Fb.Info profInfo = null;
    private boolean profLoading = false;
    private boolean profTried = false;   // the sign-in methods were asked for once (do not ask again and again when offline)

    private interface IdTokenCb {
        void got(String idToken);
    }

    /** Runs on a background thread; returns null when it worked, or an error code. */
    private interface Job {
        String run(Context app, String[] v);
    }

    private void openProfile() {
        profInfo = null;
        profTried = false;
        screen = SCREEN_PROFILE;
        render();
    }

    private void showProfile() {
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
    private void formDialog(String title, String msg, String[] hints, boolean[] secret, String[] initial,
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
                                            new Dlg(MainActivity.this)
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
    private Button forgotButton() {
        Button b = Ui.button(this, t(R.string.acct_forgot), 1);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sendReset(prefs.fbEmail());
            }
        });
        return b;
    }

    private void sendReset(final String email) {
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
                        new Dlg(MainActivity.this)
                                .setMessage(t(R.string.acct_reset_sent, email))
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private void askNick() {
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

    private void askPhone() {
        final String lang = Lang.code(this);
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

    private void savePhone(final String n) {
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
    private void pickCountry(final String lang, final int[] pick, final Button target) {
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

    private void askChangePassword() {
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
    private void afterPasswordChanged(Context app, String newPw) {
        String user = prefs.fbUser();
        if (user.length() > 0) Fb.refreshUsername(app, prefs, user, newPw, prefs.fbEmail());
        if (Remember.has(app)) Remember.save(app, Remember.ident(app), newPw);
    }

    /** The account signs in with Google only: after a fresh Google sign-in, it can get a password too. */
    private void askSetPasswordViaGoogle() {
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

    private void askChangeEmail() {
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

    private void askChangeUsername() {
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

    private void askUnlinkGoogle() {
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
    private void linkGoogle() {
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
    private void googleLogin(final boolean inApp, final Button go) {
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
    private void reauthGoogleThen(final Runnable next) {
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
    private void askGoogle(final IdTokenCb cb) {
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
    private void askGoogleByCode(final IdTokenCb cb) {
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

    private void showGoogleDialog(final Fb.DeviceCode dc, final IdTokenCb cb) {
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

    private boolean validEmail(String e) {
        int at = e.indexOf('@');
        return e.length() > 4 && at > 0 && e.indexOf('.', at) > at + 1 && e.indexOf(' ') < 0;
    }

    /** Puts a real email on an account made without one, so the password can be reset later. */
    private void askLinkEmail() {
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
    private void askSetUsername() {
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

    private boolean validUser(String u) {
        return u.matches("[a-z0-9][a-z0-9_.]{2,19}");
    }

    private String acctError(String e) {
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
    private void accountCard(final boolean inApp) {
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

    private void submitAccount(final String ident, final String user, final String pw, final boolean create, final boolean inApp, final Button go, final boolean remember) {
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
    private void onAccountLoaded(Fb.Acct a, boolean inApp, Button go) {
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
        startLogin(Pairing.USER, a.code, false, "", go);
    }

    private void applyAccountPcs(String enc) {
        List<Pc> l = Pc.decode(enc);
        if (l.isEmpty()) return;
        Fb.quiet = true;
        try {
            prefs.savePcs(l);
        } finally {
            Fb.quiet = false;
        }
    }

    /** At start: if the account changed on another phone (new box, new computers), take it over. */
    private void syncFromAccount() {
        if (prefs.guest() || !prefs.fbSignedIn() || !prefs.loggedIn() || !Prefs.MODE_CONTROLLER.equals(prefs.mode())) return;
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                final Fb.Acct a = Fb.pull(app, prefs);
                if (!a.ok) return;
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

    private void loginSync(final String m) {
        final Context app = getApplicationContext();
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
    private void pushPcs() {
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
