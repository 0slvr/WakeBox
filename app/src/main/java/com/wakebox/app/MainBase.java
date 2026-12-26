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

/** Shared state of the main screen. The methods are spread over MainPart1.. and MainActivity. */
abstract class MainBase extends Activity {

    static final int SCREEN_PROFILE = 13;   // manage the online account: password, email, username, nickname, phone, Google
    static final int SCREEN_ACCOUNT = 9;   // online account: log in / create (from Settings)
    static final int SCREEN_HOME = 0;
    static final int SCREEN_BOXES = 14;   // phone: homes, boxes and their computers
    static final int SCREEN_LOG = 1;
    TextView bakOut;   // result line of the backup-server test
    final java.util.HashMap<String, Integer> pcUp = new java.util.HashMap<String, Integer>();   // MAC -> 1 on, 2 off
    final java.util.HashMap<String, TextView> pcDots = new java.util.HashMap<String, TextView>();
    long pcUpAt = 0;
    boolean pcUpBusy = false;
    boolean scanning = false;
    int pcEdit = -1;   // computers card: -1 not editing, -2 adding, >= 0 editing that entry
    int logTab = 0;   // 0 = activity list, 1 = technical log
    static final int SCREEN_TEST = 2;
    static final int SCREEN_GUIDE = 11;   // wake-on-LAN setup guide / checklist
    static final int SCREEN_SETTINGS = 3;
    static final int SCREEN_INVITE = 10;   // home box: show a fresh pairing code for a new phone
    static final int SCREEN_SCHEDULE = 12;   // phone: scheduled wakes kept on the home box

    // scheduled wake screen state
    List<Schedule> schedList = null;   // null until loaded from the home box
    String schedBoxTime = "";
    boolean schedBusy = false;         // loading or saving
    boolean schedSaving = false;
    int schedFail = Waker.R_OK;

    Prefs prefs;
    LinearLayout root;
    Handler ui;
    int screen = SCREEN_HOME;
    int lastRendered = SCREEN_HOME;   // the screen shown by the previous render()
    int cameFrom = SCREEN_HOME;

    // home screen state
    boolean fetching = false;
    boolean sending = false;
    String lastResult = "";
    int linkBox = 0;
    int linkPc = 0;
    LinearLayout detailBox;
    TextView guideLink;
    PowerButton power;
    ChainView chain;
    TextView hintView;
    TextView resultView;
    TextView titleView;
    String lastTitle = "";
    // checklist of the last wake attempt: 0 idle, 1 working, 2 ok, 3 failed
    final int[] stepState = new int[4];
    final String[] stepNote = new String[]{"", "", "", ""};
    LinearLayout stepsBox;
    final TextView[] stepIcon = new TextView[4];
    final TextView[] stepNoteView = new TextView[4];
    long boxMs = 0;


    // home box status (controller only)
    static final int BOX_UNKNOWN = 0;
    static final int BOX_CHECKING = 1;
    static final long AUTO_MS = 5 * 60 * 1000L;   // few messages: the free ntfy.sh server allows ~250 per day
    int boxState = BOX_UNKNOWN;       // or Waker.PING_ONLINE / PING_OFFLINE / PING_NO_NET
    long boxCheckedAt = 0;
    TextView boxDot;
    TextView boxText;
    TextView boxSub;
    TextView headSub, retryLink, stopLink;
    int wakeGen;
    // The screen on display. Changing mode, theme or language (or rotating) builds a new one,
    // so background work must report to this one and not to the screen that started it.
    static MainActivity current;

