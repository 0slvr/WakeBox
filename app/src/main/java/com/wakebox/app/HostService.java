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
    private volatile boolean connected = false;
    private volatile boolean failLogged = false;
    private volatile HttpURLConnection current;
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
            // system refused to start it right now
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
            AppLog.add(this, "home box: listening started");
            new Thread(new Runnable() {
                public void run() {
                    loop();
                }
            }).start();
        }
        return START_STICKY;
    }

    private void loop() {
        Prefs p = new Prefs(this);
        int backoff = 2000;
        while (running) {
            HttpURLConnection con = null;
            try {
                con = Net.open(this, p.server() + "/" + p.topic() + "/json");
                con.setConnectTimeout(15000);
                con.setReadTimeout(100000);
                current = con;
                BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), "UTF-8"));
                String line;
                while (running && (line = r.readLine()) != null) {
                    backoff = 2000;
                    handle(line);
                }
            } catch (Exception e) {
                if (connected) {
                    AppLog.add(this, "connection to the server lost (" + e.getClass().getSimpleName() + "), retrying...");
                } else if (!failLogged) {
                    AppLog.add(this, "cannot reach the server (" + e.getClass().getSimpleName() + "), will retry");
                    failLogged = true;
                }
                connected = false;
            } finally {
                current = null;
                if (con != null) {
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

    private void handle(String line) {
        try {
            JSONObject o = new JSONObject(line);
            String ev = o.optString("event");
            if ("open".equals(ev)) {
                if (!connected) {
                    connected = true;
                    failLogged = false;
                    AppLog.add(this, "connected to the server, waiting for commands");
                }
                return;
            }
            if (!"message".equals(ev)) return;

            String[] a = o.optString("message").split("\\|");
            Prefs p = new Prefs(this);
            if ("WAKE".equals(a[0]) && a.length >= 3) {
                doWake(p, a[1], a[2], a.length >= 4 ? a[3] : "");
            } else if ("PING".equals(a[0]) && a.length >= 2) {
                // a phone asks "are you there?" - answer right away (not logged: phones ask every minute)
                reply(p, "PONG|" + a[1] + "|ok");
            } else if ("GETMAC".equals(a[0]) && a.length >= 2) {
                String m = p.mac();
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
            // ignore messages we do not understand
        }
    }

    private void doWake(Prefs p, String macRaw, String id, String ipArg) {
        String mac = Wol.normalize(macRaw);
        if (mac == null) {
            AppLog.add(this, "wake command (" + id + ") with an invalid MAC: " + macRaw);
            reply(p, "ACK|" + id + "|0|badmac");
            return;
        }
        p.setMac(mac);

        // PC address, to confirm afterwards that it really started: from the phone, else saved, else the network table
        String ip = NetTest.isIp(ipArg) ? ipArg : p.pcIp();
        if (NetTest.isIp(ipArg) && !ipArg.equals(p.pcIp())) p.setPcIp(ipArg);
        if (!NetTest.isIp(ip)) {
            String found = NetTest.ipFromArp(mac);
            if (found != null) {
                ip = found;
                p.setPcIp(found);
            }
        }
        boolean haveIp = NetTest.isIp(ip);
        boolean already = haveIp && NetTest.alive(ip);   // already answering before we send anything

        Wol.Result r = Wol.send(mac);
        AppLog.add(this, "wake command (" + id + ") MAC=" + mac + " -> sent " + r.sent + " packets to " + r.targets + " broadcast addresses [" + r.list + "]");
        boolean check = haveIp && r.sent > 0;
        reply(p, "ACK|" + id + "|" + r.sent + "|" + r.targets + (check ? "|chk" : ""));
        if (check) checkPcAsync(p, id, ip, already);
        try {
            String t = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(1, buildNotif(r.sent == 0 ? Lang.str(this, R.string.notif_last_fail, t) : Lang.str(this, R.string.notif_last, t)));
        } catch (Exception e) {
            // ignore
        }
    }

    /** After the wake signal: watch the PC on the home network (up to 90 s) and tell the phone what happened. */
    private void checkPcAsync(final Prefs p, final String id, final String ip, final boolean already) {
        new Thread(new Runnable() {
            public void run() {
                if (already) {
                    AppLog.add(HostService.this, "wake " + id + ": the PC (" + ip + ") was already answering before the signal");
                    reply(p, "PC|" + id + "|already");
                    return;
                }
                long t0 = System.currentTimeMillis();
                while (running && System.currentTimeMillis() - t0 < 90000) {
                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (NetTest.alive(ip)) {
                        int s = (int) ((System.currentTimeMillis() - t0) / 1000);
                        AppLog.add(HostService.this, "wake " + id + ": the PC (" + ip + ") started after " + s + " s");
                        reply(p, "PC|" + id + "|up|" + s);
                        return;
                    }
                }
                AppLog.add(HostService.this, "wake " + id + ": the PC (" + ip + ") did not answer for 90 s");
                reply(p, "PC|" + id + "|down");
            }
        }).start();
    }

    private void reply(Prefs p, String msg) {
        Net.Res x = Net.publish(this, p.server(), p.topic(), msg);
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
        final HttpURLConnection c = current;
        if (c != null) {
            new Thread(new Runnable() {
                public void run() {
                    try { c.disconnect(); } catch (Exception e) { }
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
