package com.wakebox.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Map;

/**
 * Safety net so that an update can never cost anybody their account.
 *
 * Android already keeps the app's data when an update is installed over the old version (same package name,
 * same signing key, higher build number). On top of that this class keeps a private copy of the account and
 * settings inside the app's own storage:
 *  - on every start, if the user is logged in, the copy is refreshed;
 *  - if the user is NOT logged in but a copy exists (only possible if something wiped the settings by mistake,
 *    for example a bug in some future version) the account is restored from the copy;
 *  - logging out deletes the copy, so a real logout is always respected.
 */
public class AccountSafe {
    private static File file(Context c) {
        return new File(c.getFilesDir(), "account.bak");
    }

    /** Runs once per process (from Prefs). Never throws. */
    static void run(Context c, SharedPreferences sp) {
        try {
            boolean in = sp.getString("topic", "").length() > 0;
            if (in) {
                snapshot(c, sp);
            } else if (restore(c, sp)) {
                AppLog.add(c, "account restored from the safety copy");
                in = true;
            }
            int code = AppInfo.installedCode(c);
            int last = sp.getInt("upd_lastcode", 0);
            if (last != 0 && last != code) {
                AppLog.add(c, "app updated from build " + last + " to build " + code + (in ? ": account and settings kept" : ""));
            }
            if (last != code) sp.edit().putInt("upd_lastcode", code).commit();
        } catch (Exception e) {
            // the safety net must never be the thing that breaks the app
        }
    }

    public static synchronized void snapshot(Context c, SharedPreferences sp) {
        try {
            JSONArray a = new JSONArray();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                Object v = e.getValue();
                String t;
                if (v instanceof String) t = "s";
                else if (v instanceof Boolean) t = "b";
                else if (v instanceof Integer) t = "i";
                else if (v instanceof Long) t = "l";
                else if (v instanceof Float) t = "f";
                else continue;
                JSONObject o = new JSONObject();
                o.put("k", e.getKey());
                o.put("t", t);
                o.put("v", v);
                a.put(o);
            }
            String json = a.toString();
            File f = file(c);
            if (f.exists() && json.equals(read(f))) return;     // nothing changed
            File tmp = new File(f.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(json.getBytes("UTF-8"));
            out.getFD().sync();
            out.close();
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (Exception e) {
            // ignore
        }
    }

    private static synchronized boolean restore(Context c, SharedPreferences sp) {
        try {
            File f = file(c);
            if (!f.exists()) return false;
            JSONArray a = new JSONArray(read(f));
            SharedPreferences.Editor ed = sp.edit();
            boolean hasTopic = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String k = o.getString("k");
                String t = o.getString("t");
                if ("s".equals(t)) {
                    ed.putString(k, o.getString("v"));
                    if ("topic".equals(k) && o.getString("v").length() > 0) hasTopic = true;
                } else if ("b".equals(t)) ed.putBoolean(k, o.getBoolean("v"));
                else if ("i".equals(t)) ed.putInt(k, o.getInt("v"));
                else if ("l".equals(t)) ed.putLong(k, o.getLong("v"));
                else if ("f".equals(t)) ed.putFloat(k, (float) o.getDouble("v"));
            }
            if (!hasTopic) return false;       // a copy without an account is not worth restoring
            return ed.commit();
        } catch (Exception e) {
            return false;
        }
    }

    /** Called when the user logs out on purpose. */
    public static synchronized void forget(Context c) {
        try {
            file(c).delete();
        } catch (Exception e) {
            // ignore
        }
    }

    private static String read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }
}
