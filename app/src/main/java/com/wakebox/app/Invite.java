package com.wakebox.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.util.HashMap;
import java.util.Map;

/**
 * Short-lived pairing invites.
 *
 * The home box has one permanent secret (its 12-character code: the channel name and signing key come from it).
 * That secret is never shown. To add a phone, the box shows a throw-away invite code (also 12 characters) that
 * changes every {@link #LIFETIME_MS} and works only once:
 *
 *   phone -> box   on the invite channel:  JOIN|id|time|signature      (signed with the invite's key)
 *   box   -> phone on the invite channel:  JOINOK|id|<permanent code, encrypted with the invite code>
 *
 * So a photo or a screenshot of the QR code is useless a couple of minutes later, and phones that are already
 * linked are not affected when the invite changes.
 */
public class Invite {
    public static final String USER = "wakebox-invite";
    public static final long LIFETIME_MS = 120000L;

    public static final String WHY_NONET = "nonet";
    public static final String WHY_NOBOX = "nobox";

    // ---------------- phone side ----------------

    /**
     * Tries to join the box that shows this invite code. Returns the box's permanent code (12 characters),
     * or null; why[0] then says WHY_NONET (could not send) or WHY_NOBOX (no valid answer: wrong, used or
     * expired code, or an older box that shows its permanent code).
     */
    public static String join(Context c, Prefs p, String code, String[] why) {
        why[0] = WHY_NOBOX;
        String topic;
        String key;
        try {
            topic = Crypto.topicFor(USER, code);
            key = Crypto.keyFor(USER, code);
        } catch (Exception e) {
            return null;
        }
        String id = Integer.toString((int) (Math.random() * Integer.MAX_VALUE), 36);
        Net.syncTime(c, Rtdb.URL);
        String msg = Auth.sign(key, "JOIN|" + id);
        String server = null;
        String sinceId = "";
        java.util.List<String> order = p.serverOrder();
        for (int i = 0; i < order.size(); i++) {
            Net.Res r = Net.publish(c, order.get(i), topic, msg);
            if (r.ok) {
                server = order.get(i);
                sinceId = r.id;
                break;
            }
        }
        if (server == null) {
            why[0] = WHY_NONET;
            return null;
        }
        String prefix = "JOINOK|" + id + "|";
        String rep = Net.waitForTopic(c, server, topic, sinceId, prefix, 14, 1500);
        if (rep == null) return null;
        String perm = Crypto.openEmail(USER, code, rep.substring(prefix.length()));
        if (perm == null) return null;
        return Pairing.extract(perm);
    }

    // ---------------- box side ----------------

    public static class Session {
        public final String code;
        public final String topic;
        public final String key;
        public final long expires;
        private volatile boolean cancelled = false;
        private final java.util.List<HttpURLConnection> conns = new java.util.ArrayList<HttpURLConnection>();

        Session(String code, String topic, String key, long expires) {
            this.code = code;
            this.topic = topic;
            this.key = key;
            this.expires = expires;
        }

        void track(HttpURLConnection c) {
            synchronized (conns) {
                conns.add(c);
            }
        }

        void closeAll() {
            synchronized (conns) {
                for (int i = 0; i < conns.size(); i++) {
                    try {
                        conns.get(i).disconnect();
                    } catch (Exception e) {
                        // ignore
                    }
                }
                conns.clear();
            }
        }

        /** Stops waiting for this invite (blocking network call: do not run it on the main thread). */
        public void cancel() {
            cancelled = true;
            closeAll();
        }
    }

    public static Session create() throws Exception {
        String code = Pairing.newCode();
        return new Session(code, Crypto.topicFor(USER, code), Crypto.keyFor(USER, code),
                System.currentTimeMillis() + LIFETIME_MS);
    }

    /**
     * Waits for a phone to join with this invite, until the invite expires or is cancelled. It keeps ONE open
     * request per server (not repeated polling), so it costs the free ntfy server almost nothing.
     * Answers a valid JOIN with the permanent code and returns true; the caller then retires this invite.
     */
    public static boolean serve(final Context c, final Prefs p, final Session s) {
        final String secret = p.pairCode();
        if (secret.length() != 12) return false;
        final java.util.concurrent.atomic.AtomicBoolean joined = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.List<String> order = p.serverOrder();
        Thread[] ts = new Thread[order.size()];
        for (int i = 0; i < ts.length; i++) {
            final String srv = order.get(i);
            ts[i] = new Thread(new Runnable() {
                public void run() {
                    serveOn(c, s, srv, secret, joined);
                }
            });
            ts[i].start();
        }
        for (int i = 0; i < ts.length; i++) {
            try {
                ts[i].join();
            } catch (InterruptedException e) {
                // ignore
            }
        }
        for (String srv : order) {
            if (Rtdb.is(srv)) Rtdb.deleteLater(c, srv, s.topic);
        }
        return joined.get();
    }

    private static void serveOn(Context c, Session s, String srv, String secret, java.util.concurrent.atomic.AtomicBoolean joined) {
        HttpURLConnection con = null;
        try {
            long left = s.expires - System.currentTimeMillis();
            if (left <= 0 || s.cancelled) return;
            con = Net.listenOpen(c, srv, s.topic, "all", false);
            con.setConnectTimeout(8000);
            con.setReadTimeout((int) left + 2000);
            s.track(con);
            BufferedReader r = Net.listenRead(con, srv, "all", false);
            String line;
            while (!s.cancelled && !joined.get() && System.currentTimeMillis() < s.expires && (line = r.readLine()) != null) {
                JSONObject o;
                try {
                    o = new JSONObject(line);
                } catch (Exception e) {
                    continue;
                }
                if (!"message".equals(o.optString("event"))) continue;
                String m = o.optString("message");
                if (!m.startsWith("JOIN|")) continue;
                if (Auth.verify(s.key, m, o.optLong("time")) != Auth.OK) continue;
                String[] parts = m.split("\\|");
                if (parts.length < 2) continue;
                String blob = Crypto.sealEmail(USER, s.code, secret);
                Net.Res pr = Net.publish(c, srv, s.topic, "JOINOK|" + parts[1] + "|" + blob);
                if (pr.ok) {
                    joined.set(true);
                    AppLog.add(c, "a phone joined with an invite code");
                    s.closeAll();   // also ends the wait on the other server
                    return;
                }
            }
        } catch (Exception e) {
            // the caller starts a new wait
        } finally {
            if (con != null) con.disconnect();
        }
    }
}
