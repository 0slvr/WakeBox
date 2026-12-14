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

    public void saveLogin(String user, String topic, String mode, String mac) {
        sp.edit().putString("user", user).putString("topic", topic)
                .putString("mode", mode).putString("mac", mac).commit();
    }

    public void setMac(String mac) { sp.edit().putString("mac", mac).commit(); }

    public void setPcIp(String ip) { sp.edit().putString("pcip", ip).commit(); }

    public void logout() { sp.edit().clear().commit(); }
}