    /** Takes over what the previous screen was in the middle of. */
    void adopt(MainBase old) {
        sending = old.sending;
        wakeGen = old.wakeGen;
        linkBox = old.linkBox;
        linkPc = old.linkPc;
        System.arraycopy(old.stepState, 0, stepState, 0, stepState.length);
        System.arraycopy(old.stepNote, 0, stepNote, 0, stepNote.length);
        lastResult = old.lastResult;
        lastTitle = old.lastTitle;
        boxState = old.boxState;
        boxCheckedAt = old.boxCheckedAt;
        boxMs = old.boxMs;
        pcUp.putAll(old.pcUp);
        pcUpAt = old.pcUpAt;
        scanning = old.scanning;
        pcEdit = old.pcEdit;
        formKey = old.formKey;
        formName = old.formName;
        formMac = old.formMac;
        formIp = old.formIp;
        logTab = old.logTab;
        loginMore = old.loginMore;
        loginEmail = old.loginEmail;
        loginUser = old.loginUser;
        loginPass = old.loginPass;
        loginConfirm = old.loginConfirm;
    }
    View boxCard;
    static final int SP_HUB = 0, SP_ACCOUNT = 1, SP_INTERFACE = 2, SP_WAKING = 3, SP_UPDATES = 4, SP_ADVANCED = 5;
    static int settingsPage = SP_HUB;   // which Settings page is open: the menu or one of its sub-pages
    static int settingsPick = -1;   // page picked in the side menu; 0 = advanced, -1 = none
    final Runnable autoCheck = new Runnable() {
        public void run() {
            if (isControllerHome()) {
                checkBox(false);
                refreshPcStatus(false);   // so a computer that was shut down stops showing as on
            }
            ui.postDelayed(this, AUTO_MS);
        }
    };

    /** On the home Wi-Fi the phone probes the computers itself, so it can look often without sending messages. */
    final Runnable lanCheck = new Runnable() {
        public void run() {
            boolean allNear = isControllerHome();
            if (allNear) {
                List<Pc> l = prefs.pcs();
                for (int i = 0; i < l.size(); i++) {
                    if (!NetTest.isIp(l.get(i).ip) || !Discover.sameLan(l.get(i).ip)) allNear = false;
                }
            }
            if (allNear) refreshPcStatus(true);
            ui.postDelayed(this, 20000L);
        }
    };

