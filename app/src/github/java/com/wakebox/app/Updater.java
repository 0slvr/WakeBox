package com.wakebox.app;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** GitHub build: looks for a newer release (tag "build-N"), downloads the APK and installs it. */
class Updater {
    private static volatile boolean busy = false;

    static void addRow(final Activity a, LinearLayout group) {
        Ui.addRow(group, Ui.row(a, a.getString(R.string.update_check), null, new View.OnClickListener() {
            public void onClick(View v) {
                check(a, true);
            }
        }));
    }

    static void check(final Activity a, final boolean manual) {
        if (BuildConfig.UPDATE_REPO.length() == 0 || busy) return;
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    HttpURLConnection h = open("https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases/latest");
                    InputStream in = h.getInputStream();
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    copy(in, out);
                    in.close();
                    JSONObject rel = new JSONObject(out.toString("UTF-8"));
                    int code = Integer.parseInt(rel.getString("tag_name").replace("build-", ""));
                    String url = null;
                    JSONArray assets = rel.getJSONArray("assets");
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject as = assets.getJSONObject(i);
                        if (as.getString("name").endsWith(".apk")) url = as.getString("browser_download_url");
                    }
                    if (url != null && code > AppInfo.installedCode(a)) ask(a, url);
                    else if (manual) toast(a, R.string.update_none);
                } catch (Exception e) {
                    AppLog.add(a, "update check failed: " + e);
                    if (manual) toast(a, R.string.update_failed);
                } finally {
                    busy = false;
                }
            }
        }).start();
    }

    private static void ask(final Activity a, final String url) {
        a.runOnUiThread(new Runnable() {
            public void run() {
                if (a.isFinishing()) return;
                new Dlg(a).setMessage(a.getString(R.string.update_found))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(a.getString(R.string.update_now), new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                install(a, url);
                            }
                        }).show();
            }
        });
    }

    private static void install(final Activity a, final String url) {
        // Android 8+: the user must first allow this app to install APKs.
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            toast(a, R.string.update_allow);
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName())));
            return;
        }
        toast(a, R.string.update_downloading);
        final Context c = a.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                PackageInstaller.Session s = null;
                try {
                    PackageInstaller pi = c.getPackageManager().getPackageInstaller();
                    PackageInstaller.SessionParams sp =
                            new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                    sp.setAppPackageName(c.getPackageName());
                    int id = pi.createSession(sp);
                    s = pi.openSession(id);
                    InputStream in = open(url).getInputStream();
                    OutputStream out = s.openWrite("update.apk", 0, -1);
                    copy(in, out);
                    s.fsync(out);
                    out.close();
                    in.close();
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                    if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
                    s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, UpdateReceiver.class), flags).getIntentSender());
                    s.close();
                } catch (Exception e) {
                    if (s != null) s.abandon();
                    AppLog.add(c, "update failed: " + e);
                    toast(a, R.string.update_failed);
                }
            }
        }).start();
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "WakeBox");
        if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
        return h;
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
    }

    private static void toast(final Activity a, final int id) {
        a.runOnUiThread(new Runnable() {
            public void run() {
                Toast.makeText(a, a.getString(id), Toast.LENGTH_LONG).show();
            }
        });
    }
}
