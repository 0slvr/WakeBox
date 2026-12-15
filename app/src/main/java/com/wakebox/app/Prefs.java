package com.wakebox.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class Prefs {
    public static final String MODE_CONTROLLER = "controller";
    public static final String MODE_HOST = "host";

    private final SharedPreferences sp;
    private final Context appCtx;
    private static boolean sGuarded = false;

    public Prefs(Context c) {
        appCtx = c.getApplicationContext();
        sp = appCtx.getSharedPreferences("wakebox", Context.MODE_PRIVATE);
        if (!sGuarded) {
            sGuarded = true;
            AccountSafe.run(appCtx, sp);   // once per process: refresh (or, if the settings were lost, restore) the safety copy
        }
    }

    /** Refreshes the private safety copy of the account (see AccountSafe). */
    public void snapshot() {
        if (loggedIn()) AccountSafe.snapshot(appCtx, sp);
    }

    // ---- updates (see Updater). These keys are only ever written by the updater; logout leaves them alone. ----

    /** Look for a new version on our own now and then (default on). */
    public boolean autoUpdate() { return sp.getBoolean("upd_auto", true); }
    public void setAutoUpdate(boolean v) { sp.edit().putBoolean("upd_auto", v).commit(); }
    public long updCheckedAt() { return sp.getLong("upd_checked", 0); }
    public void setUpdCheckedAt(long t) { sp.edit().putLong("upd_checked", t).commit(); }
    /** The newest release found so far, as JSON ("" = none). */
    public String updInfo() { return sp.getString("upd_info", ""); }
    public void setUpdInfo(String j) { sp.edit().putString("upd_info", j).commit(); }

    /** Signing key made from the password at login ("" if logged in before secure mode existed). */
    public String key() { return sp.getString("key", ""); }
    public void setKey(String k) { sp.edit().putString("key", k).commit(); AccountSafe.snapshot(appCtx, sp); }

    public boolean loggedIn() { return topic().length() > 0; }
    public String user() { return sp.getString("user", ""); }
    public String topic() { return sp.getString("topic", ""); }
    public String mode() { return sp.getString("mode", MODE_CONTROLLER); }
    public String server() { return sp.getString("server", "https://ntfy.sh"); }

    // ---- backup server (used when the main one is down; the home box listens on both) ----

    public String backupServer() { return sp.getString("backupserver", ""); }
    public void setBackupServer(String s) { sp.edit().putString("backupserver", s).commit(); }

    /** The server that worked last ("" = the main one) and since when we have been using it. */
    public String activeServer() { return sp.getString("activesrv", ""); }
    public long activeAt() { return sp.getLong("activeat", 0); }
    public void setActive(String s) {
        if (s.equals(activeServer())) return;   // keep the time we switched, so the main server is retried later
        sp.edit().putString("activesrv", s).putLong("activeat", System.currentTimeMillis()).commit();
    }

    /** Servers to try, best first. After a switch to the backup it stays first for 15 minutes, then the main one is retried. */
    public List<String> serverOrder() {
        ArrayList<String> l = new ArrayList<String>();
        String main = server();
        String bk = backupServer();
        l.add(main);
        if (bk.length() > 0 && !bk.equals(main)) {
            boolean backupFirst = bk.equals(activeServer()) && System.currentTimeMillis() - activeAt() < 15 * 60 * 1000L;
            if (backupFirst) l.add(0, bk);
            else l.add(bk);
        }
        return l;
    }

    /** A server address as it should be stored (https only, no trailing slash), or null if it is not valid. */
    public static String cleanServer(String s) {
        if (s == null) return null;
        s = s.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (!s.startsWith("https://") || s.length() <= 8 || s.contains(" ")) return null;
        return s;
    }
    /** "dark" (default), "light" or "system". */
    public String theme() { return sp.getString("theme", "dark"); }

    public void saveLogin(String user, String topic, String mode, String mac) {
        sp.edit().putString("user", user).putString("topic", topic)
                .putString("mode", mode).putString("mac", mac).commit();
        AccountSafe.snapshot(appCtx, sp);
    }

    /** Background alerts when the home box goes offline (controller only). On by default. */
    public boolean monitor() { return sp.getBoolean("monitor", true); }
    public void setMonitor(boolean on) { sp.edit().putBoolean("monitor", on).commit(); }
    /** Last state of the home box that we know about: "up", "down" or "". */
    public String boxSeen() { return sp.getString("boxseen", ""); }
    public void setBoxSeen(String v) { sp.edit().putString("boxseen", v).commit(); }
    public boolean notifAsked() { return sp.getBoolean("notifasked", false); }
    public void setNotifAsked() { sp.edit().putBoolean("notifasked", true).commit(); }

    public void setTheme(String t) { sp.edit().putString("theme", t).commit(); }

    // ---- computers (phone side). The one that is selected is the one the button, widget and shortcut wake. ----

    /** All saved computers. Phones that saved a single MAC before this existed get it as one entry. */
    public List<Pc> pcs() {
        ArrayList<Pc> out = new ArrayList<Pc>();
        String j = sp.getString("pcs", null);
        if (j != null) {
            try {
                JSONArray a = new JSONArray(j);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    String m = Wol.normalize(o.optString("m"));
                    if (m == null) continue;
                    String n = Pc.cleanName(o.optString("n", "PC"));
                    out.add(new Pc(n.length() == 0 ? "PC" : n, m, o.optString("i", "")));
                }
            } catch (Exception e) {
                // an unreadable list counts as empty
            }
            return out;
        }
        String legacy = sp.getString("mac", "");
        if (legacy.length() > 0) out.add(new Pc("PC", legacy, sp.getString("pcip", "")));
        return out;
    }

    public void savePcs(List<Pc> list) {
        try {
            JSONArray a = new JSONArray();
            for (int i = 0; i < list.size(); i++) {
                Pc p = list.get(i);
                JSONObject o = new JSONObject();
                o.put("n", p.name);
                o.put("m", p.mac);
                o.put("i", p.ip == null ? "" : p.ip);
                a.put(o);
            }
            sp.edit().putString("pcs", a.toString()).commit();
            AccountSafe.snapshot(appCtx, sp);
        } catch (Exception e) {
            // ignore
        }
    }

    public int pcSel() {
        int n = pcs().size();
        if (n == 0) return 0;
        return Math.max(0, Math.min(sp.getInt("pcsel", 0), n - 1));
    }

    public void setPcSel(int i) { sp.edit().putInt("pcsel", i).commit(); }

    /** The selected computer, or null if none is saved. */
    public Pc pc() {
        List<Pc> l = pcs();
        return l.isEmpty() ? null : l.get(pcSel());
    }

    public int pcCount() { return pcs().size(); }
    public String pcName() { Pc x = pc(); return x == null ? "" : x.name; }
    public String mac() { Pc x = pc(); return x == null ? "" : x.mac; }
    public String pcIp() { Pc x = pc(); return x == null ? "" : x.ip; }

    /** Saves the IP of the selected computer. */
    public void setPcIp(String ip) {
        List<Pc> l = pcs();
        if (l.isEmpty()) {
            sp.edit().putString("pcip", ip).commit();
        } else {
            l.get(pcSel()).ip = ip;
            savePcs(l);
        }
    }

    // ---- home box side ----

    /** Last MAC woken (kept for phones that still use the single-MAC commands). */
    public void setMac(String mac) { sp.edit().putString("mac", mac).commit(); }

    /** The list of computers shared by the phones of this account (see Pc.encode). */
    public String boxPcs() { return sp.getString("boxpcs", ""); }
    public void setBoxPcs(String v) { sp.edit().putString("boxpcs", v).commit(); }

    /** IP address known for a computer (by MAC), so a wake command can be checked against the right machine. */
    public String ipForMac(String mac) { return sp.getString("ip_" + mac, ""); }
    public void setIpForMac(String mac, String ip) { sp.edit().putString("ip_" + mac, ip).commit(); }

    /** Forget the account but keep language and theme. */
    public void logout() {
        AccountSafe.forget(appCtx);   // a real logout: the safety copy must go too
        sp.edit().remove("user").remove("topic").remove("mode").remove("mac").remove("pcip").remove("boxseen").remove("key")
                .remove("pcs").remove("pcsel").remove("boxpcs").remove("activesrv").remove("activeat").commit();
        for (String k : new ArrayList<String>(sp.getAll().keySet())) {
            if (k.startsWith("ip_")) sp.edit().remove(k).commit();
        }
    }
}
