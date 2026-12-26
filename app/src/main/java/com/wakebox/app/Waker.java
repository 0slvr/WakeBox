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
    public static final int R_AUTH = 8;          // the home box rejected the security signature
    public static final int R_TIME = 9;          // the home box rejected the command: this phone's clock is wrong

    public static final int R_LINK_LOST = 10;    // the phone lost the home network while waiting (Wi-Fi/router off: usually a power cut)
    public static final int R_BOX_LOST = 11;     // the home box stopped answering while waiting (power or internet cut at home)

    /** Set by ping(): the home box says its charger has no power. */
    private static volatile boolean boxNoPower = false;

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

    /** Publishes a command, signed with the key from the password. */
    private static Net.Res send(Context c, Prefs p, String body) {
        Net.syncTime(c, p.server());
        return Net.send(c, p, Auth.sign(p.key(), body));
    }

    /** Shows "Waiting for the PC... 45 s" every second without using the network, so the screen never looks frozen. */
    private static class Ticker implements Runnable {
        private final Context c;
        private final Outcome o;
        private final Progress pr;
        private final long t0;
        private final String ip;
        private final Thread t = new Thread(this);

        Ticker(Context c, Outcome o, Progress pr, long t0, String ip) {
            this.ip = ip;
            this.c = c;
            this.o = o;
            this.pr = pr;
            this.t0 = t0;
            if (pr != null) t.start();
        }

        public void run() {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
                o.notePc = BootWatch.note(c, ip, (System.currentTimeMillis() - t0) / 1000);
                push(pr, o);
            }
        }

        void stop() {
            t.interrupt();
            try {
                t.join(500);
            } catch (InterruptedException e) {
                // ignore
            }
        }
    }

    private static volatile int stopGen;

    /** "Stop waiting": ends the wait loops. */
    public static void cancel() {
        stopGen++;
    }

    private static void tell(final Context c, final int text) {
        History.add(c, "pc", History.FAIL, "", Lang.str(c, text));
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            public void run() {
                android.widget.Toast.makeText(c, Lang.str(c, text), android.widget.Toast.LENGTH_LONG).show();
            }
        });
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

    /** Name of this phone as shown in the home box's activity list (no separators). */
    public static String deviceName() {
        String m = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL;
        m = m.replaceAll("[|\\t\\r\\n]", " ").trim();
        if (m.length() > 30) m = m.substring(0, 30);
        return m.length() == 0 ? "phone" : m;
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
    /** For the widget, shortcut and tile: report once the signal is sent, without watching the PC start. */
    public static Outcome wakeQuick(Context c, Prefs p) {
        return wake(c, p, null, false);
    }

    /** Sends the wake signal to every computer of the box in use, without waiting. Returns how many went out. */
    static int wakeAll(Context c, Prefs p) {
        int sent = 0;
        for (Pc pc : p.pcs()) {
            boolean ok = false;
            if (p.guest() || (NetTest.isIp(pc.ip) && Discover.sameLan(pc.ip))) ok = Wol.send(pc.mac).sent > 0;
            if (!p.guest()) {
                String ip = NetTest.isIp(pc.ip) ? pc.ip : "";
                ok |= send(c, p, "WAKE|" + pc.mac + "|" + newId() + "|" + ip + "|" + deviceName()).ok;
            }
            if (ok) sent++;
            History.add(c, "wake", ok ? History.OK : History.FAIL, deviceName(), pc.name);
        }
        return sent;
    }

    private static Outcome wake(Context c, Prefs p, Progress pr, boolean waitPc) {
        String who = p.pcCount() > 1 ? p.pcName() + ": " : "";   // which computer, when there are several
        Outcome o = wakeRun(c, p, pr, waitPc);
        History.add(c, "wake", !o.ok ? History.FAIL : (o.reason == R_PC_DOWN ? History.WARN : History.OK),
                deviceName(), who + o.title);
        return o;
    }

    private static Outcome wakeRun(Context c, Prefs p, Progress pr, boolean waitPc) {
        Outcome o = new Outcome();
        String mac = p.mac();
        if (mac.length() == 0) {
            o.reason = R_NO_MAC;
            o.title = Lang.str(c, R.string.title_no_mac);
            o.msg = Lang.str(c, R.string.res_no_mac);
            return o;
        }
        if (p.guest()) return wakeLocal(c, mac, pr, o);
        if (p.direct()) {
            Outcome d = wakeDirect(c, p, mac, pr, waitPc);
            if (d != null) return d;   // null: not at home, or nothing could be sent - use the home box
        }
        String id = newId();
        o.stepNet = 1;
        o.linkBox = 1;
        push(pr, o);
        long t0 = System.currentTimeMillis();
        String ip = NetTest.isIp(p.pcIp()) ? p.pcIp() : "";
        Net.Res r = send(c, p, "WAKE|" + mac + "|" + id + "|" + ip + "|" + deviceName());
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
        if (!r.server.equals(p.server())) o.noteNet = Lang.str(c, R.string.step_net_backup);
        o.stepBox = 1;
        push(pr, o);
        String rep = Net.waitFor(c, p, r, "ACK|" + id + "|", 15);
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
        boolean authFail = a.length >= 4 && "auth".equals(a[3]);
        boolean timeFail = a.length >= 4 && "time".equals(a[3]);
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
                Ticker tk = new Ticker(c, o, pr, System.currentTimeMillis(), ip);
                String pc = null;
                int lostWhy = 0;   // 1 = the home box stopped answering, 2 = this phone lost its internet
                int miss = 0;
                long w0 = System.currentTimeMillis();
                final int mine = stopGen;
                while (pc == null && System.currentTimeMillis() - w0 < 440000L) {
                    pc = Net.waitFor(c, p, r, "PC|" + id + "|", 30, 4000);
                    if (pc != null || stopGen != mine) break;
                    // 30 s without news: is the home box (and this phone) still reachable? A power cut would explain the silence
                    int st = ping(c, p);
                    if (st == PING_OFFLINE || st == PING_NO_NET) {
                        if (++miss >= 2) {
                            lostWhy = st == PING_OFFLINE ? 1 : 2;
                            break;
                        }
                    } else {
                        miss = 0;
                    }
                }
                tk.stop();
                if (stopGen != mine) return o;
                if (pc != null && pc.contains("|up|")) {
                    final Context app = c.getApplicationContext();
                    final Prefs fp = p;
                    final Net.Res sent0 = r;
                    final String px = "PX|" + id + "|";
                    new Thread(new Runnable() {
                        public void run() {
                            String m = Net.waitFor(app, fp, sent0, px, 320, 5000);
                            if (m != null) tell(app, m.endsWith("|cut") ? R.string.died_cut : R.string.died_off);
                        }
                    }).start();
                }
                String[] b = pc == null ? new String[0] : pc.split("\\|");
                String kind = b.length >= 3 ? b[2] : "";
                if (lostWhy != 0) {
                    AppLog.add(c, "wake " + id + ": " + (lostWhy == 1 ? "the home box stopped answering" : "this phone lost its internet") + " while waiting for the PC");
                    o.stepPc = 3;
                    o.linkPc = 3;
                    o.notePc = Lang.str(c, R.string.step_pc_lost);
                    if (lostWhy == 1) {
                        o.reason = R_BOX_LOST;
                        o.title = Lang.str(c, R.string.title_box_lost);
                        o.msg = Lang.str(c, R.string.res_box_lost);
                    } else {
                        o.reason = R_PHONE_NET;
                        o.title = Lang.str(c, R.string.title_phone_net);
                        o.msg = Lang.str(c, R.string.res_phone_net, lastFail);
                    }
                } else if ("cut".equals(kind)) {
                    o.reason = R_LINK_LOST;
                    o.stepPc = 3;
                    o.linkPc = 3;
                    o.notePc = Lang.str(c, R.string.step_pc_lost);
                    o.title = Lang.str(c, R.string.title_cut);
                    o.msg = Lang.str(c, R.string.res_cut);
                } else if ("up".equals(kind)) {
                    if (b.length >= 4 && ip.length() > 0) {
                        try {
                            BootWatch.record(c, ip, Integer.parseInt(b[3]));
                        } catch (NumberFormatException e) {
                            // not a number
                        }
                    }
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
        } else if (authFail || timeFail) {
            AppLog.add(c, "wake " + id + ": the home box rejected the command (" + a[3] + ")");
            o.stepSend = 3;
            o.linkPc = 3;
            o.reason = authFail ? R_AUTH : R_TIME;
            o.noteSend = Lang.str(c, authFail ? R.string.step_send_auth : R.string.step_send_time);
            o.title = Lang.str(c, authFail ? R.string.title_auth : R.string.title_time);
            o.msg = Lang.str(c, authFail ? R.string.res_auth : R.string.res_time);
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

    /**
     * At home: the phone is on the same network as the computer, so it sends the wake packet itself.
     * Faster than going through the internet and the home box, and it works when the internet is down.
     * Returns null when this does not apply, so the normal way is used instead.
     */
    private static Outcome wakeDirect(Context c, Prefs p, String mac, Progress pr, boolean waitPc) {
        String ip = p.pcIp();
        if (!Discover.sameLan(ip)) return null;
        Outcome d = new Outcome();
        d.stepNet = 2;
        d.noteNet = Lang.str(c, R.string.step_direct_net);
        d.stepBox = 2;
        d.noteBox = Lang.str(c, R.string.step_direct_box);
        d.linkBox = 2;
        d.stepSend = 1;
        push(pr, d);
        boolean already = waitPc && Discover.aliveFast(ip);
        Wol.Result w;
        try {
            w = Wol.send(mac);
        } catch (Exception e) {
            w = new Wol.Result();
        }
        if (w.sent == 0) {
            AppLog.add(c, "direct wake: nothing could be sent, using the home box");
            return null;
        }
        AppLog.add(c, "direct wake: sent " + w.sent + " packets (" + w.list + ")");
        d.ok = true;
        d.stepSend = 2;
        d.noteSend = Lang.str(c, R.string.step_send_ok, w.sent);
        if (already) {
            d.linkPc = 2;
            d.stepPc = 2;
            d.notePc = Lang.str(c, R.string.step_pc_already);
            d.title = Lang.str(c, R.string.title_pc_already);
            d.msg = Lang.str(c, R.string.res_pc_already);
        } else if (waitPc) {
            d.linkPc = 1;
            d.stepPc = 1;
            d.notePc = Lang.str(c, R.string.step_pc_wait);
            push(pr, d);
            final int mine = stopGen;
            // the home box watches the same boot: it can see a power cut that this phone cannot
            final boolean[] boxCut = new boolean[1];
            final Context fc = c;
            final Prefs fp = p;
            final String did = newId();
            final String line = "WAKE|" + mac + "|" + did + "|" + ip + "|" + deviceName();
            new Thread(new Runnable() {
                public void run() {
                    Net.Res br = send(fc, fp, line);
                    if (!br.ok) return;
                    String m = Net.waitFor(fc, fp, br, "PC|" + did + "|", 300, 4000);
                    boxCut[0] = m != null && m.endsWith("|cut");
                }
            }).start();
            long t0 = System.currentTimeMillis();
            boolean up = false;
            boolean lost = false;
            boolean cut = false;
            long asked = t0;
            boxNoPower = false;
            int resent = 0;
            int away = 0;
            while (System.currentTimeMillis() - t0 < BootWatch.limit(c, ip) * 1000L) {
                try {
                    Thread.sleep(2500);
                } catch (InterruptedException e) {
                    break;
                }
                if (Discover.aliveFast(ip)) {
                    up = true;
                    break;
                }
                long el = (System.currentTimeMillis() - t0) / 1000;
                // the phone left the home network: the Wi-Fi or router stopped (usually a power cut)
                if (Discover.sameLan(ip)) away = 0;
                else if (++away >= 2) {
                    lost = true;
                    break;
                }
                if (stopGen != mine) return d;
                if (boxCut[0]) {
                    cut = true;
                    break;
                }
                // right after a power cut the network card may not be ready for the first packets: send again
                if (resent == 0 && el >= 100) {
                    resent++;
                    try {
                        Wol.send(mac, 2);
                    } catch (Exception e) {
                        // ignore
                    }
                    AppLog.add(c, "direct wake: the PC is not up after " + el + " s, sent the signal again");
                }
                d.notePc = BootWatch.note(c, ip, el);
                push(pr, d);
            }
            if (up) {
                BootWatch.record(c, ip, (int) ((System.currentTimeMillis() - t0) / 1000));
                final Context app = c.getApplicationContext();
                final String pcIp = ip;
                new Thread(new Runnable() {
                    public void run() {
                        long upAt = System.currentTimeMillis();
                        int miss = 0;
                        while (miss < 3 && System.currentTimeMillis() - upAt < 300000L) {
                            try {
                                Thread.sleep(5000);
                            } catch (InterruptedException e) {
                                return;
                            }
                            if (!Discover.sameLan(pcIp)) return;
                            miss = Discover.aliveFast(pcIp) ? 0 : miss + 1;
                        }
                        if (miss >= 3) tell(app, R.string.died_off);
                    }
                }).start();
            }
            if (cut) {
                d.reason = R_LINK_LOST;
                d.stepPc = 3;
                d.linkPc = 3;
                d.notePc = Lang.str(c, R.string.step_pc_lost);
                d.title = Lang.str(c, R.string.title_cut);
                d.msg = Lang.str(c, R.string.res_cut);
            } else if (lost) {
                AppLog.add(c, "direct wake: the home network went away while waiting (power cut?)");
                d.reason = R_LINK_LOST;
                d.stepPc = 3;
                d.linkPc = 3;
                d.notePc = Lang.str(c, R.string.step_pc_lost);
                d.title = Lang.str(c, R.string.title_lost_net);
                d.msg = Lang.str(c, R.string.res_lost_net);
            } else if (up) {
                String secsUp = Long.toString((System.currentTimeMillis() - t0) / 1000);
                AppLog.add(c, "direct wake: the PC started after " + secsUp + " s");
                d.stepPc = 2;
                d.linkPc = 2;
                d.notePc = Lang.str(c, R.string.step_pc_up, secsUp);
                d.title = Lang.str(c, R.string.title_pc_up);
                d.msg = Lang.str(c, R.string.res_pc_up);
            } else {
                AppLog.add(c, "direct wake: the PC did not show up");
                d.reason = R_PC_DOWN;
                d.stepPc = 3;
                d.linkPc = 3;
                d.notePc = Lang.str(c, R.string.step_pc_down);
                d.title = Lang.str(c, R.string.title_pc_down);
                d.msg = Lang.str(c, R.string.res_pc_down);
            }
        } else {
            d.linkPc = 2;
            d.title = Lang.str(c, R.string.title_ok);
            d.msg = Lang.str(c, R.string.res_ok);
        }
        push(pr, d);
        return d;
    }

    /**
     * Asks the home box which of these computers are on right now (it checks them on the home network).
     * Returns MAC -> 1 (on) / 2 (off); computers the box cannot check are left out. Null if the box did not answer.
     */
    public static java.util.Map<String, Integer> pcStatus(Context c, Prefs p, java.util.List<Pc> list) {
        java.util.HashMap<String, Integer> out = new java.util.HashMap<String, Integer>();
        if (list.isEmpty()) return out;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (sb.length() > 0) sb.append(',');
            sb.append(list.get(i).mac.replace(":", ""));
        }
        String id = newId();
        Net.Res r = send(c, p, "PCST|" + id + "|" + sb);
        if (!r.ok) return null;
        String rep = Net.waitFor(c, p, r, "ST|" + id + "|", 15);
        if (rep == null) {
            AppLog.add(c, "computer status: the home box did not answer");
            return null;
        }
        String[] a = rep.split("\\|");
        if (a.length < 3 || a[2].startsWith("!")) return null;
        String[] items = a[2].split(";");
        for (int i = 0; i < items.length; i++) {
            String[] kv = items[i].split("=");
            if (kv.length != 2) continue;
            String m = Wol.normalize(kv[0]);
            if (m == null) continue;
            if ("1".equals(kv[1])) out.put(m, Integer.valueOf(1));
            else if ("0".equals(kv[1])) out.put(m, Integer.valueOf(2));
        }
        return out;
    }

    /** Guest mode: no home box, the phone itself sends the magic packet on the network it is connected to. */
    private static Outcome wakeLocal(Context c, String mac, Progress pr, Outcome o) {
        o.stepNet = 2;
        o.noteNet = Lang.str(c, R.string.step_guest_net);
        o.stepBox = 2;
        o.noteBox = Lang.str(c, R.string.step_guest_box);
        o.linkBox = 2;
        o.stepSend = 1;
        push(pr, o);
        Wol.Result w;
        try {
            w = Wol.send(mac);
        } catch (Exception e) {
            w = new Wol.Result();
        }
        if (w.sent > 0) {
            AppLog.add(c, "guest wake: sent " + w.sent + " packets (" + w.list + ")");
            o.ok = true;
            o.reason = R_OK;
            o.stepSend = 2;
            o.noteSend = Lang.str(c, R.string.step_guest_send, w.sent);
            o.linkPc = 2;
            o.title = Lang.str(c, R.string.title_guest_ok);
            o.msg = Lang.str(c, R.string.res_guest_ok);
        } else {
            AppLog.add(c, "guest wake: nothing could be sent (no network?)");
            o.stepSend = 3;
            o.linkPc = 3;
            o.reason = R_SEND_FAIL;
            o.noteSend = Lang.str(c, R.string.step_send_fail);
            o.title = Lang.str(c, R.string.title_guest_fail);
            o.msg = Lang.str(c, R.string.res_guest_fail);
        }
        push(pr, o);
        return o;
    }

    /** Results of {@link #ping}. */
    public static final int PING_ONLINE = 2;   // the home box answered
    public static final int PING_OFFLINE = 3;  // the message went out, but the home box did not answer
    /** Why the last ping could not even reach the message server (in the user's language). */
    public static volatile String lastFail = "";
    /** True when the last failed ping got an answer from the server (so the phone does have internet). */
    public static volatile boolean serverRefused = false;
    public static final int PING_NO_NET = 4;   // the phone itself could not reach the server
    public static final int PING_DENIED = 5;   // the home box is there, but rejected the security signature

    /** Why the last ping was refused: "auth" or "time". */
    public static volatile String lastDenied = "";

    /** How long the last successful ping took, in milliseconds. */
    public static volatile long lastPingMs = 0;

    /**
     * Ask the home box "are you there?" and wait for its answer.
     * Tells apart "the box is off" from "this phone has no internet". Blocking (up to ~8 s).
     */
    public static int ping(Context c, Prefs p) {
        String id = newId();
        long t0 = System.currentTimeMillis();
        Net.Res r = send(c, p, "PING|" + id);
        if (!r.ok) {
            lastFail = r.reason(c);
            serverRefused = r.code > 0;
            return PING_NO_NET;
        }
        String rep = Net.waitFor(c, p, r, "PONG|" + id + "|", 20);
        if (rep == null) return PING_OFFLINE;
        lastPingMs = System.currentTimeMillis() - t0;
        String[] b = rep.split("\\|");
        boxNoPower = b.length >= 4 && "0".equals(b[3]);
        if (b.length >= 3 && ("auth".equals(b[2]) || "time".equals(b[2]))) {
            lastDenied = b[2];
            return PING_DENIED;
        }
        return PING_ONLINE;
    }

    /** Checks that the home box answers on one specific server (used to test the backup server). */
    public static int pingVia(Context c, Prefs p, String server) {
        String id = newId();
        Net.syncTime(c, server);
        Net.Res r = Net.publish(c, server, p.topic(), Auth.sign(p.key(), "PING|" + id));
        if (!r.ok) return PING_NO_NET;
        r.server = server;
        String rep = Net.waitFor(c, p, r, "PONG|" + id + "|", 10);
        if (rep == null) return PING_OFFLINE;
        String[] b = rep.split("\\|");
        if (b.length >= 3 && ("auth".equals(b[2]) || "time".equals(b[2]))) return PING_DENIED;
        return PING_ONLINE;
    }

    /**
     * Ask the home box for the list of computers saved for this account.
     * Returns the list text (see Pc.decode; "" if none is saved), or null if the box did not answer.
     */
    public static String fetchPcs(Context c, Prefs p) {
        String id = newId();
        Net.Res r = send(c, p, "GETPCS|" + id);
        if (!r.ok) {
            AppLog.add(c, "fetch computers: failed - " + r.reasonEn());
            return null;
        }
        String rep = Net.waitFor(c, p, r, "PCS|" + id + "|", 12);
        if (rep == null) {
            AppLog.add(c, "fetch computers: the home box did not answer");
            return null;
        }
        String[] a = rep.split("\\|");
        if (a.length < 3 || a[2].startsWith("!")) {
            AppLog.add(c, "fetch computers: the home box refused (" + rep + ")");
            return null;
        }
        AppLog.add(c, "fetch computers: loaded from the account");
        return "-".equals(a[2]) ? "" : a[2];
    }

    /** Save the list of computers on the home box so every phone with the same account can load it. Blocking. */
    public static Outcome linkPcs(Context c, Prefs p, String list) {
        Outcome o = new Outcome();
        String id = newId();
        Net.Res r = send(c, p, "SETPCS|" + (list.length() == 0 ? "-" : list) + "|" + id);
        if (!r.ok) {
            AppLog.add(c, "save computers: failed - " + r.reasonEn());
            return o;
        }
        String rep = Net.waitFor(c, p, r, "ACK|" + id + "|", 12);
        o.ok = rep != null && rep.endsWith("|set");
        if (rep != null && (rep.endsWith("|auth") || rep.endsWith("|time"))) o.reason = R_AUTH;
        AppLog.add(c, o.ok ? "save computers: saved on the home box" : "save computers: the home box did not confirm");
        return o;
    }

    /** The schedules saved on the home box (see Schedule.decode) and the box's own clock like "07:42". */
    public static class SchedList {
        public String list = "";
        public String boxTime = "";
    }

    /** Why the last schedule fetch/save failed: R_BOX_NO_REPLY, R_PHONE_NET, R_AUTH or R_TIME (R_OK if it did not). */
    public static volatile int lastSchedFail = R_OK;

    /** Ask the home box for its schedules. Null if it did not answer (see lastSchedFail). Blocking (up to ~12 s). */
    public static SchedList fetchSched(Context c, Prefs p) {
        lastSchedFail = R_OK;
        String id = newId();
        Net.Res r = send(c, p, "GETSCH|" + id);
        if (!r.ok) {
            AppLog.add(c, "fetch schedules: failed - " + r.reasonEn());
            lastSchedFail = R_PHONE_NET;
            return null;
        }
        String rep = Net.waitFor(c, p, r, "SCH|" + id + "|", 12);
        if (rep == null) {
            AppLog.add(c, "fetch schedules: the home box did not answer");
            lastSchedFail = R_BOX_NO_REPLY;
            return null;
        }
        String[] a = rep.split("\\|", -1);
        if (a.length < 3 || a[2].startsWith("!")) {
            AppLog.add(c, "fetch schedules: the home box refused (" + rep + ")");
            lastSchedFail = a.length >= 3 && "!time".equals(a[2]) ? R_TIME : R_AUTH;
            return null;
        }
        SchedList out = new SchedList();
        out.list = "-".equals(a[2]) ? "" : a[2];
        out.boxTime = a.length >= 4 ? a[3] : "";
        AppLog.add(c, "fetch schedules: loaded from the home box");
        return out;
    }

    /** Save the schedules on the home box (replaces what is there). True only when the box confirmed. Blocking. */
    public static boolean saveSched(Context c, Prefs p, String list) {
        lastSchedFail = R_OK;
        String id = newId();
        Net.Res r = send(c, p, "SETSCH|" + (list.length() == 0 ? "-" : list) + "|" + id);
        if (!r.ok) {
            AppLog.add(c, "save schedules: failed - " + r.reasonEn());
            lastSchedFail = R_PHONE_NET;
            return false;
        }
        String rep = Net.waitFor(c, p, r, "ACK|" + id + "|", 12);
        boolean ok = rep != null && rep.endsWith("|set");
        if (rep == null) lastSchedFail = R_BOX_NO_REPLY;
        else if (rep.endsWith("|auth")) lastSchedFail = R_AUTH;
        else if (rep.endsWith("|time")) lastSchedFail = R_TIME;
        else if (!ok) lastSchedFail = R_BOX_NO_REPLY;
        AppLog.add(c, ok ? "save schedules: saved on the home box" : "save schedules: the home box did not confirm");
        return ok;
    }

    /** Ask the home box which MAC is saved for this account. Returns the MAC, or null. Blocking. */
    public static String fetchMac(Context c, Prefs p) {
        String id = newId();
        Net.Res r = send(c, p, "GETMAC|" + id);
        if (!r.ok) {
            AppLog.add(c, "fetch MAC: failed - " + r.reasonEn());
            return null;
        }
        String rep = Net.waitFor(c, p, r, "MAC|" + id + "|", 12);
        if (rep == null) {
            AppLog.add(c, "fetch MAC: the home box did not answer");
            return null;
        }
        String[] a = rep.split("\\|");
        if (a.length < 3) return null;
        if (a[2].startsWith("!")) {
            AppLog.add(c, "fetch MAC: the home box rejected the command (" + a[2].substring(1) + ")");
            return null;
        }
        String m = Wol.normalize(a[2]);
        AppLog.add(c, m != null ? "fetch MAC: loaded from the account" : "fetch MAC: no MAC saved in the account yet");
        return m;
    }

    /** Save the MAC on the home box so any phone with the same account can fetch it. Blocking. */
    public static Outcome linkMac(Context c, Prefs p, String mac) {
        Outcome o = new Outcome();
        String id = newId();
        Net.Res r = send(c, p, "SETMAC|" + mac + "|" + id);
        if (!r.ok) {
            AppLog.add(c, "link MAC: failed - " + r.reasonEn());
            return o;
        }
        String rep = Net.waitFor(c, p, r, "ACK|" + id + "|", 12);
        o.ok = rep != null && rep.endsWith("|set");
        if (rep != null && (rep.endsWith("|auth") || rep.endsWith("|time"))) o.reason = R_AUTH;
        AppLog.add(c, o.ok ? "link MAC: saved on the home box" : "link MAC: the home box did not answer");
        return o;
    }
}
