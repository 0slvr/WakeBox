package com.wakebox.app;

import android.content.Context;

/** Everything the phone says to the home box (wake, fetch MAC, save MAC) and how it understands the replies. */
public class Waker {

    public static class Outcome {
        public boolean ok;
        public String msg = "";
        /** Link states for the chain view: 0 idle, 1 working, 2 ok, 3 failed. */
        public int linkBox = 0;   // phone -> home box (internet)
        public int linkPc = 0;    // home box -> PC (home network)
    }

    private static String newId() {
        return Integer.toString((int) (Math.random() * Integer.MAX_VALUE), 36);
    }

    /** Send the wake command and wait for the home box to confirm. Blocking (up to ~15 s). */
    public static Outcome wake(Context c, Prefs p) {
        Outcome o = new Outcome();
        String mac = p.mac();
        if (mac.length() == 0) {
            o.msg = Lang.str(c, R.string.res_no_mac);
            return o;
        }
        String id = newId();
        Net.Res r = Net.publish(c, p.server(), p.topic(), "WAKE|" + mac + "|" + id);
        if (!r.ok) {
            AppLog.add(c, "wake " + id + ": send failed - " + r.reasonEn());
            o.linkBox = 3;
            o.msg = Lang.str(c, R.string.res_publish_fail, r.reason(c));
            return o;
        }
        AppLog.add(c, "wake " + id + ": reached the server, waiting for the home box...");
        String rep = Net.waitFor(c, p, r.id, "ACK|" + id + "|", 15);
        if (rep == null) {
            AppLog.add(c, "wake " + id + ": the home box did not answer within 15 s");
            o.linkBox = 3;
            o.msg = Lang.str(c, R.string.res_no_reply);
            return o;
        }
        String[] a = rep.split("\\|");
        int sent = 0;
        try {
            sent = Integer.parseInt(a[2]);
        } catch (Exception e) {
            // stays 0
        }
        o.linkBox = 2;
        if (sent > 0) {
            AppLog.add(c, "wake " + id + ": home box sent " + sent + " packets");
            o.ok = true;
            o.linkPc = 2;
            o.msg = Lang.str(c, R.string.res_ok);
        } else {
            AppLog.add(c, "wake " + id + ": home box could not send the signal (" + rep + ")");
            o.linkPc = 3;
            o.msg = Lang.str(c, R.string.res_send_fail);
        }
        return o;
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
