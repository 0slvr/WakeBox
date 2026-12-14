package com.wakebox.app;

import android.content.Context;

import java.util.Locale;

/** Everything the phone says to the home box (wake, ping, fetch MAC, save MAC) and how it understands the replies. */
public class Waker {

    // why a wake attempt ended the way it did
    public static final int R_OK = 0;
    public static final int R_NO_MAC = 1;
    public static final int R_PHONE_NET = 2;     // this phone could not reach the server
    public static final int R_SERVER = 3;        // the server answered with an error
    public static final int R_BOX_NO_REPLY = 4;  // the message went out but the home box did not answer
    public static final int R_BAD_MAC = 5;       // the home box says the MAC is invalid
    public static final int R_SEND_FAIL = 6;     // the home box could not send the wake packets
    public static final int R_PC_DOWN = 7;       // signal sent, but the PC did not show up on the network

    public static class Outcome {
        public boolean ok;
        public int reason = R_OK;
        public String title = "";
        public String msg = "";
        /** Link states for the chain view: 0 idle, 1 working, 2 ok, 3 failed. */
        public int linkBox = 0;   // phone -> home box (internet)
        public int linkPc = 0;    // home box -> PC (home network)
        /** Same states for the three steps shown as a checklist. */
        public int stepNet = 0;   // phone reached the server
        public int stepBox = 0;   // home box answered
        public int stepSend = 0;  // home box sent the wake signal
        public int stepPc = 0;    // the PC really started (needs the PC IP address)
        public String noteNet = "", noteBox = "", noteSend = "", notePc = "";
        public long ms;           // how long the home box took to answer
    }

    /** Called (from the worker thread) every time something in the Outcome changes. */
    public interface Progress {
        void update(Outcome o);
    }

    private static void push(Progress pr, Outcome o) {
        if (pr != null) pr.update(o);
    }

    private static String newId() {
        return Integer.toString((int) (Math.random() * Integer.MAX_VALUE), 36);
    }

    public static String secs(long ms) {
        return String.format(Locale.US, "%.1f", ms / 1000.0);
    }

    /** Quick version (widget / shortcut): returns as soon as the home box has sent the signal. */
    public static Outcome wake(Context c, Prefs p) {
        return wake(c, p, null, false);
    }

    /** Full version for the app screen: also waits for the home box to confirm the PC started (up to ~100 s more). */
    public static Outcome wake(Context c, Prefs p, Progress pr) {
        return wake(c, p, pr, true);
    }

    /** Send the wake command and wait for the home box to confirm. Blocking (up to ~15 s, or ~2 min with waitPc). */
    private static Outcome wake(Context c, Prefs p, Progress pr, boolean waitPc) {
        Outcome o = new Outcome();
        String mac = p.mac();
        if (mac.length() == 0) {
            o.reason = R_NO_MAC;
            o.title = Lang.str(c, R.string.title_no_mac);
            o.msg = Lang.str(c, R.string.res_no_mac);
            return o;
        }
        String id = newId();
        o.stepNet = 1;
        o.linkBox = 1;
        push(pr, o);
        long t0 = System.currentTimeMillis();
        String ip = NetTest.isIp(p.pcIp()) ? p.pcIp() : "";
        Net.Res r = Net.publish(c, p.server(), p.topic(), "WAKE|" + mac + "|" + id + "|" + ip);
        if (!r.ok) {
            AppLog.add(c, "wake " + id + ": send failed - " + r.reasonEn());
            o.stepNet = 3;
            o.linkBox = 3;
            o.noteNet = r.reason(c);
            if (r.code > 0) {
                o.reason = R_SERVER;
                o.title = Lang.str(c, R.string.title_server);
                o.msg = Lang.str(c, R.string.res_server, r.reason(c));
            } else {
                o.reason = R_PHONE_NET;
                o.title = Lang.str(c, R.string.title_phone_net);
                o.msg = Lang.str(c, R.string.res_phone_net, r.reason(c));
            }
            push(pr, o);
            return o;
        }
        AppLog.add(c, "wake " + id + ": reached the server, waiting for the home box...");
        o.stepNet = 2;
        o.stepBox = 1;
        push(pr, o);
        String rep = Net.waitFor(c, p, r.id, "ACK|" + id + "|", 15);
        if (rep == null) {
            AppLog.add(c, "wake " + id + ": the home box did not answer within 15 s");
            o.stepBox = 3;
            o.linkBox = 3;
            o.reason = R_BOX_NO_REPLY;
            o.noteBox = Lang.str(c, R.string.step_box_none);
            o.title = Lang.str(c, R.string.title_box_off);
            o.msg = Lang.str(c, R.string.res_no_reply);
            push(pr, o);
            return o;
        }
        o.ms = System.currentTimeMillis() - t0;
        o.stepBox = 2;
        o.linkBox = 2;
        o.noteBox = Lang.str(c, R.string.step_box_ok, secs(o.ms));
        o.stepSend = 1;
        push(pr, o);

        String[] a = rep.split("\\|");
        int sent = 0;
        try {
            sent = Integer.parseInt(a[2]);
        } catch (Exception e) {
            // stays 0
        }
        boolean badMac = a.length >= 4 && "badmac".equals(a[3]);
        boolean willCheck = a.length >= 5 && "chk".equals(a[4]);   // new home boxes also watch the PC
        if (sent > 0) {
            AppLog.add(c, "wake " + id + ": home box sent " + sent + " packets");
            o.ok = true;
            o.reason = R_OK;
            o.stepSend = 2;
            o.noteSend = Lang.str(c, R.string.step_send_ok, sent);
            if (willCheck && waitPc) {
                o.linkPc = 1;
                o.stepPc = 1;
                o.notePc = Lang.str(c, R.string.step_pc_wait);
                push(pr, o);
                String pc = Net.waitFor(c, p, r.id, "PC|" + id + "|", 100, 4000);
                String[] b = pc == null ? new String[0] : pc.split("\\|");
                String kind = b.length >= 3 ? b[2] : "";
                if ("up".equals(kind)) {
                    String secsUp = b.length >= 4 ? b[3] : "?";
                    AppLog.add(c, "wake " + id + ": the PC started after " + secsUp + " s");
                    o.stepPc = 2;
                    o.linkPc = 2;
                    o.notePc = Lang.str(c, R.string.step_pc_up, secsUp);
                    o.title = Lang.str(c, R.string.title_pc_up);
                    o.msg = Lang.str(c, R.string.res_pc_up);
                } else if ("already".equals(kind)) {
                    AppLog.add(c, "wake " + id + ": the PC was already on");
                    o.stepPc = 2;
                    o.linkPc = 2;
                    o.notePc = Lang.str(c, R.string.step_pc_already);
                    o.title = Lang.str(c, R.string.title_pc_already);
                    o.msg = Lang.str(c, R.string.res_pc_already);
                } else {
                    AppLog.add(c, "wake " + id + ": the PC did not show up (" + (pc == null ? "no report" : pc) + ")");
                    o.reason = R_PC_DOWN;
                    o.stepPc = 3;
                    o.linkPc = 3;
                    o.notePc = Lang.str(c, R.string.step_pc_down);
                    o.title = Lang.str(c, R.string.title_pc_down);
                    o.msg = Lang.str(c, R.string.res_pc_down);
                }
            } else {
                o.linkPc = 2;
                if (!willCheck) o.notePc = Lang.str(c, R.string.step_pc_noip);
                o.title = Lang.str(c, R.string.title_ok);
                o.msg = Lang.str(c, R.string.res_ok);
            }
        } else if (badMac) {
            AppLog.add(c, "wake " + id + ": home box says the MAC is invalid (" + rep + ")");
            o.stepSend = 3;
            o.linkPc = 3;
            o.reason = R_BAD_MAC;
            o.noteSend = Lang.str(c, R.string.step_send_badmac);
            o.title = Lang.str(c, R.string.title_bad_mac);
            o.msg = Lang.str(c, R.string.res_bad_mac);
        } else {
            AppLog.add(c, "wake " + id + ": home box could not send the signal (" + rep + ")");
            o.stepSend = 3;
            o.linkPc = 3;
            o.reason = R_SEND_FAIL;
            o.noteSend = Lang.str(c, R.string.step_send_fail);
            o.title = Lang.str(c, R.string.title_send_fail);
            o.msg = Lang.str(c, R.string.res_send_fail);
        }
        push(pr, o);
        return o;
    }

