package com.wakebox.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Runs on the always-on box: listens for commands, sends the Wake-on-LAN packet, and replies to the phone. */
public class HostService extends Service {
    private volatile boolean running = false;
    private volatile boolean legacyLogged = false;
    private volatile long lastReject = 0;
    /** Open listening connections (one per server), so they can all be closed when the service stops. */
    private final java.util.ArrayList<HttpURLConnection> conns = new java.util.ArrayList<HttpURLConnection>();
    /** The server the command being handled arrived on; the reply goes back the same way. */
    private final ThreadLocal<String> srv = new ThreadLocal<String>();

    /** Connection state of one listener. */
    private static class Link {
        volatile boolean connected = false;
        volatile boolean failLogged = false;
    }
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    public static void start(Context c) {
        Intent i = new Intent(c, HostService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Exception e) {
            AppLog.add(c, "could not start the box service (" + e.getClass().getSimpleName() + "): allow it to ignore battery saving");
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wakebox:host");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        } catch (Exception e) {
            // ignore
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wakebox:wifi");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        } catch (Exception e) {
            // ignore
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, buildNotif(Lang.str(this, R.string.notif_ready)));
        Prefs p = new Prefs(this);
        if (!p.loggedIn() || !Prefs.MODE_HOST.equals(p.mode())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Watchdog.schedule(this);
        if (!running) {
            running = true;
            Auth.load(p.seenSigs());
            AppLog.add(this, "home box: listening started");
            startLoop(p.server());
            startScheduler();
            String bk = p.backupServer();
            if (bk.length() > 0 && !bk.equals(p.server())) {
                AppLog.add(this, "also listening on the backup server " + bk);
                startLoop(bk);
            }
        }
        return START_STICKY;
    }

    private void startLoop(final String server) {
        new Thread(new Runnable() {
            public void run() {
                loop(server);
            }
        }).start();
    }

    private void loop(String server) {
        Prefs p = new Prefs(this);
        Link link = new Link();
        int backoff = 2000;
        while (running) {
            HttpURLConnection con = null;
            try {
                con = Net.listenOpen(this, server, p.topic(), null, false);
                con.setConnectTimeout(15000);
                con.setReadTimeout(100000);
                synchronized (conns) {
                    conns.add(con);
                }
                BufferedReader r = Net.listenRead(con, server, null, false);
                String line;
                while (running && (line = r.readLine()) != null) {
                    backoff = 2000;
                    handle(line, link, server);
                }
            } catch (Exception e) {
                if (link.connected) {
                    AppLog.add(this, "connection to " + server + " lost (" + e.getClass().getSimpleName() + "), retrying...");
                } else if (!link.failLogged) {
                    AppLog.add(this, "cannot reach " + server + " (" + e.getClass().getSimpleName() + "), will retry");
                    link.failLogged = true;
                }
                link.connected = false;
            } finally {
                if (con != null) {
                    synchronized (conns) {
                        conns.remove(con);
                    }
                    try { con.disconnect(); } catch (Exception e) { }
                }
            }
            if (!running) break;
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException e) {
                break;
            }
            backoff = Math.min(backoff * 2, 60000);
        }
    }

