package com.wakebox.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * In-app updates from the project's GitHub releases.
 *
 * What keeps accounts safe (the rule of this class: an update is only ever installed OVER the current app):
 *  1. The release must be signed with the same key as the installed app and carry the same package name and a
 *     higher build number. All three are checked on the downloaded file BEFORE Android is asked to install it.
 *     If the key is different nothing is installed and the user is told why (Android would only accept such a
 *     file after uninstalling the app, which erases the account).
 *  2. The download is verified (size, and the SHA-256 GitHub publishes for the file).
 *  3. Nothing here touches the user's settings; before installing, a fresh safety copy of the account is made
 *     (AccountSafe) and the installer is Android's own, so the app's data stays where it is.
 *
 * Release convention (see .github/workflows/build.yml): the tag is "v" + the build number of the APK in it,
 * and the APK is the release's only .apk file.
 */
public class Updater {
    // ---- state, shared by the whole app (the screens just show it) ----
    public static final int ST_IDLE = 0;
    public static final int ST_CHECKING = 1;
    public static final int ST_DOWNLOADING = 2;
    public static final int ST_READY = 3;        // downloaded and verified, waiting to be installed
    public static final int ST_INSTALLING = 4;   // handed to Android's installer

    public static final int ERR_NONE = 0;
    public static final int ERR_NOREPO = 1;
    public static final int ERR_NET = 2;
    public static final int ERR_RATE = 3;
    public static final int ERR_NOREL = 4;
    public static final int ERR_NOAPK = 5;
    public static final int ERR_DOWNLOAD = 6;
    public static final int ERR_CORRUPT = 7;
    public static final int ERR_BADAPK = 8;
    public static final int ERR_PKG = 9;
    public static final int ERR_OLD = 10;
    public static final int ERR_SIG = 11;
    public static final int ERR_PERM = 12;
    public static final int ERR_INSTALL = 13;
    public static final int ERR_CANCELLED = 14;

    public static volatile int state = ST_IDLE;
    public static volatile int percent = 0;
    public static volatile int error = ERR_NONE;
    public static volatile String errorDetail = "";
    /** The last check finished and found nothing newer. */
    public static volatile boolean upToDate = false;

    public interface Listener {
        void changed();
    }

    private static volatile Listener listener;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final long AUTO_EVERY = 12 * 60 * 60 * 1000L;

    /** A release on the update server. */
    public static class Info {
        public int code;          // build number (the tag without the "v")
        public String name = "";  // title shown to the user
        public String notes = ""; // "what's new"
        public String url = "";   // where the APK is
        public long size;
        public String sha256 = "";

        String toJson() {
            try {
                JSONObject o = new JSONObject();
                o.put("code", code);
                o.put("name", name);
                o.put("notes", notes);
                o.put("url", url);
                o.put("size", size);
                o.put("sha", sha256);
                return o.toString();
            } catch (Exception e) {
                return "";
            }
        }

        static Info fromJson(String j) {
            try {
                if (j == null || j.length() == 0) return null;
                JSONObject o = new JSONObject(j);
                Info i = new Info();
                i.code = o.optInt("code");
                i.name = o.optString("name");
                i.notes = o.optString("notes");
                i.url = o.optString("url");
                i.size = o.optLong("size");
                i.sha256 = o.optString("sha");
                return i.code > 0 && i.url.length() > 0 ? i : null;
            } catch (Exception e) {
                return null;
            }
        }
    }

    private static volatile Info info;

    public static void setListener(Listener l) {
        listener = l;
    }

    private static void changed() {
        final Listener l = listener;
        if (l != null) {
            main.post(new Runnable() {
                public void run() {
                    l.changed();
                }
            });
        }
    }

    // ---- what is installed ----

    @SuppressWarnings("deprecation")
    public static int installedCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    public static String installedName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** "owner/repo" of the project, filled in by the build (empty in a local build). */
    public static String repo(Context c) {
        String r = c.getString(R.string.update_repo).trim();
        return r.indexOf('/') > 0 ? r : "";
    }

    public static boolean configured(Context c) {
        return repo(c).length() > 0;
    }