    /** Results of {@link #ping}. */
    public static final int PING_ONLINE = 2;   // the home box answered
    public static final int PING_OFFLINE = 3;  // the message went out, but the home box did not answer
    public static final int PING_NO_NET = 4;   // the phone itself could not reach the server

    /** How long the last successful ping took, in milliseconds. */
    public static volatile long lastPingMs = 0;

    /**
     * Ask the home box "are you there?" and wait for its answer.
     * Tells apart "the box is off" from "this phone has no internet". Blocking (up to ~8 s).
     */
    public static int ping(Context c, Prefs p) {
        String id = newId();
        long t0 = System.currentTimeMillis();
        Net.Res r = Net.publish(c, p.server(), p.topic(), "PING|" + id);
        if (!r.ok) return PING_NO_NET;
        String rep = Net.waitFor(c, p, r.id, "PONG|" + id + "|", 8);
        if (rep == null) return PING_OFFLINE;
        lastPingMs = System.currentTimeMillis() - t0;
        return PING_ONLINE;
    }

    /** Ask the home box which MAC is saved for this account. Returns the MAC, or null. Blocking. */
    public static String fetchMac(Context c, Prefs p) {
        String id = newId();
        Net.Res r = Net.publish(c, p.server(), p.topic(), "GETMAC|" + id);
        if (!r.ok) {
            AppLog.add(c, "fetch MAC: failed - " + r.reasonEn());
            return null;
        }
        String rep = Net.waitFor(c, p, r.id, "MAC|" + id + "|", 12);
        if (rep == null) {
            AppLog.add(c, "fetch MAC: the home box did not answer");
            return null;
        }
        String[] a = rep.split("\\|");
        if (a.length < 3) return null;
        String m = Wol.normalize(a[2]);
        AppLog.add(c, m != null ? "fetch MAC: loaded from the account" : "fetch MAC: no MAC saved in the account yet");
        return m;
    }

    /** Save the MAC on the home box so any phone with the same account can fetch it. Blocking. */
    public static Outcome linkMac(Context c, Prefs p, String mac) {
        Outcome o = new Outcome();
        String id = newId();
        Net.Res r = Net.publish(c, p.server(), p.topic(), "SETMAC|" + mac + "|" + id);
        if (!r.ok) {
            AppLog.add(c, "link MAC: failed - " + r.reasonEn());
            return o;
        }
        String rep = Net.waitFor(c, p, r.id, "ACK|" + id + "|", 12);
        o.ok = rep != null && rep.endsWith("|set");
        AppLog.add(c, o.ok ? "link MAC: saved on the home box" : "link MAC: the home box did not answer");
        return o;
    }
}
