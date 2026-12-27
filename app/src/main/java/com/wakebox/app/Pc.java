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

    /**
     * Joins this phone's list with the account's, using the list both agreed on last time (base), so a change made
     * on one side is never wiped by the other. Same rules as host::merge in the computer program.
     */
    public static List<Pc> merge(List<Pc> base, List<Pc> mine, List<Pc> theirs) {
        ArrayList<Pc> out = new ArrayList<Pc>();
        for (Pc t : theirs) {
            Pc m = find(mine, t.mac), b = find(base, t.mac);
            if (m != null && b != null) {
                // changed here: keep ours, field by field
                out.add(new Pc(m.name.equals(b.name) ? t.name : m.name, t.mac, m.ip.equals(b.ip) ? t.ip : m.ip));
            } else if (m != null) {
                out.add(m);
            } else if (b == null || !same(b, t)) {   // else: deleted here and untouched there
                out.add(t);
            }
        }
        for (Pc m : mine) {
            Pc b = find(base, m.mac);
            // added here, or changed here after the other side deleted it
            if (find(theirs, m.mac) == null && (b == null || !same(b, m))) out.add(m);
        }
        while (out.size() > MAX) out.remove(out.size() - 1);
        return out;
    }

    private static Pc find(List<Pc> list, String mac) {
        for (Pc p : list) if (p.mac.equals(mac)) return p;
        return null;
    }

    private static boolean same(Pc a, Pc b) {
        return a.name.equals(b.name) && a.ip.equals(b.ip);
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
