package com.wakebox.app;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;

/**
 * GitHub build: looks for a newer release (tag "build-N") and offers it in a bottom panel: what is new,
 * update now, remind me tomorrow or skip this version. The download shows real progress and can be cancelled,
 * and a finished download is kept, so trying the install again costs nothing.
 */
class Updater {
    // Android 4 build: its own APK, installed with the old system screen
    private static final boolean LEGACY = "legacy".equals(BuildConfig.FLAVOR_android);
    private static volatile boolean checking = false;
    private static volatile boolean downloading = false;
    private static volatile boolean cancel = false;
    private static Release waiting;   // waiting for the "install unknown apps" permission

    private static class Release {
        int code;
        long size;
        String url, notes;
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("updates", Context.MODE_PRIVATE);
    }

    static void addRow(final Activity a, LinearLayout group) {
        Release w = pending(a, false);
        Ui.addRow(group, Ui.row(a, a.getString(R.string.update_check),
                w == null ? null : a.getString(R.string.update_found), new View.OnClickListener() {
            public void onClick(View v) {
                check(a, true);
            }
        }));
        final boolean auto = sp(a).getBoolean("auto", true);
        View row = Ui.switchRow(a, a.getString(R.string.update_auto), null, auto, new Toggle.OnChange() {
            public void on(boolean value) {
                sp(a).edit().putBoolean("auto", value).apply();
            }
        });
        row.setPadding(Ui.dp(a, 20), Ui.dp(a, 14), Ui.dp(a, 20), Ui.dp(a, 14));
        row.setMinimumHeight(Ui.dp(a, 64));
        Ui.addRow(group, row);
    }

    /** Called when the app comes back to the front: continue after the permission screen. */
    static void resume(Activity a) {
        if (waiting != null && (Build.VERSION.SDK_INT < 26 || a.getPackageManager().canRequestPackageInstalls())) {
            Release r = waiting;
            waiting = null;
            new Panel(a, r).start();
        }
    }

    static void check(final Activity a, final boolean manual) {
        if (BuildConfig.UPDATE_REPO.length() == 0 || checking || downloading) return;
        if (LEGACY && Build.VERSION.SDK_INT >= 21) return;   // newer devices need the normal APK
        final SharedPreferences s = sp(a);
        if (!manual) {
            schedule(a);
            if (!s.getBoolean("auto", true) || System.currentTimeMillis() - s.getLong("last", 0) < 6 * 3600 * 1000L) return;
        }
        checking = true;
        if (manual) toast(a, R.string.update_checking);
        new Thread(new Runnable() {
            public void run() {
                try {
                    final Release r = latest(a);
                    save(a, r);
                    final boolean newer = r.url != null && r.code > AppInfo.installedCode(a);
                    a.runOnUiThread(new Runnable() {
                        public void run() {
                            if (a.isFinishing()) return;
                            if (manual && newer) new Panel(a, r).offer();
                            refresh(a);
                        }
                    });
                    if (manual && !newer) toast(a, R.string.update_none);
                } catch (Exception e) {
                    AppLog.add(a, "update check failed: " + e);
                    if (manual) toast(a, R.string.update_failed);
                } finally {
                    checking = false;
                }
            }
        }).start();
    }

    private static void refresh(Activity a) {
        if (a instanceof MainActivity) ((MainActivity) a).updateChanged();
    }

    private static void save(Context c, Release r) {
        sp(c).edit().putLong("last", System.currentTimeMillis()).putInt("code", r.code).putLong("size", r.size)
                .putString("url", r.url == null ? "" : r.url).putString("notes", r.notes).apply();
    }

    /** The newer version we know about, or null. quiet = also respect "skip" and "later". */
    private static Release pending(Context c, boolean quiet) {
        SharedPreferences s = sp(c);
        Release r = new Release();
        r.code = s.getInt("code", 0);
        r.size = s.getLong("size", 0);
        r.url = s.getString("url", "");
        r.notes = s.getString("notes", "");
        if (r.url.length() == 0 || r.code <= AppInfo.installedCode(c)) return null;
        if (quiet && (r.code == s.getInt("skip", 0) || System.currentTimeMillis() < s.getLong("later", 0))) return null;
        return r;
    }

    /** A calm card for the top of the home screen, or null when there is nothing to show. */
    static View banner(final Activity a) {
        final Release r = pending(a, true);
        if (r == null) return null;
        LinearLayout g = Ui.group(a);
        Ui.setBg(g, Ui.rounded(a, Ui.card, 24, Ui.accent, 2));
        Ui.addRow(g, Ui.row(a, a.getString(R.string.update_found), a.getString(R.string.update_tap, r.code),
                new View.OnClickListener() {
                    public void onClick(View v) {
                        new Panel(a, r).offer();
                    }
                }));
        return g;
    }

