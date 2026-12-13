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

/** Runs on the always-on box: listens for the wake command and sends the Wake-on-LAN packet. */
public class HostService extends Service {
    private volatile boolean running = false;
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
        startForeground(1, buildNotif("جاهز لاستقبال أمر التشغيل"));
        Prefs p = new Prefs(this);
        if (!p.loggedIn() || !Prefs.MODE_HOST.equals(p.mode())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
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
                // connection dropped; retry below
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
            if (!"message".equals(o.optString("event"))) return;
            String[] a = o.optString("message").split("\\|");
            if (a.length < 2 || !"WAKE".equals(a[0])) return;
            String mac = Wol.normalize(a[1]);
            if (mac == null) return;
            int n = Wol.send(mac);
            String t = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(1, buildNotif("آخر أمر تشغيل: " + t + (n == 0 ? " (فشل الإرسال)" : "")));
        } catch (Exception e) {
            // ignore bad messages
        }
    }

    private Notification buildNotif(String text) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel("host", "WakeBox", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, "host");
        } else {
            b = new Notification.Builder(this);
        }
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
        b.setContentTitle("WakeBox")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_lock_power_off)
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), f));
        return b.build();
    }

    @Override
    public void onDestroy() {
        running = false;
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