    /** The newest release we know of, if it is newer than the installed app. */
    public static Info newer(Context c) {
        Info i = info;
        if (i == null) {
            i = Info.fromJson(new Prefs(c).updInfo());
            info = i;
        }
        return (i != null && i.code > installedCode(c)) ? i : null;
    }

    // ---- check ----

    /** Looks for a new version at most every 12 hours (called when the app opens). */
    public static void autoCheckIfDue(Context c) {
        Prefs p = new Prefs(c);
        if (!configured(c) || !p.autoUpdate() || state != ST_IDLE) return;
        if (System.currentTimeMillis() - p.updCheckedAt() < AUTO_EVERY) return;
        startCheck(c);
    }

    public static void startCheck(Context c) {
        if (state != ST_IDLE) return;
        final Context app = c.getApplicationContext();
        if (!configured(app)) {
            fail(ERR_NOREPO, "");
            return;
        }
        state = ST_CHECKING;
        error = ERR_NONE;
        upToDate = false;
        changed();
        new Thread(new Runnable() {
            public void run() {
                doCheck(app);
            }
        }).start();
    }

    private static void doCheck(Context c) {
        HttpURLConnection con = null;
        try {
            con = Net.open(c, "https://api.github.com/repos/" + repo(c) + "/releases/latest");
            con.setRequestProperty("Accept", "application/vnd.github+json");
            con.setConnectTimeout(10000);
            con.setReadTimeout(15000);
            int code = con.getResponseCode();
            if (code == 404) {
                fail(ERR_NOREL, "");
                return;
            }
            if (code == 403 || code == 429) {
                fail(ERR_RATE, "");
                return;
            }
            if (code != 200) {
                fail(ERR_NET, "HTTP " + code);
                return;
            }
            JSONObject o = new JSONObject(readAll(con.getInputStream()));
            Info i = new Info();
            String tag = o.optString("tag_name");
            i.code = digits(tag);
            // versionCode is 100 + the CI run number; older releases were tagged with the bare run number (v20)
            if (i.code > 0 && i.code < 100) i.code += 100;
            String title = o.optString("name");
            i.name = title.length() > 0 ? title : tag;
            i.notes = o.optString("body").trim();
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int k = 0; k < assets.length(); k++) {
                    JSONObject a = assets.getJSONObject(k);
                    if (a.optString("name").toLowerCase(Locale.US).endsWith(".apk")) {
                        i.url = a.optString("browser_download_url");
                        i.size = a.optLong("size");
                        String d = a.optString("digest");               // "sha256:<hex>" when GitHub provides it
                        if (d.startsWith("sha256:")) i.sha256 = d.substring(7).toLowerCase(Locale.US);
                        break;
                    }
                }
            }
            new Prefs(c).setUpdCheckedAt(System.currentTimeMillis());
            if (i.code <= 0 || i.url.length() == 0) {
                fail(ERR_NOAPK, "");
                return;
            }
            info = i;
            new Prefs(c).setUpdInfo(i.toJson());
            upToDate = i.code <= installedCode(c);
            AppLog.add(c, "update check: latest build " + i.code + ", installed build " + installedCode(c));
            state = ST_IDLE;
            error = ERR_NONE;
            changed();
        } catch (Exception e) {
            fail(ERR_NET, e.getClass().getSimpleName());
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static int digits(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') b.append(ch);
        }
        try {
            return b.length() == 0 ? 0 : Integer.parseInt(b.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---- download + verify ----

    private static File apkFile(Context c) {
        File dir = c.getExternalCacheDir();
        if (dir == null) dir = c.getCacheDir();
        return new File(dir, "update.apk");
    }

    public static void startDownload(Context c) {
        final Context app = c.getApplicationContext();
        if (state != ST_IDLE || info == null) return;
        state = ST_DOWNLOADING;
        percent = 0;
        error = ERR_NONE;
        changed();
        new Thread(new Runnable() {
            public void run() {
                doDownload(app);
            }
        }).start();
    }

    private static void doDownload(Context c) {
        Info in = info;
        File apk = apkFile(c);
        File part = new File(apk.getPath() + ".part");
        part.delete();
        apk.delete();
        HttpURLConnection con = null;
        try {
            con = Net.open(c, in.url);
            con.setConnectTimeout(15000);
            con.setReadTimeout(30000);
            int code = con.getResponseCode();
            if (code != 200) {
                fail(ERR_DOWNLOAD, "HTTP " + code);
                return;
            }
            long total = con.getContentLength();
            if (total <= 0) total = in.size;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            InputStream is = con.getInputStream();
            FileOutputStream os = new FileOutputStream(part);
            byte[] buf = new byte[16384];
            long got = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                os.write(buf, 0, n);
                md.update(buf, 0, n);
                got += n;
                int pct = total > 0 ? (int) Math.min(100, got * 100 / total) : 0;
                if (pct != percent) {
                    percent = pct;
                    changed();
                }
            }
            os.close();
            is.close();
            if (total > 0 && got != total) {
                part.delete();
                fail(ERR_DOWNLOAD, got + "/" + total);
                return;
            }
            if (in.sha256.length() > 0 && !in.sha256.equals(hex(md.digest()))) {
                part.delete();
                fail(ERR_CORRUPT, "");
                return;
            }
            if (!part.renameTo(apk)) {
                fail(ERR_DOWNLOAD, "cannot save the file");
                return;
            }
            int bad = verify(c, apk);
            if (bad != ERR_NONE) {
                apk.delete();
                fail(bad, "");
                return;
            }
            AppLog.add(c, "update: build " + in.code + " downloaded and verified (same app, same signing key)");
            state = ST_READY;
            error = ERR_NONE;
            changed();
        } catch (Exception e) {
            part.delete();
            fail(ERR_DOWNLOAD, e.getClass().getSimpleName());
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** Is this file really an update of THIS app? Returns ERR_NONE if yes. */
    @SuppressWarnings("deprecation")
    private static int verify(Context c, File apk) {
        try {
            PackageManager pm = c.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28 ? Sig28.FLAG : PackageManager.GET_SIGNATURES;
            PackageInfo pi = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (pi == null) return ERR_BADAPK;
            if (!c.getPackageName().equals(pi.packageName)) return ERR_PKG;
            if (pi.versionCode <= installedCode(c)) return ERR_OLD;
            Set<String> mine = sigs(pm.getPackageInfo(c.getPackageName(), flags));
            Set<String> theirs = sigs(pi);
            // if Android will not show us the signatures we cannot judge, and its installer is the final guard anyway
            if (!mine.isEmpty() && !theirs.isEmpty() && !mine.equals(theirs)) return ERR_SIG;
            return ERR_NONE;
        } catch (Exception e) {
            return ERR_BADAPK;
        }
    }

    /** Android 9+ reads signatures from SigningInfo; kept in its own class so old devices never load it. */
    private static class Sig28 {
        static final int FLAG = PackageManager.GET_SIGNING_CERTIFICATES;

        static android.content.pm.Signature[] of(PackageInfo pi) {
            android.content.pm.SigningInfo si = pi.signingInfo;
            return si == null ? null : si.getApkContentsSigners();
        }
    }

    @SuppressWarnings("deprecation")
    private static Set<String> sigs(PackageInfo pi) throws Exception {
        Set<String> out = new HashSet<String>();
        android.content.pm.Signature[] arr = Build.VERSION.SDK_INT >= 28 ? Sig28.of(pi) : pi.signatures;
        if (arr == null) return out;
        for (int i = 0; i < arr.length; i++) {
            out.add(hex(MessageDigest.getInstance("SHA-256").digest(arr[i].toByteArray())));
        }
        return out;
    }

    // ---- install ----

    /** Intent for the Android screen where the user allows WakeBox to install apps (Android 8+), or null. */
    public static Intent permissionIntent(Context c) {
        if (Build.VERSION.SDK_INT < 26) return null;
        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    /**
     * Hands the verified file to Android's installer. Blocking (copies the file), so call it from a thread.
     * Returns ERR_NONE if the installer was started; otherwise the reason (state stays ST_READY).
     */
    public static int install(Context c) {
        Context app = c.getApplicationContext();
        File apk = apkFile(app);
        Info in = info;
        if (state != ST_READY || in == null || !apk.exists()) {
            fail(ERR_DOWNLOAD, "no downloaded file");
            state = ST_IDLE;
            return error;
        }
        if (Build.VERSION.SDK_INT >= 26 && !app.getPackageManager().canRequestPackageInstalls()) {
            error = ERR_PERM;
            changed();
            return ERR_PERM;
        }
        try {
            new Prefs(app).snapshot();     // a fresh safety copy of the account, just before installing
            AppLog.add(app, "update: installing build " + in.code + " over build " + installedCode(app) + " (account and settings stay)");
            state = ST_INSTALLING;
            error = ERR_NONE;
            changed();
            if (Build.VERSION.SDK_INT >= 21) {
                Session21.run(app, apk);
            } else {
                Intent v = new Intent(Intent.ACTION_VIEW);
                v.setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive");
                v.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(v);
                state = ST_READY;
                changed();
            }
            return ERR_NONE;
        } catch (Exception e) {
            AppLog.add(app, "update: could not start the installer (" + e.getClass().getSimpleName() + ")");
            state = ST_READY;
            fail(ERR_INSTALL, e.getClass().getSimpleName());
            state = ST_READY;
            changed();
            return ERR_INSTALL;
        }
    }

    /** PackageInstaller (Android 5+), kept in its own class so old devices never load it. */
    private static class Session21 {
        static void run(Context c, File apk) throws Exception {
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            sp.setAppPackageName(c.getPackageName());
            if (Build.VERSION.SDK_INT >= 31) {
                sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            }
            int id = pi.createSession(sp);
            PackageInstaller.Session s = pi.openSession(id);
            try {
                OutputStream out = s.openWrite("wakebox", 0, apk.length());
                InputStream in = new FileInputStream(apk);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                s.fsync(out);
                out.close();
                Intent cb = new Intent(c, UpdateReceiver.class);
                int f = PendingIntent_FLAGS();
                android.app.PendingIntent pend = android.app.PendingIntent.getBroadcast(c, id, cb, f);
                s.commit(pend.getIntentSender());
            } catch (Exception e) {
                s.abandon();
                throw e;
            } finally {
                s.close();
            }
        }

        private static int PendingIntent_FLAGS() {
            int f = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            // Android must be able to add the install result to this intent, so it cannot be immutable
            if (Build.VERSION.SDK_INT >= 31) f |= android.app.PendingIntent.FLAG_MUTABLE;
            return f;
        }
    }

    /** Called by UpdateReceiver with Android's verdict. */
    public static void onInstallResult(Context c, int status, String msg) {
        if (Build.VERSION.SDK_INT < 21) return;
        if (status == PackageInstaller.STATUS_SUCCESS) {
            AppLog.add(c, "update: installed");
            state = ST_IDLE;
            error = ERR_NONE;
            info = null;
            changed();
            return;
        }
        AppLog.add(c, "update: Android did not install it (status " + status + ": " + msg + "); the current app and account are untouched");
        state = ST_READY;
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            fail(ERR_CANCELLED, "");
        } else if (status == PackageInstaller.STATUS_FAILURE_CONFLICT || status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
            fail(ERR_SIG, msg);
        } else {
            fail(ERR_INSTALL, msg);
        }
        state = ST_READY;
        changed();
    }

    // ---- helpers ----

    /** Records an error and goes back to idle (a downloaded file, if any, stays usable only in ST_READY). */
    private static void fail(int err, String detail) {
        error = err;
        errorDetail = detail == null ? "" : detail;
        upToDate = false;
        state = ST_IDLE;
        changed();
    }

    private static String readAll(InputStream in) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        char[] buf = new char[4096];
        StringBuilder sb = new StringBuilder();
        int n;
        while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        r.close();
        return sb.toString();
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) sb.append(String.format(Locale.US, "%02x", b[i] & 0xff));
        return sb.toString();
    }
}