    /** Background look (UpdateJob): one notification per new version, never repeated. Blocking. */
    static void background(Context c) {
        try {
            SharedPreferences s = sp(c);
            if (BuildConfig.UPDATE_REPO.length() == 0 || !s.getBoolean("auto", true)) return;
            save(c, latest(c));
            Release r = pending(c, true);
            if (r == null || r.code == s.getInt("told", 0)) return;
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel("updates",
                        Lang.str(c, R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT));
                b = new Notification.Builder(c, "updates");
            } else {
                b = new Notification.Builder(c);
            }
            int f = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
            b.setContentTitle(Lang.str(c, R.string.update_found))
                    .setContentText(Lang.str(c, R.string.update_notif))
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), f));
            nm.notify(80, b.build());
            s.edit().putInt("told", r.code).apply();
        } catch (Exception e) {
            AppLog.add(c, "background update check failed: " + e);
        }
    }

    private static void schedule(Context c) {
        if (Build.VERSION.SDK_INT < 21) return;   // no JobScheduler: the check on app start is enough
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == UpdateJob.ID) return;
            js.schedule(new JobInfo.Builder(UpdateJob.ID, new ComponentName(c, UpdateJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(12 * 3600 * 1000L)
                    .setPersisted(true)
                    .build());
        } catch (Exception e) {
            // the check on app start still works
        }
    }

    private static Release latest(Context c) throws Exception {
        HttpURLConnection h = open(c, "https://api.github.com/repos/" + BuildConfig.UPDATE_REPO + "/releases/latest");
        InputStream in = h.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close();
        JSONObject j = new JSONObject(out.toString("UTF-8"));
        Release r = new Release();
        r.code = Integer.parseInt(j.getString("tag_name").replace("build-", ""));
        r.notes = tidy(j.isNull("body") ? "" : j.optString("body"));
        JSONArray assets = j.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject x = assets.getJSONObject(i);
            if (x.getString("name").endsWith(LEGACY ? "android4.APK" : ".apk")) {
                r.url = x.getString("browser_download_url");
                r.size = x.optLong("size");
            }
        }
        return r;
    }

    /** Release notes as plain lines: no markdown marks, no GitHub links. */
    private static String tidy(String s) {
        StringBuilder sb = new StringBuilder();
        for (String line : s.split("\n")) {
            String t = line.trim();
            if (t.length() == 0 || t.startsWith("<!--") || t.contains("Full Changelog") || t.startsWith("#")) continue;
            t = t.replace("**", "").replace("`", "");
            if (t.startsWith("- ") || t.startsWith("* ")) t = "•  " + t.substring(2);
            sb.append(t).append('\n');
        }
        return sb.toString().trim();
    }

    /** The bottom panel. */
    private static class Panel {
        private final Activity a;
        private final Release r;
        private final Sheet sheet;
        private final LinearLayout box;

        Panel(Activity a, Release r) {
            this.a = a;
            this.r = r;
            String sub = a.getString(R.string.update_sub, AppInfo.installedCode(a), r.code,
                    Math.max(0.1f, r.size / 1048576f));
            sheet = new Sheet(a, a.getString(R.string.update_found), sub);
            box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            sheet.view(box);
        }

        private Button button(int text, int style, final Runnable act) {
            Button b = Ui.button(a, a.getString(text), style);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    act.run();
                }
            });
            return b;
        }

        private TextView note(String s) {
            TextView v = Ui.tv(a, s, 14, Ui.text2, false);
            v.setLineSpacing(0, 1.3f);
            return v;
        }

        /** What is new + the three choices. */
        void offer() {
            box.removeAllViews();
            if (r.notes.length() > 0) {
                LinearLayout card = Ui.card(a);
                card.addView(Ui.tv(a, a.getString(R.string.update_whats_new), 15, Ui.text, true));
                Ui.add(card, note(r.notes), 8);
                Ui.add(box, card, 0);
            }
            if (metered(a)) Ui.add(box, note(a.getString(R.string.update_metered)), 10);
            Ui.add(box, button(R.string.update_now, 0, new Runnable() {
                public void run() { download(); }
            }), 16);
            Ui.add(box, button(R.string.update_later, 1, new Runnable() {
                public void run() {
                    sp(a).edit().putLong("later", System.currentTimeMillis() + 24 * 3600 * 1000L).apply();
                    sheet.dismiss();
                    refresh(a);
                }
            }), 10);
            TextView skip = Ui.link(a, a.getString(R.string.update_skip), new View.OnClickListener() {
                public void onClick(View v) {
                    sp(a).edit().putInt("skip", r.code).apply();
                    sheet.dismiss();
                    refresh(a);
                    toast(a, R.string.update_skipped);
                }
            });
            skip.setGravity(android.view.Gravity.CENTER);
            Ui.add(box, skip, 12);
            sheet.show();
        }

        /** Continue straight to the download (used after the permission screen). */
        void start() {
            sheet.show();
            download();
        }

        private void download() {
            if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
                waiting = r;
                sheet.dismiss();
                toast(a, R.string.update_allow);
                try {
                    a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + a.getPackageName())));
                } catch (Exception e) {
                    toast(a, R.string.update_failed);
                }
                return;
            }
            if (downloading) return;
            final File f = new File(a.getCacheDir(), "update-" + r.code + ".apk");
            if (f.exists() && f.length() == r.size) {
                ready(f);
                return;
            }
            downloading = true;
            cancel = false;
            box.removeAllViews();
            final ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            if (Build.VERSION.SDK_INT >= 21) {
                bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.accent));
            }
            final TextView pct = note(a.getString(R.string.update_downloading, 0));
            Ui.add(box, pct, 4);
            Ui.add(box, bar, 8);
            Ui.add(box, button(android.R.string.cancel, 1, new Runnable() {
                public void run() {
                    cancel = true;
                    sheet.dismiss();
                }
            }), 16);
            new Thread(new Runnable() {
                public void run() {
                    File part = new File(f.getPath() + ".part");
                    try {
                        InputStream in = open(a, r.url).getInputStream();
                        OutputStream out = new FileOutputStream(part);
                        byte[] b = new byte[32768];
                        long got = 0;
                        int n, shown = -1;
                        while (!cancel && (n = in.read(b)) > 0) {
                            out.write(b, 0, n);
                            got += n;
                            final int p = r.size > 0 ? (int) Math.min(100, got * 100 / r.size) : 0;
                            if (p != shown) {
                                shown = p;
                                a.runOnUiThread(new Runnable() {
                                    public void run() {
                                        bar.setProgress(p);
                                        pct.setText(a.getString(R.string.update_downloading, p));
                                    }
                                });
                            }
                        }
                        out.close();
                        in.close();
                        if (cancel) {
                            part.delete();
                            return;
                        }
                        if ((r.size > 0 && got != r.size) || !part.renameTo(f)) throw new Exception("incomplete download");
                        a.runOnUiThread(new Runnable() {
                            public void run() { ready(f); }
                        });
                    } catch (Exception e) {
                        part.delete();
                        AppLog.add(a, "update download failed: " + e);
                        if (!cancel) a.runOnUiThread(new Runnable() {
                            public void run() { failed(); }
                        });
                    } finally {
                        downloading = false;
                    }
                }
            }).start();
        }

        private void ready(final File f) {
            if (a.isFinishing() || cancel) return;
            box.removeAllViews();
            Ui.add(box, note(a.getString(R.string.update_ready)), 4);
            Ui.add(box, button(R.string.update_install, 0, new Runnable() {
                public void run() { install(f); }
            }), 16);
            install(f);
        }

        private void failed() {
            if (a.isFinishing()) return;
            box.removeAllViews();
            Ui.add(box, note(a.getString(R.string.update_failed)), 4);
            Ui.add(box, button(R.string.update_retry, 0, new Runnable() {
                public void run() { download(); }
            }), 16);
        }

        private void install(final File f) {
            if (Build.VERSION.SDK_INT < 21) {
                try {
                    f.setReadable(true, false);   // the system installer must be able to read it
                    a.startActivity(new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(Uri.fromFile(f), "application/vnd.android.package-archive"));
                } catch (Exception e) {
                    AppLog.add(a, "update failed: " + e);
                    toast(a, R.string.update_failed);
                }
                return;
            }
            final Context c = a.getApplicationContext();
            new Thread(new Runnable() {
                public void run() {
                    PackageInstaller.Session s = null;
                    try {
                        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
                        PackageInstaller.SessionParams params =
                                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                        params.setAppPackageName(c.getPackageName());
                        // Android 12+: an app updating itself may skip the "install this update?" question
                        if (Build.VERSION.SDK_INT >= 31) {
                            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                        }
                        int id = pi.createSession(params);
                        s = pi.openSession(id);
                        InputStream in = new FileInputStream(f);
                        OutputStream out = s.openWrite("update.apk", 0, f.length());
                        byte[] b = new byte[32768];
                        int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                        s.fsync(out);
                        out.close();
                        in.close();
                        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                        if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
                        s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, UpdateReceiver.class), flags)
                                .getIntentSender());
                        s.close();
                    } catch (Exception e) {
                        if (s != null) s.abandon();
                        AppLog.add(c, "update failed: " + e);
                        toast(a, R.string.update_failed);
                    }
                }
            }).start();
        }
    }

    private static boolean metered(Context c) {
        try {
            return ((ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE)).isActiveNetworkMetered();
        } catch (Exception e) {
            return false;
        }
    }

    private static HttpURLConnection open(Context c, String url) throws Exception {
        HttpURLConnection h = Net.open(c, url);   // switches on TLS 1.2 for old Android
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "WakeBox");
        if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
        return h;
    }

    private static void toast(final Activity a, final int id) {
        a.runOnUiThread(new Runnable() {
            public void run() {
                Toast.makeText(a, a.getString(id), Toast.LENGTH_LONG).show();
            }
        });
    }
}