    // test screen state
    TextView testOut;
    LinearLayout testBtns;
    Button testStart;
    static final int REQ_SCAN = 4711;
    boolean acctCreate = false;      // account screen: false = log in, true = create
    boolean codeFromAccount = false; // the box code came from the signed-in account: link without waiting for the box
    EditText formName, formMac, formIp;   // the add/edit computer form now on screen
    String formKey = null;                // which form that is, so a redraw keeps what was filled in
    EditText loginEmail, loginUser, loginPass, loginConfirm;   // kept so a redraw does not erase typing
    String pendingPcs = null;        // computer list from the account, applied once the phone is linked
    String scannedCode = null;   // code read from the home box's QR code, waiting to be put in the field
    int pairStep = 0;        // login screen: 0 = choose, 1 = home box, 2 = phone, 4 = account
    String pairCode = "";   // code generated for the home box (12 chars)
    boolean loginMore = false;   // simple mode: the extra start options (account, guest) are unfolded
    // rotating pairing invite shown on the home box
    volatile int inviteGen = 0;
    boolean inviteRunning = false;
    boolean inviteShown = false;
    volatile Invite.Session inviteSession;
    ImageView inviteQr;
    TextView inviteCodeView;
    TextView inviteCount;
    final Runnable inviteTick = new Runnable() {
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
    boolean boxPairing = false;        // the box already listens while its pairing code is still on screen
    boolean boxEarlyStarting = false;

    static boolean batteryAsked = false;

    android.widget.FrameLayout drawer;

    TextView twinLink;       // shown when this box is offline and another one in the same home can do the job

    final BoxPicker.Host boxHost = new BoxPicker.Host() {
        public void pick(String boxId, String mac) {
            if (sending || fetching) return;
            Boxes.switchTo(prefs, boxId);
            List<Pc> l = prefs.pcs();
            for (int i = 0; i < l.size(); i++) if (l.get(i).mac.equals(mac)) prefs.setPcSel(i);
            screen = SCREEN_HOME;
            changed();
        }

        public void addPc(String boxId) {
            if (sending || fetching) return;
            pick(boxId, null);
            pcEdit = -2;
            render();
        }

        public void editPc(String boxId, String mac) {
            if (sending || fetching) return;
            pick(boxId, mac);
            pcEdit = prefs.pcSel();
            render();
        }

        public void add() {
            if (!Boxes.beginAdd(prefs)) return;
            resetBoxView();
            pendingPcs = null;
            pairCode = "";
            pairStep = 2;
            screen = SCREEN_HOME;
            render();
        }

        public void changed() {
            resetBoxView();
            render();
            if (Boxes.activeIsMain(prefs)) Fb.pushAsync(getApplicationContext(), prefs);
            if (prefs.sp().contains("pcdirty")) {   // the list was edited on the phone: tell the box
                prefs.sp().edit().remove("pcdirty").commit();
                pushPcs();
            }
        }

        public void relink(String boxId) {
            if (sending || fetching) return;
            Boxes.switchTo(prefs, boxId);
            prefs.unlinkBox();
            resetBoxView();
            pairCode = "";
            pairStep = 2;
            screen = SCREEN_HOME;
            render();
        }
    };

    LinearLayout simpleGroup;

    // ---------------- test at home ----------------

    /** One row per step: section title, step title, step text, picture. */
    static final int[][] STEPS = {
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
    static final String[] VIDEOS = {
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

    int guideStep = -1;
    boolean guideList = false;

    // ======================================================================================================
    // Manage account: password, email, username, nickname, mobile number, Google
    // ======================================================================================================

    Fb.Info profInfo = null;
    boolean profLoading = false;
    boolean profTried = false;   // the sign-in methods were asked for once (do not ask again and again when offline)

    interface IdTokenCb {
        void got(String idToken);
    }

    /** Runs on a background thread; returns null when it worked, or an error code. */
    interface Job {
        String run(Context app, String[] v);
    }

    boolean firstResume = true;

    // implemented in the parts
    abstract void goBack();
    abstract int backTarget();
    abstract void applyPcStatus(TextView v, Integer s);
    abstract void updatePcDots();
    abstract void refreshPcStatus(boolean force);
    abstract void scanNetwork(EditText nameIn, EditText macIn, EditText ipIn, Button btn);
    abstract void showFound(List<Discover.Found> found);
    abstract boolean isControllerHome();
    abstract void applyBars();
    abstract void render();
    abstract String t(int id, Object... a);
    abstract TextView body(String s);
    abstract void header(String title, String subtitle, boolean back, boolean withSettings);
    abstract LinearLayout row2(View a, View b);
    abstract TextView sectionTitle(String s);
    abstract void openDrawer();
    abstract void closeDrawer();
    abstract void foldSections();
    abstract void addMenuRow(LinearLayout menu, int label, int page);
    abstract void toast(String s);
    abstract void showLogin();
    abstract void startLogin(String u, String pw, boolean host, String m, Button go);
    abstract void finishLogin(boolean host, String m);
    abstract void askLinkAnyway(String u, String pw, String m, Button go);
    abstract LinearLayout passRow(EditText pass, EditText... also);
    abstract void pairChooseCard();
    abstract void addInviteViews(LinearLayout card);
    abstract void drawInvite();
    abstract void startInvites();
    abstract void stopInvites();
    abstract void showInviteScreen();
    abstract void startBoxListening();
    abstract void cancelBoxPairing();
    abstract void pairBoxCard();
    abstract Button copyButton(String shown);
    abstract LinearLayout codeButtons(String shown);
    abstract void pairPhoneCard();
    abstract void verifyPairing();
    abstract int heroColor();
    abstract boolean adv();
    abstract void refreshHero();
    abstract LinearLayout stepRow(int i, int labelRes);
    abstract void applyOutcome(Waker.Outcome o);
    abstract void showHome();
    abstract void resetBoxView();
    abstract void showControllerHome();
    abstract void buildSimplePcs(List<Pc> pcList);
    abstract void showHostHome();
    abstract void addTile();
    abstract void openSchedule();
    abstract void loadSchedules();
    abstract void saveSchedules(List<Schedule> before);
    abstract String schedFailText(int why, int fallback);
    abstract List<Schedule> copyOf(List<Schedule> l);
    abstract void sortSchedules();
    abstract String pcLabel(String mac);
    abstract String daysLabel(int days);
    abstract void showSchedule();
    abstract void scheduleMenu(Schedule s);
    abstract void editSchedule(Schedule target);
    abstract void pickScheduleDays(Schedule target, Schedule draft, List<Pc> pcs);
    abstract void pickSchedulePc(Schedule target, Schedule draft, List<Pc> pcs);
    abstract void commitSchedule(Schedule target, Schedule draft);
    abstract void showSettings();
    abstract void settingsHub(boolean host, boolean guest);
    abstract View hubRow(String title, String sub, int page);
    abstract void askTypeToDelete();
    abstract void confirmDeleteAccount();
    abstract void doDeleteAccount();
    abstract void runDelete(String relogPass);
    abstract boolean isLoginError(String e);
    abstract void askPasswordThenDelete();
    abstract void confirmLogout();
    abstract void wipeThisDevice();
    abstract void resetThisDevice(boolean clearHistory);
    abstract void showLog();
    abstract void showActivity();
    abstract String dayLabel(long time);
    abstract String kindLabel(String kind);
    abstract String whenStr(long time);
    abstract void showTechLog();
    abstract void openGuide();
    abstract void openVideo(String v);
    abstract void showGuide();
    abstract void showGuideList(int done);
    abstract void showTest();
    abstract void checkBox(boolean force);
    abstract String describeBox(int r);
    abstract void rememberBox(int state);
    abstract void refreshBox();
    abstract void sendWake();
    abstract void wakeDone(int gen, Waker.Outcome o);
    abstract void simplify(Waker.Outcome o);
    abstract void restartHostService();
    abstract void testBackup();
    abstract void resetResult();
    abstract void fetchPcsFromHost();
    abstract void showAccount();
    abstract void openProfile();
    abstract void showProfile();
    abstract void formDialog(String title, String msg, String[] hints, boolean[] secret, String[] initial, String okMsg, boolean reloadInfo, Job job);
    abstract Button forgotButton();
    abstract void sendReset(String email);
    abstract void askNick();
    abstract void askPhone();
    abstract void savePhone(String n);
    abstract void pickCountry(String lang, int[] pick, Button target);
    abstract void askChangePassword();
    abstract void afterPasswordChanged(Context app, String newPw);
    abstract void askSetPasswordViaGoogle();
    abstract void askChangeEmail();
    abstract void askChangeUsername();
    abstract void askUnlinkGoogle();
    abstract void linkGoogle();
    abstract void googleLogin(boolean inApp, Button go);
    abstract void reauthGoogleThen(Runnable next);
    abstract void askGoogle(IdTokenCb cb);
    abstract void askGoogleByCode(IdTokenCb cb);
    abstract void showGoogleDialog(Fb.DeviceCode dc, IdTokenCb cb);
    abstract boolean validEmail(String e);
    abstract void askLinkEmail();
    abstract void askSetUsername();
    abstract boolean validUser(String u);
    abstract String acctError(String e);
    abstract void accountCard(boolean inApp);
    abstract void submitAccount(String ident, String user, String pw, boolean create, boolean inApp, Button go, boolean remember);
    abstract void onAccountLoaded(Fb.Acct a, boolean inApp, Button go);
    abstract void applyAccountPcs(String enc);
    abstract void syncFromAccount();
    abstract void loginSync(String m);
    abstract void pushPcs();
    abstract void updateChanged();
    abstract void askNotificationPermission();
    abstract void askBattery();
}
