package com.wakebox.app;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Several home boxes on one phone.
 *
 * The box in use keeps living in the same settings keys as before (so the rest of the app, the widget and the
 * shortcut need no change). The others are parked inside "boxes". Switching parks the current one and copies
 * the chosen one back. The online account keeps following the main (first) box only.
 */
public class Boxes {
    public static class Box {
        public String id = "", name = "", home = "";
        public boolean main;
        public List<Pc> pcs = new ArrayList<Pc>();
    }

    private static final String[] STR = {"user", "topic", "mode", "key", "mac", "pcip", "paircode", "boxcode",
            "pcs", "boxpcs", "boxsched", "boxseen", "activesrv", "pcdirty"};
    private static final String[] OTHER = {"pcsel", "activeat", "sch_last"};

    private static JSONArray load(SharedPreferences sp) {
        try {
            return new JSONArray(sp.getString("boxes", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static String activeId(SharedPreferences sp) { return sp.getString("box_id", ""); }

    public static boolean adding(Prefs p) { return p.sp().getBoolean("box_adding", false); }

    private static JSONObject find(JSONArray a, String id) {
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    /** Is the box in use the one the online account follows? */
    public static boolean activeIsMain(Prefs p) {
        if (adding(p)) return false;
        JSONArray a = load(p.sp());
        if (a.length() == 0) return true;
        JSONObject o = find(a, activeId(p.sp()));
        return o != null && o.optBoolean("main");
    }

    /** All boxes, the one in use included. */
    public static List<Box> list(Prefs p) {
        ArrayList<Box> out = new ArrayList<Box>();
        JSONArray a = load(p.sp());
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Box b = new Box();
            b.id = o.optString("id");
            b.name = o.optString("name");
            b.home = o.optString("home");
            b.main = o.optBoolean("main");
            if (b.id.equals(activeId(p.sp())) && !adding(p)) b.pcs = p.pcs();
            else {
                JSONObject d = o.optJSONObject("data");
                b.pcs = d == null ? new ArrayList<Pc>() : parsePcs(d);
            }
            out.add(b);
        }
        return out;
    }

    private static List<Pc> parsePcs(JSONObject d) {
        ArrayList<Pc> out = new ArrayList<Pc>();
        try {
            JSONArray a = new JSONArray(d.optString("pcs", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Pc(o.optString("n", "PC"), o.optString("m"), o.optString("i")));
            }
        } catch (Exception e) {
            // an unreadable list counts as empty
        }
        return out;
    }

    public static String currentId(Prefs p) { return activeId(p.sp()); }

    /** The first time, the box already linked becomes entry number one. */
    public static void ensure(Prefs p) {
        if (load(p.sp()).length() > 0 || adding(p) || p.topic().length() == 0) return;
        register(p, true);
    }

    private static void register(Prefs p, boolean main) {
        try {
            JSONArray a = load(p.sp());
            String id = Long.toString(System.currentTimeMillis(), 36);
            a.put(new JSONObject().put("id", id).put("name", "").put("home", "").put("main", main)
                    .put("data", capture(p.sp())));
            p.sp().edit().putString("boxes", a.toString()).putString("box_id", id).remove("box_adding").commit();
            p.snapshot();
        } catch (Exception e) {
            // ignore
        }
    }

    private static JSONObject capture(SharedPreferences sp) throws Exception {
        JSONObject d = new JSONObject();
        Map<String, ?> all = sp.getAll();
        for (String k : STR) if (all.containsKey(k)) d.put(k, all.get(k));
        for (String k : OTHER) if (all.containsKey(k)) d.put(k, all.get(k));
        return d;
    }

    private static void park(Prefs p, JSONArray a) throws Exception {
        JSONObject cur = find(a, activeId(p.sp()));
        if (cur != null && p.topic().length() > 0) cur.put("data", capture(p.sp()));
    }

    private static void apply(SharedPreferences sp, JSONArray a, JSONObject box) {
        SharedPreferences.Editor ed = sp.edit();
        for (String k : STR) ed.remove(k);
        for (String k : OTHER) ed.remove(k);
        JSONObject d = box.optJSONObject("data");
        if (d != null) {
            for (String k : STR) if (d.has(k)) ed.putString(k, d.optString(k));
            if (d.has("pcsel")) ed.putInt("pcsel", d.optInt("pcsel"));
            if (d.has("activeat")) ed.putLong("activeat", d.optLong("activeat"));
            if (d.has("sch_last")) ed.putLong("sch_last", d.optLong("sch_last"));
        }
        ed.putString("boxes", a.toString()).putString("box_id", box.optString("id")).remove("box_adding").commit();
    }

    public static void switchTo(Prefs p, String id) {
        try {
            if (id.equals(activeId(p.sp())) && !adding(p)) return;
            JSONArray a = load(p.sp());
            if (!adding(p)) park(p, a);
            JSONObject t = find(a, id);
            if (t == null) return;
            apply(p.sp(), a, t);
            p.snapshot();
        } catch (Exception e) {
            // ignore
        }
    }

    /** Park the current box and leave the phone unlinked so the normal pairing screens can be used. */
    public static boolean beginAdd(Prefs p) {
        try {
            ensure(p);
            JSONArray a = load(p.sp());
            if (a.length() == 0) return false;
            park(p, a);
            AccountSafe.forget(p.context());
            SharedPreferences.Editor ed = p.sp().edit();
            for (String k : STR) if (!"mode".equals(k)) ed.remove(k);
            for (String k : OTHER) ed.remove(k);
            ed.putString("boxes", a.toString()).putBoolean("box_adding", true).commit();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** The new box is linked: give it an entry. */
    public static void finishAdd(Prefs p) { register(p, false); }

    /** Pairing was cancelled (or the app closed half way): go back to the box used before. */
    public static boolean restore(Prefs p) {
        JSONArray a = load(p.sp());
        if (a.length() == 0) return false;
        JSONObject t = find(a, activeId(p.sp()));
        if (t == null) t = a.optJSONObject(0);
        apply(p.sp(), a, t);
        p.snapshot();
        return true;
    }

    public static void rename(Prefs p, String id, String name, String home) {
        try {
            JSONArray a = load(p.sp());
            JSONObject o = find(a, id);
            if (o == null) return;
            o.put("name", Pc.cleanName(name)).put("home", Pc.cleanName(home));
            p.sp().edit().putString("boxes", a.toString()).commit();
            p.snapshot();
        } catch (Exception e) {
            // ignore
        }
    }

    /** Removes a box from this phone. The last one cannot be removed here. */
    public static void delete(Prefs p, String id) {
        JSONArray a = load(p.sp());
        if (a.length() < 2) return;
        if (id.equals(activeId(p.sp()))) {
            for (Box b : list(p)) {
                if (!b.id.equals(id)) {
                    switchTo(p, b.id);
                    break;
                }
            }
            a = load(p.sp());
        }
        try {
            JSONArray n = new JSONArray();
            boolean hasMain = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (id.equals(o.optString("id"))) continue;
                n.put(o);
                hasMain |= o.optBoolean("main");
            }
            if (!hasMain) n.getJSONObject(0).put("main", true);
            p.sp().edit().putString("boxes", n.toString()).commit();
            p.snapshot();
        } catch (Exception e) {
            // ignore
        }
    }

    public static void move(Prefs p, String id, int step) {
        try {
            JSONArray a = load(p.sp());
            for (int i = 0; i < a.length(); i++) {
                int to = i + step;
                if (!id.equals(a.getJSONObject(i).optString("id")) || to < 0 || to >= a.length()) continue;
                JSONObject x = a.getJSONObject(i);
                a.put(i, a.getJSONObject(to));
                a.put(to, x);
                break;
            }
            p.sp().edit().putString("boxes", a.toString()).commit();
            p.snapshot();
        } catch (Exception e) {
            // ignore
        }
    }

    /** Changes the computers of any box. "pcdirty" makes the app send the new list to that box when it is in use. */
    public static void setPcs(Prefs p, String id, List<Pc> list) {
        try {
            if (id.equals(activeId(p.sp()))) {
                p.sp().edit().putString("pcdirty", "1").putInt("pcsel", 0).commit();
                p.savePcs(list);
                return;
            }
            JSONArray a = load(p.sp());
            JSONObject o = find(a, id);
            if (o == null) return;
            JSONObject d = o.optJSONObject("data");
            if (d == null) return;
            JSONArray l = new JSONArray();
            for (Pc x : list) l.put(new JSONObject().put("n", x.name).put("m", x.mac).put("i", x.ip == null ? "" : x.ip));
            d.put("pcs", l.toString()).put("pcsel", 0).put("pcdirty", "1");
            p.sp().edit().putString("boxes", a.toString()).commit();
            p.snapshot();
        } catch (Exception e) {
            // ignore
        }
    }

    public static void clear(Prefs p) {
        p.sp().edit().remove("boxes").remove("box_id").remove("box_adding").commit();
    }

    /** Another box in the same home that can wake the same computer, or null. */
    public static Box twin(Prefs p) {
        String mac = p.mac(), id = activeId(p.sp()), home = "";
        List<Box> all = list(p);
        for (Box b : all) if (b.id.equals(id)) home = b.home;
        if (home.length() == 0 || mac.length() == 0) return null;
        for (Box b : all) {
            if (b.id.equals(id) || !home.equals(b.home)) continue;
            for (Pc c : b.pcs) if (mac.equals(c.mac)) return b;
        }
        return null;
    }
}
