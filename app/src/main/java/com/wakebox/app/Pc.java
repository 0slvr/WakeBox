package com.wakebox.app;

import java.util.ArrayList;
import java.util.List;

/** One computer the phone can wake: a name, its MAC address and (optionally) its IP address. */
public class Pc {
    public static final int MAX = 8;

    public String name = "PC";
    public String mac = "";
    public String ip = "";

    public Pc() {
    }

    public Pc(String name, String mac, String ip) {
        this.name = name;
        this.mac = mac;
        this.ip = ip;
    }

    /** Names travel inside messages, so they must not contain the separators. */
    public static String cleanName(String s) {
        if (s == null) return "";
        s = s.replaceAll("[|;,\\t\\r\\n]", " ").trim();
        if (s.length() > 24) s = s.substring(0, 24).trim();
        return s;
    }

    /** name,mac,ip;name,mac,ip  ("" for an empty list). Used to share the list through the home box. */
    public static String encode(List<Pc> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size() && i < MAX; i++) {
            Pc p = list.get(i);
            if (sb.length() > 0) sb.append(';');
            sb.append(cleanName(p.name)).append(',').append(p.mac).append(',').append(p.ip == null ? "" : p.ip);
        }
        return sb.toString();
    }

    /** Reads the format above; entries with an invalid MAC are dropped. */
    public static List<Pc> decode(String s) {
        ArrayList<Pc> out = new ArrayList<Pc>();
        if (s == null || s.length() == 0 || "-".equals(s)) return out;
        String[] items = s.split(";");
        for (int i = 0; i < items.length && out.size() < MAX; i++) {
            String[] f = items[i].split(",", -1);
            if (f.length < 2) continue;
            String mac = Wol.normalize(f[1]);
            if (mac == null) continue;
            String name = cleanName(f[0]);
            if (name.length() == 0) name = "PC";
            String ip = f.length >= 3 && NetTest.isIp(f[2].trim()) ? f[2].trim() : "";
            out.add(new Pc(name, mac, ip));
        }
        return out;
    }
}
