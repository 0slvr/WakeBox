package com.wakebox.app;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {
    public static final String MODE_CONTROLLER = "controller";
    public static final String MODE_HOST = "host";

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("wakebox", Context.MODE_PRIVATE);
    }

    public boolean loggedIn() { return topic().length() > 0; }
    public String user() { return sp.getString("user", ""); }
    public String topic() { return sp.getString("topic", ""); }
    public String mode() { return sp.getString("mode", MODE_CONTROLLER); }
    public String mac() { return sp.getString("mac", ""); }
    public String pcIp() { return sp.getString("pcip", ""); }
    public String server() { return sp.getString("server", "https://ntfy.sh"); }
    /** "dark" (default), "light" or "system". */
    public String theme() { return sp.getString("theme", "dark"); }

    public void saveLogin(String user, String topic, String mode, String mac) {
        sp.edit().putString("user", user).putString("topic", topic)
                .putString("mode", mode).putString("mac", mac).commit();
    }

    /** Background alerts when the home box goes offline (controller only). On by default. */
    public boolean monitor() { return sp.getBoolean("monitor", true); }
    public void setMonitor(boolean on) { sp.edit().putBoolean("monitor", on).commit(); }
    /** Last state of the home box that we know about: "up", "down" or "". */
    public String boxSeen() { return sp.getString("boxseen", ""); }
    public void setBoxSeen(String v) { sp.edit().putString("boxseen", v).commit(); }
    public boolean notifAsked() { return sp.getBoolean("notifasked", false); }
    public void setNotifAsked() { sp.edit().putBoolean("notifasked", true).commit(); }

    public void setMac(String mac) { sp.edit().putString("mac", mac).commit(); }
    public void setPcIp(String ip) { sp.edit().putString("pcip", ip).commit(); }
    public void setTheme(String t) { sp.edit().putString("theme", t).commit(); }

    /** Forget the account but keep language and theme. */
    public void logout() {
        sp.edit().remove("user").remove("topic").remove("mode").remove("mac").remove("pcip").remove("boxseen").commit();
    }
}