    private void handle(String line, Link link, String server) {
        srv.set(server);
        try {
            JSONObject o = new JSONObject(line);
            String ev = o.optString("event");
            if ("open".equals(ev)) {
                if (!link.connected) {
                    link.connected = true;
                    link.failLogged = false;
                    AppLog.add(this, "connected to " + server + ", waiting for commands");
                }
                return;
            }
            if (!"message".equals(ev)) return;

            String msg = o.optString("message");
            String[] a = msg.split("\\|");
            // only commands are checked; our own replies (ACK, PONG, MAC, PC) also pass through here
            if (!("WAKE".equals(a[0]) || "PING".equals(a[0]) || "GETMAC".equals(a[0]) || "SETMAC".equals(a[0])
                    || "GETPCS".equals(a[0]) || "SETPCS".equals(a[0]) || "PCST".equals(a[0])
                    || "GETSCH".equals(a[0]) || "SETSCH".equals(a[0]))) return;
            Prefs p = new Prefs(this);
            if (p.key().length() == 0 && !legacyLogged) {
                legacyLogged = true;
                AppLog.add(this, "secure mode is OFF (logged in before it existed) - tap Delete account in Settings and set it up again to turn it on");
            }
            int auth = Auth.verify(p.key(), msg, o.optLong("time", 0));
            if (auth != Auth.OK) {
                reject(p, a, auth);
                return;
            }
            if ("WAKE".equals(a[0]) || a[0].startsWith("SET")) p.setSeenSigs(Auth.dump());   // saved before acting
            if ("WAKE".equals(a[0]) && a.length >= 3) {
                // fields: WAKE|mac|id|ip|device [|timestamp|signature]; older phones send no device name
                int need = p.key().length() > 0 ? 7 : 5;
                wakeMac = Wol.normalize(a[1]);
                doWake(p, a[1], a[2], a.length >= 4 ? a[3] : "", a.length >= need ? a[4] : "");
            } else if ("PING".equals(a[0]) && a.length >= 2) {
                // a phone asks "are you there?" - answer right away (not logged: phones ask every minute)
                reply(p, "PONG|" + a[1] + "|ok|" + (BootWatch.plugged(this) ? "1" : "0"));
            } else if ("GETPCS".equals(a[0]) && a.length >= 2) {
                String l = p.boxPcs();
                reply(p, "PCS|" + a[1] + "|" + (l.length() > 0 ? l : "-"));
                AppLog.add(this, "a phone asked for the list of computers");
            } else if ("SETPCS".equals(a[0]) && a.length >= 3) {
                java.util.List<Pc> list = Pc.decode(a[1]);
                if (list.size() > 0 || "-".equals(a[1])) {
                    p.setBoxPcs(Pc.encode(list));
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).ip.length() > 0) p.setIpForMac(list.get(i).mac, list.get(i).ip);
                    }
                    AppLog.add(this, "list of computers saved for the account (" + list.size() + ")");
                    reply(p, "ACK|" + a[2] + "|set");
                } else {
                    reply(p, "ACK|" + a[2] + "|bad");
                }
            } else if ("GETSCH".equals(a[0]) && a.length >= 2) {
                // fields of the answer: SCH|id|list|box clock (older phones only read the first two)
                String l = p.boxSched();
                String clock = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
                reply(p, "SCH|" + a[1] + "|" + (l.length() > 0 ? l : "-") + "|" + clock);
                AppLog.add(this, "a phone asked for the schedules");
            } else if ("SETSCH".equals(a[0]) && a.length >= 3) {
                java.util.List<Schedule> list = Schedule.decode(a[1]);
                if (list.size() > 0 || "-".equals(a[1])) {
                    p.setBoxSched(Schedule.encode(list));
                    p.setSchedLastMin(System.currentTimeMillis() / 60000L);   // a new schedule never fires for a minute already gone
                    AppLog.add(this, "schedules saved on the box (" + list.size() + ")");
                    reply(p, "ACK|" + a[2] + "|set");
                } else {
                    reply(p, "ACK|" + a[2] + "|bad");
                }
            } else if ("PCST".equals(a[0]) && a.length >= 3) {
                statusAsync(p, a[1], a[2]);
            } else if ("GETMAC".equals(a[0]) && a.length >= 2) {
                java.util.List<Pc> known = Pc.decode(p.boxPcs());
                String m = known.size() > 0 ? known.get(0).mac : p.mac();
                reply(p, "MAC|" + a[1] + "|" + (m.length() > 0 ? m : "-"));
                AppLog.add(this, "a phone asked for the saved MAC");
            } else if ("SETMAC".equals(a[0]) && a.length >= 3) {
                String m = Wol.normalize(a[1]);
                if (m != null) {
                    p.setMac(m);
                    AppLog.add(this, "MAC saved for the account: " + m);
                }
                reply(p, "ACK|" + a[2] + "|" + (m != null ? "set" : "bad"));
            }
        } catch (Exception e) {
            AppLog.add(this, "could not handle a message: " + e);
        }
    }

    /** A command that failed the security check. Replies at most once a minute, so nobody can drain the message quota. */
    private void reject(Prefs p, String[] a, int auth) {
        if (auth == Auth.REPLAY) return;   // a copy of an old command: stay silent
        long now = System.currentTimeMillis();
        if (now - lastReject < 60000) return;
        lastReject = now;
        String why = auth == Auth.BADTIME ? "time" : "auth";
        String cmd = a[0];
        boolean second = "WAKE".equals(cmd) || "SETMAC".equals(cmd) || "SETPCS".equals(cmd) || "SETSCH".equals(cmd);
        int idAt = second ? 2 : 1;
        String id = a.length > idAt ? a[idAt] : "0";
        String detail = auth == Auth.UNSIGNED ? "not signed" : (auth == Auth.BADSIG ? "wrong signature" : "wrong phone clock");
        AppLog.add(this, "rejected a " + cmd + " command: " + detail);
        History.add(this, "sec", History.FAIL, "", Lang.str(this, R.string.hist_sec,
                Lang.str(this, auth == Auth.UNSIGNED ? R.string.hist_sec_unsigned
                        : (auth == Auth.BADSIG ? R.string.hist_sec_badsig : R.string.hist_sec_time))));
        if ("WAKE".equals(cmd)) reply(p, "ACK|" + id + "|0|" + why);
        else if ("SETMAC".equals(cmd) || "SETPCS".equals(cmd) || "SETSCH".equals(cmd)) reply(p, "ACK|" + id + "|" + why);
        else if ("GETPCS".equals(cmd)) reply(p, "PCS|" + id + "|!" + why);
        else if ("GETSCH".equals(cmd)) reply(p, "SCH|" + id + "|!" + why);
        else if ("PCST".equals(cmd)) reply(p, "ST|" + id + "|!" + why);
        else if ("PING".equals(cmd)) reply(p, "PONG|" + id + "|" + why);
        else reply(p, "MAC|" + id + "|!" + why);
    }

    /**
     * Address of a computer, to confirm afterwards that it really started: from the phone, else saved, else the
     * network table (kept per computer, by MAC, so one PC's address is never used to check another). "" if unknown.
     */
    private String resolveIp(Prefs p, String mac, String ipArg) {
        String ip = NetTest.isIp(ipArg) ? ipArg : p.ipForMac(mac);
        if (NetTest.isIp(ipArg) && !ipArg.equals(p.ipForMac(mac))) p.setIpForMac(mac, ipArg);
        if (!NetTest.isIp(ip)) {
            String found = NetTest.ipFromArp(mac);
            if (found != null) {
                ip = found;
                p.setIpForMac(mac, found);
            }
        }
        return NetTest.isIp(ip) ? ip : "";
    }

    /**
     * "Is the PC already answering?" checked in the background (all ports at once, ~1 s), so that neither the
     * wake signal nor the reply to the phone ever waits for it. Start it BEFORE the packets go out.
     */
    private static class Probe {
        private final Thread t;
        private volatile boolean on = false;

        Probe(final String ip) {
            t = new Thread(new Runnable() {
                public void run() {
                    on = Discover.aliveFast(ip);
                }
            });
            t.start();
        }

        /** Waits for the answer (a couple of seconds at most). */
        boolean already() {
            try {
                t.join(2500);
            } catch (InterruptedException e) {
                // use what we have
            }
            return on;
        }
    }

    /** Wake bursts per command; the first goes out at once, the others right after the reply is sent. */
    private static final int BURSTS = 3;

    private void doWake(final Prefs p, String macRaw, String id, String ipArg, String dev) {
        final String mac = Wol.normalize(macRaw);
        if (mac == null) {
            AppLog.add(this, "wake command (" + id + ") with an invalid MAC: " + macRaw);
            History.add(this, "in", History.FAIL, dev, Lang.str(this, R.string.hist_in_badmac));
            reply(p, "ACK|" + id + "|0|badmac");
            return;
        }

        // 1) fast path: everything that sits between the command and the reply to the phone
        String ip = resolveIp(p, mac, ipArg);
        boolean haveIp = ip.length() > 0;
        Probe probe = haveIp ? new Probe(ip) : null;   // runs in parallel, never blocks
        Wol.Result r = Wol.send(mac, 1);               // first burst, right now
        int total = r.sent * BURSTS;                   // the other bursts follow within half a second
        boolean check = haveIp && r.sent > 0;
        reply(p, "ACK|" + id + "|" + total + "|" + r.targets + (check ? "|chk" : ""));

        // 2) everything else, after the phone already has its answer
        if (r.sent > 0) {
            new Thread(new Runnable() {
                public void run() {
                    Wol.send(mac, BURSTS - 1);
                }
            }).start();
        }
        p.setMac(mac);
        AppLog.add(this, "wake command (" + id + ") MAC=" + mac + " -> sent " + total + " packets to " + r.targets + " broadcast addresses [" + r.list + "]");
        History.add(this, "in", r.sent > 0 ? History.OK : History.FAIL, dev,
                r.sent > 0 ? Lang.str(this, R.string.hist_in_ok, total) : Lang.str(this, R.string.hist_in_fail));
        if (check) checkPcAsync(p, id, ip, probe, false);
        try {
            String t = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(1, buildNotif(r.sent == 0 ? Lang.str(this, R.string.notif_last_fail, t) : Lang.str(this, R.string.notif_last, t)));
        } catch (Exception e) {
            // ignore
        }
    }

    /** After the wake signal: watch the PC on the home network (up to 5 min) and tell the phone what happened (unless quiet). */
    private volatile String wakeMac;

    private void checkPcAsync(final Prefs p, final String id, final String ip, final Probe probe, final boolean quiet) {
        final String via = srv.get();
        final String mac = wakeMac;
        new Thread(new Runnable() {
            public void run() {
                srv.set(via);
                if (probe != null && probe.already()) {
                    AppLog.add(HostService.this, "wake " + id + ": the PC (" + ip + ") was already answering before the signal");
                    History.add(HostService.this, "pc", History.WARN, "", Lang.str(HostService.this, R.string.hist_pc_already));
                    if (!quiet) reply(p, "PC|" + id + "|already");
                    return;
                }
                long t0 = System.currentTimeMillis();
                int limit = BootWatch.limit(HostService.this, ip);
                boolean hadPower = BootWatch.hadPowerLately(HostService.this);
                boolean resent = false;
                final java.util.List<String> wit = new java.util.concurrent.CopyOnWriteArrayList<String>();
                new Thread(new Runnable() {
                    public void run() {
                        wit.addAll(Witness.find(ip));
                        AppLog.add(HostService.this, "power witnesses found: " + wit.size());
                    }
                }).start();
                long checked = System.currentTimeMillis();
                int strikes = 0;
                while (running && System.currentTimeMillis() - t0 < limit * 1000L) {
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    boolean cut = hadPower && !BootWatch.plugged(HostService.this);
                    java.util.List<String> gone = new java.util.ArrayList<String>();
                    if (!cut && wit.size() >= 2 && System.currentTimeMillis() - checked > 10000) {
                        gone = Witness.missing(wit);
                        checked = System.currentTimeMillis();
                        strikes = gone.size() >= 2 && Discover.aliveFast(Witness.router(ip)) ? strikes + 1 : 0;
                        cut = strikes >= 2;
                    }
                    if (cut && !resent) {
                        AppLog.add(HostService.this, "wake " + id + ": power cut while starting, devices gone: " + gone);
                        History.add(HostService.this, "pc", History.FAIL, "", Lang.str(HostService.this, R.string.res_cut));
                        if (!quiet) reply(p, "PC|" + id + "|cut");
                        long cutAt = System.currentTimeMillis();
                        long backAt = 0;
                        // once, and only after power stayed back for 3 minutes (flickering can hang a PC)
                        while (running && System.currentTimeMillis() - cutAt < 900000L
                                && (backAt == 0 || System.currentTimeMillis() - backAt < 180000L)) {
                            try {
                                Thread.sleep(10000);
                            } catch (InterruptedException e) {
                                return;
                            }
                            boolean back = BootWatch.plugged(HostService.this)
                                    && (gone.isEmpty() || Witness.missing(gone).size() * 2 <= gone.size());
                            if (!back) backAt = 0;
                            else if (backAt == 0) backAt = System.currentTimeMillis();
                        }
                        if (backAt == 0 || System.currentTimeMillis() - backAt < 180000L || mac == null) return;
                        AppLog.add(HostService.this, "wake " + id + ": power is back, sending the signal once more");
                        Wol.send(mac);
                        resent = true;
                        strikes = 0;
                        t0 = System.currentTimeMillis();
                        continue;
                    }
                    if (Discover.aliveFast(ip)) {
                        int s = (int) ((System.currentTimeMillis() - t0) / 1000);
                        BootWatch.record(HostService.this, ip, s);
                        AppLog.add(HostService.this, "wake " + id + ": the PC (" + ip + ") started after " + s + " s");
                        History.add(HostService.this, "pc", History.OK, "", Lang.str(HostService.this, R.string.hist_pc_up, s));
                        if (!quiet) reply(p, "PC|" + id + "|up|" + s);
                        // stay with it for 5 minutes: did it start and then turn off?
                        long upAt = System.currentTimeMillis();
                        int miss = 0;
                        while (running && miss < 3 && System.currentTimeMillis() - upAt < 300000L) {
                            try {
                                Thread.sleep(5000);
                            } catch (InterruptedException e) {
                                return;
                            }
                            miss = Discover.aliveFast(ip) ? 0 : miss + 1;
                        }
                        if (miss >= 3) {
                            boolean power = !BootWatch.plugged(HostService.this) || !Witness.missing(wit).isEmpty();
                            History.add(HostService.this, "pc", History.FAIL, "",
                                    Lang.str(HostService.this, power ? R.string.died_cut : R.string.died_off));
                            if (!quiet) reply(p, "PX|" + id + "|" + (power ? "cut" : "off"));
                        }
                        return;
                    }
                }
                AppLog.add(HostService.this, "wake " + id + ": the PC (" + ip + ") did not answer for " + limit + " s");
                History.add(HostService.this, "pc", History.FAIL, "", Lang.str(HostService.this, R.string.hist_pc_down));
                if (!quiet) reply(p, "PC|" + id + "|down");
            }
        }).start();
    }

    // ---------------- scheduled wake ----------------
    // Runs on the box itself, so it works with the phone off. Nothing is sent to the message server for it
    // (no replies), so it costs nothing from the daily message quota.

    private void startScheduler() {
        new Thread(new Runnable() {
            public void run() {
                while (running) {
                    try {
                        BootWatch.plugged(HostService.this);   // remembers when there last was electricity
                        runDueSchedules();
                    } catch (Exception e) {
                        AppLog.add(HostService.this, "schedule check failed (" + e.getClass().getSimpleName() + ")");
                    }
                    try {
                        Thread.sleep(15000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }).start();
    }

    /**
     * Fires every enabled schedule whose minute has come since the last check. The last checked minute is saved,
     * so a minute is never handled twice (even after a restart) and a short stall (a few minutes of deep sleep
     * or a quick reboot) still catches up. Older than 5 minutes is skipped: waking a PC late is worse than not at all.
     */
    private void runDueSchedules() {
        Prefs p = new Prefs(this);
        long nowMin = System.currentTimeMillis() / 60000L;
        long last = p.schedLastMin();
        if (last <= 0 || last > nowMin) {   // first run, or the box clock went back
            p.setSchedLastMin(nowMin);
            return;
        }
        if (last == nowMin) return;
        java.util.List<Schedule> list = Schedule.decode(p.boxSched());
        long from = Math.max(last + 1, nowMin - 5);
        p.setSchedLastMin(nowMin);   // saved first: if firing takes long, the next check does not repeat it
        if (list.isEmpty()) return;
        for (long m = from; m <= nowMin; m++) {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(m * 60000L);
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).matches(cal)) fireSchedule(p, list.get(i));
            }
        }
    }

    private void fireSchedule(Prefs p, Schedule s) {
        String name = s.mac;
        java.util.List<Pc> known = Pc.decode(p.boxPcs());
        for (int i = 0; i < known.size(); i++) {
            if (known.get(i).mac.equals(s.mac)) name = known.get(i).name;
        }
        String ip = resolveIp(p, s.mac, "");
        boolean haveIp = ip.length() > 0;
        Probe probe = haveIp ? new Probe(ip) : null;   // started before the packets, runs in parallel
        Wol.Result r = Wol.send(s.mac);
        wakeMac = s.mac;
        boolean already = probe != null && probe.already();
        AppLog.add(this, "scheduled wake " + s.timeStr() + " " + s.mac + " -> sent " + r.sent + " packets to " + r.targets
                + " broadcast addresses [" + r.list + "]");
        History.add(this, "sched", r.sent > 0 ? (already ? History.WARN : History.OK) : History.FAIL, name,
                r.sent > 0 ? Lang.str(this, R.string.hist_sched_ok, s.timeStr(), r.sent)
                        : Lang.str(this, R.string.hist_sched_fail, s.timeStr()));
        if (haveIp && r.sent > 0) checkPcAsync(p, "sched", ip, probe, true);
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(1, buildNotif(r.sent == 0 ? Lang.str(this, R.string.notif_last_fail, s.timeStr())
                    : Lang.str(this, R.string.notif_last, s.timeStr())));
        } catch (Exception e) {
            // ignore
        }
    }

    /** A phone asks which computers are on: check each one on the home network and send the answer back. */
    private void statusAsync(final Prefs p, final String id, final String macs) {
        final String via = srv.get();
        new Thread(new Runnable() {
            public void run() {
                srv.set(via);
                StringBuilder sb = new StringBuilder();
                String[] ms = macs.split(",");
                for (int i = 0; i < ms.length && i < Pc.MAX; i++) {
                    String mac = Wol.normalize(ms[i]);
                    if (mac == null) continue;
                    String ip = p.ipForMac(mac);
                    if (!NetTest.isIp(ip)) {
                        String found = NetTest.ipFromArp(mac);
                        if (found != null) {
                            ip = found;
                            p.setIpForMac(mac, found);
                        }
                    }
                    String st = NetTest.isIp(ip) ? (Discover.aliveFast(ip) ? "1" : "0") : "?";
                    if (sb.length() > 0) sb.append(';');
                    sb.append(mac.replace(":", "")).append('=').append(st);
                }
                reply(p, "ST|" + id + "|" + (sb.length() > 0 ? sb.toString() : "-"));
            }
        }).start();
    }

    private void reply(Prefs p, String msg) {
        String to = srv.get();
        Net.Res x = Net.publish(this, to != null ? to : p.server(), p.topic(), msg);
        if (!x.ok) AppLog.add(this, "could not send the reply to the phone: " + x.reasonEn());
    }

    private Notification buildNotif(String text) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            // minimum importance: no sound, no status-bar icon, collapsed at the bottom of the shade
            try { nm.deleteNotificationChannel("host"); } catch (Exception e) { }
            nm.createNotificationChannel(new NotificationChannel("host_quiet", "WakeBox", NotificationManager.IMPORTANCE_MIN));
            b = new Notification.Builder(this, "host_quiet");
        } else {
            b = new Notification.Builder(this);
        }
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
        b.setContentTitle("WakeBox")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_lock_power_off)
                .setOngoing(true)
                .setPriority(Notification.PRIORITY_MIN)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), f));
        return b.build();
    }

    @Override
    public void onDestroy() {
        running = false;
        AppLog.add(this, "home box: listening stopped");
        final java.util.ArrayList<HttpURLConnection> open;
        synchronized (conns) {
            open = new java.util.ArrayList<HttpURLConnection>(conns);
        }
        if (!open.isEmpty()) {
            new Thread(new Runnable() {
                public void run() {
                    for (int i = 0; i < open.size(); i++) {
                        try { open.get(i).disconnect(); } catch (Exception e) { }
                    }
                }
            }).start();
        }
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Exception e) { }
        try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); } catch (Exception e) { }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
